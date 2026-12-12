# Design: Recreated reader opens at the saved chapter

## Context

Auto-play advances the persisted reading position while the visible reader stays
on the chapter it loaded. On recreation, `ReaderFragment` restores that older
chapter URL and the one cached text blob. Opening the persisted chapter is
therefore necessary to make the displayed URL and text agree, but the existing
fragment lifecycle contract requires restoration to work offline without a
network request.

The Overlord ruling authorizes one narrow exception: a recreated reader may
open a newer saved position for the same novel once, through the ordinary open
path. A failed or offline open falls back to the restored chapter. No retry is
allowed, and the ordinary load's position save is the only position write for
that sequence.

## Decision

Keep the existing restored chapter as the fallback and make the decision before
starting any load. A small Android-independent production policy class will
decide whether the saved position qualifies; it will not fetch content, read
files, touch the database, or perform persistence.

### Identity and recency

- When saving instance state, capture the displayed novel's existing positive
  `Novel.id` and its `lastReadDate` alongside the rendered chapter URL. Capture
  the timestamp associated with the displayed chapter, not a later database
  value read during recreation. This is transient restoration metadata only:
  it adds no file, table, database column, per-chapter text, or durable storage
  format. If the displayed novel identity or timestamp is unavailable, the
  saved state cannot qualify for the exception.
- The existing `currentLinkFileName` value supplies the latest saved-position
  URL. Resolve that URL through the existing `NovelDatabaseHelper` URL lookup
  to get the latest saved-position novel row's `Novel.id` and `lastReadDate`.
  The same-novel check compares this row ID with the positive `Novel.id`
  captured in saved instance state. Do not look up the older rendered chapter
  URL: `insertOrUpdateNovel()` updates the existing row's URL as reading
  position advances, so that older URL may no longer resolve. Do not infer
  identity from host, title text, or chapter-number patterns. If the saved
  state ID is missing, the latest-position URL has no database row, or that
  row has no positive ID, retain the restored chapter.
- The saved position is newer only when its row's `lastReadDate` is strictly
  greater than the timestamp captured for the rendered saved-state chapter.
  Read time, not chapter numbering, defines recency; rereading an
  earlier-numbered chapter can therefore be newer. If the saved position URL
  equals the rendered chapter URL, there is no content to reconcile and no
  open is started, even if the saved timestamp changed.

Old saved instance states without the additional ID and timestamp remain
restorable through the current offline path. They do not qualify for the
exception because their novel identity and relative recency cannot be proved.

### Restore and open sequence

1. `loadSavedData()` retains the existing persisted position URL separately
   from the fields that `onViewStateRestored()` replaces with Bundle values.
2. `onViewStateRestored()` restores the saved URL, links, cached text, and novel
   binding exactly as it does now. A fresh launch with an explicit `url`
   argument continues to use that URL through the existing fresh-open path;
   it does not enter restore reconciliation.
3. For a recreated reader only, pass the saved-state `Novel.id` and captured
   `lastReadDate`, the latest-position row's ID and `lastReadDate`, and both
   URLs to the policy. If the latest position cannot be resolved to a row, or
   the policy declines, keep the existing restore result and make no request.
4. If the policy selects the saved position, preserve the restored UI snapshot
   and make one call through the existing `loadNovelContent()` path for that
   URL. A per-restoration guard prevents a second attempt. Do not add a retry
   loop or a second position save.
5. On successful content load, the ordinary load pipeline replaces the
   restored chapter and invokes its existing `saveReadingPosition()` once.
   That invocation remains the one local position write and its ordinary
   backup/sync behavior. Restoration itself adds no separate save call.
6. If parsing fails, the request is offline, or the returned content is empty,
   restore the saved URL, links, novel binding, and cached chapter text from the
   preserved snapshot. Do not save or sync a failed load and do not retry. The
   restored chapter remains usable offline.

