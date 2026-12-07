# tts-job-client Specification

## ADDED Requirements

### Requirement: Revalidate cached audio using the shared server validator
`TtsJobClient` SHALL provide one cached-audio revalidation operation used by both cached Play and cached next-chapter prefetch. The operation SHALL receive the chapter URL and a snapshot of the existing cache entry; Play and prefetch SHALL NOT implement separate conditional-request, response-validation, or replacement rules. It SHALL never submit or poll a TTS job, enqueue chapter text, or request synthesis.

Before making a request, the operation SHALL compute the lowercase SHA-256 digest of the exact cached file bytes and send the server's strong ETag form, `"sha256-<64 lowercase hex>"`, as `If-None-Match`. It SHALL do this for legacy files that predate validator support as well as newly cached files.

When connectivity is not `CONNECTED`, cached revalidation SHALL skip HTTP and select the current cached entry. For a connected request:

- HTTP 304 with an ETag exactly equal to the sent strong validator selects the captured cache file if its snapshot is still current and downloads no audio body.
- HTTP 304 with a missing or different ETag SHALL cause exactly one retry without `If-None-Match`. The retry SHALL NOT loop. If it fails, returns another 304, or returns an unusable response, select the current cached entry if one exists.
- HTTP 200 with a strong ETag SHALL be streamed to this request's unique temporary file, checked as non-empty `audio/ogg`, read to a clean end-of-stream, and accepted only when the lowercase SHA-256 of the streamed bytes exactly matches the ETag digest. When `Content-Length` is present, the received byte count SHALL match it. A mismatch, malformed ETag, wrong content type, empty body, partial body, I/O error, or cancellation before commit SHALL leave the previous cache entry intact.
- HTTP 200 without an ETag is treated as an older server: apply the existing audio type and non-empty-body checks, require a clean end-of-stream, and when `Content-Length` is present require the received byte count to match before replacement.
- Any other status, network error, timeout, failed retry, or failed replacement selects the current cached entry if one exists. It does not surface the uncached "not ready yet" result. If the entry was independently removed or changed during the request, the operation SHALL return the entry now current for the key when present, and otherwise retain the existing not-ready result.

A successful replacement SHALL use `AudioCacheManager`'s snapshot-conditional atomic commit. Each request owns a unique temporary file in the cache directory and cleans up only that file on failure or cancellation. The existing unconditional `fetchPrerenderedAudio()` path for cache misses retains its current five-outcome taxonomy and behavior.

For cached Play only, a monotonic 3-second budget SHALL start when the conditional call starts and cover connection setup through receipt of response status and headers. A required unconditional retry after an unusable 304 shares the remaining budget. If headers do not arrive within that budget, cancel the active call and select the current cached entry. Disarm this header cancellation as soon as response headers arrive, before reading the body. Do not apply the header budget to the response body or add a call-wide or total-body timeout. The shared `URLHandler.getClient()` settings remain 10-second connect, 10-second write, and 30-second read timeouts; after a timely 200, an individual stalled body read fails under the existing 30-second read timeout, while a body that continues making progress has no total wall-clock bound. Thus an unreachable or silent cached Play falls back after at most the 3-second header budget once the call starts, while a changed, slowly progressing body can delay Play without a fixed upper limit. Prefetch uses the same validator and replacement rules with the existing shared-client timeouts and does not use the playback-only 3-second header budget.

Each cached Play and cached prefetch revalidation SHALL log its outcome and elapsed duration in milliseconds. The log does not change failure classification or expose response bodies.

#### Scenario: Existing cached file is unchanged
- **WHEN** the server returns 304 with the exact ETag derived from the cached bytes
- **THEN** revalidation selects the still-current cached file and downloads no response body

#### Scenario: Legacy cached file is unchanged
- **WHEN** a cache entry created before this feature has no validator metadata and the server returns a matching 304 for its locally derived digest
- **THEN** the cached file is selected without downloading an audio body or migrating cache metadata

#### Scenario: Server representation changed
- **WHEN** the server returns HTTP 200 with a valid audio body and a strong ETag matching the downloaded bytes
- **THEN** the verified body is committed atomically and cached Play selects the new file

#### Scenario: Older server omits ETag
- **WHEN** a server returns HTTP 200 without ETag but with a non-empty `audio/ogg` body
- **THEN** existing audio checks admit the replacement and future validation derives a fresh digest from the resulting file

#### Scenario: Invalid 304 retries once without validator
- **WHEN** a conditional request receives 304 without the exact sent ETag
- **THEN** the client sends exactly one unconditional retry within the original Play header budget and does not loop

#### Scenario: Invalid response preserves cached audio
- **WHEN** revalidation receives a wrong-type, zero-byte, partial, mismatched, failed, or unsupported response
- **THEN** the prior file and its cache entry remain available and cached Play selects that entry without a not-ready message or new dialog

#### Scenario: Cached Play times out before response headers
- **WHEN** response status and headers do not arrive within three seconds after the cached conditional call starts
- **THEN** the call is canceled and cached Play selects the current cached file

#### Scenario: Header budget does not cut off a progressing body
- **WHEN** valid 200 headers arrive within the cached Play header budget and the body continues making progress beyond that budget
- **THEN** the body is read under the existing shared-client read timeout and is not canceled by the expired header budget

#### Scenario: Cached prefetch uses the same validation rule
- **WHEN** ChapterPrefetcher revalidates an already cached next chapter
- **THEN** it invokes this operation and applies the same validator, response, replacement, and fallback rules without using the playback-only header budget

### Requirement: Cached revalidation cancellation and replacement are linearized
For cached revalidation, caller cancellation and the verified replacement commit SHALL have one serialized outcome boundary. If cancellation wins before the atomic replacement commit, the request deletes only its temporary file and leaves the previous cached file, metadata, and accounting intact. If the commit wins, cache replacement and successful future completion are treated as one completed operation; a later cancellation cannot remove the new file. Cached revalidation SHALL NOT call `removeAudioIfCurrent()` to undo a verified replacement after commit. The post-store cleanup behavior in `Pre-rendered lookup cancellation semantics` continues to apply to the uncached `fetchPrerenderedAudio()` path only.

#### Scenario: Cancellation wins before revalidation commit
- **WHEN** the caller cancels cached revalidation before the verified body is committed
- **THEN** the temporary file is removed and the prior cache file, metadata, and accounting remain intact and playable

#### Scenario: Replacement commit wins before cancellation
- **WHEN** a verified cached replacement commits before the caller attempts cancellation
- **THEN** the replacement remains cached, the future is completed with the committed file, and cancellation does not remove the only cached copy

#### Scenario: Cancellation after cache commit cannot delete the only audio
- **WHEN** cancellation races with a successful same-key replacement commit
- **THEN** the serialized boundary yields either cancellation with the old entry intact or successful replacement with the new entry intact; no outcome leaves the key without audio
