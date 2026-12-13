package com.jeannius.lightnovelreader.database;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import android.database.sqlite.SQLiteDatabase;

import com.jeannius.lightnovelreader.model.Novel;

import org.junit.Test;

import java.util.List;

public class NovelDatabaseHelperReplayCopyTest {

    @Test
    public void freshSchemaContainsNullableReplayFieldsAndCascadeParent() {
        String tableSql = NovelDatabaseHelper.createTableSql();

        assertEquals(6, NovelDatabaseHelper.databaseVersion());
        assertTrue(tableSql.contains("title TEXT NOT NULL UNIQUE"));
        assertTrue(tableSql.contains(
                "replay_of_novel_id INTEGER REFERENCES novels(id) ON DELETE CASCADE"));
        assertTrue(tableSql.contains("replay_start_chapter_url TEXT"));
        assertTrue(tableSql.contains("replay_previous_chapter_url TEXT"));
        assertTrue(tableSql.contains("replay_next_chapter_url TEXT"));
        assertFalse(tableSql.contains("replay_of_novel_id INTEGER NOT NULL"));
        assertEquals("CREATE UNIQUE INDEX index_novels_replay_of_novel_id "
                        + "ON novels(replay_of_novel_id)",
                NovelDatabaseHelper.createReplayParentIndexSql());
    }

    @Test
    public void versionFiveMigrationAddsNullableColumnsBeforeUniqueIndex() {
        List<String> statements = NovelDatabaseHelper.replayVersionFiveMigrationSql();

        assertEquals(4, statements.size());
        assertEquals("ALTER TABLE novels ADD COLUMN replay_of_novel_id "
                        + "INTEGER REFERENCES novels(id) ON DELETE CASCADE",
                statements.get(0));
        assertEquals("ALTER TABLE novels ADD COLUMN replay_previous_chapter_url TEXT",
                statements.get(1));
        assertEquals("ALTER TABLE novels ADD COLUMN replay_next_chapter_url TEXT",
                statements.get(2));
        assertEquals(NovelDatabaseHelper.createReplayParentIndexSql(), statements.get(3));
        assertFalse(statements.get(0).contains("DEFAULT"));
    }

    @Test
    public void versionSixMigrationAddsOnlyTheNullableRememberedStartColumn() {
        List<String> statements = NovelDatabaseHelper.replayVersionSixMigrationSql();

        assertEquals(1, statements.size());
        assertEquals("ALTER TABLE novels ADD COLUMN replay_start_chapter_url TEXT",
                statements.get(0));
        assertFalse(statements.get(0).contains("DEFAULT"));
        assertFalse(statements.get(0).contains("UPDATE"));
        assertFalse(statements.get(0).contains("DROP"));
    }

    @Test
    public void foreignKeysAreEnabledForEachConfiguredConnection() {
        SQLiteDatabase database = mock(SQLiteDatabase.class);

        NovelDatabaseHelper.configureForeignKeys(database);

        verify(database).setForeignKeyConstraintsEnabled(true);
    }

    @Test
    public void olderDuplicateTitleMigrationKeepsMostRecentAndLowestIdTieBreak() {
        List<String> statements = NovelDatabaseHelper.duplicateTitleVersionFourMigrationSql();

        assertEquals(4, statements.size());
        assertTrue(statements.get(0).contains("CREATE TABLE novels_new"));
        assertTrue(statements.get(1).contains("MAX(last_read_date)"));
        assertTrue(statements.get(1).contains("MIN(ROWID)"));
        assertTrue(statements.get(1).contains("n3.last_read_date = n1.last_read_date"));
        assertEquals("DROP TABLE novels", statements.get(2));
        assertEquals("ALTER TABLE novels_new RENAME TO novels", statements.get(3));
    }

    @Test
    public void titleBasedOperationsAreCanonicalOnlyAndReplayMutationsUseRowId() {
        assertEquals("(title = ?) AND replay_of_novel_id IS NULL",
                NovelDatabaseHelper.canonicalRowsOnly("title = ?"));
        assertEquals("replay_of_novel_id IS NULL",
                NovelDatabaseHelper.canonicalRowsOnly(null));
        assertEquals("id = ? AND replay_of_novel_id IS NOT NULL",
                NovelDatabaseHelper.replayCopyRowByIdSelection());
        assertEquals("id = ? AND replay_of_novel_id IS NOT NULL AND replay_start_chapter_url IS NULL",
                NovelDatabaseHelper.replayCopyStartSelection());
        assertEquals("id = ? AND replay_of_novel_id IS NOT NULL AND replay_start_chapter_url IS NOT NULL",
                NovelDatabaseHelper.replayCopyPositionSelection());
    }

