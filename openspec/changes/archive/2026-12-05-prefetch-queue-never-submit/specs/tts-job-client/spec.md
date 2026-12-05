## ADDED Requirements

### Requirement: No TTS job submission path
The Android app SHALL have no code path that sends `POST /api/tts/jobs`, and `TtsJobClient` SHALL expose no method that creates a TTS job. New audio may be downloaded only through the existing pre-rendered-audio lookup. Status and audio reads for jobs submitted by earlier app versions remain owned by `TtsOfflineQueue` reconciliation and SHALL never create a replacement job.

#### Scenario: Prefetch requests existing audio
- **WHEN** `ChapterPrefetcher` has fetched next-chapter text and the cache misses
- **THEN** it uses the pre-rendered-audio lookup and makes no job POST, status poll, queue write, or retry

#### Scenario: No rendered audio is available
- **WHEN** the pre-rendered lookup misses, is offline, or fails
- **THEN** the client returns the existing not-ready result without submitting or polling a job

## MODIFIED Requirements

### Requirement: Server health check
The system SHALL expose a `checkHealth()` method that checks server availability via GET /api/health with soft-fail and 2 retries (2-second backoff). This method is NOT called in the Play flow path; `fetchPrerenderedAudio()` uses `TtsOfflineQueue.getConnectivityState()` (a volatile read) before its lookup. `checkHealth()` remains available for other callers (e.g., settings validation and diagnostics).

#### Scenario: Server healthy with s1-mini available
- **WHEN** /health returns 200 with s1_mini: "available"
- **THEN** health is reported to callers and no job submission is issued

#### Scenario: Server healthy but s1-mini unavailable
- **WHEN** /health returns 200 with s1_mini: "unavailable"
- **THEN** callers that use the availability result may suggest Voice Aloud Reader fallback

#### Scenario: Server unreachable
- **WHEN** /health fails or times out after 3 attempts (initial + 2 retries)
- **THEN** callers that use the health result declare the server unreachable and may suggest Voice Aloud Reader fallback

### Requirement: Cancel in-flight jobs
The system SHALL replay DELETE requests already persisted in `tts_pending_cancels.txt` by earlier app versions. A pre-rendered lookup SHALL be canceled locally and SHALL NOT issue DELETE /api/tts/jobs/{id}.

#### Scenario: DELETE fails on cancel
- **WHEN** a previously persisted cancellation is replayed and its DELETE request fails or times out
- **THEN** the system persists the job_id to tts_pending_cancels.txt with timestamp and attempt count for reconciliation on next launch

#### Scenario: Pending cancel reconciliation on startup
- **WHEN** TtsJobClient initializes and tts_pending_cancels.txt contains entries
- **THEN** system retries DELETE for each entry; removes on success or 404; evicts entries older than 24 hours or with 3+ failed attempts

### Requirement: Queue instance access
TtsJobClient SHALL expose getOfflineQueue() returning the TtsOfflineQueue instance (created eagerly in constructor, never null). This is the access path for ReaderFragment to call addStateListener(), removeStateListener(), and getState(), and to read connectivity state.

#### Scenario: Fragment accesses queue UI APIs
- **WHEN** ReaderFragment needs to register a state listener
- **THEN** it calls TtsJobClient.getInstance(context).getOfflineQueue().addStateListener(listener) and reads state or connectivity from that instance

### Requirement: Thread isolation
TtsJobClient SHALL use its scheduled executor for health and legacy cancellation work and a separate single-thread I/O executor for pre-rendered lookup and cache writes.

#### Scenario: Lookup does not block scheduled work
- **WHEN** a pre-rendered audio response is being written to cache
- **THEN** scheduled health or legacy cancellation work is not blocked by that cache write


### Requirement: Pre-rendered audio lookup fast path

The TtsJobClient.fetchPrerenderedAudio(text, chapterUrl) method SHALL issue exactly one pre-rendered audio lookup when the offline-queue connectivity state returned by TtsOfflineQueue.getConnectivityState() is CONNECTED.

