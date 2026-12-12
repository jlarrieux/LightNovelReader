package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.net.Uri;
import android.os.Handler;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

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
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.jeannius.lightnovelreader.sync.ReadingPositionRepository;
import com.jeannius.lightnovelreader.sync.ReadingPositionSyncClient;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

public class ChapterAutoAdvancePolicyTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private int audioFileSequence;

    @Test
    public void naturalEndAdvancesForMatchingCandidateWithoutSleep() {
        assertTrue(ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(false, true, true));
    }

    @Test
    public void endOfChapterSleepTakesPrecedence() {
        assertFalse(ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(true, true, true));
    }

    @Test
    public void naturalEndStopsWhenCandidateBelongsToAnotherSource() {
        assertFalse(ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(false, true, false));
    }

    @Test
    public void forwardSkipToEndNeverAdvances() {
        assertFalse(ChapterAutoAdvancePolicy.shouldAdvanceOnForwardSkipToEnd());
    }

    @Test
    public void serviceRejectsCandidateWhoseSnapshotWasAlreadyReplaced() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        fixture.storeAudio("next-key");

        assertFalse(fixture.service.setNextChapterCandidate(candidate));
        assertNull(getField(fixture.service, "nextChapterCandidate"));
    }

    @Test
    public void serviceStopsWhenCandidateSnapshotChangesBeforeNaturalEnd() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));
        fixture.storeAudio("next-key");

        completeChapter(fixture.service, true);

        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertNull(fixture.service.getCurrentChapterUrl());
        assertNull(getField(fixture.service, "nextChapterCandidate"));
        assertFalse(fixture.cacheManager.isLoaded("current-key"));
        verify(fixture.player, never()).setMediaItem(any());
    }

    @Test
    public void serviceKeepsCandidateWhenEndOfChapterSleepTakesPrecedence() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));
        setField(fixture.service, "isSleepTimerEndOfChapter", true);

        completeChapter(fixture.service, true);

        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertSame(candidate, getField(fixture.service, "nextChapterCandidate"));
        assertFalse(fixture.cacheManager.isLoaded("next-key"));
        verify(fixture.player, never()).setMediaItem(any());
    }

    @Test
    public void serviceKeepsCandidateForAnotherReaderSource() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "current-source", "current-key");
        NextChapterCandidate candidate =
                candidate("other-source", "other-next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));

        completeChapter(fixture.service, true);

        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertSame(candidate, getField(fixture.service, "nextChapterCandidate"));
        assertFalse(fixture.cacheManager.isLoaded("next-key"));
        verify(fixture.player, never()).setMediaItem(any());
    }

    @Test
    public void serviceAdvancesPlayerMetadataAndPlaybackCallbacks() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));

        List<TtsPlaybackService.NotificationContent> notificationUpdates = new ArrayList<>();
        doAnswer(invocation -> {
            notificationUpdates.add(fixture.service.notificationContent());
            return null;
        }).when(fixture.service).updateNotification();

        String audioUri = confirmed.file.toURI().toString();
        Uri parsedUri = mock(Uri.class);
        try (MockedStatic<Uri> uriParser = mockStatic(Uri.class)) {
            uriParser.when(() -> Uri.parse(audioUri)).thenReturn(parsedUri);
            completeChapter(fixture.service, true);
            uriParser.verify(() -> Uri.parse(audioUri));
        }

        verify(fixture.service, never()).onReadingPositionAdvanced(any());

        assertEquals("next", fixture.service.getCurrentChapterUrl());
        assertEquals("next-key", getField(fixture.service, "currentCacheKey"));
        assertTrue(fixture.cacheManager.isLoaded("next-key"));
        assertFalse(fixture.cacheManager.isLoaded("current-key"));
        assertNull(getField(fixture.service, "nextChapterCandidate"));

        ArgumentCaptor<MediaItem> mediaItem = ArgumentCaptor.forClass(MediaItem.class);
        InOrder playerCalls = inOrder(fixture.player);
        playerCalls.verify(fixture.player).stop();
        playerCalls.verify(fixture.player).clearMediaItems();
        playerCalls.verify(fixture.player).setMediaItem(mediaItem.capture());
        playerCalls.verify(fixture.player).prepare();
        playerCalls.verify(fixture.player).play();
        assertSame(parsedUri, mediaItem.getValue().localConfiguration.uri);

        List<TtsPlaybackState> states = new ArrayList<>();
        List<String> progressEvents = new ArrayList<>();
        fixture.service.addPlaybackStateListener(new PlaybackStateListener() {
            @Override
            public void onPlaybackStateChanged(TtsPlaybackState state, String chapterUrl) {
                states.add(state);
                assertEquals("next", chapterUrl);
            }

            @Override
            public void onPlaybackProgressChanged(
                    String chapterUrl, long positionMs, long durationMs) {
                progressEvents.add(chapterUrl + ":" + positionMs + ":" + durationMs);
            }
        });

        Player.Listener listener = fixture.service.createPlayerListener();
        listener.onPlaybackStateChanged(Player.STATE_BUFFERING);
        listener.onIsPlayingChanged(true);
        verify(fixture.service).onReadingPositionAdvanced(candidate);
        verify(fixture.positionRepository).saveReadingPosition(
                "next", "Parsed chapter", "previous", "following", null);
        when(fixture.player.getCurrentPosition()).thenReturn(250L);
        when(fixture.player.getDuration()).thenReturn(1000L);
        fixture.service.dispatchPlaybackProgress();

        assertEquals(List.of(TtsPlaybackState.BUFFERING, TtsPlaybackState.PLAYING), states);
        assertEquals(List.of("next:250:1000"), progressEvents);
        assertEquals(3, notificationUpdates.size());
        for (TtsPlaybackService.NotificationContent content : notificationUpdates) {
            assertEquals("Novel title", content.title);
            assertEquals("Chapter 2", content.text);
        }
    }

    @Test
    public void serviceCommitsStartedCandidateOnceAndContainsPositionWriteFailure()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));
        doThrow(new IllegalStateException("local write failed"))
                .when(fixture.positionRepository).saveReadingPosition(
                        "next", "Parsed chapter", "previous", "following", null);

        completeChapter(fixture.service, true);
        verify(fixture.service, never()).onReadingPositionAdvanced(any());
        verify(fixture.player).play();

        Player.Listener listener = fixture.service.createPlayerListener();
        listener.onIsPlayingChanged(true);

        assertEquals(TtsPlaybackState.PLAYING, fixture.service.getPlaybackState());
        verify(fixture.service).onReadingPositionAdvanced(candidate);
        verify(fixture.positionRepository).saveReadingPosition(
                "next", "Parsed chapter", "previous", "following", null);
        listener.onIsPlayingChanged(true);
        verify(fixture.service, times(1)).onReadingPositionAdvanced(candidate);
        verify(fixture.positionRepository, times(1)).saveReadingPosition(
                "next", "Parsed chapter", "previous", "following", null);

        completeChapter(fixture.service, true);
        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        verify(fixture.service, times(1)).onReadingPositionAdvanced(candidate);

        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setResponseCode(500));
        server.start();
        try {
            java.lang.reflect.Constructor<ReadingPositionSyncClient> constructor =
                    ReadingPositionSyncClient.class.getDeclaredConstructor(
                            String.class, String.class, OkHttpClient.class);
            constructor.setAccessible(true);
            ReadingPositionSyncClient syncClient = constructor.newInstance(
                    server.url("").toString().replaceAll("/$", ""), "test-device",
                    new OkHttpClient.Builder().build());
            CountDownLatch syncFinished = new CountDownLatch(1);
            AtomicInteger callbackCount = new AtomicInteger();
            AtomicReference<Boolean> syncSucceeded = new AtomicReference<>();
            syncClient.syncPosition("https://example.test/novel", "Novel",
                    "https://example.test/novel/chapter-2", null, null,
                    (url, success, httpCode, error) -> {
                        callbackCount.incrementAndGet();
                        syncSucceeded.set(success);
                        syncFinished.countDown();
                    });

            assertTrue(syncFinished.await(5, TimeUnit.SECONDS));
            assertFalse(syncSucceeded.get());
            assertEquals(1, callbackCount.get());
            RecordedRequest failedRequest = server.takeRequest(5, TimeUnit.SECONDS);
            assertNotNull(failedRequest);
            assertEquals("POST", failedRequest.getMethod());
            assertNull(server.takeRequest(200, TimeUnit.MILLISECONDS));
            assertEquals(1, server.getRequestCount());
        } finally {
            server.shutdown();
        }
    }

    private ServiceFixture newServiceFixture() throws Exception {
        File cacheDir = tempFolder.newFolder("cache");
        File metaFile = new File(tempFolder.getRoot(), "cache-meta.json");
        AudioCacheManager cacheManager = new AudioCacheManager(cacheDir, metaFile, 1024 * 1024);
        ExoPlayer player = mock(ExoPlayer.class);
        TtsPlaybackService service = mock(
                TtsPlaybackService.class, Answers.CALLS_REAL_METHODS);
        setField(service, "player", player);
        setField(service, "handler", mock(Handler.class));
        setField(service, "listeners", new CopyOnWriteArrayList<PlaybackStateListener>());
        setField(service, "playbackState", TtsPlaybackState.PLAYING);
        ReadingPositionRepository positionRepository = mock(ReadingPositionRepository.class);
        setField(service, "readingPositionRepository", positionRepository);
        service.setAudioCacheManager(cacheManager);
        doNothing().when(service).updateNotification();
        doNothing().when(service).stopForeground(anyInt());
        doNothing().when(service).stopSelf();
        return new ServiceFixture(cacheManager, player, service, positionRepository);
    }

    private AudioCacheManager.CacheSnapshot storeAudio(
            AudioCacheManager manager, String key) throws Exception {
        File tempAudio = tempFolder.newFile(
                key + "-source-" + audioFileSequence++ + ".opus");
        try (FileOutputStream output = new FileOutputStream(tempAudio)) {
            output.write(("audio for " + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        manager.storeAudio(key, tempAudio);
        return manager.snapshot(key);
    }

    private NextChapterCandidate candidate(String sourceUrl, String chapterUrl, String cacheKey,
                                           AudioCacheManager.CacheSnapshot snapshot) {
        return new NextChapterCandidate(sourceUrl, chapterUrl, cacheKey, snapshot,
                "Parsed chapter", "Chapter 2", "previous", "following",
                "Novel title", "Chapter 2");
    }

    private void setCurrentChapter(TtsPlaybackService service, String url, String cacheKey)
            throws Exception {
        setField(service, "currentChapterUrl", url);
        setField(service, "currentCacheKey", cacheKey);
    }

    private void completeChapter(TtsPlaybackService service, boolean naturalEnd) throws Exception {
        Method method = TtsPlaybackService.class.getDeclaredMethod(
                "handleChapterCompletion", boolean.class);
        method.setAccessible(true);
        method.invoke(service, naturalEnd);
    }

    private Object getField(Object target, String name) throws Exception {
        Field field = TtsPlaybackService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = TtsPlaybackService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private final class ServiceFixture {
        final AudioCacheManager cacheManager;
        final ExoPlayer player;
        final TtsPlaybackService service;
        final ReadingPositionRepository positionRepository;

        ServiceFixture(AudioCacheManager cacheManager, ExoPlayer player,
                       TtsPlaybackService service,
                       ReadingPositionRepository positionRepository) {
            this.cacheManager = cacheManager;
            this.player = player;
            this.service = service;
            this.positionRepository = positionRepository;
        }

        AudioCacheManager.CacheSnapshot storeAudio(String key) throws Exception {
            return ChapterAutoAdvancePolicyTest.this.storeAudio(cacheManager, key);
        }
    }
}
