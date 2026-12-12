# Keep playback alive after leaving the reader — Design

## Context

`ReaderFragment` binds `TtsPlaybackService` with `BIND_AUTO_CREATE` and unbinds
when its view is destroyed. The service calls `startForeground()` during
playback, but foreground promotion does not by itself establish the started
service lifetime that survives the final client unbind. The service is the
only owner of ExoPlayer and the MediaSession, so its destruction stops audio
and releases both.

The reader may not call `TtsPlaybackService.play()` until cached-audio
revalidation or a download finishes, and it may queue the call until a delayed
service connection arrives. Starting the service only at that later point can
attempt a foreground-service start after the app has gone to the background.
This Design moves service startup to the user's selection of the in-app
playback provider, before those asynchronous steps.

## Decisions

### Keep the current service and binding

Keep `TtsPlaybackService` as the directly bound `Service`, with its existing
ExoPlayer, MediaSession, notification, and reader binding. Do not migrate to
`MediaSessionService`, add a service type, or add task-removal handling.

### Start and promote when the user selects in-app playback

When the user selects the in-app playback provider, start
`TtsPlaybackService` immediately, before cache revalidation, audio download, or
waiting for a delayed service connection. Use an explicit preparation action;
it establishes service lifetime and does not itself submit a chapter or start a
second player request. In `onStartCommand()`, the service immediately promotes
itself with the declared `mediaPlayback` type and a cancellable “Preparing
audio” notification. This satisfies the foreground promotion deadline without
waiting for network or cache work.

This is the selected tradeoff: the notification can appear while cache
revalidation or a download is still running. It is shown only after the user
chooses in-app playback; opening the provider picker or choosing the external
voice app does not start this service. If playback is already active, reuse its
started foreground session instead of replacing its playback notification
with a second preparation notification.

The verified-cache `play()` call consumes the pending preparation state and
continues the same started session. It updates the notification to the chapter
and playback controls, prepares ExoPlayer, and starts playback without a second
service start. The started foreground state therefore already exists if the
reader becomes stopped while revalidation, download, or service binding is in
progress.

### Handle a refused start without crashing or silently dropping Play

The service start is issued synchronously from the user's provider-selection
interaction while the reader activity is visible. Android 12 and later
restrict foreground-service starts made while an app is in the background.
The chosen call site uses the user-action allowance and does not defer the
start until an asynchronous completion. Still, guard both the client-side
service-start call and service-side foreground promotion against
`ForegroundServiceStartNotAllowedException`; guard missing type/permission
prerequisites against `SecurityException` as well.

On either refusal, log the exception class and that the current pending Play
was dropped, clear any pending/foreground state the service acquired, and do
not fall back to playing through a merely bound service. If the reader is
still attached, show a brief message asking the user to return to the reader
and press Play again. This avoids an app crash and makes the lost request
visible. The current merged debug manifest has `FOREGROUND_SERVICE` and
`FOREGROUND_SERVICE_MEDIA_PLAYBACK`, and the service declares
`android:foregroundServiceType="mediaPlayback"`; retain the existing type and
permissions.

### Preserve pending Play and bound the pending lifetime

Do not add `onStop()` invalidation, visibility checks, or a requirement that
the reader be visible when cache/download callbacks deliver Play. A pending
request may finish after the app moves to the background; its service was
already started and promoted from the user interaction. Keep the existing
`onDestroyView()` cleanup behavior: view destruction still cancels the
reader-owned cache/download work and queued reader call. That cleanup also
cancels only the matching service preparation request, removing its pending
notification and started lifetime; it must not stop a Play that has already
committed to active playback. A request identity prevents stale completion or
cancellation from clearing a newer preparation or an active session.

On cache/download failure, explicit cancellation, notification dismissal
during preparation, or a rejected/missing cache entry, discard the pending
request and remove its foreground notification and started state. Once a
verified chapter is accepted, natural chapter completion without an accepted
cached next chapter, explicit Stop, notification dismissal, player error, and
sleep-timer completion continue through the existing terminal stop path:
remove the notification and call `stopSelf()`. An accepted cached next-chapter
candidate remains within the same started session. A failed next-chapter
handoff ends that session.

