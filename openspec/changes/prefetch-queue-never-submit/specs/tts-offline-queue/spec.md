## ADDED Requirements

### Requirement: Retire legacy queued entries without submission
The system SHALL retire entries written to `tts_job_queue.jsonl` by earlier app versions before connectivity monitoring can start work. Startup SHALL clear the file without depending on its contents being valid JSON. Malformed or truncated contents MUST NOT crash startup. Queue cleanup SHALL NOT delete cached audio or modify legacy in-flight records. No later cycle or restart SHALL submit or re-enqueue a legacy queue entry. If file cleanup fails, the failure SHALL be logged without enabling queue processing or job submission; startup may retry cleanup on a later launch.

#### Scenario: Valid legacy queue is cleared on startup
- **WHEN** the queue file contains valid entries from an earlier app version
- **THEN** startup retires the entries before connectivity work begins and no entry is submitted during this or a later cycle

#### Scenario: Malformed or truncated legacy queue is cleared safely
- **WHEN** the queue file contains malformed JSON or a truncated final record
- **THEN** startup does not crash, retires the queue contents, and does not submit or re-enqueue any record

#### Scenario: Queue cleanup failure does not disable connectivity monitoring
- **WHEN** startup cannot atomically retire the legacy outgoing queue file
- **THEN** the failure is logged, connectivity monitoring and in-flight reconciliation continue without reading or submitting remaining queue bytes, and a later start after shutdown retries cleanup

#### Scenario: Queue cleanup preserves cached audio
- **WHEN** startup retires legacy queue entries while cached audio exists
- **THEN** queue cleanup leaves every cached audio file and its cache metadata untouched

### Requirement: Reconcile pre-upgrade in-flight jobs on reconnect
The system SHALL reconcile records already present in `tts_job_inflight.jsonl` from jobs submitted before this behavior change. Reconciliation SHALL never create a new TTS job or move an entry back to a submission queue. A completed legacy job SHALL still have its audio downloaded through `AudioCacheManager`; failed, canceled, or unknown jobs SHALL be retired.

#### Scenario: Reconcile completed job
- **WHEN** GET /api/tts/jobs/{id}/status returns "completed" for an in-flight entry
- **THEN** the system downloads audio and removes the entry from in-flight

#### Scenario: Reconcile failed/cancelled job
- **WHEN** GET /api/tts/jobs/{id}/status returns "failed" or "cancelled"
- **THEN** the system removes the entry from in-flight immediately

#### Scenario: Reconcile 404 unknown job without resubmission
- **WHEN** GET /api/tts/jobs/{id}/status returns 404 for a legacy in-flight entry
- **THEN** the system removes that record from in-flight, reports `ERROR`, writes nothing to any queue, and makes no POST /api/tts/jobs request

#### Scenario: Reconcile still-processing job
- **WHEN** GET /api/tts/jobs/{id}/status returns "queued" or "processing"
- **THEN** the system skips this entry (leaves in in-flight) and continues to next; it will be re-checked on the next reconcile cycle

#### Scenario: Reconcile network error
- **WHEN** GET /api/tts/jobs/{id}/status fails with network error during reconcile
- **THEN** system stops reconciliation at the current entry, transitions to PROBING, and starts health probing under the existing backoff policy; the in-flight entry is retried on the next successful reconciliation cycle

#### Scenario: Reconcile download failure
- **WHEN** status is "completed" but audio download fails (network error or I/O error)
- **THEN** entry remains in in-flight (not removed). Network error: transitions to PROBING. I/O error: logs, stops cycle, schedules delayed retry via pollExecutor (ScheduledExecutorService) with generation guard. Audio will be re-downloaded on next successful reconcile cycle

#### Scenario: Reconcile download routes through cache manager
- **WHEN** reconcile downloads audio for a completed job
- **THEN** `AudioCacheManager.storeAudio(idempotencyKey, tmpFile)` is called instead of direct file rename; cache manager handles rename, metadata update, and eviction

#### Scenario: storeAudio rename failure during reconcile
- **WHEN** `AudioCacheManager.storeAudio()` throws IOException during reconcile
- **THEN** treated as DOWNLOAD_IO_ERROR — entry remains in in-flight, tmpFile is cleaned up, delayed retry is scheduled via pollExecutor (same as existing I/O error pattern)

