package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.SharedPreferences;

import com.jeannius.lightnovelreader.URLHandler;

import org.jsoup.Jsoup;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;

public class ChapterPrefetcherTest {
    private static final Set<String> BLOCKLIST = Collections.emptySet();

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private MockWebServer server;
    private Context context;
    private SharedPreferences prefs;
    private TtsJobClient client;
    private TtsOfflineQueue offlineQueue;
    private AudioCacheManager cacheManager;
    private ChapterPrefetcher prefetcher;
    private File filesDir;
    private File cacheDir;
    private File legacyQueueFile;

    @Before
    public void setUp() throws Exception {
        resetClientStatics();
        server = new MockWebServer();
        server.start();

        context = mock(Context.class);
        filesDir = tempFolder.newFolder("files");
        File contextCacheDir = tempFolder.newFolder("cache");
        cacheDir = new File(contextCacheDir, "tts_audio");
        legacyQueueFile = new File(filesDir, "tts_job_queue.jsonl");
        when(context.getFilesDir()).thenReturn(filesDir);
        when(context.getCacheDir()).thenReturn(contextCacheDir);
        when(context.getApplicationContext()).thenReturn(context);

        prefs = mock(SharedPreferences.class);
        when(prefs.getBoolean(anyString(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(false);
        String baseUrl = server.url("/").toString();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        when(prefs.getString(anyString(), anyString())).thenReturn(baseUrl);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);

        cacheManager = new AudioCacheManager(
                cacheDir, new File(contextCacheDir, "tts_cache_meta.json"), 1024 * 1024);
        client = new TtsJobClient(context, cacheManager);
        offlineQueue = client.getOfflineQueue();
        prefetcher = new ChapterPrefetcher(context, client, cacheManager);
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
    }

    @After
    public void tearDown() throws Exception {
        if (prefetcher != null) prefetcher.shutdown();
        if (client != null) {
            client.cancelAll();
            client.shutdownOfflineQueue();
            shutdownExecutor("ioExecutor");
            shutdownExecutor("pollExecutor");
        }
        if (server != null) server.shutdown();
    }

    @Test
    public void prefetchDownloadsAlreadyRenderedAudioWithoutSubmitting() throws Exception {
        String chapterUrl = server.url("/chapter").toString();
        server.enqueue(chapterResponse("Prefetched chapter text"));
        server.enqueue(audioResponse("already-rendered-audio"));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        RecordedRequest contentRequest = server.takeRequest(1, TimeUnit.SECONDS);
        RecordedRequest audioRequest = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(contentRequest);
        assertNotNull(audioRequest);
        assertEquals("GET", contentRequest.getMethod());
        assertEquals("/chapter", contentRequest.getPath());
        assertEquals("GET", audioRequest.getMethod());
        assertTrue(audioRequest.getPath().startsWith(
                "/api/tts/prerendered-audio?chapter_url="));

        String text = parseText(chapterHtml("Prefetched chapter text"));
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, text, TtsJobClient.VOICE);
        assertTrue(cacheManager.has(key));
        assertEquals(2, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void prefetchSkipsLookupWhenAudioIsAlreadyCached() throws Exception {
        String chapterUrl = server.url("/chapter").toString();
        String html = chapterHtml("Cached chapter text");
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody(html));

        String text = parseText(html);
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, text, TtsJobClient.VOICE);
        File tempAudio = File.createTempFile("cached-audio-", ".tmp", cacheDir);
        try (FileOutputStream output = new FileOutputStream(tempAudio)) {
            output.write("cached".getBytes(StandardCharsets.UTF_8));
        }
        cacheManager.storeAudio(key, tempAudio);

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        RecordedRequest contentRequest = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(contentRequest);
        assertEquals("GET", contentRequest.getMethod());
        assertEquals(1, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void offlineLookupMissAndErrorDoNotCreateQueueEntries() throws Exception {
        String offlineUrl = server.url("/offline").toString();
        setConnectivityState(TtsOfflineQueue.ConnectivityState.DISCONNECTED);
        server.enqueue(chapterResponse("Offline chapter text"));
        prefetcher.prefetch(offlineUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();
        assertEquals(1, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());

        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
        String connectionErrorUrl = server.url("/connection-error").toString();
        server.enqueue(chapterResponse("Interrupted chapter audio lookup"));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START));
        prefetcher.prefetch(connectionErrorUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();
        assertFalse(legacyQueueFile.exists());

        String missUrl = server.url("/miss").toString();
        server.enqueue(chapterResponse("Missing chapter audio"));
        server.enqueue(new MockResponse().setResponseCode(404)
                .setBody("{\"error\":\"audio_file_missing\"}"));
        prefetcher.prefetch(missUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();
        assertFalse(legacyQueueFile.exists());

        String errorUrl = server.url("/error").toString();
        server.enqueue(chapterResponse("Unavailable chapter audio"));
        server.enqueue(new MockResponse().setResponseCode(503).setBody("unavailable"));
        prefetcher.prefetch(errorUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        assertEquals(7, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void wifiOnlyPreferenceSkipsPrefetchOffWifi() throws Exception {
        when(prefs.getBoolean("tts_prefetch_wifi_only", false)).thenReturn(true);

        prefetcher.prefetch("https://example.test/chapter", localhostSynonym(), BLOCKLIST);

        assertEquals(0, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void cancelDuringLookupCancelsOnlyThatLookupAndDoesNotSubmit() throws Exception {
        String chapterUrl = server.url("/chapter").toString();
        server.enqueue(chapterResponse("Cancellation chapter text"));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        RecordedRequest contentRequest = server.takeRequest(5, TimeUnit.SECONDS);
        RecordedRequest audioRequest = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(contentRequest);
        assertNotNull(audioRequest);
        assertTrue(audioRequest.getPath().startsWith(
                "/api/tts/prerendered-audio?chapter_url="));

        Field lookupField = ChapterPrefetcher.class.getDeclaredField("activeLookupFuture");
        lookupField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.concurrent.CompletableFuture<File> lookup =
                (java.util.concurrent.CompletableFuture<File>) lookupField.get(prefetcher);
        assertNotNull(lookup);
        Future<?> prefetchTask = activePrefetch();
        prefetcher.cancelPrefetch();
        assertTrue(lookup.isCancelled());
        try {
            prefetchTask.get(1, TimeUnit.SECONDS);
        } catch (CancellationException ignored) {
        }
        server.shutdown();

        assertEquals(2, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
        assertNoJobSubmission();
    }

    private MockResponse chapterResponse(String text) {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(chapterHtml(text));
    }

    private String chapterHtml(String text) {
        String html = "<html><head><meta property='og:novel:novel_name' content='Test'>"
                + "</head><body><ul class='ul-list7'>"
                + "<li>Next Chapter<a href='/next'></a></li>"
                + "<li>Prev Chapter<a href='/previous'></a></li></ul>"
                + "<div class='txt'><p>" + text + "</p></div></body></html>";
        return html;
    }

    private String parseText(String html) throws Exception {
        return URLHandler.selectParser("127.0.0.1", localhostSynonym(), BLOCKLIST)
                .parseDocument(Jsoup.parse(html)).toString();
    }

    private Set<String> localhostSynonym() {
        return new HashSet<>(Arrays.asList("localhost", "127.0.0.1"));
    }

    private MockResponse audioResponse(String content) {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(content);
    }

    private void awaitPrefetch() throws Exception {
        activePrefetch().get(5, TimeUnit.SECONDS);
    }

    private Future<?> activePrefetch() throws Exception {
        Field field = ChapterPrefetcher.class.getDeclaredField("activeFuture");
        field.setAccessible(true);
        return (Future<?>) field.get(prefetcher);
    }

    private void setConnectivityState(TtsOfflineQueue.ConnectivityState state) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        field.setAccessible(true);
        field.set(offlineQueue, state);
    }

    private void assertNoJobSubmission() throws Exception {
        assertFalse(legacyQueueFile.exists());
        assertEquals(2, server.getRequestCount());
    }

    private void resetClientStatics() throws Exception {
        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
        URLHandler.resetForTesting();
    }

    private void shutdownExecutor(String fieldName) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object executor = field.get(client);
        if (executor instanceof java.util.concurrent.ExecutorService) {
            ((java.util.concurrent.ExecutorService) executor).shutdownNow();
        }
    }
}
