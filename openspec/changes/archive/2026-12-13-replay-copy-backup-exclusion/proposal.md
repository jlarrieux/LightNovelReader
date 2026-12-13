# Proposal: Exclude replay copies from exports and Google Drive backups

## Why

Replay copies are local listening state that users can recreate from their
canonical novels. The current JSON export includes every database row but does
not preserve replay identity, so importing an exported replay row can turn it
into an ordinary novel. Google Drive backup uploads the whole SQLite database,
so a restored Drive backup also brings replay rows back instead of letting the
user recreate them from the restored library.

## Proposed change

Exclude replay-copy rows from JSON exports and from the SQLite snapshot sent to
Google Drive. The Drive upload source will be a filtered temporary database
copy. Filtering or snapshot failures will prevent the upload, the live database
will remain unchanged, and temporary files will be removed in a `finally`
path. Import will not create or update replay copies and will not let a legacy
or edited title ending in ` (replay)` overwrite or rename a canonical novel;
the Design will choose and specify whether such a row is skipped with a count
or imported as ordinary text.

After a successful Google Drive restore, the Settings screen will explain that
new Drive backups omit replay copies, while backups created before this change
may still restore them. Replay copies can be recreated from the Library menu.
App-wide reading-position files and saved reader state must not retain
references to replay copies after restore.

Android's own device backup remains enabled with the existing rule elements
unchanged. Its rules operate on database files, so Android backup may carry
replay-copy rows. If restored, those rows retain their replay relationship and
remembered start as valid library copies. The README and replay-copy spec will
document this distinction; XML updates will be comments only. No custom
BackupAgent is included.

## Scope

- Filter replay rows from JSON export and make JSON import safe for legacy or
  edited replay-like titles.
- Upload a filtered temporary SQLite snapshot to Google Drive, with failure
  handling and guaranteed temporary-file cleanup.
- Explain after a successful Google Drive restore that replay copies can be
  recreated from the Library menu.
- Document Android device-backup behavior in both backup rule files, the
  README, and the replay-copy specification without changing Android's rule
  semantics.
- Add JVM regression coverage through production filtering and temporary-copy
  seams, including JSON export and the actual Drive upload-source path for a
  database containing a canonical novel and its replay copy.
- Keep the server2 test minimum and README test count equal to the exact
  declared JVM `@Test` count.

## Out of scope

- Database schema or version changes, new settings, and changes to reader,
  playback service, position repository, or bootstrap sync behavior.
- A custom Android BackupAgent or filtering rows from Android device backup.
- Slice C playback-service identity and copy auto-advance, and paused
  auto-play follow-ups.

## Source findings

At `HEAD`, `BackupHelper.exportToJson` iterates `getAllNovels()` and writes
ordinary novel fields without replay identity. `importFromJson` creates a
`Novel` from each title and calls the title-based insert-or-update method.
`getAllNovels()` includes replay rows. The Drive backup path passes the entire
database file to `CloudBackupManager.backupDatabase`, while restore replaces
that file; Settings currently reports only generic restore success. Reading
position saves can trigger Drive backup. Replay-copy reader sessions do not
use the app-wide position files, so the change will verify that no shared
position state points to a replay row.

The current database version is 6. Replay rows have a nullable parent ID, a
unique parent-ID index, and a parent foreign key with cascade deletion;
`onConfigure` enables foreign keys. This supports Android device backups that
restore the complete database file: replay rows retain their parent and
remembered start, and deleting a canonical row through the database removes
its dependent copy. The upgrade path applies the existing version 5 and 6
migrations after the earlier migration branches, so restores from version 4
or lower must continue through that path.

The manifest enables Android backup and points to rule files with no include
or exclude elements. Those files currently leave the database in the default
backup domains; the implementation will document that file-level behavior
without changing it.

## Verification boundary

Use JVM unit tests against the production export filter and temporary database
builder, not duplicate test-only filtering logic. Do not run Gradle, tests, an
emulator, or adb on this laptop. The Overlord will run the full suite on
server2 for the exact implementation commit. Real-device behavior is
unverified.
