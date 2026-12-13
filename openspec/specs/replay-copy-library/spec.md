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
A new replay copy SHALL begin at Chapter 1 with an empty URL position marker,
empty notes, and no replay previous- or next-chapter links. The empty URL marker
SHALL mean that the copy is at its initial chapter position; it SHALL NOT be
loaded as a URL or substituted with the canonical novel's saved chapter by the
library. A replay copy SHALL have its own row ID, current-chapter label, URL,
previous- and next-chapter fields, and last-read timestamp. Its data SHALL NOT
be written into the canonical row.

#### Scenario: New copy starts at chapter 1
- **WHEN** a replay copy is created
- **THEN** its current-chapter label is `Chapter 1`
- **AND** its URL position marker is empty
- **AND** its replay previous- and next-chapter links are null

#### Scenario: Start over resets the copy
- **WHEN** the user chooses Start over for a replay copy
- **THEN** only that copy is reset to the Chapter 1 label and empty URL marker
- **AND** its replay previous- and next-chapter links are cleared
- **AND** the canonical row and its position remain unchanged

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
created with the same columns, reference, and index. The version 4 to 5
upgrade SHALL preserve every existing row ID and value. For upgrades from
versions older than 4, the existing version 3 to 4 duplicate-title migration
SHALL run unchanged before the version 5 additions, retaining its
most-recent-row selection and lowest-row-ID tie-break behavior.

#### Scenario: Upgrade an existing version 4 database
- **WHEN** a version 4 database is upgraded to version 5
- **THEN** every existing row and all its existing field values are preserved
- **AND** the nullable replay fields are added without assigning existing rows a replay parent

#### Scenario: Upgrade a database older than version 4
- **WHEN** a database older than version 4 is upgraded to version 5
- **THEN** the existing version 3 to 4 duplicate-title migration runs before version 5 additions
- **AND** it retains the row with the greatest last-read timestamp and the lowest row ID for a tie

### Requirement: A replay copy cannot open before reader support exists
Before replay-copy reader support is available, tapping a replay row SHALL show
a message that replay copies cannot yet be opened and SHALL leave the user on
the Library screen. The tap SHALL NOT navigate to the reader, load ReaderFragment,
start TTS, or use the canonical reader route.

#### Scenario: Tap a replay copy before reader support
- **WHEN** the user taps a replay row before reader support is available
- **THEN** the library shows a message that replay copies cannot yet be opened
- **AND** the reader and playback service are not started

### Requirement: Replay copies share compatible cached audio
Replay copies SHALL use the existing chapter URL, chapter text, and voice cache
identity. The replay-copy library and data model SHALL NOT create a separate
audio-cache key or change cached audio behavior.

#### Scenario: Matching chapter and voice are already cached
- **WHEN** a replay copy requests audio for a chapter URL, text, and voice that already have cached audio
- **THEN** it uses the same cached audio identity as the canonical novel

