# replay-copy-library Specification

## Purpose
TBD - created by archiving change replay-copy-data-model. Update Purpose after archive.
## Requirements
### Requirement: A canonical novel has at most one replay copy
The library SHALL represent a replay copy as a novel row linked to its canonical
novel by the canonical row ID. A canonical novel MAY have one replay copy and
SHALL NOT have more than one. Creating a copy SHALL require an existing
canonical row; a replay copy SHALL NOT itself be used as the parent of another
copy. The relationship SHALL be enforced by a unique parent-ID constraint and
a foreign key that removes the dependent copy when its canonical row is deleted.

#### Scenario: Create the first replay copy
- **WHEN** the user creates a replay copy for an existing canonical novel that has none
- **THEN** the library creates one linked replay row
- **AND** the row is labelled `<canonical title> (replay)`

#### Scenario: Create a replay copy when one already exists
- **WHEN** the user requests another replay copy for a canonical novel that already has one
- **THEN** the library returns or selects the existing copy
- **AND** no second replay row is created

#### Scenario: Replay copy cannot be a parent
- **WHEN** a replay row is supplied as the parent for copy creation
- **THEN** creation is refused without changing either row

#### Scenario: Canonical novel is deleted
- **WHEN** the user confirms deletion of a canonical novel that has a replay copy
- **THEN** the canonical row and its dependent replay row are deleted
- **AND** the confirmation identifies that the replay copy will also be deleted

### Requirement: Replay copy labels remain distinct and collision-safe
A replay copy SHALL use the exact display and stored title `<canonical title> (replay)`.
The database's unique title constraint SHALL remain in force. If another row
already uses the generated title, creation SHALL refuse without changing either
row; the library SHALL explain that the label is already in use. Creation SHALL
not add a suffix, rewrite the title, or repurpose the row occupying that title.
A canonical insert or update that conflicts with a replay title SHALL fail as a
title conflict and SHALL NOT update the replay row.

#### Scenario: Generated replay label is already occupied
- **WHEN** a canonical row already has the exact title that would be generated for a replay copy
- **THEN** replay-copy creation is refused
- **AND** the canonical and occupying rows remain unchanged

### Requirement: Replay rows are isolated from title-based novel operations
Ordinary title-based lookup and write paths SHALL select canonical rows only.
This includes lookup by title or URL, position-writer lookup by parsed title,
and title-based insert-or-update, status, notes, and deletion operations. These
paths SHALL filter out rows with a replay parent. Replay-specific operations
SHALL address the replay row by its row ID. Therefore a parsed canonical title
or host string SHALL neither find nor update a replay row.

#### Scenario: Position writer resolves a parsed title
- **WHEN** an ordinary position writer looks up a novel using its parsed title and host
- **THEN** it returns or inserts only a canonical row
- **AND** it does not find or update a replay row

#### Scenario: Title-based status, notes, or deletion is requested
- **WHEN** a title-based library operation targets a title also used by a replay row
- **THEN** it affects no replay row

### Requirement: Replay-copy rows have independent library position state
A new replay copy SHALL have an empty current URL, no remembered start chapter,
empty notes, and no replay previous- or next-chapter links. It SHALL NOT be
presented as being at Chapter 1 before a start chapter has been selected. An
empty URL SHALL mean that no start chapter has been selected; it SHALL NOT be
loaded as a URL, resolved by following previous-chapter links, or silently
substituted by the library with the canonical novel's saved chapter. The library MAY offer the
canonical novel's saved chapter as a user-selectable starting suggestion. A
replay copy SHALL have its own row ID, remembered start URL, current-chapter
label, current URL, previous- and next-chapter fields, and last-read timestamp.
Its data SHALL NOT be written into the canonical row.

#### Scenario: New copy has no selected starting chapter
- **WHEN** a replay copy is created
- **THEN** its current URL is empty and its remembered start URL is null
- **AND** its replay previous- and next-chapter links are null
- **AND** the library identifies that no starting chapter has been selected
  instead of showing Chapter 1 as a resolved position

#### Scenario: Start over resets the copy to its remembered start
- **WHEN** the user chooses Start over for a replay copy with a remembered start
- **THEN** only that copy's current URL is reset to its remembered start URL
- **AND** its current-chapter label is cleared until the next successful load
- **AND** its replay previous- and next-chapter links are cleared
- **AND** the remembered start URL, canonical row, and canonical position remain unchanged
- **AND** no chapter is fetched and no position sync or cloud/Drive backup is started