    @Test
    public void resetCopiesRememberedUrlAndClearsOnlyCopyPositionFields() {
        String reset = NovelDatabaseHelper.replayCopyResetSql();

        assertTrue(reset.contains("SET url = replay_start_chapter_url"));
        assertTrue(reset.contains("current_chapter = NULL"));
        assertTrue(reset.contains("replay_previous_chapter_url = NULL"));
        assertTrue(reset.contains("replay_next_chapter_url = NULL"));
        assertTrue(reset.endsWith("WHERE " + NovelDatabaseHelper.replayCopyPositionSelection()));
        assertFalse(reset.contains("title = ?"));
        assertFalse(reset.contains(", replay_start_chapter_url ="));
        assertFalse(NovelDatabaseHelper.shouldUpdateReplayChapterLabel(null));
        assertFalse(NovelDatabaseHelper.shouldUpdateReplayChapterLabel("  "));
        assertTrue(NovelDatabaseHelper.shouldUpdateReplayChapterLabel("Chapter 9"));
    }

    @Test
    public void newReplayRowsWaitForFirstStartSelection() {
        NovelDatabaseHelper.ReplayRowDefaults created =
                NovelDatabaseHelper.newReplayRowDefaults("Novel", 31L, 100L);

        assertEquals("Novel (replay)", created.title);
        assertEquals("", created.url);
        assertNull(created.currentChapter);
        assertEquals(100L, created.lastReadDate);
        assertEquals(100L, created.dateAdded);
        assertEquals("READING", created.status);
        assertEquals("", created.personalNotes);
        assertEquals(Long.valueOf(31L), created.replayOfNovelId);
        assertNull(created.previousChapterUrl);
        assertNull(created.nextChapterUrl);
        assertNull(created.replayStartChapterUrl);
    }

    @Test
    public void snapshotDeleteAndVerificationSqlUseReplayParentPredicate() {
        assertEquals("DELETE FROM novels WHERE replay_of_novel_id IS NOT NULL",
                NovelDatabaseHelper.snapshotDeleteReplayCopiesSql());
        assertEquals("SELECT 1 FROM novels WHERE replay_of_novel_id IS NOT NULL LIMIT 1",
                NovelDatabaseHelper.snapshotFindReplayCopiesSql());
        assertEquals("PRAGMA integrity_check", NovelDatabaseHelper.snapshotIntegrityCheckSql());
    }

    @Test
    public void canonicalTitleAndUrlLookupsExcludeReplayRows() {
        assertEquals("(title = ?) AND replay_of_novel_id IS NULL",
                NovelDatabaseHelper.canonicalRowsOnly("title = ?"));
        assertEquals("(url = ?) AND replay_of_novel_id IS NULL",
                NovelDatabaseHelper.canonicalRowsOnly("url = ?"));
    }

    @Test
    public void androidRestoredCopyRemainsLinkedThroughSchemaAndNovelIdentity() {
        String tableSql = NovelDatabaseHelper.createTableSql();
        Novel restoredCopy = new Novel();
        restoredCopy.setReplayOfNovelId(42L);
        restoredCopy.setReplayStartChapterUrl("https://example.test/chapter-1");

        assertTrue(tableSql.contains(
                "replay_of_novel_id INTEGER REFERENCES novels(id) ON DELETE CASCADE"));
        assertEquals("CREATE UNIQUE INDEX index_novels_replay_of_novel_id "
                        + "ON novels(replay_of_novel_id)",
                NovelDatabaseHelper.createReplayParentIndexSql());
        assertTrue(restoredCopy.isReplayCopy());
        assertEquals(Long.valueOf(42L), restoredCopy.getReplayOfNovelId());
        assertEquals("https://example.test/chapter-1", restoredCopy.getReplayStartChapterUrl());
    }

    @Test
    public void parentDeletionCascadeAndUniqueReplayParentIndexRemainInSchema() {
        assertTrue(NovelDatabaseHelper.createTableSql().contains(
                "REFERENCES novels(id) ON DELETE CASCADE"));
        assertTrue(NovelDatabaseHelper.createReplayParentIndexSql().startsWith(
                "CREATE UNIQUE INDEX "));
        assertTrue(NovelDatabaseHelper.createReplayParentIndexSql().contains(
                "ON novels(replay_of_novel_id)"));
    }

    @Test
    public void driveRestoreUsesWritableMigrationPathBeforeIntegrityVerification()
            throws Exception {
        List<String> calls = new java.util.ArrayList<>();

        boolean valid = NovelDatabaseHelper.migrateThenVerify(
                new NovelDatabaseHelper.RestoreDatabaseValidation() {
                    @Override
                    public void migrate() {
                        calls.add("writable-migration");
                    }

                    @Override
                    public boolean verifyIntegrity() {
                        calls.add("integrity-verification");
                        return true;
                    }
                });

        assertTrue(valid);
        assertEquals(java.util.Arrays.asList("writable-migration", "integrity-verification"),
                calls);
    }
}
