## Why

The TTS playback speed is currently restricted to a fixed 7-step cycle (`0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0`) toggled by tapping a button in `ReaderFragment`. The step size (0.25x) is too coarse — Jean can't pick a comfortable middle ground like 1.35x or 1.65x — and the 2.0x ceiling is too low for dense translated prose where higher speeds are genuinely useful. Akasha task `69d81442df08d2f1594f0245` asks for 0.05x increments up to 3.0x max, handled entirely app-side via ExoPlayer's `PlaybackParameters` speed API, with a persistent per-user preference.

## What Changes

- Raise the upper bound on playback speed from `2.0x` to `3.0x` (`TtsPlaybackService.MAX_SPEED`). The lower bound and default (`0.5x`, `1.0x`) stay as-is.
- Replace the fixed 7-value `SPEED_VALUES` cycle in `ReaderFragment` with 0.05x-increment semantics. Tapping the speed button is no longer a good UX for 51 possible values — instead, tapping opens a **speed picker dialog** (bottom sheet or modal) with a slider calibrated to 0.05x snap-points from 0.5x to 3.0x, a live preview of the numeric value, and explicit "Reset" and "Done" actions.
- Persistence is unchanged in spirit: the selected speed is saved via `SharedPreferences` (existing `PREF_PLAYBACK_SPEED` key under `tts_config`) and restored on service start. The clamp logic already applied in `setSpeed(...)` and `loadSpeed()` is extended to the new 3.0x ceiling.
- Speed is applied exclusively via `ExoPlayer.setPlaybackParameters(new PlaybackParameters(speed))`. Audio on disk is unchanged — no re-rendering on the backend. Pitch correction (the second argument to `PlaybackParameters`) stays at the ExoPlayer default so voices don't chipmunk at high rates.
- **Speed button label format.** Always render at least one decimal (`1.0x`, never `1x`). Use two decimals only when the second decimal is non-zero (`1.35x`, `2.75x`). Examples: `0.5x` → `0.5x`; `1.0x` → `1.0x`; `1.35x` → `1.35x`; `2.70x` → `2.7x`; `2.75x` → `2.75x`; `3.0x` → `3.0x`. Formally: if `round(speed*100) % 10 == 0`, render `"%.1fx"`; otherwise render `"%.2fx"`.

## Capabilities

### New Capabilities
- (none)

### Modified Capabilities
- `exoplayer-playback`: raise `MAX_SPEED`, broaden the adjustable range, and redefine how the user picks a speed (slider, not fixed cycle). The rest of the ExoPlayer contract (pitch, persistence, restoration, clamping) is untouched.
- `playback-ui`: replace the cycle-on-tap behaviour of the speed button with a picker dialog; update the button label formatter to render one- OR two-decimal values so `1.0x` and `1.35x` both look clean.

## Impact

- **Code**: edits to `TtsPlaybackService` (`MAX_SPEED` constant, possibly a `SPEED_STEP` constant for validation), `ReaderFragment` (speed button click handler, label formatter), and a new `SpeedPickerDialogFragment` (or equivalent view) bound to an `R.layout.dialog_playback_speed` layout containing a `SeekBar` plus preview text.
- **Tests**: new instrumented or Robolectric test for the picker's snap-to-0.05 arithmetic; unit tests for the clamp behaviour at the new 3.0x ceiling and for the label formatter (`0.5x` / `1.0x` / `1.35x` / `3.0x`).
- **Persistence**: no schema change. The existing `PREF_PLAYBACK_SPEED` float under `tts_config` gracefully handles any value in `[0.5, 3.0]`. Stored values from the prior 7-step cycle remain valid; no migration needed.
- **Backend / TTS pipeline**: no change. Audio is unmodified; speed is a pure client-side playback parameter.
- **User-visible**: the speed button opens a picker instead of cycling. Label format updates to support two decimals.
- **Risk**: very low. All changes are additive or range-widening within a single service + fragment. Rollback: revert the diff; the prior fixed cycle still works against any persisted value in `[0.5, 2.0]`.
