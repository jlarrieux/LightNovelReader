# Design: Keep Play to pre-rendered audio

## Context

`ReaderFragment` already checks the local audio cache before calling
`TtsJobClient.submitAndPoll`. On a cache miss, that method currently has three
play-side routes that create work: an offline connectivity state enqueues the
chapter immediately; a pre-render lookup miss reaches `onFallThrough`, which
submits and polls an on-demand job; and a connectivity failure during lookup
enqueues the chapter and notifies the offline queue. Those routes violate the
play contract even though the lookup itself is read-only.

The repository has one production caller of `submitAndPoll` (`ReaderFragment`).
`ChapterPrefetcher` independently calls `submitJob` and writes to the offline
queue for its own prefetch work. The job submission, polling, cancellation,
queue drain, and reconciliation primitives therefore remain useful outside
Play.

## Goals and boundaries

- Keep the existing cache-first behavior. A cache hit plays without a network
  lookup; a pre-rendered hit is downloaded into the cache and plays.
- On an offline state, return a not-ready result without issuing a request.
  On a connected pre-render miss or lookup connectivity failure, return the
  same result promptly.
- A Play request must not POST `/api/tts/jobs`, poll a job, enqueue chapter
  text, or start a retry for offline and pre-render-miss outcomes.
- Keep `ChapterPrefetcher`, queue draining and reconciliation, and entries
  already in the queue unchanged.

No backend, server, database, provider-selection flow or settings, cache
format, or deployment change is part of this design. Only the handling of the
typed not-ready result in the existing play flow changes.

## Play flow

1. `ReaderFragment` computes the existing idempotency key and checks
   `AudioCacheManager.has(key)`. A hit takes the current direct playback path.
2. On a cache miss, the fragment calls a pre-render-only TTS client method.
   When the queue's cached connectivity state is not `CONNECTED`, the client
   immediately completes with a typed not-ready result and makes no network or
   queue call.
3. When connected, the client makes the existing single
   `GET /api/tts/prerendered-audio` lookup. A valid hit continues through the
   current streamed download and `AudioCacheManager.storeAudio` path. Any
   `MISS_NO_DOCUMENT`, `MISS_FILE_MISSING`, or `MISS_MALFORMED` result, or a
   connectivity exception during lookup, maps to the typed not-ready result.
   The lookup's existing miss logging and cleanup remain in place.
4. The Play progress indicator is not shown while this pre-render lookup is
   pending. On the main thread, `ReaderFragment` handles the typed not-ready
   result by showing exactly `not ready yet`; there is no progress indicator to
   hide. It does not call `suggestFallback`. Other unexpected client errors
   keep their existing error handling.

The queue listener remains responsible for queue states produced by
independent prefetch work. Play itself does not call `enqueue` or
`notifySubmitFailed`, and it does not create `QUEUED`, `SUBMITTING`, or
`GENERATING` state.

## Decisions

### Use a pre-render-only client entry point

Rename the sole production entry point from `submitAndPoll` to
`fetchPrerenderedAudio`. Its name will describe its actual responsibility and
make it harder for a future Play change to reintroduce submission as a miss
handler. Keep the existing `lookupPrerendered` response taxonomy and its
stream-to-cache hit implementation.

The entry point returns the cached file on a hit and completes exceptionally
with a dedicated `TtsNotReadyException` for offline, all three miss classes,
and lookup connectivity failures. The UI can handle these outcomes with one
stable message while the client retains the existing reason-specific logs.
Other errors, such as a local cache-store failure, continue through the
existing generic error path.

### Remove only now-unreachable Play helpers

After changing the client entry point, remove `FALL_THROUGH`,
`onFallThrough`, and `enqueueOffline`, along with the compose and connectivity
handling used only by those branches. Do not remove `submitJob`,
`pollUntilTerminal`, `downloadAudio`, or queue APIs: `ChapterPrefetcher` still
uses the job and queue paths. Do not alter ChapterPrefetcher's online submit,
offline enqueue, or connection-failure handling.

### Keep lookup cancellation local

Cancellation during a pre-render lookup continues to close the response and
delete any partial temporary file. Since there is no follow-on submission or
enqueue stage, cancellation cannot start new work after a miss. A hit retains
the existing cache-store and future-completion behavior.

## Specification updates

Update only the four capabilities already named by the proposal:

- **`tts-job-client`:** Change the play-facing lookup contract to return the
  pre-rendered hit or not-ready result. Replace the offline enqueue, miss
  fall-through, and lookup-connectivity enqueue scenarios. Keep URL encoding,
  hit validation and caching, lookup reason classification, and the separate
  `submitJob`/poll/download contracts used by prefetch. Reword cancellation
  cases around lookup cleanup and the absence of later side effects. Remove
  assertions that misses must invoke on-demand synthesis or that Play preserves
  the former on-demand fallback path.
- **`reader-ux`:** Replace the uncached-play generation and offline queue
  messages with the immediate not-ready behavior. Keep cache-hit playback,
  provider selection, content loading, and queue-listener behavior for
  independently queued work.
- **`tts-provider-selection`:** Exempt the typed offline/pre-render-not-ready
  result from fallback suggestions. Preserve existing fallback behavior for
  other provider and job errors.
- **`tts-offline-queue`:** Remove the claim that tapping Speak enqueues work.
  Retain queue durability, capacity, producer, drain, reconnect, and existing
  entry behavior; keep the explicit ChapterPrefetcher offline-enqueue behavior
  represented where it is currently specified.

Do not modify `chapter-prefetch` or rewrite unrelated queue requirements.
Spec changes must preserve every still-true behavior and remove only claims
that Play submits, polls, or enqueues after offline or a pre-render miss.

## Verification approach

Update and run focused Gradle unit tests for the client's offline and
pre-render paths, using the existing local mock server. Cover cached playback
and lookup hits, immediate offline not-ready with no lookup, each miss class
with no job POST/status polling/queue write, connectivity failure with no
enqueue, and cancellation cleanup. Keep tests away from the configured live
server and database. Do not build or install an APK, start an emulator, or
touch a device; emulator verification belongs to the Overlord.
