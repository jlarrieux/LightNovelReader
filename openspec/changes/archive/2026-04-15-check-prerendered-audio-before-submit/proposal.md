## Why

The backend `render-daemon` now pre-renders every READING novel's upcoming chapters to `/data/audio/{hash[:2]}/{hash}.opus` and exposes them via `GET /api/tts/prerendered-audio?chapter_url=<url>` (shipped 2026-04-11). The Android app ignores this endpoint and still submits every chapter as an on-demand synthesis job, so:

- On-demand jobs sit behind the render-daemon's pre-render backlog in the shared s1-mini queue (observed ~45 pending jobs blocking Jean's hit-play requests in the playback-speed-control manual-verification attempt on 2026-04-15).
- Chapters that are already fully rendered on the NAS are re-synthesized from scratch, duplicating GPU seconds and disk I/O.
- Reader UX degrades to 20-minute "unexpected response" failures even though the audio is sitting on disk.

The fix is one-sided: route `TtsJobClient.submitAndPoll(text, chapterUrl)` through a pre-rendered lookup before it POSTs to `/api/tts/jobs`. On a hit, skip submission and download directly. On a miss, fall back to the existing on-demand flow unchanged.

## What Changes

- `TtsJobClient.submitAndPoll(text, chapterUrl)` SHALL issue a pre-rendered lookup as the first network call when connectivity is `CONNECTED` and the local audio cache does not already have a hit for the idempotency key.
- **Request encoding contract:** the lookup URL is built as `serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url=" + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8)`. `chapterUrl` is passed through as-is (it is the exact value the backend `rendered_audio` collection is keyed on); `%`, `?`, `&`, `+`, `:`, `/` must all be percent-encoded so the backend receives the canonical URL in its `chapter_url` query parameter. No trimming, lowercasing, or normalization is applied — byte-equivalence with the key the render-daemon wrote is the hit condition.
- **Outcome taxonomy** (each is mutually exclusive; each terminates the lookup branch):
  1. `HIT` — HTTP 200 AND response `Content-Type` matches `audio/ogg` (case-insensitive, `;`-suffix tolerated) AND the streamed body writes at least one byte. Action: stream the body into the `AudioCacheManager` slot keyed by `idempotencyKey` (same slot `downloadAudio(jobId, idempotencyKey)` writes to); skip `/api/tts/jobs` submission entirely; complete the returned `CompletableFuture<File>` with the cached file. No `activeJobIds` entry, no `pollUntilTerminal`, no cancel endpoint call.
  2. `MISS_NO_DOCUMENT` — HTTP 404 with JSON body `{"error":"chapter_not_found"}` (matches backend counter label `reason="no_document"`). Log at INFO.
  3. `MISS_FILE_MISSING` — HTTP 404 with JSON body `{"error":"audio_file_missing"}` (matches backend counter label `reason="file_missing"`). Log at WARN — this indicates backend NFS/storage divergence and is operator-actionable.
  4. `MISS_MALFORMED` — HTTP 200 but `Content-Type` is NOT `audio/ogg`, OR body has zero bytes, OR HTTP 400 (malformed `chapter_url`), OR HTTP 5xx, OR any non-IO exception thrown while parsing the response (e.g. missing body). Log at WARN with response code + first 256 chars of body if present.
  5. `OFFLINE` — any `IOException` / `SocketException` / `UnknownHostException` / `SocketTimeoutException` thrown by the OkHttp call itself. The lookup terminates; the caller re-throws from the lookup branch so the existing `exceptionally(...)` handler in `submitAndPoll` routes through the offline-queue path. The lookup is semantically a network probe of the same host as `/api/tts/jobs`, so its connectivity failure means the same offline state.
- `MISS_NO_DOCUMENT`, `MISS_FILE_MISSING`, and `MISS_MALFORMED` all fall through to the existing `submitJob → pollUntilTerminal → downloadAudio` path unchanged — these outcomes never block on-demand submission. The pre-render lookup is a best-effort shortcut.
- The offline-queue short-circuit (`connState != CONNECTED → enqueueOffline`) keeps its current priority — it runs BEFORE the pre-rendered lookup. Offline semantics do not change.

## Capabilities

### New Capabilities
_(none)_

### Modified Capabilities
- `tts-job-client`: `submitAndPoll` gains a pre-rendered-lookup fast path between the connectivity check and on-demand submission. The contract's observable shape is unchanged (same `CompletableFuture<File>`, same exception types, same idempotency key semantics) — only the source of bytes changes.

## Impact

- **Code**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java` gains a `lookupPrerendered(chapterUrl, idempotencyKey)` helper and a new branch in `submitAndPoll`. No changes to `ReaderFragment`, `TtsPlaybackService`, the offline queue, or the reader flow.
- **API surface**: consumes the existing `GET /api/tts/prerendered-audio?chapter_url=<url>` endpoint already shipped on tts-api. No backend changes.
- **Deployment**: Android APK only — no homelab redeploy.
- **Metrics/observability**: relies on the existing `tts_prerendered_audio_miss_total{reason="no_document"|"file_missing"}` Prometheus counter on tts-api to distinguish backlog velocity from NFS breakage.
- **Manual-verification unblock**: removes the on-demand dependency that blocked the deferred `playback-speed-control` §§5.3–5.7 / §§6.1–6.2 tasks when the render-daemon was busy. Pre-rendered chapters (e.g. Chrysalis 1709 / 1710 currently on disk) become playable on tap without touching the queue.
