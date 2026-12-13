## MODIFIED Requirements

### Requirement: Copy position changes do not use canonical sync or backup paths
A copy session SHALL NEVER call `ReadingPositionRepository.saveReadingPosition`
or `ReadingPositionSyncClient`. It SHALL NOT update the canonical row or its
notes, send a server position update, or trigger a cloud/Drive backup for copy
activity. Its accepted position writes SHALL use the replay-specific database
operation by copy row ID. This restriction applies to backup activity initiated
by a copy session; independent JSON export and Google Drive backup operations
SHALL follow their replay-copy exclusion requirements. Android's file-level
device backup remains separate and may include replay-copy rows.

#### Scenario: Save a copy position
- **WHEN** an accepted chapter load changes a replay copy's position
- **THEN** only the replay row is updated
- **AND** no canonical position repository, server position sync, or cloud/Drive backup is invoked

## ADDED Requirements

### Requirement: JSON export omits replay copies and import skips replay-labeled rows
JSON export SHALL retain format version 2 and its existing fields while
including only canonical novel rows. Export SHALL identify copies by their
replay-parent identity, not by title text. A canonical novel whose title ends
with the exact suffix ` (replay)` SHALL remain exportable, and a replay-copy
row SHALL not be serialized as an ordinary novel.

JSON import SHALL skip any row whose title ends with the exact, case-sensitive
suffix ` (replay)` before title-based insert-or-update. It SHALL neither create
or update a replay copy nor overwrite or rename a canonical novel from such an
input row. The import result SHALL report both imported and skipped replay-
labeled row counts, and Settings SHALL show both counts, including a zero
skipped count. Other rows SHALL retain the existing import behavior. This
intentionally also skips a canonical novel that was genuinely named with that
suffix, because the JSON format cannot establish replay identity.

#### Scenario: Export a canonical novel and its replay copy
- **WHEN** JSON export receives a canonical novel and its linked replay row
- **THEN** the export contains the canonical row and omits the replay row
- **AND** a canonical title ending with ` (replay)` remains in the export
- **AND** the JSON version and existing field set are unchanged

#### Scenario: Import an exact replay-label suffix
- **WHEN** an input title ends with the exact suffix ` (replay)`
- **THEN** import skips it before title-based insert-or-update
- **AND** the skipped count increases by one without changing any database row

#### Scenario: Import a title with different suffix casing
- **WHEN** an input title does not end with the exact case-sensitive suffix ` (replay)`
- **THEN** the replay-label rule does not skip that row
- **AND** the row follows the existing import behavior

### Requirement: Google Drive backup uploads a verified replay-filtered snapshot
Google Drive backup SHALL checkpoint and close the live database before creating
a temporary sibling snapshot. The snapshot SHALL be a copy of the live database
file and SHALL be the only database file modified during filtering. The
snapshot operation SHALL enable foreign keys on its SQLite connection, delete
rows whose replay-parent ID is non-null within a transaction, commit, verify
that no replay rows remain, verify database integrity, then close and checkpoint
the snapshot before it is eligible for upload. The upload source SHALL be the
closed snapshot's main database file, not the live database or an uncheckpointed
WAL or journal file.

The snapshot SHALL use a unique sibling temporary filename with the
`novels-drive-backup-` prefix and `.db` suffix. Its handle SHALL own cleanup of
that file and only its own SQLite journal/WAL sidecars. The handle SHALL remain
open for the complete asynchronous upload and cleanup SHALL be attempted after
upload success or failure. Synchronous admission or executor-submission failure
SHALL also close the handle. The manager SHALL deliver exactly one terminal
callback after the cleanup attempt; cleanup failure SHALL change a would-be
success to an error.

If snapshot creation, copying, database opening, row filtering, transaction
commit, or verification fails, cleanup of the partial snapshot and its owned
sidecars SHALL be attempted and upload SHALL not begin. A failed network upload
SHALL likewise clean up the snapshot after the asynchronous operation ends.
Snapshot failure SHALL leave the live database bytes unchanged. Existing Drive
backups are not rewritten by this requirement and may still contain replay
rows.

#### Scenario: Upload a database containing a canonical novel and a replay copy
- **WHEN** Google Drive backup is requested for a database containing a canonical row and its replay copy
- **THEN** the upload receives the filtered snapshot path
- **AND** the snapshot filter removes the replay row while preserving the canonical row
- **AND** the live database remains byte-for-byte unchanged
- **AND** the snapshot and its owned sidecars are removed after the terminal callback

#### Scenario: Snapshot preparation fails before upload
- **WHEN** any snapshot preparation step fails
- **THEN** the upload operation is not invoked
- **AND** partial snapshot files and their owned sidecars are removed
- **AND** one terminal error callback is delivered after cleanup

#### Scenario: Network upload fails
- **WHEN** the network upload fails
- **THEN** cleanup of the snapshot and its owned sidecars is attempted after the upload ends
- **AND** exactly one terminal error callback follows the cleanup attempt

#### Scenario: Snapshot cleanup fails
- **WHEN** snapshot cleanup fails after the network upload succeeds
- **THEN** exactly one terminal error callback is delivered after the cleanup attempt
- **AND** the manager does not report backup success

