## Component Architecture

### New: TtsOfflineQueue

Single class owning all offline queue state. Lives at `tts/TtsOfflineQueue.java`.

**State files** (all in `context.getFilesDir()`):
- `tts_job_queue.jsonl` — pending job entries, one JSON line each
- `tts_job_inflight.jsonl` — submitted-but-not-terminal entries with full payload

**Threading model**: reuses existing `TtsJobClient.pollExecutor` (2-thread `ScheduledExecutorService`) for health probes, scheduled backoff, and delayed retries. Adds one `cycleExecutor` (`Executors.newSingleThreadExecutor()`) dedicated to drain/reconcile cycles — guarantees serial execution by construction. File I/O falls into two categories:
- **Batch operations** (crash recovery): run on `pollExecutor`. Drain and reconcile run on `cycleExecutor`. `purgeExpired()` runs on whichever executor calls it (pollExecutor during recovery, cycleExecutor before drain). `atomicReplace()` is a utility method called from whichever executor invokes it (pollExecutor during crash recovery, cycleExecutor during drain/reconcile) — it is thread-safe via `fileLock`. These involve multi-line reads/rewrites and must not block the calling thread.
- **Single-line append** (`enqueue()`): runs synchronously on the calling thread under `fileLock`. A single append + fsync of ~2-5KB completes in <1ms on flash storage — dispatching to pollExecutor would add unnecessary latency and complexity for no safety benefit.

`start()` schedules batch work on pollExecutor and returns immediately. `shutdown()` performs direct teardown on the calling thread (increment generation, unregister callback, cancel probes, shutdownNow cycleExecutor, set flag) — all operations are fast and non-blocking. **Threading contract for `start()`/`shutdown()`**: both are `@MainThread` — only called from the main thread via `ReaderFragment.onViewCreated()` and `ReaderFragment.onDestroyView()` respectively. This is an explicit API contract (enforced by `@MainThread` annotation), not merely a runtime observation. Because they are single-threaded by contract, no synchronization is needed for the idempotency check or shutdown flag. The `synchronized fileLock` serializes all file mutations (both categories) to prevent concurrent writes.

