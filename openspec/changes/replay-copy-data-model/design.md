# Design: Replay copy data model and library

## Decisions

A replay copy is a second `novels` row linked to its canonical row by the canonical row's database ID. The copy stores the required library label in `title` as the canonical title plus ` (replay)`. The existing `novels.title` unique constraint remains in force. The row ID identifies the copy; `replay_of_novel_id` identifies its canonical parent.

Version 5 adds nullable `replay_of_novel_id`, `replay_previous_chapter_url`, and `replay_next_chapter_url` columns. A unique index on `replay_of_novel_id` enforces at most one copy per canonical row; SQLite permits multiple NULL values for canonical rows. The parent reference is a foreign key with `ON DELETE CASCADE`, enabled by the helper's foreign-key configuration. Creation also checks that the parent exists and is canonical, then inserts transactionally. If a copy already exists, the library reports that copy instead of creating another.

The copy's position is stored only on its row: `url` is its current chapter URL, `current_chapter` is its displayed chapter label, the two replay URL columns retain its previous and next chapter links, and `last_read_date` remains copy-specific. Creation sets the copy's notes to empty and its label to `Chapter 1`; reset restores that label, clears the replay previous/next links, and leaves the legacy `url` field empty. An empty copy URL is an explicit start-at-first-chapter marker; it is never a fallback to the canonical row's saved URL. The current canonical row stores only its latest chapter URL, so it does not currently provide a first-chapter URL. Slice B must resolve the first chapter before loading a copy. In B, direct chapter selection and next/previous navigation update these row fields by copy row ID.

Copy position code never reads or writes the app-wide `currentLinkFileName`, `previousLinkFileName`, `nextLinkFileName`, or `novelMapFileName` files. It also never changes the canonical row or its notes. The chapter URL remains the audio cache identity input; copies therefore share cached audio for the same URL, text, and voice, with no cache changes.

## Title lookup and collisions

The existing title-based position writer receives the parsed `titleAndHost`, calls `getNovelByTitle`, and then upserts by title. Replay rows will not participate in this path: `getNovelByTitle`, `getNovelByUrl`, and the title-based insert/update, status, notes, and delete methods are restricted to rows with `replay_of_novel_id IS NULL`. Replay-specific reads and writes use copy row IDs. Thus a parsed title can neither select nor update a replay row, even if a source novel's parsed title happens to equal a replay label. A canonical insert that conflicts with a replay title fails as a title conflict; it does not modify the copy.

The generated label can collide with an existing canonical title, for example when a novel is already named `Example (replay)`. Because `title` remains unique, copy creation checks the exact generated label before writing and refuses without changing either row when it is occupied. The library explains that the label is already in use. No automatic suffix or title rewrite is applied, so every successfully created copy keeps the required label.

A replay row has status `READING` and appears in the Reading and All library lists regardless of the canonical row's status. Its long-press actions are limited to Start over and Delete replay copy; it does not use the title-based status, notes, or delete actions. Start over clears only that row's replay position and restores its Chapter 1 marker. Deletion addresses the copy row ID and removes only that row; it leaves the canonical row, notes, saved position, and all app-wide position files untouched. Deleting the canonical row cascades to its dependent copy, and the canonical deletion confirmation names that consequence.

## Library behavior before reader support

A canonical row's long-press menu offers Create replay copy while no copy exists. The copy appears as `<title> (replay)`. Tapping a copy shows a short message that replay copies cannot be opened until reader support is added, and leaves the user on the Library screen. It does not call `navigateToReaderWithUrl`, load `ReaderFragment`, or start TTS. This is deliberate: the existing library route opens `ReaderFragment`, whose successful load calls `ReadingPositionRepository`; that repository writes the app-wide position files before resolving a row by parsed title. Opening a copy through that path would violate the copy isolation requirement. This slice therefore exposes create, reset, and delete, while opening and jumping to chapters become available in B.

The existing ReaderFragment URL field and next/previous chapter links are the planned chapter-selection surface in B; no new chapter-picker screen is introduced here. B must pass copy identity through that flow and persist by copy ID. It must not call `ReadingPositionRepository` or `ReadingPositionSyncClient` for a copy. TtsPlaybackService remains unchanged in this slice and receives its own identity work in C.

## Bootstrap sync boundary

`ReadingListBootstrapSync` continues to inspect reading rows, but skips `novel.isReplayCopy()` before resolving a chapter URL, deriving a server key, coalescing rows, consulting the seeded set, or dispatching a request. This early production check is required even when a copy has a valid replay chapter URL: its URL maps to the same server key as the canonical novel. A copy never contributes a position to server bootstrap. Slice B's copy position writer is local-only and does not call the sync client.

The JVM regression test will use the existing `ReadingListBootstrapSync` injection seam with a canonical row and a replay row whose chapter URLs produce the same base URL. It will call the real `run()` path with the recording sync client and assert that only the canonical row is dispatched. The test exercises the production exclusion before dispatch, not a duplicate test-only filter.

## Database upgrade

Set the database version to 5. Fresh database creation includes the three new columns and the unique parent index. In `onUpgrade`, retain the existing `< 2`, `< 3`, and `< 4` branches and their order. Run the new `< 5` branch afterward: add the nullable replay columns and parent foreign key, then create the unique index. A v4 database receives only nullable replay metadata; every existing row, ID, title, URL, chapter, timestamp, status, and note remains unchanged. For databases older than v4, the existing v3-to-v4 duplicate-title migration still runs exactly as it does now before the v5 additions; its most-recent-row and ROWID tie-break behavior is not replaced or weakened.

## Scope and verification

No changes are made to ReaderFragment's position saving, TtsPlaybackService, export/import, or Google Drive backup code. `BackupHelper` currently exports every row returned by `getAllNovels()` but does not serialize replay relationship or replay-link fields; until D, a JSON round trip may restore a copy as an ordinary novel. Cloud backup copies the SQLite database file, so it includes v5 rows and columns without a separate export format. These paths were read to identify their current effects and remain follow-up scope.

The local `openspec/specs` tree has no library capability spec; Spec phase will add one. The existing reading-position-sync and reader-ux specs were checked. The untracked bulk-reading-list-sync spec and its related frozen paths are not part of this change.

The only JVM test found that reads production source text is `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java`; it reads `ReaderFragment.java` and `fragment_reader.xml`. The implementation will not change either file. Verification is limited to JVM tests on server2 under the repository route. No Gradle task, test, emulator, or adb command is run on this laptop; nothing is compiled here. Real-device behavior remains unverified.
