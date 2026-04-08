## Context

The TTS pipeline is fully operational: `TtsJobClient` submits text to the self-hosted S1-mini backend, `AudioCacheManager` stores downloaded `.opus` files with LRU eviction, `TtsOfflineQueue` handles connectivity loss with a persistent JSONL queue, and `ChapterPrefetcher` proactively generates N+1 chapters. The missing piece is in-app playback — currently, users must use Voice Aloud Reader (an external app) to listen to generated audio.

**Current architecture:**
- Audio files live at `context.getCacheDir()/tts_audio/{idempotencyKey}.opus`
- `TtsUiState` enum (IDLE, QUEUED, SUBMITTING, GENERATING, READY, OFFLINE_READY, ERROR) drives generation status UI
- `StateListener.onStateChanged(chapterUrl, TtsUiState)` delivers per-chapter state updates
- `TtsProviderManager` gates S1-mini vs Voice Aloud Reader selection
- `ReaderFragment` uses a vertical LinearLayout with URL input, nav buttons (previous/speak/next), notes section, and a ScrollView for chapter content
- No existing services, MediaSession, or ExoPlayer dependencies in the project

**Constraints:**
- minSdk 24, targetSdk 34 — Media3 supports API 21+, no conflict
- Java 9 source compatibility (not Kotlin) — all new code must be Java
- Existing async pattern uses `CompletableFuture` chains, not coroutines
- `POST_NOTIFICATIONS` already declared in AndroidManifest.xml

## Goals / Non-Goals

**Goals:**
- In-app audio playback of cached TTS `.opus` files via ExoPlayer
- System media integration via MediaSession (notification controls, lock-screen widget, audio focus)
- Playback controls: play/pause, chapter skip, speed (0.5x–2.0x), sleep timer
- Automatic chapter progression when cached audio is available
- LRU cache integration via `touchAccess()` on playback
- Clean coexistence with the existing generation state machine (separate state channels)

**Non-Goals:**
- Streaming/progressive playback (audio must be fully downloaded first)
- Playlist UI or queue reordering
- Mid-chapter resume across app restarts (bookmark persistence)
- Equalizer or audio effects
- Custom Bluetooth button mapping
- Playback-triggered TTS generation (ChapterPrefetcher handles that independently)
- Any changes to `TtsUiState`, `StateListener`, or `TtsOfflineQueue`

## Decisions

### D1: Foreground Service with bound connection (not MediaBrowserService)

`TtsPlaybackService` extends `Service` directly with a `MediaSession` created in `onCreate()`. ReaderFragment binds to it via `bindService()` / `ServiceConnection`.

**Foreground service lifecycle by state:**
- **PLAYING / BUFFERING:** Foreground service active with ongoing notification (play/pause action).
- **PAUSED:** Foreground service remains active with notification (shows play action). This keeps the service alive for resume. The notification is no longer `setOngoing(true)` during PAUSED — the user can swipe-dismiss it. On swipe-dismiss, the service detects the deletion via `NotificationCompat.Builder.setDeleteIntent()` (a PendingIntent targeting `ACTION_NOTIFICATION_DISMISSED`), transitions to STOPPED (fires `onPlaybackStateChanged(STOPPED, null)`, resets all getters), and calls `stopSelf()`. This follows the exact same STOPPED terminal contract as all other stop paths.
- **AWAITING_NEXT:** `stopForeground(STOP_FOREGROUND_REMOVE)` — notification removed. The service remains alive as a bound service (the fragment is still bound). The session is logically active — the fragment is waiting for the generation StateListener to deliver READY, at which point it calls `service.play()` to resume. The service does NOT call `stopSelf()` in AWAITING_NEXT. If the fragment unbinds (e.g., user navigates away), the service has no bound clients and no foreground notification, so Android may destroy it — this is acceptable (the session was abandoned).
- **STOPPED:** `stopForeground(STOP_FOREGROUND_REMOVE)` — notification removed. The service calls `stopSelf()`. If a client is still bound, `stopSelf()` is deferred until unbind (standard Android bound service behavior). The session is over.

