# audio-cache Specification

## Purpose
Defines requirements for the LRU disk cache manager for TTS audio files — size tracking, metadata persistence, eviction policy, storage pressure response, and orphan file handling.
## Requirements
### Requirement: Cache storage with metadata tracking
The system SHALL track cached audio files via a metadata file (`tts_cache_meta.json`) in the cache directory. Each entry stores the idempotency key, file size in bytes (`long`), and last-access time (epoch millis, `long`). The metadata file is written atomically (write to `.tmp`, fsync, rename). All metadata reads and writes are synchronized via a single lock object.

#### Scenario: Store new audio file
- **WHEN** `storeAudio(key, tmpFile)` is called after a download completes
- **THEN** system atomically renames tmpFile to `{key}.opus`, creates/updates metadata entry with current timestamp and actual file size, persists metadata, and triggers eviction if total size exceeds max

#### Scenario: Audio cache directory is purged while app objects remain alive
- **WHEN** Android removes the audio cache directory after `AudioCacheManager`, `TtsJobClient`, and `TtsOfflineQueue` have been constructed and a pre-rendered download, cached replacement, or legacy in-flight reconciliation needs to write audio
- **THEN** the shared cache manager recreates the directory before writing, missing cached files are removed from cache accounting when queried, and an uncreatable directory fails as an ordinary I/O error

#### Scenario: Overwrite existing entry
- **WHEN** `storeAudio(key, tmpFile)` is called for a key that already has a metadata entry
- **THEN** system subtracts the old entry's size from totalSize before adding the new file's size (no double-count)

#### Scenario: File rename failure in storeAudio
- **WHEN** atomic rename from tmpFile to `{key}.opus` fails (IOException)
- **THEN** exception propagates to caller; no metadata is created or updated; totalSize unchanged

#### Scenario: Metadata persistence failure after rename in storeAudio
- **WHEN** file rename succeeds but metadata write to `tts_cache_meta.json` fails (IOException)
- **THEN** in-memory state (entries, totalSize) is already updated and correct; metadata file may be stale. Log warning. If the app crashes before next successful metadata write, the file will be rediscovered on startup as an orphan (counted toward totalSize, no LRU timestamp — evicted first). No audio data loss — the file is safely stored on disk

### Requirement: Cache status query with lazy orphan adoption
`has(key)` SHALL return true if the `.opus` file exists. If the file exists but has no metadata entry (orphan), `has()` lazily adopts it: creates a metadata entry using the orphan's recorded size from the startup scan (no totalSize re-add) with current timestamp. `has()` does NOT update LRU access time for existing entries (read-only, no write churn).

#### Scenario: Query for tracked file
- **WHEN** `has(key)` is called for a file with metadata
- **THEN** returns true without modifying metadata

#### Scenario: Query for orphan file (startup-scanned)
- **WHEN** `has(key)` is called for a file without metadata but with a recorded size in orphanSizes (from startup scan)
- **THEN** creates metadata entry with orphanSizes recorded size and current timestamp, removes from orphanSizes (no totalSize change), returns true

#### Scenario: Query for orphan file (post-startup discovery)
- **WHEN** `has(key)` is called for a file without metadata and NOT in orphanSizes (e.g., externally placed file)
- **THEN** reads actual file size via `file.length()`, adds size to totalSize, creates metadata entry, returns true

#### Scenario: Query for missing file
- **WHEN** `has(key)` is called and no `.opus` file exists
- **THEN** returns false. If a stale metadata entry exists for this key, remove it and subtract its size from totalSize (file was deleted externally)

#### Scenario: Metadata write failure in has() during lazy adoption
- **WHEN** `has(key)` lazily adopts an orphan but metadata persistence fails
- **THEN** in-memory state is updated (entry created), log warning, return true. If app crashes before next successful write, file reverts to orphan status on next startup (no timestamp loss — orphan had no timestamp to begin with)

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

