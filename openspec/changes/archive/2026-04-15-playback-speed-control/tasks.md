## 1. Extend TtsPlaybackService speed API

- [x] 1.1 In `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java`, change `MAX_SPEED` from `2.0f` to `3.0f`. Keep `MIN_SPEED = 0.5f` and `DEFAULT_SPEED = 1.0f`. Add `public static final float SPEED_STEP = 0.05f`.
- [x] 1.2 Add a non-finite guard at the top of `setSpeed(float speed)`: `if (Float.isNaN(speed) || Float.isInfinite(speed)) speed = DEFAULT_SPEED;`. The existing `Math.max(MIN_SPEED, Math.min(MAX_SPEED, ...))` clamp follows unchanged.
- [x] 1.3 Mirror the non-finite guard inside `loadSpeed()`: after reading the persisted float from SharedPreferences and before the existing clamp, substitute `DEFAULT_SPEED` if the value is NaN or Infinite, and persist the substitution back to prefs so a corrupted entry is self-healing.
- [x] 1.4 Add `public static String formatSpeed(float speed)` on `TtsPlaybackService` with exactly this body:
  ```java
  public static String formatSpeed(float speed) {
      if (Math.round(speed * 100f) % 10 == 0) {
          return String.format(java.util.Locale.US, "%.1fx", speed);
      }
      return String.format(java.util.Locale.US, "%.2fx", speed);
  }
  ```
  Locale is `Locale.US` so the decimal separator is always `.`.

## 2. Add SpeedPickerDialogFragment

- [x] 2.1 Create layout `app/src/main/res/layout/dialog_playback_speed.xml` with a vertical `LinearLayout` containing: a `TextView` (id `speed_preview`) for the `"1.35x"`-style preview, an `android.widget.SeekBar` (id `speed_seekbar`) with `android:max="50"`, and a horizontal row of three buttons (ids `speed_reset`, `speed_cancel`, `speed_done`).
- [x] 2.2 Create `app/src/main/java/com/jeannius/lightnovelreader/fragments/SpeedPickerDialogFragment.java` extending `androidx.fragment.app.DialogFragment`. Define constants: `ARG_INITIAL_SPEED = "initial_speed"`, `STATE_PROGRESS = "progress"`, `RESULT_KEY = "speed_picker_result"`, `RESULT_SPEED = "speed"`.
- [x] 2.3 Implement `toProgress(float speed)` as a **package-private** static helper (visibility lowered from `private` so the unit test in §4.3 can call it directly without reflection). Annotate with `@androidx.annotation.VisibleForTesting`. Body:
  ```java
  @androidx.annotation.VisibleForTesting
  static int toProgress(float speed) {
      float clamped = Math.max(TtsPlaybackService.MIN_SPEED,
                       Math.min(TtsPlaybackService.MAX_SPEED, speed));
      int p = Math.round((clamped - TtsPlaybackService.MIN_SPEED) / TtsPlaybackService.SPEED_STEP);
      return Math.max(0, Math.min(50, p));
  }
  ```
- [x] 2.4 In `onCreateView`, resolve initial progress per the spec's state-restore contract:
  - If `savedInstanceState != null && savedInstanceState.containsKey(STATE_PROGRESS)`, use `savedInstanceState.getInt(STATE_PROGRESS)`.
  - Else if arguments contain `ARG_INITIAL_SPEED`, use `toProgress(args.getFloat(ARG_INITIAL_SPEED))`.
  - Else use `toProgress(TtsPlaybackService.DEFAULT_SPEED)` (i.e. `10`).
- [x] 2.5 Wire the SeekBar `OnSeekBarChangeListener` to update the `speed_preview` text via `TtsPlaybackService.formatSpeed(TtsPlaybackService.MIN_SPEED + progress * TtsPlaybackService.SPEED_STEP)` on every progress change. Set initial text and progress in `onViewCreated` from the resolved value.
- [x] 2.6 Wire `speed_reset` to call `seekBar.setProgress(10)` (the listener will refresh the preview).
- [x] 2.7 Wire `speed_done` to compute `final float speed = TtsPlaybackService.MIN_SPEED + seekBar.getProgress() * TtsPlaybackService.SPEED_STEP;`, fire `getParentFragmentManager().setFragmentResult(RESULT_KEY, BundleKt.bundleOf(Pair(RESULT_SPEED, speed)))` (Java equivalent: `Bundle b = new Bundle(); b.putFloat(RESULT_SPEED, speed); getParentFragmentManager().setFragmentResult(RESULT_KEY, b);`), then `dismiss()`.
- [x] 2.8 Wire `speed_cancel` to `dismiss()` with no fragment-result write.
- [x] 2.9 Override `onSaveInstanceState(Bundle out)`: `out.putInt(STATE_PROGRESS, seekBar.getProgress())`.
- [x] 2.10 Add a static factory `public static SpeedPickerDialogFragment newInstance(float initialSpeed)` that constructs the fragment with its arguments bundle set to `initial_speed = initialSpeed`.

