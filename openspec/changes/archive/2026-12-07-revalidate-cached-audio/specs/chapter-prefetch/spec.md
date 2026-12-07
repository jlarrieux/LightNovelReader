# chapter-prefetch Specification

## MODIFIED Requirements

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

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cache-aware skip","scenario":null,"sentence":"If cached, the pipeline SHALL skip the existing-audio lookup.","replacement":"If cached, the pipeline SHALL use the shared cached-audio revalidation operation used by cached Play."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Cache-aware skip","scenario":"Next chapter already cached","sentence":"- **THEN** pipeline returns without a lookup, queue write, or TTS job request","replacement":"- **THEN** the pipeline returns after the shared revalidation operation without a queue write or TTS job request"} -->
