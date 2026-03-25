## Context

LightNovelReader is a Java Android app (minSdk 24, targetSdk 34) with 36 source files across fragments, database, web parsers, cloud backup, and adapters. A recent change fixed 14 bugs — database migration safety, fragment lifecycle guards, navigation back stack, TTS decoupling, singleton enforcement, Google auth null safety, and cloud backup session management. The app currently has zero real tests (only placeholder examples). All tests will be instrumented tests running on device/emulator.

Additionally, there is an active bug: ReaderFragment loses displayed content when returning from background (e.g., after launching TTS/external reader). This change fixes that bug and includes its passing regression test.

Key constraints:
- No CI infrastructure — tests run locally via `./gradlew connectedAndroidTest`
- Google Play Services may or may not be available on the test device
- Web parsers depend on HTML structure from external sites — tests must use local fixtures
- Singleton patterns use static state that persists across test methods without explicit reset
- Chapter text can be large — must not go in saved instance Bundle (Binder transaction limit)

## Goals / Non-Goals

**Goals:**
- Regression coverage for all 14 bug fixes from the archived change plus the new ReaderFragment state-persistence fix
- Core app flow coverage: novel CRUD, URL routing, parser content extraction, library→reader round-trips, state persistence
- Fix ReaderFragment state-persistence bug with offline-safe, side-effect-free restore
- Deterministic, repeatable tests that don't depend on network or external services
- Test isolation — each test method starts from clean state
- Minimal production code changes (testability seams + ReaderFragment lifecycle fix)

**Non-Goals:**
- Performance or load testing
- Network integration tests against live novel sites
- Code coverage metrics or CI integration
- Full end-to-end multi-screen UI flow tests (e.g., complete onboarding-to-reading journey)

## Decisions

### 1. All tests as instrumented tests (`androidTest/`)

**Choice:** All tests run as instrumented tests on device/emulator, no Robolectric.

**Why over Robolectric:** The bugs being tested involve real SQLite behavior (migration edge cases, cursor handling), real fragment lifecycle (detach/attach timing), and real Android framework APIs. Robolectric shadows these differently enough that tests could pass on Robolectric but miss real-device regressions — exactly the class of bugs we're protecting against.

**Trade-off:** Slower test execution (~2-5 min vs seconds), requires connected device. Acceptable given no CI and local-only execution.

### 2. Local HTML fixture files for parser tests

**Choice:** Store HTML fixture files under `app/src/androidTest/assets/` and load via `InstrumentationRegistry.getInstrumentation().getContext().getAssets()`.

**Why over MockWebServer:** Parser tests validate HTML parsing logic (JSoup selectors, element extraction, bounds checking), not HTTP behavior. Feeding local HTML directly to `Jsoup.parse()` tests the same code path as production without network complexity. MockWebServer would add a dependency and test HTTP plumbing we don't care about.

**Fixture naming:** `{ParserName}_{scenario}.html` (e.g., `FreeWebNovel_normal.html`, `WebParser_empty_elements.html`).

### 3. `@VisibleForTesting` reset hooks and testability seams

**Choice:** Add static `resetForTesting()` methods to `CloudBackupManager`, `NovelDatabaseHelper`, and `URLHandler` that null out the static instance field. Additionally, add a `@VisibleForTesting` setter on `CloudBackupManager` to force `googleSignInClient = null` for deterministic null-client testing. Guard all with `@VisibleForTesting` annotation.

**Why over constructor injection:** The codebase uses static singletons pervasively. Refactoring to dependency injection would be a behavioral change beyond the proposal's scope. Reset hooks and targeted setters are the minimal seams needed for test isolation.

**Pattern — singleton reset:**
```java
@VisibleForTesting
static void resetForTesting() {
    instance = null;
}
```

**Pattern — sign-in prompt reset:**
```java
@VisibleForTesting
static void resetSignInPromptForTesting() {
    signInPromptShown = false;
}
```

**Pattern — force null sign-in client (google-auth-safety):**
```java
@VisibleForTesting
void setGoogleSignInClientForTesting(GoogleSignInClient client) {
    this.googleSignInClient = client;
}
```

This allows `GoogleAuthSafetyTest` to force `getSignInClient()` to return null on any device, including those with Play Services present. The test creates a `CloudBackupManager` instance, calls `setGoogleSignInClientForTesting(null)`, then verifies that `SettingsFragment` handles the null return correctly (toast + no crash). This covers the exact `google-auth-safety` spec requirement without depending on device Play Services state.

