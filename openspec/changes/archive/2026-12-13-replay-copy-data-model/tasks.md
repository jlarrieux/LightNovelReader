# Tasks: Replay copy data model and library

## Deliverables

- `README.md` (checklist: readme) document replay-copy behavior, the current opening limitation, the exact JVM test count, and that real-device behavior is unverified
- `app/src/main/java/com/jeannius/lightnovelreader/database/NovelDatabaseHelper.java` add the version 5 schema, migration, and replay-row operations
- `app/src/main/java/com/jeannius/lightnovelreader/model/Novel.java` represent replay parent and replay chapter links on a novel row
- `app/src/main/java/com/jeannius/lightnovelreader/adapter/NovelAdapter.java` bind replay rows consistently in the library list
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/NovelListFragment.java` add replay creation, unavailable-tap, reset, and delete behavior
- `app/src/main/java/com/jeannius/lightnovelreader/sync/ReadingListBootstrapSync.java` exclude replay rows before chapter URL resolution and dispatch
- `app/src/main/res/menu/menu_novel_actions.xml` define the replay-specific and create-copy menu actions
- `app/src/main/res/values/strings.xml` add user-facing replay-copy labels and messages
- `app/src/test/java/com/jeannius/lightnovelreader/database/NovelDatabaseHelperReplayCopyTest.java` cover the production schema, migration, and row-operation seams
- `app/src/test/java/com/jeannius/lightnovelreader/model/NovelReplayCopyTest.java` cover replay identity and row fields
- `app/src/test/java/com/jeannius/lightnovelreader/sync/ReadingListBootstrapSyncTest.java` prove the real bootstrap run excludes a replay row sharing the canonical server key
- `scripts/server2_result_gate.py` set the minimum executed-test count to the exact declared test count

## Tasks

- [x] 1. Add replay-row identity and version 5 database support. Preserve the version 4 fields and rows, retain the existing older-version duplicate-title migration and its most-recent-row/lowest-ID tie-break, enable foreign keys on every connection, and add the unique replay-parent index with cascade deletion. Store the exact `<title> (replay)` label, refuse label collisions and replay parents, and allow at most one replay per canonical row. Keep title- and URL-based ordinary lookup, insert/update, status, notes, and deletion restricted to canonical rows; use row IDs for replay operations. A new/reset copy has READING status, Chapter 1, an empty URL marker, empty notes, and null replay previous/next links. Reset and copy deletion affect only the replay row; canonical deletion reports its dependent copy.
- [x] 2. Add the library actions and interim tap behavior. Show replay copies in Reading and All independently of the canonical status. Offer Create replay copy only while one does not exist; limit replay long-press actions to Start over and Delete replay copy. Confirm deletion by copy row ID and identify the cascade when deleting a canonical novel. Until reader identity support exists, tapping a replay copy shows that it cannot yet be opened and stays on the Library screen; it must not navigate to ReaderFragment, start TTS, or pass through the canonical reader route.
- [x] 3. Exclude replay rows from server bootstrap and add the regression test. The production check must happen before chapter URL inspection, URL extraction, coalescing, seeded-set lookup, or dispatch. Exercise the real `ReadingListBootstrapSync.run()` path with a canonical row and a replay row whose valid chapter URLs produce the same server key, and assert that only the canonical row is dispatched. Cover row identity and database/migration behavior through the production seams; do not duplicate the replay filter in test-only code.
- [x] 4. Document the shipped scope and align the server2 result floor. Recount all `@Test` declarations after the regression tests are final; update `MIN_EXECUTED_TESTS` and the README's declared count to that exact total, starting from the current 306. Keep the README explicit that real-device behavior is unverified and that replay copies cannot be opened until the reader-identity slice. No test task may require a laptop Gradle run, device, emulator, or adb.

## Scope and verification notes

This change implements only the replay data model, library actions, and the bootstrap exclusion. Do not change ReaderFragment position saving, TtsPlaybackService, ReadingPositionRepository, the global current/previous/next/map files, JSON export/import, or Google Drive backup/restore behavior. Cached audio keeps its existing chapter URL, text, and voice identity. Replay rows are not sent to server bootstrap.

Run no Gradle task, test, emulator, or adb command on this laptop; nothing is compiled here. The Overlord runs the full JVM suite on server2 against the exact implementation head and holds merge on that result. If any test helper is called more than once, use unnamed `TemporaryFolder.newFolder()` or `newFile()` calls rather than reusing a named child.

The only existing test found that reads production source text is `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java`; it reads `ReaderFragment.java` and `fragment_reader.xml`, neither of which is a deliverable in this change.

## Corrections to approved artifacts

- Sealed artifact: Proposal/proposal.md
- Incorrect statement: "The only JVM test checked that reads Java source text is `ReaderFragmentIntegrationOrderTest`, which reads `ReaderFragment.java`."
- Corrected statement: "`ReaderFragmentIntegrationOrderTest` reads both `ReaderFragment.java` and `fragment_reader.xml`. Neither file is a deliverable in this change."
