# exoplayer-playback Specification

## Purpose
Defines requirements for the ExoPlayer-based TTS audio playback service, including service lifecycle, playback state management, notification controls, sleep timer, speed persistence, and audio focus.
## Requirements
### Requirement: TtsPlaybackService as foreground bound service
`TtsPlaybackService` SHALL extend `Service` directly (not `MediaSessionService` or `MediaBrowserService`). ReaderFragment binds via `bindService()` / `ServiceConnection`. The service creates an `ExoPlayer` instance and `MediaSession` in `onCreate()` and releases both in `onDestroy()`.

When the user selects the in-app playback provider, `ReaderFragment` SHALL start `TtsPlaybackService` with a preparation action before cache revalidation, audio download, or waiting for a delayed service connection. The service SHALL immediately enter the started and foreground states with a cancellable “Preparing audio” notification. If playback is already active, preparation SHALL reuse that started foreground session without replacing its playback notification. When `play()` accepts a verified local audio cache entry, it SHALL consume the pending preparation and begin playback in the same started session. The service SHALL continue the active playback session and retain any accepted cached next-chapter candidate independently of the reader's binding. A transition to `STOPPED` SHALL remove the foreground notification and call `stopSelf()` to end the started lifetime.

Pending Play SHALL remain eligible to complete after the reader reaches `onStop()`; returning to the reader SHALL NOT be required for cache revalidation, download completion, or delayed service binding to deliver that request. Existing `onDestroyView()` cleanup SHALL continue to cancel reader-owned pending work and its matching preparation, without stopping playback that has already begun. A request identity SHALL prevent stale completion or cancellation from clearing a newer preparation or active playback. Cache/download failure, explicit cancellation, preparation-notification dismissal, or a rejected/missing cache entry SHALL clear the matching preparation, foreground notification, and started lifetime. Once a verified chapter is accepted, natural completion without an accepted cached next chapter, explicit Stop, notification dismissal, player error, and sleep-timer completion SHALL use the terminal stop path; a failed next-chapter handoff SHALL end the session.

The client-side service-start call and service-side foreground promotion SHALL handle `ForegroundServiceStartNotAllowedException` and `SecurityException` without crashing. On refusal, the pending Play SHALL be dropped, any preparation state acquired SHALL be cleared, and playback SHALL NOT fall back to a bound-only service. The refusal SHALL be logged; if the reader remains attached, it SHALL show brief feedback asking the user to return and press Play again.

#### Scenario: Service created on first bind
- **WHEN** ReaderFragment calls `bindService()` with `BIND_AUTO_CREATE`
- **THEN** the service is created, ExoPlayer and MediaSession are initialized

#### Scenario: Service destroyed when no clients and not foreground
- **WHEN** the last client unbinds and the service is neither in foreground state nor in started state
- **THEN** the service is destroyed, ExoPlayer and MediaSession are released

#### Scenario: In-app Play prepares the started foreground service before asynchronous work
- **WHEN** the user selects the in-app playback provider
- **THEN** ReaderFragment starts TtsPlaybackService with its preparation action before cache revalidation, download, or delayed service connection
- **AND** the service enters the started and foreground states with a cancellable “Preparing audio” notification
- **AND** accepting a verified cached chapter consumes that preparation and begins playback in the same started session

#### Scenario: Pending Play remains eligible after the reader reaches onStop
- **WHEN** a Play request is pending and the reader reaches `onStop()` while its view remains alive
- **AND** cache revalidation, audio download, or delayed service binding completes afterward
- **THEN** the request remains eligible to begin playback without another Play action or the reader becoming visible again

#### Scenario: Playing service survives the reader's last unbind
- **WHEN** the service is `PLAYING` or `BUFFERING` in its started foreground session
- **AND** `ReaderFragment` removes its final binding when the reader view is destroyed
- **THEN** the service remains started and foreground, and current playback continues with its position advancing
- **AND** an accepted cached next-chapter candidate remains available for the existing natural auto-advance after unbinding
- **AND** when the chapter ends without an accepted cached next-chapter candidate, the service transitions to `STOPPED`, removes the foreground notification, and calls `stopSelf()`

#### Scenario: Refused foreground start drops Play visibly and safely
- **WHEN** Android refuses the service start or foreground promotion for the preparation request
- **THEN** the app does not crash and does not start playback through a bound-only service
- **AND** the matching preparation state, foreground notification, and started lifetime are cleared
- **AND** the refusal is logged and brief retry guidance is shown if the reader remains attached

