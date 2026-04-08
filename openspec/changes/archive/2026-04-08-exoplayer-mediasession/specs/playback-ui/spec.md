## ADDED Requirements

### Requirement: Playback control bar in ReaderFragment
A horizontal `LinearLayout` SHALL be inserted between the navigation buttons and the notes section. It contains: Play/Pause `ImageButton`, Speed `Button` (displays current speed, cycles on tap), Sleep timer `ImageButton` (dropdown for duration selection), horizontal determinate `ProgressBar`, and position/duration `TextView`. The bar is `GONE` by default and becomes `VISIBLE` when the service is bound and has an active session (state != STOPPED).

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

#### Scenario: Control bar shown during AWAITING_NEXT
- **WHEN** playback state is AWAITING_NEXT
- **THEN** the control bar is `VISIBLE` showing "generating next chapter" text in place of progress, play/pause button disabled

### Requirement: Speed button cycles through values
The speed button SHALL display the current speed (e.g., "1.0x") and cycle through: 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0 on each tap, wrapping back to 0.5 after 2.0. Each tap calls `service.setSpeed()`.

#### Scenario: Tap speed at 1.0x
- **WHEN** user taps speed button showing "1.0x"
- **THEN** speed changes to 1.25x, button shows "1.25x", `service.setSpeed(1.25f)` called

#### Scenario: Tap speed at 2.0x wraps
- **WHEN** user taps speed button showing "2.0x"
- **THEN** speed changes to 0.5x, button shows "0.5x"

#### Scenario: Speed button restored after rebind
- **WHEN** fragment rebinds to service (e.g., after configuration change)
- **THEN** fragment queries `service.getSpeed()` and updates speed button text to match (e.g., "1.5x")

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
- **On AWAITING_NEXT:** Progress bar is hidden, replaced by "Generating next chapter..." text. Time text is hidden. Play/pause button is disabled.

Progress bar max is set to `durationMs`, progress to `positionMs`.

**Time display formatting:** Milliseconds are truncated (not rounded) to whole seconds via integer division (`ms / 1000`). Seconds are formatted as `SS` (always 2 digits, zero-padded). Minutes: if total duration < 1 hour, format as `M:SS` (no leading zero). If total duration >= 1 hour, format as `H:MM:SS` (hours no leading zero, minutes 2 digits). Both position and duration use the same format (determined by total duration). If `durationMs` is 0 (unknown), show "0:00 / --:--".

#### Scenario: Progress updates during playback
- **WHEN** `onPlaybackProgressChanged` fires with positionMs=65000, durationMs=300000
- **THEN** progress bar shows 65000/300000, text shows "1:05 / 5:00" (under 1 hour, M:SS format)

#### Scenario: Progress freezes on pause
- **WHEN** state changes to PAUSED at position 120000ms of 300000ms
- **THEN** fragment queries getPositionMs()/getDurationMs(), progress bar shows 120000/300000, text shows "2:00 / 5:00"

#### Scenario: Progress resets on chapter advance
- **WHEN** `onChapterAdvanced` fires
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
