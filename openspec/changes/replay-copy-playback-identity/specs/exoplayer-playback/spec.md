## MODIFIED Requirements

### Requirement: Reader-owned revision-bound next-chapter handoff
When a reader load has a non-empty next chapter URL, `ReaderFragment` SHALL let the existing `ChapterPrefetcher` confirm the next chapter's cached audio before handing a one-item candidate to `TtsPlaybackService`. The candidate SHALL bind the source chapter URL, next chapter URL, cache key already computed by the prefetch path, the exact cache snapshot confirmed by that operation, and the notification title/text for the next playing item, and the immutable replayCopyId (zero for a canonical reader or the positive replay row ID for a copy). The service SHALL NOT derive a cache key, parse chapter content, search the cache by chapter URL, or perform network work at chapter completion.

The prefetch result SHALL retain the snapshot revision actually confirmed by its cache fill or revalidation. A result that cannot establish that exact revision SHALL NOT create a candidate. `ReaderFragment` SHALL accept a completion only while its captured reader-load generation and source/next URL pair still match. If the service connection is pending, the fragment MAY retain one pending candidate and SHALL recheck that identity before delivery. The service SHALL retain at most one candidate, replacing it when a newer valid candidate is delivered.

A reader-handed candidate SHALL be accepted only when its replayCopyId equals both the explicitly installed bound-reader identity and the playback-session identity currently producing audio. A service-owned prefetch candidate offered without a live reader SHALL inherit the ID of the candidate that actually started playing and SHALL match the bound-reader identity retained from the current service lifetime and the playback-session identity. An unset identity SHALL fail closed and SHALL remain distinct from canonical ID zero. URLs, titles, and hosts SHALL NOT establish identity.

Before a reader changes identity, it SHALL invalidate its reader-owned handoff and prefetch, request the service identity handoff, and withhold candidate delivery until the service confirms that it cleared the accepted candidate and service-owned prefetch and installed the new ID. The service SHALL clear those candidates and prefetch before adopting a different ID. Copy loads SHALL remain gated on that confirmation. Canonical chapter loads SHALL proceed without waiting for service binding or acknowledgement; until canonical ID zero is acknowledged, they SHALL retain manual playback but offer no automatic-advance candidate.

The reader SHALL retain its existing prefetch for the chapter it displays. Separately, after an accepted auto-advance candidate actually starts playing, `TtsPlaybackService` SHALL use a service-owned `ChapterPrefetcher` to prefetch at most the one direct next chapter named by that playing candidate's `nextNeighborUrl`. The service owner SHALL start only after the player confirms that the accepted auto-advance candidate is the current chapter and is actually playing. Preparing a candidate or requesting `play()` alone SHALL NOT start service-owned prefetch. The initial manually opened chapter SHALL continue to use only the reader-owned prefetch; service-owned chaining begins when an auto-advanced chapter actually starts.

The service-owned prefetch SHALL use the existing `URLHandler` chapter fetch and `ChapterPrefetcher` pipeline, including the existing pre-rendered-audio lookup or cache revalidation and exact cache-snapshot confirmation. It SHALL carry the replayCopyId of the playing candidate onto every candidate it creates and offer a confirmed candidate through the existing identity-checked service candidate-acceptance path. It SHALL NOT submit synthesis work or add a server call kind. The service SHALL follow only the current chapter's direct next link: an empty next link or a direct next chapter without confirmed cached audio SHALL produce no candidate and no later-link lookup. When playback reaches that chapter's end without a ready candidate, it SHALL stop at that chapter without skipping ahead. The system SHALL NOT build a queue deeper than one chapter or a prefetch progress view.

The service-owned `ChapterPrefetcher` SHALL be created lazily only when an accepted auto-advance candidate actually starts playing and has a non-empty direct next link. It SHALL NOT retain a `ReaderFragment`, `Activity`, view, or reader-owned prefetcher. It SHALL read `freeWebNovelSynonyms` and `blockedStrings` through the existing `SaverLoaderUtils.loadSetFromLocal()` app-local sources. It SHALL resolve the notification title with `NovelDatabaseHelper.getNovelByUrl(currentChapterUrl)`, using that row's title when available and the existing `Light Novel Reader` fallback otherwise; it SHALL NOT receive the reader's title. It SHALL use application context so the existing `tts_config` / `tts_prefetch_wifi_only` preference continues to govern this prefetch.

