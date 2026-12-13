# Design: Replay copy reader identity

## Decisions

### Carry copy identity through the existing reader navigation

Keep the canonical navigation API and behavior intact. Add a replay-copy route
on `MainActivityWithBottomNav` that creates the same `ReaderFragment` and uses
the same back-stack transaction, but passes the replay row ID in a dedicated
`replay_copy_id` Bundle argument. `NovelListFragment.onNovelClick` branches on
`Novel.isReplayCopy()`: a replay row sends its ID, while a canonical row keeps
calling `navigateToReaderWithUrl` with its URL. The replay route does not use
the copy URL as identity.

Resolve that argument to a replay row by ID before opening content. A lookup
that does not return a row with a replay parent fails closed in the reader and
does not fall back to a title or URL lookup. The resolved row ID remains the
copy session identity across page loads, previous/next navigation, and view
recreation. The parser's title and host are display/playback inputs only; they
never select the row to update.

Use a small, Android-free `ReaderSession` value for the copy-specific
decisions: selecting the initial URL, choosing the row used for restoration,
allowing the shared position repository, restoring notes, and allowing
candidate handoff. The value carries the copy row ID and exposes the same
decisions used by `ReaderFragment`; JVM tests exercise those production
decisions rather than maintaining parallel test-only rules.

### Ask once for the starting chapter and remember the choice

The first-open prompt is an `AlertDialog` with an editable URL field in
`NovelListFragment`, where the copy is tapped.
For a replay row with no remembered start, the fragment
shows an editable chapter-link field, even if a stale current URL is present.
When the canonical parent row is
available and has a valid saved `url`, that URL is prefilled as the suggested
starting chapter. The user can keep it or paste a different chapter link. If
the parent is missing or has no usable URL, the field is empty and prompts for
a link. Extract the reader's existing URL syntax check into one pure
`ChapterUrlValidator` used by both fields; invalid input leaves the dialog
open with an error. Cancel leaves the user in the Library. The selected valid
URL is saved as the copy's remembered start and current URL before navigation
begins, through a row-ID write that only succeeds while the replay row's start
remains null. That first-start write clears any stale chapter label and replay
links. If a competing action has already initialized it, re-read the row and
use its saved position. The prompt and start-column write make no network or
backup call. The library then opens `ReaderFragment` with the copy row ID. No
previous-link crawl or chapter-one resolution is performed.

In the reader, an unset or blank `replay_start_chapter_url` always fails
closed, even if a stale current `url` is present: only the Library owns
first-open selection. With a remembered start, load the copy row's non-empty
current `url` when available; otherwise load the remembered start. The latter
also retries a valid first choice whose initial fetch failed. A missing,
deleted, non-copy, or still-uninitialized row stays unopened and returns the
user to the Library with a bounded message; it never falls back to canonical
state.

The existing URL field remains the jump-to-any-chapter surface after opening.
Entering a valid link loads it through the ordinary reader parser, and the
resulting previous/next links navigate within this copy. No chapter-picker
screen is added.

### Store the remembered start in database version 6

Add nullable `replay_start_chapter_url TEXT` to the `novels` table and map it
to a nullable replay-start property on `Novel`. Fresh database creation
includes the column. The version 5 to 6 upgrade adds it with one `ALTER TABLE`
after the existing `< 5` migration branch. It does not rebuild or update any
row. All version 5 columns, values, the replay-parent foreign key, and the
unique parent index remain intact; existing canonical rows and all their
values are untouched. Existing replay rows receive a null remembered start
and therefore use the first-open prompt if their current URL is empty.

Keep foreign-key enabling in `onConfigure` and retain the existing upgrade
order for versions below 5. Add replay-specific database operations that
require both the supplied row ID and a non-null replay parent:

- Read a replay row by its ID.
- Save current URL, chapter label, last-read time, previous link, and next link
  by the copy ID.
- Record the first valid remembered start without replacing an existing
  remembered start, and make that selected URL the copy's initial current URL
  while clearing any stale label and replay links.
- Reset a started copy to its remembered URL, clear its replay previous/next
  links, and update only that copy row.

The reset is a local database update and performs no fetch, position sync, or
cloud/Drive backup. It retains `replay_start_chapter_url`; the copy's current
URL becomes that remembered URL and its current chapter label is cleared until
the next successful load. A copy that has not yet selected a start has no
reset target; Start over leaves it unmodified and tells the user to open the
copy to choose its start. Neither case reads or updates the canonical row.

