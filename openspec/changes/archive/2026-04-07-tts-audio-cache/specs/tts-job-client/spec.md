# tts-job-client Specification (Delta)

## Purpose
Extends the tts-job-client spec with AudioCacheManager integration for the download path.

## MODIFIED Requirements

### Requirement: Download completed audio
#### Scenario: Download routes through cache manager
- **WHEN** audio download completes successfully (file written to `.tmp`)
- **THEN** `AudioCacheManager.storeAudio(idempotencyKey, tmpFile)` is called instead of direct file rename; cache manager handles rename, metadata update, and eviction

#### Scenario: storeAudio rename failure during download
- **WHEN** `AudioCacheManager.storeAudio()` throws IOException (rename failed)
- **THEN** exception propagates through the existing download error path; tmpFile is cleaned up by the caller; future completes exceptionally with TtsJobException
