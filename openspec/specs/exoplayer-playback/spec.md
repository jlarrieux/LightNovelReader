# exoplayer-playback Specification

## Purpose
Defines requirements for the ExoPlayer-based TTS audio playback service, including service lifecycle, playback state management, notification controls, sleep timer, speed persistence, and audio focus.

## Requirements

### Requirement: TtsPlaybackService as foreground bound service
`TtsPlaybackService` SHALL extend `Service` directly (not `MediaSessionService` or `MediaBrowserService`). ReaderFragment binds via `bindService()` / `ServiceConnection`. The service creates an `ExoPlayer` instance and `MediaSession` in `onCreate()` and releases both in `onDestroy()`.

#### Scenario: Service created on first bind
- **WHEN** ReaderFragment calls `bindService()` with `BIND_AUTO_CREATE`
- **THEN** the service is created, ExoPlayer and MediaSession are initialized

#### Scenario: Service destroyed when no clients and not foreground
- **WHEN** the last client unbinds and the service is not in foreground state
- **THEN** the service is destroyed, ExoPlayer and MediaSession are released

### Requirement: Foreground service lifecycle per playback state
The service SHALL manage foreground status based on `TtsPlaybackState`:
- PLAYING / BUFFERING: foreground with ongoing notification (`setOngoing(true)`)
- PAUSED: foreground with dismissible notification (`setOngoing(false)`). Swipe-dismiss detected via `setDeleteIntent(ACTION_NOTIFICATION_DISMISSED)` triggers transition to STOPPED.
- STOPPED: `stopForeground(STOP_FOREGROUND_REMOVE)` followed by `stopSelf()`.

#### Scenario: Playing chapter shows ongoing notification
- **WHEN** playback state is PLAYING
- **THEN** service is foreground with an ongoing (non-dismissible) notification showing pause action

#### Scenario: Paused shows dismissible notification
- **WHEN** playback state is PAUSED
- **THEN** service is foreground with a dismissible notification showing play action

#### Scenario: User swipe-dismisses paused notification
- **WHEN** user swipes away the notification while PAUSED
- **THEN** `ACTION_NOTIFICATION_DISMISSED` PendingIntent fires, service calls `player.stop()`, fires `onPlaybackStateChanged(STOPPED, null)`, resets all getters, calls `stopForeground(STOP_FOREGROUND_REMOVE)`, calls `stopSelf()`. If the service is still bound (ReaderFragment alive), Android keeps it alive until unbind — `stopSelf()` marks it for destruction but does not immediately destroy a bound service.

#### Scenario: STOPPED terminates service
- **WHEN** playback state transitions to STOPPED
- **THEN** notification is removed, `stopSelf()` is called

### Requirement: TtsPlaybackState enum

#### Scenario: Playback and generation states are independent
- **WHEN** chapter A is PLAYING and chapter B is GENERATING
- **THEN** TtsPlaybackState is PLAYING and TtsUiState for chapter B is GENERATING — no conflict

### Requirement: Service public API
The service SHALL expose the following methods via `LocalBinder`:
- `play(chapterUrl, cacheKey)` — verifies file exists, calls `touchAccess(cacheKey)`, loads and plays. File-not-found fires `onPlaybackStateChanged(STOPPED, null)`. During PLAYING, implicit stop-then-play.
- `pause()` — no-op if not PLAYING
- `resume()` — no-op if not PAUSED
- `stop()` — idempotent, always transitions to STOPPED
- `setSpeed(float)` — clamps to [0.5, 2.0], applied immediately if playing, stored for next play if stopped
- `setSleepTimer(long durationMs)` — 0 or negative cancels
- `setSleepTimerEndOfChapter()` — sleep after current chapter ends
- `addPlaybackStateListener(PlaybackStateListener)` / `removePlaybackStateListener(PlaybackStateListener)`

#### Scenario: play() with missing file
- **WHEN** `play(url, key)` is called and the `.opus` file does not exist on disk
- **THEN** `touchAccess()` is NOT called, `onPlaybackStateChanged(STOPPED, null)` fires, warning logged

#### Scenario: play() with existing file
- **WHEN** `play(url, key)` is called and the `.opus` file exists
- **THEN** `touchAccess(key)` is called, file is loaded, ExoPlayer plays, state transitions to PLAYING

