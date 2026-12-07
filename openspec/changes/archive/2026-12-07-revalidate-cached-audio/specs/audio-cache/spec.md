# audio-cache Specification

## MODIFIED Requirements

### Requirement: LRU eviction with orphan-first priority
When total cache size exceeds the configured max size after a `storeAudio()`, the system SHALL evict files. Orphan files (no metadata, no LRU data) are evicted FIRST. Then tracked entries are evicted in ascending last-access-time order until total size is within the limit or only stale or playback-loaded candidates remain. Eviction collects candidates under the metadata lock; immediately before deletion it reacquires the lock and verifies the generation token and loaded-key state. The final delete and accounting update are performed while that lock is held; deletion remains best-effort.

#### Scenario: Eviction removes orphans first
- **WHEN** cache exceeds max size and orphan files exist
- **THEN** orphan files are deleted before any tracked entries

#### Scenario: Eviction by LRU after orphans exhausted
- **WHEN** cache still exceeds max after removing all orphans
- **THEN** tracked entries are deleted in ascending lastAccess order until under the limit or no eligible entry remains

#### Scenario: File deletion failure during eviction
- **WHEN** a file cannot be deleted during eviction
- **THEN** system logs warning and skips; totalSize may temporarily undercount; self-heals on next startup scan

#### Scenario: Eviction skips a key loaded for playback
- **WHEN** an eviction candidate's key is loaded by `TtsPlaybackService`
- **THEN** eviction leaves the file, cache entry, accounting, and generation token intact and continues with another eligible candidate

#### Scenario: Eviction rejects a stale candidate
- **WHEN** a key is replaced after candidate selection but before deletion
- **THEN** the old candidate token no longer matches, so eviction leaves the replacement file and metadata intact

### Requirement: Revision-conditional removal
Each successful `storeAudio(key, tmpFile)` SHALL make an opaque revision token for the stored cache entry available to its caller. The current revision for each key SHALL be maintained with cache metadata under the metadata lock. A replacement store, removal, or eviction SHALL invalidate the previous revision for that key. `removeAudioIfCurrent(key, revision)` SHALL remove the audio file and matching metadata/accounting only when the supplied revision is still current and the key is not loaded for playback; a stale revision or loaded key SHALL leave the file, metadata, accounting, and revision unchanged. A loaded-key refusal SHALL report that no removal occurred and SHALL create no pending-removal state. Direct `removeAudio(key)` SHALL apply the same loaded-key refusal behavior. A caller MAY retry removal after the playback service releases the key.

#### Scenario: Stale lookup cleanup preserves newer same-key audio
- **WHEN** lookup A stores audio for a key, lookup B replaces it with a newer store for the same key, and A calls `removeAudioIfCurrent(key, revisionA)` during cancellation cleanup
- **THEN** A's stale revision does not remove B's file, metadata, or accounting

#### Scenario: Current revision removes its cache entry
- **WHEN** `removeAudioIfCurrent(key, revision)` is called with the current revision
- **THEN** the matching audio file and metadata/accounting are removed as one cache mutation when the key is not loaded for playback

#### Scenario: Conditional removal refuses a loaded playback key
- **WHEN** `removeAudioIfCurrent(key, revision)` is called with the current revision while that key is loaded for playback
- **THEN** the file, metadata, accounting, and revision remain unchanged, the caller is told that no removal occurred, and no pending removal is recorded

#### Scenario: Direct removal refuses a loaded playback key
- **WHEN** `removeAudio(key)` is called while that key is loaded for playback
- **THEN** the file, metadata, accounting, and revision remain unchanged, the caller is told that no removal occurred, and no pending removal is recorded

## ADDED Requirements

### Requirement: Snapshot-conditional verified audio replacement
For cached-audio revalidation, `AudioCacheManager` SHALL expose a snapshot of the current cache entry that includes its key, file path, size, modification time, and an opaque generation token for that file lifetime. Startup assigns a fresh non-null token to every discovered audio file; successful stores or replacements assign a new token; removal and eviction invalidate it. Tokens are in-memory state and SHALL NOT be persisted as audio-cache metadata.

A verified replacement SHALL be committed only when the captured token and file facts are still current and the key is not loaded for playback. The replacement file SHALL be unique to its request and reside in the cache directory. The manager SHALL atomically rename it over `{key}.opus` under the metadata lock, then update the entry size, LRU metadata, total-size accounting, and generation token once. Before that rename succeeds, any validation, I/O, or cancellation failure SHALL leave the prior file and its cache entry intact. A stale snapshot SHALL NOT overwrite or remove another operation's file; it returns the currently stored entry when one exists, otherwise the existing not-ready result. A successful rename is the replacement commit; metadata persistence retains the existing best-effort write behavior and startup reconciliation contract.

