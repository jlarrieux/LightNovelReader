# Proposal: Open replay copies in an isolated reader session

## Why

Slice A added replay-copy rows and library actions, but selecting a copy still
only explains that it cannot be opened. The existing reader route carries a
chapter URL without a library-row identity. After a successful load,
`ReaderFragment` saves through `ReadingPositionRepository`, which writes the
app-wide position files, resolves the database row by parsed title, starts a
cloud backup, and sends a position-sync request. Recreated-reader recovery and
notes restoration also use the shared position or title-based paths. Sending a
replay copy through those paths can move or overwrite the canonical novel's
state.

This slice makes replay copies readable from their own saved chapter while
keeping all position changes inside the copy row. The first opening of a copy
also needs a remembered start chapter so that Start over returns to the user's
chosen place without crawling chapter links or changing the canonical row.

## Proposed change

- Open a replay copy through the existing MainActivity reader navigation while
  passing its database row ID in a new Bundle argument. The reader treats that
  ID as a copy-session identity and loads an existing copy position by ID.
- When the user opens an uninitialized copy from the library, ask for a
  starting chapter. Offer the canonical novel's saved current chapter when it
  is available from the canonical row, and allow the user to paste a chapter
  link. Validate the selected link with the existing chapter-link rules and
  remember it in a new nullable copy-row column. Do not crawl previous links
  to resolve chapter 1.
- Add the remembered start column in database version 6 while preserving all
  version 5 columns, the replay-parent foreign key and unique index, and every
  existing row and value. Existing canonical rows are not rewritten.
- Start over resets only the copy's saved position to its remembered start
  chapter and clears its replay previous/next links. It performs no fetch or
  position-sync request. The canonical row remains unchanged.
- Keep the existing URL field as the jump-to-any-chapter surface. After a
  chapter loads or the user navigates to a previous or next chapter, persist
  the URL, chapter label, last-read timestamp, and replay links to the copy by
  row ID.
- In a copy session, bypass `ReadingPositionRepository.saveReadingPosition`
  and `ReadingPositionSyncClient`. Never write the canonical row or access
  canonical notes, `currentLinkFileName`, `previousLinkFileName`,
  `nextLinkFileName`, or `novelMapFileName`. The library may read the canonical
  row only to offer its saved chapter as the new copy's start default; copy
  activity never uses that row as the copy's current position or updates it.
  Copy activity also does not start cloud or Drive backup.
- On entry to a copy session, invalidate any fragment-pending candidate,
  cancel in-flight service prefetch, and clear any candidate already accepted
  by `TtsPlaybackService` before treating the copy reader as active. This clear
  applies even when the stored candidate's source URL equals the copy's start
  chapter; source-URL equality alone must not let a canonical candidate
  auto-advance or save through the canonical position path. If service binding
  is needed to clear it, complete that invalidation before activating the copy
  session. While in copy mode, do not offer a prefetched next-chapter candidate
  or deliver a pending candidate. Auto-advance remains unavailable until the
  service-identity slice. Manual playback of the loaded chapter continues to
  use the existing shared audio cache identity.
- Keep copy notes empty in this slice and prevent notes restoration or save
  actions from addressing the canonical novel. Persistent copy-note behavior
  remains out of scope.

## Scope

The change covers first-open start selection, copy-aware reader navigation and
restoration, copy-row position persistence, the version 6 schema addition,
copy-session candidate invalidation and isolation from
canonical/global/sync/backup paths, and the corresponding replay-copy
capability specification update. The current main spec's Chapter 1 empty-URL
behavior must be revised to describe the first-open prompt and remembered
start chapter. The archived slice A artifacts remain historical and are not
edited.

Implementation will use small production decision seams that JVM tests can
exercise directly. `ReaderFragmentIntegrationOrderTest` already inspects
`ReaderFragment.java` and `fragment_reader.xml`; because this slice changes
`ReaderFragment.java`, its existing source-sensitive test methods must be
reviewed and updated if the relevant source patterns move. The final declared
JVM `@Test` count must be recounted, reflected in the README, and matched by
`MIN_EXECUTED_TESTS` in `scripts/server2_result_gate.py` (currently 315 tests).

## Boundaries

- Do not add playback-service identity or copy auto-advance; that belongs to
  slice C.
- Do not change export, backup or restore formats and behavior; those belong
  to slice D. Copy activity in this slice still must not trigger a cloud or
  Drive backup.
- Do not add a general chapter-picker screen. The first-open start prompt and
  the existing URL field are the only chapter-selection surfaces.
- Do not change server position synchronization for canonical novels.
- Do not edit the frozen bulk-reading-list-sync paths or add a delta spec for
  that capability.
- Real-device behavior remains unverified. Run no Gradle task, JVM test,
  emulator, or adb command on this laptop; nothing is compiled here. The
  Overlord runs the full JVM suite on server2 against the implementation
  commit. Record the real-device limitation in the README.

## Source findings

`MainActivityWithBottomNav.navigateToReaderWithUrl` currently sends only the
URL. `ReaderFragment.loadSavedData` reads the shared current, next, and previous
position files; `reconcileSavedPositionIfNewer` compares restored reader state
with the shared current URL and resolves that URL through the ordinary novel
lookup. A successful content load calls `saveReadingPosition` and restores
notes through title/URL lookup. `ReadingPositionRepository` writes the global
position files and novel map, upserts by parsed title, starts cloud backup,
and sends a sync request. The reader also offers prefetched candidates and
delivers pending candidates to the service. An accepted service candidate can
outlive the fragment's pending-candidate state, so copy-session entry must
clear both the accepted candidate and in-flight service prefetch, even when
the candidate source URL matches the copy chapter. This prevents a previously
accepted canonical candidate from auto-advancing and saving through the shared
position path; copy mode also skips new candidate offers and deliveries until
the service-identity slice. Manual playback does not require a copy-specific
cache key.

## Verification boundary

Use JVM unit tests against the production copy-session and database seams,
including reader restoration isolation, valid start selection, remembered
start reset, copy-row position fields, and the absence of canonical/global
position writes and candidate delivery. Verify that copy-session entry clears
an already accepted service candidate and cancels in-flight service prefetch,
including when the candidate source URL matches the copy chapter. Check every
referenced Android resource and Java signature statically. Run no Gradle, test,
emulator, or adb command on this laptop. Nothing is compiled here, real-device
behavior is unverified, and the Overlord runs the full suite on server2 against
the exact implementation head.
