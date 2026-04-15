## Context

The proposal established a per-novel seeded-set contract: on every app launch, sync every READING novel that has a resolvable chapter URL but is not yet in the local `seeded_novel_urls_v1` SharedPreferences set. "Resolvable chapter URL" prefers `Novel.currentChapter` when it is non-null and non-empty after trimming and falls back to `Novel.url` otherwise (see Decision 6). This design pins down the implementation — where bootstrap is triggered, how the set is mutated safely under concurrent OkHttp callbacks, how SharedPreferences' string-set pitfalls are avoided, and which existing collaborators are reused verbatim.

The existing Android pieces this change builds on:

- `ReadingPositionSyncClient` (app/src/main/java/com/jeannius/lightnovelreader/sync/) — fire-and-forget POST to `/api/reading-position`. Reused unchanged. Accepts `Context` + `baseUrl`. Uses its own dedicated OkHttpClient with 2s connect / 3s read timeouts, and OkHttp's default dispatcher (5 concurrent per-host).
- `NovelDatabaseHelper.getNovelsByStatus(Novel.Status.READING)` — returns the local READING list. Synchronous SQLite query — must be called off the main thread.
- `TtsServerConfig.getInstance(context).getBaseUrl()` — same URL source used by `ReaderFragment` when constructing its own sync client.
- `MainActivityWithBottomNav.onCreate` — the app's single entry activity, already the natural bootstrap site.

## Goals / Non-Goals

**Goals:**
- Trigger bootstrap exactly once per app process (not per activity re-creation / rotation).
- Mutate `seeded_novel_urls_v1` safely under concurrent OkHttp dispatcher callbacks without losing updates.
- Persist per-novel success incrementally so a process death mid-bootstrap still locks in whatever has already landed.
- Keep the bootstrap pass off the main thread — both the DB read and the SharedPreferences writes.
- Produce enough structured logs to diagnose "novel X never got seeded" from logcat.

**Non-Goals:**
- No backend code change. The design stays within the Android app.
- No scheduling / WorkManager job. The bootstrap runs inline at app launch; if the app is never reopened, nothing happens — that is acceptable since the render daemon only cares about actively-read novels and an app Jean never opens is not actively read.
- No user-visible UI, status toast, or progress indicator.
- No global WireGuard availability probe before firing syncs. Fire-and-forget semantics already handle "tunnel down" — failed syncs simply stay out of the seeded set and retry next launch.
- No per-novel retry backoff within a single launch. A failed POST on this launch retries on the next launch, not within the same process.

## Decisions

### Decision 1: Trigger site — `MainActivityWithBottomNav.onCreate`, guarded by an `AtomicBoolean`

Bootstrap is triggered at the tail of `MainActivityWithBottomNav.onCreate`, after the existing setup. A `static AtomicBoolean bootstrapStarted = new AtomicBoolean(false);` guards against firing more than once per process. On rotation or activity re-creation, the guard short-circuits.

Alternative considered: a custom `Application` subclass. Rejected — the app currently has no `Application` subclass, and introducing one just to host a one-shot bootstrap is overkill. The activity-level guard achieves the same effect with less moving.

Alternative considered: `androidx.startup.Initializer`. Rejected — the app does not currently depend on `androidx.startup`, and the trigger does not need to run before `onCreate`.

### Decision 2: `ReadingListBootstrapSync` — single class, package `com.jeannius.lightnovelreader.sync`

New file: `sync/ReadingListBootstrapSync.java`. Public entry point:

```
public static void run(@NonNull Context appContext);
```

Internally: opens its own background thread (no executor needed — single shot), does the DB read, computes the pending set, and for each pending novel calls the (new) callback-bearing overload of `ReadingPositionSyncClient.syncPosition(...)`. The class is stateless — all state lives in SharedPreferences.

Placement rationale: the `sync` package already holds `ReadingPositionSyncClient`. Co-locating keeps sync orchestration in one place.

### Decision 2a: Extend `ReadingPositionSyncClient` with a callback-bearing overload

The existing `ReadingPositionSyncClient.syncPosition(...)` method is void and hides the OkHttp `Callback` as a private implementation detail. Bootstrap needs per-POST observability to decide which novels to add to the seeded set on 2xx. The existing callers (ReaderFragment) do not need observability.

Contract: add a new **public nested interface** `ReadingPositionSyncClient.SyncCallback` with one method:

```
interface SyncCallback {
    void onResult(@NonNull String novelUrl, boolean success, int httpCode, @Nullable Throwable error);
}
```

- `success == true` iff the response status is in `[200, 300)`.
- `httpCode` is the HTTP status for transport-level success, or `-1` for IOException / client-side failures / synchronous enqueue exceptions.
- `error` is the Throwable for IOException / synchronous enqueue failures, or `null` on HTTP success or non-2xx.

And add an **overload** on `syncPosition` that accepts a nullable `SyncCallback`:

```
public void syncPosition(..., @Nullable SyncCallback callback);
```

The existing no-callback overload delegates to the new one with `callback = null`.

**Exactly-once callback guarantee** — `ReadingPositionSyncClient` ensures that for every `syncPosition` invocation with a non-null callback, `SyncCallback.onResult` is invoked exactly once, on one of three paths:

1. **HTTP response** — `onResponse` handler fires `onResult(novelUrl, code in [200,300), code, null)`.
2. **Transport failure** — `onFailure` handler fires `onResult(novelUrl, false, -1, ioException)`.
3. **Synchronous enqueue failure** — if `httpClient.newCall(...).enqueue(...)` itself throws (e.g., OkHttp internal error, `RejectedExecutionException` from a saturated dispatcher, or the prior payload-construction `try` catches an exception), `syncPosition` invokes `onResult(novelUrl, false, -1, throwable)` **synchronously on the caller's thread before returning**. The caller never has to distinguish "enqueued and failed async" from "failed to enqueue" — both surface as the same `success=false, httpCode=-1` shape.

All three paths deliver the callback with the same argument shape and semantics. Callers implementing a thread-safe callback (bootstrap does, via `SEEDED_SET_LOCK`) do not need to worry about which path fired. No new threads, no new synchronization inside `ReadingPositionSyncClient`.

Rationale: the alternative — bootstrap builds its own OkHttp client and payload construction — duplicates the payload contract and timestamp formatting already correctly implemented in `ReadingPositionSyncClient`. Keeping one client with an optional callback is smaller, safer, and leaves the `reading-position-sync` payload spec as the single source of truth.

This change is additive and backward-compatible. ReaderFragment's existing `syncClient.syncPosition(...)` call continues to work unchanged.

### Decision 3: Concurrency — a dedicated lock around the SharedPreferences string-set mutation

The SharedPreferences string-set API has a well-known footgun: `getStringSet(key, defaults)` returns the **same `Set` instance** stored internally on subsequent calls, and `putStringSet` stores a reference. Mutating the returned set directly is unsafe and may not persist. The fix is always to build a new `HashSet` on every read, mutate that copy, and put it back.

OkHttp callbacks run on the dispatcher thread pool — up to 5 concurrent per host. Without synchronization, two callbacks reading-then-writing the set can lose one update. The design uses a single object monitor (`private static final Object SEEDED_SET_LOCK = new Object();`) held across the read-copy-add-put cycle inside the 2xx handler. The critical section is small (a few SharedPreferences calls); contention is bounded by OkHttp's 5-per-host dispatcher cap; no need for a more elaborate lock-free structure.

Alternative considered: use a `Collections.synchronizedSet` wrapper held in a static field as the in-memory authority, flushing to SharedPreferences in batches. Rejected — too much state to debug when something goes wrong; the lock-around-prefs approach is simple and correct.

### Decision 4: Persist per-novel, not at the end of the pass

The seeded set is updated inside each per-novel 2xx callback — not once at the end of the bootstrap pass. This matters because Android can kill the app at any time (user backgrounds, memory pressure). A design that waits until the end to flush loses every success on a mid-pass kill. Per-novel persistence trades a small number of extra SharedPreferences writes for durability.

`apply()` is used, not `commit()` — the writes are asynchronous to disk, but SharedPreferences guarantees in-memory ordering and eventual persistence, which is sufficient. A mid-disk-flush process kill loses at most the most-recent few `apply()` batches; the lost novels retry next launch, which is the designed recovery path anyway.

### Decision 5: Bootstrap pass is "fire and move on" — no awaits, no futures

The bootstrap method constructs one `ReadingPositionSyncClient` and calls `syncPosition(...)` N times. Each call's OkHttp enqueue returns immediately. The bootstrap method then returns. Per-novel 2xx writes happen later on dispatcher threads; no code joins them. The `AtomicBoolean bootstrapStarted` guard is set at the top of `run(...)`, not at the end, so concurrent re-entries (e.g., rotation in the first millisecond) are rejected deterministically.