A reader that remains visible is unchanged: playback does not turn its page or
replace its content. The exception is entered only from restoration of saved
instance state, never from playback callbacks or ordinary live-reader updates.

## Spec changes

The Spec phase will create deltas for both affected approved requirements:

- **MODIFIED — `exoplayer-playback`, `Handoff lifetime and reader-position
  boundary`:** preserve the live-reader boundary and add the recreated-reader
  rule. The positive `Novel.id` captured with saved instance state must match
  the positive ID resolved for the latest saved-position URL, whose
  `lastReadDate` must be strictly later than the captured displayed-chapter
  timestamp; the chapter URLs must differ. Open that saved position once
  through the normal path. If identity or recency cannot be established,
  failure occurs, or the device is offline, restore the saved chapter; no retry
  is made, and the normal successful load's single position save is the only
  write.
- **MODIFIED — `fragment-lifecycle-safety`, `ReaderFragment state persistence
  across lifecycle transitions`:** keep restoration network-free by default,
  with the exact same-novel/newer-position exception above. Same-novel identity
  is established by matching the saved-state `Novel.id` to the ID resolved for
  the latest saved-position URL, not by looking up the potentially stale
  rendered chapter URL. Ordinary restore, missing or legacy metadata, a
  missing database row, equal position, different novel, and fresh launch
  with an explicit URL remain on their current behavior. State the one-attempt,
  fallback, and no-duplicate-save conditions in the requirement and scenarios.

The `fragment-lifecycle-safety` requirement needs its own MODIFIED delta because
it currently promises restoration without any network request. The exception
must be explicit there as well as in the reader-position requirement.

## Test design and source-sensitive tests

Add seven focused tests for the production policy and one integration/source
test for the restore orchestration. The policy tests cover: a strictly newer
position with the same novel ID; identical chapter URL; older or equal
timestamp; different novel IDs; absent position or database row; saved state
without identity metadata; and a fresh launch with an explicit URL. The
orchestration test covers one normal open, successful-load persistence exactly
once, and restoration of the cached chapter after a failed/offline open without
a second attempt.

The existing source-inspection tests are all in
`app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java`:

- `saveReadingPosition_calledAfterPrefetch_andBeforeNotesRestoration`
- `playNotReadyResultUsesCacheFirstLookupAndSkipsSpinnerAndFallback`
- `cachedPlayWaitsForPlaybackServiceBinding`
- `cachedPlayWaitsForRevalidationBeforeStartingPlayback`
- `checkingIndicatorKeepsChapterAndNavigationUsable`
- `staleCompletionCannotStartPlaybackOrHideNewerIndicator`
- `cancellingPendingCachedPlayHidesItsOwnedIndicator`

No other current app test file searches for `ReaderFragment.java` by text. Keep
these tests reading the source through the class's existing source helper where
applicable, and update only assertions whose expected restoration call flow
changes.

The current inventory is 292 declared `@Test` methods in 24 Java/Kotlin test
files, with `MIN_EXECUTED_TESTS = 292`. The eight planned additions make the
implementation target exactly 300 declared tests in 25 files; update
`scripts/server2_result_gate.py` and the README inventory/count together to 300.
Keep server2 exclusions unchanged. Do not run tests or builds on this laptop;
the full suite is reserved for the Overlord's server2 route. Real-device
behavior remains unverified.

## Corrections to approved artifacts

Sealed artifact: Proposal/proposal.md.

Incorrect statement: “Update only the reader-position behavior in the existing
`Handoff lifetime and reader-position boundary` requirement.”

Corrected statement: “Update the reader-position behavior in
`Handoff lifetime and reader-position boundary` and add its narrow, explicit
restoration exception to `ReaderFragment state persistence across lifecycle
transitions` in `fragment-lifecycle-safety`.”

This correction records the Overlord-authorized exception to the existing
approved scope; it does not authorize another storage format or per-chapter
content retention.