### Requirement: Replay copies have limited library actions
A replay row SHALL appear in the Reading and All library lists regardless of
the canonical row's status. Its available long-press actions SHALL be Start over
and Delete replay copy; it SHALL NOT offer canonical status, notes, or
title-based deletion actions. A canonical row without a replay copy SHALL offer
Create replay copy.

#### Scenario: Copy appears independently of canonical status
- **WHEN** a canonical novel is not in Reading status and its replay copy exists
- **THEN** the replay copy appears in the Reading and All lists
- **AND** the canonical row's status is unchanged

#### Scenario: Copy row actions are shown
- **WHEN** the user opens the long-press menu for a replay row
- **THEN** the menu offers Start over and Delete replay copy
- **AND** it does not offer status, notes, or ordinary title-based deletion actions

### Requirement: Deleting a replay copy preserves the canonical novel
Deleting a replay copy SHALL target its row ID and SHALL remove only that copy.
It SHALL leave the canonical row, its notes, its saved position, and the
app-wide `currentLinkFileName`, previous-link, next-link, and `novelMapFileName`
files untouched.

#### Scenario: Delete a replay copy
- **WHEN** the user confirms deletion of a replay copy
- **THEN** only the replay row is deleted
- **AND** the canonical row, its notes, its saved position, and all app-wide position files are unchanged

### Requirement: Database version 5 preserves existing novel rows
Database version 5 SHALL add nullable replay-parent, replay-previous-link, and
replay-next-link columns and a unique index on the replay-parent ID. The
replay-parent reference SHALL use `ON DELETE CASCADE`, with foreign-key
constraints enabled on each database connection. Fresh databases SHALL be
created with the same columns, reference, and index. The version 4
to 5 upgrade SHALL preserve every existing row ID and value. For upgrades from
versions older than 4, the existing version 3 to 4 duplicate-title migration
SHALL run unchanged before the version 5 additions, retaining its
most-recent-row selection and lowest-row-ID tie-break behavior.

Database version 6 SHALL add a nullable `replay_start_chapter_url` column to
the `novels` table and map it to a nullable replay-start property. Fresh
databases SHALL include the column. The version 5 to 6 upgrade SHALL add the
column without rebuilding, updating, or deleting any row. It SHALL preserve
all version 5 columns, values, the replay-parent foreign key, and the unique
parent index. Existing canonical rows and all of their values SHALL remain
untouched; existing replay rows SHALL receive a null remembered start and
therefore require first-open start selection when they have no initialized
start. Foreign-key enabling and the existing migration order for versions
older than 5 SHALL remain in force.

#### Scenario: Upgrade an existing version 4 database
- **WHEN** a version 4 database is upgraded to version 5
- **THEN** every existing row and all its existing field values are preserved
- **AND** the nullable replay fields are added without assigning existing rows a replay parent

#### Scenario: Upgrade a database older than version 4
- **WHEN** a database older than version 4 is upgraded to version 5
- **THEN** the existing version 3 to 4 duplicate-title migration runs before version 5 additions
- **AND** it retains the row with the greatest last-read timestamp and the lowest row ID for a tie

#### Scenario: Upgrade a version 5 database
- **WHEN** a version 5 database is upgraded to version 6
- **THEN** the nullable remembered-start column is added without changing or removing any row
- **AND** every existing version 5 column, value, foreign key, and unique parent index remains intact
- **AND** existing replay rows have no remembered start and require first-open selection

### Requirement: A replay copy cannot open before reader support exists
When replay-copy reader support is available, tapping a replay row SHALL open
that row in a copy session through the existing MainActivity reader navigation.
The navigation SHALL pass the replay row ID in a dedicated `replay_copy_id`
Bundle argument; the row ID, not a URL, parsed title, host, or generic saved
novel ID, SHALL be the copy session identity. Before opening content, the
reader SHALL resolve the argument to a row with a replay parent. A missing,
deleted, non-copy, or uninitialized replay row SHALL fail closed, SHALL NOT
fall back to canonical title or URL lookup, and SHALL return the user to the
Library with a bounded message. The replay tap SHALL navigate through the
replay-copy route, SHALL NOT start TTS, and SHALL NOT use the canonical reader
route. A replay row without a remembered start SHALL
first use the Library's start-selection flow. The canonical row tap and
canonical `navigateToReaderWithUrl` route SHALL retain their existing behavior.

#### Scenario: Tap a replay copy with a remembered start
- **WHEN** the user taps a replay row whose remembered start has been selected
- **THEN** the Library opens the reader with that replay row's ID
- **AND** the reader loads the copy row's current URL when non-empty, otherwise its remembered start URL
- **AND** the reader does not use the canonical reader route

