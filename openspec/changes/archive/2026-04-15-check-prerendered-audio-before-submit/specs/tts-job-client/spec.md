## ADDED Requirements

### Requirement: Pre-rendered audio lookup fast path

The `TtsJobClient.submitAndPoll(String text, String chapterUrl)` method SHALL issue a pre-rendered audio lookup as its first network call whenever the offline-queue connectivity state returned by `TtsOfflineQueue.getConnectivityState()` is `CONNECTED`.

The offline-queue short-circuit (`connState != CONNECTED → enqueueOffline(...)`) SHALL run BEFORE the pre-rendered lookup. The pre-rendered lookup SHALL run BEFORE any call to `submitJob(text, chapterUrl)`. Local-cache probing via `AudioCacheManager.has(...)` is the responsibility of upstream callers (e.g. `ReaderFragment`) and is outside this requirement — `submitAndPoll` SHALL NOT introduce a new `AudioCacheManager.has` check.

The lookup URL SHALL be `serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url=" + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8)`. The `chapterUrl` value SHALL be passed through to `URLEncoder.encode` without trimming, lowercasing, normalization, or any other transformation — byte-equivalence with the render-daemon's stored `rendered_audio.chapter_url` key is the hit condition. The `android.net.Uri.encode` helper SHALL NOT be used for this parameter (it literal-encodes `+` in a way the backend does not expect).

The lookup SHALL use the shared `URLHandler.getClient()` OkHttp client with its default timeouts. No `.newBuilder()` timeout override SHALL be introduced.

#### Scenario: Connected — lookup fires before on-demand submission

- **WHEN** `submitAndPoll(text, chapterUrl)` is invoked and `TtsOfflineQueue.getConnectivityState()` returns `CONNECTED`
- **THEN** the client issues exactly one `GET /api/tts/prerendered-audio?chapter_url=<encoded-url>` request BEFORE any `POST /api/tts/jobs` call

#### Scenario: Offline — pre-rendered lookup does not fire

- **WHEN** `submitAndPoll(text, chapterUrl)` is invoked and `TtsOfflineQueue.getConnectivityState()` returns `DISCONNECTED` / `CAPTIVE_PORTAL` / anything other than `CONNECTED`
- **THEN** the client calls `enqueueOffline(chapterUrl, text, idempotencyKey)` immediately, issues NO `GET /api/tts/prerendered-audio` request, and issues NO `POST /api/tts/jobs` request

#### Scenario: chapter_url is encoded with URLEncoder.encode and UTF-8

- **WHEN** `chapterUrl = "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement"` is passed to `submitAndPoll(...)`
- **THEN** the outgoing request URL is `<base>/api/tts/prerendered-audio?chapter_url=https%3A%2F%2Fwww.royalroad.com%2Ffiction%2F22518%2Fchrysalis%2Fchapter%2F2857408%2Fchapter-1709-judgement`

### Requirement: Pre-rendered lookup outcome taxonomy

The pre-rendered lookup SHALL terminate in exactly one of five mutually-exclusive outcomes. Each outcome SHALL dispatch as specified below. No additional outcome, bucket, or "else" branch SHALL exist — the enumeration is exhaustive over the `(HTTP status, body shape, exception type)` response space.

**Outcome 1 — `HIT`:** HTTP 200 AND `Content-Type` header is non-null AND its lowercase value starts with `audio/ogg` AND `response.body()` is non-null AND the streamed body writes ≥ 1 byte to the tmp file. Action: stream the body to `new File(cacheDir, idempotencyKey + ".opus.tmp")` in 8192-byte chunks; on success call `audioCacheManager.storeAudio(idempotencyKey, outFile)`; complete `CompletableFuture<File>` with the resulting stored file. The client SHALL NOT call `submitJob(text, chapterUrl)` on `HIT`. No `activeJobIds` entry, no `pollUntilTerminal`, no cancel call.

**404 body classification is checked in this exact order** (first matching branch wins; outcomes are mutually exclusive):
1. If the body contains the substring `"audio_file_missing"` → `MISS_FILE_MISSING` (Outcome 3).
2. Else if the body contains the substring `"chapter_not_found"` → `MISS_NO_DOCUMENT` (Outcome 2).
3. Else → `MISS_MALFORMED` (Outcome 4).

The `audio_file_missing` branch is checked FIRST because it is the operator-actionable state (NFS / storage divergence, WARN-worthy); a pathological body that contains both substrings is reported as `MISS_FILE_MISSING` so the operator signal wins. The backend does not produce such a body today, but the ordering rule removes the ambiguity.

