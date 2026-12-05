# Design: Prefetch Existing Audio Without Submitting Jobs

## Context

T006a already changed Play to return cached or pre-rendered audio and to show
“not ready yet” when audio is unavailable. The remaining phone-side producers
are in `ChapterPrefetcher` and `TtsOfflineQueue`: prefetch submits a job or
stores chapter text in the offline queue, and the queue drains entries with
`POST /api/tts/jobs`. Reconciliation also turns a missing in-flight job into a
new queued submission. This change removes those producer paths while keeping
connectivity monitoring and recovery of jobs submitted before the upgrade.

The implementation stays within the current Android app. It adds no
dependency, backend call surface, database, retry deadline, device install, or
server change. Play's T006a contract and the display of the current chapter
remain unchanged.

## Decisions

### Prefetch uses the existing-audio lookup

Keep `ChapterPrefetcher`'s background executor, Wi-Fi-only preference,
generation checks, cache-aware skip, and fragment lifecycle. After fetching the
next chapter text, derive the cache key with `TtsJobClient.VOICE` and
`buildIdempotencyKey`, then skip when `AudioCacheManager.has(key)` is true.
Using the client's voice constant matches the key used internally by
`fetchPrerenderedAudio` and by Play; the current prefetch-only `"s1-mini"`
literal does not.

On a cache miss, call `fetchPrerenderedAudio(text, nextLink)`. A hit is stored
by the existing lookup. Offline state, a pre-rendered miss, a lookup
connectivity failure, and other prefetch errors end quietly. None of these
outcomes writes queue data, calls `notifySubmitFailed`, submits a job, polls a
job, or changes Play's message for the current chapter.

Keep the lookup future alongside the active prefetch generation. Starting a
new prefetch or shutting down invalidates the generation, cancels the lookup
future, then interrupts the worker. Cancelling the lookup first prevents the
worker's `get()` from unwinding and clearing its reference before the network
call is cancelled. Each `fetchPrerenderedAudio()` call creates a
unique temp file in the cache directory (for example with
`File.createTempFile(key + "-", ".opus.tmp", cacheDir)`), never the shared
`<key>.opus.tmp` path. That lookup owns the temp file and deletes only that
file after its stream has closed. A cancelled lookup that is still unwinding
therefore cannot truncate or delete a later Play lookup's partial file.

Define cancellation around two distinct points: the pre-store check and
successful future completion. If cancellation is already observed at the
pre-store check, the lookup deletes its temp file and does not write the
cache. Storage may nevertheless finish after that check and before the future
is completed. If `cancel()` wins that race, the future remains cancelled and
the lookup conditionally removes the entry it just stored before returning.
If successful future completion wins first, a later `cancel()` returns false.
This corrects the prior serialized-boundary wording: cancellation can win
after a store, so that stored-but-unpublished result needs cleanup.

Add an opaque per-key cache-write revision maintained under
`AudioCacheManager`'s metadata lock. Every store, replacement, remove, and
eviction advances or invalidates the current revision; the lookup receives
the revision produced by its store. Cleanup uses
`removeAudioIfCurrent(key, revision)`, which removes the file and matching
metadata/accounting only if that exact revision is still current. A key-wide
`removeAudio(key)` is unsafe because another lookup may
already have stored newer audio under the same key. Conditional cleanup
therefore preserves a newer same-key cache entry. Once successful completion
wins, a later cancel returns false. Update the `tts-job-client` cancellation
contract and `audio-cache` revision-conditional removal contract to state this
behavior.

`TtsJobClient.cancelAll()` cancels its tracked futures but must not scan the
cache directory and delete every `*.tmp` file. That sweep can delete a temp
file still owned by another lookup or by legacy in-flight reconciliation.
Each operation cleans up only its own unique temp file when it observes
cancellation or failure; completed cached audio is untouched. There is no
active job ID and no server DELETE for prefetch cancellation because this
pipeline no longer creates jobs.

