# instrumented-testing Specification

## Purpose

Define instrumented regression coverage for database, lifecycle, navigation, parsing, authentication, TTS, backup, networking, reader state, and preferences.

## Requirements

### Requirement: Database migration regression tests
The test suite SHALL include instrumented tests that verify database migration safety. Tests MUST use a `@VisibleForTesting` constructor on `NovelDatabaseHelper` to create per-test databases with unique names.

#### Scenario: ROWID tiebreaker deduplication in v4 migration
- **WHEN** a test database at version 3 contains duplicate novels with the same `last_read_date`
- **THEN** the v4 migration keeps only the row with the lowest ROWID and no crash occurs

#### Scenario: Required column index bounds checking
- **WHEN** a cursor is read via `cursorToNovel()` with all required columns present
- **THEN** `getColumnIndexOrThrow()` succeeds for id, title, url, current_chapter, last_read_date, and status

#### Scenario: Missing required column throws
- **WHEN** a cursor is read via `cursorToNovel()` and a required column (e.g., title) is missing
- **THEN** `getColumnIndexOrThrow()` throws `IllegalArgumentException` (expected behavior — the test verifies the guard catches schema violations)

#### Scenario: Optional column fallback
- **WHEN** a cursor is read via `cursorToNovel()` and optional columns (date_added, personal_notes) are missing
- **THEN** the method returns a Novel with default values for the missing columns without throwing

### Requirement: Fragment lifecycle regression tests
The test suite SHALL include instrumented tests that verify `isAdded()` guards in async callbacks. Tests MUST use `FragmentScenario` to control fragment lifecycle state.

#### Scenario: Callback fires on detached fragment
- **WHEN** a ReaderFragment is moved to DESTROYED state and an async callback fires
- **THEN** no `IllegalStateException` or `NullPointerException` is thrown

#### Scenario: CloudBackupManager singleton returns same instance
- **WHEN** `CloudBackupManager.getInstance(context)` is called from two different contexts
- **THEN** both calls return the same instance

#### Scenario: NovelDatabaseHelper singleton returns same instance
- **WHEN** `NovelDatabaseHelper.getInstance(context)` is called from two different contexts
- **THEN** both calls return the same instance

### Requirement: Navigation back stack regression tests
The test suite SHALL include instrumented tests that verify bottom navigation back stack behavior using `ActivityScenario` with `MainActivityWithBottomNav`.

#### Scenario: Tab switch does not add to back stack
- **WHEN** the user switches between bottom navigation tabs (Reader, Library, Parsers, Settings)
- **THEN** pressing back does NOT navigate through previously visited tabs

#### Scenario: Library to reader navigation preserves back stack
- **WHEN** the user navigates from library to reader via novel selection
- **THEN** pressing back returns to the library tab

### Requirement: Web parser robustness regression tests
The test suite SHALL include instrumented tests that verify parser empty element handling using local HTML fixture files loaded from `app/src/androidTest/assets/`.

#### Scenario: Empty element list produces error message
- **WHEN** `handleParsing()` receives an empty element list from parsed HTML
- **THEN** a graceful error message is returned and no `IndexOutOfBoundsException` is thrown

### Requirement: Google auth null safety regression tests
The test suite SHALL include instrumented tests that verify null sign-in client handling. Tests MUST use `setGoogleSignInClientForTesting(null)` to force the null-client path deterministically.

#### Scenario: Sign-in with null client shows toast
- **WHEN** `getSignInClient()` returns null and sign-in is attempted
- **THEN** no crash occurs and appropriate fallback behavior is triggered

#### Scenario: Sign-out with null client shows toast
- **WHEN** `getSignInClient()` returns null and sign-out is attempted
- **THEN** no crash occurs and appropriate fallback behavior is triggered

### Requirement: TTS launch decoupling regression tests
The test suite SHALL include instrumented tests that verify TTS only launches on explicit user action.

#### Scenario: Content load does not auto-launch TTS
- **WHEN** novel content loads successfully via `loadNovelContent()` and `launchTtsAfterLoad` is false
- **THEN** TTS is NOT launched

