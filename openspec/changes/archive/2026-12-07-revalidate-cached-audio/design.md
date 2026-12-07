# Design: Revalidate cached audio before playback

## Context and approved latency contract

`ReaderFragment` currently plays an S1-mini cache hit immediately. The new
flow checks the cached representation with the existing prerendered-audio GET
before selecting a playback file. A valid unchanged response selects the
existing file without downloading an audio body. A changed response is fully
downloaded, verified, and installed before playback starts.

The 3-second limit covers the conditional request from the moment its OkHttp
call starts through receipt of response status and headers. A required
unconditional retry after an unusable 304 shares the remaining part of that
same budget. Once a timely 200 has arrived, its body is read with the shared
client's current timeouts: a read that stalls fails after the existing
30-second read timeout, but a body that keeps making progress has no total
deadline. Do not add a call-wide timeout, a replacement-body deadline, or
play-first switching.

## Components and flow

### Cached S1-mini playback

1. `ReaderFragment` keeps computing the existing idempotency key and checking
   `AudioCacheManager.has(key)`. On a hit, it calls a new cached-audio
   revalidation entry point on `TtsJobClient`; it does not call the playback
   service yet.
2. While this future is pending, the fragment reuses `loadingLayout` with a
   cached-audio checking message, while leaving the chapter text and
   Next/Previous controls available. It hides the indicator when the future
   resolves or is cancelled only while that operation still owns the UI; a
   newer chapter load keeps its own indicator. A chapter-generation check
   prevents a completed callback from starting playback for a chapter the
   reader has left.
3. `AudioCacheManager` supplies a snapshot of the cached file and a non-null,
   opaque cache-generation token. `TtsJobClient` hashes the exact file bytes
   with SHA-256 and sends a conditional GET to the existing prerendered-audio
   URL with that digest as a strong `If-None-Match` validator.
4. If a 304 carries the exact strong ETag sent by the client, the client
   returns the file in the snapshot if it is still current. If the snapshot
   became stale, it returns the entry now current for that key, if one exists;
   otherwise it completes as not ready. No audio response body is downloaded.
5. If a 304 omits or changes the ETag, the client makes one unconditional GET
   for the same chapter. This retry must receive headers before the original
   header deadline expires. A second 304, a late response, or any invalid
   response falls back to the entry now current for that key, if one exists;
   otherwise it completes as not ready.
6. A 200 received within the header budget is streamed to a unique temporary
   file in the audio-cache directory while computing its SHA-256. Require a
   non-empty `audio/ogg` body and a strong response ETag equal to the digest
   of the downloaded bytes. Only then may `AudioCacheManager` replace the
   existing `<key>.opus` file, and only if the captured cache generation is
   still current and the key is not loaded by the playback service. A cached
   Play of the loaded key first releases that Media3 item, then commits and
   starts the selected file at zero. Return the entry selected by the
   serialized commit, or the now-current entry if the snapshot became stale.
7. For timeout, network error, unsupported status, invalid content, digest or
   ETag mismatch, failed replacement, or a failed retry, delete only this
   request's temporary file and return the entry now current for that key, if
   one exists; otherwise complete as not ready. These are fallback outcomes,
   not successful freshness checks. This also defines races with a concurrent
   play, prefetch, or eviction: neither operation deletes the other's file.

If the response body has the same digest as the captured cache, discard the
temporary download and select the captured file if its snapshot is still
current. If it is no longer current, return the entry now current for that
key, if present, or not ready if the key has no current entry. Cache metadata
changes only after a successful replacement.

### Cache snapshot and concurrent updates

The snapshot token must distinguish every cache-file lifetime, including
files loaded from disk at process startup. `AudioCacheManager` assigns an
opaque token to every file found in its startup scan, including orphan files
that may later be adopted. Each successful store or replacement assigns a
new token. A successful remove or eviction invalidates the token. A snapshot
is admitted only for a currently existing file with a non-null token and also
records the file path, length, and modification time. Commit checks the token
identity and file facts under the cache lock; it must never compare two absent
tokens as equal. A missing file invalidates its token before the conflict
result is returned. Re-adopting a removed or evicted key receives a new token.