If connectivity is not CONNECTED, fetchPrerenderedAudio SHALL complete with TtsNotReadyException without a lookup or offline-queue write. A Play miss SHALL NOT issue POST /api/tts/jobs, poll a job, or enqueue chapter text. Local-cache probing via AudioCacheManager.has(...) remains the responsibility of upstream callers (e.g. ReaderFragment); fetchPrerenderedAudio SHALL NOT introduce a new cache check.

The lookup URL SHALL be `serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url=" + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8)`. The `chapterUrl` value SHALL be passed through to `URLEncoder.encode` without trimming, lowercasing, normalization, or any other transformation — byte-equivalence with the render-daemon's stored `rendered_audio.chapter_url` key is the hit condition. The `android.net.Uri.encode` helper SHALL NOT be used for this parameter (it literal-encodes `+` in a way the backend does not expect).

The lookup SHALL use the shared `URLHandler.getClient()` OkHttp client with its default timeouts. No `.newBuilder()` timeout override SHALL be introduced.

#### Scenario: Connected — lookup checks only for rendered audio

- **WHEN** fetchPrerenderedAudio(text, chapterUrl) is invoked without cached audio and TtsOfflineQueue.getConnectivityState() returns CONNECTED
- **THEN** the client issues exactly one GET /api/tts/prerendered-audio?chapter_url=<encoded-url> and makes no POST /api/tts/jobs or status poll for Play

#### Scenario: Offline — pre-rendered lookup returns not ready

- **WHEN** fetchPrerenderedAudio(text, chapterUrl) is invoked and TtsOfflineQueue.getConnectivityState() returns anything other than CONNECTED
- **THEN** the client completes with TtsNotReadyException immediately, issues no GET /api/tts/prerendered-audio request, and issues no POST /api/tts/jobs, status poll, or offline-queue write

#### Scenario: chapter_url is encoded with URLEncoder.encode and UTF-8

- **WHEN** `chapterUrl = "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement"` is passed to `fetchPrerenderedAudio(...)`
- **THEN** the outgoing request URL is `<base>/api/tts/prerendered-audio?chapter_url=https%3A%2F%2Fwww.royalroad.com%2Ffiction%2F22518%2Fchrysalis%2Fchapter%2F2857408%2Fchapter-1709-judgement`

#### Scenario: Pre-rendered miss does not submit or poll
- **WHEN** a connected pre-rendered lookup returns any miss outcome
- **THEN** Play completes with TtsNotReadyException without a job POST, status poll, offline-queue write, or automatic retry

### Requirement: Pre-rendered lookup outcome taxonomy

The pre-rendered lookup SHALL terminate in exactly one of five mutually-exclusive outcomes. Each outcome SHALL dispatch as specified below. No additional outcome, bucket, or "else" branch SHALL exist — the enumeration is exhaustive over the `(HTTP status, body shape, exception type)` response space.

**Outcome 1 — `HIT`:** HTTP 200 AND `Content-Type` header is non-null AND its lowercase value starts with `audio/ogg` AND `response.body()` is non-null AND the streamed body writes ≥ 1 byte to the tmp file. Action: create a unique temporary file in `cacheDir` for this lookup (never the shared `{idempotencyKey}.opus.tmp` path), stream the body in 8192-byte chunks, and call `audioCacheManager.storeAudio(idempotencyKey, outFile)` on success. The lookup owns and deletes only its temporary file after the stream closes. Complete `CompletableFuture<File>` with the resulting stored file. A `HIT` SHALL NOT create a TTS job. The lookup SHALL NOT add job-tracking state, poll a job, or send a job cancellation request.

**404 body classification is checked in this exact order** (first matching branch wins; outcomes are mutually exclusive):
1. If the body contains the substring `"audio_file_missing"` → `MISS_FILE_MISSING` (Outcome 3).
2. Else if the body contains the substring `"chapter_not_found"` → `MISS_NO_DOCUMENT` (Outcome 2).
3. Else → `MISS_MALFORMED` (Outcome 4).

