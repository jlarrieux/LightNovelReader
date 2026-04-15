## ADDED Requirements

### Requirement: Bootstrap performs work at most once per app process
The Android app SHALL call `ReadingListBootstrapSync.run(applicationContext)` from `MainActivityWithBottomNav.onCreate` after superclass and DB-helper initialization. The `run(...)` method MAY be invoked multiple times per process (once per `onCreate` execution — e.g. on rotation or concurrent starts), but the bootstrap work (base-URL read, DB read, pending-set computation, dispatch loop) SHALL execute **at most once** per process, gated by a process-scoped `AtomicBoolean bootstrapStarted` via `compareAndSet(false, true)` at the top of `run(...)`. Invocations that lose the compare-and-set SHALL return immediately with no side effects.

#### Scenario: First invocation in a new process
- **WHEN** `ReadingListBootstrapSync.run(context)` is invoked for the first time in a process
- **THEN** the `AtomicBoolean bootstrapStarted` flips from `false` to `true` and the bootstrap work begins

#### Scenario: Second invocation after activity re-creation
- **WHEN** the activity is re-created (rotation, configuration change) and `run(context)` is invoked a second time in the same process
- **THEN** the `compareAndSet(false, true)` returns `false`, `run(...)` returns immediately without any DB read, network call, or prefs mutation

#### Scenario: Concurrent invocation race
- **WHEN** two `run(context)` calls race at the very start of the process (e.g. two concurrent `onCreate` executions)
- **THEN** exactly one of them wins the `compareAndSet` and performs the bootstrap work; the other returns immediately with no side effects

### Requirement: Bootstrap skips when no TTS base URL is configured
`ReadingListBootstrapSync` SHALL read the base URL via `TtsServerConfig.getInstance(context).getBaseUrl()`. If the returned value is null or empty (after trimming), bootstrap SHALL log `"ReadingListBootstrap: skipped no-base-url"` at WARN and return without any DB read, prefs mutation, or network call. The `AtomicBoolean bootstrapStarted` remains `true` so no same-process retry occurs.

#### Scenario: Base URL not configured
- **WHEN** `TtsServerConfig.getInstance(context).getBaseUrl()` returns null or empty
- **THEN** bootstrap logs `"ReadingListBootstrap: skipped no-base-url"` at WARN, does not touch SharedPreferences, does not call the DB, does not construct any OkHttp request, and returns

#### Scenario: Base URL configured in a later process
- **WHEN** bootstrap was skipped with `no-base-url` in a prior process and the user configures TTS, then relaunches the app
- **THEN** the next process's bootstrap reads the new base URL and proceeds normally

### Requirement: Bootstrap invalidates the seeded set on baseUrl change
Before computing the pending set (and only after the no-base-url gate has passed), bootstrap SHALL compare the current `TtsServerConfig.getBaseUrl()` value against the value persisted at SharedPreferences key `"seeded_novel_urls_v1_base_url"` under `tts_config`. If the stored value does not equal the current value (`!Objects.equals(stored, current)`, which matches the `null → non-null` first-launch transition and any later user-initiated backend change), bootstrap SHALL:
1. Log INFO `"ReadingListBootstrap: seeded-set baseUrl changed from=<stored> to=<current> — invalidating"` (on the very first launch, `<stored>` is the literal string `null`).
2. Inside `SEEDED_SET_LOCK`, atomically clear `seeded_novel_urls_v1` to the empty set AND persist `seeded_novel_urls_v1_base_url = current` via a single `prefs.edit().putStringSet(...).putString(...).apply()` call.

If the stored value equals the current value, bootstrap SHALL NOT log and SHALL NOT touch either prefs entry.

#### Scenario: First launch on a device (stored baseUrl is null)
- **WHEN** bootstrap runs for the first time and the `seeded_novel_urls_v1_base_url` key does not exist (returns null)
- **THEN** it logs exactly one INFO `"...baseUrl changed from=null to=<current> — invalidating"`, writes the empty set to `seeded_novel_urls_v1` and the current baseUrl to `seeded_novel_urls_v1_base_url`, and proceeds with pending-set computation (which reads the just-cleared empty set)

#### Scenario: Steady-state launch (stored == current)
- **WHEN** the stored baseUrl equals the current baseUrl
- **THEN** no invalidation log line fires, no prefs write occurs for either key, and bootstrap proceeds directly to the existing seeded-set read

