# tts-job-client Specification

## Purpose
Defines requirements for the HTTP client module that communicates with the self-hosted TTS async job API, including job submission, status polling, audio download, cancellation, health checking, URL validation, threading, and UI safety.
## Requirements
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

### Requirement: Poll job status with exponential backoff
The system SHALL poll GET /api/tts/jobs/{id}/status with exponential backoff starting at 2 seconds, doubling each cycle, capped at 30 seconds. Polling SHALL continue until a terminal status is received or the 10-minute hard timeout expires. The /status endpoint is the authoritative source of job state.

#### Scenario: Job completes successfully
- **WHEN** /status returns status "completed"
- **THEN** system stops polling and proceeds to download audio

#### Scenario: Job fails
- **WHEN** /status returns status "failed" with error message
- **THEN** system stops polling, displays the error, and suggests Voice Aloud Reader fallback

#### Scenario: Hard timeout
- **WHEN** 10 minutes elapse from first poll without reaching a terminal status
- **THEN** system marks the job as timed out, stops polling, and suggests Voice Aloud Reader fallback

#### Scenario: Transient 5xx from /status
- **WHEN** /status returns 502, 503, or 504
- **THEN** system treats as retriable and continues polling with backoff; terminal after 5 consecutive such failures

#### Scenario: Rate limited (429) from /status
- **WHEN** /status returns 429
- **THEN** system honors Retry-After header if present, otherwise doubles current backoff delay

#### Scenario: Job not found (404) from /status
- **WHEN** /status returns 404
- **THEN** system treats as terminal (job gone/expired), stops polling, and suggests fallback

#### Scenario: Unknown status value
- **WHEN** /status returns 200 with a status value not in {queued, processing, completed, failed, canceled}
- **THEN** system treats as terminal failure, displays "Unexpected server response", and suggests Voice Aloud Reader fallback

### Requirement: Download completed audio
The system SHALL download audio from GET /api/tts/jobs/{id}/audio only after /status reports "completed". Audio SHALL be saved to the app's internal cache directory as `{idempotency_key}.opus`. The Content-Length header SHALL be used for progress tracking.

#### Scenario: Successful download
- **WHEN** /audio returns 200 with audio/opus stream
- **THEN** system streams audio to `getCacheDir()/tts_audio/{idempotency_key}.opus` and returns the file path

#### Scenario: Audio 404 after completed status (race condition)
- **WHEN** /status reports "completed" but /audio returns 404
- **THEN** system retries download up to 3 times with 2-second delay between attempts; if still 404, falls back to re-checking /status for authoritative state

#### Scenario: Audio expired (410)
- **WHEN** /audio returns 410
- **THEN** system treats as terminal, suggests re-submit or Voice Aloud Reader fallback

#### Scenario: Download routes through cache manager
- **WHEN** audio download completes successfully (file written to `.tmp`)
- **THEN** `AudioCacheManager.storeAudio(idempotencyKey, tmpFile)` is called instead of direct file rename; cache manager handles rename, metadata update, and eviction

#### Scenario: storeAudio rename failure during download
- **WHEN** `AudioCacheManager.storeAudio()` throws IOException (rename failed)
- **THEN** exception propagates through the existing download error path; tmpFile is cleaned up by the caller; future completes exceptionally with TtsJobException

### Requirement: Cancel in-flight jobs
The system SHALL cancel in-flight jobs when the user navigates away or switches chapters. Cancellation SHALL send DELETE /api/tts/jobs/{id} to stop server-side synthesis, interrupt the polling thread, and delete any partially downloaded audio file.

#### Scenario: User navigates away during polling
- **WHEN** user leaves the reader screen while a TTS job is polling
- **THEN** system cancels the CompletableFuture, sends DELETE to server with 3s timeout, and cleans up partial files

#### Scenario: DELETE fails on cancel
- **WHEN** DELETE request fails or times out during cancellation
- **THEN** system persists the job_id to tts_pending_cancels.txt with timestamp and attempt count for reconciliation on next launch

#### Scenario: Pending cancel reconciliation on startup
- **WHEN** TtsJobClient initializes and tts_pending_cancels.txt contains entries
- **THEN** system retries DELETE for each entry; removes on success or 404; evicts entries older than 24 hours or with 3+ failed attempts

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

### Requirement: Server URL configuration and validation
The system SHALL store the TTS server URL in SharedPreferences with default value `http://10.0.100.1:8880`. The URL SHALL be validated on save: it MUST be a valid URI with scheme (http or https), the host MUST resolve to a private IP (RFC 1918: 10.x.x.x, 172.16-31.x.x, 192.168.x.x) or localhost, and HTTPS SHALL NOT be downgraded to HTTP.

#### Scenario: Valid private URL accepted
- **WHEN** user enters `http://10.0.100.1:8880` in settings
- **THEN** system validates and persists the URL

#### Scenario: Public IP rejected
- **WHEN** user enters a URL with a public IP host
- **THEN** system rejects with error message and does not persist

#### Scenario: HTTPS downgrade rejected
- **WHEN** previously saved URL was HTTPS and user enters HTTP URL
- **THEN** system rejects the change with error message

#### Scenario: Malformed URL rejected
- **WHEN** user enters a string that is not a valid URI with scheme
- **THEN** system rejects with error message and does not persist

### Requirement: Queue lifecycle delegation
TtsJobClient SHALL expose startOfflineQueue(Context) and shutdownOfflineQueue() which delegate to TtsOfflineQueue.start() and shutdown(). cancelAll() SHALL NOT call shutdown — it only cancels active futures.

#### Scenario: cancelAll does not shutdown queue
- **WHEN** user navigates to next chapter and cancelAll() is called
- **THEN** active futures are cancelled but the offline queue continues monitoring connectivity

### Requirement: Queue instance access
TtsJobClient SHALL expose getOfflineQueue() returning the TtsOfflineQueue instance (created eagerly in constructor, never null). This is the access path for ReaderFragment to call addStateListener(), removeStateListener(), getState(), getQueuedCount().

#### Scenario: Fragment accesses queue UI APIs
- **WHEN** ReaderFragment needs to register a state listener
- **THEN** it calls TtsJobClient.getInstance(context).getOfflineQueue().addStateListener(listener)

### Requirement: Shared OkHttpClient
TtsJobClient SHALL obtain its OkHttpClient instance from a shared factory method extracted from URLHandler. TTS requests SHALL override per-request timeouts where needed (downloads may require longer read timeout).

#### Scenario: Client reuses connection pool
- **WHEN** TtsJobClient makes HTTP requests
- **THEN** requests use the same OkHttpClient and connection pool as URLHandler

### Requirement: Thread isolation
TtsJobClient SHALL use a 2-thread ScheduledExecutorService for network polling and a separate single-thread ExecutorService for file I/O. Network polling SHALL NOT be blocked by disk writes.

#### Scenario: Download does not block polling
- **WHEN** audio download is streaming to disk while another poll cycle is due
- **THEN** poll executes on the poll executor without waiting for download I/O to complete

### Requirement: UI thread safety
All CompletableFuture callbacks that mutate UI state SHALL use `.thenAcceptAsync(callback, ContextCompat.getMainExecutor(context))` to guarantee main-thread execution.

#### Scenario: UI update runs on main thread
- **WHEN** a TTS job completes and the callback updates the UI
- **THEN** the callback executes on the main thread via ContextCompat.getMainExecutor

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

