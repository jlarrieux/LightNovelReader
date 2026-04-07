# TTS Audio Cache — Implementation Tasks

## T1: Create AudioCacheManager with metadata persistence and startup scan
- [ ] Create `tts/AudioCacheManager.java` as singleton
- [ ] `CacheEntry` inner class with `size` (long) and `lastAccess` (long epoch millis)
- [ ] `metaLock` (Object) for all metadata synchronization
- [ ] `entries` (LinkedHashMap<String, CacheEntry>), `orphanSizes` (HashMap<String, Long>), `totalSize` (long), `maxSize` (long)
- [ ] Constructor: read maxSize from SharedPreferences (`tts_cache_max_bytes`, default 2147483648L, non-positive falls back to default)
- [ ] Constructor: load `tts_cache_meta.json` (handle corrupt JSON → treat as empty)
- [ ] Constructor: scan all `.opus` files (exclude `.tmp`), reconcile against loaded metadata (filesystem sizes are ground truth), build orphanSizes for untracked files, discard stale metadata entries
- [ ] `evictToLimit()` → List<File>: collect orphans first (subtract from totalSize), then tracked entries by ascending lastAccess, stop when totalSize <= maxSize. Does NOT persist metadata — caller is responsible for calling `persistMetadata()` after eviction. Returns files to delete
- [ ] `evictByCount(int count)` → List<File>: collect up to `count` entries (orphans first, then tracked by ascending lastAccess), subtract from totalSize. Does NOT persist metadata — caller persists. Returns files to delete
- [ ] Persistence ownership: `persistMetadata()` is called exactly once per public method that mutates metadata (constructor, storeAudio, has with stale cleanup or lazy adoption, touchAccess, onTrimMemory). Eviction methods mutate in-memory state but do not persist — the calling public method persists once after all mutations are complete. `has()` with no mutation (tracked file exists) does NOT persist
- [ ] Constructor: run `evictToLimit()` if totalSize > maxSize (mutates in-memory state), then persist metadata once (includes both reconciliation cleanup and eviction results), delete eviction candidate files outside lock
- [ ] Implement `ComponentCallbacks2` interface with empty `onTrimMemory(int)` and `onConfigurationChanged(Configuration)` stubs, empty `onLowMemory()` stub. Constructor registers via `getApplicationContext().registerComponentCallbacks(this)`. T3 fills in the eviction logic
- [ ] `persistMetadata()` — atomic write (`.tmp` → fsync → rename)
- [ ] Unit tests: constructor with empty dir, with existing metadata, with corrupt metadata, with orphan files, with stale metadata entries, with over-limit requiring eviction

**Specs**: audio-cache (Cache storage, Startup directory scan, Configurable max cache size)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/AudioCacheManager.java`, `app/src/test/java/com/jeannius/lightnovelreader/tts/AudioCacheManagerTest.java`

## T2: Add storeAudio, has, and touchAccess operations
- [ ] `storeAudio(String key, File tmpFile)` → File: rename outside lock, update metadata under lock (subtract old size if overwrite, subtract orphan size if orphan overwrite, add new size), call `evictToLimit()` if over limit, persist metadata, delete eviction files outside lock
- [ ] `has(String key)` → boolean: check file exists, if no file return false (clean stale metadata entry if exists + persistMetadata), lazy adopt orphan (startup-scanned → use orphanSizes, post-startup → use file.length()) + persistMetadata, no LRU update
- [ ] `touchAccess(String key)`: update lastAccess under lock, persist, no-op if no metadata entry
- [ ] Cache key filename safety: keys are 64-char hex SHA-256 from `buildIdempotencyKey()`, used directly as `{key}.opus` without sanitization
- [ ] Metadata-write failure handling: `persistMetadata()` catches IOException, logs warning, does not propagate — in-memory state is authoritative. Apply to storeAudio (after rename succeeds), has (lazy adoption), and touchAccess
- [ ] Unit tests: storeAudio new file, storeAudio overwrite (size accounting), storeAudio orphan overwrite, storeAudio rename failure (IOException propagation), storeAudio metadata-write failure (rename succeeds, metadata write fails — in-memory state correct, no exception), has for tracked/orphan/missing/stale-metadata/post-startup-discovery, has metadata-write failure during lazy adoption (returns true, in-memory state updated), touchAccess tracked/unknown, touchAccess metadata-write failure (in-memory updated, no exception), evict orphans first then LRU, evict stops when under limit, no double-count on lazy adoption

**Specs**: audio-cache (Cache storage, Cache status query, LRU eviction, Read-path access tracking, Cache key filename safety)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/AudioCacheManager.java`, `app/src/test/java/com/jeannius/lightnovelreader/tts/AudioCacheManagerTest.java`
**Depends on**: T1

## T3: Add onTrimMemory storage pressure response
- [ ] Fill in the `onTrimMemory(int level)` stub from T1
- [ ] If level >= TRIM_MEMORY_RUNNING_LOW: call `evictByCount(orphanSizes.size() + ceil(entries.size() * 0.25))` (from T1) to collect orphans + oldest tracked entries, call `persistMetadata()` once after eviction, delete returned files outside lock
- [ ] Unit tests: trim with orphans and tracked entries, trim with only tracked entries, trim count calculation (ceil(N*0.25): 4 entries→1, 5 entries→2, 1 entry→1, 0 entries→0 orphans-only), trim below threshold (level < TRIM_MEMORY_RUNNING_LOW) is no-op, persistMetadata called after eviction

**Specs**: audio-cache (Storage pressure response)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/AudioCacheManager.java`, `app/src/test/java/com/jeannius/lightnovelreader/tts/AudioCacheManagerTest.java`
**Depends on**: T2

## T4: Integrate AudioCacheManager into TtsJobClient
- [ ] Create AudioCacheManager eagerly in TtsJobClient constructor, expose via `getAudioCacheManager()`
- [ ] Add package-private constructor overload for TtsJobClient that accepts an AudioCacheManager (test injection seam)
- [ ] Modify `downloadAudio()`: after streaming to `.tmp`, call `audioCacheManager.storeAudio(key, tmpFile)` instead of direct rename. On IOException from storeAudio, clean up tmpFile and propagate
- [ ] Unit tests: downloadAudio routes through storeAudio (inject test AudioCacheManager via package-private constructor), storeAudio IOException propagates correctly

**Specs**: tts-job-client delta (Download routes through cache manager, storeAudio rename failure)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java`, `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientOfflineTest.java`
**Depends on**: T2

## T5: Integrate AudioCacheManager into TtsOfflineQueue
- [ ] Accept AudioCacheManager as constructor parameter (injected by TtsJobClient when creating TtsOfflineQueue in its constructor)
- [ ] Modify `downloadAudioForReconcile()`: call `audioCacheManager.storeAudio(key, tmpFile)` instead of direct rename. On IOException, treat as DOWNLOAD_IO_ERROR (entry stays in-flight, tmpFile cleaned up, delayed retry)
- [ ] Modify `hasCachedAudio(String key)`: delegate to `audioCacheManager.has(key)` instead of `new File(cacheDir, key + ".opus").exists()`
- [ ] Unit tests: downloadAudioForReconcile routes through storeAudio, hasCachedAudio delegates to has(), storeAudio IOException treated as IO error

**Specs**: tts-offline-queue delta (Reconcile routes through cache manager, Cache check delegates)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueue.java`, `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java` (constructor passes AudioCacheManager to TtsOfflineQueue), `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueueTest.java`
**Depends on**: T2, T4