#### Scenario: Jean changes baseUrl between launches
- **WHEN** the stored baseUrl is `http://old.example:8880` and the current baseUrl is `http://new.example:8880`
- **THEN** bootstrap emits exactly one INFO `"...baseUrl changed from=http://old.example:8880 to=http://new.example:8880 — invalidating"`, clears `seeded_novel_urls_v1` to the empty set, writes `seeded_novel_urls_v1_base_url = http://new.example:8880`, and the subsequent pending-set computation treats every READING novel as unseeded

#### Scenario: No-base-url skip does not touch the stored baseUrl
- **WHEN** `TtsServerConfig.getBaseUrl()` returns null/empty on a given launch
- **THEN** the no-base-url WARN fires and bootstrap returns before the invalidation step; `seeded_novel_urls_v1_base_url` is unchanged

#### Scenario: baseUrl change invalidation happens strictly before pending-set read
- **WHEN** bootstrap processes a baseUrl change
- **THEN** the invalidation write to `seeded_novel_urls_v1` is committed under `SEEDED_SET_LOCK` before bootstrap's subsequent `getStringSet("seeded_novel_urls_v1", emptySet)` call that populates the `seeded` local variable used by the pending-set computation

### Requirement: Bootstrap computes a per-novel pending set
`ReadingListBootstrapSync` SHALL, on a background thread (not the main thread), compute the **pending set**, typed `Set<Novel>` internally (so that the per-novel dispatch loop retains the `Novel` object for payload construction). The pending set is defined as:

```
resolveChapterUrl(n) =
    if n.currentChapter is non-null and non-empty after trim → n.currentChapter.trim()
    else if n.url is non-null and non-empty after trim        → n.url.trim()
    else                                                      → null

novelUrl(n) = NovelUrlExtractor.extractNovelBaseUrl(resolveChapterUrl(n))
eligible   = { n in getNovelsByStatus(READING) : resolveChapterUrl(n) ≠ null }
seeded     = SharedPreferences.getStringSet("seeded_novel_urls_v1", emptySet)    // Set<String>
pending    = { n in eligible : novelUrl(n) not in seeded }                        // Set<Novel>
```

**Rationale for the `url` fallback.** In the Android app today, `Novel.currentChapter` is only populated when `ReaderFragment.extractChapterFromTitle(pageTitle)` matches a regex like `Chapter N`. For novel sources whose chapter titles do not match that regex (e.g. freewebnovel.com), `currentChapter` stays null/empty on every chapter load even though the reader IS tracking the position — it writes the full chapter URL to the `Novel.url` column via `novel.setUrl(currentLink)` on every content load. Without the fallback, bootstrap would report `pending=0` for users whose READING list is dominated by such sources, defeating the proposal's stated intent to "sync every READING novel's current chapter to the backend". The fallback preserves the primary rule (prefer `currentChapter` when present) while making the feature work against the real-world data shape.

The **pending count** logged as `N` (e.g. in the entry INFO line) is `|pending|`. The **already count** logged as `M` is `|eligible ∩ { n : novelUrl(n) in seeded }|`, i.e. the number of eligible novels that are already seeded.

#### Scenario: Fresh install with three READING novels
- **WHEN** the seeded set is empty and three novels are marked READING with non-empty `currentChapter`
- **THEN** the pending set (typed `Set<Novel>`) contains all three `Novel` objects, and `|pending| == 3`

#### Scenario: READING novel with null currentChapter AND null url
- **WHEN** a novel is READING, its `currentChapter` is null, and its `url` is also null/empty after trim
- **THEN** `resolveChapterUrl` returns null, the novel is excluded from the pending set, and it is not added to the seeded set

#### Scenario: READING novel with empty currentChapter AND empty url
- **WHEN** a novel is READING, its `currentChapter` is empty or whitespace, and its `url` is also empty/whitespace
- **THEN** `resolveChapterUrl` returns null, the novel is excluded from the pending set, and it is not added to the seeded set

