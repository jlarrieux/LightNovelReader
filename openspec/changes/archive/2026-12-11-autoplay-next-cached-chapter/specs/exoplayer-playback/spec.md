## ADDED Requirements

### Requirement: Reader-owned revision-bound next-chapter handoff
When a reader load has a non-empty next chapter URL, `ReaderFragment` SHALL let the existing `ChapterPrefetcher` confirm the next chapter's cached audio before handing a one-item candidate to `TtsPlaybackService`. The candidate SHALL bind the source chapter URL, next chapter URL, cache key already computed by the prefetch path, the exact cache snapshot confirmed by that operation, and the notification title/text for the next playing item. The service SHALL NOT derive a cache key, parse chapter content, search the cache by chapter URL, or perform network work at chapter completion.

The prefetch result SHALL retain the snapshot revision actually confirmed by its cache fill or revalidation. A result that cannot establish that exact revision SHALL NOT create a candidate. `ReaderFragment` SHALL accept a completion only while its captured reader-load generation and source/next URL pair still match. If the service connection is pending, the fragment MAY retain one pending candidate and SHALL recheck that identity before delivery. The service SHALL retain at most one candidate, replacing it when a newer valid candidate is delivered.

#### Scenario: Confirmed cached audio reaches the service
- **WHEN** prefetch confirms a local audio revision for the loaded chapter's next URL and the reader-load identity still matches
- **THEN** the fragment hands the service the source URL, next URL, precomputed key, exact confirmed snapshot, and next-item notification metadata
- **AND** the service does not derive a key or perform a cache lookup by URL

#### Scenario: Prefetch completion belongs to an old reader load
- **WHEN** the reader load generation or source/next URL pair changes before prefetch completes
- **THEN** the late result is discarded and cannot replace the service's candidate

#### Scenario: Next audio is not confirmed in the cache
- **WHEN** the existing prefetch path does not confirm a current local audio revision
- **THEN** no candidate is delivered and the service follows its existing stop behavior at chapter completion
- **AND** no text is submitted for synthesis

### Requirement: Candidate source and cache revision govern natural advance
On natural ExoPlayer `STATE_ENDED`, after the existing end-of-chapter sleep precedence, the service SHALL advance only when its candidate's source chapter URL matches the chapter that ended and the candidate's captured cache snapshot can be atomically marked loaded while still current. The atomic claim SHALL compare the cache key, file, size, modification time, and opaque revision token under the cache lock, and set the loaded key in that same critical section. The service SHALL start the file from that claimed snapshot.

If the candidate source does not match the chapter that ended, the service SHALL stop that chapter without advancing it. A candidate for a different loaded reader chapter MAY remain available for a later play of its matching source. If the candidate snapshot is no longer current, or its file is missing, the service SHALL clear that candidate, log a warning, and stop; it SHALL NOT switch to a replacement that happens to use the same key. Once claimed, existing loaded-key protections SHALL prevent cache-managed replacement or eviction while the file is playing.

#### Scenario: Confirmed revision remains current at natural completion
- **WHEN** a chapter naturally ends without end-of-chapter sleep and its candidate source matches the ended chapter
- **AND** the candidate's exact cache snapshot is still current
- **THEN** the service atomically claims and plays that snapshot, updates the current URL and key, clears the one-item next pointers, updates notification metadata, and emits the existing PLAYING callback for the next URL

#### Scenario: Same-key cache revision changed after handoff
- **WHEN** a same-key replacement or eviction occurs after candidate confirmation but before natural completion
- **THEN** the service rejects and clears the candidate, logs a warning, and stops without playing the replacement

#### Scenario: Reader has moved to a different source chapter
- **WHEN** the chapter ending in the service does not match the candidate's source URL
- **THEN** that ending cannot consume the candidate or advance to its next URL
- **AND** the service stops the ended chapter while a candidate for another loaded chapter remains eligible only for a later play of its matching source

### Requirement: Handoff lifetime and reader-position boundary
An in-flight or fragment-pending candidate SHALL be invalidated when a new reader load or explicit chapter navigation makes its captured reader-load identity stale. On a new reader load or explicit chapter navigation, `ReaderFragment` SHALL also clear any accepted service candidate when `TtsPlaybackService` is bound, so the prior reader position cannot authorize a later auto-advance. If the reader view is destroyed before the service accepts the candidate, the fragment SHALL discard it. Once accepted, the service owns the candidate independently of the fragment and SHALL retain it while its foreground playback continues, including when the app backgrounds or the fragment unbinds. Unbinding or destroying the fragment alone SHALL NOT clear an accepted service candidate. The candidate is in-memory state and is not restored after process death or service recreation.

Auto-advance SHALL update service playback and the existing notification chapter metadata, but SHALL NOT navigate the reader, replace `ReaderFragment`'s loaded chapter URL or visible chapter content, update the locally saved reading position, or call `ReadingPositionSyncClient.syncPosition()`. Reading-position sync continues to describe the last chapter successfully loaded by the reader; playback progress and the service notification describe the chapter currently playing.

#### Scenario: View is destroyed before and after candidate acceptance
- **WHEN** `ReaderFragment` is destroyed before handing off a candidate
- **THEN** it discards the pending candidate and no auto-advance occurs from that candidate
- **WHEN** the service already accepted the candidate before the fragment is destroyed or unbinds
- **THEN** the service may use it at natural completion without a live fragment

#### Scenario: Reader position changes while the service is bound
- **WHEN** the service has accepted a candidate and a new reader load begins or the user explicitly navigates to another chapter while the service is bound
- **THEN** `ReaderFragment` clears the accepted service candidate, even if the old chapter is still playing
- **AND** the service cannot use that candidate for a later auto-advance
- **WHEN** the fragment only unbinds or is destroyed without a new reader load or explicit navigation
- **THEN** the accepted service candidate remains available to the service

#### Scenario: Audio advances while the reader remains on its loaded chapter
- **WHEN** natural completion advances audio from chapter N to chapter N+1
- **THEN** service playback progress and notification metadata describe chapter N+1
- **AND** the reader URL, visible content, local reading position, and reading-position sync remain on chapter N until another successful reader content load

#### Scenario: Forward 30-second skip reaches chapter end
- **WHEN** a forward 30-second skip reaches the current chapter duration while a next-chapter candidate exists
- **THEN** the existing skip-to-end behavior stops playback without consuming or selecting the candidate