At `TtsJobClient` construction, clean stale files left by a process death
before that client can start a lookup or reconciliation. Inspect at most the
first 512 direct cache-directory entries and remove at most 128 regular files
whose names match the owned `prerender-*.tmp` or `reconcile-*.tmp` prefixes, or the legacy
64-character lowercase SHA-256 `<key>.opus.tmp` form. Do not sweep other
temporary names, cached audio, directories, or nested paths. Run this cleanup
once per cache directory per process so another client cannot remove a live
operation's file. Matching symlinks are left untouched; cleanup accepts only a
direct regular file whose canonical path remains the expected cache child.

Add a focused regression test named
`cancelledSameKeyLookupCannotDeleteOrBreakNewPlayAudio`. Exercise both
cancellation windows: first hold A during its body read, cancel it, start B
for the same key, let B store and return its audio, then release A to finish
unwinding; then hold A after its cache store but before future completion,
cancel A with `cancelAll()`, let B from a second client sharing the same cache
directory and cache manager store and return its audio, and release A to finish
conditional cleanup. The second client is needed because each client's
single-thread I/O executor must remain free to complete B while A is held.
Assert B's exact bytes remain in the cache, then invoke
`TtsPlaybackService.play()` with that cache key and a mocked player. Verify the
service passes the cached file URI to `setMediaItem` and calls `prepare()` and
`play()` in order. Also add
`cancelAllDoesNotDeleteOwnedReconciliationTempFile` to prove the removed
directory-wide sweep leaves a temp file owned by legacy in-flight
reconciliation intact while `cancelAll()` runs.

### Retire the outgoing offline queue, retain connectivity and reconciliation

`TtsOfflineQueue` remains responsible for connectivity state because Play's
pre-rendered lookup checks it. Keep network callbacks, health probes, and
backoff. Change each connected cycle to reconcile in-flight jobs only; remove
the queue drain, `submitToServer`, enqueue API, expiry/capacity behavior, and
the queue-only `QUEUED` and `SUBMITTING` UI states.

At startup, clear the legacy `tts_job_queue.jsonl` before queue-related state
can be observed. Replace its contents atomically with an empty file without
parsing the old lines. This clears valid, malformed, or truncated legacy data
without touching `tts_job_inflight.jsonl` or the separate audio-cache
directory. Remove queue-file reads from state lookup and listener replay. If a
filesystem error prevents the clear, log it and continue crash recovery,
connectivity monitoring, and in-flight reconciliation; no current code path
reads or submits the remaining file contents. A later start after shutdown
retries the clear. Thus malformed data cannot crash startup or be submitted
after a restart, and a transient filesystem failure does not disable Play's
connectivity readiness.

Keep reconciliation of pre-upgrade in-flight jobs:

- `COMPLETED`: continue downloading the finished audio into the existing
  cache, then remove the in-flight record and notify `READY`.
- `FAILED` or `CANCELED`: keep the existing record removal and `ERROR` state.
- `UNKNOWN` (server 404): remove the in-flight record and notify `ERROR`;
  never copy its text back to a queue. A missing server job has no finished
  audio to preserve, and this change deliberately does not recreate work on the
  phone.
- transient status, download, and storage failures: retain the existing
  connectivity/retry behavior for that in-flight record.

The 404 case is the only intentional loss of a possible future result: the
server no longer knows that job, so the app discards its stale text instead of
submitting a replacement. Finished audio for known completed jobs is retained
and downloaded as before.

### Remove callerless phone-owned job creation

Remove `TtsJobClient.submitJob` and the now-callerless direct
submit/poll/download chain, along with its active-job tracking. Keep
pre-rendered lookup and local future cancellation. Keep the offline queue's
separate status/audio reads for legacy in-flight records. Retain replay of
already-persisted cancellation requests, which sends only DELETE and records
prior cancellation intent; prefetch will no longer create such requests.

The implementation check is a whole-app source search showing no submission
call to `POST /api/tts/jobs`. Remaining `/api/tts/jobs/{id}/status` and
`/api/tts/jobs/{id}/audio` reads belong only to pre-upgrade reconciliation.