## MODIFIED Requirements

### Requirement: In-flight tracking with full payload
The system SHALL track submitted-but-not-terminal jobs in `tts_job_inflight.jsonl` with the server-assigned job_id and full original payload. The current app SHALL NOT move queued entries into the in-flight file. A legacy in-flight record remains the source of truth for reconciliation and is never copied back to the outgoing queue.

#### Scenario: Cache check delegates to AudioCacheManager
- **WHEN** `hasCachedAudio(idempotencyKey)` is called
- **THEN** system delegates to `AudioCacheManager.has(idempotencyKey)` instead of directly checking file existence; this enables lazy orphan adoption and metadata-aware cache status

### Requirement: Connectivity monitoring via backoff state machine
The system SHALL maintain a 4-state connectivity model (DISCONNECTED, PROBING, BACKING_OFF, CONNECTED) driven by Android ConnectivityManager.NetworkCallback and internal health probes to GET /api/health. Backoff SHALL start at 2 seconds, double each cycle, cap at 60 seconds, with 0-25% uniform random jitter.

#### Scenario: Network becomes available
- **WHEN** ConnectivityManager fires onNetworkAvailable
- **THEN** system transitions to PROBING and calls probeHealth()

#### Scenario: Health probe succeeds
- **WHEN** GET /api/health returns 200
- **THEN** system transitions to CONNECTED, resets backoff to 2s, and starts an in-flight reconciliation cycle without draining or submitting queued work

#### Scenario: Health probe fails
- **WHEN** GET /api/health fails
- **THEN** system transitions to BACKING_OFF and schedules next probe with doubled interval (capped at 60s)

#### Scenario: Network lost during CONNECTED
- **WHEN** ConnectivityManager fires onNetworkLost while CONNECTED
- **THEN** system cancels scheduled probes and transitions to DISCONNECTED

### Requirement: Lifecycle scoped to ReaderFragment view
The queue subsystem SHALL start in `onViewCreated()` and shutdown in `onDestroyView()`. Start SHALL be idempotent (no-op if already running). Shutdown SHALL increment a generation counter to invalidate pending async continuations, unregister NetworkCallback, cancel probes, and interrupt reconciliation. Legacy in-flight records persist across shutdown/restart cycles, while startup retires the outgoing queue. Initial shutdown flag: true (queue starts in shutdown state on construction).

#### Scenario: Fragment recreated
- **WHEN** onViewCreated() is called after prior onDestroyView()
- **THEN** startup retires legacy queued entries, recovers in-flight records, creates a fresh cycleExecutor, registers NetworkCallback, and resumes monitoring

### Requirement: UI state via StateListener
The system SHALL provide a StateListener callback interface for UI state changes per chapter URL. States after startup cleanup: IDLE, GENERATING, READY, OFFLINE_READY, ERROR. Priority: ERROR > OFFLINE_READY > READY > GENERATING > IDLE.

#### Scenario: Listener bootstrap reports legacy in-flight records
- **WHEN** a listener is registered while legacy in-flight records exist
- **THEN** each distinct chapter URL receives its current state, including `GENERATING` for an uncached in-flight job; bootstrap never reads the retired outgoing queue

#### Scenario: Listener removal prevents callbacks
- **WHEN** removeStateListener() is called
- **THEN** no further callbacks fire, including any already posted to the main thread Handler (guarded by per-listener generation counter)

### Requirement: Play does not enqueue offline chapters
The pre-render-only Play flow SHALL NOT call the offline queue's enqueue or notifySubmitFailed methods. A cache miss while offline, any pre-rendered lookup miss, or a connectivity failure during the pre-render lookup SHALL leave the queue unchanged and return the Play not-ready result. ChapterPrefetcher SHALL only download already-rendered audio; startup retires legacy queued entries while legacy in-flight reconciliation remains active.

#### Scenario: Play is offline or audio is not rendered
- **WHEN** Play has no cached audio and connectivity is unavailable or the pre-rendered lookup does not return audio
- **THEN** no queue entry is written by Play and the user sees the not-ready result; legacy outgoing entries are retired on startup

