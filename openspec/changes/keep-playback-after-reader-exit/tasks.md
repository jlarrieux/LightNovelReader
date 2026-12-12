# Tasks: Keep playback alive after leaving the reader

## Deliverables

- `README.md` (checklist: readme) describe the started playback behavior, cached next-chapter continuation, and the unverified Android service-lifetime limitation.
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` start the in-app playback service before asynchronous cache, download, or binding work.
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java` manage preparation, foreground promotion, playback lifetime, and terminal cleanup.
- `app/src/main/java/com/jeannius/lightnovelreader/tts/PlaybackServiceLifecycle.kt` provide the production lifecycle decision seam called by the reader adapter and service.
- `app/src/test/java/com/jeannius/lightnovelreader/tts/PlaybackServiceLifecycleTest.kt` exercise the production lifecycle seam with JVM tests.
- `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientPrerenderTest.java` Added during Implementation, authorized by the Overlord 2026-12-12 (the existing test calls the changed play API)
- `scripts/server2_result_gate.py` require the updated declared test count.

## Tasks

- [x] Start and promote the service when the user selects the in-app playback provider. Use a preparation action before cache revalidation, downloads, or a delayed service connection; leave external playback selection outside this service path. Reuse an active foreground playback session without replacing its notification.
- [x] Keep preparation and playback lifetime request-scoped. Allow pending Play to complete after `onStop()`, retain `onDestroyView()` cleanup for its matching preparation, consume preparation when verified playback begins, and isolate stale completions. Handle start and foreground-promotion refusals without crashing or falling back to bound-only playback. Clear only the matching preparation on cancellation, failed or rejected cache work, or preparation-notification dismissal. Preserve active playback and accepted cached next-chapter continuation after the reader's last unbind; stop the started service through the existing terminal paths when playback ends without a cached successor, the user stops or dismisses playback, an error occurs, or the sleep timer completes. Preserve destruction of a service that is neither started nor bound.
- [x] Add exactly ten JVM `@Test` cases against the production lifecycle seam: in-app start ordering and external selection; active-session reuse; verified-play preparation consumption; pending Play after `onStop()`; matching `onDestroyView()` cancellation; stale-request isolation; preparation failure and dismissal cleanup; refused-start handling; last-unbind playback with cached next-chapter retention; and terminal stop plus the unstarted-and-unbound case. These tests verify app-side decisions only and cannot establish Android's real service lifetime after the last unbind.
- [x] Raise `MIN_EXECUTED_TESTS` from 281 to 291 and update the README inventory from 281 cases in 23 test files to 291 cases in 24 test files. Document that the Android service-lifetime behavior remains unverified because no device or emulator run is part of this change.

## Corrections to approved artifacts

- Sealed artifact: Proposal/proposal.md
- Incorrect statement: Start the service “as playback begins from the visible reader playback path.”
- Corrected statement: Start and promote the service synchronously when the user selects the in-app playback provider, before cache revalidation, download, or a delayed service connection. This user-action boundary avoids deferring a foreground-service start until asynchronous work may finish after the app backgrounds. A cancellable “Preparing audio” notification can appear while that work runs; opening the provider picker or choosing the external voice app does not start the service. This timing correction preserves the Proposal's goal of keeping active playback alive after the reader unbinds.