#### Scenario: Speak button sets launchTtsAfterLoad flag
- **WHEN** the user taps the Speak button
- **THEN** `launchTtsAfterLoad` is set to true before content loading begins

### Requirement: Cloud backup session management regression tests
The test suite SHALL include instrumented tests that verify sign-in dialog session suppression. Tests MUST use `resetSignInPromptForTesting()` for isolation.

#### Scenario: Sign-in prompt shown only once per session
- **WHEN** `backupToCloudIfSignedIn()` is called twice while not signed in
- **THEN** the sign-in prompt is triggered at most once and `signInPromptShown` is true after

### Requirement: OkHttpClient singleton regression tests
The test suite SHALL verify that `URLHandler` returns the same `OkHttpClient` instance across calls.

#### Scenario: Multiple handleURL calls reuse client
- **WHEN** `URLHandler` is accessed multiple times
- **THEN** the same static `OkHttpClient` instance is returned

### Requirement: ReaderFragment state persistence regression test
The test suite SHALL include an instrumented test that verifies ReaderFragment preserves displayed content across activity recreation.

#### Scenario: Content survives activity recreation
- **WHEN** ReaderFragment displays novel content and the activity is recreated via `ActivityScenario.recreate()`
- **THEN** the restored ReaderFragment displays the same chapter text, URL, and navigation state without a network fetch

#### Scenario: Personal notes remain functional after restore
- **WHEN** ReaderFragment is restored from saved state after activity recreation
- **THEN** `titleAndHost` and `currentNovel` are rebound from the database and the notes feature is functional

### Requirement: Novel database CRUD tests
The test suite SHALL include instrumented tests for core database operations.

#### Scenario: Insert and retrieve novel
- **WHEN** a Novel is inserted via `insertOrUpdateNovel()`
- **THEN** `getAllNovels()` returns a list containing that novel with matching fields

#### Scenario: Update novel status
- **WHEN** a Novel's status is changed from READING to COMPLETED via `updateNovelStatus()`
- **THEN** `getNovelsByStatus(COMPLETED)` returns that novel

#### Scenario: Insert or update upserts existing novel
- **WHEN** `insertOrUpdateNovel()` is called with a title that already exists
- **THEN** the existing novel is updated (not duplicated) and `getAllNovels()` contains exactly one entry for that title

#### Scenario: Delete novel
- **WHEN** a Novel is deleted via `deleteNovel()`
- **THEN** `getAllNovels()` no longer contains that novel

#### Scenario: Query by status
- **WHEN** novels with different statuses exist in the database
- **THEN** `getNovelsByStatus()` returns only novels matching the requested status

### Requirement: URL routing tests
The test suite SHALL include instrumented tests that verify URL-to-parser routing for all supported sites.

#### Scenario: FreeWebNovel URL routes to correct parser
- **WHEN** a URL with host matching freewebnovel.com is processed
- **THEN** `URLHandler` routes it to `FreeWebNovel` parser

#### Scenario: RoyalRoad URL routes to correct parser
- **WHEN** a URL with host matching royalroad.com is processed
- **THEN** `URLHandler` routes it to `RoyalRoadWebParser`

#### Scenario: Unknown URL produces error
- **WHEN** a URL with an unrecognized host is processed
- **THEN** an appropriate error is returned and no crash occurs

### Requirement: Parser content extraction tests
The test suite SHALL include instrumented tests that verify each parser extracts correct data from local HTML fixtures.

#### Scenario: Parser extracts title from fixture
- **WHEN** a parser processes its corresponding HTML fixture file
- **THEN** the extracted title matches the expected value

#### Scenario: Parser extracts next/previous links from fixture
- **WHEN** a parser processes its corresponding HTML fixture file
- **THEN** the extracted next and previous chapter links match expected values

### Requirement: Sort preferences persistence tests
The test suite SHALL include instrumented tests that verify sort preferences survive app restarts.

#### Scenario: Sort preference saved and restored
- **WHEN** a sort preference is saved via `SortPreferences`
- **THEN** reading the preference after a fresh `SortPreferences` instance returns the saved value
