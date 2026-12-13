# Design: Exclude replay copies from exports and Google Drive backups

## Verified source behavior

| Area | Current behavior verified in source |
| --- | --- |
| JSON export/import | `BackupHelper.exportToJson` obtains every row through `getAllNovels()` and writes the ordinary novel fields without replay identity. `importFromJson` constructs an ordinary `Novel` from every title and calls the title-based insert-or-update path. `getAllNovels()` includes replay rows. |
| Google Drive backup | `NovelDatabaseHelper.backupToCloud` checkpoints SQLite, closes the database, then gives the live database file to `CloudBackupManager.backupDatabase`. The manager uploads the supplied file asynchronously using Drive `FileContent`. |
| Google Drive restore | The manager writes downloaded bytes to the live database path. `restoreFromCloud` checks integrity through a raw read-only SQLite connection; that does not run the helper's version migrations. |
| Database identity | The current database is version 6. Replay rows carry `replay_of_novel_id` and `replay_start_chapter_url`; the unique parent index limits copies to one per canonical row, and the parent foreign key cascades deletion. `onConfigure` enables foreign keys. Versions below 5 and 6 pass through the existing ordered migrations. |
| Reader state | Replay sessions resolve and save by replay row ID, do not call `ReadingPositionRepository`, and do not read or write the app-wide current, previous, next, or novel-map position files. The replay ID in `ReaderFragment` saved state is a transient Bundle value. The per-copy rendered-text cache is keyed separately and is not used to select or restore a replay row. |
| Settings navigation | Entering Settings replaces the current fragment after clearing the fragment back stack. A Drive restore initiated from Settings therefore has no reader fragment behind it holding a replay ID. |
| Android backup | The manifest enables Android backup and references the two rule files. Their current rule elements contain no include/exclude entries, so the database file remains eligible for Android's file-level device/cloud backup. These rules cannot filter rows within SQLite. |

No correction to the approved Proposal is needed.

## Decisions

### JSON export and import

Export will filter rows by replay identity (`Novel.isReplayCopy()`), not by the display-title suffix. JSON remains version 2 and keeps its existing fields. A canonical novel whose real title happens to end in ` (replay)` remains exportable because it has no replay parent.

Import will skip and count any input row whose title ends with the exact, case-sensitive suffix ` (replay)`. The JSON format has no replay-parent field, so an older export or edited file cannot prove whether such a row was a replay copy or an ordinary novel. Skipping is the safe choice: it avoids turning a copy into an ordinary row and prevents that ambiguous title from reaching title-based insert-or-update, which could update an existing canonical row. A canonical novel intentionally named with that suffix is also skipped and included in the count; this limitation is visible rather than silently overwriting library data.

`BackupHelper.importFromJson` will return an import result containing both imported and skipped replay-label counts. The Settings import result will display both counts, including a zero skipped count, so the user can identify skipped rows and decide how to handle their source file. Rows without that suffix keep the existing merge/import behavior.

### Filtered Google Drive snapshot

The live database remains the source of truth and is never edited to create a Drive backup. The existing checkpoint-and-close step runs first. A small `ReplayCopyDatabaseSnapshot` builder then:

1. Creates a unique sibling temporary file with the `novels-drive-backup-` prefix and `.db` suffix using the database directory as its parent.
2. Copies the closed, checkpointed database bytes to that file and flushes the completed copy.
3. Opens only the temporary file as writable SQLite, enables foreign-key enforcement on that connection, starts a transaction, deletes rows whose `replay_of_novel_id` is non-null, commits, and verifies that no replay rows remain and SQLite reports an intact database.
4. Closes and checkpoints the temporary database, then returns a snapshot handle only after all checks succeed. The handle exposes the closed, self-contained main database file; it does not send an uncheckpointed WAL or journal file to Drive.

The snapshot handle owns cleanup. `CloudBackupManager` holds it for the full asynchronous upload and closes it from a `finally` path after the upload has completed or failed. Synchronous admission or executor-submission failures also close the handle before returning. Closing deletes the temporary database and only its owned journal/WAL sidecars. The manager delivers exactly one terminal callback after cleanup; cleanup failure changes a would-be success to an error (the remote upload may already have completed). The existing Drive API still receives a SQLite file; it receives the snapshot path, never the live database path.

If file creation/copying, database opening, filtering, transaction commit, or verification fails, the builder deletes the partial temporary file and its owned sidecars, reports the error, and never calls `backupDatabase`. The upload therefore cannot begin from a partial or unfiltered snapshot. If the network upload fails, the same owned temporary files are removed after the asynchronous operation ends. Existing Drive backups are not rewritten by this code change; older backups may still contain replay rows.

