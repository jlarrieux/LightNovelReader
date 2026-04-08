## MODIFIED Requirements

### Requirement: Read-path access tracking
`touchAccess(key)` SHALL update the last-access time in metadata for the given key. No-op if key has no metadata entry. In this change, touchAccess is called by `TtsPlaybackService` on every `play()` invocation (after verifying the file exists) and during auto-advance to the next chapter. This makes LRU ordering reflect actual listening activity, not just download time.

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

#### Scenario: Auto-advance calls touchAccess
- **WHEN** the playback service auto-advances to a cached next chapter
- **THEN** `touchAccess(nextCacheKey)` is called before playback starts