For new copies, the empty current URL and null remembered start mean no
starting chapter has been selected. The library displays a start-selection
label for that state instead of presenting Slice A's Chapter 1 label as a
resolved position. After a start is chosen but before the first successful
load, and after Start over clears the chapter label, the library displays a
starting-chapter label. These are presentation states derived from the copy's
position and remembered start; the version 6 migration does not rewrite old
row values.

### Save every loaded position to the copy row by ID

On each accepted chapter load with chapter content in a copy session, write the
current chapter URL, chapter label, timestamp, and parsed previous/next links
through the replay-specific row-ID operation. A response without chapter
content, an invalid URL, or a failed request does not replace the copy's
current position or replay links. Previous and next buttons already reload
through `loadNovelContent`, so they use the same copy writer. A pasted URL
uses the same path. The initial choice remains in the remembered-start column
so the next open can retry it.

Use one shared pure chapter-label extraction helper for both the existing
canonical position writer and the replay-row writer, preserving the current
chapter-label interpretation without calling
`ReadingPositionRepository.saveReadingPosition` for a copy. When extraction
cannot supply a label, retain the copy row's previous label. Persist the
current URL, timestamp, and parsed previous/next links regardless of whether a
chapter label could be extracted, but only after a response with chapter
content has been accepted.

## Copy-session behavior in `ReaderFragment`

The Bundle copy ID is resolved before `loadSavedData`. From then on every
reader path checks the session identity and uses the replay row by ID. The
canonical branch retains its current behavior. The library has already
persisted a valid first start URL before navigation; the reader does not own
the start dialog.

| Reader path | Canonical session | Copy session |
| --- | --- | --- |
| `loadSavedData` | Reads `currentLinkFileName`, `nextLinkFileName`, and `previousLinkFileName` | Reads current URL and replay links from the copy row. If current URL is empty, it uses the remembered start URL. It does not read any of the three shared position files. |
| `onViewStateRestored` / `bindRestoredNovelById` / `reconcileSavedPositionIfNewer` | Restores the saved row ID, reads `currentLinkFileName`, resolves it with `getNovelByUrl`, and applies `ReaderPositionRestorePolicy` | Treats the copy ID argument as authoritative, ignores a generic saved novel ID as an identity source, reloads that replay row by ID, and compares its URL and timestamp to the saved reader state using the copy ID. It never reads the global current URL or resolves another row by URL. |
| Successful content load | Calls `ReadingPositionRepository.saveReadingPosition` | Calls the replay-row position writer by ID. It does not call the shared repository. |
| `loadNotesForCurrentNovel` | Uses title lookup, then URL lookup as the migration fallback | Does not perform title or URL lookup. The Notes button reveals a blank, disabled field; Save is hidden. |
| `savePersonalNotes` | Updates notes through the canonical title-based operation | Is disabled and returns without a database write. No canonical notes are read or written. |
| `onSaveInstanceState` | Keeps URL, links, row identity, timestamp, and cached chapter text in instance state as today | Keeps the same copy-specific URL, links, row ID, timestamp, and chapter text in instance state. The rendered-text cache key is scoped by copy row ID, so a copy does not overwrite or restore the canonical session's shared text cache. |
| Prefetch callback and pending-candidate delivery | Can offer and deliver the current reader's candidate | Does not offer, accept, or deliver a next-chapter candidate. |

`ReaderPositionRestorePolicy` remains the shared freshness rule. The copy
branch supplies the copy row's ID and current saved timestamp to it, so a
recreated copy reader can reconcile against a newer copy-row write without
comparing against the canonical row or app-wide files.

The only canonical-row read associated with first-open selection is the
library's optional lookup of the copy's canonical parent to prefill its saved
chapter URL. After the reader opens, copy position restoration, notes display,
and position writes use only the copy row ID or avoid the database path
entirely.

The copy branch never calls `ReadingPositionRepository.saveReadingPosition`.
That repository is the reader's route to the shared
`currentLinkFileName`, `previousLinkFileName`, `nextLinkFileName`, and
`novelMapFileName` files; the title-based canonical row upsert; cloud/Drive
backup; and `ReadingPositionSyncClient`. Bypassing the repository means copy
activity does not access those position files, update the canonical row, send
a position-sync request, or trigger a position backup. The reader itself has
no other position-file read/write. Its rendered-text cache is not a position
store; canonical sessions retain `readerContentCache`, while copy sessions
use a copy-ID-scoped key.

## Playback candidate invalidation and interim behavior

Copy loading is gated on clearing playback-service state. The copy identity is
known immediately so all copy branches fail closed, but the copy reader does
not load a chapter until the clear is complete. The first-open prompt has
already been handled by the library before the reader route is created.