#### Scenario: Preparation failure or cancellation ends only its matching pending lifetime
- **WHEN** cache/download work fails, the pending Play is cancelled, its preparation notification is dismissed, or the cache entry is rejected or missing
- **THEN** the matching preparation notification and started lifetime are cleared
- **AND** an unrelated newer preparation or active playback session remains unaffected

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
`TtsPlaybackState` SHALL define the playback states `STOPPED`, `PLAYING`, `PAUSED` and `BUFFERING`.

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

#### Scenario: Service claims the confirmed cache snapshot for auto-advance
- **WHEN** service auto-advances to an accepted next-chapter candidate
- **THEN** service calls `AudioCacheManager.markLoadedIfCurrent(snapshot)` to confirm the candidate's cache snapshot is still current, then plays the audio file from that snapshot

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
The service SHALL disable skip commands via `MediaSession.Callback.onConnect()`, returning a `ConnectionResult` with `availablePlayerCommands` excluding `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM` and `COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`. System UI (notification, lock screen, Bluetooth AVRCP) SHALL NOT show next- or previous-chapter skip buttons. System media surfaces MAY show the fixed backward and forward 30-second controls.

#### Scenario: Lock screen offers fixed skips without chapter navigation
- **WHEN** audio is PLAYING and the lock screen shows media controls
- **THEN** next- and previous-chapter controls are unavailable

### Requirement: Notification with explicit play/pause action
The notification SHALL be built manually with `NotificationCompat.Builder` and `MediaStyle`. The notification SHALL contain explicit play/pause, backward 30-second, and forward 30-second actions implemented with service `PendingIntent`s.

Play/pause SHALL target `ACTION_TOGGLE_PLAYBACK`; both skip actions SHALL call the same bounded chapter-seeking operations used by the reader and `MediaSession`. The service handles this intent in `onStartCommand()`. It handles both skip intents there as well. The compact notification view SHALL show all three actions. Notification is updated on state change (icon swap) and chapter advance (title/text update).

#### Scenario: Notification shows pause during playback
- **WHEN** state is PLAYING
- **THEN** notification shows pause icon and novel title / chapter text
- **AND** the notification shows backward and forward 30-second actions

#### Scenario: Notification shows play during pause
- **WHEN** state is PAUSED
- **THEN** notification shows play icon
- **AND** the notification shows both 30-second skip actions

#### Scenario: Notification skip action stays within the current chapter
- **WHEN** the user taps a backward or forward action in the notification
- **THEN** the service applies the shared 30-second boundary rule and does not select another chapter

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

### Requirement: Bounded 30-second chapter seeking
`TtsPlaybackService` SHALL provide backward and forward seek actions that share a fixed interval of 30,000 milliseconds. When a current media item has a known positive duration and is not ended, the target SHALL be `clamp(currentPosition - 30000, 0, duration)` for backward seeking and `clamp(currentPosition + 30000, 0, duration)` for forward seeking. A request without an active current media item, while playback is stopped or ended, or while duration is unknown or non-positive SHALL be a no-op. Seeking SHALL NOT select or advance to another chapter.

When a forward seek targets the chapter duration, the service SHALL use its existing chapter-completion behavior: stop playback, clear the active playback session, and remove the foreground notification. It SHALL NOT select or start another chapter.

#### Scenario: Forward seek moves by 30 seconds
- **WHEN** the active chapter is at 10,000 ms with a known duration of 120,000 ms and the user requests a forward skip
- **THEN** playback seeks to 40,000 ms in the same chapter

#### Scenario: Backward seek clamps at the chapter start
- **WHEN** the active chapter is at 10,000 ms and the user requests a backward skip
- **THEN** playback seeks to 0 ms in the same chapter

#### Scenario: Forward seek clamps at the chapter end
- **WHEN** the active chapter is at 110,000 ms with a duration of 120,000 ms and the user requests a forward skip
- **THEN** the target is the 120,000 ms chapter boundary, existing chapter-completion behavior stops and clears the session, and no other chapter is selected

#### Scenario: Seek is ignored when there is no seekable current chapter
- **WHEN** a skip is requested while playback is stopped or ended, no current media item is loaded, or the duration is unknown or non-positive
- **THEN** no seek, chapter selection, or playback-state change occurs

### Requirement: MediaSession fixed-skip controls and media-button events
The `MediaSession` SHALL expose backward and forward fixed 30-second controls for system media surfaces, including lock-screen controls. Its callback SHALL route those controls through the same bounded chapter-seeking actions used by the notification and reader. A `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event SHALL request one corresponding 30-second skip through that same path, and a `KEYCODE_MEDIA_PREVIOUS` or `KEYCODE_MEDIA_NEXT` key-down event SHALL request one corresponding backward or forward skip respectively through that same path; other media-button events SHALL retain their existing Media3 handling. The callback SHALL issue a skip only on the initial `ACTION_DOWN` (`repeatCount == 0`) and SHALL consume key-up or repeated key-down events for those four keys without another skip. These events SHALL retain the existing current-chapter boundary behavior and SHALL NOT select or auto-play another chapter.

#### Scenario: Lock-screen controls request fixed chapter skips
- **WHEN** audio is active and the lock screen displays the session controls
- **THEN** the backward and forward controls request a 30-second skip within the current chapter

#### Scenario: Bluetooth rewind and fast-forward request fixed chapter skips
- **WHEN** the session receives a `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event from a Bluetooth or other media-button controller
- **THEN** it requests one 30-second backward or forward skip respectively, using the same chapter-boundary behavior

