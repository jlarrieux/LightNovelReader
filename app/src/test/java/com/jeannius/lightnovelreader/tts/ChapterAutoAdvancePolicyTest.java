package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ChapterAutoAdvancePolicyTest {
    @Test
    public void naturalEndAdvancesForMatchingCandidateWithoutSleep() {
        assertTrue(ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(false, true, true));
    }

    @Test
    public void endOfChapterSleepTakesPrecedence() {
        assertFalse(ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(true, true, true));
    }

    @Test
    public void naturalEndStopsWhenCandidateBelongsToAnotherSource() {
        assertFalse(ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(false, true, false));
    }

    @Test
    public void forwardSkipToEndNeverAdvances() {
        assertFalse(ChapterAutoAdvancePolicy.shouldAdvanceOnForwardSkipToEnd());
    }
}
