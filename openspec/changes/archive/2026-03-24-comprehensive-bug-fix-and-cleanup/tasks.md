## 1. Database Migration Safety

- [x] 1.1 Fix DB v4 migration: add MIN(ROWID) tiebreaker to INSERT...SELECT in migrateTitleAsUniqueKey() (NovelDatabaseHelper.java:98-101)
- [x] 1.2 Replace getColumnIndex() with getColumnIndexOrThrow() for required columns (id, title, url, current_chapter, last_read_date, status) in cursorToNovel() (NovelDatabaseHelper.java:238-242, 253). Preserve existing fallback pattern for optional columns (date_added, personal_notes).

## 2. Fragment Lifecycle Safety

- [x] 2.1 Add isAdded() guards to all CompletableFuture callbacks and runOnUiThread calls in ReaderFragment before getActivity() calls
- [x] 2.2 Add isAdded() guards to async callbacks in NovelListFragment
- [x] 2.3 Add isAdded() guards to async callbacks in SettingsFragment
- [x] 2.4 Refactor CloudBackupManager to app-lifetime singleton via static getInstance(Context) using Application context. Remove any executor shutdown() calls from fragment onDestroy() paths.
- [x] 2.5 Refactor NovelDatabaseHelper to singleton via static getInstance(Context)
- [x] 2.6 Extract backupToCloudIfSignedIn() from ReaderFragment and NovelListFragment into CloudBackupManager singleton. Add static boolean signInPromptShown flag for session-scoped suppression.
- [x] 2.7 Replace deprecated ProgressDialog usage with ProgressBar or equivalent non-deprecated indicator

## 3. Content Parsing

- [x] 3.1 Add textBase.isEmpty() bounds check in WebParser.handleParsing() before textBase.get(0). Return user-facing error message on empty list.
- [x] 3.2 Remove dead code: delete saveAll() and getTextFromWeb() method definitions
- [x] 3.3 Remove hard-coded FreeWebNovel synonym list (replace with configurable synonym mechanism or remove if redundant)

## 4. Navigation Back Stack

- [x] 4.1 Remove addToBackStack(null) from loadFragment() tab-switch path in MainActivityWithBottomNav
- [x] 4.2 Ensure navigateToReaderWithUrl() preserves addToBackStack(null) for library→reader navigation
- [x] 4.3 Implement onBackPressed() dual-path logic: pop back stack if non-empty, navigate to home tab if not home, exit if on home tab
- [x] 4.4 Replace setOnNavigationItemSelectedListener with setOnItemSelectedListener
- [x] 4.5 Fix singleInstance launch mode in AndroidManifest.xml (replace with singleTask or remove)

## 5. Reader UX

- [x] 5.1 Add boolean launchTtsAfterLoad flag to ReaderFragment
- [x] 5.2 Update Speak button click handler: if content loaded, call launchTtsApp() directly; else set flag and call loadNovelContent()
- [x] 5.3 Update loadNovelContent() success callback: check launchTtsAfterLoad flag, call launchTtsApp() only if true, reset flag after
- [x] 5.4 Reset launchTtsAfterLoad to false in loadNovelContent() failure/exception paths (ReaderFragment.java:290,299) to prevent flag leak into subsequent non-TTS content loads

## 6. Google Auth Safety

- [x] 6.1 Add null check for getSignInClient() before getSignInIntent() in SettingsFragment (line 277). Show Toast "Google Play Services not available" when null.
- [x] 6.2 Add null check for getSignInClient() before signOut() in SettingsFragment (line 282). Show Toast when null.

## 7. Network Performance

- [x] 7.1 Refactor OkHttpClient in URLHandler to static singleton with configured timeouts
- [x] 7.2 Delete System.out.println(doc) debug logging at URLHandler.java:60
- [x] 7.3 Verify a4.xml and _8abe6d3a57f4bf7ac7e7df0363b6b6b.xml are unreferenced, then delete them
