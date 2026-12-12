## MODIFIED Requirements

### Requirement: Reader-owned revision-bound next-chapter handoff
When a reader load has a non-empty next chapter URL, `ReaderFragment` SHALL let the existing `ChapterPrefetcher` confirm the next chapter's cached audio before handing a one-item candidate to `TtsPlaybackService`. The candidate SHALL bind the source chapter URL, next chapter URL, cache key already computed by the prefetch path, the exact cache snapshot confirmed by that operation, and the notification title/text for the next playing item. The service SHALL NOT derive a cache key, parse chapter content, search the cache by chapter URL, or perform network work at chapter completion.

The prefetch result SHALL retain the snapshot revision actually confirmed by its cache fill or revalidation. A result that cannot establish that exact revision SHALL NOT create a candidate. `ReaderFragment` SHALL accept a completion only while its captured reader-load generation and source/next URL pair still match. If the service connection is pending, the fragment MAY retain one pending candidate and SHALL recheck that identity before delivery. The service SHALL retain at most one candidate, replacing it when a newer valid candidate is delivered.

The reader SHALL retain its existing prefetch for the chapter it displays. Separately, after an accepted auto-advance candidate actually starts playing, `TtsPlaybackService` SHALL use a service-owned `ChapterPrefetcher` to prefetch at most the one direct next chapter named by that playing candidate's `nextNeighborUrl`. The service owner SHALL start only after the player confirms that the accepted auto-advance candidate is the current chapter and is actually playing. Preparing a candidate or requesting `play()` alone SHALL NOT start service-owned prefetch. The initial manually opened chapter SHALL continue to use only the reader-owned prefetch; service-owned chaining begins when an auto-advanced chapter actually starts.

The service-owned prefetch SHALL use the existing `URLHandler` chapter fetch and `ChapterPrefetcher` pipeline, including the existing pre-rendered-audio lookup or cache revalidation and exact cache-snapshot confirmation. It SHALL offer a confirmed candidate through the existing service candidate-acceptance path. It SHALL NOT submit synthesis work or add a server call kind. The service SHALL follow only the current chapter's direct next link: an empty next link or a direct next chapter without confirmed cached audio SHALL produce no candidate and no later-link lookup. When playback reaches that chapter's end without a ready candidate, it SHALL stop at that chapter without skipping ahead. The system SHALL NOT build a queue deeper than one chapter or a prefetch progress view.

The service-owned `ChapterPrefetcher` SHALL be created lazily only when an accepted auto-advance candidate actually starts playing and has a non-empty direct next link. It SHALL NOT retain a `ReaderFragment`, `Activity`, view, or reader-owned prefetcher. It SHALL read `freeWebNovelSynonyms` and `blockedStrings` through the existing `SaverLoaderUtils.loadSetFromLocal()` app-local sources. It SHALL resolve the notification title with `NovelDatabaseHelper.getNovelByUrl(currentChapterUrl)`, using that row's title when available and the existing `Light Novel Reader` fallback otherwise; it SHALL NOT receive the reader's title. It SHALL use application context so the existing `tts_config` / `tts_prefetch_wifi_only` preference continues to govern this prefetch.

The service and reader SHALL use separate `ChapterPrefetcher` instances and independent generations. Destroying or unbinding the reader SHALL stop only reader-owned prefetch work and SHALL NOT cancel an in-flight service-owned request or shut down the shared offline queue while the service still owns it. The reader view and service owner SHALL each hold an offline-queue lease while active; the existing queue SHALL start for the first owner and shut down only after its last owner releases the lease. Reader teardown SHALL NOT cancel every future tracked by the shared `TtsJobClient` as a way to stop reader-owned prefetch.

`ChapterPrefetcher.cancelPrefetch()` SHALL invalidate the current generation and cancel its active fetch and lookup futures; a completion from an older generation SHALL NOT deliver or restore a service candidate. For a seek or skip within the still-active chapter, the service SHALL invalidate in-flight prefetch and MAY start one fresh generation for the same direct next URL only when no accepted candidate remains current and end-of-chapter sleep is not selected. A skip to the chapter end SHALL NOT wait for an unfinished lookup; it SHALL retain the existing skip-to-end behavior. Opening or explicitly navigating to another chapter, replacing the active playback/provider, or selecting another voice/provider SHALL invalidate the old service generation and clear its old target and candidate before replacement proceeds. Selecting end-of-chapter sleep SHALL invalidate in-flight work, clear the service-owned candidate, and prevent a restart for the current chapter.

Every service transition to stopped playback SHALL invalidate and shut down the service-owned prefetcher, clear its target, and release its offline-queue lease before the service stops itself. This includes explicit stop, playback ending without an accepted candidate, end-of-chapter or timed sleep, player error, and a loaded-audio replacement that stops playback. `onDestroy()` SHALL repeat this release idempotently. A later playback session SHALL create a fresh service owner only after a later accepted auto-advance actually starts playing. The service-owned prefetch SHALL NOT change the existing saved-position contract: prefetch, candidate delivery, preparation, or a `play()` request alone SHALL NOT move the saved position; `ReadingPositionRepository` SHALL continue to save the chapter being heard only when playback actually starts. While the reader remains visible, audio advancement SHALL NOT turn its page or change its displayed chapter or navigation state.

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