**Why not MediaBrowserService?** MediaBrowserService is designed for media library browsing (e.g., music apps with album/artist hierarchies). Our use case is simpler — one consumer (ReaderFragment), one content source (cache directory), linear chapter progression. A bound service with direct method calls is less boilerplate and avoids the subscription/browsing API overhead. MediaSession still provides full system integration (notification, lock screen, audio focus) without MediaBrowserService.

**Alternative considered:** Using ExoPlayer directly in the Fragment without a Service. Rejected — playback must survive fragment destruction (e.g., screen rotation, navigation away). A foreground service ensures audio continues in the background.

### D2: Separate TtsPlaybackState enum (not extending TtsUiState)

New enum in `tts/TtsPlaybackState.java`:
```
STOPPED            — no active playback session (user stopped or initial state)
PLAYING            — audio playing
PAUSED             — user paused
BUFFERING          — ExoPlayer loading file (brief, local files)
AWAITING_NEXT      — current chapter finished, next chapter not yet cached
```

`AWAITING_NEXT` distinguishes "stopped because next chapter isn't cached" from "stopped by user." The fragment uses this to show "generating next chapter" and can auto-start playback when the generation StateListener delivers READY for that chapter. This state is only entered from chapter completion with a non-null `nextChapterUrl` that has no cached audio.

This is a **global session state** (one value for the whole playback session), not per-chapter. `TtsUiState` remains per-chapter generation tracking. The two are independent — a chapter can be GENERATING while a different chapter is PLAYING.

**Listener interface** in the service:
```java
public interface PlaybackStateListener {
    void onPlaybackStateChanged(TtsPlaybackState state, String chapterUrl);
    void onPlaybackProgressChanged(String chapterUrl, long positionMs, long durationMs);
    void onChapterAdvanced(String newChapterUrl);
}
```

- `onPlaybackStateChanged` fires on state transitions (STOPPED↔PLAYING↔PAUSED↔BUFFERING↔AWAITING_NEXT). The `chapterUrl` parameter identifies the relevant chapter: for PLAYING/PAUSED/BUFFERING it's the current playing chapter; for AWAITING_NEXT it's the `nextChapterUrl` that isn't cached yet; for STOPPED it's always null (STOPPED means no active chapter context — the fragment can query its own state if it needs to know what was last played).
- `onPlaybackProgressChanged` fires periodically (~1s interval via Handler) during PLAYING state only. Not fired during PAUSED, STOPPED, BUFFERING, or AWAITING_NEXT.
- `onChapterAdvanced` fires when the service auto-advances to the next chapter, so the fragment can update the reader content to match

**Why not merge into TtsUiState?** The generation and playback lifecycles are orthogonal. Merging would create a combinatorial explosion (GENERATING_AND_PLAYING, READY_AND_PAUSED, etc.) and require changing every existing StateListener consumer. Separate channels compose cleanly.

### D3: Chapter queue managed by the service

The service maintains a simple playback context (not a full playlist):
- `currentChapterUrl` / `currentCacheKey` — what's playing now
- `nextChapterUrl` / `nextCacheKey` — what to play next (nullable)
- A reference to `AudioCacheManager` for cache lookups and `touchAccess()`

**Service public API** (methods exposed via `LocalBinder`):
```java
void play(String chapterUrl, String cacheKey)       // Start playback of a cached chapter. Verifies file exists, then calls touchAccess(cacheKey).
void pause()                                         // Pause playback
void resume()                                        // Resume from paused
void stop()                                          // Stop playback, transition to STOPPED
void setNextChapter(String chapterUrl, String cacheKey) // Update next-chapter hint
void setSpeed(float speed)                           // Set playback speed (0.5–2.0)
void setSleepTimer(long durationMs)                  // Set sleep timer (0 to cancel)
void setSleepTimerEndOfChapter()                     // Sleep after current chapter ends
void addPlaybackStateListener(PlaybackStateListener l)
void removePlaybackStateListener(PlaybackStateListener l)
TtsPlaybackState getPlaybackState()                  // Current state
String getCurrentChapterUrl()                        // What's currently playing (null if STOPPED)
String getAwaitingChapterUrl()                       // Chapter URL being awaited (non-null only in AWAITING_NEXT)
float getProgress()                                  // Current position as 0.0–1.0 (0 if STOPPED)
long getDurationMs()                                 // Total duration of current track (0 if STOPPED)
long getPositionMs()                                 // Current playback position (0 if STOPPED)
```

