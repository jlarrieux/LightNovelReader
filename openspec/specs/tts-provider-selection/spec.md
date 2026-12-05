# tts-provider-selection Specification

## Purpose
Defines requirements for the TTS provider chooser — user-facing selection between S1-mini server TTS and Voice Aloud Reader, with preference persistence, settings UI, and automatic fallback behavior.
## Requirements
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

### Requirement: Settings UI for TTS preferences
SettingsFragment SHALL include a "TTS Provider" list preference with options: "S1-mini Server", "Voice Aloud Reader", and "Always Ask". The control SHALL write to SharedPreferences key `tts_provider_preference`. SettingsFragment SHALL also include a "TTS Server URL" text preference that writes to SharedPreferences key `tts_server_url`, validated per the URL validation requirements in tts-job-client spec.

#### Scenario: User opens Settings and sees TTS section
- **WHEN** user navigates to Settings
- **THEN** a "TTS" section is visible with "TTS Provider" and "TTS Server URL" controls

#### Scenario: User changes provider in Settings
- **WHEN** user selects "Voice Aloud Reader" from the TTS Provider list preference
- **THEN** SharedPreferences key `tts_provider_preference` is updated to "voice_aloud_reader" and next Speak action uses Voice Aloud Reader

#### Scenario: User edits server URL in Settings
- **WHEN** user enters a new URL in the TTS Server URL preference
- **THEN** the URL is validated (valid URI, private IP, no HTTPS downgrade) before persisting; invalid URLs show an error and are not saved

### Requirement: Automatic fallback to Voice Aloud Reader
The system SHALL automatically suggest Voice Aloud Reader for S1-mini availability failures and terminal failures from remaining client operations when the failure is eligible for the existing provider-fallback flow. The current app creates no TTS jobs, so submission, polling, and download failures SHALL NOT be current-app fallback conditions. Errors from pre-upgrade in-flight job reconciliation remain queue states and do not trigger this fallback prompt. A TtsNotReadyException from the pre-render-only Play path is not a fallback condition: offline state, any pre-rendered miss reason, or a lookup connectivity failure SHALL show "not ready yet" without a provider prompt. The fallback suggestion SHALL be presented as a toast/dialog asking the user if they want to use Voice Aloud Reader instead.

#### Scenario: Play is not ready because audio is unavailable
- **WHEN** Play has no cached audio and the client reports offline, any pre-rendered miss reason, or a lookup connectivity failure
- **THEN** the UI shows "not ready yet" and does not suggest Voice Aloud Reader

#### Scenario: No fallback prompt for legacy in-flight job errors
- **WHEN** reconciliation reports a pre-upgrade job as failed, canceled, or unknown
- **THEN** the queue reports its `ERROR` state without suggesting Voice Aloud Reader

#### Scenario: Fallback not suggested on transient errors
- **WHEN** a remaining client operation encounters a transient error that it will retry
- **THEN** the system does NOT suggest Voice Aloud Reader while that retry remains active

