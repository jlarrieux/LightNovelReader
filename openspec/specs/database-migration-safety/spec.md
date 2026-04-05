# database-migration-safety Specification

## Purpose
Defines requirements for SQLite database schema migration safety, ensuring version upgrades handle data integrity edge cases (duplicates, nulls, type mismatches) without data loss.
## Requirements
### Requirement: DB v4 migration handles duplicate last_read_date values
The migration from v3 to v4 (title-as-unique-key) SHALL use `MIN(ROWID)` as a tiebreaker when multiple rows for the same title share the same `MAX(last_read_date)`. The `INSERT...SELECT` query MUST produce exactly one row per title, preventing UNIQUE constraint violations.

#### Scenario: Two rows with identical title and last_read_date
- **WHEN** the database contains two rows with title "Overlord" and identical `last_read_date` values
- **THEN** the migration selects exactly one row (the one with the lowest ROWID) and inserts it into the new table without error

#### Scenario: Normal deduplication with distinct timestamps
- **WHEN** the database contains three rows with title "Overlord" and different `last_read_date` values
- **THEN** the migration selects the row with the highest `last_read_date` and inserts it into the new table

#### Scenario: Already-migrated database does not re-run migration
- **WHEN** the database is already at v4 and the app opens
- **THEN** `SQLiteOpenHelper.onUpgrade()` does not execute the v3→v4 migration branch (guarded by `oldVersion < 4`)

### Requirement: Required cursor columns use getColumnIndexOrThrow
The required columns in `cursorToNovel()` (id, title, url, current_chapter, last_read_date, status) SHALL use `Cursor.getColumnIndexOrThrow()` instead of bare `getColumnIndex()`. Optional columns (`date_added`, `personal_notes`) SHALL continue using `getColumnIndex()` with their existing -1 fallback logic.

#### Scenario: All required columns present
- **WHEN** a cursor contains all required columns (id, title, url, current_chapter, last_read_date, status)
- **THEN** `cursorToNovel()` returns a fully populated Novel object

#### Scenario: Missing required column in cursor
- **WHEN** a cursor is missing the "status" column
- **THEN** `cursorToNovel()` throws `IllegalArgumentException` with a message containing "status"

#### Scenario: Optional column missing preserves fallback
- **WHEN** a cursor is missing the "date_added" column
- **THEN** `cursorToNovel()` falls back to using `lastReadDate` as the `dateAdded` value (existing behavior preserved)

