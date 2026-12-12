# Proposal: Keep auto-play prefetching beyond the reader lifetime

## Why

`ReaderFragment` currently starts a one-chapter-ahead prefetch for the chapter
it displays. When audio auto-advances, `TtsPlaybackService` plays the accepted
candidate but does not prefetch that chapter's direct next link. If the reader
has been closed, its prefetcher has also been shut down, so auto-play can stop
after one chapter beyond the last chapter the reader loaded. This interrupts
screen-off listening even when later chapters have ready pre-rendered audio.

## Proposed change

Give `TtsPlaybackService` a prefetch owner that lives independently of
`ReaderFragment`. When the accepted auto-advance candidate actually reports
that it is playing, that owner requests a one-ahead prefetch for the chapter's
own direct next link and gives any ready candidate to the service's existing
candidate-acceptance path. Keep the reader's existing prefetch call for the
chapter it displays.

Use the existing `URLHandler` chapter fetch and `ChapterPrefetcher` cached
audio lookup/revalidation pipeline. Do not submit synthesis work. Keep the
service owner scoped to active playback: create it for the service playback
lifetime, cancel its in-flight work when playback context changes or ends, and
release it on stop paths and `onDestroy()`. It must not continue when playback
is stopped, has ended, or has no direct next candidate.

The service must obtain the same inputs that the reader supplies today from
their existing persisted sources: load the `freeWebNovelSynonyms` and
`blockedStrings` sets through `SaverLoaderUtils` using application context,
and resolve the novel notification title through the existing
`NovelDatabaseHelper` record for the current chapter URL. Preserve the
existing generic notification-title fallback. `ChapterPrefetcher` continues
to enforce the `tts_config` Wi-Fi-only setting.

## Behavior boundaries

- Prefetch only the direct next link belonging to the chapter now playing.
  Keep at most one chapter ahead; do not search later links or skip a chapter
  whose direct next chapter is missing or not ready.
- Preserve the existing `ReadingPositionRepository` contract: the saved
  position follows the chapter actually heard, and a visible reader does not
  turn pages or replace its loaded content as playback advances.
- Continue to cancel work through the existing `ChapterPrefetcher` generation
  counter when the user skips or seeks, changes voice, opens another chapter,
  or selects end-of-chapter sleep. A cancelled generation cannot deliver a
  stale candidate; Design will specify when an active chapter starts a fresh
  generation after its playback context changes. Stop paths must invalidate
  in-flight work.
- Keep the reader's one-ahead prefetch independent from the service's
  one-ahead prefetch. Destroying the reader must not stop service-owned
  prefetching for active playback.
- Do not add a deeper queue, a progress view, a new server call kind, synthesis
  submission, storage, or a new product-facing choice. The deeper queue and
  progress view remain S2 work blocked by this change.

## Source findings

- `ReaderFragment` calls `ChapterPrefetcher.prefetch()` for its loaded
  chapter's direct next link and passes the saved synonym and blocked-string
  sets. `onDestroyView()` shuts down that reader-owned prefetcher.
- `ChapterPrefetcher` fetches the next chapter through `URLHandler`, looks up
  or revalidates the existing pre-rendered audio, and delivers a candidate
  only when a confirmed cache snapshot is available. Its generation counter
  cancels obsolete work, and it reads the existing Wi-Fi-only preference.
- `NextChapterCandidate` already carries the next chapter's neighbor URL,
  parsed title, notification metadata, and confirmed cache snapshot. The
  service already accepts such a candidate and auto-advances it after natural
  completion when the source and cache revision still match.
- `TtsPlaybackService` currently creates no `ChapterPrefetcher`. Its stop
  transition calls `stopSelf()`, and `onDestroy()` releases the player and
  media session. The new owner must join those service lifecycle boundaries.
- The current `exoplayer-playback` specification assigns a missing direct
  next chapter's prefetch to the fragment. The spec delta must update that
  responsibility and the existing handoff-lifetime requirement for active
  service-owned prefetching.
- The existing service path saves reading position only when the accepted
  chapter actually reports that it is playing. The archived changes
  `reading-position-follows-autoplay` and `reader-opens-on-saved-chapter`
  establish that saved-position and visible-reader behavior; this proposal
  preserves both contracts.
- Source-text test review found `ReaderFragmentIntegrationOrderTest`, which
  reads `ReaderFragment.java`. No source-text checks for
  `TtsPlaybackService.java` or `ChapterPrefetcher.java` were found. Include
  that reader test in later task scope if implementation changes the source
  patterns it checks.

## Verification boundary

JVM unit tests will exercise the real service/prefetch production seam for
service-owned prefetch after auto-advance, direct-next readiness, cancellation,
stop and destruction cleanup, the one-chapter limit, and the Wi-Fi-only rule.
Update `MIN_EXECUTED_TESTS` and the README's declared test inventory to the
new `@Test` count in the same change. Update the README's auto-play description
and state that real-device behavior remains unverified.

Do not run Gradle, tests, an emulator, or adb on this laptop. Nothing will be
compiled here; the Overlord will run the full JVM suite on server2 against the
exact implementation commit. Real-device behavior remains unverified.