The snapshot comparison has the same result at each decision point:

| Decision point | Snapshot still current | Snapshot changed |
| --- | --- | --- |
| Exact-ETag 304 | Return the captured file. | Return the entry now current, or not ready if absent. |
| 200 body matches captured digest | Delete this request's temp file and return the captured file. | Delete this request's temp file; return the entry now current, or not ready if absent. |
| Verified 200 replacement commit | Replace the captured entry only if the key is not loaded, then return the replacement. | Do not replace or delete another operation's entry; delete this request's temp file and return the entry now current, or not ready if absent. |

The same rules apply whether the competing operation is playback
revalidation, prefetch, or eviction. A snapshot conflict is not a reason to
remove another operation's file or to repopulate a key that has since been
evicted. Snapshot tokens are in-process only: startup assigns a fresh non-null
token to each discovered cache file, adoption assigns one to an orphan, a
successful replacement assigns a new one, and remove or eviction invalidates
it. No token or current-path pointer is added to the persisted metadata.

### Replacement safety for a loaded playback key

Keep the existing single-file layout: every key uses `<key>.opus`, and the
cache metadata format does not change. `AudioCacheManager` tracks the one key
whose `MediaItem` is currently loaded by `TtsPlaybackService`. The service sets
that key when it installs a Media3 item and clears it when playback is stopped,
completes, errors, or the service is destroyed. Paused and buffering items
remain loaded. The loaded-key state, snapshot check, and replacement rename
share the cache manager's lock. Installing or releasing a `MediaItem`,
replacing the cache path, and deleting an eviction candidate therefore cannot
interleave for the same key.

Network reads and temporary-file hashing happen outside the lock. The final
snapshot check and file operation happen under it. If prefetch reaches commit
while its key is loaded, it discards its verified temporary file, returns the
existing entry, and ends without changing the cache file. If the key became
loaded after prefetch started, the same commit guard prevents replacement.
Cached Play still revalidates on its next invocation, so prefetch does not
need to update audio that is already loaded.

When cached Play has a verified replacement for the loaded key, the final
commit runs as one serialized service/cache operation: stop the player and
clear its current media items, clear the loaded-key state, atomically rename
the verified same-directory temporary file over `<key>.opus`, update the
in-memory cache entry and generation token, then install and play the new
file. Releasing the item uses `player.stop()` and `player.clearMediaItems()`;
it does not call the public service `stop()` path or tear down the service.
The replacement commit is the rename. If that rename fails, the prior file
remains at `<key>.opus`; the operation plays that old file from zero after the
release. A successful replacement also starts from zero. A later Media3
reopen of the current item therefore sees the same bytes used to determine its
duration and seek range.

If the cached Play key is not loaded, a verified replacement can be renamed
under the same lock and then selected for playback. `TtsPlaybackService.play()`
checks that the file exists, installs its file `MediaItem`, and sets the loaded
key while holding that lock. Removal and eviction defer deletion of the loaded
key, preserving a seek or resume that reopens the file URI.

Eviction candidate selection does not authorize a later unlink. Each candidate
retains its key and the cache-generation token observed during selection.
Immediately before deletion, eviction holds the same cache lock and rechecks
both that token and the loaded key. If the generation changed, the stale
candidate is discarded without touching the current file or its metadata. If
the key is loaded, deletion is deferred and its file, cache entry, accounting,
and token remain intact; eviction continues through other eligible LRU
candidates. If no other candidate remains, the cache stays above its limit
until the loaded key is cleared. Only when the same generation is still
current and the key is not loaded may eviction delete the file, remove its
metadata, and invalidate its token, all before releasing the lock. This closes
the race where playback loads a file after eviction selected it but before the
old out-of-lock delete runs. A later eviction can remove the key after it is
cleared.

