## Why

The LightNovelReader app has zero test coverage — only placeholder examples exist in both `test/` and `androidTest/`. A recent OpenSpec change fixed 14 bugs across database migrations, fragment lifecycle safety, navigation, TTS decoupling, singleton patterns, and web parser robustness. Without tests, these fixes have no regression protection. Comprehensive test coverage across both regression and core app flows is needed to prevent future regressions.

Additionally, there is an active bug: selecting a novel from the library and launching TTS/external reader causes the ReaderFragment to lose its displayed content when returning to the app. Root cause: ReaderFragment has no `onSaveInstanceState()` logic — instance variables (`currentLink`, `nextLink`, `previousLink`, `tempText`) are ephemeral, and displayed content vanishes on process recreation or configuration change. This change includes both the fix and its passing regression test.

## What Changes

- **Fix ReaderFragment state persistence bug**: Add `onSaveInstanceState()` to persist lightweight navigation state (`currentLink`, `nextLink`, `previousLink`) into the saved instance Bundle. Rendered chapter text is NOT stored in the Bundle (avoids `TransactionTooLargeException` on large chapters) — instead, cache it to a local file via the existing `SaverLoaderUtils` file-backed persistence. In `onViewStateRestored()`, restore links from the Bundle and rendered text from the local cache file — no network fetch, no `loadNovelContent()` call, no cloud backup side effects. Only fall back to `loadNovelContent()` if both the Bundle and cache file are absent (fresh navigation). This ensures offline restore works, avoids Binder transaction limits, and avoids duplicate progress writes or backup triggers on ordinary resumes.
- Add a comprehensive instrumented test suite under `app/src/androidTest/` covering:
  - Regression tests for all 14 bug fixes from the archived change
  - Core app flow tests: novel CRUD, URL routing/parser selection, library→reader navigation round-trips, fragment state persistence across background/foreground transitions
  - Passing regression test for the ReaderFragment state-persistence fix
- Add minimal production testability refactors where static/global state prevents deterministic testing (e.g., `CloudBackupManager.resetForTesting()`, `@VisibleForTesting` reset hooks for `signInPromptShown`, `setGoogleSignInClientForTesting()`). These are narrow seams only — no behavioral changes beyond the ReaderFragment fix.
- Add any missing test dependencies to `app/build.gradle` (most already present)
- Remove placeholder example tests and replace with real coverage

## Capabilities

### New Capabilities
- `instrumented-testing`: Android instrumented test suite (`app/src/androidTest/`) with two layers of coverage:
  1. **Bug fix regressions (14 existing + 1 new):** database migration safety (ROWID tiebreaker, column index bounds), fragment lifecycle guards (`isAdded()` checks in async callbacks), navigation back stack (tab switches vs in-section navigation), web parser robustness (empty element handling), singleton enforcement (OkHttpClient, CloudBackupManager, NovelDatabaseHelper), Google auth null safety (sign-in client null checks), TTS launch decoupling (`launchTtsAfterLoad` flag behavior), cloud backup session management (`signInPromptShown` suppression), and ReaderFragment state persistence across background/foreground transitions.
  2. **Core app flow coverage:** novel database CRUD operations (insert, update, delete, query by status), URL routing to correct parser subclass, parser content extraction with local HTML fixtures, library→reader navigation with state preservation, and sort preference persistence.
  All tests are instrumented tests running on device/emulator via `./gradlew connectedAndroidTest`. Web parser tests use local HTML fixtures — no network mocking or MockWebServer needed.

### Modified Capabilities
- `fragment-lifecycle-safety`: Add `@VisibleForTesting` reset hooks on `CloudBackupManager` and `NovelDatabaseHelper` singletons to allow test isolation without changing runtime behavior. Fix ReaderFragment state persistence: implement `onSaveInstanceState()`, `onViewStateRestored()`, and `onResume()` to preserve and restore navigation state and content across lifecycle transitions.
- `google-auth-safety`: Add `@VisibleForTesting` setter on `googleSignInClient` and reset hook on `signInPromptShown` flag in `CloudBackupManager` to enable deterministic testing of null-client paths and session-scoped prompt suppression.
- `network-performance`: Add `@VisibleForTesting` reset hook on `URLHandler` static `OkHttpClient` singleton to allow test isolation.

## Impact

- **Code**: New test classes under `app/src/androidTest/java/com/jeannius/lightnovelreader/`, production fix in `ReaderFragment.java` (state persistence lifecycle methods), plus minimal `@VisibleForTesting` seams in `CloudBackupManager`, `NovelDatabaseHelper`, and `URLHandler`
- **Build**: No new test dependencies expected — existing Espresso, fragment-testing, and AndroidX test libraries are sufficient. HTML fixture files added under `app/src/androidTest/assets/` for parser tests.
- **CI**: Tests runnable via `./gradlew connectedAndroidTest` on any connected device/emulator
- **Existing code**: Production fix in `ReaderFragment.java` (adds lifecycle methods for state persistence). Minimal additional production changes limited to `@VisibleForTesting` reset hooks and testability setters on singleton classes.
- **Coverage targets**: All 14 archived bug fixes + 1 new ReaderFragment fix, plus core app flows (novel CRUD, URL routing, parser selection, library→reader round-trips, fragment state persistence across lifecycle transitions)