#### Scenario: READING novel with empty currentChapter but non-empty url (fallback path)
- **WHEN** a novel is READING, its `currentChapter` is null/empty/whitespace, and its `url` holds a non-empty chapter URL after trim
- **THEN** `resolveChapterUrl` returns the trimmed `url`, the novel IS eligible, and bootstrap dispatches a sync using that URL as both the novel's chapter URL argument to `syncPosition(...)` and (after `NovelUrlExtractor.extractNovelBaseUrl`) as the seeded-set key

#### Scenario: READING novel with both currentChapter and url set — currentChapter wins
- **WHEN** a novel is READING and both `currentChapter` and `url` hold non-empty chapter URLs (which may differ)
- **THEN** `resolveChapterUrl` returns the trimmed `currentChapter` and `url` is not consulted; bootstrap dispatches using `currentChapter`

#### Scenario: Non-READING novels are excluded
- **WHEN** a novel has status `COMPLETED`, `DROPPED`, or `PLAN_TO_READ`
- **THEN** it is never in the pending set regardless of the seeded set or `currentChapter`

#### Scenario: Already-seeded novel is excluded
- **WHEN** the seeded set contains the novel URL computed for a READING novel
- **THEN** that novel is excluded from the pending set

### Requirement: Zero-work completion is a no-op
When the pending set is empty (either the READING list is empty, or every READING novel has `resolveChapterUrl(n) == null` — i.e. neither `currentChapter` nor `url` supplies a non-empty trimmed chapter URL, or every eligible novel is already seeded), bootstrap SHALL log the entry INFO line with `pending=0`, skip the dispatch loop, log the exit INFO line with `dispatched=0`, and return without any network call. No **seeded-set mutation** shall occur as a result of an empty pending set. This does not prohibit the preceding baseUrl-change invalidation step (which runs earlier in the thread and MAY have written `seeded_novel_urls_v1` / `seeded_novel_urls_v1_base_url`); that write is a correctness operation and is independent of whether the subsequent pending set turns out to be empty.

#### Scenario: Empty READING list
- **WHEN** `getNovelsByStatus(READING)` returns an empty list
- **THEN** the INFO entry line shows `pending=0`, no OkHttp calls are enqueued, and bootstrap returns

#### Scenario: Every novel already seeded
- **WHEN** every READING novel for which `resolveChapterUrl(n) ≠ null` is already in the seeded set
- **THEN** `pending=0`, no OkHttp calls are enqueued, and bootstrap returns

#### Scenario: Every READING novel has neither currentChapter nor url
- **WHEN** `resolveChapterUrl(n) == null` for every novel returned by `getNovelsByStatus(READING)`
- **THEN** `pending=0`, the entry INFO line is emitted with `pending=0 already=0`, no OkHttp calls are enqueued, and bootstrap returns

### Requirement: Bootstrap dispatches per-novel sync via the callback overload
For each novel in the pending set, `ReadingListBootstrapSync` SHALL attempt to call `readingPositionSyncClient.syncPosition(...)` using the callback-bearing overload defined below, inside a per-novel inner try/catch (see "Bootstrap thread handles exceptions deterministically"). The bootstrap thread SHALL NOT wait for callbacks — it SHALL return after the dispatch loop has processed every novel in the pending set. Callbacks complete asynchronously on OkHttp dispatcher threads (or synchronously on the bootstrap thread for enqueue-failure paths).

Let `P = |pending|` (the pending-set size computed at the start of the dispatch loop) and `D` = the count of novels for which `syncPosition(...)` was invoked (i.e. the inner try block reached the call without throwing). Let `S = P − D` = the count of novels skipped by the inner try/catch. The relationship `0 ≤ D ≤ P` SHALL hold, and the entry INFO line's `pending=<P>` SHALL match the exit INFO line's `dispatched=<D>` in meaning: the former is the number of novels the loop intended to process, the latter is the number for which `syncPosition(...)` was actually invoked. `S` does not appear in the logs directly — it is recoverable as `pending - dispatched`, and is bounded above by the count of WARN `skipped novel ...` lines.

#### Scenario: Pending set of N novels, all dispatch successfully
- **WHEN** the pending set contains N novels and no per-novel pre-enqueue exception fires for any of them
- **THEN** `syncPosition(...)` is invoked exactly N times, the entry INFO line shows `pending=N`, and the exit INFO line shows `dispatched=N`

