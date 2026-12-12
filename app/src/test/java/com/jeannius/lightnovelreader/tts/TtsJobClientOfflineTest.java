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
import android.net.ConnectivityManager;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class TtsJobClientOfflineTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private MockWebServer server;
    private TtsJobClient client;
    private TtsOfflineQueue offlineQueue;
    private Context context;
    private AudioCacheManager cacheManager;
    private File legacyQueueFile;

    @Before
    public void setUp() throws Exception {
        resetClientStatics();
        server = new MockWebServer();
        server.start();

        context = mock(Context.class);
        File filesDir = tempFolder.newFolder("files");
        legacyQueueFile = new File(filesDir, "tts_job_queue.jsonl");
        File cacheDir = tempFolder.newFolder("cache");
        when(context.getFilesDir()).thenReturn(filesDir);
        when(context.getCacheDir()).thenReturn(cacheDir);
        when(context.getApplicationContext()).thenReturn(context);

        SharedPreferences prefs = mock(SharedPreferences.class);
        String baseUrl = server.url("/").toString();
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        when(prefs.getString(anyString(), anyString())).thenReturn(baseUrl);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);

        cacheManager = new AudioCacheManager(
                new File(cacheDir, "tts_audio"), new File(cacheDir, "tts_cache_meta.json"), 1024 * 1024);
        client = new TtsJobClient(context, cacheManager);
        offlineQueue = client.getOfflineQueue();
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
    public void fetchPrerenderedAudio_whenDisconnected_returnsNotReadyWithoutLookupOrQueueWrite()
            throws Exception {
        byte[] legacyBytes = "{truncated legacy queue".getBytes(StandardCharsets.UTF_8);
        Files.write(legacyQueueFile.toPath(), legacyBytes);
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                offlineQueue.getConnectivityState());

        assertNotReady(client.fetchPrerenderedAudio("chapter text", "https://example.test/ch1"));

        assertEquals(0, server.getRequestCount());
        assertArrayEquals(legacyBytes, Files.readAllBytes(legacyQueueFile.toPath()));
    }

    @Test
    public void fetchPrerenderedAudio_whenProbing_returnsNotReadyWithoutLookupOrQueueWrite()
            throws Exception {
        Field connectivityField = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        connectivityField.setAccessible(true);
        connectivityField.set(offlineQueue, TtsOfflineQueue.ConnectivityState.PROBING);
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                offlineQueue.getConnectivityState());

        assertNotReady(client.fetchPrerenderedAudio("chapter text", "https://example.test/ch2"));

        assertEquals(0, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void startupReplaysPersistedLegacyCancellationWithoutCreatingJobs() throws Exception {
        client.shutdownOfflineQueue();
        shutdownExecutor("ioExecutor");
        shutdownExecutor("pollExecutor");

        File pendingCancels = new File(context.getCacheDir(), "tts_pending_cancels.txt");
        String record = "legacy-job|" + (System.currentTimeMillis() / 1000) + "|0\n";
        Files.write(pendingCancels.toPath(), record.getBytes(StandardCharsets.UTF_8));
        server.enqueue(new MockResponse().setResponseCode(200));

        client = new TtsJobClient(context, cacheManager);
        offlineQueue = client.getOfflineQueue();
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);

        assertNotNull(request);
        assertEquals("DELETE", request.getMethod());
        assertEquals("/api/tts/jobs/legacy-job", request.getPath());
        assertFalse(request.getPath().contains("/status"));
        assertFalse(request.getPath().contains("/audio"));
    }

    @Test
    public void offlineQueueStartsForFirstLeaseAndStopsAfterLastLease() throws Exception {
        when(context.getSystemService(Context.CONNECTIVITY_SERVICE))
                .thenReturn(mock(ConnectivityManager.class));
        assertTrue(isOfflineQueueShutdown());

        TtsJobClient.OfflineQueueLease readerLease = client.acquireOfflineQueueLease(context);
        assertFalse(isOfflineQueueShutdown());
        TtsJobClient.OfflineQueueLease serviceLease = client.acquireOfflineQueueLease(context);
        assertFalse(isOfflineQueueShutdown());

        readerLease.release();
        assertFalse(isOfflineQueueShutdown());
        serviceLease.close();
        assertTrue(isOfflineQueueShutdown());
        serviceLease.close();
        assertTrue(isOfflineQueueShutdown());
    }

    private static void assertNotReady(java.util.concurrent.CompletableFuture<File> future)
            throws Exception {
        try {
            future.get(1, TimeUnit.SECONDS);
            throw new AssertionError("Expected not-ready completion");
        } catch (ExecutionException error) {
            assertTrue(error.getCause() instanceof TtsJobClient.TtsNotReadyException);
            assertEquals("not ready yet", error.getCause().getMessage());
        }
    }

    private static void resetClientStatics() throws Exception {
        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
        com.jeannius.lightnovelreader.URLHandler.resetForTesting();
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

    private boolean isOfflineQueueShutdown() throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("shutdown");
        field.setAccessible(true);
        return field.getBoolean(offlineQueue);
    }
}