Explicit removal uses the same final check under the lock: a loaded key is
left available with its metadata and token intact, and the caller may retry
after playback releases it. No delayed delete may target the shared path
without rechecking its key, generation, and loaded state immediately before
unlinking.

The alternatives are:

| Approach | Soundness | Maintainability | Decision |
| --- | --- | --- | --- |
| Replace the shared path and assume Media3 never reopens it | Unsound: Media3 1.3.1 uses a file URI, and a later seek or resume may reopen `<key>.opus` after it contains different bytes. | Smallest code change, but leaves the source-reopen risk. | Rejected. |
| Give each revision a new path and retain playback leases | Sound if every player and cache consumer owns and releases leases correctly. | Requires a second file layout, metadata path pointers, lease lifecycle across ReaderFragment, service and cache manager, retired-file accounting, pinned eviction, startup reconciliation, and changes to direct `<key>.opus` users including `TtsOfflineQueue`. | Rejected as disproportionate complexity. |
| Do not replace a key while its item is loaded; release it before a cached Play replacement | Sound: a loaded item's path keeps the same bytes through seek/resume; replacement starts only after the old item releases the path. | One loaded-key field and one shared lock preserve the existing path and metadata contracts. | Chosen. |

The chosen approach's cost is that prefetch does not refresh a chapter already
loaded by the player. Its next cached Play performs revalidation and can fetch
and install the new audio then.

### Header deadline and cancellation

Use the shared `URLHandler.getClient()` and its existing 10-second connect,
10-second write, and 30-second read timeouts. Do not change those client-wide
settings. Enforce the playback header budget with a scheduled cancellation of
the active OkHttp call. Disarm that cancellation as soon as response headers
are delivered, before reading a response body. Track a monotonic deadline for
the initial conditional call and its optional unconditional retry so the
retry cannot receive a new three-second allowance.

Cancelling the returned future cancels the active OkHttp call. Before a
replacement commits, cancellation closes the response and removes the
request-owned temporary file; it leaves the prior cache file and its metadata
untouched. Once a fully verified replacement has committed, it remains in the
cache even if the reader leaves before playback begins. The UI continuation is
discarded when its chapter generation is stale.

The current UI already cancels tracked TTS futures when Next or Previous is
selected (`executeNext` / `executePrevious` call `cancelAll`) and when the
reader view is destroyed (`onDestroyView` calls `cancelAll`). There is no
dedicated cancel button. Leaving by either route cancels an active lookup. If
that happens before replacement commit, the old cached file remains; if it
happens after commit, the verified replacement remains available for the next
visit.

### Connectivity gate for cached audio

For both cached Play and cached prefetch, if
`TtsOfflineQueue.getConnectivityState()` is not `CONNECTED`, skip the request
and immediately return the current cached entry. The check is only a freshness
optimization, and a playable local file is already available. This matches
the existing uncached lookup's decision not to issue a request in a
non-connected state; uncached Play still completes as not ready because it
has no file to fall back to. A connected-state lookup that later fails also
falls back to the current cache entry.

### Cached prefetch

`ChapterPrefetcher` uses the same revalidation and replacement decision when
the next chapter is already cached; it no longer treats cache presence alone
as proof that prefetch is complete. For a next chapter without a cache entry,
the existing prerender lookup and download path remains. Prefetch keeps its
Wi-Fi-only option, executor, and cancellation behavior, and does not use the
playback-only 3-second header budget. Its requests retain the shared client's
existing timeouts.

## Validator choice

Compute the validator from the cached file bytes on each revalidation instead
of storing an ETag beside every cached audio file. The server contract calls
for retaining the response ETag with cached audio; this design deliberately
departs from that storage recommendation. The Overlord accepted on-demand
hashing for this change. The server's strong ETag is the lowercase SHA-256 of
the audio bytes, so local hashing works for both new entries and legacy cache
files that predate ETag metadata. It binds the request to the actual bytes
currently on disk and avoids a metadata migration or trusting a stale stored
validator. The cost is one local sequential read of each cached file before
the network call; its duration is part of total Play latency but outside the
HTTP header budget. Use the server's exact strong-tag wire form and compare
ETag values without stripping weak markers or otherwise normalizing them.

