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
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSession.ConnectionResult;
import androidx.media3.session.MediaStyleNotificationHelper;

import com.jeannius.lightnovelreader.R;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class TtsPlaybackService extends Service {

    private static final String TAG = "TtsPlaybackService";
    private static final String CHANNEL_ID = "tts_playback";
    private static final int NOTIFICATION_ID = 42;
    public static final String ACTION_TOGGLE_PLAYBACK = "com.jeannius.lightnovelreader.ACTION_TOGGLE_PLAYBACK";
    public static final String ACTION_NOTIFICATION_DISMISSED = "com.jeannius.lightnovelreader.ACTION_NOTIFICATION_DISMISSED";

    private static final String PREFS_NAME = "tts_config";
    private static final String PREF_PLAYBACK_SPEED = "tts_playback_speed";
    public static final float DEFAULT_SPEED = 1.0f;
    public static final float MIN_SPEED = 0.5f;
    public static final float MAX_SPEED = 3.0f;
    public static final float SPEED_STEP = 0.05f;

    private ExoPlayer player;
    private MediaSession mediaSession;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LocalBinder binder = new LocalBinder();
    private final List<PlaybackStateListener> listeners = new CopyOnWriteArrayList<>();

    private TtsPlaybackState playbackState = TtsPlaybackState.STOPPED;
    private String currentChapterUrl;
    private String currentCacheKey;
    private AudioCacheManager audioCacheManager;
    private String novelTitle = "Light Novel Reader";
    private String chapterLabel = "Playing";

    private float speed = DEFAULT_SPEED;
    private boolean isSleepTimerEndOfChapter = false;
    private final Runnable timedSleepRunnable = this::executeTimedSleep;
    private final Runnable progressUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            if (playbackState == TtsPlaybackState.PLAYING && player != null) {
                long positionMs = player.getCurrentPosition();
                long durationMs = player.getDuration();
                if (durationMs == C.TIME_UNSET) durationMs = 0;
                for (PlaybackStateListener l : listeners) {
                    l.onPlaybackProgressChanged(currentChapterUrl, positionMs, durationMs);
                }
                handler.postDelayed(this, 1000);
            }
        }
    };

    public class LocalBinder extends Binder {
        public TtsPlaybackService getService() {
            return TtsPlaybackService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        loadSpeed();

        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(
                        new AudioAttributes.Builder()
                                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                                .setUsage(C.USAGE_MEDIA)
                                .build(),
                        true)
                .build();
        player.setPlaybackParameters(new PlaybackParameters(speed));
        player.addListener(new PlayerListener());

        mediaSession = new MediaSession.Builder(this, player)
                .setCallback(new MediaSession.Callback() {
                    @NonNull
                    @Override
                    public ConnectionResult onConnect(@NonNull MediaSession session,
                                                      @NonNull MediaSession.ControllerInfo controller) {
                        Player.Commands availablePlayerCommands = new Player.Commands.Builder()
                                .addAllCommands()
                                .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                                .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                                .build();
                        return new ConnectionResult.AcceptedResultBuilder(session)
                                .setAvailablePlayerCommands(availablePlayerCommands)
                                .build();
                    }
                })
                .build();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(progressUpdateRunnable);
        handler.removeCallbacks(timedSleepRunnable);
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

        File cacheDir = audioCacheManager.getCacheDir();
        File audioFile = new File(cacheDir, cacheKey + ".opus");
        if (!audioFile.exists()) {
            Log.w(TAG, "play() file not found: " + audioFile.getAbsolutePath());
            transitionToStopped();
            return;
        }

        audioCacheManager.touchAccess(cacheKey);

        if (playbackState == TtsPlaybackState.PLAYING || playbackState == TtsPlaybackState.PAUSED
                || playbackState == TtsPlaybackState.BUFFERING) {
            player.stop();
        }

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

    public void stop() {
        handler.removeCallbacks(timedSleepRunnable);
        isSleepTimerEndOfChapter = false;
        if (player != null) {
            player.stop();
        }
        transitionToStopped();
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
        playbackState = TtsPlaybackState.STOPPED;
        currentChapterUrl = null;
        currentCacheKey = null;
        handler.removeCallbacks(progressUpdateRunnable);
        fireStateChanged(TtsPlaybackState.STOPPED, null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void handleChapterCompletion() {
        isSleepTimerEndOfChapter = false;
        player.stop();
        transitionToStopped();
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

    private void updateNotification() {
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

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setContentTitle(novelTitle)
                .setContentText(chapterLabel)
                .addAction(new NotificationCompat.Action(icon, label, playPauseIntent))
                .setStyle(new MediaStyleNotificationHelper.MediaStyle(mediaSession)
                        .setShowActionsInCompactView(0))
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
                    handleChapterCompletion();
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