The service and reader SHALL use separate `ChapterPrefetcher` instances and independent generations. Destroying or unbinding the reader SHALL stop only reader-owned prefetch work and SHALL NOT cancel an in-flight service-owned request or shut down the shared offline queue while the service still owns it. The reader view and service owner SHALL each hold an offline-queue lease while active; the existing queue SHALL start for the first owner and shut down only after its last owner releases the lease. Reader teardown SHALL NOT cancel every future tracked by the shared `TtsJobClient` as a way to stop reader-owned prefetch.

`ChapterPrefetcher.cancelPrefetch()` SHALL invalidate the current generation and cancel its active fetch and lookup futures; a completion from an older generation SHALL NOT deliver or restore a service candidate. For a seek or skip within the still-active chapter, the service SHALL invalidate in-flight prefetch and MAY start one fresh generation for the same direct next URL only when no accepted candidate remains current and end-of-chapter sleep is not selected. A skip to the chapter end SHALL NOT wait for an unfinished lookup; it SHALL retain the existing skip-to-end behavior. Opening or explicitly navigating to another chapter, replacing the active playback/provider, or selecting another voice/provider SHALL invalidate the old service generation and clear its old target and candidate before replacement proceeds. Selecting end-of-chapter sleep SHALL invalidate in-flight work, clear the service-owned candidate, and prevent a restart for the current chapter.

Every service transition to stopped playback SHALL invalidate and shut down the service-owned prefetcher, clear its target, and release its offline-queue lease before the service stops itself. This includes explicit stop, playback ending without an accepted candidate, end-of-chapter or timed sleep, player error, and a loaded-audio replacement that stops playback. `onDestroy()` SHALL repeat this release idempotently. A later playback session SHALL create a fresh service owner only after a later accepted auto-advance actually starts playing. The service-owned prefetch SHALL NOT change existing saved-position timing: prefetch, candidate delivery, preparation, or a `play()` request alone SHALL NOT move the saved position; after a candidate actually starts playing, canonical candidates SHALL continue through `ReadingPositionRepository`, while positive replayCopyId candidates SHALL use only the copy-row save by ID. While the reader remains visible, audio advancement SHALL NOT turn its page or change its displayed chapter or navigation state.

#### Scenario: Copy candidate preserves replay identity
- **WHEN** a copy reader's prefetch confirms the direct next chapter
- **THEN** the candidate carries that copy row ID along with the source, next URL, confirmed cache snapshot, and notification metadata
- **AND** the service accepts it only after the reader and playing-session identities both match

#### Scenario: Reader prefetch and service continuation have separate owners
- **WHEN** the reader loads a chapter with a next link
- **THEN** its reader-owned prefetch confirms and offers that chapter's cached audio through the existing candidate handoff
- **AND** no service-owned prefetch starts for that manually opened chapter
- **WHEN** an accepted auto-advance candidate later starts playing
- **THEN** the service-owned prefetch starts for only that playing chapter's direct next link, independently of the reader view

#### Scenario: Service prefetch starts only after actual auto-advanced playback
- **WHEN** an auto-advance candidate is prepared or `play()` is requested but the player has not confirmed that candidate is actually playing
- **THEN** no service-owned next-chapter request starts
- **WHEN** the player confirms that the current accepted auto-advance candidate is playing
- **THEN** the service starts one prefetch request for that candidate's direct next link

#### Scenario: Direct next chapter is absent or not ready
- **WHEN** the playing chapter has no direct next link or the direct next chapter has no confirmed cached audio
- **THEN** the service offers no candidate and does not inspect a later link
- **AND** playback stops at the current chapter's natural end without skipping ahead
- **AND** the saved position remains on the last chapter that actually started playing

