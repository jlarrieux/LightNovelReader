# fragment-lifecycle-safety Specification

## Purpose
Defines requirements for safe fragment lifecycle handling, ensuring async callbacks, state restoration, and view references guard against detached fragments and null contexts.
## Requirements
### Requirement: Async callbacks guard against detached fragments
All `CompletableFuture` callbacks and `runOnUiThread` calls in ReaderFragment, NovelListFragment, and SettingsFragment SHALL check `isAdded()` before calling `getActivity()`. If the fragment is not added, the callback MUST return silently without performing UI updates.

#### Scenario: Fragment detached before async callback fires
- **WHEN** a CompletableFuture callback fires after the fragment has been detached (e.g., during rotation)
- **THEN** the callback returns without calling getActivity() and no NPE or ISE is thrown

#### Scenario: Fragment still attached when callback fires
- **WHEN** a CompletableFuture callback fires while the fragment is still attached
- **THEN** the callback executes normally and updates the UI

### Requirement: CloudBackupManager is an app-lifetime singleton
`CloudBackupManager` SHALL be accessed via a `static getInstance(Context)` method that stores the instance with Application context. The internal `ExecutorService` SHALL NOT be shut down during normal operation — it lives for the process lifetime. Existing `shutdown()` calls from fragment `onDestroy()` MUST be removed.

#### Scenario: Multiple fragments access CloudBackupManager
- **WHEN** ReaderFragment, NovelListFragment, and SettingsFragment each call `CloudBackupManager.getInstance(context)`
- **THEN** all three receive the same instance

#### Scenario: Fragment destroyed while backup in progress
- **WHEN** a fragment is destroyed while a cloud backup is running
- **THEN** the CloudBackupManager ExecutorService continues running and the backup completes

### Requirement: NovelDatabaseHelper is a singleton
`NovelDatabaseHelper` SHALL be accessed via a `static getInstance(Context)` method. Multiple fragments MUST receive the same instance.

#### Scenario: Multiple fragments access NovelDatabaseHelper
- **WHEN** ReaderFragment and NovelListFragment each call `NovelDatabaseHelper.getInstance(context)`
- **THEN** both receive the same instance

### Requirement: Shared backup utility with sign-in dialog rate limiting
The `backupToCloudIfSignedIn()` method SHALL be extracted into the `CloudBackupManager` singleton. When the user is not signed in, the sign-in dialog SHALL be shown at most once per app session (process lifetime). A `static boolean signInPromptShown` flag controls suppression.

#### Scenario: First backup attempt when not signed in
- **WHEN** `backupToCloudIfSignedIn()` is called and the user is not signed in and `signInPromptShown` is false
- **THEN** the sign-in dialog is shown and `signInPromptShown` is set to true

#### Scenario: Subsequent backup attempt when not signed in
- **WHEN** `backupToCloudIfSignedIn()` is called and the user is not signed in and `signInPromptShown` is true
- **THEN** the backup is silently skipped without showing a dialog

#### Scenario: Backup attempt when signed in
- **WHEN** `backupToCloudIfSignedIn()` is called and the user is signed in
- **THEN** the backup proceeds regardless of `signInPromptShown` state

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

### Requirement: ProgressDialog replaced with ProgressBar
All uses of the deprecated `ProgressDialog` SHALL be replaced with inline `ProgressBar` widgets or equivalent non-deprecated progress indicators.

#### Scenario: Long-running operation shows progress
- **WHEN** a long-running operation (backup, restore) begins
- **THEN** a non-deprecated progress indicator is displayed without using ProgressDialog

