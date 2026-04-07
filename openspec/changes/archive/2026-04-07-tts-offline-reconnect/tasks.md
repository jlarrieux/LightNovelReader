# TTS Offline/Reconnect — Implementation Tasks

## T1: Create TtsOfflineQueue class with file I/O primitives
- [ ] Create `tts/TtsOfflineQueue.java`
- [ ] Queue entry and in-flight entry JSON serialization/deserialization
- [ ] `enqueue()` — atomic append + fsync under fileLock, returns EnqueueResult (SUCCESS/QUEUE_FULL/EXPIRED_ENTRY/IO_ERROR)
- [ ] `atomicReplace()` — write-to-temp + fsync + renameTo
- [ ] `readAllLines()` helper for reading JSONL files under fileLock
- [ ] `purgeExpired()` — remove entries older than 7 days
- [ ] Crash recovery — validate JSON lines, truncate malformed tail, crash-time deduplication (queue vs in-flight)
- [ ] `getQueuedCount()` and `getState(chapterUrl)` query methods with spec priority: ERROR > OFFLINE_READY > READY > GENERATING > SUBMITTING > QUEUED > IDLE
- [ ] EnqueueResult enum, TtsUiState enum (IDLE, QUEUED, SUBMITTING, GENERATING, READY, OFFLINE_READY, ERROR)
- [ ] Unit tests: enqueue appends valid JSON with fsync; QUEUE_FULL at 50 entries; purgeExpired removes >7d; crash recovery truncates malformed tail; dedup removes queue entry when in-flight has same idempotency_key; getState returns correct priority per spec (ERROR > OFFLINE_READY > READY > GENERATING > SUBMITTING > QUEUED > IDLE)

**Specs**: tts-offline-queue (Persistent queue with atomic durability, In-flight tracking with full payload)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueue.java`

## T2: Add connectivity monitoring and backoff state machine
- [ ] ConnectivityState enum (DISCONNECTED, PROBING, BACKING_OFF, CONNECTED) with volatile field + getConnectivityState()
- [ ] `@MainThread start(Context)` — generation guard, crash recovery on pollExecutor, cycleExecutor creation, NetworkCallback registration, initial connectivity check
- [ ] `@MainThread shutdown()` — generation increment, unregister callback, cancel probes, shutdownNow cycleExecutor
- [ ] `onNetworkAvailable()` / `onNetworkLost()` — NetworkCallback handlers
- [ ] `probeHealth()` — GET /api/health on pollExecutor, state transitions (PROBING→CONNECTED or PROBING→BACKING_OFF), backoff scheduling with jitter
- [ ] `notifySubmitFailed()` — public API for CONNECTED→PROBING transition, no-op if already PROBING/BACKING_OFF
- [ ] Idempotency: shutdown flag (initial: true), generation-based continuation guards
- [ ] Unit tests: start() idempotent; shutdown() increments generation; backoff doubles 2s→60s cap with jitter; notifySubmitFailed() no-op when PROBING/BACKING_OFF; NetworkCallback transitions match state machine; start() after shutdown() creates fresh cycleExecutor

**Specs**: tts-offline-queue (Connectivity monitoring via backoff state machine, Lifecycle scoped to ReaderFragment view)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueue.java`
**Depends on**: T1

## T3: Add drain and reconcile cycle
- [ ] `runCycle()` — calls drain() then reconcile() sequentially on cycleExecutor
- [ ] `drain()` — sequential POST loop with idempotency dedup, crash-safe two-step transfer, stops on network error (→PROBING) or I/O error (delayed retry via pollExecutor)
- [ ] `reconcile()` — for each in-flight: GET status, handle completed (download + remove), failed/cancelled (remove), still-processing (skip), 404 (re-enqueue with QUEUE_FULL/IO_ERROR handling), network error (→PROBING), download failure (entry stays)
- [ ] Thread.interrupted() checks between entries for shutdown responsiveness
- [ ] If drain stops due to network error, reconcile does NOT run
- [ ] Unit tests: drain POSTs sequentially, moves to in-flight then removes from queue; drain network error stops without reconcile; drain I/O error schedules delayed retry via pollExecutor with generation guard; reconcile handles all 5 status outcomes; 404 + QUEUE_FULL leaves entry in in-flight; download failure leaves entry in in-flight; Thread.interrupted() checked between entries
- [ ] Integration test: full drain→reconcile cycle with mock server responses

**Specs**: tts-offline-queue (Drain and reconcile on reconnect)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueue.java`
**Depends on**: T2

## T4: Add StateListener callback interface
- [ ] `addStateListener(StateListener)` — register, bootstrap callbacks for tracked entries via getState() under fileLock, dispatch on main thread via Handler
- [ ] `removeStateListener(StateListener)` — per-listener generation counter, synchronous removal guarantee
- [ ] Fire StateListener callbacks from drain/reconcile/enqueue state changes
- [ ] StateListener interface: `void onStateChanged(String chapterUrl, TtsUiState state)`
- [ ] Unit tests: addStateListener fires bootstrap for each tracked URL; removeStateListener prevents all future callbacks including queued Handler messages; callbacks on main thread; enqueue/drain/reconcile trigger notifications

**Specs**: tts-offline-queue (UI state via StateListener)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsOfflineQueue.java`
**Depends on**: T3

## T5: Modify TtsJobClient for offline queue integration
- [ ] Add TtsOfflineQueue field (created eagerly in constructor)
- [ ] Add `startOfflineQueue(Context)`, `shutdownOfflineQueue()`, `getOfflineQueue()` methods
- [ ] Modify `submitAndPoll()`: check getConnectivityState(), enqueue if not CONNECTED, enqueue + notifySubmitFailed() on connection-level IOException, pass through HTTP 4xx/5xx errors
- [ ] Add TtsOfflineEnqueuedException and TtsQueueFullException exception classes
- [ ] Ensure cancelAll() does NOT call shutdown
- [ ] Unit tests: submitAndPoll enqueues when not CONNECTED; enqueues + notifySubmitFailed on connection IOException; does NOT enqueue on HTTP 4xx/5xx; SUCCESS→TtsOfflineEnqueuedException; QUEUE_FULL→TtsQueueFullException; IO_ERROR→IOException; cancelAll does not shutdown queue; getOfflineQueue() non-null; startOfflineQueue/shutdownOfflineQueue delegate correctly

**Specs**: tts-job-client delta (Connectivity-aware submit routing, Queue lifecycle delegation, Queue instance access)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/TtsJobClient.java`
**Depends on**: T4

## T6: Modify ReaderFragment for offline queue UX
- [ ] onViewCreated(): call startOfflineQueue(context)
- [ ] onDestroyView(): removeStateListener(), then shutdownOfflineQueue() alongside cancelAll()
- [ ] Remove checkHealth() gate from onS1MiniSelected() — call submitAndPoll() directly
- [ ] Update .exceptionally() handler: TtsOfflineEnqueuedException → "Queued for when online", TtsQueueFullException → "Too many chapters queued — connect to drain", others → suggestFallback()
- [ ] Register StateListener via client.getOfflineQueue().addStateListener(), call getState(currentChapterUrl) for initial state
- [ ] Update TTS status display based on StateListener onStateChanged callbacks
- [ ] Integration test: speak flow while offline enqueues and shows correct message; speak flow online submits directly; listener teardown order (removeStateListener before shutdownOfflineQueue)

**Specs**: reader-ux delta (Speak flow bypasses checkHealth, Exception-type-specific error handling, TTS status driven by StateListener, Offline queue lifecycle in fragment)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java`
**Depends on**: T5