#### Scenario: Failed verification retains the previous audio
- **WHEN** a revalidation body is incomplete, invalid, or canceled before replacement commit
- **THEN** only that request's temporary file is removed and the previous file, metadata, and accounting remain available

#### Scenario: Replacement commits only against its captured generation
- **WHEN** a verified revalidation body is ready but the cache generation changed since the snapshot
- **THEN** the request does not overwrite or delete the current entry and returns that current entry if present

#### Scenario: Two same-key lookups cannot delete each other's result
- **WHEN** Play and prefetch revalidate the same key from the same snapshot and one commits first
- **THEN** the other lookup cannot overwrite or remove the committed entry and returns the entry now current for the key

### Requirement: Playback-loaded files remain stable until released
`AudioCacheManager` SHALL serialize setting or clearing the key loaded by `TtsPlaybackService` with replacement, removal, and eviction checks under the metadata lock. While a key is loaded, background revalidation SHALL NOT replace or remove its file. A cached Play that has verified replacement bytes SHALL first stop and clear the loaded Media3 item, clear the loaded-key marker, commit the replacement, and then load the selected file for playback.

#### Scenario: Prefetch preserves a playing or paused file
- **WHEN** prefetch verifies replacement bytes for a key that is currently loaded and playing or paused
- **THEN** prefetch discards its temporary file and leaves the loaded file bytes and live playback position unchanged

#### Scenario: Cached Play replaces a loaded file safely
- **WHEN** cached Play verifies that the server representation differs for the key currently loaded by the player
- **THEN** the service stops and clears that media item before the cache path changes, then loads and plays the replacement from position zero

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Revision-conditional removal","scenario":null,"sentence":"`removeAudioIfCurrent(key, revision)` SHALL remove the audio file and matching metadata/accounting only when the supplied revision is still current; a stale revision SHALL leave the current file and metadata unchanged.","replacement":"`removeAudioIfCurrent(key, revision)` SHALL remove the audio file and matching metadata/accounting only when the supplied revision is still current and the key is not loaded for playback; a stale revision or loaded key SHALL leave the file, metadata, accounting, and revision unchanged."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"LRU eviction with orphan-first priority","scenario":null,"sentence":"Then tracked entries are evicted in ascending last-access-time order until total size is within the limit.","replacement":"Then tracked entries are evicted in ascending last-access-time order until total size is within the limit or only stale or playback-loaded candidates remain."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"LRU eviction with orphan-first priority","scenario":null,"sentence":"Eviction collects candidates under the metadata lock; file deletion happens outside the lock (best-effort).","replacement":"Eviction collects candidates under the metadata lock; immediately before deletion it reacquires the lock and verifies the generation token and loaded-key state."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"LRU eviction with orphan-first priority","scenario":"Eviction by LRU after orphans exhausted","sentence":"- **THEN** tracked entries are deleted in ascending lastAccess order until under limit","replacement":"- **THEN** tracked entries are deleted in ascending lastAccess order until under the limit or no eligible entry remains"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Revision-conditional removal","scenario":"Current revision removes its cache entry","sentence":"- **THEN** the matching audio file and metadata/accounting are removed as one cache mutation","replacement":"- **THEN** the matching audio file and metadata/accounting are removed as one cache mutation when the key is not loaded for playback"} -->

## Corrections to approved artifacts

- Sealed artifact: Design/design.md
  Incorrect statement: “Removal and eviction defer deletion of the loaded key, preserving a seek or resume that reopens the file URI.”
  Corrected statement: While a key is loaded for playback, `removeAudioIfCurrent` and `removeAudio` are refused immediately, leave the file, metadata, accounting, and revision unchanged, report that no removal occurred, and create no pending-removal state; a caller may make a new explicit removal request after playback releases the key. Eviction skips a loaded key for that eviction pass and records no pending eviction; a later eviction may consider the key after it is released.
- Sealed artifact: Design/design.md
  Incorrect statement: “If the key is loaded, deletion is deferred and its file, cache entry, accounting, and token remain intact; eviction continues through other eligible LRU candidates. If no other candidate remains, the cache stays above its limit until the loaded key is cleared.”
  Corrected statement: If an eviction candidate is loaded for playback, that eviction pass skips it and continues through other eligible LRU candidates; if none remain, the cache may stay above its size limit. No deletion is queued. A later eviction pass may consider the key after playback releases it.
- Sealed artifact: Design/design.md
  Incorrect statement: “Explicit removal uses the same final check under the lock: a loaded key is left available with its metadata and token intact, and the caller may retry after playback releases it.”
  Corrected statement: Explicit removal checks loaded-key state under the lock and immediately refuses removal of a loaded key, leaving its file, metadata, accounting, and revision unchanged, reporting that no removal occurred, and creating no pending-removal state. A caller may issue a new removal request after playback releases the key.