#### Scenario: Headphone and physical car next/previous keys request fixed chapter skips
- **WHEN** the session receives `KEYCODE_MEDIA_NEXT` or `KEYCODE_MEDIA_PREVIOUS` as a media-button key event from headphones, Bluetooth, or a physical car control
- **THEN** an initial key-down requests one 30-second forward or backward skip respectively through the same bounded path, within the current chapter
- **AND** reaching the chapter end follows the existing skip-to-end behavior and does not select or auto-play another chapter

#### Scenario: Repeated next/previous key events do not repeat a skip
- **WHEN** the session receives a key-up or repeated key-down event for `KEYCODE_MEDIA_NEXT` or `KEYCODE_MEDIA_PREVIOUS`
- **THEN** it consumes the event without issuing another skip

### Requirement: Reader-owned revision-bound next-chapter handoff
When a reader load has a non-empty next chapter URL, `ReaderFragment` SHALL let the existing `ChapterPrefetcher` confirm the next chapter's cached audio before handing a one-item candidate to `TtsPlaybackService`. The candidate SHALL bind the source chapter URL, next chapter URL, cache key already computed by the prefetch path, the exact cache snapshot confirmed by that operation, and the notification title/text for the next playing item, and the immutable replayCopyId (zero for a canonical reader or the positive replay row ID for a copy). The service SHALL NOT derive a cache key, parse chapter content, search the cache by chapter URL, or perform network work at chapter completion.

The prefetch result SHALL retain the snapshot revision actually confirmed by its cache fill or revalidation. A result that cannot establish that exact revision SHALL NOT create a candidate. `ReaderFragment` SHALL accept a completion only while its captured reader-load generation and source/next URL pair still match. If the service connection is pending, the fragment MAY retain one pending candidate and SHALL recheck that identity before delivery. The service SHALL retain at most one candidate, replacing it when a newer valid candidate is delivered.

A reader-handed candidate SHALL be accepted only when its replayCopyId equals both the explicitly installed bound-reader identity and the playback-session identity currently producing audio. A service-owned prefetch candidate offered without a live reader SHALL inherit the ID of the candidate that actually started playing and SHALL match the bound-reader identity retained from the current service lifetime and the playback-session identity. An unset identity SHALL fail closed and SHALL remain distinct from canonical ID zero. URLs, titles, and hosts SHALL NOT establish identity.

Before a reader changes identity, it SHALL invalidate its reader-owned handoff and prefetch, request the service identity handoff, and withhold candidate delivery until the service confirms that it cleared the accepted candidate and service-owned prefetch and installed the new ID. The service SHALL clear those candidates and prefetch before adopting a different ID. Copy loads SHALL remain gated on that confirmation. Canonical chapter loads SHALL proceed without waiting for service binding or acknowledgement; until canonical ID zero is acknowledged, they SHALL retain manual playback but offer no automatic-advance candidate.

The reader SHALL retain its existing prefetch for the chapter it displays. Separately, after an accepted auto-advance candidate actually starts playing, `TtsPlaybackService` SHALL use a service-owned `ChapterPrefetcher` to prefetch at most the one direct next chapter named by that playing candidate's `nextNeighborUrl`. The service owner SHALL start only after the player confirms that the accepted auto-advance candidate is the current chapter and is actually playing. Preparing a candidate or requesting `play()` alone SHALL NOT start service-owned prefetch. When a manually opened chapter is playing and its reader view is destroyed without an accepted candidate, the reader SHALL hand the service that chapter's direct next link and replay-copy identity so the service can start one-ahead lookup. If an accepted reader candidate is already available, the service SHALL NOT start a duplicate lookup.

The service-owned prefetch SHALL use the existing `URLHandler` chapter fetch and `ChapterPrefetcher` pipeline, including the existing pre-rendered-audio lookup or cache revalidation and exact cache-snapshot confirmation. It SHALL carry the replayCopyId of the playing candidate onto every candidate it creates and offer a confirmed candidate through the existing identity-checked service candidate-acceptance path. It SHALL NOT submit synthesis work or add a server call kind. The service SHALL follow only the current chapter's direct next link: an empty next link or a direct next chapter without confirmed cached audio SHALL produce no candidate and no later-link lookup. When playback reaches that chapter's end without a ready candidate, it SHALL stop at that chapter without skipping ahead. The system SHALL NOT build a queue deeper than one chapter or a prefetch progress view.

