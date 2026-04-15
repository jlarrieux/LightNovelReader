## ADDED Requirements

### Requirement: Speed picker dialog
`ReaderFragment` SHALL open a `SpeedPickerDialogFragment` on tap of the playback control bar's speed button. The dialog's state is a single `int progress` in `[0, 50]` representing the integer index into the step grid `speed = 0.5f + progress * 0.05f` spanning `[0.5, 3.0]`. All user interaction reads and writes this integer; the floating-point speed value is computed only when the dialog commits (Done).

`ReaderFragment`'s speed-button click handler SHALL resolve the picker's `initial_speed` argument in this exact priority order:

1. If `pendingPickerSpeed != null`, use `pendingPickerSpeed` (the user's most recent uncommitted-to-service pick is the authoritative in-flight value).
2. Else if `playbackService != null`, use `playbackService.getSpeed()`.
3. Else use `TtsPlaybackService.DEFAULT_SPEED` (`1.0f`).

The resolved float is passed to `SpeedPickerDialogFragment` via `setArguments(bundleOf("initial_speed", resolved))`. The picker's own initialization logic (see "Picker initial progress derives from initial_speed" scenarios) then clamps and snaps as specified.

#### Scenario: Single tap opens the picker (service bound)
- **WHEN** user taps the speed button with `pendingPickerSpeed == null` and `playbackService.getSpeed() == 1.35f`
- **THEN** `SpeedPickerDialogFragment` is shown with arguments `{ initial_speed: 1.35f }`

#### Scenario: Single tap opens the picker (service not yet bound, no pending speed)
- **WHEN** user taps the speed button with `pendingPickerSpeed == null` and `playbackService == null`
- **THEN** `SpeedPickerDialogFragment` is shown with arguments `{ initial_speed: 1.0f }` (DEFAULT_SPEED)

#### Scenario: Single tap opens the picker (service not yet bound, with pending speed)
- **WHEN** user previously committed `2.15x` via the picker while the service was unbound (so `pendingPickerSpeed == 2.15f`) and taps the speed button again before the service binds
- **THEN** `SpeedPickerDialogFragment` is shown with arguments `{ initial_speed: 2.15f }` — the uncommitted-to-service pick takes priority over the default

#### Scenario: Picker initial progress derives from initial_speed
- **WHEN** the dialog is created with arguments `{ initial_speed: 1.35f }` and no savedInstanceState
- **THEN** the SeekBar progress is initialized to `17` (computed as `Math.round((1.35 − 0.5) / 0.05)`) and the preview TextView shows `"1.35x"`

#### Scenario: Picker initial progress snaps an off-grid legacy value
- **WHEN** the dialog is created with arguments `{ initial_speed: 1.123f }` and no savedInstanceState
- **THEN** the SeekBar progress is initialized to `12` (nearest snap: `1.1x`) and the preview TextView shows `"1.1x"`

#### Scenario: Picker initial progress clamps out-of-range initial_speed
- **WHEN** the dialog is created with arguments `{ initial_speed: 4.0f }`
- **THEN** the SeekBar progress is initialized to `50` (MAX) and the preview TextView shows `"3.0x"`

#### Scenario: Picker falls back to DEFAULT_SPEED if arguments are missing
- **WHEN** the dialog is created with no `initial_speed` argument
- **THEN** the SeekBar progress is initialized to `10` (which is `1.0x`) and the preview TextView shows `"1.0x"`

### Requirement: Picker preview and reset
While the user drags the SeekBar, the preview TextView in the dialog SHALL update on every progress change to `TtsPlaybackService.formatSpeed(0.5f + progress * 0.05f)`. A "Reset" button in the dialog SHALL set `progress = 10` (equivalent to `1.0x`) and refresh the preview.

#### Scenario: Drag preview updates
- **WHEN** the SeekBar progress changes from 10 to 27 during a drag
- **THEN** the preview TextView transitions through `"1.0x"` ... `"1.85x"` (the intermediate values are formatter-dependent; at progress=27 the value is `1.85x`)

#### Scenario: Reset snaps to 1.0x
- **WHEN** user taps "Reset" while the SeekBar is at progress 33 (`"2.15x"`)
- **THEN** SeekBar progress is 10, preview TextView reads `"1.0x"`

### Requirement: Picker commits via FragmentResultListener
`SpeedPickerDialogFragment` SHALL deliver the picked speed to `ReaderFragment` via the Fragment Result API. On "Done", the dialog SHALL call `getParentFragmentManager().setFragmentResult("speed_picker_result", bundleOf("speed", 0.5f + progress * 0.05f))` and then `dismiss()`. `ReaderFragment.onViewCreated(...)` SHALL register a `FragmentResultListener` for the `"speed_picker_result"` key that reads `"speed"` as a float and:
1. Always updates the speed button label via `TtsPlaybackService.formatSpeed(speed)`.
2. If `playbackService` is bound (non-null), invokes `playbackService.setSpeed(speed)` immediately.
3. If `playbackService` is NOT yet bound (picker committed before the service connection landed), stashes the pending speed in a fragment field (e.g. `pendingPickerSpeed`); the existing `onServiceConnected` / rebind path SHALL consume and apply this field via `setSpeed(...)` on connection, then clear it.

The dialog SHALL NOT hold a direct reference to the parent fragment. "Cancel" SHALL dismiss the dialog without firing the fragment result (no side effect on the current playback speed, no stash write).

#### Scenario: Done delivers the picked speed
- **WHEN** user drags SeekBar to progress 27 and taps "Done"
- **THEN** the dialog fires `setFragmentResult("speed_picker_result", { speed: 1.85f })`, dismisses, and `ReaderFragment`'s listener calls `service.setSpeed(1.85f)` and sets the button text to `"1.85x"`

#### Scenario: Done before service binds defers the setSpeed call
- **WHEN** user opens the picker, drags to progress 27 and taps "Done" while `playbackService == null`
- **THEN** the speed button text is immediately set to `"1.85x"`, the fragment stashes `pendingPickerSpeed = 1.85f`, the dialog dismisses, and on the next `onServiceConnected` the fragment calls `service.setSpeed(1.85f)` and clears `pendingPickerSpeed`

#### Scenario: Cancel does not change speed
- **WHEN** user changes the SeekBar from 20 to 30 and taps "Cancel"
- **THEN** no `setFragmentResult` is fired, the dialog dismisses, `service.setSpeed(...)` is NOT called, `pendingPickerSpeed` is not written, and the speed button text is unchanged

#### Scenario: Picker survives rotation with in-flight progress
- **WHEN** user drags SeekBar to progress 22 and rotates the device, then taps "Done"
- **THEN** the dialog re-creates with SeekBar progress 22 (restored from `savedInstanceState.getInt("progress")`), the preview still reads `"1.6x"`, and Done delivers `speed = 1.6f`

### Requirement: Speed button label reflects current service speed
`ReaderFragment` SHALL set the speed button text to `TtsPlaybackService.formatSpeed(service.getSpeed())` at every point where it has a fresh read of the service speed available, using only mechanisms already present in the spec — no observer, listener, or broadcast is introduced by this requirement. Specifically, the label SHALL be refreshed at:
1. **Service bind and rebind** — inside `onServiceConnected(...)`, after the local `playbackService` reference is assigned. The handler SHALL execute in this exact order: (a) assign `playbackService`, (b) if `pendingPickerSpeed != null`, call `playbackService.setSpeed(pendingPickerSpeed)` and clear the field to `null`, (c) read `playbackService.getSpeed()`, (d) set the speed button label via `TtsPlaybackService.formatSpeed(...)` from the value read in (c). Steps (b) and (c) SHALL NOT be reordered: the read in (c) happens strictly after any pending setSpeed in (b), so `getSpeed()` returns the post-setSpeed value and the label cannot briefly or finally display the service's pre-setSpeed speed.
2. **Picker commit** — inside the `FragmentResultListener` for `"speed_picker_result"` (see "Picker commits via FragmentResultListener"), using the speed value delivered in the result bundle (no service round-trip needed).
3. **Fragment onResume** — as a defensive refresh, only if `playbackService != null`; if the service is unbound, no read is attempted and the label retains its last value until the next bind.

Programmatic `setSpeed` calls from code paths other than this fragment (e.g., future MediaSession custom actions) are out of scope for this change; the label is refreshed only at the three points above. If a future change introduces such a code path, it SHALL either (a) route through a mechanism that triggers one of the three refresh points, or (b) extend the label-refresh contract explicitly.

#### Scenario: Button label after rebind
- **WHEN** the fragment rebinds to the service with `service.getSpeed() == 1.35f`
- **THEN** the speed button text is `"1.35x"`

#### Scenario: Button label after picker commit
- **WHEN** the picker fires `setFragmentResult("speed_picker_result", { speed: 2.15f })`
- **THEN** the speed button text becomes `"2.15x"` and `service.setSpeed(2.15f)` is called in the same result handler

## REMOVED Requirements

### Requirement: Speed button cycles through values
**Reason**: Replaced by the slider-based `SpeedPickerDialogFragment`. The fixed 7-value cycle (`0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0`) is inadequate for the new `0.05x` step granularity across the widened `[0.5, 3.0]` range — 51 steps cannot be cycled by taps.
**Migration**: The `SPEED_VALUES` constant and `currentSpeedIndex` field in `ReaderFragment` are removed. The tap gesture on the speed button now opens the picker dialog (see the new "Speed picker dialog" requirement). No persisted state migration is needed — the SharedPreferences float speed value is still the single source of truth.