#### Scenario: Pending set of N novels, one skipped by the inner catch
- **WHEN** the pending set contains N novels and the per-novel iteration for exactly one of them throws a Throwable before the `syncPosition(...)` call is reached
- **THEN** `syncPosition(...)` is invoked exactly `N − 1` times, the entry INFO line shows `pending=N`, the exit INFO line shows `dispatched=N-1`, and exactly one WARN `skipped novel ...` line is emitted for the thrown novel

#### Scenario: One ReadingPositionSyncClient instance is reused
- **WHEN** bootstrap enqueues multiple novels
- **THEN** the same `ReadingPositionSyncClient` instance is used for all dispatched calls (it constructs one OkHttpClient internally)

### Requirement: ReadingPositionSyncClient exposes a callback overload with exactly-once semantics
The existing `ReadingPositionSyncClient.syncPosition(...)` class SHALL be extended with a public nested interface `SyncCallback` and an overload on `syncPosition` accepting a nullable `SyncCallback`. The existing no-callback overload SHALL delegate to the new one with `callback = null`. The `SyncCallback.onResult(novelUrl, success, httpCode, error)` method SHALL be invoked exactly once per `syncPosition(...)` call that passes a non-null callback.

#### Scenario: HTTP 2xx response
- **WHEN** the POST returns status code C in [200, 300)
- **THEN** `onResult(novelUrl, true, C, null)` is invoked exactly once on the OkHttp dispatcher thread

#### Scenario: HTTP non-2xx response
- **WHEN** the POST returns status code C outside [200, 300)
- **THEN** `onResult(novelUrl, false, C, null)` is invoked exactly once on the OkHttp dispatcher thread

#### Scenario: IOException transport failure
- **WHEN** the OkHttp call's `onFailure` fires with IOException E
- **THEN** `onResult(novelUrl, false, -1, E)` is invoked exactly once on the OkHttp dispatcher thread

#### Scenario: Synchronous enqueue failure
- **WHEN** `httpClient.newCall(request).enqueue(callback)` or the preceding payload construction throws Throwable T
- **THEN** `onResult(novelUrl, false, -1, T)` is invoked exactly once synchronously on the caller's thread before `syncPosition(...)` returns

#### Scenario: Null callback
- **WHEN** `syncPosition(..., null)` is called
- **THEN** the existing fire-and-forget behavior applies and no callback is invoked

#### Scenario: Backward compatibility for existing callers
- **WHEN** `ReaderFragment` calls `syncPosition(novelUrl, title, current, prev, next)` using the no-callback overload
- **THEN** the call behaves exactly as before this change — payload shape, timeouts, logging, and fire-and-forget semantics are unchanged

### Requirement: Seeded set is versioned and mutated under a lock
The `SharedPreferences` key `"seeded_novel_urls_v1"` SHALL hold a `Set<String>` of novel URLs already confirmed seeded. Every read-copy-mutate-write cycle SHALL be performed while holding a process-scoped monitor (`ReadingListBootstrapSync.SEEDED_SET_LOCK`). Reads SHALL copy the returned `Set` into a new `HashSet` before mutation. Writes SHALL use `SharedPreferences.Editor.putStringSet(...)` followed by `apply()`.

#### Scenario: 2xx callback adds novel URL to the seeded set (happy path)
- **WHEN** `SyncCallback.onResult(novelUrl, true, C, null)` fires with C in [200, 300) and no step of the mutation body throws
- **THEN** the handler performs, in this exact order: (1) acquire `SEEDED_SET_LOCK`, (2) read the current seeded set via `getStringSet`, (3) copy into a new `HashSet`, (4) add `novelUrl`, (5) call `putStringSet("seeded_novel_urls_v1", copy).apply()`, (6) release the lock, (7) log `"ReadingListBootstrap: seeded novel=<url>"` at DEBUG. Exactly one DEBUG `seeded` line fires; no WARN `callback error` line fires for this novel.

