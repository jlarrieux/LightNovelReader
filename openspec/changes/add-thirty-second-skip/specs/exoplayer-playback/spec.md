## ADDED Requirements

### Requirement: Bounded 30-second chapter seeking
`TtsPlaybackService` SHALL provide backward and forward seek actions that share a fixed interval of 30,000 milliseconds. When a current media item has a known positive duration and is not ended, the target SHALL be `clamp(currentPosition - 30000, 0, duration)` for backward seeking and `clamp(currentPosition + 30000, 0, duration)` for forward seeking. A request without an active current media item, while playback is stopped or ended, or while duration is unknown or non-positive SHALL be a no-op. Seeking SHALL NOT select or advance to another chapter.

When a forward seek targets the chapter duration, the service SHALL use its existing chapter-completion behavior: stop playback, clear the active playback session, and remove the foreground notification. It SHALL NOT select or start another chapter.

#### Scenario: Forward seek moves by 30 seconds
- **WHEN** the active chapter is at 10,000 ms with a known duration of 120,000 ms and the user requests a forward skip
- **THEN** playback seeks to 40,000 ms in the same chapter

#### Scenario: Backward seek clamps at the chapter start
- **WHEN** the active chapter is at 10,000 ms and the user requests a backward skip
- **THEN** playback seeks to 0 ms in the same chapter

#### Scenario: Forward seek clamps at the chapter end
- **WHEN** the active chapter is at 110,000 ms with a duration of 120,000 ms and the user requests a forward skip
- **THEN** the target is the 120,000 ms chapter boundary, existing chapter-completion behavior stops and clears the session, and no other chapter is selected

#### Scenario: Seek is ignored when there is no seekable current chapter
- **WHEN** a skip is requested while playback is stopped or ended, no current media item is loaded, or the duration is unknown or non-positive
- **THEN** no seek, chapter selection, or playback-state change occurs

### Requirement: MediaSession fixed-skip controls and media-button events
The `MediaSession` SHALL expose backward and forward fixed 30-second controls for system media surfaces, including lock-screen controls. Its callback SHALL route those controls through the same bounded chapter-seeking actions used by the notification and reader. A `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event SHALL request one corresponding 30-second skip through that same path; other media-button events SHALL retain their existing Media3 handling.

#### Scenario: Lock-screen controls request fixed chapter skips
- **WHEN** audio is active and the lock screen displays the session controls
- **THEN** the backward and forward controls request a 30-second skip within the current chapter

#### Scenario: Bluetooth rewind and fast-forward request fixed chapter skips
- **WHEN** the session receives a `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event from a Bluetooth or other media-button controller
- **THEN** it requests one 30-second backward or forward skip respectively, using the same chapter-boundary behavior

## MODIFIED Requirements

### Requirement: MediaSession skip commands disabled
The service SHALL disable skip commands via `MediaSession.Callback.onConnect()`, returning a `ConnectionResult` with `availablePlayerCommands` excluding `COMMAND_SEEK_TO_NEXT_MEDIA_ITEM` and `COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM`. System UI (notification, lock screen, Bluetooth AVRCP) SHALL NOT show next- or previous-chapter skip buttons. System media surfaces MAY show the fixed backward and forward 30-second controls.

#### Scenario: Lock screen offers fixed skips without chapter navigation
- **WHEN** audio is PLAYING and the lock screen shows media controls
- **THEN** next- and previous-chapter controls are unavailable

### Requirement: Notification with explicit play/pause action
The notification SHALL be built manually with `NotificationCompat.Builder` and `MediaStyle`. The notification SHALL contain explicit play/pause, backward 30-second, and forward 30-second actions implemented with service `PendingIntent`s.

Play/pause SHALL target `ACTION_TOGGLE_PLAYBACK`; both skip actions SHALL call the same bounded chapter-seeking operations used by the reader and `MediaSession`. The service handles this intent in `onStartCommand()`. It handles both skip intents there as well. The compact notification view SHALL show all three actions. Notification is updated on state change (icon swap) and chapter advance (title/text update).

#### Scenario: Notification shows pause during playback
- **WHEN** state is PLAYING
- **THEN** notification shows pause icon and novel title / chapter text
- **AND** the notification shows backward and forward 30-second actions

#### Scenario: Notification shows play during pause
- **WHEN** state is PAUSED
- **THEN** notification shows play icon
- **AND** the notification shows both 30-second skip actions

#### Scenario: Notification skip action stays within the current chapter
- **WHEN** the user taps a backward or forward action in the notification
- **THEN** the service applies the shared 30-second boundary rule and does not select another chapter

#### Scenario: Notification tap toggles playback
- **WHEN** user taps play/pause action in notification
- **THEN** service receives ACTION_TOGGLE_PLAYBACK and toggles player state

## REMOVED Requirements

<!-- archive-guard:removed-scenario-v1 {"requirement":"MediaSession skip commands disabled","scenario":"Lock screen shows no skip buttons"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"MediaSession skip commands disabled","scenario":null,"sentence":"System UI (notification, lock screen, Bluetooth AVRCP) SHALL NOT show skip buttons.","replacement":"System UI (notification, lock screen, Bluetooth AVRCP) SHALL NOT show next- or previous-chapter skip buttons."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Notification with explicit play/pause action","scenario":null,"sentence":"One explicit action: play/pause via `PendingIntent.getService()` targeting `ACTION_TOGGLE_PLAYBACK`.","replacement":"The notification SHALL contain explicit play/pause, backward 30-second, and forward 30-second actions implemented with service `PendingIntent`s."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Notification with explicit play/pause action","scenario":null,"sentence":"`setShowActionsInCompactView(0)` ensures the compact view shows only the play/pause action.","replacement":"The compact notification view SHALL show all three actions."} -->