The `audio_file_missing` branch is checked FIRST because it is the operator-actionable state (NFS / storage divergence, WARN-worthy); a pathological body that contains both substrings is reported as `MISS_FILE_MISSING` so the operator signal wins. The backend does not produce such a body today, but the ordering rule removes the ambiguity.

**Outcome 2 — MISS_NO_DOCUMENT: HTTP 404 AND the ordering rule above picks this branch. Action: log at INFO for the chapter URL and complete with TtsNotReadyException without submitting, polling, enqueueing, or retrying.

**Outcome 3 — MISS_FILE_MISSING: HTTP 404 AND the ordering rule above picks this branch. Action: log at WARN for the chapter URL and complete with TtsNotReadyException without submitting, polling, enqueueing, or retrying.

**Outcome 4 — MISS_MALFORMED: Any of the following conditions. Action: log at WARN with HTTP status code and first 256 chars of response body (or exception class + message, as applicable), delete any temporary file, and complete with TtsNotReadyException without submitting, polling, enqueueing, or retrying. Specifically:
- HTTP 200 with a missing `Content-Type` header, a `Content-Type` whose lowercase value does not start with `audio/ogg`, or `response.body() == null`.
- HTTP 200 with body stream yielding zero bytes after the copy loop completes (`outFile.length() == 0`). The tmp file SHALL be deleted before completing with TtsNotReadyException.
- HTTP 404 with a body that contains neither `"chapter_not_found"` nor `"audio_file_missing"` (empty body, HTML page, unknown JSON shape, etc.).
- HTTP 400 (any body).
- HTTP 401, 403, 429, or any other 4xx other than 404 (any body).
- HTTP 3xx (any body).
- HTTP 5xx (any body).
- Any other HTTP status not enumerated above (e.g. 418).
- Any non-IO `Throwable` thrown while constructing the lookup request or its `Call`, executing `Call.execute()`, reading headers, opening the body stream, or checking JSON body substrings (e.g. `IllegalStateException`, `NullPointerException`). The tmp file, if created, SHALL be deleted before falling through.

**Outcome 5 — OFFLINE: A SocketException, UnknownHostException, SocketTimeoutException, or subclass is thrown during the lookup request or response-body read. This enumeration SHALL cover connectivity failures from the lookup request and response-body read.

Action: the lookup SHALL delete any partially-written tmp file and complete with TtsNotReadyException. It SHALL NOT propagate the raw connectivity exception to a handler that writes to the offline queue.

**Plain-IOException clarification:** A plain IOException whose concrete runtime class is neither SocketException, UnknownHostException, SocketTimeoutException, nor a subclass thereof (e.g. EOFException, StreamResetException, or MalformedInputException) SHALL be classified as MISS_MALFORMED, NOT as OFFLINE. The client SHALL delete any temporary file, log MISS_MALFORMED at WARN with the concrete class and message, and complete with TtsNotReadyException. Plain I/O failures during lookup are not a reason for Play to create synthesis or queue work. Lookup failures never enter the explicit submission or offline-queue error handlers.

This two-rule split (connectivity subtypes → `OFFLINE`; all other IOException subtypes → `MISS_MALFORMED`) is exhaustive across the whole lookup method. No `IOException` escapes through any other outcome bucket, including mid-stream failures after headers validated as `HIT`-eligible.

#### Scenario: HIT — 200 with audio/ogg body streams to cache; no on-demand submission

- **WHEN** `GET /api/tts/prerendered-audio?chapter_url=...` returns HTTP 200 with `Content-Type: audio/ogg` and a non-empty body
- **THEN** the client streams the body to a unique lookup-owned temporary file, calls `audioCacheManager.storeAudio(idempotencyKey, tmpFile)`, completes the `CompletableFuture<File>` with the stored file, and makes NO `POST /api/tts/jobs` request

#### Scenario: HIT — Content-Type with charset suffix is tolerated

- **WHEN** 200 response has `Content-Type: audio/ogg; codecs=opus` or `Content-Type: AUDIO/OGG`
- **THEN** the client treats the response as a `HIT` (case-insensitive `startsWith("audio/ogg")` match)

