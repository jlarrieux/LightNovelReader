## Why

The TTS render daemon on the NAS grinds through novels in `tts_db.reading_positions` to pre-render unheard chapters ahead of Jean's reading position. Today the collection only gains entries organically as Jean opens a chapter — until a novel's reader fires `ReadingPositionSyncClient.syncPosition(...)`, the render daemon has no idea the novel exists. Novels Jean is actively reading but has not opened since the sync client shipped (or since a phone reinstall) are invisible to the daemon. That defeats the whole pre-rendering thesis.

A per-novel bootstrap sync seeds the daemon with every novel marked READING in the local library so it can start grinding immediately rather than waiting for Jean to revisit each novel. Per-novel tracking — not a single global flag — ensures every active novel is eventually seeded even if the first launch fails partially.

## What Changes

- New bootstrap flow runs on app startup. On each launch, it computes the **pending set** = (READING novels for which a chapter URL can be resolved — trimmed `currentChapter` when non-empty, else trimmed `url` as a fallback) minus (novels already confirmed seeded in a local `seeded_novel_urls_v1` SharedPreferences string-set). For each novel in the pending set, it fires a fire-and-forget POST via the existing `ReadingPositionSyncClient`. The `url` fallback is load-bearing because `ReaderFragment.extractChapterFromTitle` only populates `currentChapter` when chapter titles contain a "Chapter N" token; novels from sources like freewebnovel.com whose titles don't match the regex have an empty `currentChapter` even when the reader is actively tracking position via `novel.setUrl(currentLink)`.
- **Per-novel tracking, not a global flag.** State is a `seeded_novel_urls_v1` string-set (`SharedPreferences.getStringSet`). A novel URL is added to the set only when its bootstrap sync observes a 2xx response during that pass. Novels that fail (network error, timeout, non-2xx) stay out of the set and retry on the next launch. This guarantees every READING novel is eventually seeded even across partial failures.
- **Zero-work completion is automatic** and does not need a special case. If every READING novel is already in the seeded set, or the READING list is empty, or none have a resolvable chapter URL (neither `currentChapter` nor `url` populated), the pending set is empty and the bootstrap pass is a no-op. No network call, no flag manipulation.
- **Backward, forward, and sideways idempotence.**
  - **Backward**: a novel already seeded remains seeded; successive launches re-read the set and skip.
  - **Forward**: if Jean marks a new novel READING later, the next launch picks it up automatically (pending set includes it).
  - **Sideways**: if Jean demotes a READING novel (COMPLETED / DROPPED / PLAN_TO_READ), bootstrap no longer touches it; its presence or absence in the seeded set is irrelevant. Demoting does not remove it from the set, which is fine — if Jean re-marks it READING later, the seeded set already records it and bootstrap skips.
- **Natural bound on retries.** Each launch only touches novels not yet in the seeded set. Once the backend has acknowledged a novel, it is never re-sent by bootstrap. The stale-write guard on the server still protects against any edge-case duplicate.
- Only READING novels for which a chapter URL can be resolved are eligible — i.e. `currentChapter` is non-empty after trim, OR `currentChapter` is empty/null and `url` is non-empty after trim. Novels with neither column populated (never opened, never tracked) are skipped — there is no chapter URL to seed.
- No global "bulk_reading_list_synced" boolean. The seeded set is the sole state, and it is self-describing.

## Capabilities

### New Capabilities
- `bulk-reading-list-sync`: Android-side bootstrap that seeds the tts-api `tts_db.reading_positions` collection with every READING novel, tracking per-novel success so partial failures retry on subsequent launches until the full READING set is confirmed seeded.

### Modified Capabilities
- (none) — the existing `reading-position-sync` spec governs the per-novel POST contract and is reused verbatim. No requirements of that spec change.

## Impact

- **Code**: new bootstrap helper (`sync/ReadingListBootstrapSync.java`) invoked from `MainActivityWithBottomNav.onCreate` after the DB helper is available. Reuses the existing `ReadingPositionSyncClient` singleton. Consumes `NovelDatabaseHelper.getNovelsByStatus(Novel.Status.READING)`. Reads and mutates a `seeded_novel_urls_v1` `Set<String>` in the existing app prefs.
- **Storage**: a single `Set<String>` SharedPreferences entry (`seeded_novel_urls_v1`). Stored under the existing app prefs file. No schema change, no new table.
- **Network**: N async POSTs to `/api/reading-position` per launch, where N = count of READING novels not yet in the seeded set. After first successful full bootstrap, N = 0 until Jean adds a new READING novel. OkHttp's default dispatcher caps per-host concurrency at 5, bounding the burst. Design.md will pin down the exact callback hook that writes into the seeded set (must be thread-safe — OkHttp callbacks run on dispatcher threads).
- **Backend**: no backend change required. No new endpoint, no new payload shape, no schema change. The existing stale-write guard in `tts_db.reading_positions` absorbs any duplicate or stale bootstrap writes.
- **Daemon**: no code change on the render daemon; it already reacts to new documents in `tts_db.reading_positions`.
- **User-visible**: none. No UI, no permission, no interruption of startup.
- **Risk**: very low. The seeded set is append-only; the worst failure mode (corrupted prefs) costs a one-off re-seed, which the backend stale-write guard handles cleanly.