The service-owned `ChapterPrefetcher` SHALL be created lazily only when an accepted auto-advance candidate actually starts playing or a manually opened chapter's reader view is destroyed during playback, and the chapter has a non-empty direct next link. It SHALL NOT retain a `ReaderFragment`, `Activity`, view, or reader-owned prefetcher. It SHALL read `freeWebNovelSynonyms` and `blockedStrings` through the existing `SaverLoaderUtils.loadSetFromLocal()` app-local sources. It SHALL resolve the notification title with `NovelDatabaseHelper.getNovelByUrl(currentChapterUrl)`, using that row's title when available and the existing `Light Novel Reader` fallback otherwise; it SHALL NOT receive the reader's title. It SHALL use application context so the existing `tts_config` / `tts_prefetch_wifi_only` preference continues to govern this prefetch.

The service and reader SHALL use separate `ChapterPrefetcher` instances and independent generations. Destroying or unbinding the reader SHALL stop only reader-owned prefetch work and SHALL NOT cancel an in-flight service-owned request or shut down the shared offline queue while the service still owns it. The reader view and service owner SHALL each hold an offline-queue lease while active; the existing queue SHALL start for the first owner and shut down only after its last owner releases the lease. Reader teardown SHALL NOT cancel every future tracked by the shared `TtsJobClient` as a way to stop reader-owned prefetch.

`ChapterPrefetcher.cancelPrefetch()` SHALL invalidate the current generation and cancel its active fetch and lookup futures; a completion from an older generation SHALL NOT deliver or restore a service candidate. For a seek or skip within the still-active chapter, the service SHALL invalidate in-flight prefetch and MAY start one fresh generation for the same direct next URL only when no accepted candidate remains current and end-of-chapter sleep is not selected. A skip to the chapter end SHALL NOT wait for an unfinished lookup; it SHALL retain the existing skip-to-end behavior. Opening or explicitly navigating to another chapter, replacing the active playback/provider, or selecting another voice/provider SHALL invalidate the old service generation and clear its old target and candidate before replacement proceeds. Selecting end-of-chapter sleep SHALL invalidate in-flight work, clear the service-owned candidate, and prevent a restart for the current chapter.

Every service transition to stopped playback SHALL invalidate and shut down the service-owned prefetcher, clear its target, and release its offline-queue lease before the service stops itself. This includes explicit stop, playback ending without an accepted candidate, end-of-chapter or timed sleep, player error, and a loaded-audio replacement that stops playback. `onDestroy()` SHALL repeat this release idempotently. A later playback session SHALL create a fresh service owner after a later accepted auto-advance actually starts playing or a manual chapter handoff occurs. The service-owned prefetch SHALL NOT change existing saved-position timing: prefetch, candidate delivery, preparation, or a `play()` request alone SHALL NOT move the saved position; after a candidate actually starts playing, canonical candidates SHALL continue through `ReadingPositionRepository`, while positive replayCopyId candidates SHALL use only the copy-row save by ID. While the reader remains visible, audio advancement SHALL NOT turn its page or change its displayed chapter or navigation state.

#### Scenario: Copy candidate preserves replay identity
- **WHEN** a copy reader's prefetch confirms the direct next chapter
- **THEN** the candidate carries that copy row ID along with the source, next URL, confirmed cache snapshot, and notification metadata
- **AND** the service accepts it only after the reader and playing-session identities both match

#### Scenario: Reader prefetch hands off manual playback when the view closes
- **WHEN** a manually opened chapter is playing and the reader view is destroyed before its own prefetch offers a candidate
- **THEN** the reader gives the service the chapter's direct next link and replay-copy identity
- **AND** the service starts one direct-next lookup under its own prefetcher
- **WHEN** an accepted reader candidate is already available
- **THEN** the service starts no additional lookup

#### Scenario: Reader prefetch and service continuation have separate owners
- **WHEN** the reader loads a chapter with a next link
- **THEN** its reader-owned prefetch confirms and offers that chapter's cached audio through the existing candidate handoff
- **AND** no service-owned prefetch starts while that manually opened chapter is still shown in the reader
- **WHEN** an accepted auto-advance candidate later starts playing
- **THEN** the service-owned prefetch starts for only that playing chapter's direct next link, independently of the reader view