**Outcome 2 — `MISS_NO_DOCUMENT`:** HTTP 404 AND the ordering rule above picks this branch. Action: log at INFO (`"prerender MISS_NO_DOCUMENT for <chapterUrl>"`); fall through to `submitJob(text, chapterUrl)` unchanged.

**Outcome 3 — `MISS_FILE_MISSING`:** HTTP 404 AND the ordering rule above picks this branch. Action: log at WARN (`"prerender MISS_FILE_MISSING for <chapterUrl>"`); fall through to `submitJob(text, chapterUrl)` unchanged.

**Outcome 4 — `MISS_MALFORMED`:** Any of the following conditions. Action: log at WARN with HTTP status code and first 256 chars of response body (or exception class + message, as applicable); fall through to `submitJob(text, chapterUrl)` unchanged. Specifically:
- HTTP 200 with a missing `Content-Type` header, a `Content-Type` whose lowercase value does not start with `audio/ogg`, or `response.body() == null`.
- HTTP 200 with body stream yielding zero bytes after the copy loop completes (`outFile.length() == 0`). The tmp file SHALL be deleted before falling through.
- HTTP 404 with a body that contains neither `"chapter_not_found"` nor `"audio_file_missing"` (empty body, HTML page, unknown JSON shape, etc.).
- HTTP 400 (any body).
- HTTP 401, 403, 429, or any other 4xx other than 404 (any body).
- HTTP 3xx (any body).
- HTTP 5xx (any body).
- Any other HTTP status not enumerated above (e.g. 418).
- Any non-IO `Throwable` thrown during header reads, body-stream open, or JSON body substring check (e.g. `IllegalStateException`, `NullPointerException`). The tmp file, if created, SHALL be deleted before falling through.

**Outcome 5 — `OFFLINE`:** An exception whose concrete runtime class is exactly `SocketException`, `UnknownHostException`, or `SocketTimeoutException` (or a subclass thereof) is thrown at any point during the lookup's network interaction — whether by the OkHttp `Call.execute()` invocation itself (transport-level failure before a response arrives), during `response.body().byteStream()` read, during the tmp-file copy loop (network read failure mid-stream), or during `response.body().string()` on 404-body classification. This enumeration SHALL match the existing `submitAndPoll` `.exceptionally(ex -> ...)` handler's `isConnectivityError` check exactly — no broader, no narrower.

Action: the lookup SHALL propagate the raw throwable via `future.completeExceptionally(rawThrowable)` — it SHALL NOT wrap the exception in `CompletionException`, `TtsJobException`, `RuntimeException`, or any other adapter. Any partially-written tmp file SHALL be deleted before propagation. The existing `.exceptionally(...)` handler peels one level via `ex.getCause()` and one more via `cause.getCause()`; unwrapped propagation preserves that handler's behavior unchanged and routes the request through the existing offline-queue enqueue path.

**Plain-IOException clarification:** A plain `IOException` whose concrete runtime class is neither `SocketException`, `UnknownHostException`, `SocketTimeoutException`, nor a subclass thereof (e.g. `java.io.EOFException`, `okhttp3.internal.http2.StreamResetException`, `java.nio.charset.MalformedInputException`, or any future OkHttp-internal IOException subtype that does NOT extend one of the three connectivity types) SHALL be classified as `MISS_MALFORMED`, NOT as `OFFLINE`. Action: the client catches it, deletes any tmp file it created, logs `MISS_MALFORMED` at WARN with the concrete class name + message, and falls through to `submitJob(text, chapterUrl)`. Rationale: downstream `submitAndPoll` recognizes only the three connectivity subtypes; propagating a plain `IOException` upward would fail the `isConnectivityError` check and route what should be a "treat as miss and retry via on-demand" into a generic exception surface, which is the wrong user-visible behavior.

This two-rule split (connectivity subtypes → `OFFLINE`; all other IOException subtypes → `MISS_MALFORMED`) is exhaustive across the whole lookup method. No `IOException` escapes through any other outcome bucket, including mid-stream failures after headers validated as `HIT`-eligible.

#### Scenario: HIT — 200 with audio/ogg body streams to cache; no on-demand submission

- **WHEN** `GET /api/tts/prerendered-audio?chapter_url=...` returns HTTP 200 with `Content-Type: audio/ogg` and a non-empty body
- **THEN** the client streams the body to `{cacheDir}/{idempotencyKey}.opus.tmp`, calls `audioCacheManager.storeAudio(idempotencyKey, tmpFile)`, completes the `CompletableFuture<File>` with the stored file, and makes NO `POST /api/tts/jobs` request

#### Scenario: HIT — Content-Type with charset suffix is tolerated

