# Chapter Prefetching — Design

## Architecture

ChapterPrefetcher is a standalone class (not a singleton — one instance per ReaderFragment lifecycle) that orchestrates background N+1 TTS prefetching. It composes existing components without modifying them.

```
ReaderFragment.loadNovelContent() callback
    │ nextLink non-empty
    ▼
ChapterPrefetcher.prefetch(nextLink, synonyms, blocklist)
    │
    ├─ WiFi check → skip if WiFi-only and not on WiFi
    │
    ├─ Step 1: URLHandler.handleURL(nextLink, synonyms, blocklist)
    │           → WebParserResponse { text, next, prev }
    │
    ├─ Cache check: buildIdempotencyKey(nextLink, text, VOICE)
    │               → AudioCacheManager.has(key) → skip if cached
    │
    └─ Step 2: TtsJobClient.submitJob(text, nextLink)
               → store jobId
               → pollUntilTerminal(jobId)
               → downloadAudio(jobId, key)
               → audio cached, done

ReaderFragment.loadNovelContent() callback (new chapter)
    │
    ▼
ChapterPrefetcher.cancelPrefetch()
    ├─ future.cancel(true)
    └─ TtsJobClient.cancelJob(jobId) if jobId known
```

## Data Model

### ChapterPrefetcher fields

```java
private final Context context;
private final TtsJobClient ttsClient;
private final AudioCacheManager cacheManager;
private final ExecutorService prefetchExecutor; // single-thread
private volatile Future<?> activeFuture; // from prefetchExecutor.submit()
private volatile String activeJobId; // server job ID for cancellation
private final AtomicInteger generation = new AtomicInteger(0); // scopes each prefetch run
```

No persistent state. All state is in-memory and scoped to the fragment lifecycle.

## Key Operations

### `prefetch(String nextLink, Set<String> synonyms, Set<String> blocklist)`

1. Cancel any active prefetch (`cancelPrefetch()`)
2. Increment generation: `int gen = generation.incrementAndGet();` (local variable — checked by pipeline steps via `generation.get() != gen`)
3. Check WiFi-only setting: `context.getSharedPreferences("tts_config", MODE_PRIVATE).getBoolean("tts_prefetch_wifi_only", false)`. If true, check `ConnectivityManager` for WiFi transport. If not on WiFi, return (no-op)
3. Submit pipeline to `prefetchExecutor`:
   a. Check generation: `if (generation.get() != gen) return`
   b. Fetch content: `WebParserResponse response = URLHandler.getInstance().handleURL(nextLink, synonyms, blocklist).get()` (blocking on executor thread)
   c. Check generation: `if (generation.get() != gen) return`
   d. Compute key: `ttsClient.buildIdempotencyKey(nextLink, response.text.toString(), "s1-mini")` (voice literal — same value used by TtsJobClient internally; no public VOICE constant exists)
   e. Cache check: `cacheManager.has(key)` → if true, return (already cached)
   f. Check generation: `if (generation.get() != gen) return`
   g. Connectivity check: if `ttsClient.getOfflineQueue().getConnectivityState() != CONNECTED`, enqueue to offline queue via `ttsClient.getOfflineQueue().enqueue(nextLink, text, "s1-mini", key)` and return — no submitJob/poll/download. Otherwise, try submit: `TtsJob job = ttsClient.submitJob(text, nextLink).get()`. If submitJob throws a connection-level exception (SocketException, UnknownHostException, SocketTimeoutException), enqueue to offline queue + call `ttsClient.getOfflineQueue().notifySubmitFailed()` and return (same routing as submitAndPoll). If submitJob throws a non-connection error (server 4xx/5xx, JSON error), catch and return — prefetch silently fails
   h. Store job ID atomically: `synchronized(this) { if (generation.get() == gen) activeJobId = job.getJobId(); else { ttsClient.cancelJob(job.getJobId()); return; } }` — if generation changed during submit, cancel the just-submitted job immediately and bail
   i. Poll: `ttsClient.pollUntilTerminal(activeJobId).get()`
   j. Check generation: `if (generation.get() != gen) return`
   k. Download: `ttsClient.downloadAudio(activeJobId, key).get()`
