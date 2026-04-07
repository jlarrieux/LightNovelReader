## Why

Downloaded TTS audio files currently live in `getCacheDir()/tts_audio/` as flat files keyed by idempotency key. Android can evict cache files at any time under storage pressure, there is no size limit, no eviction policy, no way for the UI to show which chapters have cached audio, and no way for the user to manage cache size. As the offline queue drains and reconciles, cached audio will accumulate unbounded. The app needs an LRU disk cache with configurable max size, per-chapter cache status exposed to the UI, and graceful handling of storage pressure.

## What Changes

- Add an `AudioCacheManager` class that wraps the existing `tts_audio/` directory with LRU eviction, size tracking, and cache status queries
- Configurable max cache size (default 2 GB) stored in SharedPreferences. No settings UI in this change — the preference is read-only from code; a settings screen entry is a future enhancement
- LRU eviction: track last-access time (epoch millis, `long`) per file via a metadata file (`tts_cache_meta.json`). Access time is set on `storeAudio()` (write) and updated on `touchAccess()` (explicit read/playback — future callers only). After each `storeAudio()`, if total cache size exceeds max, evict files in ascending access-time order until under the limit
- Cache status query: `has(String idempotencyKey)` returns `true` if the `.opus` file exists in the cache directory. If the file exists but has no metadata entry (orphan from pre-cache-manager era), `has()` lazily adopts it: creates a metadata entry with current timestamp and the file's actual size. The file's size is NOT re-added to the total (already counted by the startup scan). This prevents a user-facing regression where pre-existing cached audio becomes invisible after rollout. `has()` does NOT call `touchAccess()` — status checks are read-only and do not affect LRU ordering (avoids write churn from frequent UI state polls)
- Read-path access tracking: `touchAccess(String idempotencyKey)` is a public method that updates the last-access time in metadata for the given key. It is intended for actual audio consumption (future ExoPlayer playback, out of scope for this change). In this change, only `storeAudio()` sets the initial access time. If the key has no metadata entry, `touchAccess()` is a no-op
- Cache status integration: `TtsOfflineQueue.getState()` already handles chapter-URL-to-idempotency-key resolution via `chapterKeyMap` and `findIdempotencyKeyForChapter()`. The existing `READY`/`OFFLINE_READY` states in `TtsUiState` already represent "cached audio available." No new cache status enum is introduced; the existing `TtsUiState` contract is sufficient
- Integrate with existing download paths: `TtsJobClient.downloadAudio()` and `TtsOfflineQueue.downloadAudioForReconcile()` call `AudioCacheManager.storeAudio()` after download completes (atomic rename from `.tmp` to final). The cache manager updates metadata and triggers eviction if needed
- `AudioCacheManager` is a singleton created eagerly by `TtsJobClient` (same lifecycle as TtsJobClient — app-scoped). It implements `ComponentCallbacks2` and registers itself via `context.getApplicationContext().registerComponentCallbacks(this)` during construction. Unregistration is not needed (app-scoped singleton lives for the process lifetime). On `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` or higher, proactively evicts the oldest 25% of entries by last-access time
- Startup directory scan: on construction, AudioCacheManager scans all `.opus` files in the cache directory. Files with existing metadata entries are loaded. Files without metadata (orphans) are counted toward total cache size but not added to LRU metadata — they have no access time and are evicted FIRST (before any tracked entries) when the cache exceeds max size. This ensures max-size enforcement is correct from the first use, even with pre-existing orphan files
- Metadata concurrency: all metadata reads and writes are synchronized via a single lock object within AudioCacheManager. `storeAudio()`, `has()` (including lazy adoption), `touchAccess()`, and eviction all acquire this lock. The lock scope is metadata-only — file I/O (download streaming) happens outside the lock; only the final metadata update is locked
- Cache key: the existing idempotency key (`{hash}.opus` filename) is the cache key. No change to key derivation

## Capabilities

### New Capabilities
- `audio-cache`: LRU disk cache management for TTS audio — size tracking, metadata persistence, eviction policy, storage pressure response

### Modified Capabilities
- `tts-job-client`: `downloadAudio()` delegates final file placement and metadata tracking to `AudioCacheManager.storeAudio()` instead of writing directly
- `tts-offline-queue`: `downloadAudioForReconcile()` delegates final file placement to `AudioCacheManager.storeAudio()`; `hasCachedAudio()` delegates to `AudioCacheManager.has()`

## Out of Scope

- ExoPlayer / MediaSession integration (separate change)
- Chapter prefetching (separate change)
- Novel-level or library-level cache management UI (future)
- Bulk metadata migration of existing files (startup scan counts orphan sizes for max-size enforcement but does NOT create metadata entries for them — metadata is only created lazily by `has()` on first query or by `storeAudio()` on re-download)
- Cache encryption or DRM

## Impact

- **New file**: `tts/AudioCacheManager.java`
- **Modified files**: `tts/TtsJobClient.java` (downloadAudio final file path), `tts/TtsOfflineQueue.java` (downloadAudioForReconcile, hasCachedAudio delegation)
- **Settings**: New SharedPreferences entry for max cache size (`tts_cache_max_bytes`, type `long`, default `2147483648L` (2 GB)). No settings UI in this change — code-only preference
- **Storage**: Cache directory unchanged (`getCacheDir()/tts_audio/`), new metadata file (`getCacheDir()/tts_cache_meta.json`)
- **Application lifecycle**: AudioCacheManager registers ComponentCallbacks2 for storage pressure
