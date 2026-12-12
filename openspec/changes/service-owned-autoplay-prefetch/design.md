# Design: Service-owned auto-play prefetch

## Decision

Let `TtsPlaybackService` own a separate `ChapterPrefetcher` for the next direct
link after an accepted auto-advance. Start that work only when the service
confirms the auto-advanced candidate is actually playing. Keep the reader's
existing prefetch call for the chapter it displays, with independent
prefetcher and cancellation generations.

The service follows one link at a time. It passes the playing candidate's
`nextNeighborUrl` to the existing `ChapterPrefetcher.runPipeline`, which uses
`URLHandler` to fetch that chapter and the existing pre-rendered-audio lookup
to confirm its cached audio. It submits no synthesis work. A missing link or
an unavailable/not-ready direct next chapter produces no candidate. The
service then stops at the current chapter's natural end; it does not inspect
later links or skip over the unavailable chapter.

## Service ownership and lifecycle

- `TtsPlaybackService` owns a service-only `ChapterPrefetcher`, created lazily
  when an accepted auto-advance candidate reaches
  `Player.Listener.onIsPlayingChanged(true)`. The callback must still identify
  the current candidate and current chapter. A call to `play()` or `prepare()`
  alone does not start service prefetching.
- The service uses application context, the existing `TtsJobClient` and its
  `AudioCacheManager`. It does not retain a `ReaderFragment`, `Activity`, view,
  or reader-owned prefetcher. It starts one request for the candidate's
  `nextNeighborUrl`, then offers a confirmed candidate through the service's
  existing `setNextChapterCandidate()` acceptance path. Existing cache
  snapshot checks remain authoritative.
- The service owner does not run for the initial manually opened chapter; the
  reader's own prefetch already covers the chapter it displays. Once a
  service-owned candidate actually starts playing, its parsed direct-next link
  starts the following one-ahead request. This keeps the existing reader and
  service requests independent and avoids adding a deeper queue.
- A blank `nextNeighborUrl` does not create an owner or request. If the
  service-owned lookup returns no confirmed candidate, it does not start
  another lookup. A later natural end with no accepted candidate follows the
  existing stop path.
- Every terminal service path invalidates and shuts down the owner before
  calling `stopSelf()`: explicit `stop()`, natural end without an accepted
  candidate, end-of-chapter sleep, timed sleep, player error, loaded-audio
  replacement that stops playback, and any other transition to `STOPPED`.
  `onDestroy()` repeats the release idempotently. This synchronous stop-path
  cleanup is required because a bound reader can delay `onDestroy()` after the
  started service has stopped. A later playback session creates a fresh owner
  only after its own accepted auto-advance begins playing.
- A paused chapter remains an active playback session. Stopped, ended, or
  destroyed playback has no service-owned prefetcher or in-flight request.

## Context changes and cancellation

`ChapterPrefetcher.cancelPrefetch()` is the invalidation boundary. It advances
the existing generation and cancels the active fetch/lookup futures; every
completion still checks that generation before it can deliver a candidate.
The service retains at most the current source URL and its one direct-next URL
while a service-owned generation is active, so a same-chapter seek can start a
fresh generation without refetching the source chapter.

| Context change | Service-owned action | Continue behavior |
| --- | --- | --- |
| Seek or skip within the current chapter | Invalidate the in-flight generation. Keep an already accepted candidate if its cache snapshot is still current. | If the same chapter remains active, there is no accepted candidate, and end-of-chapter sleep is off, start one fresh generation for the same direct-next URL. |
| Skip to the end of the chapter | Invalidate in-flight work. Use only a candidate already confirmed through the existing acceptance path. | If no ready candidate exists, stop at this chapter; do not wait for a lookup or skip ahead. |
| Reader opens another chapter or replaces the current playback/provider | The existing explicit-navigation/candidate-clear path invalidates the service generation and clears its candidate and saved target. A replacement `play()` also invalidates the old context. | The reader's own prefetch remains responsible for its displayed chapter. Service chaining resumes only after a later accepted auto-advance actually starts. |
| User selects another voice/provider | Invalidate and discard the old service-prefetch context before the existing replacement-provider flow proceeds. Do not restart work for the old chapter. | No new voice-selection API or synthesis path is added. |
| End-of-chapter sleep is selected | Invalidate in-flight work and clear any service candidate immediately. | Do not restart. Existing completion policy stops at the end of the current chapter. |
| Playback stops, ends without a ready candidate, errors, or the service is destroyed | Invalidate, shut down, and clear the service owner and its target. | No callback from the old generation may restore a candidate or restart prefetching. |

