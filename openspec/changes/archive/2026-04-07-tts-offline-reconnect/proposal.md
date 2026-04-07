## Why

The TTS job client currently has no resilience against connectivity loss. When the WireGuard tunnel drops or the server becomes unreachable mid-session, in-flight jobs fail silently, the user gets a generic error, and any pending work is lost. On a mobile device over cellular, intermittent connectivity is the norm — the app needs to queue requests locally, reconcile in-flight jobs on reconnect, and keep cached audio playing uninterrupted regardless of server reachability.

## What Changes

### Queue durability and crash safety

Add a local job queue backed by `context.getFilesDir() + "/tts_job_queue.jsonl"` (one JSON line per entry). Durability contract:

- **Atomic append**: each enqueue writes one complete line + newline, then calls `FileOutputStream.getFD().sync()` before returning. Under normal operation this prevents partial lines from being visible to readers.
- **Single-writer lock**: all queue reads/writes go through `TtsOfflineQueue`, which holds a `synchronized` lock on the queue file. Only `TtsJobClient` calls into `TtsOfflineQueue`; no concurrent writers.
- **Crash recovery on read**: if the app is killed between the write and the fsync (the one window where a partial line can exist on disk), the next startup/drain validates each line as JSON and truncates any trailing malformed line. This is the defensive fallback — at most one entry can be lost per crash, which is acceptable for best-effort buffering.
- **Atomic replace protocol**: all file mutations that remove or reorder entries (queue entry removal, in-flight entry removal) use write-to-temp + fsync temp + `File.renameTo()` (atomic rename on Android/Linux same-filesystem). If the app crashes before rename completes, the original file is intact — no entries lost. The temp file is written to the same directory as the target (`getFilesDir()`) to guarantee same-filesystem rename atomicity.
- **Write-then-delete ordering**: on drain, each entry is submitted, server response confirmed (200/201), then that single line is removed from the file (write remaining lines to temp file + fsync temp + atomic rename over original). If the app dies between submit success and local delete, the entry survives and will be resubmitted on next drain. Server idempotency (200 on duplicate key) ensures no double-synthesis.
- **Delivery guarantee boundary**: at-least-once delivery applies to entries that have been successfully written and fsynced to the queue file, and that have not exceeded the 7-day expiry. Two explicit exclusions: (1) an entry lost to a crash-before-fsync is outside the guarantee — this is the best-effort buffering boundary, and (2) entries older than 7 days are silently discarded on startup/drain as a design choice, not a delivery failure. This single semantic boundary — "fsynced and non-expired" — is what implementation and regression tests should assert against.
- Uses `getFilesDir()` (not `getCacheDir()`) so the queue survives Android cache eviction. No SQLite — no schema migration needed.

### Queue bounds and retention

- **Max entries**: 50 queued jobs. If the queue is full, new enqueue attempts return a "queue full" error surfaced in the UI ("too many chapters queued — connect to drain").
- **Entry expiry**: entries older than 7 days are discarded on startup/drain (stale chapter text is likely outdated or already read).
- **Max file size**: implicitly bounded by 50 entries (each entry is ~2-5 KB of chapter text + metadata, so ~250 KB max). No explicit byte cap needed.

### Connectivity monitoring and health probing

Integrate Android `ConnectivityManager.NetworkCallback` to detect network-layer changes (wifi/cellular up/down) as a trigger to initiate server health probing. ConnectivityManager signals network-layer changes only — backend reachability is still verified via `/api/health` with exponential backoff.

- **Backoff parameters**: initial 2s, multiplied by 2 each failure, capped at 60s, with 0-25% random jitter per attempt.
- **Reset condition**: successful `/api/health` response resets backoff to initial interval.
- **"Network up, backend down" handling**: ConnectivityManager callback triggers a health probe; if probe fails, backoff continues. No drain until health probe succeeds.
- **"Network down, backend irrelevant"**: ConnectivityManager reports no network — skip health probing entirely, wait for next network callback.
- **Callback lifecycle ownership**: `NetworkCallback` is registered in `TtsOfflineQueue.start(context)` and unregistered in `TtsOfflineQueue.shutdown()`. Two distinct APIs on `TtsJobClient` with separate lifecycle semantics:
  - `cancelActiveJobs()` — cancels in-progress TTS work (polling, downloads) for the current chapter. Called on chapter navigation (next/previous). Does NOT stop the offline queue, connectivity monitoring, or drain. The queue subsystem survives chapter transitions.
  - `shutdownOfflineQueue()` — tears down the entire offline queue subsystem: unregisters `NetworkCallback`, cancels health probing and drain, stops `TtsOfflineQueue`. Called only from `ReaderFragment.onDestroyView()` when the reader screen is actually being destroyed.
  
  The existing `cancelAll()` in `TtsJobClient` maps to `cancelActiveJobs()` — it remains a job-level operation. `shutdownOfflineQueue()` is a new teardown method with fragment-destruction scope only.

### Reconnect reconciliation for orphaned jobs

On reconnect (health probe succeeds after being offline), reconcile any jobs that were submitted but never reached a terminal state:

- **Persistence of in-flight set**: `TtsOfflineQueue` maintains a companion file `tts_job_inflight.jsonl` listing in-flight entries — each line contains the server-assigned job ID **and** the full original payload (chapter URL, text, voice, idempotency key). This file uses the same atomic-write/fsync contract as the queue. Storing the full payload (not just the job ID) is required because the queue entry is deleted after successful submit, so 404 reconciliation cannot refer back to the queue.
- **Reconciliation flow**: for each in-flight entry, call `GET /api/tts/jobs/{id}/status`:
  - **Completed**: download audio to `tts_audio/`, confirm file persisted, then remove from in-flight (write-to-temp + fsync + atomic rename). The in-flight entry is the recovery handle — it stays until download is durably saved.
  - **Failed/cancelled**: remove from in-flight immediately (write-to-temp + fsync + atomic rename). No download to protect.
  - **Still processing**: leave in in-flight list, resume normal polling.
  - **404 (server lost the job)**: re-enqueue the original payload to the queue file (append + fsync) FIRST, then remove from in-flight (write-to-temp + fsync + atomic rename). Enqueue-before-remove ensures that if the app crashes between the two writes, the entry exists in both places (harmless duplicate on next drain — server deduplicates via idempotency key) rather than in neither place (lost).

### At-least-once delivery with defined failure boundary

The at-least-once guarantee applies to entries within the delivery boundary: fsynced and non-expired (see "Delivery guarantee boundary" above). Queue drain ordering and failure semantics:

1. Read entry from queue
2. Submit to server (POST `/api/tts/jobs`)
3. If server returns 200 or 201: add job ID + full original payload to in-flight set (fsync), then remove entry from queue (write-to-temp + fsync + atomic rename). If app dies between in-flight write and queue removal, entry stays in queue and will be resubmitted — server deduplicates via idempotency key (returns 200).
4. If server returns error (5xx, timeout, network failure): stop drain, re-enter backoff. Entry remains in queue.
5. Drain processes entries sequentially (no parallel submits) to keep ordering and failure boundaries simple.

### UI state machine

ReaderFragment TTS status follows a deterministic state machine:

| State | Display | Entry condition |
|---|---|---|
| `IDLE` | (no indicator) | No TTS activity |
| `QUEUED` | "Queued for when online" | Enqueued locally, server unreachable |
| `SUBMITTING` | "Submitting..." | Drain in progress, entry being sent |
| `GENERATING` | "Generating..." | Job submitted, polling for completion |
| `READY` | "Ready" | Audio downloaded, playable |
| `OFFLINE_READY` | "Server unreachable -- cached audio available" | Server unreachable but cached `.opus` exists |
| `ERROR` | "TTS failed" | Terminal failure (job failed, max retries) |

**Priority when multiple states apply**: `ERROR` > `OFFLINE_READY` > `READY` > `GENERATING` > `SUBMITTING` > `QUEUED` > `IDLE`. If the current chapter has cached audio AND the queue has entries for other chapters, show `OFFLINE_READY` for the current chapter (most actionable info).

### Cached audio offline playback

Already-downloaded `.opus` files in `tts_audio/` continue to play without interruption when offline. No change to playback path.

## Open Questions — Resolved

1. **Encryption at rest**: No. Chapter text is user-visible content already stored unencrypted in the WebView cache. The queue file has the same threat model. If device encryption is needed, it's an OS-level concern, not app-level.
2. **Processing lifetime**: Queue drain and health probing operate only while the ReaderFragment view is active — not tied to app foreground/background boundaries. Concretely: `TtsOfflineQueue.start(context)` is called from `TtsJobClient` initialization (which happens in `ReaderFragment.onViewCreated()`), and `TtsOfflineQueue.shutdown()` is called from `TtsJobClient.shutdownOfflineQueue()` (which is called only from `ReaderFragment.onDestroyView()`). Chapter navigation calls `cancelActiveJobs()` which cancels in-progress TTS work but does NOT stop the queue subsystem — connectivity monitoring, health probing, and drain survive chapter transitions. No `WorkManager` or background service — processing is strictly scoped to the reader screen's view lifecycle. This avoids battery/permission complexity.
3. **Dedupe key scope**: Per the existing `tts-job-client` spec, the idempotency key is `sha256(normalizeUrl(chapterUrl) + "|" + sha256(text) + "|" + voice)`. This is per-chapter, per-voice, per-text-content. No change to the existing contract.

## Capabilities

### New Capabilities
- `tts-offline-queue`: Local persistent queue for TTS job requests during offline periods, with atomic append/fsync durability, bounded capacity (50 entries, 7-day expiry), automatic drain on reconnect with at-least-once delivery, backoff-based server probing with jitter, and in-flight job reconciliation with persistent tracking

### Modified Capabilities
- `tts-job-client`: Add connectivity awareness — TtsJobClient must check reachability before submitting, enqueue locally when unreachable, reconcile orphaned jobs on reconnect, and manage `TtsOfflineQueue` lifecycle
- `reader-ux`: Add deterministic TTS state machine in ReaderFragment with offline/connectivity state indicators: IDLE, QUEUED, SUBMITTING, GENERATING, READY, OFFLINE_READY, ERROR

## Impact

- **New file:** `tts/TtsOfflineQueue.java` — persistent queue, connectivity listener, in-flight tracking, drain logic
- **Modified:** `tts/TtsJobClient.java` — connectivity-aware submit path, reconnect reconciliation, queue lifecycle management
- **Modified:** `fragments/ReaderFragment.java` — TTS state machine UI with deterministic transitions
- **Dependency:** `ConnectivityManager` (Android framework, no new library dependencies)
- **Dependency:** Existing `tts_audio/` cache directory for offline playback
- **No database schema changes** — queue uses flat JSONL files in app files dir, not SQLite
- **No breaking changes** — Voice Aloud Reader fallback path is unaffected
