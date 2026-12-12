# Change Spec Delta

## MODIFIED Requirements

### Requirement: TtsPlaybackService as foreground bound service
`TtsPlaybackService` SHALL extend `Service` directly (not `MediaSessionService` or `MediaBrowserService`). ReaderFragment binds via `bindService()` / `ServiceConnection`. The service creates an `ExoPlayer` instance and `MediaSession` in `onCreate()` and releases both in `onDestroy()`.

When the user selects the in-app playback provider, `ReaderFragment` SHALL start `TtsPlaybackService` with a preparation action before cache revalidation, audio download, or waiting for a delayed service connection. The service SHALL immediately enter the started and foreground states with a cancellable “Preparing audio” notification. If playback is already active, preparation SHALL reuse that started foreground session without replacing its playback notification. When `play()` accepts a verified local audio cache entry, it SHALL consume the pending preparation and begin playback in the same started session. The service SHALL continue the active playback session and retain any accepted cached next-chapter candidate independently of the reader's binding. A transition to `STOPPED` SHALL remove the foreground notification and call `stopSelf()` to end the started lifetime.

Pending Play SHALL remain eligible to complete after the reader reaches `onStop()`; returning to the reader SHALL NOT be required for cache revalidation, download completion, or delayed service binding to deliver that request. Existing `onDestroyView()` cleanup SHALL continue to cancel reader-owned pending work and its matching preparation, without stopping playback that has already begun. A request identity SHALL prevent stale completion or cancellation from clearing a newer preparation or active playback. Cache/download failure, explicit cancellation, preparation-notification dismissal, or a rejected/missing cache entry SHALL clear the matching preparation, foreground notification, and started lifetime. Once a verified chapter is accepted, natural completion without an accepted cached next chapter, explicit Stop, notification dismissal, player error, and sleep-timer completion SHALL use the terminal stop path; a failed next-chapter handoff SHALL end the session.

The client-side service-start call and service-side foreground promotion SHALL handle `ForegroundServiceStartNotAllowedException` and `SecurityException` without crashing. On refusal, the pending Play SHALL be dropped, any preparation state acquired SHALL be cleared, and playback SHALL NOT fall back to a bound-only service. The refusal SHALL be logged; if the reader remains attached, it SHALL show brief feedback asking the user to return and press Play again.

#### Scenario: Service created on first bind
- **WHEN** ReaderFragment calls `bindService()` with `BIND_AUTO_CREATE`
- **THEN** the service is created, ExoPlayer and MediaSession are initialized

#### Scenario: Service destroyed when no clients and not foreground
- **WHEN** the last client unbinds and the service is neither in foreground state nor in started state
- **THEN** the service is destroyed, ExoPlayer and MediaSession are released

#### Scenario: In-app Play prepares the started foreground service before asynchronous work
- **WHEN** the user selects the in-app playback provider
- **THEN** ReaderFragment starts TtsPlaybackService with its preparation action before cache revalidation, download, or delayed service connection
- **AND** the service enters the started and foreground states with a cancellable “Preparing audio” notification
- **AND** accepting a verified cached chapter consumes that preparation and begins playback in the same started session

#### Scenario: Pending Play remains eligible after the reader reaches onStop
- **WHEN** a Play request is pending and the reader reaches `onStop()` while its view remains alive
- **AND** cache revalidation, audio download, or delayed service binding completes afterward
- **THEN** the request remains eligible to begin playback without another Play action or the reader becoming visible again

#### Scenario: Playing service survives the reader's last unbind
- **WHEN** the service is `PLAYING` or `BUFFERING` in its started foreground session
- **AND** `ReaderFragment` removes its final binding when the reader view is destroyed
- **THEN** the service remains started and foreground, and current playback continues with its position advancing
- **AND** an accepted cached next-chapter candidate remains available for the existing natural auto-advance after unbinding
- **AND** when the chapter ends without an accepted cached next-chapter candidate, the service transitions to `STOPPED`, removes the foreground notification, and calls `stopSelf()`

#### Scenario: Refused foreground start drops Play visibly and safely
- **WHEN** Android refuses the service start or foreground promotion for the preparation request
- **THEN** the app does not crash and does not start playback through a bound-only service
- **AND** the matching preparation state, foreground notification, and started lifetime are cleared
- **AND** the refusal is logged and brief retry guidance is shown if the reader remains attached

#### Scenario: Preparation failure or cancellation ends only its matching pending lifetime
- **WHEN** cache/download work fails, the pending Play is cancelled, its preparation notification is dismissed, or the cache entry is rejected or missing
- **THEN** the matching preparation notification and started lifetime are cleared
- **AND** an unrelated newer preparation or active playback session remains unaffected

## Corrections to approved artifacts

- Sealed artifact: Proposal/proposal.md
  Incorrect statement: Start the service “as playback begins from the visible
  reader playback path.”
  Corrected statement: Start and promote the service synchronously when the
  user selects the in-app playback provider, before cache revalidation,
  download, or a delayed service connection. This user-action boundary avoids
  deferring a foreground-service start until asynchronous work may finish after
  the app backgrounds. A cancellable “Preparing audio” notification can appear
  while that work runs; opening the provider picker or choosing the external
  voice app does not start the service. This timing correction preserves the
  Proposal's goal of keeping active playback alive after the reader unbinds.

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"TtsPlaybackService as foreground bound service","scenario":"Service destroyed when no clients and not foreground","sentence":"- **WHEN** the last client unbinds and the service is not in foreground state","replacement":"- **WHEN** the last client unbinds and the service is neither in foreground state nor in started state"} -->
