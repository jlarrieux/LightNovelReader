# Tasks: Saved reading position follows auto-play

## Implementation tasks

- [x] Add an application-scoped `ReadingPositionRepository` that writes the existing local reading-position records and invokes the existing asynchronous `ReadingPositionSyncClient`; route the reader's normal content-load save through the same repository so both paths retain one set of position semantics, including existing optional backup behavior without requiring an Activity or prompting from playback.
- [x] Connect the accepted auto-advance candidate to the repository from `TtsPlaybackService` only after the matching chapter reports that it is actually playing; invoke the write once, contain persistence failures so playback continues, and leave reader content and navigation unchanged. A failed server sync is logged and dropped after its one asynchronous attempt, without retry, playback delay, or new UI.
- [x] Add JVM regression coverage through the real service and prefetch seams: verify that prefetch, preparation, and a `play()` request do not move the position; verify that the current page's direct next link is the only candidate source, an unavailable chapter produces no candidate or skip ahead, and the saved position never moves past the last chapter that started; verify that a started accepted candidate writes once after the reader fragment unbinds; and verify that a persistence failure leaves playback running and an asynchronous server-sync failure is dropped after one request without retry. Keep the existing prerender snapshot/revalidation coverage intact.
- [x] Update the README with the saved-position behavior, the rotation caveat while the screen remains on its loaded chapter, best-effort sync failure behavior, and the unverified real-device status; update the server2 result gate and README test inventory to 292 declared tests in 24 files.

## Deliverables

- `openspec/changes/reading-position-follows-autoplay/proposal.md` describe the approved user-visible boundary
- `openspec/changes/reading-position-follows-autoplay/design.md` define the repository and playback-start write flow
- `openspec/changes/reading-position-follows-autoplay/specs/exoplayer-playback/spec.md` amend only the existing handoff and reader-position requirement
- `openspec/changes/reading-position-follows-autoplay/tasks.md` track implementation work and exact owned paths
- `README.md` (checklist: readme) describe shipped behavior and verification limits
- `app/src/main/java/com/jeannius/lightnovelreader/sync/ReadingPositionRepository.java` own shared local and server position updates
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` use the shared repository for reader loads without following audio on screen
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java` persist only when an accepted candidate actually starts
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterAutoAdvancePolicyTest.java` cover playback-start timing and the last-started-chapter boundary
- `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java` update the source-order assertion for the shared position repository and retain playback-helper coverage after the removed backup helper; Overlord-authorized addition
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java` assert an unavailable direct next chapter delivers no candidate
- `scripts/server2_result_gate.py` require the declared JVM test inventory

## Verification boundaries

Do not run Gradle, unit tests, an emulator, or adb on the laptop. The implementation must include the JVM regression coverage and source-review the existing `TtsJobClientPrerenderTest` compatibility surface; the Overlord runs the full suite on server2 from the exact implementation commit. No task requires device or emulator behavior to be verified. Real-device behavior remains unverified and must be described that way in the README and handoff.
