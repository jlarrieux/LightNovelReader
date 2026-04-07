# Chapter Prefetching — Implementation Tasks

## T1: Create ChapterPrefetcher class with prefetch pipeline
- [ ] Create `tts/ChapterPrefetcher.java` with fields: context, ttsClient, cacheManager, prefetchExecutor (single-thread), activeFuture (volatile Future<?>), activeJobId (volatile String), generation (AtomicInteger)
- [ ] Constructor: accepts Context, TtsJobClient, AudioCacheManager
- [ ] `prefetch(String nextLink, Set<String> synonyms, Set<String> blocklist)`: cancel previous, increment generation, check WiFi-only pref, submit pipeline to executor
- [ ] Pipeline steps: (a) generation check, (b) fetch content via URLHandler.handleURL().get(), (c) generation check, (d) compute idempotency key via buildIdempotencyKey(nextLink, text, "s1-mini"), (e) cache check via cacheManager.has(key), (f) generation check, (g) connectivity check — if not CONNECTED enqueue to offline queue and return, else submitJob().get(), (h) atomic jobId store under synchronized(this) with generation guard (cancel just-submitted job if stale), (i) pollUntilTerminal().get(), (j) generation check, (k) downloadAudio().get()
- [ ] Connection error handling: SocketException/UnknownHostException/SocketTimeoutException from submitJob → enqueue via `ttsClient.getOfflineQueue().enqueue(nextLink, text, "s1-mini", key)` + `ttsClient.getOfflineQueue().notifySubmitFailed()`
- [ ] All errors caught and logged (non-fatal, no user impact)
- [ ] WiFi check: `ConnectivityManager.getActiveNetwork()` + `getNetworkCapabilities()` + `hasTransport(TRANSPORT_WIFI)`
- [ ] Terminal status gate: after pollUntilTerminal().get(), check job status — if FAILED/CANCELED, log warning and return (do NOT call downloadAudio). Only proceed to download on COMPLETED
- [ ] Unit tests: prefetch with empty nextLink (no-op), WiFi-only skip, cache hit skip, generation cancellation between steps, offline enqueue when not CONNECTED, connection error enqueue + notifySubmitFailed, poll returns FAILED status (no download attempted), poll timeout (silent fail), download failure (silent fail)

**Specs**: chapter-prefetch (Two-step pipeline, Cache-aware skip, Offline routing parity, WiFi-only preference, Non-fatal error handling)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcher.java`, `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java`

## T2: Add cancellation with generation-scoped job ownership
- [ ] `cancelPrefetch()`: increment generation, activeFuture.cancel(true), synchronized(this) { cancelJob(activeJobId) if non-null, reset activeJobId }
- [ ] `shutdown()`: cancelPrefetch() + prefetchExecutor.shutdownNow()
- [ ] Unit tests: cancel invalidates generation (pipeline stops at next check), cancel sends DELETE for activeJobId, stale pipeline cannot set activeJobId after generation change, shutdown is idempotent

**Specs**: chapter-prefetch (Generation-scoped cancellation, Fragment-scoped lifecycle)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcher.java`, `app/src/test/java/com/jeannius/lightnovelreader/tts/ChapterPrefetcherTest.java`
**Depends on**: T1

## T3: Integrate ChapterPrefetcher into ReaderFragment
- [ ] `onViewCreated()`: create ChapterPrefetcher instance (after startOfflineQueue + addStateListener)
- [ ] `loadNovelContent()` success callback: `if (prefetcher != null && nextLink != null && !nextLink.isEmpty()) prefetcher.prefetch(nextLink, freeNovelSynonyms, blockedStringsSet)`
- [ ] `onDestroyView()`: call prefetcher.shutdown() FIRST, then removeStateListener, cancelAll, shutdownOfflineQueue
- [ ] Verification: code review confirms prefetch trigger, null guard, and shutdown ordering. Instrumented tests deferred (fragment lifecycle requires device/emulator)

**Specs**: reader-ux delta (Prefetch triggered after content load, Prefetcher shutdown on destroy, Prefetcher created in onViewCreated)
**Files**: `app/src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java`
**Note**: T3 tests are ReaderFragment integration — require instrumented tests (device/emulator). JVM unit tests not feasible for fragment lifecycle
**Depends on**: T2