#### Scenario: MISS_NO_DOCUMENT — 404 with chapter_not_found returns not ready

- **WHEN** lookup returns HTTP 404 with body `{"error":"chapter_not_found"}`
- **THEN** the client logs the miss at INFO and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_FILE_MISSING — 404 with audio_file_missing returns not ready

- **WHEN** lookup returns HTTP 404 with body `{"error":"audio_file_missing"}`
- **THEN** the client logs the miss at WARN and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — 200 with wrong Content-Type returns not ready

- **WHEN** lookup returns HTTP 200 with `Content-Type: text/html` (or any non-`audio/ogg` type)
- **THEN** the client logs MISS_MALFORMED at WARN with the observed status and a body excerpt, does NOT stream the body, does NOT write a tmp file, and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — 200 with audio/ogg but zero-byte body returns not ready

- **WHEN** lookup returns HTTP 200 with `Content-Type: audio/ogg` and the streamed body yields 0 bytes
- **THEN** the client deletes the 0-byte tmp file, logs MISS_MALFORMED at WARN, and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — null response body on 200 returns not ready

- **WHEN** lookup returns HTTP 200 with `Content-Type: audio/ogg` but `response.body()` is null
- **THEN** the client does NOT dereference the body, logs MISS_MALFORMED at WARN, and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — HTTP 400 returns not ready

- **WHEN** lookup returns HTTP 400 (backend rejected the `chapter_url` parameter)
- **THEN** the client logs MISS_MALFORMED at WARN with status and body excerpt, and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — HTTP 429 does not participate in Retry-After loops

- **WHEN** lookup returns HTTP 429 (with or without a `Retry-After` header)
- **THEN** the client logs MISS_MALFORMED at WARN, completes with TtsNotReadyException, does NOT sleep for Retry-After, does NOT retry the lookup, and does NOT submit, poll, or enqueue

#### Scenario: MISS_MALFORMED — HTTP 5xx returns not ready

- **WHEN** lookup returns HTTP 500, 502, 503, or 504
- **THEN** the client logs MISS_MALFORMED at WARN with status and body excerpt, and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — 404 with unrecognized body returns not ready

- **WHEN** lookup returns HTTP 404 with a body that contains neither `"chapter_not_found"` nor `"audio_file_missing"` (e.g. empty body, HTML error page, `{"error":"unknown"}`)
- **THEN** the client logs MISS_MALFORMED at WARN with a body excerpt and completes with TtsNotReadyException without job submission, polling, enqueue, or retry

#### Scenario: MISS_MALFORMED — unexpected Throwable during response handling returns not ready

- **WHEN** a non-IO `Throwable` (e.g. `IllegalStateException`, `NullPointerException`) is thrown during header read, body-stream open, or body substring check for a non-2xx response
- **THEN** the client catches it, deletes any tmp file it created, logs MISS_MALFORMED at WARN with the exception class and message, and completes with TtsNotReadyException without job submission or enqueue

#### Scenario: MISS_MALFORMED — unexpected Throwable during request setup or execution returns not ready

- **WHEN** request construction, `Call` creation, or `Call.execute()` throws a non-IO `Throwable` before a response is available
- **THEN** the client catches it, deletes any tmp file it created, logs MISS_MALFORMED at WARN with the exception class and message, and completes with TtsNotReadyException without job submission or enqueue

#### Scenario: OFFLINE — connectivity-subtype exception returns not ready

- **WHEN** OkHttp's `Call.execute()` for the lookup (or a subsequent body read) throws a `SocketException`, `UnknownHostException`, or `SocketTimeoutException`
- **THEN** the client deletes any partial tmp file and completes with TtsNotReadyException without propagating the raw exception, enqueueing, or calling notifySubmitFailed

#### Scenario: MISS_MALFORMED — plain IOException (non-connectivity subtype) returns not ready

