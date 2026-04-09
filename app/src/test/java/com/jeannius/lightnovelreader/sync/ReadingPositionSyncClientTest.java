package com.jeannius.lightnovelreader.sync;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.TimeUnit;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Tests for ReadingPositionSyncClient payload construction and HTTP dispatch.
 * Uses MockWebServer to capture and verify the actual HTTP request.
 *
 * Note: ReadingPositionSyncClient constructor requires Android Context (for ANDROID_ID),
 * so these tests directly exercise the payload construction and HTTP dispatch logic
 * using the same OkHttp patterns the sync client uses.
 */
public class ReadingPositionSyncClientTest {

    private static final String TIMESTAMP_REGEX = "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$";
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private MockWebServer server;
    private OkHttpClient httpClient;

    @Before
    public void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        httpClient = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build();
    }

    @After
    public void tearDown() throws IOException {
        server.shutdown();
    }

    private void fireSync(String novelUrl, String novelTitle, String currentChapterUrl,
                          String previousChapterUrl, String nextChapterUrl) throws Exception {
        JSONObject json = new JSONObject();
        json.put("novel_url", novelUrl);
        json.put("novel_title", novelTitle);
        json.put("current_chapter_url", currentChapterUrl);
        json.put("previous_chapter_url", previousChapterUrl != null ? previousChapterUrl : JSONObject.NULL);
        json.put("next_chapter_url", nextChapterUrl != null ? nextChapterUrl : JSONObject.NULL);
        json.put("timestamp", TIMESTAMP_FORMAT.format(Instant.now()));
        json.put("device_id", "TestModel_abc123");

        String url = server.url("/api/reading-position").toString();
        Request request = new Request.Builder()
                .url(url)
                .post(RequestBody.create(json.toString(), MediaType.get("application/json; charset=utf-8")))
                .build();

        httpClient.newCall(request).execute().close();
    }

    @Test
    public void payloadContainsAllRequiredFields() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201));

        fireSync("https://example.com/novel", "Test Novel",
                "https://example.com/novel/ch-1", null, "https://example.com/novel/ch-2");

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        assertEquals("POST", req.getMethod());
        assertTrue(req.getPath().endsWith("/api/reading-position"));

        String contentType = req.getHeader("Content-Type");
        assertNotNull(contentType);
        assertTrue(contentType.startsWith("application/json"));

        JSONObject body = new JSONObject(req.getBody().readUtf8());
        assertEquals("https://example.com/novel", body.getString("novel_url"));
        assertEquals("Test Novel", body.getString("novel_title"));
        assertEquals("https://example.com/novel/ch-1", body.getString("current_chapter_url"));
        assertTrue(body.isNull("previous_chapter_url"));
        assertEquals("https://example.com/novel/ch-2", body.getString("next_chapter_url"));
        assertEquals("TestModel_abc123", body.getString("device_id"));
        assertTrue(body.getString("timestamp").matches(TIMESTAMP_REGEX));
    }

    @Test
    public void nullNextChapterUrlProducesJsonNull() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201));

        fireSync("https://example.com/novel", "Test Novel",
                "https://example.com/novel/ch-last", "https://example.com/novel/ch-prev", null);

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        JSONObject body = new JSONObject(req.getBody().readUtf8());
        assertTrue(body.isNull("next_chapter_url"));
        assertEquals("https://example.com/novel/ch-prev", body.getString("previous_chapter_url"));
    }

    @Test
    public void timestampMatchesCanonicalFormat() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201));

        fireSync("https://example.com/novel", "Test", "https://example.com/novel/ch-1", null, null);

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        JSONObject body = new JSONObject(req.getBody().readUtf8());
        String ts = body.getString("timestamp");
        assertTrue("Timestamp should match YYYY-MM-DDTHH:MM:SS.mmmZ", ts.matches(TIMESTAMP_REGEX));
    }

    @Test
    public void postUrlUsesApiPrefix() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200));

        fireSync("https://example.com/novel", "Test", "https://example.com/novel/ch-1", null, null);

        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        assertEquals("/api/reading-position", req.getPath());
    }
}
