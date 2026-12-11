# Design: Auto-play the next cached chapter

## Decision

Keep the existing one-chapter prefetch in `ChapterPrefetcher`. It will hand a
single immutable, revision-bound candidate from `ReaderFragment` to
`TtsPlaybackService` after the existing prefetch path confirms local audio.
The service will consume that candidate only after natural ExoPlayer
`STATE_ENDED`, and only when the candidate belongs to the chapter that just
finished. No playlist, reader navigation, synthesis submission, or chapter-end
network request is added.

The missing OpenSpec delta belongs to `exoplayer-playback`, which owns this
handoff. It should add a requirement for the source chapter, next chapter URL,
precomputed cache key, confirmed cache revision, and candidate invalidation.
Do not edit or reword either existing playback spec. No `playback-ui` delta is
needed because that spec already defines the progress reset and the
forward-skip-to-end behavior that this design preserves.

## Candidate and handoff

`ChapterPrefetcher` already parses one `nextLink`, derives its cache key from
that URL, parsed text, and `TtsJobClient.VOICE`, then calls the existing
cached-audio revalidation or prerender lookup. Extend its completion result to
carry one immutable candidate with:

- the source chapter URL whose parser result supplied the next link;
- the next chapter URL and the key computed by the prefetcher;
- the exact `AudioCacheManager.CacheSnapshot` confirmed by that cache operation;
- the next chapter's parsed `titleAndHost`, previous link, and next link,
  retained as metadata for a possible later saved-position policy;
- the novel title and chapter display text already used by the playback
  notification.

The service must use the supplied key and snapshot; it must not parse chapter
text, derive a key, or search the cache by URL. The chapter display text remains
the next URL, matching the current `ReaderFragment.checkNotificationPermissionAndPlay()`
call to `setChapterInfo()`.

Add snapshot-returning prefetch operations in `TtsJobClient` while preserving
the existing `CompletableFuture<File>` methods used by current playback paths.
A cache fill returns the snapshot for the revision created by
`storeAudioWithRevision()`. Cached revalidation returns the revision it
actually retained or committed: a 304 result is tied to the original snapshot
only while that snapshot remains current; a committed replacement uses the
replacement result's snapshot. A fallback to cached audio may return a
snapshot only when that exact revision is still current. If the operation
cannot establish a current revision, it returns no candidate. This avoids
taking a fresh key-only snapshot after a future completes and accidentally
blessing a same-key replacement that the prefetch did not confirm.

`ReaderFragment` starts prefetch with the source URL, next URL, title, and a
reader-load generation. It accepts a completion only if the generation and
source/next pair still match the current reader load. Deliver the candidate on
the main thread. If the service bind has not completed yet, retain at most one
pending candidate and submit it from `onServiceConnected()` after rechecking
that same generation. `TtsPlaybackService.setNextChapterCandidate()` checks
that the snapshot is still current before retaining it; its final use is
protected by a second atomic cache check at chapter completion.

The service holds one candidate at a time. A new candidate replaces the old
one. An explicit navigation or a new `loadNovelContent()` request increments
the reader generation, cancels the old prefetch, clears any not-yet-delivered
candidate, and clears the service candidate if bound. Late completions are
discarded. `play()` drops a candidate whose source URL differs from the chapter
being started, but preserves one for the same source. A candidate whose source
does not match the currently ending audio cannot advance that audio; the
current item stops, and the candidate remains eligible only for a later play
of its matching source until reader navigation invalidates it.

## Natural completion and cache ownership

Keep the existing completion precedence:

1. End-of-chapter sleep stops playback without consuming the candidate.
2. No candidate, or a candidate with a different source chapter, stops the
   current item.
3. A matching candidate is claimed only if its captured cache snapshot is
   still current.
4. On a successful claim, start that snapshot's file, update the current
   chapter URL and cache key, clear the one-item next pointers, update
   notification metadata, and emit `onPlaybackStateChanged(PLAYING,
   nextChapterUrl)`; progress callbacks then describe the new item.
5. If the file disappeared or its snapshot changed, clear that candidate,
   log a warning, and stop. Do not switch to a new file that happens to occupy
   the same key.

Add `AudioCacheManager.markLoadedIfCurrent(snapshot)`. Under `metaLock`, it
compares key, file, size, modification time, and the opaque revision token
using the existing `sameSnapshot()` predicate, and sets `loadedKey` in the
same critical section only when every part still matches. A null result means
the candidate cannot be used. Do not call `markLoaded(key)` at transition:
that method looks up whichever revision is current then and would accept a
replacement made after prefetch.

After a successful advance, the service calls its single
`onReadingPositionAdvanced(candidate)` seam. Its default implementation is a
no-op. It is called nowhere on sleep, skip-to-end, stale or missing cache, or
any other unsuccessful transition. The candidate's parsed title and neighbor
links make a later saved-position policy possible, but this change does not
connect the seam to reader-position writes.

After the atomic claim, the existing loaded-key checks protect the chosen file:
cache replacement and eviction already reject the loaded key. The service
releases the old chapter's loaded key as it replaces the ended media item and
releases the new key through the ordinary stop/error cleanup if setup fails.
The service performs no cache lookup or network operation at `STATE_ENDED`.

## Lifecycle and navigation

- **Reader moves to another URL/chapter:** invalidate the prefetch generation
  and clear the candidate before loading the new content. Existing Next and
  Previous actions already stop playback; an address-bar load may leave the
  old audio playing, but its source cannot consume a candidate for the newly
  displayed chapter. The new chapter's candidate can be used if playback is
  later started for that matching source.
- **Reader view is destroyed before handoff:** `onDestroyView()` shuts down
  the prefetcher and clears any fragment-held pending candidate. Nothing is
  sent to the service, so the current chapter stops at its end.
