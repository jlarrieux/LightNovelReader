# reader-ux Specification

## Purpose
TBD - created by archiving change comprehensive-bug-fix-and-cleanup. Update Purpose after archive.
## Requirements
### Requirement: TTS launch is user-triggered only
The external TTS app (`@Voice Aloud Reader`) SHALL only be launched when the user explicitly taps the Speak button. Content loading from library navigation or chapter changes MUST NOT automatically launch TTS.

#### Scenario: User opens novel from library
- **WHEN** the user taps a novel in the library and content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User navigates to next chapter
- **WHEN** the user taps the Next button and new chapter content loads
- **THEN** TTS is not launched; content is displayed for reading

#### Scenario: User taps Speak with content already loaded
- **WHEN** content is already loaded in the reader and the user taps Speak
- **THEN** `launchTtsApp()` is called immediately without reloading content

#### Scenario: User taps Speak with no content loaded
- **WHEN** no content is loaded and the user taps Speak
- **THEN** content is loaded first, then `launchTtsApp()` is called after loading completes

### Requirement: launchTtsAfterLoad flag controls TTS in load callback
A `boolean launchTtsAfterLoad` field SHALL control whether the content-load callback triggers TTS. Only the Speak button sets this flag to `true`. The flag MUST be reset to `false` after TTS launch or on load failure.

#### Scenario: Speak button sets flag before load
- **WHEN** the Speak button is tapped and content needs loading
- **THEN** `launchTtsAfterLoad` is set to `true` before `loadNovelContent()` is called

#### Scenario: Non-TTS content load does not set flag
- **WHEN** content is loaded via library click or chapter navigation
- **THEN** `launchTtsAfterLoad` remains `false` and TTS is not launched in the callback

