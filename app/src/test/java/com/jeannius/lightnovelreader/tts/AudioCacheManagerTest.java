package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;

public class AudioCacheManagerTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private File cacheDir;
    private File metaFile;

    @Before
    public void setUp() throws Exception {
        cacheDir = tempFolder.newFolder("tts_audio");
        metaFile = new File(tempFolder.getRoot(), "tts_cache_meta.json");
    }

    // ============================================================
    // T1: Constructor / startup scan
    // ============================================================

    @Test
    public void constructor_emptyDir() {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(0, mgr.getTotalSize());
        assertEquals(0, mgr.getEntryCount());
        assertEquals(0, mgr.getOrphanCount());
    }

    @Test
    public void constructor_withExistingMetadata() throws Exception {
        createAudioFile("key1", 100);
        createAudioFile("key2", 200);
        writeMetadata("{\"key1\":{\"size\":100,\"lastAccess\":1000},\"key2\":{\"size\":200,\"lastAccess\":2000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(300, mgr.getTotalSize());
        assertEquals(2, mgr.getEntryCount());
        assertEquals(0, mgr.getOrphanCount());
    }

    @Test
    public void constructor_withCorruptMetadata() throws Exception {
        createAudioFile("key1", 100);
        writeMetadata("not valid json{{{");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(100, mgr.getTotalSize());
        assertEquals(0, mgr.getEntryCount());
        assertEquals(1, mgr.getOrphanCount());
    }

    @Test
    public void constructor_withOrphanFiles() throws Exception {
        createAudioFile("orphan1", 150);
        createAudioFile("orphan2", 250);

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(400, mgr.getTotalSize());
        assertEquals(0, mgr.getEntryCount());
        assertEquals(2, mgr.getOrphanCount());
    }

    @Test
    public void constructor_withStaleMetadata() throws Exception {
        createAudioFile("exists", 100);
        writeMetadata("{\"exists\":{\"size\":100,\"lastAccess\":1000},\"gone\":{\"size\":200,\"lastAccess\":2000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(100, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void constructor_filesystemSizeIsGroundTruth() throws Exception {
        createAudioFile("key1", 500);
        writeMetadata("{\"key1\":{\"size\":100,\"lastAccess\":1000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(500, mgr.getTotalSize());
    }

    @Test
    public void constructor_evictsWhenOverLimit() throws Exception {
        createAudioFile("old", 600);
        createAudioFile("new", 600);
        writeMetadata("{\"old\":{\"size\":600,\"lastAccess\":1000},\"new\":{\"size\":600,\"lastAccess\":2000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 800);
        assertTrue(mgr.getTotalSize() <= 800);
        assertFalse(new File(cacheDir, "old.opus").exists());
        assertTrue(new File(cacheDir, "new.opus").exists());
    }

    @Test
    public void constructor_evictsOrphansFirst() throws Exception {
        createAudioFile("tracked", 300);
        createAudioFile("orphan", 300);
        writeMetadata("{\"tracked\":{\"size\":300,\"lastAccess\":1000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 400);
        assertTrue(mgr.getTotalSize() <= 400);
        assertTrue(new File(cacheDir, "tracked.opus").exists());
        assertFalse(new File(cacheDir, "orphan.opus").exists());
    }

    @Test
    public void constructor_excludesTmpFiles() throws Exception {
        createAudioFile("valid", 100);
        new File(cacheDir, "partial.opus.tmp").createNewFile();

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(100, mgr.getTotalSize());
        assertEquals(1, mgr.getOrphanCount());
    }

    // ============================================================
    // T2: storeAudio
    // ============================================================

    @Test
    public void storeAudio_newFile() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        File tmp = createTmpFile("newkey", 256);

        File result = mgr.storeAudio("newkey", tmp);
        assertTrue(result.exists());
        assertEquals("newkey.opus", result.getName());
        assertEquals(256, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
        assertTrue(mgr.has("newkey"));
    }

    @Test
    public void storeAudio_overwrite_sizeAccounting() throws Exception {
        createAudioFile("key1", 100);
        writeMetadata("{\"key1\":{\"size\":100,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(100, mgr.getTotalSize());

        File tmp = createTmpFile("key1", 300);
        mgr.storeAudio("key1", tmp);
        assertEquals(300, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void storeAudio_orphanOverwrite() throws Exception {
        createAudioFile("orphan", 200);
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(1, mgr.getOrphanCount());
        assertEquals(200, mgr.getTotalSize());

        File tmp = createTmpFile("orphan", 400);
        mgr.storeAudio("orphan", tmp);
        assertEquals(400, mgr.getTotalSize());
        assertEquals(0, mgr.getOrphanCount());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void storeAudio_triggersEviction() throws Exception {
        createAudioFile("old", 400);
        writeMetadata("{\"old\":{\"size\":400,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 600);

        File tmp = createTmpFile("new", 400);
        mgr.storeAudio("new", tmp);
        assertTrue(mgr.getTotalSize() <= 600);
        assertFalse(new File(cacheDir, "old.opus").exists());
        assertTrue(new File(cacheDir, "new.opus").exists());
    }

    @Test(expected = IOException.class)
    public void storeAudio_renameFailure() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        File nonExistent = new File(tempFolder.getRoot(), "nope.tmp");
        mgr.storeAudio("key", nonExistent);
    }

    // ============================================================
    // T2: has
    // ============================================================

    @Test
    public void has_trackedFile() throws Exception {
        createAudioFile("tracked", 100);
        writeMetadata("{\"tracked\":{\"size\":100,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertTrue(mgr.has("tracked"));
    }

    @Test
    public void has_orphanFile_lazyAdoption() throws Exception {
        createAudioFile("orphan", 100);
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(0, mgr.getEntryCount());
        assertEquals(1, mgr.getOrphanCount());

        assertTrue(mgr.has("orphan"));
        assertEquals(1, mgr.getEntryCount());
        assertEquals(0, mgr.getOrphanCount());
        assertEquals(100, mgr.getTotalSize());
    }

    @Test
    public void has_missingFile() {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertFalse(mgr.has("missing"));
    }

    @Test
    public void has_staleMetadata_cleansUp() throws Exception {
        writeMetadata("{\"gone\":{\"size\":100,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(0, mgr.getEntryCount());
        assertFalse(mgr.has("gone"));
    }

    @Test
    public void has_postStartupDiscovery() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(0, mgr.getTotalSize());

        createAudioFile("external", 150);
        assertTrue(mgr.has("external"));
        assertEquals(150, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void has_noDoubleCountOnLazyAdoption() throws Exception {
        createAudioFile("orphan", 200);
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(200, mgr.getTotalSize());

        assertTrue(mgr.has("orphan"));
        assertEquals(200, mgr.getTotalSize());
    }

    @Test
    public void removeAudio_trackedEntryUpdatesFileAccountingAndMetadataOnce() throws Exception {
        createAudioFile("remove", 100);
        createAudioFile("keep", 75);
        writeMetadata("{\"remove\":{\"size\":100,\"lastAccess\":1000},"
                + "\"keep\":{\"size\":75,\"lastAccess\":2000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);

        assertTrue(mgr.removeAudio("remove"));

        assertFalse(new File(cacheDir, "remove.opus").exists());
        assertTrue(new File(cacheDir, "keep.opus").exists());
        assertEquals(75, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
        assertEquals(0, mgr.getOrphanCount());
        String metadata = new String(java.nio.file.Files.readAllBytes(metaFile.toPath()),
                StandardCharsets.UTF_8);
        assertFalse(metadata.contains("remove"));
        assertTrue(metadata.contains("keep"));

        assertFalse(mgr.removeAudio("remove"));
        assertEquals(75, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void removeAudio_orphanEntryUpdatesOrphanAccountingAndMetadata() throws Exception {
        createAudioFile("orphan", 120);
        createAudioFile("tracked", 80);
        writeMetadata("{\"tracked\":{\"size\":80,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(1, mgr.getOrphanCount());

        assertTrue(mgr.removeAudio("orphan"));

        assertFalse(new File(cacheDir, "orphan.opus").exists());
        assertTrue(new File(cacheDir, "tracked.opus").exists());
        assertEquals(80, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
        assertEquals(0, mgr.getOrphanCount());
        String metadata = new String(java.nio.file.Files.readAllBytes(metaFile.toPath()),
                StandardCharsets.UTF_8);
        assertTrue(metadata.contains("tracked"));
        assertFalse(metadata.contains("orphan"));
    }

    @Test
    public void removeAudioIfCurrent_removesMatchingCacheRevision() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        AudioCacheManager.StoredAudio stored = mgr.storeAudioWithRevision(
                "revision", writeTempAudio("first-audio"));

        assertTrue(mgr.removeAudioIfCurrent("revision", stored.revision));

        assertFalse(stored.file.exists());
        assertEquals(0, mgr.getTotalSize());
        assertEquals(0, mgr.getEntryCount());
    }

    @Test
    public void removeAudioIfCurrent_keepsNewerSameKeyRevision() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        AudioCacheManager.StoredAudio older = mgr.storeAudioWithRevision(
                "revision", writeTempAudio("older-audio"));
        AudioCacheManager.StoredAudio newer = mgr.storeAudioWithRevision(
                "revision", writeTempAudio("newer-audio"));

        assertFalse(mgr.removeAudioIfCurrent("revision", older.revision));

        assertArrayEquals("newer-audio".getBytes(StandardCharsets.UTF_8),
                java.nio.file.Files.readAllBytes(newer.file.toPath()));
        assertTrue(mgr.removeAudioIfCurrent("revision", newer.revision));
        assertFalse(newer.file.exists());
        assertEquals(0, mgr.getTotalSize());
    }

    // ============================================================
    // T2: touchAccess
    // ============================================================

    @Test
    public void touchAccess_trackedEntry() throws Exception {
        createAudioFile("key", 100);
        writeMetadata("{\"key\":{\"size\":100,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.touchAccess("key");
    }

    @Test
    public void touchAccess_unknownKey_noOp() {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.touchAccess("unknown");
        assertEquals(0, mgr.getEntryCount());
    }

    // ============================================================
    // T1: eviction
    // ============================================================

    @Test
    public void evict_orphansFirstThenLRU() throws Exception {
        createAudioFile("orphan", 200);
        createAudioFile("old", 200);
        createAudioFile("new", 200);
        writeMetadata("{\"old\":{\"size\":200,\"lastAccess\":1000},\"new\":{\"size\":200,\"lastAccess\":2000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 400);
        assertFalse(new File(cacheDir, "orphan.opus").exists());
        assertTrue(mgr.getTotalSize() <= 400);
    }

    @Test
    public void evict_stopsWhenUnderLimit() throws Exception {
        createAudioFile("a", 100);
        createAudioFile("b", 100);
        createAudioFile("c", 100);
        writeMetadata("{\"a\":{\"size\":100,\"lastAccess\":1000},\"b\":{\"size\":100,\"lastAccess\":2000},\"c\":{\"size\":100,\"lastAccess\":3000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 250);
        assertTrue(mgr.getTotalSize() <= 250);
        assertTrue(mgr.getEntryCount() >= 2);
    }

    // ============================================================
    // T3: onTrimMemory
    // ============================================================

    @Test
    public void onTrimMemory_belowThreshold_noOp() throws Exception {
        createAudioFile("key", 100);
        writeMetadata("{\"key\":{\"size\":100,\"lastAccess\":1000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);

        mgr.onTrimMemory(5);
        assertEquals(1, mgr.getEntryCount());
        assertTrue(new File(cacheDir, "key.opus").exists());
    }

    @Test
    public void onTrimMemory_evictsOrphansAndTracked() throws Exception {
        createAudioFile("orphan", 100);
        createAudioFile("old", 100);
        createAudioFile("mid", 100);
        createAudioFile("new", 100);
        writeMetadata("{\"old\":{\"size\":100,\"lastAccess\":1000},\"mid\":{\"size\":100,\"lastAccess\":2000},\"new\":{\"size\":100,\"lastAccess\":3000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 10000);
        assertEquals(1, mgr.getOrphanCount());
        assertEquals(3, mgr.getEntryCount());

        mgr.onTrimMemory(10);
        assertFalse(new File(cacheDir, "orphan.opus").exists());
        assertEquals(0, mgr.getOrphanCount());
        assertTrue(mgr.getEntryCount() < 3);
    }

    @Test
    public void onTrimMemory_trimCountCeil() throws Exception {
        for (int i = 0; i < 4; i++) {
            createAudioFile("k" + i, 10);
        }
        writeMetadata("{\"k0\":{\"size\":10,\"lastAccess\":1000},\"k1\":{\"size\":10,\"lastAccess\":2000},\"k2\":{\"size\":10,\"lastAccess\":3000},\"k3\":{\"size\":10,\"lastAccess\":4000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 10000);
        assertEquals(4, mgr.getEntryCount());

        mgr.onTrimMemory(10);
        assertEquals(3, mgr.getEntryCount());
    }

    @Test
    public void onTrimMemory_singleEntry_evictsOne() throws Exception {
        createAudioFile("only", 10);
        writeMetadata("{\"only\":{\"size\":10,\"lastAccess\":1000}}");

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 10000);
        assertEquals(1, mgr.getEntryCount());

        mgr.onTrimMemory(10);
        assertEquals(0, mgr.getEntryCount());
    }

    @Test
    public void onTrimMemory_orphansOnly() throws Exception {
        createAudioFile("orphan1", 100);
        createAudioFile("orphan2", 100);

        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 10000);
        assertEquals(0, mgr.getEntryCount());
        assertEquals(2, mgr.getOrphanCount());

        mgr.onTrimMemory(10);
        assertEquals(0, mgr.getOrphanCount());
    }

    // ============================================================
    // T2: metadata-write failure paths
    // ============================================================

    @Test
    public void storeAudio_inMemoryStateCorrectAfterStore() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        File tmp = createTmpFile("key1", 100);
        File result = mgr.storeAudio("key1", tmp);
        assertTrue(result.exists());
        assertEquals(100, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void has_staleOrphan_cleanedUp() throws Exception {
        createAudioFile("ghost", 100);
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertEquals(1, mgr.getOrphanCount());

        new File(cacheDir, "ghost.opus").delete();
        assertFalse(mgr.has("ghost"));
        assertEquals(0, mgr.getOrphanCount());
        assertEquals(0, mgr.getTotalSize());
    }

    @Test
    public void storeAudio_metadataWriteFailure_inMemoryStillCorrect() throws Exception {
        File badMetaFile = new File("/dev/null/impossible/tts_cache_meta.json");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, badMetaFile, 1024);
        File tmp = createTmpFile("key1", 100);
        File result = mgr.storeAudio("key1", tmp);
        assertTrue(result.exists());
        assertEquals(100, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void has_lazyAdoption_metadataWriteFailure_returnsTrue() throws Exception {
        createAudioFile("orphan", 100);
        File badMetaFile = new File("/dev/null/impossible/tts_cache_meta.json");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, badMetaFile, 1024);
        assertTrue(mgr.has("orphan"));
        assertEquals(1, mgr.getEntryCount());
        assertEquals(0, mgr.getOrphanCount());
    }

    @Test
    public void touchAccess_metadataWriteFailure_noException() throws Exception {
        createAudioFile("key", 100);
        File badMetaFile = new File("/dev/null/impossible/tts_cache_meta.json");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, badMetaFile, 1024);
        mgr.has("key");
        mgr.touchAccess("key");
        assertEquals(1, mgr.getEntryCount());
    }

    // ============================================================
    // T3: edge cases
    // ============================================================

    @Test
    public void onTrimMemory_emptyCache_noOp() {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.onTrimMemory(10);
        assertEquals(0, mgr.getEntryCount());
    }

    @Test
    public void onTrimMemory_fiveEntries_evictsTwo() throws Exception {
        for (int i = 0; i < 5; i++) {
            createAudioFile("k" + i, 10);
        }
        writeMetadata("{\"k0\":{\"size\":10,\"lastAccess\":1000},\"k1\":{\"size\":10,\"lastAccess\":2000},\"k2\":{\"size\":10,\"lastAccess\":3000},\"k3\":{\"size\":10,\"lastAccess\":4000},\"k4\":{\"size\":10,\"lastAccess\":5000}}");
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 10000);
        assertEquals(5, mgr.getEntryCount());

        mgr.onTrimMemory(10);
        assertEquals(3, mgr.getEntryCount());
    }

    @Test
    public void startupAndSuccessfulWritesUseFreshGenerationTokens() throws Exception {
        createAudioFile("legacy", 4);
        AudioCacheManager firstManager = new AudioCacheManager(cacheDir, metaFile, 1024);
        AudioCacheManager.CacheSnapshot discovered = firstManager.snapshot("legacy");
        assertNotNull(discovered.token);
        assertEquals(4, discovered.size);
        assertEquals(discovered.token, firstManager.snapshot("legacy").token);

        AudioCacheManager.StoredAudio stored = firstManager.storeAudioWithRevision(
                "legacy", writeTempAudio("replacement"));
        AudioCacheManager.CacheSnapshot replaced = firstManager.snapshot("legacy");
        assertNotSame(discovered.token, replaced.token);
        assertEquals(stored.revision, replaced.token);

        AudioCacheManager restarted = new AudioCacheManager(cacheDir, metaFile, 1024);
        assertNotSame(replaced.token, restarted.snapshot("legacy").token);
    }

    @Test
    public void removedOrEvictedKeysCannotReuseGenerationTokens() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("first"));
        AudioCacheManager.CacheRevision first = mgr.snapshot("key").token;
        assertTrue(mgr.removeAudio("key"));

        mgr.storeAudio("key", writeTempAudio("after-remove"));
        AudioCacheManager.CacheRevision afterRemove = mgr.snapshot("key").token;
        assertNotSame(first, afterRemove);
        mgr.onTrimMemory(10);
        assertFalse(mgr.has("key"));

        mgr.storeAudio("key", writeTempAudio("after-eviction"));
        assertNotSame(afterRemove, mgr.snapshot("key").token);
    }

    @Test
    public void replacementRequiresMatchingTokenAndFileFacts() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("original"));
        AudioCacheManager.CacheSnapshot captured = mgr.snapshot("key");
        Files.write(captured.file.toPath(), "external-change".getBytes(StandardCharsets.UTF_8));
        assertTrue(captured.file.setLastModified(captured.lastModified + 5000));

        AudioCacheManager.ReplacementResult stale = mgr.replaceIfCurrent(
                captured, writeTempAudio("must-not-replace"));

        assertFalse(stale.committed);
        assertNotNull(stale.snapshot);
        assertArrayEquals("external-change".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(captured.file.toPath()));

        AudioCacheManager.CacheSnapshot current = mgr.snapshot("key");
        File temp = writeTempAudio("new-valid-audio");
        AudioCacheManager.ReplacementResult committed = mgr.replaceIfCurrent(current, temp);
        assertTrue(committed.committed);
        assertArrayEquals("new-valid-audio".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(captured.file.toPath()));
    }

    @Test
    public void replacementUpdatesMetadataOnlyAfterAtomicRename() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("old"));
        AudioCacheManager.CacheSnapshot captured = mgr.snapshot("key");
        long previousSize = mgr.getTotalSize();
        File replacement = writeTempAudio("new replacement audio");
        mgr.beforeReplacementRenameForTesting = () -> {
            try {
                assertArrayEquals("old".getBytes(StandardCharsets.UTF_8),
                        Files.readAllBytes(captured.file.toPath()));
                assertEquals(previousSize, mgr.getTotalSize());
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        };

        AudioCacheManager.ReplacementResult result = mgr.replaceIfCurrent(captured, replacement);

        assertTrue(result.committed);
        assertFalse(replacement.exists());
        assertArrayEquals("new replacement audio".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(captured.file.toPath()));
        assertEquals("new replacement audio".length(), mgr.getTotalSize());
        assertNotSame(captured.token, result.snapshot.token);
    }

    @Test
    public void evictionRechecksLoadedKeyImmediatelyBeforeDelete() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("loaded", writeTempAudio("loaded-bytes"));
        AudioCacheManager.CacheSnapshot before = mgr.snapshot("loaded");
        mgr.beforeEvictionDeleteForTesting = () -> assertNotNull(mgr.markLoaded("loaded"));

        mgr.onTrimMemory(10);

        assertTrue(before.file.exists());
        assertEquals(before.token, mgr.snapshot("loaded").token);
        assertEquals(before.size, mgr.getTotalSize());
        assertEquals(1, mgr.getEntryCount());
    }

    @Test
    public void evictionSkipsCandidateAfterGenerationChanges() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("candidate", writeTempAudio("old-candidate"));
        mgr.storeAudio("other", writeTempAudio("other-entry"));
        File candidateFile = new File(cacheDir, "candidate.opus");
        mgr.beforeEvictionDeleteForTesting = () -> {
            try {
                mgr.beforeEvictionDeleteForTesting = null;
                mgr.storeAudio("candidate", writeTempAudio("replacement-candidate"));
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        };

        mgr.onTrimMemory(10);

        assertTrue(candidateFile.exists());
        assertArrayEquals("replacement-candidate".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(candidateFile.toPath()));
        assertFalse(new File(cacheDir, "other.opus").exists());
    }

    @Test
    public void loadedKeySerializesReplacementWithPlaybackInstall() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("old"));
        AudioCacheManager.CacheSnapshot captured = mgr.snapshot("key");
        CountDownLatch renameReached = new CountDownLatch(1);
        CountDownLatch allowRename = new CountDownLatch(1);
        mgr.beforeReplacementRenameForTesting = () -> {
            renameReached.countDown();
            try {
                assertTrue(allowRename.await(5, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError(error);
            }
        };
        final AudioCacheManager.ReplacementResult[] replacement =
                new AudioCacheManager.ReplacementResult[1];
        final AudioCacheManager.CacheSnapshot[] installed =
                new AudioCacheManager.CacheSnapshot[1];
        Thread replaceThread = new Thread(() -> {
            try {
                replacement[0] = mgr.replaceIfCurrent(captured, writeTempAudio("new"));
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        });
        replaceThread.start();
        assertTrue(renameReached.await(5, java.util.concurrent.TimeUnit.SECONDS));
        Thread installThread = new Thread(() -> installed[0] = mgr.markLoaded("key"));
        installThread.start();
        allowRename.countDown();
        replaceThread.join(5000);
        installThread.join(5000);

        assertFalse(replaceThread.isAlive());
        assertFalse(installThread.isAlive());
        assertTrue(replacement[0].committed);
        assertNotNull(installed[0]);
        assertEquals(replacement[0].snapshot.token, installed[0].token);
        assertArrayEquals("new".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(installed[0].file.toPath()));
    }

    @Test
    public void removeLoadedKeyIsRefusedThenSucceedsAfterRelease() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("audio"));
        AudioCacheManager.CacheSnapshot loaded = mgr.markLoaded("key");

        assertFalse(mgr.removeAudio("key"));
        assertFalse(mgr.removeAudioIfCurrent("key", loaded.token));
        assertTrue(loaded.file.exists());
        assertEquals(loaded.token, mgr.snapshot("key").token);
        assertEquals(loaded.size, mgr.getTotalSize());

        mgr.clearLoadedKey("key");
        assertTrue(mgr.removeAudio("key"));
        assertFalse(loaded.file.exists());
        assertNull(mgr.snapshot("key"));
    }

    @Test
    public void markLoadedIfCurrentProtectsTheConfirmedSnapshot() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("confirmed-audio"));
        AudioCacheManager.CacheSnapshot confirmed = mgr.snapshot("key");

        assertTrue(mgr.markLoadedIfCurrent(confirmed));
        assertTrue(mgr.isLoaded("key"));
        assertFalse(mgr.removeAudio("key"));
        assertTrue(confirmed.file.exists());
    }

    @Test
    public void markLoadedIfCurrentRejectsSameKeyReplacement() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("before"));
        AudioCacheManager.CacheSnapshot confirmed = mgr.snapshot("key");
        mgr.storeAudio("key", writeTempAudio("replacement"));

        assertFalse(mgr.markLoadedIfCurrent(confirmed));
        assertFalse(mgr.isLoaded("key"));
        assertArrayEquals("replacement".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(new File(cacheDir, "key.opus").toPath()));
    }

    @Test
    public void markLoadedIfCurrentRejectsMissingFile() throws Exception {
        AudioCacheManager mgr = new AudioCacheManager(cacheDir, metaFile, 1024);
        mgr.storeAudio("key", writeTempAudio("audio"));
        AudioCacheManager.CacheSnapshot confirmed = mgr.snapshot("key");
        assertTrue(confirmed.file.delete());

        assertFalse(mgr.markLoadedIfCurrent(confirmed));
        assertFalse(mgr.isLoaded("key"));
    }

    // ============================================================
    // Helpers
    // ============================================================

    private void createAudioFile(String key, int sizeBytes) throws IOException {
        File file = new File(cacheDir, key + ".opus");
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(new byte[sizeBytes]);
        }
    }

    private File createTmpFile(String key, int sizeBytes) throws IOException {
        File file = new File(cacheDir, key + ".opus.tmp");
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(new byte[sizeBytes]);
        }
        return file;
    }

    private File writeTempAudio(String content) throws IOException {
        File file = File.createTempFile("cache-audio-", ".tmp", cacheDir);
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private void writeMetadata(String json) throws IOException {
        try (FileWriter writer = new FileWriter(metaFile)) {
            writer.write(json);
        }
    }
}
