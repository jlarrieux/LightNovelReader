# Prefetch Existing Audio Without Submitting Jobs

## Why

`ChapterPrefetcher` currently submits a TTS job for the next chapter when
connected and stores chapter text in the offline queue when disconnected or
when submission hits a connection error. `TtsOfflineQueue` later POSTs queued
entries when connectivity returns. Its reconciliation path also re-enqueues
an already-submitted job when the server reports that job as unknown. These
paths leave the phone responsible for creating synthesis work, contrary to
the requested division of responsibility.

T006a already changed Play to use only cached or pre-rendered audio and to say
“not ready yet” when audio is unavailable. This change extends the same
existing-audio-only rule to prefetch, retires phone-side job submission, and
prevents saved entries from being submitted after upgrade. It does not change
the current chapter's Play result or visible behavior.

## What Changes

- Change prefetch to fetch the next chapter text, retain its cache-aware skip,
  and use the existing pre-rendered-audio lookup to download audio only when
  that audio already exists. Offline state, a lookup miss, or a lookup
  connectivity failure ends prefetch non-fatally without queueing text.
- Preserve the Wi-Fi-only preference, prefetch cancellation and lifecycle,
  and the current chapter's UI and Play behavior from T006a.
- Retire the app's job-submission path. Afterward, no app code path sends
  `POST /api/tts/jobs`; remove submission code with no remaining caller.
- Safely clear legacy queued entries before any path could process them. Treat
  malformed or truncated queue-file contents as disposable; startup must not
  crash, submit an entry, or delete cached audio. The cleared queue stays empty
  across restarts because the app no longer writes queue entries.
- Keep connectivity monitoring because Play's pre-rendered lookup reads its
  state. Keep reconciliation of jobs submitted before this change, including
  downloading completed audio. If an old job is no longer known to the server,
  retire its in-flight record without re-enqueueing its text.
- Update canonical requirements for `chapter-prefetch`, `tts-offline-queue`,
  and `tts-job-client`; revise `reader-ux` only where it currently describes
  queue states produced by prefetch or old queued entries. Preserve the
  T006a Play contract and all unrelated reader behavior. `tts-provider-selection`
  was checked and has no conflicting prefetch or queue-submission requirement.

## Canonical Spec Reconciliation

The implementation will remove or replace only statements that authorize
phone-side synthesis or describe queue behavior that will no longer exist:

- In `chapter-prefetch`, replace the submit/poll/download pipeline and offline
  enqueue scenarios with the existing-audio lookup; remove connection-error
  enqueue and active submitted-job cancellation expectations. Keep content
  fetch, cache-aware skip, Wi-Fi-only behavior, cancellation, lifecycle, and
  non-fatal error handling.
- In `tts-offline-queue`, remove queue persistence, queue capacity/expiry,
  queue-to-in-flight drain, submit-failure enqueue, and drain-before-reconcile
  requirements. Replace 404 re-enqueue with stale in-flight retirement. Keep
  connectivity monitoring and reconciliation of already-submitted jobs,
  including completed-audio downloads.
- In `tts-job-client`, remove the job submission API contract and its
  submission/error scenarios, plus claims that pre-render lookup preserves an
  on-demand submission path. Keep pre-rendered lookup, cache, cancellation,
  server URL validation, and any client behavior still used by Play or legacy
  in-flight reconciliation.
- In `reader-ux`, remove the expectation that ChapterPrefetcher or previously
  queued entries can produce queue-state UI after upgrade. Keep the T006a Play
  messages, playback, prefetch trigger/lifecycle, and current-chapter display.

All other canonical statements that remain true will be retained. Before
handoff, search the full app source and all canonical specs for remaining
submission or re-enqueue paths. The existing `chapter-prefetch` spec already
fails `openspec validate --strict`; repair only what is necessary for this
change to archive cleanly, and report the exact validation output and exit
code at spec handoff.

## Impact

The change is limited to the Android prefetch, TTS job client/offline-queue
reconciliation, reader queue-state integration as needed, focused local tests,
and the canonical specs above. Tests use only a local mock server. The full
unit suite and any emulator verification are Overlord-run; no live backend,
database, device install, backend change, dependency, server deployment, or
physical-phone check is included.

The phone will stop submitting text for synthesis. Audio that is already
available through the pre-rendered lookup remains downloadable. A job
submitted before upgrade can still finish and have its audio downloaded by
reconciliation; a job that has disappeared from the server will be discarded
without a replacement submission.

## Out of Scope

- Changes to the server or TTS API, including its scheduled chapter fetcher.
- Play behavior already delivered by T006a, UI redesign, or current-chapter
  display changes.
- The separate offline-queue reconnect issue tracked by
  `6b12cab6917c474d85ebc922`, NovelUrlExtractor, cache revalidation, cache-folder
  recreation, deployment, emulator testing, and Jean's physical-phone check.