#### Scenario: Reader view closes during service-owned prefetch
- **WHEN** the reader view is destroyed while a service-owned fetch or audio lookup is in flight
- **THEN** the reader shuts down only its own prefetcher and releases its own offline-queue lease
- **AND** the service request may complete and offer a candidate if its service generation is still current
- **AND** the shared offline queue remains active while the service owner retains its lease

#### Scenario: Seek or within-chapter skip invalidates an unfinished request
- **WHEN** the user seeks or skips within a chapter while service-owned prefetch is in flight
- **THEN** the service invalidates that generation so its late completion cannot offer a candidate
- **AND** if playback remains active with no current accepted candidate and no end-of-chapter sleep, the service may start one fresh request for the same direct next URL
- **WHEN** a skip reaches the chapter end
- **THEN** the service does not wait for unfinished prefetch work and preserves the existing skip-to-end behavior

#### Scenario: Chapter or voice/provider replacement invalidates old service context
- **WHEN** the user opens or explicitly navigates to another chapter, replaces active playback/provider, or selects another voice/provider
- **THEN** the service invalidates its in-flight generation and clears the old service-owned target and candidate before replacement proceeds
- **AND** the reader-owned prefetch for the chapter it displays remains independent
- **AND** service-owned chaining resumes only after a later accepted auto-advance actually starts playing

#### Scenario: End-of-chapter sleep prevents service prefetch from continuing
- **WHEN** the user selects end-of-chapter sleep while service-owned prefetch is active
- **THEN** the service invalidates the in-flight generation, clears its service-owned candidate, and does not restart prefetch for that chapter
- **AND** the existing completion policy stops playback at the chapter end

#### Scenario: Every stopped service releases its prefetch owner
- **WHEN** playback is explicitly stopped, ends without a ready candidate, reaches a sleep boundary, a forward skip reaches the chapter end, encounters a player error, replaces loaded audio by stopping, or the service is destroyed
- **THEN** the service invalidates and shuts down its service-owned prefetcher and releases its offline-queue lease
- **AND** no completion from the old generation can restore a candidate or restart prefetch
- **AND** repeated cleanup during `onDestroy()` has no additional effect

#### Scenario: Wi-Fi-only setting applies to service-owned prefetch
- **WHEN** `tts_prefetch_wifi_only` is enabled and the active network is not Wi-Fi
- **THEN** the service-owned `ChapterPrefetcher` skips the request under the same existing preference check used by the reader

#### Scenario: Service-owned prefetch does not turn the visible reader
- **WHEN** service-owned prefetch confirms audio or playback auto-advances while `ReaderFragment` remains visible
- **THEN** the reader remains on its loaded chapter and does not navigate or change its in-memory chapter state
- **AND** the existing saved-position contract continues to follow the chapter actually being heard only after playback starts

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

Before natural advance, the service SHALL also recheck candidate identity. A reader-handed candidate is eligible only when its replayCopyId equals both the bound-reader identity and the playing-session identity. A service-owned candidate with no live reader is eligible only when its inherited ID matches the retained bound-reader identity and the playing-session identity. If either required identity is unset or differs, the service SHALL reject and clear the candidate, log the mismatch, and stop without advancing or saving. Matching source URLs or cache keys do not override an identity mismatch.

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

#### Scenario: Copy playback rejects a canonical candidate for the same chapter URL
- **WHEN** a replay copy is playing and a canonical candidate has the same source chapter URL and current cache snapshot
- **THEN** the service rejects it because its replayCopyId does not match both service identities
- **AND** no auto-advance or position save occurs

#### Scenario: Canonical playback rejects a copy candidate for the same chapter URL
- **WHEN** canonical playback is active and a positive-ID copy candidate has the same source chapter URL and current cache snapshot
- **THEN** the service rejects it because its replayCopyId does not match both service identities
- **AND** no auto-advance or position save occurs

#### Scenario: Copy playback rejects another copy candidate for the same chapter URL
- **WHEN** copy A is playing and a candidate for copy B has the same source chapter URL and current cache snapshot
- **THEN** the service rejects it because its replayCopyId does not match both service identities
- **AND** no auto-advance or position save occurs

