# reader-ux Specification

## Purpose
Defines requirements for the reader fragment user experience, including TTS launch behavior, content loading interactions, and state management during reading sessions.
## Requirements
### Requirement: TTS launch is user-triggered only
The TTS flow SHALL only be initiated when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS. When the user taps Speak, the system SHALL first check `TtsProviderManager.getSelectedProvider()`. If Voice Aloud Reader is selected, the existing external-app launch runs unchanged. If S1-mini is selected, the system SHALL check `AudioCacheManager.has(key)` using a key computed via `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)`. If cached, the system SHALL use the shared cached-audio revalidation operation before selecting the playback file. While cached Play waits for revalidation, the existing loading indicator in `loadingLayout` SHALL display the message "checking cached audio"; chapter text and Next/Previous SHALL remain usable. The indicator SHALL be hidden when the check resolves or is cancelled, and a completion or cancellation from an older chapter check SHALL NOT hide an indicator owned by a newer chapter load. If not cached, the system SHALL perform only the pre-rendered-audio lookup. A pre-rendered hit is downloaded and cached, and playback starts when that Play request's own future completes. `TtsOfflineQueue.StateListener` may report cached audio or legacy in-flight work, but does not trigger playback for a pre-rendered Play hit. When audio is not cached and connectivity is unavailable, the lookup returns any miss reason, or the lookup fails with a connectivity error, the system SHALL show the plain message "not ready yet" promptly. For this uncached not-ready path, the Play request SHALL NOT show a progress spinner, submit POST /api/tts/jobs, poll a job, enqueue chapter text, or retry automatically. After upgrade, legacy queued entries are retired and prefetch produces no queue status. A valid unchanged response or a failed revalidation selects the current cached file; a verified changed response selects the replacement. A cached revalidation failure SHALL NOT show "not ready yet", a new error dialog, or a provider-fallback prompt while a cached file remains available. Neither cached Play nor prefetch SHALL submit, poll, enqueue, or synthesize TTS audio.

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
- **THEN** playback waits for the shared revalidation result: an exact-ETag 304 plays the cached file without downloading audio bytes, a verified changed 200 plays the replacement, and any failed or unavailable revalidation plays the retained cached file without a not-ready message or new dialog; no TTS job is submitted

#### Scenario: Cached Play shows a checking indicator without blocking the reader
- **WHEN** the user taps Speak for a cached chapter and revalidation is pending
- **THEN** the existing loading indicator in `loadingLayout` shows "checking cached audio" while chapter text and Next/Previous remain usable
- **AND** the indicator is hidden when the check resolves or is cancelled
- **AND** completion or cancellation of an older chapter check does not hide an indicator owned by a newer chapter load

#### Scenario: User taps Speak with uncached S1-mini audio and rendered audio exists
- **WHEN** content is loaded, user taps Speak, S1-mini is selected provider, `AudioCacheManager.has(key)` returns false, and the pre-rendered lookup returns audio
- **THEN** the audio is downloaded, cached, and played; no TTS job is submitted or polled

#### Scenario: User taps Speak with uncached S1-mini audio and no rendered audio
- **WHEN** the pre-rendered lookup returns any miss reason
- **THEN** the UI promptly shows "not ready yet" without a spinner, job submission, polling, offline-queue write, or automatic retry

#### Scenario: User taps Speak while offline
- **WHEN** content is loaded, S1-mini is selected provider, `AudioCacheManager.has(key)` returns false, and connectivity is unavailable
- **THEN** the UI promptly shows "not ready yet" without a lookup, spinner, job submission, polling, offline-queue write, or automatic retry

#### Scenario: Cached Play falls back when the server cannot be reached
- **WHEN** content has cached S1-mini audio and the queue is not CONNECTED, or a conditional lookup returns 404, 5xx, or a network or timeout failure
- **THEN** the cached file is played without "not ready yet", an error dialog, or provider fallback

#### Scenario: User taps Speak with Voice Aloud Reader selected
- **WHEN** content is loaded, user taps Speak, Voice Aloud Reader is selected provider
- **THEN** existing external-app launch runs unchanged — no ExoPlayer involvement regardless of cache state

#### Scenario: User taps Speak with no content loaded
- **WHEN** no content is loaded and the user taps Speak
- **THEN** content is loaded first, then the TTS provider selection flow is initiated after loading completes