#### Scenario: Service prefetch starts only after actual auto-advanced playback
- **WHEN** an auto-advance candidate is prepared or `play()` is requested but the player has not confirmed that candidate is actually playing
- **THEN** no service-owned next-chapter request starts
- **WHEN** the player confirms that the current accepted auto-advance candidate is playing
- **THEN** the service starts one prefetch request for that candidate's direct next link

#### Scenario: Direct next chapter is absent or not ready
- **WHEN** the playing chapter has no direct next link or the direct next chapter has no confirmed cached audio
- **THEN** the service offers no candidate and does not inspect a later link
- **AND** playback stops at the current chapter's natural end without skipping ahead
- **AND** the saved position remains on the last chapter that actually started playing

#### Scenario: Reader view closes during service-owned prefetch
- **WHEN** the reader view is destroyed while a service-owned fetch or audio lookup is in flight
- **THEN** the reader shuts down only its own prefetcher and releases its own offline-queue lease
- **AND** the service request may complete and offer a candidate if its service generation is still current
- **AND** the shared offline queue remains active while the service owner retains its lease

#### Scenario: Seek or within-chapter skip invalidates an unfinished request
- **WHEN** the user seeks or skips within a chapter while service-owned prefetch is in flight
- **THEN** the service invalidates that generation so its late completion cannot offer a candidate
- **AND** if playback remains active with no current accepted candidate and no end-of-chapter sleep, the service may start one fresh request for the same direct next URL
- **WHEN** a skip reaches the chapter end
- **THEN** the service does not wait for unfinished prefetch work and preserves the existing skip-to-end behavior

#### Scenario: Chapter or voice/provider replacement invalidates old service context
- **WHEN** the user opens or explicitly navigates to another chapter, replaces active playback/provider, or selects another voice/provider
- **THEN** the service invalidates its in-flight generation and clears the old service-owned target and candidate before replacement proceeds
- **AND** the reader-owned prefetch for the chapter it displays remains independent
- **AND** service-owned chaining resumes only after a later accepted auto-advance actually starts playing

#### Scenario: End-of-chapter sleep prevents service prefetch from continuing
- **WHEN** the user selects end-of-chapter sleep while service-owned prefetch is active
- **THEN** the service invalidates the in-flight generation, clears its service-owned candidate, and does not restart prefetch for that chapter
- **AND** the existing completion policy stops playback at the chapter end

#### Scenario: Every stopped service releases its prefetch owner
- **WHEN** playback is explicitly stopped, ends without a ready candidate, reaches a sleep boundary, a forward skip reaches the chapter end, encounters a player error, replaces loaded audio by stopping, or the service is destroyed
- **THEN** the service invalidates and shuts down its service-owned prefetcher and releases its offline-queue lease
- **AND** no completion from the old generation can restore a candidate or restart prefetch
- **AND** repeated cleanup during `onDestroy()` has no additional effect

#### Scenario: Wi-Fi-only setting applies to service-owned prefetch
- **WHEN** `tts_prefetch_wifi_only` is enabled and the active network is not Wi-Fi
- **THEN** the service-owned `ChapterPrefetcher` skips the request under the same existing preference check used by the reader

#### Scenario: Service-owned prefetch does not turn the visible reader
- **WHEN** service-owned prefetch confirms audio or playback auto-advances while `ReaderFragment` remains visible
- **THEN** the reader remains on its loaded chapter and does not navigate or change its in-memory chapter state
- **AND** the existing saved-position contract continues to follow the chapter actually being heard only after playback starts

#### Scenario: Confirmed cached audio reaches the service
- **WHEN** prefetch confirms a local audio revision for the loaded chapter's next URL and the reader-load identity still matches
- **THEN** the fragment hands the service the source URL, next URL, precomputed key, exact confirmed snapshot, and next-item notification metadata
- **AND** the service does not derive a key or perform a cache lookup by URL

#### Scenario: Prefetch completion belongs to an old reader load
- **WHEN** the reader load generation or source/next URL pair changes before prefetch completes
- **THEN** the late result is discarded and cannot replace the service's candidate

#### Scenario: Next audio is not confirmed in the cache
- **WHEN** the existing prefetch path does not confirm a current local audio revision
- **THEN** no candidate is delivered and the service follows its existing stop behavior at chapter completion
- **AND** no text is submitted for synthesis

### Requirement: Candidate source and cache revision govern natural advance
On natural ExoPlayer `STATE_ENDED`, after the existing end-of-chapter sleep precedence, the service SHALL advance only when its candidate's source chapter URL matches the chapter that ended and the candidate's captured cache snapshot can be atomically marked loaded while still current. The atomic claim SHALL compare the cache key, file, size, modification time, and opaque revision token under the cache lock, and set the loaded key in that same critical section. The service SHALL start the file from that claimed snapshot.

