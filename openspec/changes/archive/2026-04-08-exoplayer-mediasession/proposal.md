## Why

The TTS pipeline (job client, audio cache, offline queue, chapter prefetching) is fully implemented, but playback still depends on Voice Aloud Reader — an external app the user must install, configure, and context-switch into. There is no in-app playback, no background audio, no lock-screen controls, and no system media integration. Adding ExoPlayer with MediaSession turns cached `.opus` files into a first-class listening experience inside the reader, eliminating the external dependency for users who prefer the self-hosted backend.

## What Changes

- **Add AndroidX Media3 ExoPlayer dependency** for audio playback of cached `.opus` files.
- **Add MediaSession integration** for notification controls, lock-screen widget, and audio focus management.
- **Build a TtsPlaybackService** (foreground service) that manages ExoPlayer lifecycle, media notification, and chapter queue progression.
- **Build playback UI in ReaderFragment** — play/pause toggle, chapter skip forward/back, playback speed control (0.5x–2.0x), sleep timer, and a visual indicator showing which chapters have cached audio.
- **Wire AudioCacheManager.touchAccess()** into the playback path so played chapters update their LRU access time and resist eviction.
- **Add a separate playback state channel** — playback states (PLAYING, PAUSED, BUFFERING, STOPPED) are a new enum (`TtsPlaybackState`), not an extension of the existing `TtsUiState` generation enum. The two state channels are independent: `TtsUiState` tracks generation progress per-chapter, `TtsPlaybackState` tracks the global playback session. The UI composes both — e.g., a chapter can be GENERATING while playback is PLAYING a different chapter. No changes to `TtsUiState` or the existing `StateListener` contract. The playback service exposes its own listener/callback for `TtsPlaybackState` changes.
- **Handle chapter transitions** — when the current chapter finishes playing: if the next chapter is cached, auto-advance and play immediately. If not cached, stop playback and show a "generating next chapter" state (prefetch is already running via ChapterPrefetcher). The user can resume once the next chapter becomes available. No automatic retry loop — the existing StateListener already surfaces READY when generation completes.
- **Modify Speak button behavior** — TtsProviderManager is checked first (provider gate is the highest-precedence decision). If Voice Aloud Reader is selected, the existing external-app launch runs unchanged — no ExoPlayer involvement regardless of cache state. If S1-mini is selected: check AudioCacheManager.has() for the current chapter. If cached, play immediately via ExoPlayer. If not cached, the existing generation flow (submitAndPoll → offline queue fallback) runs unchanged, and playback begins automatically once the audio is ready.
- **Voice Aloud Reader remains the fallback** — TtsProviderManager routing is unchanged and is always evaluated before any cache check. ExoPlayer playback only activates when S1-mini is the active provider. Cached S1-mini audio is invisible to the Voice Aloud Reader path.

## Capabilities

### New Capabilities
- `exoplayer-playback`: ExoPlayer-based audio playback service, media notification, audio focus, chapter queue management, and playback speed/sleep timer controls.
- `playback-ui`: Reader fragment playback controls — play/pause, skip, speed, sleep timer, cache status indicators, and state-driven UI updates.

### Modified Capabilities
- `reader-ux`: ReaderFragment gains playback lifecycle management — service binding in onViewCreated/onDestroyView, a new `TtsPlaybackState` listener from the playback service (separate from the existing generation `StateListener`), and Speak button conditionally plays cached audio or falls through to the existing generation flow.
- `audio-cache`: touchAccess() gains its first caller (playback service), making LRU ordering reflect actual listening activity.

## Out of Scope

- **Streaming playback** — audio must be fully downloaded before playback. No progressive/streaming download from the TTS backend.
- **Playlist management UI** — no dedicated playlist screen or queue reordering. Chapter progression is linear (next/previous).
- **Bookmark/resume position** — no mid-chapter position persistence across app restarts. Playback always starts from the beginning of a chapter.
- **Equalizer / audio effects** — no EQ, bass boost, or reverb controls.
- **Bluetooth/headset button customization** — standard MediaSession handling only; no custom button mapping UI.
- **Background generation triggered by playback** — prefetching is handled by the existing ChapterPrefetcher; the playback service does not independently trigger TTS generation.
- **Changes to TtsUiState enum or existing StateListener** — playback uses its own separate state channel.

## Impact

- **New dependency:** `androidx.media3:media3-exoplayer`, `media3-session`, `media3-ui` (all from the same BOM).
- **New service:** `TtsPlaybackService` registered in AndroidManifest.xml with foreground service type `mediaPlayback` and `FOREGROUND_SERVICE_MEDIA_PLAYBACK` permission.
- **ReaderFragment:** Gains service binding, playback control delegation, and expanded UI for playback state. The Speak button gains a cache-check branch (play if cached, generate if not) — the generation flow itself (submitAndPoll, offline queue fallback, error handling) is unchanged.
- **AudioCacheManager:** No code changes to the `AudioCacheManager` class itself — `touchAccess()` already exists and is specified for this exact use case. The playback service calls `touchAccess()` as an external consumer; the cache manager's implementation is unchanged.
- **TtsProviderManager:** No changes — provider routing continues to gate S1-mini vs Voice Aloud Reader. ExoPlayer only activates on the S1-mini path.
- **Permissions:** `FOREGROUND_SERVICE_MEDIA_PLAYBACK` (required for foreground service type `mediaPlayback`). On Android 13+ (API 33+), `POST_NOTIFICATIONS` is required for the media notification — the app must request this at runtime before starting playback. If the user denies or revokes `POST_NOTIFICATIONS`: the foreground service still starts (Android allows this), but the media notification is silently suppressed by the OS. Playback audio works normally — the user loses lock-screen/notification controls but retains in-app controls. The app shows a one-time in-app prompt explaining that notification permission enables playback controls. No retry spam. On API 24–32, notification permission is granted at install time — no runtime request needed.
- **Minimum API level:** Media3 supports API 21+; current minSdk is 24 — no conflict.
