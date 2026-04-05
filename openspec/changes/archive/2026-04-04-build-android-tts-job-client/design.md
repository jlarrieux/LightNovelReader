## Context

LightNovelReader is a Java Android app (minSdk 24, targetSdk 34) that currently delegates TTS to an external app (Voice Aloud Reader) via Intent. A self-hosted TTS backend (Fish Audio S1-mini) is being deployed on the homelab, exposing an async job API. The app needs a client module to submit chapter text, poll for completion, and download synthesized audio — while keeping Voice Aloud Reader as a fallback.

**Current architecture patterns:**
- Singleton services: `URLHandler` (OkHttp3), `NovelDatabaseHelper` (SQLite), `CloudBackupManager`
- Async: `CompletableFuture<T>` in URLHandler, `ExecutorService` in CloudBackupManager
- Network: OkHttp3 v5.0.0-alpha.11 with 10s connect / 10s write / 30s read timeouts
- Background work: `androidx.work:work-runtime:2.9.0` already in dependencies (unused)
- TTS launch: ReaderFragment → Intent to `com.hyperionics.avar` with chapter text

**Constraints:**
- Java only (no Kotlin)
- No new dependencies beyond what's in build.gradle
- Backend API not yet fully operational (s1-mini integration in progress) — client must be testable against mock responses
- All traffic over WireGuard tunnel to private network (no public internet exposure)

## Goals / Non-Goals

**Goals:**
- Provide a clean async Java API for TTS job lifecycle (submit, poll, download, cancel)
- Integrate provider selection into ReaderFragment's existing TTS flow
- Maintain Voice Aloud Reader as a first-class fallback
- Keep the module self-contained in a `tts/` package with minimal coupling to existing code

**Non-Goals:**
- Audio caching / LRU disk cache (separate Akasha task)
- ExoPlayer / MediaSession playback integration (separate Akasha task)
- Chapter prefetching (separate Akasha task)
- Offline queue / reconnect handling (separate Akasha task)
- Chunking for large chapters (deferred)
- Authentication / authorization (private network, no auth needed)

## Decisions

### 1. Package structure: new `tts/` package

All TTS client code goes in `com.jeannius.lightnovelreader.tts/`. This keeps it isolated from existing code and makes future Akasha tasks (cache, playback, prefetch) easy to add alongside.

**Files:**
- `TtsJobClient.java` — HTTP client singleton. Handles submit, poll, download, cancel, health check.
- `TtsJob.java` — Immutable model: jobId, status, progress, error, createdAt.
- `TtsJobStatus.java` — Enum: `QUEUED`, `PROCESSING`, `COMPLETED`, `FAILED`, `CANCELED`. Terminal check method.
- `TtsProviderManager.java` — Provider selection logic. Checks server availability, presents choice, remembers preference, handles fallback.
- `TtsServerConfig.java` — Server URL storage and validation (private IP enforcement, URI validation).

**Alternative considered:** Putting TTS client methods directly in URLHandler. Rejected — URLHandler is already doing web parsing orchestration, and mixing TTS job management into it violates single responsibility. A dedicated singleton keeps concerns clean.

### 2. OkHttpClient: share URLHandler's instance

`TtsJobClient` gets its OkHttpClient from a shared factory method (extracted from URLHandler) rather than creating its own. Both need the same connection pool and thread pool. TTS calls override timeouts per-request where needed (download may need longer read timeout than 30s).

**Alternative considered:** Separate OkHttpClient instance for TTS. Rejected — wasteful, and the connection pool won't be shared if the server is on the same host.

### 3. Async pattern: CompletableFuture on ExecutorService

All TtsJobClient public methods return `CompletableFuture<T>`, consistent with URLHandler's pattern. Internally, a **2-thread `ScheduledExecutorService`** handles polling and a separate **single-thread `ExecutorService`** handles file I/O (downloads, cleanup). This separation ensures network polling is never blocked by disk writes.

- **Poll executor** (2 threads, scheduled): handles `/status` polling with backoff and `/health` checks. 2 threads allow concurrent polling if user quickly switches chapters (old poll canceling while new one starts).
- **IO executor** (1 thread): handles `/audio` download streaming to disk and partial file cleanup. Isolated from poll timing.

The caller (ReaderFragment) chains `.thenAcceptAsync(callback, ContextCompat.getMainExecutor(context))` to guarantee UI updates run on the main thread. Plain `.thenAccept()` does NOT guarantee main-thread execution — it runs on whichever thread completes the future. All TtsJobClient callers MUST use the main executor variant for UI mutations.

**Alternative considered:** Single-thread ScheduledExecutorService for everything. Rejected — file I/O during download can block the thread and cause polling jitter, potentially pushing jobs to timeout.

**Alternative considered:** WorkManager for polling. Rejected for this task — WorkManager is designed for durable background work that survives process death. TTS polling is session-scoped (proposal specifies session-only metadata), and WorkManager's minimum 15-minute periodic interval is too coarse for 2s–30s polling. WorkManager is better suited for the prefetching task (separate Akasha task).

