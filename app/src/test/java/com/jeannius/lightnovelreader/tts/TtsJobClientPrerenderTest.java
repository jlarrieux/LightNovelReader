package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertArrayEquals;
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

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import okio.Buffer;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class TtsJobClientPrerenderTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final String SAMPLE_CHAPTER =
            "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement";
    private static final String SAMPLE_TEXT = "Hello world — chapter text body.";

    private MockWebServer server;
    private TtsJobClient client;
    private TtsOfflineQueue offlineQueue;
    private AudioCacheManager cacheManager;
    private File cacheDir;
    private SharedPreferences prefs;

    @Before
    public void setUp() throws Exception {
        resetClientStatics();
        server = new MockWebServer();
        server.start();

        Context context = mock(Context.class);
        File filesDir = tempFolder.newFolder("files");
        File contextCacheDir = tempFolder.newFolder("cache");
        cacheDir = new File(contextCacheDir, "tts_audio");
        when(context.getFilesDir()).thenReturn(filesDir);
        when(context.getCacheDir()).thenReturn(contextCacheDir);
        when(context.getApplicationContext()).thenReturn(context);

        prefs = mock(SharedPreferences.class);
        String baseUrl = server.url("/").toString();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        when(prefs.getString(anyString(), anyString())).thenReturn(baseUrl);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);

        cacheManager = new AudioCacheManager(
                cacheDir, new File(contextCacheDir, "tts_cache_meta.json"), 1024 * 1024);
        client = new TtsJobClient(context, cacheManager);
        offlineQueue = client.getOfflineQueue();
        setConnected();
    }

    @After
    public void tearDown() throws Exception {
        if (client != null) {
            client.cancelAll();
            client.shutdownOfflineQueue();
            shutdownExecutor("ioExecutor");
            shutdownExecutor("pollExecutor");
        }
        if (server != null) server.shutdown();
    }

    @Test
    public void prerenderedHitStreamsAndCachesAudioWithoutSubmittingJob() throws Exception {
        byte[] audio = "OggS-pre-rendered-audio".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "AUDIO/OGG; codecs=opus")
                .setBody(new Buffer().write(audio)));

        File result = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER)
                .get(5, TimeUnit.SECONDS);

        assertNotNull(result);
        assertArrayEquals(audio, Files.readAllBytes(result.toPath()));
        String key = TtsJobClient.buildIdempotencyKey(
                SAMPLE_CHAPTER, SAMPLE_TEXT, TtsJobClient.VOICE);
        assertTrue(cacheManager.has(key));
        assertEquals(1, cacheManager.getEntryCount());
        assertEquals(audio.length, cacheManager.getTotalSize());
        assertOnlyPrerenderGet(SAMPLE_CHAPTER);
        assertEquals(0, offlineQueue.getQueuedCount());
    }

    @Test
    public void everyMissReasonReturnsNotReadyWithoutSubmissionPollingOrEnqueue() throws Exception {
        List<MockResponse> misses = Arrays.asList(
                new MockResponse().setResponseCode(404)
                        .setBody("{\"error\":\"chapter_not_found\"}"),
                new MockResponse().setResponseCode(404)
                        .setBody("{\"error\":\"audio_file_missing\"}"),
                new MockResponse().setResponseCode(404).setBody("<html>unknown</html>"),
                new MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "text/html").setBody("<html/>"),
                new MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "audio/ogg"),
                new MockResponse().setResponseCode(503).setBody("unavailable"),
                new MockResponse().setResponseCode(429).setHeader("Retry-After", "60"));

        int index = 0;
        for (MockResponse response : misses) {
            server.enqueue(response);
            String chapterUrl = "https://example.test/chapter-" + index++;
            assertNotReady(client.fetchPrerenderedAudio(SAMPLE_TEXT, chapterUrl));
            RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("GET", request.getMethod());
            assertTrue(request.getPath().startsWith("/api/tts/prerendered-audio?chapter_url="));
            assertEquals(0, offlineQueue.getQueuedCount());
        }
        assertEquals(misses.size(), server.getRequestCount());
    }

    @Test
    public void lookupConnectivityFailureReturnsNotReadyWithoutQueueWrite() throws Exception {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START));

        assertNotReady(client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER));

        assertEquals(1, server.getRequestCount());
        assertEquals(0, offlineQueue.getQueuedCount());
        assertEquals(TtsOfflineQueue.ConnectivityState.CONNECTED,
                offlineQueue.getConnectivityState());
    }

    @Test
    public void invalidLookupUrlConstructionReturnsNotReadyWithoutRequestOrQueueWrite() throws Exception {
        when(prefs.getString(anyString(), anyString())).thenReturn("not a valid URL");

        assertNotReady(client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER));

        assertEquals(0, server.getRequestCount());
        assertEquals(0, offlineQueue.getQueuedCount());
    }

    @Test
    public void explicitJobSubmissionApiRemainsAvailableToPrefetchCallers() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"job_id\":\"prefetch-job\",\"status\":\"queued\"}"));

        TtsJob job = client.submitJob(SAMPLE_TEXT, SAMPLE_CHAPTER).get(5, TimeUnit.SECONDS);

        assertEquals("prefetch-job", job.getJobId());
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("POST", request.getMethod());
        assertEquals("/api/tts/jobs", request.getPath());
        assertEquals(0, offlineQueue.getQueuedCount());
    }

    @Test
    public void cancellationAfterCopyBeforeCacheCommitLeavesNoStoredEntry() throws Exception {
        server.enqueue(audioResponse("cancel-before-commit"));
        CountDownLatch beforeCommit = new CountDownLatch(1);
        CountDownLatch continueCommit = new CountDownLatch(1);
        client.beforePrerenderCacheCommitForTesting = () -> {
            beforeCommit.countDown();
            await(continueCommit);
        };
        String key = TtsJobClient.buildIdempotencyKey(
                SAMPLE_CHAPTER, SAMPLE_TEXT, TtsJobClient.VOICE);

        CompletableFuture<File> future = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER);
        assertTrue(beforeCommit.await(5, TimeUnit.SECONDS));
        assertTrue(new File(cacheDir, key + ".opus.tmp").exists());
        assertTrue(future.cancel(true));
        continueCommit.countDown();
        awaitIoIdle();

        assertFalse(new File(cacheDir, key + ".opus").exists());
        assertFalse(new File(cacheDir, key + ".opus.tmp").exists());
        assertFalse(cacheManager.has(key));
        assertEquals(0, cacheManager.getTotalSize());
        assertEquals(0, cacheManager.getEntryCount());
        assertEquals(0, offlineQueue.getQueuedCount());
    }

    @Test
    public void cancellationAfterCacheCommitRemovesOnlyTheNewStoredEntry() throws Exception {
        File otherTmp = createTmpFile("other", "other-audio".getBytes(StandardCharsets.UTF_8));
        cacheManager.storeAudio("other", otherTmp);
        byte[] audio = "cancel-after-commit".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(audio)));

        CountDownLatch afterCommit = new CountDownLatch(1);
        CountDownLatch continueCompletion = new CountDownLatch(1);
        client.afterPrerenderCacheCommitForTesting = () -> {
            afterCommit.countDown();
            await(continueCompletion);
        };
        String key = TtsJobClient.buildIdempotencyKey(
                SAMPLE_CHAPTER, SAMPLE_TEXT, TtsJobClient.VOICE);
        CompletableFuture<File> future = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER);

        assertTrue(afterCommit.await(5, TimeUnit.SECONDS));
        assertTrue(new File(cacheDir, key + ".opus").exists());
        assertEquals(audio.length + "other-audio".length(), cacheManager.getTotalSize());
        assertTrue(future.cancel(true));
        continueCompletion.countDown();
        awaitIoIdle();

        assertFalse(new File(cacheDir, key + ".opus").exists());
        assertTrue(new File(cacheDir, "other.opus").exists());
        assertEquals("other-audio".length(), cacheManager.getTotalSize());
        assertEquals(1, cacheManager.getEntryCount());
        assertTrue(cacheManager.has("other"));
        assertFalse(cacheManager.has(key));
        JSONObject metadata = new JSONObject(new String(
                Files.readAllBytes(new File(cacheDir.getParentFile(), "tts_cache_meta.json").toPath()),
                StandardCharsets.UTF_8));
        assertTrue(metadata.has("other"));
        assertFalse(metadata.has(key));
        assertEquals(0, offlineQueue.getQueuedCount());
    }

    private MockResponse audioResponse(String content) {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(content);
    }

    private File createTmpFile(String key, byte[] content) throws Exception {
        File tmp = new File(cacheDir, key + ".opus.tmp");
        try (FileOutputStream output = new FileOutputStream(tmp)) {
            output.write(content);
        }
        return tmp;
    }

    private void assertOnlyPrerenderGet(String chapterUrl) throws Exception {
        assertEquals(1, server.getRequestCount());
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("GET", request.getMethod());
        assertEquals("/api/tts/prerendered-audio?chapter_url="
                        + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8.name()),
                request.getPath());
    }

    private void assertNotReady(CompletableFuture<File> future) throws Exception {
        try {
            future.get(2, TimeUnit.SECONDS);
            throw new AssertionError("Expected not-ready completion");
        } catch (ExecutionException error) {
            assertTrue(error.getCause() instanceof TtsJobClient.TtsNotReadyException);
            assertEquals("not ready yet", error.getCause().getMessage());
        }
    }

    private void setConnected() throws Exception {
        Field connectivityField = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        connectivityField.setAccessible(true);
        connectivityField.set(offlineQueue, TtsOfflineQueue.ConnectivityState.CONNECTED);
    }

    private void awaitIoIdle() throws Exception {
        Field field = TtsJobClient.class.getDeclaredField("ioExecutor");
        field.setAccessible(true);
        ExecutorService executor = (ExecutorService) field.get(client);
        executor.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for test latch");
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private static void resetClientStatics() throws Exception {
        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
        URLHandler.resetForTesting();
    }

    private void shutdownExecutor(String fieldName) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object executor = field.get(client);
        if (executor instanceof ExecutorService) {
            ((ExecutorService) executor).shutdownNow();
        } else if (executor instanceof ScheduledExecutorService) {
            ((ScheduledExecutorService) executor).shutdownNow();
        }
    }
}