#### Scenario: Replay row cannot be resolved as a copy
- **WHEN** the reader receives a missing, deleted, non-copy, or uninitialized replay row ID
- **THEN** the copy session does not open content
- **AND** it does not fall back to a canonical row selected by URL, title, host, or saved novel ID
- **AND** the user is returned to the Library with a bounded message

### Requirement: Replay copies share compatible cached audio
Replay copies SHALL use the existing chapter URL, chapter text, and voice cache
identity. The replay-copy library and data model SHALL NOT create a separate
audio-cache key or change cached audio behavior.

#### Scenario: Matching chapter and voice are already cached
- **WHEN** a replay copy requests audio for a chapter URL, text, and voice that already have cached audio
- **THEN** it uses the same cached audio identity as the canonical novel

### Requirement: The Library selects and remembers a replay copy's first chapter
When a replay row has no remembered start, the first attempt to open it SHALL
show an editable chapter-link prompt in the Library, even if its current URL
contains a stale value. When the canonical parent row is available and has a
valid saved chapter URL, the prompt SHALL offer that URL as the initial
suggestion. The user SHALL be able to accept that suggestion or paste another
chapter link; if there is no usable canonical URL, the field SHALL be empty.
Both this prompt and the reader URL field SHALL use the same chapter-link
validation rule. Invalid input SHALL leave the prompt open with an error, and
cancelling SHALL leave the user in the Library. The Library SHALL save the
selected valid URL as the remembered start and current URL by replay row ID
before navigation. This first-start write SHALL succeed only while the
remembered start remains null, SHALL clear a stale chapter label and replay
links, and SHALL not fetch a chapter, sync a position, or start a cloud/Drive
backup. If another action has already initialized the start, the Library
SHALL re-read the replay row and use its saved position. The Library SHALL NOT
crawl previous links or resolve Chapter 1.

#### Scenario: Select the suggested canonical chapter as the replay start
- **WHEN** the user opens a replay copy with no remembered start and accepts the valid canonical chapter suggestion
- **THEN** the Library stores that URL as the copy's remembered start and current URL by copy row ID
- **AND** it clears the copy's stale chapter label and replay links before opening the reader
- **AND** it does not fetch a chapter, sync a position, or start a cloud/Drive backup

#### Scenario: Paste a different valid chapter link
- **WHEN** the user enters a valid chapter link in the first-open prompt
- **THEN** the Library stores the entered URL as the copy's remembered start and current URL
- **AND** it opens the reader with the copy row ID

#### Scenario: Reject an invalid first-start link or cancel
- **WHEN** the user enters an invalid chapter link or cancels the first-open prompt
- **THEN** invalid input leaves the prompt open with an error and changes no row
- **AND** cancelling leaves the user in the Library without navigating to the reader

#### Scenario: First-start choice races with another initializer
- **WHEN** a first-start write finds that the copy's remembered start is no longer null
- **THEN** the Library re-reads and uses the already-saved copy position
- **AND** it does not replace the remembered start

### Requirement: Start over returns a replay copy to its remembered start
Start over for a replay copy with a remembered start SHALL set only that copy's
current URL to its remembered start URL and clear its current-chapter label
and replay previous- and next-chapter links. It SHALL retain the remembered
start URL and SHALL NOT change the canonical row or its position. Start over
SHALL be a local database update: it SHALL make no chapter fetch, position
sync, or cloud/Drive backup call. If no start has been selected, Start over
SHALL leave the copy row unchanged and tell the user to open the copy to
choose its start.

#### Scenario: Start over after selecting a start
- **WHEN** the user chooses Start over for a replay copy with a remembered start
- **THEN** the copy returns to that URL and its current-chapter label and replay links are cleared
- **AND** the remembered start and canonical row remain unchanged
- **AND** no chapter fetch, position sync, or cloud/Drive backup is started

#### Scenario: Start over before selecting a start
- **WHEN** the user chooses Start over for a replay copy with no remembered start
- **THEN** the copy row remains unchanged
- **AND** the user is told to open the copy to choose its start

### Requirement: Replay reader sessions load and save position by copy row ID
After resolving `replay_copy_id`, the reader SHALL retain that row ID as the
copy session identity through content loads, previous- and next-chapter
navigation, direct chapter-link entry, and view recreation. On a successful
chapter response containing chapter content, the reader SHALL save the current
URL, an extracted chapter label when available, last-read timestamp, and
parsed previous- and next-chapter links through a replay-specific operation
that requires the copy row ID and a non-null replay parent. If a chapter label
cannot be extracted, the previous copy label SHALL be retained. Invalid URLs,
failed requests, and responses without chapter content SHALL NOT replace the
copy's saved position or replay links. Parsed title, host, and chapter URL
content SHALL NOT select a row to update. The existing URL field SHALL remain
the surface for jumping to any valid chapter, and previous/next navigation
SHALL update only the copy row by ID. No additional chapter-picker screen is
required.

