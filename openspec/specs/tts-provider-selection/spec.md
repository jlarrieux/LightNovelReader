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
- **THEN** system saves preference as "s1_mini" and proceeds with cache check then submitAndPoll() (no pre-flight health check per reader-ux contract)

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
- **THEN** system uses S1-mini without prompting (goes directly to cache check then submitAndPoll())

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
The system SHALL automatically suggest Voice Aloud Reader when the S1-mini server is unreachable, s1-mini is unavailable, or a TTS job fails terminally. The fallback suggestion SHALL be presented as a toast/dialog asking the user if they want to use Voice Aloud Reader instead.

#### Scenario: Server unreachable with S1-mini preference
- **WHEN** user has S1-mini preference and submitAndPoll() fails with a connection-level error (not offline-enqueued)
- **THEN** system displays "Server unreachable — use Voice Aloud Reader?" prompt via the .exceptionally() handler

#### Scenario: Job fails terminally
- **WHEN** a TTS job reaches terminal failure (failed status, timeout, or unexpected error)
- **THEN** system suggests "Use Voice Aloud Reader instead?" prompt

#### Scenario: Fallback not suggested on transient errors
- **WHEN** polling encounters transient 5xx errors that are being retried
- **THEN** system does NOT suggest Voice Aloud Reader — polling continues with backoff
