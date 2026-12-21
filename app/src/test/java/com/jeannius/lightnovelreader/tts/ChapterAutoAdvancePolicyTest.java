package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.net.Uri;
import android.content.Context;
import android.os.Handler;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import com.jeannius.lightnovelreader.SaverLoaderUtils;
import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.model.Novel;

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
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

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
    public void serviceStopsAtCurrentChapterWhenDirectNextAudioIsNotReady() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        setCurrentChapter(fixture.service, "current", "current-key");

        completeChapter(fixture.service, true);

        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertNull(fixture.service.getCurrentChapterUrl());
        assertNull(getField(fixture.service, "nextChapterCandidate"));
        assertFalse(fixture.cacheManager.isLoaded("current-key"));
        verify(fixture.service, never()).onReadingPositionAdvanced(any());
        verify(fixture.player, never()).setMediaItem(any());
    }

    @Test
    public void serviceClearsCandidateWhenEndOfChapterSleepIsSelected() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));

        fixture.service.setSleepTimerEndOfChapter();

        assertNull(getField(fixture.service, "nextChapterCandidate"));

        completeChapter(fixture.service, true);

        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertNull(getField(fixture.service, "nextChapterCandidate"));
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
        assertFalse(fixture.service.setNextChapterCandidate(candidate));
        assertNull(getField(fixture.service, "nextChapterCandidate"));

        completeChapter(fixture.service, true);

        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertNull(getField(fixture.service, "nextChapterCandidate"));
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
        assertEquals("Chapter 2", mediaItem.getValue().mediaMetadata.title.toString());
        assertEquals("Novel title", mediaItem.getValue().mediaMetadata.artist.toString());
        assertEquals(Integer.valueOf(2), mediaItem.getValue().mediaMetadata.trackNumber);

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

    @Test
    public void copyPlaybackRejectsCanonicalCandidateForSameChapterUrl() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "shared-source", "current-key");
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);
        NextChapterCandidate canonical = candidate(
                "shared-source", "shared-next", "next-key", confirmed);

        assertFalse(fixture.service.setNextChapterCandidate(canonical));
        assertNull(getField(fixture.service, "nextChapterCandidate"));
    }

    @Test
    public void canonicalPlaybackRejectsCopyCandidateForSameChapterUrl() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "shared-source", "current-key");
        assertTrue(fixture.service.bindReaderIdentity(0L));
        setField(fixture.service, "playingReplayCopyId", 0L);
        NextChapterCandidate copy = candidate(
                "shared-source", "shared-next", "next-key", confirmed, 23L);

        assertFalse(fixture.service.setNextChapterCandidate(copy));
        assertNull(getField(fixture.service, "nextChapterCandidate"));
    }

    @Test
    public void copyPlaybackRejectsOtherCopyCandidateForSameChapterUrl() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "shared-source", "current-key");
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);
        NextChapterCandidate otherCopy = candidate(
                "shared-source", "shared-next", "next-key", confirmed, 24L);

        assertFalse(fixture.service.setNextChapterCandidate(otherCopy));
        assertNull(getField(fixture.service, "nextChapterCandidate"));
    }

    @Test
    public void serviceOwnedCandidateIsAcceptedAfterReaderUnbindWhenIdentityMatchesPlayingSession()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "copy-source", "current-key");
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);
        ChapterPrefetcher owner = mock(ChapterPrefetcher.class);
        setField(fixture.service, "servicePrefetcher", owner);
        fixture.service.onReaderUnbound();
        NextChapterCandidate candidate = candidate(
                "copy-source", "copy-next", "next-key", confirmed, 23L);

        assertTrue(fixture.service.setServiceOwnedNextChapterCandidate(candidate));
        assertSame(candidate, getField(fixture.service, "nextChapterCandidate"));
        assertSame(owner, getField(fixture.service, "servicePrefetcher"));
        assertEquals(Boolean.FALSE, getField(fixture.service, "readerIdentityBound"));
        assertEquals(Long.valueOf(23L), getField(fixture.service, "boundReaderReplayCopyId"));
        assertEquals(Long.valueOf(23L), fixture.service.getPlayingReplayCopyId());
    }

    @Test
    public void serviceOwnedCandidateIsRejectedAfterReaderUnbindWhenInheritedIdentityDiffersFromPlayingSession()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "copy-source", "current-key");
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);
        fixture.service.onReaderUnbound();
        NextChapterCandidate inherited = candidate(
                "copy-source", "copy-next", "next-key", confirmed, 24L);

        assertFalse(fixture.service.setServiceOwnedNextChapterCandidate(inherited));
        assertNull(getField(fixture.service, "nextChapterCandidate"));

        setField(fixture.service, "playingReplayCopyId", 24L);
        NextChapterCandidate matchesPlayingButNotBoundReader = candidate(
                "copy-source", "copy-next", "next-key", confirmed, 24L);
        assertFalse(fixture.service.setServiceOwnedNextChapterCandidate(
                matchesPlayingButNotBoundReader));
        assertNull(getField(fixture.service, "nextChapterCandidate"));

        setField(fixture.service, "playingReplayCopyId", 23L);
        assertEquals(Long.valueOf(23L), getField(fixture.service, "boundReaderReplayCopyId"));
        assertEquals(Long.valueOf(23L), fixture.service.getPlayingReplayCopyId());
    }

    @Test
    public void openingAnotherIdentityDoesNotRelabelAudioUntilManualPlaybackStarts()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.service.setChapterInfo("Novel title - example.com - Chapter 7",
                "https://example.com/chapter-7");
        AudioCacheManager.CacheSnapshot canonicalNext = fixture.storeAudio("canonical-next-key");
        AudioCacheManager.CacheSnapshot manualAudio = fixture.storeAudio("manual-copy-key");
        setCurrentChapter(fixture.service, "canonical-chapter", "current-key");
        ChapterPrefetcher owner = mock(ChapterPrefetcher.class);
        setField(fixture.service, "servicePrefetcher", owner);

        NextChapterCandidate staleCanonical = candidate(
                "canonical-chapter", "canonical-next", "canonical-next-key", canonicalNext);
        assertTrue(fixture.service.setNextChapterCandidate(staleCanonical));
        setField(fixture.service, "pendingReadingPositionCandidate", staleCanonical);

        assertTrue(fixture.service.bindReaderIdentity(23L));
        assertEquals(Long.valueOf(0L), fixture.service.getPlayingReplayCopyId());
        assertNull(getField(fixture.service, "nextChapterCandidate"));
        assertNull(getField(fixture.service, "pendingReadingPositionCandidate"));
        assertTrue(fixture.service.beginPlaybackPreparation(91L));

        String audioUri = manualAudio.file.toURI().toString();
        Uri parsedUri = mock(Uri.class);
        try (MockedStatic<Uri> uriParser = mockStatic(Uri.class)) {
            uriParser.when(() -> Uri.parse(audioUri)).thenReturn(parsedUri);
            assertTrue(fixture.service.play("copy-chapter", "manual-copy-key", 91L));
            assertNull(fixture.service.getPlayingReplayCopyId());
            ArgumentCaptor<MediaItem> mediaItem = ArgumentCaptor.forClass(MediaItem.class);
            verify(fixture.player).setMediaItem(mediaItem.capture());
            assertEquals("Chapter 7", mediaItem.getValue().mediaMetadata.title.toString());
            assertEquals("Novel title", mediaItem.getValue().mediaMetadata.artist.toString());
            assertEquals("Novel title", mediaItem.getValue().mediaMetadata.albumTitle.toString());
            assertEquals(Integer.valueOf(7), mediaItem.getValue().mediaMetadata.trackNumber);
            fixture.service.createPlayerListener().onIsPlayingChanged(true);
        }

        assertEquals(Long.valueOf(23L), fixture.service.getPlayingReplayCopyId());

        AudioCacheManager.CacheSnapshot copyNext = fixture.storeAudio("copy-next-key");
        NextChapterCandidate currentCopyCandidate = candidate(
                "copy-chapter", "copy-next", "copy-next-key", copyNext, 23L);
        assertTrue(fixture.service.setNextChapterCandidate(currentCopyCandidate));
        setField(fixture.service, "pendingReadingPositionCandidate", currentCopyCandidate);
        assertTrue(fixture.service.bindReaderIdentity(24L));
        assertNull(getField(fixture.service, "nextChapterCandidate"));
        assertNull(getField(fixture.service, "pendingReadingPositionCandidate"));
        assertEquals("changing readers does not relabel current audio", Long.valueOf(23L),
                fixture.service.getPlayingReplayCopyId());

        assertTrue(fixture.service.bindReaderIdentity(23L));
        assertTrue(fixture.service.setNextChapterCandidate(currentCopyCandidate));
        setField(fixture.service, "pendingReadingPositionCandidate", currentCopyCandidate);
        NextChapterCandidate prefetchSource = candidate(
                "copy-previous", "copy-chapter", "copy-next-key", copyNext, 23L);
        setField(fixture.service, "servicePrefetchSourceCandidate", prefetchSource);
        reset(owner);
        assertTrue(fixture.service.bindReaderIdentity(23L));
        verify(owner).cancelPrefetch();
        assertNull(getField(fixture.service, "nextChapterCandidate"));
        assertNull(getField(fixture.service, "pendingReadingPositionCandidate"));
        assertSame(prefetchSource, getField(fixture.service, "servicePrefetchSourceCandidate"));
        assertTrue(ServicePrefetchRestartPolicy.sourceMatchesPlayback(
                prefetchSource.chapterUrl, prefetchSource.replayCopyId, "copy-chapter",
                fixture.service.getPlayingReplayCopyId(), 23L));

        assertTrue(fixture.service.setNextChapterCandidate(currentCopyCandidate));
        setField(fixture.service, "pendingReadingPositionCandidate", currentCopyCandidate);
        assertTrue(fixture.service.bindReaderIdentity(0L));
        assertNull(getField(fixture.service, "nextChapterCandidate"));
        assertNull(getField(fixture.service, "pendingReadingPositionCandidate"));
        assertEquals("binding a canonical reader does not relabel current audio",
                Long.valueOf(23L), fixture.service.getPlayingReplayCopyId());
        verify(owner, atLeastOnce()).cancelPrefetch();

        ServiceFixture unboundFixture = newServiceFixture();
        setField(unboundFixture.service, "boundReaderReplayCopyId", null);
        setField(unboundFixture.service, "readerIdentityBound", false);
        setField(unboundFixture.service, "playingReplayCopyId", null);
        AudioCacheManager.CacheSnapshot unboundManualAudio =
                unboundFixture.storeAudio("unbound-manual-key");
        assertNull(getField(unboundFixture.service, "boundReaderReplayCopyId"));
        assertEquals(Boolean.FALSE, getField(unboundFixture.service, "readerIdentityBound"));
        assertTrue(unboundFixture.service.beginPlaybackPreparation(92L));
        String unboundAudioUri = unboundManualAudio.file.toURI().toString();
        Uri parsedUnboundUri = mock(Uri.class);
        try (MockedStatic<Uri> uriParser = mockStatic(Uri.class)) {
            uriParser.when(() -> Uri.parse(unboundAudioUri)).thenReturn(parsedUnboundUri);
            assertTrue(unboundFixture.service.play("unbound-chapter", "unbound-manual-key",
                    92L));
            assertNull(unboundFixture.service.getPlayingReplayCopyId());
            unboundFixture.service.createPlayerListener().onIsPlayingChanged(true);
        }

        assertNull(unboundFixture.service.getPlayingReplayCopyId());
        assertNull(getField(unboundFixture.service, "pendingManualPlaybackReplayCopyId"));
        assertNull(getField(unboundFixture.service, "boundReaderReplayCopyId"));
        assertEquals(Boolean.FALSE, getField(unboundFixture.service, "readerIdentityBound"));
        AudioCacheManager.CacheSnapshot nextUnboundAudio =
                unboundFixture.storeAudio("unbound-next-key");
        NextChapterCandidate unboundCandidate = candidate("unbound-chapter", "unbound-next",
                "unbound-next-key", nextUnboundAudio);
        assertFalse(unboundFixture.service.setNextChapterCandidate(unboundCandidate));
        assertNull(getField(unboundFixture.service, "nextChapterCandidate"));
    }

    @Test
    public void copyCandidateSaveUsesReplayRowOnlyAndZeroRowsDoNotFallBack() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "copy-source", "current-key");
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);
        NextChapterCandidate candidate = candidate(
                "copy-source", "copy-next", "next-key", confirmed, 23L);
        doReturn(0).when(fixture.service).saveReplayCopyPosition(
                eq(23L), eq("copy-next"), eq("Chapter 2"), anyLong(),
                eq("previous"), eq("following"));
        assertTrue(fixture.service.setNextChapterCandidate(candidate));

        completeChapter(fixture.service, true);
        verify(fixture.service, never()).saveReplayCopyPosition(
                anyLong(), any(), any(), anyLong(), any(), any());
        fixture.service.createPlayerListener().onIsPlayingChanged(true);

        verify(fixture.service).saveReplayCopyPosition(
                eq(23L), eq("copy-next"), eq("Chapter 2"), anyLong(),
                eq("previous"), eq("following"));
        verify(fixture.positionRepository, never()).saveReadingPosition(
                any(), any(), any(), any(), any());
    }

    @Test
    public void canonicalCandidateStillSavesThroughReadingPositionRepository() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate candidate = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(candidate));

        completeChapter(fixture.service, true);
        verify(fixture.positionRepository, never()).saveReadingPosition(
                any(), any(), any(), any(), any());
        fixture.service.createPlayerListener().onIsPlayingChanged(true);

        verify(fixture.positionRepository).saveReadingPosition(
                "next", "Parsed chapter", "previous", "following", null);
        verify(fixture.service, never()).saveReplayCopyPosition(
                anyLong(), any(), any(), anyLong(), any(), any());
    }

    @Test
    public void serviceOwnedPrefetchCarriesCopyIdentityToNextCandidate() throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("copy-current-key");
        AudioCacheManager.CacheSnapshot playingSnapshot = fixture.storeAudio("copy-next-key");
        AudioCacheManager.CacheSnapshot followingSnapshot = fixture.storeAudio("following-key");
        setCurrentChapter(fixture.service, "copy-next", "copy-next-key");
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);

        Context appContext = mock(Context.class);
        doReturn(appContext).when(fixture.service).getApplicationContext();
        ChapterPrefetcher owner = mock(ChapterPrefetcher.class);
        setField(fixture.service, "servicePrefetcher", owner);
        Handler handler = (Handler) getField(fixture.service, "handler");
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return true;
        }).when(handler).post(any(Runnable.class));
        NovelDatabaseHelper database = mock(NovelDatabaseHelper.class);
        Novel novel = mock(Novel.class);
        when(novel.getTitle()).thenReturn("Stored novel");
        Set<String> synonyms = Collections.singleton("saved-synonym");
        Set<String> blocklist = Collections.singleton("saved-block");
        NextChapterCandidate playingCandidate = candidate(
                "copy-source", "copy-next", "copy-next-key", playingSnapshot, 23L);

        try (MockedStatic<NovelDatabaseHelper> databases =
                     mockStatic(NovelDatabaseHelper.class);
             MockedStatic<SaverLoaderUtils> preferenceFiles =
                     mockStatic(SaverLoaderUtils.class)) {
            databases.when(() -> NovelDatabaseHelper.getInstance(appContext))
                    .thenReturn(database);
            when(database.getNovelByUrl("copy-next")).thenReturn(novel);
            preferenceFiles.when(() -> SaverLoaderUtils.loadSetFromLocal(
                    "freeWebNovelSynonyms", appContext)).thenReturn(synonyms);
            preferenceFiles.when(() -> SaverLoaderUtils.loadSetFromLocal(
                    "blockedStrings", appContext)).thenReturn(blocklist);

            Method method = TtsPlaybackService.class.getDeclaredMethod(
                    "startServicePrefetchAfterAdvance", NextChapterCandidate.class);
            method.setAccessible(true);
            method.invoke(fixture.service, playingCandidate);

            ArgumentCaptor<Consumer> callback = ArgumentCaptor.forClass(Consumer.class);
            verify(owner).prefetch(eq("copy-next"), eq("following"), eq("Stored novel"),
                    eq(synonyms), eq(blocklist), eq(23L), callback.capture());
            NextChapterCandidate nextCandidate = candidate(
                    "copy-next", "following", "following-key", followingSnapshot, 23L);
            callback.getValue().accept(nextCandidate);
            assertSame(nextCandidate, getField(fixture.service, "nextChapterCandidate"));
            assertEquals(23L, nextCandidate.replayCopyId);
        }
    }

    @Test
    public void serviceStartsOneDirectPrefetchOnlyAfterAcceptedChapterStartsPlaying()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        fixture.storeAudio("current-key");
        fixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot confirmed = fixture.storeAudio("next-key");
        setCurrentChapter(fixture.service, "source", "current-key");
        NextChapterCandidate accepted = candidate("source", "next", "next-key", confirmed);
        assertTrue(fixture.service.setNextChapterCandidate(accepted));

        Context appContext = mock(Context.class);
        doReturn(appContext).when(fixture.service).getApplicationContext();
        ChapterPrefetcher owner = mock(ChapterPrefetcher.class);
        setField(fixture.service, "servicePrefetcher", owner);
        Handler handler = (Handler) getField(fixture.service, "handler");
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return true;
        }).when(handler).post(any(Runnable.class));

        NovelDatabaseHelper database = mock(NovelDatabaseHelper.class);
        Novel novel = mock(Novel.class);
        when(novel.getTitle()).thenReturn("Stored novel");
        Set<String> synonyms = Collections.singleton("saved-synonym");
        Set<String> blocklist = Collections.singleton("saved-block");

        try (MockedStatic<NovelDatabaseHelper> databases =
                     mockStatic(NovelDatabaseHelper.class);
             MockedStatic<SaverLoaderUtils> preferenceFiles =
                     mockStatic(SaverLoaderUtils.class);
             MockedStatic<Uri> uriParser = mockStatic(Uri.class)) {
            databases.when(() -> NovelDatabaseHelper.getInstance(appContext))
                    .thenReturn(database);
            when(database.getNovelByUrl("next")).thenReturn(novel);
            preferenceFiles.when(() -> SaverLoaderUtils.loadSetFromLocal(
                    "freeWebNovelSynonyms", appContext)).thenReturn(synonyms);
            preferenceFiles.when(() -> SaverLoaderUtils.loadSetFromLocal(
                    "blockedStrings", appContext)).thenReturn(blocklist);
            Uri parsedUri = mock(Uri.class);
            uriParser.when(() -> Uri.parse(confirmed.file.toURI().toString()))
                    .thenReturn(parsedUri);

            completeChapter(fixture.service, true);
            verify(owner, never()).prefetch(eq("next"), eq("following"),
                    eq("Stored novel"), eq(synonyms), eq(blocklist), eq(0L), any());

            Player.Listener listener = fixture.service.createPlayerListener();
            listener.onIsPlayingChanged(true);
            verify(owner).prefetch(eq("next"), eq("following"), eq("Stored novel"),
                    eq(synonyms), eq(blocklist), eq(0L), any());

            AudioCacheManager.CacheSnapshot nextSnapshot = fixture.storeAudio("following-key");
            NextChapterCandidate prefetched = candidate(
                    "next", "following", "following-key", nextSnapshot);
            ArgumentCaptor<Consumer> callback = ArgumentCaptor.forClass(Consumer.class);
            verify(owner).prefetch(eq("next"), eq("following"), eq("Stored novel"),
                    eq(synonyms), eq(blocklist), eq(0L), callback.capture());
            callback.getValue().accept(prefetched);
            assertSame(prefetched, getField(fixture.service, "nextChapterCandidate"));
            assertTrue(fixture.cacheManager.isCurrent(prefetched.cacheSnapshot));

            fixture.service.clearNextChapterCandidate();
            assertNull(getField(fixture.service, "nextChapterCandidate"));
            callback.getValue().accept(prefetched);
            verify(fixture.service, times(1)).setServiceOwnedNextChapterCandidate(prefetched);

            fixture.service.stop();
            callback.getValue().accept(prefetched);
            verify(fixture.service, times(1)).setServiceOwnedNextChapterCandidate(prefetched);
            verify(owner).shutdown();
        }

        ServiceFixture noNextFixture = newServiceFixture();
        noNextFixture.storeAudio("current-key");
        noNextFixture.cacheManager.markLoaded("current-key");
        AudioCacheManager.CacheSnapshot noNextSnapshot = noNextFixture.storeAudio("no-next-key");
        setCurrentChapter(noNextFixture.service, "source", "current-key");
        NextChapterCandidate noDirectLink = new NextChapterCandidate(
                "source", "next", "no-next-key", noNextSnapshot,
                "Parsed chapter", "Chapter", null, null, "Novel title", "Chapter");
        assertTrue(noNextFixture.service.setNextChapterCandidate(noDirectLink));
        try (MockedStatic<Uri> uriParser = mockStatic(Uri.class)) {
            uriParser.when(() -> Uri.parse(noNextSnapshot.file.toURI().toString()))
                    .thenReturn(mock(Uri.class));
            completeChapter(noNextFixture.service, true);
            noNextFixture.service.createPlayerListener().onIsPlayingChanged(true);
        }
        assertNull(getField(noNextFixture.service, "servicePrefetcher"));
    }

    @Test
    public void servicePrefetchCancellationFollowsSeekSleepAndExplicitContextChange()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        ChapterPrefetcher owner = mock(ChapterPrefetcher.class);
        setField(fixture.service, "servicePrefetcher", owner);
        setCurrentChapter(fixture.service, "current", "current-key");
        when(fixture.player.getPlaybackState()).thenReturn(Player.STATE_READY);
        when(fixture.player.getCurrentMediaItem()).thenReturn(mock(MediaItem.class));
        when(fixture.player.getDuration()).thenReturn(90_000L);
        when(fixture.player.getCurrentPosition()).thenReturn(1_000L);
        long initialGeneration = (long) getField(fixture.service, "servicePrefetchGeneration");

        fixture.service.skipForwardThirtySeconds();
        assertEquals(initialGeneration + 1,
                getField(fixture.service, "servicePrefetchGeneration"));

        InOrder seekOrder = inOrder(owner, fixture.player);
        seekOrder.verify(owner).cancelPrefetch();
        seekOrder.verify(fixture.player).seekTo(31_000L);

        reset(owner);
        fixture.service.createPlayerListener().onIsPlayingChanged(false);
        assertEquals(TtsPlaybackState.PAUSED, fixture.service.getPlaybackState());
        verify(owner, never()).cancelPrefetch();
        verify(owner, never()).shutdown();

        fixture.service.setSleepTimer(30_000L);
        assertEquals(initialGeneration + 2,
                getField(fixture.service, "servicePrefetchGeneration"));
        fixture.service.setSleepTimerEndOfChapter();
        assertEquals(initialGeneration + 3,
                getField(fixture.service, "servicePrefetchGeneration"));
        fixture.service.clearNextChapterCandidate();
        assertEquals(initialGeneration + 4,
                getField(fixture.service, "servicePrefetchGeneration"));
        verify(owner, times(3)).cancelPrefetch();
        verify(owner, never()).shutdown();
        assertSame(owner, getField(fixture.service, "servicePrefetcher"));

        when(fixture.player.getDuration()).thenReturn(20_000L);
        fixture.service.skipForwardThirtySeconds();
        assertEquals(TtsPlaybackState.STOPPED, fixture.service.getPlaybackState());
        assertEquals(initialGeneration + 5,
                getField(fixture.service, "servicePrefetchGeneration"));
        verify(owner).shutdown();
        assertNull(getField(fixture.service, "servicePrefetcher"));
    }

    @Test
    public void manualPlaybackPrefetchSourceIsIdentityBoundReplaceableAndClearedOnStop()
            throws Exception {
        ServiceFixture fixture = newServiceFixture();
        setCurrentChapter(fixture.service, "manual", "current-key");
        setField(fixture.service, "playbackState", TtsPlaybackState.BUFFERING);
        assertTrue(fixture.service.bindReaderIdentity(23L));
        setField(fixture.service, "playingReplayCopyId", 23L);

        fixture.service.setManualPlaybackPrefetchSource("manual", "first-next", 23L);
        assertEquals("first-next", getField(getField(fixture.service,
                "manualPrefetchSource"), "nextLink"));
        fixture.service.setManualPlaybackPrefetchSource("manual", "second-next", 23L);
        assertEquals("second-next", getField(getField(fixture.service,
                "manualPrefetchSource"), "nextLink"));

        fixture.service.setManualPlaybackPrefetchSource("manual", "wrong-copy", 24L);
        fixture.service.setManualPlaybackPrefetchSource("manual", "", 23L);
        assertEquals("second-next", getField(getField(fixture.service,
                "manualPrefetchSource"), "nextLink"));

        Context appContext = mock(Context.class);
        doReturn(appContext).when(fixture.service).getApplicationContext();
        ChapterPrefetcher owner = mock(ChapterPrefetcher.class);
        setField(fixture.service, "servicePrefetcher", owner);
        Set<String> synonyms = Collections.singleton("saved-synonym");
        Set<String> blocklist = Collections.singleton("saved-block");
        NovelDatabaseHelper database = mock(NovelDatabaseHelper.class);
        Novel novel = mock(Novel.class);
        when(novel.getTitle()).thenReturn("Stored novel");
        setField(fixture.service, "playbackState", TtsPlaybackState.PLAYING);
        try (MockedStatic<NovelDatabaseHelper> databases =
                     mockStatic(NovelDatabaseHelper.class);
             MockedStatic<SaverLoaderUtils> preferenceFiles =
                     mockStatic(SaverLoaderUtils.class)) {
            databases.when(() -> NovelDatabaseHelper.getInstance(appContext))
                    .thenReturn(database);
            when(database.getNovelByUrl("manual")).thenReturn(novel);
            preferenceFiles.when(() -> SaverLoaderUtils.loadSetFromLocal(
                    "freeWebNovelSynonyms", appContext)).thenReturn(synonyms);
            preferenceFiles.when(() -> SaverLoaderUtils.loadSetFromLocal(
                    "blockedStrings", appContext)).thenReturn(blocklist);

            fixture.service.setManualPlaybackPrefetchSource("manual", "second-next", 23L);
            verify(owner).prefetch(eq("manual"), eq("second-next"), eq("Stored novel"),
                    eq(synonyms), eq(blocklist), eq(23L), any());

            AudioCacheManager.CacheSnapshot ready = fixture.storeAudio("ready-key");
            assertTrue(fixture.service.setNextChapterCandidate(candidate(
                    "manual", "ready", "ready-key", ready, 23L)));
            assertNull(getField(fixture.service, "manualPrefetchSource"));
            verify(owner, times(2)).cancelPrefetch();
        }

        ServiceFixture mismatch = newServiceFixture();
        setCurrentChapter(mismatch.service, "manual", "current-key");
        setField(mismatch.service, "playbackState", TtsPlaybackState.BUFFERING);
        assertTrue(mismatch.service.bindReaderIdentity(23L));
        setField(mismatch.service, "playingReplayCopyId", 23L);
        mismatch.service.setManualPlaybackPrefetchSource("manual", "next", 24L);
        mismatch.service.setManualPlaybackPrefetchSource("manual", "", 23L);
        assertNull(getField(mismatch.service, "manualPrefetchSource"));

        fixture.service.stop();
        assertNull(getField(fixture.service, "manualPrefetchSource"));
    }

    @Test
    public void serviceReleasesPrefetchOwnerAndQueueLeaseForEveryTerminalPath()
            throws Exception {
        ServiceFixture stopped = newServiceFixture();
        ChapterPrefetcher stoppedOwner = mock(ChapterPrefetcher.class);
        TtsJobClient.OfflineQueueLease stoppedLease = mock(TtsJobClient.OfflineQueueLease.class);
        installOwnerAndLease(stopped, stoppedOwner, stoppedLease);
        stopped.service.stop();
        verify(stoppedOwner).shutdown();
        verify(stoppedLease).release();
        stopped.service.stop();
        verify(stoppedOwner, times(1)).shutdown();
        verify(stoppedLease, times(1)).release();

        ServiceFixture timed = newServiceFixture();
        ChapterPrefetcher timedOwner = mock(ChapterPrefetcher.class);
        TtsJobClient.OfflineQueueLease timedLease = mock(TtsJobClient.OfflineQueueLease.class);
        installOwnerAndLease(timed, timedOwner, timedLease);
        invokeNoArgMethod(timed.service, "executeTimedSleep");
        verify(timedOwner).shutdown();
        verify(timedLease).release();

        ServiceFixture replaced = newServiceFixture();
        ChapterPrefetcher replacedOwner = mock(ChapterPrefetcher.class);
        TtsJobClient.OfflineQueueLease replacedLease =
                mock(TtsJobClient.OfflineQueueLease.class);
        installOwnerAndLease(replaced, replacedOwner, replacedLease);
        setCurrentChapter(replaced.service, "current", "loaded-key");
        assertTrue(replaced.service.releaseLoadedAudioForReplacement("loaded-key"));
        verify(replacedOwner).shutdown();
        verify(replacedLease).release();

        ServiceFixture errored = newServiceFixture();
        ChapterPrefetcher erroredOwner = mock(ChapterPrefetcher.class);
        TtsJobClient.OfflineQueueLease erroredLease =
                mock(TtsJobClient.OfflineQueueLease.class);
        installOwnerAndLease(errored, erroredOwner, erroredLease);
        errored.service.createPlayerListener().onPlayerError(mock(PlaybackException.class));
        verify(erroredOwner).shutdown();
        verify(erroredLease).release();

        ServiceFixture destroyed = newServiceFixture();
        ChapterPrefetcher destroyedOwner = mock(ChapterPrefetcher.class);
        TtsJobClient.OfflineQueueLease destroyedLease =
                mock(TtsJobClient.OfflineQueueLease.class);
        installOwnerAndLease(destroyed, destroyedOwner, destroyedLease);
        destroyed.service.onDestroy();
        verify(destroyedOwner).shutdown();
        verify(destroyedLease).release();
    }

    private ServiceFixture newServiceFixture() throws Exception {
        File cacheDir = tempFolder.newFolder();
        File metaFile = tempFolder.newFile();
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
        assertTrue(service.bindReaderIdentity(0L));
        setField(service, "playingReplayCopyId", 0L);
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

    private NextChapterCandidate candidate(String sourceUrl, String chapterUrl, String cacheKey,
                                           AudioCacheManager.CacheSnapshot snapshot,
                                           long replayCopyId) {
        return new NextChapterCandidate(sourceUrl, chapterUrl, cacheKey, snapshot,
                "Novel Chapter 2", "Chapter 2", "previous", "following",
                "Novel title", "Chapter 2", replayCopyId);
    }

    private void setCurrentChapter(TtsPlaybackService service, String url, String cacheKey)
            throws Exception {
        setField(service, "currentChapterUrl", url);
        setField(service, "currentCacheKey", cacheKey);
    }

    private void installOwnerAndLease(ServiceFixture fixture, ChapterPrefetcher owner,
                                      TtsJobClient.OfflineQueueLease lease) throws Exception {
        setField(fixture.service, "servicePrefetcher", owner);
        setField(fixture.service, "serviceOfflineQueueLease", lease);
    }

    private void invokeNoArgMethod(TtsPlaybackService service, String name) throws Exception {
        Method method = TtsPlaybackService.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(service);
    }

    private void completeChapter(TtsPlaybackService service, boolean naturalEnd) throws Exception {
        Method method = TtsPlaybackService.class.getDeclaredMethod(
                "handleChapterCompletion", boolean.class);
        method.setAccessible(true);
        method.invoke(service, naturalEnd);
    }

    private Object getField(Object target, String name) throws Exception {
        Field field = findField(target, name);
        field.setAccessible(true);
        return field.get(target);
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field field = findField(target, name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private Field findField(Object target, String name) throws NoSuchFieldException {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                return type.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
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
