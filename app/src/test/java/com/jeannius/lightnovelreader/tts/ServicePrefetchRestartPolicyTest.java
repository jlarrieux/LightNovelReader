package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ServicePrefetchRestartPolicyTest {
    @Test
    public void seekWithoutCandidateRestartsOnce() {
        assertTrue(shouldRestart(false, false, true, true, true));
    }

    @Test
    public void seekWithAcceptedCandidateKeepsIt() {
        assertFalse(shouldRestart(true, false, true, true, true));
    }

    @Test
    public void timedSleepWithoutCandidateRestartsOnce() {
        assertTrue(shouldRestart(false, false, true, true, true));
    }

    @Test
    public void endOfChapterSleepDoesNotRestart() {
        assertFalse(shouldRestart(false, true, true, true, true));
    }

    @Test
    public void stoppedOrPausedPlaybackDoesNotRestart() {
        assertFalse(shouldRestart(false, false, true, false, true));
    }

    @Test
    public void staleGenerationCallbackIsIgnored() {
        assertFalse(ServicePrefetchRestartPolicy.isCurrentGeneration(4L, 5L));
    }

    @Test
    public void missingNextLinkDoesNotRestart() {
        assertFalse(shouldRestart(false, false, true, true, false));
    }

    @Test
    public void staleSourceReplayCopyDoesNotMatchPlayback() {
        assertFalse(ServicePrefetchRestartPolicy.sourceMatchesPlayback(
                "chapter", 1L, "chapter", 2L, 2L));
    }

    private boolean shouldRestart(boolean acceptedCandidate, boolean endOfChapterSleep,
                                  boolean hasActiveChain, boolean playing,
                                  boolean hasNextLink) {
        return ServicePrefetchRestartPolicy.shouldRestart(
                hasActiveChain, acceptedCandidate, endOfChapterSleep, playing, hasNextLink);
    }
}