#### Scenario: 2xx callback where mutation body throws
- **WHEN** `SyncCallback.onResult(novelUrl, true, C, null)` fires with C in [200, 300) but any step of the mutation body (steps 1–6 above) throws Throwable `t`
- **THEN** the callback-body try/catch (see "Bootstrap thread handles exceptions deterministically") catches `t`, logs `"ReadingListBootstrap: callback error novel=<url>"` at WARN with the stack trace, and releases the lock if it was acquired. No DEBUG `seeded` line fires for this novel. Exactly one log line (the WARN `callback error`) fires for this novel on this callback delivery. **The on-disk seeded-set contents are unspecified**: whether the `apply()` call had already been issued before the throw is not constrained by this spec. On the next launch, the pending-set computation reads whatever the persisted seeded set actually contains and behaves correctly either way — if `apply()` landed, the novel is already seeded and is excluded from the next launch's pending set (the backend also de-duplicates on monotonic timestamp, so any organic sync would be harmless anyway); if it did not, the novel is still in the next pending set and will be retried. Both outcomes are acceptable and indistinguishable to callers.

#### Scenario: Mutual exclusion of DEBUG seeded and WARN callback error
- **WHEN** a 2xx callback fires for a given novel
- **THEN** exactly one of (DEBUG `seeded`, WARN `callback error`) is emitted for that callback delivery — never both, never neither

#### Scenario: Non-2xx or failure callback does not mutate the seeded set
- **WHEN** `SyncCallback.onResult(novelUrl, false, ...)` fires
- **THEN** no SharedPreferences mutation occurs, and `"ReadingListBootstrap: failed novel=<url> httpCode=<code>"` is logged at WARN (with the error stack trace only if the error argument is non-null)

#### Scenario: Concurrent 2xx callbacks for different novels
- **WHEN** two 2xx callbacks fire concurrently on different dispatcher threads
- **THEN** the lock serializes the read-copy-mutate-write cycles and both novel URLs end up in the persisted seeded set

#### Scenario: Next launch reads the persisted set
- **WHEN** a later app launch computes the pending set
- **THEN** every novel URL written to `"seeded_novel_urls_v1"` in the prior process is excluded from the pending set

### Requirement: Bootstrap payload matches the reading-position-sync contract
For each pending novel, bootstrap SHALL construct the `syncPosition(...)` call with:
- `novel_url` = `NovelUrlExtractor.extractNovelBaseUrl(resolveChapterUrl(novel))`
- `novel_title` = `novel.getTitle()`
- `current_chapter_url` = `resolveChapterUrl(novel)` (`currentChapter` when non-empty, else `url` per the eligibility rule)
- `previous_chapter_url` = `null`
- `next_chapter_url` = `null`

The timestamp, device_id, JSON construction, OkHttp POST, and base URL path (`/api/reading-position`) SHALL be produced by `ReadingPositionSyncClient` exactly as they are for organic `ReaderFragment` syncs — no bootstrap-specific override.

#### Scenario: Previous and next are null
- **WHEN** bootstrap constructs the payload for any novel
- **THEN** `previous_chapter_url` and `next_chapter_url` are JSON `null` per the existing `reading-position-sync` spec

#### Scenario: Bootstrap and organic sync produce identical payload shapes
- **WHEN** bootstrap and `ReaderFragment` both sync the same novel at the same chapter
- **THEN** the two payloads differ only in the previous/next fields and the timestamp — all other fields are byte-identical

### Requirement: NovelUrlExtractor is a shared utility with a pinned malformed-input contract
A new public class `com.jeannius.lightnovelreader.sync.NovelUrlExtractor` SHALL expose a static method `public static @NonNull String extractNovelBaseUrl(@Nullable String chapterUrl)`. Its behavior SHALL match the table below. `ReaderFragment.extractNovelBaseUrl` SHALL delegate to this method to preserve its existing callers and tests.

