# Proposal: 30-second skips from media next/previous

## Problem

Headphone and car next/previous controls currently do not skip within the
chapter. The playback service already supports bounded 30-second skips for its
reader, notification, rewind, and fast-forward controls, but its media-session
key handler does not route `KEYCODE_MEDIA_NEXT` or
`KEYCODE_MEDIA_PREVIOUS` to those actions. The session also removes the
Media3 next/previous player commands so system controls cannot navigate to a
different chapter.

## Proposed change

Handle next and previous media-button key events through the existing
forward/backward 30-second skip methods, once per key press. Preserve the
current chapter-boundary behavior and keep the Media3 next/previous player
commands disabled, so the key events never select another chapter. Do not add
behavior for `KEYCODE_MEDIA_SKIP_FORWARD` or
`KEYCODE_MEDIA_SKIP_BACKWARD` (272/273).

The Design phase must establish, against the pinned Media3 1.3.1 source or
documentation, how headphone, Bluetooth AVRCP, and car controls reach this
service. In particular, it must distinguish media-button key events delivered
to `MediaSession.Callback.onMediaButtonEvent` from controller transport
commands such as `COMMAND_SEEK_TO_NEXT`, which the service removes in
`onConnect()`. If a car-control path requires restoring a removed player
command, record the incompatibility and raise it to the Overlord at the Design
gate; do not re-enable that command as an implementation workaround.

## Scope

- Modify only the `MediaSession fixed-skip controls and media-button events`
  requirement in `openspec/specs/exoplayer-playback/spec.md`, preserving its
  complete current text and updating it for next/previous media-button keys.
- Add JVM unit coverage through the real service handler path for the new key
  mappings and existing bounded-skip behavior.
- Update the server2 test execution minimum to the declared `@Test` count and
  keep the count in the README current.
- Make no device, emulator, APK, deployment, or installation changes.

## Verification

Verification is limited to JVM unit tests. The implementer will not run Gradle,
tests, an emulator, or adb on this laptop. The Overlord will run the full
`:app:testDebugUnitTest` suite on server2 from the commit. No behavior change
will enable chapter navigation through MediaSession skip commands.
