## MODIFIED Requirements

### Requirement: TTS launch is user-triggered only
The TTS flow SHALL only be initiated when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS. When the user taps Speak, the system SHALL first check `TtsProviderManager.getSelectedProvider()`. If Voice Aloud Reader is selected, the existing external-app launch runs unchanged. If S1-mini is selected, the system SHALL check `AudioCacheManager.has(key)` using a key computed via `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)`. If cached, play immediately via ExoPlayer. If not cached, the system SHALL perform only the pre-rendered-audio lookup. A pre-rendered hit is downloaded and cached, and playback starts when that Play request's own future completes. `TtsOfflineQueue.StateListener` READY notifications continue to report independently queued work; they do not trigger playback for a pre-rendered Play hit. When audio is not cached and connectivity is unavailable, the lookup returns any miss reason, or the lookup fails with a connectivity error, the system SHALL show the plain message "not ready yet" promptly. This Play request SHALL NOT show a progress spinner, submit POST /api/tts/jobs, poll a job, enqueue chapter text, or retry automatically. Queue states produced independently by ChapterPrefetcher or entries already stored remain governed by the existing queue listener behavior.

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

### Requirement: Speak flow bypasses checkHealth
After S1-mini is selected, ReaderFragment SHALL check the local audio cache and call `fetchPrerenderedAudio()` only on a cache miss. It SHALL NOT call `checkHealth()` first. The pre-render-only client path uses the cached connectivity state and performs the lookup directly when connected. `checkHealth()` remains available for other callers but is no longer in the speak flow path.

#### Scenario: Speak while server is unreachable
- **WHEN** user taps Speak and server is unreachable
- **THEN** Play shows "not ready yet" without enqueuing chapter text or showing a provider-fallback prompt

#### Scenario: Speak while server is available
- **WHEN** user taps Speak and server is reachable
- **THEN** the client checks for pre-rendered audio without a pre-flight health check or POST to /api/tts/jobs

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

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"TTS launch is user-triggered only","scenario":null,"sentence":"If not cached, the existing generation flow runs unchanged, and playback begins automatically once the `StateListener` delivers READY.","replacement":"A pre-rendered hit is downloaded and cached, and playback starts when that Play request's own future completes."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":null,"sentence":"onS1MiniSelected() SHALL call submitAndPoll() directly without calling checkHealth() first.","replacement":"It SHALL NOT call `checkHealth()` first."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":null,"sentence":"The connectivity decision is owned by submitAndPoll() via getConnectivityState() (a volatile read, not a network call).","replacement":"After S1-mini is selected, ReaderFragment SHALL check the local audio cache and call `fetchPrerenderedAudio()` only on a cache miss."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":null,"sentence":"checkHealth() remains available for other callers but is no longer in the speak flow path.","replacement":"`checkHealth()` remains available for other callers but is no longer in the speak flow path."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":"Speak while server is unreachable","sentence":"- **THEN** submitAndPoll() enqueues offline and the .exceptionally() handler shows \"Queued for when online\" (not suggestFallback)","replacement":"- **THEN** Play shows \"not ready yet\" without enqueuing chapter text or showing a provider-fallback prompt"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Speak flow bypasses checkHealth","scenario":"Speak while server is available","sentence":"- **THEN** submitAndPoll() POSTs directly to server without any pre-flight health check","replacement":"- **THEN** the client checks for pre-rendered audio without a pre-flight health check or POST to /api/tts/jobs"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Exception-type-specific error handling","scenario":null,"sentence":"The .exceptionally() handler in the speak flow SHALL check exception type: TtsOfflineEnqueuedException → show \"Queued for when online\", TtsQueueFullException → show \"Too many chapters queued — connect to drain\", other exceptions → show suggestFallback() as before.","replacement":"Other unexpected client errors SHALL continue through the existing suggestFallback() handler."} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"TTS launch is user-triggered only","scenario":"User taps Speak with uncached S1-mini audio"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Exception-type-specific error handling","scenario":"Offline enqueue shows queue message"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Exception-type-specific error handling","scenario":"Queue full shows capacity message"} -->