#### Scenario: Prefetch does not change current chapter display
- **WHEN** the reader prefetches an existing render for the next chapter
- **THEN** the current chapter's text and Play result remain unchanged, and prefetch does not show a queue or generation message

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

#### Scenario: Fragment destroyed during pre-rendered lookup
- **WHEN** the fragment is destroyed while prefetch or Play is performing a pre-rendered lookup
- **THEN** tracked futures are canceled, owned partial files are cleaned up, cached audio is not deleted, and no job submission or job DELETE is sent

### Requirement: Speak flow bypasses checkHealth
After S1-mini is selected, ReaderFragment SHALL check the local audio cache. For a cache hit it SHALL call the shared cached-audio revalidation operation and start playback only after that operation selects the current cached file or a verified replacement. For a cache miss it SHALL call `fetchPrerenderedAudio()`. It SHALL NOT call `checkHealth()` first. The pre-render-only client path uses the cached connectivity state and performs the lookup directly when connected. A cache hit with connectivity not `CONNECTED` immediately selects the current cached file without a request. `checkHealth()` remains available for other callers but is no longer in the speak flow path.

#### Scenario: Speak while server is unreachable
- **WHEN** user taps Speak and server is unreachable
- **THEN** an uncached Play shows "not ready yet" without enqueuing chapter text or showing a provider-fallback prompt, while a cached Play selects its retained file without those messages

#### Scenario: Speak while server is available
- **WHEN** user taps Speak and server is reachable
- **THEN** a cache hit uses shared conditional revalidation and a cache miss checks for pre-rendered audio, without a pre-flight health check or POST to /api/tts/jobs

### Requirement: Exception-type-specific error handling
The Play completion handler SHALL recognize TtsNotReadyException and show the plain message "not ready yet" without suggesting a provider fallback. A cancelled lookup SHALL not show a fallback prompt or a stale completion. Other unexpected client errors SHALL continue through the existing suggestFallback() handler. The Play completion handler SHALL NOT treat offline-queue exceptions as results of its own request; independent queue-state messages remain driven by TtsOfflineQueue.StateListener.

#### Scenario: Not-ready result does not prompt for another provider
- **WHEN** fetchPrerenderedAudio() completes with TtsNotReadyException
- **THEN** the UI shows "not ready yet" and does not show a queue message, progress spinner, or provider-fallback prompt

#### Scenario: Other client errors retain fallback handling
- **WHEN** the Play path fails with an unexpected error other than TtsNotReadyException
- **THEN** the existing suggestFallback() handling remains in effect

#### Scenario: Cancelled Play lookup does not prompt for fallback
- **WHEN** the Play lookup is cancelled while the fragment remains attached
- **THEN** the completion handler shows neither a not-ready message nor a provider-fallback prompt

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
`TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)` SHALL be `public static`. This is the single canonical key derivation source. ReaderFragment and ChapterPrefetcher SHALL both use this method to check the cache before playback or prefetch.

#### Scenario: Fragment computes cache key for Speak button
- **WHEN** user taps Speak and S1-mini is selected
- **THEN** fragment calls `TtsJobClient.buildIdempotencyKey(url, text, voice)` to derive cache key before checking `AudioCacheManager.has(key)`

#### Scenario: Prefetch computes cache key for next chapter
- **WHEN** ChapterPrefetcher has fetched next-chapter content
- **THEN** it calls `TtsJobClient.buildIdempotencyKey(nextLink, text, TtsJobClient.VOICE)` before checking `AudioCacheManager.has(key)`

### Requirement: Playback position during same-key audio replacement
The app SHALL NOT persist or restore an audio playback position for a cache key. A same-key prefetch SHALL leave a currently loaded playing or paused media item, its file bytes, and its live position unchanged. When the user explicitly starts cached Play for a loaded key, the service SHALL release the current item before any verified replacement changes the shared cache path, then load the selected file from position zero. This preserves the bytes used by the loaded item's duration and seek range; no position transfer to replacement audio is performed.

#### Scenario: Prefetch does not disturb the active audio position
- **WHEN** same-key prefetch completes while the audio is playing or paused
- **THEN** it does not replace the loaded file, and the live position remains valid for subsequent seek or resume

#### Scenario: Explicit Play uses the selected same-key bytes from the start
- **WHEN** the user starts cached Play while that key is already playing or paused
- **THEN** the prior item is released, the revalidation-selected file is loaded, and playback starts at position zero without restoring the previous audio position

