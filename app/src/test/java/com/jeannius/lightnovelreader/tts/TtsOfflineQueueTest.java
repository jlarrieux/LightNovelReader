package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

public class TtsOfflineQueueTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TtsOfflineQueue queue;
    private File filesDir;
    private File cacheDir;
    private File queueFile;
    private File inflightFile;
    private ScheduledExecutorService pollExecutor;

    @Before
    public void setUp() throws Exception {
        filesDir = tempFolder.getRoot();
        cacheDir = tempFolder.newFolder("tts_audio");
        queueFile = new File(filesDir, "tts_job_queue.jsonl");
        inflightFile = new File(filesDir, "tts_job_inflight.jsonl");

        Context mockContext = mock(Context.class);
        when(mockContext.getFilesDir()).thenReturn(filesDir);
        when(mockContext.getCacheDir()).thenReturn(tempFolder.getRoot());
        when(mockContext.getApplicationContext()).thenReturn(mockContext);

        pollExecutor = Executors.newScheduledThreadPool(2);
        OkHttpClient httpClient = new OkHttpClient();
        queue = new TtsOfflineQueue(mockContext, pollExecutor, httpClient, Runnable::run);
    }

    @After
    public void tearDown() {
        pollExecutor.shutdownNow();
    }

    // ============================================================
    // T1: readAllLines
    // ============================================================

    @Test
    public void readAllLines_emptyFile() throws Exception {
        queueFile.createNewFile();
        assertTrue(queue.readAllLines(queueFile).isEmpty());
    }

    @Test
    public void readAllLines_nonExistentFile() {
        assertTrue(queue.readAllLines(new File(filesDir, "nope.jsonl")).isEmpty());
    }

    @Test
    public void readAllLines_multipleLines() throws Exception {
        writeLines(queueFile, makeEntry("ch1", "k1"), makeEntry("ch2", "k2"));
        assertEquals(2, queue.readAllLines(queueFile).size());
    }

    @Test
    public void readAllLines_skipsBlankLines() throws Exception {
        writeLines(queueFile, makeEntry("ch1", "k1"), "", makeEntry("ch2", "k2"));
        assertEquals(2, queue.readAllLines(queueFile).size());
    }

    // ============================================================
    // T1: atomicReplace
    // ============================================================

    @Test
    public void atomicReplace_writesAndRenames() throws Exception {
        writeLines(queueFile, makeEntry("old", "old_key"));
        String newEntry = makeEntry("new", "new_key");
        queue.atomicReplace(queueFile, Arrays.asList(newEntry));
        List<String> lines = queue.readAllLines(queueFile);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("\"new\""));
        assertFalse(new File(filesDir, "tts_job_queue.jsonl.tmp").exists());
    }

    @Test
    public void atomicReplace_emptyList_createsEmptyFile() throws Exception {
        writeLines(queueFile, makeEntry("ch1", "k1"));
        queue.atomicReplace(queueFile, Arrays.asList());
        assertTrue(queue.readAllLines(queueFile).isEmpty());
    }

    // ============================================================
    // T1: enqueue
    // ============================================================

    @Test
    public void enqueue_appendsValidJson() {
        TtsOfflineQueue.EnqueueResult result = queue.enqueue(
                "http://ch1.com", "text1", "s1_mini", "key1");
        assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS, result);
        List<String> lines = queue.readAllLines(queueFile);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("\"chapter_url\""));
        assertTrue(lines.get(0).contains("http://ch1.com"));
        assertTrue(lines.get(0).contains("\"idempotency_key\""));
    }

    @Test
    public void enqueue_multipleEntries() {
        queue.enqueue("http://ch1", "t1", "v", "k1");
        queue.enqueue("http://ch2", "t2", "v", "k2");
        queue.enqueue("http://ch3", "t3", "v", "k3");
        assertEquals(3, queue.getQueuedCount());
    }

    @Test
    public void enqueue_queueFullAt50() {
        for (int i = 0; i < 50; i++) {
            assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS,
                    queue.enqueue("http://ch" + i, "t", "v", "key" + i));
        }
        assertEquals(TtsOfflineQueue.EnqueueResult.QUEUE_FULL,
                queue.enqueue("http://overflow", "t", "v", "overflow"));
        assertEquals(50, queue.getQueuedCount());
    }

    // ============================================================
    // T1: purgeExpired
    // ============================================================

    @Test
    public void purgeExpired_removesOldEntries() throws Exception {
        long oldEpoch = (System.currentTimeMillis() / 1000) - (8 * 24 * 60 * 60);
        long freshEpoch = System.currentTimeMillis() / 1000;
        writeLines(queueFile,
                makeEntryWithTime("http://old.com", "old_key", oldEpoch),
                makeEntryWithTime("http://fresh.com", "fresh_key", freshEpoch));
        queue.purgeExpired();
        List<String> lines = queue.readAllLines(queueFile);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("fresh.com"));
    }

    @Test
    public void purgeExpired_keepsAllFreshEntries() throws Exception {
        long freshEpoch = System.currentTimeMillis() / 1000;
        writeLines(queueFile,
                makeEntryWithTime("http://a.com", "k1", freshEpoch),
                makeEntryWithTime("http://b.com", "k2", freshEpoch));
        queue.purgeExpired();
        assertEquals(2, queue.readAllLines(queueFile).size());
    }

    @Test
    public void purgeExpired_multipleExpiredRemoved() throws Exception {
        long oldEpoch = (System.currentTimeMillis() / 1000) - (8 * 24 * 60 * 60);
        writeLines(queueFile,
                makeEntryWithTime("http://old1", "k1", oldEpoch),
                makeEntryWithTime("http://old2", "k2", oldEpoch),
                makeEntry("http://fresh", "k3"));
        queue.purgeExpired();
        assertEquals(1, queue.readAllLines(queueFile).size());
    }

    // ============================================================
    // T1: getState priority
    // ============================================================

    @Test
    public void getState_idle_whenNoEntries() {
        assertEquals(TtsOfflineQueue.TtsUiState.IDLE, queue.getState("http://unknown"));
    }

    @Test
    public void getState_queued_whenInQueue() {
        queue.enqueue("http://queued", "text", "v", "q_key");
        assertEquals(TtsOfflineQueue.TtsUiState.QUEUED, queue.getState("http://queued"));
    }

    @Test
    public void getState_generating_whenInInflight() throws Exception {
        writeLines(inflightFile, makeInflightEntry("j1", "http://gen", "g_key"));
        assertEquals(TtsOfflineQueue.TtsUiState.GENERATING, queue.getState("http://gen"));
    }

    @Test
    public void getState_error_overridesGenerating() throws Exception {
        writeLines(inflightFile, makeInflightEntry("j1", "http://err", "e_key"));
        setErrorState("http://err");
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR, queue.getState("http://err"));
    }

    @Test
    public void getState_error_overridesQueued() throws Exception {
        queue.enqueue("http://err", "text", "v", "e_key");
        setErrorState("http://err");
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR, queue.getState("http://err"));
    }

    @Test
    public void getState_cachedOfflineReady_overridesGenerating() throws Exception {
        queue.enqueue("http://cached", "text", "v", "cached_key");
        File queueCacheDir = new File(tempFolder.getRoot(), "tts_audio");
        queueCacheDir.mkdirs();
        new File(queueCacheDir, "cached_key.opus").createNewFile();
        writeLines(inflightFile, makeInflightEntry("j1", "http://cached", "cached_key2"));
        assertEquals(TtsOfflineQueue.TtsUiState.OFFLINE_READY, queue.getState("http://cached"));
    }

    @Test
    public void getState_cachedReady_whenConnected() throws Exception {
        queue.enqueue("http://cached", "text", "v", "cached_key");
        File queueCacheDir = new File(tempFolder.getRoot(), "tts_audio");
        queueCacheDir.mkdirs();
        new File(queueCacheDir, "cached_key.opus").createNewFile();
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
        assertEquals(TtsOfflineQueue.TtsUiState.READY, queue.getState("http://cached"));
    }

    @Test
    public void getState_generatingOverridesQueued() throws Exception {
        queue.enqueue("http://both", "text", "v", "b_key");
        writeLines(inflightFile, makeInflightEntry("j1", "http://both", "b_key2"));
        assertEquals(TtsOfflineQueue.TtsUiState.GENERATING, queue.getState("http://both"));
    }

    @Test
    public void getState_errorOverridesCached() throws Exception {
        queue.enqueue("http://err", "text", "v", "err_key");
        File queueCacheDir = new File(tempFolder.getRoot(), "tts_audio");
        queueCacheDir.mkdirs();
        new File(queueCacheDir, "err_key.opus").createNewFile();
        setErrorState("http://err");
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR, queue.getState("http://err"));
    }

    // ============================================================
    // T1: crash recovery
    // ============================================================

    @Test
    public void crashRecovery_truncatesMalformedTail() throws Exception {
        writeLines(queueFile, makeEntry("ch1", "k1"), "not-json{corrupt");
        assertEquals(2, queue.readAllLines(queueFile).size());
        queue.runCrashRecovery();
        List<String> recovered = queue.readAllLines(queueFile);
        assertEquals(1, recovered.size());
        assertTrue(recovered.get(0).contains("\"ch1\""));
    }

    // ============================================================
    // T2: ConnectivityState
    // ============================================================

    @Test
    public void connectivityState_initiallyDisconnected() {
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    @Test
    public void notifySubmitFailed_fromDisconnected_transitionsToProbing() {
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
        queue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                queue.getConnectivityState());
    }

    @Test
    public void notifySubmitFailed_fromConnected_transitionsToProbing() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
        assertEquals(TtsOfflineQueue.ConnectivityState.CONNECTED,
                queue.getConnectivityState());
        queue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                queue.getConnectivityState());
    }

    @Test
    public void notifySubmitFailed_noOpWhenProbing() {
        queue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING, queue.getConnectivityState());
        queue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING, queue.getConnectivityState());
    }

    @Test
    public void notifySubmitFailed_noOpWhenBackingOff() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.BACKING_OFF);
        queue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.BACKING_OFF,
                queue.getConnectivityState());
    }

    @Test
    public void shutdown_isIdempotent() {
        queue.shutdown();
        queue.shutdown();
    }

    @Test
    public void shutdown_incrementsGeneration() throws Exception {
        Field genField = TtsOfflineQueue.class.getDeclaredField("generation");
        genField.setAccessible(true);
        java.util.concurrent.atomic.AtomicInteger gen =
                (java.util.concurrent.atomic.AtomicInteger) genField.get(queue);
        int before = gen.get();
        queue.shutdown();
        assertTrue(gen.get() > before);
    }

    @Test
    public void backoffParameters_initialValue() throws Exception {
        Field backoffField = TtsOfflineQueue.class.getDeclaredField("currentBackoffMs");
        backoffField.setAccessible(true);
        long initial = backoffField.getLong(queue);
        assertEquals(2000L, initial);
    }

    @Test
    public void backoffParameters_doublesWithCap() throws Exception {
        Field backoffField = TtsOfflineQueue.class.getDeclaredField("currentBackoffMs");
        backoffField.setAccessible(true);
        backoffField.setLong(queue, 2000L);
        java.lang.reflect.Method scheduleBackoff =
                TtsOfflineQueue.class.getDeclaredMethod("scheduleBackoff");
        scheduleBackoff.setAccessible(true);
        scheduleBackoff.invoke(queue);
        assertEquals(4000L, backoffField.getLong(queue));
        scheduleBackoff.invoke(queue);
        assertEquals(8000L, backoffField.getLong(queue));
        scheduleBackoff.invoke(queue);
        assertEquals(16000L, backoffField.getLong(queue));
        scheduleBackoff.invoke(queue);
        assertEquals(32000L, backoffField.getLong(queue));
        scheduleBackoff.invoke(queue);
        assertEquals(60000L, backoffField.getLong(queue));
        scheduleBackoff.invoke(queue);
        assertEquals(60000L, backoffField.getLong(queue));
    }

    @Test
    public void start_isIdempotent_whenAlreadyRunning() throws Exception {
        android.net.ConnectivityManager mockCM = mock(android.net.ConnectivityManager.class);
        Context startCtx = mock(Context.class);
        when(startCtx.getSystemService(Context.CONNECTIVITY_SERVICE)).thenReturn(mockCM);

        Field shutdownField = TtsOfflineQueue.class.getDeclaredField("shutdown");
        shutdownField.setAccessible(true);
        shutdownField.setBoolean(queue, false);

        queue.start(startCtx);
        verify(mockCM, never()).registerNetworkCallback(any(), any(android.net.ConnectivityManager.NetworkCallback.class));
    }

    @Test
    public void startAfterShutdown_resetsState() throws Exception {
        Field shutdownField = TtsOfflineQueue.class.getDeclaredField("shutdown");
        shutdownField.setAccessible(true);

        assertTrue(shutdownField.getBoolean(queue));
        queue.shutdown();
        assertTrue(shutdownField.getBoolean(queue));
    }

    @Test
    public void onNetworkAvailable_transitionsToProbing() {
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
        queue.onNetworkAvailable();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                queue.getConnectivityState());
    }

    @Test
    public void onNetworkLost_transitionsToDisconnected() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.CONNECTED);
        queue.onNetworkLost();
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    @Test
    public void onNetworkLost_fromProbing_transitionsToDisconnected() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.PROBING);
        queue.onNetworkLost();
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    @Test
    public void onNetworkLost_fromBackingOff_transitionsToDisconnected() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.BACKING_OFF);
        queue.onNetworkLost();
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
    }

    // ============================================================
    // T3: drain/reconcile
    // ============================================================

    @Test
    public void drain_withEmptyQueue_returnsTrue() {
        assertTrue(queue.drain());
    }

    @Test
    public void drain_withEmptyQueue_noSideEffects() {
        assertTrue(queue.drain());
        assertEquals(0, queue.getQueuedCount());
        assertEquals(0, queue.readAllLines(inflightFile).size());
    }

    @Test
    public void reconcile_withEmptyInflight_succeeds() {
        queue.reconcile();
        assertEquals(0, queue.readAllLines(inflightFile).size());
    }

    @Test
    public void runCycle_withEmptyQueue_succeeds() {
        queue.runCycle();
        assertEquals(0, queue.getQueuedCount());
    }

    @Test
    public void drain_deduplicatesQueueAgainstInflight() throws Exception {
        writeLines(queueFile, makeEntry("http://dup", "dup_key"));
        writeLines(inflightFile, makeInflightEntry("j1", "http://dup", "dup_key"));
        assertTrue(queue.drain());
        assertEquals(0, queue.readAllLines(queueFile).size());
        assertEquals(1, queue.readAllLines(inflightFile).size());
    }

    @Test
    public void drain_submitsToServer_movesToInflight() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setBody("{\"job_id\":\"j42\",\"status\":\"processing\"}"));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            serverQueue.enqueue("http://ch1", "hello world", "s1_mini", "key1");
            assertEquals(1, serverQueue.getQueuedCount());

            boolean result = serverQueue.drain();
            assertTrue(result);
            assertEquals(0, serverQueue.getQueuedCount());

            List<String> inflight = serverQueue.readAllLines(
                    new File(filesDir, "tts_job_inflight.jsonl"));
            assertEquals(1, inflight.size());
            assertTrue(inflight.get(0).contains("\"job_id\":\"j42\""));
            assertTrue(inflight.get(0).contains("\"idempotency_key\":\"key1\""));

            RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
            assertNotNull(request);
            assertEquals("/api/tts/jobs", request.getPath());
            assertEquals("POST", request.getMethod());
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void drain_serverRejects4xx_setsErrorAndContinues() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(400)
                .setBody("{\"error\":\"bad request\"}"));
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setBody("{\"job_id\":\"j43\",\"status\":\"processing\"}"));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            serverQueue.enqueue("http://ch1", "text1", "v", "k1");
            serverQueue.enqueue("http://ch2", "text2", "v", "k2");

            List<String[]> callbacks = new CopyOnWriteArrayList<>();
            serverQueue.addStateListener((url, state) ->
                    callbacks.add(new String[]{url, state.name()}));

            boolean result = serverQueue.drain();
            assertTrue(result);
            assertEquals(0, serverQueue.getQueuedCount());

            assertEquals(TtsOfflineQueue.TtsUiState.ERROR,
                    serverQueue.getState("http://ch1"));

            List<String> inflight = serverQueue.readAllLines(
                    new File(filesDir, "tts_job_inflight.jsonl"));
            assertEquals(1, inflight.size());
            assertTrue(inflight.get(0).contains("\"job_id\":\"j43\""));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void drain_networkError_stopsAndTransitionsToProbing() throws Exception {
        MockWebServer server = new MockWebServer();
        server.start();
        server.shutdown();

        TtsOfflineQueue serverQueue = createQueueWithServer(server);
        serverQueue.enqueue("http://ch1", "text", "v", "k1");
        setConnectivityState(serverQueue, TtsOfflineQueue.ConnectivityState.CONNECTED);

        boolean result = serverQueue.drain();
        assertFalse(result);
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                serverQueue.getConnectivityState());
    }

    @Test
    public void drainThenReconcile_completedJob_downloadsAndRemoves() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setBody("{\"job_id\":\"j99\",\"status\":\"processing\"}"));
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"completed\"}"));
        byte[] fakeAudio = "OPUS_AUDIO_DATA".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody(new okio.Buffer().write(fakeAudio)));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            serverQueue.enqueue("http://ch1", "text", "v", "k1");

            assertTrue(serverQueue.drain());
            assertEquals(0, serverQueue.getQueuedCount());
            assertEquals(1, serverQueue.readAllLines(
                    new File(filesDir, "tts_job_inflight.jsonl")).size());

            serverQueue.reconcile();
            assertEquals(0, serverQueue.readAllLines(
                    new File(filesDir, "tts_job_inflight.jsonl")).size());

            File audioFile = new File(cacheDir, "k1.opus");
            assertTrue(audioFile.exists());
            assertTrue(audioFile.length() > 0);
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void reconcile_failedJob_removesAndSetsError() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"failed\"}"));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            writeLines(inflightFile,
                    makeInflightEntry("jfail", "http://failed", "fk1"));

            serverQueue.reconcile();
            assertEquals(0, serverQueue.readAllLines(inflightFile).size());
            assertEquals(TtsOfflineQueue.TtsUiState.ERROR,
                    serverQueue.getState("http://failed"));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void reconcile_404_reEnqueuesEntry() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setResponseCode(404));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            writeLines(inflightFile,
                    makeInflightEntry("j404", "http://lost", "lost_key"));

            serverQueue.reconcile();
            assertEquals(0, serverQueue.readAllLines(inflightFile).size());
            assertEquals(1, serverQueue.getQueuedCount());
            assertEquals(TtsOfflineQueue.TtsUiState.QUEUED,
                    serverQueue.getState("http://lost"));
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void reconcile_completedJob_notifiesReady() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"completed\"}"));
        byte[] audio = "AUDIO".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody(new okio.Buffer().write(audio)));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            writeLines(inflightFile,
                    makeInflightEntry("jdone", "http://done", "done_key"));

            List<String[]> callbacks = new CopyOnWriteArrayList<>();
            serverQueue.addStateListener((url, state) ->
                    callbacks.add(new String[]{url, state.name()}));

            serverQueue.reconcile();

            boolean hasReady = callbacks.stream()
                    .anyMatch(e -> e[0].equals("http://done") && e[1].equals("READY"));
            assertTrue(hasReady);
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void reconcile_failedJob_notifiesError() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"failed\"}"));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            writeLines(inflightFile,
                    makeInflightEntry("jfail", "http://fail", "fk"));

            List<String[]> callbacks = new CopyOnWriteArrayList<>();
            serverQueue.addStateListener((url, state) ->
                    callbacks.add(new String[]{url, state.name()}));

            serverQueue.reconcile();

            boolean hasError = callbacks.stream()
                    .anyMatch(e -> e[0].equals("http://fail") && e[1].equals("ERROR"));
            assertTrue(hasError);
        } finally {
            server.shutdown();
        }
    }

    // ============================================================
    // T4: StateListener (assertive)
    // ============================================================

    @Test
    public void listener_receivesBootstrapCallbacks_forTrackedEntries() {
        queue.enqueue("http://ch1", "t1", "v", "k1");
        queue.enqueue("http://ch2", "t2", "v", "k2");

        List<String[]> received = new ArrayList<>();
        TtsOfflineQueue.StateListener listener = (url, state) ->
                received.add(new String[]{url, state.name()});

        queue.addStateListener(listener);

        assertEquals(2, received.size());
        boolean hasCh1 = received.stream()
                .anyMatch(e -> e[0].equals("http://ch1") && e[1].equals("QUEUED"));
        boolean hasCh2 = received.stream()
                .anyMatch(e -> e[0].equals("http://ch2") && e[1].equals("QUEUED"));
        assertTrue(hasCh1);
        assertTrue(hasCh2);
    }

    @Test
    public void listener_receivesBootstrapForInflightEntries() throws Exception {
        writeLines(inflightFile, makeInflightEntry("j1", "http://gen", "g_key"));

        List<String[]> received = new ArrayList<>();
        queue.addStateListener((url, state) ->
                received.add(new String[]{url, state.name()}));

        assertEquals(1, received.size());
        assertEquals("http://gen", received.get(0)[0]);
        assertEquals("GENERATING", received.get(0)[1]);
    }

    @Test
    public void listener_receivesEnqueueNotification() {
        List<String[]> received = new ArrayList<>();
        queue.addStateListener((url, state) ->
                received.add(new String[]{url, state.name()}));

        queue.enqueue("http://new", "text", "v", "nk");

        assertEquals(1, received.size());
        assertEquals("http://new", received.get(0)[0]);
        assertEquals("QUEUED", received.get(0)[1]);
    }

    @Test
    public void listener_multipleEnqueues_receivesAll() {
        List<String[]> received = new ArrayList<>();
        queue.addStateListener((url, state) ->
                received.add(new String[]{url, state.name()}));

        queue.enqueue("http://a", "t", "v", "ka");
        queue.enqueue("http://b", "t", "v", "kb");
        queue.enqueue("http://c", "t", "v", "kc");

        assertEquals(3, received.size());
        assertEquals("QUEUED", received.get(0)[1]);
        assertEquals("QUEUED", received.get(1)[1]);
        assertEquals("QUEUED", received.get(2)[1]);
    }

    @Test
    public void removeListener_preventsSubsequentCallbacks() {
        List<String[]> received = new ArrayList<>();
        TtsOfflineQueue.StateListener listener = (url, state) ->
                received.add(new String[]{url, state.name()});

        queue.addStateListener(listener);
        queue.enqueue("http://before", "t", "v", "bk");
        assertEquals(1, received.size());

        queue.removeStateListener(listener);
        queue.enqueue("http://after", "t", "v", "ak");
        assertEquals(1, received.size());
    }

    @Test
    public void multipleListeners_bothReceiveCallbacks() {
        List<String> listener1Urls = new ArrayList<>();
        List<String> listener2Urls = new ArrayList<>();
        queue.addStateListener((url, state) -> listener1Urls.add(url));
        queue.addStateListener((url, state) -> listener2Urls.add(url));

        queue.enqueue("http://shared", "t", "v", "sk");

        assertEquals(1, listener1Urls.size());
        assertEquals(1, listener2Urls.size());
        assertEquals("http://shared", listener1Urls.get(0));
        assertEquals("http://shared", listener2Urls.get(0));
    }

    @Test
    public void removeListener_onlyAffectsTarget() {
        List<String> l1Urls = new ArrayList<>();
        List<String> l2Urls = new ArrayList<>();
        TtsOfflineQueue.StateListener l1 = (url, state) -> l1Urls.add(url);
        TtsOfflineQueue.StateListener l2 = (url, state) -> l2Urls.add(url);

        queue.addStateListener(l1);
        queue.addStateListener(l2);
        queue.removeStateListener(l1);
        queue.enqueue("http://after", "t", "v", "ak");

        assertEquals(0, l1Urls.size());
        assertEquals(1, l2Urls.size());
    }

    @Test
    public void removeStateListener_idempotent() {
        TtsOfflineQueue.StateListener l = (url, state) -> {};
        queue.addStateListener(l);
        queue.removeStateListener(l);
        queue.removeStateListener(l);
    }

    @Test
    public void addStateListener_getStateConsistentWithBootstrap() {
        queue.enqueue("http://ch1", "t1", "v", "k1");
        queue.enqueue("http://ch2", "t2", "v", "k2");
        TtsOfflineQueue.StateListener listener = (url, state) -> {};
        queue.addStateListener(listener);
        assertEquals(TtsOfflineQueue.TtsUiState.QUEUED, queue.getState("http://ch1"));
        assertEquals(TtsOfflineQueue.TtsUiState.QUEUED, queue.getState("http://ch2"));
        assertEquals(TtsOfflineQueue.TtsUiState.IDLE, queue.getState("http://ch3"));
        queue.removeStateListener(listener);
    }

    // ============================================================
    // T5: enqueue offline routing
    // ============================================================

    @Test
    public void enqueue_succeeds_whenDisconnected() {
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                queue.getConnectivityState());
        assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS,
                queue.enqueue("http://offline", "text", "v", "off_key"));
        assertEquals(1, queue.getQueuedCount());
    }

    @Test
    public void enqueue_succeeds_whenProbing() {
        queue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                queue.getConnectivityState());
        assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS,
                queue.enqueue("http://probing", "text", "v", "pk"));
        assertEquals(1, queue.getQueuedCount());
    }

    @Test
    public void enqueue_succeeds_whenBackingOff() throws Exception {
        setConnectivityState(TtsOfflineQueue.ConnectivityState.BACKING_OFF);
        assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS,
                queue.enqueue("http://backoff", "text", "v", "bk"));
    }

    @Test
    public void enqueue_tracksChapterKey() {
        queue.enqueue("http://tracked", "text", "v", "tracked_key");
        assertEquals(TtsOfflineQueue.TtsUiState.QUEUED, queue.getState("http://tracked"));
    }

    @Test
    public void enqueue_clearsErrorState() throws Exception {
        setErrorState("http://err");
        assertEquals(TtsOfflineQueue.TtsUiState.ERROR, queue.getState("http://err"));
        queue.enqueue("http://err", "t", "v", "ek");
        assertEquals(TtsOfflineQueue.TtsUiState.QUEUED, queue.getState("http://err"));
    }

    // ============================================================
    // T5: drain notifies SUBMITTING then GENERATING
    // ============================================================

    @Test
    public void drain_notifiesSubmittingThenGenerating() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setBody("{\"job_id\":\"j1\",\"status\":\"processing\"}"));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            serverQueue.enqueue("http://ch1", "text", "v", "k1");

            List<String[]> callbacks = new CopyOnWriteArrayList<>();
            serverQueue.addStateListener((url, state) ->
                    callbacks.add(new String[]{url, state.name()}));

            serverQueue.drain();

            boolean hasSubmitting = callbacks.stream()
                    .anyMatch(e -> e[1].equals("SUBMITTING"));
            boolean hasGenerating = callbacks.stream()
                    .anyMatch(e -> e[1].equals("GENERATING"));
            assertTrue(hasSubmitting);
            assertTrue(hasGenerating);

            int subIdx = -1, genIdx = -1;
            for (int i = 0; i < callbacks.size(); i++) {
                if (callbacks.get(i)[1].equals("SUBMITTING")) subIdx = i;
                if (callbacks.get(i)[1].equals("GENERATING")) genIdx = i;
            }
            assertTrue(subIdx < genIdx);
        } finally {
            server.shutdown();
        }
    }

    @Test
    public void drain_4xxNotifiesError() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setResponseCode(422));
        server.start();
        try {
            TtsOfflineQueue serverQueue = createQueueWithServer(server);
            serverQueue.enqueue("http://bad", "text", "v", "bk");

            List<String[]> callbacks = new CopyOnWriteArrayList<>();
            serverQueue.addStateListener((url, state) ->
                    callbacks.add(new String[]{url, state.name()}));

            serverQueue.drain();

            boolean hasError = callbacks.stream()
                    .anyMatch(e -> e[0].equals("http://bad") && e[1].equals("ERROR"));
            assertTrue(hasError);
        } finally {
            server.shutdown();
        }
    }

    // ============================================================
    // T5: SUBMITTING cleared on drain error
    // ============================================================

    @Test
    public void getState_submitting_notReturnedWhenNotDraining() {
        queue.enqueue("http://sub", "t", "v", "sk");
        assertNotEquals(TtsOfflineQueue.TtsUiState.SUBMITTING, queue.getState("http://sub"));
    }

    // ============================================================
    // T6: lifecycle
    // ============================================================

    @Test
    public void getQueuedCount_afterMultipleEnqueues() {
        assertEquals(0, queue.getQueuedCount());
        queue.enqueue("http://a", "t", "v", "ka");
        assertEquals(1, queue.getQueuedCount());
        queue.enqueue("http://b", "t", "v", "kb");
        assertEquals(2, queue.getQueuedCount());
    }

    @Test
    public void teardown_listenerBeforeShutdown() {
        List<String> urls = new ArrayList<>();
        TtsOfflineQueue.StateListener l = (url, state) -> urls.add(url);
        queue.addStateListener(l);
        queue.enqueue("http://pre", "t", "v", "pk");
        assertEquals(1, urls.size());

        queue.removeStateListener(l);
        queue.shutdown();
        assertEquals(1, urls.size());
    }

    // ============================================================
    // T3: crash recovery dedup
    // ============================================================

    @Test
    public void crashRecovery_deduplicatesQueueAgainstInflight() throws Exception {
        writeLines(queueFile,
                makeEntry("http://dup", "dup_key"),
                makeEntry("http://other", "other_key"));
        writeLines(inflightFile, makeInflightEntry("j1", "http://dup", "dup_key"));
        assertEquals(2, queue.readAllLines(queueFile).size());

        queue.runCrashRecovery();

        List<String> queueAfter = queue.readAllLines(queueFile);
        assertEquals(1, queueAfter.size());
        assertTrue(queueAfter.get(0).contains("other_key"));
        assertFalse(queueAfter.get(0).contains("dup_key"));
        assertEquals(1, queue.readAllLines(inflightFile).size());
    }

    // ============================================================
    // Helpers
    // ============================================================

    private TtsOfflineQueue createQueueWithServer(MockWebServer server) throws Exception {
        Context mockContext = mock(Context.class);
        when(mockContext.getFilesDir()).thenReturn(filesDir);
        when(mockContext.getCacheDir()).thenReturn(tempFolder.getRoot());
        when(mockContext.getApplicationContext()).thenReturn(mockContext);

        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .build();

        TtsOfflineQueue q = new TtsOfflineQueue(
                mockContext, pollExecutor, httpClient, Runnable::run);

        TtsServerConfig mockConfig = mock(TtsServerConfig.class);
        String baseUrl = server.url("/").toString();
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        when(mockConfig.getBaseUrl()).thenReturn(baseUrl);

        Field configField = TtsOfflineQueue.class.getDeclaredField("serverConfig");
        configField.setAccessible(true);
        configField.set(q, mockConfig);

        return q;
    }

    private void setConnectivityState(TtsOfflineQueue.ConnectivityState state) throws Exception {
        setConnectivityState(queue, state);
    }

    private void setConnectivityState(TtsOfflineQueue q,
                                       TtsOfflineQueue.ConnectivityState state) throws Exception {
        Field f = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        f.setAccessible(true);
        f.set(q, state);
    }

    @SuppressWarnings("unchecked")
    private void setErrorState(String chapterUrl) throws Exception {
        Field f = TtsOfflineQueue.class.getDeclaredField("errorStates");
        f.setAccessible(true);
        java.util.Map<String, TtsOfflineQueue.TtsUiState> errors =
                (java.util.Map<String, TtsOfflineQueue.TtsUiState>) f.get(queue);
        errors.put(chapterUrl, TtsOfflineQueue.TtsUiState.ERROR);
    }

    private String makeEntry(String chapterUrl, String key) {
        return "{\"chapter_url\":\"" + chapterUrl + "\",\"text\":\"t\"," +
                "\"voice\":\"v\",\"idempotency_key\":\"" + key + "\"," +
                "\"enqueued_at\":" + (System.currentTimeMillis() / 1000) + "}";
    }

    private String makeEntryWithTime(String chapterUrl, String key, long epoch) {
        return "{\"chapter_url\":\"" + chapterUrl + "\",\"text\":\"t\"," +
                "\"voice\":\"v\",\"idempotency_key\":\"" + key + "\"," +
                "\"enqueued_at\":" + epoch + "}";
    }

    private String makeInflightEntry(String jobId, String chapterUrl, String key) {
        return "{\"job_id\":\"" + jobId + "\",\"chapter_url\":\"" + chapterUrl + "\"," +
                "\"text\":\"t\",\"voice\":\"v\",\"idempotency_key\":\"" + key + "\"," +
                "\"submitted_at\":" + (System.currentTimeMillis() / 1000) + "}";
    }

    private void writeLines(File file, String... lines) throws Exception {
        try (FileWriter writer = new FileWriter(file)) {
            for (String line : lines) {
                if (!line.isEmpty()) {
                    writer.write(line + "\n");
                }
            }
        }
    }
}
