## Context

`TtsPlaybackService` already owns playback speed as a clamped `float` persisted to SharedPreferences under `tts_config / tts_playback_speed`, applied to ExoPlayer via `setPlaybackParameters(new PlaybackParameters(speed))`. `ReaderFragment` has a `speedButton` that cycles through a hard-coded 7-value array on tap. The backend is not involved — speed is purely client-side.

This change widens the adjustable range to `[0.5x, 3.0x]` in `0.05x` steps (51 distinct values) and replaces the tap-cycle with a modal picker. The picker must feel precise (easy to land on 1.35x), forgiving (no accidental drift), and survive configuration changes. The work is bounded to the existing `tts/` + `fragments/` packages plus one new layout + fragment for the dialog.

## Goals / Non-Goals

**Goals:**
- Widen the ExoPlayer clamp from `[0.5, 2.0]` to `[0.5, 3.0]` without breaking any persisted prior value.
- Let Jean pick any `0.5 + k*0.05` for integer `k` in `[0, 50]` via a slider-backed dialog.
- Restore the chosen speed exactly on service recreation, fragment recreation, and device rotation.
- Keep the tap-on-speedButton gesture working (tap = open picker), so the existing `playback_control_bar` layout doesn't need to grow a new control.
- Be resilient to floating-point drift — the label format's formal rule is `if round(speed*100) % 10 == 0 → "%.1fx" else → "%.2fx"`.

**Non-Goals:**
- No backend / render-daemon changes. Rendered audio is unchanged.
- No pitch correction knob — we stay on ExoPlayer's default pitch (which preserves pitch across speed changes for the audio format we use).
- No keyboard shortcuts, no hardware-key binding, no remote MediaSession custom action for fine speed control (could be a follow-up).
- No background behavior change — speed updates mid-chapter still use `player.setPlaybackParameters(...)`, same as today.
- No Compose UI — this change is scoped to the current Views/Fragments stack (Compose is a separate facelift task `69d6e5aa`).

## Decisions

### Decision 1: Widen `TtsPlaybackService.MAX_SPEED` from `2.0f` to `3.0f`; add a `SPEED_STEP = 0.05f` constant

`MAX_SPEED` becomes `3.0f`. `MIN_SPEED` stays `0.5f`. `DEFAULT_SPEED` stays `1.0f`. A new `static final float SPEED_STEP = 0.05f` lives alongside — not enforced by `setSpeed(...)` (ExoPlayer accepts any float), but used by the picker's snap arithmetic and by the label formatter.

Clamp logic in `setSpeed(float)` and `loadSpeed()` already uses `Math.max(MIN_SPEED, Math.min(MAX_SPEED, ...))` and automatically widens with the new ceiling. Any persisted value from the prior `[0.5, 2.0]` range falls through unchanged.

Alternative considered: introduce a stepped enum or `int kIndex` persisted instead of a float. Rejected — the `float` key is already used and a persisted int would need a migration.

### Decision 2: Picker as a `DialogFragment` with a `SeekBar`, max=50, int index = `round((speed − 0.5) / 0.05)`

New file: `app/src/main/java/com/jeannius/lightnovelreader/fragments/SpeedPickerDialogFragment.java` extending `androidx.fragment.app.DialogFragment`.

Layout: `app/src/main/res/layout/dialog_playback_speed.xml`:
- `TextView` showing the live preview (e.g., `"1.35x"`), using the Decision 5 formatter.
- `SeekBar` with `android:max="50"` (integer progress 0…50, mapping linearly to `0.5 + progress*0.05` in `[0.5, 3.0]`).
- Row of three buttons: `Reset` (snaps to 1.0x), `Cancel` (dismiss, restore original), `Done` (commit).

Why DialogFragment: survives rotation via `FragmentManager`. State contract:
- **Arguments bundle** (set once via `setArguments` at construction): `"initial_speed"` float — the speed currently applied when the picker was opened. Used only to derive the starting `progress` via `toProgress(initialSpeed)` (see Decision 3).
- **savedInstanceState** (in-flight): `"progress"` int in `[0, 50]` — the single authoritative value the dialog restores after rotation (see Decision 3). The dialog does NOT save the in-flight value as a float; the float form is computed only at "Done" commit.