**Error semantics:**
- `play(chapterUrl, cacheKey)` — first verifies the `.opus` file exists on disk. If the file does not exist, fire `onPlaybackStateChanged(STOPPED, null)` and log a warning — `touchAccess()` is NOT called (no LRU update for missing files). No exception thrown — the caller (fragment) handles STOPPED gracefully. If the file exists, call `AudioCacheManager.touchAccess(cacheKey)` to update LRU, then load and play. If already PLAYING a different chapter, the current chapter stops and the new one starts (implicit stop-then-play).
- `pause()` / `resume()` — no-op if not in PLAYING / PAUSED state respectively.
- `stop()` — always transitions to STOPPED regardless of current state. Idempotent.
- `setSpeed(float)` — clamps to [0.5, 2.0] range silently. Applied immediately if playing, stored for next play() if stopped.
- `setSleepTimer(0)` — cancels any active timer. Negative values treated as 0 (cancel).

**Getter behavior by state:**

| Getter | STOPPED | PLAYING / PAUSED / BUFFERING | AWAITING_NEXT |
|--------|---------|-------------------------------|---------------|
| `getPlaybackState()` | STOPPED | current state | AWAITING_NEXT |
| `getCurrentChapterUrl()` | null | current chapter URL | null (completed chapter is done) |
| `getAwaitingChapterUrl()` | null | null | next chapter URL being awaited |
| `getProgress()` | 0.0 | current position / duration | 0.0 |
| `getDurationMs()` | 0 | track duration | 0 |
| `getPositionMs()` | 0 | current position | 0 |

**Sleep-end-of-chapter terminal path:** When `isSleepTimerEndOfChapter` is true and the chapter ends, the service transitions directly PLAYING → STOPPED (not AWAITING_NEXT, not through PAUSED). This fires `onPlaybackStateChanged(STOPPED, null)`. All getters return their STOPPED defaults (null/0). The service then calls `stopSelf()`.

**Timed sleep terminal path (15m/30m/etc.):** Handler fires → call `player.stop()` (not `player.pause()`) → ExoPlayer transitions to idle → service fires `onPlaybackStateChanged(STOPPED, null)` → `stopSelf()`. Using `player.stop()` rather than `player.pause()` ensures a direct transition to STOPPED without an intermediate PAUSED state that could confuse listeners or the UI.

Both sleep paths produce identical STOPPED state — no separate "slept" state. STOPPED always carries `chapterUrl = null` regardless of how it was reached (user stop, sleep, file-not-found).

**Chapter completion behavior** (checked in this order when ExoPlayer reports STATE_ENDED):
1. If `isSleepTimerEndOfChapter` → transition to STOPPED (sleep takes precedence, see D5)
2. If `nextChapterUrl` is null → transition to STOPPED. This is the "last chapter" / "no next" terminal case — playback session is complete.
3. If `AudioCacheManager.has(nextCacheKey)` → auto-advance: call `touchAccess(nextCacheKey)`, load `{nextCacheKey}.opus`, start playback, fire `onChapterAdvanced(nextChapterUrl)`
4. If next exists but not cached → transition to AWAITING_NEXT, fire `onPlaybackStateChanged(AWAITING_NEXT, nextChapterUrl)` so the UI can show "generating next chapter"