### 4. Test database strategy

**Choice:** Each database test creates a fresh uniquely-named SQLite database, not the app's live database.

**Seam required:** `NovelDatabaseHelper` hardcodes `DATABASE_NAME = "novels.db"` and always passes it to the `SQLiteOpenHelper` constructor. To enable per-test isolation, add a `@VisibleForTesting` constructor overload that accepts a custom database name:

```java
@VisibleForTesting
NovelDatabaseHelper(Context context, String databaseName) {
    super(context, databaseName, null, DATABASE_VERSION);
    this.context = context;
}
```

Tests use `new NovelDatabaseHelper(context, "test_novels_" + UUID.randomUUID() + ".db")` and delete via `@After`. The production singleton path (`getInstance()`) continues to use the hardcoded name. This ensures migration tests exercise real SQLite on-disk behavior (WAL, journal modes) identical to production.

### 5. Test class organization

**Choice:** One test class per capability area, organized into two layers:

**Layer 1 — Bug fix regressions (14 existing + 1 new):**

| Test Class | Capability | Bug Fixes Covered |
|---|---|---|
| `DatabaseMigrationTest` | database-migration-safety | #1 (ROWID tiebreaker), #10 (column index bounds) |
| `FragmentLifecycleTest` | fragment-lifecycle-safety | #2 (isAdded guards), #12 (CloudBackupManager singleton), #13 (NovelDatabaseHelper singleton) |
| `NavigationBackStackTest` | navigation-backstack | #4 (tab switch back stack), #14 (deprecated listener) |
| `WebParserTest` | content-parsing | #3 (empty element handling) |
| `GoogleAuthSafetyTest` | google-auth-safety | #6 (sign-in client null check) |
| `ReaderUxTest` | reader-ux | #5 (TTS auto-launch decoupling) |
| `CloudBackupSessionTest` | fragment-lifecycle-safety | #7 (sign-in dialog session suppression), #11 (shared backup method) |
| `SingletonTest` | network-performance + fragment-lifecycle-safety | #8 (OkHttpClient singleton), #12, #13 |
| `ReaderStatePersistenceTest` | fragment-lifecycle-safety | #15 (new: ReaderFragment state loss on background/foreground) |

**Layer 2 — Core app flow coverage:**

| Test Class | Coverage |
|---|---|
| `NovelDatabaseCrudTest` | Insert, update, delete, query by status, duplicate handling |
| `UrlRoutingTest` | URL → correct parser subclass mapping for all 8 parsers |
| `ParserContentExtractionTest` | Each parser extracts title, content, next/prev links from HTML fixtures |
| `SortPreferencesTest` | Sort preference persistence across sessions |

### 6. Fragment testing approach

**Choice:** Use `FragmentScenario` from `androidx.fragment:fragment-testing` to launch fragments in isolation for lifecycle tests. Use `ActivityScenario` with `MainActivityWithBottomNav` for navigation back stack tests and library→reader round-trip tests.

**Build requirement:** `FragmentScenario` requires a debug manifest declaring its empty host activity (`EmptyFragmentActivity`). This is provided by the separate `fragment-testing-manifest` artifact, which must be added as a `debugImplementation` dependency:

```gradle
debugImplementation 'androidx.fragment:fragment-testing-manifest:1.6.2'
```

The existing `androidTestImplementation 'androidx.fragment:fragment-testing:1.6.2'` provides the test APIs but NOT the manifest entry. Both are needed.

**Why FragmentScenario:** It provides lifecycle control (move to CREATED, STARTED, RESUMED, DESTROYED) which is essential for testing `isAdded()` guards and state restoration. It avoids needing to launch the full activity for lifecycle-only tests.

**ActivityScenario usage:** Navigation tests (`NavigationBackStackTest`), library→reader round-trips, and `ReaderStatePersistenceTest` need the real `MainActivityWithBottomNav`. These use `ActivityScenario.launch(MainActivityWithBottomNav.class)`. For state-persistence tests, use `ActivityScenario.recreate()` to simulate process recreation.

### 7. ReaderFragment state-persistence fix

**Choice:** Two-tier persistence — lightweight nav links in saved instance Bundle, rendered chapter text in a local cache file via `SaverLoaderUtils`.

**Gate in `onCreateView()` — prevent auto-load on restore:**
The current `onCreateView()` unconditionally calls `loadNovelContent()` when fragment arguments contain a `url` (line 118-127). On activity recreation, arguments survive but saved instance state also exists. The fix adds a gate: check `savedInstanceState != null` before the args-driven auto-load. If saved state exists, skip the auto-load — `onViewStateRestored()` will handle restoration instead.