**Public API**:
- `@MainThread start(Context context)` — increments `AtomicInteger generation`, captures the new value as `startGen` (stored as an instance field `volatile int activeGeneration` so that drain()/reconcile() running on cycleExecutor can read it for delayed retry guards), then submits crash recovery to `pollExecutor`. On recovery completion, the continuation checks `generation.get() == startGen` — if false (shutdown was called in between), the continuation is a no-op and does not register callbacks. If true, creates a fresh `cycleExecutor` FIRST, then registers `ConnectivityManager.NetworkCallback`, then re-checks `generation.get() == startGen` — if stale (shutdown happened between the first check and callback registration), immediately unregisters the callback and returns (no-op). If still current, checks current network state: if network is available, transitions connectivity state to PROBING and calls `probeHealth()`; if not, sets connectivity state to DISCONNECTED. The double-check closes the race window between the initial generation check and callback registration. cycleExecutor must exist before callback registration to ensure any immediate probe success has a valid executor to submit to. This generation guard prevents shutdown-during-start races: a stale continuation cannot re-enable callbacks after shutdown. All crash recovery disk I/O runs on pollExecutor (via the submitted Runnable), not on the calling thread of start(). Idempotent with explicit ordering: (1) check shutdown flag — if false (already started), return immediately without side effects; (2) set shutdown flag to false; (3) increment `generation` AtomicInteger and capture the new value as local `startGen`; (4) store `startGen` into `volatile int activeGeneration`; (5) submit crash recovery to pollExecutor. This ordering ensures the idempotency check precedes all mutation, the shutdown flag is cleared before generation increment so shutdown() can observe the started state, and `activeGeneration` is visible to other threads before any async work begins. Initial shutdown flag value: `true` (queue starts in shutdown state on construction; first `start()` call transitions to running). Restartable after `shutdown()` (shutdown flag is reset to true). Thread-safety: `@MainThread` contract (see threading model) — concurrent-caller races do not occur. No synchronization is needed for flag checks. Called from `ReaderFragment.onViewCreated()` via `TtsJobClient.startOfflineQueue(context)`, NOT from `getInstance()`.
- `@MainThread shutdown()` — increments `generation` (invalidating any pending start continuations), unregisters `NetworkCallback` (no-op if not registered), cancels scheduled health probes on `pollExecutor`, calls `cycleExecutor.shutdownNow()` if cycleExecutor is non-null (null-safe — cycleExecutor may not yet be created if shutdown races with start's async recovery), sets shutdown flag. Drain responds to interruption by stopping at the current entry — partially-drained state is safe (remaining entries stay in queue). Idempotent. Does not delete queue/in-flight files — state persists across shutdown/restart cycles. Next `start()` creates a fresh `cycleExecutor`. Called from `ReaderFragment.onDestroyView()` via `TtsJobClient.shutdownOfflineQueue()`.
- `enqueue(QueueEntry entry)` — synchronous atomic append + fsync under `fileLock`. Callable from any thread (including pollExecutor). The file I/O is a single-line append (~2-5KB) which completes in <1ms on flash storage — acceptable on the calling thread without dispatching to pollExecutor. Returns `EnqueueResult.SUCCESS`, `QUEUE_FULL`, `EXPIRED_ENTRY`, or `IO_ERROR`. On `IO_ERROR` (fsync or write failure), the entry is not durably persisted — caller treats this the same as a network error and shows the fallback error dialog. Queue capacity is 50 pending entries (queue file only — in-flight entries are not counted against the cap, since they've already been submitted to the server). On `QUEUE_FULL`, caller surfaces "too many chapters queued — connect to drain" in the UI and does not retry automatically.
- `getQueuedCount()` — returns current queue depth (for UI "X chapters queued" display). Callable from any thread. Reads the queue file under `synchronized (fileLock)` for consistency, same as `getState()`.
- `getState(String chapterUrl)` — returns the `TtsUiState` for a given chapter URL. Callable from any thread. File reads (queue and in-flight) are performed under `synchronized (fileLock)` to ensure a consistent snapshot — no torn reads from concurrent writes. Priority: checks in-flight first (GENERATING/SUBMITTING), then queue (QUEUED), then cache dir for existing `.opus` file (READY or OFFLINE_READY depending on connectivity state from the backoff state machine), then IDLE. Error state is set explicitly by drain/reconcile failures, not derived.
- `addStateListener(StateListener listener)` — registers a listener for UI state changes. Callback signature: `void onStateChanged(String chapterUrl, TtsUiState state)` — includes the chapter URL so the UI knows which chapter the state applies to. Called on main thread via `Handler(Looper.getMainLooper())`. On registration, the listener is immediately called once per unique chapter URL present in the queue and in-flight files: for each URL, `getState(chapterUrl)` is called (under `fileLock`) and the result is dispatched as `onStateChanged(chapterUrl, state)`. This bootstraps UI state for chapters that have queue/in-flight entries. However, the currently displayed chapter may NOT be in those files (it could be IDLE, or have cached audio with no pending work). Therefore, after calling `addStateListener()`, the caller MUST also call `getState(currentChapterUrl)` to establish the initial display state for the active chapter. This two-step pattern is the complete bootstrap contract: (1) `addStateListener()` fires callbacks for all tracked entries (queue + in-flight), (2) caller calls `getState()` for the current chapter to cover the case where it has no tracked entries. Subsequent callbacks fire when drain/reconcile/enqueue change the state of any chapter URL.
- `getConnectivityState()` — returns the current connectivity state from the backoff state machine (`DISCONNECTED`, `PROBING`, `BACKING_OFF`, or `CONNECTED`). Callable from any thread. This is a simple volatile field read — no synchronization, no I/O. Used by `TtsJobClient.submitAndPoll()` to decide online vs offline path.
- `notifySubmitFailed()` — called by `TtsJobClient.submitAndPoll()` when a CONNECTED POST fails. Transitions connectivity state to PROBING and calls `probeHealth()` internally. This method encapsulates the state transition + recovery initiation so that `TtsJobClient` does not need to access `probeHealth()` (which remains private). Callable from any thread. No-op if already in PROBING or BACKING_OFF state (avoids duplicate probe chains). This is the sole public entry point for reporting connectivity loss from outside the queue subsystem.
- `removeStateListener(StateListener listener)` — unregister. Removal is synchronous: after this call returns, no further `onStateChanged()` callbacks will be dispatched for this listener. Callbacks already posted to the main thread Handler but not yet executed are guarded by a generation check — `removeStateListener()` increments a per-listener generation counter, and the Handler Runnable checks the counter before invoking the callback. If the generation has advanced (listener was removed), the Runnable is a no-op. This guarantees no callbacks fire after `removeStateListener()` returns, even with queued Handler messages. Called from `ReaderFragment.onDestroyView()` before `shutdownOfflineQueue()` to prevent callbacks during teardown.

**Internal methods** (private):
- `drain()` — sequential submit loop: read entry → check if idempotency_key already exists in in-flight (if so, remove the duplicate from queue via atomicReplace and continue to next entry — runtime dedup from prior failed drain where in-flight write succeeded but queue removal failed) → POST → move to in-flight (fsync) → remove from queue (atomic replace) → next. Stops on first error. On network error: transitions connectivity state to PROBING and calls `probeHealth()` (which schedules the backoff retry loop — probeHealth() handles PROBING→CONNECTED or PROBING→BACKING_OFF→PROBING). On local I/O error (atomicReplace failure): logs error, stops cycle without transitioning to PROBING (disk errors are not connectivity problems), and captures the generation BEFORE scheduling: `final int scheduledGen = activeGeneration; pollExecutor.schedule(() -> { if (generation.get() == scheduledGen) { try { cycleExecutor.execute(this::runCycle); } catch (RejectedExecutionException e) { /* shutdown */ } } }, 30, TimeUnit.SECONDS)`. `scheduledGen` is a local variable captured by the lambda closure at schedule time — it is bound to the generation that was active when the I/O error occurred. If shutdown+restart happens before the 30s timer fires, `generation.get()` will have been incremented past `scheduledGen` and the retry is a no-op. `pollExecutor` (a `ScheduledExecutorService`) handles the delay; `cycleExecutor` (a plain `Executors.newSingleThreadExecutor()`) has no delayed scheduling API. This ensures local I/O failures are retried even without a connectivity event. Checks `Thread.interrupted()` between entries to honor `cycleExecutor.shutdownNow()`.
- `reconcile()` — for each in-flight entry: GET status → handle completed/failed/cancelled/404 per proposal contract. On network error: transitions to PROBING and calls `probeHealth()` (same pattern as drain). On local I/O error (atomicReplace failure): logs error, stops cycle without transitioning to PROBING (disk errors are not connectivity problems), and captures generation before scheduling: `final int scheduledGen = activeGeneration; pollExecutor.schedule(() -> { if (generation.get() == scheduledGen) { try { cycleExecutor.execute(this::runCycle); } catch (RejectedExecutionException e) { /* shutdown */ } } }, 30, TimeUnit.SECONDS)` — same pattern as drain() I/O retry, with `scheduledGen` captured outside the lambda at schedule time.
- `probeHealth()` — GET `/api/health` (runs on pollExecutor). On success: check `generation.get() == activeGeneration` — if stale (shutdown happened), discard result and do not submit cycle. If current: transition connectivity state to CONNECTED, reset backoff, submit a cycle Runnable (drain → reconcile) to `cycleExecutor`. If `cycleExecutor` rejects the submission (already shut down via `shutdownNow()`), catch `RejectedExecutionException` silently — this is expected during shutdown races. On failure: check `generation.get() == activeGeneration` before scheduling — if stale, do not reschedule (shutdown happened). If current: transition connectivity state to BACKING_OFF (matching the PROBING → BACKING_OFF edge), schedule next probe with backoff interval. When the backoff timer fires, the scheduled Runnable transitions state to PROBING (matching the BACKING_OFF → PROBING edge) before calling `probeHealth()` again. `cycleExecutor` is a `Executors.newSingleThreadExecutor()` — guarantees exactly one cycle runs at a time by construction. Multiple probe successes during a running cycle queue additional Runnables behind the current one; they execute serially. Since drain/reconcile read the current file state on each run, queued duplicate cycles are safe (idempotent — they find nothing to drain/reconcile and return immediately). No explicit locking, no pendingRerun flag, no race conditions.
- `onNetworkAvailable()` / `onNetworkLost()` — `NetworkCallback` handlers. Available transitions connectivity state to PROBING (matching the DISCONNECTED → PROBING edge in the backoff state machine), then triggers `probeHealth()`. Lost cancels scheduled probes and sets connectivity state to DISCONNECTED.
- `purgeExpired()` — removes entries older than 7 days from queue via `atomicReplace()`. Called from `start()` recovery (on pollExecutor) and before each `drain()` (on cycleExecutor) — callable from either executor, thread-safe via `fileLock`.
- `atomicReplace(File target, List<String> lines)` — write-to-temp + fsync + `File.renameTo()`. On failure at any step: if temp file was written, delete it (cleanup); throw IOException to caller. Callers handle atomicReplace IOException differently based on error type: drain/reconcile distinguish network errors (→ transition to PROBING for backoff retry) from local I/O errors (→ log, stop processing current cycle, but do NOT trigger PROBING — disk errors are not connectivity problems). Crash recovery logs and continues with the unmodified original file. purgeExpired logs and continues (stale entries will be retried on next cycle).

### Modified: TtsJobClient

**New methods**:
- `startOfflineQueue(Context context)` — calls `TtsOfflineQueue.start(context)`. Called from `ReaderFragment.onViewCreated()`.
- `shutdownOfflineQueue()` — calls `TtsOfflineQueue.shutdown()`. Called from `ReaderFragment.onDestroyView()`.
- `getOfflineQueue()` — returns the `TtsOfflineQueue` instance. This is the access path for ReaderFragment to call UI APIs: `addStateListener()`, `removeStateListener()`, `getState()`, `getQueuedCount()`. The TtsOfflineQueue instance is created in `TtsJobClient`'s constructor (not lazily) and is never null. ReaderFragment accesses it via `TtsJobClient.getInstance(context).getOfflineQueue()`.

The queue lifecycle is explicitly managed by the fragment view lifecycle: `onViewCreated()` → `startOfflineQueue()`, `onDestroyView()` → `shutdownOfflineQueue()`. The singleton (`getInstance()`) does NOT auto-start the queue — it only creates the `TtsOfflineQueue` instance. This avoids the restart ambiguity: the fragment always drives start/shutdown.

**Renamed/clarified methods**:
- Existing `cancelAll()` semantics unchanged — cancels active futures, clears active job IDs, sends DELETE for tracked jobs. This is `cancelActiveJobs()` conceptually. The method name stays `cancelAll()` to avoid a rename that touches all call sites for no behavioral change. The key contract change: `cancelAll()` does NOT call `TtsOfflineQueue.shutdown()`.

**Modified methods**:
- `submitAndPoll(String text, String chapterUrl)` — before submitting, check `TtsOfflineQueue.getConnectivityState()`. This reads the queue's cached connectivity state (maintained by the backoff state machine — DISCONNECTED, PROBING, BACKING_OFF, or CONNECTED). If state is not CONNECTED, the server is considered unreachable — call `offlineQueue.enqueue(...)` and map the result. This is NOT a fresh health check (which would add latency) — it reads the last-known state from the state machine. Note: `checkHealth()` is no longer called in the speak flow before `submitAndPoll()` (see ReaderFragment speak flow modification below). The connectivity state is updated exclusively by `probeHealth()` (the queue's internal health check) and `NetworkCallback`. When the queue has not yet started or has no connectivity information, the initial state is DISCONNECTED, which correctly triggers enqueue. Map the enqueue result:
  - `SUCCESS` → return `CompletableFuture.failedFuture(new TtsOfflineEnqueuedException())`. Caller's `.exceptionally()` checks `instanceof` and shows "Queued for when online".
  - `QUEUE_FULL` → return `CompletableFuture.failedFuture(new TtsQueueFullException())`. Caller's `.exceptionally()` checks `instanceof` and shows "Too many chapters queued — connect to drain".
  - `IO_ERROR` → return `CompletableFuture.failedFuture(new IOException("queue write failed"))`. Caller's existing error handler shows fallback dialog (same as network error).
  - `EXPIRED_ENTRY` → should not occur (fresh enqueue has current timestamp), but if it does, treat as IO_ERROR.
  
  If state IS CONNECTED, proceed with the existing online submit path (POST to server). If the POST fails (network error while CONNECTED), `submitAndPoll()` enqueues the entry to the offline queue BEFORE calling `offlineQueue.notifySubmitFailed()` — this guarantees the entry is durably persisted and will be retried on drain. `notifySubmitFailed()` transitions connectivity state to PROBING and initiates backoff recovery internally (`probeHealth()` remains private to TtsOfflineQueue). Without this enqueue-then-notify sequence, the entry would be lost (future completes exceptionally, no queue entry, no retry). The enqueue result determines the CompletableFuture outcome: `SUCCESS` → `CompletableFuture.failedFuture(new TtsOfflineEnqueuedException())` (caller shows "Queued for when online"), `QUEUE_FULL` → `CompletableFuture.failedFuture(new TtsQueueFullException())`, `IO_ERROR` → `CompletableFuture.failedFuture(new IOException(...))`. This means a CONNECTED submit failure is indistinguishable from an offline enqueue from the caller's perspective — both produce the same exception types. The UI state transitions to QUEUED (via StateListener) and the entry drains automatically on reconnect.

  The future does NOT block until drain — offline enqueue is fire-and-forget from the caller's perspective; drain/download happens asynchronously when connectivity returns via StateListener notifications.

**Unchanged methods**: `checkHealth()`, `pollUntilTerminal()`, `downloadAudio()`, `cancelJob()` — these are used by the drain/reconcile path internally and by existing callers. No signature changes.

### Modified: ReaderFragment

**onViewCreated()** — add `TtsJobClient.getInstance(requireContext()).startOfflineQueue(requireContext())` to start the queue subsystem.

**onDestroyView()** — call `client.getOfflineQueue().removeStateListener(listener)` to unregister the UI listener, then `client.shutdownOfflineQueue()` alongside existing `cancelAll()`. Listener must be removed before shutdown to prevent callbacks during teardown.

**TTS status display** — replace current ad-hoc status text with state machine driven by `client.getOfflineQueue().addStateListener()`. On registration, the fragment also calls `getState(currentChapterUrl)` to establish the initial UI state for the currently displayed chapter (the listener only bootstraps from queue/in-flight entries — the current chapter may have IDLE or cached READY state not in those files). The listener receives `(String chapterUrl, TtsUiState state)` pairs and updates the UI for the matching chapter URL accordingly. Exact UI placement deferred to spec phase (likely reuses existing status text area).

**Speak flow modification** — the existing `onS1MiniSelected()` calls `checkHealth()` first, and on failure (returns `false` or throws), shows `suggestFallback()` without ever calling `submitAndPoll()`. This bypasses the offline enqueue path entirely. The fix: remove the `checkHealth()` gate. `submitAndPoll()` now owns the entire reachability decision via `getConnectivityState()`. The modified flow is:
1. `onS1MiniSelected()` calls `submitAndPoll(text, chapterUrl)` directly (no `checkHealth()` call).
2. `submitAndPoll()` checks `getConnectivityState()` — if CONNECTED, POSTs to server; if not, enqueues offline.
3. On CONNECTED POST failure, `submitAndPoll()` enqueues and calls `notifySubmitFailed()`.
4. The `.exceptionally()` handler checks exception type: `TtsOfflineEnqueuedException` → show "Queued for when online" (not suggestFallback), `TtsQueueFullException` → show "Too many chapters queued", other exceptions → show `suggestFallback()` as before.

This removes the `checkHealth()` pre-flight entirely from the S1-mini speak path. The queue's backoff state machine provides a more accurate and lower-latency connectivity signal than a fresh HTTP health check (volatile read vs network round-trip). `checkHealth()` itself is unchanged (still used internally by other paths) but no longer called from ReaderFragment's speak flow.

**No changes to**: `executeNext()`, `executePrevious()`, provider selection flow. These continue calling `cancelAll()` which now only cancels active jobs without touching the queue subsystem.

## Data Flow

### Online submit (happy path)
```
User taps Speak → onS1MiniSelected()
→ submitAndPoll() → getConnectivityState() == CONNECTED → POST /api/tts/jobs → 201
→ pollUntilTerminal() → completed → downloadAudio() → .opus file
→ UI state: IDLE → GENERATING → READY
```

Note: `checkHealth()` is no longer called in the speak flow. The sole reachability decision point is `getConnectivityState()` inside `submitAndPoll()` — a volatile read, not a network call. This eliminates the pre-flight gate that previously bypassed `submitAndPoll()` (and thus the offline enqueue path) when the server was unreachable.

### Online submit failure (CONNECTED POST fails)
```
User taps Speak → onS1MiniSelected()
→ submitAndPoll() → getConnectivityState() == CONNECTED → POST /api/tts/jobs → network error
→ enqueue() → notifySubmitFailed() → PROBING → probeHealth()
→ UI state: IDLE → QUEUED (via StateListener, same as offline enqueue)
```

### Offline enqueue
```
User taps Speak → onS1MiniSelected()
→ submitAndPoll() → getConnectivityState() != CONNECTED → offlineQueue.enqueue()
→ UI state: IDLE → QUEUED
```

### Reconnect drain
```
ConnectivityManager → onNetworkAvailable() → probeHealth() succeeds
→ drain() → for each queue entry: POST → 200/201 → move to in-flight → remove from queue
→ reconcile() → for each in-flight: GET status → download if completed
→ UI state: QUEUED → SUBMITTING → GENERATING → READY
```

### Chapter navigation during offline
```
User swipes next → cancelAll() → cancels active futures
→ TtsOfflineQueue stays alive (not shutdown)
→ connectivity monitoring continues
→ queued entries for previous chapter remain in queue
→ UI state for new chapter: check cache → OFFLINE_READY or IDLE
```

## Queue Entry Schema

```json
{
  "chapter_url": "https://...",
  "text": "chapter content...",
  "voice": "s1_mini",
  "idempotency_key": "sha256(...)",
  "enqueued_at": 1712448000
}
```

The `enqueued_at` field (epoch seconds) drives 7-day expiry. The `idempotency_key` is precomputed at enqueue time using the existing formula: `sha256(normalizeUrl(chapterUrl) + "|" + sha256(text) + "|" + voice)`.

## In-Flight Entry Schema

```json
{
  "job_id": "server-assigned-id",
  "chapter_url": "https://...",
  "text": "chapter content...",
  "voice": "s1_mini",
  "idempotency_key": "sha256(...)",
  "submitted_at": 1712448060
}
```

Same as queue entry plus `job_id` and `submitted_at` (replacing `enqueued_at`). The full payload is retained for 404 re-enqueue.

## Backoff State Machine

```
DISCONNECTED ──[NetworkCallback: available]──→ PROBING
PROBING ──[/api/health 200]──→ CONNECTED (reset backoff, drain+reconcile)
PROBING ──[/api/health fail]──→ BACKING_OFF
BACKING_OFF ──[timer fires]──→ PROBING (interval *= 2, cap 60s, jitter 0-25%)
BACKING_OFF ──[NetworkCallback: lost]──→ DISCONNECTED (cancel timer)
CONNECTED ──[NetworkCallback: lost]──→ DISCONNECTED
CONNECTED ──[drain/reconcile/submit network error]──→ PROBING (enqueue if submit, then calls probeHealth())
```

Initial backoff interval: 2s. Multiplier: 2x. Cap: 60s. Jitter: uniform random 0-25% of current interval. Reset to 2s on successful health probe.

The CONNECTED → PROBING transition is triggered by three sources: `drain()` network error (internal), `reconcile()` network error (internal), and `notifySubmitFailed()` (public API, called by TtsJobClient). All three ultimately call `probeHealth()` to initiate recovery. `notifySubmitFailed()` is a no-op if already in PROBING or BACKING_OFF to prevent duplicate probe chains.

## File Mutation Patterns

### Append (enqueue, add to in-flight)
```java
synchronized (fileLock) {
    FileOutputStream fos = new FileOutputStream(file, true); // append mode
    fos.write((jsonLine + "\n").getBytes(StandardCharsets.UTF_8));
    fos.getFD().sync();
    fos.close();
}
```

### Remove (dequeue, remove from in-flight) — via atomicReplace()
```java
synchronized (fileLock) {
    List<String> remaining = readAllLines(file);
    remaining.remove(targetIndex);
    File temp = new File(file.getParent(), file.getName() + ".tmp");
    try {
        FileOutputStream fos = new FileOutputStream(temp);
        for (String line : remaining) {
            fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        }
        fos.getFD().sync();
        fos.close();
        if (!temp.renameTo(file)) {
            throw new IOException("rename failed");
        }
    } catch (IOException e) {
        temp.delete(); // cleanup on any failure
        throw e;       // propagate to caller
    }
}
```

### Crash recovery (on start)
```java
List<String> lines = readAllLines(file);
List<String> valid = new ArrayList<>();
for (String line : lines) {
    try { new JSONObject(line); valid.add(line); }
    catch (JSONException e) { break; } // truncate from first malformed line
}
if (valid.size() < lines.size()) {
    atomicReplace(file, valid); // rewrite without malformed tail
}
```

## Crash-Time Deduplication

After a crash, an entry may exist in both the queue and in-flight files (from the drain step 3 crash window: in-flight write succeeded, queue removal didn't complete). On `start()`, crash recovery deduplicates by scanning both files:

- For each in-flight entry, check if a queue entry with the same `idempotency_key` exists.
- If found in both: remove from queue (atomic replace). The in-flight copy is authoritative — the job was already submitted to the server.
- This runs after JSON validation but before `purgeExpired()`.

## 404 Re-Enqueue TTL

When a 404 reconciliation re-enqueues an entry from in-flight back to queue, the `enqueued_at` timestamp is set to the current time (not the original enqueue time). Rationale: the entry was already submitted and processed by the server — it's being re-submitted as new work. Using the original timestamp would cause entries that spent days in-flight to be immediately expired on re-enqueue.

## Alternatives Considered

### SQLite instead of JSONL
Rejected. SQLite adds schema migration complexity, WAL/journal configuration, and a library dependency for a queue with max 50 entries and ~250KB. JSONL with atomic replace is simpler, sufficient, and avoids the migration tax on a personal app.

### WorkManager for background drain
Rejected. Adds battery/permission complexity (foreground service notification, battery optimization exemptions). The queue persists to disk — drain resumes on next reader screen open. Acceptable latency for a personal reading app.

### Single cancelAll() with conditional shutdown
Rejected. Adding a boolean parameter (`cancelAll(boolean shutdownQueue)`) is fragile — every caller must pass the right value. Two methods with distinct names make the contract self-documenting and prevent accidental queue teardown during chapter navigation.

### ConnectivityManager polling instead of callback
Rejected. Callback-based `NetworkCallback` is the modern Android API (API 21+). Polling `getActiveNetworkInfo()` is deprecated and wastes battery. The callback fires on actual network state changes, which is exactly the trigger we need for health probing.
