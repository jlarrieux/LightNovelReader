## MODIFIED Requirements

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

## ADDED Requirements

### Requirement: Play does not enqueue offline chapters
The pre-render-only Play flow SHALL NOT call the offline queue's enqueue or notifySubmitFailed methods. A cache miss while offline, any pre-rendered lookup miss, or a connectivity failure during the pre-render lookup SHALL leave the queue unchanged and return the Play not-ready result. ChapterPrefetcher remains an independent producer for prefetch work; queue draining, reconciliation, reconnect behavior, and entries already on the phone remain unchanged.

#### Scenario: Play is offline or audio is not rendered
- **WHEN** Play has no cached audio and connectivity is unavailable or the pre-rendered lookup does not return audio
- **THEN** no queue entry is written by Play, while entries previously queued by ChapterPrefetcher or another queue producer remain available for the existing drain and reconcile cycle

## REMOVED Requirements

<!-- archive-guard:removed-scenario-v1 {"requirement":"Persistent queue with atomic durability","scenario":"Enqueue while offline"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Persistent queue with atomic durability","scenario":"Queue full","sentence":"- **THEN** system returns QUEUE_FULL without writing; caller displays \"Too many chapters queued — connect to drain\"","replacement":"- **THEN** system returns QUEUE_FULL without writing; the queue-producing caller displays \"Too many chapters queued — connect to drain\""} -->
