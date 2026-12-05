# audio-cache Specification

## Purpose
Defines requirements for the LRU disk cache manager for TTS audio files — size tracking, metadata persistence, eviction policy, storage pressure response, and orphan file handling.
## Requirements
### Requirement: Cache storage with metadata tracking
The system SHALL track cached audio files via a metadata file (`tts_cache_meta.json`) in the cache directory. Each entry stores the idempotency key, file size in bytes (`long`), and last-access time (epoch millis, `long`). The metadata file is written atomically (write to `.tmp`, fsync, rename). All metadata reads and writes are synchronized via a single lock object.

#### Scenario: Store new audio file
- **WHEN** `storeAudio(key, tmpFile)` is called after a download completes
- **THEN** system atomically renames tmpFile to `{key}.opus`, creates/updates metadata entry with current timestamp and actual file size, persists metadata, and triggers eviction if total size exceeds max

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
When total cache size exceeds the configured max size after a `storeAudio()`, the system SHALL evict files. Orphan files (no metadata, no LRU data) are evicted FIRST. Then tracked entries are evicted in ascending last-access-time order until total size is within the limit. Eviction collects candidates under the metadata lock; file deletion happens outside the lock (best-effort).

#### Scenario: Eviction removes orphans first
- **WHEN** cache exceeds max size and orphan files exist
- **THEN** orphan files are deleted before any tracked entries

#### Scenario: Eviction by LRU after orphans exhausted
- **WHEN** cache still exceeds max after removing all orphans
- **THEN** tracked entries are deleted in ascending lastAccess order until under limit

#### Scenario: File deletion failure during eviction
- **WHEN** a file cannot be deleted during eviction
- **THEN** system logs warning and skips; totalSize may temporarily undercount; self-heals on next startup scan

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
Each successful `storeAudio(key, tmpFile)` SHALL make an opaque revision token for the stored cache entry available to its caller. The current revision for each key SHALL be maintained with cache metadata under the metadata lock. A replacement store, removal, or eviction SHALL invalidate the previous revision for that key. `removeAudioIfCurrent(key, revision)` SHALL remove the audio file and matching metadata/accounting only when the supplied revision is still current; a stale revision SHALL leave the current file and metadata unchanged.

#### Scenario: Stale lookup cleanup preserves newer same-key audio
- **WHEN** lookup A stores audio for a key, lookup B replaces it with a newer store for the same key, and A calls `removeAudioIfCurrent(key, revisionA)` during cancellation cleanup
- **THEN** A's stale revision does not remove B's file, metadata, or accounting

#### Scenario: Current revision removes its cache entry
- **WHEN** `removeAudioIfCurrent(key, revision)` is called with the current revision
- **THEN** the matching audio file and metadata/accounting are removed as one cache mutation