The reader and service have different `ChapterPrefetcher` instances and
generations. Narrow reader navigation and `onDestroyView()` cleanup to
reader-owned work. The current reader teardown calls
`TtsJobClient.cancelAll()`, which cancels futures tracked by the shared client,
including an in-flight service prefetch lookup. `shutdownOfflineQueue()` has a
different scope: it invalidates queue work, unregisters its connectivity
callback, cancels its scheduled probe, and shuts down its cycle executor. It
does not itself cancel the `ChapterPrefetcher` request or the lookup running on
the client's separate I/O executor. Preserve queue connectivity monitoring
with shared offline-queue ownership: the reader holds a queue lease for its
view, and the service holds one while its service-owned prefetcher exists. Start
the existing queue for the first owner and shut it down only after the last
owner releases it. Do not cancel all singleton client futures when the reader
view closes. This is in-memory lifecycle coordination only; it adds no
persistence or server behavior.

## Inputs and request behavior

- Load `freeWebNovelSynonyms` and `blockedStrings` with
  `SaverLoaderUtils.loadSetFromLocal()` using application context, just as the
  reader does today. The service reads them from their existing local files;
  it does not receive sets through a fragment callback.
- Resolve the notification title from
  `NovelDatabaseHelper.getNovelByUrl(currentChapterUrl)` for the chapter now
  playing. Use that row's title when available and retain the existing
  `Light Novel Reader` fallback. Do not copy the reader's current title into
  the service prefetch request.
- Pass application context to `ChapterPrefetcher`. Its existing
  `tts_config` / `tts_prefetch_wifi_only` check remains in force for the
  service owner as well as the reader owner.
- Preserve the `NextChapterCandidate` source URL, direct chapter URL, parsed
  metadata, neighbor links, and confirmed `AudioCacheManager.CacheSnapshot`.
  Auto-advance continues to require that the candidate belongs to the
  currently playing source and that its exact cache revision is still current.

## Reader and saved-position boundaries

Keep `ReaderFragment`'s prefetch request for its loaded chapter and keep
`offerPrefetchedCandidate()` on the existing service acceptance path. Closing
the reader shuts down its own prefetcher but does not cancel the service's
prefetcher or its in-flight client future. The reader remains on its loaded
URL, content, and navigation state while audio advances. `ReadingPositionRepository`
continues saving the chapter actually heard under its existing contract; this
change does not alter its API or when it is called.

## Spec delta

In the Spec phase, update the existing `exoplayer-playback` requirement covering
auto-advance, prefetch, and reader/service lifetime. Specify that the service
prefetches the direct next link after an accepted auto-advance actually starts,
uses the existing URL fetch and confirmed pre-rendered-audio lookup, stops on a
missing or not-ready direct next chapter, and releases/cancels service-owned
work on context changes and every stop path. Keep the reader's own prefetch,
the saved-position contract, the visible-reader boundary, and the Wi-Fi-only
preference. No other spec or persistence contract needs to change.

## Verification plan

- Add JVM unit coverage against the production service/prefetch seam. Cover
  start-after-actual-playing, one direct-next link only, confirmed cache
  readiness, not-ready stopping without skipping, and generation cancellation
  on seek/skip, replacement chapter/provider, end-of-chapter sleep, stop, and
  destruction. Verify that an old generation cannot deliver a candidate and
  that the reader-owned prefetch remains independent when its view is
  destroyed. Exercise the existing Wi-Fi-only check rather than reproducing
  it in test code.
- Keep verification to JVM unit tests against real production code. Update
  `MIN_EXECUTED_TESTS` in `scripts/server2_result_gate.py` and the README's
  declared `@Test` inventory to the exact count after adding tests (the current
  declared count is 300). Add the auto-play behavior to the README and state
  that real-device behavior is unverified.
- The source-reading test audit found one test that reads a changed production
  file: `app/src/test/java/com/jeannius/lightnovelreader/fragments/ReaderFragmentIntegrationOrderTest.java`,
  which reads `ReaderFragment.java`. It must remain compatible with any source
  reorganization. No source-text test for `TtsPlaybackService.java` or
  `ChapterPrefetcher.java` was found under `app/src/test`.
- Do not run Gradle, tests, an emulator, or adb on this laptop. Nothing is
  compiled during this Design work. The Overlord runs the full JVM suite on
  server2 against the exact implementation commit. Real-device behavior
  remains unverified.

## Corrections to approved artifacts

No correction is needed. The sealed `Proposal/proposal.md` already states that
`ReaderFragment.onDestroyView()` shuts down the reader-owned prefetcher. The
previous correction entry misattributed an `onDestroy()` claim that is not in
the sealed Proposal.
