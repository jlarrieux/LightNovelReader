# TTS Audio Cache — Design

## Architecture

AudioCacheManager is a singleton class that manages the `getCacheDir()/tts_audio/` directory with LRU eviction and metadata tracking. It sits between the download layer (TtsJobClient, TtsOfflineQueue) and the filesystem.

```
TtsJobClient.downloadAudio() ──┐
                                ├──► AudioCacheManager.storeAudio() ──► tts_audio/{key}.opus
TtsOfflineQueue.reconcile() ───┘

TtsOfflineQueue.hasCachedAudio() ──► AudioCacheManager.has() ──► file + metadata check
```

## Data Model

### Metadata file: `getCacheDir()/tts_cache_meta.json`

JSON object mapping idempotency key to entry metadata:

```json
{
  "a1b2c3...": { "size": 524288, "lastAccess": 1712505600000 },
  "d4e5f6...": { "size": 1048576, "lastAccess": 1712502000000 }
}
```

Fields per entry:
- `size`: `long`, file size in bytes
- `lastAccess`: `long`, epoch milliseconds of last access (set on store, updated on touchAccess)

### In-memory state

```java
private final Object metaLock = new Object();
private final Map<String, CacheEntry> entries = new LinkedHashMap<>(); // key → {size, lastAccess}
private final Map<String, Long> orphanSizes = new HashMap<>(); // key → file size (counted in totalSize but not in LRU)
private long totalSize = 0; // sum of all tracked + orphan file sizes
private long maxSize; // from SharedPreferences, default 2147483648L
```

## Key Operations

### Constructor (startup scan)

1. Load `tts_cache_meta.json` if it exists → parse into `loadedEntries` map. If parse fails (corrupt JSON), treat as empty (all files become orphans)
2. List all `.opus` files in `tts_audio/` (exclude `.tmp` files)
3. Build `fileSet` = set of idempotency keys from filenames (strip `.opus` extension)
4. Read `maxSize` from SharedPreferences (`tts_cache_max_bytes`, default `2147483648L`)
5. Reconciliation (filesystem is ground truth for sizes):
   - For each key in `loadedEntries`:
     - If key in `fileSet`: get actual file size via `file.length()`. Add to `entries` with `{size: actualSize, lastAccess: loadedLastAccess}`. Add `actualSize` to `totalSize`. Remove from `fileSet`
     - If key NOT in `fileSet`: discard (stale metadata, file was deleted externally)
   - For each remaining key in `fileSet` (orphans):
     - Get actual file size via `file.length()`
     - Add to `orphanSizes` with recorded size, add size to `totalSize`
6. Persist cleaned metadata (only entries with existing files)
7. If `totalSize > maxSize`: run `evict()` and delete candidate files (maxSize is already loaded)
8. Register `ComponentCallbacks2` via `context.getApplicationContext().registerComponentCallbacks(this)`

### `storeAudio(String idempotencyKey, File tmpFile)` → `File`

1. Atomic rename: `tmpFile` → `tts_audio/{key}.opus` (outside lock)
2. Under `metaLock`:
   - `long newSize = finalFile.length()`
   - If key exists in `entries`: subtract old `entries.get(key).size` from `totalSize` (overwrite accounting)
   - If key was in `orphanSizes`: subtract `orphanSizes.get(key)` from `totalSize`, remove from `orphanSizes`, add `newSize` to `totalSize` (file may have changed size)
   - Else (new entry): add `newSize` to `totalSize`
   - Create/update entry: `{size: newSize, lastAccess: System.currentTimeMillis()}`
   - Collect eviction candidates if `totalSize > maxSize` (compute list of keys to evict, do NOT delete files yet)
3. Persist metadata to disk (under lock)
4. Release lock
5. Delete eviction candidate files outside lock (best-effort; if delete fails, metadata is already cleaned — orphan will be found on next startup scan)
6. Return the final File

### `has(String idempotencyKey)` → `boolean`

1. Check if `tts_audio/{key}.opus` exists
2. If file does NOT exist: return false
3. Under `metaLock`:
   - If key in `entries`: return true
   - If key in `orphanSizes`: lazy adopt — create entry with `{size: orphanSizes.get(key), lastAccess: currentTime}`, remove from `orphanSizes` (no totalSize change — size was already counted). Persist metadata. Return true
   - Else: file exists but unknown (discovered post-startup, e.g. external file placement). Get actual size via `file.length()`, add size to `totalSize`, create entry with `{size, lastAccess: currentTime}`. Persist metadata. Return true