If the candidate source does not match the chapter that ended, the service SHALL stop that chapter without advancing it. A candidate for a different loaded reader chapter MAY remain available for a later play of its matching source. If the candidate snapshot is no longer current, or its file is missing, the service SHALL clear that candidate, log a warning, and stop; it SHALL NOT switch to a replacement that happens to use the same key. Once claimed, existing loaded-key protections SHALL prevent cache-managed replacement or eviction while the file is playing.

Before natural advance, the service SHALL also recheck candidate identity. A reader-handed candidate is eligible only when its replayCopyId equals both the bound-reader identity and the playing-session identity. A service-owned candidate with no live reader is eligible only when its inherited ID matches the retained bound-reader identity and the playing-session identity. If either required identity is unset or differs, the service SHALL reject and clear the candidate, log the mismatch, and stop without advancing or saving. Matching source URLs or cache keys do not override an identity mismatch.

#### Scenario: Confirmed revision remains current at natural completion
- **WHEN** a chapter naturally ends without end-of-chapter sleep and its candidate source matches the ended chapter
- **AND** the candidate's exact cache snapshot is still current
- **THEN** the service atomically claims and plays that snapshot, updates the current URL and key, clears the one-item next pointers, updates notification metadata, and emits the existing PLAYING callback for the next URL

#### Scenario: Same-key cache revision changed after handoff
- **WHEN** a same-key replacement or eviction occurs after candidate confirmation but before natural completion
- **THEN** the service rejects and clears the candidate, logs a warning, and stops without playing the replacement

#### Scenario: Reader has moved to a different source chapter
- **WHEN** the chapter ending in the service does not match the candidate's source URL
- **THEN** that ending cannot consume the candidate or advance to its next URL
- **AND** the service stops the ended chapter while a candidate for another loaded chapter remains eligible only for a later play of its matching source

#### Scenario: Copy playback rejects a canonical candidate for the same chapter URL
- **WHEN** a replay copy is playing and a canonical candidate has the same source chapter URL and current cache snapshot
- **THEN** the service rejects it because its replayCopyId does not match both service identities
- **AND** no auto-advance or position save occurs

#### Scenario: Canonical playback rejects a copy candidate for the same chapter URL
- **WHEN** canonical playback is active and a positive-ID copy candidate has the same source chapter URL and current cache snapshot
- **THEN** the service rejects it because its replayCopyId does not match both service identities
- **AND** no auto-advance or position save occurs

#### Scenario: Copy playback rejects another copy candidate for the same chapter URL
- **WHEN** copy A is playing and a candidate for copy B has the same source chapter URL and current cache snapshot
- **THEN** the service rejects it because its replayCopyId does not match both service identities
- **AND** no auto-advance or position save occurs

#### Scenario: Service-owned candidate remains eligible after reader unbind
- **WHEN** no reader is bound and a service-owned candidate inherits the ID of the playing candidate
- **THEN** it remains eligible only while that ID matches the retained bound-reader identity and playing-session identity
- **AND** a candidate with a different inherited ID is rejected even when its source URL is equal

### Requirement: Handoff lifetime and reader-position boundary
An in-flight or fragment-pending candidate SHALL be invalidated when a new reader load or explicit chapter navigation makes its captured reader-load identity stale. On a new reader load or explicit chapter navigation, `ReaderFragment` SHALL also clear any accepted service candidate when `TtsPlaybackService` is bound, so the prior reader position cannot authorize a later auto-advance. If the reader view is destroyed before the service accepts the candidate, the fragment SHALL discard it. Once accepted, the service owns the candidate independently of the fragment and SHALL retain it while its foreground playback continues, including when the app backgrounds or the fragment unbinds. Unbinding or destroying the fragment alone SHALL NOT clear an accepted service candidate. The candidate is in-memory state and is not restored after process death or service recreation.

The service SHALL track the identity of the last explicitly bound reader separately from the identity of the playback session currently producing audio. An unset reader identity SHALL not be treated as canonical ID zero. On every identity switch, including canonical-to-copy, copy-to-canonical, and copy-to-copy, the service SHALL clear the accepted candidate, pending position candidate, and service-owned prefetch before adopting the new bound-reader identity. The switch SHALL be symmetric and SHALL apply even when URLs are equal. Copy content SHALL wait until that clear and identity acknowledgement succeed; canonical content SHALL NOT wait for service binding or identity acknowledgement.

Installing a different reader identity SHALL NOT relabel audio already playing. A manual play request carries the requesting reader ID, but the playing-session identity SHALL change only after that request actually starts. An accepted next candidate SHALL establish its own playing-session identity only after playback actually starts. Pause and resume retain the current identity. Reader unbind or view destruction SHALL preserve both service identities and SHALL NOT cancel a matching service-owned prefetch; it releases only reader-owned work.

