## Context

LightNovelReader is a single-activity Android app (Java, minSDK 21) using fragment-based navigation with bottom nav. The codebase has accumulated 14 bugs across database migration, fragment lifecycle, web parsing, navigation, Google auth, and general cleanup. All changes stay within the existing architecture — no new modules, no dependency additions, no API changes.

Current architecture:
- `MainActivityWithBottomNav` hosts fragments via `FragmentManager`
- `ReaderFragment` handles content loading (via `URLHandler` + `WebParser` subclasses) and TTS
- `NovelListFragment` manages the library with categorization
- `SettingsFragment` manages Google Sign-In and cloud backup
- `NovelDatabaseHelper` extends `SQLiteOpenHelper` with migration logic up to DB v4
- `CloudBackupManager` wraps Google Drive API with `ExecutorService`
- `URLHandler` creates `OkHttpClient` and dispatches to parser subclasses

## Goals / Non-Goals

**Goals:**
- Fix all 7 high-priority crash/data-loss bugs
- Fix all 5 medium-priority performance/architecture issues
- Fold 2 low-priority cleanup items into affected capabilities
- Zero new dependencies
- All fixes backward-compatible with existing user data

**Non-Goals:**
- No UI redesign or new features
- No Kotlin migration
- No dependency upgrades (Google Play Services, OkHttp versions stay as-is)
- No new test infrastructure (no unit test framework added)
- No changes to cloud backup sync strategy (Phases 4-5 of db saving plan)

## Decisions

### 1. DB v4 Migration Fix — ROWID Tiebreaker
**Decision:** Add `MIN(ROWID)` as tiebreaker in the `INSERT...SELECT` deduplication query.
**Rationale:** `ROWID` is guaranteed unique and stable within a table. Using `MIN(ROWID)` deterministically selects the oldest row when multiple rows share the same `MAX(last_read_date)`. Alternative considered: `GROUP BY title` with aggregate — rejected because it would require restructuring the entire migration query and risks changing which row's data (URL, chapter) gets kept.

### 2. Fragment Lifecycle Guards — `isAdded()` Pattern
**Decision:** Guard all async callback paths (`CompletableFuture.thenAccept`, `runOnUiThread`) with `if (!isAdded()) return;` before any `getActivity()` call.
**Rationale:** Simpler and more defensive than try-catching `IllegalStateException` from `requireActivity()`. The `isAdded()` check is the standard Android pattern for this class of bug. Alternative: `WeakReference<Activity>` — rejected as over-engineering for this codebase.

### 3. Singleton Pattern — App-Lifetime Instances
**Decision:** Make `CloudBackupManager` and the `OkHttpClient` in `URLHandler` singletons via `static getInstance(Context)` pattern. `NovelDatabaseHelper` already extends `SQLiteOpenHelper` which Android recommends as singleton — enforce via `getInstance()`. All singletons are app-lifetime: the `ExecutorService` inside `CloudBackupManager` is **never shut down** during normal operation — it lives for the process lifetime. Remove any existing `shutdown()` calls from fragment `onDestroy()` paths. The OS reclaims resources on process death.
**Rationale:** Prevents resource leaks (thread pools, connection pools) from per-fragment instantiation. Application context used to avoid activity leaks. App-lifetime ownership eliminates the dead-executor problem: if a singleton's executor were shut down by one fragment's teardown, subsequent fragments would attempt backup on a dead executor. Since Android already kills the process on low memory, explicit shutdown provides no benefit and creates a reinitialization hazard. Alternative: Dagger/Hilt DI — rejected as too heavyweight for this codebase size. Alternative: singleton with executor recreation after shutdown — rejected as unnecessary complexity given app-lifetime ownership.

### 4. Shared Backup Utility — Static Method with Session Flag
**Decision:** Extract `backupToCloudIfSignedIn()` into a method on the `CloudBackupManager` singleton. Include a `static boolean signInPromptShown` flag (reset on process death) to suppress the sign-in dialog after the first dismissal per app session.
**Rationale:** DRY — identical 20-line method exists in both ReaderFragment and NovelListFragment. A `static boolean` is the correct mechanism: it resets on process death so users see the prompt once per app launch, and it requires no `SharedPreferences` overhead. Alternative: `SharedPreferences`-backed flag — rejected because users should see the prompt at least once per app launch, and persisted state would suppress it across launches.

