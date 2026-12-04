## MODIFIED Requirements

### Requirement: Submit TTS job
The system SHALL submit chapter text to the TTS backend via POST /api/tts/jobs with the chapter text, voice identifier, and idempotency key. The idempotency key SHALL be computed as `sha256(normalizeUrl(chapterUrl) + "|" + sha256(text) + "|" + voice)`. URL normalization SHALL lowercase the host, strip trailing slashes, and sort query parameters. The request body SHALL be gzip-compressed with Content-Encoding: gzip header. The raw text size SHALL be checked against a 500 KB pre-compression limit before submission.

#### Scenario: Successful job submission
- **WHEN** an explicit job-producing caller submits a chapter with text under 500 KB
- **THEN** system POSTs to /api/tts/jobs with gzip-compressed body, idempotency key, and voice parameter, and receives a 201 response with job_id and status "queued"

#### Scenario: Job reuse via idempotency
- **WHEN** system submits a job with an idempotency key matching an existing server-side job
- **THEN** server returns 200 with the existing job's details, and system reuses that job_id for polling

#### Scenario: Chapter text exceeds 500 KB
- **WHEN** raw chapter text exceeds 500 KB pre-compression
- **THEN** system rejects the submission locally without making a network call and displays "Chapter too long for server TTS — use Voice Aloud Reader"

#### Scenario: Server overloaded (503)
- **WHEN** POST /api/tts/jobs returns 503
- **THEN** system treats as terminal failure and suggests Voice Aloud Reader fallback

#### Scenario: Payload too large (413)
- **WHEN** POST /api/tts/jobs returns 413
- **THEN** system treats as terminal failure and displays size error to user

### Requirement: Server health check
The system SHALL expose a `checkHealth()` method that checks server availability via GET /api/health with soft-fail and 2 retries (2-second backoff). This method is NOT called in the Play flow path; `fetchPrerenderedAudio()` uses `TtsOfflineQueue.getConnectivityState()` (a volatile read) before its lookup. `checkHealth()` remains available for other callers (e.g., settings validation and diagnostics).

#### Scenario: Server healthy with s1-mini available
- **WHEN** /health returns 200 with s1_mini: "available"
- **THEN** explicit job-producing callers may submit jobs through the existing submission API

#### Scenario: Server healthy but s1-mini unavailable
- **WHEN** /health returns 200 with s1_mini: "unavailable"
- **THEN** callers that use the availability result may suggest Voice Aloud Reader fallback

#### Scenario: Server unreachable
- **WHEN** /health fails or times out after 3 attempts (initial + 2 retries)
- **THEN** callers that use the health result declare the server unreachable and may suggest Voice Aloud Reader fallback

### Requirement: Pre-rendered audio lookup fast path

The TtsJobClient.fetchPrerenderedAudio(text, chapterUrl) method SHALL issue exactly one pre-rendered audio lookup when the offline-queue connectivity state returned by TtsOfflineQueue.getConnectivityState() is CONNECTED.

If connectivity is not CONNECTED, fetchPrerenderedAudio SHALL complete with TtsNotReadyException without a lookup or offline-queue write. A Play miss SHALL NOT call submitJob(text, chapterUrl), poll a job, or enqueue chapter text. Local-cache probing via AudioCacheManager.has(...) remains the responsibility of upstream callers (e.g. ReaderFragment); fetchPrerenderedAudio SHALL NOT introduce a new cache check.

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

