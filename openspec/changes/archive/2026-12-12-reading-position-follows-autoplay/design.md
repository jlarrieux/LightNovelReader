# Design: Saved reading position follows auto-play

## Decision

Persist the next chapter's reading position from an application-scoped writer
when the service reports that the accepted auto-advance chapter is actually
playing. Keep the existing one-chapter cached-prefetch and candidate-acceptance
rules. The service remains responsible for playback; a shared position writer
owns the existing local position records and the existing server sync call.
Neither operation depends on a live `ReaderFragment`.

Auto-play does not navigate the reader or replace its loaded URL, text, or
navigation state. The saved position can therefore be ahead of the displayed
chapter until the reader view follows playback in a later change.

## Source findings

- The archived Design for `2026-12-11-autoplay-next-cached-chapter` describes
  `TtsPlaybackService.onReadingPositionAdvanced(candidate)` as a no-op and
  explicitly leaves local and server position writes disconnected. The current
  `exoplayer-playback` requirement repeats that behavior and must be replaced
  by a MODIFIED requirement in this change's delta.
- `ReaderFragment` stores the loaded chapter in `currentLinkFileName`, the
  neighboring links in their existing local files, the title-to-URL map in
  `novelMapFileName`, and the novel URL/current-chapter/read-time in
  `NovelDatabaseHelper`. Its content-load path sends the same chapter and
  neighbors through `ReadingPositionSyncClient.syncPosition()`.
- `NextChapterCandidate` already carries the next chapter URL, parsed title,
  previous and next neighbor URLs, and the confirmed cache snapshot. No
  prefetch metadata or cache API change is needed.
- `ReaderFragment` starts prefetch only for the loaded chapter's own non-empty
  `nextLink`. `ChapterPrefetcher` handles that one link and delivers a
  candidate only when parsing and its exact cached-audio lookup succeed. A
  missing link, parser failure, or not-ready/missing audio produces no
  candidate; the service stops at the current chapter when it ends. It does
  not follow the candidate's next-neighbor link or skip over the unavailable
  chapter.
- `TtsPlaybackService.advanceToCandidate()` currently calls the existing
  position seam directly after `player.play()`. That call can precede actual
  playback while ExoPlayer is still buffering. To match the requested
  start-point, keep the accepted candidate pending and invoke the seam once
  from the `onIsPlayingChanged(true)` callback for that same current chapter.
  Clear the pending write if setup fails or playback stops before starting.

## Auto-advance and persistence flow

1. `ReaderFragment` continues to request prefetch only for the current
   chapter's direct next link. Prefetch never writes a position.
2. On natural completion, `TtsPlaybackService` applies the existing sleep,
   source-match, and exact-cache-snapshot checks. A missing or not-ready next
   chapter has no accepted candidate, so playback stops and the position stays
   on the last chapter that actually started.
3. When the existing path accepts a candidate, the service installs that
   chapter's media and starts playback, but does not write the position merely
   because `play()` was called. On the matching actual-playing callback, it
   consumes the pending candidate once and calls
   `onReadingPositionAdvanced(candidate)`.
4. The service's production hook delegates to an application-context
   `ReadingPositionRepository`. The repository writes the existing current
   chapter, previous/next link, legacy title-to-URL map, and novel database
   fields, then calls the existing `ReadingPositionSyncClient` with the parsed
   chapter title and neighbor links. It may use `TtsServerConfig` and
   `NovelUrlExtractor` as the reader path already does. The reader path should
   use the same repository so both entry points preserve one local-position
   implementation. Keep the existing optional cloud-backup behavior on the
   database write, without requiring an Activity or displaying a prompt from
   the service.
5. The repository and service contain persistence failures at the boundary and
   log them; they do not propagate an exception into the playback callback.
   `ReadingPositionSyncClient` already enqueues HTTP work asynchronously. A
   failed/offline attempt is logged and dropped once, without retry or new
   user-facing UI. A later successful reader load or auto-advance makes its
   normal position-sync attempt; until then, the server may lag while the
   locally saved position remains advanced.

An end-of-chapter sleep, forward-skip-to-end, source mismatch, stale/missing
cache revision, failed player setup, or candidate that never reaches actual
playing must not invoke the persistence hook. These remain distinct from a
successful natural auto-advance.

## Reader display boundary

Keep `ReaderFragment.currentLink`, its URL field, rendered chapter content,
previous/next in-memory navigation fields, and reader-load generation tied to
the content it loaded. The service callback updates saved state only; it does
not ask the fragment to load or display the candidate. Until the screen follows
playback too, rotating the phone may show the old chapter while the saved place
is ahead.

## Spec delta

Modify only the existing `Handoff lifetime and reader-position boundary`
requirement in `specs/exoplayer-playback/spec.md`. Preserve its existing
candidate invalidation, service ownership, background playback, and
process-recreation clauses. Replace the prohibition on local saved-position
and sync updates with the rule that the accepted next chapter updates the
existing local reading-position records and server sync exactly once when that
chapter actually starts playing. Keep the reader URL/content/navigation
unchanged. Add scenarios for (a) no next link or a missing/not-ready direct
next chapter, (b) prefetch or `play()` without actual playback, (c) actual
playback after the fragment unbinds, and (d) sync failure while playback
continues.

## Verification plan

- Extend the existing `ChapterAutoAdvancePolicyTest` service-path coverage to
  assert that the production callback is not consumed at prefetch or at the
  `player.play()` request, is consumed once when the accepted candidate
  actually enters playing, and is not consumed when the following direct
  chapter is unavailable. The final recorded position must equal the last
  chapter that actually started, never a later chapter that was only linked or
  prefetched. Use the actual `TtsPlaybackService` completion/listener path and
  its position-writer seam, not a copied policy implementation.
- Extend the existing `ChapterPrefetcherTest` missing-audio case to assert
  that an unavailable direct next chapter does not deliver a candidate.
  Preserve `prefetchDeliversTheConfirmedSnapshotAndChapterMetadata` and the
  existing `TtsJobClientPrerenderTest` snapshot/revalidation coverage; this
  design does not change their cache API.
- The new service-path test adds one `@Test`: update
  `MIN_EXECUTED_TESTS` in `scripts/server2_result_gate.py` and the README's
  declared inventory from 291 to 292, keeping the existing 24-file count.
- Update the README's auto-advance behavior and record that real-device
  behavior remains unverified. JVM unit tests are the only planned tests. Do
  not run Gradle, tests, an emulator, or adb on this laptop; the Overlord will
  run the full JVM suite on server2 against the exact implementation commit.
  Nothing has been compiled as part of this Design work.

## Expected implementation files

- `app/src/main/java/com/jeannius/lightnovelreader/sync/ReadingPositionRepository.java`
- `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java`
- `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java`
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterAutoAdvancePolicyTest.java`
- `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java`
- `scripts/server2_result_gate.py`
- `README.md`