#### Scenario: Service-owned candidate remains eligible after reader unbind
- **WHEN** no reader is bound and a service-owned candidate inherits the ID of the playing candidate
- **THEN** it remains eligible only while that ID matches the retained bound-reader identity and playing-session identity
- **AND** a candidate with a different inherited ID is rejected even when its source URL is equal

### Requirement: Handoff lifetime and reader-position boundary
An in-flight or fragment-pending candidate SHALL be invalidated when a new reader load or explicit chapter navigation makes its captured reader-load identity stale. On a new reader load or explicit chapter navigation, `ReaderFragment` SHALL also clear any accepted service candidate when `TtsPlaybackService` is bound, so the prior reader position cannot authorize a later auto-advance. If the reader view is destroyed before the service accepts the candidate, the fragment SHALL discard it. Once accepted, the service owns the candidate independently of the fragment and SHALL retain it while its foreground playback continues, including when the app backgrounds or the fragment unbinds. Unbinding or destroying the fragment alone SHALL NOT clear an accepted service candidate. The candidate is in-memory state and is not restored after process death or service recreation.

The service SHALL track the identity of the last explicitly bound reader separately from the identity of the playback session currently producing audio. An unset reader identity SHALL not be treated as canonical ID zero. On every identity switch, including canonical-to-copy, copy-to-canonical, and copy-to-copy, the service SHALL clear the accepted candidate, pending position candidate, and service-owned prefetch before adopting the new bound-reader identity. The switch SHALL be symmetric and SHALL apply even when URLs are equal. Copy content SHALL wait until that clear and identity acknowledgement succeed; canonical content SHALL NOT wait for service binding or identity acknowledgement.

Installing a different reader identity SHALL NOT relabel audio already playing. A manual play request carries the requesting reader ID, but the playing-session identity SHALL change only after that request actually starts. An accepted next candidate SHALL establish its own playing-session identity only after playback actually starts. Pause and resume retain the current identity. Reader unbind or view destruction SHALL preserve both service identities and SHALL NOT cancel a matching service-owned prefetch; it releases only reader-owned work.

Auto-advance SHALL update service playback and the existing notification chapter metadata. Only after an accepted candidate reports that playback actually started SHALL the service save the advanced position. A candidate with canonical ID zero SHALL use the existing ReadingPositionRepository.saveReadingPosition and its existing ReadingPositionSyncClient path, unchanged. A candidate with a positive replayCopyId SHALL call only NovelDatabaseHelper.saveReplayCopyPosition using that row ID, candidate chapter URL and label, timestamp, and neighbor links; it SHALL NOT call ReadingPositionRepository.saveReadingPosition or ReadingPositionSyncClient and SHALL NOT touch shared position files, the canonical row or its notes, server position sync, or cloud/Drive backup. If the copy-only save reports zero affected rows, the service SHALL log a line and return normally without a canonical fallback; deletion of the copy row during playback SHALL not crash. Runtime save failures SHALL remain contained by the existing callback handling and SHALL NOT fall back to a canonical save. The canonical local update SHALL continue to use the existing reading-position records, including the current chapter URL, neighboring links, title-to-URL mapping, and novel record. The service-owned write path SHALL work without a live `ReaderFragment`.

Prefetch, candidate handoff, preparation, or a `play()` request alone SHALL NOT update the saved reading position. A candidate rejected by source or cache-revision checks, a candidate whose playback setup fails or never starts, end-of-chapter sleep, and forward-skip-to-end SHALL NOT move the saved position. If the current chapter has no direct next link, or its directly linked next chapter is missing or not ready, auto-play SHALL stop without skipping ahead; the saved position SHALL remain on the last chapter that actually started playing.