## 3. Rewire ReaderFragment speed button

- [x] 3.1 Delete the `SPEED_VALUES` float array and `currentSpeedIndex` int field in `ReaderFragment.java`.
- [x] 3.2 Add a new nullable `Float pendingPickerSpeed` field (default `null`).
- [x] 3.3 Replace the `speedButton.setOnClickListener(...)` body with the three-level priority resolution from the spec:
  ```java
  speedButton.setOnClickListener(v -> {
      float initial;
      if (pendingPickerSpeed != null) {
          initial = pendingPickerSpeed;
      } else if (playbackService != null) {
          initial = playbackService.getSpeed();
      } else {
          initial = TtsPlaybackService.DEFAULT_SPEED;
      }
      SpeedPickerDialogFragment.newInstance(initial)
              .show(getParentFragmentManager(), "speed_picker");
  });
  ```
- [x] 3.4 In `onViewCreated(...)`, register the `FragmentResultListener` once:
  ```java
  getParentFragmentManager().setFragmentResultListener(
      SpeedPickerDialogFragment.RESULT_KEY, getViewLifecycleOwner(),
      (key, bundle) -> {
          float speed = bundle.getFloat(SpeedPickerDialogFragment.RESULT_SPEED);
          speedButton.setText(TtsPlaybackService.formatSpeed(speed));
          if (playbackService != null) {
              playbackService.setSpeed(speed);
              pendingPickerSpeed = null;
          } else {
              pendingPickerSpeed = speed;
          }
      });
  ```
- [x] 3.5 In the `ServiceConnection.onServiceConnected(...)` handler, apply the pending-speed draining in the spec-mandated order: (a) assign `playbackService`, (b) if `pendingPickerSpeed != null` call `playbackService.setSpeed(pendingPickerSpeed); pendingPickerSpeed = null;`, (c) `float current = playbackService.getSpeed();`, (d) `speedButton.setText(TtsPlaybackService.formatSpeed(current));`. Steps b and c are NOT reorderable.
- [x] 3.6 In `onResume()`, if `playbackService != null`, refresh the label via `speedButton.setText(TtsPlaybackService.formatSpeed(playbackService.getSpeed()));`. If the service is unbound, leave the label as-is.
- [x] 3.7 Delete any residual call sites that referenced `SPEED_VALUES` or `currentSpeedIndex` (e.g. line ~895 that populates `currentSpeedIndex` from the persisted value on service bind — remove entirely, the label is now set from `formatSpeed(getSpeed())`).

## 4. Unit tests

- [x] 4.1 Add `app/src/test/java/com/jeannius/lightnovelreader/tts/SpeedFormatterTest.java` (pure JVM, no Android) covering `TtsPlaybackService.formatSpeed`: `0.5f → "0.5x"`, `1.0f → "1.0x"`, `1.05f → "1.05x"`, `1.35f → "1.35x"`, `2.7f → "2.7x"`, `2.75f → "2.75x"`, `3.0f → "3.0x"`, `1.0000001f → "1.0x"` (FP-drift tolerance), and a `Locale.FRANCE`-override test to confirm the decimal separator is still `.`.
- [x] 4.2 Extend `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsPlaybackServiceClampTest.java` (new file; `TtsPlaybackService.setSpeed` is package-private / testable via reflection or via a test-only constructor, pick whichever matches existing test patterns in this package). Cases: `setSpeed(3.5f) → getSpeed() == 3.0f`, `setSpeed(0.1f) → 0.5f`, `setSpeed(1.123f) → 1.123f` (no rounding), `setSpeed(Float.NaN) → 1.0f`, `setSpeed(Float.POSITIVE_INFINITY) → 1.0f`, `setSpeed(Float.NEGATIVE_INFINITY) → 1.0f`. If reflection is too brittle, collapse this into a Robolectric-backed service test instead.
- [x] 4.3 Add `app/src/test/java/com/jeannius/lightnovelreader/fragments/SpeedPickerDialogFragmentTest.java` as a **pure JVM unit test** that exercises only the `@VisibleForTesting static int toProgress(float speed)` helper (no Android runtime needed because it does no Android calls). Cases:
  - `toProgress(1.35f) == 17`
  - `toProgress(1.123f) == 12` (snaps to nearest 0.05 step, which is `1.1x`)
  - `toProgress(4.0f) == 50` (clamp above MAX_SPEED)
  - `toProgress(−1.0f) == 0` (clamp below MIN_SPEED)
  - `toProgress(0.5f) == 0`, `toProgress(1.0f) == 10`, `toProgress(3.0f) == 50` (grid boundaries)
