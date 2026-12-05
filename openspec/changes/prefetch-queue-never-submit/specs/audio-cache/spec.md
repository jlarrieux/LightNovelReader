## ADDED Requirements

### Requirement: Revision-conditional removal
Each successful `storeAudio(key, tmpFile)` SHALL make an opaque revision token for the stored cache entry available to its caller. The current revision for each key SHALL be maintained with cache metadata under the metadata lock. A replacement store, removal, or eviction SHALL invalidate the previous revision for that key. `removeAudioIfCurrent(key, revision)` SHALL remove the audio file and matching metadata/accounting only when the supplied revision is still current; a stale revision SHALL leave the current file and metadata unchanged.

#### Scenario: Stale lookup cleanup preserves newer same-key audio
- **WHEN** lookup A stores audio for a key, lookup B replaces it with a newer store for the same key, and A calls `removeAudioIfCurrent(key, revisionA)` during cancellation cleanup
- **THEN** A's stale revision does not remove B's file, metadata, or accounting

#### Scenario: Current revision removes its cache entry
- **WHEN** `removeAudioIfCurrent(key, revision)` is called with the current revision
- **THEN** the matching audio file and metadata/accounting are removed as one cache mutation
