package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;

import org.junit.Test;

public class TtsJobStatusTest {

    @Test
    public void fromStatusString_knownValues() {
        assertEquals(TtsJobStatus.QUEUED, TtsJobStatus.fromStatusString("queued"));
        assertEquals(TtsJobStatus.PROCESSING, TtsJobStatus.fromStatusString("processing"));
        assertEquals(TtsJobStatus.COMPLETED, TtsJobStatus.fromStatusString("completed"));
        assertEquals(TtsJobStatus.FAILED, TtsJobStatus.fromStatusString("failed"));
        assertEquals(TtsJobStatus.CANCELED, TtsJobStatus.fromStatusString("canceled"));
    }

    @Test
    public void fromStatusString_unknownValueReturnsUnknown() {
        assertEquals(TtsJobStatus.UNKNOWN, TtsJobStatus.fromStatusString("pending"));
        assertEquals(TtsJobStatus.UNKNOWN, TtsJobStatus.fromStatusString(""));
        assertEquals(TtsJobStatus.UNKNOWN, TtsJobStatus.fromStatusString("COMPLETED"));
    }

    @Test
    public void fromStatusString_nullReturnsUnknown() {
        assertEquals(TtsJobStatus.UNKNOWN, TtsJobStatus.fromStatusString(null));
    }

    @Test
    public void isTerminal_completedFailedCanceledUnknownAreTerminal() {
        assertTrue(TtsJobStatus.COMPLETED.isTerminal());
        assertTrue(TtsJobStatus.FAILED.isTerminal());
        assertTrue(TtsJobStatus.CANCELED.isTerminal());
        assertTrue(TtsJobStatus.UNKNOWN.isTerminal());
    }

    @Test
    public void isTerminal_queuedProcessingAreNotTerminal() {
        assertFalse(TtsJobStatus.QUEUED.isTerminal());
        assertFalse(TtsJobStatus.PROCESSING.isTerminal());
    }
}
