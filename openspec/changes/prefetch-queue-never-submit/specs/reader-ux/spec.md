## MODIFIED Requirements

### Requirement: TTS launch is user-triggered only
The TTS flow SHALL only be initiated when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS. When the user taps Speak, the system SHALL first check `TtsProviderManager.getSelectedProvider()`. If Voice Aloud Reader is selected, the existing external-app launch runs unchanged. If S1-mini is selected, the system SHALL check `AudioCacheManager.has(key)` using a key computed via `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)`. If cached, play immediately via ExoPlayer. If not cached, the system SHALL perform only the pre-rendered-audio lookup. A pre-rendered hit is downloaded and cached, and playback starts when that Play request's own future completes. `TtsOfflineQueue.StateListener` may report cached audio or legacy in-flight work, but does not trigger playback for a pre-rendered Play hit. When audio is not cached and connectivity is unavailable, the lookup returns any miss reason, or the lookup fails with a connectivity error, the system SHALL show the plain message "not ready yet" promptly. This Play request SHALL NOT show a progress spinner, submit POST /api/tts/jobs, poll a job, enqueue chapter text, or retry automatically. After upgrade, legacy queued entries are retired and prefetch produces no queue status.

#### Scenario: User opens novel from library
- **WHEN** the user taps a novel in the library and content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User navigates to next chapter
- **WHEN** the user taps the Next button and new chapter content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User taps Speak with content already loaded
- **WHEN** content is already loaded in the reader and the user taps Speak
- **THEN** the TTS provider selection flow is initiated (checking saved preference, showing chooser if needed) instead of directly calling `launchTtsApp()`

#### Scenario: User taps Speak with cached S1-mini audio
- **WHEN** content is loaded, user taps Speak, S1-mini is selected provider, and `AudioCacheManager.has(key)` returns true
- **THEN** playback starts immediately via ExoPlayer — no TTS job submitted

#### Scenario: User taps Speak with uncached S1-mini audio and rendered audio exists
- **WHEN** content is loaded, user taps Speak, S1-mini is selected provider, `AudioCacheManager.has(key)` returns false, and the pre-rendered lookup returns audio
- **THEN** the audio is downloaded, cached, and played; no TTS job is submitted or polled

#### Scenario: User taps Speak with uncached S1-mini audio and no rendered audio
- **WHEN** the pre-rendered lookup returns any miss reason
- **THEN** the UI promptly shows "not ready yet" without a spinner, job submission, polling, offline-queue write, or automatic retry

#### Scenario: User taps Speak while offline
- **WHEN** content is loaded, S1-mini is selected provider, `AudioCacheManager.has(key)` returns false, and connectivity is unavailable
- **THEN** the UI promptly shows "not ready yet" without a lookup, spinner, job submission, polling, offline-queue write, or automatic retry

#### Scenario: User taps Speak with Voice Aloud Reader selected
- **WHEN** content is loaded, user taps Speak, Voice Aloud Reader is selected provider
- **THEN** existing external-app launch runs unchanged — no ExoPlayer involvement regardless of cache state

#### Scenario: User taps Speak with no content loaded
- **WHEN** no content is loaded and the user taps Speak
- **THEN** content is loaded first, then the TTS provider selection flow is initiated after loading completes

#### Scenario: Prefetch does not change current chapter display
- **WHEN** the reader prefetches an existing render for the next chapter
- **THEN** the current chapter's text and Play result remain unchanged, and prefetch does not show a queue or generation message

### Requirement: ReaderFragment cleanup on destroy
ReaderFragment SHALL clean up in `onDestroyView()` in this order: (1) `prefetcher.shutdown()`, (2) unregister `PlaybackStateListener`, (3) `unbindService()`, (4) `removeStateListener()`, (5) `cancelAll()`, (6) `shutdownOfflineQueue()`. If PLAYING/PAUSED, the foreground notification keeps the service alive.

#### Scenario: Fragment destroyed during pre-rendered lookup
- **WHEN** the fragment is destroyed while prefetch or Play is performing a pre-rendered lookup
- **THEN** tracked futures are canceled, owned partial files are cleaned up, cached audio is not deleted, and no job submission or job DELETE is sent

### Requirement: TTS status driven by StateListener
ReaderFragment SHALL register a TtsOfflineQueue.StateListener via client.getOfflineQueue().addStateListener() and also call getState(currentChapterUrl) for the active chapter. The listener SHALL report cached-audio and pre-upgrade in-flight states only; after startup cleanup it SHALL NOT report QUEUED or SUBMITTING for retired entries. Listener SHALL be removed in onDestroyView() before shutdownOfflineQueue().

