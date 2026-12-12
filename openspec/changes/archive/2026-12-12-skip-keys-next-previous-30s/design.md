# Design: 30-second skips from media next/previous

## Context

`TtsPlaybackService` owns the `MediaSession` and already intercepts rewind and
fast-forward media-button events in `onMediaButtonEvent`. Those events call the
same bounded `skipBackwardThirtySeconds()` and
`skipForwardThirtySeconds()` methods used by the notification and reader. The
callback currently recognizes only `KEYCODE_MEDIA_REWIND` and
`KEYCODE_MEDIA_FAST_FORWARD`.

The service's `onConnect()` removes `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM`,
`COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`, `COMMAND_SEEK_TO_NEXT`, and
`COMMAND_SEEK_TO_PREVIOUS`, along with the player seek-back/forward commands.
These removals prevent controller transport commands from navigating to a
different chapter and must remain in place.

## Media3 source review

`app/build.gradle` pins `media3-session` and the related Media3 artifacts to
1.3.1. The corresponding `media3-session-1.3.1.aar` is present in the Gradle
module cache. The reviewed source is the AndroidX Media repository's
[`MediaSession.java` at tag 1.3.1](https://github.com/androidx/media/blob/1.3.1/libraries/session/src/main/java/androidx/media3/session/MediaSession.java),
SHA-256 `4514d44553973cc783e819f1269cf29d6460ec2a3b8824eaf17803dda346c07a`.

The source describes media-key event handling as “Receiving and dispatching
media key events,” and says its media session publishes “media playback
information and player commands” to SystemUI and “Android Auto/Wear OS.” Its
key-event table pairs `KeyEvent#KEYCODE_MEDIA_NEXT` with
`Player#seekToNext()` and `KeyEvent#KEYCODE_MEDIA_PREVIOUS` with
`Player#seekToPrevious()` ([source lines 75–84 and 132–195](https://github.com/androidx/media/blob/1.3.1/libraries/session/src/main/java/androidx/media3/session/MediaSession.java#L75-L195)).

For the callback path, Media3 says an event intent can “come directly from the
system that routed a media key event” (including one sent by Bluetooth), and
that “Return true to stop propagating the event any further.” Returning false
lets Media3 call the session player for the event ([source lines 1426–1449](https://github.com/androidx/media/blob/1.3.1/libraries/session/src/main/java/androidx/media3/session/MediaSession.java#L1426-L1449)).
Its connection-result API also says the available player commands are
intersected with the commands supported by the player ([source lines 1549–1563](https://github.com/androidx/media/blob/1.3.1/libraries/session/src/main/java/androidx/media3/session/MediaSession.java#L1549-L1563)).

The exact quoted source spans were checked as literal substrings of that
tagged file; all checks passed:

- `Receiving and dispatching media key events`
- `Publish media playback information and player commands to SystemUI (media notification) and`
- `Android Auto/Wear OS.`
- `When the session receives media key events they are mapped to a method call on the underlying`
- `KeyEvent#KEYCODE_MEDIA_NEXT`; `Player#seekToNext()`
- `KeyEvent#KEYCODE_MEDIA_PREVIOUS`; `Player#seekToPrevious()`
- `come directly from the system that routed a media key event`
- `Return true to stop propagating the event any further.`
- `This set of available player commands is intersected with the actual player commands`

## Decisions

### Route media-button NEXT/PREVIOUS through the existing bounded skip path

Extend the production media-button event handler to recognize four keys:

| Key event | Action on the initial key-down |
| --- | --- |
| `KEYCODE_MEDIA_REWIND` | Existing 30-second backward skip |
| `KEYCODE_MEDIA_PREVIOUS` | 30-second backward skip |
| `KEYCODE_MEDIA_FAST_FORWARD` | Existing 30-second forward skip |
| `KEYCODE_MEDIA_NEXT` | 30-second forward skip |

The callback will consume each recognized key event by returning `true`, so
Media3 does not forward NEXT/PREVIOUS to the player as chapter-seeking calls.
It will invoke a skip only for `ACTION_DOWN` with `repeatCount == 0`; matching
key-up and repeat events are consumed without another skip. Unknown keys
continue returning `false` for existing Media3 handling. `KEYCODE_MEDIA_SKIP_FORWARD`
and `KEYCODE_MEDIA_SKIP_BACKWARD` (272/273) remain unchanged and are not added
to the recognized-key set.

The event-to-action decision should live in one package-private production
handler seam called directly by `onMediaButtonEvent`. JVM tests will exercise
that same seam with key code, action, and repeat-count inputs and recording
skip callbacks. They must verify the real dispatch decision rather than copy
the key mapping into test-only logic. The service's existing skip methods
remain responsible for current-chapter bounds and end-of-chapter behavior;
this change adds no chapter selection or auto-play path.

### Keep MediaSession player skip commands disabled

Do not change the command removals in `onConnect()`. A media-button event
arriving as a `KeyEvent` can be remapped in `onMediaButtonEvent` and consumed
without granting the controller `COMMAND_SEEK_TO_NEXT` or
`COMMAND_SEEK_TO_PREVIOUS`. This preserves the existing chapter-navigation
boundary and does not expose next/previous chapter transport controls.

There is a distinct car-surface path to resolve. Android Auto/AAOS standard
on-screen next/previous controls use the session's standard skip actions; the
Android for Cars guidance describes those actions as enabled playback actions
whose button presses invoke the corresponding skip callbacks
([Android for Cars playback controls](https://developer.android.com/training/cars/media/enable-playback)).
Media3 publishes player commands to Android Auto, and this service removes the
corresponding next/previous commands. Therefore, this design can map physical
car controls only when they reach the service as media-button NEXT/PREVIOUS
key events; it does not make standard car UI transport commands work. This is
an inference across the Android for Cars compatibility guidance and the pinned
Media3 source, and car integrations may differ in how physical buttons are
routed.

**Overlord ruling (2026-12-11):**

> “car controls” in this change means physical controls that reach the service
> as `KEYCODE_MEDIA_NEXT` / `KEYCODE_MEDIA_PREVIOUS` key events (headphones,
> Bluetooth, steering-wheel keys). Android Auto/AAOS on-screen next/previous
> transport controls stay unavailable. Do NOT re-enable any removed player
> command. Reasons: the Strategist's ruling covers “headphone and car
> next/previous buttons”; re-enabling `COMMAND_SEEK_TO_NEXT/PREVIOUS` changes
> what system screens show and is a product decision that is not ours to make
> here. I will raise the on-screen car path to the Strategist as a separate
> item.

Accordingly, physical car controls are in scope only when they arrive as the
specified key events. Android Auto/AAOS on-screen next/previous controls are
out of scope and remain unavailable and unchanged by this change. The removed
player commands stay disabled.

## Spec and verification

At the Spec phase, change only the existing “MediaSession fixed-skip controls
and media-button events” requirement in `openspec/specs/exoplayer-playback/spec.md`.
Preserve its complete current text, add the NEXT/PREVIOUS media-button
semantics, and leave the stale “Service uses pre-computed cache key” scenario
untouched.

Verification is limited to JVM unit tests. No Gradle, emulator, device, or adb
work runs on this laptop. The Overlord runs the full unit suite on server2 from
the implementation commit. After adding tests, update `MIN_EXECUTED_TESTS` to
the resulting declared `@Test` inventory and keep the README count aligned.