| Input | Output |
|---|---|
| `null` | `""` |
| `""` | `""` |
| A string that is pure whitespace (e.g. `"   "`) | the input unchanged (URI parse may succeed with empty path → falls to the empty-path branch, which returns the input unchanged) |
| A string that does not parse as a URI (URISyntaxException) | the input unchanged |
| A URI whose path is null | the input unchanged |
| A URI whose path is empty (e.g. `"https://host"`) | the input unchanged |
| A URI whose path is exactly `"/"` (e.g. `"https://host/"`) | the input unchanged — after trailing-slash strip the path is empty, falls to the empty-path branch |
| A URI with a single non-empty path segment (e.g. `https://host/novel`) | `<scheme>://<host>[:port]/<segment>` — no segment stripped (the `lastSlash <= 0` branch) |
| A URI with two or more path segments (e.g. `https://host/a/b`) | `<scheme>://<host>[:port]/<parentPath>` (final segment stripped) |
| A URI with a trailing slash on the path (e.g. `https://host/a/b/`) | same as without the trailing slash (`https://host/a/b` collapsed to `https://host/a`) |
| A URI with query and/or fragment | query and fragment are dropped in the output |
| A URI with explicit port > 0 | port is preserved in the output |
| A URI with no explicit port (port == -1) | output has no port |
| A URI with explicit port == 0 (unusual) | output has no port (the implementation tests `port > 0`) |
| A URI with userinfo (e.g. `https://user:pass@host/a/b`) | userinfo is dropped in the output (the implementation reconstructs from scheme + host + port + path only) |
| An IPv6-host URI (e.g. `http://[::1]:8080/novel/ch-1`) | `"http://[::1]:8080/novel"` — host brackets and port preserved by `URI.getHost()` / `URI.getPort()` semantics |
| A URI whose path contains percent-encoded segments (e.g. `https://host/a%2Fb/ch-1`) | `<scheme>://<host>[:port]/a%2Fb` — the path string SHALL be sourced from `URI.getRawPath()` (NOT `URI.getPath()`, which decodes percent-encoded octets and would incorrectly treat `%2F` as a path separator). Percent-encoding is preserved verbatim, and `%2F` does not count as a path separator. |
| A URI where reconstruction itself throws (e.g. host is null despite successful parse) | the input unchanged (the outer try/catch returns `chapterUrl` on any Exception) |

#### Scenario: Null input returns empty string
- **WHEN** `extractNovelBaseUrl(null)` is called
- **THEN** it returns `""`

#### Scenario: Two-segment URL strips the final segment
- **WHEN** `extractNovelBaseUrl("https://lightnovelreader.me/chrysalis/chapter-42")` is called
- **THEN** it returns `"https://lightnovelreader.me/chrysalis"`

#### Scenario: Single-segment URL is returned unchanged (modulo normalization)
- **WHEN** `extractNovelBaseUrl("https://example.com/novel")` is called
- **THEN** it returns `"https://example.com/novel"`

#### Scenario: Port is preserved
- **WHEN** `extractNovelBaseUrl("http://localhost:8080/novel/ch-1")` is called
- **THEN** it returns `"http://localhost:8080/novel"`

#### Scenario: Query and fragment are dropped
- **WHEN** `extractNovelBaseUrl("https://example.com/novel/ch-1?ref=x#top")` is called
- **THEN** it returns `"https://example.com/novel"`

#### Scenario: Unparseable input is returned unchanged
- **WHEN** `extractNovelBaseUrl("not a url")` is called
- **THEN** it returns `"not a url"`

#### Scenario: Single trailing slash path returns input unchanged
- **WHEN** `extractNovelBaseUrl("https://host/")` is called
- **THEN** it returns `"https://host/"` (path collapses to empty after trailing-slash strip, triggering the empty-path branch)

#### Scenario: Userinfo is dropped
- **WHEN** `extractNovelBaseUrl("https://user:pass@host/a/b")` is called
- **THEN** it returns `"https://host/a"`

#### Scenario: IPv6 host with port preserved
- **WHEN** `extractNovelBaseUrl("http://[::1]:8080/novel/ch-1")` is called
- **THEN** it returns `"http://[::1]:8080/novel"`

#### Scenario: Percent-encoded path segments preserved verbatim
- **WHEN** `extractNovelBaseUrl("https://host/a%2Fb/ch-1")` is called
- **THEN** it returns `"https://host/a%2Fb"` — `%2F` is not decoded and does not act as a path separator

#### Scenario: ReaderFragment delegator preserves existing behavior
- **WHEN** existing `ReaderFragment.extractNovelBaseUrl(chapterUrl)` call sites invoke the delegator
- **THEN** the output matches `NovelUrlExtractor.extractNovelBaseUrl(chapterUrl)` byte-for-byte, and any existing test of `ReaderFragment.extractNovelBaseUrl` continues to pass