**Skip semantics (Next/Previous buttons during playback):**
- The existing Next/Previous buttons navigate chapters in the reader (loading new text content). During active playback, tapping Next also tells the service to advance: if the next chapter is cached, playback transitions seamlessly. If not cached, playback stops and the generation flow takes over. Previous during playback stops the current chapter and plays the previous if cached.
- The fragment coordinates this: on Next click, it navigates content as before AND calls `service.play(nextUrl, nextKey)` if cached, or `service.stop()` if not.

**Next-chapter pointer invariants:**
- `nextChapterUrl` and `nextCacheKey` are always set/cleared as a pair via `setNextChapter(url, key)`. Passing `(null, null)` clears both.
- The fragment calls `setNextChapter()` after every chapter navigation (Next/Previous button, or when the reader loads a new chapter's content and knows its successor).
- On auto-advance, the service copies `nextChapterUrl`/`nextCacheKey` into `currentChapterUrl`/`currentCacheKey`, then clears `nextChapterUrl`/`nextCacheKey` to `(null, null)`. The fragment receives `onChapterAdvanced(newUrl)` and is responsible for calling `setNextChapter()` again with the new successor.
- On STOPPED or AWAITING_NEXT transition, `nextChapterUrl`/`nextCacheKey` are NOT cleared — in AWAITING_NEXT, they represent the chapter being waited on. On STOPPED, they become stale but harmless (service is terminal, no auto-advance possible).

**Why not have the service watch generation state?** That would couple the service to `TtsOfflineQueue`, creating a bidirectional dependency. The fragment already listens to both state channels and is the natural coordinator.

### D4: ExoPlayer instance lifecycle tied to service

ExoPlayer is created in `Service.onCreate()` and released in `Service.onDestroy()`. The MediaSession wraps the Player instance. This avoids repeated allocation/deallocation and lets the notification controller bind to a stable player reference.

When transitioning between chapters, we call `player.setMediaItem()` + `player.prepare()` + `player.play()` rather than creating a new player.

### D5: Sleep timer via Handler postDelayed

A `Handler` on the main looper posts a delayed `player.stop()` + `stopSelf()` after the user-selected duration (15m, 30m, 45m, 60m, or end of current chapter). Timer is canceled on explicit stop or new timer selection. All sleep paths use `player.stop()` (not `player.pause()`) for a direct PLAYING → STOPPED transition with no intermediate PAUSED state.

**"End of chapter" sleep mode vs auto-advance:** End-of-chapter sleep takes precedence over auto-advance. When the sleep timer is set to "end of chapter," the service registers a one-shot `Player.Listener.onPlaybackStateChanged(STATE_ENDED)` callback that calls `player.stop()` + `stopSelf()` instead of the normal auto-advance logic. The `onPlaybackStateChanged` listener in the service checks `isSleepTimerEndOfChapter` before checking `nextCacheKey` for auto-advance. Precedence: sleep timer end-of-chapter > auto-advance > stop.

**Why not AlarmManager?** Sleep timer is session-scoped — if the service dies, the timer is irrelevant. AlarmManager is for surviving process death, which we don't need.

### D6: Playback speed via ExoPlayer PlaybackParameters

`player.setPlaybackParameters(new PlaybackParameters(speed))` with values: 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0. Speed persists across chapter transitions within a session. Saved to SharedPreferences (`tts_config` / `tts_playback_speed`) so the next session starts at the user's preferred speed.

### D7: Audio focus via MediaSession (automatic)

Media3's `MediaSession` handles audio focus automatically when configured with `AudioAttributes.Builder().setContentType(CONTENT_TYPE_SPEECH).setUsage(USAGE_MEDIA).build()`. On transient focus loss (e.g., notification sound): duck or pause. On permanent focus loss (e.g., phone call): pause. On focus regain: resume if was playing before. No manual `AudioManager` calls needed.

### D8: Notification built manually with NotificationCompat + MediaStyle

Since we extend `Service` directly (not `MediaSessionService`), we cannot use `DefaultMediaNotificationProvider` (which is tied to Media3's `MediaSessionService` infrastructure). Instead, we build the foreground notification manually:

```java
NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
    .setSmallIcon(R.drawable.ic_headphones)
    .setContentTitle(novelTitle)
    .setContentText("Chapter " + chapterNumber)
    .setStyle(new MediaStyleNotificationHelper.MediaStyle(mediaSession))
    .setOngoing(true);
startForeground(NOTIFICATION_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
```

We create the notification channel (`tts_playback`) in `onCreate()`. Play/pause is added as an explicit `NotificationCompat.Action` — not relying on implicit MediaStyle rendering:

```java
Intent toggleIntent = new Intent(this, TtsPlaybackService.class).setAction(ACTION_TOGGLE_PLAYBACK);
PendingIntent playPauseIntent = PendingIntent.getService(
    this, 0, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
int icon = isPlaying ? R.drawable.ic_pause : R.drawable.ic_play;
String label = isPlaying ? "Pause" : "Play";
builder.addAction(new NotificationCompat.Action(icon, label, playPauseIntent));
builder.setStyle(new MediaStyleNotificationHelper.MediaStyle(mediaSession)
    .setShowActionsInCompactView(0));  // index 0 = play/pause action
```

The service handles `ACTION_TOGGLE_PLAYBACK` in `onStartCommand()` by calling `player.play()` or `player.pause()` based on current state. This uses a direct service PendingIntent rather than `MediaButtonReceiver` (which requires `MediaBrowserService` or a `BroadcastReceiver` registration). This guarantees exactly one action button (play/pause) in both expanded and compact notification views. No skip actions are added to the builder.

The notification shows: play/pause only. Skip next/previous are **not** included in the notification — the service has a simple current/next model (not a full playlist), and notification skip buttons would bypass the fragment's content navigation, causing the reader text and audio to desync. Skip is controlled exclusively via the in-app Previous/Next buttons, where the fragment can coordinate both content and playback. Playback speed and sleep timer are also in-app only.

**MediaSession command handling:** The MediaSession's `Player` handles play/pause/seek from system UI (notification, lock screen, Bluetooth). We restrict available commands via the `MediaSession.Callback.onConnect()` override, returning a `MediaSession.ConnectionResult` with `availablePlayerCommands` that exclude `Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM` and `Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`. This is the stable Media3 API for controlling which commands are advertised to connected controllers (notification, lock screen, Bluetooth AVRCP). Controllers that don't see these commands will not render skip buttons.

**Notification update contract:**
- `updateNotification()` is called on: state change (play/pause), chapter advance (new title/text), and before `stopSelf()`.
- On PLAYING: notification shows pause action, content title = novel title, content text = current chapter.
- On PAUSED: notification shows play action, same title/text.
- On chapter advance: notification title/text updated to reflect the new chapter.
- On STOPPED/stopSelf(): `stopForeground(STOP_FOREGROUND_REMOVE)` removes the notification before the service dies.
- Notification is never shown during AWAITING_NEXT — the service transitions to `stopForeground(STOP_FOREGROUND_REMOVE)` and waits for the fragment to call `play()` again when the next chapter is ready.

On Android 13+ with `POST_NOTIFICATIONS` denied: `startForeground()` still requires a valid notification object — we always build and pass one. The OS suppresses its display but the service runs normally. This is documented Android behavior (the notification exists but is not shown to the user).

**Notification permission prompt:** Triggered in **ReaderFragment** (not the service) immediately before the first `service.play()` call. The fragment checks `NotificationManagerCompat.areNotificationsEnabled()`. If denied, it shows a rationale dialog explaining that notification permission enables lock-screen/notification playback controls. The "one-time" gate is persisted via `SharedPreferences("tts_config", "tts_notification_prompt_shown")` — once set to `true`, the rationale dialog is never shown again regardless of permission state. If the user dismisses or denies, playback proceeds normally (in-app controls only).

### D9: UI additions to ReaderFragment

**Playback control bar** — a new horizontal `LinearLayout` inserted between the navigation buttons and the notes section:
- Play/Pause `ImageButton` (toggles icon)
- Speed `Button` showing current speed (e.g., "1.0x"), cycles through speeds on tap
- Sleep timer `ImageButton` with dropdown for duration selection
- `ProgressBar` (horizontal, determinate) showing chapter playback progress
- `TextView` showing current position / total duration

The control bar is `GONE` by default and becomes `VISIBLE` when the service is bound and has an active session. Chapter skip uses the existing Previous/Next buttons — no duplication.

**Cache status indicator** — a small icon on the Speak button or next to it indicating whether the current chapter has cached audio (filled speaker icon) or not (outline speaker icon).

**Cache key derivation:** `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)` is currently package-private. This change requires it to be promoted to a `public static` method — the fragment needs it to check `AudioCacheManager.has(key)` before deciding play-vs-generate, and the service needs it for `setNextChapter()`. The method is a pure function (SHA-256 of normalized inputs) with no side effects, so exposing it is safe. This is the single canonical key source — no alternative derivation paths.

**Speak button behavior change:**
1. `TtsProviderManager.getSelectedProvider()` → Voice Aloud Reader? → existing launch, done
2. S1-mini selected → compute key via `TtsJobClient.buildIdempotencyKey(chapterUrl, text, voice)` → `AudioCacheManager.has(key)`?
   - Cached → bind to service, start playback, show control bar
   - Not cached → existing `submitAndPoll()` flow. When `StateListener` delivers READY, auto-start playback

### D10: Service binding lifecycle in ReaderFragment

- `onViewCreated()`: `bindService(intent, connection, BIND_AUTO_CREATE)` — creates service if needed
- Service connection callback: get `TtsPlaybackService.LocalBinder`, register `PlaybackStateListener`
- `onDestroyView()`: unregister listener, `unbindService()`. If PLAYING/PAUSED, the foreground notification keeps the service alive. If AWAITING_NEXT, the service has no foreground status and no bound clients — Android may destroy it (session abandoned). If STOPPED, the service has already called `stopSelf()`.
- Teardown order: `prefetcher.shutdown()` → `unregister PlaybackStateListener` → `unbindService()` → `removeStateListener()` → `cancelAll()` → `shutdownOfflineQueue()`

## Risks / Trade-offs

**[Risk] Foreground service notification on Android 14+ restrictions** → Android 14 added stricter rules for foreground service types. We declare `mediaPlayback` type explicitly and set audio attributes before starting foreground. Media3's built-in handling should satisfy the requirements, but needs real-device testing on API 34.

**[Risk] Brief BUFFERING state on local file playback** → ExoPlayer may report BUFFERING briefly when loading local `.opus` files. Mitigation: the UI treats BUFFERING as a transient state (shows a small spinner) but doesn't interrupt the visual flow. Local file buffering should be <100ms.

**[Risk] Chapter transition gap** → When auto-advancing, there's a brief gap between chapters (player stop → setMediaItem → prepare → play). Mitigation: acceptable for speech content. Gapless playback (ConcatenatingMediaSource) adds complexity and is unnecessary for chapter-length audio.

**[Risk] Memory pressure from ExoPlayer + existing TTS pipeline** → ExoPlayer has its own buffer pool. With the existing `AudioCacheManager`, `TtsOfflineQueue`, and OkHttp connection pool already in memory, adding ExoPlayer increases baseline memory. Mitigation: ExoPlayer's default buffer for local files is small. The `AudioCacheManager` already responds to `onTrimMemory()`. Monitor in profiler during testing.

**[Trade-off] No gapless playback** → Accepted. Speech content has natural pauses between chapters. The implementation simplicity of sequential `setMediaItem()` calls outweighs the marginal UX improvement of gapless transitions.

**[Trade-off] Speed/sleep timer not in notification** → Keeps the notification clean with just play/pause (skip is also excluded per D8). Power users control speed and sleep from in-app UI. If user demand emerges, notification custom actions can be added later.

## Open Questions

None — all key decisions are resolved. Implementation can proceed.