While `ReaderFragment` remains visible, the position update SHALL NOT navigate the reader, replace its loaded chapter URL, change its visible chapter content, or change its in-memory navigation state. The screen may therefore remain on the earlier chapter while the saved position follows playback. When saving instance state for recreation, the fragment SHALL capture the displayed chapter's positive `Novel.id` and its `lastReadDate` when available. On recreation, it SHALL first restore its saved URL, navigation links, and cached chapter text, then bind `currentNovel` and its notes title value from the local database row identified by the captured `Novel.id`. This binding SHALL NOT depend on an exact match for the restored chapter URL, which may be older than the URL now stored on that row, and SHALL remain in place if reconciliation is skipped or its load attempt fails. It SHALL open the saved-position URL through the ordinary content-load path exactly once only when that URL differs from the restored chapter URL, the positive `Novel.id` captured with the restored chapter matches the positive ID resolved for the saved-position URL, and the saved-position row's `lastReadDate` is strictly later than the timestamp captured for the restored chapter. The displayed chapter remains the fallback whenever the saved position is absent or cannot be resolved to a novel row, identity or timestamp metadata is unavailable, the IDs differ, the URLs are equal, or the saved-position timestamp is not later. If the captured ID is absent or its row is missing, the fragment SHALL still restore the saved chapter and cached text without a network request, but SHALL NOT guess a notes binding from its potentially stale URL, title, or host. A fresh launch with an explicit `url` argument SHALL continue to open that requested URL and SHALL NOT reconcile it against the saved position. A selected saved-position URL SHALL be attempted once; if its load fails, returns no content, or cannot complete while offline, the fragment SHALL restore the saved URL, links, the ID-based novel binding when available, and cached text without retry. Reconciliation itself SHALL NOT perform a separate position write; a successful ordinary content load SHALL use only its existing position-save path.

For canonical playback, a successful reading-position sync describes the latest chapter that actually started playing; playback progress and the service notification describe the chapter currently playing. The server sync SHALL remain asynchronous and best-effort: a sync failure SHALL be logged and dropped without a retry, new user-facing UI, crash, or playback delay. In that case the local position remains advanced and the server may retain an older position until a later successful sync.

#### Scenario: View is destroyed before and after candidate acceptance
- **WHEN** `ReaderFragment` is destroyed before handing off a candidate
- **THEN** it discards the pending candidate and no auto-advance occurs from that candidate
- **WHEN** the service already accepted the candidate before the fragment is destroyed or unbinds
- **THEN** the service may use it at natural completion without a live fragment
- **AND** when that candidate actually starts playing, the service saves by its candidate identity; only a canonical candidate uses the existing server sync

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
- **THEN** the service writes the position exactly once through the canonical repository for ID zero or the copy-row method for a positive ID, with server sync only for the canonical branch

#### Scenario: Server sync fails after local position update
- **WHEN** a canonical next-chapter candidate starts playing and its asynchronous server sync fails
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
- **AND** it retains the notes binding resolved from the captured `Novel.id` when that row exists, even if the restored chapter URL no longer resolves
- **AND** if that ID or row is unavailable, it leaves notes unbound and does not infer another novel

#### Scenario: Reconciliation load fails or is offline
- **WHEN** the recreated reader selects a newer same-novel saved position but its one ordinary content-load attempt fails, returns no content, or cannot complete offline
- **THEN** the fragment restores the saved-instance URL, navigation links, cached text, and the database row bound by the captured `Novel.id` when available
- **AND** it does not retry or perform an additional position write

#### Scenario: Restored chapter URL no longer resolves to its novel row
- **WHEN** the displayed chapter URL in saved instance state is older than the URL stored in the novel row and the saved state contains that row's positive `Novel.id`
- **THEN** the recreated reader binds its novel and notes data from the database by the captured ID without requiring the old chapter URL to resolve
- **AND** that binding remains available when reconciliation is skipped or its one load attempt falls back to the displayed chapter

#### Scenario: Fresh launch honors an explicit chapter URL
- **WHEN** the reader is launched fresh from the library with an explicit `url` argument
- **THEN** it opens the requested URL regardless of the locally saved position

#### Scenario: A different reader identity clears old service work before loading
- **WHEN** the user switches between canonical playback, a copy, or another copy, including with the same chapter URL
- **THEN** the service clears the accepted candidate, pending position candidate, and service-prefetch generation before adopting the new bound identity
- **AND** copy loading waits for acknowledgement while canonical content loads without waiting for binding