### 4. Polling implementation: ScheduledExecutorService with backoff

The poll loop:
1. Call `/status` endpoint
2. If non-terminal → schedule next poll at `min(currentDelay * 2, 30s)`
3. If terminal → complete the future (success or failure)
4. Hard timeout: 10 minutes wall-clock from first poll

**Cancellation protocol (best-effort with reconciliation):**
1. `CompletableFuture.cancel(true)` interrupts the poll thread
2. Attempt DELETE to `/api/tts/jobs/{id}` with a 3s timeout
3. If DELETE fails (process backgrounded, network issue), persist the job_id to `getCacheDir()/tts_pending_cancels.txt`. File is a set (deduplicated on write — check before appending). Each entry includes a timestamp: `job_id|epoch_seconds`.
4. On next TtsJobClient initialization, read pending cancels file, retry DELETE for each. On success or 404 (already gone), remove the entry. Entries older than 24 hours are evicted without retry (server TTL will have expired). Each job_id gets at most 3 retry attempts across app launches (tracked via attempt count in the file: `job_id|epoch_seconds|attempts`). After 3 failed attempts, evict.
5. Clean up any partial download file immediately on cancel
6. DELETE is best-effort with durable retry — but even if all retries fail, orphaned backend jobs expire via server-side TTL (backend responsibility). No partial audio bytes are preserved on cancel (always delete and re-download on retry).

**HTTP response classification for /status and /audio:**

**HTTP response classification for /status:**

| Code | Category | Behavior |
|------|----------|----------|
| 200 | Success | Process response normally |
| 404 | Terminal | Job gone/expired → stop polling, suggest fallback |
| 429 | Retriable | Rate limited → honor `Retry-After` header if present, else backoff at 2x current delay |
| 401/403 | Terminal | Auth failure (should not happen on private network) → stop, surface error to user |
| 408 | Retriable | Request timeout → retry with backoff |
| 502/503/504 | Retriable | Proxy/infra error → retry with backoff |
| Other 4xx | Terminal | Client error → stop polling, surface error |
| Other 5xx | Retriable | Server error → retry with backoff, terminal after 5 consecutive failures |
| Network error | Retriable | Connection refused/timeout → retry with backoff, terminal after 5 consecutive failures |

**HTTP response classification for /audio (only called after /status reports `completed`):**

| Code | Category | Behavior |
|------|----------|----------|
| 200 | Success | Stream audio to disk |
| 404 | **Non-terminal** | Job not yet ready for download (race condition with /status) → retry up to 3 times with 2s delay. If still 404 after 3 retries, fall back to re-checking /status for authoritative state |
| 410 | Terminal | Audio expired → suggest re-submit or fallback |
| 429 | Retriable | Honor Retry-After, then retry download |
| 502/503/504 | Retriable | Retry with backoff, terminal after 5 consecutive failures |
| Other | Terminal | Surface error, suggest fallback |

Key principle: `/status` is authoritative for job state. `/audio` 404 is a timing artifact, not a terminal signal.

**Unknown job status handling:** If `/status` returns a 200 with a `status` value not in the known set (`queued`, `processing`, `completed`, `failed`, `canceled`), treat it as terminal failure. Surface "Unexpected server response" to user and suggest Voice Aloud Reader fallback. This prevents silent undefined behavior if the backend adds new statuses before the client is updated.

### 5. Provider selection: dialog in ReaderFragment

When the user taps "Speak":
1. `TtsProviderManager.getPreferredProvider()` checks saved preference
2. If no preference saved → show a simple AlertDialog: "Use S1-mini Server" / "Use Voice Aloud Reader" / "Always ask"
3. If S1-mini selected → `TtsProviderManager.checkServerAvailable()` (health check with 2 retries)
4. If server available → `TtsJobClient.submitAndPoll(chapterText, chapterUrl)`
5. If server unavailable → toast "Server unreachable" + prompt fallback to Voice Aloud Reader
6. If Voice Aloud Reader selected → existing Intent launch path (unchanged)

Preference stored via SharedPreferences (key: `tts_provider_preference`, values: `s1_mini`, `voice_aloud_reader`, `always_ask`).

**Alternative considered:** Auto-detect and silently switch. Rejected — user should know which TTS engine is being used, and Jean specifically wants the user to be prompted.

### 6. Server URL configuration

New preference in SettingsFragment: "TTS Server URL" with default `http://10.0.100.1:8880`. Validation on save:
- Must be a valid URI with scheme (http or https)
- Host must resolve to a private IP (RFC 1918) or localhost
- No HTTPS → HTTP downgrade (if previously HTTPS, reject HTTP)

Stored in SharedPreferences. `TtsServerConfig` singleton reads it and provides the base URL to `TtsJobClient`.

### 7. Idempotency key construction

`sha256(normalizeUrl(chapterUrl) + "|" + sha256(chapterText) + "|" + voice)`

