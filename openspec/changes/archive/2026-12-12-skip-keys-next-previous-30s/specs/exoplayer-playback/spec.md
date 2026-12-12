## MODIFIED Requirements

### Requirement: MediaSession fixed-skip controls and media-button events
The `MediaSession` SHALL expose backward and forward fixed 30-second controls for system media surfaces, including lock-screen controls. Its callback SHALL route those controls through the same bounded chapter-seeking actions used by the notification and reader. A `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event SHALL request one corresponding 30-second skip through that same path, and a `KEYCODE_MEDIA_PREVIOUS` or `KEYCODE_MEDIA_NEXT` key-down event SHALL request one corresponding backward or forward skip respectively through that same path; other media-button events SHALL retain their existing Media3 handling. The callback SHALL issue a skip only on the initial `ACTION_DOWN` (`repeatCount == 0`) and SHALL consume key-up or repeated key-down events for those four keys without another skip. These events SHALL retain the existing current-chapter boundary behavior and SHALL NOT select or auto-play another chapter.

#### Scenario: Lock-screen controls request fixed chapter skips
- **WHEN** audio is active and the lock screen displays the session controls
- **THEN** the backward and forward controls request a 30-second skip within the current chapter

#### Scenario: Bluetooth rewind and fast-forward request fixed chapter skips
- **WHEN** the session receives a `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event from a Bluetooth or other media-button controller
- **THEN** it requests one 30-second backward or forward skip respectively, using the same chapter-boundary behavior

#### Scenario: Headphone and physical car next/previous keys request fixed chapter skips
- **WHEN** the session receives `KEYCODE_MEDIA_NEXT` or `KEYCODE_MEDIA_PREVIOUS` as a media-button key event from headphones, Bluetooth, or a physical car control
- **THEN** an initial key-down requests one 30-second forward or backward skip respectively through the same bounded path, within the current chapter
- **AND** reaching the chapter end follows the existing skip-to-end behavior and does not select or auto-play another chapter

#### Scenario: Repeated next/previous key events do not repeat a skip
- **WHEN** the session receives a key-up or repeated key-down event for `KEYCODE_MEDIA_NEXT` or `KEYCODE_MEDIA_PREVIOUS`
- **THEN** it consumes the event without issuing another skip

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"MediaSession fixed-skip controls and media-button events","scenario":null,"sentence":"A `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event SHALL request one corresponding 30-second skip through that same path; other media-button events SHALL retain their existing Media3 handling.","replacement":"A `KEYCODE_MEDIA_REWIND` or `KEYCODE_MEDIA_FAST_FORWARD` key-down event SHALL request one corresponding 30-second skip through that same path, and a `KEYCODE_MEDIA_PREVIOUS` or `KEYCODE_MEDIA_NEXT` key-down event SHALL request one corresponding backward or forward skip respectively through that same path; other media-button events SHALL retain their existing Media3 handling."} -->
