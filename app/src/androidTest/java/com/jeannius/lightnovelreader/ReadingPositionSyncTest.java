package com.jeannius.lightnovelreader;

import android.content.Context;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.jeannius.lightnovelreader.fragments.ReaderFragment;
import com.jeannius.lightnovelreader.sync.ReadingPositionSyncClient;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReadingPositionSyncTest {

    private MockWebServer server;

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
    }

    @Test
    public void syncClient_deviceId_containsModelAndAndroidId() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ReadingPositionSyncClient client = new ReadingPositionSyncClient(context, "http://10.0.100.1:8880");

        Field deviceIdField = ReadingPositionSyncClient.class.getDeclaredField("deviceId");
        deviceIdField.setAccessible(true);
        String deviceId = (String) deviceIdField.get(client);

        assertNotNull(deviceId);
        assertTrue("deviceId should contain underscore separator", deviceId.contains("_"));
        String[] parts = deviceId.split("_", 2);
        assertEquals(2, parts.length);
        assertFalse("Model part should not be empty", parts[0].isEmpty());
        assertFalse("ANDROID_ID part should not be empty", parts[1].isEmpty());
    }

    @Test
    public void syncClient_asyncDispatch_sendsCorrectPayload() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201));

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String baseUrl = server.url("").toString();
        // Strip trailing slash from MockWebServer URL
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        ReadingPositionSyncClient client = new ReadingPositionSyncClient(context, baseUrl);

        client.syncPosition(
                "https://example.com/novel",
                "Test Novel",
                "https://example.com/novel/ch-1",
                null,
                "https://example.com/novel/ch-2");

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull("Request should arrive via async dispatch", req);
        assertEquals("POST", req.getMethod());
        assertEquals("/api/reading-position", req.getPath());
        assertTrue(req.getHeader("Content-Type").startsWith("application/json"));

        JSONObject body = new JSONObject(req.getBody().readUtf8());
        assertEquals("https://example.com/novel", body.getString("novel_url"));
        assertEquals("Test Novel", body.getString("novel_title"));
        assertEquals("https://example.com/novel/ch-1", body.getString("current_chapter_url"));
        assertTrue(body.isNull("previous_chapter_url"));
        assertEquals("https://example.com/novel/ch-2", body.getString("next_chapter_url"));
        assertTrue(body.getString("timestamp").matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$"));
        assertNotNull(body.getString("device_id"));
        assertTrue(body.getString("device_id").contains("_"));
    }

    @Test
    public void syncClient_failureDoesNotThrow() throws Exception {
        // Server returns 500 — client should handle silently
        server.enqueue(new MockResponse().setResponseCode(500));

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String baseUrl = server.url("").toString();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        ReadingPositionSyncClient client = new ReadingPositionSyncClient(context, baseUrl);

        // This should not throw
        client.syncPosition("https://example.com/novel", "Test", "https://example.com/novel/ch-1", null, null);

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull("Request should still be sent even though server returns 500", req);
    }

    @Test
    public void syncClient_sendsApplicationJsonContentType() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201));

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String baseUrl = server.url("").toString();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        ReadingPositionSyncClient client = new ReadingPositionSyncClient(context, baseUrl);

        client.syncPosition("https://example.com/novel", "Test", "https://example.com/novel/ch-1", null, null);

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        String contentType = req.getHeader("Content-Type");
        assertNotNull("Content-Type header must be present", contentType);
        assertTrue("Content-Type must be application/json", contentType.startsWith("application/json"));
    }

    @Test
    public void syncClient_initializedInOnViewCreated() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();
                fm.executePendingTransactions();

                Fragment fragment = fm.findFragmentById(R.id.fragment_container);
                assertTrue(fragment instanceof ReaderFragment);

                try {
                    Field syncClientField = ReaderFragment.class.getDeclaredField("syncClient");
                    syncClientField.setAccessible(true);
                    Object syncClient = syncClientField.get(fragment);
                    assertNotNull("syncClient should be initialized in onViewCreated", syncClient);
                    assertTrue(syncClient instanceof ReadingPositionSyncClient);
                } catch (Exception e) {
                    fail("Failed to access syncClient field: " + e.getMessage());
                }
            });
        }
    }

    @Test
    public void extractNovelBaseUrl_accessible_and_correct() throws Exception {
        java.lang.reflect.Method method = ReaderFragment.class.getDeclaredMethod("extractNovelBaseUrl", String.class);
        method.setAccessible(true);
        assertEquals("https://lightnovelreader.me/chrysalis",
                method.invoke(null, "https://lightnovelreader.me/chrysalis/chapter-42"));
        assertEquals("https://example.com/novel",
                method.invoke(null, "https://example.com/novel"));
    }
}