#### Scenario: Save a chapter loaded in a copy session
- **WHEN** a chapter response with content is accepted for a replay copy
- **THEN** the reader saves its URL, last-read timestamp, available chapter label, and parsed previous/next links to that copy row ID
- **AND** the canonical row is not selected by the parsed title, host, or URL

#### Scenario: Navigate or jump within a copy
- **WHEN** the user follows a previous/next link or enters a valid chapter URL in the reader
- **THEN** the loaded chapter and its previous/next links are saved to the same copy row ID
- **AND** the remembered start URL remains available for Start over

#### Scenario: Reject a load without chapter content
- **WHEN** a URL is invalid, a request fails, or a response contains no chapter content
- **THEN** the copy's saved current position, chapter label, timestamp, and replay links remain unchanged

### Requirement: Copy sessions do not read or write app-wide position files
A copy session SHALL NOT read or write the app-wide `currentLinkFileName`,
`previousLinkFileName`, `nextLinkFileName`, or `novelMapFileName` files. In
particular, `loadSavedData` SHALL load the current URL and replay links from the
copy row; recreated-reader restoration SHALL treat the copy ID as authoritative
and reconcile against that row's URL and timestamp, never against the global
current URL or a URL-based row lookup. The reader's position persistence for a
copy SHALL use only the copy row ID. The reader's rendered-text cache SHALL be
scoped by copy row ID so copy activity cannot replace or restore the canonical
session's shared text cache. Canonical reader sessions SHALL retain their
existing global-file behavior.

#### Scenario: Open a copy while canonical global position files contain data
- **WHEN** a replay copy is opened or recreated while the app-wide position files contain canonical state
- **THEN** its current URL, previous/next links, and restoration decision come from its own row and saved reader state
- **AND** the global position files and canonical rendered-text cache are not read or changed for copy position restoration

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

### Requirement: Copy session notes are empty and cannot update canonical notes
A replay copy SHALL have empty notes. In a copy session, the Notes UI SHALL
show a blank disabled field and SHALL hide Save. The reader SHALL NOT perform
title- or URL-based notes lookup for a copy, and an attempted save SHALL
perform no database write. No copy-session action SHALL read or write the
canonical novel's notes. Copy-specific notes are outside this capability.

#### Scenario: Show notes in a copy session
- **WHEN** the user opens Notes for a replay copy
- **THEN** the notes field is blank and disabled
- **AND** Save is hidden and no canonical notes are read or changed

### Requirement: Copy sessions cannot auto-advance through playback candidates
Before copy content loads, ReaderFragment SHALL invalidate fragment-owned candidate handoff and prefetch state and SHALL clear the playback-service candidate and service-owned prefetch. A copy load SHALL remain gated until the service is bound, the copy row ID is installed as the bound-reader identity, and the service confirms its candidate and prefetch clear. Reopening the same copy SHALL perform the clear as well. A canonical content load SHALL NOT wait for service binding or identity acknowledgement; until the service acknowledges canonical identity zero, that reader SHALL offer no automatic-advance candidate.

Every NextChapterCandidate SHALL carry an immutable replayCopyId: zero identifies a canonical candidate and a positive row ID identifies a replay-copy candidate. An unset service identity is distinct from canonical identity zero, and negative IDs are invalid. A reader-handed candidate SHALL be accepted only when its ID equals both the explicitly installed bound-reader identity and the identity of the playback session currently producing audio. A service-owned prefetch candidate offered after reader unbind SHALL inherit the ID of the candidate that actually started playing and SHALL match the retained bound-reader identity and current playback-session identity. A chapter URL, title, or host SHALL NOT establish copy identity.

When the bound-reader identity changes, the service SHALL clear its accepted candidate, pending position candidate, and service-owned prefetch before adopting the new identity. This SHALL apply symmetrically to canonical-to-copy, copy-to-canonical, and copy-to-copy switches, including when the source and next chapter URLs are equal. A candidate for one identity SHALL NOT be accepted, advanced, or saved under another. Reader unbind or view destruction SHALL release only reader-owned handoff and prefetch work; it SHALL NOT clear the service identities or cancel service-owned prefetch.

