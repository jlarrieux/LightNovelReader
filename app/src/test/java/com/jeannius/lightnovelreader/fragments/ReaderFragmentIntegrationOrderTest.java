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
}