- **WHEN** the lookup throws a plain `IOException` whose runtime class is NOT `SocketException`, `UnknownHostException`, or `SocketTimeoutException` (e.g. `EOFException`, `StreamResetException`)
- **THEN** the client catches it, deletes any tmp file it created, logs MISS_MALFORMED at WARN with the exception's concrete class name and message, and completes with TtsNotReadyException without submitting a job

### Requirement: Pre-rendered lookup cancellation semantics

If the caller cancels the CompletableFuture returned by fetchPrerenderedAudio(text, chapterUrl) while a pre-rendered lookup is in flight, the lookup SHALL honor cancellation and SHALL NOT submit a job, poll, enqueue chapter text, or retry. In flight covers the path from the connectivity check through the final cache store or miss classification.

Concretely:
- At every loop iteration of the tmp-file copy loop (per 8192-byte chunk), the lookup SHALL check `future.isCancelled()`. On cancellation: delete its unique tmp file, close the response body, and return without completing the future (it's already cancelled) or making any job request.
- After the copy loop reaches EOF and its streams close, and immediately before cache storage, the lookup SHALL check cancellation. If cancellation is observed at this check, it SHALL delete its unique tmp file and return without calling `audioCacheManager.storeAudio(...)`.
- Cache storage and successful future completion are separate operations.
- If cancellation is observed at the pre-store check, no cache entry SHALL be written.
- If storage succeeds but future completion does not because cancellation wins, the future SHALL remain cancelled and the client SHALL call `AudioCacheManager.removeAudioIfCurrent(key, revision)` with the stored revision. Removal SHALL delete the stored file and matching metadata/accounting only if that exact revision remains current; otherwise the newer same-key entry SHALL remain untouched.
- If successful future completion wins first, a later `cancel()` SHALL return false because the future is complete.
- After receiving the HTTP response but before classifying it (e.g. while reading the body for 404 substring match), the lookup SHALL check `future.isCancelled()` before spending further I/O. On cancellation: close the response body and return without making a job request.
- If cancellation is detected AFTER the lookup has classified a MISS_* but BEFORE its not-ready completion, the future SHALL remain cancelled and the client SHALL NOT submit, poll, enqueue, or retry.
- Cancellation during an OFFLINE outcome SHALL leave the future cancelled; the pre-render-only path has no offline-queue completion handler. `cancelAll()` SHALL cancel tracked lookup futures without sweeping temporary files owned by other lookups or legacy in-flight reconciliation.

This requirement ensures a cancelled Play lookup cannot start synthesis, write a queued chapter, or present stale audio after playback has moved on. A cancelled Play lookup remains cancelled and delivers no completion value or error to ReaderFragment. The lookup does not transfer cancellation to an explicit job producer or offline-queue callback.

#### Scenario: Cancellation during body stream aborts lookup

- **WHEN** `fetchPrerenderedAudio(...)` is called, the lookup's tmp-file copy loop has copied 2 chunks, and the caller cancels the returned future
- **THEN** on the next loop iteration the client observes `future.isCancelled() == true`, deletes its unique tmp file, closes the response body, and returns — no job request is issued

#### Scenario: Cancellation after MISS classification remains final

- **WHEN** the lookup has classified the response as MISS_NO_DOCUMENT and the caller cancels before the not-ready future completes
- **THEN** the client observes cancellation, leaves the future cancelled, and performs no job submission, polling, enqueue, or retry

#### Scenario: Cancellation observed before cache storage

- **WHEN** the response body copy reaches EOF and the caller cancels before the final pre-store cancellation check
- **THEN** the lookup observes cancellation at that check, deletes the tmp file, writes no cache entry, and leaves the future cancelled

#### Scenario: Cancellation after cache storage but before future completion

- **WHEN** cache storage succeeds but the caller cancels before the future completion boundary
- **THEN** the future remains cancelled and the client calls `AudioCacheManager.removeAudioIfCurrent(key, revision)`; the stored file and matching metadata/accounting are removed only if that revision is still current, so a newer same-key entry is preserved

#### Scenario: Cache commit completes before cancellation

- **WHEN** cache storage and successful future completion finish before the caller cancels
- **THEN** the future completes with the stored file and the later cancellation does not cancel it

#### Scenario: Cancelled same-key lookup cannot remove newer audio

- **WHEN** lookup A stores audio for a key but is cancelled before its future completes, then lookup B stores and returns audio for the same key before A's cleanup runs
- **THEN** A's revision-conditional cleanup leaves B's audio bytes and metadata intact, and B's returned file remains available for playback

#### Scenario: cancelAll preserves another operation's temporary file

- **WHEN** `cancelAll()` runs while a temporary file is owned by a different lookup or legacy in-flight reconciliation
- **THEN** it cancels only its tracked futures and leaves the other operation's temporary file untouched


## REMOVED Requirements

### Requirement: Submit TTS job
### Requirement: Poll job status with exponential backoff
### Requirement: Download completed audio
### Requirement: Pre-rendered lookup preserves on-demand path invariants
<!-- archive-guard:removed-scenario-v1 {"requirement":"Cancel in-flight jobs","scenario":"User navigates away during polling"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Thread isolation","scenario":"Download does not block polling"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Server health check","scenario":"Server healthy with s1-mini available","sentence":"- **THEN** explicit job-producing callers may submit jobs through the existing submission API","replacement":"- **THEN** health is reported to callers and no job submission is issued"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cancel in-flight jobs","scenario":null,"sentence":"The system SHALL cancel in-flight jobs when the user navigates away or switches chapters.","replacement":"The system SHALL replay DELETE requests already persisted in `tts_pending_cancels.txt` by earlier app versions."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cancel in-flight jobs","scenario":null,"sentence":"Cancellation SHALL send DELETE /api/tts/jobs/{id} to stop server-side synthesis, interrupt the polling thread, and delete any partially downloaded audio file.","replacement":"A pre-rendered lookup SHALL be canceled locally and SHALL NOT issue DELETE /api/tts/jobs/{id}."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cancel in-flight jobs","scenario":"DELETE fails on cancel","sentence":"- **WHEN** DELETE request fails or times out during cancellation","replacement":"- **WHEN** a previously persisted cancellation is replayed and its DELETE request fails or times out"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cancel in-flight jobs","scenario":"DELETE fails on cancel","sentence":"- **THEN** system persists the job_id to tts_pending_cancels.txt with timestamp and attempt count for reconciliation on next launch","replacement":"- **THEN** the system persists the job_id to tts_pending_cancels.txt with timestamp and attempt count for reconciliation on next launch"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Queue instance access","scenario":null,"sentence":"This is the access path for ReaderFragment to call addStateListener(), removeStateListener(), getState(), getQueuedCount().","replacement":"This is the access path for ReaderFragment to call addStateListener(), removeStateListener(), and getState(), and to read connectivity state."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Queue instance access","scenario":"Fragment accesses queue UI APIs","sentence":"- **THEN** it calls TtsJobClient.getInstance(context).getOfflineQueue().addStateListener(listener)","replacement":"- **THEN** it calls TtsJobClient.getInstance(context).getOfflineQueue().addStateListener(listener) and reads state or connectivity from that instance"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Thread isolation","scenario":null,"sentence":"TtsJobClient SHALL use a 2-thread ScheduledExecutorService for network polling and a separate single-thread ExecutorService for file I/O. Network polling SHALL NOT be blocked by disk writes.","replacement":"TtsJobClient SHALL use its scheduled executor for health and legacy cancellation work and a separate single-thread I/O executor for pre-rendered lookup and cache writes."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":null,"sentence":"A Play miss SHALL NOT call submitJob(text, chapterUrl), poll a job, or enqueue chapter text.","replacement":"A Play miss SHALL NOT issue POST /api/tts/jobs, poll a job, or enqueue chapter text."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Action: stream the body to `new File(cacheDir, idempotencyKey + \".opus.tmp\")` in 8192-byte chunks; on success call `audioCacheManager.storeAudio(idempotencyKey, outFile)`; complete `CompletableFuture<File>` with the resulting stored file.","replacement":"Action: create a unique temporary file in `cacheDir` for this lookup (never the shared `{idempotencyKey}.opus.tmp` path), stream the body in 8192-byte chunks, and call `audioCacheManager.storeAudio(idempotencyKey, outFile)` on success."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"The client SHALL NOT call `submitJob(text, chapterUrl)` on `HIT`.","replacement":"A `HIT` SHALL NOT create a TTS job."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"No `activeJobIds` entry, no `pollUntilTerminal`, no cancel call.","replacement":"The lookup SHALL NOT add job-tracking state, poll a job, or send a job cancellation request."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"HIT — 200 with audio/ogg body streams to cache; no on-demand submission","sentence":"- **THEN** the client streams the body to `{cacheDir}/{idempotencyKey}.opus.tmp`, calls `audioCacheManager.storeAudio(idempotencyKey, tmpFile)`, completes the `CompletableFuture<File>` with the stored file, and makes NO `POST /api/tts/jobs` request","replacement":"- **THEN** the client streams the body to a unique lookup-owned temporary file, calls `audioCacheManager.storeAudio(idempotencyKey, tmpFile)`, completes the `CompletableFuture<File>` with the stored file, and makes NO `POST /api/tts/jobs` request"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- On cancellation: delete the tmp file, close the response body, and return without completing the future (it's already cancelled) and without calling `submitJob`.","replacement":"- On cancellation: delete its unique tmp file, close the response body, and return without completing the future (it's already cancelled) or making any job request."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- If cancelled, it SHALL delete the tmp file and return without calling `audioCacheManager.storeAudio(...)`.","replacement":"- If cancellation is observed at this check, it SHALL delete its unique tmp file and return without calling `audioCacheManager.storeAudio(...)`."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- The cache-store and successful future-completion boundary SHALL be serialized with cancellation.","replacement":"- Cache storage and successful future completion are separate operations."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- If `cancel()` succeeds before that boundary, no cache entry SHALL be written.","replacement":"- If cancellation is observed at the pre-store check, no cache entry SHALL be written."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- If cache storage and future completion win first, a later `cancel()` SHALL return false because the future is complete.","replacement":"- If successful future completion wins first, a later `cancel()` SHALL return false because the future is complete."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- If storage succeeds but future completion does not, the client SHALL remove the stored entry through a cache-consistent `AudioCacheManager` operation before returning, so neither a temporary nor a stored file is left by a cancelled lookup.","replacement":"- If storage succeeds but future completion does not because cancellation wins, the future SHALL remain cancelled and the client SHALL call `AudioCacheManager.removeAudioIfCurrent(key, revision)` with the stored revision."} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":"Cancellation after copy and before cache commit"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- After receiving the HTTP response but before classifying it (e.g. while reading the body for 404 substring match), the lookup SHALL check `future.isCancelled()` before spending further I/O. On cancellation: close the response body and return without calling `submitJob`.","replacement":"- After receiving the HTTP response but before classifying it (e.g. while reading the body for 404 substring match), the lookup SHALL check `future.isCancelled()` before spending further I/O. On cancellation: close the response body and return without making a job request."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":"Cancellation during body stream aborts lookup","sentence":"- **THEN** on the next loop iteration the client observes `future.isCancelled() == true`, deletes the tmp file, closes the response body, and returns — no `submitJob` call is issued","replacement":"- **THEN** on the next loop iteration the client observes `future.isCancelled() == true`, deletes its unique tmp file, closes the response body, and returns — no job request is issued"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":"Cancellation after cache storage but before future completion","sentence":"- **THEN** the cancellation remains final and the client removes the stored file and matching metadata/accounting through `AudioCacheManager.removeAudio()`","replacement":"- **THEN** the future remains cancelled and the client calls `AudioCacheManager.removeAudioIfCurrent(key, revision)`; the stored file and matching metadata/accounting are removed only if that revision is still current, so a newer same-key entry is preserved"} -->
