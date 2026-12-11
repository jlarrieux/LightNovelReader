package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

public class ReaderChapterHandoffTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void acceptsOnlyTheCurrentGenerationAndSourcePair() throws Exception {
        ReaderChapterHandoff handoff = new ReaderChapterHandoff();
        long firstGeneration = handoff.beginLoad("source-one");
        assertTrue(handoff.setNextChapter(firstGeneration, "source-one", "next-one"));
        NextChapterCandidate candidate = candidate("source-one", "next-one");
        assertFalse(handoff.acceptCandidate(firstGeneration,
                candidate("source-one", "different-next")));
        long secondGeneration = handoff.beginLoad("source-two");
        assertTrue(handoff.setNextChapter(secondGeneration, "source-two", "next-two"));

        assertFalse(handoff.acceptCandidate(firstGeneration, candidate));
        assertNull(handoff.pendingCandidate());
    }

    @Test
    public void retainsOneCandidateUntilServiceDeliveryCompletes() throws Exception {
        ReaderChapterHandoff handoff = new ReaderChapterHandoff();
        long generation = handoff.beginLoad("source");
        handoff.setNextChapter(generation, "source", "next");
        NextChapterCandidate candidate = candidate("source", "next");

        assertTrue(handoff.acceptCandidate(generation, candidate));
        assertSame(candidate, handoff.pendingCandidate());
        assertEquals("Novel - host", candidate.parsedTitleAndHost);
        assertEquals("Chapter", candidate.chapterTitle);
        assertEquals("previous", candidate.previousNeighborUrl);
        assertEquals("following", candidate.nextNeighborUrl);
        assertEquals("Novel", candidate.notificationTitle);
        assertEquals("next", candidate.notificationText);
        assertEquals(generation, handoff.pendingGeneration());
        handoff.completeDelivery(candidate);
        assertNull(handoff.pendingCandidate());
    }

    @Test
    public void newLoadDiscardsPendingCandidate() throws Exception {
        ReaderChapterHandoff handoff = new ReaderChapterHandoff();
        long generation = handoff.beginLoad("source");
        handoff.setNextChapter(generation, "source", "next");
        NextChapterCandidate candidate = candidate("source", "next");
        assertTrue(handoff.acceptCandidate(generation, candidate));

        handoff.beginLoad("new-source");

        assertNull(handoff.pendingCandidate());
    }

    @Test
    public void invalidationDiscardsFragmentOwnedCandidate() throws Exception {
        ReaderChapterHandoff handoff = new ReaderChapterHandoff();
        long generation = handoff.beginLoad("source");
        handoff.setNextChapter(generation, "source", "next");
        assertTrue(handoff.acceptCandidate(generation, candidate("source", "next")));

        handoff.invalidate();

        assertNull(handoff.pendingCandidate());
        assertFalse(handoff.isCurrentLoad(generation, "source"));
    }

    private NextChapterCandidate candidate(String sourceUrl, String chapterUrl)
            throws Exception {
        File candidateDir = temporaryFolder.newFolder();
        File cacheDir = new File(candidateDir, "cache");
        File metaFile = new File(candidateDir, "metadata.json");
        AudioCacheManager cacheManager = new AudioCacheManager(cacheDir, metaFile, 1024);
        File input = File.createTempFile("audio-", ".tmp", cacheDir);
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(input)) {
            output.write("audio".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        String key = "key-" + Integer.toHexString(chapterUrl.hashCode());
        cacheManager.storeAudio(key, input);
        AudioCacheManager.CacheSnapshot snapshot = cacheManager.snapshot(key);
        return new NextChapterCandidate(sourceUrl, chapterUrl, key, snapshot,
                "Novel - host", "Chapter", "previous", "following", "Novel", chapterUrl);
    }
}
