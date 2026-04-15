package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ServiceTestRule;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.TimeoutException;

@RunWith(AndroidJUnit4.class)
public class TtsPlaybackServiceSpeedApiTest {

    @Rule public final ServiceTestRule serviceRule = new ServiceTestRule();

    private TtsPlaybackService service;

    @Before
    public void setUp() throws TimeoutException {
        Context ctx = ApplicationProvider.getApplicationContext();
        Intent intent = new Intent(ctx, TtsPlaybackService.class);
        IBinder binder = serviceRule.bindService(intent);
        service = ((TtsPlaybackService.LocalBinder) binder).getService();
    }

    @After
    public void tearDown() {
        // Reset to default so subsequent tests (and real app state) start clean.
        if (service != null) onMain(() -> service.setSpeed(TtsPlaybackService.DEFAULT_SPEED));
    }

    private static void onMain(Runnable r) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(r);
    }

    private float roundTrip(float input) {
        float[] out = new float[1];
        onMain(() -> { service.setSpeed(input); out[0] = service.getSpeed(); });
        return out[0];
    }

    @Test public void setSpeedAboveCeilingClampsDown() {
        assertEquals(3.0f, roundTrip(3.5f), 0.0001f);
    }

    @Test public void setSpeedBelowFloorClampsUp() {
        assertEquals(0.5f, roundTrip(0.1f), 0.0001f);
    }

    @Test public void setSpeedOffGridPassesThrough() {
        assertEquals(1.123f, roundTrip(1.123f), 0.0001f);
    }

    @Test public void setSpeedNanDefaultsToOne() {
        assertEquals(1.0f, roundTrip(Float.NaN), 0.0001f);
    }

    @Test public void setSpeedPositiveInfinityDefaultsToOne() {
        assertEquals(1.0f, roundTrip(Float.POSITIVE_INFINITY), 0.0001f);
    }

    @Test public void setSpeedNegativeInfinityDefaultsToOne() {
        assertEquals(1.0f, roundTrip(Float.NEGATIVE_INFINITY), 0.0001f);
    }

    @Test public void setSpeedAtNewCeilingRoundTrips() {
        assertEquals(3.0f, roundTrip(3.0f), 0.0001f);
    }

    @Test public void setSpeedAtLegacyCeilingRoundTrips() {
        assertEquals(2.0f, roundTrip(2.0f), 0.0001f);
    }
}
