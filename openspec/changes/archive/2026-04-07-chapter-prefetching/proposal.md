## Why

When the user reads or listens to chapter N, chapter N+1 is not pre-generated. The user must wait for TTS generation when advancing, which breaks the reading flow. With the offline queue and audio cache now in place, the app can proactively fetch and submit the TTS job for the next chapter in the background, so audio is ready before the user reaches it.

## What Changes

- Add a `ChapterPrefetcher` class that runs a two-step pipeline for N+1:
  1. **Fetch chapter content**: call `URLHandler.getInstance().handleURL(nextLink, freeNovelSynonyms, blockedStringsSet)` — same parser pipeline and arguments as `loadNovelContent()`. The synonym and blocklist sets are passed from `ReaderFragment` into `ChapterPrefetcher` at construction or prefetch call time. Returns `CompletableFuture<WebParserResponse>` with `text`, `next`, `prev`, etc.
  2. **Submit TTS job**: call `TtsJobClient.submitJob(text, nextLink)` → `pollUntilTerminal(jobId)` → `downloadAudio(jobId, key)` as individual steps (not `submitAndPoll()`). This gives `ChapterPrefetcher` access to the job ID for cancellation. If connectivity state is not CONNECTED, enqueue to offline queue instead (same routing logic as `submitAndPoll` but explicit)
- Prefetch triggers from `ReaderFragment` after `loadNovelContent()` completes, only if `nextLink` is non-empty. The `nextLink` is already extracted by the per-site parser (`WebParser.getNextLink()`) and set in the callback — no additional link discovery needed
- Cache-aware skip: after fetching content, compute `TtsJobClient.buildIdempotencyKey(nextLink, text, voice)` and check `AudioCacheManager.has(key)`. If cached, skip TTS submission
- Prefetch respects network state: configurable to prefetch on WiFi only or always (SharedPreferences setting `tts_prefetch_wifi_only`, default: `false` / always). WiFi check via `ConnectivityManager`
- Prefetch-specific cancellation: `ChapterPrefetcher` stores the active `CompletableFuture` chain and the job ID (from `submitJob()` response). `cancelPrefetch()` cancels the future via `future.cancel(true)` AND calls `TtsJobClient.cancelJob(jobId)` to send server DELETE. Does NOT call `TtsJobClient.cancelAll()`. Offline queue entries from prefetch persist (durable work)
- `cancelPrefetch()` is called before each new prefetch trigger (previous prefetch for old chapter is obsolete)
- Prefetch runs on a dedicated single-thread executor within `ChapterPrefetcher`

## Capabilities

### New Capabilities
- `chapter-prefetch`: Background prefetching of TTS audio for the next chapter — content fetch, TTS submission, cancellation, network-awareness, cache-aware skip

### Modified Capabilities
- `reader-ux`: ReaderFragment triggers prefetch after content loads; cancels previous prefetch before new trigger

## Out of Scope

- N+2 or deeper prefetching (N+1 only in this change)
- WorkManager / foreground service for surviving app backgrounding (prefetch only runs while ReaderFragment is active)
- Prefetch depth configuration UI
- Prefetching previous chapters (back navigation)
- Novel-level batch prefetch
- Caching fetched chapter text (only audio is cached)

## Impact

- **New file**: `tts/ChapterPrefetcher.java`
- **Modified files**: `fragments/ReaderFragment.java` (trigger prefetch after load, cancel before new trigger)
- **Settings**: `tts_prefetch_wifi_only` (boolean, default `false`) defined as constant in `ChapterPrefetcher.java`, stored in `tts_config` SharedPreferences, read via `context.getSharedPreferences("tts_config", MODE_PRIVATE).getBoolean("tts_prefetch_wifi_only", false)` in `ChapterPrefetcher.prefetch()`. No write path in this change
- **Dependencies**: Uses `URLHandler` (content fetch), `TtsJobClient` (`submitJob()`, `pollUntilTerminal()`, `downloadAudio()`, `cancelJob()`, `buildIdempotencyKey()`, `getOfflineQueue()`), `AudioCacheManager` (cache check via `has()`). No new library dependencies. No modifications to `TtsJobClient.java` — all required methods are already public
