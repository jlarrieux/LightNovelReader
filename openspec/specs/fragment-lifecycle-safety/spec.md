# fragment-lifecycle-safety Specification

## Purpose
TBD - created by archiving change comprehensive-bug-fix-and-cleanup. Update Purpose after archive.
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

### Requirement: ProgressDialog replaced with ProgressBar
All uses of the deprecated `ProgressDialog` SHALL be replaced with inline `ProgressBar` widgets or equivalent non-deprecated progress indicators.

#### Scenario: Long-running operation shows progress
- **WHEN** a long-running operation (backup, restore) begins
- **THEN** a non-deprecated progress indicator is displayed without using ProgressDialog

