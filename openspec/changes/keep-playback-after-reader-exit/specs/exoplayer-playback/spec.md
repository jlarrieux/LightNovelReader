# Change Spec Delta

## MODIFIED Requirements

### Requirement: TtsPlaybackService as foreground bound service
`TtsPlaybackService` SHALL extend `Service` directly (not `MediaSessionService` or `MediaBrowserService`). ReaderFragment binds via `bindService()` / `ServiceConnection`. The service creates an `ExoPlayer` instance and `MediaSession` in `onCreate()` and releases both in `onDestroy()`.

When `play()` accepts a verified local audio cache entry, the service SHALL enter the started state before playback begins and remain started for that playback session, including while paused, until it transitions to `STOPPED`. The service SHALL continue the active playback session and retain any accepted cached next-chapter candidate independently of the reader's binding. A transition to `STOPPED` SHALL remove the foreground notification and call `stopSelf()` to end the started lifetime.

#### Scenario: Service created on first bind
- **WHEN** ReaderFragment calls `bindService()` with `BIND_AUTO_CREATE`
- **THEN** the service is created, ExoPlayer and MediaSession are initialized

#### Scenario: Service destroyed when no clients and not foreground
- **WHEN** the last client unbinds and the service is neither in foreground state nor in started state
- **THEN** the service is destroyed, ExoPlayer and MediaSession are released

#### Scenario: Playing service survives the reader's last unbind
- **WHEN** the service is `PLAYING` or `BUFFERING` after accepting a verified cached chapter
- **AND** `ReaderFragment` removes its final binding when the reader view is destroyed
- **THEN** the service remains started and foreground, and current playback continues with its position advancing
- **AND** an accepted cached next-chapter candidate remains available for the existing natural auto-advance after unbinding
- **AND** when the chapter ends without an accepted cached next-chapter candidate, the service transitions to `STOPPED`, removes the foreground notification, and calls `stopSelf()`

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"TtsPlaybackService as foreground bound service","scenario":"Service destroyed when no clients and not foreground","sentence":"- **WHEN** the last client unbinds and the service is not in foreground state","replacement":"- **WHEN** the last client unbinds and the service is neither in foreground state nor in started state"} -->
