package com.jeannius.lightnovelreader.fragments;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Verifies T3 integration ordering by statically analyzing the ReaderFragment source.
 * The spec requires: prefetch → sync → loadNotesForCurrentNovel (notes restoration).
 */
public class ReaderFragmentIntegrationOrderTest {

    @Test
    public void syncPosition_calledAfterPrefetch_andBeforeNotesRestoration() throws IOException {
        Path sourcePath = Paths.get("src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java");
        String source = new String(Files.readAllBytes(sourcePath));

        int prefetchIdx = source.indexOf("prefetcher.prefetch(");
        int syncIdx = source.indexOf("syncClient.syncPosition(");
        int notesIdx = source.indexOf("loadNotesForCurrentNovel(", syncIdx > 0 ? syncIdx : 0);

        assertTrue("prefetcher.prefetch() should exist in source", prefetchIdx > 0);
        assertTrue("syncClient.syncPosition() should exist in source", syncIdx > 0);
        assertTrue("loadNotesForCurrentNovel() should exist after syncPosition in source", notesIdx > 0);

        assertTrue("syncPosition must come after prefetch in source order",
                syncIdx > prefetchIdx);
        assertTrue("loadNotesForCurrentNovel must come after syncPosition in source order",
                notesIdx > syncIdx);
    }

    @Test
    public void playNotReadyResultUsesCacheFirstLookupAndSkipsSpinnerAndFallback() throws IOException {
        Path sourcePath = Paths.get("src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java");
        String source = new String(Files.readAllBytes(sourcePath));
        int flowStart = source.indexOf("private void initiateTtsProviderFlow()");
        int flowEnd = source.indexOf("private void updateTtsStatusDisplay(", flowStart);
        assertTrue("play provider flow should exist", flowStart >= 0);
        assertTrue("play provider flow should end before queue status rendering", flowEnd > flowStart);
        String flow = source.substring(flowStart, flowEnd);

        int cacheCheck = flow.indexOf("cacheManager.has(cacheKey)");
        int lookup = flow.indexOf("client.fetchPrerenderedAudio(text, chapterUrl)");
        int cancellation = flow.indexOf("cause instanceof CancellationException");
        int notReady = flow.indexOf("cause instanceof TtsJobClient.TtsNotReadyException");
        int notReadyMessage = flow.indexOf("toastUser(\"not ready yet\")", notReady);
        int fallback = flow.indexOf("ttsProviderManager.suggestFallback(");

        assertTrue("cached Play audio must be checked before any remote lookup", cacheCheck >= 0);
        assertTrue("Play must use only the pre-render lookup", lookup > cacheCheck);
        assertTrue("cancellation must not be turned into a provider prompt", cancellation > lookup);
        assertTrue("typed not-ready must be handled", notReady > lookup);
        assertTrue("not-ready must show the exact plain message", notReadyMessage > notReady);
        assertTrue("unexpected errors retain fallback behavior", fallback > notReadyMessage);
        assertFalse("Play not-ready handling must not show queue status", flow.contains("Queued for when online"));
        assertFalse("Play must not call the old submission flow", flow.contains("submitAndPoll"));
        assertFalse("Play must not show a spinner while looking up audio", flow.contains("View.VISIBLE"));
    }
}