- **WHEN** 200 response has `Content-Type: audio/ogg; codecs=opus` or `Content-Type: AUDIO/OGG`
- **THEN** the client treats the response as a `HIT` (case-insensitive `startsWith("audio/ogg")` match)

#### Scenario: MISS_NO_DOCUMENT — 404 with chapter_not_found falls through at INFO

- **WHEN** lookup returns HTTP 404 with body `{"error":"chapter_not_found"}`
- **THEN** the client logs the miss at INFO, calls `submitJob(text, chapterUrl)`, and the rest of the on-demand flow (`pollUntilTerminal`, `downloadAudio`) proceeds unchanged

#### Scenario: MISS_FILE_MISSING — 404 with audio_file_missing falls through at WARN

- **WHEN** lookup returns HTTP 404 with body `{"error":"audio_file_missing"}`
- **THEN** the client logs the miss at WARN, calls `submitJob(text, chapterUrl)`, and the rest of the on-demand flow proceeds unchanged

#### Scenario: MISS_MALFORMED — 200 with wrong Content-Type falls through

- **WHEN** lookup returns HTTP 200 with `Content-Type: text/html` (or any non-`audio/ogg` type)
- **THEN** the client logs MISS_MALFORMED at WARN with the observed status and a body excerpt, does NOT stream the body, does NOT write a tmp file, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: MISS_MALFORMED — 200 with audio/ogg but zero-byte body falls through

- **WHEN** lookup returns HTTP 200 with `Content-Type: audio/ogg` and the streamed body yields 0 bytes
- **THEN** the client deletes the 0-byte tmp file, logs MISS_MALFORMED at WARN, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: MISS_MALFORMED — null response body on 200 falls through

- **WHEN** lookup returns HTTP 200 with `Content-Type: audio/ogg` but `response.body()` is null
- **THEN** the client does NOT dereference the body, logs MISS_MALFORMED at WARN, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: MISS_MALFORMED — HTTP 400 falls through

- **WHEN** lookup returns HTTP 400 (backend rejected the `chapter_url` parameter)
- **THEN** the client logs MISS_MALFORMED at WARN with status and body excerpt, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: MISS_MALFORMED — HTTP 429 does not participate in Retry-After loops

- **WHEN** lookup returns HTTP 429 (with or without a `Retry-After` header)
- **THEN** the client logs MISS_MALFORMED at WARN and falls through to `submitJob(text, chapterUrl)` immediately — it does NOT sleep for `Retry-After`, does NOT retry the lookup, and does NOT propagate the 429 upstream

#### Scenario: MISS_MALFORMED — HTTP 5xx falls through

- **WHEN** lookup returns HTTP 500, 502, 503, or 504
- **THEN** the client logs MISS_MALFORMED at WARN with status and body excerpt, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: MISS_MALFORMED — 404 with unrecognized body falls through

- **WHEN** lookup returns HTTP 404 with a body that contains neither `"chapter_not_found"` nor `"audio_file_missing"` (e.g. empty body, HTML error page, `{"error":"unknown"}`)
- **THEN** the client logs MISS_MALFORMED at WARN with a body excerpt, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: MISS_MALFORMED — unexpected Throwable during response handling falls through

- **WHEN** a non-IO `Throwable` (e.g. `IllegalStateException`, `NullPointerException`) is thrown during header read, body-stream open, or body substring check for a non-2xx response
- **THEN** the client catches it, deletes any tmp file it created, logs MISS_MALFORMED at WARN with the exception class and message, and falls through to `submitJob(text, chapterUrl)`

#### Scenario: OFFLINE — connectivity-subtype exception propagates raw to offline-queue enqueue

- **WHEN** OkHttp's `Call.execute()` for the lookup (or a subsequent body read) throws a `SocketException`, `UnknownHostException`, or `SocketTimeoutException`
- **THEN** the client propagates the raw exception via `future.completeExceptionally(rawThrowable)` without wrapping, the existing `submitAndPoll` `.exceptionally(ex -> ...)` handler's `isConnectivityError` check matches, and the request is enqueued via `offlineQueue.enqueue(...)` exactly as if the on-demand `POST /api/tts/jobs` had thrown the same exception

#### Scenario: MISS_MALFORMED — plain IOException (non-connectivity subtype) falls through

- **WHEN** the lookup throws a plain `IOException` whose runtime class is NOT `SocketException`, `UnknownHostException`, or `SocketTimeoutException` (e.g. `EOFException`, `StreamResetException`)
- **THEN** the client catches it, deletes any tmp file it created, logs `MISS_MALFORMED` at WARN with the exception's concrete class name + message, and falls through to `submitJob(text, chapterUrl)` — the exception is NOT propagated upward and does NOT reach the `isConnectivityError` check