### Requirement: Configurable max cache size
Max cache size SHALL be stored in SharedPreferences as `tts_cache_max_bytes` (type `long`, default `2147483648L` / 2 GB). Read once during construction. No settings UI in this change.

#### Scenario: Default max size
- **WHEN** no SharedPreferences entry exists
- **THEN** system uses 2 GB default (2147483648L)

#### Scenario: Invalid max size value
- **WHEN** SharedPreferences contains a value <= 0 for `tts_cache_max_bytes`
- **THEN** system uses the 2 GB default (treats non-positive values as unconfigured)

### Requirement: Startup directory scan and reconciliation
On construction, AudioCacheManager SHALL scan all `.opus` files in the cache directory and reconcile against persisted metadata. Files with metadata: load entry, use filesystem size as ground truth. Files without metadata (orphans): record size in orphanSizes map, count toward totalSize. Metadata entries without corresponding files: discard (stale). If metadata file is corrupt: treat as empty (all files become orphans). If totalSize exceeds maxSize after reconciliation: run eviction.

#### Scenario: Startup with existing metadata
- **WHEN** valid metadata file exists with entries
- **THEN** entries are loaded, sizes verified against filesystem, stale entries removed

#### Scenario: Startup with corrupt metadata
- **WHEN** metadata file contains invalid JSON
- **THEN** all files are treated as orphans with their filesystem sizes

#### Scenario: Startup with pre-existing orphan files
- **WHEN** `.opus` files exist without metadata entries
- **THEN** files are counted toward totalSize as orphans and evicted first when over limit

### Requirement: Storage pressure response
AudioCacheManager SHALL implement `ComponentCallbacks2` and register via `getApplicationContext().registerComponentCallbacks()`. On `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` or higher: evict all orphans, then evict oldest 25% of tracked entries. App-scoped singleton — no unregistration needed.

#### Scenario: System memory pressure
- **WHEN** Android reports TRIM_MEMORY_RUNNING_LOW
- **THEN** system evicts all orphans plus oldest 25% of tracked entries by lastAccess (rounded up: `ceil(entries.size() * 0.25)`, minimum 1 if any tracked entries exist)

### Requirement: Cache key filename safety
The cache key (idempotency key) is a 64-character lowercase hex SHA-256 digest produced by `TtsJobClient.buildIdempotencyKey()`. It contains only characters `[0-9a-f]` and is safe for use as a filename on all Android filesystems. AudioCacheManager SHALL NOT perform additional sanitization — the key format is guaranteed by the upstream producer.

#### Scenario: Key format
- **WHEN** any AudioCacheManager method receives an idempotency key
- **THEN** the key is used directly as `{key}.opus` filename without sanitization (64 hex chars + `.opus` = 69 chars, well within filesystem limits)

### Requirement: Read-path access tracking
`touchAccess(key)` SHALL update the last-access time in metadata for the given key. No-op if key has no metadata entry. Called by `TtsPlaybackService` on every `play()` invocation (after verifying the file exists), making LRU ordering reflect actual listening activity.

#### Scenario: Touch tracked entry
- **WHEN** `touchAccess(key)` is called for a tracked entry
- **THEN** lastAccess is updated to current time and metadata is persisted

#### Scenario: Touch unknown key
- **WHEN** `touchAccess(key)` is called for a key with no metadata
- **THEN** no-op

#### Scenario: Metadata write failure in touchAccess
- **WHEN** `touchAccess(key)` updates in-memory lastAccess but metadata persistence fails
- **THEN** in-memory state is updated, log warning. If app crashes before next successful write, the entry will be loaded on startup with its last-persisted lastAccess value (the touchAccess update is lost, entry appears slightly older in LRU ordering than it should — acceptable degradation)

#### Scenario: Playback service calls touchAccess on play
- **WHEN** `TtsPlaybackService.play(url, key)` is called and the file exists
- **THEN** `touchAccess(key)` is called before ExoPlayer loads the file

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

