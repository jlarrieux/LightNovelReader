package com.jeannius.lightnovelreader.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.jeannius.lightnovelreader.model.Novel;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class ReplayCopyDatabaseSnapshotTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void canonicalCopyPairProducesJsonAndFilteredSnapshotUploadSource() throws Exception {
        Novel canonical = novel("Series", null);
        Novel replayCopy = novel("Series (replay)", 1L);
        JSONObject payload = BackupHelper.createBackupPayload(
                Arrays.asList(canonical, replayCopy), "2026-12-13 00:00:00");
        JSONArray jsonRows = payload.getJSONArray("novels");
        File liveDatabase = liveDatabase("Series\nSeries (replay)\n");
        byte[] liveBytes = Files.readAllBytes(liveDatabase.toPath());
        FakeDatabaseOperations operations = new FakeDatabaseOperations(Arrays.asList(
                new FakeRow("Series", null), new FakeRow("Series (replay)", 1L)));

        try (ReplayCopyDatabaseSnapshot snapshot = ReplayCopyDatabaseSnapshot.create(
                liveDatabase, operations)) {
            assertEquals(1, jsonRows.length());
            assertEquals("Series", jsonRows.getJSONObject(0).getString("title"));
            assertEquals("Series\n", read(snapshot.databaseFile()));
            assertTrue(snapshot.databaseFile().getName().startsWith(
                    ReplayCopyDatabaseSnapshot.DATABASE_PREFIX));
        }

        assertArrayEquals(liveBytes, Files.readAllBytes(liveDatabase.toPath()));
    }

    @Test
    public void snapshotPreparationFailureNeverStartsUploadAndCleansPartialFiles() throws Exception {
        File liveDatabase = liveDatabase("canonical\ncopy\n");
        FakeDatabaseOperations operations = new FakeDatabaseOperations(Arrays.asList(
                new FakeRow("canonical", null), new FakeRow("copy", 1L)));
        operations.throwOnDelete = true;
        AtomicInteger uploadCalls = new AtomicInteger();

        try {
            ReplayCopyDatabaseSnapshot.prepareAndTransfer(liveDatabase, operations,
                    snapshot -> uploadCalls.incrementAndGet());
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("snapshot filtering failed"));
            File[] remaining = liveDatabase.getParentFile().listFiles();
            assertEquals(1, remaining.length);
            assertEquals(liveDatabase, remaining[0]);
            assertTrue(operations.events.contains("delete"));
            assertFalse(operations.events.contains("checkpoint"));
            assertEquals(0, uploadCalls.get());
            return;
        }
        fail("Snapshot creation should fail when row filtering fails");
    }

    @Test
    public void snapshotHandleDeletesOnlyItsDatabaseAndOwnedSidecars() throws Exception {
        File liveDatabase = liveDatabase("canonical\n");
        ReplayCopyDatabaseSnapshot snapshot = ReplayCopyDatabaseSnapshot.create(liveDatabase,
                new FakeDatabaseOperations(Arrays.asList(new FakeRow("canonical", null))));
        File snapshotFile = snapshot.databaseFile();
        File wal = new File(snapshotFile.getAbsolutePath() + "-wal");
        File shm = new File(snapshotFile.getAbsolutePath() + "-shm");
        File journal = new File(snapshotFile.getAbsolutePath() + "-journal");
        File unrelated = new File(liveDatabase.getParentFile(), "keep.txt");
        assertTrue(wal.createNewFile());
        assertTrue(shm.createNewFile());
        assertTrue(journal.createNewFile());
        assertTrue(unrelated.createNewFile());

        snapshot.close();

        assertFalse(snapshotFile.exists());
        assertFalse(wal.exists());
        assertFalse(shm.exists());
        assertFalse(journal.exists());
        assertTrue(liveDatabase.exists());
        assertTrue(unrelated.exists());
    }

    @Test
    public void snapshotUsesUniqueSiblingDatabaseFileWithRequiredName() throws Exception {
        File liveDatabase = liveDatabase("canonical\n");
        FakeDatabaseOperations operations = new FakeDatabaseOperations(
                Arrays.asList(new FakeRow("canonical", null)));

        try (ReplayCopyDatabaseSnapshot first = ReplayCopyDatabaseSnapshot.create(
                    liveDatabase, operations);
             ReplayCopyDatabaseSnapshot second = ReplayCopyDatabaseSnapshot.create(
                    liveDatabase, operations)) {
            assertTrue(first.databaseFile().getName().startsWith(
                    ReplayCopyDatabaseSnapshot.DATABASE_PREFIX));
            assertTrue(first.databaseFile().getName().endsWith(
                    ReplayCopyDatabaseSnapshot.DATABASE_SUFFIX));
            assertEquals(liveDatabase.getParentFile(), first.databaseFile().getParentFile());
            assertFalse(first.databaseFile().equals(second.databaseFile()));
        }
    }

    @Test
    public void snapshotEnablesForeignKeysAndFiltersInsideVerifiedCheckpointedTransaction()
            throws Exception {
        File liveDatabase = liveDatabase("canonical\ncopy\n");
        FakeDatabaseOperations operations = new FakeDatabaseOperations(Arrays.asList(
                new FakeRow("canonical", null), new FakeRow("copy", 2L)));

        try (ReplayCopyDatabaseSnapshot ignored = ReplayCopyDatabaseSnapshot.create(
                liveDatabase, operations)) {
            assertEquals(Arrays.asList("open", "foreignKeys", "begin", "delete", "commit",
                    "end", "checkReplay", "integrity", "checkpoint", "close"),
                    operations.events);
            assertFalse(operations.hasReplayCopies());
        }
    }

    @Test
    public void snapshotFailureLeavesLiveDatabaseBytesUnchanged() throws Exception {
        File liveDatabase = liveDatabase("live database bytes\n");
        byte[] before = Files.readAllBytes(liveDatabase.toPath());
        FakeDatabaseOperations operations = new FakeDatabaseOperations(Arrays.asList(
                new FakeRow("canonical", null), new FakeRow("copy", 2L)));
        operations.integrityOk = false;

        try {
            ReplayCopyDatabaseSnapshot.create(liveDatabase, operations);
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("integrity check failed"));
            assertArrayEquals(before, Files.readAllBytes(liveDatabase.toPath()));
            assertEquals(1, liveDatabase.getParentFile().listFiles().length);
            return;
        }
        fail("Snapshot creation should fail when its integrity check fails");
    }

    private File liveDatabase(String contents) throws IOException {
        File file = temporaryFolder.newFile();
        write(file, contents);
        return file;
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static void write(File file, String contents) throws IOException {
        try (FileOutputStream output = new FileOutputStream(file, false)) {
            output.write(contents.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Novel novel(String title, Long replayParentId) {
        Novel novel = new Novel(title, "https://example.test/novel");
        novel.setReplayOfNovelId(replayParentId);
        return novel;
    }

    private static final class FakeRow {
        private final String title;
        private final Long parentId;

        FakeRow(String title, Long parentId) {
            this.title = title;
            this.parentId = parentId;
        }
    }

    private static final class FakeDatabaseOperations
            implements ReplayCopyDatabaseSnapshot.DatabaseOperations {
        private final List<FakeRow> rows;
        private final List<String> events = new ArrayList<>();
        private boolean throwOnDelete;
        private boolean integrityOk = true;

        FakeDatabaseOperations(List<FakeRow> rows) {
            this.rows = new ArrayList<>(rows);
        }

        @Override
        public ReplayCopyDatabaseSnapshot.DatabaseSession open(File databaseFile) {
            events.add("open");
            return new ReplayCopyDatabaseSnapshot.DatabaseSession() {
                @Override
                public void enableForeignKeys() {
                    events.add("foreignKeys");
                }

                @Override
                public void beginTransaction() {
                    events.add("begin");
                }

                @Override
                public void deleteReplayCopies() throws Exception {
                    events.add("delete");
                    if (throwOnDelete) throw new IOException("snapshot filtering failed");
                    Iterator<FakeRow> iterator = rows.iterator();
                    while (iterator.hasNext()) {
                        if (iterator.next().parentId != null) iterator.remove();
                    }
                    writeRows(databaseFile);
                }

                @Override
                public void markTransactionSuccessful() {
                    events.add("commit");
                }

                @Override
                public void endTransaction() {
                    events.add("end");
                }

                @Override
                public boolean hasReplayCopies() {
                    events.add("checkReplay");
                    for (FakeRow row : rows) {
                        if (row.parentId != null) return true;
                    }
                    return false;
                }

                @Override
                public boolean integrityCheckOk() {
                    events.add("integrity");
                    return integrityOk;
                }

                @Override
                public void checkpoint() throws IOException {
                    events.add("checkpoint");
                    writeRows(databaseFile);
                }

                @Override
                public void close() {
                    events.add("close");
                }

                private void writeRows(File file) throws IOException {
                    StringBuilder content = new StringBuilder();
                    for (FakeRow row : rows) content.append(row.title).append('\n');
                    ReplayCopyDatabaseSnapshotTest.write(file, content.toString());
                }
            };
        }

        private boolean hasReplayCopies() {
            for (FakeRow row : rows) {
                if (row.parentId != null) return true;
            }
            return false;
        }
    }
}