### Requirement: Google Drive restore migrates and verifies before reporting success
After Google Drive replaces the local database file, restore SHALL open the
restored file through `NovelDatabaseHelper.getWritableDatabase()` before
integrity verification. This SHALL run the existing foreign-key configuration
and ordered upgrade path, including migrations for backups from database
version 4 or lower and the existing version 5-to-6 upgrade. Restore SHALL retain
the local safety copy until migration and integrity verification succeed; a
migration or integrity failure SHALL follow the existing rollback path and
report restore failure.

Older Drive backups may contain replay rows. A replay row present in a restored
database SHALL remain linked by its parent row ID and SHALL retain any
remembered-start value stored in the backup; it SHALL not become an ordinary
novel based on its display title. A version 5 or older backup without the
version 6 remembered-start column SHALL receive the existing null default and
use the current first-start selection behavior. A successful restore initiated
from Settings SHALL show this exact message:

> New Google Drive backups omit replay copies. Older backups may still include them; you can recreate missing copies from the Library menu.

Restore SHALL not leave a replay-copy reference in app-wide position files or
saved reader state after the restore. The Settings restore path clears the
reader fragment from the back stack, and copy sessions do not persist their row
ID in app-wide position files.

#### Scenario: Restore a backup older than database version 5
- **WHEN** Google Drive restores a version 4 or older database
- **THEN** opening the restored database applies the existing migrations in order before integrity verification
- **AND** migration or integrity failure restores the local safety copy and reports failure

#### Scenario: Successfully restore a Drive backup
- **WHEN** the restored database completes migration and integrity verification
- **THEN** Settings reports success with the exact message above
- **AND** no app-wide position file or saved reader state points to a replay row omitted from the restored database

### Requirement: Android file-level backups may retain valid replay copies
Android Auto Backup and device transfer SHALL remain enabled with the existing
backup-rule elements semantically unchanged. The XML rule files SHALL document
through comments that Android backs up eligible database files as files and
cannot filter rows within SQLite. The README and replay-copy capability
specification SHALL describe this behavior. No custom `BackupAgent` or Android
row-filtering backup mechanism SHALL be added, and this change SHALL not alter
the database schema or version.

A replay copy restored from Android's complete database-file backup SHALL
remain a linked replay copy with its canonical parent ID and any remembered
start stored in the backup, not an ordinary novel inferred from its title.
The existing unique replay-parent index SHALL remain in force. If the canonical
parent row is deleted, the existing `ON DELETE CASCADE` foreign key SHALL
remove its replay row; a replay row with a missing canonical parent SHALL not
remain as a valid library copy. Backups from a database version below 5 or 6
SHALL use the existing migration path when the database is opened, and a
pre-version-6 replay row SHALL have a null remembered start after migration.

#### Scenario: Restore an Android device backup containing a replay copy
- **WHEN** Android restores a complete database file containing a canonical row and its replay copy
- **THEN** opening the database resolves the row as a linked replay copy
- **AND** any version-6 remembered-start value stored in the backup remains available
- **AND** the restored copy does not become an ordinary novel because of its title

#### Scenario: Delete a canonical parent after Android restore
- **WHEN** a canonical row with a replay copy is deleted from the restored database
- **THEN** the foreign-key cascade deletes the dependent replay row
- **AND** no valid replay copy remains without its canonical parent

#### Scenario: Android backup documentation preserves runtime rules
- **WHEN** the backup rule files and README document replay-copy handling
- **THEN** XML edits add comments only and leave the existing rule elements semantically unchanged
- **AND** the documentation states Android file-level backups may carry replay copies and no custom `BackupAgent` filters them

### Requirement: Backup regression tests state the JVM and SQLite verification boundary
JVM regression tests SHALL exercise the production JSON row-selection and
replay-suffix decision seams, including a canonical novel and its replay copy.
They SHALL exercise the production Drive snapshot builder with fake SQLite
operations and real temporary files, including preparation failures, upload
source selection, live-file preservation, and cleanup. Tests SHALL assert the
exact production replay-delete and replay-count SQL strings, the replay-parent
foreign-key and unique-index schema SQL, canonical-only title and URL lookup
predicates, replay identity in the `Novel` model, and restore migration ordering.

The server2 JVM suite does not execute actual SQLite behavior for filtered
snapshot contents, a file-restored replay copy, foreign-key cascade, or an older
Drive database migration. Those behaviors are covered only by phone checks, and
real-device behavior remains unverified. SQL-string and ordering assertions
SHALL not be reported as proof that SQLite executed those operations.

#### Scenario: Exercise production JSON and Drive backup paths with a copy pair
- **WHEN** a JVM regression test supplies a canonical novel and its replay copy to the production JSON selection and Drive snapshot seams
- **THEN** the production JSON output contains the canonical novel and omits the replay row
- **AND** the production snapshot builder reaches its upload-source seam with the temporary snapshot, not the live file
- **AND** the fake SQLite adapter verifies filtering call order and the production replay-delete/count SQL without claiming to execute SQLite

#### Scenario: Report JVM suite evidence accurately
- **WHEN** the server2 JVM suite passes the backup regression tests
- **THEN** its result reports the tested production seams and assertions
- **AND** it does not claim the SQLite behaviors reserved for phone checks were executed

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy position changes do not use canonical sync or backup paths","scenario":null,"sentence":"This requirement is limited to copy activity and does not exclude replay rows from unrelated backup operations.","replacement":"This restriction applies to backup activity initiated by a copy session; independent JSON export and Google Drive backup operations SHALL follow their replay-copy exclusion requirements."} -->
