## MODIFIED Requirements

### Requirement: Handoff lifetime and reader-position boundary
An in-flight or fragment-pending candidate SHALL be invalidated when a new reader load or explicit chapter navigation makes its captured reader-load identity stale. On a new reader load or explicit chapter navigation, `ReaderFragment` SHALL also clear any accepted service candidate when `TtsPlaybackService` is bound, so the prior reader position cannot authorize a later auto-advance. If the reader view is destroyed before the service accepts the candidate, the fragment SHALL discard it. Once accepted, the service owns the candidate independently of the fragment and SHALL retain it while its foreground playback continues, including when the app backgrounds or the fragment unbinds. Unbinding or destroying the fragment alone SHALL NOT clear an accepted service candidate. The candidate is in-memory state and is not restored after process death or service recreation.

Auto-advance SHALL update service playback and the existing notification chapter metadata. Only after the existing auto-advance path accepts a candidate and playback reports that candidate as actually playing SHALL the app update its existing locally saved reading position to that chapter and invoke `ReadingPositionSyncClient.syncPosition()` with the candidate's parsed title and previous and next chapter links. The local update SHALL use the existing reading-position records, including the current chapter URL, neighboring links, title-to-URL mapping, and novel record. The service-owned write path SHALL work without a live `ReaderFragment`.

Prefetch, candidate handoff, preparation, or a `play()` request alone SHALL NOT update the saved reading position. A candidate rejected by source or cache-revision checks, a candidate whose playback setup fails or never starts, end-of-chapter sleep, and forward-skip-to-end SHALL NOT move the saved position. If the current chapter has no direct next link, or its directly linked next chapter is missing or not ready, auto-play SHALL stop without skipping ahead; the saved position SHALL remain on the last chapter that actually started playing.

While `ReaderFragment` remains visible, the position update SHALL NOT navigate the reader, replace its loaded chapter URL, change its visible chapter content, or change its in-memory navigation state. The screen may therefore remain on the earlier chapter while the saved position follows playback. On recreation with saved instance state, the fragment SHALL first restore its saved URL, navigation links, and cached chapter text. It SHALL open the saved-position URL through the ordinary content-load path exactly once only when that URL differs from the restored chapter URL, the positive `Novel.id` captured with the restored chapter matches the positive ID resolved for the saved-position URL, and the saved-position row's `lastReadDate` is strictly later than the timestamp captured for the restored chapter. The displayed chapter remains the fallback whenever the saved position is absent or cannot be resolved to a novel row, identity or timestamp metadata is unavailable, the IDs differ, the URLs are equal, or the saved-position timestamp is not later. A fresh launch with an explicit `url` argument SHALL continue to open that requested URL and SHALL NOT reconcile it against the saved position. A selected saved-position URL SHALL be attempted once; if its load fails, returns no content, or cannot complete while offline, the fragment SHALL restore the saved URL, links, novel binding, and cached text without retry. Reconciliation itself SHALL NOT perform a separate position write; a successful ordinary content load SHALL use only its existing position-save path.

A successful reading-position sync describes the latest chapter that actually started playing; playback progress and the service notification describe the chapter currently playing. The server sync SHALL remain asynchronous and best-effort: a sync failure SHALL be logged and dropped without a retry, new user-facing UI, crash, or playback delay. In that case the local position remains advanced and the server may retain an older position until a later successful sync.

#### Scenario: View is destroyed before and after candidate acceptance
- **WHEN** `ReaderFragment` is destroyed before handing off a candidate
- **THEN** it discards the pending candidate and no auto-advance occurs from that candidate
- **WHEN** the service already accepted the candidate before the fragment is destroyed or unbinds
- **THEN** the service may use it at natural completion without a live fragment
- **AND** when that candidate actually starts playing, the service-owned path updates the local position and attempts the existing server sync