## REMOVED Requirements

### Requirement: Persistent queue with atomic durability

### Requirement: Drain and reconcile on reconnect

<!-- archive-guard:removed-scenario-v1 {"requirement":"In-flight tracking with full payload","scenario":"Crash-time deduplication"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"In-flight tracking with full payload","scenario":"404 re-enqueue"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Connectivity monitoring via backoff state machine","scenario":"Submit failure while CONNECTED — enqueue succeeds"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Connectivity monitoring via backoff state machine","scenario":"Submit failure while CONNECTED — enqueue fails"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Connectivity monitoring via backoff state machine","scenario":"Submit failure while CONNECTED — HTTP error (no state transition)"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"Lifecycle scoped to ReaderFragment view","scenario":"Fragment destroyed during drain"} -->
<!-- archive-guard:removed-scenario-v1 {"requirement":"UI state via StateListener","scenario":"Listener bootstrap"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"In-flight tracking with full payload","scenario":null,"sentence":"Entries move from queue to in-flight via crash-safe two-step transfer during drain: append to in-flight (fsync), then remove from queue (atomic replace).","replacement":"The current app SHALL NOT move queued entries into the in-flight file."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"In-flight tracking with full payload","scenario":null,"sentence":"If a crash occurs between these steps, the entry may temporarily exist in both files — resolved by crash-time deduplication on next startup.","replacement":"A legacy in-flight record remains the source of truth for reconciliation and is never copied back to the outgoing queue."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Connectivity monitoring via backoff state machine","scenario":"Health probe succeeds","sentence":"- **THEN** system transitions to CONNECTED, resets backoff to 2s, and submits drain+reconcile cycle","replacement":"- **THEN** system transitions to CONNECTED, resets backoff to 2s, and starts an in-flight reconciliation cycle without draining or submitting queued work"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Lifecycle scoped to ReaderFragment view","scenario":null,"sentence":"Shutdown SHALL increment a generation counter to invalidate pending async continuations, unregister NetworkCallback, cancel probes, and interrupt drain.","replacement":"Shutdown SHALL increment a generation counter to invalidate pending async continuations, unregister NetworkCallback, cancel probes, and interrupt reconciliation."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Lifecycle scoped to ReaderFragment view","scenario":null,"sentence":"Queue/in-flight files persist across shutdown/restart cycles.","replacement":"Legacy in-flight records persist across shutdown/restart cycles, while startup retires the outgoing queue."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Lifecycle scoped to ReaderFragment view","scenario":"Fragment recreated","sentence":"- **THEN** system runs crash recovery, creates fresh cycleExecutor, registers NetworkCallback, and resumes monitoring","replacement":"- **THEN** startup retires legacy queued entries, recovers in-flight records, creates a fresh cycleExecutor, registers NetworkCallback, and resumes monitoring"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"UI state via StateListener","scenario":null,"sentence":"States: IDLE, QUEUED, SUBMITTING, GENERATING, READY, OFFLINE_READY, ERROR.","replacement":"States after startup cleanup: IDLE, GENERATING, READY, OFFLINE_READY, ERROR."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"UI state via StateListener","scenario":null,"sentence":"Priority: ERROR > OFFLINE_READY > READY > GENERATING > SUBMITTING > QUEUED > IDLE.","replacement":"Priority: ERROR > OFFLINE_READY > READY > GENERATING > IDLE."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Play does not enqueue offline chapters","scenario":null,"sentence":"ChapterPrefetcher remains an independent producer for prefetch work; queue draining, reconciliation, reconnect behavior, and entries already on the phone remain unchanged.","replacement":"ChapterPrefetcher SHALL only download already-rendered audio; startup retires legacy queued entries while legacy in-flight reconciliation remains active."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Play does not enqueue offline chapters","scenario":"Play is offline or audio is not rendered","sentence":"- **THEN** no queue entry is written by Play, while entries previously queued by ChapterPrefetcher or another queue producer remain available for the existing drain and reconcile cycle","replacement":"- **THEN** no queue entry is written by Play and the user sees the not-ready result; legacy outgoing entries are retired on startup"} -->
