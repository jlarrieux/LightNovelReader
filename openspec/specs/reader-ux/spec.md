# reader-ux Specification

## Purpose
Defines requirements for the reader fragment user experience, including TTS launch behavior, content loading interactions, and state management during reading sessions.
## Requirements
### Requirement: TTS launch is user-triggered only
The TTS flow SHALL only be initiated when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS. When the user taps Speak, the system SHALL route through the TTS provider selection flow instead of directly launching Voice Aloud Reader.

#### Scenario: User opens novel from library
- **WHEN** the user taps a novel in the library and content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User navigates to next chapter
- **WHEN** the user taps the Next button and new chapter content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User taps Speak with content already loaded
- **WHEN** content is already loaded in the reader and the user taps Speak
- **THEN** the TTS provider selection flow is initiated (checking saved preference, showing chooser if needed) instead of directly calling `launchTtsApp()`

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
ReaderFragment SHALL cancel all active TTS jobs via `TtsJobClient.cancelAll()` in `onDestroyView()` to prevent executor leaks and orphaned polling threads.

#### Scenario: Fragment destroyed while TTS job is polling
- **WHEN** ReaderFragment is destroyed while a TTS job is actively polling
- **THEN** all active CompletableFutures are canceled, DELETE is sent to server for in-flight jobs, and partial downloads are cleaned up