### Requirement: Bootstrap thread handles exceptions deterministically
The bootstrap thread body SHALL be wrapped in an outer `try { ... } catch (Throwable t) { Log.e(TAG, "ReadingListBootstrap: aborted before enqueue", t); }`. Each per-novel iteration (URL extraction, callback construction, `syncPosition(...)` call) SHALL be wrapped in an inner `try { ... } catch (Throwable t) { Log.w(TAG, "ReadingListBootstrap: skipped novel title=<title> reason=<class>", t); }`. The `SyncCallback.onResult(...)` body that bootstrap registers SHALL itself be wrapped in a `try { ... } catch (Throwable t) { Log.w(TAG, "ReadingListBootstrap: callback error novel=<url>", t); }` so that failures during the seeded-set mutation (e.g. SharedPreferences editor throwing, `HashSet` allocation OOM) are contained on the dispatcher thread rather than crashing the app via OkHttp's default uncaught-exception handler. No exception SHALL escape the bootstrap thread. No exception SHALL cause the `AtomicBoolean bootstrapStarted` to flip back to `false`. No pre-enqueue exception SHALL mutate the seeded set. A callback-thread exception SHALL NOT re-attempt the seeded-set mutation — whether the novel ends up persisted in the seeded set depends on whether `apply()` had already landed before the throw, and the next launch reads the actual persisted set and behaves correctly in either case.

#### Scenario: DB read throws SQLiteException
- **WHEN** `getNovelsByStatus(READING)` throws
- **THEN** the outer catch logs ERROR with stack trace, the seeded set is untouched, and the bootstrap thread exits cleanly

#### Scenario: Per-novel URL extraction throws
- **WHEN** `NovelUrlExtractor.extractNovelBaseUrl` or `syncPosition(...)` throws for one novel in the middle of the pending iteration
- **THEN** the inner catch logs WARN with stack trace for that novel, and the loop continues with the remaining novels

#### Scenario: Outer catch also traps VirtualMachineError
- **WHEN** a pre-enqueue step throws a `VirtualMachineError` (e.g. OOM)
- **THEN** the outer catch(Throwable) still produces the ERROR log line before the thread exits

#### Scenario: Callback-thread exception is contained
- **WHEN** the `SyncCallback.onResult(...)` body throws while mutating the seeded set (e.g. SharedPreferences editor throws)
- **THEN** the callback-body try/catch logs `"ReadingListBootstrap: callback error novel=<url>"` at WARN with the stack trace, the dispatcher thread does not propagate the exception to OkHttp's uncaught handler, and the app does not crash. Whether the novel URL ended up persisted in the seeded set depends on whether `apply()` landed before the throw and is not constrained by this spec; the next launch reads the actual persisted set and acts correctly regardless.

### Requirement: Structured logging severity matrix
Bootstrap SHALL emit log lines matching the table below. Severity assignment SHALL follow the invariant: ERROR only for whole-pass abort; WARN for every other failure; DEBUG for per-novel success; INFO for pass lifecycle. All tags SHALL begin with the literal prefix `ReadingListBootstrap:`.

