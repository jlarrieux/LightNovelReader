# chapter-prefetch Specification

## Purpose
Defines requirements for background N+1 chapter TTS prefetching — content fetch, cache-aware skip, TTS submission with offline routing, generation-scoped cancellation, and WiFi-only preference.

## Requirements

### Requirement: Two-step prefetch pipeline
The system SHALL fetch N+1 chapter content via `URLHandler.handleURL(nextLink, freeNovelSynonyms, blockedStringsSet)`, then submit a TTS job via the individual `submitJob()` → `pollUntilTerminal()` → `downloadAudio()` chain. Pipeline only runs when `nextLink` is non-empty.

#### Scenario: Successful prefetch
- **WHEN** user loads chapter N and nextLink is non-empty and server is available
- **THEN** system fetches N+1 content in background, computes idempotency key, checks cache, submits TTS job, polls to completion, downloads audio to cache

#### Scenario: nextLink empty (end of available chapters)
- **WHEN** nextLink is empty or null after chapter load
- **THEN** prefetch does not run (no-op)

#### Scenario: Content fetch fails
- **WHEN** URLHandler.handleURL() throws (network error, parse error)
- **THEN** prefetch silently fails (log warning, no TTS submission, no user impact)

### Requirement: Cache-aware skip
After fetching content, the system SHALL compute `buildIdempotencyKey(nextLink, text, "s1-mini")` and check `AudioCacheManager.has(key)`. If cached, skip TTS submission entirely.

#### Scenario: Next chapter already cached
- **WHEN** prefetch fetches content and cache check returns true
- **THEN** pipeline returns without submitting TTS job

### Requirement: Offline routing parity
If connectivity state is not CONNECTED, the system SHALL enqueue to the offline queue instead of calling `submitJob()`. If `submitJob()` throws a connection-level exception (SocketException, UnknownHostException, SocketTimeoutException), the system SHALL enqueue to the offline queue and call `notifySubmitFailed()`. Non-connection errors (4xx/5xx) silently fail without enqueue.

#### Scenario: Prefetch while offline
- **WHEN** connectivity state is not CONNECTED at submit time
- **THEN** system enqueues to offline queue and returns (no poll/download). Does NOT call notifySubmitFailed() (connectivity state is already non-CONNECTED, no state transition needed)

#### Scenario: Connection error during submit
- **WHEN** connectivity was CONNECTED but submitJob throws SocketException
- **THEN** system enqueues to offline queue via `offlineQueue.enqueue(nextLink, text, "s1-mini", key)`, calls `offlineQueue.notifySubmitFailed()` to transition connectivity state to PROBING, and returns. No UI notification — the offline queue handles drain on reconnect silently

### Requirement: Generation-scoped cancellation
Each `prefetch()` call increments a generation counter and captures the value. Pipeline checks `generation.get() != gen` between every step. `cancelPrefetch()` increments generation, cancels the executor future via `cancel(true)`, and calls `cancelJob(activeJobId)` for server cleanup. Job ID is stored under `synchronized(this)` with generation guard after submit — if generation changed, the just-submitted job is immediately cancelled.

#### Scenario: Cancel on new chapter load
- **WHEN** user navigates to next chapter while prefetch is running
- **THEN** previous prefetch is cancelled (generation invalidated, server job DELETEd if submitted)

#### Scenario: Stale pipeline cannot set job ID
- **WHEN** generation changes between submitJob return and jobId store
- **THEN** the just-submitted job is immediately cancelled via cancelJob() and pipeline returns

#### Scenario: Generation check during polling
- **WHEN** generation changes while pollUntilTerminal() is blocking
- **THEN** the executor future is cancelled via cancel(true), interrupting the poll. On InterruptedException/CancellationException, pipeline catches and returns

### Requirement: WiFi-only preference
The system SHALL check `tts_prefetch_wifi_only` boolean in `tts_config` SharedPreferences (default `false`). If true and not on WiFi (checked via ConnectivityManager), prefetch is skipped.

#### Scenario: WiFi-only enabled, on cellular
- **WHEN** tts_prefetch_wifi_only is true and device is on cellular
- **THEN** prefetch does not run (no-op)

#### Scenario: WiFi-only disabled (default)
- **WHEN** tts_prefetch_wifi_only is false
- **THEN** prefetch runs regardless of network type

#### Scenario: WiFi check mechanism
- **WHEN** WiFi-only is enabled and system checks network
- **THEN** check uses `ConnectivityManager.getActiveNetwork()` + `getNetworkCapabilities()` + `hasTransport(NetworkCapabilities.TRANSPORT_WIFI)`

### Requirement: Non-fatal error handling
All prefetch errors are non-fatal — they never affect the user's current reading experience. Errors are logged but not surfaced to the UI.

#### Scenario: Poll timeout
- **WHEN** pollUntilTerminal() times out (10 min hard timeout)
- **THEN** prefetch silently fails (log warning, no retry)

#### Scenario: Download fails
- **WHEN** downloadAudio() fails (network error, I/O error)
- **THEN** prefetch silently fails (log warning, no retry, audio not cached — user generates on demand)

#### Scenario: Cancellation during download
- **WHEN** generation changes while downloadAudio() is streaming
- **THEN** executor future cancel(true) interrupts the download stream. Partial .tmp file is cleaned up by downloadAudio() error handling. Pipeline catches exception and returns

#### Scenario: Job fails on server
- **WHEN** pollUntilTerminal() returns FAILED status
- **THEN** prefetch silently fails (log warning, no retry)

### Requirement: Fragment-scoped lifecycle
ChapterPrefetcher is created in `onViewCreated()` and shut down in `onDestroyView()`. Shutdown calls `cancelPrefetch()` then `prefetchExecutor.shutdownNow()`.

#### Scenario: Fragment destroyed during prefetch
- **WHEN** onDestroyView() is called while prefetch pipeline is running
- **THEN** prefetch is cancelled and executor is shut down