After an accepted candidate reports that playback actually started, the service SHALL save a positive replayCopyId only through NovelDatabaseHelper.saveReplayCopyPosition using that row ID, the candidate chapter URL and label, timestamp, and neighbor links. A zero affected-row result SHALL emit a log line and return as a no-op; it SHALL NOT fall back to the canonical save, and copy-row deletion while audio is playing SHALL not crash or save another row. A copy-bound advance SHALL never call ReadingPositionRepository.saveReadingPosition or ReadingPositionSyncClient, access shared position files, update the canonical row or its notes, send a server position update, or trigger cloud/Drive backup. A zero replayCopyId SHALL retain the existing canonical ReadingPositionRepository save behavior unchanged. Preparation, candidate delivery, or a play request alone SHALL NOT save an advanced position.

The existing service-owned prefetch SHALL continue to follow only one direct next link after an accepted auto-advance actually starts playing. It SHALL propagate the playing candidate's replayCopyId to every candidate it creates inside a copy session and SHALL retain the existing cache confirmation, generation, cancellation, and stop-path limits. It SHALL add no server call kind, queue, or setting. This SHALL NOT change the database schema or version, ReadingPositionRepository, reading-position or bootstrap sync, backup/export code, or the paused auto-play seek/skip/timed-sleep behavior; queued prefetch S2 remains out of scope. The copy reader SHALL remain on its loaded chapter when audio advances. The existing notification title lookup remains canonical-only by chapter URL; showing the canonical title for a replay copy is acceptable, with the existing Light Novel Reader fallback.

Manual playback of the loaded chapter SHALL remain available and SHALL use the existing shared cache identity of chapter URL, chapter text, and voice; no replay-specific audio cache key is introduced.

JVM tests SHALL exercise identity acceptance, identity-switch ordering, and save-branch decisions through production seams. The server2 JVM suite does not execute the real playback service, the actual SQLite copy-row save, or screen-off listening; phone checks alone cover those behaviors. The README and handoffs SHALL state this limit and SHALL NOT claim that the server2 suite verified those behaviors.

#### Scenario: Copy starts while a playback candidate exists
- **WHEN** a replay copy is opened while fragment or playback-service candidate state exists
- **THEN** copy content loading waits until that candidate state is invalidated and cleared and the service acknowledges the copy identity
- **AND** a late reader or service-prefetch candidate is rejected unless its replayCopyId matches both the installed copy identity and the current playback-session identity

#### Scenario: Play a chapter manually in a copy session
- **WHEN** the user manually plays the loaded chapter in a replay copy
- **THEN** playback remains available and uses the same URL, text, and voice cache identity as the canonical session
- **AND** after a matching next candidate actually starts playing, the service may auto-advance and saves that advanced position only to the copy row by ID

#### Scenario: A deleted copy row makes an auto-advance save a logged no-op
- **WHEN** a copy-bound candidate starts playing after its replay row has been deleted
- **THEN** saveReplayCopyPosition reports zero affected rows
- **AND** the service logs the no-op, does not call the canonical repository, and does not crash

#### Scenario: Copy playback rejects a canonical candidate for the same chapter URL
- **WHEN** a replay copy is playing and a canonical candidate names the same source chapter URL
- **THEN** the service rejects the candidate because its ID does not match both copy identities
- **AND** it does not advance or save position through that candidate

#### Scenario: Canonical playback rejects a copy candidate for the same chapter URL
- **WHEN** canonical playback is active and a positive-ID copy candidate names the same source chapter URL
- **THEN** the service rejects the candidate because its ID does not match both canonical identities
- **AND** it does not advance or save position through that candidate

#### Scenario: Copy playback rejects another copy candidate for the same chapter URL
- **WHEN** copy A is playing and a candidate carrying copy B's row ID names the same source chapter URL
- **THEN** the service rejects the candidate because its ID does not match both copy A identities
- **AND** it does not advance or save position through that candidate

#### Scenario: Opening another identity does not relabel current audio
- **WHEN** a different reader identity opens while audio is still playing
- **THEN** the service clears the old candidate and prefetch before installing the new bound-reader identity
- **AND** the playing-session identity remains with the audio already playing until a new manual play request or accepted candidate actually starts

#### Scenario: Unbinding preserves the service-owned copy chain
- **WHEN** a reader unbinds after a copy-bound candidate has started and the service owns its next-chapter prefetch
- **THEN** unbinding releases reader-owned work only and retains both service identities and the service-prefetch generation
- **AND** a service-owned candidate with the inherited matching identity remains eligible without a live reader

#### Scenario: Report the phone-only playback verification boundary
- **WHEN** the server2 JVM suite reports replay-copy playback coverage
- **THEN** it reports only the production decisions and JVM seams it exercised
- **AND** it states that the real playback service, actual SQLite copy-row save, and screen-off listening are covered only by phone checks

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