- If the service is already bound, invalidate the fragment's
  `ReaderChapterHandoff`, cancel its `ChapterPrefetcher`, and call
  `TtsPlaybackService.clearNextChapterCandidate()` before activating copy
  loading.
- If the service is not bound yet, set the existing clear-on-bind flag and
  request the binding. `onServiceConnected` clears the service candidate
  before playback UI restoration and before pending-candidate delivery; only
  then does it activate the copy load. If binding cannot
  be established, keep the copy inactive and report the reader error rather
  than opening it without the barrier.

The service clear is unconditional; matching the candidate source URL to the
copy's start URL does not preserve the candidate. In the current service,
`clearNextChapterCandidate` cancels the service prefetch generation and
prefetcher, drops the accepted next candidate, and clears the pending
auto-advance position candidate. Fragment-owned handoff invalidation prevents
a late callback from being delivered, and the service generation check
rejects a late service-prefetch callback. The copy reader also skips its own
prefetch request, candidate callback acceptance, and pending delivery for the
rest of the session. Thus no candidate is available to auto-advance in slice B.

Manual Play for the loaded chapter remains available and uses the existing
shared cache key based on chapter URL, text, and voice. No replay-specific
audio key is introduced. This interim slice adds no copy identity to
`TtsPlaybackService` and no auto-advance behavior for copies.

The service source has one reading-position write call, in
`onReadingPositionAdvanced`. That callback is reached from the player state
listener only after an auto-advanced `NextChapterCandidate` has been accepted
and playback of that candidate starts. `pendingReadingPositionCandidate` is
set only in `advanceToCandidate`; normal manual playback does not set it. The
service also resolves a novel row by chapter URL for the notification title
when it starts prefetching after an auto-advance. Since copy sessions have no
accepted candidate and cannot auto-advance in this slice, neither that lookup
nor the service position write runs during manual copy playback. Clearing
service candidate state before copy activation and never offering a candidate
during the copy session provides that boundary.

## Spec and implementation verification

The Spec phase updates only the main `replay-copy-library` capability spec.
It replaces the version 5 and Chapter 1/empty-marker position statements with
the version 6 remembered-start behavior; replaces the interim cannot-open
requirement with copy-ID navigation and copy-row position behavior; and adds
the no-global-position-write, no-sync/backup, no-candidate-auto-advance,
first-open selection, Start over, and empty-notes requirements. The archived
Slice A artifacts stay historical and unchanged. No bulk-reading-list-sync
spec or frozen path is part of the change.

JVM coverage will exercise the production session decision policy, database
version 6 schema and migration, replay-row position writes by ID, first-open
URL selection and validation in the library route, remembered-start reset
without a fetch, and same-ID copy restoration. Reader-path regression coverage
will prove the copy branch avoids the shared position repository and notes
lookup, and that fragment and service candidate invalidation blocks both
equal-URL and different-URL accepted candidates plus in-flight prefetch.
Manual playback coverage will preserve the existing shared cache behavior and
ensure it does not invoke the position writer. Tests use production seams
rather than copied test logic. The current declared test floor is 315; the
Implementation change must recount all declarations and set the exact new
total in both `README.md` and `scripts/server2_result_gate.py`.

`ReaderFragmentIntegrationOrderTest` reads `ReaderFragment.java` and
`fragment_reader.xml`. I checked every test method in that source-text test:

- `saveReadingPosition_calledAfterPrefetch_andBeforeNotesRestoration`
- `playNotReadyResultUsesCacheFirstLookupAndSkipsSpinnerAndFallback`
- `cachedPlayWaitsForPlaybackServiceBinding`
- `cachedPlayWaitsForRevalidationBeforeStartingPlayback`
- `checkingIndicatorKeepsChapterAndNavigationUsable`
- `staleCompletionCannotStartPlaybackOrHideNewerIndicator`
- `cancellingPendingCachedPlayHidesItsOwnedIndicator`
- `restoredPositionLoadsOnceAndFallsBackWithoutRetry`
- `readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges`

Update source-sensitive assertions if implementation moves the relevant
patterns, while preserving their intent and canonical-path coverage. Recount
the complete `@Test` inventory in Implementation, set
`MIN_EXECUTED_TESTS` to that exact count in `scripts/server2_result_gate.py`,
and update the README count in the same change.

No Gradle task, unit test, emulator, or adb command is run on this laptop.
Nothing is compiled here. The Overlord runs the full JVM suite on server2
against the exact implementation commit. Real-device behavior is unverified
and will be stated that way in the README.
