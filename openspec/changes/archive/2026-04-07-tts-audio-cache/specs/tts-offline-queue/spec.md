# tts-offline-queue Specification (Delta)

## Purpose
Extends the tts-offline-queue spec with AudioCacheManager integration for reconcile downloads and cache status checks.

## MODIFIED Requirements

### Requirement: Drain and reconcile on reconnect
#### Scenario: Reconcile download routes through cache manager
- **WHEN** reconcile downloads audio for a completed job
- **THEN** `AudioCacheManager.storeAudio(idempotencyKey, tmpFile)` is called instead of direct file rename; cache manager handles rename, metadata update, and eviction

#### Scenario: storeAudio rename failure during reconcile
- **WHEN** `AudioCacheManager.storeAudio()` throws IOException during reconcile
- **THEN** treated as DOWNLOAD_IO_ERROR — entry remains in in-flight, tmpFile is cleaned up, delayed retry is scheduled via pollExecutor (same as existing I/O error pattern)

### Requirement: Persistent queue with atomic durability
#### Scenario: Cache check delegates to AudioCacheManager
- **WHEN** `hasCachedAudio(idempotencyKey)` is called
- **THEN** system delegates to `AudioCacheManager.has(idempotencyKey)` instead of directly checking file existence; this enables lazy orphan adoption and metadata-aware cache status
