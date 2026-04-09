# reader-ux Specification

## Purpose
Defines requirements for the reader fragment user experience, including TTS launch behavior, content loading interactions, and state management during reading sessions.
## Requirements
### Requirement: TTS launch is user-triggered only
The TTS flow SHALL only be initiated when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS. When the user taps Speak, the system SHALL first check `TtsProviderManager.getSelectedProvider()`. If Voice Aloud Reader is selected, the existing external-app launch runs unchanged. If S1-mini is selected, the system SHALL check `AudioCacheManager.has(key)` using a key computed via `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)`. If cached, play immediately via ExoPlayer. If not cached, the existing generation flow runs unchanged, and playback begins automatically once the `StateListener` delivers READY.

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

#### Scenario: User taps Speak with uncached S1-mini audio
- **WHEN** content is loaded, user taps Speak, S1-mini is selected provider, and `AudioCacheManager.has(key)` returns false
- **THEN** existing submitAndPoll() flow runs. When StateListener delivers READY, playback starts automatically.

#### Scenario: User taps Speak with Voice Aloud Reader selected
- **WHEN** content is loaded, user taps Speak, Voice Aloud Reader is selected provider
- **THEN** existing external-app launch runs unchanged — no ExoPlayer involvement regardless of cache state

#### Scenario: User taps Speak with no content loaded
- **WHEN** no content is loaded and the user taps Speak
- **THEN** content is loaded first, then the TTS provider selection flow is initiated after loading completes

### Requirement: launchTtsAfterLoad flag controls TTS in load callback
A `boolean launchTtsAfterLoad` field SHALL control whether the content-load callback triggers the TTS provider selection flow. Only the Speak button sets this flag to `true`. The flag MUST be reset to `false` after TTS flow initiation or on load failure.

#### Scenario: Speak button sets flag before load
- **WHEN** the Speak button is tapped and content needs loading
- **THEN** `launchTtsAfterLoad` is set to `true` before `loadNovelContent()` is called

#### Scenario: Non-TTS content load does not set flag
- **WHEN** content is loaded via library click or chapter navigation
- **THEN** `launchTtsAfterLoad` remains `false` and TTS provider selection is not initiated in the callback

### Requirement: ReaderFragment cleanup on destroy
ReaderFragment SHALL clean up in `onDestroyView()` in this order: (1) `prefetcher.shutdown()`, (2) unregister `PlaybackStateListener`, (3) `unbindService()`, (4) `removeStateListener()`, (5) `cancelAll()`, (6) `shutdownOfflineQueue()`. If PLAYING/PAUSED, the foreground notification keeps the service alive.

#### Scenario: Fragment destroyed while TTS job is polling
- **WHEN** ReaderFragment is destroyed while a TTS job is actively polling
- **THEN** all active CompletableFutures are canceled, DELETE is sent to server for in-flight jobs, and partial downloads are cleaned up

### Requirement: Speak flow bypasses checkHealth
onS1MiniSelected() SHALL call submitAndPoll() directly without calling checkHealth() first. The connectivity decision is owned by submitAndPoll() via getConnectivityState() (a volatile read, not a network call). checkHealth() remains available for other callers but is no longer in the speak flow path.

#### Scenario: Speak while server is unreachable
- **WHEN** user taps Speak and server is unreachable
- **THEN** submitAndPoll() enqueues offline and the .exceptionally() handler shows "Queued for when online" (not suggestFallback)

#### Scenario: Speak while server is available
- **WHEN** user taps Speak and server is reachable
- **THEN** submitAndPoll() POSTs directly to server without any pre-flight health check

### Requirement: Exception-type-specific error handling
The .exceptionally() handler in the speak flow SHALL check exception type: TtsOfflineEnqueuedException → show "Queued for when online", TtsQueueFullException → show "Too many chapters queued — connect to drain", other exceptions → show suggestFallback() as before.

#### Scenario: Offline enqueue shows queue message
- **WHEN** submitAndPoll() throws TtsOfflineEnqueuedException
- **THEN** UI shows "Queued for when online" instead of the fallback dialog

#### Scenario: Queue full shows capacity message
- **WHEN** submitAndPoll() throws TtsQueueFullException
- **THEN** UI shows "Too many chapters queued — connect to drain"

### Requirement: TTS status driven by StateListener
ReaderFragment SHALL register a TtsOfflineQueue.StateListener via client.getOfflineQueue().addStateListener() and also call getState(currentChapterUrl) for the active chapter. The listener receives (chapterUrl, TtsUiState) pairs and updates the UI. Listener SHALL be removed in onDestroyView() before shutdownOfflineQueue().

#### Scenario: Queued chapter shows status
- **WHEN** a chapter is in the offline queue
- **THEN** UI displays QUEUED state for that chapter

#### Scenario: Listener removed before shutdown
- **WHEN** onDestroyView() is called
- **THEN** removeStateListener() is called first, then shutdownOfflineQueue(), preventing callbacks during teardown

### Requirement: Offline queue lifecycle in fragment
onViewCreated() SHALL call startOfflineQueue(context). onDestroyView() teardown follows the canonical order defined in "ReaderFragment cleanup on destroy" above: (1) prefetcher.shutdown(), (2) unregister PlaybackStateListener, (3) unbindService(), (4) removeStateListener(), (5) cancelAll(), (6) shutdownOfflineQueue().

#### Scenario: Prefetcher created in onViewCreated
- **WHEN** onViewCreated() runs
- **THEN** `ChapterPrefetcher` is instantiated (after startOfflineQueue + addStateListener)

#### Scenario: Prefetch triggered after content load
- **WHEN** loadNovelContent() completes successfully and nextLink is non-empty
- **THEN** `if (prefetcher != null) prefetcher.prefetch(nextLink, freeNovelSynonyms, blockedStringsSet)` is called

#### Scenario: Prefetcher shutdown on destroy
- **WHEN** onDestroyView() is called
- **THEN** `prefetcher.shutdown()` is called first (before removeStateListener/cancelAll/shutdownOfflineQueue)

#### Scenario: Queue starts with fragment
- **WHEN** ReaderFragment view is created
- **THEN** startOfflineQueue(context) is called to begin connectivity monitoring and crash recovery

### Requirement: Service binding in onViewCreated
ReaderFragment SHALL call `bindService(intent, connection, BIND_AUTO_CREATE)` in `onViewCreated()`. The `ServiceConnection` callback registers a `PlaybackStateListener` and queries current state for UI restoration.

#### Scenario: Fragment binds to idle service
- **WHEN** fragment binds and service is STOPPED
- **THEN** playback control bar remains GONE

### Requirement: Next/Previous button playback coordination
During active playback, the existing Next/Previous buttons SHALL stop playback before navigating. On Next/Previous: call `service.stop()` if playback is active, then navigate content as before.

#### Scenario: Next during playback
- **WHEN** user taps Next while PLAYING
- **THEN** playback stops AND reader content navigates to next chapter

#### Scenario: Previous during playback
- **WHEN** user taps Previous while PLAYING
- **THEN** playback stops AND reader content navigates to previous chapter

### Requirement: buildIdempotencyKey promoted to public static
`TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)` SHALL be `public static`. This is the single canonical key derivation source. Only ReaderFragment calls this method to check `AudioCacheManager.has(key)` before deciding play-vs-generate.

#### Scenario: Fragment computes cache key for Speak button
- **WHEN** user taps Speak and S1-mini is selected
- **THEN** fragment calls `TtsJobClient.buildIdempotencyKey(url, text, voice)` to derive cache key before checking `AudioCacheManager.has(key)`

