# reading-position-sync Tasks

## Android Client

### T1: Create ReadingPositionSyncClient class
**File:** `app/src/main/java/com/jeannius/lightnovelreader/sync/ReadingPositionSyncClient.java`
**What:** New class in new `sync` package. Constructor takes `Context` (for ANDROID_ID) and server base URL. Computes `deviceId` once (`Build.MODEL + "_" + ANDROID_ID`). Creates dedicated `OkHttpClient` with 2s connect timeout and 3s read timeout. Public method `syncPosition(String novelUrl, String novelTitle, String currentChapterUrl, String previousChapterUrl, String nextChapterUrl)` builds JSON payload with `timestamp` (ISO 8601 UTC via `DateTimeFormatter`, 3 decimal places) and fires async POST to `{baseUrl}/api/reading-position` via `enqueue()`. Callback logs at DEBUG on 2xx, WARN on failure/non-2xx.
**Acceptance:**
- `syncPosition()` with null `previousChapterUrl` produces `"previous_chapter_url": null` in JSON (not missing key)
- `syncPosition()` with null `nextChapterUrl` produces `"next_chapter_url": null` in JSON
- `timestamp` matches regex `^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$`
- `deviceId` is `Build.MODEL + "_" + ANDROID_ID` (computed once in constructor)
- POST fires on OkHttp dispatcher thread, `syncPosition()` returns immediately on caller thread
- Content-Type header is `application/json`
- POST URL is `{baseUrl}/api/reading-position` (under /api/ prefix, consistent with TTS API routing)

### T2: Add extractNovelBaseUrl() to ReaderFragment
**File:** `app/src/main/java/com/jeannius/lightnovelreader/ReaderFragment.java`
**What:** Private static method using `java.net.URI` to strip the last path segment from a chapter URL. Returns `scheme://host` + all path segments except last. Trailing slashes removed, query/fragment dropped. Single-segment paths returned unchanged. Malformed URIs return the input string as-is.
**Acceptance:**
- `extractNovelBaseUrl("https://lightnovelreader.me/chrysalis/chapter-42")` → `"https://lightnovelreader.me/chrysalis"`
- `extractNovelBaseUrl("https://example.com/novel/my-story/ch-1")` → `"https://example.com/novel/my-story"`
- `extractNovelBaseUrl("https://example.com/novel")` → `"https://example.com/novel"` (single segment unchanged)
- `extractNovelBaseUrl("https://example.com/novel/ch-1?ref=foo#bar")` → `"https://example.com/novel"` (query and fragment dropped)
- `extractNovelBaseUrl("https://example.com/novel/ch-1/")` → `"https://example.com/novel"` (trailing slash stripped before segment removal)
- `extractNovelBaseUrl("not a url")` → `"not a url"` (malformed returns input)

### T3: Integrate sync call in ReaderFragment content-load callback
**File:** `app/src/main/java/com/jeannius/lightnovelreader/ReaderFragment.java`
**What:** Instantiate `ReadingPositionSyncClient` in `onViewCreated()` using `TtsServerConfig.getServerUrl(context)` as base URL (same TTS API server). Call `syncClient.syncPosition(extractNovelBaseUrl(currentLink), titleAndHost, currentLink, previousLink, nextLink)` in the content-load success callback, after prefetch trigger and before notes restoration.
**Acceptance:**
- `syncClient` is initialized in `onViewCreated()` (not lazily)
- `syncPosition()` is called on every successful content load (chapter open and chapter navigation)
- Call site is after `prefetcher.prefetch(...)` and before notes restoration
- `previousLink` and `nextLink` may be null — passed directly (sync client handles null)

## TTS API Server (cross-repo: `/home/jeannius/programming/python/tts-api/`)

### T4: Add reading_positions collection access to TTS API DB layer
**File:** `db.py`
**What:** Add a `ReadingPositionDB` class (or extend `JobDB`) that provides access to the `reading_positions` collection via Motor (async MongoDB client already configured via `MONGODB_URL`). The TTS API already has Motor/MongoDB wired up for `tts_db` — this task adds a new collection reference. The collection name is `reading_positions` in the existing database. At startup, ensure unique index on `novel_url` via `create_index("novel_url", unique=True)` (idempotent).
**Acceptance:**
- `ReadingPositionDB` (or equivalent) provides async access to `reading_positions` collection
- Unique index on `novel_url` is created at startup
- After restart, `collection.index_information()` includes unique index on `novel_url`
- Uses the same `MONGODB_URL` and Motor client as the existing `JobDB`

### T5: Add POST /api/reading-position route with validation and atomic upsert
**Files:** `app.py` (route registration + handler)
**What:** New Quart route `POST /api/reading-position` in `app.py`. Validation order: check `Content-Type` is `application/json` → parse JSON → check required fields (`novel_url`, `novel_title`, `current_chapter_url`, `timestamp`, `device_id`) present and non-null strings → check nullable fields (`previous_chapter_url`, `next_chapter_url`) are string or null → validate timestamp regex `^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$` → check future guard (server time + 5 min). On pass, perform atomic `update_one` with aggregation pipeline (`$replaceRoot` + `$cond`) and `upsert=True`. Filter on `novel_url`. Pipeline conditionally replaces only when incoming timestamp > stored (or document new). Wrap MongoDB operations in `try/except` → 500.
**Acceptance:**
- Missing Content-Type → 400 `{"status": "rejected", "reason": "invalid_json"}`
- Malformed JSON → 400 `{"status": "rejected", "reason": "invalid_json"}`
- Missing `novel_url` → 400 `{"status": "rejected", "reason": "missing_field", "field": "novel_url"}`
- `timestamp` as integer → 400 `{"status": "rejected", "reason": "invalid_type", "field": "timestamp"}`
- Bad timestamp format → 400 `{"status": "rejected", "reason": "invalid_timestamp"}`
- Future timestamp (>5 min ahead) → 400 `{"status": "rejected", "reason": "future_timestamp"}`
- New novel → 201 `{"status": "written"}`
- Newer timestamp → 201 `{"status": "written"}`
- Stale/equal timestamp → 200 `{"status": "skipped", "reason": "stale"}`
- `previous_chapter_url` as integer → 400 `{"status": "rejected", "reason": "invalid_type", "field": "previous_chapter_url"}`
- `next_chapter_url` as boolean → 400 `{"status": "rejected", "reason": "invalid_type", "field": "next_chapter_url"}`
- `previous_chapter_url` as null → accepted (nullable field)
- `previous_chapter_url` as string → accepted (nullable field)
- MongoDB down → 500 `{"status": "error", "reason": "datastore_unavailable"}`

## Ordering

T1 → T2 → T3 (Android client complete) → T4 → T5 (server complete). T4 (DB + index) MUST be activated before T5 (route) to guarantee the unique constraint and collection access exist before the write path accepts traffic. Server must be deployed before Android client update ships. Android client gracefully handles 404 if endpoint is not yet available.
