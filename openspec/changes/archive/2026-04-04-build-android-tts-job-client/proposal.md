## Why

The app currently delegates TTS to an external app (Voice Aloud Reader) via Intent, which means no background synthesis, no audio caching, no chapter prefetching, and no playback control within the app. A self-hosted TTS backend (Fish Audio S1-mini) is being deployed in parallel, and the Android app needs a job client module to submit chapter text, poll for completion, and download synthesized audio — all while keeping Voice Aloud Reader as a user-selectable fallback when the backend is unavailable.

## What Changes

- Add a new `tts/` package containing an async TTS job client that communicates with the self-hosted TTS API (`POST /api/tts/jobs`, `GET /api/tts/jobs/{id}/status`, `GET /api/tts/jobs/{id}/audio`)
- Reuse the existing OkHttpClient singleton pattern from `URLHandler` for all HTTP calls
- Expose a clean async API using `CompletableFuture` (consistent with existing codebase patterns) for submit, poll-with-backoff, and download operations
- Add a TTS provider selection prompt in the reader UI — user chooses between "S1-mini (server)" and "Voice Aloud Reader (external app)" when initiating TTS
- Preserve the existing Voice Aloud Reader Intent launch path as a fallback; auto-suggest it when the server is unreachable
- Add server URL configuration in settings (default: `http://10.0.100.1:8880`) — validated as a complete URI with scheme before persisting; settings UI rejects malformed URLs
- Handle error states: server unreachable, job failure, timeout — with clear user feedback and fallback suggestion
- Support job cancellation when the user navigates away or switches chapters — send DELETE to server to stop synthesis, cancel in-flight polling, and clean up partially downloaded audio files
- Single active job per chapter enforced — re-issuing a request for the same chapter reuses the existing job rather than creating duplicates

## Capabilities

### New Capabilities
- `tts-job-client`: HTTP client module for the self-hosted TTS async job API. Covers the full job lifecycle: submit chapter text, poll job status with exponential backoff, download completed audio. Includes server health checking, connectivity detection, job cancellation, and partial-download cleanup. Defines the API contract explicitly (see below).
- `tts-provider-selection`: User-facing TTS provider chooser — prompts user to select between S1-mini server TTS and Voice Aloud Reader. Remembers preference, auto-falls back to Voice Aloud Reader when server is unreachable.

### Modified Capabilities
- `reader-ux`: ReaderFragment gains a TTS provider selection flow replacing the current direct-to-Voice-Aloud-Reader launch. The "Speak" action now routes through the provider chooser.

## API Contract (TTS Backend)

The client targets the following async job API. Request/response schemas are defined here so the client can be developed against mock responses while the backend completes s1-mini integration.

**POST /api/tts/jobs** — Submit a TTS job
- Request: `{"text": "<chapter text>", "voice": "s1-mini", "idempotency_key": "<sha256(normalized_chapter_url + sha256(text) + voice)>"}`
- Idempotency key construction: `sha256(normalizeUrl(chapterUrl) + "|" + sha256(text) + "|" + voice)`. URL is normalized (lowercased host, stripped trailing slashes, sorted query params). Text is hashed separately to avoid key length explosion. This ensures: same chapter text = same key (regardless of title drift), different text for same URL = different key (translation updates invalidate correctly).
- Request body limit: 500 KB **pre-compression** (measured on raw text before gzip). Client checks raw text size; server enforces the same pre-compression limit. This avoids ambiguity — both sides measure the same thing. Reject with user-facing message ("Chapter too long for server TTS — use Voice Aloud Reader") if exceeded. Chunking deferred to a future change.
- Request header: `Content-Encoding: gzip` supported — client gzip-compresses the body to reduce transfer time on mobile networks
- Response (201): `{"job_id": "<uuid>", "status": "queued", "created_at": "<iso8601>"}`
- Response (200): Job already exists for this idempotency key — returns existing job (reuse semantics, no duplicate synthesis)
- Response (409): Conflict — idempotency key matched but payload differs (should not happen in practice; treat as error)
- Response (413): Payload too large — server-side rejection if client guardrail missed
- Response (503): Backend overloaded or s1-mini unavailable