## Canonical spec reconciliation

Update the affected requirements while retaining statements that remain true:

- **`chapter-prefetch`:** replace submission, polling, queue fallback, and
  submitted-job cancellation scenarios with existing-audio lookup; retain
  next-chapter content fetch, cache skip, Wi-Fi preference, generation
  cancellation, lifecycle, and non-fatal errors.
- **`tts-offline-queue`:** remove queue persistence, capacity/expiry, drain,
  submission-state, and submit-failure requirements; retain connectivity
  monitoring and legacy in-flight reconciliation, including completed-audio
  downloads; replace 404 re-enqueue with stale-record retirement.
- **`tts-job-client`:** remove job submission and any now-unused direct
  submit/poll/download contract; retain pre-render lookup, cache behavior,
  URL validation, and local cancellation. Keep old-job status/audio behavior
  under the queue's reconciliation contract. Update the existing lookup
  taxonomy to require a unique temporary file per lookup, remove obsolete
  active-job and submission-method references, and make cancellation cleanup
  revision-conditional with a same-key replacement scenario.
- **`audio-cache`:** specify opaque per-key store revisions and conditional
  removal so cancellation of an older lookup cannot delete newer same-key
  audio.
- **`reader-ux`:** remove only queue-state claims that depend on prefetch or
  legacy queued entries; retain the full T006a Play behavior, current-chapter
  display, prefetch trigger, fragment lifecycle, and state handling for cached
  audio and pre-upgrade in-flight jobs.
- **`tts-provider-selection`:** keep the existing availability fallback, but
  remove the terminal job-failure fallback scenario because this change
  removes all current-app job creation, polling, and download paths. Legacy
  in-flight job errors remain queue reconciliation states and do not recreate
  job work.
- **Other capabilities:** search all canonical specs for submission, queue,
  and prefetch claims before editing. Leave unrelated capabilities unchanged.

`openspec/specs/chapter-prefetch/spec.md` currently fails strict validation.
Repair only the validation defect necessary for this change to archive cleanly,
preserving every unrelated valid statement. At spec handoff, record the exact
output and exit code from both `openspec validate <change> --strict` and
`PYTHONPATH=$HOME/.talaria python3 -m talaria.archive_guard_spec_gate --change <change>`.

## Verification design

Focused local unit tests will use MockWebServer only and cover:

- prefetch hit downloads/caches an existing render; cached next chapter skips
  lookup; offline, missing render, connectivity failure, and lookup errors
  write no queue entry and do not submit;
- cancellation and a newer generation prevent stale lookup completion, while
  Wi-Fi-only and lifecycle behavior remain intact; the same-key cancellation
  regression above proves the newer Play result survives and remains playable;
- startup clears valid and malformed/truncated legacy queue files without
  touching cached audio, and repeated startup cannot submit their contents;
- connected cycles reconcile but never drain; completed in-flight jobs still
  download, failed/canceled jobs retire, and 404 retires without re-enqueue;
- whole-app source search has no `POST /api/tts/jobs` submission path, and
  Play's T006a integration behavior remains unchanged.

Run only named focused Gradle tests in this warm checkout. The full
`:app:testDebugUnitTest` suite and any emulator check are Overlord-run on
server2; no test uses the configured live backend. If test annotations are
added or removed, update `scripts/server2_result_gate.py`'s minimum count in
the same commit and report the old/new counts and each retired test with its
replacement or retired behavior.

## Rejected alternatives

- Keeping direct submission for prefetch would preserve the phone-side
  synthesis path that this change is removing.
- Keeping the offline queue but disabling only its reconnect drain would leave
  chapter text persisted and could reintroduce submissions through another
  caller later.
- Re-enqueueing on a 404 would recreate a job from an already-submitted
  payload and violate the no-submission contract.
- Discarding every in-flight record would also discard completed audio that
  the app can still download, so reconciliation remains for known jobs.