#### Scenario: Legacy in-flight chapter shows generating status
- **WHEN** a pre-upgrade job remains in the in-flight file and is still processing
- **THEN** the UI may display its `GENERATING` state until reconciliation reaches a terminal result

#### Scenario: Listener removed before shutdown
- **WHEN** onDestroyView() is called
- **THEN** removeStateListener() is called first, then shutdownOfflineQueue(), preventing callbacks during teardown

### Requirement: Offline queue lifecycle in fragment
onViewCreated() SHALL call startOfflineQueue(context) to retire legacy outgoing queue entries, recover pre-upgrade in-flight records, and begin connectivity monitoring. onDestroyView() teardown follows the canonical order defined in "ReaderFragment cleanup on destroy" above: (1) prefetcher.shutdown(), (2) unregister PlaybackStateListener, (3) unbindService(), (4) removeStateListener(), (5) cancelAll(), (6) shutdownOfflineQueue().

#### Scenario: Prefetcher created in onViewCreated
- **WHEN** onViewCreated() runs
- **THEN** `ChapterPrefetcher` is instantiated (after startOfflineQueue + addStateListener)

#### Scenario: Prefetch triggered after content load
- **WHEN** loadNovelContent() completes successfully and nextLink is non-empty
- **THEN** `if (prefetcher != null) prefetcher.prefetch(nextLink, freeNovelSynonyms, blockedStringsSet)` is called

#### Scenario: Prefetcher shutdown on destroy
- **WHEN** onDestroyView() is called
- **THEN** `prefetcher.shutdown()` is called first (before removeStateListener/cancelAll/shutdownOfflineQueue)

#### Scenario: Connectivity monitoring starts with fragment
- **WHEN** the ReaderFragment view is created
- **THEN** startup retires old outgoing entries before connectivity monitoring and begins legacy in-flight reconciliation

### Requirement: buildIdempotencyKey promoted to public static
`TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)` SHALL be `public static`. This is the single canonical key derivation source. ReaderFragment and ChapterPrefetcher SHALL both use this method to check the cache before playback or prefetch.

#### Scenario: Fragment computes cache key for Speak button
- **WHEN** user taps Speak and S1-mini is selected
- **THEN** fragment calls `TtsJobClient.buildIdempotencyKey(url, text, voice)` to derive cache key before checking `AudioCacheManager.has(key)`

#### Scenario: Prefetch computes cache key for next chapter
- **WHEN** ChapterPrefetcher has fetched next-chapter content
- **THEN** it calls `TtsJobClient.buildIdempotencyKey(nextLink, text, TtsJobClient.VOICE)` before checking `AudioCacheManager.has(key)`

## REMOVED Requirements

<!-- archive-guard:removed-scenario-v1 {"requirement":"ReaderFragment cleanup on destroy","scenario":"Fragment destroyed while TTS job is polling"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"TTS status driven by StateListener","scenario":"Queued chapter shows status"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Offline queue lifecycle in fragment","scenario":"Queue starts with fragment"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS launch is user-triggered only","scenario":null,"sentence":"READY notifications continue to report independently queued work; they do not trigger playback for a pre-rendered Play hit.","replacement":"may report cached audio or legacy in-flight work, but does not trigger playback for a pre-rendered Play hit."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS launch is user-triggered only","scenario":null,"sentence":"Queue states produced independently by ChapterPrefetcher or entries already stored remain governed by the existing queue listener behavior.","replacement":"After upgrade, legacy queued entries are retired and prefetch produces no queue status."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS status driven by StateListener","scenario":null,"sentence":"The listener receives (chapterUrl, TtsUiState) pairs and updates the UI.","replacement":"The listener SHALL report cached-audio and pre-upgrade in-flight states only; after startup cleanup it SHALL NOT report QUEUED or SUBMITTING for retired entries."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Offline queue lifecycle in fragment","scenario":null,"sentence":"onViewCreated() SHALL call startOfflineQueue(context).","replacement":"onViewCreated() SHALL call startOfflineQueue(context) to retire legacy outgoing queue entries, recover pre-upgrade in-flight records, and begin connectivity monitoring."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"buildIdempotencyKey promoted to public static","scenario":null,"sentence":"Only ReaderFragment calls this method to check `AudioCacheManager.has(key)` before deciding play-vs-generate.","replacement":"ReaderFragment and ChapterPrefetcher SHALL both use this method to check the cache before playback or prefetch."} -->
