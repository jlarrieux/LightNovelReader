# playback-ui Specification

## Purpose
Defines requirements for the playback control UI in ReaderFragment — control bar visibility, speed button, sleep timer, progress display, and cache status indicators.
## Requirements
### Requirement: Playback control bar in ReaderFragment
A horizontal `LinearLayout` SHALL be inserted between the navigation buttons and the notes section. It contains: Play/Pause `ImageButton`, Speed `Button` (displays current speed, opens `SpeedPickerDialogFragment` on tap), Sleep timer `ImageButton` (dropdown for duration selection), horizontal determinate `ProgressBar`, and position/duration `TextView`. The bar is `GONE` by default and becomes `VISIBLE` when the service is bound and has an active session (state != STOPPED).

#### Scenario: Control bar hidden when not playing
- **WHEN** no playback session is active (state is STOPPED)
- **THEN** the control bar is `GONE`

#### Scenario: Control bar shown during playback
- **WHEN** playback state transitions to PLAYING
- **THEN** the control bar becomes `VISIBLE` with play/pause, speed, sleep timer, and progress

#### Scenario: Control bar remains visible during PAUSED
- **WHEN** playback state is PAUSED
- **THEN** the control bar remains `VISIBLE` with play icon

#### Scenario: Control bar during BUFFERING
- **WHEN** playback state is BUFFERING
- **THEN** the control bar is `VISIBLE`, progress bar shows indeterminate mode (spinning), play/pause button is disabled and shows a loading indicator (not pause — `pause()` is a no-op during BUFFERING per the service API contract)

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

### Requirement: Sleep timer dropdown
The sleep timer button SHALL show a popup menu with options: 15 minutes, 30 minutes, 45 minutes, 60 minutes, End of chapter, Off. Selecting a duration calls `service.setSleepTimer(durationMs)`. Selecting "End of chapter" calls `service.setSleepTimerEndOfChapter()`. Selecting "Off" calls `service.setSleepTimer(0)`.

#### Scenario: Set 30-minute sleep timer
- **WHEN** user selects "30 minutes" from sleep timer menu
- **THEN** `service.setSleepTimer(1800000)` is called

#### Scenario: Cancel sleep timer
- **WHEN** user selects "Off" from sleep timer menu
- **THEN** `service.setSleepTimer(0)` is called

### Requirement: Progress bar updates from listener
The progress bar and position/duration text SHALL update from two sources:
- **During PLAYING:** `onPlaybackProgressChanged(chapterUrl, positionMs, durationMs)` fires ~1s, updates progress bar and text continuously.
- **On state change to PAUSED:** The fragment SHALL query `service.getPositionMs()` and `service.getDurationMs()` once to freeze the progress bar at the paused position and update the time text. This ensures the UI shows the exact paused position even though periodic updates stop.
- **On state change to BUFFERING:** Progress bar switches to indeterminate mode, time text shows "0:00 / --:--" (duration may not be known yet). No position query — indeterminate spinner replaces the determinate bar.
- **On STOPPED:** Progress bar and time text are hidden (control bar is GONE per control bar requirement).

Progress bar max is set to `durationMs`, progress to `positionMs`.

**Time display formatting:** Milliseconds are truncated (not rounded) to whole seconds via integer division (`ms / 1000`). Seconds are formatted as `SS` (always 2 digits, zero-padded). Minutes: if total duration < 1 hour, format as `M:SS` (no leading zero). If total duration >= 1 hour, format as `H:MM:SS` (hours no leading zero, minutes 2 digits). Both position and duration use the same format (determined by total duration). If `durationMs` is 0 (unknown), show "0:00 / --:--".

#### Scenario: Progress updates during playback
- **WHEN** `onPlaybackProgressChanged` fires with positionMs=65000, durationMs=300000
- **THEN** progress bar shows 65000/300000, text shows "1:05 / 5:00" (under 1 hour, M:SS format)

#### Scenario: Progress freezes on pause
- **WHEN** state changes to PAUSED at position 120000ms of 300000ms
- **THEN** fragment queries getPositionMs()/getDurationMs(), progress bar shows 120000/300000, text shows "2:00 / 5:00"

#### Scenario: Progress resets on chapter advance
- **WHEN** playback auto-advances to a new chapter
- **THEN** progress bar resets to 0, duration updates to new chapter length

#### Scenario: Time format at boundary (59:59)
- **WHEN** position is 3599000ms (59:59) and duration is 3600000ms (1:00:00)
- **THEN** text shows "0:59:59 / 1:00:00" (duration >= 1hr triggers H:MM:SS for both)

#### Scenario: Time format under 1 hour
- **WHEN** position is 65400ms and duration is 300000ms
- **THEN** text shows "1:05 / 5:00" (M:SS format, seconds truncated not rounded from 65400→65s→1:05)

### Requirement: Cache status indicator
A visual indicator SHALL show whether the current chapter has cached audio. Filled speaker icon = cached, outline speaker icon = not cached. Updated on chapter navigation and when `StateListener` delivers READY for the current chapter.

#### Scenario: Chapter has cached audio
- **WHEN** `AudioCacheManager.has(key)` returns true for current chapter
- **THEN** filled speaker icon displayed

#### Scenario: Chapter not cached
- **WHEN** `AudioCacheManager.has(key)` returns false for current chapter
- **THEN** outline speaker icon displayed

#### Scenario: Cache status updates on generation complete
- **WHEN** `StateListener` delivers READY for current chapter
- **THEN** icon updates from outline to filled

### Requirement: Reader playback bar offers fixed 30-second skips
While the playback control bar is visible, `ReaderFragment` SHALL show labeled, accessible backward and forward controls for 30 seconds. Each control SHALL call the corresponding `TtsPlaybackService` action, which applies the shared bounded chapter-seeking behavior defined by `exoplayer-playback`. The controls SHALL be available with the existing active playback bar during PLAYING and PAUSED states, and SHALL be hidden when the bar is hidden for STOPPED playback.

#### Scenario: Reader controls are available with active playback
- **WHEN** playback is PLAYING or PAUSED and the playback control bar is visible
- **THEN** the bar shows labeled backward and forward 30-second controls alongside the existing controls

#### Scenario: Reader backward control clamps at the chapter start
- **WHEN** the user taps backward 30 seconds while the current chapter position is less than 30 seconds
- **THEN** `ReaderFragment` requests the service's backward skip and playback remains at the start of that chapter

#### Scenario: Reader forward control clamps at the chapter end
- **WHEN** the user taps forward 30 seconds and the target reaches or exceeds the current chapter duration
- **THEN** `ReaderFragment` requests the service's forward skip, which applies the existing chapter-completion behavior without selecting another chapter