**Outcome 1 — `HIT`:** HTTP 200 AND `Content-Type` header is non-null AND its lowercase value starts with `audio/ogg` AND `response.body()` is non-null AND the streamed body writes ≥ 1 byte to the tmp file. Action: stream the body to `new File(cacheDir, idempotencyKey + ".opus.tmp")` in 8192-byte chunks; on success call `audioCacheManager.storeAudio(idempotencyKey, outFile)`; complete `CompletableFuture<File>` with the resulting stored file. The client SHALL NOT call `submitJob(text, chapterUrl)` on `HIT`. No `activeJobIds` entry, no `pollUntilTerminal`, no cancel call.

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
- **THEN** the client streams the body to `{cacheDir}/{idempotencyKey}.opus.tmp`, calls `audioCacheManager.storeAudio(idempotencyKey, tmpFile)`, completes the `CompletableFuture<File>` with the stored file, and makes NO `POST /api/tts/jobs` request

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
- At every loop iteration of the tmp-file copy loop (per 8192-byte chunk), the lookup SHALL check `future.isCancelled()`. On cancellation: delete the tmp file, close the response body, and return without completing the future (it's already cancelled) and without calling `submitJob`.
- After the copy loop reaches EOF and its streams close, and immediately before cache storage, the lookup SHALL check cancellation. If cancelled, it SHALL delete the tmp file and return without calling `audioCacheManager.storeAudio(...)`.
- The cache-store and successful future-completion boundary SHALL be serialized with cancellation. If `cancel()` succeeds before that boundary, no cache entry SHALL be written. If cache storage and future completion win first, a later `cancel()` SHALL return false because the future is complete. If storage succeeds but future completion does not, the client SHALL remove the stored entry through a cache-consistent `AudioCacheManager` operation before returning, so neither a temporary nor a stored file is left by a cancelled lookup.
- After receiving the HTTP response but before classifying it (e.g. while reading the body for 404 substring match), the lookup SHALL check `future.isCancelled()` before spending further I/O. On cancellation: close the response body and return without calling `submitJob`.
- If cancellation is detected AFTER the lookup has classified a MISS_* but BEFORE its not-ready completion, the future SHALL remain cancelled and the client SHALL NOT submit, poll, enqueue, or retry.
- Cancellation during an OFFLINE outcome SHALL leave the future cancelled; the pre-render-only path has no offline-queue completion handler.

This requirement ensures a cancelled Play lookup cannot start synthesis, write a queued chapter, or present stale audio after playback has moved on. A cancelled Play lookup remains cancelled and delivers no completion value or error to ReaderFragment. The lookup does not transfer cancellation to an explicit job producer or offline-queue callback.

#### Scenario: Cancellation during body stream aborts lookup

- **WHEN** `fetchPrerenderedAudio(...)` is called, the lookup's tmp-file copy loop has copied 2 chunks, and the caller cancels the returned future
- **THEN** on the next loop iteration the client observes `future.isCancelled() == true`, deletes the tmp file, closes the response body, and returns — no `submitJob` call is issued

#### Scenario: Cancellation after MISS classification remains final

- **WHEN** the lookup has classified the response as MISS_NO_DOCUMENT and the caller cancels before the not-ready future completes
- **THEN** the client observes cancellation, leaves the future cancelled, and performs no job submission, polling, enqueue, or retry

#### Scenario: Cancellation after copy and before cache commit

- **WHEN** the response body copy reaches EOF and the caller cancels before the cache-store boundary
- **THEN** cancellation wins before cache commit, the tmp file is deleted, no cache entry is written, and the future remains cancelled

#### Scenario: Cancellation after cache storage but before future completion

- **WHEN** cache storage succeeds but the caller cancels before the future completion boundary
- **THEN** the cancellation remains final and the client removes the stored file and matching metadata/accounting through `AudioCacheManager.removeAudio()`

#### Scenario: Cache commit completes before cancellation

- **WHEN** cache storage and successful future completion finish before the caller cancels
- **THEN** the future completes with the stored file and the later cancellation does not cancel it

### Requirement: Pre-rendered lookup preserves on-demand path invariants

The pre-rendered lookup SHALL NOT modify the observable contract of the on-demand `submitJob → pollUntilTerminal → downloadAudio` chain or the offline-queue enqueue path. Specifically:
- The pre-rendered Play lookup SHALL use the idempotency key computed by its caller for cache storage; explicit job producers SHALL continue to pass their existing key through submitJob.
- TtsJobException SHALL continue to surface from explicit job, polling, download, and cache-store failures; TtsNotReadyException SHALL represent only Play offline and pre-render lookup outcomes.
- `activeJobIds` SHALL only track jobs for which a `POST /api/tts/jobs` has actually been issued; a pre-rendered HIT SHALL NOT add to `activeJobIds`.
- Cancellation (`cancelActiveJobs()`) SHALL continue to cancel only entries in `activeJobIds`; a pre-rendered HIT in flight SHALL be cancellable via `CompletableFuture.cancel(true)` on the returned future but SHALL NOT call `DELETE /api/tts/jobs/{id}`.

#### Scenario: Cancellation of a HIT-in-flight does not hit /api/tts/jobs DELETE

- **WHEN** `fetchPrerenderedAudio(...)` is called, the pre-rendered lookup is mid-stream (body being read), and the caller cancels the returned future
- **THEN** the tmp file is deleted and NO `DELETE /api/tts/jobs/{id}` request is issued (the lookup never entered `activeJobIds`)

#### Scenario: activeJobIds excludes pre-rendered hits

- **WHEN** `fetchPrerenderedAudio(...)` completes via a pre-rendered `HIT`
- **THEN** `activeJobIds` is empty immediately before and immediately after the call for that chapter (no transient entry)

#### Scenario: Explicit job API remains available to prefetch
- **WHEN** ChapterPrefetcher invokes the explicit submit, poll, and download APIs
- **THEN** those operations remain independent of the pre-render-only Play lookup

## Corrections to approved artifacts

- Sealed artifact: Design/design.md
  Incorrect statement: A hit retains the existing cache-store and future-completion behavior.
  Corrected statement: An uncancelled successful hit retains the existing cache-store and future-completion behavior; for an in-flight hit, cache storage and successful future completion are serialized with cancellation, cancellation that wins before that boundary prevents a cache write, and if cache storage succeeds without future completion the client removes the stored entry through a cache-consistent operation before returning.

## REMOVED Requirements

### Requirement: Connectivity-aware submit routing

<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":"Connected — lookup fires before on-demand submission"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":"Offline — pre-rendered lookup does not fire"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_NO_DOCUMENT — 404 with chapter_not_found falls through at INFO"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_FILE_MISSING — 404 with audio_file_missing falls through at WARN"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — 200 with wrong Content-Type falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — 200 with audio/ogg but zero-byte body falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — null response body on 200 falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — HTTP 400 falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — HTTP 5xx falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — 404 with unrecognized body falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — unexpected Throwable during response handling falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"OFFLINE — connectivity-subtype exception propagates raw to offline-queue enqueue"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — plain IOException (non-connectivity subtype) falls through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":"Cancellation during body stream aborts lookup and does not fall through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":"Cancellation after MISS classification but before fall-through aborts fall-through"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Pre-rendered lookup preserves on-demand path invariants","scenario":"HIT and on-demand success write to the same cache slot"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Submit TTS job","scenario":"Successful job submission","sentence":"- **WHEN** user initiates S1-mini TTS for a chapter with text under 500 KB","replacement":"- **WHEN** an explicit job-producing caller submits a chapter with text under 500 KB"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":null,"sentence":"The `TtsJobClient.submitAndPoll(String text, String chapterUrl)` method SHALL issue a pre-rendered audio lookup as its first network call whenever the offline-queue connectivity state returned by `TtsOfflineQueue.getConnectivityState()` is `CONNECTED`.","replacement":"The TtsJobClient.fetchPrerenderedAudio(text, chapterUrl) method SHALL issue exactly one pre-rendered audio lookup when the offline-queue connectivity state returned by TtsOfflineQueue.getConnectivityState() is CONNECTED."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":null,"sentence":"The offline-queue short-circuit (`connState != CONNECTED → enqueueOffline(...)`) SHALL run BEFORE the pre-rendered lookup.","replacement":"If connectivity is not CONNECTED, fetchPrerenderedAudio SHALL complete with TtsNotReadyException without a lookup or offline-queue write."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":null,"sentence":"The pre-rendered lookup SHALL run BEFORE any call to `submitJob(text, chapterUrl)`.","replacement":"A Play miss SHALL NOT call submitJob(text, chapterUrl), poll a job, or enqueue chapter text."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":null,"sentence":"Local-cache probing via `AudioCacheManager.has(...)` is the responsibility of upstream callers (e.g. `ReaderFragment`) and is outside this requirement — `submitAndPoll` SHALL NOT introduce a new `AudioCacheManager.has` check.","replacement":"remains the responsibility of upstream callers (e.g. ReaderFragment); fetchPrerenderedAudio SHALL NOT introduce a new cache check."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered audio lookup fast path","scenario":"chapter_url is encoded with URLEncoder.encode and UTF-8","sentence":"- **WHEN** `chapterUrl = \"https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement\"` is passed to `submitAndPoll(...)`","replacement":"- **WHEN** `chapterUrl = \"https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement\"` is passed to `fetchPrerenderedAudio(...)`"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"**Outcome 2 — `MISS_NO_DOCUMENT`:** HTTP 404 AND the ordering rule above picks this branch.","replacement":"**Outcome 2 — MISS_NO_DOCUMENT: HTTP 404 AND the ordering rule above picks this branch."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Action: log at INFO (`\"prerender MISS_NO_DOCUMENT for <chapterUrl>\"`); fall through to `submitJob(text, chapterUrl)` unchanged.","replacement":"Action: log at INFO for the chapter URL and complete with TtsNotReadyException without submitting, polling, enqueueing, or retrying."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"**Outcome 3 — `MISS_FILE_MISSING`:** HTTP 404 AND the ordering rule above picks this branch.","replacement":"**Outcome 3 — MISS_FILE_MISSING: HTTP 404 AND the ordering rule above picks this branch."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Action: log at WARN (`\"prerender MISS_FILE_MISSING for <chapterUrl>\"`); fall through to `submitJob(text, chapterUrl)` unchanged.","replacement":"Action: log at WARN for the chapter URL and complete with TtsNotReadyException without submitting, polling, enqueueing, or retrying."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"**Outcome 4 — `MISS_MALFORMED`:** Any of the following conditions.","replacement":"**Outcome 4 — MISS_MALFORMED: Any of the following conditions."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Action: log at WARN with HTTP status code and first 256 chars of response body (or exception class + message, as applicable); fall through to `submitJob(text, chapterUrl)` unchanged.","replacement":"Action: log at WARN with HTTP status code and first 256 chars of response body (or exception class + message, as applicable), delete any temporary file, and complete with TtsNotReadyException without submitting, polling, enqueueing, or retrying."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"- The tmp file SHALL be deleted before falling through.","replacement":"- The tmp file SHALL be deleted before completing with TtsNotReadyException."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"**Outcome 5 — `OFFLINE`:** An exception whose concrete runtime class is exactly `SocketException`, `UnknownHostException`, or `SocketTimeoutException` (or a subclass thereof) is thrown at any point during the lookup's network interaction — whether by the OkHttp `Call.execute()` invocation itself (transport-level failure before a response arrives), during `response.body().byteStream()` read, during the tmp-file copy loop (network read failure mid-stream), or during `response.body().string()` on 404-body classification.","replacement":"**Outcome 5 — OFFLINE: A SocketException, UnknownHostException, SocketTimeoutException, or subclass is thrown during the lookup request or response-body read."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"This enumeration SHALL match the existing `submitAndPoll` `.exceptionally(ex -> ...)` handler's `isConnectivityError` check exactly — no broader, no narrower.","replacement":"This enumeration SHALL cover connectivity failures from the lookup request and response-body read."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Action: the lookup SHALL propagate the raw throwable via `future.completeExceptionally(rawThrowable)` — it SHALL NOT wrap the exception in `CompletionException`, `TtsJobException`, `RuntimeException`, or any other adapter.","replacement":"It SHALL NOT propagate the raw connectivity exception to a handler that writes to the offline queue."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Any partially-written tmp file SHALL be deleted before propagation.","replacement":"Action: the lookup SHALL delete any partially-written tmp file and complete with TtsNotReadyException."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"The existing `.exceptionally(...)` handler peels one level via `ex.getCause()` and one more via `cause.getCause()`; unwrapped propagation preserves that handler's behavior unchanged and routes the request through the existing offline-queue enqueue path.","replacement":"Lookup failures never enter the explicit submission or offline-queue error handlers."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"**Plain-IOException clarification:** A plain `IOException` whose concrete runtime class is neither `SocketException`, `UnknownHostException`, `SocketTimeoutException`, nor a subclass thereof (e.g. `java.io.EOFException`, `okhttp3.internal.http2.StreamResetException`, `java.nio.charset.MalformedInputException`, or any future OkHttp-internal IOException subtype that does NOT extend one of the three connectivity types) SHALL be classified as `MISS_MALFORMED`, NOT as `OFFLINE`.","replacement":"**Plain-IOException clarification:** A plain IOException whose concrete runtime class is neither SocketException, UnknownHostException, SocketTimeoutException, nor a subclass thereof (e.g. EOFException, StreamResetException, or MalformedInputException) SHALL be classified as MISS_MALFORMED, NOT as OFFLINE."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Action: the client catches it, deletes any tmp file it created, logs `MISS_MALFORMED` at WARN with the concrete class name + message, and falls through to `submitJob(text, chapterUrl)`.","replacement":"The client SHALL delete any temporary file, log MISS_MALFORMED at WARN with the concrete class and message, and complete with TtsNotReadyException."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"Rationale: downstream `submitAndPoll` recognizes only the three connectivity subtypes; propagating a plain `IOException` upward would fail the `isConnectivityError` check and route what should be a \"treat as miss and retry via on-demand\" into a generic exception surface, which is the wrong user-visible behavior.","replacement":"Plain I/O failures during lookup are not a reason for Play to create synthesis or queue work."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":"MISS_MALFORMED — HTTP 429 does not participate in Retry-After loops","sentence":"- **THEN** the client logs MISS_MALFORMED at WARN and falls through to `submitJob(text, chapterUrl)` immediately — it does NOT sleep for `Retry-After`, does NOT retry the lookup, and does NOT propagate the 429 upstream","replacement":"- **THEN** the client logs MISS_MALFORMED at WARN, completes with TtsNotReadyException, does NOT sleep for Retry-After, does NOT retry the lookup, and does NOT submit, poll, or enqueue"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"If the caller cancels the `CompletableFuture<File>` returned by `submitAndPoll(text, chapterUrl)` while the pre-rendered lookup is in flight (before a terminal outcome has been reached), the lookup SHALL honor the cancellation and SHALL NOT fall through to `submitJob(text, chapterUrl)`.","replacement":"If the caller cancels the CompletableFuture returned by fetchPrerenderedAudio(text, chapterUrl) while a pre-rendered lookup is in flight, the lookup SHALL honor cancellation and SHALL NOT submit a job, poll, enqueue chapter text, or retry."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"\"In flight\" covers the full span from the pre-lookup connectivity check through the final `audioCacheManager.storeAudio(...)` call or miss-classification branch.","replacement":"In flight covers the path from the connectivity check through the final cache store or miss classification."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- If cancellation is detected AFTER the lookup has already classified as `MISS_*` but BEFORE the on-demand fall-through has issued `submitJob`, the client SHALL NOT issue `submitJob`.","replacement":"- If cancellation is detected AFTER the lookup has classified a MISS_* but BEFORE its not-ready completion, the future SHALL remain cancelled and the client SHALL NOT submit, poll, enqueue, or retry."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- The cancellation wins.","replacement":"The lookup does not transfer cancellation to an explicit job producer or offline-queue callback."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- Cancellation during an `OFFLINE` outcome terminates the exceptional completion path — the offline-queue enqueue in the downstream `.exceptionally(...)` handler is not reached because the future is already cancelled and `completeExceptionally` on a cancelled future is a no-op.","replacement":"- Cancellation during an OFFLINE outcome SHALL leave the future cancelled; the pre-render-only path has no offline-queue completion handler."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"- This matches the existing on-demand cancellation semantics and requires no new code in the downstream handler.","replacement":"A cancelled Play lookup remains cancelled and delivers no completion value or error to ReaderFragment."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup cancellation semantics","scenario":null,"sentence":"This requirement closes the ambiguity that a canceled lookup might otherwise silently trigger an on-demand job that the user no longer wants (wasting backend queue slots and possibly presenting stale audio when playback has moved on).","replacement":"This requirement ensures a cancelled Play lookup cannot start synthesis, write a queued chapter, or present stale audio after playback has moved on."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup preserves on-demand path invariants","scenario":null,"sentence":"- The `idempotencyKey` SHALL remain `buildIdempotencyKey(chapterUrl, text, VOICE)` for both legs; a pre-rendered HIT and an on-demand success SHALL store audio at the same cache slot.","replacement":"- The pre-rendered Play lookup SHALL use the idempotency key computed by its caller for cache storage; explicit job producers SHALL continue to pass their existing key through submitJob."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup preserves on-demand path invariants","scenario":null,"sentence":"- `TtsJobException`, `TtsOfflineEnqueuedException`, and `TtsQueueFullException` SHALL continue to surface to callers unchanged from the on-demand and offline-queue paths.","replacement":"- TtsJobException SHALL continue to surface from explicit job, polling, download, and cache-store failures; TtsNotReadyException SHALL represent only Play offline and pre-render lookup outcomes."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup preserves on-demand path invariants","scenario":"Cancellation of a HIT-in-flight does not hit /api/tts/jobs DELETE","sentence":"- **WHEN** `submitAndPoll(...)` is called, the pre-rendered lookup is mid-stream (body being read), and the caller cancels the returned future","replacement":"- **WHEN** `fetchPrerenderedAudio(...)` is called, the pre-rendered lookup is mid-stream (body being read), and the caller cancels the returned future"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup preserves on-demand path invariants","scenario":"activeJobIds excludes pre-rendered hits","sentence":"- **WHEN** `submitAndPoll(...)` completes via a pre-rendered `HIT`","replacement":"- **WHEN** `fetchPrerenderedAudio(...)` completes via a pre-rendered `HIT`"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Server health check","scenario":null,"sentence":"This method is NOT called in the speak flow path — `submitAndPoll()` uses `getConnectivityState()` (a volatile read) instead.","replacement":"This method is NOT called in the Play flow path; `fetchPrerenderedAudio()` uses `TtsOfflineQueue.getConnectivityState()` (a volatile read) before its lookup."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Server health check","scenario":null,"sentence":"`checkHealth()` remains available for other callers (e.g., settings validation, diagnostics).","replacement":"`checkHealth()` remains available for other callers (e.g., settings validation and diagnostics)."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Server health check","scenario":"Server healthy with s1-mini available","sentence":"- **THEN** system proceeds with job submission","replacement":"- **THEN** explicit job-producing callers may submit jobs through the existing submission API"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Server health check","scenario":"Server healthy but s1-mini unavailable","sentence":"- **THEN** system suggests Voice Aloud Reader fallback","replacement":"- **THEN** callers that use the availability result may suggest Voice Aloud Reader fallback"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Server health check","scenario":"Server unreachable","sentence":"- **THEN** system declares server unreachable and suggests Voice Aloud Reader fallback","replacement":"- **THEN** callers that use the health result declare the server unreachable and may suggest Voice Aloud Reader fallback"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Pre-rendered lookup outcome taxonomy","scenario":null,"sentence":"- Any non-IO `Throwable` thrown during header reads, body-stream open, or JSON body substring check (e.g. `IllegalStateException`, `NullPointerException`).","replacement":"- Any non-IO `Throwable` thrown while constructing the lookup request or its `Call`, executing `Call.execute()`, reading headers, opening the body stream, or checking JSON body substrings (e.g. `IllegalStateException`, `NullPointerException`)."} -->
