# chapter-prefetch Specification

## Purpose
Defines requirements for background N+1 chapter TTS prefetching — content fetch, cache-aware skip, TTS submission with offline routing, generation-scoped cancellation, and WiFi-only preference.
## Requirements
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
After fetching content, the system SHALL compute `buildIdempotencyKey(nextLink, text, TtsJobClient.VOICE)` and check `AudioCacheManager.has(key)`. If cached, the pipeline SHALL use the shared cached-audio revalidation operation used by cached Play. Cache presence alone SHALL NOT skip the freshness check. A verified changed response may replace the cached file only when the captured entry is still current and is not loaded for playback. If connectivity is not `CONNECTED`, or revalidation fails, prefetch SHALL retain the current cached entry and end without affecting the current chapter. If the cache misses, the pipeline SHALL use the existing unconditional lookup path.

#### Scenario: Next chapter already cached
- **WHEN** prefetch fetches content and cache check returns true
- **THEN** the pipeline returns after the shared revalidation operation without a queue write or TTS job request
- **AND** an exact-ETag 304 downloads no audio body, while a verified changed response replaces the entry when safe

#### Scenario: Next chapter already cached and replaced on the server
- **WHEN** prefetch fetches content and the next chapter is cached, and revalidation returns a valid changed audio body
- **THEN** the shared revalidation path verifies and atomically replaces the cached entry if its snapshot is still current and the key is not loaded; no queue write or TTS job request occurs

#### Scenario: Cached next chapter revalidation is unavailable
- **WHEN** cached next-chapter revalidation is skipped because the queue is not CONNECTED or fails due to a 404, 5xx, timeout, or network error
- **THEN** the existing cached file is retained, prefetch ends silently, and no queue write or TTS job request occurs

### Requirement: Generation-scoped cancellation
Each `prefetch()` call increments a generation counter and captures the value. Pipeline checks `generation.get() != gen` between every step. `cancelPrefetch()` SHALL invalidate the generation, cancel the executor future and any active lookup future, and SHALL NOT request server-side job cancellation. The pipeline SHALL track and cancel only its active lookup future; it SHALL NOT create a server job ID. For cached-hit revalidation, the pipeline SHALL also track and cancel its active revalidation future under the same generation.

#### Scenario: Cancel on new chapter load
- **WHEN** user navigates to next chapter while prefetch is running
- **THEN** previous prefetch is cancelled, its lookup future is cancelled, and it cannot update the new generation's result

#### Scenario: Generation changes during lookup
- **WHEN** generation changes while the existing-audio lookup is in progress
- **THEN** the lookup is cancelled, its owned partial file is cleaned up, and prefetch returns without storing stale audio or sending a server job request

#### Scenario: Cancel cached revalidation on new chapter load
- **WHEN** user navigates to next chapter while cached next-chapter revalidation is running
- **THEN** the active revalidation future is cancelled, its request-owned temporary file is cleaned up, the previous cache entry remains intact if replacement has not committed, and the old generation cannot update the new result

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
All prefetch errors are non-fatal — they never affect the user's current reading experience. Errors are logged but not surfaced to the UI. A lookup miss or failure SHALL NOT enqueue chapter text or trigger synthesis.

#### Scenario: Existing-audio lookup fails
- **WHEN** the lookup is offline, returns a miss, or fails with a network or I/O error
- **THEN** prefetch ends without a queue write, job submission, status polling, retry, or user-facing error

### Requirement: Fragment-scoped lifecycle
`ChapterPrefetcher` SHALL be created in `onViewCreated()` and shut down in `onDestroyView()`. Shutdown SHALL call `cancelPrefetch()` then `prefetchExecutor.shutdownNow()`.

#### Scenario: Fragment destroyed during prefetch
- **WHEN** onDestroyView() is called while prefetch pipeline is running
- **THEN** prefetch is cancelled and executor is shut down

