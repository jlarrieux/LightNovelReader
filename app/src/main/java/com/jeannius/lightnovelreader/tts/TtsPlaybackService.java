package com.jeannius.lightnovelreader.tts;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.CommandButton;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSession.ConnectionResult;
import androidx.media3.session.MediaStyleNotificationHelper;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;

import com.jeannius.lightnovelreader.SaverLoaderUtils;
import com.jeannius.lightnovelreader.R;
import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.model.Novel;
import com.jeannius.lightnovelreader.sync.ChapterLabelExtractor;
import com.jeannius.lightnovelreader.sync.ReadingPositionRepository;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

public class TtsPlaybackService extends Service {

    private static final String TAG = "TtsPlaybackService";
    private static final String CHANNEL_ID = "tts_playback";
    private static final int NOTIFICATION_ID = 42;
    // Media3 1.3.1 uses this internal hint to identify its notification controller.
    private static final String MEDIA_NOTIFICATION_CONTROLLER_HINT =
            "androidx.media3.session.MediaNotificationManager";
    public static final String ACTION_TOGGLE_PLAYBACK = "com.jeannius.lightnovelreader.ACTION_TOGGLE_PLAYBACK";
    public static final String ACTION_SKIP_BACKWARD = "com.jeannius.lightnovelreader.ACTION_SKIP_BACKWARD";
    public static final String ACTION_SKIP_FORWARD = "com.jeannius.lightnovelreader.ACTION_SKIP_FORWARD";
    public static final String ACTION_NOTIFICATION_DISMISSED = "com.jeannius.lightnovelreader.ACTION_NOTIFICATION_DISMISSED";
    public static final String ACTION_PREPARE_PLAYBACK =
            "com.jeannius.lightnovelreader.ACTION_PREPARE_PLAYBACK";
    public static final String ACTION_CANCEL_PREPARATION =
            "com.jeannius.lightnovelreader.ACTION_CANCEL_PREPARATION";
    public static final String ACTION_PREPARATION_DISMISSED =
            "com.jeannius.lightnovelreader.ACTION_PREPARATION_DISMISSED";
    public static final String EXTRA_PREPARATION_ID =
            "com.jeannius.lightnovelreader.EXTRA_PREPARATION_ID";

    // SessionCommand construction depends on Android Bundle state. Keep these per-service
    // instances so loading this class for pure JVM helpers does not execute Media3 code.
    private final SessionCommand SESSION_COMMAND_SKIP_BACKWARD =
            new SessionCommand("com.jeannius.lightnovelreader.SESSION_SKIP_BACKWARD", Bundle.EMPTY);
    private final SessionCommand SESSION_COMMAND_SKIP_FORWARD =
            new SessionCommand("com.jeannius.lightnovelreader.SESSION_SKIP_FORWARD", Bundle.EMPTY);

    private static final String PREFS_NAME = "tts_config";
    private static final String PREF_PLAYBACK_SPEED = "tts_playback_speed";
    public static final float DEFAULT_SPEED = 1.0f;
    public static final float MIN_SPEED = 0.5f;
    public static final float MAX_SPEED = 3.0f;
    public static final float SPEED_STEP = 0.05f;

    private ExoPlayer player;
    private MediaSession mediaSession;
    private ListenableFuture<MediaController> notificationControllerFuture;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LocalBinder binder = new LocalBinder();
    private final List<PlaybackStateListener> listeners = new CopyOnWriteArrayList<>();

    private TtsPlaybackState playbackState = TtsPlaybackState.STOPPED;
    private Long preparationRequestId;
    private Long preparationForegroundRequestId;
    private boolean serviceStarted;
    private long latestPreparationRequestId;
    private String currentChapterUrl;
    private String currentCacheKey;
    private Long boundReaderReplayCopyId;
    private boolean readerIdentityBound;
    private Long playingReplayCopyId;
    private Long pendingManualPlaybackReplayCopyId;
    private NextChapterCandidate nextChapterCandidate;
    private NextChapterCandidate servicePrefetchSourceCandidate;
    private ManualPrefetchSource manualPrefetchSource;
    private NextChapterCandidate pendingReadingPositionCandidate;
    private AudioCacheManager audioCacheManager;
    private ChapterPrefetcher servicePrefetcher;
    private TtsJobClient.OfflineQueueLease serviceOfflineQueueLease;
    private long servicePrefetchGeneration;
    private ReadingPositionRepository readingPositionRepository;
    private String novelTitle = "Light Novel Reader";
    private String chapterLabel = "Playing";

    private float speed = DEFAULT_SPEED;
    private boolean isSleepTimerEndOfChapter = false;
    private final Runnable timedSleepRunnable = this::executeTimedSleep;
    private final Runnable progressUpdateRunnable = this::dispatchPlaybackProgress;

    public class LocalBinder extends Binder {
        public TtsPlaybackService getService() {
            return TtsPlaybackService.this;
        }
    }

    @Override
    @UnstableApi
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        loadSpeed();
        readingPositionRepository = ReadingPositionRepository.getInstance(getApplicationContext());

        player = new ExoPlayer.Builder(this)
                .setSeekBackIncrementMs(ChapterSkipPolicy.SKIP_INTERVAL_MS)
                .setSeekForwardIncrementMs(ChapterSkipPolicy.SKIP_INTERVAL_MS)
                .setAudioAttributes(
                        new AudioAttributes.Builder()
                                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                                .setUsage(C.USAGE_MEDIA)
                                .build(),
                        true)
                .build();
        player.setPlaybackParameters(new PlaybackParameters(speed));
        player.addListener(createPlayerListener());

