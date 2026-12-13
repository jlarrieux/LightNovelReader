package com.jeannius.lightnovelreader.reader;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReaderSessionTest {

    @Test
    public void waitsUntilServiceBindingClearsCopyCandidateBeforeLoading() {
        ReaderSession copy = ReaderSession.replayCopy(12L);
        ReaderSession canonical = ReaderSession.canonical();

        assertFalse(copy.shouldLoadCopyAfterCandidateClear(false, true));
        assertFalse(copy.shouldLoadCopyAfterCandidateClear(true, true));
        assertTrue(copy.shouldLoadCopyAfterCandidateClear(true, false));
        assertFalse(canonical.shouldLoadCopyAfterCandidateClear(true, false));
    }

    @Test
    public void rejectsCopyPrefetchCandidatesAndDelivery() {
        ReaderSession copy = ReaderSession.replayCopy(12L);
        ReaderSession canonical = ReaderSession.canonical();

        assertTrue(copy.shouldAcceptPrefetchedCandidate(12L));
        assertFalse(copy.shouldAcceptPrefetchedCandidate(0L));
        assertFalse(copy.shouldAcceptPrefetchedCandidate(13L));
        assertTrue(copy.shouldDeliverPrefetchedCandidate(true, 12L, 12L));
        assertFalse(copy.shouldDeliverPrefetchedCandidate(true, 0L, 12L));
        assertFalse(copy.shouldDeliverPrefetchedCandidate(true, 13L, 12L));
        assertFalse(copy.shouldDeliverPrefetchedCandidate(true, 12L, 13L));
        assertFalse(copy.shouldDeliverPrefetchedCandidate(true, 12L, null));
        assertFalse(copy.shouldDeliverPrefetchedCandidate(false, 12L, 12L));
        assertTrue(canonical.shouldAcceptPrefetchedCandidate(0L));
        assertFalse(canonical.shouldAcceptPrefetchedCandidate(12L));
        assertTrue(canonical.shouldDeliverPrefetchedCandidate(true, 0L, 0L));
        assertFalse(canonical.shouldDeliverPrefetchedCandidate(true, 0L, 12L));
    }

    @Test
    public void routesPositionWritesToOnlyTheMatchingSessionWriter() {
        ReaderSession copy = ReaderSession.replayCopy(12L);
        ReaderSession canonical = ReaderSession.canonical();

        assertFalse(copy.shouldSaveCanonicalPosition());
        assertTrue(copy.shouldSaveCopyPosition(true));
        assertFalse(copy.shouldSaveCopyPosition(false));
        assertTrue(canonical.shouldSaveCanonicalPosition());
        assertFalse(canonical.shouldSaveCopyPosition(true));
    }

    @Test
    public void manualPlaybackRemainsAvailableWithoutCandidateHandoff() {
        ReaderSession copy = ReaderSession.replayCopy(12L);

        assertFalse(copy.shouldAcceptPrefetchedCandidate(0L));
        assertTrue(copy.shouldStartManualPlayback(true));
        assertFalse(copy.shouldStartManualPlayback(false));
    }

    @Test
    public void identifiesOnlyPositiveCopyRowIds() {
        ReaderSession copy = ReaderSession.replayCopy(12L);
        ReaderSession canonical = ReaderSession.canonical();

        assertTrue(ReaderSession.hasReplayCopyId(12L));
        assertFalse(ReaderSession.hasReplayCopyId(0L));
        assertFalse(ReaderSession.hasReplayCopyId(-1L));
        assertEquals(12L, copy.getReplayCopyId());
        assertTrue(copy.shouldRestoreReplayRow(12L));
        assertFalse(copy.shouldRestoreReplayRow(13L));
        assertFalse(canonical.shouldRestoreReplayRow(12L));
        assertTrue(copy.shouldUseReplayRowForRestore("chapter-1", "chapter-2",
                12L, 12L, 100L, 101L));
        assertFalse(copy.shouldUseReplayRowForRestore("chapter-2", "chapter-1",
                12L, 12L, 101L, 100L));
        assertFalse(copy.shouldUseReplayRowForRestore("chapter-1", "chapter-2",
                13L, 12L, 100L, 101L));
        assertTrue(copy.shouldUseRestoredReplayPosition("chapter-2", "chapter-1",
                12L, 12L, 101L, 100L));
        assertFalse(copy.shouldUseRestoredReplayPosition("chapter-1", "chapter-2",
                12L, 12L, 100L, 101L));
        assertFalse(copy.shouldUseRestoredReplayPosition("chapter-2", "chapter-1",
                13L, 12L, 101L, 100L));
        assertEquals("https://example.test/start",
                copy.selectInitialUrl("", "https://example.test/start"));
        assertEquals("https://example.test/current",
                copy.selectInitialUrl("https://example.test/current", "https://example.test/start"));
        assertFalse(copy.shouldRestoreCanonicalNotes());
        assertTrue(canonical.shouldRestoreCanonicalNotes());
    }
}