### 5. Bottom Nav Back Stack — Dual Navigation Paths
**Decision:** Split fragment navigation into two paths: (a) `loadFragment()` for bottom-tab switches — no `addToBackStack()`, (b) `navigateToReaderWithUrl()` for library→reader navigation — preserves `addToBackStack(null)` so Back returns to the library. Override `onBackPressed()`: if back stack is non-empty, pop it (handles library→reader); if back stack is empty and current tab is not the home tab, navigate to home tab; otherwise finish the activity.
**Rationale:** Bottom nav tabs are peer destinations (no stack), but library→reader is in-section drill-down navigation that must support Back. The dual-path approach satisfies both Material Design guidelines and the user expectation that Back from a novel returns to the library. Alternative: single `loadFragment()` with a boolean parameter — rejected because the two paths have different semantic intent and the boolean would be error-prone.

### 6. TTS Decoupling — Explicit User-Triggered Launch
**Decision:** Introduce a `boolean launchTtsAfterLoad` flag in ReaderFragment. The Speak button sets `launchTtsAfterLoad = true` before calling `loadNovelContent()`. The content-load success callback checks the flag: if true, calls `launchTtsApp()` and resets the flag; if false, skips TTS. All other content-load callers (library click via `navigateToReaderWithUrl`, chapter navigation) leave the flag as `false`, so TTS only launches when the user explicitly taps Speak. If content is already loaded when Speak is tapped, call `launchTtsApp()` directly without reloading.
**Rationale:** The current Speak button relies on auto-launch in the load callback as its only TTS trigger path. Simply deleting the auto-launch would make TTS unreachable. The flag pattern preserves the existing load-then-launch flow for the Speak button while preventing unwanted TTS launches from library navigation and chapter changes.

### 7. WebParser Bounds Check — Early Return with Error
**Decision:** Add `if (textBase.isEmpty())` check before `textBase.get(0)` in `handleParsing()`. Return a user-facing error message ("Content not found — site layout may have changed") instead of crashing.
**Rationale:** Site layout changes are inevitable. Graceful degradation is better than crash. Alternative: try-catch around get(0) — rejected because the empty check is more readable and explicit about intent.

### 8. Google Auth Null Safety — Guard + Toast
**Decision:** In SettingsFragment, check `getSignInClient() != null` before calling methods on it. Show a Toast "Google Play Services not available" when null.
**Rationale:** Simple, clear feedback. Alternative: disable the sign-in button entirely — considered but deferred as it requires layout changes beyond the bug fix scope.

### 9. Column Index Safety — Wrapper Method
**Decision:** Add a private helper `getColumnIndexOrThrow()` (or use Android's `Cursor.getColumnIndexOrThrow()`) in `cursorToNovel()` to replace bare `getColumnIndex()` calls.
**Rationale:** `getColumnIndexOrThrow()` is the Android-recommended API — it throws `IllegalArgumentException` with a clear message naming the missing column, instead of silently returning -1 which causes confusing downstream errors.

### 10. Cleanup Items — Inline with Capabilities
**Decision:** Deprecated API replacements and dead code removal are done inline within the files already being modified for bug fixes. No separate cleanup pass.
**Rationale:** Minimizes review surface and ensures cleanup doesn't regress fixed behavior. Each cleanup item maps to a file already touched by a capability.

## Risks / Trade-offs

- **[Risk] DB migration fix on already-corrupted databases** → Mitigation: The fix only affects the upgrade path (v3→v4). Users who already upgraded successfully are unaffected. Users who failed to upgrade will retry on next app launch and hit the fixed path.
- **[Risk] Singleton CloudBackupManager holds Application context with app-lifetime ExecutorService** → Mitigation: Application context doesn't leak. ExecutorService is app-lifetime (never explicitly shut down) — OS reclaims on process death. No fragment teardown path shuts down the executor.
- **[Risk] Removing `addToBackStack` changes user-facing back behavior** → Mitigation: The new behavior matches Material Design guidelines and user expectations for bottom nav apps. No existing deep-link or intent-based navigation is affected.
- **[Risk] Sign-in dialog suppression flag resets on process death** → Mitigation: Intentional — users should see the prompt once per session. Process death is an acceptable reset boundary.

## Migration Plan

No migration needed. All changes are backward-compatible:
1. DB migration fix is idempotent — re-running on already-migrated DBs is a no-op (the INSERT...SELECT finds no rows in the old table)
2. Singleton refactors don't change external API surfaces
3. No schema version bump needed (the fix is to the v3→v4 migration path, not a new v5)

Rollback: Revert the commit. No persistent state changes beyond what the existing code already writes.