Alternative considered: `BottomSheetDialogFragment`. Equally valid; picked modal `DialogFragment` for tighter focus on a single numeric control. If Jean prefers a bottom sheet for ergonomics, swap the base class — the logic is identical.

Alternative considered: inline `Slider` on the playback bar. Rejected — the bar is already dense with play/pause, speed, sleep, skip buttons and a progress bar. Adding a slider would force a redesign.

### Decision 3: Integer index as the single source of truth inside the dialog; float only at persistence boundary

Inside `SpeedPickerDialogFragment`:
- The dialog state is a single `int progress` in `[0, 50]`.
- All SeekBar callbacks read/write `progress`.
- Preview text is computed as `formatSpeed(0.5f + progress * 0.05f)` on each change.
- "Reset" sets `progress = 10` (which is `1.0x`).
- "Done" delivers `0.5f + progress * 0.05f` to the owning fragment via the `FragmentResultListener` mechanism specified in Decision 4 (not a direct listener interface).
- **Initial-progress derivation from the arguments-bundle `initial_speed` float**:
  ```
  int toProgress(float speed) {
      float clamped = Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
      int p = Math.round((clamped - MIN_SPEED) / SPEED_STEP);
      return Math.max(0, Math.min(50, p));
  }
  ```
  `Math.round` handles any off-grid legacy value deterministically by snapping to the nearest `0.05` step. Clamping happens before the divide so NaN/Infinity from a corrupted arguments bundle cannot escape (paired with Decision 9 on the service side). If `initial_speed` is absent from the arguments bundle entirely, the picker falls back to `DEFAULT_SPEED = 1.0f → progress = 10`.
- **State-restore contract**: on rotation, `onSaveInstanceState(Bundle)` writes exactly one entry — `bundle.putInt("progress", progress)`. `onCreateView` reads `savedInstanceState.getInt("progress")` if non-null, else calls `toProgress(args.getFloat("initial_speed", DEFAULT_SPEED))`. The float is never read back from saved state.

This avoids any float-drift inside the dialog. The float conversion happens once, on commit.

### Decision 4: Dialog ↔ fragment communication via `FragmentResultListener`

`ReaderFragment.onViewCreated(...)` registers a `FragmentResultListener` with key `"speed_picker_result"` that reads `"speed"` from the bundle and calls `playbackService.setSpeed(...)` + updates the button label.

`SpeedPickerDialogFragment` on "Done" calls `getParentFragmentManager().setFragmentResult("speed_picker_result", bundleOf("speed" to commit))` and dismisses.

Why not a direct interface callback: `FragmentResultListener` is rotation-safe and avoids the dialog holding a reference to a fragment instance that may be recreated underneath it.

### Decision 5: Label formatter lives in `TtsPlaybackService` as `public static String formatSpeed(float speed)`

Single source of truth for the rule from the proposal:
```
if (Math.round(speed * 100f) % 10 == 0) return String.format(Locale.US, "%.1fx", speed);
else                                     return String.format(Locale.US, "%.2fx", speed);
```

Lives on the service so both the dialog preview and the speed button share it. `Locale.US` is deliberate — the decimal separator must be `.` regardless of device locale so the rendered width stays stable and the same across users.

### Decision 6: `ReaderFragment.speedButton.setOnClickListener` opens the picker; no long-press; no gesture added

Single tap = open picker. The existing listener is replaced wholesale. The `SPEED_VALUES` array and `currentSpeedIndex` field are deleted — dead code after this change.

Long-press is explicitly NOT wired. Adding gestures adds discoverability + accessibility burden without a clear win. One gesture, one behavior.

### Decision 7: First-launch / legacy-value handling