- [x] 4.4 Add `app/src/androidTest/java/com/jeannius/lightnovelreader/fragments/SpeedPickerDialogFragmentInstrumentedTest.java` using `androidx.fragment.app.testing.FragmentScenario`. This task is **required**, not optional — it covers the UI-bound behaviors that 4.3 cannot exercise. Cases:
  - Launch with `ARG_INITIAL_SPEED = 1.35f`: assert SeekBar progress is `17` and preview TextView is `"1.35x"`.
  - Launch with no arguments: assert SeekBar progress is `10` and preview is `"1.0x"`.
  - Launch with `ARG_INITIAL_SPEED = 2.75f`, then `scenario.recreate()`: assert SeekBar progress is `45` post-recreation (arguments path); THEN set progress to 22 manually, call `scenario.recreate()` again: assert progress is `22` post-recreation (savedInstanceState path wins over arguments once it exists).
  - Set progress to 27 programmatically, click `speed_done`: register a `FragmentResultListener` on the host `FragmentManager` beforehand; assert it receives `RESULT_KEY` with `RESULT_SPEED == 1.85f`.
  - Click `speed_cancel` after changing progress: assert the listener receives no result.
  - Click `speed_reset` from progress 33: assert SeekBar progress becomes `10` and preview updates to `"1.0x"`.
- [x] 4.5 Confirm `androidx.fragment:fragment-testing` is available on the `androidTestImplementation` classpath. If missing, add it to `app/build.gradle` under `androidTestImplementation` (standard dependency; doesn't require new repositories).

## 5. Verification on the emulator

- [x] 5.1 `./gradlew :app:testDebugUnitTest --tests 'com.jeannius.lightnovelreader.tts.*' --tests 'com.jeannius.lightnovelreader.fragments.SpeedPickerDialogFragmentTest'` — unit suite passes.
- [x] 5.1a `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jeannius.lightnovelreader.fragments.SpeedPickerDialogFragmentInstrumentedTest,com.jeannius.lightnovelreader.tts.TtsPlaybackServiceSpeedApiTest` against the emulator — instrumented FragmentScenario suite + setSpeed/getSpeed ServiceTestRule suite pass. (Note: `connectedDebugAndroidTest` does not accept `--tests`; classes are passed via the instrumentation runner argument.) The instrumented run is required; a passing unit-only run is not sufficient verification for tasks 4.2 + 4.4.
- [x] 5.2 `./gradlew :app:assembleDebug` — BUILD SUCCESSFUL.
- [ ] 5.3 Install APK on emulator, open reader, tap speed button: dialog appears with the current speed selected. Drag to a specific value, Done, playback speed updates. Re-open dialog, it opens at the just-set value.
- [ ] 5.4 Set speed above 2.0x (e.g. 2.75x), kill app, relaunch, open dialog: it opens at 2.75x; playback also resumes at 2.75x. Confirm the widened ceiling persists.
- [ ] 5.5 Rotate device while picker is open mid-drag: SeekBar progress is preserved; tapping Done commits the post-rotation value.
- [ ] 5.6 Tap Cancel from mid-drag: speed is unchanged.
- [ ] 5.7 Reset button: picker snaps to 1.0x; Done commits 1.0x.

## 6. Manual on-device check (Pixel 10)

- [ ] 6.1 Install on Pixel 10, confirm speed button opens the picker, labels match `formatSpeed` across edge values (0.5x, 1.0x, 1.35x, 2.75x, 3.0x).
- [ ] 6.2 Verify speech at 3.0x is actually usable for Jean's ear — subjective check; no code gate on the outcome.

## 7. Deferred

- [ ] §§5.3–5.7 emulator reader-flow checks and §§6.1–6.2 Pixel 10 manual checks deferred: interactive verification requires a live on-demand TTS synthesis, which is currently blocked by the `render-daemon` queue backlog on `tts-api` (45+ pending jobs ahead of on-demand requests). Manual verification will happen organically once the next change (app pre-rendered-audio lookup) removes the on-demand synthesis dependency for the reader flow. Automated coverage (23 tests: JVM formatter + clamp + `toProgress` + instrumented FragmentScenario + ServiceTestRule setSpeed/getSpeed) exercised every observable picker behavior.
