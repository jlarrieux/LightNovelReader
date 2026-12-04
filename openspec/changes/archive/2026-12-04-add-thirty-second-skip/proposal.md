# Why

The in-app audio player has no direct way to move a short distance through a chapter. Users need a consistent 30-second rewind and fast-forward control while listening in the app, from the playback notification or lock screen, and through Bluetooth media controls.

The existing service disables next/previous media-item commands because playback must remain within the current chapter. Fixed-duration seeking can provide the requested controls while keeping that chapter boundary intact.

# What Changes

- Add backward and forward 30-second controls to the in-app playback bar, the playback notification, and the lock-screen media controls.
- Map Bluetooth/media-button rewind and fast-forward events to the same 30-second actions.
- Clamp every skip to the beginning or end of the current chapter. A skip must never select or advance to another chapter, including when forward seeking reaches the chapter end.
- Keep next/previous chapter media-item commands disabled. Natural end-of-chapter playback behavior remains unchanged.

## Out of Scope

- Playlist behavior, changes to natural end-of-chapter automatic advance, and next/previous chapter skipping.
- Compose redesign, server or TTS API changes, on-demand submission behavior (T006), and `NovelUrlExtractor` work (T005).
- Installing or releasing the app on a physical device.

# Capabilities

### New Capabilities

_(none)_

### Modified Capabilities

- `exoplayer-playback`: expose fixed 30-second rewind and fast-forward through playback-session and notification surfaces while preserving current-chapter boundaries and disabled next/previous media-item commands.
- `playback-ui`: add matching rewind and fast-forward controls to the ReaderFragment playback bar.

# Impact

- **Code**: `TtsPlaybackService` will own the bounded seek actions and route media-session, notification, and Bluetooth/media-button requests to them. `ReaderFragment` and its playback-bar layout will expose the in-app controls.
- **Behavior**: all surfaces use the same 30-second interval and chapter-boundary rules. User-initiated skips will not trigger a chapter change.
- **Verification**: run focused Gradle unit tests and verify the app, notification, and a Bluetooth/media-button event on the `AVD Medium_Phone_API_35` emulator. Playback verification will use a local audio file or local stub so it cannot reach the configured live application backend or database.
- **Deployment**: Android app change only; no server deployment or physical-device installation.