On service start, `loadSpeed()` already reads the prefs float with default `1.0f` and clamps it into `[MIN_SPEED, MAX_SPEED]`. With `MAX_SPEED` widened to `3.0f`, any prior persisted value in `[0.5, 2.0]` is unchanged; values outside (impossible historically, but defensively) are clamped. No migration code.

Values persisted that are not on the `0.05x` grid (e.g., a legacy `1.0x` stored as literal `1.0f`, which happens to be on-grid; or a hypothetical float-drifted `1.124999f` from some other code path) are:
- Applied to ExoPlayer unchanged (ExoPlayer accepts any float).
- Rendered by the formatter as close to their actual value as possible.
- On the first "Done" through the picker, replaced by a precisely-on-grid value (`0.5 + k*0.05`).

### Decision 8: Instrumented tests for the picker; unit tests for the formatter + clamp

- `SpeedFormatterTest` (pure JVM unit test, no Android): covers the formatter's two-branch rule across 0.5, 1.0, 1.05, 1.35, 2.7, 2.75, 3.0, and a drifted value like `1.0000001f` to assert the `round(*100) % 10` rule handles FP error.
- `TtsPlaybackServiceTest` — new unit tests for the clamp (extend `MAX_SPEED = 3.0` coverage): `setSpeed(3.5f)` → `3.0f`; `setSpeed(0.4f)` → `0.5f`; `setSpeed(-1f)` → `0.5f`; `setSpeed(NaN)` → clamped to `1.0f` (the Math.max / Math.min cascade with NaN converges to NaN, so a NaN guard is needed — see also Decision 9).
- `SpeedPickerDialogFragmentTest` (Robolectric or instrumented): drag SeekBar through a range of progress values, assert preview text updates per the formatter rule and `onSpeedPicked` receives `0.5 + progress*0.05` on Done.

### Decision 9: NaN / infinity guard on `setSpeed(float)`

The current `setSpeed` clamp is `Math.max(MIN, Math.min(MAX, speed))`. With NaN input this returns NaN (both `max(x, NaN)` and `min(x, NaN)` return NaN on the JVM), which would propagate to ExoPlayer and likely throw. Add an explicit guard at the top of `setSpeed`:

```java
if (Float.isNaN(speed) || Float.isInfinite(speed)) speed = DEFAULT_SPEED;
```

Also mirror this in `loadSpeed()` for defense-in-depth against a corrupted prefs value.

## Risks / Trade-offs

- **[Risk] 3.0x speech intelligibility.** Fish Audio S1-mini voices at 3.0x may be unintelligible for some listeners. **Mitigation**: the user who asked for it (Jean) will self-calibrate via the picker; we don't clamp below the requested ceiling.
- **[Risk] Picker state lost on background+kill.** The dialog's in-flight progress is stashed in `savedInstanceState`; if Android kills the process entirely before Done, the pick is lost. **Mitigation**: acceptable — the speed was never committed to prefs. On relaunch the last committed speed is restored.
- **[Trade-off] `FragmentResultListener` vs direct interface callback.** Result listener survives rotation at the cost of a string key. Chosen for robustness.
- **[Trade-off] No long-press shortcut.** Single gesture simplifies accessibility and avoids confusion. Users wanting fast access to 1.0x reset it via the picker's Reset button.
- **[Trade-off] Pure floats internally vs persisted int index.** Float keeps backward compatibility with the existing prefs key. A future change could migrate to `int k` without pain.

## Migration Plan

Additive code-only change. No feature flag, no data migration, no backend change.

1. Land the diff in a single commit (service + fragment + dialog + layout + tests).
2. On first launch after install, `loadSpeed()` reads whatever is persisted (or `1.0f` default) and applies it through the new clamp.
3. On first tap of the speed button, the picker opens initialized to the current speed.

Rollback: revert the commit. Any persisted value in `[0.5, 3.0]` still loads fine under the older `[0.5, 2.0]` clamp — values in `(2.0, 3.0]` get clamped down to `2.0` on the next `loadSpeed()`, which is a degraded-but-safe behavior.

## Open Questions

(none — all resolved above)
