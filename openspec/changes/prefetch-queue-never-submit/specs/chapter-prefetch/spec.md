## MODIFIED Requirements

### Requirement: Two-step prefetch pipeline
The system SHALL fetch N+1 chapter content via `URLHandler.handleURL(nextLink, freeNovelSynonyms, blockedStringsSet)`, then use the existing-audio lookup after a cache miss; it SHALL never create or poll a TTS job. Pipeline only runs when `nextLink` is non-empty.

#### Scenario: Successful prefetch
- **WHEN** user loads chapter N and nextLink is non-empty and server is available
- **THEN** system fetches N+1 content in background, checks cache, looks up already-rendered audio, and downloads it to cache when present

#### Scenario: nextLink empty (end of available chapters)
- **WHEN** nextLink is empty or null after chapter load
- **THEN** prefetch does not run (no-op)

#### Scenario: Content fetch fails
- **WHEN** URLHandler.handleURL() throws (network error, parse error)
- **THEN** prefetch silently fails (log warning, no TTS submission, no user impact)

#### Scenario: Prefetch audio is not rendered
- **WHEN** the cache misses and the existing-audio lookup reports a miss
- **THEN** prefetch ends without a queue write, job submission, status polling, retry, or user-facing change to the current chapter

### Requirement: Cache-aware skip
After fetching content, the system SHALL compute `buildIdempotencyKey(nextLink, text, TtsJobClient.VOICE)` and check `AudioCacheManager.has(key)`. If cached, the pipeline SHALL skip the existing-audio lookup.

#### Scenario: Next chapter already cached
- **WHEN** prefetch fetches content and cache check returns true
- **THEN** pipeline returns without a lookup, queue write, or TTS job request

### Requirement: Generation-scoped cancellation
Each `prefetch()` call increments a generation counter and captures the value. Pipeline checks `generation.get() != gen` between every step. `cancelPrefetch()` SHALL invalidate the generation, cancel the executor future and any active lookup future, and SHALL NOT request server-side job cancellation. The pipeline SHALL track and cancel only its active lookup future; it SHALL NOT create a server job ID.

#### Scenario: Cancel on new chapter load
- **WHEN** user navigates to next chapter while prefetch is running
- **THEN** previous prefetch is cancelled, its lookup future is cancelled, and it cannot update the new generation's result

#### Scenario: Generation changes during lookup
- **WHEN** generation changes while the existing-audio lookup is in progress
- **THEN** the lookup is cancelled, its owned partial file is cleaned up, and prefetch returns without storing stale audio or sending a server job request

### Requirement: Non-fatal error handling
All prefetch errors are non-fatal — they never affect the user's current reading experience. Errors are logged but not surfaced to the UI. A lookup miss or failure SHALL NOT enqueue chapter text or trigger synthesis.

#### Scenario: Existing-audio lookup fails
- **WHEN** the lookup is offline, returns a miss, or fails with a network or I/O error
- **THEN** prefetch ends without a queue write, job submission, status polling, retry, or user-facing error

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

### Requirement: Fragment-scoped lifecycle
`ChapterPrefetcher` SHALL be created in `onViewCreated()` and shut down in `onDestroyView()`. Shutdown SHALL call `cancelPrefetch()` then `prefetchExecutor.shutdownNow()`.

#### Scenario: Fragment destroyed during prefetch
- **WHEN** onDestroyView() is called while prefetch pipeline is running
- **THEN** prefetch is cancelled and executor is shut down

## REMOVED Requirements

### Requirement: Offline routing parity

<!-- archive-guard:removed-scenario-v1 {"requirement":"Generation-scoped cancellation","scenario":"Stale pipeline cannot set job ID"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Generation-scoped cancellation","scenario":"Generation check during polling"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Non-fatal error handling","scenario":"Poll timeout"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Non-fatal error handling","scenario":"Download fails"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Non-fatal error handling","scenario":"Cancellation during download"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Non-fatal error handling","scenario":"Job fails on server"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Two-step prefetch pipeline","scenario":null,"sentence":"The system SHALL fetch N+1 chapter content via `URLHandler.handleURL(nextLink, freeNovelSynonyms, blockedStringsSet)`, then submit a TTS job via the individual `submitJob()` → `pollUntilTerminal()` → `downloadAudio()` chain.","replacement":"The system SHALL fetch N+1 chapter content via `URLHandler.handleURL(nextLink, freeNovelSynonyms, blockedStringsSet)`, then use the existing-audio lookup after a cache miss; it SHALL never create or poll a TTS job."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Two-step prefetch pipeline","scenario":"Successful prefetch","sentence":"- **THEN** system fetches N+1 content in background, computes idempotency key, checks cache, submits TTS job, polls to completion, downloads audio to cache","replacement":"- **THEN** system fetches N+1 content in background, checks cache, looks up already-rendered audio, and downloads it to cache when present"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cache-aware skip","scenario":null,"sentence":"After fetching content, the system SHALL compute `buildIdempotencyKey(nextLink, text, \"s1-mini\")` and check `AudioCacheManager.has(key)`.","replacement":"After fetching content, the system SHALL compute `buildIdempotencyKey(nextLink, text, TtsJobClient.VOICE)` and check `AudioCacheManager.has(key)`."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cache-aware skip","scenario":null,"sentence":"If cached, skip TTS submission entirely.","replacement":"If cached, the pipeline SHALL skip the existing-audio lookup."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cache-aware skip","scenario":"Next chapter already cached","sentence":"- **THEN** pipeline returns without submitting TTS job","replacement":"- **THEN** pipeline returns without a lookup, queue write, or TTS job request"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Generation-scoped cancellation","scenario":null,"sentence":"`cancelPrefetch()` increments generation, cancels the executor future via `cancel(true)`, and calls `cancelJob(activeJobId)` for server cleanup.","replacement":"`cancelPrefetch()` SHALL invalidate the generation, cancel the executor future and any active lookup future, and SHALL NOT request server-side job cancellation."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Generation-scoped cancellation","scenario":null,"sentence":"Job ID is stored under `synchronized(this)` with generation guard after submit — if generation changed, the just-submitted job is immediately cancelled.","replacement":"The pipeline SHALL track and cancel only its active lookup future; it SHALL NOT create a server job ID."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Generation-scoped cancellation","scenario":"Cancel on new chapter load","sentence":"- **THEN** previous prefetch is cancelled (generation invalidated, server job DELETEd if submitted)","replacement":"- **THEN** previous prefetch is cancelled, its lookup future is cancelled, and it cannot update the new generation's result"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Fragment-scoped lifecycle","scenario":null,"sentence":"ChapterPrefetcher is created in `onViewCreated()` and shut down in `onDestroyView()`.","replacement":"`ChapterPrefetcher` SHALL be created in `onViewCreated()` and shut down in `onDestroyView()`."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Fragment-scoped lifecycle","scenario":null,"sentence":"Shutdown calls `cancelPrefetch()` then `prefetchExecutor.shutdownNow()`.","replacement":"Shutdown SHALL call `cancelPrefetch()` then `prefetchExecutor.shutdownNow()`."} -->
