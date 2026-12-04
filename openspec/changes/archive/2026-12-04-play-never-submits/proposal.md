# Keep S1-mini playback to rendered audio

## Why

The play path currently turns a pre-rendered audio miss into an on-demand TTS
job. When the device reports itself offline, it writes the chapter to the
persistent offline queue instead. A connectivity failure during the pre-render
lookup can also reach the queue. This makes a play request submit chapter text
for synthesis later, even though the requested behavior is to say plainly when
audio is not ready and keep synthesis work off the phone.

## What changes

- Keep the S1-mini play path cache-first. A cached audio file plays without a
  network lookup. On a cache miss while connected, make the existing
  pre-rendered-audio lookup; a hit is downloaded, cached, and played.
- If the device is offline, return the not-ready result immediately without a
  lookup. If the lookup returns any miss outcome or a connectivity failure,
  finish promptly and show the plain message **“not ready yet”**. This play
  path does not show a spinner, submit `POST /api/tts/jobs`, poll a job, enqueue
  text, retry automatically, or prompt the user to switch providers for these
  outcomes.
- Remove the play-only on-demand fall-through and any private offline-enqueue
  helper that has no remaining caller. Keep `submitJob()` while
  `ChapterPrefetcher` uses it.
- Keep ChapterPrefetcher submission and enqueue behavior, offline-queue drain
  and reconciliation, and entries already stored on the phone unchanged.

## Capabilities

### Modified capabilities

- **`tts-job-client`** — the play-facing pre-render lookup ends in either a
  rendered-audio hit or an immediate not-ready result. Misses and lookup
  connectivity failures no longer submit, poll, or enqueue.
- **`reader-ux`** — an uncached play request reports not ready immediately;
  cached and pre-rendered audio continue to play.
- **`tts-provider-selection`** — offline and pre-render-lookup failure during
  play use the not-ready message instead of the Voice Aloud Reader fallback
  prompt. Other provider-selection behavior remains as specified.
- **`tts-offline-queue`** — remove the claim that tapping Speak creates an
  offline queue entry. Preserve queue persistence and processing behavior for
  its remaining producers and existing entries.

No new capability is introduced.

## Spec statements to remove or correct

- In `tts-job-client`, remove the offline `submitAndPoll()` scenario that
  enqueues, the miss and malformed-response actions that fall through to
  `submitJob()`, the lookup-connectivity scenario that enqueues, and
  cancellation wording whose expected result is to suppress that fall-through
  or enqueue. Preserve lookup URL and hit validation, hit caching, and the
  separate `submitJob()` contract used by prefetch.
- In `reader-ux`, replace the uncached-play generation flow with the
  pre-render-only result and add the offline/not-ready behavior. Preserve the
  cache-first playback and provider-selection flows.
- In `tts-provider-selection`, revise the play-specific unreachable-server
  fallback scenario so offline or pre-render-lookup failure shows “not ready
  yet”; retain fallback behavior for unrelated provider or job failures.
- In `tts-offline-queue`, replace the Speak-triggered enqueue scenario with
  wording scoped to queue producers. Retain queue durability, prefetch-related
  submissions/enqueue, drain, reconciliation, and existing queued entries.

## Impact

The implementation is limited to `TtsJobClient`, the S1-mini play handling in
`ReaderFragment`, their existing focused unit tests, and the four listed
capability specs. Tests will use the existing local mock server only. This
change does not contact the live backend or database, build or install an APK,
boot an emulator, or touch a device. The Overlord owns emulator verification.

No backend, TTS API, server, prefetch, queue-drain, or deployment behavior is
changed.
