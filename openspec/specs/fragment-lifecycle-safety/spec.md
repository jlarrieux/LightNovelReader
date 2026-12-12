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
`ReaderFragment` SHALL persist navigation state (`currentLink`, `nextLink`, `previousLink`) in `onSaveInstanceState()` and rendered chapter text in a local cache file via `SaverLoaderUtils`. When saving instance state, it SHALL also capture the displayed chapter's positive `Novel.id` and its `lastReadDate` when available. On restoration (`onViewStateRestored()`), the fragment SHALL first restore UI state from the Bundle and cache file, then rebind `currentNovel` and the title value used for its notes from the local database row identified by the captured `Novel.id`, without triggering restoration-specific cloud backup side effects. This ID-based binding SHALL be independent of the restored chapter URL, because that URL may no longer match the novel row after the saved reading position advances. It SHALL be established before saved-position reconciliation and retained when reconciliation does not qualify or its one load attempt fails. Ordinary restoration SHALL NOT call `loadNovelContent()` or make a network request. The sole exception is saved-position reconciliation: after restoring the displayed chapter and its novel binding, the fragment MAY open the saved-position URL through the ordinary content-load path exactly once when that URL differs from the restored chapter URL, the positive `Novel.id` captured with the restored chapter matches the positive ID resolved for the saved-position URL, and the saved-position row's `lastReadDate` is strictly later than the timestamp captured for the restored chapter. If the saved position is absent or cannot be resolved to a novel row, the identity or timestamp metadata is unavailable, the IDs differ, the URLs are equal, or the saved-position timestamp is not later, the fragment SHALL keep the restored chapter and make no request. A selected URL SHALL be attempted once; if loading fails, returns no content, or cannot complete while offline, the fragment SHALL restore the saved URL, links, ID-based novel binding when available, and cached text without retry. Reconciliation SHALL NOT add a separate position write or cloud-backup action; a successful ordinary content load SHALL use only its existing position-save path and ordinary behavior. If the captured ID is absent (including in legacy saved state) or no row with that ID exists, the fragment SHALL still restore the saved chapter offline but SHALL NOT guess a novel binding from its possibly stale URL, title, or host; notes remain unbound in that case. A fresh launch with an explicit `url` argument SHALL continue to open that requested URL without saved-position reconciliation.

#### Scenario: Content restored after activity recreation
- **WHEN** ReaderFragment is displaying chapter content and the activity is recreated, with no qualifying newer saved position for the same novel
- **THEN** the fragment displays the same chapter text, URL, and navigation buttons from saved state without a network fetch

#### Scenario: Recreation opens a newer saved position for the same novel
- **WHEN** the restored chapter URL differs from the saved-position URL, their positive novel IDs match, and the saved-position row has a strictly later `lastReadDate`
- **THEN** the fragment restores the saved chapter first and opens the saved-position URL once through the ordinary content-load path
- **AND** the reconciliation adds no separate position write or cloud-backup action

#### Scenario: Reconciliation load fails or is offline
- **WHEN** the recreated reader selects a newer same-novel saved position but its one ordinary content-load attempt fails, returns no content, or cannot complete offline
- **THEN** the fragment restores the saved-instance chapter URL, navigation links, cached text, and the database row bound by the captured `Novel.id` when that row is available
- **AND** it does not retry or perform an additional position write or cloud-backup action

#### Scenario: Restoration metadata does not qualify
- **WHEN** the saved position is absent or cannot be resolved to a novel row, identity or timestamp metadata is unavailable, the novel IDs differ, the URLs are equal, or the saved-position timestamp is equal to or older than the restored chapter timestamp
- **THEN** the fragment keeps the URL, navigation links, and cached text from saved instance state without a network fetch
- **AND** it retains the notes binding resolved by captured `Novel.id` when that database row exists
- **AND** when the ID or row is unavailable, it leaves notes unbound instead of guessing from the restored URL, title, or host

#### Scenario: onCreateView skips auto-load on restore
- **WHEN** ReaderFragment's `onCreateView()` runs with a non-null `savedInstanceState` and fragment arguments contain a URL
- **THEN** `loadNovelContent()` is NOT called in `onCreateView()` — restoration and any qualifying reconciliation happen later in `onViewStateRestored()`

#### Scenario: Personal notes functional after restore
- **WHEN** ReaderFragment is restored from saved state containing a positive `Novel.id` whose database row still exists, even if the restored chapter URL no longer matches that row's current URL
- **THEN** `currentNovel` and the notes title value are rebound from that row by ID and "Save Notes" operates on the correct novel

#### Scenario: Restored chapter URL no longer resolves to its novel row
- **WHEN** the displayed chapter URL in saved instance state is older than the URL stored in the novel row, and the saved state contains that row's positive `Novel.id`
- **THEN** the fragment binds `currentNovel` and its notes data from the database by the captured ID without requiring an exact match for the old chapter URL
- **AND** the binding remains available whether saved-position reconciliation is skipped, succeeds, or falls back after its one failed load attempt
- **AND** restoration makes no network request unless the saved-position reconciliation conditions independently qualify

#### Scenario: Fresh navigation auto-loads content
- **WHEN** ReaderFragment's `onCreateView()` runs with a null `savedInstanceState` and fragment arguments contain a URL
- **THEN** `loadNovelContent()` is called to fetch and display the chapter

#### Scenario: Fresh launch honors an explicit chapter URL
- **WHEN** the reader is launched fresh from the library with an explicit `url` argument
- **THEN** it opens the requested URL regardless of the locally saved position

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