#### Scenario: Reader position changes while the service is bound
- **WHEN** the service has accepted a candidate and a new reader load begins or the user explicitly navigates to another chapter while the service is bound
- **THEN** `ReaderFragment` clears the accepted service candidate, even if the old chapter is still playing
- **AND** the service cannot use that candidate for a later auto-advance
- **WHEN** the fragment only unbinds or is destroyed without a new reader load or explicit navigation
- **THEN** the accepted service candidate remains available to the service

#### Scenario: Audio advances while the reader remains on its loaded chapter
- **WHEN** natural completion advances audio from chapter N to chapter N+1 and chapter N+1 actually starts playing
- **THEN** service playback progress and notification metadata describe chapter N+1
- **AND** the reader URL, visible content, and in-memory navigation remain on chapter N while the saved position and any successful server sync attempt describe chapter N+1

#### Scenario: Missing or not-ready direct next chapter
- **WHEN** the current page has no next link, or its direct next chapter has no ready cached audio
- **THEN** prefetch produces no candidate and auto-play stops at the current chapter
- **AND** the saved position remains on the last chapter that actually started playing
- **AND** the app does not search later links or skip over the unavailable chapter

#### Scenario: Prefetch or play request does not move the saved position
- **WHEN** a next chapter is prefetched, handed to the service, prepared, or has `play()` requested but has not reported that it is actually playing
- **THEN** the saved position remains on the last chapter that actually started playing
- **WHEN** the accepted candidate reports that it is actually playing
- **THEN** the service-owned local position update and server sync attempt occur exactly once for that candidate

#### Scenario: Server sync fails after local position update
- **WHEN** the accepted next chapter starts playing and the asynchronous server sync fails
- **THEN** playback continues and the local position remains on that chapter
- **AND** the failed attempt is logged and dropped without retry or new user-facing UI
- **AND** the server may continue to show an older position until a later successful sync

#### Scenario: Forward 30-second skip reaches chapter end
- **WHEN** a forward 30-second skip reaches the current chapter duration while a next-chapter candidate exists
- **THEN** the existing skip-to-end behavior stops playback without consuming or selecting the candidate
- **AND** the saved position does not advance to that candidate

#### Scenario: Recreation opens a newer saved position for the same novel
- **WHEN** the restored chapter URL differs from the saved-position URL, their positive novel IDs match, and the saved-position row has a strictly later `lastReadDate`
- **THEN** the recreated reader opens the saved-position URL once through the ordinary content-load path
- **AND** a reader that remains visible during playback continues to show its already loaded chapter

#### Scenario: No applicable newer saved position exists
- **WHEN** a recreated reader has no saved position, the saved-position URL cannot be resolved to a novel row, the identity or timestamp metadata is unavailable, the novel IDs differ, the URLs are equal, or the saved-position timestamp is equal to or older than the restored chapter timestamp
- **THEN** the fragment keeps the URL, navigation links, and cached text from saved instance state without opening another chapter

#### Scenario: Reconciliation load fails or is offline
- **WHEN** the recreated reader selects a newer same-novel saved position but its one ordinary content-load attempt fails, returns no content, or cannot complete offline
- **THEN** the fragment restores the saved-instance URL, navigation links, novel binding, and cached text
- **AND** it does not retry or perform an additional position write

#### Scenario: Fresh launch honors an explicit chapter URL
- **WHEN** the reader is launched fresh from the library with an explicit `url` argument
- **THEN** it opens the requested URL regardless of the locally saved position

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":null,"sentence":"The position update SHALL NOT navigate the reader, replace `ReaderFragment`'s loaded chapter URL, change its visible chapter content, or change its in-memory navigation state.","replacement":"While `ReaderFragment` remains visible, the position update SHALL NOT navigate the reader, replace its loaded chapter URL, change its visible chapter content, or change its in-memory navigation state."} -->

## Corrections to approved artifacts

Sealed artifact: `Design/design.md`.

Incorrect statement: The Spec phase should modify both the playback reader-position requirement and the fragment lifecycle-safety restoration requirement.

Corrected statement: This delta modifies only the existing `Handoff lifetime and reader-position boundary` requirement, adding the narrowly scoped recreated-reader reconciliation rule while preserving the visible-reader behavior and unrelated clauses.