#### Scenario: Manual playback changes identity only after playback starts
- **WHEN** a different reader requests manual playback while audio from the previous identity is still playing
- **THEN** the existing audio retains its playing-session identity until the player confirms the new manual request actually started
- **AND** only then may candidates for the new reader identity be accepted

#### Scenario: Reader unbind keeps the service-owned prefetch identity
- **WHEN** the reader unbinds while a matching service-owned prefetch is in flight
- **THEN** the bound-reader and playing-session identities remain installed and the service prefetch may complete without a live reader
- **AND** reader teardown releases only reader-owned handoff and prefetch work

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Reader-owned revision-bound next-chapter handoff","scenario":null,"sentence":"The candidate SHALL bind the source chapter URL, next chapter URL, cache key already computed by the prefetch path, the exact cache snapshot confirmed by that operation, and the notification title/text for the next playing item.","replacement":"The candidate SHALL bind the source chapter URL, next chapter URL, cache key already computed by the prefetch path, the exact cache snapshot confirmed by that operation, and the notification title/text for the next playing item, and the immutable replayCopyId (zero for a canonical reader or the positive replay row ID for a copy)."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Reader-owned revision-bound next-chapter handoff","scenario":null,"sentence":"It SHALL offer a confirmed candidate through the existing service candidate-acceptance path.","replacement":"It SHALL carry the replayCopyId of the playing candidate onto every candidate it creates and offer a confirmed candidate through the existing identity-checked service candidate-acceptance path."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Reader-owned revision-bound next-chapter handoff","scenario":null,"sentence":"The service-owned prefetch SHALL NOT change the existing saved-position contract: prefetch, candidate delivery, preparation, or a `play()` request alone SHALL NOT move the saved position; `ReadingPositionRepository` SHALL continue to save the chapter being heard only when playback actually starts.","replacement":"The service-owned prefetch SHALL NOT change existing saved-position timing: prefetch, candidate delivery, preparation, or a `play()` request alone SHALL NOT move the saved position; after a candidate actually starts playing, canonical candidates SHALL continue through `ReadingPositionRepository`, while positive replayCopyId candidates SHALL use only the copy-row save by ID."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":null,"sentence":"Only after the existing auto-advance path accepts a candidate and playback reports that candidate as actually playing SHALL the app update its existing locally saved reading position to that chapter and invoke `ReadingPositionSyncClient.syncPosition()` with the candidate's parsed title and previous and next chapter links.","replacement":"Only after an accepted candidate reports that playback actually started SHALL the service save the advanced position."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":null,"sentence":"The local update SHALL use the existing reading-position records, including the current chapter URL, neighboring links, title-to-URL mapping, and novel record.","replacement":"The canonical local update SHALL continue to use the existing reading-position records, including the current chapter URL, neighboring links, title-to-URL mapping, and novel record."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":null,"sentence":"A successful reading-position sync describes the latest chapter that actually started playing; playback progress and the service notification describe the chapter currently playing.","replacement":"For canonical playback, a successful reading-position sync describes the latest chapter that actually started playing; playback progress and the service notification describe the chapter currently playing."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":"View is destroyed before and after candidate acceptance","sentence":"- **AND** when that candidate actually starts playing, the service-owned path updates the local position and attempts the existing server sync","replacement":"- **AND** when that candidate actually starts playing, the service saves by its candidate identity; only a canonical candidate uses the existing server sync"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":"Prefetch or play request does not move the saved position","sentence":"- **THEN** the service-owned local position update and server sync attempt occur exactly once for that candidate","replacement":"- **THEN** the service writes the position exactly once through the canonical repository for ID zero or the copy-row method for a positive ID, with server sync only for the canonical branch"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Handoff lifetime and reader-position boundary","scenario":"Server sync fails after local position update","sentence":"- **WHEN** the accepted next chapter starts playing and the asynchronous server sync fails","replacement":"- **WHEN** a canonical next-chapter candidate starts playing and its asynchronous server sync fails"} -->
