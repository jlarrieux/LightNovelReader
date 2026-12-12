# Tasks: Recreated reader opens at the saved chapter

## Deliverables

- `openspec/changes/reader-opens-on-saved-chapter/design.md` define the saved-position precedence, fallback, identity, and one-attempt restoration flow.
- `openspec/changes/reader-opens-on-saved-chapter/specs/exoplayer-playback/spec.md` amend only the existing handoff and reader-position boundary for recreated readers.
- `openspec/changes/reader-opens-on-saved-chapter/specs/fragment-lifecycle-safety/spec.md` record the narrow saved-position restoration exception to offline restoration.
- `openspec/changes/reader-opens-on-saved-chapter/tasks.md` track the implementation and exact owned paths.
- `README.md` (checklist: readme) describe recreated-reader behavior, the unchanged visible-reader boundary, the unverified device behavior, and the updated test inventory.
- `app/src/main/java/com/jeannius/lightnovelreader/database/NovelDatabaseHelper.java` resolve a saved Novel.id to its current local row without changing the schema.
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` reconcile saved position only during recreation and preserve the restored chapter as fallback.
- `app/src/main/java/com/jeannius/lightnovelreader/sync/ReaderPositionRestorePolicy.java` provide the Android-independent production decision seam.
- `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java` cover restoration orchestration and retain source-sensitive regression checks.
- `app/src/test/java/com/jeannius/lightnovelreader/sync/ReaderPositionRestorePolicyTest.java` cover the production policy with JVM unit tests.
- `scripts/server2_result_gate.py` raise the minimum executed-test count to the final declared inventory.

## Implementation

- [x] Add a read-only `NovelDatabaseHelper` lookup by ID that returns the matching row or `null`; make no database schema, migration, or persistence-format changes.
- [x] Add `ReaderPositionRestorePolicy` as the production decision seam. Reconciliation qualifies only during saved-instance restoration when the restored URL and latest saved-position URL differ, both resolved novel IDs are positive and equal, and the latest position row's `lastReadDate` is strictly later than the timestamp captured with the displayed chapter. Missing URL, database row, ID, or timestamp, equal URL, a different novel, or an equal/older timestamp declines reconciliation. A fresh launch with an explicit URL does not reconcile.
- [x] Update `ReaderFragment` to retain the latest local position separately from the URL restored from the Bundle, capture the displayed chapter's positive novel ID and timestamp with saved instance state, and restore the saved URL, links, cached text, and ID-based notes binding before considering one reconciliation load. Use the existing content-load path for a qualifying URL. Keep the restored snapshot on failure, empty content, or offline completion, with no retry or extra position save. Leave an already-visible reader on its loaded chapter and preserve fresh explicit-URL navigation.
- [x] Add exactly seven JVM `@Test` cases in `ReaderPositionRestorePolicyTest` against the production seam: newer same-novel position qualifies; equal URL declines; equal or older timestamp declines; different IDs decline; absent position or position row declines; missing saved-state identity or timestamp declines; and a fresh launch with an explicit URL declines reconciliation. Use static imports for every assertion and mock helper.
- [x] Add exactly one source-backed restoration orchestration test to `ReaderFragmentIntegrationOrderTest` covering one qualifying load, the existing successful-load position save occurring once, and failed/offline fallback to the cached saved chapter without a second attempt. Keep all seven existing source-sensitive tests intact, changing an assertion only if the restored call flow requires it:
  - `saveReadingPosition_calledAfterPrefetch_andBeforeNotesRestoration`
  - `playNotReadyResultUsesCacheFirstLookupAndSkipsSpinnerAndFallback`
  - `cachedPlayWaitsForPlaybackServiceBinding`
  - `cachedPlayWaitsForRevalidationBeforeStartingPlayback`
  - `checkingIndicatorKeepsChapterAndNavigationUsable`
  - `staleCompletionCannotStartPlaybackOrHideNewerIndicator`
  - `cancellingPendingCachedPlayHidesItsOwnedIndicator`
- [x] Raise `MIN_EXECUTED_TESTS` from 292 to 300 and update the README inventory from 292 tests in 24 files to 300 tests in 25 files. Keep the server2 exclusions unchanged.
- [x] Update the README with the recreated-reader behavior, clarify that a visible reader does not turn pages as playback advances, and state plainly that real-device behavior remains unverified.

## Verification limits

Verification coverage is JVM unit tests against the production policy and source-backed reader orchestration. Do not run Gradle, tests, a build, emulator, adb, APK production, device installation, or deployment on this laptop. Nothing will be compiled in the implementer handoff; the Overlord runs the full suite on server2 against the exact implementation commit. Real-device behavior remains unverified.

## Corrections to approved artifacts

### Correction: lifecycle-safety requirement is in scope

- **Sealed artifact:** Proposal/proposal.md
- **Incorrect statement:** “Update only the reader-position behavior in the existing `Handoff lifetime and reader-position boundary` requirement.”
- **Corrected statement:** “Update the reader-position behavior in `Handoff lifetime and reader-position boundary` and add its narrow, explicit restoration exception to `ReaderFragment state persistence across lifecycle transitions` in `fragment-lifecycle-safety`.”

The approved Design records the Overlord-authorized exception because the existing lifecycle-safety requirement prohibits restoration network requests. The paired deltas keep the same-novel, strictly-newer saved-position exception consistent at both requirement boundaries and do not authorize another storage format or per-chapter content retention.