| Severity | Format | Fires when |
|---|---|---|
| INFO | `"ReadingListBootstrap: seeded-set baseUrl changed from=<stored> to=<current> — invalidating"` | baseUrl-change invalidation fires (including first-launch null→non-null case, in which `<stored>` is rendered as the literal string `null`) |
| INFO | `"ReadingListBootstrap: run pending=<N> already=<M> baseUrl=<url>"` | Bootstrap thread entry, after eligibility computed |
| INFO | `"ReadingListBootstrap: done dispatched=<N>"` | Bootstrap thread exit after the dispatch loop finishes (i.e. all N `syncPosition(...)` calls have returned from the caller's perspective — callbacks may still be pending on dispatcher threads) |
| WARN | `"ReadingListBootstrap: skipped no-base-url"` | `TtsServerConfig.getBaseUrl()` null/empty |
| WARN | `"ReadingListBootstrap: skipped novel title=<title> reason=<class>"` + stack trace | Per-novel inner try/catch caught a Throwable |
| WARN | `"ReadingListBootstrap: failed novel=<url> httpCode=<code>"` (+ stack trace if error ≠ null) | `SyncCallback.onResult(success=false, ...)` |
| WARN | `"ReadingListBootstrap: callback error novel=<url>"` + stack trace | Callback body's try/catch trapped a Throwable while mutating the seeded set |
| DEBUG | `"ReadingListBootstrap: seeded novel=<url>"` | `SyncCallback.onResult(success=true, ...)` after the seeded-set lock has been released and the `apply()` call has been issued |
| ERROR | `"ReadingListBootstrap: aborted before enqueue"` + stack trace | Outer try/catch(Throwable) trapped the bootstrap thread body |

Log ordering is specified along two axes:

1. **Same-thread ordering** — lines emitted on the bootstrap thread appear in the order the bootstrap thread emits them. This includes: INFO entry, INFO exit, WARN `skipped no-base-url`, WARN `skipped novel ...` (per-novel pre-enqueue skip), ERROR `aborted before enqueue`, **and** any callback-originating log line (DEBUG `seeded`, WARN `failed`, or WARN `callback error`) that fires via the synchronous-enqueue-failure path defined in the `SyncCallback` exactly-once contract. In the synchronous-enqueue-failure case, the callback body executes on the bootstrap thread inside `syncPosition(...)`, so its log line is emitted before the bootstrap thread proceeds to the next iteration — and therefore before the INFO exit line.

2. **Per-novel causal ordering** — for each novel, the callback-originating log line fires no earlier than the moment `syncPosition(...)` is **invoked** for that novel. This holds uniformly for all three callback-delivery paths: HTTP response (callback fires later on a dispatcher thread), transport failure (same), and synchronous-enqueue-failure (callback fires inside the call on the bootstrap thread, before the call returns).

**Unspecified ordering** — for any callback log line that is delivered via the HTTP-response or transport-failure paths (i.e. fires asynchronously on an OkHttp dispatcher thread), there is no specified ordering between that line and any other line emitted on the bootstrap thread after that novel's `syncPosition(...)` has been invoked. In particular, the INFO exit line MAY appear before, interleaved with, or after any dispatcher-thread callback log line. Test assertions SHALL check for the presence and severity of the expected line set, not for the relative order of the INFO exit line against dispatcher-thread callback log lines.

#### Scenario: Successful bootstrap of two novels (log set)
- **WHEN** bootstrap runs with two pending novels, both return 2xx
- **THEN** once all callbacks have fired, logcat contains exactly this set of lines: one INFO entry line, one INFO exit line, and two DEBUG `seeded` lines (one per novel). No WARN or ERROR lines. The INFO entry line precedes everything else. The INFO exit line may appear before, interleaved with, or after the DEBUG `seeded` lines.

#### Scenario: One novel fails, one succeeds (log set)
- **WHEN** bootstrap runs with two pending novels, one returns 500 and one returns 2xx
- **THEN** once all callbacks have fired, logcat contains exactly this set of lines: one INFO entry line, one INFO exit line, one WARN `failed` line for the 500 novel, and one DEBUG `seeded` line for the 2xx novel. The INFO entry line precedes everything else. Relative ordering among the INFO exit line, WARN `failed` line, and DEBUG `seeded` line is unspecified.

#### Scenario: Whole-pass abort
- **WHEN** the DB read throws before any novels are dispatched
- **THEN** logcat contains at most the INFO entry line (only if it was reached before the throw) and exactly one ERROR `aborted before enqueue` line; no WARN, no DEBUG, and no INFO exit line are emitted

### Requirement: Bootstrap runs off the main thread
All DB queries, SharedPreferences reads/writes, and `syncPosition(...)` calls made by `ReadingListBootstrapSync.run(...)` SHALL execute on a background thread. `run(...)` itself MAY return synchronously after posting work to the background thread, as long as no blocking I/O occurs on the caller (which is always the main thread from `onCreate`).

#### Scenario: Caller is the main thread
- **WHEN** `run(context)` is called from `MainActivityWithBottomNav.onCreate` on the main thread
- **THEN** it returns within constant time regardless of DB size or network latency, and no synchronous DB/network/disk I/O is performed on the main thread before returning

#### Scenario: Callbacks run on OkHttp dispatcher threads
- **WHEN** `SyncCallback.onResult` fires for the HTTP-response or transport-failure paths
- **THEN** it runs on an OkHttp dispatcher thread (not the main thread, not the bootstrap background thread)

#### Scenario: Synchronous-enqueue-failure callback runs on the bootstrap thread
- **WHEN** `syncPosition(...)` fails synchronously and invokes the caller-thread fallback
- **THEN** `SyncCallback.onResult` fires on the bootstrap background thread — never on the main thread
