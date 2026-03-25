## 1. Build Setup & Prerequisites

- [x] 1.1 Add `debugImplementation 'androidx.fragment:fragment-testing-manifest:1.6.2'` to `app/build.gradle`
- [x] 1.2 Remove placeholder `ExampleUnitTest.java` and `ExampleInstrumentedTest.java`
- [x] 1.3 Create `app/src/androidTest/assets/` directory for HTML fixtures

## 2. Production Testability Seams

- [x] 2.1 Add `@VisibleForTesting static void resetForTesting()` to `CloudBackupManager` (nulls `instance`, shuts down executor)
- [x] 2.2 Add `@VisibleForTesting static void resetSignInPromptForTesting()` to `CloudBackupManager` (resets `signInPromptShown`)
- [x] 2.3 Add `@VisibleForTesting void setGoogleSignInClientForTesting(GoogleSignInClient client)` to `CloudBackupManager`
- [x] 2.4 Add `@VisibleForTesting static void resetForTesting()` to `NovelDatabaseHelper` (nulls `instance`)
- [x] 2.5 Add `@VisibleForTesting` constructor `NovelDatabaseHelper(Context context, String databaseName)` for per-test databases
- [x] 2.6 Add `@VisibleForTesting static void resetForTesting()` to `URLHandler` (nulls static `OkHttpClient`, synchronized lazy getter)

## 3. Production Bug Fixes

- [x] 3.1 Fix `SaverLoaderUtils.loadFromLocal()` to read all lines (not just first line) — loop with `readLine()` and newline concatenation
- [x] 3.2 Add `onSaveInstanceState()` to `ReaderFragment` — persist `currentLink`, `nextLink`, `previousLink` to Bundle, write `tempText` to cache file via `SaverLoaderUtils`
- [x] 3.3 Add `savedInstanceState != null` gate in `ReaderFragment.onCreateView()` — skip args-driven `loadNovelContent()` when restoring
- [x] 3.4 Add `onViewStateRestored()` to `ReaderFragment` — restore links from Bundle, rendered text from cache file, rebind `titleAndHost`/`currentNovel` from database via exact URL lookup, repopulate UI without network or side effects
- [x] 3.5 Write cache file in `loadNovelContent()` after successful content load (keeps cache fresh for current chapter)

## 4. HTML Fixture Files

- [x] 4.1 Create `WebParser_empty_elements.html` fixture (empty content elements for bounds checking test)
- [x] 4.2 Create `FreeWebNovel_normal.html` fixture (normal chapter page with title, content, next/prev links)
- [x] 4.3 Create `RoyalRoad_normal.html` fixture (normal chapter page)
- [x] 4.4 Create fixture files for remaining parsers (MTLReader, NovelTop, LightNovelReader, InfiniteNovelTranslation, EuropaIsACoolMoon)

## 5. Bug Fix Regression Tests (Layer 1)

- [x] 5.1 Write `DatabaseMigrationTest` — ROWID tiebreaker dedup, required column bounds checking, missing required column throws, optional column fallback
- [x] 5.2 Write `FragmentLifecycleTest` — isAdded guards on detached fragments, CloudBackupManager singleton, NovelDatabaseHelper singleton
- [x] 5.3 Write `NavigationBackStackTest` — tab switch no back stack, library→reader preserves back stack
- [x] 5.4 Write `WebParserTest` — empty element handling with fixture file
- [x] 5.5 Write `GoogleAuthSafetyTest` — sign-in null client, sign-out null client (using `setGoogleSignInClientForTesting(null)`), non-null mock client returns provided client
- [x] 5.6 Write `ReaderUxTest` — content load does not auto-launch TTS, speak button sets flag
- [x] 5.7 Write `CloudBackupSessionTest` — sign-in prompt shown once per session, reset enables prompt
- [x] 5.8 Write `SingletonTest` — OkHttpClient singleton, CloudBackupManager singleton, NovelDatabaseHelper singleton after reset, URLHandler reset creates fresh OkHttpClient on next request, NovelDatabaseHelper test constructor creates named database (not novels.db)
- [x] 5.9 Write `ReaderStatePersistenceTest` — content survives activity recreation, personal notes functional after restore, no network fetch on restore, fresh navigation (null savedInstanceState + URL arg) auto-loads content

## 6. Core App Flow Tests (Layer 2)

- [x] 6.1 Write `NovelDatabaseCrudTest` — insert/retrieve, update status, upsert, delete, query by status
- [x] 6.2 Write `UrlRoutingTest` — each parser's URL routes correctly, unknown URL handled
- [x] 6.3 Write `ParserContentExtractionTest` — each parser extracts title, content, next/prev links from fixtures
- [x] 6.4 Write `SortPreferencesTest` — sort preference saved and restored

## 7. Verification

- [ ] 7.1 Run full test suite via `./gradlew connectedAndroidTest` and verify all tests pass (deferred — requires connected device/emulator; compile verified via `compileDebugAndroidTestJavaWithJavac`)
- [x] 7.2 Write `SaverLoaderUtilsTest` — multiline string round-trips through `saveLocally(String,...)`/`loadFromLocal()`, empty string round-trip, single-line round-trip