4. Return false (file doesn't exist)

### `touchAccess(String idempotencyKey)`

1. Under `metaLock`:
   - If key in `entries`: update `lastAccess` to `System.currentTimeMillis()`. Persist metadata
   - Else: no-op

### `evict()` → `List<EvictionCandidate>`

Called under `metaLock`. Returns list of files to delete (deletion happens outside lock).

1. First pass — collect orphans (no LRU order):
   - For each key in `orphanSizes`: add to candidates, subtract `orphanSizes.get(key)` from `totalSize`, remove from `orphanSizes`
   - Stop collecting if `totalSize <= maxSize`
2. Second pass — collect tracked entries by ascending `lastAccess`:
   - Sort `entries` by `lastAccess` ascending
   - For each: add to candidates, subtract size from `totalSize`, remove from `entries`
   - Stop collecting if `totalSize <= maxSize`
3. Persist cleaned metadata (under lock)
4. Return candidates (caller deletes files outside lock)

### `onTrimMemory(int level)`

If `level >= TRIM_MEMORY_RUNNING_LOW`:
1. Under `metaLock`:
   - Collect all orphans + oldest 25% of tracked entries as eviction candidates
   - Update `totalSize`, remove from `entries`/`orphanSizes`
   - Persist metadata
2. Release lock
3. Delete candidate files outside lock (best-effort)

## Metadata Persistence

`tts_cache_meta.json` is written atomically: write to `.tmp`, fsync, rename. Same pattern as TtsOfflineQueue's atomicReplace.

Metadata is persisted after every mutation (storeAudio, lazy adoption in has, touchAccess, eviction). This is acceptable because:
- storeAudio is infrequent (one per chapter download)
- has() with lazy adoption is one-time per orphan
- touchAccess has no callers in this change
- Eviction is rare (only when over max size)

## Integration Points

### TtsJobClient.downloadAudio()

Current: streams to `{key}.opus.tmp`, renames to `{key}.opus`
Changed: streams to `{key}.opus.tmp`, calls `audioCacheManager.storeAudio(key, tmpFile)` which does the rename + metadata update

### TtsOfflineQueue.downloadAudioForReconcile()

Same pattern as TtsJobClient — delegate final file placement to `AudioCacheManager.storeAudio()`

### TtsOfflineQueue.hasCachedAudio()

Current: `new File(cacheDir, key + ".opus").exists()`
Changed: `audioCacheManager.has(key)`

### AudioCacheManager access

`TtsJobClient` creates AudioCacheManager eagerly in constructor, stores as field. Exposes `getAudioCacheManager()` for TtsOfflineQueue to use. TtsOfflineQueue receives it via a new constructor parameter (injected by TtsJobClient when creating the queue).

## Threading

- `metaLock` protects all in-memory state and metadata file writes
- File downloads (streaming bytes) happen outside the lock
- `storeAudio()`: file rename happens outside lock; lock is acquired only for metadata update + eviction candidate collection; file deletion for eviction happens outside lock
- `onTrimMemory` is called on the main thread — lock acquisition must be fast (no I/O under lock except metadata write, which is small)

## Filesystem Failure Contracts

| Operation | Failure mode | Behavior |
|-----------|-------------|----------|
| Metadata read (constructor) | Corrupt/missing JSON | Treat as empty — all files become orphans. Self-heals. |
| Metadata write | IOException | Log warning, continue. In-memory state is authoritative. Crash before next successful write may lose latest entry's metadata — self-heals on next startup scan. |
| File rename in storeAudio | IOException | Propagate to caller (download fails). No metadata update. |
| File delete in eviction | IOException | Log warning, skip file. totalSize may undercount briefly — self-heals on next startup scan. |
| File.length() in startup scan | SecurityException | Skip file, don't count. |
| listFiles() in startup scan | Returns null (permission/path issue) | Treat as empty directory, log warning. |

**Invariant**: in-memory state may temporarily diverge from disk after failures. The startup scan always reconciles to ground truth (actual files on disk). Metadata file is a performance optimization (avoids full scan on every has() call), not the source of truth.

## Decisions

| Decision | Choice | Rationale |
|----------|--------|-----------|
| Metadata format | JSON file | Simple, human-readable, small (one entry per cached chapter ~100 bytes) |
| Metadata persistence | Write-on-mutate | Mutations are infrequent; crash between mutation and persist loses only the latest entry's metadata (self-heals on next startup scan) |
| Orphan eviction priority | Before tracked entries | Orphans have no LRU data and are likely older; evicting them first preserves user-intended cache |
| Lock granularity | Single lock for all metadata | Simple, low contention (mutations are infrequent), avoids complex lock ordering |
| Startup scan | Synchronous in constructor | Cache directory is small (~100s of files), scan is fast (<100ms) |
| LRU read-path | has() does NOT update recency | Per proposal: status checks are read-only to avoid write churn. True LRU recency is only updated by storeAudio (write) and touchAccess (explicit, future callers). This is a write-biased LRU — recently downloaded chapters are kept, not recently queried ones |