4. Store the `Runnable` handle as `activeFuture` (a `Future<?>` from `prefetchExecutor.submit()`)

All `.get()` calls block on the single-thread executor. Cancellation uses an `AtomicInteger generation` counter: each `prefetch()` call captures a generation value, and checks `generation.get() != gen` between every pipeline step. `cancelPrefetch()` increments generation to invalidate running pipelines. `Future<?>.cancel(true)` from `executor.submit()` provides secondary thread interruption for blocking I/O.

### `cancelPrefetch()`

1. Increment generation: `generation.incrementAndGet()` — invalidates any running pipeline (stale generation check fails)
2. If `activeFuture != null`: `activeFuture.cancel(true)` — interrupts executor thread (secondary mechanism for blocking I/O)
3. If `activeJobId != null`: `ttsClient.cancelJob(activeJobId)` — sends DELETE to server
4. Reset: `activeFuture = null`, `activeJobId = null`

### `shutdown()`

1. `cancelPrefetch()`
2. `prefetchExecutor.shutdownNow()`

Called from `ReaderFragment.onDestroyView()`.

## Integration with ReaderFragment

### Lifecycle

- `onViewCreated()`: create `ChapterPrefetcher` instance (passing context, TtsJobClient, AudioCacheManager)
- `loadNovelContent()` success callback (after `currentLink`, `nextLink` set): call `prefetcher.prefetch(nextLink, freeNovelSynonyms, blockedStringsSet)` if `nextLink` is non-empty
- `onDestroyView()`: call `prefetcher.shutdown()`

### Cancellation trigger

`cancelPrefetch()` is called at the start of each `prefetch()` invocation. This covers:
- Sequential navigation (next/prev): old prefetch cancelled, new one starts
- URL bar navigation: `loadNovelContent()` callback triggers new prefetch which cancels old

No separate "jump detection" logic needed — every new prefetch cancels the previous one.

## Threading

- `prefetchExecutor`: single-thread `Executors.newSingleThreadExecutor()`, dedicated to prefetch work
- All network I/O (content fetch, TTS submit, poll, download) runs on this thread via blocking `.get()`
- `cancelPrefetch()` can be called from any thread (UI or executor) — `future.cancel(true)` and `cancelJob()` are thread-safe
- `activeFuture` and `activeJobId` are `volatile` for cross-thread visibility

## Error Handling

| Error | Behavior |
|-------|----------|
| Content fetch fails (network, parse) | Log warning, prefetch silently fails. User's manual flow is unaffected |
| TTS submit fails (server error) | Log warning, prefetch fails. If connection error, entry may be enqueued offline |
| Poll timeout (10 min) | Prefetch future completes exceptionally, no user impact |
| Download fails | Log warning. Audio is not cached — user will generate it on demand when they reach that chapter. No automatic retry |
| Prefetch cancelled mid-flight | Generation check fails between steps → early return. `InterruptedException`/`CancellationException` from `.get()` caught and ignored. Server job cancelled via DELETE. Stale pipeline cannot set `activeJobId` because it checks generation before storing |

All errors are non-fatal. Prefetch is best-effort — failure never affects the user's current reading experience.

## Decisions

| Decision | Choice | Rationale |
|----------|--------|-----------|
| Blocking `.get()` on executor | Yes | Simpler than chained futures; single dedicated thread means no concurrency issues |
| One instance per fragment | Yes | Lifecycle matches fragment; no stale state across recreations |
| Cancel-before-prefetch | Yes | Eliminates need for "jump detection" — every new chapter cancels the previous prefetch |
| No offline queue removal on cancel | Keep queued entries | Offline queue entries represent durable user intent; prefetch entries are indistinguishable from user entries once enqueued |
| WiFi check via ConnectivityManager | Direct API | Simple, no dependency on TtsOfflineQueue connectivity state |
