# tts-offline-queue Specification

## Purpose
Defines requirements for the persistent offline TTS job queue that enqueues chapters when the server is unreachable, drains them on reconnect, and reconciles in-flight jobs after connectivity loss.
## Requirements
### Requirement: Persistent queue with atomic durability
The system SHALL persist pending TTS jobs to `tts_job_queue.jsonl` in the app's internal files directory. Each entry SHALL be appended as a single JSON line with atomic fsync under a file lock. Queue capacity SHALL be 50 pending entries. Entries older than 7 days SHALL be purged on startup and before each drain cycle.

Queue entry fields: `chapter_url` (non-empty string, the chapter URL), `text` (non-empty string, chapter content), `voice` (non-empty string, voice identifier e.g. "s1_mini"), `idempotency_key` (64-character lowercase hex SHA-256 digest), `enqueued_at` (integer, Unix epoch seconds). In-flight entries add: `job_id` (non-empty string, server-assigned), `submitted_at` (integer, Unix epoch seconds) replacing `enqueued_at`.

#### Scenario: ChapterPrefetcher enqueue while offline
- **WHEN** ChapterPrefetcher identifies a next chapter while connectivity state is not CONNECTED and enqueues that prefetch entry
- **THEN** the system appends a queue entry with all required fields as a single JSON line with fsync and returns SUCCESS

#### Scenario: Queue full
- **WHEN** queue file contains 50 pending entries and enqueue is attempted
- **THEN** system returns QUEUE_FULL without writing; the queue-producing caller displays "Too many chapters queued — connect to drain"

#### Scenario: Expired entry purged
- **WHEN** a queue entry has enqueued_at older than 7 days
- **THEN** system removes it via atomic replace during startup or before drain

#### Scenario: Crash recovery with malformed tail
- **WHEN** queue file has a partial/malformed JSON line at the end (from crash during write)
- **THEN** system truncates from the first malformed line via atomic replace on startup

### Requirement: In-flight tracking with full payload
The system SHALL track submitted-but-not-terminal jobs in `tts_job_inflight.jsonl` with the server-assigned job_id and full original payload. Entries move from queue to in-flight via crash-safe two-step transfer during drain: append to in-flight (fsync), then remove from queue (atomic replace). If a crash occurs between these steps, the entry may temporarily exist in both files — resolved by crash-time deduplication on next startup.

#### Scenario: Crash-time deduplication
- **WHEN** an entry exists in both queue and in-flight files after a crash (drain step 3 crash window)
- **THEN** system removes the duplicate from queue on startup; in-flight copy is authoritative

#### Scenario: 404 re-enqueue
- **WHEN** reconcile gets 404 for an in-flight job
- **THEN** system re-enqueues the original payload to queue with enqueued_at set to current epoch seconds, then removes from in-flight. If enqueue returns QUEUE_FULL, the entry remains in in-flight (not removed — preserves durable work) and the cycle continues to the next entry; it will be retried on the next reconcile cycle when queue capacity may have freed. If enqueue returns IO_ERROR, the entry remains in in-flight and the cycle stops (same as local I/O error pattern — delayed retry via pollExecutor)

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
- **THEN** system transitions to CONNECTED, resets backoff to 2s, and submits drain+reconcile cycle

#### Scenario: Health probe fails
- **WHEN** GET /api/health fails
- **THEN** system transitions to BACKING_OFF and schedules next probe with doubled interval (capped at 60s)

#### Scenario: Network lost during CONNECTED
- **WHEN** ConnectivityManager fires onNetworkLost while CONNECTED
- **THEN** system cancels scheduled probes and transitions to DISCONNECTED

#### Scenario: Submit failure while CONNECTED — enqueue succeeds
- **WHEN** a CONNECTED POST to /api/tts/jobs fails with connection-level IOException (not HTTP error response), and enqueue returns SUCCESS
- **THEN** system transitions to PROBING via notifySubmitFailed(); entry will drain on reconnect

#### Scenario: Submit failure while CONNECTED — enqueue fails
- **WHEN** a CONNECTED POST to /api/tts/jobs fails with connection-level IOException, and enqueue returns QUEUE_FULL or IO_ERROR
- **THEN** system still transitions to PROBING via notifySubmitFailed(); the entry is not durably persisted (caller receives the enqueue error)

#### Scenario: Submit failure while CONNECTED — HTTP error (no state transition)
- **WHEN** a CONNECTED POST to /api/tts/jobs returns HTTP 4xx or 5xx
- **THEN** notifySubmitFailed() is NOT called (server is reachable); connectivity state remains CONNECTED; entry is NOT enqueued; error propagates to caller via existing path

### Requirement: Drain and reconcile on reconnect
The system SHALL execute a cycle consisting of drain followed by reconcile on reconnect. Drain runs first: POST each queue entry sequentially, move to in-flight, remove from queue. If drain completes without error, reconcile runs next: check server status for each in-flight entry and download completed audio. If drain stops due to network error, reconcile does NOT run — the entire cycle stops and the system transitions to PROBING. The next successful health probe triggers a new cycle (drain then reconcile).