URL normalization: lowercase host, strip trailing slashes, sort query params. Text hashed separately (SHA-256) to avoid key length explosion. Computed in `TtsJobClient.buildIdempotencyKey()`.

### 8. Gzip compression

OkHttp3's built-in `GzipRequestInterceptor` is not included by default, so we add a simple interceptor for TTS POST requests only. Check raw text size against 500KB limit before compression, then gzip the body.

### 9. Download and file management

Downloaded audio saved to app's internal cache directory: `context.getCacheDir() + "/tts_audio/"`. File name: `{idempotency_key}.opus`. On cancel or failure, delete any partial file. On successful download, the file path is returned via the CompletableFuture — the audio cache task (separate) will later manage LRU eviction.

## Risks / Trade-offs

- **[Risk] Backend API contract may evolve** — the API is not finalized yet. → Mitigation: Client is developed against the contract in the proposal. If the backend diverges, the contract in proposal.md is updated and client follows. All HTTP details are centralized in TtsJobClient, so changes are localized.

- **[Risk] OkHttp alpha version (5.0.0-alpha.11)** — API may have breaking changes. → Mitigation: Already in use by URLHandler and stable in this codebase. No plans to upgrade during this change.

- **[Risk] ScheduledExecutorService leak on Fragment destruction** — if ReaderFragment is destroyed while polling, the executor keeps running. → Mitigation: Cancel all active futures in `onDestroyView()`. TtsJobClient tracks active futures and provides `cancelAll()`.

- **[Risk] Large chapter text on mobile** — 500KB raw text could be slow to gzip and upload on poor cellular. → Mitigation: 500KB pre-compression guard with user-facing message. Gzip reduces transfer size. Chunking deferred to future change.

- **[Trade-off] Session-only job metadata** — jobs are lost on process death. → Accepted: idempotency key prevents duplicate synthesis on re-submit. Full persistence comes with the audio cache task.

- **[Trade-off] No auth on endpoints** — acceptable because all traffic is on WireGuard private network. If the server moves to a public network, auth must be added.

## Test Strategy

Tests use OkHttp's `MockWebServer` (already available via OkHttp test dependency) to simulate the TTS backend. No real server needed.

**Contract edge case test matrix:**

| Scenario | Mock Setup | Expected Behavior |
|----------|-----------|-------------------|
| Happy path | POST→201, status→queued→processing→completed, audio→200 | Future completes with file path |
| Job reuse (idempotency) | POST→200 (existing job) | Reuse existing job_id, poll to completion |
| Submit failure (503) | POST→503 | Future completes exceptionally, fallback suggested |
| Payload too large | POST→413 | Future completes exceptionally, user message shown |
| Status polling: transient 5xx | status→503, 503, 200(completed) | Retries with backoff, eventually succeeds |
| Status polling: 404 (job gone) | status→404 | Terminal failure, fallback suggested |
| Status polling: 429 | status→429 with Retry-After | Honors retry delay, continues polling |
| Status polling: hard timeout | status→200(processing) for >10min | Terminal timeout, fallback suggested |
| Status→completed but audio→404 | status→completed, audio→404, 404, 200 | Retries download 3x, succeeds on 3rd |
| Status→completed but audio→410 | status→completed, audio→410 | Terminal, suggest re-submit |
| Cancel before complete | Cancel during processing | DELETE sent, partial file cleaned, future canceled |
| Cancel with failed DELETE | Cancel, DELETE times out | Job_id added to pending cancel set, file cleaned |
| Provider selection: server unreachable | health→timeout 3x | Fallback to Voice Aloud Reader suggested |
| Provider selection: s1_mini unavailable | health→200(s1_mini: unavailable) | Fallback suggested |
| Status→failed/canceled then audio→404 | status→failed | No download attempt, immediate terminal |
| URL validation: public IP rejected | User enters public IP | Settings rejects, shows error |
| URL validation: HTTPS downgrade rejected | Previous HTTPS, user enters HTTP | Settings rejects |

**Test organization:** `app/src/test/java/com/jeannius/lightnovelreader/tts/` — unit tests for TtsJobClient, TtsServerConfig, idempotency key construction. Instrumented tests deferred to the UX validation Akasha task.

## Migration Plan

No migration needed — this is a new feature addition. No database schema changes. No breaking changes to existing behavior.

**Rollback:** Remove the `tts/` package and revert ReaderFragment changes. Voice Aloud Reader continues to work as before.

## Open Questions

All resolved:
- **Status terminal + audio 404**: If `/status` returns `failed` or `canceled`, client does NOT attempt `/audio` download at all — immediate terminal. Only `completed` status triggers download.
- **DNS rebinding protection**: Not needed — host validation already enforces RFC 1918 or localhost IPs. DNS rebinding targets hostname→IP resolution; since we validate the IP directly (parsed from the URI), DNS is not in the path. If the user enters a hostname, we resolve it and check the resolved IP is private before accepting.
- **Partial audio preservation on cancel**: No — always delete partial files on cancel. Clean re-download on retry. Resume/range-request support deferred to the audio cache task if needed.