#### Scenario: play() while already playing different chapter
- **WHEN** `play(newUrl, newKey)` is called while PLAYING a different chapter
- **THEN** current chapter stops, new chapter starts (implicit stop-then-play)

#### Scenario: pause() when not playing
- **THEN** no-op

#### Scenario: setSpeed() clamps value
- **WHEN** `setSpeed(3.0)` is called
- **THEN** speed is clamped to 2.0

### Requirement: PlaybackStateListener interface
The service SHALL define `PlaybackStateListener` with three callbacks:
- `onPlaybackProgressChanged(String chapterUrl, long positionMs, long durationMs)` — fires ~1s interval during PLAYING only.

#### Scenario: Progress updates only during PLAYING
- **WHEN** playback state is PAUSED
- **THEN** `onPlaybackProgressChanged` does NOT fire

#### Scenario: Auto-advance notifies listener
- **WHEN** current chapter ends and next chapter is cached
- **THEN** `onPlaybackStateChanged(PLAYING, nextChapterUrl)` fires after auto-advance, and `onPlaybackProgressChanged` resumes for the new chapter

### Requirement: Getter behavior per state
Getters SHALL return values per this contract:
- BUFFERING: same as PLAYING/PAUSED except `getDurationMs()` may return 0 if ExoPlayer has not yet determined content duration (file header not read). `getProgress()` returns 0.0 in this case. Once duration is known (typically within first 100ms for local `.opus` files), getters behave identically to PLAYING.

#### Scenario: Getters after STOPPED
- **WHEN** state is STOPPED
- **THEN** `getCurrentChapterUrl()` returns null and `getPositionMs()` returns 0


When ExoPlayer reports STATE_ENDED, the service SHALL evaluate in this order:
1. If `isSleepTimerEndOfChapter` → transition to STOPPED
2. If `nextChapterUrl` is null → transition to STOPPED (last chapter)

#### Scenario: Sleep end-of-chapter overrides auto-advance
- **WHEN** sleep timer is set to end-of-chapter and chapter ends with next cached
- **THEN** service transitions to STOPPED (does NOT auto-advance)

#### Scenario: Last chapter ends
- **WHEN** chapter ends and `nextChapterUrl` is null
- **THEN** service transitions to STOPPED

#### Scenario: Next chapter cached — auto-advance
- **WHEN** chapter ends, no sleep timer, next is cached
- **THEN** service auto-advances: loads next chapter audio, transitions to PLAYING, fires `onPlaybackStateChanged(PLAYING, nextChapterUrl)`

