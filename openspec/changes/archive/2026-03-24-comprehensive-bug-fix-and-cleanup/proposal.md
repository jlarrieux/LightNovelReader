## Why

The LightNovelReader app has 14 open bugs spanning crash/data-loss issues, UX regressions, performance problems, and tech debt. Seven are high-priority: a database migration that fails on duplicate timestamps (data loss), NPE crashes from async callbacks on detached fragments, WebParser crash on empty element lists, back stack accumulation on every bottom nav tap, auto-launching TTS on content load, null sign-in client crash on non-Play-Services devices, and sign-in dialog spam on every chapter navigation. These must be fixed before any new feature work — multiple are crash-on-launch or data-loss scenarios.

## What Changes

### High Priority (Crash / Data Loss)
- **Fix DB v4 migration**: Add tiebreaker (ROWID) to `migrateTitleAsUniqueKey()` INSERT...SELECT so duplicate `last_read_date` values don't violate UNIQUE(title) constraint (NovelDatabaseHelper.java:98-101)
- **Guard async callbacks**: Add `isAdded()` checks before `getActivity()` calls inside CompletableFuture and cloud backup callbacks in ReaderFragment, NovelListFragment, and SettingsFragment
- **Bounds-check WebParser**: Check `textBase.isEmpty()` before `textBase.get(0)` in `handleParsing()` (WebParser.java:47)
- **Fix bottom nav back stack**: Remove `addToBackStack(null)` from tab-switching fragment transactions in MainActivityWithBottomNav (line 80); only use back stack for in-section navigation
- **Decouple TTS from content loading**: Remove automatic `launchTtsApp()` call after content loads (ReaderFragment.java:288); only launch from explicit user action (Speak button)
- **Null-guard sign-in client**: Check `getSignInClient() != null` before calling `.getSignInIntent()` and `.signOut()` in SettingsFragment (lines 277, 282); show "Play Services unavailable" message
- **Suppress sign-in dialog spam**: Show sign-in prompt at most once per session in the shared `backupToCloudIfSignedIn()` utility (affects both ReaderFragment and NovelListFragment callers), not on every chapter change or library status update

### Medium Priority (Performance / Architecture)
- **Singleton OkHttpClient**: Move OkHttpClient construction to a static singleton in URLHandler instead of creating per request (lines 38-42)
- **Remove debug HTML logging**: Delete `System.out.println(doc)` at URLHandler.java:60
- **Fix unsafe getColumnIndex**: Check for -1 return from `cursor.getColumnIndex()` in `cursorToNovel()` (NovelDatabaseHelper.java:238-242, 253)
- **Extract shared backup method**: Deduplicate `backupToCloudIfSignedIn()` from ReaderFragment and NovelListFragment into a shared utility
- **Singleton CloudBackupManager and NovelDatabaseHelper**: Refactor to singleton or activity-scoped instances instead of per-fragment instantiation

### Low Priority (Cleanup — folded into affected capabilities above)
- **Deprecated API sweep**: Replace `setOnNavigationItemSelectedListener` with `setOnItemSelectedListener` (folded into `navigation-backstack`), replace `ProgressDialog` with `ProgressBar` (folded into `fragment-lifecycle-safety`), fix `singleInstance` launch mode (folded into `navigation-backstack`), remove dead code and hard-coded synonyms (folded into `content-parsing` and `network-performance`)
- **Remove unreferenced vector drawables**: Delete `a4.xml` and `_8abe6d3a57f4bf7ac7e7df0363b6b6b.xml` if confirmed unused (folded into `network-performance` as build artifact cleanup)

## Capabilities

### New Capabilities
- `database-migration-safety`: Robust SQLite migration logic with deduplication tiebreakers and column index safety
- `fragment-lifecycle-safety`: Async callback guards, singleton resource management (CloudBackupManager, NovelDatabaseHelper), shared backup utility with session-scoped sign-in prompt rate limiting, ProgressDialog→ProgressBar migration
- `content-parsing`: WebParser bounds checking on empty element lists, dead code removal in parsers, hard-coded synonym cleanup
- `navigation-backstack`: Correct bottom navigation back stack behavior, deprecated listener replacement, singleInstance launch mode fix
- `reader-ux`: Content loading decoupled from TTS launch
- `google-auth-safety`: Null-safe Google Sign-In client handling for non-Play-Services devices
- `network-performance`: Singleton HTTP client, debug logging removal, unreferenced drawable cleanup

### Modified Capabilities
(none — no existing specs)

## Impact

- **Database**: Migration path changes affect existing users upgrading from DB v3 to v4. Must preserve all novel data.
- **Fragments**: ReaderFragment, NovelListFragment, SettingsFragment all modified for lifecycle safety and singleton usage.
- **Navigation**: MainActivityWithBottomNav back button behavior changes — user-facing UX change.
- **Network**: URLHandler singleton OkHttpClient affects all web parser requests.
- **Build**: Removing unused drawables reduces APK size. Deprecated API fixes may require min SDK review.
- **Dependencies**: No new dependencies. No removed dependencies.
