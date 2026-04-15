package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import android.content.Context;
import android.content.SharedPreferences;

import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Covers the pre-rendered-audio lookup fast path added to
 * {@link TtsJobClient#submitAndPoll(String, String)}. See
 * openspec/changes/archive/.../check-prerendered-audio-before-submit/ for the full spec.
 *
 * Tests are numbered to match tasks.md §5.2–§5.23. Some numbers are grouped into a single
 * test when the scenarios are trivially parametric (e.g. different HTTP codes all landing
 * as MISS_MALFORMED).
 */
public class TtsJobClientPrerenderTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private MockWebServer server;
    private TtsJobClient client;
    private static final String SAMPLE_CHAPTER = "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement";
    private static final String SAMPLE_TEXT = "Hello world — chapter text body.";

    @Before
    public void setUp() throws Exception {
        resetSingletons();

        server = new MockWebServer();
        server.start();
        String baseUrl = server.url("/").toString();
        // Strip trailing slash so "base + /api/..." stays well-formed.
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);

        Context ctx = mock(Context.class);
        File filesDir = tempFolder.newFolder("files");
        File cacheDir = tempFolder.newFolder("cache");
        when(ctx.getFilesDir()).thenReturn(filesDir);
        when(ctx.getCacheDir()).thenReturn(cacheDir);
        when(ctx.getApplicationContext()).thenReturn(ctx);

        SharedPreferences prefs = mock(SharedPreferences.class);
        when(prefs.getString(anyString(), anyString())).thenReturn(baseUrl);
        when(ctx.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);

        client = TtsJobClient.getInstance(ctx);
        // Force the offline queue to report CONNECTED so submitAndPoll reaches the lookup branch.
        forceConnected(client);
    }

    @After
    public void tearDown() throws IOException {
        if (server != null) server.shutdown();
    }

    // ==== §5.2 HIT streams body to cache and skips on-demand submit ====
    @Test
    public void HIT_streams_body_to_cache_and_skips_on_demand_submit() throws Exception {
        byte[] audio = "OggS-fake-opus-bytes".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio)));

        CompletableFuture<File> f = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER);
        File result = f.get(5, TimeUnit.SECONDS);

        assertNotNull(result);
        assertTrue(result.exists());
        // Exact-bytes assertion: the file on disk is byte-equivalent to what the server sent.
        byte[] onDisk = java.nio.file.Files.readAllBytes(result.toPath());
        assertArrayEquals("HIT file contents must match the server body byte-for-byte", audio, onDisk);
        assertEquals(1, server.getRequestCount());
        RecordedRequest req = server.takeRequest();
        String expectedPath = "/api/tts/prerendered-audio?chapter_url="
                + URLEncoder.encode(SAMPLE_CHAPTER, StandardCharsets.UTF_8.name());
        assertEquals("request path must exactly match URL-encoded chapter_url contract",
                expectedPath, req.getPath());
    }

    // ==== §5.3 Content-Type with charset suffix tolerated ====
    @Test
    public void HIT_content_type_charset_suffix_tolerated() throws Exception {
        byte[] audio = "xy".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "AUDIO/OGG; codecs=opus")
                .setBody(new Buffer().write(audio)));

        File result = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER).get(5, TimeUnit.SECONDS);
        assertNotNull(result);
    }

    // ==== §5.4 MISS_MALFORMED — 200 wrong content-type falls through to on-demand SUCCESS ====
    @Test
    public void MISS_MALFORMED_on_200_wrong_content_type_falls_through() throws Exception {
        byte[] audio = "on-demand-audio-bytes".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody("<html></html>"));
        // Full on-demand success leg: POST /jobs → 201 with status=completed → GET /audio → 200.
        server.enqueue(new MockResponse().setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"job_id\":\"j4\",\"status\":\"completed\"}"));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio)));

        File result = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER).get(10, TimeUnit.SECONDS);
        assertTrue("final future must complete with on-demand audio file", result.exists());
        assertArrayEquals(audio, java.nio.file.Files.readAllBytes(result.toPath()));
        assertEquals(3, server.getRequestCount());
        RecordedRequest r1 = server.takeRequest();
        RecordedRequest r2 = server.takeRequest();
        assertTrue(r1.getPath().startsWith("/api/tts/prerendered-audio"));
        assertTrue(r2.getPath().startsWith("/api/tts/jobs"));
        // Confirm no tmp remains from the lookup's early-abort path.
        File[] tmps = new File(first(result).getParent())
                .listFiles((d, name) -> name.endsWith(".tmp"));
        assertTrue("no .tmp file should remain from the failed lookup",
                tmps == null || tmps.length == 0);
    }

    // ==== §5.5 MISS_MALFORMED — 200 zero-body falls through; tmp created THEN deleted ====
    @Test
    public void MISS_MALFORMED_on_200_zero_body_falls_through() throws Exception {
        byte[] audio = "zero-body-fallthrough-audio".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg"));
        server.enqueue(new MockResponse().setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"job_id\":\"j5\",\"status\":\"completed\"}"));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio)));

        File result = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER).get(10, TimeUnit.SECONDS);
        // "assert tmp file created then deleted" — the production code sets a test-observable
        // flag (lastTmpCreatedAfterCopy) right after the copy loop exits, proving the tmp was
        // physically on disk at that instant; the subsequent zero-byte guard deletes it before
        // this test observes cacheDir post-fall-through.
        assertEquals(Boolean.TRUE, client.lastTmpCreatedAfterCopy);
        assertTrue(result.exists());
        assertArrayEquals(audio, java.nio.file.Files.readAllBytes(result.toPath()));
        assertEquals(3, server.getRequestCount());
        File[] tmps = new File(first(result).getParent())
                .listFiles((d, name) -> name.endsWith(".tmp"));
        assertTrue("zero-byte .tmp must be deleted on MISS_MALFORMED",
                tmps == null || tmps.length == 0);
    }

    private static File first(File f) { return f; }

    // ==== §5.6 MISS_MALFORMED — 200 null body falls through (direct handle200Response call) ====
    // OkHttp 5.0.0-alpha.11 (installed version) rejects null body in Response.Builder.build().
    // Use a Mockito-mocked Response that reports body()==null directly, bypassing the builder
    // validation — this exercises the production code's response.body() == null guard with
    // byte-equivalent semantics to a hypothetical null body an alternate HTTP stack might produce.
    @Test
    public void MISS_MALFORMED_on_200_null_body_via_handle200Response() throws Exception {
        Response forged = mock(Response.class);
        when(forged.body()).thenReturn(null);
        when(forged.header("Content-Type")).thenReturn("audio/ogg");
        when(forged.code()).thenReturn(200);

        File tmp = new File(tempFolder.newFolder("x"), "out.tmp");
        CompletableFuture<File> f = new CompletableFuture<>();
        client.handle200Response(forged, SAMPLE_CHAPTER, "ikey", tmp, f);

        assertTrue(f.isCompletedExceptionally());
        assertFalse("no tmp file should be written on null-body branch", tmp.exists());
        try { f.get(); fail("expected exceptional completion"); }
        catch (ExecutionException e) {
            assertTrue(e.getCause() instanceof TtsJobClient.PrerenderMissException);
        }
    }

    // ==== §5.7 MISS_NO_DOCUMENT — 404 chapter_not_found ====
    @Test
    public void MISS_NO_DOCUMENT_on_404_chapter_not_found_falls_through() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(404)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"error\":\"chapter_not_found\"}"));
        server.enqueue(new MockResponse().setResponseCode(503));

        expectExceptional(client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER));
        assertEquals(2, server.getRequestCount());
    }

    // ==== §5.8 MISS_FILE_MISSING — 404 audio_file_missing ====
    @Test
    public void MISS_FILE_MISSING_on_404_audio_file_missing_falls_through() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(404)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"error\":\"audio_file_missing\"}"));
        server.enqueue(new MockResponse().setResponseCode(503));

        expectExceptional(client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER));
        assertEquals(2, server.getRequestCount());
    }

    // ==== §5.9 MISS_FILE_MISSING wins over both substrings (ordering rule) ====
    @Test
    public void MISS_FILE_MISSING_wins_over_both_substrings() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(404)
                .setBody("{\"error\":\"audio_file_missing\",\"note\":\"chapter_not_found\"}"));
        server.enqueue(new MockResponse().setResponseCode(503));

        expectExceptional(client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER));
        // Directly assert the ordering rule: the classification resolved to MISS_FILE_MISSING,
        // not MISS_NO_DOCUMENT, despite both substrings being present. Failing this assertion
        // is how an ordering-rule regression would be detected.
        assertEquals("ordering rule: audio_file_missing must win over chapter_not_found",
                "MISS_FILE_MISSING", client.lastMissReason);
        assertEquals(2, server.getRequestCount());
    }

    // ==== §5.10 MISS_MALFORMED — 404 unknown body ====
    @Test
    public void MISS_MALFORMED_on_404_unknown_body_falls_through() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404).setBody("<html>nginx</html>"));
        server.enqueue(new MockResponse().setResponseCode(503));

        expectExceptional(client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER));
        assertEquals(2, server.getRequestCount());
    }

    // ==== §5.11 / §5.13 MISS_MALFORMED on 400, 500 ====
    @Test
    public void MISS_MALFORMED_on_400_and_5xx_falls_through() throws Exception {
        int[] codes = {400, 500, 502, 503, 504};
        for (int code : codes) {
            server.enqueue(new MockResponse().setResponseCode(code));
            // On-demand submission will follow — stub it as 503 so the overall future fails fast.
            server.enqueue(new MockResponse().setResponseCode(503));
        }
        for (int code : codes) {
            // Each submitAndPoll consumes two enqueued responses. The test only asserts
            // that every code falls through and the request count is 2*N.
            expectExceptional(client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER + code));
        }
        assertEquals(2 * codes.length, server.getRequestCount());
    }

    // ==== §5.12 MISS_MALFORMED on 429 — no Retry-After wait ====
    @Test
    public void MISS_MALFORMED_on_429_does_not_honor_retry_after() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(429).setHeader("Retry-After", "60"));
        server.enqueue(new MockResponse().setResponseCode(503));

        long start = System.currentTimeMillis();
        expectExceptional(client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER));
        long elapsed = System.currentTimeMillis() - start;
        assertTrue("fall-through took too long; Retry-After must not be honored (elapsed=" + elapsed + "ms)",
                elapsed < 5000);
        assertEquals(2, server.getRequestCount());
    }

    // ==== §5.14 MISS_MALFORMED on 3xx (explicit followRedirects(false) test client) ====
    @Test
    public void MISS_MALFORMED_on_3xx_falls_through() throws Exception {
        // Inject a test OkHttpClient with followRedirects(false) + followSslRedirects(false).
        // This is the literal task wording: redirects disabled on the test's OkHttpClient.
        okhttp3.OkHttpClient testClient = new okhttp3.OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
        Field httpClientField = TtsJobClient.class.getDeclaredField("httpClient");
        httpClientField.setAccessible(true);
        // Remove 'final' via reflection-safe swap: Field.set works on final fields in tests
        // only if the JVM permits it — which it does for instance fields on OpenJDK.
        try {
            java.lang.reflect.Field modifiers = Field.class.getDeclaredField("modifiers");
            modifiers.setAccessible(true);
            modifiers.setInt(httpClientField, httpClientField.getModifiers() & ~java.lang.reflect.Modifier.FINAL);
        } catch (NoSuchFieldException ignored) {
            // Java 12+ removed Field.modifiers; rely on plain .set below (works on instance fields).
        }
        httpClientField.set(client, testClient);

        // 301 with Location: /elsewhere — with followRedirects(false), the lookup sees the 3xx
        // as the terminal response and classifies it as MISS_MALFORMED.
        server.enqueue(new MockResponse().setResponseCode(301).setHeader("Location", "/elsewhere"));
        byte[] audio = "three-x-fallthrough".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"job_id\":\"j14\",\"status\":\"completed\"}"));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio)));

        File result = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER).get(10, TimeUnit.SECONDS);
        assertTrue(result.exists());
        assertEquals("no redirect-follow → exactly 3 requests (lookup + /jobs + /audio)",
                3, server.getRequestCount());
        RecordedRequest r1 = server.takeRequest();
        assertTrue("first request must be the pre-rendered lookup",
                r1.getPath().startsWith("/api/tts/prerendered-audio"));
    }

    // ==== §5.15 OFFLINE — SocketException propagates raw from the lookup ====
    // Two-part coverage: (a) direct lookupPrerendered() call asserts raw IOException subclass
    // reaches the caller un-wrapped, and (b) full submitAndPoll() call asserts the downstream
    // offline-queue handler wraps it into TtsOfflineEnqueuedException (proving the contract
    // that connectivity exceptions route through the unchanged offline path).
    @Test
    public void OFFLINE_socket_exception_propagates_raw_from_lookup() throws Exception {
        server.shutdown();
        server = null;

        CompletableFuture<File> lookup = client.lookupPrerendered(SAMPLE_CHAPTER, "ikey");
        try {
            lookup.get(10, TimeUnit.SECONDS);
            fail("expected exceptional completion");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            assertTrue("lookup should propagate raw IOException subtype but was " + cause
                            + (cause != null ? " (" + cause.getClass().getName() + ")" : ""),
                    cause instanceof java.io.IOException);
            // Spec's three connectivity subtypes we explicitly care about:
            boolean isConnectivity =
                    cause instanceof java.net.SocketException ||
                    cause instanceof java.net.UnknownHostException ||
                    cause instanceof java.net.SocketTimeoutException;
            assertTrue("raw cause must be a connectivity-subtype IOException but was " + cause.getClass().getName(),
                    isConnectivity);
        }
    }

    @Test
    public void OFFLINE_socket_exception_routes_through_offline_queue_handler() throws Exception {
        server.shutdown();
        server = null;

        CompletableFuture<File> f = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER);
        try {
            f.get(10, TimeUnit.SECONDS);
            fail("expected exceptional completion");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            // The .exceptionally(...) handler catches the raw SocketException and re-throws
            // TtsOfflineEnqueuedException (or TtsQueueFullException) — asserting this proves
            // the downstream offline-queue branch was exercised.
            assertTrue("downstream should wrap into TtsJobException but was " + cause,
                    cause instanceof TtsJobClient.TtsJobException);
        }
    }

    // ==== §5.22 chapter_url query param is byte-equivalent to URLEncoder output ====
    @Test
    public void encoded_chapter_url_query_param_is_byte_equivalent() throws Exception {
        String weirdUrl = "https://host/ path?with=special+chars/";
        server.enqueue(new MockResponse().setResponseCode(404).setBody("{\"error\":\"chapter_not_found\"}"));
        server.enqueue(new MockResponse().setResponseCode(503));

        expectExceptional(client.submitAndPoll(SAMPLE_TEXT, weirdUrl));
        RecordedRequest r = server.takeRequest();
        String expected = "/api/tts/prerendered-audio?chapter_url="
                + URLEncoder.encode(weirdUrl, StandardCharsets.UTF_8);
        assertEquals(expected, r.getPath());
    }

    // ==== §5.23 HIT and on-demand success write to the same cache slot ====
    // Full two-leg test: leg 1 is a pre-rendered HIT, leg 2 is a MISS + full on-demand
    // success (POST /jobs → 201 with status=completed → GET /audio → 200). Asserts both
    // legs land at the same canonical cache path {cacheDir}/{idempotencyKey}.opus.
    @Test
    public void HIT_and_on_demand_success_write_to_same_cache_slot() throws Exception {
        byte[] audio1 = "first-hit-bytes".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio1)));
        File first = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER).get(5, TimeUnit.SECONDS);
        assertTrue("leg-1 HIT should produce a real file", first.exists());
        String firstCanonical = first.getCanonicalPath();

        // Clear the cache slot so leg 2 doesn't short-circuit.
        assertTrue(first.delete());

        // Leg 2: MISS → full on-demand success.
        byte[] audio2 = "second-on-demand-bytes".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(404)
                .setBody("{\"error\":\"chapter_not_found\"}"));
        server.enqueue(new MockResponse().setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"job_id\":\"jobabc\",\"status\":\"completed\"}"));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio2)));

        File second = client.submitAndPoll(SAMPLE_TEXT, SAMPLE_CHAPTER).get(10, TimeUnit.SECONDS);
        assertTrue("leg-2 on-demand should produce a real file", second.exists());
        assertEquals("both legs must write to the same canonical cache slot",
                firstCanonical, second.getCanonicalPath());
    }

    // ==== Helpers ====

    private static void expectExceptional(CompletableFuture<File> f) {
        try {
            f.get(10, TimeUnit.SECONDS);
            fail("expected exceptional completion");
        } catch (ExecutionException | TimeoutException | InterruptedException ignored) {
            // Any of these is acceptable — the test assertions above check the request path.
        }
    }

    private static void resetSingletons() throws Exception {
        Field instanceField = TtsJobClient.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);

        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
    }

    private static void forceConnected(TtsJobClient client) throws Exception {
        TtsOfflineQueue q = client.getOfflineQueue();
        Field conn = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        conn.setAccessible(true);
        // The field type is a volatile ConnectivityState enum; inspect and set to CONNECTED.
        Class<?> stateClass = Class.forName(
                "com.jeannius.lightnovelreader.tts.TtsOfflineQueue$ConnectivityState");
        Object connected = Enum.valueOf((Class<? extends Enum>) stateClass, "CONNECTED");
        conn.set(q, connected);
    }
}
