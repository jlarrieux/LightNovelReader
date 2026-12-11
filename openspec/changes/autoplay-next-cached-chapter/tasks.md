# Tasks: Auto-play the next cached chapter

## Tasks

- [x] 1. Carry one confirmed cached-audio revision from prefetch to the reader.
  Extend the existing `TtsJobClient` cache and prerender lookup paths to return
  the exact `AudioCacheManager.CacheSnapshot` they confirmed while preserving
  existing callers. Have `ChapterPrefetcher` produce one immutable candidate
  containing the source and next chapter URLs, the precomputed cache key and
  confirmed snapshot, the next chapter's parsed title and neighbor links, and
  the next item's notification metadata. Keep prefetch on the existing cache
  and already-rendered-audio GET path; do not submit chapter text for synthesis
  or add work at chapter end. If no current local audio revision is confirmed,
  deliver no candidate and preserve the existing stop behavior.

- [x] 2. Wire reader ownership and natural completion through the service.
  Add a JVM-testable reader handoff state object and use it from
  `ReaderFragment` to bind candidate delivery to the current load generation
  and source/next URL pair. Discard stale results, retain at most one candidate
  while service binding is pending, clear accepted candidates on a new reader
  load or explicit navigation, discard fragment-held candidates when the view
  is destroyed, and leave service-owned candidates intact on unbind or app
  backgrounding. The service must reject a candidate whose captured snapshot
  is already stale, then use an atomic cache operation that marks the supplied
  snapshot loaded only if its key, file, size, modification time, and revision
  token still match under the cache lock. At natural `STATE_ENDED`, preserve
  the existing end-of-chapter sleep precedence without consuming the
  candidate, then advance only for a matching source and successfully claimed
  snapshot. A source mismatch stops the ended item without consuming a
  candidate intended for another still-loaded reader source. On success,
  release the old loaded key, update the playing URL/key, notification
  metadata, one-chapter pointers, and existing listener/progress callbacks,
  then retain loaded-file protection for the new item. Call the designed
  reading-position-advanced seam only after a successful advance and keep its
  default behavior a no-op. A missing or replaced snapshot must clear the
  candidate and stop without using a replacement. Keep the reader screen and
  saved/synced reading position on the last chapter loaded by the reader. Keep
  forward-skip-to-end on its existing stop path, without auto-advance. Do not
  persist candidates across service recreation or process death.

- [x] 3. Add JVM regression coverage and align the server2 result gate.
  Cover exact-snapshot claims and loaded-file protection, prefetch candidate
  creation and invalidation, reader-generation and pending-delivery behavior,
  natural-end sleep/source decisions, cache disappearance or same-key
  replacement, playback metadata and callbacks, and the forward-skip boundary.
  Recount declared app unit-test `@Test` methods after adding tests and set
  `MIN_EXECUTED_TESTS` to that exact count. Verification for this change is
  limited to JVM unit tests; the full suite is run by the Overlord on server2.

- [x] 4. Document the shipped behavior in the README.
  Describe one-chapter cached-audio auto-advance and the reader-position
  boundary without suggesting playlist behavior or synthesis submission.

## Deliverables

- `openspec/changes/autoplay-next-cached-chapter/design.md` record the approved handoff and lifecycle decisions
- `openspec/changes/autoplay-next-cached-chapter/specs/exoplayer-playback/spec.md` add only the missing service handoff requirements
- `openspec/changes/autoplay-next-cached-chapter/tasks.md` track implementation work and exact owned paths
- `README.md` (checklist: readme) describe the shipped behavior
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java` hand off only current-load candidates
- `app/src/main/java/com/jeannius/lightnovelreader/tts/AudioCacheManager.java` atomically claim the confirmed cache revision
- `app/src/main/java/com/jeannius/lightnovelreader/tts/ChapterAutoAdvancePolicy.java` keep natural completion distinct from skip-to-end
- `app/src/main/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcher.java` produce a candidate only after existing prefetch confirms audio
- `app/src/main/java/com/jeannius/lightnovelreader/tts/NextChapterCandidate.java` carry immutable chapter, cache, and notification metadata
- `app/src/main/java/com/jeannius/lightnovelreader/tts/ReaderChapterHandoff.java` bind pending delivery to the current reader load
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java` return the revision confirmed by existing audio lookups
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java` advance only on eligible natural completion
- `app/src/test/java/com/jeannius/lightnovelreader/tts/AudioCacheManagerTest.java` cover exact revision claims and loaded protection
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterAutoAdvancePolicyTest.java` cover sleep precedence and natural-end eligibility
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java` cover candidate production and stale prefetch results
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ReaderChapterHandoffTest.java` cover load generations and pending service delivery
- `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientPrerenderTest.java` cover snapshot-bearing cache and prerender results
- `scripts/server2_result_gate.py` set the minimum executed count to the declared JVM test count

## Corrections to approved artifacts

### `Proposal/proposal.md`

- **Sealed artifact:** `Proposal/proposal.md`
- **Incorrect statement:** The expected impact says the declared app `@Test`
  count is currently 257.
- **Corrected statement:** Implementation regression coverage leaves 277
  declared app `@Test` methods, and `MIN_EXECUTED_TESTS` is 277. The source
  inventory and server2 result gate now agree on 277.

### `Design/design.md`

- **Sealed artifact:** `Design/design.md`
- **Incorrect statement:** The verification plan says to raise the server2
  result gate from 257 to the final declared test count.
- **Corrected statement:** The final declared app `@Test` count and
  `MIN_EXECUTED_TESTS` are both 277. The implementation supersedes the
  drafting-time count of 257.

## Verification

Do not run Gradle, tests, an emulator, or adb on the laptop. The reviewed source
inventory contains 277 declared app unit-test methods, and
`scripts/server2_result_gate.py` requires 277 executed, non-skipped tests.
Server2 run `6c096e42-b52b-4fc4-a6fb-3d45ad3d5a0f` on
`ebc0d6ffc84683a790f4c0306278ffadc4cb80d3` failed in javac before any tests
ran because `TtsJobClientPrerenderTest` passed a byte array to a String-only
audio-response helper. Commit `9181c1cb3a5e717f3e425c1977f442d48e6e72e8`
corrects that call. Server2 run `bdb12a36-4928-43bc-9e50-134ac06ae307` on
`dacc511b78dca959c3d32961b67de2049e8219c4` compiled and ran all 277 tests:
276 passed and `ReaderChapterHandoffTest.acceptsOnlyTheCurrentGenerationAndSourcePair`
failed because its candidate helper requested the same TemporaryFolder name
twice. The helper now creates a unique candidate directory, with a separate
cache and metadata file for each call. Static inspection of the other added
test helpers found no repeated fixed TemporaryFolder directory requests within
one test. No passing suite result is available yet; the Overlord runs the full
JVM unit suite on server2 from the updated implementation commit.