### Requirement: Pre-rendered lookup cancellation semantics

If the caller cancels the `CompletableFuture<File>` returned by `submitAndPoll(text, chapterUrl)` while the pre-rendered lookup is in flight (before a terminal outcome has been reached), the lookup SHALL honor the cancellation and SHALL NOT fall through to `submitJob(text, chapterUrl)`. "In flight" covers the full span from the pre-lookup connectivity check through the final `audioCacheManager.storeAudio(...)` call or miss-classification branch.

Concretely:
- At every loop iteration of the tmp-file copy loop (per 8192-byte chunk), the lookup SHALL check `future.isCancelled()`. On cancellation: delete the tmp file, close the response body, and return without completing the future (it's already cancelled) and without calling `submitJob`.
- After receiving the HTTP response but before classifying it (e.g. while reading the body for 404 substring match), the lookup SHALL check `future.isCancelled()` before spending further I/O. On cancellation: close the response body and return without calling `submitJob`.
- If cancellation is detected AFTER the lookup has already classified as `MISS_*` but BEFORE the on-demand fall-through has issued `submitJob`, the client SHALL NOT issue `submitJob`. The cancellation wins.
- Cancellation during an `OFFLINE` outcome terminates the exceptional completion path — the offline-queue enqueue in the downstream `.exceptionally(...)` handler is not reached because the future is already cancelled and `completeExceptionally` on a cancelled future is a no-op. This matches the existing on-demand cancellation semantics and requires no new code in the downstream handler.

This requirement closes the ambiguity that a canceled lookup might otherwise silently trigger an on-demand job that the user no longer wants (wasting backend queue slots and possibly presenting stale audio when playback has moved on).

#### Scenario: Cancellation during body stream aborts lookup and does not fall through

- **WHEN** `submitAndPoll(...)` is called, the lookup's tmp-file copy loop has copied 2 chunks, and the caller cancels the returned future
- **THEN** on the next loop iteration the client observes `future.isCancelled() == true`, deletes the tmp file, closes the response body, and returns — no `submitJob` call is issued

#### Scenario: Cancellation after MISS classification but before fall-through aborts fall-through

- **WHEN** the lookup has just classified the response as `MISS_NO_DOCUMENT` and is about to call `submitJob(text, chapterUrl)`, and the caller cancels the returned future in that instant
- **THEN** the client observes the cancellation and does NOT call `submitJob` — the cancelled future remains cancelled, no on-demand job is ever submitted

### Requirement: Pre-rendered lookup preserves on-demand path invariants

The pre-rendered lookup SHALL NOT modify the observable contract of the on-demand `submitJob → pollUntilTerminal → downloadAudio` chain or the offline-queue enqueue path. Specifically:
- The `idempotencyKey` SHALL remain `buildIdempotencyKey(chapterUrl, text, VOICE)` for both legs; a pre-rendered HIT and an on-demand success SHALL store audio at the same cache slot.
- `TtsJobException`, `TtsOfflineEnqueuedException`, and `TtsQueueFullException` SHALL continue to surface to callers unchanged from the on-demand and offline-queue paths.
- `activeJobIds` SHALL only track jobs for which a `POST /api/tts/jobs` has actually been issued; a pre-rendered HIT SHALL NOT add to `activeJobIds`.
- Cancellation (`cancelActiveJobs()`) SHALL continue to cancel only entries in `activeJobIds`; a pre-rendered HIT in flight SHALL be cancellable via `CompletableFuture.cancel(true)` on the returned future but SHALL NOT call `DELETE /api/tts/jobs/{id}`.

#### Scenario: HIT and on-demand success write to the same cache slot

- **WHEN** a chapter is fetched once and gets a pre-rendered `HIT`, then the cache entry is manually deleted, then the same chapter is fetched again and gets `MISS_NO_DOCUMENT` followed by a successful `POST /api/tts/jobs` + download
- **THEN** both completions store the audio at `{cacheDir}/{idempotencyKey}.opus` (same path)

#### Scenario: Cancellation of a HIT-in-flight does not hit /api/tts/jobs DELETE

- **WHEN** `submitAndPoll(...)` is called, the pre-rendered lookup is mid-stream (body being read), and the caller cancels the returned future
- **THEN** the tmp file is deleted and NO `DELETE /api/tts/jobs/{id}` request is issued (the lookup never entered `activeJobIds`)

#### Scenario: activeJobIds excludes pre-rendered hits

- **WHEN** `submitAndPoll(...)` completes via a pre-rendered `HIT`
- **THEN** `activeJobIds` is empty immediately before and immediately after the call for that chapter (no transient entry)
