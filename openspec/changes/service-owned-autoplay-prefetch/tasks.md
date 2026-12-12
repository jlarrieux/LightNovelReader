# Tasks: Service-owned auto-play prefetch

## Implementation tasks

- [ ] Add service-owned one-chapter continuation in `TtsPlaybackService`: create or reuse its own `ChapterPrefetcher` only after an accepted auto-advance candidate is confirmed as the current chapter and actually playing; prefetch only that candidate's direct `nextNeighborUrl`; offer only the existing pipeline's cache-snapshot-confirmed candidate through the service acceptance path. Use the existing URL fetch and pre-rendered-audio lookup, submit no synthesis work, and create no owner when the direct next link is blank. A failed or not-ready lookup yields no candidate and schedules no retry or later-link lookup; keep the queue at one chapter and add no progress view. Preserve the reader's independent prefetch. Load synonyms and blocklist from the existing application-local preference files and resolve the notification title from the playing chapter's existing database row with the current fallback.
- [ ] Bind service-prefetch cancellation and ownership to playback context: invalidate in-flight work through the existing generation boundary on seek or within-chapter skip, explicit chapter/provider replacement, voice/provider selection, and end-of-chapter sleep; do not wait for an unfinished lookup at skip-to-end. Shut down the service owner and release its offline-queue lease before every transition to stopped playback and repeat release safely in `onDestroy()`. Do not let a paused active session or reader-view destruction stop service-owned work.
- [ ] Add shared offline-queue leases for the reader view and service owner. Start the existing queue for the first lease and shut it down after the last lease is released. Make `ReaderFragment` release only its own prefetcher and lease on view destruction; do not cancel all `TtsJobClient` futures or shut down the shared queue while the service still owns a lease. Keep explicit navigation and candidate invalidation scoped to the existing playback and prefetch cancellation paths.
- [ ] Add JVM regression coverage against the production service, prefetcher, and queue-ownership paths. Cover start only after the matching accepted candidate actually plays; one direct-next link and confirmed current cache snapshot; first-not-ready stopping without skipping or synthesis; generation invalidation and late-completion rejection for seek/skip, chapter or provider replacement, end-of-chapter sleep, stop/error, and destruction; reader teardown while service work remains active; first-owner/last-owner offline-queue lifecycle; and the existing Wi-Fi-only preference. Preserve `ReadingPositionRepository` behavior so the saved position follows only the chapter actually heard, and preserve the visible-reader boundary. Keep source-sensitive reader checks compatible with the implementation.
- [ ] Update the README with service-owned chapter-by-chapter auto-play, the unchanged visible-reader and saved-position behavior, and the statement that real-device behavior is unverified. Count the final declared JVM `@Test` methods statically, set `MIN_EXECUTED_TESTS` to that exact count, and update the README inventory count while leaving server2 test exclusions unchanged.

## Deliverables

- `openspec/changes/service-owned-autoplay-prefetch/tasks.md` track implementation work and exact owned paths
- `README.md` (checklist: readme) describe shipped service-owned auto-play behavior, preserved reader and saved-position boundaries, test inventory, and unverified real-device behavior
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java` own lazy service prefetch, playback-context invalidation, and terminal release
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java` provide shared first-owner/last-owner offline-queue lease behavior
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` retain reader-owned prefetch while releasing only its own queue lease and work
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterAutoAdvancePolicyTest.java` cover service-owned continuation and its playback lifecycle through the production service
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java` cover existing prefetch generation, cache readiness, cancellation, and Wi-Fi-only behavior used by the service owner
- `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientOfflineTest.java` cover shared offline-queue lease lifecycle
- `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java` preserve source-sensitive reader behavior while checking reader teardown ownership
- `scripts/server2_result_gate.py` require the final declared JVM test inventory

## Verification boundaries

Use JVM unit tests against the real production seam only. Do not run Gradle, unit tests, an emulator, or adb on this laptop; nothing is compiled during implementation here. The Overlord runs the full suite on server2 against the exact implementation commit. No task requires device or emulator verification. State plainly in the README and handoff that real-device behavior is unverified.

The source-text test audit searched `app/src/test` for references to `TtsPlaybackService.java`, `ChapterPrefetcher.java`, and `ReaderFragment.java`. `ReaderFragmentIntegrationOrderTest` reads `ReaderFragment.java`; no source-text test referring to the other two production files was found. Keep that reader test in scope if the reader implementation is reorganized.
