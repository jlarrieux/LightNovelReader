# Implementation Tasks

## Deliverables

- `app/src/main/java/com/jeannius/lightnovelreader/sync/NovelUrlExtractor.java` add the approved Royal Road canonicalization branch while preserving existing extraction behavior for other hosts
- `app/src/main/java/com/jeannius/lightnovelreader/sync/ReadingListBootstrapSync.java` coalesce eligible rows that resolve to the same recognized Royal Road address
- `app/src/test/java/com/jeannius/lightnovelreader/sync/NovelUrlExtractorTest.java` cover Royal Road routes and preserve generic extraction regressions
- `app/src/test/java/com/jeannius/lightnovelreader/sync/ReadingListBootstrapSyncTest.java` cover canonical-key seeding and duplicate-row selection
- `scripts/server2_result_gate.py` keep the executed-test floor aligned with the Android unit-test annotation count
- `README.md` (checklist: readme) update the existing sync identity documentation if it describes behavior changed by this feature

## Tasks

- [x] 1. Extend `NovelUrlExtractor` with the approved Royal Road host and raw-path recognition rules. Canonicalize only the six accepted fiction and chapter route shapes to the canonical HTTPS novel address; preserve raw slug segments, ignore query/fragment and the one allowed trailing slash, and return unsupported or malformed Royal Road inputs unchanged without throwing. Keep generic and freewebnovel extraction byte-for-byte unchanged.
- [x] 2. Update `ReadingListBootstrapSync` to group only eligible rows that resolve to the same recognized Royal Road canonical address. Preserve each group's first-seen dispatch position, skip a group when its canonical key is seeded, and otherwise dispatch once using the row with the greatest `lastReadDate` (first query row on a tie). Retain independent-row behavior for non-Royal-Road rows and inputs that do not resolve to a recognized Royal Road route. Keep the selected row's resolved chapter URL as the chapter payload and seed only its canonical novel URL after success; do not remove old seeded values or alter stored rows.
- [x] 3. Add exactly 10 new `@Test` methods without removing or replacing existing tests: five extractor tests covering the six accepted route forms, host label boundaries and canonical origin, raw encoded slug plus query/fragment/trailing slash behavior, malformed or unsupported Royal Road inputs including non-ASCII IDs, and generic/freewebnovel regressions; and five bootstrap tests covering the old chapter-shaped seed resend and canonical success seed, failure retry, latest-read selection with first-row tie-breaking, first-seen dispatch order with one dispatch per canonical group, and seeded-group skipping while non-Royal-Road and unrecognized rows retain independent handling. Review existing instrumented assertions for consistency without running the instrumented suite.
- [x] 4. Run the named focused unit tests for `NovelUrlExtractorTest` and `ReadingListBootstrapSyncTest` only if this checkout satisfies the warm-checkout rules. Do not run the full unit suite or instrumented tests from this laptop.
- [x] 5. Review `README.md`; update it only if it currently describes reading-position sync identity in a way that the new canonicalization or bootstrap coalescing makes inaccurate. If it has no relevant statement, record that review in the implementation conversation and leave it unchanged.
- [x] 6. In the same implementation commit as the new Android tests, update `scripts/server2_result_gate.py` so `MIN_EXECUTED_TESTS` equals the actual `@Test` annotation count under `app/src/test`: baseline 204 plus exactly 10 new methods gives 214. Confirm the count before committing; no tests are removed or replaced, so the removed-test count is zero. Keep `server2-test-exclusions.json` empty. Run only `tests/test_server2_result_gate.py` through the bounded wrapper: `PYTEST_DISABLE_PLUGIN_AUTOLOAD=1 python3 /home/jeannius/programming/misc/homelab-scripts-shared/scripts/hygieia/run_pytest_with_bounded_temp.py -W ignore -p no:cacheprovider tests/test_server2_result_gate.py`.

## Overlord-Run Verification

The Overlord runs the full unit suite on server2 and the emulator sync check against a local stub on the committed Implementation head. These are Overlord-run verification, not implementer tasks or prerequisites; every implementer checkbox above can be completed without either run.

## Scope Guard

Do not edit, move, stage, or add a delta for `openspec/specs/bulk-reading-list-sync/spec.md` or its archived change. The chapter-title-derived `currentChapter` input issue remains outside this change. Neither item is a prerequisite for these tasks.
