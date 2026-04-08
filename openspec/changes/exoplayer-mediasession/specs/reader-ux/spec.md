## MODIFIED Requirements

### Requirement: TTS launch is user-triggered only
The TTS flow SHALL only be initiated when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS. When the user taps Speak, the system SHALL first check `TtsProviderManager.getSelectedProvider()`. If Voice Aloud Reader is selected, the existing external-app launch runs unchanged. If S1-mini is selected, the system SHALL check `AudioCacheManager.has(key)` using a key computed via `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)`. If cached, play immediately via ExoPlayer (bind to `TtsPlaybackService`, call `service.play()`). If not cached, the existing generation flow (submitAndPoll → offline queue fallback) runs unchanged, and playback begins automatically once the `StateListener` delivers READY.

#### Scenario: User opens novel from library
- **WHEN** the user taps a novel in the library and content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User navigates to next chapter
- **WHEN** the user taps the Next button and new chapter content loads
- **THEN** TTS is not launched; content is displayed for reading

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

### Requirement: ReaderFragment cleanup on destroy
ReaderFragment SHALL clean up in `onDestroyView()` in this order: (1) `prefetcher.shutdown()`, (2) unregister `PlaybackStateListener`, (3) `unbindService()`, (4) `removeStateListener()`, (5) `cancelAll()`, (6) `shutdownOfflineQueue()`. If PLAYING/PAUSED, the foreground notification keeps the service alive. If AWAITING_NEXT, the service has no foreground status and may be destroyed by Android. If STOPPED, the service has already called `stopSelf()`.

#### Scenario: Fragment destroyed while audio is playing
- **WHEN** ReaderFragment is destroyed while playback is PLAYING
- **THEN** service stays alive via foreground notification, audio continues in background

#### Scenario: Fragment destroyed during AWAITING_NEXT
- **WHEN** ReaderFragment is destroyed while AWAITING_NEXT
- **THEN** service has no foreground status, Android may destroy it (session abandoned)

#### Scenario: Fragment destroyed while STOPPED
- **WHEN** ReaderFragment is destroyed while playback is STOPPED
- **THEN** service has already called `stopSelf()`

### Requirement: Service binding in onViewCreated
ReaderFragment SHALL call `bindService(intent, connection, BIND_AUTO_CREATE)` in `onViewCreated()`. The `ServiceConnection` callback registers a `PlaybackStateListener` and queries current state for UI restoration (e.g., after configuration change). If the service is in AWAITING_NEXT, the fragment reads `getAwaitingChapterUrl()` to restore the "generating next chapter" UI.

#### Scenario: Fragment re-created during AWAITING_NEXT
- **WHEN** configuration change occurs during AWAITING_NEXT
- **THEN** fragment rebinds, reads `getAwaitingChapterUrl()`, restores generating UI

#### Scenario: Fragment binds to idle service
- **WHEN** fragment binds and service is STOPPED
- **THEN** playback control bar remains GONE

### Requirement: Next/Previous button playback coordination
During active playback, the existing Next/Previous buttons SHALL coordinate both content navigation and playback. On Next: navigate content as before AND if next chapter is cached, call `service.play(nextUrl, nextKey)`. If not cached, call `service.stop()`. On Previous: navigate content as before AND if previous chapter is cached, call `service.play(prevUrl, prevKey)`. If not cached, call `service.stop()`.

#### Scenario: Next during playback with cached next chapter
- **WHEN** user taps Next while PLAYING and next chapter is cached
- **THEN** reader content navigates to next chapter AND playback transitions to next chapter

#### Scenario: Next during playback with uncached next chapter
- **WHEN** user taps Next while PLAYING and next chapter is not cached
- **THEN** reader content navigates to next chapter AND playback stops

#### Scenario: Previous during playback with cached previous chapter
- **WHEN** user taps Previous while PLAYING and previous chapter is cached
- **THEN** reader content navigates to previous chapter AND playback transitions to previous chapter via `service.play(prevUrl, prevKey)`

#### Scenario: Previous during playback with uncached previous chapter
- **WHEN** user taps Previous while PLAYING and previous chapter is not cached
- **THEN** reader content navigates to previous chapter AND playback stops via `service.stop()`

#### Scenario: Next/Previous during AWAITING_NEXT
- **WHEN** user taps Next or Previous while AWAITING_NEXT
- **THEN** reader content navigates AND `service.stop()` is called (exits AWAITING_NEXT)

## ADDED Requirements

### Requirement: buildIdempotencyKey promoted to public static
`TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)` SHALL be promoted from package-private to `public static`. This is the single canonical key derivation source. Only ReaderFragment calls this method — it uses the result to check `AudioCacheManager.has(key)` before deciding play-vs-generate, and passes pre-computed keys to the playback service via `play(url, key)` and `setNextChapter(url, key)`. The playback service never calls `buildIdempotencyKey()` directly. No changes to the method's implementation — only visibility.

#### Scenario: Fragment computes cache key for Speak button
- **WHEN** user taps Speak and S1-mini is selected
- **THEN** fragment calls `TtsJobClient.buildIdempotencyKey(url, text, voice)` to derive cache key before checking `AudioCacheManager.has(key)`
