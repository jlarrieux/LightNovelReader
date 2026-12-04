## ADDED Requirements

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
