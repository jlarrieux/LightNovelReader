package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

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
    private final List<TtsJobClient> extraClients = new ArrayList<>();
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
            shutdownExecutor("playbackRevalidationExecutor");
            shutdownExecutor("pollExecutor");
            shutdownExecutor("headerDeadlineExecutor");
        }
        for (TtsJobClient extraClient : extraClients) {
            extraClient.cancelAll();
            extraClient.shutdownOfflineQueue();
            shutdownExecutor(extraClient, "ioExecutor");
            shutdownExecutor(extraClient, "playbackRevalidationExecutor");
            shutdownExecutor(extraClient, "pollExecutor");
            shutdownExecutor(extraClient, "headerDeadlineExecutor");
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
    public void prefetchDeliversTheConfirmedSnapshotAndChapterMetadata() throws Exception {
        String sourceUrl = server.url("/source").toString();
        String chapterUrl = server.url("/chapter").toString();
        server.enqueue(chapterResponse("Prefetched candidate text"));
        server.enqueue(audioResponse("candidate-audio"));
        AtomicReference<NextChapterCandidate> received = new AtomicReference<>();

        prefetcher.prefetch(sourceUrl, chapterUrl, "Novel title", localhostSynonym(),
                BLOCKLIST, received::set);
        awaitPrefetch();

        NextChapterCandidate candidate = received.get();
        assertNotNull(candidate);
        assertEquals(sourceUrl, candidate.sourceChapterUrl);
        assertEquals(chapterUrl, candidate.chapterUrl);
        assertEquals(TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(chapterHtml("Prefetched candidate text")),
                TtsJobClient.VOICE), candidate.cacheKey);
        assertTrue(cacheManager.isCurrent(candidate.cacheSnapshot));
        assertEquals("Novel title", candidate.notificationTitle);
        assertEquals(chapterUrl, candidate.notificationText);
        assertEquals(2, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void chapterPrefetcherPreservesReplayCopyIdentityOnConfirmedCandidate()
            throws Exception {
        String sourceUrl = server.url("/source-copy").toString();
        String chapterUrl = server.url("/chapter-copy").toString();
        server.enqueue(chapterResponse("Replay copy chapter text"));
        server.enqueue(audioResponse("copy-candidate-audio"));
        AtomicReference<NextChapterCandidate> received = new AtomicReference<>();

        prefetcher.prefetch(sourceUrl, chapterUrl, "Novel title", localhostSynonym(),
                BLOCKLIST, 731L, received::set);
        awaitPrefetch();

        NextChapterCandidate candidate = received.get();
        assertNotNull(candidate);
        assertEquals(731L, candidate.replayCopyId);
        assertEquals(sourceUrl, candidate.sourceChapterUrl);
        assertEquals(chapterUrl, candidate.chapterUrl);
        assertTrue(cacheManager.isCurrent(candidate.cacheSnapshot));
        assertEquals(2, server.getRequestCount());
    }

    @Test
    public void prefetchRevalidatesAlreadyCachedAudio() throws Exception {
        String chapterUrl = server.url("/chapter").toString();
        String html = chapterHtml("Cached chapter text");
        byte[] cachedAudio = "cached".getBytes(StandardCharsets.UTF_8);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody(html));
        server.enqueue(new MockResponse().setResponseCode(304)
                .setHeader("ETag", strongEtag(cachedAudio)));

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
        RecordedRequest audioRequest = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(contentRequest);
        assertNotNull(audioRequest);
        assertEquals("GET", contentRequest.getMethod());
        assertEquals("GET", audioRequest.getMethod());
        assertTrue(audioRequest.getPath().startsWith(
                "/api/tts/prerendered-audio?chapter_url="));
        assertEquals(strongEtag(cachedAudio), audioRequest.getHeader("If-None-Match"));
        assertEquals(2, server.getRequestCount());
        assertArrayEquals(cachedAudio, Files.readAllBytes(
                new File(cacheDir, key + ".opus").toPath()));
        assertFalse(legacyQueueFile.exists());
    }

    @Test
    public void cached304KeepsEntryWithoutDownloadingBody() throws Exception {
        String chapterUrl = server.url("/cached-304").toString();
        String html = chapterHtml("Unchanged cached chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] cachedAudio = "legacy-prefetch-audio".getBytes(StandardCharsets.UTF_8);
        File cachedFile = storeCache(key, cachedAudio);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(new MockResponse().setResponseCode(304)
                .setHeader("ETag", strongEtag(cachedAudio)));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        RecordedRequest content = server.takeRequest(1, TimeUnit.SECONDS);
        RecordedRequest validation = server.takeRequest(1, TimeUnit.SECONDS);
        assertNotNull(content);
        assertNotNull(validation);
        assertNotNull(validation.getHeader("If-None-Match"));
        assertEquals(2, server.getRequestCount());
        assertArrayEquals(cachedAudio, Files.readAllBytes(cachedFile.toPath()));
        assertEquals(cachedAudio.length, cacheManager.getTotalSize());
    }

    @Test
    public void changedCachedAudioReplacesOnlyCurrentSnapshot() throws Exception {
        String chapterUrl = server.url("/cached-changed").toString();
        String html = chapterHtml("Changed cached chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] oldAudio = "old-cached-audio".getBytes(StandardCharsets.UTF_8);
        byte[] newAudio = "new-server-audio".getBytes(StandardCharsets.UTF_8);
        File cachedFile = storeCache(key, oldAudio);
        File unrelated = storeCache("unrelated", "keep-me".getBytes(StandardCharsets.UTF_8));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(audioResponse(newAudio));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        assertArrayEquals(newAudio, Files.readAllBytes(cachedFile.toPath()));
        assertArrayEquals("keep-me".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(unrelated.toPath()));
        assertEquals(newAudio.length + "keep-me".length(), cacheManager.getTotalSize());
        assertEquals(2, server.getRequestCount());
    }

    @Test
    public void failedCachedRevalidationRetainsEntry() throws Exception {
        String chapterUrl = server.url("/cached-failure").toString();
        String html = chapterHtml("Failed cached chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] oldAudio = "still-usable".getBytes(StandardCharsets.UTF_8);
        File cachedFile = storeCache(key, oldAudio);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(new MockResponse().setResponseCode(503).setBody("ignored body"));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        assertArrayEquals(oldAudio, Files.readAllBytes(cachedFile.toPath()));
        assertTrue(cacheManager.has(key));
        assertEquals(oldAudio.length, cacheManager.getTotalSize());
    }

    @Test
    public void cancelledCachedRevalidationDoesNotCommit() throws Exception {
        String chapterUrl = server.url("/cached-cancel").toString();
        String html = chapterHtml("Cancelled cached chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] oldAudio = "old-cancel-audio".getBytes(StandardCharsets.UTF_8);
        byte[] newAudio = "new-cancel-audio".getBytes(StandardCharsets.UTF_8);
        File cachedFile = storeCache(key, oldAudio);
        CountDownLatch beforeCommit = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        client.beforeCachedReplacementCommitForTesting = () -> {
            beforeCommit.countDown();
            await(allowCommit);
        };
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(audioResponse(newAudio));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertTrue(beforeCommit.await(5, TimeUnit.SECONDS));
        Future<?> task = activePrefetch();
        prefetcher.cancelPrefetch();
        allowCommit.countDown();
        try {
            task.get(5, TimeUnit.SECONDS);
        } catch (CancellationException ignored) {
            // Cancellation is the expected generation boundary.
        }
        awaitIoIdle(client);

        assertArrayEquals(oldAudio, Files.readAllBytes(cachedFile.toPath()));
        assertEquals(oldAudio.length, cacheManager.getTotalSize());
        assertEquals(0, cachedTemps().length);
    }

    @Test
    public void sameKeyPlayAndPrefetchRacePreservesLoadedFile() throws Exception {
        String chapterUrl = server.url("/same-key-race").toString();
        String html = chapterHtml("Same key race chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] oldAudio = "old-race-audio".getBytes(StandardCharsets.UTF_8);
        byte[] prefetchAudio = "prefetch-race-audio".getBytes(StandardCharsets.UTF_8);
        byte[] playAudio = "play-race-wins".getBytes(StandardCharsets.UTF_8);
        File cachedFile = storeCache(key, oldAudio);
        AudioCacheManager.CacheSnapshot captured = cacheManager.snapshot(key);
        CountDownLatch prefetchAtCommit = new CountDownLatch(1);
        CountDownLatch allowPrefetchCommit = new CountDownLatch(1);
        client.beforeCachedReplacementCommitForTesting = () -> {
            prefetchAtCommit.countDown();
            await(allowPrefetchCommit);
        };
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(audioResponse(prefetchAudio));
        server.enqueue(audioResponse(playAudio));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertTrue(prefetchAtCommit.await(5, TimeUnit.SECONDS));

        TtsJobClient playClient = new TtsJobClient(context, cacheManager);
        extraClients.add(playClient);
        setConnectivityState(playClient, TtsOfflineQueue.ConnectivityState.CONNECTED);
        File played = playClient.revalidateCachedAudio(
                chapterUrl, captured, true, null).get(5, TimeUnit.SECONDS);
        assertArrayEquals(playAudio, Files.readAllBytes(played.toPath()));
        assertNotNull(cacheManager.markLoaded(key));
        allowPrefetchCommit.countDown();
        awaitPrefetch();
        shutdownExtraClient(playClient);

        assertArrayEquals(playAudio, Files.readAllBytes(cachedFile.toPath()));
        assertEquals(playAudio.length, cacheManager.getTotalSize());
    }

    @Test
    public void prefetchLeavesLoadedKeyBytesUnchangedWhilePlayingOrPaused() throws Exception {
        String chapterUrl = server.url("/loaded-prefetch").toString();
        String html = chapterHtml("Loaded prefetch chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] oldAudio = "playing-or-paused-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] newAudio = "new-but-not-loaded".getBytes(StandardCharsets.UTF_8);
        File cachedFile = storeCache(key, oldAudio);
        assertNotNull(cacheManager.markLoaded(key));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(audioResponse(newAudio));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        assertArrayEquals(oldAudio, Files.readAllBytes(cachedFile.toPath()));
        assertTrue(cacheManager.isLoaded(key));
        assertEquals(oldAudio.length, cacheManager.getTotalSize());
    }

    @Test
    public void playAndPrefetchRefreshDoesNotDeleteOtherEntry() throws Exception {
        String chapterUrl = server.url("/other-entry-race").toString();
        String html = chapterHtml("Other entry race chapter");
        String key = TtsJobClient.buildIdempotencyKey(
                chapterUrl, parseText(html), TtsJobClient.VOICE);
        byte[] oldPrefetch = "old-prefetch-entry".getBytes(StandardCharsets.UTF_8);
        byte[] newPrefetch = "new-prefetch-entry".getBytes(StandardCharsets.UTF_8);
        byte[] oldPlay = "old-play-entry".getBytes(StandardCharsets.UTF_8);
        byte[] newPlay = "new-play-entry".getBytes(StandardCharsets.UTF_8);
        File prefetchFile = storeCache(key, oldPrefetch);
        File playFile = storeCache("play-entry", oldPlay);
        AudioCacheManager.CacheSnapshot playSnapshot = cacheManager.snapshot("play-entry");
        CountDownLatch beforeCommit = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        client.beforeCachedReplacementCommitForTesting = () -> {
            beforeCommit.countDown();
            await(allowCommit);
        };
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html").setBody(html));
        server.enqueue(audioResponse(newPrefetch));
        server.enqueue(audioResponse(newPlay));

        prefetcher.prefetch(chapterUrl, localhostSynonym(), BLOCKLIST);
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        assertTrue(beforeCommit.await(5, TimeUnit.SECONDS));

        TtsJobClient playClient = new TtsJobClient(context, cacheManager);
        extraClients.add(playClient);
        setConnectivityState(playClient, TtsOfflineQueue.ConnectivityState.CONNECTED);
        File refreshedPlay = playClient.revalidateCachedAudio(
                chapterUrl, playSnapshot, true, null).get(5, TimeUnit.SECONDS);
        assertArrayEquals(newPlay, Files.readAllBytes(refreshedPlay.toPath()));
        prefetcher.cancelPrefetch();
        allowCommit.countDown();
        awaitIoIdle(client);
        shutdownExtraClient(playClient);

        assertArrayEquals(oldPrefetch, Files.readAllBytes(prefetchFile.toPath()));
        assertArrayEquals(newPlay, Files.readAllBytes(playFile.toPath()));
        assertEquals(oldPrefetch.length + newPlay.length, cacheManager.getTotalSize());
        assertEquals(0, cachedTemps().length);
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
        AtomicReference<NextChapterCandidate> unavailableCandidate = new AtomicReference<>();
        server.enqueue(chapterResponse("Missing chapter audio"));
        server.enqueue(new MockResponse().setResponseCode(404)
                .setBody("{\"error\":\"audio_file_missing\"}"));
        prefetcher.prefetch("current-chapter", missUrl, "Novel title", localhostSynonym(),
                BLOCKLIST, unavailableCandidate::set);
        awaitPrefetch();
        assertNull(unavailableCandidate.get());
        assertFalse(legacyQueueFile.exists());

        String errorUrl = server.url("/error").toString();
        server.enqueue(chapterResponse("Unavailable chapter audio"));
        server.enqueue(new MockResponse().setResponseCode(503).setBody("unavailable"));
        prefetcher.prefetch(errorUrl, localhostSynonym(), BLOCKLIST);
        awaitPrefetch();

        assertEquals(7, server.getRequestCount());
        assertFalse(legacyQueueFile.exists());
        assertNoSynthesisSubmission();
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

        AtomicReference<NextChapterCandidate> received = new AtomicReference<>();
        prefetcher.prefetch("source-url", chapterUrl, "Novel", localhostSynonym(),
                BLOCKLIST, received::set);
        RecordedRequest contentRequest = server.takeRequest(5, TimeUnit.SECONDS);
        RecordedRequest audioRequest = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(contentRequest);
        assertNotNull(audioRequest);
        assertTrue(audioRequest.getPath().startsWith(
                "/api/tts/prerendered-audio?chapter_url="));

        Field lookupField = ChapterPrefetcher.class.getDeclaredField("activeLookupFuture");
        lookupField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.concurrent.CompletableFuture<AudioCacheManager.CacheSnapshot> lookup =
                (java.util.concurrent.CompletableFuture<AudioCacheManager.CacheSnapshot>)
                        lookupField.get(prefetcher);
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
        assertNull(received.get());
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

    private MockResponse audioResponse(byte[] content) throws Exception {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", strongEtag(content))
                .setBody(new okio.Buffer().write(content));
    }

    private File storeCache(String key, byte[] audio) throws Exception {
        File temp = File.createTempFile("cached-seed-", ".tmp", cacheDir);
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(audio);
        }
        cacheManager.storeAudio(key, temp);
        return new File(cacheDir, key + ".opus");
    }

    private String strongEtag(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte value : digest) hex.append(String.format("%02x", value & 0xff));
        return "\"sha256-" + hex + "\"";
    }

    private File[] cachedTemps() {
        File[] files = cacheDir.listFiles((directory, name) ->
                name.startsWith("cached-") && name.endsWith(".tmp"));
        return files != null ? files : new File[0];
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
        setConnectivityState(client, state);
    }

    private void setConnectivityState(TtsJobClient target,
                                     TtsOfflineQueue.ConnectivityState state) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        field.setAccessible(true);
        field.set(target.getOfflineQueue(), state);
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

    private void awaitIoIdle(TtsJobClient target) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField("ioExecutor");
        field.setAccessible(true);
        java.util.concurrent.ExecutorService executor =
                (java.util.concurrent.ExecutorService) field.get(target);
        executor.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private void shutdownExtraClient(TtsJobClient target) throws Exception {
        target.cancelAll();
        target.shutdownOfflineQueue();
        shutdownExecutor(target, "ioExecutor");
        shutdownExecutor(target, "playbackRevalidationExecutor");
        shutdownExecutor(target, "pollExecutor");
        shutdownExecutor(target, "headerDeadlineExecutor");
        extraClients.remove(target);
    }

    private void assertNoJobSubmission() throws Exception {
        assertFalse(legacyQueueFile.exists());
        assertEquals(2, server.getRequestCount());
    }

    private void assertNoSynthesisSubmission() throws Exception {
        int requestCount = server.getRequestCount();
        for (int index = 0; index < requestCount; index++) {
            RecordedRequest request = server.takeRequest(1, TimeUnit.SECONDS);
            assertNotNull(request);
            assertFalse(request.getPath().contains("/api/tts/jobs"));
        }
    }

    private void resetClientStatics() throws Exception {
        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
        URLHandler.resetForTesting();
    }

    private void shutdownExecutor(String fieldName) throws Exception {
        shutdownExecutor(client, fieldName);
    }

    private void shutdownExecutor(TtsJobClient target, String fieldName) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object executor = field.get(target);
        if (executor instanceof java.util.concurrent.ExecutorService) {
            ((java.util.concurrent.ExecutorService) executor).shutdownNow();
        }
    }
}