Auto-advance SHALL update service playback and the existing notification chapter metadata. Only after an accepted candidate reports that playback actually started SHALL the service save the advanced position. A candidate with canonical ID zero SHALL use the existing ReadingPositionRepository.saveReadingPosition and its existing ReadingPositionSyncClient path, unchanged. A candidate with a positive replayCopyId SHALL call only NovelDatabaseHelper.saveReplayCopyPosition using that row ID, candidate chapter URL and label, timestamp, and neighbor links; it SHALL NOT call ReadingPositionRepository.saveReadingPosition or ReadingPositionSyncClient and SHALL NOT touch shared position files, the canonical row or its notes, server position sync, or cloud/Drive backup. If the copy-only save reports zero affected rows, the service SHALL log a line and return normally without a canonical fallback; deletion of the copy row during playback SHALL not crash. Runtime save failures SHALL remain contained by the existing callback handling and SHALL NOT fall back to a canonical save. The canonical local update SHALL continue to use the existing reading-position records, including the current chapter URL, neighboring links, title-to-URL mapping, and novel record. The service-owned write path SHALL work without a live `ReaderFragment`.

Prefetch, candidate handoff, preparation, or a `play()` request alone SHALL NOT update the saved reading position. A candidate rejected by source or cache-revision checks, a candidate whose playback setup fails or never starts, end-of-chapter sleep, and forward-skip-to-end SHALL NOT move the saved position. If the current chapter has no direct next link, or its directly linked next chapter is missing or not ready, auto-play SHALL stop without skipping ahead; the saved position SHALL remain on the last chapter that actually started playing.

While `ReaderFragment` remains visible, the position update SHALL NOT navigate the reader, replace its loaded chapter URL, change its visible chapter content, or change its in-memory navigation state. The screen may therefore remain on the earlier chapter while the saved position follows playback. When saving instance state for recreation, the fragment SHALL capture the displayed chapter's positive `Novel.id` and its `lastReadDate` when available. On recreation, it SHALL first restore its saved URL, navigation links, and cached chapter text, then bind `currentNovel` and its notes title value from the local database row identified by the captured `Novel.id`. This binding SHALL NOT depend on an exact match for the restored chapter URL, which may be older than the URL now stored on that row, and SHALL remain in place if reconciliation is skipped or its load attempt fails. It SHALL open the saved-position URL through the ordinary content-load path exactly once only when that URL differs from the restored chapter URL, the positive `Novel.id` captured with the restored chapter matches the positive ID resolved for the saved-position URL, and the saved-position row's `lastReadDate` is strictly later than the timestamp captured for the restored chapter. The displayed chapter remains the fallback whenever the saved position is absent or cannot be resolved to a novel row, identity or timestamp metadata is unavailable, the IDs differ, the URLs are equal, or the saved-position timestamp is not later. If the captured ID is absent or its row is missing, the fragment SHALL still restore the saved chapter and cached text without a network request, but SHALL NOT guess a notes binding from its potentially stale URL, title, or host. A fresh launch with an explicit `url` argument SHALL continue to open that requested URL and SHALL NOT reconcile it against the saved position. A selected saved-position URL SHALL be attempted once; if its load fails, returns no content, or cannot complete while offline, the fragment SHALL restore the saved URL, links, the ID-based novel binding when available, and cached text without retry. Reconciliation itself SHALL NOT perform a separate position write; a successful ordinary content load SHALL use only its existing position-save path.

For canonical playback, a successful reading-position sync describes the latest chapter that actually started playing; playback progress and the service notification describe the chapter currently playing. The server sync SHALL remain asynchronous and best-effort: a sync failure SHALL be logged and dropped without a retry, new user-facing UI, crash, or playback delay. In that case the local position remains advanced and the server may retain an older position until a later successful sync.

#### Scenario: View is destroyed before and after candidate acceptance
- **WHEN** `ReaderFragment` is destroyed before handing off a candidate
- **THEN** it discards the pending candidate and no auto-advance occurs from that candidate
- **WHEN** the service already accepted the candidate before the fragment is destroyed or unbinds
- **THEN** the service may use it at natural completion without a live fragment
- **AND** when that candidate actually starts playing, the service saves by its candidate identity; only a canonical candidate uses the existing server sync

#### Scenario: Reader position changes while the service is bound
- **WHEN** the service has accepted a candidate and a new reader load begins or the user explicitly navigates to another chapter while the service is bound
- **THEN** `ReaderFragment` clears the accepted service candidate, even if the old chapter is still playing
- **AND** the service cannot use that candidate for a later auto-advance
- **WHEN** the fragment only unbinds or is destroyed without a new reader load or explicit navigation
- **THEN** the accepted service candidate remains available to the service

