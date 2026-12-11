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

import com.jeannius.lightnovelreader.R;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.util.List;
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
    private String currentChapterUrl;
    private String currentCacheKey;
    private NextChapterCandidate nextChapterCandidate;
    private AudioCacheManager audioCacheManager;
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
                        if (event == null || !isSkipMediaKey(event.getKeyCode())) {
                            return false;
                        }
                        if (event.getAction() == KeyEvent.ACTION_DOWN
                                && event.getRepeatCount() == 0) {
                            if (event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_REWIND) {
                                skipBackwardThirtySeconds();
                            } else {
                                skipForwardThirtySeconds();
                            }
                        }
                        return true;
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
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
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
                        player.stop();
                        transitionToStopped();
                    }
                    break;
            }
        }
        return START_NOT_STICKY;
    }

    // ---- Public API ----

    public void play(String chapterUrl, String cacheKey) {
        if (audioCacheManager == null) {
            Log.w(TAG, "play() called but audioCacheManager is null");
            transitionToStopped();
            return;
        }

        if (nextChapterCandidate != null
                && !nextChapterCandidate.sourceChapterUrl.equals(chapterUrl)) {
            nextChapterCandidate = null;
        }

        clearCurrentMediaItem();
        AudioCacheManager.CacheSnapshot snapshot = audioCacheManager.markLoaded(cacheKey);
        if (snapshot == null) {
            Log.w(TAG, "play() cache entry is no longer available");
            transitionToStopped();
            return;
        }
        File audioFile = snapshot.file;
        audioCacheManager.touchAccess(cacheKey);

        currentChapterUrl = chapterUrl;
        currentCacheKey = cacheKey;

        player.setMediaItem(MediaItem.fromUri(audioFile.toURI().toString()));
        player.prepare();
        player.play();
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
        clearCurrentMediaItem();
        transitionToStopped();
    }

    /** Releases a loaded file before a verified cached replacement changes its path. */
    public boolean releaseLoadedAudioForReplacement(String cacheKey) {
        if (cacheKey == null || !cacheKey.equals(currentCacheKey)) return false;
        handler.removeCallbacks(progressUpdateRunnable);
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = false;
        clearCurrentMediaItem();
        currentChapterUrl = null;
        currentCacheKey = null;
        fireStateChanged(TtsPlaybackState.STOPPED, null);
        stopForeground(STOP_FOREGROUND_REMOVE);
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
            handler.postDelayed(timedSleepRunnable, durationMs);
        }
    }

    public void setSleepTimerEndOfChapter() {
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = true;
    }

    public void setAudioCacheManager(AudioCacheManager manager) {
        this.audioCacheManager = manager;
    }

    public boolean setNextChapterCandidate(NextChapterCandidate candidate) {
        if (candidate == null || audioCacheManager == null
                || !audioCacheManager.isCurrent(candidate.cacheSnapshot)) {
            return false;
        }
        nextChapterCandidate = candidate;
        return true;
    }

    public void clearNextChapterCandidate() {
        nextChapterCandidate = null;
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
        clearCurrentMediaItem();
        playbackState = TtsPlaybackState.STOPPED;
        currentChapterUrl = null;
        currentCacheKey = null;
        handler.removeCallbacks(progressUpdateRunnable);
        fireStateChanged(TtsPlaybackState.STOPPED, null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void clearCurrentMediaItem() {
        String loadedKey = currentCacheKey;
        clearPlayerMediaItems();
        if (audioCacheManager != null) audioCacheManager.clearLoadedKey(loadedKey);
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
                && candidate.sourceChapterUrl.equals(currentChapterUrl);
        boolean shouldAdvance = naturalEnd
                ? ChapterAutoAdvancePolicy.shouldAdvanceOnNaturalEnd(
                        endOfChapterSleep, candidate != null, sourceMatches)
                : ChapterAutoAdvancePolicy.shouldAdvanceOnForwardSkipToEnd();
        if (shouldAdvance) {
            advanceToCandidate(candidate);
            return;
        }
        player.stop();
        transitionToStopped();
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

        try {
            clearPlayerMediaItems();
            if (oldCacheKey != null && !oldCacheKey.equals(nextKey)) {
                audioCacheManager.clearLoadedKey(oldCacheKey);
            }
            nextChapterCandidate = null;
            currentChapterUrl = nextUrl;
            currentCacheKey = nextKey;
            novelTitle = candidate.notificationTitle != null
                    && !candidate.notificationTitle.isEmpty()
                    ? candidate.notificationTitle : "Light Novel Reader";
            chapterLabel = candidate.notificationText != null
                    && !candidate.notificationText.isEmpty()
                    ? candidate.notificationText : nextUrl;
            audioCacheManager.touchAccess(nextKey);
            player.setMediaItem(MediaItem.fromUri(snapshot.file.toURI().toString()));
            player.prepare();
            updateNotification();
            player.play();
            onReadingPositionAdvanced(candidate);
        } catch (RuntimeException error) {
            nextChapterCandidate = null;
            audioCacheManager.clearLoadedKey(nextKey);
            Log.w(TAG, "Unable to start prefetched chapter", error);
            transitionToStopped();
        }
    }

    /** Hook for a future reader-position policy; this change intentionally leaves it empty. */
    protected void onReadingPositionAdvanced(NextChapterCandidate candidate) {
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
            player.seekTo(targetPositionMs);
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

    private static boolean isSkipMediaKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
                || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
    }

    private void executeTimedSleep() {
        if (player != null) {
            player.stop();
        }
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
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
                fireStateChanged(TtsPlaybackState.PLAYING, currentChapterUrl);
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