**GET /api/tts/jobs/{id}/status** — Poll job status
- Response (200): `{"job_id": "<uuid>", "status": "<status>", "progress": <0-100>, "error": "<message or null>"}`
- Response (404): Job not found or expired — **terminal**. Stop polling, suggest re-submit or Voice Aloud Reader fallback.
- Response (502/503/504): Proxy/infra error — **non-terminal**. Continue polling with backoff. These are not authoritative job state; the backend may still be processing.
- Status values: `queued` → `processing` → `completed` | `failed` | `canceled`
- **Terminal statuses**: `completed`, `failed`, `canceled` — stop polling
- **Non-terminal statuses**: `queued`, `processing` — continue polling
- `failed` includes an `error` field with a human-readable reason
- **Non-200 handling summary**: 404 = terminal (job gone), 5xx = transient (retry with backoff), any other non-200 = treat as transient up to 3 consecutive failures then terminal

**DELETE /api/tts/jobs/{id}** — Cancel a job
- Response (200): `{"job_id": "<uuid>", "status": "canceled"}` — job marked as canceled, backend stops synthesis if still in progress
- Response (404): Job not found
- Response (409): Job already in terminal state (`completed`, `failed`, `canceled`) — no-op, return current state

**GET /api/tts/jobs/{id}/audio** — Download completed audio
- Response (200): `audio/opus` binary stream with `Content-Length` header for progress tracking and precise cleanup
- Response (404): Job not found **or job not yet completed** — this is a non-terminal response; client must NOT treat as hard failure. Always check `/status` endpoint for authoritative job state.
- Response (410): Audio expired / cleaned up — terminal, suggest re-submit or Voice Aloud Reader

**GET /api/health** — Server health check
- Response (200): `{"status": "ok", "s1_mini": "available" | "unavailable"}`
- Non-200 or timeout: soft-fail with 2 retries (2s backoff) before declaring server unreachable. This prevents a single dropped packet from triggering immediate fallback. After 3 consecutive failures, declare unreachable and suggest Voice Aloud Reader.
- No authentication required — health check is a public endpoint

**Client polling protocol:**
- Authoritative state comes from `/status`, never from `/audio` response codes
- Polling: exponential backoff starting at 2s, capped at 30s, hard timeout of 10 minutes
- On hard timeout: mark as failed, suggest Voice Aloud Reader fallback
- On `failed` status: suggest Voice Aloud Reader fallback immediately
- On `completed` status: proceed to download from `/audio`
- If `/audio` returns 404 after `completed` status: retry download up to 3 times with 2s delay (race condition), then fail

**Fallback trigger policy:**
- Voice Aloud Reader fallback is suggested on: terminal job failure, hard timeout, server unreachable (health check fail), or s1-mini unavailable
- NOT suggested on transient errors during polling (non-terminal 404, temporary network blips) — polling continues with backoff

**Server URL security:**
- Default: `http://10.0.100.1:8880` (WireGuard private network — traffic stays on tunnel, not exposed to LAN)
- Settings validation enforces: valid URI with scheme, host must be a private IP (RFC 1918: 10.x.x.x, 172.16-31.x.x, 192.168.x.x) or localhost. Public IPs rejected to prevent off-network data exfiltration.
- HTTPS supported if configured — no downgrade from HTTPS to HTTP allowed

**Job metadata persistence:**
- In-flight job metadata (job_id, chapter, status) is session-only (in-memory). On process death, jobs are not resumed — the user re-initiates, and the idempotency key ensures server-side dedup (no duplicate synthesis). Full persistence deferred to the audio cache task.

## Impact

- **New files**: `tts/TtsJobClient.java`, `tts/TtsJob.java` (model), `tts/TtsProviderManager.java`, settings UI additions
- **Modified files**: `ReaderFragment.java` (TTS launch flow), `SettingsFragment.java` (server URL config)
- **Dependencies**: No new dependencies — uses existing OkHttp3 and WorkManager (already in build.gradle)
- **Permissions**: None new required (network permission already declared)
- **API contract**: Depends on TTS backend API contract (POST/GET jobs endpoints) — client can be developed and tested against mock responses while s1-mini integration completes in parallel