#### Scenario: Audio advances while the reader remains on its loaded chapter
- **WHEN** natural completion advances audio from chapter N to chapter N+1 and chapter N+1 actually starts playing
- **THEN** service playback progress and notification metadata describe chapter N+1
- **AND** the reader URL, visible content, and in-memory navigation remain on chapter N while the saved position and any successful server sync attempt describe chapter N+1

#### Scenario: Missing or not-ready direct next chapter
- **WHEN** the current page has no next link, or its direct next chapter has no ready cached audio
- **THEN** prefetch produces no candidate and auto-play stops at the current chapter
- **AND** the saved position remains on the last chapter that actually started playing
- **AND** the app does not search later links or skip over the unavailable chapter

#### Scenario: Prefetch or play request does not move the saved position
- **WHEN** a next chapter is prefetched, handed to the service, prepared, or has `play()` requested but has not reported that it is actually playing
- **THEN** the saved position remains on the last chapter that actually started playing
- **WHEN** the accepted candidate reports that it is actually playing
- **THEN** the service writes the position exactly once through the canonical repository for ID zero or the copy-row method for a positive ID, with server sync only for the canonical branch

#### Scenario: Server sync fails after local position update
- **WHEN** a canonical next-chapter candidate starts playing and its asynchronous server sync fails
- **THEN** playback continues and the local position remains on that chapter
- **AND** the failed attempt is logged and dropped without retry or new user-facing UI
- **AND** the server may continue to show an older position until a later successful sync

#### Scenario: Forward 30-second skip reaches chapter end
- **WHEN** a forward 30-second skip reaches the current chapter duration while a next-chapter candidate exists
- **THEN** the existing skip-to-end behavior stops playback without consuming or selecting the candidate
- **AND** the saved position does not advance to that candidate

#### Scenario: Recreation opens a newer saved position for the same novel
- **WHEN** the restored chapter URL differs from the saved-position URL, their positive novel IDs match, and the saved-position row has a strictly later `lastReadDate`
- **THEN** the recreated reader opens the saved-position URL once through the ordinary content-load path
- **AND** a reader that remains visible during playback continues to show its already loaded chapter

#### Scenario: No applicable newer saved position exists
- **WHEN** a recreated reader has no saved position, the saved-position URL cannot be resolved to a novel row, the identity or timestamp metadata is unavailable, the novel IDs differ, the URLs are equal, or the saved-position timestamp is equal to or older than the restored chapter timestamp
- **THEN** the fragment keeps the URL, navigation links, and cached text from saved instance state without opening another chapter
- **AND** it retains the notes binding resolved from the captured `Novel.id` when that row exists, even if the restored chapter URL no longer resolves
- **AND** if that ID or row is unavailable, it leaves notes unbound and does not infer another novel

#### Scenario: Reconciliation load fails or is offline
- **WHEN** the recreated reader selects a newer same-novel saved position but its one ordinary content-load attempt fails, returns no content, or cannot complete offline
- **THEN** the fragment restores the saved-instance URL, navigation links, cached text, and the database row bound by the captured `Novel.id` when available
- **AND** it does not retry or perform an additional position write

#### Scenario: Restored chapter URL no longer resolves to its novel row
- **WHEN** the displayed chapter URL in saved instance state is older than the URL stored in the novel row and the saved state contains that row's positive `Novel.id`
- **THEN** the recreated reader binds its novel and notes data from the database by the captured ID without requiring the old chapter URL to resolve
- **AND** that binding remains available when reconciliation is skipped or its one load attempt falls back to the displayed chapter

#### Scenario: Fresh launch honors an explicit chapter URL
- **WHEN** the reader is launched fresh from the library with an explicit `url` argument
- **THEN** it opens the requested URL regardless of the locally saved position

#### Scenario: A different reader identity clears old service work before loading
- **WHEN** the user switches between canonical playback, a copy, or another copy, including with the same chapter URL
- **THEN** the service clears the accepted candidate, pending position candidate, and service-prefetch generation before adopting the new bound identity
- **AND** copy loading waits for acknowledgement while canonical content loads without waiting for binding

#### Scenario: Manual playback changes identity only after playback starts
- **WHEN** a different reader requests manual playback while audio from the previous identity is still playing
- **THEN** the existing audio retains its playing-session identity until the player confirms the new manual request actually started
- **AND** only then may candidates for the new reader identity be accepted

#### Scenario: Reader unbind keeps the service-owned prefetch identity
- **WHEN** the reader unbinds while a matching service-owned prefetch is in flight
- **THEN** the bound-reader and playing-session identities remain installed and the service prefetch may complete without a live reader
- **AND** reader teardown releases only reader-owned handoff and prefetch work

