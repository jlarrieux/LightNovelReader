# navigation-backstack Specification

## Purpose
Defines requirements for Android navigation back stack behavior, ensuring bottom nav tab switches and fragment transitions produce predictable, user-expected navigation history.
## Requirements
### Requirement: Bottom nav tab switches do not add to back stack
Fragment transactions triggered by bottom navigation tab selection SHALL NOT call `addToBackStack()`. Tab switches MUST replace the current fragment without creating back stack entries.

#### Scenario: User taps through multiple tabs then presses Back
- **WHEN** the user taps Library tab, then Settings tab, then presses Back
- **THEN** the app navigates to the home tab (not back to Library, not exit)

### Requirement: Library-to-reader navigation preserves back stack
Fragment transactions from library novel click to ReaderFragment SHALL call `addToBackStack(null)`. Pressing Back from the reader MUST return to the library.

#### Scenario: User opens novel from library and presses Back
- **WHEN** the user taps a novel in the library list and the ReaderFragment opens
- **AND** the user presses Back
- **THEN** the app returns to the NovelListFragment (library)

### Requirement: Back button behavior follows dual-path logic
`onBackPressed()` SHALL: (1) pop the back stack if non-empty, (2) navigate to the home tab if the current tab is not home, (3) finish the activity if already on the home tab with an empty back stack.

#### Scenario: Back from reader returns to library
- **WHEN** the back stack contains a library→reader entry and the user presses Back
- **THEN** the back stack is popped and the library is shown

#### Scenario: Back on non-home tab goes to home
- **WHEN** the back stack is empty and the current tab is Settings
- **THEN** pressing Back navigates to the home tab

#### Scenario: Back on home tab exits app
- **WHEN** the back stack is empty and the current tab is the home tab
- **THEN** pressing Back finishes the activity

### Requirement: Deprecated navigation listener replaced
`setOnNavigationItemSelectedListener` SHALL be replaced with `setOnItemSelectedListener`.

#### Scenario: Bottom nav listener uses current API
- **WHEN** the bottom navigation is initialized
- **THEN** `setOnItemSelectedListener` is used (not the deprecated variant)

### Requirement: singleInstance launch mode fixed
The `singleInstance` launch mode in the manifest SHALL be replaced with `singleTask` or removed, to prevent fragment navigation issues caused by a separate task stack.

#### Scenario: App launch mode
- **WHEN** the AndroidManifest.xml is inspected
- **THEN** the main activity does not use `singleInstance` launch mode

