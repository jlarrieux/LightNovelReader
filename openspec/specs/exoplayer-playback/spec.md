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
- `setSpeed(float)` — clamps to [0.5, 3.0], applied immediately if playing, stored for next play if stopped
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
- **WHEN** `setSpeed(3.5)` is called
- **THEN** speed is clamped to 3.0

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

### Requirement: Playback speed clamp range and step
`TtsPlaybackService` SHALL expose:
- `public static final float MIN_SPEED = 0.5f`
- `public static final float MAX_SPEED = 3.0f`
- `public static final float DEFAULT_SPEED = 1.0f`
- `public static final float SPEED_STEP = 0.05f`

Any call to `setSpeed(float speed)` SHALL clamp its argument into `[MIN_SPEED, MAX_SPEED]` via `Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed))` before applying it to ExoPlayer. The clamp SHALL also run inside `loadSpeed()` against the persisted value for defense in depth. `SPEED_STEP` is NOT enforced by the service — any float within the clamp range is a valid speed at the ExoPlayer layer; the step constant exists for UI-layer consumers (see `playback-ui`).

#### Scenario: setSpeed above the ceiling is clamped
- **WHEN** a caller invokes `service.setSpeed(3.5f)`
- **THEN** the internal `speed` field becomes `3.0f` and ExoPlayer is updated with `new PlaybackParameters(3.0f)`

#### Scenario: setSpeed below the floor is clamped
- **WHEN** a caller invokes `service.setSpeed(0.1f)`
- **THEN** the internal `speed` field becomes `0.5f` and ExoPlayer is updated with `new PlaybackParameters(0.5f)`

#### Scenario: setSpeed inside the range with an off-grid float
- **WHEN** a caller invokes `service.setSpeed(1.123f)` (not a multiple of `SPEED_STEP`)
- **THEN** the internal `speed` field becomes `1.123f` (not rounded), ExoPlayer is updated with `new PlaybackParameters(1.123f)`, and `service.getSpeed()` returns `1.123f`

#### Scenario: Persisted value above the legacy ceiling survives restart
- **WHEN** `setSpeed(2.75f)` is called and the process later restarts
- **THEN** `loadSpeed()` reads `2.75f` from `SharedPreferences("tts_config")["tts_playback_speed"]`, clamps it into `[0.5, 3.0]` (no change), and the service applies `2.75f` to ExoPlayer on the first playback start

### Requirement: Non-finite speed values default to DEFAULT_SPEED
`TtsPlaybackService.setSpeed(float)` SHALL check `Float.isNaN(speed) || Float.isInfinite(speed)` at entry; if either is true, it SHALL substitute `DEFAULT_SPEED` before applying the clamp. `loadSpeed()` SHALL perform the same check against the persisted value so a corrupted prefs entry cannot escape.

#### Scenario: NaN input defaults to 1.0x
- **WHEN** `service.setSpeed(Float.NaN)` is called
- **THEN** the internal `speed` field becomes `1.0f`, `new PlaybackParameters(1.0f)` is applied, and the persisted prefs entry is updated to `1.0f`

#### Scenario: Positive infinity input defaults to 1.0x
- **WHEN** `service.setSpeed(Float.POSITIVE_INFINITY)` is called
- **THEN** the internal `speed` field becomes `1.0f` (DEFAULT_SPEED, not MAX_SPEED — the substitution happens before the clamp)

#### Scenario: Corrupted persisted value defaults to 1.0x
- **WHEN** `SharedPreferences("tts_config")["tts_playback_speed"]` contains `Float.NaN` at `loadSpeed()` time
- **THEN** the service starts with speed `1.0f` and overwrites the prefs entry to `1.0f`

### Requirement: Canonical speed label formatter
`TtsPlaybackService` SHALL expose `public static String formatSpeed(float speed)` that produces a single-source-of-truth speed label. Any UI layer displaying the speed SHALL use this method.

Contract:
- If `Math.round(speed * 100f) % 10 == 0`, return `String.format(Locale.US, "%.1fx", speed)`.
- Otherwise, return `String.format(Locale.US, "%.2fx", speed)`.

Locale is always `Locale.US` so the decimal separator is `.` regardless of device locale, and the rendered width is stable across users.

#### Scenario: On-grid values render with one decimal
- **WHEN** `formatSpeed(0.5f)` / `formatSpeed(1.0f)` / `formatSpeed(2.7f)` / `formatSpeed(3.0f)` is called
- **THEN** the returned strings are exactly `"0.5x"` / `"1.0x"` / `"2.7x"` / `"3.0x"` respectively

#### Scenario: Off-grid values render with two decimals
- **WHEN** `formatSpeed(1.35f)` / `formatSpeed(2.75f)` is called
- **THEN** the returned strings are exactly `"1.35x"` / `"2.75x"` respectively

#### Scenario: Float drift in the third decimal snaps to the nearest branch
- **WHEN** `formatSpeed(1.0000001f)` is called (FP drift from an on-grid value)
- **THEN** `Math.round(100.00001f) == 100`, `100 % 10 == 0`, and the returned string is `"1.0x"` — the rule is tolerant of sub-cent FP error

#### Scenario: Decimal separator is always `.`
- **WHEN** `formatSpeed(1.5f)` is called on a device with a locale that uses `,` as decimal separator (e.g. `Locale.FRANCE`)
- **THEN** the returned string is still `"1.5x"` (Locale.US is hard-coded in the formatter)

### Requirement: Playback speed persistence
Speed SHALL be saved to `SharedPreferences("tts_config", "tts_playback_speed")` on every `setSpeed()` call. On service creation, speed is restored from SharedPreferences via `loadSpeed()`, which clamps into `[MIN_SPEED, MAX_SPEED]` and substitutes `DEFAULT_SPEED` for any non-finite value. Speed persists across chapter transitions within a session and across sessions. The persisted float is a raw speed value (not a step index) and MAY be any value in the clamp range — values stored by prior app versions that used a narrower ceiling (e.g. `2.0f`) remain valid and load unchanged; values stored by this or later versions MAY exceed the prior ceiling up to `3.0f`.

#### Scenario: Speed persists across app restart
- **WHEN** user sets speed to 1.5x, kills app, reopens, starts playback
- **THEN** playback starts at 1.5x

#### Scenario: Speed above legacy ceiling persists across app restart
- **WHEN** user sets speed to 2.75x via the picker, kills app, reopens, starts playback
- **THEN** playback starts at 2.75x (the widened `MAX_SPEED = 3.0f` accommodates the value)

#### Scenario: Legacy persisted value is unchanged by the ceiling widening
- **WHEN** a prefs file written by a prior app version contains `tts_playback_speed = 1.75f`
- **THEN** the current service loads `1.75f` unchanged and applies it to ExoPlayer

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