#### Scenario: Successful drain
- **WHEN** connectivity transitions to CONNECTED and queue has entries
- **THEN** system POSTs each entry sequentially, moves to in-flight on success, removes from queue via atomic replace

#### Scenario: Drain network error
- **WHEN** a POST fails during drain
- **THEN** system stops at current entry, transitions to PROBING, and initiates backoff recovery

#### Scenario: Reconcile completed job
- **WHEN** GET /api/tts/jobs/{id}/status returns "completed" for an in-flight entry
- **THEN** system downloads audio and removes entry from in-flight

#### Scenario: Reconcile failed/cancelled job
- **WHEN** GET /api/tts/jobs/{id}/status returns "failed" or "cancelled"
- **THEN** system removes entry from in-flight immediately

#### Scenario: Reconcile still-processing job
- **WHEN** GET /api/tts/jobs/{id}/status returns "queued" or "processing"
- **THEN** system skips this entry (leaves in in-flight) and continues to next; it will be re-checked on the next reconcile cycle

#### Scenario: Reconcile network error
- **WHEN** GET /api/tts/jobs/{id}/status fails with network error during reconcile
- **THEN** system stops reconcile at current entry, transitions to PROBING, and initiates backoff recovery (same pattern as drain network error)

#### Scenario: Reconcile download failure
- **WHEN** status is "completed" but audio download fails (network error or I/O error)
- **THEN** entry remains in in-flight (not removed). Network error: transitions to PROBING. I/O error: logs, stops cycle, schedules delayed retry via pollExecutor (ScheduledExecutorService) with generation guard. Audio will be re-downloaded on next successful reconcile cycle

#### Scenario: Reconcile download routes through cache manager
- **WHEN** reconcile downloads audio for a completed job
- **THEN** `AudioCacheManager.storeAudio(idempotencyKey, tmpFile)` is called instead of direct file rename; cache manager handles rename, metadata update, and eviction

#### Scenario: storeAudio rename failure during reconcile
- **WHEN** `AudioCacheManager.storeAudio()` throws IOException during reconcile
- **THEN** treated as DOWNLOAD_IO_ERROR — entry remains in in-flight, tmpFile is cleaned up, delayed retry is scheduled via pollExecutor (same as existing I/O error pattern)

### Requirement: Lifecycle scoped to ReaderFragment view
The queue subsystem SHALL start in `onViewCreated()` and shutdown in `onDestroyView()`. Start SHALL be idempotent (no-op if already running). Shutdown SHALL increment a generation counter to invalidate pending async continuations, unregister NetworkCallback, cancel probes, and interrupt drain. Queue/in-flight files persist across shutdown/restart cycles. Initial shutdown flag: true (queue starts in shutdown state on construction).

#### Scenario: Fragment destroyed during drain
- **WHEN** onDestroyView() is called while drain is in progress
- **THEN** system interrupts drain at current entry via shutdownNow(); partially-drained state is safe

#### Scenario: Fragment recreated
- **WHEN** onViewCreated() is called after prior onDestroyView()
- **THEN** system runs crash recovery, creates fresh cycleExecutor, registers NetworkCallback, and resumes monitoring

### Requirement: UI state via StateListener
The system SHALL provide a StateListener callback interface for UI state changes per chapter URL. States: IDLE, QUEUED, SUBMITTING, GENERATING, READY, OFFLINE_READY, ERROR. Priority: ERROR > OFFLINE_READY > READY > GENERATING > SUBMITTING > QUEUED > IDLE.

#### Scenario: Listener bootstrap
- **WHEN** addStateListener() is called
- **THEN** system fires onStateChanged for each chapter URL in queue/in-flight files; caller also calls getState(currentChapterUrl) for the active chapter

#### Scenario: Listener removal prevents callbacks
- **WHEN** removeStateListener() is called
- **THEN** no further callbacks fire, including any already posted to the main thread Handler (guarded by per-listener generation counter)

### Requirement: Play does not enqueue offline chapters
The pre-render-only Play flow SHALL NOT call the offline queue's enqueue or notifySubmitFailed methods. A cache miss while offline, any pre-rendered lookup miss, or a connectivity failure during the pre-render lookup SHALL leave the queue unchanged and return the Play not-ready result. ChapterPrefetcher remains an independent producer for prefetch work; queue draining, reconciliation, reconnect behavior, and entries already on the phone remain unchanged.

#### Scenario: Play is offline or audio is not rendered
- **WHEN** Play has no cached audio and connectivity is unavailable or the pre-rendered lookup does not return audio
- **THEN** no queue entry is written by Play, while entries previously queued by ChapterPrefetcher or another queue producer remain available for the existing drain and reconcile cycle