### Task removal and reader rebind

Today the service does not override `onTaskRemoved()` and the manifest does
not set `android:stopWithTask`. A bound-only service is destroyed when task
removal causes its last client to unbind. Under this change, task removal
causes the ordinary reader unbind, while an already-started playback session
continues until its normal terminal path or system termination. No
task-specific policy is added; this is the same started-service lifetime used
for leaving the reader by any other route.

On rebind, the reader continues to use its existing service connection,
listener registration, and state readback. The existing periodic progress
callback refreshes position. The snapshot does not synchronously refresh the
time label, so a brief `0:00 / --:--` display can remain a separate UI defect
and is outside this change.

## OpenSpec delta direction

The lifecycle requirement should add a scenario where selecting in-app Play
starts and foregrounds the service before asynchronous cache/download work,
and another where the started playing service survives the reader's final
unbind and can auto-advance to its accepted cached chapter. Keep the scenario
that a service which is neither started nor bound is destroyed. Do not add a
scenario that invalidates pending Play on `onStop()`; retain the existing
`onDestroyView()` cleanup boundary.

## Corrections to approved artifacts

Sealed artifact: Proposal/proposal.md

Incorrect statement: Start the service “as playback begins from the visible
reader playback path.”

Corrected statement: Start and promote the service synchronously when the user
selects the in-app playback provider, before cache revalidation, download, or a
delayed service connection. This user-action boundary avoids deferring a
foreground-service start until asynchronous work may finish after the app
backgrounds. A cancellable “Preparing audio” notification can appear while
that work runs; opening the provider picker or choosing the external voice app
does not start the service. This timing correction preserves the Proposal's
goal of keeping active playback alive after the reader unbinds.

## Verification design

Add JVM tests around the real production lifecycle decision seam used by the
service and reader adapter. Cover one start/promotion for a new pending Play,
consumption by successful `play()`, cancellation/failure cleanup, stale
request isolation, refusal handling, terminal paths, continued playback after
the reader unbinds, and the unchanged unstarted-and-unbound destruction case.
The full unit suite runs on server2; this implementer must not run Gradle,
tests, emulator, or adb on the laptop. Nothing has been compiled in this
Design phase.

JVM tests can check app-side decisions and ordering. They cannot prove Android
actually retains the started foreground service after the last unbind. That
device-level lifetime remains unverified and must not be described in the
README or handoff as shipped-and-tested.

## Android source evidence

The quoted substrings below were checked verbatim against the linked official
Android documentation. The checks fetched the page text, normalized only
whitespace, and matched each complete quoted phrase as a substring.

- Android 12+ background restriction: [Restrictions on starting a foreground
  service from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) — “Apps that target Android 12 (API level 31) or higher can't start foreground services while the app is running in the background, except for a few special cases.” The same page lists the user interaction route: “The user performs an action on a UI element related to your app.”
- Start/promotion ordering: [Launch a foreground
  service](https://developer.android.com/develop/background-work/services/fgs/launch) — “First, you must start the service by calling context.startForegroundService(). Then, have the service call ServiceCompat.startForeground() to promote itself into a foreground service.” It also states: “Once a service is running, you need to call ServiceCompat.startForeground() to request that the service run in the foreground.” The example checks for `ForegroundServiceStartNotAllowedException` when promotion is refused.
- Started versus bound lifetime: [Bound services
  overview](https://developer.android.com/develop/background-work/services/bound-services) — “When a service is unbound from all clients, the Android system destroys it (unless it was started using startService()).” A started service “runs until the service stops itself with stopSelf() or another component calls stopService(), regardless of whether it is bound to any clients.”
- Android 14 service type permission: [Foreground service types are
  required](https://developer.android.com/about/versions/14/changes/fgs-types-required) — “If apps that target Android 14 use a foreground service, they must declare a specific permission, based on the foreground service type, that Android 14 introduces.” Its media-playback example names `FOREGROUND_SERVICE_MEDIA_PLAYBACK`. Android 9's [foreground service permission
  requirement](https://developer.android.com/about/versions/pie/android-9.0-changes-28) also states: “Apps that target Android 9 or higher and use foreground services must request the FOREGROUND_SERVICE permission.”