        mediaSession = new MediaSession.Builder(this, player)
                .setCustomLayout(createSkipCommandButtons())
                .setCallback(new MediaSession.Callback() {
                    @NonNull
                    @Override
                    public ConnectionResult onConnect(@NonNull MediaSession session,
                                                      @NonNull MediaSession.ControllerInfo controller) {
                        Player.Commands availablePlayerCommands = new Player.Commands.Builder()
                                .addAllCommands()
                                .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                                .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                                .remove(Player.COMMAND_SEEK_TO_NEXT)
                                .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                                .remove(Player.COMMAND_SEEK_BACK)
                                .remove(Player.COMMAND_SEEK_FORWARD)
                                .build();
                        return new ConnectionResult.AcceptedResultBuilder(session)
                                .setAvailablePlayerCommands(availablePlayerCommands)
                                .setAvailableSessionCommands(
                                        ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                                                .add(SESSION_COMMAND_SKIP_BACKWARD)
                                                .add(SESSION_COMMAND_SKIP_FORWARD)
                                                .build())
                                .setCustomLayout(createSkipCommandButtons())
                                .build();
                    }

                    @NonNull
                    @Override
                    public ListenableFuture<SessionResult> onCustomCommand(
                            @NonNull MediaSession session,
                            @NonNull MediaSession.ControllerInfo controller,
                            @NonNull SessionCommand customCommand,
                            @NonNull Bundle args) {
                        if (SESSION_COMMAND_SKIP_BACKWARD.equals(customCommand)) {
                            skipBackwardThirtySeconds();
                            return Futures.immediateFuture(
                                    new SessionResult(SessionResult.RESULT_SUCCESS));
                        }
                        if (SESSION_COMMAND_SKIP_FORWARD.equals(customCommand)) {
                            skipForwardThirtySeconds();
                            return Futures.immediateFuture(
                                    new SessionResult(SessionResult.RESULT_SUCCESS));
                        }
                        return Futures.immediateFuture(
                                new SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED));
                    }

                    @UnstableApi
                    @Override
                    public boolean onMediaButtonEvent(@NonNull MediaSession session,
                                                      @NonNull MediaSession.ControllerInfo controller,
                                                      @NonNull Intent intent) {
                        KeyEvent event = readKeyEvent(intent);
                        return event != null && MediaButtonSkipHandler.dispatch(
                                event.getKeyCode(),
                                event.getAction(),
                                event.getRepeatCount(),
                                TtsPlaybackService.this::skipBackwardThirtySeconds,
                                TtsPlaybackService.this::skipForwardThirtySeconds);
                    }
                })
                .build();

        Bundle notificationControllerHints = new Bundle();
        notificationControllerHints.putBoolean(MEDIA_NOTIFICATION_CONTROLLER_HINT, true);
        notificationControllerFuture = new MediaController.Builder(this, mediaSession.getToken())
                .setConnectionHints(notificationControllerHints)
                .buildAsync();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(progressUpdateRunnable);
        handler.removeCallbacks(timedSleepRunnable);
        pendingReadingPositionCandidate = null;
        pendingManualPlaybackReplayCopyId = null;
        playingReplayCopyId = null;
        onReaderUnbound();
        boundReaderReplayCopyId = null;
        shutdownServicePrefetcher();
        clearCurrentMediaItem();
        if (notificationControllerFuture != null) {
            MediaController.releaseFuture(notificationControllerFuture);
            notificationControllerFuture = null;
        }
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (preparationRequestId != null) {
            // The reader has destroyed its view without a pending Play. This also
            // closes the narrow case where its connection had not completed yet.
            cancelPlaybackPreparation(preparationRequestId);
        }
        PlaybackServiceLifecycle.LastUnbindDecision decision =
                PlaybackServiceLifecycle.afterLastUnbind(lifecycleState());
        if (decision == PlaybackServiceLifecycle.LastUnbindDecision.STOP_STARTED_SERVICE) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            serviceStarted = false;
            stopSelf();
        }
        onReaderUnbound();
        // A started playback service remains alive after its last reader unbinds. An
        // unstarted, unbound service is left to Android's normal destruction path. Keep the
        // last reader and playing identities so service-owned work remains identity-bound.
        return super.onUnbind(intent);
    }

    void onReaderUnbound() {
        readerIdentityBound = false;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_PREPARE_PLAYBACK:
                    long requestId = intent.getLongExtra(EXTRA_PREPARATION_ID, 0L);
                    if (requestId <= 0L) {
                        stopSelf(startId);
                    } else {
                        boolean accepted = beginPlaybackPreparation(requestId);
                        if (!accepted && !serviceStarted && !hasActivePlayback()) {
                            stopSelf(startId);
                        }
                    }
                    return START_NOT_STICKY;
                case ACTION_CANCEL_PREPARATION:
                    long canceledRequestId = intent.getLongExtra(EXTRA_PREPARATION_ID, 0L);
                    cancelPlaybackPreparation(canceledRequestId);
                    if (preparationRequestId == null
                            && playbackState == TtsPlaybackState.STOPPED
                            && !serviceStarted) {
                        stopSelf(startId);
                    }
                    return START_NOT_STICKY;
                case ACTION_PREPARATION_DISMISSED:
                    cancelPlaybackPreparation(
                            intent.getLongExtra(EXTRA_PREPARATION_ID, 0L));
                    return START_NOT_STICKY;
                case ACTION_TOGGLE_PLAYBACK:
                    if (playbackState == TtsPlaybackState.PLAYING) {
                        pause();
                    } else if (playbackState == TtsPlaybackState.PAUSED) {
                        resume();
                    }
                    break;
                case ACTION_SKIP_BACKWARD:
                    skipBackwardThirtySeconds();
                    break;
                case ACTION_SKIP_FORWARD:
                    skipForwardThirtySeconds();
                    break;
                case ACTION_NOTIFICATION_DISMISSED:
                    if (playbackState == TtsPlaybackState.PAUSED) {
                        transitionToStopped();
                    }
                    break;
            }
        }
        return START_NOT_STICKY;
    }

    // ---- Public API ----

    public boolean beginPlaybackPreparation(long requestId) {
        PlaybackServiceLifecycle.State prepared = PlaybackServiceLifecycle.beginPreparation(
                lifecycleState(), requestId);
        if (prepared == null) return false;

        applyLifecycleState(prepared);
        if (!PlaybackServiceLifecycle.shouldShowPreparationNotification(lifecycleState())) {
            // Keep the existing playback notification visible while another chapter
            // is being checked or downloaded.
            return true;
        }
        if (preparationForegroundRequestId != null
                && preparationForegroundRequestId == requestId) {
            return true;
        }

        try {
            promoteForeground(buildPreparationNotification(requestId));
            preparationForegroundRequestId = requestId;
            return true;
        } catch (RuntimeException error) {
            Log.w(TAG, "Foreground promotion refused; pending Play dropped: "
                    + error.getClass().getSimpleName());
            PlaybackServiceLifecycle.State canceled =
                    PlaybackServiceLifecycle.cancelPreparation(lifecycleState(), requestId);
            if (canceled != null) applyLifecycleState(canceled);
            preparationForegroundRequestId = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return false;
        }
    }

    public boolean isPlaybackPreparationAccepted(long requestId) {
        return PlaybackServiceLifecycle.acceptsPreparation(lifecycleState(), requestId);
    }

    public boolean cancelPlaybackPreparation(long requestId) {
        boolean matchingPreparation = PlaybackServiceLifecycle.acceptsPreparation(
                lifecycleState(), requestId);
        PlaybackServiceLifecycle.State canceled =
                PlaybackServiceLifecycle.cancelPreparation(lifecycleState(), requestId);
        if (canceled == null) return false;

        applyLifecycleState(canceled);
        if (preparationForegroundRequestId != null
                && preparationForegroundRequestId == requestId) {
            preparationForegroundRequestId = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
        }
        if (matchingPreparation && !canceled.getPlaybackActive()) {
            stopSelf();
        }
        return true;
    }

    public boolean play(String chapterUrl, String cacheKey, long requestId) {
        PlaybackServiceLifecycle.State current = lifecycleState();
        if (!PlaybackServiceLifecycle.acceptsPreparation(current, requestId)) return false;
        if (audioCacheManager == null) {
            Log.w(TAG, "play() called but audioCacheManager is null");
            cancelPlaybackPreparation(requestId);
            return false;
        }

        AudioCacheManager.CacheSnapshot snapshot;
        try {
            snapshot = audioCacheManager.markLoaded(cacheKey);
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to verify playback cache entry", error);
            cancelPlaybackPreparation(requestId);
            return false;
        }
        if (snapshot == null || snapshot.file == null || !snapshot.file.isFile()) {
            Log.w(TAG, "play() cache entry is no longer available");
            try {
                audioCacheManager.clearLoadedKey(cacheKey);
            } catch (RuntimeException error) {
                Log.w(TAG, "Unable to release rejected playback cache entry", error);
            }
            cancelPlaybackPreparation(requestId);
            return false;
        }

        PlaybackServiceLifecycle.State playing =
                PlaybackServiceLifecycle.consumePreparation(current, requestId);
        if (playing == null) return false;

        cancelServicePrefetch();
        servicePrefetchSourceCandidate = null;
        manualPrefetchSource = null;
        if (nextChapterCandidate != null
                && (!nextChapterCandidate.sourceChapterUrl.equals(chapterUrl)
                || nextChapterCandidate.replayCopyId != boundReaderReplayCopyId)) {
            nextChapterCandidate = null;
        }

        clearCurrentMediaItem(cacheKey);
        applyLifecycleState(playing);
        File audioFile = snapshot.file;

        currentChapterUrl = chapterUrl;
        currentCacheKey = cacheKey;
        playingReplayCopyId = null;
        pendingManualPlaybackReplayCopyId = readerIdentityBound ? boundReaderReplayCopyId : null;
        pendingReadingPositionCandidate = null;

        try {
            audioCacheManager.touchAccess(cacheKey);
            fireStateChanged(TtsPlaybackState.BUFFERING, chapterUrl);
            updateNotification();
            String extractedChapter = ChapterLabelExtractor.extractChapterFromTitle(novelTitle);
            String mediaNovelTitle = novelTitle != null ? novelTitle : "Light Novel Reader";
            String mediaChapterLabel = chapterLabel;
            if (extractedChapter != null) {
                int chapterStart = novelTitle.toLowerCase().indexOf("chapter");
                if (chapterStart > 0) {
                    mediaNovelTitle = novelTitle.substring(0, chapterStart).trim();
                    if (mediaNovelTitle.endsWith("-")) {
                        mediaNovelTitle = mediaNovelTitle.substring(0,
                                mediaNovelTitle.length() - 1).trim();
                    }
                    int hostSeparator = mediaNovelTitle.lastIndexOf(" - ");
                    if (hostSeparator > 0) {
                        mediaNovelTitle = mediaNovelTitle.substring(0, hostSeparator);
                    }
                }
                mediaChapterLabel = extractedChapter;
            } else {
                int hostSeparator = mediaNovelTitle.lastIndexOf(" - ");
                if (hostSeparator > 0) mediaNovelTitle = mediaNovelTitle.substring(0, hostSeparator);
            }
            player.setMediaItem(PlaybackMediaItemFactory.create(audioFile.toURI().toString(),
                    mediaNovelTitle, mediaChapterLabel));
            player.prepare();
            player.play();
            return true;
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to start verified playback", error);
            transitionToStopped();
            return false;
        }
    }

    public void pause() {
        if (playbackState != TtsPlaybackState.PLAYING) return;
        player.pause();
    }

    public void resume() {
        if (playbackState != TtsPlaybackState.PAUSED) return;
        player.play();
    }

    public void skipBackwardThirtySeconds() {
        skipWithinCurrentChapter(false);
    }

    public void skipForwardThirtySeconds() {
        skipWithinCurrentChapter(true);
    }

    public void stop() {
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = false;
        transitionToStopped();
    }

    /** Releases a loaded file before a verified cached replacement changes its path. */
    public boolean releaseLoadedAudioForReplacement(String cacheKey) {
        if (cacheKey == null || !cacheKey.equals(currentCacheKey)) return false;
        handler.removeCallbacks(progressUpdateRunnable);
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = false;
        shutdownServicePrefetcher();
        nextChapterCandidate = null;
        clearCurrentMediaItem();
        currentChapterUrl = null;
        currentCacheKey = null;
        playingReplayCopyId = null;
        pendingManualPlaybackReplayCopyId = null;
        pendingReadingPositionCandidate = null;
        fireStateChanged(TtsPlaybackState.STOPPED, null);
        if (preparationRequestId != null) {
            try {
                promoteForeground(buildPreparationNotification(preparationRequestId));
                preparationForegroundRequestId = preparationRequestId;
            } catch (RuntimeException error) {
                Log.w(TAG, "Unable to retain foreground playback preparation", error);
                cancelPlaybackPreparation(preparationRequestId);
            }
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE);
            serviceStarted = false;
            stopSelf();
        }
        return true;
    }

    public void setSpeed(float speed) {
        this.speed = clampSpeed(speed);
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(this.speed));
        }
        saveSpeed();
    }

    @androidx.annotation.VisibleForTesting
    static float clampSpeed(float speed) {
        if (Float.isNaN(speed) || Float.isInfinite(speed)) {
            return DEFAULT_SPEED;
        }
        return Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
    }

    public static String formatSpeed(float speed) {
        if (Math.round(speed * 100f) % 10 == 0) {
            return String.format(java.util.Locale.US, "%.1fx", speed);
        }
        return String.format(java.util.Locale.US, "%.2fx", speed);
    }

    public void setSleepTimer(long durationMs) {
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = false;
        if (durationMs > 0) {
            cancelServicePrefetch();
            handler.postDelayed(timedSleepRunnable, durationMs);
            restartServicePrefetchAfterInterruption();
        }
    }

    public void setSleepTimerEndOfChapter() {
        handler.removeCallbacks(timedSleepRunnable);
        clearNextChapterCandidate();
        isSleepTimerEndOfChapter = true;
    }

    public void setAudioCacheManager(AudioCacheManager manager) {
        if (audioCacheManager != null && audioCacheManager != manager) {
            shutdownServicePrefetcher();
            nextChapterCandidate = null;
            pendingReadingPositionCandidate = null;
            playingReplayCopyId = null;
            pendingManualPlaybackReplayCopyId = null;
        }
        this.audioCacheManager = manager;
    }

    /** Installs the identity of the currently bound reader after invalidating stale work. */
    public boolean bindReaderIdentity(long replayCopyId) {
        if (replayCopyId < 0L) return false;
        boolean changed = boundReaderReplayCopyId == null
                || boundReaderReplayCopyId != replayCopyId;
        if (changed || replayCopyId > 0L) {
            clearNextChapterCandidate();
        }
        if (changed) {
            servicePrefetchSourceCandidate = null;
            manualPrefetchSource = null;
        }
        boundReaderReplayCopyId = replayCopyId;
        readerIdentityBound = true;
        return true;
    }

    @Nullable
    public Long getPlayingReplayCopyId() {
        return playingReplayCopyId;
    }

    public boolean setNextChapterCandidate(NextChapterCandidate candidate) {
        return acceptNextChapterCandidate(candidate, false);
    }

    boolean setServiceOwnedNextChapterCandidate(NextChapterCandidate candidate) {
        return acceptNextChapterCandidate(candidate, true);
    }

    private boolean acceptNextChapterCandidate(NextChapterCandidate candidate,
                                               boolean serviceOwned) {
        if (candidate == null || audioCacheManager == null
                || !audioCacheManager.isCurrent(candidate.cacheSnapshot)) {
            return false;
        }
        if (!matchesPlaybackIdentity(candidate, serviceOwned)) return false;
        if (playbackState != TtsPlaybackState.STOPPED && currentChapterUrl != null
                && !currentChapterUrl.equals(candidate.sourceChapterUrl)) {
            return false;
        }
        nextChapterCandidate = candidate;
        if (!serviceOwned && manualPrefetchSource != null) {
            manualPrefetchSource = null;
            cancelServicePrefetch();
        }
        return true;
    }

    private boolean matchesPlaybackIdentity(NextChapterCandidate candidate,
                                            boolean serviceOwned) {
        if (playingReplayCopyId == null || playingReplayCopyId != candidate.replayCopyId) {
            return false;
        }
        if (boundReaderReplayCopyId == null
                || boundReaderReplayCopyId != candidate.replayCopyId) {
            return false;
        }
        return readerIdentityBound || serviceOwned;
    }

    public void clearNextChapterCandidate() {
        cancelServicePrefetch();
        nextChapterCandidate = null;
        pendingReadingPositionCandidate = null;
    }

    public void setChapterInfo(String novelTitle, String chapterLabel) {
        this.novelTitle = novelTitle != null ? novelTitle : "Light Novel Reader";
        this.chapterLabel = chapterLabel != null ? chapterLabel : "Playing";
    }

    public void addPlaybackStateListener(PlaybackStateListener listener) {
        listeners.add(listener);
    }

    public void removePlaybackStateListener(PlaybackStateListener listener) {
        listeners.remove(listener);
    }

    // ---- Getters ----

    public TtsPlaybackState getPlaybackState() {
        return playbackState;
    }

    public String getCurrentChapterUrl() {
        if (playbackState == TtsPlaybackState.STOPPED) {
            return null;
        }
        return currentChapterUrl;
    }

    public float getProgress() {
        if (playbackState == TtsPlaybackState.STOPPED) {
            return 0.0f;
        }
        long durationMs = getDurationMs();
        if (durationMs <= 0) return 0.0f;
        return (float) getPositionMs() / durationMs;
    }

    public long getDurationMs() {
        if (playbackState == TtsPlaybackState.STOPPED) {
            return 0;
        }
        if (player == null) return 0;
        long duration = player.getDuration();
        return (duration == C.TIME_UNSET) ? 0 : duration;
    }

    public long getPositionMs() {
        if (playbackState == TtsPlaybackState.STOPPED) {
            return 0;
        }
        return (player != null) ? player.getCurrentPosition() : 0;
    }

    public float getSpeed() {
        return speed;
    }

    // ---- Internal ----

    private void transitionToStopped() {
        transitionToStopped(false);
    }

    private void transitionToStopped(boolean preserveCurrentNextChapterCandidate) {
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = false;
        shutdownServicePrefetcher();
        boolean keepCandidate = preserveCurrentNextChapterCandidate
                && nextChapterCandidate != null
                && audioCacheManager != null
                && audioCacheManager.isCurrent(nextChapterCandidate.cacheSnapshot)
                && playingReplayCopyId != null
                && nextChapterCandidate.replayCopyId == playingReplayCopyId
                && (!readerIdentityBound || (boundReaderReplayCopyId != null
                && nextChapterCandidate.replayCopyId == boundReaderReplayCopyId));
        clearCurrentMediaItem();
        playbackState = TtsPlaybackState.STOPPED;
        currentChapterUrl = null;
        currentCacheKey = null;
        playingReplayCopyId = null;
        pendingManualPlaybackReplayCopyId = null;
        pendingReadingPositionCandidate = null;
        if (!keepCandidate) {
            nextChapterCandidate = null;
        }
        handler.removeCallbacks(progressUpdateRunnable);
        fireStateChanged(TtsPlaybackState.STOPPED, null);
        applyLifecycleState(PlaybackServiceLifecycle.afterTerminalPlayback(lifecycleState()));
        preparationForegroundRequestId = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private PlaybackServiceLifecycle.State lifecycleState() {
        boolean cachedNextChapter = nextChapterCandidate != null
                && audioCacheManager != null
                && audioCacheManager.isCurrent(nextChapterCandidate.cacheSnapshot);
        return new PlaybackServiceLifecycle.State(
                preparationRequestId,
                hasActivePlayback(),
                serviceStarted,
                cachedNextChapter,
                latestPreparationRequestId);
    }

    private boolean hasActivePlayback() {
        return playbackState != TtsPlaybackState.STOPPED || currentCacheKey != null;
    }

    private void applyLifecycleState(PlaybackServiceLifecycle.State state) {
        preparationRequestId = state.getPreparationId();
        serviceStarted = state.getStarted();
        latestPreparationRequestId = state.getLatestRequestId();
    }

    private Notification buildPreparationNotification(long requestId) {
        Intent dismissedIntent = new Intent(this, TtsPlaybackService.class)
                .setAction(ACTION_PREPARATION_DISMISSED)
                .putExtra(EXTRA_PREPARATION_ID, requestId);
        int requestCode = (int) (requestId ^ (requestId >>> 32));
        PendingIntent dismissedPendingIntent = PendingIntent.getService(
                this,
                requestCode,
                dismissedIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle("Preparing audio")
                .setContentText("Checking cached audio or preparing the selected chapter")
                .setProgress(0, 0, true)
                .setDeleteIntent(dismissedPendingIntent)
                .setOngoing(false)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void promoteForeground(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void clearCurrentMediaItem() {
        clearPlayerMediaItems();
        if (audioCacheManager != null) audioCacheManager.clearLoadedKey(currentCacheKey);
    }

    private void clearCurrentMediaItem(String preserveLoadedKey) {
        String loadedKey = currentCacheKey;
        clearPlayerMediaItems();
        if (audioCacheManager != null && loadedKey != null
                && !loadedKey.equals(preserveLoadedKey)) {
            audioCacheManager.clearLoadedKey(loadedKey);
        }
    }

    private void clearPlayerMediaItems() {
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
    }

    private void handleChapterCompletion(boolean naturalEnd) {
        boolean endOfChapterSleep = isSleepTimerEndOfChapter;
        isSleepTimerEndOfChapter = false;
        NextChapterCandidate candidate = nextChapterCandidate;
        boolean sourceMatches = candidate != null
                && candidate.sourceChapterUrl.equals(currentChapterUrl)
                && playingReplayCopyId != null
                && candidate.replayCopyId == playingReplayCopyId
                && (!readerIdentityBound || (boundReaderReplayCopyId != null
                && candidate.replayCopyId == boundReaderReplayCopyId));
        boolean shouldAdvance = naturalEnd
                ? ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(
                        endOfChapterSleep, candidate != null, sourceMatches)
                : ChapterAutoAdvancePolicy.shouldAdvanceOnForwardSkipToEnd();
        if (shouldAdvance) {
            advanceToCandidate(candidate);
            return;
        }
        transitionToStopped(true);
    }

    private void advanceToCandidate(NextChapterCandidate candidate) {
        AudioCacheManager.CacheSnapshot snapshot = candidate.cacheSnapshot;
        if (!audioCacheManager.markLoadedIfCurrent(snapshot)) {
            nextChapterCandidate = null;
            Log.w(TAG, "Auto-advance cache revision is no longer available");
            transitionToStopped();
            return;
        }

        String oldCacheKey = currentCacheKey;
        String nextUrl = candidate.chapterUrl;
        String nextKey = candidate.cacheKey;
        if (!snapshot.file.isFile()) {
            nextChapterCandidate = null;
            audioCacheManager.clearLoadedKey(nextKey);
            Log.w(TAG, "Auto-advance cache file disappeared");
            transitionToStopped();
            return;
        }

        cancelServicePrefetch();
        try {
            clearPlayerMediaItems();
            if (oldCacheKey != null && !oldCacheKey.equals(nextKey)) {
                audioCacheManager.clearLoadedKey(oldCacheKey);
            }
            nextChapterCandidate = null;
            currentChapterUrl = nextUrl;
            currentCacheKey = nextKey;
            playingReplayCopyId = null;
            pendingManualPlaybackReplayCopyId = null;
            novelTitle = candidate.notificationTitle != null
                    && !candidate.notificationTitle.isEmpty()
                    ? candidate.notificationTitle : "Light Novel Reader";
            chapterLabel = candidate.notificationText != null
                    && !candidate.notificationText.isEmpty()
                    ? candidate.notificationText : nextUrl;
            audioCacheManager.touchAccess(nextKey);
            player.setMediaItem(PlaybackMediaItemFactory.create(snapshot.file.toURI().toString(),
                    novelTitle, chapterLabel));
            player.prepare();
            updateNotification();
            pendingReadingPositionCandidate = candidate;
            player.play();
        } catch (RuntimeException error) {
            pendingReadingPositionCandidate = null;
            nextChapterCandidate = null;
            audioCacheManager.clearLoadedKey(nextKey);
            Log.w(TAG, "Unable to start prefetched chapter", error);
            transitionToStopped();
        }
    }

    /** Persists a candidate after the service confirms that it actually started playing. */
    protected void onReadingPositionAdvanced(NextChapterCandidate candidate) {
        if (candidate.replayCopyId > 0L) {
            String chapterLabel = ChapterLabelExtractor.extractChapterFromTitle(
                    candidate.parsedTitleAndHost);
            int rows = saveReplayCopyPosition(candidate.replayCopyId, candidate.chapterUrl,
                    chapterLabel, System.currentTimeMillis(), candidate.previousNeighborUrl,
                    candidate.nextNeighborUrl);
            if (rows == 0) {
                Log.w(TAG, "Replay-copy row is missing; position save skipped");
            }
            return;
        }
        ReadingPositionRepository repository = readingPositionRepository;
        if (repository == null) {
            repository = ReadingPositionRepository.getInstance(getApplicationContext());
            readingPositionRepository = repository;
        }
        repository.saveReadingPosition(candidate.chapterUrl, candidate.parsedTitleAndHost,
                candidate.previousNeighborUrl, candidate.nextNeighborUrl, null);
    }

    protected int saveReplayCopyPosition(long replayCopyId, String chapterUrl,
                                         String chapterLabel, long lastReadDate,
                                         String previousChapterUrl, String nextChapterUrl) {
        android.content.Context appContext = getApplicationContext();
        if (appContext == null) {
            throw new IllegalStateException("application context is unavailable");
        }
        return NovelDatabaseHelper.getInstance(appContext).saveReplayCopyPosition(
                replayCopyId, chapterUrl, chapterLabel, lastReadDate,
                previousChapterUrl, nextChapterUrl);
    }

    private void startServicePrefetchAfterAdvance(NextChapterCandidate playingCandidate) {
        if (playingCandidate == null || playbackState != TtsPlaybackState.PLAYING
                || currentChapterUrl == null
                || !currentChapterUrl.equals(playingCandidate.chapterUrl)) {
            return;
        }

        startServicePrefetch(playingCandidate.chapterUrl, playingCandidate.nextNeighborUrl,
                playingCandidate.replayCopyId);
    }

    private void startServicePrefetch(String sourceUrl, String nextLink, long replayCopyId) {
        if (playbackState != TtsPlaybackState.PLAYING || currentChapterUrl == null
                || !currentChapterUrl.equals(sourceUrl)) return;
        if (isBlank(nextLink)) {
            shutdownServicePrefetcher();
            return;
        }

        try {
            android.content.Context appContext = getApplicationContext();
            if (appContext == null) return;
            String notificationTitle = resolveNotificationTitle(
                    appContext, sourceUrl);
            Set<String> synonyms = SaverLoaderUtils.loadSetFromLocal(
                    "freeWebNovelSynonyms", appContext);
            Set<String> blocklist = SaverLoaderUtils.loadSetFromLocal(
                    "blockedStrings", appContext);
            ChapterPrefetcher owner = ensureServicePrefetcher(appContext);
            cancelServicePrefetch();
            long generation = servicePrefetchGeneration;
            owner.prefetch(sourceUrl, nextLink, notificationTitle, synonyms, blocklist,
                    replayCopyId,
                    candidate -> handler.post(() -> {
                        if (servicePrefetcher != owner
                                || !ServicePrefetchRestartPolicy.isCurrentGeneration(
                                        generation, servicePrefetchGeneration)
                                || playbackState == TtsPlaybackState.STOPPED
                                || currentChapterUrl == null
                                || !currentChapterUrl.equals(candidate.sourceChapterUrl)) {
                            return;
                        }
                        setServiceOwnedNextChapterCandidate(candidate);
                    }));
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to prefetch the next chapter: "
                    + error.getClass().getSimpleName());
        }
    }

    private ChapterPrefetcher ensureServicePrefetcher(android.content.Context appContext) {
        if (servicePrefetcher != null) return servicePrefetcher;

        TtsJobClient client = TtsJobClient.getInstance(appContext);
        TtsJobClient.OfflineQueueLease lease = client.acquireOfflineQueueLease(appContext);
        try {
            if (audioCacheManager == null) {
                audioCacheManager = client.getAudioCacheManager();
            }
            ChapterPrefetcher owner = new ChapterPrefetcher(
                    appContext, client, audioCacheManager);
            serviceOfflineQueueLease = lease;
            servicePrefetcher = owner;
            return owner;
        } catch (RuntimeException error) {
            lease.release();
            throw error;
        }
    }

    private String resolveNotificationTitle(android.content.Context appContext,
                                            String chapterUrl) {
        try {
            Novel novel = NovelDatabaseHelper.getInstance(appContext).getNovelByUrl(chapterUrl);
            if (novel != null && !isBlank(novel.getTitle())) return novel.getTitle();
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to read the playing novel title: "
                    + error.getClass().getSimpleName());
        }
        return "Light Novel Reader";
    }

    private void cancelServicePrefetch() {
        servicePrefetchGeneration++;
        if (servicePrefetcher != null) {
            servicePrefetcher.cancelPrefetch();
        }
    }

    private void restartServicePrefetchAfterInterruption() {
        NextChapterCandidate source = servicePrefetchSourceCandidate;
        ManualPrefetchSource manualSource = manualPrefetchSource;
        String sourceUrl = source != null ? source.chapterUrl
                : manualSource != null ? manualSource.chapterUrl : null;
        String nextLink = source != null ? source.nextNeighborUrl
                : manualSource != null ? manualSource.nextLink : null;
        long replayCopyId = source != null ? source.replayCopyId
                : manualSource != null ? manualSource.replayCopyId : -1L;
        if (sourceUrl == null || !ServicePrefetchRestartPolicy.sourceMatchesPlayback(
                sourceUrl, replayCopyId, currentChapterUrl,
                playingReplayCopyId, boundReaderReplayCopyId)) {
            return;
        }
        NextChapterCandidate accepted = nextChapterCandidate;
        boolean acceptedCurrent = accepted != null
                && currentChapterUrl != null
                && currentChapterUrl.equals(accepted.sourceChapterUrl)
                && audioCacheManager != null
                && audioCacheManager.isCurrent(accepted.cacheSnapshot);
        if (acceptedCurrent) return;
        boolean hasNextLink = !isBlank(nextLink);
        boolean shouldRestart = ServicePrefetchRestartPolicy.shouldRestart(
                servicePrefetcher != null, acceptedCurrent, isSleepTimerEndOfChapter,
                playbackState == TtsPlaybackState.PLAYING, hasNextLink);
        if (shouldRestart) {
            startServicePrefetch(sourceUrl, nextLink, replayCopyId);
        }
    }

    public void setManualPlaybackPrefetchSource(String chapterUrl, String nextLink,
                                                long replayCopyId) {
        Long playbackIdentity = playingReplayCopyId != null
                ? playingReplayCopyId : pendingManualPlaybackReplayCopyId;
        if (isBlank(chapterUrl) || isBlank(nextLink) || replayCopyId < 0L
                || !chapterUrl.equals(currentChapterUrl) || nextChapterCandidate != null
                || playbackState == TtsPlaybackState.STOPPED
                || playbackIdentity == null || playbackIdentity != replayCopyId
                || boundReaderReplayCopyId == null || boundReaderReplayCopyId != replayCopyId) {
            return;
        }
        manualPrefetchSource = new ManualPrefetchSource(chapterUrl, nextLink, replayCopyId);
        if (playbackState == TtsPlaybackState.PLAYING) {
            startServicePrefetch(chapterUrl, nextLink, replayCopyId);
        }
    }

    private static final class ManualPrefetchSource {
        final String chapterUrl;
        final String nextLink;
        final long replayCopyId;

        ManualPrefetchSource(String chapterUrl, String nextLink, long replayCopyId) {
            this.chapterUrl = chapterUrl;
            this.nextLink = nextLink;
            this.replayCopyId = replayCopyId;
        }
    }

    private void shutdownServicePrefetcher() {
        servicePrefetchGeneration++;
        ChapterPrefetcher owner = servicePrefetcher;
        servicePrefetcher = null;
        servicePrefetchSourceCandidate = null;
        manualPrefetchSource = null;
        TtsJobClient.OfflineQueueLease lease = serviceOfflineQueueLease;
        serviceOfflineQueueLease = null;
        if (owner != null) {
            try {
                owner.shutdown();
            } catch (RuntimeException error) {
                Log.w(TAG, "Unable to stop service chapter prefetcher: "
                        + error.getClass().getSimpleName());
            }
        }
        if (lease != null) {
            try {
                lease.release();
            } catch (RuntimeException error) {
                Log.w(TAG, "Unable to release service offline-queue lease: "
                        + error.getClass().getSimpleName());
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private void skipWithinCurrentChapter(boolean skipForward) {
        if (playbackState == TtsPlaybackState.STOPPED || player == null
                || player.getPlaybackState() == Player.STATE_ENDED
                || player.getCurrentMediaItem() == null) {
            return;
        }

        long durationMs = player.getDuration();
        Long targetPositionMs = ChapterSkipPolicy.calculateTargetPosition(
                player.getCurrentPosition(), durationMs, skipForward, true);
        if (targetPositionMs == null) return;

        if (targetPositionMs == durationMs) {
            handleChapterCompletion(false);
        } else {
            cancelServicePrefetch();
            player.seekTo(targetPositionMs);
            restartServicePrefetchAfterInterruption();
        }
    }

    private List<CommandButton> createSkipCommandButtons() {
        return java.util.Arrays.asList(
                new CommandButton.Builder()
                        .setSessionCommand(SESSION_COMMAND_SKIP_BACKWARD)
                        .setIconResId(android.R.drawable.ic_media_rew)
                        .setDisplayName(getString(R.string.skip_backward_30_seconds))
                        .setEnabled(true)
                        .build(),
                new CommandButton.Builder()
                        .setSessionCommand(SESSION_COMMAND_SKIP_FORWARD)
                        .setIconResId(android.R.drawable.ic_media_ff)
                        .setDisplayName(getString(R.string.skip_forward_30_seconds))
                        .setEnabled(true)
                        .build());
    }

    @Nullable
    private static KeyEvent readKeyEvent(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent.class);
        }
        //noinspection deprecation
        return intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
    }

    private void executeTimedSleep() {
        transitionToStopped();
    }

    private void fireStateChanged(TtsPlaybackState state, String chapterUrl) {
        playbackState = state;
        for (PlaybackStateListener l : listeners) {
            l.onPlaybackStateChanged(state, chapterUrl);
        }
    }

    @androidx.annotation.VisibleForTesting
    void dispatchPlaybackProgress() {
        if (playbackState == TtsPlaybackState.PLAYING && player != null) {
            long positionMs = player.getCurrentPosition();
            long durationMs = player.getDuration();
            if (durationMs == C.TIME_UNSET) durationMs = 0;
            for (PlaybackStateListener l : listeners) {
                l.onPlaybackProgressChanged(currentChapterUrl, positionMs, durationMs);
            }
            handler.postDelayed(progressUpdateRunnable, 1000);
        }
    }

    @androidx.annotation.VisibleForTesting
    Player.Listener createPlayerListener() {
        return new PlayerListener();
    }

    static final class NotificationContent {
        final String title;
        final String text;

        NotificationContent(String title, String text) {
            this.title = title;
            this.text = text;
        }
    }

    @androidx.annotation.VisibleForTesting
    NotificationContent notificationContent() {
        return new NotificationContent(novelTitle, chapterLabel);
    }

    @androidx.annotation.VisibleForTesting
    void updateNotification() {
        if (playbackState == TtsPlaybackState.STOPPED) {
            return;
        }

        boolean isPlaying = playbackState == TtsPlaybackState.PLAYING
                || playbackState == TtsPlaybackState.BUFFERING;

        Intent toggleIntent = new Intent(this, TtsPlaybackService.class)
                .setAction(ACTION_TOGGLE_PLAYBACK);
        PendingIntent playPauseIntent = PendingIntent.getService(
                this, 0, toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int icon = isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
        String label = isPlaying ? "Pause" : "Play";

        Intent skipBackwardIntent = new Intent(this, TtsPlaybackService.class)
                .setAction(ACTION_SKIP_BACKWARD);
        PendingIntent skipBackwardPendingIntent = PendingIntent.getService(
                this, 2, skipBackwardIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent skipForwardIntent = new Intent(this, TtsPlaybackService.class)
                .setAction(ACTION_SKIP_FORWARD);
        PendingIntent skipForwardPendingIntent = PendingIntent.getService(
                this, 3, skipForwardIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationContent content = notificationContent();
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle(content.title)
                .setContentText(content.text)
                .addAction(android.R.drawable.ic_media_rew,
                        getString(R.string.skip_backward_30_seconds), skipBackwardPendingIntent)
                .addAction(new NotificationCompat.Action(icon, label, playPauseIntent))
                .addAction(android.R.drawable.ic_media_ff,
                        getString(R.string.skip_forward_30_seconds), skipForwardPendingIntent)
                .setStyle(new MediaStyleNotificationHelper.MediaStyle(mediaSession)
                        .setShowActionsInCompactView(0, 1, 2))
                .setOngoing(isPlaying);

        if (!isPlaying) {
            Intent dismissIntent = new Intent(this, TtsPlaybackService.class)
                    .setAction(ACTION_NOTIFICATION_DISMISSED);
            PendingIntent deleteIntent = PendingIntent.getService(
                    this, 1, dismissIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.setDeleteIntent(deleteIntent);
        }

        Notification notification = builder.build();
        promoteForeground(notification);
        preparationForegroundRequestId = null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "TTS Playback", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Audio playback controls for TTS");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void loadSpeed() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        float stored = prefs.getFloat(PREF_PLAYBACK_SPEED, DEFAULT_SPEED);
        if (Float.isNaN(stored) || Float.isInfinite(stored)) {
            stored = DEFAULT_SPEED;
            prefs.edit().putFloat(PREF_PLAYBACK_SPEED, stored).apply();
        }
        speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, stored));
    }

    private void saveSpeed() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putFloat(PREF_PLAYBACK_SPEED, speed).apply();
    }

    private class PlayerListener implements Player.Listener {
        @Override
        public void onPlaybackStateChanged(int state) {
            switch (state) {
                case Player.STATE_BUFFERING:
                    if (playbackState != TtsPlaybackState.STOPPED
) {
                        fireStateChanged(TtsPlaybackState.BUFFERING, currentChapterUrl);
                        updateNotification();
                    }
                    break;
                case Player.STATE_READY:
                    break;
                case Player.STATE_ENDED:
                    handler.removeCallbacks(progressUpdateRunnable);
                    handleChapterCompletion(true);
                    break;
                case Player.STATE_IDLE:
                    break;
            }
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            if (isPlaying) {
                NextChapterCandidate candidate = pendingReadingPositionCandidate;
                boolean startedCandidate = candidate != null
                        && candidate.chapterUrl.equals(currentChapterUrl);
                if (candidate != null) {
                    pendingReadingPositionCandidate = null;
                    if (startedCandidate) playingReplayCopyId = candidate.replayCopyId;
                } else if (pendingManualPlaybackReplayCopyId != null) {
                    playingReplayCopyId = pendingManualPlaybackReplayCopyId;
                    pendingManualPlaybackReplayCopyId = null;
                }
                fireStateChanged(TtsPlaybackState.PLAYING, currentChapterUrl);
                if (startedCandidate) {
                    servicePrefetchSourceCandidate = candidate;
                    manualPrefetchSource = null;
                    try {
                        onReadingPositionAdvanced(candidate);
                    } catch (RuntimeException error) {
                        Log.w(TAG, "Unable to save auto-advanced reading position", error);
                    }
                    startServicePrefetchAfterAdvance(candidate);
                } else if (manualPrefetchSource != null
                        && currentChapterUrl.equals(manualPrefetchSource.chapterUrl)
                        && playingReplayCopyId != null
                        && playingReplayCopyId == manualPrefetchSource.replayCopyId
                        && nextChapterCandidate == null) {
                    startServicePrefetch(manualPrefetchSource.chapterUrl,
                            manualPrefetchSource.nextLink,
                            manualPrefetchSource.replayCopyId);
                }
                handler.removeCallbacks(progressUpdateRunnable);
                handler.post(progressUpdateRunnable);
                updateNotification();
            } else if (player != null && player.getPlaybackState() == Player.STATE_READY) {
                fireStateChanged(TtsPlaybackState.PAUSED, currentChapterUrl);
                handler.removeCallbacks(progressUpdateRunnable);
                updateNotification();
            }
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            Log.w(TAG, "ExoPlayer error: " + error.getMessage(), error);
            transitionToStopped();
        }
    }
}