This matches the existing `ReadingPositionSyncClient` semantics and keeps the launch path unaffected.

### Decision 6: Eligibility — READING status + a resolvable chapter URL (currentChapter preferred, url fallback)

A novel is eligible if both:
- `novel.getStatus() == Novel.Status.READING`
- `resolveChapterUrl(novel) ≠ null`, where `resolveChapterUrl` is:
  1. If `novel.getCurrentChapter()` is non-null and non-empty after `trim()`, return the trimmed value.
  2. Else if `novel.getUrl()` is non-null and non-empty after `trim()`, return the trimmed value.
  3. Else return `null`.

**Why the `url` fallback.** In today's Android app, `Novel.currentChapter` is only populated when `ReaderFragment.extractChapterFromTitle(pageTitle)` matches a regex like `Chapter N`. For novel sources whose chapter titles do not contain that token (notably freewebnovel.com), the column stays null/empty on every chapter load — yet the reader IS tracking the position, because it unconditionally writes the full chapter URL to `Novel.url` via `novel.setUrl(currentLink)` on every content load (see `ReaderFragment.persistReadingState`). Without the fallback, bootstrap reports `pending=0` for users whose READING list is dominated by such sources, defeating the proposal's intent to seed the backend with every READING novel. The fallback preserves the primary rule (prefer `currentChapter` when present) while making the feature correct against real-world data. Verified on Jean's Pixel 10 during Implementation-phase end-to-end validation: prior to the fallback, `pending=0 dispatched=0` for 15 READING novels; after, `pending=15 dispatched=15` with all 15 landing in `tts_db.reading_positions`.

Novels with `resolveChapterUrl(novel) == null` (neither column populated) have no chapter URL to seed — the `ReadingPositionSyncClient` contract requires a `current_chapter_url`. Such novels are skipped and not added to the seeded set.

### Decision 7: Novel URL and chapter URL — use the same derivation the organic path uses, promoted to a shared utility

For consistency with ReaderFragment's sync call, bootstrap passes:
- `novel_url` = `NovelUrlExtractor.extractNovelBaseUrl(resolveChapterUrl(novel))` (see Decision 7a)
- `novel_title` = `novel.getTitle()`
- `current_chapter_url` = `resolveChapterUrl(novel)` (trimmed `currentChapter` when non-empty, else trimmed `url`)
- `previous_chapter_url` = `null`
- `next_chapter_url` = `null`

Bootstrap does not know adjacent chapter URLs — those are only available when the reader has loaded the ToC. Passing null is contract-compliant per the existing `reading-position-sync` spec (previous/next are documented as nullable).

The seeded-set key is `novel_url` (the extracted base URL), not `currentChapter`, because the backend collection is keyed on `novel_url` — if Jean advances chapters between launches, the seeded-set match still holds and bootstrap correctly skips.

### Decision 7a: Promote `extractNovelBaseUrl` to a shared utility `NovelUrlExtractor`

Today, `extractNovelBaseUrl(String chapterUrl)` is a **package-private static** method on `com.jeannius.lightnovelreader.fragments.ReaderFragment`. Bootstrap lives in the `sync` package and cannot call it without duplication. Duplicating is rejected outright — the extraction rules already proved load-bearing under `reading-position-sync` review, and two copies diverge.

Move it to a new shared class:

- **Location**: `app/src/main/java/com/jeannius/lightnovelreader/sync/NovelUrlExtractor.java`
- **Signature**: `public static @NonNull String extractNovelBaseUrl(@Nullable String chapterUrl)`
- **Contract** (inherited from the current ReaderFragment implementation and reaffirmed by the `reading-position-sync` spec's scenarios):
  - If `chapterUrl` is null or empty, return `""` (the caller is responsible for not sending this to the backend; bootstrap skips such novels per Decision 6).
  - Parse as `java.net.URI`. If parsing throws, return `chapterUrl` unchanged — same degraded-but-functional behavior the existing code produces.
  - Strip a trailing slash from the path, then strip the final path segment (the chapter segment).
  - If the path has only one or zero segments (i.e. `lastSlash <= 0` after trailing-slash strip), return the URL built from scheme + host + optional port + path — i.e., leave the single segment intact. Matches the `reading-position-sync` spec scenario "Single path segment URL (no chapter segment to strip)".
  - If the URL has a port > 0, preserve it in the output. Otherwise omit.
  - Drop query strings and fragments (the current code already does this implicitly by operating on path only).

- **Migration**: `ReaderFragment.extractNovelBaseUrl` becomes a one-line delegator to `NovelUrlExtractor.extractNovelBaseUrl`, preserved for test compatibility (ReaderFragment's tests call it as a package-private static). The delegator can be removed in a follow-up cleanup once tests move to `NovelUrlExtractorTest`.

- **Malformed input handling** (explicit):
  | Input | Output |
  |---|---|
  | `null` | `""` |
  | `""` | `""` |
  | `"not a url"` | `"not a url"` (URI parse fails or succeeds with empty path → current code returns unchanged) |
  | valid URL, path empty | the URL unchanged (`path == null \|\| path.isEmpty()` branch) |
  | valid URL, one path segment (e.g. `https://x/novel`) | scheme + host + (port?) + `/novel` |
  | valid URL, two+ path segments | scheme + host + (port?) + parent path |
  | valid URL with query/fragment | base-URL form, query and fragment dropped |

This is pure extraction of existing behavior — no semantic change. Both ReaderFragment and ReadingListBootstrapSync call the shared method; bootstrap inherits the contract already audited during `reading-position-sync`.

### Decision 8: Logging

See the log table in Decision 11 for the complete, authoritative list of log lines, their severities, and their firing conditions. This decision exists to flag that structured logging is part of the design contract (not an implementation detail) and must match the table exactly so logcat greps stay stable.

### Decision 11: Bootstrap thread exception handling — contain, log, leave state untouched

The bootstrap thread runs three distinct pre-enqueue phases, any of which can throw:

1. **Prefs read** — `SharedPreferences.getStringSet("seeded_novel_urls_v1", ...)` and `TtsServerConfig.getInstance(...).getBaseUrl()`.
2. **DB read** — `NovelDatabaseHelper.getNovelsByStatus(READING)`. Synchronous SQLite; can throw `SQLiteException` (DB locked, corruption, etc.).
3. **Pending-set construction** — iterate novels, run `NovelUrlExtractor.extractNovelBaseUrl`, filter. `NovelUrlExtractor` itself is non-throwing (returns input on parse failure), but defensive coding still requires a guard.

Contract:

- The **entire bootstrap thread body** is wrapped in a single top-level `try { ... } catch (Throwable t) { Log.e(TAG, "ReadingListBootstrap: aborted before enqueue", t); }`. Any pre-enqueue exception is caught, logged at ERROR with the stack trace, and the thread exits without touching the seeded set. The `AtomicBoolean bootstrapStarted` remains `true` for the rest of this process — pre-enqueue failures do not trigger same-process retry. Next launch re-runs bootstrap from scratch.
- Catching `Throwable` (not just `Exception`) is deliberate — a pre-enqueue OOM or VirtualMachineError should still produce the structured log before the thread dies, even if the process goes down shortly after.
- The **per-novel inner loop** also wraps each individual novel's URL extraction + callback construction + `syncPosition(...)` call in a `try { ... } catch (Throwable t) { Log.w(TAG, "ReadingListBootstrap: skipped novel title=" + title + " reason=" + t.getClass().getSimpleName(), t); }`. The emitted log line matches the Decision 11 table row exactly: `"ReadingListBootstrap: skipped novel title=<title> reason=<class>"` + stack trace. A single malformed novel record cannot abort the whole pass. The skipped novel is not added to the seeded set; it retries next launch.
- **Callback-phase failures** (OkHttp throws inside `enqueue`, or the dispatcher runs out of threads) are surfaced via the `SyncCallback.onResult(..., success=false, httpCode=-1, error=...)` path defined in Decision 2a. These are treated exactly like any other failure: WARN log, no seeded-set mutation.

Structured log format (all levels listed — each failure case has exactly one line at one severity, and only two failure severities are used: `ERROR` for whole-pass abort, `WARN` for everything else):

| Severity | Format | Fires when |
|---|---|---|
| INFO | `"ReadingListBootstrap: seeded-set baseUrl changed from=<old> to=<new> — invalidating"` | Decision 12 baseUrl-change invalidation fires (including first-launch null→non-null case, in which `<old>` is rendered as `null`) |
| INFO | `"ReadingListBootstrap: run pending=<N> already=<M> baseUrl=<url>"` | Bootstrap thread entry, after eligibility computed |
| INFO | `"ReadingListBootstrap: done dispatched=<N>"` | Bootstrap thread exit after all `syncPosition` calls have returned (enqueue complete; callbacks pending) |
| WARN | `"ReadingListBootstrap: skipped no-base-url"` | `TtsServerConfig.getBaseUrl()` null/empty (Decision 10) |
| WARN | `"ReadingListBootstrap: skipped novel title=<title> reason=<class>"` + stack trace | Per-novel inner try/catch caught a Throwable during URL extraction / enqueue-setup / call to `syncPosition(...)` |
| WARN | `"ReadingListBootstrap: failed novel=<url> httpCode=<code>"` (+ stack trace only if `error != null`) | `SyncCallback.onResult(success=false, ...)` for this novel (covers HTTP non-2xx **and** transport/enqueue failures; the `httpCode` and optional exception disambiguate) |
| WARN | `"ReadingListBootstrap: callback error novel=<url>"` + stack trace | Callback body's inner try/catch trapped a Throwable during the seeded-set mutation (e.g. SharedPreferences editor threw) |
| DEBUG | `"ReadingListBootstrap: seeded novel=<url>"` | `SyncCallback.onResult(success=true, ...)` for this novel, after the seeded-set lock has been released and `apply()` has been issued |
| ERROR | `"ReadingListBootstrap: aborted before enqueue"` + stack trace | Outer try/catch(Throwable) caught the top-level bootstrap thread body |

Severity invariant — the only ERROR line is the whole-pass abort. Individual novel failures, no-base-URL skips, and callback-phase failures are all WARN. Success is DEBUG. This keeps logcat filter `grep ReadingListBootstrap | grep -v DEBUG` scoped to actionable events.

Determinism guarantees:

- No exception escapes the bootstrap thread.
- No exception causes the `AtomicBoolean bootstrapStarted` to flip back to `false`.
- No pre-enqueue failure mutates the seeded set.
- No per-novel failure mutates the seeded set for that novel (only for successfully-2xx'd novels).
- Every failure path is represented by exactly one log line at the appropriate severity.

### Decision 12: Seeded-set state is scoped by `baseUrl`; invalidate on change

The seeded-set semantics are only meaningful against the backend it was populated against. If Jean changes `TtsServerConfig.getBaseUrl()` (e.g. swaps the TTS backend, points to a fresh Mongo, moves environments), the `seeded_novel_urls_v1` entries describe novels seeded on the old backend — which will not exist on the new backend. Without invalidation, bootstrap would silently skip every novel on next launch because they appear "already seeded", and the new backend would never be populated.

Fix: store the baseUrl alongside the seeded set and clear-on-change. Two SharedPreferences entries under `tts_config`:
- `seeded_novel_urls_v1` (`Set<String>`) — the seeded novel URLs
- `seeded_novel_urls_v1_base_url` (`String`) — the `TtsServerConfig.getBaseUrl()` value that produced the current contents of `seeded_novel_urls_v1`

**Exact bootstrap-thread control-flow ordering** (pinning the relationship to Decision 10 and the rest of the thread):

1. Read `currentBaseUrl = (testBaseUrl != null ? testBaseUrl : TtsServerConfig.getInstance(appContext).getBaseUrl())` — this is the single read that serves both Decision 10 and Decision 12.
2. **Decision 10 gate**: if `currentBaseUrl` is null or empty after trim → log `WARN "ReadingListBootstrap: skipped no-base-url"` and return. Decision 12 does **not** run on this path; the stored baseUrl is untouched.
3. **Decision 12 invalidation step** (runs only if step 2 passed, so `currentBaseUrl` is guaranteed non-null and non-empty after trim):
   a. Read `storedBaseUrl = prefs.getString("seeded_novel_urls_v1_base_url", null)`.
   b. If `storedBaseUrl != currentBaseUrl` (String equals; includes the null→non-null transition on very first launch and the non-null→non-null transition when Jean changes backends):
      - Log INFO `"ReadingListBootstrap: seeded-set baseUrl changed from=<storedBaseUrl> to=<currentBaseUrl> — invalidating"` (exact wording and severity pinned by the log table in Decision 11; on very first launch `<storedBaseUrl>` is rendered as the literal string `null`).
      - Inside `SEEDED_SET_LOCK`: `prefs.edit().putStringSet("seeded_novel_urls_v1", Collections.emptySet()).putString("seeded_novel_urls_v1_base_url", currentBaseUrl).apply()`.
   c. Otherwise (`storedBaseUrl.equals(currentBaseUrl)`): no log, no write — steady-state path.
4. Read the (possibly just-cleared) seeded set under the lock (the existing Decision 3 read) and proceed with `eligible`/`pending` computation.
5. Continue with the dispatch loop as designed.

**Edge cases under this ordering:**
- **First launch (`storedBaseUrl == null`)**: step 3b fires because `null != currentBaseUrl`; the seeded set is already empty so the `emptySet()` write is a no-op on contents, but the baseUrl gets persisted. Next launch is steady-state.
- **No baseUrl on this launch (Decision 10 skip)**: step 2 returns; step 3 never runs; `seeded_novel_urls_v1_base_url` is unchanged. If Jean later configures TTS and relaunches, step 3b compares the stored baseUrl against the new one and clears correctly if they differ.
- **Temporary baseUrl blip** (Jean briefly points elsewhere, then reverts): two invalidations (there and back). Harmless — the server's monotonic-timestamp guard absorbs any duplicate POSTs from the re-seed.
- **Concurrent baseUrl change** (prefs written by another code path between our `prefs.getString` and the lock-guarded write): the lock serializes the set mutation but not the baseUrl compare. Worst case is one stale invalidation — it self-heals on the next launch.

This replaces the previous "out of scope, clear app data manually" stance in the Risks/Trade-offs section for the specific cross-environment migration case.

## Risks / Trade-offs

- **[Risk] Stale `seeded_novel_urls_v1` after a backend data wipe** → If the tts-api backend ever drops the `tts_db.reading_positions` collection, the app's seeded set is out of sync and bootstrap will not re-seed. **Mitigation**: operational concern, not a code path. If this ever happens, clear app data on the device (or bump a schema/migration version in a follow-up change) to force a re-seed. Out of scope for this change.
- **[Risk] 100+ READING novels dispatched simultaneously** → OkHttp caps at 5 concurrent per host, so the dispatcher queue absorbs the burst. Sync timeouts are 2s connect / 3s read, so worst case ~5 minutes to drain a 500-novel queue. Acceptable — callbacks run on dispatcher threads, launch path is unaffected.
- **[Risk] Activity re-creation during first onCreate millisecond** → `AtomicBoolean.compareAndSet(false, true)` at the top of `run()` rejects duplicate entries deterministically. The losing caller returns immediately with no side effects.
- **[Trade-off] No end-of-pass summary write to prefs** → per-novel writes are more SharedPreferences traffic than a single batched write at the end, but durability under process kill is worth it. The traffic is bounded (N writes per launch, N usually single-digit after first bootstrap) and SharedPreferences `apply()` batches disk I/O under the hood.
- **[Trade-off] No inline retry for failed syncs within a launch** → simpler code path. The next launch retries from the unseeded subset. Failed syncs are expected to be rare (tunnel up = success; tunnel down = total failure, retried entirely next launch).

## Migration Plan

This is an additive code-only change. No migrations, no schema changes, no feature flag. Rollout:

1. Land the change in a regular app build.
2. On the first launch after install/update, bootstrap runs and seeds any READING novels not yet in the local seeded set (on a fresh install, the set is empty → everything is eligible).
3. The render daemon, already polling `tts_db.reading_positions`, discovers the new entries and begins pre-rendering.

Rollback: revert the change — the `seeded_novel_urls_v1` SharedPreferences key becomes orphaned, which is harmless. No cleanup required.

### Decision 9: Seeded-set SharedPreferences key is `seeded_novel_urls_v1`

Versioned from day one. Costs nothing now and lets a future change reset the set cleanly by writing to `_v2` without touching any v1 devices. Committed — no longer an open question.

### Decision 10: Skip bootstrap when `TtsServerConfig` has no base URL

If `TtsServerConfig.getInstance(appContext).getBaseUrl()` returns null or empty, bootstrap logs a WARN and returns without firing any syncs. The `AtomicBoolean bootstrapStarted` is still set so nothing retries within this process. The next process launch will re-check — if Jean has since configured TTS, bootstrap runs then. If the URL is never configured, bootstrap never runs, which is correct: there is nowhere to sync to.

Committed — no longer an open question.

## Open Questions

(none — all resolved above.)