```java
// In onCreateView():
if (savedInstanceState == null && args != null && args.containsKey("url")) {
    // Fresh navigation from library — auto-load
    loadNovelContent();
} else if (savedInstanceState == null) {
    // Fresh creation, no args — use saved data from loadSavedData()
}
// If savedInstanceState != null — do nothing here, onViewStateRestored handles it
```

**Restore path in `onViewStateRestored()`:**
1. Restore `currentLink`, `nextLink`, `previousLink` from the saved instance Bundle
2. Restore rendered chapter text from cache file (e.g., `reader_content_cache` via `SaverLoaderUtils`)
3. Repopulate `urlEditText`, `fullTextEditText`, and navigation button states directly from restored values
4. Rebind `titleAndHost` and `currentNovel` from the database using the restored `currentLink` URL (lightweight DB lookup, no network fetch). This ensures the personal notes feature remains functional after restore — without it, "Save Notes" would show "Please load a novel first."
5. No call to `loadNovelContent()` — no network fetch, no cloud backup trigger, no progress writes
6. Fall back to `loadNovelContent()` only if both Bundle and cache file are absent (should not happen in the restore path, but defensive)

**Save path in `onSaveInstanceState()`:**
1. Put `currentLink`, `nextLink`, `previousLink` into the outState Bundle (lightweight strings)
2. Write `tempText.toString()` to cache file via `SaverLoaderUtils.saveLocally(String, ...)` (avoids Binder transaction limit)

**Cache file write timing:** Also write the cache file in `loadNovelContent()` after successful content load, so it's always fresh for the current chapter. This covers both the `onSaveInstanceState()` path and the case where the process is killed without `onSaveInstanceState()` being called.

**Prerequisite fix — `SaverLoaderUtils.loadFromLocal()` truncation bug:** The current `loadFromLocal()` (line 66) only calls `reader.readLine()` once and returns the first line. Chapter text is multiline, so this would truncate restored content. Fix: read all lines in a loop (`while ((line = reader.readLine()) != null)`) and append with newline separators. The `saveLocally(String, ...)` method already writes full content correctly — only the reader is broken. This fix is a prerequisite for the cache-based restore to work and also fixes any other existing callers of `loadFromLocal()` that expect full content.

**Why not Bundle for chapter text:** Novel chapters can be arbitrarily large. Android's saved instance state goes through Binder IPC which has a ~500KB transaction limit. Large chapters would cause `TransactionTooLargeException` on process recreation.

**Why not `loadNovelContent()` on restore:** It refetches over the network (fails offline), writes novel progress to the database (duplicate writes), and triggers `cloudBackupManager.backupToCloudIfSignedIn()` (duplicate backup). The restore path must be side-effect-free.

## Risks / Trade-offs

**[Risk] Test device variability** → Tests use `InstrumentationRegistry` context, not hardcoded paths. No assumptions about screen size, API level beyond minSdk 24. Google auth tests use `setGoogleSignInClientForTesting(null)` to force the null-client path deterministically on any device — no conditional skipping based on Play Services availability.

**[Risk] Singleton state leaks between tests** → `@Before`/`@After` methods call `resetForTesting()` on all singletons. Test runner uses `@FixMethodOrder(MethodSorters.NAME_ASCENDING)` only where order matters; default is unordered.

**[Risk] HTML fixtures become stale** → Fixtures are snapshots of site structure at time of writing. They test parsing logic correctness, not site compatibility. If a site changes structure, the parser itself needs updating — the test fixture stays valid for the parser version it was written against.

**[Risk] Fragment tests may be flaky on slow emulators** → Use `IdlingResource` or `CountDownLatch` for async operations rather than `Thread.sleep()`. Espresso's built-in synchronization handles most UI timing.

**[Risk] Cache file stale after chapter navigation** → Cache file is overwritten on every successful `loadNovelContent()` call, so it always reflects the most recently loaded chapter. If the user navigates chapters rapidly and the app is killed mid-navigation, the cache may be one chapter behind — acceptable since the `currentLink` in the Bundle is authoritative and a single reload recovers.

**[Risk] Cache file orphaned on normal exit** → Cache file persists across app launches. This is acceptable — it's a single file of bounded size (one chapter) and serves as a warm cache for the next launch. Can be cleaned up in a future change if needed.
