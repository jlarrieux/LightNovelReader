package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TtsPlaybackServiceClampTest {

    @Test public void clampAboveCeiling() {
        assertEquals(3.0f, TtsPlaybackService.clampSpeed(3.5f), 0.0001f);
    }

    @Test public void clampBelowFloor() {
        assertEquals(0.5f, TtsPlaybackService.clampSpeed(0.1f), 0.0001f);
    }

    @Test public void offGridInsideRangePassesThrough() {
        assertEquals(1.123f, TtsPlaybackService.clampSpeed(1.123f), 0.0001f);
    }

    @Test public void nanDefaultsToOne() {
        assertEquals(1.0f, TtsPlaybackService.clampSpeed(Float.NaN), 0.0001f);
    }

    @Test public void positiveInfinityDefaultsToOne() {
        assertEquals(1.0f, TtsPlaybackService.clampSpeed(Float.POSITIVE_INFINITY), 0.0001f);
    }

    @Test public void negativeInfinityDefaultsToOne() {
        assertEquals(1.0f, TtsPlaybackService.clampSpeed(Float.NEGATIVE_INFINITY), 0.0001f);
    }

    @Test public void legacyCeilingStillInRange() {
        assertEquals(2.0f, TtsPlaybackService.clampSpeed(2.0f), 0.0001f);
    }

    @Test public void newCeilingAtExactly3() {
        assertEquals(3.0f, TtsPlaybackService.clampSpeed(3.0f), 0.0001f);
    }
}