- **Reader view is destroyed after handoff:** the service owns the candidate.
  Removing the fragment listener and unbinding does not clear it. Foreground
  playback can advance from the already cached local file without a live
  fragment.
- **App backgrounds:** the existing foreground service continues playback
  and retains the in-memory candidate. There is no new background fetch. If
  Android destroys the process, existing `START_NOT_STICKY` service behavior
  does not persist playback or the candidate; restart recovery is outside this
  change.

## Reader state and visible behavior

Auto-advance changes service playback state, current chapter URL/key, progress,
and notification chapter text. These are the surfaces already required by
`exoplayer-playback` and `playback-ui`: the listener receives the next URL, the
progress bar resets for the new audio, and the notification title/text follow
the newly playing chapter.

It does **not** change `ReaderFragment.currentLink`, the URL field, visible
chapter text, local saved reading position, or the call to
`ReadingPositionSyncClient.syncPosition()`. That sync is performed by the
content-load path, not playback callbacks. The reader remains on the last
chapter it loaded while the audio may be one chapter ahead. No next-next
prefetch is started from the service. This avoids changing the reading screen
or synced bookmark as a side effect of audio playback.

## If the saved position must follow the audio

That would be a separate, explicitly chosen behavior. The candidate already
contains the next chapter's parsed `titleAndHost`, previous link, and next
link, and `TtsPlaybackService.onReadingPositionAdvanced(candidate)` provides
one no-op-by-default seam after a successful transition. Wiring that seam
would be owned by `ReaderFragment`: it would save the candidate URL through
`saveTitleCurrentLink`, update `currentLinkFileName`, `previousLinkFileName`,
and `nextLinkFileName`, and call `ReadingPositionSyncClient.syncPosition()`
with the candidate chapter and links. The reader view, URL field, displayed
chapter, and in-memory navigation would remain on the old chapter.

The future write wiring would touch `ReaderFragment.java` and add focused
fragment tests for those writes and for leaving the visible chapter unchanged.
The supporting handoff changes belong in the candidate/`ChapterPrefetcher.java`
tests and `TtsPlaybackService.java` completion tests, covering metadata
carry-through, the no-op default, and that the seam runs only after a
successful advance. `ReadingPositionSyncClient` needs no new transport path;
its existing client tests can cover the supplied values.

If the fragment is destroyed, the service can keep only the latest successful
advance as a pending in-memory position event. A newly bound fragment can
consume it and perform its own file, database, and sync writes; until then,
the saved position stays where it was. A process death before that fragment
reconnects would lose this pending event unless a later change adds durable
recovery. While the old chapter remains onscreen, saved local/database
position and eventually the server position may point at the audio chapter,
while `ReaderFragment.currentLink`, its URL and text, and its visible
navigation still describe the old chapter. A failed or delayed sync can also
leave the server behind the locally saved position.

## Sleep and forward skip

Natural `STATE_ENDED` may consume the candidate only after the existing
end-of-chapter sleep check. A forward 30-second skip that reaches the current
duration continues to stop and clear the current playback session without
selecting another chapter. Keep that path separate from natural completion
(for example, use a completion parameter or a dedicated stop-at-boundary
method); it must not call the auto-advance branch.

## Verification plan

Add JVM unit coverage for candidate generation/invalidation, snapshot-bearing
cache fill and revalidation, atomic compare-and-mark, same-key replacement or
eviction before transition, missing cache files, source mismatch, successful
natural advance, sleep precedence, pointer clearing, notification metadata,
listener/progress behavior, view destruction before and after handoff, and
forward-skip-to-end. Keep verification to JVM unit tests; do not run Gradle,
emulator, or adb on this laptop. The Overlord runs the full suite on server2
from the implementation commit. Recount declared app `@Test` methods after
the additions and raise `MIN_EXECUTED_TESTS` in
`scripts/server2_result_gate.py` from its current 257 to that exact count.

No source has been compiled or tested as part of this Design work.

## Source evidence

- `TtsPlaybackService.handleChapterCompletion()`,
  `skipWithinCurrentChapter()`, and `PlayerListener.onPlaybackStateChanged()`:
  natural completion and a forward skip currently share a stop-only handler.
- `ChapterPrefetcher.runPipeline()`: parses the next page, computes the key,
  invokes cached revalidation or prerender lookup, and currently logs the
  resulting `File` without handing it to the service.
- `TtsJobClient.fetchPrerenderedAudio()` and `revalidateCachedAudio()`: both
  currently expose `CompletableFuture<File>`; cache fills retain a commit
  revision internally, and revalidation has the original/replacement snapshots
  internally.
- `AudioCacheManager.CacheSnapshot`, `sameSnapshot()`, `markLoaded()`,
  `replaceIfCurrent()`, and `evict()`: snapshots already contain the opaque
  token and file metadata; replacement and eviction already protect
  `loadedKey`, but there is no atomic compare-and-mark operation.
- `ReaderFragment.loadNovelContent()`, `executeNext()`, `executePrevious()`,
  `onDestroyView()`, the service connection callback, and
  `checkNotificationPermissionAndPlay()`: content load owns prefetch and sync,
  navigation can stop playback, view destruction cancels prefetch/unbinds,
  and playback notifications use the loaded novel title and chapter URL.
- `ReaderFragment.updatePlaybackUI()` and `updateProgressUI()`: playback UI
  responds to service state/progress but does not navigate content or sync a
  reading position.
- `exoplayer-playback` requirements for `STATE_ENDED` ordering, stale next
  pointers, precomputed keys, listener callback, and notification refresh;
  `playback-ui` requirements for progress reset and forward-skip-to-end.
