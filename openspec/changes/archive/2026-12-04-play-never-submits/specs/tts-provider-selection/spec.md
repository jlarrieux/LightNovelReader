## MODIFIED Requirements

### Requirement: Provider selection prompt
The system SHALL prompt the user to choose between "S1-mini Server" and "Voice Aloud Reader" when initiating TTS playback. The prompt SHALL be an AlertDialog with three options: "Use S1-mini Server", "Use Voice Aloud Reader", and "Always ask".

#### Scenario: First TTS use (no saved preference)
- **WHEN** user taps "Speak" and no TTS provider preference is saved
- **THEN** system displays an AlertDialog with provider choices

#### Scenario: User selects S1-mini
- **WHEN** user selects "Use S1-mini Server" from the dialog
- **THEN** system saves preference as "s1_mini" and proceeds with cache check then fetchPrerenderedAudio() on a cache miss (no pre-flight health check per reader-ux contract)

#### Scenario: User selects Voice Aloud Reader
- **WHEN** user selects "Use Voice Aloud Reader" from the dialog
- **THEN** system saves preference as "voice_aloud_reader" and launches Voice Aloud Reader via Intent (existing path)

#### Scenario: User selects Always Ask
- **WHEN** user selects "Always ask"
- **THEN** system saves preference as "always_ask" and the dialog appears every time TTS is initiated

### Requirement: Preference persistence
The system SHALL persist the user's TTS provider preference in SharedPreferences under key `tts_provider_preference` with values: `s1_mini`, `voice_aloud_reader`, or `always_ask`.

#### Scenario: Preference remembered across sessions
- **WHEN** user selected "S1-mini Server" in a previous session and reopens the app
- **THEN** system uses S1-mini without prompting (goes directly to cache check then fetchPrerenderedAudio() when the audio is not cached)

#### Scenario: Preference changeable in settings
- **WHEN** user changes TTS provider preference in Settings
- **THEN** new preference takes effect on next TTS action

### Requirement: Automatic fallback to Voice Aloud Reader
The system SHALL automatically suggest Voice Aloud Reader for S1-mini availability failures and terminal client or job failures when the failure is eligible for the existing provider-fallback flow. A TtsNotReadyException from the pre-render-only Play path is not a fallback condition: offline state, any pre-rendered miss reason, or a lookup connectivity failure SHALL show "not ready yet" without a provider prompt. The fallback suggestion SHALL be presented as a toast/dialog asking the user if they want to use Voice Aloud Reader instead.

#### Scenario: Play is not ready because audio is unavailable
- **WHEN** Play has no cached audio and the client reports offline, any pre-rendered miss reason, or a lookup connectivity failure
- **THEN** the UI shows "not ready yet" and does not suggest Voice Aloud Reader

#### Scenario: Job fails terminally
- **WHEN** a TTS job reaches terminal failure (failed status, timeout, or unexpected error)
- **THEN** system suggests "Use Voice Aloud Reader instead?" prompt

#### Scenario: Fallback not suggested on transient errors
- **WHEN** polling encounters transient 5xx errors that are being retried
- **THEN** system does NOT suggest Voice Aloud Reader — polling continues with backoff

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Provider selection prompt","scenario":"User selects S1-mini","sentence":"- **THEN** system saves preference as \"s1_mini\" and proceeds with cache check then submitAndPoll() (no pre-flight health check per reader-ux contract)","replacement":"- **THEN** system saves preference as \"s1_mini\" and proceeds with cache check then fetchPrerenderedAudio() on a cache miss (no pre-flight health check per reader-ux contract)"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Preference persistence","scenario":"Preference remembered across sessions","sentence":"- **THEN** system uses S1-mini without prompting (goes directly to cache check then submitAndPoll())","replacement":"- **THEN** system uses S1-mini without prompting (goes directly to cache check then fetchPrerenderedAudio() when the audio is not cached)"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Automatic fallback to Voice Aloud Reader","scenario":null,"sentence":"The system SHALL automatically suggest Voice Aloud Reader when the S1-mini server is unreachable, s1-mini is unavailable, or a TTS job fails terminally.","replacement":"The system SHALL automatically suggest Voice Aloud Reader for S1-mini availability failures and terminal client or job failures when the failure is eligible for the existing provider-fallback flow."} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Automatic fallback to Voice Aloud Reader","scenario":"Server unreachable with S1-mini preference"} -->