Persisting the ETag with each cache entry would avoid repeated local hashing
for new entries and follow the server's storage recommendation. It would also
require a metadata-format change and updates to each cache writer and atomic
replacement path; legacy entries would still need a one-time hash and
backfill. Storing the ETag and still hashing on every check would provide no
latency benefit over the selected design while adding metadata consistency
work. This change therefore stores no validator metadata and derives the tag
from the current file bytes each time.

## Playback position when a cache entry is replaced

`TtsPlaybackService` has no persisted audio-position save/restore path. It
reports the live ExoPlayer position, but `play(chapterUrl, cacheKey)` stops an
existing PLAYING, PAUSED, or BUFFERING item, sets a new Media3 `MediaItem`,
prepares it, and calls `play()` without seeking. A new `play()` therefore
starts at position zero, including the first play after a cache replacement.

Prefetch never replaces a key that the service currently has loaded. While
that item is playing, its live position and source bytes stay unchanged; while
paused, it stays paused at the same position, and a later Resume or seek reads
the same bytes at `<key>.opus`. The guard also prevents eviction or removal
from unlinking that loaded file. A same-key prefetch can therefore leave the
server's newer audio for the next cached Play.

If cached Play verifies a changed body for the loaded key, the service stops
and clears the current MediaItem without tearing down the service, then the
cache manager commits the replacement and the service loads it from zero. If
the commit fails before the rename, the old file remains at `<key>.opus` and
cached Play starts that old file from zero. If the body is unchanged or the
server returns a valid 304, the selected current file is passed to the normal
`play()` path, which starts the new item at zero. No position migration is
added.

When a key is not loaded, successful prefetch replacement updates the existing
`<key>.opus` path. The next explicit Play uses those new bytes and starts at
zero. The design does not rely on Media3 1.3.1 avoiding a source reopen: the
shared path is never changed while the player can reopen it.

## Decisions

| Concern | Decision | Reason |
| --- | --- | --- |
| Cached Play ordering | Wait for validation and, on 200, complete body verification before starting playback. | Playback uses bytes known to match the current server representation. |
| Header deadline | Three seconds through response headers, including any contract-required retry. | Bounds silent connection/header waits while preserving the approved contract. |
| Replacement body | Existing shared-client timeouts only; no total body timeout. | This is the Overlord ruling. A successfully replaced file still downloads before it plays. |
| Legacy cache validators | Hash the local file on demand. | Existing cache entries remain usable without metadata backfill; validator describes the exact cached bytes. |
| Non-connected cache hit | Skip the request and return the current cache entry. | The local file is playable; the existing uncached lookup also avoids a request unless connectivity is `CONNECTED`. |
| Snapshot conflict | Return the current cache entry if present, otherwise not ready. | An older check must neither overwrite nor delete a newer play/prefetch result. |
| Loaded-key replacement and deletion | Do not let prefetch, remove, or eviction change the loaded key's file; cached Play releases the item before replacement, and eviction rechecks key plus generation under the shared cache lock immediately before deletion. | A later Media3 seek or resume sees the same bytes that defined the loaded item's duration and seek range, while the single `<key>.opus` layout remains intact. |
| Playback position | A new `play()` starts at zero; a loaded item keeps its live position until a cached Play explicitly replaces it. | The service has no saved-position restoration path, so replacing a loaded item deliberately starts the selected file at zero. |
| Failure behavior | Return the current cached file if present; never discard it because revalidation failed. | A freshness failure must not turn a previously playable chapter into a cache miss. |
| Prefetch | Revalidate cache hits with the same selection rules, retaining existing background timeouts and cancellation; if the key is loaded at commit, discard the temp and leave the file alone. | Cached prefetch does not refresh the currently loaded chapter; its next cached Play revalidates and can fetch the new audio. |

