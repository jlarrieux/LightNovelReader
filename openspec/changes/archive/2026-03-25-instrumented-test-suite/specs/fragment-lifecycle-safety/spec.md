# fragment-lifecycle-safety Delta Specification

## ADDED Requirements

### Requirement: Singleton reset hooks for test isolation
`CloudBackupManager` and `NovelDatabaseHelper` SHALL expose `@VisibleForTesting static void resetForTesting()` methods that null out the static instance field. `CloudBackupManager` SHALL additionally expose `@VisibleForTesting static void resetSignInPromptForTesting()` to reset the `signInPromptShown` flag. These methods MUST NOT be called in production code.

#### Scenario: CloudBackupManager reset returns fresh instance
- **WHEN** `CloudBackupManager.resetForTesting()` is called followed by `getInstance(context)`
- **THEN** a new instance is created (not the previous one)

#### Scenario: NovelDatabaseHelper reset returns fresh instance
- **WHEN** `NovelDatabaseHelper.resetForTesting()` is called followed by `getInstance(context)`
- **THEN** a new instance is created (not the previous one)

#### Scenario: signInPromptShown reset enables prompt
- **WHEN** `signInPromptShown` is true and `resetSignInPromptForTesting()` is called
- **THEN** `signInPromptShown` is false and the next `backupToCloudIfSignedIn()` call while not signed in will show the prompt

### Requirement: NovelDatabaseHelper test-only constructor
`NovelDatabaseHelper` SHALL expose a `@VisibleForTesting` constructor that accepts a custom database name parameter. This constructor MUST create a database with the provided name instead of the hardcoded `novels.db`. The production `getInstance()` path MUST continue using the hardcoded name.

#### Scenario: Test constructor creates named database
- **WHEN** `new NovelDatabaseHelper(context, "test_db.db")` is called
- **THEN** a database file named `test_db.db` is created (not `novels.db`)

### Requirement: ReaderFragment state persistence across lifecycle transitions
`ReaderFragment` SHALL persist navigation state (`currentLink`, `nextLink`, `previousLink`) in `onSaveInstanceState()` and rendered chapter text in a local cache file via `SaverLoaderUtils`. On restoration (`onViewStateRestored()`), the fragment SHALL restore UI state from the Bundle and cache file without calling `loadNovelContent()`, without making network requests, and without triggering cloud backup side effects. The fragment SHALL rebind `titleAndHost` and `currentNovel` from the database using the restored URL.

#### Scenario: Content restored after activity recreation
- **WHEN** ReaderFragment is displaying chapter content and the activity is recreated
- **THEN** the fragment displays the same chapter text, URL, and navigation buttons from saved state — no network fetch occurs

#### Scenario: onCreateView skips auto-load on restore
- **WHEN** ReaderFragment's `onCreateView()` runs with a non-null `savedInstanceState` and fragment arguments contain a URL
- **THEN** `loadNovelContent()` is NOT called — restoration is deferred to `onViewStateRestored()`

#### Scenario: Personal notes functional after restore
- **WHEN** ReaderFragment is restored from saved state
- **THEN** `titleAndHost` and `currentNovel` are rebound from the database and "Save Notes" operates on the correct novel

#### Scenario: Fresh navigation auto-loads content
- **WHEN** ReaderFragment's `onCreateView()` runs with a null `savedInstanceState` and fragment arguments contain a URL
- **THEN** `loadNovelContent()` is called to fetch and display the chapter

### Requirement: SaverLoaderUtils loadFromLocal reads full content
`SaverLoaderUtils.loadFromLocal()` SHALL read all lines from the file (not just the first line). The method MUST iterate with `readLine()` in a loop and concatenate all lines with newline separators.

#### Scenario: Multiline content round-trips through save/load
- **WHEN** a multiline string is saved via `saveLocally(String, filename, context)` and loaded via `loadFromLocal(filename, context)`
- **THEN** the loaded string matches the original multiline content
