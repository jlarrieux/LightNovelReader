package com.jeannius.lightnovelreader.sync;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReaderPositionRestorePolicyTest {
    private static final String RESTORED_URL = "https://example.com/novel/chapter-1";
    private static final String SAVED_POSITION_URL = "https://example.com/novel/chapter-2";

    @Test
    public void newerPositionForSameNovelQualifies() {
        assertTrue(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                14L, 14L, 100L, 101L));
    }

    @Test
    public void equalUrlDeclines() {
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, RESTORED_URL,
                14L, 14L, 100L, 101L));
    }

    @Test
    public void equalOrOlderTimestampDeclines() {
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                14L, 14L, 100L, 100L));
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                14L, 14L, 100L, 99L));
    }

    @Test
    public void differentNovelIdsDecline() {
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                14L, 15L, 100L, 101L));
    }

    @Test
    public void absentPositionOrPositionRowDeclines() {
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, "",
                14L, 0L, 100L, 101L));
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                14L, 0L, 100L, 101L));
    }

    @Test
    public void missingSavedStateIdentityOrTimestampDeclines() {
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                0L, 14L, 100L, 101L));
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, RESTORED_URL, SAVED_POSITION_URL,
                14L, 14L, 0L, 101L));
    }

    @Test
    public void freshLaunchWithExplicitUrlDeclinesReconciliation() {
        assertFalse(ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                false, true, RESTORED_URL, SAVED_POSITION_URL,
                14L, 14L, 100L, 101L));
    }
}
