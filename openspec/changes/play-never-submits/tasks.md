# Tasks: Keep Play to pre-rendered audio

## Deliverables

- `README.md` (checklist: readme) describe the play-only pre-rendered audio behavior and the not-ready result
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java` make the play-facing client path lookup-only while preserving ChapterPrefetcher's explicit submission path
- `app/src/main/java/com/jeannius/lightnovelreader/tts/AudioCacheManager.java` provide cache-consistent removal when a stored Play hit cannot complete its future
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` show the not-ready result without a play spinner or provider fallback
- `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientPrerenderTest.java` cover pre-rendered hits, misses, connectivity failures, cancellation boundaries, and no play-side submission or enqueue
- `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientOfflineTest.java` cover offline play returning not-ready without a lookup or queue write
- `app/src/test/java/com/jeannius/lightnovelreader/tts/AudioCacheManagerTest.java` cover stored-entry removal, size accounting, and persisted metadata
- `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueueTest.java` retain coverage for independent queue draining and reconciliation
- `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java` cover the play result handling contract using the existing local source-check test style
- `openspec/changes/play-never-submits/proposal.md` retain the approved play-only scope and capability impact
- `openspec/changes/play-never-submits/design.md` retain the approved lookup-only client and UI design
- `openspec/changes/play-never-submits/tasks.md` track all implementer work and the Overlord-owned emulator check
- `openspec/changes/play-never-submits/specs/tts-job-client/spec.md` remove play miss fall-through and enqueue claims while naming ChapterPrefetcher as the preserved explicit submission caller
- `openspec/changes/play-never-submits/specs/reader-ux/spec.md` specify immediate not-ready behavior for offline and pre-rendered misses
- `openspec/changes/play-never-submits/specs/tts-provider-selection/spec.md` keep not-ready outcomes out of provider fallback
- `openspec/changes/play-never-submits/specs/tts-offline-queue/spec.md` remove play-triggered enqueue claims while naming ChapterPrefetcher as an independent queue producer and preserving queue processing

## Implementation tasks

- [x] Reconcile the four capability deltas with the proposal and design. Remove every current play-path claim that a pre-render miss or connectivity failure submits, polls, or enqueues. In `tts-job-client`, identify ChapterPrefetcher as the caller that retains the explicit `submitJob()` → `pollUntilTerminal()` → `downloadAudio()` path. In `tts-offline-queue`, identify ChapterPrefetcher as an independent queue producer and retain its offline and connection-failure enqueue behavior, queue draining, reconciliation, reconnect behavior, and existing queued entries. Keep the `chapter-prefetch` spec untouched.
- [x] Replace the play-facing `TtsJobClient.submitAndPoll()` path with a pre-render-only entry point. Return a typed not-ready result immediately when offline and for every pre-render miss or lookup connectivity failure. Preserve streamed hit caching and cancellation cleanup. Remove the play-only on-demand fall-through and offline-enqueue helpers when no callers remain. Keep `submitJob()`, polling, downloading, and the queue behavior required by ChapterPrefetcher and the offline queue.
- [x] Add a cache-consistent `AudioCacheManager` removal operation for a pre-rendered file that was stored but whose Play future did not complete. Under the cache metadata lock, remove the matching tracked or orphan entry, delete the stored file, adjust `totalSize` exactly once, and persist metadata so in-memory state, file state, and metadata agree.
- [x] Update `ReaderFragment` to keep cache-first playback, use the pre-render-only entry point on a cache miss, show exactly "not ready yet" for its typed result, and avoid a spinner or provider-fallback prompt for offline and miss outcomes. Preserve handling for unrelated errors and independently produced queue states.
- [x] Update the local mock-server and cache tests to cover cached and pre-rendered hits; each miss reason with no job POST, status polling, or queue write; offline play with no lookup or queue write; lookup connectivity failure with no enqueue; and cancellation cleanup. Cover both cancellation boundaries in `TtsJobClientPrerenderTest`: cancellation after the response copy completes but before cache commit leaves no stored entry; when cache commit succeeds before cancellation wins the race with future completion, the client removes that stored entry through the cache-consistent operation. Verify removal updates the cache file, tracked/orphan entries, `totalSize`, and persisted metadata without disturbing other entries. Keep the explicit ChapterPrefetcher submission/enqueue behavior and existing queue drain/reconciliation coverage intact. Add focused source-check assertions for the ReaderFragment not-ready handling. Do not contact the configured live server or any database.
- [x] Update the README play description to state that Play uses cached or pre-rendered audio and reports "not ready yet" when audio is unavailable, without submitting chapter text for synthesis.
- [x] Run only focused Gradle unit tests: `./gradlew :app:testDebugUnitTest --tests 'com.jeannius.lightnovelreader.tts.TtsJobClientPrerenderTest' --tests 'com.jeannius.lightnovelreader.tts.TtsJobClientOfflineTest' --tests 'com.jeannius.lightnovelreader.tts.AudioCacheManagerTest' --tests 'com.jeannius.lightnovelreader.tts.TtsOfflineQueueTest' --tests 'com.jeannius.lightnovelreader.fragments.ReaderFragmentIntegrationOrderTest'`. Do not run an emulator, build or install an APK, or touch a device.

## Corrections to approved artifacts

- Sealed artifact: Design/design.md
  Incorrect statement: A hit retains the existing cache-store and future-completion behavior.
  Corrected statement: An uncancelled successful hit retains the existing cache-store and future-completion behavior; for an in-flight hit, cache storage and successful future completion are serialized with cancellation, cancellation that wins before that boundary prevents a cache write, and if cache storage succeeds without future completion the client removes the stored entry through a cache-consistent operation before returning.

## Emulator verification ownership (Overlord-only)

- [x] Overlord-run verification: PASS, performed by the Overlord on Medium_Phone_API_35 (emulator-5556); this change has no phone check. Evidence: /home/jeannius/.talaria/overlord-runs/lnr-t006a-notready-20261204/verify-1/
