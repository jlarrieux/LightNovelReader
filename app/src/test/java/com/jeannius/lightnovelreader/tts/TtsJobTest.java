package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;

import org.junit.Test;

public class TtsJobTest {

    @Test
    public void construction_setsAllFields() {
        TtsJob job = new TtsJob("job-123", TtsJobStatus.QUEUED, 0, null, "2026-04-04T12:00:00Z");
        assertEquals("job-123", job.getJobId());
        assertEquals(TtsJobStatus.QUEUED, job.getStatus());
        assertEquals(0, job.getProgress());
        assertNull(job.getError());
        assertEquals("2026-04-04T12:00:00Z", job.getCreatedAt());
    }

    @Test
    public void isTerminal_delegatesToStatus() {
        TtsJob queued = new TtsJob("j1", TtsJobStatus.QUEUED, 0, null, null);
        assertFalse(queued.isTerminal());

        TtsJob completed = new TtsJob("j2", TtsJobStatus.COMPLETED, 100, null, null);
        assertTrue(completed.isTerminal());

        TtsJob failed = new TtsJob("j3", TtsJobStatus.FAILED, 50, "timeout", null);
        assertTrue(failed.isTerminal());

        TtsJob unknown = new TtsJob("j4", TtsJobStatus.UNKNOWN, 0, null, null);
        assertTrue(unknown.isTerminal());
    }
}
