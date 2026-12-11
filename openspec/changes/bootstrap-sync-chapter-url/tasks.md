# Implementation Tasks

## Deliverables

- `app/src/main/java/com/jeannius/lightnovelreader/sync/ReadingListBootstrapSync.java` validate bootstrap chapter URL candidates before extraction and skip invalid rows safely
- `app/src/test/java/com/jeannius/lightnovelreader/sync/ReadingListBootstrapSyncTest.java` cover fallback, invalid-row skip and logging, and URL-parser compatibility while retaining Royal Road de-duplication coverage
- `scripts/server2_result_gate.py` keep the server2 executed-test floor equal to the declared Android unit-test count
- `openspec/changes/bootstrap-sync-chapter-url/design.md` preserve the approved URL-selection and skip behavior in the change record
- `openspec/changes/bootstrap-sync-chapter-url/specs/reading-position-sync/spec.md` add the bootstrap URL-selection requirement to the capability delta
- `README.md` (checklist: readme) update only if it documents the affected bootstrap sync behavior

## Tasks

- [x] 1. Update `ReadingListBootstrapSync` so it checks trimmed `currentChapter` first and trimmed `url` second. A candidate is valid only when `java.net.URL` construction succeeds, the protocol is HTTP or HTTPS, and the host is non-empty. Treat parser and accessor failures as an invalid candidate, do not add a URI check, and pass the selected trimmed value unchanged to extraction and the sync payload. If neither candidate is valid, skip before extraction or dispatch and emit one warning containing the database row ID and fixed reason `no-valid-chapter-url`, without either candidate value; continue processing later rows. Do not change `ReaderFragment`, the server, the database schema, or Royal Road grouping and selection behavior.
- [x] 2. Add three JVM test methods: a display-text `currentChapter` falling back to a valid `url`; two invalid candidates producing one row-ID warning without leaking either value, skipping that row, and still syncing a later valid row; and a `java.net.URL`-valid HTTP(S) raw-space path being forwarded unchanged. Retain the existing Royal Road de-duplication tests and behavior. Do not remove or replace existing tests.
- [x] 3. Update `scripts/server2_result_gate.py` to `MIN_EXECUTED_TESTS = 255`, based on the current 252 declared `@Test` methods plus the three additions in task 2. Confirm the final source annotation count matches the constant without running tests; keep the server2 test exclusions unchanged.
- [x] 4. Review `README.md`; update it only if it currently describes bootstrap reading-position URL selection in a way that becomes inaccurate. Otherwise leave it unchanged and record that review in the Implementation conversation.
- [x] 5. Commit the implementation and this change's OpenSpec deliverables after implementation work is complete, staging only the exact paths in this task and excluding unrelated working-tree paths.

## Overlord-run verification

The Overlord runs the full `:app:testDebugUnitTest` suite on server2 from a committed revision and posts the result. The implementer does not run Gradle, tests of any kind, an emulator, adb, or an APK build on the laptop and makes no compilation or test-pass claim.
