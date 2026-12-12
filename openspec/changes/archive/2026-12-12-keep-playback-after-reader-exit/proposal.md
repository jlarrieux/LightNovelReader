# Keep playback alive after leaving the reader

## Why

Audio currently stops when `ReaderFragment` leaves the screen because the
fragment is the only service client: it binds `TtsPlaybackService` with
`BIND_AUTO_CREATE` and unbinds when its view is destroyed. The service calls
`startForeground()` during playback, but it is never started with
`startService()` or `startForegroundService()`.

Android's bound-service guide says, “When a service is unbound from all clients,
the Android system destroys it” unless it was started. The Android `Service` reference separately
says `startForeground()` “does not put the service in the started state itself,
even though the name sounds like it.” Thus the foreground notification and MediaSession do not
replace the started-service lifecycle needed to survive the reader's last
unbind. The app pins Media3 1.3.1; its `MediaSession` source describes a session
that exposes player functionality to other processes, while service lifetime
remains governed by Android's `Service` lifecycle.

## Proposed change

Start `TtsPlaybackService` as playback begins from the visible reader playback
path, while keeping the existing binding for reader controls. Ensure foreground
promotion happens promptly as part of playback startup; the Android services
guide requires `startForeground()` within five seconds after a call to
`startForegroundService()`. Design will select the exact call and promotion
ordering, accounting for the fact that playback can buffer before ExoPlayer
reports that it is playing.

Update only the `exoplayer-playback` lifecycle requirement: add a scenario that
an actively playing, started service survives the reader's last unbind and
continues playback, including its accepted cached next-chapter candidate.
Preserve the existing scenario in which a service that is neither started nor
bound is destroyed. Keep existing terminal stop paths responsible for ending
the started service: explicit stop, ended playback without a next cached
chapter, notification dismissal, playback error, and sleep-timer completion.

## Boundaries and evidence to settle in Design

- Keep `TtsPlaybackService` as the current directly bound `Service` for this
  small lifecycle correction; do not migrate its MediaSession/player interface
  to `MediaSessionService` in this change.
- Android 12 and later restrict foreground-service starts while the app is in
  the background. Start from the reader's visible, user-initiated playback
  action; retain the existing `mediaPlayback` service type and verify the
  manifest's required permissions. The repository targets SDK 34 and declares
  `FOREGROUND_SERVICE_MEDIA_PLAYBACK`.
- `onTaskRemoved()` is not overridden and `stopWithTask` is not set. Today,
  removing the reader task can destroy the bound-only service when the fragment
  unbinds. With the service started for playback, the intended behavior is for
  playback to continue after a recents swipe, as it does after Home or a tab
  switch; this change adds no special task-removal policy.
- On a reader rebind, `onServiceConnected()` registers the listener and reads
  current playback state from the service. Position is then refreshed by the
  service's existing periodic progress callback. The `PLAYING` snapshot does
  not synchronously refresh the time label, so a brief `0:00 / --:--` display
  can be a separate presentation issue; report it without expanding this
  change.
- JVM unit tests can exercise the production start/lifecycle decision seam but
  cannot prove Android's real service lifetime across unbind. Device-level
  lifetime verification remains unverified and is not part of this change's
  test execution.

## Source references

The following quoted phrases are checked against their cited source text;
whitespace-only line wrapping is normalized for the Media3 source-JAR check.

- Android bound-service lifecycle: [Bound services overview](https://developer.android.com/develop/background-work/services/bound-services) — “When a service is unbound from all clients, the Android system destroys it”.
- Android foreground versus started state: [Service API reference](https://developer.android.com/reference/android/app/Service#startForeground(int,android.app.Notification)) — `startForeground()` “does not put the service in the started state itself, even though the name sounds like it.”
- Foreground-service promotion deadline: [Services overview](https://developer.android.com/develop/background-work/services) — “Once the service has been created, the service must call its `startForeground()` method within five seconds.”
- Background-start restriction: [Restrictions on starting a foreground service from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) — “can't start foreground services while the app is running in the background”.
- Pinned Media3 source: [`media3-session` 1.3.1 `MediaSession.java`](https://dl.google.com/dl/android/maven2/androidx/media3/media3-session/1.3.1/media3-session-1.3.1-sources.jar) — “A session that allows a media app to expose its player functionality”.
- Android 14 type permission: [Foreground service types are required](https://developer.android.com/about/versions/14/changes/fgs-types-required) — the manifest must declare the service type and corresponding permission; the repository already declares `FOREGROUND_SERVICE_MEDIA_PLAYBACK` and `android:foregroundServiceType="mediaPlayback"`.
