package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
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
import okio.Buffer;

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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class CachedPlaybackCoordinatorTest {
    private static final String CACHE_KEY = "chapter";

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private MockWebServer server;
    private Context context;
    private SharedPreferences preferences;
    private TtsJobClient client;
    private AudioCacheManager cacheManager;
    private File cacheDir;

    @Before
    public void setUp() throws Exception {
        resetClientStatics();
        server = new MockWebServer();
        server.start();

        context = mock(Context.class);
        File contextCacheDir = temporaryFolder.newFolder("cache");
        cacheDir = new File(contextCacheDir, "tts_audio");
        when(context.getCacheDir()).thenReturn(contextCacheDir);
        when(context.getApplicationContext()).thenReturn(context);

        preferences = mock(SharedPreferences.class);
        String baseUrl = server.url("/").toString();
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        when(preferences.getString(anyString(), anyString())).thenReturn(baseUrl);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(preferences);

        cacheManager = new AudioCacheManager(cacheDir,
                new File(contextCacheDir, "tts_cache_meta.json"), 1024 * 1024);
        client = new TtsJobClient(context, cacheManager);
        setConnected(client);
    }

    @After
    public void tearDown() throws Exception {
        if (client != null) {
            client.cancelAll();
            client.shutdownOfflineQueue();
            shutdownExecutor("ioExecutor");
            shutdownExecutor("playbackRevalidationExecutor");
            shutdownExecutor("pollExecutor");
            shutdownExecutor("headerDeadlineExecutor");
        }
        if (server != null) server.shutdown();
    }

    @Test
    public void cachedPlayOfLoadedKeyReleasesBeforeReplacement() throws Exception {
        byte[] oldBytes = bytes("old-loaded-file");
        byte[] newBytes = bytes("new-replacement-file");
        AudioCacheManager.CacheSnapshot loadedSnapshot = storeAndLoad(oldBytes);
        FakePlaybackService service = new FakePlaybackService(CACHE_KEY,
                loadedSnapshot.file);
        List<String> order = new ArrayList<>();
        client.afterCachedReplacementCommitForTesting = () -> order.add("commit");
        server.enqueue(audioResponse(newBytes));

        File selected = client.revalidateCachedAudio(chapterUrl(), loadedSnapshot, true,
                (key, stillActive) -> {
                    assertEquals(CACHE_KEY, key);
                    assertTrue(stillActive.getAsBoolean());
                    order.add("release");
                    service.releaseLoadedKey(key);
                    cacheManager.clearLoadedKey(key);
                    return CompletableFuture.completedFuture(null);
                }).get(5, TimeUnit.SECONDS);
        CachedPlaybackCoordinator.installFromStart(selected, (file, positionMs) -> {
            order.add("play:" + positionMs);
            service.installAndPlay(file, positionMs);
            cacheManager.markLoaded(CACHE_KEY);
        });

        assertEquals(Arrays.asList("release", "commit", "play:0"), order);
        assertArrayEquals(newBytes, Files.readAllBytes(selected.toPath()));
        assertEquals(CACHE_KEY, service.loadedKey);
        assertTrue(service.usable);
        assertEquals(1, server.getRequestCount());
    }

    @Test
    public void failedCommitKeepsOldFilePlayable() throws Exception {
        byte[] oldBytes = bytes("old-file-remains-playable");
        byte[] newBytes = bytes("verified-but-not-committed");
        AudioCacheManager.CacheSnapshot loadedSnapshot = storeAndLoad(oldBytes);
        FakePlaybackService service = new FakePlaybackService(CACHE_KEY,
                loadedSnapshot.file);
        cacheManager.beforeReplacementRenameForTesting = () -> {
            throw new IllegalStateException("synthetic rename failure");
        };
        server.enqueue(audioResponse(newBytes));

        File selected = client.revalidateCachedAudio(chapterUrl(), loadedSnapshot, true,
                (key, stillActive) -> {
                    assertTrue(stillActive.getAsBoolean());
                    service.releaseLoadedKey(key);
                    cacheManager.clearLoadedKey(key);
                    return CompletableFuture.completedFuture(null);
                }).get(5, TimeUnit.SECONDS);
        CachedPlaybackCoordinator.installFromStart(selected, service::installAndPlay);

        assertEquals(loadedSnapshot.file.getCanonicalFile(), selected.getCanonicalFile());
        assertEquals(loadedSnapshot.file.getCanonicalFile(), service.lastFile.getCanonicalFile());
        assertEquals(0L, service.lastPositionMs);
        assertArrayEquals(oldBytes, Files.readAllBytes(service.lastFile.toPath()));
        assertEquals(1, server.getRequestCount());
    }

    @Test
    public void seekAfterSameKeyPrefetchReadsUnchangedLoadedFileBytes() throws Exception {
        byte[] loadedBytes = bytes("loaded-audio-used-for-seek");
        byte[] newerBytes = bytes("new-audio-must-wait-for-next-play");
        AudioCacheManager.CacheSnapshot loadedSnapshot = storeAndLoad(loadedBytes);
        FakePlaybackService service = new FakePlaybackService(CACHE_KEY,
                loadedSnapshot.file);
        server.enqueue(audioResponse(newerBytes));

        File selected = client.revalidateCachedAudio(chapterUrl(), loadedSnapshot, false, null)
                .get(5, TimeUnit.SECONDS);

        assertEquals(loadedSnapshot.file.getCanonicalFile(), selected.getCanonicalFile());
        assertTrue(cacheManager.isLoaded(CACHE_KEY));
        assertEquals(loadedSnapshot.token, cacheManager.snapshot(CACHE_KEY).token);
        assertArrayEquals(loadedBytes, service.readForSeek());
        assertArrayEquals(loadedBytes, Files.readAllBytes(selected.toPath()));
        assertEquals(1, server.getRequestCount());
    }

    private AudioCacheManager.CacheSnapshot storeAndLoad(byte[] bytes) throws Exception {
        File temporary = File.createTempFile("seed-", ".tmp", cacheDir);
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(bytes);
        }
        cacheManager.storeAudio(CACHE_KEY, temporary);
        return cacheManager.markLoaded(CACHE_KEY);
    }

    private String chapterUrl() {
        return server.url("/chapter").toString();
    }

    private static MockResponse audioResponse(byte[] bytes) throws Exception {
        return new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", strongEtag(bytes))
                .setBody(new Buffer().write(bytes));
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

    private static void setConnected(TtsJobClient target) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        field.setAccessible(true);
        field.set(target.getOfflineQueue(), TtsOfflineQueue.ConnectivityState.CONNECTED);
    }

    private static void resetClientStatics() throws Exception {
        Field field = TtsServerConfig.class.getDeclaredField("instance");
        field.setAccessible(true);
        field.set(null, null);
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

    private static final class FakePlaybackService {
        String loadedKey;
        File loadedFile;
        File lastFile;
        long lastPositionMs = -1;
        boolean usable = true;

        FakePlaybackService(String loadedKey, File loadedFile) {
            this.loadedKey = loadedKey;
            this.loadedFile = loadedFile;
        }

        void releaseLoadedKey(String key) {
            if (key.equals(loadedKey)) {
                loadedKey = null;
                loadedFile = null;
            }
        }

        void installAndPlay(File file, long positionMs) {
            if (!usable) throw new AssertionError("service was destroyed");
            lastFile = file;
            lastPositionMs = positionMs;
            loadedKey = CACHE_KEY;
            loadedFile = file;
        }

        byte[] readForSeek() throws Exception {
            return Files.readAllBytes(loadedFile.toPath());
        }
    }
}
