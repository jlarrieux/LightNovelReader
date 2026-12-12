# Proposal: Add replay copies to the library

## Why

Readers need a canonical novel entry that keeps its existing position and a
separate copy they can restart for listening. The current library stores one
row per unique title. Position saves resolve a row from the parsed title, also
write app-wide position files, and sync using a novel URL derived from the
chapter URL. A second library row sharing that URL could therefore update the
canonical position or collide with its server position. Replay copies need an
explicit relationship to their canonical row and must be excluded from the
server bootstrap.

## Proposed change

Add at most one replay-copy row for each canonical novel. Show it in the
library as `<title> (replay)`. A new copy and its “Start over” action begin at
chapter 1; the copy has row-specific position data and a relationship to its
canonical row by database ID. Deleting a copy removes only that copy and
leaves the canonical row, its notes and position, and all global position
files untouched.

The library must not send a replay copy into the existing reader flow before
slice B adds reader identity. That flow saves positions through shared
title-based and app-wide paths. Design will specify the exact library tap
behavior during this interim; it must not navigate in a way that can save the
copy's position as the canonical novel's position.

The version 5 database upgrade must preserve existing version 4 rows and their
fields. Upgrades from older versions must retain the existing version 4
duplicate-title migration behavior. The copy's stored identity and display
label must keep the parsed canonical title lookup from selecting the copy row;
Design will settle the schema, writer identity boundary for slice B, and label
collision handling while preserving the existing unique-title constraint.

## Scope

- Add the replay-copy relationship and row-level position representation.
- Add library affordances to create one replay copy, start it over, and delete
  only that copy.
- Exclude replay-copy rows from `ReadingListBootstrapSync`. Prove the exclusion
  with a JVM test that exercises the production decision path and dispatch
  boundary.
- Keep replay-copy activity out of the app-wide `currentLinkFileName`,
  `previousLinkFileName`, `nextLinkFileName`, and `novelMapFileName` files and
  out of position-sync requests.
- Add a replay-copy capability spec for the library and bootstrap boundary;
  do not edit the frozen untracked bulk-reading-list-sync spec paths.
- Keep cached audio shared without changing its cache key.

## Boundaries

This slice does not add reader or playback-service copy identity, change
`ReaderFragment` position saving or `TtsPlaybackService`, or implement export,
backup, and restore handling. Those belong to the later slices. Until slice B,
the library's copy action must make the opening limitation clear and must not
route a copy tap through the canonical reader save path. Real-device behavior
will remain unverified.

## Source findings

`NovelDatabaseHelper` is at database version 4. Its `title` column is unique;
insert/update, lookup, status/notes updates, and deletion use title. The
version 4 upgrade rebuilds the table and keeps the most recently read row for
each duplicate title, using the lowest row ID to break timestamp ties.
`ReadingPositionRepository` looks up the parsed `titleAndHost`, writes the
current, previous, and next link files plus the novel map, and sends a
position-sync request. `ReaderFragment` calls it after a successful content
load, and `TtsPlaybackService` calls it when playback advances. Both remain
unchanged in this slice. `ReadingListBootstrapSync` selects reading rows and
derives each server key from its chapter URL, so replay rows must be excluded
before dispatch.

The library list is built by `NovelAdapter` and `NovelListFragment`; tapping a
row opens its URL through `navigateToReaderWithUrl`, while the long-press menu
updates status or deletes by title. `BackupHelper` exports all rows returned
by `getAllNovels()` and imports them by title. Cloud backup copies the SQLite
database. These export and backup paths are intentionally not changed in this
slice. The only JVM test checked that reads Java source text is
`ReaderFragmentIntegrationOrderTest`, which reads `ReaderFragment.java`.

## Verification boundary

Use JVM tests against production seams, including the bootstrap exclusion.
Keep `scripts/server2_result_gate.py`'s minimum executed-test count equal to
the declared `@Test` count and keep the README count in sync. Do not run
Gradle, tests, an emulator, or adb on this laptop; nothing will be compiled
here. The Overlord will run the full suite on server2 against the exact
implementation commit. Real-device behavior is unverified.
