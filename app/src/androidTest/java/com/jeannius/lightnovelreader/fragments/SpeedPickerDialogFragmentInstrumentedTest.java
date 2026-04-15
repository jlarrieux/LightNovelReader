package com.jeannius.lightnovelreader.fragments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;

import android.os.Bundle;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.testing.FragmentScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.R;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class SpeedPickerDialogFragmentInstrumentedTest {

    private static Bundle argsForSpeed(float speed) {
        Bundle b = new Bundle();
        b.putFloat(SpeedPickerDialogFragment.ARG_INITIAL_SPEED, speed);
        return b;
    }

    @Test
    public void launchWithInitialSpeedSetsProgressAndPreview() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class, argsForSpeed(1.35f))) {
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                TextView preview = f.requireView().findViewById(R.id.speed_preview);
                assertEquals(17, sb.getProgress());
                assertEquals("1.35x", preview.getText().toString());
            });
        }
    }

    @Test
    public void launchWithoutArgumentsDefaultsToOne() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class)) {
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                TextView preview = f.requireView().findViewById(R.id.speed_preview);
                assertEquals(10, sb.getProgress());
                assertEquals("1.0x", preview.getText().toString());
            });
        }
    }

    @Test
    public void recreateFirstPathUsesArguments() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class, argsForSpeed(2.75f))) {
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                assertEquals(45, sb.getProgress());
            });
            // First recreate with no in-flight manual change: arguments still win,
            // because savedInstanceState will re-derive progress from arguments.
            scenario.recreate();
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                assertEquals(45, sb.getProgress());
            });
        }
    }

    @Test
    public void recreatePreservesSavedProgressOverArguments() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class, argsForSpeed(2.75f))) {
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                assertEquals(45, sb.getProgress());
                sb.setProgress(22);
            });
            scenario.recreate();
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                TextView preview = f.requireView().findViewById(R.id.speed_preview);
                assertEquals(22, sb.getProgress());
                assertEquals("1.6x", preview.getText().toString());
            });
        }
    }

    @Test
    public void doneDeliversFragmentResult() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class, argsForSpeed(1.0f))) {
            AtomicReference<Float> received = new AtomicReference<>(null);
            scenario.onFragment(f -> {
                FragmentManager fm = f.getParentFragmentManager();
                fm.setFragmentResultListener(
                        SpeedPickerDialogFragment.RESULT_KEY, f,
                        (key, bundle) -> received.set(bundle.getFloat(SpeedPickerDialogFragment.RESULT_SPEED)));
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                sb.setProgress(27);
                Button done = f.requireView().findViewById(R.id.speed_done);
                done.performClick();
            });
            assertNotNull(received.get());
            assertEquals(1.85f, received.get(), 0.0001f);
        }
    }

    @Test
    public void cancelDoesNotDeliverResult() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class, argsForSpeed(1.0f))) {
            AtomicReference<Float> received = new AtomicReference<>(null);
            scenario.onFragment(f -> {
                FragmentManager fm = f.getParentFragmentManager();
                fm.setFragmentResultListener(
                        SpeedPickerDialogFragment.RESULT_KEY, f,
                        (key, bundle) -> received.set(bundle.getFloat(SpeedPickerDialogFragment.RESULT_SPEED)));
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                sb.setProgress(27);
                Button cancel = f.requireView().findViewById(R.id.speed_cancel);
                cancel.performClick();
            });
            assertNull(received.get());
        }
    }

    @Test
    public void resetSnapsToOne() {
        try (FragmentScenario<SpeedPickerDialogFragment> scenario =
                     FragmentScenario.launch(SpeedPickerDialogFragment.class, argsForSpeed(2.15f))) {
            scenario.onFragment(f -> {
                SeekBar sb = f.requireView().findViewById(R.id.speed_seekbar);
                TextView preview = f.requireView().findViewById(R.id.speed_preview);
                assertEquals(33, sb.getProgress());
                Button reset = f.requireView().findViewById(R.id.speed_reset);
                reset.performClick();
                assertEquals(10, sb.getProgress());
                assertEquals("1.0x", preview.getText().toString());
            });
        }
    }
}