#### Scenario: Next chapter not cached — stop
- **WHEN** chapter ends, no sleep timer, next exists but is not cached
- **THEN** service transitions to STOPPED — does not attempt generation (generation is fragment's responsibility)


#### Scenario: Auto-advance clears next pointers
- **WHEN** service auto-advances to next chapter
- **THEN** `nextChapterUrl`/`nextCacheKey` are set to null, `currentChapterUrl`/`currentCacheKey` are updated to the advanced chapter

#### Scenario: Auto-advance with stale next pointers
- **WHEN** service auto-advances but `nextChapterUrl`/`nextCacheKey` are stale (file no longer exists)
- **THEN** both are cleared to null, warning logged, service transitions to STOPPED

#### Scenario: Service uses pre-computed cache key
- **WHEN** service checks whether the next chapter is cached for auto-advance
- **THEN** service uses `nextKey` directly for `AudioCacheManager.has(nextKey)` — key derivation is the fragment's responsibility

### Requirement: Sleep timer via Handler
All sleep paths SHALL use `player.stop()` (not `player.pause()`) for a direct PLAYING → STOPPED transition with no intermediate PAUSED state. Timed sleep (15m/30m/45m/60m) uses `Handler.postDelayed()`. End-of-chapter sleep registers a one-shot STATE_ENDED callback. Timer is canceled on explicit stop or new timer selection.

#### Scenario: Timed sleep fires
- **WHEN** 30-minute sleep timer expires while PLAYING
- **THEN** `player.stop()` is called, state transitions directly to STOPPED, `stopSelf()` called

#### Scenario: End-of-chapter sleep
- **WHEN** sleep timer is set to end-of-chapter and chapter ends
- **THEN** `player.stop()` is called, state transitions directly to STOPPED, `stopSelf()` called — same as timed sleep

### Requirement: Playback speed persistence
Speed SHALL be saved to `SharedPreferences("tts_config", "tts_playback_speed")` on every `setSpeed()` call. On service creation, speed is restored from SharedPreferences. Speed persists across chapter transitions within a session and across sessions.

#### Scenario: Speed persists across app restart
- **WHEN** user sets speed to 1.5x, kills app, reopens, starts playback
- **THEN** playback starts at 1.5x

### Requirement: Audio focus via MediaSession
The MediaSession SHALL be configured with `AudioAttributes` using `CONTENT_TYPE_SPEECH` and `USAGE_MEDIA`. Media3 handles audio focus automatically: duck or pause on transient loss, pause on permanent loss, resume on focus regain.

#### Scenario: Phone call during playback
- **WHEN** a phone call starts while audio is PLAYING
- **THEN** playback pauses (permanent audio focus loss)

#### Scenario: Focus regained after call
- **WHEN** phone call ends and focus is regained
- **THEN** playback resumes automatically

### Requirement: MediaSession skip commands disabled
The service SHALL disable skip commands via `MediaSession.Callback.onConnect()`, returning a `ConnectionResult` with `availablePlayerCommands` excluding `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM` and `COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`. System UI (notification, lock screen, Bluetooth AVRCP) SHALL NOT show skip buttons.

#### Scenario: Lock screen shows no skip buttons
- **WHEN** audio is PLAYING and lock screen shows media controls
- **THEN** only play/pause and seek bar are available — no skip next/previous

### Requirement: Notification with explicit play/pause action
The notification SHALL be built manually with `NotificationCompat.Builder` and `MediaStyle`. One explicit action: play/pause via `PendingIntent.getService()` targeting `ACTION_TOGGLE_PLAYBACK`. The service handles this intent in `onStartCommand()`. `setShowActionsInCompactView(0)` ensures the compact view shows only the play/pause action. Notification is updated on state change (icon swap) and chapter advance (title/text update).

#### Scenario: Notification shows pause during playback
- **WHEN** state is PLAYING
- **THEN** notification shows pause icon and novel title / chapter text

#### Scenario: Notification shows play during pause
- **WHEN** state is PAUSED
- **THEN** notification shows play icon

#### Scenario: Notification tap toggles playback
- **WHEN** user taps play/pause action in notification
- **THEN** service receives ACTION_TOGGLE_PLAYBACK and toggles player state

### Requirement: Notification permission prompt
On Android 13+ (API 33+), ReaderFragment SHALL check `NotificationManagerCompat.areNotificationsEnabled()` before the first `service.play()` call. If denied, show a one-time rationale dialog. The "one-time" gate is persisted via `SharedPreferences("tts_config", "tts_notification_prompt_shown")`. If denied or dismissed, playback proceeds normally (in-app controls only, notification suppressed by OS).

#### Scenario: First playback on API 33+ with permission denied
- **WHEN** first play is attempted and POST_NOTIFICATIONS is denied
- **THEN** rationale dialog shown, `tts_notification_prompt_shown` set to true, playback proceeds regardless

#### Scenario: Subsequent playback with permission still denied
- **WHEN** play is attempted, permission denied, `tts_notification_prompt_shown` is true
- **THEN** no dialog shown, playback proceeds normally

### Requirement: ExoPlayer error handling
When ExoPlayer reports a playback error (e.g., corrupt `.opus` file, unsupported codec, I/O error), the service SHALL transition to STOPPED via the standard terminal contract: fire `onPlaybackStateChanged(STOPPED, null)`, reset all getters, call `stopSelf()`. The error is logged at WARN level. No retry — the fragment can re-trigger generation or prompt the user.

#### Scenario: Corrupt audio file
- **WHEN** ExoPlayer encounters a decoding error during playback
- **THEN** state transitions to STOPPED, error logged, no retry

#### Scenario: File deleted during playback
- **WHEN** the `.opus` file is deleted externally while ExoPlayer is playing
- **THEN** ExoPlayer reports I/O error, state transitions to STOPPED
