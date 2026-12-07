# reader-ux Specification

## MODIFIED Requirements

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

### Requirement: Speak flow bypasses checkHealth
After S1-mini is selected, ReaderFragment SHALL check the local audio cache. For a cache hit it SHALL call the shared cached-audio revalidation operation and start playback only after that operation selects the current cached file or a verified replacement. For a cache miss it SHALL call `fetchPrerenderedAudio()`. It SHALL NOT call `checkHealth()` first. The pre-render-only client path uses the cached connectivity state and performs the lookup directly when connected. A cache hit with connectivity not `CONNECTED` immediately selects the current cached file without a request. `checkHealth()` remains available for other callers but is no longer in the speak flow path.

#### Scenario: Speak while server is unreachable
- **WHEN** user taps Speak and server is unreachable
- **THEN** an uncached Play shows "not ready yet" without enqueuing chapter text or showing a provider-fallback prompt, while a cached Play selects its retained file without those messages

#### Scenario: Speak while server is available
- **WHEN** user taps Speak and server is reachable
- **THEN** a cache hit uses shared conditional revalidation and a cache miss checks for pre-rendered audio, without a pre-flight health check or POST to /api/tts/jobs

## ADDED Requirements

### Requirement: Playback position during same-key audio replacement
The app SHALL NOT persist or restore an audio playback position for a cache key. A same-key prefetch SHALL leave a currently loaded playing or paused media item, its file bytes, and its live position unchanged. When the user explicitly starts cached Play for a loaded key, the service SHALL release the current item before any verified replacement changes the shared cache path, then load the selected file from position zero. This preserves the bytes used by the loaded item's duration and seek range; no position transfer to replacement audio is performed.

#### Scenario: Prefetch does not disturb the active audio position
- **WHEN** same-key prefetch completes while the audio is playing or paused
- **THEN** it does not replace the loaded file, and the live position remains valid for subsequent seek or resume

#### Scenario: Explicit Play uses the selected same-key bytes from the start
- **WHEN** the user starts cached Play while that key is already playing or paused
- **THEN** the prior item is released, the revalidation-selected file is loaded, and playback starts at position zero without restoring the previous audio position

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS launch is user-triggered only","scenario":null,"sentence":"This Play request SHALL NOT show a progress spinner, submit POST /api/tts/jobs, poll a job, enqueue chapter text, or retry automatically.","replacement":"For this uncached not-ready path, the Play request SHALL NOT show a progress spinner, submit POST /api/tts/jobs, poll a job, enqueue chapter text, or retry automatically."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS launch is user-triggered only","scenario":null,"sentence":"If cached, play immediately via ExoPlayer.","replacement":"If cached, the system SHALL use the shared cached-audio revalidation operation before selecting the playback file."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS launch is user-triggered only","scenario":"User taps Speak with cached S1-mini audio","sentence":"- **THEN** playback starts immediately via ExoPlayer — no TTS job submitted","replacement":"- **THEN** playback waits for the shared revalidation result: an exact-ETag 304 plays the cached file without downloading audio bytes, a verified changed 200 plays the replacement, and any failed or unavailable revalidation plays the retained cached file without a not-ready message or new dialog; no TTS job is submitted"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":null,"sentence":"After S1-mini is selected, ReaderFragment SHALL check the local audio cache and call `fetchPrerenderedAudio()` only on a cache miss.","replacement":"After S1-mini is selected, ReaderFragment SHALL check the local audio cache."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":"Speak while server is unreachable","sentence":"- **THEN** Play shows \"not ready yet\" without enqueuing chapter text or showing a provider-fallback prompt","replacement":"- **THEN** an uncached Play shows \"not ready yet\" without enqueuing chapter text or showing a provider-fallback prompt, while a cached Play selects its retained file without those messages"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":"Speak while server is available","sentence":"- **THEN** the client checks for pre-rendered audio without a pre-flight health check or POST to /api/tts/jobs","replacement":"- **THEN** a cache hit uses shared conditional revalidation and a cache miss checks for pre-rendered audio, without a pre-flight health check or POST to /api/tts/jobs"} -->
