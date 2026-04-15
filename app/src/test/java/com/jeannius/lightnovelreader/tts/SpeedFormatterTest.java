package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Locale;

public class SpeedFormatterTest {

    @Test public void halfSpeed() { assertEquals("0.5x", TtsPlaybackService.formatSpeed(0.5f)); }
    @Test public void oneSpeed() { assertEquals("1.0x", TtsPlaybackService.formatSpeed(1.0f)); }
    @Test public void oneZeroFive() { assertEquals("1.05x", TtsPlaybackService.formatSpeed(1.05f)); }
    @Test public void oneThreeFive() { assertEquals("1.35x", TtsPlaybackService.formatSpeed(1.35f)); }
    @Test public void twoSeven() { assertEquals("2.7x", TtsPlaybackService.formatSpeed(2.7f)); }
    @Test public void twoSevenFive() { assertEquals("2.75x", TtsPlaybackService.formatSpeed(2.75f)); }
    @Test public void threeSpeed() { assertEquals("3.0x", TtsPlaybackService.formatSpeed(3.0f)); }

    @Test public void floatDriftSnapsToOneDecimalBranch() {
        // 1.0000001 * 100 = 100.00001; Math.round = 100; 100 % 10 == 0 → %.1fx
        assertEquals("1.0x", TtsPlaybackService.formatSpeed(1.0000001f));
    }

    @Test public void decimalSeparatorIsAlwaysDot() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.FRANCE);
            assertEquals("1.5x", TtsPlaybackService.formatSpeed(1.5f));
            assertEquals("1.35x", TtsPlaybackService.formatSpeed(1.35f));
        } finally {
            Locale.setDefault(original);
        }
    }
}
