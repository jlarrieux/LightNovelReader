package com.jeannius.lightnovelreader.fragments;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SpeedPickerDialogFragmentTest {

    @Test public void onGridInteriorValue() {
        assertEquals(17, SpeedPickerDialogFragment.toProgress(1.35f));
    }

    @Test public void offGridSnapsToNearest() {
        // 1.123 → (1.123 − 0.5) / 0.05 = 12.46 → round = 12 → 0.5 + 12*0.05 = 1.1x
        assertEquals(12, SpeedPickerDialogFragment.toProgress(1.123f));
    }

    @Test public void clampAboveMax() {
        assertEquals(50, SpeedPickerDialogFragment.toProgress(4.0f));
    }

    @Test public void clampBelowMin() {
        assertEquals(0, SpeedPickerDialogFragment.toProgress(-1.0f));
    }

    @Test public void gridBoundaryMin() {
        assertEquals(0, SpeedPickerDialogFragment.toProgress(0.5f));
    }

    @Test public void gridBoundaryDefault() {
        assertEquals(10, SpeedPickerDialogFragment.toProgress(1.0f));
    }

    @Test public void gridBoundaryMax() {
        assertEquals(50, SpeedPickerDialogFragment.toProgress(3.0f));
    }
}
