package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;

import com.jeannius.lightnovelreader.URLHandler;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import okhttp3.mockwebserver.Dispatcher;
import okio.Buffer;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class TtsJobClientPrerenderTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private static final String SAMPLE_CHAPTER =
            "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement";
    private static final String SAMPLE_TEXT = "Hello world — chapter text body.";

    private MockWebServer server;
    private TtsJobClient client;
    private final List<TtsJobClient> additionalClients = new ArrayList<>();
    private Context context;
    private TtsOfflineQueue offlineQueue;
    private AudioCacheManager cacheManager;
    private File cacheDir;
    private File legacyQueueFile;
    private SharedPreferences prefs;

    @Before
    public void setUp() throws Exception {
        resetClientStatics();
        server = new MockWebServer();
        server.start();

        context = mock(Context.class);
        File filesDir = tempFolder.newFolder("files");
        legacyQueueFile = new File(filesDir, "tts_job_queue.jsonl");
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
            shutdownClient(client);
        }
        for (TtsJobClient additionalClient : additionalClients) {
            shutdownClient(additionalClient);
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
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void prerenderedSnapshotResultIsTheRevisionInstalledByTheLookup() throws Exception {
        byte[] audio = "revision-bound-audio".getBytes(StandardCharsets.UTF_8);
        server.enqueue(audioResponse(audio, strongEtag(audio)));

        AudioCacheManager.CacheSnapshot confirmed = client
                .fetchPrerenderedAudioWithSnapshot(SAMPLE_TEXT, SAMPLE_CHAPTER)
                .get(5, TimeUnit.SECONDS);

        String key = TtsJobClient.buildIdempotencyKey(
                SAMPLE_CHAPTER, SAMPLE_TEXT, TtsJobClient.VOICE);
        assertNotNull(confirmed);
        assertEquals(key, confirmed.key);
        assertTrue(cacheManager.isCurrent(confirmed));
        assertSame(confirmed.token, cacheManager.snapshot(key).token);
    }

    @Test
    public void prerenderedHitRecreatesPurgedCacheDirectory() throws Exception {
        byte[] oldBytes = "vanished-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot vanished = storeCached("vanished", oldBytes);
        assertTrue(new File(cacheDir, "vanished.opus").delete());
        assertTrue(cacheDir.delete());
        assertFalse(cacheManager.has(vanished.key));
        assertEquals(0, cacheManager.getTotalSize());

        byte[] audio = "OggS-after-purge".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg; codecs=opus")
                .setBody(new Buffer().write(audio)));

        File result = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER)
                .get(5, TimeUnit.SECONDS);

        assertTrue(cacheDir.isDirectory());
        assertArrayEquals(audio, Files.readAllBytes(result.toPath()));
        assertEquals(audio.length, cacheManager.getTotalSize());
    }

    @Test
    public void exactEtag304UsesHashOfLegacyCachedBytesWithoutBody() throws Exception {
        byte[] cachedBytes = "legacy-audio-without-validator-metadata"
                .getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("legacy", cachedBytes);
        String etag = strongEtag(cachedBytes);
        server.enqueue(new MockResponse().setResponseCode(304).setHeader("ETag", etag));

        File selected = client.revalidateCachedAudio(SAMPLE_CHAPTER, snapshot, true, null)
                .get(5, TimeUnit.SECONDS);

        assertEquals(snapshot.file.getCanonicalFile(), selected.getCanonicalFile());
        assertArrayEquals(cachedBytes, Files.readAllBytes(selected.toPath()));
        RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(etag, request.getHeader("If-None-Match"));
        assertEquals(1, server.getRequestCount());
        assertEquals(0, lookupTemps().length);
    }

    @Test
    public void cachedSnapshotRevalidationReturnsTheExact304Revision() throws Exception {
        AudioCacheManager.CacheSnapshot snapshot = storeCached(
                "exact-304", "unchanged-audio".getBytes(StandardCharsets.UTF_8));
        server.enqueue(new MockResponse().setResponseCode(304)
                .setHeader("ETag", strongEtag(Files.readAllBytes(snapshot.file.toPath()))));

        AudioCacheManager.CacheSnapshot confirmed = client
                .revalidateCachedAudioWithSnapshot(SAMPLE_CHAPTER, snapshot, false, null)
                .get(5, TimeUnit.SECONDS);

        assertSame(snapshot, confirmed);
        assertTrue(cacheManager.isCurrent(confirmed));
    }

    @Test
    public void replacementRevalidationReturnsItsCommittedSnapshot() throws Exception {
        byte[] original = "old-cached-audio".getBytes(StandardCharsets.UTF_8);
        byte[] replacement = "verified-new-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("replace-snapshot", original);
        server.enqueue(audioResponse(replacement, strongEtag(replacement)));

        AudioCacheManager.CacheSnapshot confirmed = client
                .revalidateCachedAudioWithSnapshot(SAMPLE_CHAPTER, snapshot, false, null)
                .get(5, TimeUnit.SECONDS);

        assertTrue(cacheManager.isCurrent(confirmed));
        assertNotSame(snapshot.token, confirmed.token);
        assertArrayEquals(replacement, Files.readAllBytes(confirmed.file.toPath()));
    }

    @Test
    public void playbackRevalidationDoesNotWaitBehindStalledBackgroundDownload()
            throws Exception {
        byte[] cachedBytes = bytes("cached-audio-remains-playable");
        AudioCacheManager.CacheSnapshot snapshot = storeCached("isolated-playback", cachedBytes);
        byte[] backgroundBytes = new byte[64 * 1024];
        Arrays.fill(backgroundBytes, (byte) 3);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(backgroundBytes))
                .throttleBody(1024, 100, TimeUnit.MILLISECONDS));
        CompletableFuture<File> background = client.fetchPrerenderedAudio(
                SAMPLE_TEXT, SAMPLE_CHAPTER);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        String backgroundKey = TtsJobClient.buildIdempotencyKey(
                SAMPLE_CHAPTER, SAMPLE_TEXT, TtsJobClient.VOICE);
        awaitLookupTempContainsBytes(backgroundKey);
        assertFalse("background response should remain incomplete", background.isDone());

        try {
            server.enqueue(new MockResponse().setResponseCode(304)
                    .setHeader("ETag", strongEtag(cachedBytes)));
            File selected = client.revalidateCachedAudio(
                    SAMPLE_CHAPTER, snapshot, true, null).get(5, TimeUnit.SECONDS);

            assertEquals(snapshot.file.getCanonicalFile(), selected.getCanonicalFile());
            assertEquals(2, server.getRequestCount());
        } finally {
            background.cancel(true);
            awaitIoIdle();
        }
    }

    @Test
    public void headerDeadlineUsesDedicatedScheduler() throws Exception {
        Field pollField = TtsJobClient.class.getDeclaredField("pollExecutor");
        Field deadlineField = TtsJobClient.class.getDeclaredField("headerDeadlineExecutor");
        pollField.setAccessible(true);
        deadlineField.setAccessible(true);

        assertNotSame(pollField.get(client), deadlineField.get(client));
    }

    @Test
    public void invalid304RetriesOnceWithinOriginalHeaderBudget() throws Exception {
        byte[] cachedBytes = "retry-keeps-same-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("retry", cachedBytes);
        AtomicLong clock = new AtomicLong(1_000L);
        ManualDeadlineScheduler deadlines = new ManualDeadlineScheduler();
        TtsJobClient deadlineClient = injectedClient(clock, deadlines);
        AtomicInteger requests = new AtomicInteger();
        String cachedEtag = strongEtag(cachedBytes);
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (requests.getAndIncrement() == 0) {
                    clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(2500));
                    return new MockResponse().setResponseCode(304);
                }
                clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(400));
                return new MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "audio/ogg")
                        .setHeader("ETag", cachedEtag)
                        .setBody(new Buffer().write(cachedBytes));
            }
        });

        File selected = deadlineClient.revalidateCachedAudio(
                SAMPLE_CHAPTER, snapshot, true, null).get(5, TimeUnit.SECONDS);

        assertEquals(snapshot.file.getCanonicalFile(), selected.getCanonicalFile());
        assertEquals(2, server.getRequestCount());
        assertEquals(2, deadlines.delays.size());
        assertEquals(TtsJobClient.PLAYBACK_HEADER_BUDGET_NANOS,
                deadlines.delays.get(0).longValue());
        assertEquals(TimeUnit.MILLISECONDS.toNanos(500), deadlines.delays.get(1).longValue());
        RecordedRequest conditional = server.takeRequest(1, TimeUnit.SECONDS);
        RecordedRequest retry = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(conditional);
        assertNotNull(retry);
        assertNotNull(conditional.getHeader("If-None-Match"));
        assertNull(retry.getHeader("If-None-Match"));
    }

    @Test
    public void lateHeadersCancelAndFallBackToCachedAudio() throws Exception {
        byte[] cachedBytes = "still-playable-after-timeout".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("late", cachedBytes);
        ManualDeadlineScheduler deadlines = new ManualDeadlineScheduler();
        TtsJobClient deadlineClient = injectedClient(new AtomicLong(), deadlines);
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));

        CompletableFuture<File> future = deadlineClient.revalidateCachedAudio(
                SAMPLE_CHAPTER, snapshot, true, null);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        deadlines.fireLatest();

        File selected = future.get(5, TimeUnit.SECONDS);
        assertEquals(snapshot.file.getCanonicalFile(), selected.getCanonicalFile());
        assertArrayEquals(cachedBytes, Files.readAllBytes(selected.toPath()));
        assertEquals(1, server.getRequestCount());
        assertEquals("header_timeout", deadlineClient.lastCachedRevalidationOutcomeForTesting);
    }

    @Test
    public void timelyHeadersDisarmDeadlineBeforeSlowProgressingBody() throws Exception {
        byte[] cachedBytes = "old-audio".getBytes(StandardCharsets.UTF_8);
        byte[] replacementBytes = new byte[16 * 1024];
        Arrays.fill(replacementBytes, (byte) 31);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("slow-body", cachedBytes);
        ManualDeadlineScheduler deadlines = new ManualDeadlineScheduler();
        TtsJobClient deadlineClient = injectedClient(new AtomicLong(), deadlines);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", strongEtag(replacementBytes))
                .setBodyDelay(700, TimeUnit.MILLISECONDS)
                .setBody(new Buffer().write(replacementBytes)));

        CompletableFuture<File> future = deadlineClient.revalidateCachedAudio(
                SAMPLE_CHAPTER, snapshot, true, null);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertTrue(deadlines.headerDisarmed.await(5, TimeUnit.SECONDS));
        assertFalse("body should still be pending after headers", future.isDone());

        File selected = future.get(5, TimeUnit.SECONDS);
        assertArrayEquals(replacementBytes, Files.readAllBytes(selected.toPath()));
        assertTrue(deadlines.latestWasCancelled.get());
    }

    @Test
    public void invalidBodyOrFailedCommitKeepsCachedAudio() throws Exception {
        byte[] cachedBytes = "old-valid-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("invalid", cachedBytes);
        byte[] wrongBytes = "wrong-digest-body".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", strongEtag("other-body".getBytes(StandardCharsets.UTF_8)))
                .setBody(new Buffer().write(wrongBytes)));

        File afterMismatch = client.revalidateCachedAudio(
                SAMPLE_CHAPTER, snapshot, false, null).get(5, TimeUnit.SECONDS);
        assertEquals(snapshot.file.getCanonicalFile(), afterMismatch.getCanonicalFile());
        assertArrayEquals(cachedBytes, Files.readAllBytes(snapshot.file.toPath()));

        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", strongEtag(wrongBytes))
                .setBody(new Buffer().write(wrongBytes)));
        cacheManager.beforeReplacementRenameForTesting = () -> {
            throw new IllegalStateException("synthetic commit refusal");
        };
        File afterCommitFailure = client.revalidateCachedAudio(
                SAMPLE_CHAPTER, cacheManager.snapshot("invalid"), false, null)
                .get(5, TimeUnit.SECONDS);

        assertEquals(snapshot.file.getCanonicalFile(), afterCommitFailure.getCanonicalFile());
        assertArrayEquals(cachedBytes, Files.readAllBytes(snapshot.file.toPath()));
        assertEquals(cachedBytes.length, cacheManager.getTotalSize());
        assertEquals(0, lookupTemps().length);
    }

    @Test
    public void cancellationBeforeCommitPreservesOldCacheAndAfterCommitRetainsReplacement()
            throws Exception {
        byte[] oldBytes = "cancel-old-audio".getBytes(StandardCharsets.UTF_8);
        byte[] newBytes = "cancel-new-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("cancel-refresh", oldBytes);
        server.enqueue(audioResponse(newBytes, strongEtag(newBytes)));
        CountDownLatch beforeCommit = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        client.beforeCachedReplacementCommitForTesting = () -> {
            beforeCommit.countDown();
            await(allowCommit);
        };
        CompletableFuture<File> before = client.revalidateCachedAudio(
                SAMPLE_CHAPTER, snapshot, false, null);
        assertTrue(beforeCommit.await(5, TimeUnit.SECONDS));
        assertTrue(before.cancel(true));
        allowCommit.countDown();
        awaitIoIdle();
        assertArrayEquals(oldBytes, Files.readAllBytes(snapshot.file.toPath()));
        assertEquals(0, lookupTemps().length);

        client.beforeCachedReplacementCommitForTesting = null;
        server.enqueue(audioResponse(newBytes, strongEtag(newBytes)));
        CountDownLatch afterCommit = new CountDownLatch(1);
        CountDownLatch completeFuture = new CountDownLatch(1);
        client.afterCachedReplacementCommitForTesting = () -> {
            afterCommit.countDown();
            await(completeFuture);
        };
        CompletableFuture<File> after = client.revalidateCachedAudio(
                SAMPLE_CHAPTER, cacheManager.snapshot("cancel-refresh"), false, null);
        assertTrue(afterCommit.await(5, TimeUnit.SECONDS));
        AtomicReference<Boolean> cancelled = new AtomicReference<>();
        CountDownLatch cancelStarted = new CountDownLatch(1);
        Thread cancelThread = new Thread(() -> {
            cancelStarted.countDown();
            cancelled.set(after.cancel(true));
        });
        cancelThread.start();
        assertTrue(cancelStarted.await(5, TimeUnit.SECONDS));
        completeFuture.countDown();

        File selected = after.get(5, TimeUnit.SECONDS);
        cancelThread.join(5000);
        assertEquals(Boolean.FALSE, cancelled.get());
        assertArrayEquals(newBytes, Files.readAllBytes(selected.toPath()));
        assertArrayEquals(newBytes, Files.readAllBytes(snapshot.file.toPath()));
        assertEquals(0, lookupTemps().length);
    }

    @Test
    public void staleSnapshotExactEtag304DoesNotBlessAReplacement() throws Exception {
        byte[] oldBytes = "captured-old-audio".getBytes(StandardCharsets.UTF_8);
        byte[] currentBytes = "concurrent-current-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot captured = storeCached("stale-304", oldBytes);
        server.enqueue(new MockResponse().setResponseCode(304).setHeader("ETag", strongEtag(oldBytes)));
        client.afterCachedResponseHeadersForTesting = () -> storeCachedUnchecked(
                captured.key, currentBytes);

        assertNotReady(client.revalidateCachedAudio(
                SAMPLE_CHAPTER, captured, false, null));

        assertArrayEquals(currentBytes, Files.readAllBytes(captured.file.toPath()));
        assertEquals(1, server.getRequestCount());
        assertEquals(0, lookupTemps().length);
    }

    @Test
    public void staleSnapshotExactEtag304WithoutCurrentEntryReturnsNotReady() throws Exception {
        byte[] oldBytes = "captured-old-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot captured = storeCached("stale-304-gone", oldBytes);
        server.enqueue(new MockResponse().setResponseCode(304).setHeader("ETag", strongEtag(oldBytes)));
        client.afterCachedResponseHeadersForTesting = () -> {
            try {
                assertTrue(cacheManager.removeAudio(captured.key));
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        };

        assertNotReady(client.revalidateCachedAudio(
                SAMPLE_CHAPTER, captured, false, null));
        assertEquals(1, server.getRequestCount());
        assertFalse(captured.file.exists());
    }

    @Test
    public void staleSnapshotSameDigest200DoesNotBlessAReplacement() throws Exception {
        byte[] oldBytes = "captured-same-audio".getBytes(StandardCharsets.UTF_8);
        byte[] currentBytes = "concurrent-newer-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot captured = storeCached("stale-same", oldBytes);
        server.enqueue(audioResponse(oldBytes, strongEtag(oldBytes)));
        client.afterCachedResponseHeadersForTesting = () -> storeCachedUnchecked(
                captured.key, currentBytes);

        assertNotReady(client.revalidateCachedAudio(
                SAMPLE_CHAPTER, captured, false, null));

        assertArrayEquals(currentBytes, Files.readAllBytes(captured.file.toPath()));
        assertEquals(currentBytes.length, cacheManager.getTotalSize());
    }

    @Test
    public void staleSnapshotSameDigest200WithoutCurrentEntryReturnsNotReady() throws Exception {
        byte[] oldBytes = "captured-same-audio".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot captured = storeCached("stale-same-gone", oldBytes);
        server.enqueue(audioResponse(oldBytes, strongEtag(oldBytes)));
        client.afterCachedResponseHeadersForTesting = () -> {
            try {
                assertTrue(cacheManager.removeAudio(captured.key));
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        };

        assertNotReady(client.revalidateCachedAudio(
                SAMPLE_CHAPTER, captured, false, null));
        assertFalse(captured.file.exists());
    }

    @Test
    public void staleSnapshotReplacementCommitDoesNotBlessConcurrentFile()
            throws Exception {
        byte[] oldBytes = "captured-old-audio".getBytes(StandardCharsets.UTF_8);
        byte[] responseBytes = "verified-response-audio".getBytes(StandardCharsets.UTF_8);
        byte[] concurrentBytes = "concurrent-wins".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot captured = storeCached("stale-replacement", oldBytes);
        server.enqueue(audioResponse(responseBytes, strongEtag(responseBytes)));
        client.afterCachedResponseHeadersForTesting = () -> storeCachedUnchecked(
                captured.key, concurrentBytes);

        assertNotReady(client.revalidateCachedAudio(
                SAMPLE_CHAPTER, captured, false, null));

        assertArrayEquals(concurrentBytes, Files.readAllBytes(captured.file.toPath()));
        assertEquals(concurrentBytes.length, cacheManager.getTotalSize());
        assertEquals(0, lookupTemps().length);
    }

    @Test
    public void cachedRevalidationSkipsHttpWhenNotConnected() throws Exception {
        byte[] cachedBytes = "offline-cache".getBytes(StandardCharsets.UTF_8);
        AudioCacheManager.CacheSnapshot snapshot = storeCached("offline", cachedBytes);
        setConnectivityState(TtsOfflineQueue.ConnectivityState.DISCONNECTED);

        File selected = client.revalidateCachedAudio(
                SAMPLE_CHAPTER, snapshot, true, null).get(5, TimeUnit.SECONDS);

        assertEquals(snapshot.file.getCanonicalFile(), selected.getCanonicalFile());
        assertArrayEquals(cachedBytes, Files.readAllBytes(selected.toPath()));
        assertEquals(0, server.getRequestCount());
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
            assertFalse(legacyQueueFile.exists());
        }
        assertEquals(misses.size(), server.getRequestCount());
    }

    @Test
    public void lookupConnectivityFailureReturnsNotReadyWithoutQueueWrite() throws Exception {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START));

        assertNotReady(client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER));

        assertEquals(1, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
        assertEquals(TtsOfflineQueue.ConnectivityState.CONNECTED,
                offlineQueue.getConnectivityState());
    }

    @Test
    public void invalidLookupUrlConstructionReturnsNotReadyWithoutRequestOrQueueWrite() throws Exception {
        when(prefs.getString(anyString(), anyString())).thenReturn("not a valid URL");

        assertNotReady(client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER));

        assertEquals(0, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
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
        assertEquals(1, lookupTemps().length);
        assertTrue(lookupTemps()[0].getName().startsWith("prerender-" + key + "-"));
        assertTrue(future.cancel(true));
        continueCommit.countDown();
        awaitIoIdle();

        assertFalse(new File(cacheDir, key + ".opus").exists());
        assertEquals(0, lookupTemps().length);
        assertFalse(cacheManager.has(key));
        assertEquals(0, cacheManager.getTotalSize());
        assertEquals(0, cacheManager.getEntryCount());
        assertFalse(legacyQueueFile.exists());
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
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void eachLookupUsesItsOwnTemporaryFile() throws Exception {
        CountDownLatch beforeCommits = new CountDownLatch(2);
        List<String> tempNames = new java.util.concurrent.CopyOnWriteArrayList<>();
        client.beforePrerenderCacheCommitForTesting = () -> {
            File[] files = lookupTemps();
            assertEquals(1, files.length);
            tempNames.add(files[0].getName());
            beforeCommits.countDown();
        };
        server.enqueue(audioResponse("first-audio"));
        server.enqueue(audioResponse("second-audio"));

        File first = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER)
                .get(5, TimeUnit.SECONDS);
        File second = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER)
                .get(5, TimeUnit.SECONDS);

        assertNotNull(first);
        assertNotNull(second);
        assertTrue(beforeCommits.await(5, TimeUnit.SECONDS));
        assertEquals(2, tempNames.size());
        assertFalse(tempNames.get(0).equals(tempNames.get(1)));
        assertEquals(0, lookupTemps().length);
    }

    @Test
    public void cancelledSameKeyLookupCannotDeleteOrBreakNewPlayAudio() throws Exception {
        String key = TtsJobClient.buildIdempotencyKey(
                SAMPLE_CHAPTER, SAMPLE_TEXT, TtsJobClient.VOICE);

        byte[] bodyReadAudio = new byte[64 * 1024];
        Arrays.fill(bodyReadAudio, (byte) 7);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(new Buffer().write(bodyReadAudio))
                .throttleBody(1024, 100, TimeUnit.MILLISECONDS));
        server.enqueue(audioResponse("body-read-new-play-audio"));

        CompletableFuture<File> bodyReadOlder =
                client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        awaitLookupTempContainsBytes(key);
        assertTrue(bodyReadOlder.cancel(true));

        File bodyReadPlay = client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER)
                .get(5, TimeUnit.SECONDS);
        byte[] bodyReadPlayAudio = "body-read-new-play-audio".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(bodyReadPlayAudio, Files.readAllBytes(bodyReadPlay.toPath()));
        awaitNoLookupTemps();
        assertPlaybackServiceCanUseCachedFile(bodyReadPlay, key);
        cacheManager.clearLoadedKey(key);

        server.enqueue(audioResponse("commit-older-audio"));
        server.enqueue(audioResponse("commit-new-play-audio"));
        TtsJobClient newerClient = new TtsJobClient(context, cacheManager);
        additionalClients.add(newerClient);
        setConnected(newerClient);
        CountDownLatch afterCommit = new CountDownLatch(1);
        CountDownLatch continueCompletion = new CountDownLatch(1);
        AtomicBoolean pauseFirstCommit = new AtomicBoolean(true);
        client.afterPrerenderCacheCommitForTesting = () -> {
            if (pauseFirstCommit.compareAndSet(true, false)) {
                afterCommit.countDown();
                await(continueCompletion);
            }
        };
        CompletableFuture<File> older =
                client.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER);

        assertTrue(afterCommit.await(10, TimeUnit.SECONDS));
        byte[] newerPlayAudio = "commit-new-play-audio".getBytes(StandardCharsets.UTF_8);
        File newerPlay;
        try {
            assertTrue(new File(cacheDir, key + ".opus").exists());
            client.cancelAll();
            newerPlay = newerClient.fetchPrerenderedAudio(SAMPLE_TEXT, SAMPLE_CHAPTER)
                    .get(10, TimeUnit.SECONDS);
            assertArrayEquals(newerPlayAudio, Files.readAllBytes(newerPlay.toPath()));
        } finally {
            continueCompletion.countDown();
        }
        awaitIoIdle(client);
        awaitNoLookupTemps();

        assertArrayEquals(newerPlayAudio,
                Files.readAllBytes(new File(cacheDir, key + ".opus").toPath()));
        assertTrue(cacheManager.has(key));
        assertPlaybackServiceCanUseCachedFile(newerPlay, key);
    }

    @Test
    public void cancelAllDoesNotDeleteOwnedReconciliationTempFile() throws Exception {
        File reconciliationTmp = new File(cacheDir, "reconcile-legacy-job-123.tmp");
        Files.write(reconciliationTmp.toPath(), "in-flight-audio".getBytes(StandardCharsets.UTF_8));

        client.cancelAll();

        assertTrue(reconciliationTmp.exists());
    }

    @Test
    public void constructionRemovesOnlyOwnedStaleTemporaryFiles() throws Exception {
        File secondCacheRoot = tempFolder.newFolder("second-cache-root");
        File secondCacheDir = new File(secondCacheRoot, "tts_audio");
        assertTrue(secondCacheDir.mkdir());
        File staleLookup = new File(secondCacheDir, "prerender-dead-lookup.tmp");
        File staleCachedLookup = new File(secondCacheDir, "cached-dead-lookup.tmp");
        File staleReconcile = new File(secondCacheDir, "reconcile-dead-job.tmp");
        File staleLegacy = new File(secondCacheDir,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.opus.tmp");
        File unrelatedTmp = new File(secondCacheDir, "unrelated.tmp");
        File linkedTmp = new File(secondCacheDir, "prerender-linked.tmp");
        File cachedAudio = new File(secondCacheDir, "preserve.opus");
        File matchingDirectory = new File(secondCacheDir, "prerender-directory.tmp");
        for (File file : Arrays.asList(staleLookup, staleCachedLookup, staleReconcile, staleLegacy,
                unrelatedTmp, cachedAudio)) {
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write("preserve-test-content".getBytes(StandardCharsets.UTF_8));
            }
        }
        Files.createSymbolicLink(linkedTmp.toPath(), unrelatedTmp.toPath());
        assertTrue(matchingDirectory.mkdir());

        Context secondContext = mock(Context.class);
        when(secondContext.getFilesDir()).thenReturn(tempFolder.newFolder("second-files"));
        when(secondContext.getCacheDir()).thenReturn(secondCacheRoot);
        when(secondContext.getApplicationContext()).thenReturn(secondContext);
        when(secondContext.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);
        AudioCacheManager secondCacheManager = new AudioCacheManager(secondCacheDir,
                new File(secondCacheRoot, "tts_cache_meta.json"), 1024 * 1024);
        TtsJobClient secondClient = new TtsJobClient(secondContext, secondCacheManager);

        assertFalse(staleLookup.exists());
        assertFalse(staleCachedLookup.exists());
        assertFalse(staleReconcile.exists());
        assertFalse(staleLegacy.exists());
        assertTrue(Files.isSymbolicLink(linkedTmp.toPath()));
        assertTrue(unrelatedTmp.exists());
        assertTrue(cachedAudio.exists());
        assertTrue(matchingDirectory.isDirectory());

        File addedAfterConstruction = new File(secondCacheDir,
                "prerender-added-after-construction.tmp");
        try (FileOutputStream output = new FileOutputStream(addedAfterConstruction)) {
            output.write("owned-by-a-live-client".getBytes(StandardCharsets.UTF_8));
        }
        TtsJobClient repeatedClient = new TtsJobClient(secondContext, secondCacheManager);
        assertTrue(addedAfterConstruction.exists());

        secondClient.shutdownOfflineQueue();
        shutdownExecutor(secondClient, "ioExecutor");
        shutdownExecutor(secondClient, "playbackRevalidationExecutor");
        shutdownExecutor(secondClient, "pollExecutor");
        shutdownExecutor(secondClient, "headerDeadlineExecutor");
        repeatedClient.shutdownOfflineQueue();
        shutdownExecutor(repeatedClient, "ioExecutor");
        shutdownExecutor(repeatedClient, "playbackRevalidationExecutor");
        shutdownExecutor(repeatedClient, "pollExecutor");
        shutdownExecutor(repeatedClient, "headerDeadlineExecutor");
    }

    @Test
    public void constructionBoundsStaleTemporaryFileCleanup() throws Exception {
        File secondCacheRoot = tempFolder.newFolder("bounded-cache-root");
        File secondCacheDir = new File(secondCacheRoot, "tts_audio");
        assertTrue(secondCacheDir.mkdir());
        for (int index = 0; index < 130; index++) {
            File stale = new File(secondCacheDir, "prerender-stale-" + index + ".tmp");
            try (FileOutputStream output = new FileOutputStream(stale)) {
                output.write(1);
            }
        }

        Context secondContext = mock(Context.class);
        when(secondContext.getFilesDir()).thenReturn(tempFolder.newFolder("bounded-files"));
        when(secondContext.getCacheDir()).thenReturn(secondCacheRoot);
        when(secondContext.getApplicationContext()).thenReturn(secondContext);
        when(secondContext.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);
        AudioCacheManager secondCacheManager = new AudioCacheManager(secondCacheDir,
                new File(secondCacheRoot, "tts_cache_meta.json"), 1024 * 1024);
        TtsJobClient secondClient = new TtsJobClient(secondContext, secondCacheManager);

        File[] remaining = secondCacheDir.listFiles((directory, name) ->
                name.startsWith("prerender-stale-") && name.endsWith(".tmp"));
        assertNotNull(remaining);
        assertEquals(2, remaining.length);

        secondClient.shutdownOfflineQueue();
        shutdownExecutor(secondClient, "ioExecutor");
        shutdownExecutor(secondClient, "playbackRevalidationExecutor");
        shutdownExecutor(secondClient, "pollExecutor");
        shutdownExecutor(secondClient, "headerDeadlineExecutor");
    }

    private MockResponse audioResponse(String content) {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setBody(content);
    }

    private MockResponse audioResponse(byte[] content, String etag) {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", etag)
                .setBody(new Buffer().write(content));
    }

    private AudioCacheManager.CacheSnapshot storeCached(String key, byte[] audio)
            throws Exception {
        File temp = File.createTempFile("legacy-cache-", ".tmp", cacheDir);
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(audio);
        }
        cacheManager.storeAudio(key, temp);
        return cacheManager.snapshot(key);
    }

    private void storeCachedUnchecked(String key, byte[] audio) {
        try {
            storeCached(key, audio);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private TtsJobClient injectedClient(AtomicLong clock, ManualDeadlineScheduler deadlines)
            throws Exception {
        TtsJobClient target = new TtsJobClient(context, cacheManager, URLHandler.getClient(),
                clock::get, deadlines);
        additionalClients.add(target);
        setConnected(target);
        return target;
    }

    private static String strongEtag(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte value : digest) hex.append(String.format("%02x", value & 0xff));
        return "\"sha256-" + hex + "\"";
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static final class ManualDeadlineScheduler implements TtsJobClient.DeadlineScheduler {
        final List<Long> delays = new java.util.concurrent.CopyOnWriteArrayList<>();
        final CountDownLatch headerDisarmed = new CountDownLatch(1);
        final AtomicBoolean latestWasCancelled = new AtomicBoolean();
        private final AtomicReference<Runnable> latestDeadline = new AtomicReference<>();

        @Override
        public TtsJobClient.DeadlineHandle schedule(Runnable deadline, long delayNanos) {
            delays.add(delayNanos);
            latestDeadline.set(deadline);
            AtomicBoolean cancelled = new AtomicBoolean();
            latestWasCancelled.set(false);
            return () -> {
                if (cancelled.compareAndSet(false, true)) {
                    latestWasCancelled.set(true);
                    headerDisarmed.countDown();
                }
            };
        }

        void fireLatest() {
            Runnable deadline = latestDeadline.get();
            assertNotNull("deadline should be armed before the request", deadline);
            deadline.run();
        }
    }

    private File createTmpFile(String key, byte[] content) throws Exception {
        File tmp = new File(cacheDir, key + ".opus.tmp");
        try (FileOutputStream output = new FileOutputStream(tmp)) {
            output.write(content);
        }
        return tmp;
    }

    private File[] lookupTemps() {
        File[] files = cacheDir.listFiles((dir, name) ->
                (name.startsWith("prerender-") || name.startsWith("cached-"))
                        && name.endsWith(".tmp"));
        return files != null ? files : new File[0];
    }

    private void awaitLookupTempContainsBytes(String key) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            for (File file : lookupTemps()) {
                if (file.getName().startsWith("prerender-" + key + "-") && file.length() > 0) {
                    return;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Lookup did not write partial response bytes");
    }

    private void awaitNoLookupTemps() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (lookupTemps().length == 0) return;
            Thread.sleep(10);
        }
        assertEquals(0, lookupTemps().length);
    }

    private void assertPlaybackServiceCanUseCachedFile(File audioFile, String key)
            throws Exception {
        assertEquals(new File(cacheDir, key + ".opus").getCanonicalFile(),
                audioFile.getCanonicalFile());
        ExoPlayer player = mock(ExoPlayer.class);
        TtsPlaybackService playbackService =
                mock(TtsPlaybackService.class, Answers.CALLS_REAL_METHODS);
        setField(playbackService, "audioCacheManager", cacheManager);
        setField(playbackService, "player", player);
        setField(playbackService, "playbackState", TtsPlaybackState.STOPPED);
        long preparationId = 1L;
        setField(playbackService, "preparationRequestId", preparationId);
        setField(playbackService, "preparationForegroundRequestId", preparationId);
        setField(playbackService, "latestPreparationRequestId", preparationId);
        setField(playbackService, "serviceStarted", true);
        setField(playbackService, "listeners", new CopyOnWriteArrayList<>());
        doNothing().when(playbackService).updateNotification();

        String audioUri = audioFile.toURI().toString();
        Uri parsedUri = mock(Uri.class);
        try (MockedStatic<Uri> uriParser = mockStatic(Uri.class)) {
            uriParser.when(() -> Uri.parse(audioUri)).thenReturn(parsedUri);
            playbackService.play(SAMPLE_CHAPTER, key, preparationId);

            ArgumentCaptor<MediaItem> mediaItem = ArgumentCaptor.forClass(MediaItem.class);
            InOrder playerCalls = inOrder(player);
            playerCalls.verify(player).stop();
            playerCalls.verify(player).clearMediaItems();
            playerCalls.verify(player).setMediaItem(mediaItem.capture());
            playerCalls.verify(player).prepare();
            playerCalls.verify(player).play();
            assertSame(parsedUri, mediaItem.getValue().localConfiguration.uri);
            uriParser.verify(() -> Uri.parse(audioUri));
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private int outgoingQueueLineCount() throws Exception {
        if (!legacyQueueFile.exists()) return 0;
        return Files.readAllLines(legacyQueueFile.toPath(), StandardCharsets.UTF_8).size();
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
        setConnected(client);
    }

    private void setConnected(TtsJobClient target) throws Exception {
        Field connectivityField = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        connectivityField.setAccessible(true);
        connectivityField.set(target.getOfflineQueue(), TtsOfflineQueue.ConnectivityState.CONNECTED);
    }

    private void setConnectivityState(TtsOfflineQueue.ConnectivityState state) throws Exception {
        Field connectivityField = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        connectivityField.setAccessible(true);
        connectivityField.set(client.getOfflineQueue(), state);
    }

    private void awaitIoIdle() throws Exception {
        awaitIoIdle(client);
    }

    private void awaitIoIdle(TtsJobClient target) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField("ioExecutor");
        field.setAccessible(true);
        ExecutorService executor = (ExecutorService) field.get(target);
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
        shutdownExecutor(client, fieldName);
    }

    private void shutdownClient(TtsJobClient target) throws Exception {
        target.cancelAll();
        target.shutdownOfflineQueue();
        shutdownExecutor(target, "ioExecutor");
        shutdownExecutor(target, "playbackRevalidationExecutor");
        shutdownExecutor(target, "pollExecutor");
        shutdownExecutor(target, "headerDeadlineExecutor");
    }

    private void shutdownExecutor(TtsJobClient target, String fieldName) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object executor = field.get(target);
        if (executor instanceof ExecutorService) {
            ((ExecutorService) executor).shutdownNow();
        } else if (executor instanceof ScheduledExecutorService) {
            ((ScheduledExecutorService) executor).shutdownNow();
        }
    }
}
