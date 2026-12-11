package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import okio.Buffer;

public class TtsOfflineQueueTest {
    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private Context context;
    private MockWebServer server;
    private TtsOfflineQueue queue;
    private AudioCacheManager cacheManager;
    private File filesDir;
    private File cacheDir;
    private File queueFile;
    private File inflightFile;
    private ScheduledExecutorService pollExecutor;

    @Before
    public void setUp() throws Exception {
        resetServerConfig();
        server = new MockWebServer();
        server.start();
        filesDir = tempFolder.newFolder("files");
        cacheDir = tempFolder.newFolder("tts_audio");
        queueFile = new File(filesDir, "tts_job_queue.jsonl");
        inflightFile = new File(filesDir, "tts_job_inflight.jsonl");

        context = mock(Context.class);
        when(context.getFilesDir()).thenReturn(filesDir);
        when(context.getCacheDir()).thenReturn(tempFolder.getRoot());
        when(context.getApplicationContext()).thenReturn(context);
        SharedPreferences prefs = mock(SharedPreferences.class);
        String baseUrl = server.url("/").toString();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        when(prefs.getString(anyString(), anyString())).thenReturn(baseUrl);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);

        pollExecutor = Executors.newSingleThreadScheduledExecutor();
        cacheManager = new AudioCacheManager(cacheDir,
                new File(tempFolder.getRoot(), "tts_cache_meta.json"), 1024 * 1024);
        queue = createTestQueue(false);
    }

    @After
    public void tearDown() throws Exception {
        if (queue != null) queue.shutdown();
        if (pollExecutor != null) pollExecutor.shutdownNow();
        if (server != null) server.shutdown();
    }

    @Test
    public void startupClearsValidLegacyQueueBeforeRegisteringConnectivity() throws Exception {
        writeBytes(queueFile, "{\"chapter_url\":\"https://example.test/old\",\"text\":\"queued\"}\n");
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        CountDownLatch registered = verifyStartupClearBeforeRegistration(connectivityManager);

        queue.start(contextWithConnectivity(connectivityManager));

        assertTrue(registered.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(0, queueFile.length());
        assertEquals(0, server.getRequestCount());
    }

    @Test
    public void startupClearsMalformedLegacyQueueAndPreservesInflightAndCachedAudio()
            throws Exception {
        byte[] legacyBytes = new byte[]{'{', '"', (byte) 0xff, '\n', 't', 'r', 'u', 'n', 'c'};
        writeBytes(queueFile, legacyBytes);
        byte[] audio = "cached-audio".getBytes(StandardCharsets.UTF_8);
        File audioFile = new File(cacheDir, "preserve.opus");
        writeBytes(audioFile, audio);
        String inflight = inflightEntry("job-1", "https://example.test/chapter", "key-1");
        writeBytes(inflightFile, inflight + "\n");
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        CountDownLatch registered = verifyStartupClearBeforeRegistration(connectivityManager);

        queue.start(contextWithConnectivity(connectivityManager));

        assertTrue(registered.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(0, queueFile.length());
        assertArrayEquals(audio, Files.readAllBytes(audioFile.toPath()));
        assertEquals(Collections.singletonList(inflight), queue.readAllLines(inflightFile));
        assertEquals(0, server.getRequestCount());
    }

    @Test
    public void failedQueueClearKeepsMonitoringAndRetriesAfterRestart()
            throws Exception {
        byte[] legacyBytes = "legacy bytes survive failed clear".getBytes(StandardCharsets.UTF_8);
        writeBytes(queueFile, legacyBytes);
        File replacementTemp = new File(filesDir, "tts_job_queue.jsonl.tmp");
        assertTrue(replacementTemp.mkdir());
        File replacementBlocker = new File(replacementTemp, "keep-directory-present");
        writeBytes(replacementBlocker, "blocker".getBytes(StandardCharsets.UTF_8));
        queue = createTestQueue(true);
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        CountDownLatch firstRegistration = new CountDownLatch(1);
        CountDownLatch secondRegistration = new CountDownLatch(1);
        AtomicInteger registrationCount = new AtomicInteger();
        doAnswer(invocation -> {
            if (registrationCount.incrementAndGet() == 1) {
                assertArrayEquals(legacyBytes, Files.readAllBytes(queueFile.toPath()));
                firstRegistration.countDown();
            } else {
                assertEquals(0, queueFile.length());
                secondRegistration.countDown();
            }
            return null;
        }).when(connectivityManager).registerDefaultNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));

        queue.start(contextWithConnectivity(connectivityManager));
        assertTrue(firstRegistration.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);

        assertFalse(isShutdown());
        assertArrayEquals(legacyBytes, Files.readAllBytes(queueFile.toPath()));
        assertEquals(0, server.getRequestCount());

        server.enqueue(jsonResponse(200, "{\"status\":\"available\"}"));
        queue.onNetworkAvailable();
        RecordedRequest health = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(health);
        assertEquals("GET", health.getMethod());
        assertEquals("/api/health", health.getPath());
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(TtsOfflineQueue.ConnectivityState.CONNECTED,
                queue.getConnectivityState());
        assertArrayEquals(legacyBytes, Files.readAllBytes(queueFile.toPath()));
        assertEquals(1, server.getRequestCount());

        queue.shutdown();
        assertTrue(replacementBlocker.delete());
        assertTrue(replacementTemp.delete());
        queue.start(contextWithConnectivity(connectivityManager));

        assertTrue(secondRegistration.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(0, queueFile.length());
        assertEquals(2, registrationCount.get());
    }

    @Test
    public void everyStartRetiresLegacyEntriesAgainForRestartSafety() throws Exception {
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        CountDownLatch firstRegistration = verifyStartupClearBeforeRegistration(connectivityManager);
        queue.start(contextWithConnectivity(connectivityManager));
        assertTrue(firstRegistration.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        queue.shutdown();

        byte[] queuedAfterFirstStart = "old bytes written before process upgrade".getBytes(
                StandardCharsets.UTF_8);
        writeBytes(queueFile, queuedAfterFirstStart);
        CountDownLatch secondRegistration = verifyStartupClearBeforeRegistration(connectivityManager);
        queue.start(contextWithConnectivity(connectivityManager));

        assertTrue(secondRegistration.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(0, queueFile.length());
        assertEquals(0, server.getRequestCount());
    }

    @Test
    public void getStateDoesNotReadOrReportLegacyOutgoingEntries() throws Exception {
        byte[] queuedBytes = "{\"chapter_url\":\"https://example.test/queued\"}".getBytes(
                StandardCharsets.UTF_8);
        writeBytes(queueFile, queuedBytes);

        assertEquals(TtsOfflineQueue.TtsUiState.IDLE,
                queue.getState("https://example.test/queued"));
        assertArrayEquals(queuedBytes, Files.readAllBytes(queueFile.toPath()));
    }

    @Test
    public void getStateReturnsIdleWhenNoInflightOrCachedAudio() {
        assertEquals(TtsOfflineQueue.TtsUiState.IDLE,
                queue.getState("https://example.test/idle"));
    }

    @Test
    public void getStateReportsLegacyInflightAsGeneratingAndCachedAudio() throws Exception {
        writeBytes(inflightFile, inflightEntry("job-1", "https://example.test/chapter", "key-1")
                + "\n");
        assertEquals(TtsOfflineQueue.TtsUiState.GENERATING,
                queue.getState("https://example.test/chapter"));

        File audio = new File(cacheDir, "key-1.opus");
        writeBytes(audio, "already downloaded".getBytes(StandardCharsets.UTF_8));
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
        assertEquals(TtsOfflineQueue.TtsUiState.READY,
                queue.getState("https://example.test/chapter"));
    }

    @Test
    public void getStateErrorOverridesInflight() throws Exception {
        writeBytes(inflightFile, inflightEntry("job-1", "https://example.test/fail", "key-1")
                + "\n");
        setErrorState("https://example.test/fail");

        assertEquals(TtsOfflineQueue.TtsUiState.ERROR,
                queue.getState("https://example.test/fail"));
    }

    @Test
    public void getStateUsesOfflineReadyForCachedInflightAndErrorOverridesCache()
            throws Exception {
        String chapterUrl = "https://example.test/cached-inflight";
        String key = "cached-key";
        writeBytes(inflightFile, inflightEntry("job-1", chapterUrl, key) + "\n");
        writeBytes(new File(cacheDir, key + ".opus"),
                "cached-audio".getBytes(StandardCharsets.UTF_8));

        assertEquals(TtsOfflineQueue.TtsUiState.OFFLINE_READY, queue.getState(chapterUrl));

        setErrorState(chapterUrl);
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR, queue.getState(chapterUrl));
    }

    @Test
    public void crashRecoveryRepairsMalformedInflightTail() throws Exception {
        String valid = inflightEntry("job-1", "https://example.test/chapter", "key-1");
        writeBytes(inflightFile, valid + "\nnot-json\n");

        queue.runCrashRecovery();

        assertEquals(Collections.singletonList(valid), queue.readAllLines(inflightFile));
        assertFalse(queueFile.exists());
    }

    @Test
    public void readAllLinesHandlesMissingEmptyMultipleAndBlankInflightLines() throws Exception {
        assertTrue(queue.readAllLines(inflightFile).isEmpty());
        writeBytes(inflightFile, new byte[0]);
        assertTrue(queue.readAllLines(inflightFile).isEmpty());
        writeBytes(inflightFile, "first\n\nsecond\n");

        assertEquals(java.util.Arrays.asList("first", "second"),
                queue.readAllLines(inflightFile));
    }

    @Test
    public void reconcileWithEmptyInflightFileMakesNoRequest() throws Exception {
        writeBytes(inflightFile, new byte[0]);
        queue.reconcile();

        assertEquals(0, server.getRequestCount());
    }

    @Test
    public void listenerBootstrapReportsLegacyInflightRecord() throws Exception {
        String chapterUrl = "https://example.test/bootstrap";
        writeBytes(inflightFile, inflightEntry("job-bootstrap", chapterUrl, "bootstrap-key")
                + "\n");
        List<TtsOfflineQueue.TtsUiState> states = new java.util.ArrayList<>();

        queue.addStateListener((url, state) -> {
            assertEquals(chapterUrl, url);
            states.add(state);
        });

        assertEquals(Collections.singletonList(TtsOfflineQueue.TtsUiState.GENERATING), states);
    }

    @Test
    public void completedInflightJobDownloadsAudioThenRetiresEntry() throws Exception {
        server.enqueue(jsonResponse(200, "{\"status\":\"completed\"}"));
        byte[] audio = "finished-audio".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setBody(new Buffer().write(audio)));
        writeBytes(inflightFile, inflightEntry("job-done", "https://example.test/done", "done-key")
                + "\n");
        List<TtsOfflineQueue.TtsUiState> states = new java.util.ArrayList<>();
        queue.addStateListener((url, state) -> states.add(state));

        queue.reconcile();

        assertEquals(0, queue.readAllLines(inflightFile).size());
        assertArrayEquals(audio, Files.readAllBytes(new File(cacheDir, "done-key.opus").toPath()));
        assertTrue(states.contains(TtsOfflineQueue.TtsUiState.READY));
        RecordedRequest status = server.takeRequest(1, TimeUnit.SECONDS);
        RecordedRequest download = server.takeRequest(1, TimeUnit.SECONDS);
        assertEquals("GET", status.getMethod());
        assertEquals("/api/tts/jobs/job-done/status", status.getPath());
        assertEquals("GET", download.getMethod());
        assertEquals("/api/tts/jobs/job-done/audio", download.getPath());
    }

    @Test
    public void completedInflightJobRecreatesPurgedCacheDirectory() throws Exception {
        server.enqueue(jsonResponse(200, "{\"status\":\"completed\"}"));
        byte[] audio = "reconciled-after-purge".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setBody(new Buffer().write(audio)));
        writeBytes(inflightFile, inflightEntry("job-purged", "https://example.test/purged",
                "purged-key") + "\n");
        assertTrue(cacheDir.delete());

        queue.reconcile();

        assertTrue(cacheDir.isDirectory());
        assertArrayEquals(audio, Files.readAllBytes(new File(cacheDir, "purged-key.opus").toPath()));
        assertTrue(queue.readAllLines(inflightFile).isEmpty());
        assertEquals(audio.length, cacheManager.getTotalSize());
    }

    @Test
    public void failedAndCanceledInflightJobsAreRetiredAsErrors() throws Exception {
        server.enqueue(jsonResponse(200, "{\"status\":\"failed\"}"));
        writeBytes(inflightFile, inflightEntry("job-failed", "https://example.test/failed", "f-key")
                + "\n");
        queue.reconcile();
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR,
                queue.getState("https://example.test/failed"));
        assertEquals(0, queue.readAllLines(inflightFile).size());

        server.enqueue(jsonResponse(200, "{\"status\":\"canceled\"}"));
        writeBytes(inflightFile, inflightEntry("job-canceled", "https://example.test/canceled", "c-key")
                + "\n");
        queue.reconcile();
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR,
                queue.getState("https://example.test/canceled"));
        assertEquals(0, queue.readAllLines(inflightFile).size());
        assertEquals(2, server.getRequestCount());
    }

    @Test
    public void reconcile404RetiresInflightAsErrorWithoutRequeueOrSubmission() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404));
        byte[] existingOutgoing = "do not overwrite".getBytes(StandardCharsets.UTF_8);
        writeBytes(queueFile, existingOutgoing);
        writeBytes(inflightFile, inflightEntry("job-missing", "https://example.test/missing", "m-key")
                + "\n");

        queue.reconcile();

        assertEquals(0, queue.readAllLines(inflightFile).size());
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR,
                queue.getState("https://example.test/missing"));
        assertArrayEquals(existingOutgoing, Files.readAllBytes(queueFile.toPath()));
        assertEquals(1, server.getRequestCount());
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("GET", request.getMethod());
        assertEquals("/api/tts/jobs/job-missing/status", request.getPath());
    }

    @Test
    public void processingInflightJobRemainsForNextReconcile() throws Exception {
        server.enqueue(jsonResponse(200, "{\"status\":\"processing\"}"));
        String inflight = inflightEntry("job-processing", "https://example.test/processing", "p-key");
        writeBytes(inflightFile, inflight + "\n");

        queue.reconcile();

        assertEquals(Collections.singletonList(inflight), queue.readAllLines(inflightFile));
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertEquals("GET", request.getMethod());
        assertEquals(1, server.getRequestCount());
    }

    @Test
    public void failedInflightStatusReadKeepsEntryAndUsesOnlyLocalHealthProbe()
            throws Exception {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        server.enqueue(jsonResponse(503, "unavailable"));
        String inflight = inflightEntry("job-network", "https://example.test/network", "n-key");
        writeBytes(inflightFile, inflight + "\n");

        queue.reconcile();

        RecordedRequest status = server.takeRequest(2, TimeUnit.SECONDS);
        RecordedRequest health = server.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(status);
        assertNotNull(health);
        assertEquals("/api/tts/jobs/job-network/status", status.getPath());
        assertEquals("/api/health", health.getPath());
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(TtsOfflineQueue.ConnectivityState.BACKING_OFF,
                queue.getConnectivityState());
        assertEquals(Collections.singletonList(inflight), queue.readAllLines(inflightFile));
    }

    @Test
    public void healthProbeFailureEntersBackoffAndDoublesDelay() throws Exception {
        assertEquals(2000L, getLongField("currentBackoffMs"));
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
        server.enqueue(jsonResponse(503, "unavailable"));

        queue.onNetworkAvailable();

        RecordedRequest request = server.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("/api/health", request.getPath());
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(TtsOfflineQueue.ConnectivityState.BACKING_OFF,
                queue.getConnectivityState());
        assertEquals(4000L, getLongField("currentBackoffMs"));
    }

    @Test
    public void backoffDelayCapsAtSixtySeconds() throws Exception {
        setLongField("currentBackoffMs", 60000L);
        java.lang.reflect.Method scheduleBackoff =
                TtsOfflineQueue.class.getDeclaredMethod("scheduleBackoff");
        scheduleBackoff.setAccessible(true);

        scheduleBackoff.invoke(queue);

        assertEquals(TtsOfflineQueue.ConnectivityState.BACKING_OFF,
                queue.getConnectivityState());
        assertEquals(60000L, getLongField("currentBackoffMs"));
    }

    @Test
    public void networkAvailableHealthProbeUsesExistingConnectivityPath() throws Exception {
        server.enqueue(jsonResponse(200, "{\"status\":\"available\"}")
                .setBodyDelay(200, TimeUnit.MILLISECONDS));

        queue.onNetworkAvailable();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                queue.getConnectivityState());

        RecordedRequest request = server.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("GET", request.getMethod());
        assertEquals("/api/health", request.getPath());
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        assertEquals(TtsOfflineQueue.ConnectivityState.CONNECTED,
                queue.getConnectivityState());
        queue.onNetworkLost();
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    @Test
    public void monitorsOnlyDefaultNetworkAndDisconnectsWhenItIsLost() throws Exception {
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        java.util.concurrent.atomic.AtomicReference<ConnectivityManager.NetworkCallback> callbackRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(invocation -> {
            callbackRef.set(invocation.getArgument(0));
            return null;
        }).when(connectivityManager).registerDefaultNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));

        queue.start(contextWithConnectivity(connectivityManager));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        verify(connectivityManager).registerDefaultNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));
        verify(connectivityManager, never()).registerNetworkCallback(
                any(android.net.NetworkRequest.class),
                any(ConnectivityManager.NetworkCallback.class));
        ConnectivityManager.NetworkCallback callback = callbackRef.get();
        assertNotNull(callback);
        Network currentDefault = mock(Network.class);
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
        callback.onLost(currentDefault);
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    @Test
    public void startResetsConnectivityWhenDefaultNetworkCallbackHasNotFired() throws Exception {
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);

        queue.start(contextWithConnectivity(connectivityManager));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);

        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
        verify(connectivityManager).registerDefaultNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));
    }

    @Test
    public void networkLostResetsProbingAndCancelsBackoffRetry() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.PROBING);
        queue.onNetworkLost();
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());

        java.util.concurrent.ScheduledFuture<?> retry = pollExecutor.schedule(
                () -> { }, 1, TimeUnit.MINUTES);
        Field scheduledProbe = TtsOfflineQueue.class.getDeclaredField("scheduledProbe");
        scheduledProbe.setAccessible(true);
        scheduledProbe.set(queue, retry);
        setConnectivityState(TtsOfflineQueue.ConnectivityState.BACKING_OFF);
        queue.onNetworkLost();

        assertTrue(retry.isCancelled());
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    @Test
    public void startIsIdempotentWhileAlreadyRunning() throws Exception {
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        setShutdown(false);

        queue.start(contextWithConnectivity(connectivityManager));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);

        verify(connectivityManager, never()).registerDefaultNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));
    }

    @Test
    public void shutdownInvalidatesGenerationAndUnregistersCallbackOnce() throws Exception {
        ConnectivityManager connectivityManager = mock(ConnectivityManager.class);
        CountDownLatch registered = verifyStartupClearBeforeRegistration(connectivityManager);
        queue.start(contextWithConnectivity(connectivityManager));
        assertTrue(registered.await(5, TimeUnit.SECONDS));
        pollExecutor.submit(() -> { }).get(5, TimeUnit.SECONDS);
        int generationBefore = getIntField("generation");

        queue.shutdown();
        int generationAfterFirstShutdown = getIntField("generation");
        queue.shutdown();

        assertEquals(generationBefore + 1, generationAfterFirstShutdown);
        assertEquals(generationAfterFirstShutdown + 1, getIntField("generation"));
        verify(connectivityManager).unregisterNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));
    }

    @Test
    public void multipleListenersReceiveReconciliationAndRemovalIsTargeted() throws Exception {
        String chapterUrl = "https://example.test/listeners";
        writeBytes(inflightFile, inflightEntry("job-failed", chapterUrl, "listener-key") + "\n");
        List<TtsOfflineQueue.TtsUiState> removedStates = new java.util.ArrayList<>();
        List<TtsOfflineQueue.TtsUiState> retainedStates = new java.util.ArrayList<>();
        TtsOfflineQueue.StateListener removedListener =
                (url, state) -> removedStates.add(state);
        TtsOfflineQueue.StateListener retainedListener =
                (url, state) -> retainedStates.add(state);
        queue.addStateListener(removedListener);
        queue.addStateListener(retainedListener);
        assertEquals(1, removedStates.size());
        assertEquals(1, retainedStates.size());

        queue.removeStateListener(removedListener);
        server.enqueue(jsonResponse(200, "{\"status\":\"failed\"}"));
        queue.reconcile();

        assertEquals(Collections.singletonList(TtsOfflineQueue.TtsUiState.GENERATING),
                removedStates);
        assertEquals(java.util.Arrays.asList(TtsOfflineQueue.TtsUiState.GENERATING,
                TtsOfflineQueue.TtsUiState.ERROR), retainedStates);
    }

    @Test
    public void listenerRemovalSuppressesCallbacksAlreadyQueued() throws Exception {
        List<Runnable> queuedCallbacks = new java.util.ArrayList<>();
        TtsOfflineQueue queuedCallbackQueue = new TtsOfflineQueue(context, pollExecutor,
                new OkHttpClient(), queuedCallbacks::add, cacheManager);
        queue = queuedCallbackQueue;
        String chapterUrl = "https://example.test/pending-listener";
        writeBytes(inflightFile, inflightEntry("job-pending", chapterUrl, "pending-key") + "\n");
        List<TtsOfflineQueue.TtsUiState> states = new java.util.ArrayList<>();
        TtsOfflineQueue.StateListener listener = (url, state) -> states.add(state);

        queue.addStateListener(listener);
        queue.removeStateListener(listener);
        queue.removeStateListener(listener);
        for (Runnable callback : queuedCallbacks) callback.run();

        assertTrue(states.isEmpty());
    }

    @Test
    public void atomicReplaceEmptyListCreatesEmptyFile() throws Exception {
        writeBytes(queueFile, "legacy".getBytes(StandardCharsets.UTF_8));

        queue.atomicReplace(queueFile, Collections.emptyList());

        assertEquals(0, queueFile.length());
        assertFalse(new File(filesDir, "tts_job_queue.jsonl.tmp").exists());
    }

    private CountDownLatch verifyStartupClearBeforeRegistration(
            ConnectivityManager connectivityManager) throws Exception {
        CountDownLatch registered = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertEquals(0, queueFile.length());
            registered.countDown();
            return null;
        }).when(connectivityManager).registerDefaultNetworkCallback(
                any(ConnectivityManager.NetworkCallback.class));
        return registered;
    }

    private TtsOfflineQueue createTestQueue(boolean rejectLegacyQueueReads) {
        return new TtsOfflineQueue(context, pollExecutor, new OkHttpClient.Builder()
                .readTimeout(2, TimeUnit.SECONDS).build(), Runnable::run, cacheManager) {
            @Override
            List<String> readAllLines(File file) {
                if (rejectLegacyQueueReads && "tts_job_queue.jsonl".equals(file.getName())) {
                    throw new AssertionError("Legacy outgoing queue must never be read");
                }
                return super.readAllLines(file);
            }
        };
    }

    private Context contextWithConnectivity(ConnectivityManager connectivityManager) {
        Context startContext = mock(Context.class);
        when(startContext.getSystemService(Context.CONNECTIVITY_SERVICE))
                .thenReturn(connectivityManager);
        return startContext;
    }

    private void writeBytes(File file, byte[] bytes) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(bytes);
        }
    }

    private void writeBytes(File file, String text) throws Exception {
        writeBytes(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private String inflightEntry(String jobId, String chapterUrl, String key) throws Exception {
        JSONObject entry = new JSONObject();
        entry.put("job_id", jobId);
        entry.put("chapter_url", chapterUrl);
        entry.put("text", "chapter text");
        entry.put("voice", TtsJobClient.VOICE);
        entry.put("idempotency_key", key);
        entry.put("submitted_at", System.currentTimeMillis() / 1000);
        return entry.toString();
    }

    private MockResponse jsonResponse(int code, String body) {
        return new MockResponse().setResponseCode(code)
                .setHeader("Content-Type", "application/json").setBody(body);
    }

    private void setConnectivityState(TtsOfflineQueue.ConnectivityState state) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        field.setAccessible(true);
        field.set(queue, state);
    }

    @SuppressWarnings("unchecked")
    private void setErrorState(String chapterUrl) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("errorStates");
        field.setAccessible(true);
        ((java.util.Map<String, TtsOfflineQueue.TtsUiState>) field.get(queue))
                .put(chapterUrl, TtsOfflineQueue.TtsUiState.ERROR);
    }

    private boolean isShutdown() throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("shutdown");
        field.setAccessible(true);
        return field.getBoolean(queue);
    }

    private void setShutdown(boolean value) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("shutdown");
        field.setAccessible(true);
        field.setBoolean(queue, value);
    }

    private long getLongField(String name) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(queue);
    }

    private void setLongField(String name, long value) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(queue, value);
    }

    private int getIntField(String name) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField(name);
        field.setAccessible(true);
        Object value = field.get(queue);
        return value instanceof AtomicInteger ? ((AtomicInteger) value).get() : (int) value;
    }

    private void resetServerConfig() throws Exception {
        Field field = TtsServerConfig.class.getDeclaredField("instance");
        field.setAccessible(true);
        field.set(null, null);
    }
}