## Specification and verification plan

Update the `reader-ux`, `tts-job-client`, `audio-cache`, and `chapter-prefetch`
specifications named by the proposal. Specify delayed cached playback, the
strong ETag and legacy-file hashing contract, the shared header deadline and
retry, verified atomic replacement, failure fallback, cancellation before and
after commit, cached-next-chapter prefetch, not-connected behavior, cache
generation conflicts, and playback-position behavior on replacement. Preserve
uncached playback, existing miss taxonomy, queue behavior, and unrelated
request timeouts.

Implementation verification should use the existing local mock-server tests
and an injectable clock or deadline seam rather than sleeping for three
seconds. Cover exact-ETag 304 without a body, missing/mismatched 304 ETag with
one retry using only remaining budget, late headers falling back to cache,
timely headers followed by a slow but progressing body, digest/ETag failures,
replacement failure preserving the prior file, cancellation cleanup, and
cached-prefetch refresh. Also cover `startupLoadedTokenInvalidatedByRemove`,
`startupLoadedTokenInvalidatedByEviction`, `stale304ReturnsCurrentEntryOrNotReady`,
`staleSameDigest200ReturnsCurrentEntryOrNotReady`, and
`staleReplacementCommitLeavesCurrentEntryUntouched`. Cover concurrent
`playAndPrefetchRefreshDoesNotDeleteOtherEntry` and
`cachedRevalidationSkipsHttpWhenNotConnected`. The slow-body case must
demonstrate that the header deadline is disarmed before body reading.

Add `prefetchLeavesLoadedKeyBytesUnchanged` to verify both playing and paused
items keep the same `<key>.opus` bytes through a same-key prefetch and that a
seek or resume still reads them. Add
`cachedPlayOfLoadedKeyReleasesBeforeReplacement` to verify the service stops
and clears the item before rename, keeps the service alive, then installs and
plays the new file from zero. Add `failedCommitKeepsOldFilePlayable` to verify
a failed rename retains and plays the old file. Add
`loadedKeyAndRenameSerializeWithPlay` to prove the loaded-key check, rename,
and `MediaItem` selection cannot interleave. Include
`seekAfterSameKeyPrefetchReadsUnchangedLoadedFileBytes` using the project's
Media3 1.3.1 file-URI playback path. Add
`evictionRechecksLoadedKeyImmediatelyBeforeDelete`: pause eviction after it
selects a candidate, load that key for playback, then resume eviction and
verify the file bytes, metadata, accounting, and generation remain intact;
after clearing the loaded key, a later eviction can delete it. Also cover
`evictionSkipsCandidateAfterGenerationChanges` so a delayed candidate cannot
delete a replacement, and verify explicit removal defers deleting a loaded
file and can proceed after the service clears the key.
Do not use the configured live backend or database, and do not require a
phone-path measurement in this change.

## Risks

- A cached Play can remain pending without a fixed upper limit if a replacement
  body continues to trickle data. The selected contract keeps playback blocked
  until the complete replacement is verified. The phone network path and body
  transfer time have not been measured; the LAN 304 measurement does not bound
  this case.
- While the check runs, the user can use Next/Previous or leave the reader to
  cancel it. There is no dedicated cancel action. A cancellation before the
  verified replacement commit keeps the existing cache; cancellation after
  commit keeps the replacement.
- Hashing reads the full cached file locally for each revalidation. Its phone
  cost is not measured here; it avoids persistent ETag migration and lets old
  cache entries participate in zero-body 304 checks.
- A loaded key is not refreshed by prefetch and its eviction/removal is deferred
  until the player clears it. A long-paused item can therefore keep stale audio
  current and leave the cache temporarily above its configured size until the
  next cached Play or item release.
