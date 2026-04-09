# tts-job-client Specification

## Purpose
Defines requirements for the HTTP client module that communicates with the self-hosted TTS async job API, including job submission, status polling, audio download, cancellation, health checking, URL validation, threading, and UI safety.
## Requirements
### Requirement: Submit TTS job
The system SHALL submit chapter text to the TTS backend via POST /api/tts/jobs with the chapter text, voice identifier, and idempotency key. The idempotency key SHALL be computed as `sha256(normalizeUrl(chapterUrl) + "|" + sha256(text) + "|" + voice)`. URL normalization SHALL lowercase the host, strip trailing slashes, and sort query parameters. The request body SHALL be gzip-compressed with Content-Encoding: gzip header. The raw text size SHALL be checked against a 500 KB pre-compression limit before submission.

#### Scenario: Successful job submission
- **WHEN** user initiates S1-mini TTS for a chapter with text under 500 KB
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
The system SHALL expose a `checkHealth()` method that checks server availability via GET /api/health with soft-fail and 2 retries (2-second backoff). This method is NOT called in the speak flow path — `submitAndPoll()` uses `getConnectivityState()` (a volatile read) instead. `checkHealth()` remains available for other callers (e.g., settings validation, diagnostics).

#### Scenario: Server healthy with s1-mini available
- **WHEN** /health returns 200 with s1_mini: "available"
- **THEN** system proceeds with job submission

#### Scenario: Server healthy but s1-mini unavailable
- **WHEN** /health returns 200 with s1_mini: "unavailable"
- **THEN** system suggests Voice Aloud Reader fallback

#### Scenario: Server unreachable
- **WHEN** /health fails or times out after 3 attempts (initial + 2 retries)
- **THEN** system declares server unreachable and suggests Voice Aloud Reader fallback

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

### Requirement: Connectivity-aware submit routing
submitAndPoll() SHALL check TtsOfflineQueue.getConnectivityState() before submitting. If state is not CONNECTED, the entry SHALL be enqueued to the offline queue instead of POSTing. If state IS CONNECTED and the POST fails with a **connection-level error** (IOException from OkHttp: connection refused, timeout, DNS failure — NOT HTTP error responses like 4xx/5xx), the entry SHALL be enqueued BEFORE calling notifySubmitFailed(). HTTP error responses (4xx, 5xx) are server-acknowledged failures — the entry is NOT enqueued, and the future completes exceptionally with the server error (existing error handling path). The enqueue result SHALL determine the CompletableFuture outcome: SUCCESS → TtsOfflineEnqueuedException, QUEUE_FULL → TtsQueueFullException, IO_ERROR → IOException.

#### Scenario: Submit while offline — enqueue succeeds
- **WHEN** getConnectivityState() returns DISCONNECTED, PROBING, or BACKING_OFF, and enqueue returns SUCCESS
- **THEN** system returns a failed future with TtsOfflineEnqueuedException

#### Scenario: Submit while offline — queue full
- **WHEN** getConnectivityState() returns DISCONNECTED, PROBING, or BACKING_OFF, and enqueue returns QUEUE_FULL
- **THEN** system returns a failed future with TtsQueueFullException

#### Scenario: Submit while offline — I/O error
- **WHEN** getConnectivityState() returns DISCONNECTED, PROBING, or BACKING_OFF, and enqueue returns IO_ERROR
- **THEN** system returns a failed future with IOException

#### Scenario: Submit succeeds online
- **WHEN** getConnectivityState() returns CONNECTED and POST succeeds
- **THEN** system proceeds with existing online path (poll until terminal, download audio)

#### Scenario: Submit fails while CONNECTED — enqueue succeeds
- **WHEN** getConnectivityState() returns CONNECTED but POST throws connection-level IOException (not HTTP error response), and enqueue returns SUCCESS
- **THEN** system calls notifySubmitFailed() and returns a failed future with TtsOfflineEnqueuedException

#### Scenario: Submit fails while CONNECTED — HTTP error (not enqueued)
- **WHEN** getConnectivityState() returns CONNECTED and POST returns HTTP 4xx or 5xx
- **THEN** system does NOT enqueue (server acknowledged the request); future completes exceptionally with server error; existing suggestFallback() handler applies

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