The row filter and snapshot builder will be small production classes with test seams. The filter centralizes the replay-parent predicate used for the JSON rows and the SQLite snapshot selection so both backup surfaces follow the same replay identity rule.

### Google Drive restore and user message

After the downloaded database replaces the local file, `restoreFromCloud` will reopen it through `NovelDatabaseHelper.getWritableDatabase()` before integrity verification. This invokes `onConfigure` and `onUpgrade`, so a version 4 or older backup executes the existing earlier migration branches followed by the version 5 and version 6 additions. The helper then runs its integrity check. A migration or integrity failure follows the existing local-file rollback path and is reported as a restore error; the local safety copy is deleted only after migration and verification succeed.

After a successful restore, Settings will show this message:

> New Google Drive backups omit replay copies. Older backups may still include them; you can recreate missing copies from the Library menu.

This covers new filtered backups without implying that a pre-change Drive backup is already filtered.

No shared position file needs replay-specific cleanup: copy sessions persist position only in the replay row and bypass the shared position repository and its files. Entering Settings clears the prior reader fragment from the back stack before restore; the restored Drive database does not restore an Activity/Fragment Bundle. The copy ID in `ReaderFragment` state is therefore not left as durable app-wide state pointing to a row omitted from the Drive snapshot. The per-copy rendered-text cache is not a position pointer and does not select a reader row.

### Android device backup remains file-level

Android Auto Backup and device transfer remain enabled. `backup_rules.xml` and `data_extraction_rules.xml` will receive XML-comment-only documentation that the complete SQLite database file may be included and can carry replay-copy rows; their elements and behavior remain unchanged. The README and replay-copy specification will state the same distinction from filtered JSON export and Google Drive backup. No custom `BackupAgent` or row-filtering Android backup mechanism is introduced.

An Android restore of the complete database retains a valid replay copy as a copy: the file contains the parent row, replay row, `replay_of_novel_id`, version-6 remembered start, unique parent index, and foreign-key schema. On database open, the helper enables foreign keys. The reader resolves the row by replay ID, and ordinary title-based lookup filters replay rows out, so the suffix does not turn the restored row into an ordinary novel. If a canonical row is deleted through the database, the foreign-key cascade removes its dependent replay row. A database created before version 5 or 6 is upgraded through the existing helper migration path when opened.

## Verification design

Use JVM unit tests on server2 only. Add Robolectric 4.18.1 as a test-only dependency, enable Android resources for JVM tests, and add Robolectric's documented Java 17 `--add-opens` options. Run the fixture at SDK 35 so it exercises Android SQLite and `Context` paths without an emulator while staying on the repository's Java 17 toolchain. Robolectric documents native SQLite as the default and its Linux runtime support ([Robolectric release](https://github.com/robolectric/robolectric/releases/tag/robolectric-4.18)); its setup guide documents the Gradle and Java 17 configuration ([Robolectric setup](https://robolectric.org/getting-started/)).

The regression coverage will include:

- Seed the real application database with a canonical row and a linked replay row, call `BackupHelper.exportToJson`, and assert that the JSON contains the canonical row only.
- Run the actual `NovelDatabaseHelper.backupToCloud` snapshot path with a capturing upload seam, inspect the SQLite file passed as the upload source, and assert that it contains the canonical row only while the live database still contains both rows. No Drive network request is made.
- Force snapshot construction to fail and assert that the upload seam is never called and temporary files are removed.
- Restore a version-4-or-older SQLite fixture through the production restore callback path and assert that opening via the helper upgrades it to version 6 before integrity success.
- Copy a real version-6 database containing a canonical row and replay row as Android's file-level backup does; assert that the restored row remains a replay copy with the same parent and remembered start, canonical title lookup excludes it, and deleting its canonical parent cascades to it.
- Import JSON with an exact replay suffix and assert it is skipped, counted, and does not alter a canonical row with a related base title or an existing exact-title canonical row.

The current suite has 334 `@Test` declarations. The Task phase will add the exact tests and update both `MIN_EXECUTED_TESTS` in `scripts/server2_result_gate.py` and the README inventory count to the resulting declaration count. No Gradle command, unit/instrumented test, emulator, or adb command runs on this laptop. Real-device restore behavior remains unverified.

## Scope

No database schema/version change, new user setting, custom Android `BackupAgent`, reader/playback/position-repository/bootstrap-sync change, or Drive network behavior change is included. Android device backup remains file-level and may restore replay copies; JSON export and new Google Drive backups omit them.
