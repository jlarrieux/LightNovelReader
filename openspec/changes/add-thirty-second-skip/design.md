## Context

The playback service owns one cached audio file for the selected chapter and
exposes that `ExoPlayer` through a `MediaSession`. The reader's playback bar
binds to the service. Today the session removes the next/previous media-item
commands, the manually built notification has only play/pause, and the service
stops playback when `Player.STATE_ENDED` reaches `handleChapterCompletion()`.
That completion path clears the current chapter, removes the foreground
notification, and causes `ReaderFragment` to hide its playback bar.

This change adds fixed-duration movement within the current media item. The
same bounded operation must serve the reader, notification, lock-screen
controls, and Bluetooth rewind/fast-forward media-button events. The chapter
must not change, and the existing next/previous media-item commands remain
disabled.

Emulator verification also needs to isolate every app request that uses the
configured server URL. The default URL is `http://10.0.100.1:8880`; it is used
by TTS health/prerendered-audio lookup and on-demand job requests, by
reading-position sync, and by the reading-list bootstrap sync at app launch.

## Goals and non-goals

**Goals:**

- Provide accessible -30-second and +30-second controls in the reader and
  playback notification, with matching lock-screen controls.
- Route Bluetooth rewind and fast-forward media-button events through the same
  skip operation.
- Keep every target within the current chapter and make the interval/clamp
  calculation directly testable on the JVM.
- Prove that emulator server traffic is directed to a local stub before the
  app's first launch.

**Non-goals:**

- Changing natural chapter completion, chapter selection, playlists, or
  next/previous media-item behavior.
- Changing server, TTS API, reading-position payload, or reading-list sync
  contracts.
- Verifying against a physical device or the live application backend/database.

## Decisions

### Decision 1: One chapter-skip policy and one service entry point

Add a small pure Kotlin `ChapterSkipPolicy` that accepts the current position,
duration, direction, and whether a media item is loaded, and returns either a
target position or no target. The fixed interval is exactly `30_000`
milliseconds. For a known duration, the target is
`clamp(currentPosition + direction * 30_000, 0, duration)`; no loaded item or
an unknown or non-positive duration produces no target. The policy clamps an
out-of-range current position before applying the interval and avoids
arithmetic overflow.

`TtsPlaybackService` owns the runtime guard and calls this policy from one
backward/forward skip entry point. It ignores a skip when the player/service is
stopped, there is no current media item, playback is already ended, or the
duration is unknown. A skip at the start remains at zero. The policy's
duration, interval, direction, invalid-duration, and boundary cases can be
covered by focused JVM unit tests without constructing an Android player or
emulator.

When a forward skip's target is the chapter duration, the service uses the
existing `handleChapterCompletion()` path. The player stops, the current
chapter identity is cleared, the foreground notification is removed, and the
reader playback bar becomes hidden. No next chapter is selected. The user
returns to the ordinary reader view and can start that chapter again from the
reader. A backward request after completion, or any skip request with no media
loaded, is a no-op: it does not reload the chapter or make controls reappear.

This decision describes the user-requested end clamp using the current source
behavior identified for this change. It does not redefine general natural
chapter completion or introduce auto-advance.

### Decision 2: Route every control surface to the same service operation

- The reader playback bar gains labeled, accessible -30s and +30s buttons next
  to the existing play/pause, speed, and sleep controls. They call the bound
  service's backward/forward methods. The existing progress callback continues
  to update the displayed position after a seek.
- The manually built media notification gains backward and forward actions as
  service `PendingIntent` actions. The expanded notification exposes both
  actions; its compact action slots show backward, play/pause, and forward.
  Each action dispatches to the same service methods as the reader buttons.
- The `MediaSession` advertises custom backward/forward command buttons in the
  system back/forward slots for lock-screen media controls. Its callback
  authorizes those commands and dispatches them to the same service methods.
- The media-session callback handles only `KEYCODE_MEDIA_REWIND` and
  `KEYCODE_MEDIA_FAST_FORWARD` media-button events, mapping one key-down press
  to the same backward/forward operation. Other events are delegated to the
  existing Media3 handling.

The session continues to exclude
`COMMAND_SEEK_TO_NEXT_MEDIA_ITEM` and
`COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`. The new commands do not expose next or
previous chapter navigation. This uses Media3's supported custom session
commands for system controls and media-button interception for hardware
rewind/fast-forward events.

### Decision 3: Keep emulator traffic on a host-local stub

Emulator verification uses only the `AVD Medium_Phone_API_35` device, addressed
by its exact `adb -s <serial>` serial. A local HTTP stub runs on the host and
does not forward requests. The emulator reaches it through the emulator host
alias `10.0.2.2` on a dedicated local port. The stub returns controlled
responses for the reading-position sync and any expected TTS lookup/job routes;
unknown routes fail closed.

After installing the debug APK and before launching the app for the first
time, seed the app's `tts_config` SharedPreferences key `tts_server_url` with
`http://10.0.2.2:<stub-port>`. Read the preference back through
`adb -s <serial> shell run-as com.jeannius.lightnovelreader.v2` and compare it
to the exact stub URL. Also confirm the stub is listening on that port and
that the configured app build reads this preference before the default URL.
Do not launch the app if the setting is absent, differs, or the stub is not
ready. This ordering protects the launch-time reading-list bootstrap before
`MainActivityWithBottomNav` can dispatch any sync requests.

All relevant clients share `TtsServerConfig.getBaseUrl()`: TTS health,
prerendered-audio lookup, job submission/status/audio download, the
`ReadingPositionSyncClient`, and `ReadingListBootstrapSync`. Therefore both
audio lookup/job traffic and both reading-position sync paths use the local
stub URL. Use a locally cached audio file for playback so control verification
does not depend on server synthesis. Keep the emulator signed out of Google
Drive backup and use only local test data so verification does not trigger a
separate cloud backup path. Retain the pre-launch preference readback and the
stub request log as verification evidence; the stub must have no upstream
forwarding path.

### Decision 4: Focused verification

Add focused JVM tests for the pure skip policy: 30-second forward/backward
movement, backward clamp at zero, forward clamp at duration, exact-boundary
targets, invalid/unknown duration, and no-media input. Run only the selected
Gradle unit tests requested for this change.

On the named emulator, verify the reader buttons, expanded notification
actions, lock-screen controls, and one rewind or fast-forward media-button
event against the same local audio. Include the emulator serial, exact
pre-launch `tts_server_url` readback, local stub listener/request evidence, and
the observed stop/hide behavior when a forward skip reaches the chapter end.
No verification request may use the default server URL or access the live
backend/database.

## Risks and mitigations

- **The end clamp appears to stop playback instead of leaving a visible
  timeline at the end.** This is the current chapter-completion behavior; the
  design makes it explicit and preserves the reader's existing stopped-state
  UI. The skip never changes chapters.
- **Android system UI may choose how to display custom media commands.** Use
  the Media3 media-button preference slots and verify the lock-screen result on
  the required API 35 emulator; the manual notification actions remain an
  independent entry surface.
- **A missed server-URL override could reach the default backend.** The first
  app launch is gated on exact SharedPreferences readback and a ready local
  stub, and the stub never forwards requests.
