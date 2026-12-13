# reading-position-sync Specification

## Purpose
Defines requirements for the reading position sync client that sends the current novel/chapter state to the Hermes backend via HTTP POST on every successful content load, and for the server-side endpoint that receives and stores position data with monotonic timestamp enforcement.
## Requirements
### Requirement: Sync position on content load
The system SHALL send the current reading position to the Hermes backend via POST /reading-position whenever a chapter content load completes successfully. The sync is fire-and-forget — the result is discarded, and failures are silently dropped. The next successful content load naturally retries with the latest position.

#### Scenario: Successful sync after chapter load
- **WHEN** a chapter content load succeeds in ReaderFragment
- **THEN** system fires an async HTTP POST to /reading-position with the novel URL, title, current/previous/next chapter URLs, timestamp, and device ID, and discards the response

#### Scenario: Sync fails (network error, timeout, non-2xx)
- **WHEN** the POST to /reading-position fails for any reason (network unreachable, timeout, 4xx, 5xx)
- **THEN** system logs the failure at WARN level and takes no further action — no retry, no queue, no user notification

#### Scenario: Server returns 200 (stale timestamp)
- **WHEN** the server returns 200 with status "skipped"
- **THEN** system treats it as success (2xx) and discards the response — the client does not distinguish "written" from "skipped"

### Requirement: Construct sync payload
The sync client SHALL construct a JSON payload with the following fields:
- `novel_url` (string, required): base URL of the novel, passed by the caller (ReaderFragment extracts it via `extractNovelBaseUrl()`)
- `novel_title` (string, required): display title of the novel
- `current_chapter_url` (string, required): full URL of the current chapter
- `previous_chapter_url` (string, nullable): URL of the previous chapter, or JSON null at the first chapter
- `next_chapter_url` (string, nullable): URL of the next chapter, or JSON null at the last chapter
- `timestamp` (string, required): ISO 8601 UTC with exactly 3 decimal places and trailing Z, formatted as `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'`
- `device_id` (string, required): `Build.MODEL + "_" + ANDROID_ID`, computed once at construction

#### Scenario: novel_url is caller-provided
- **WHEN** the sync client receives `novel_url` from the caller
- **THEN** it includes the value as-is in the JSON payload — the sync client does not derive or validate it

#### Scenario: First chapter (no previous)
- **WHEN** the current chapter is the first chapter
- **THEN** `previous_chapter_url` is JSON null

#### Scenario: Last chapter (no next)
- **WHEN** the current chapter is the last chapter
- **THEN** `next_chapter_url` is JSON null

#### Scenario: Timestamp format
- **WHEN** the timestamp is generated
- **THEN** it uses `DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(Instant.now())` — guaranteed exactly 3 decimal places

### Requirement: Async HTTP POST via OkHttp enqueue
The sync client SHALL use `OkHttpClient.newCall(request).enqueue(callback)` to fire the POST on OkHttp's background dispatcher. The callback logs the result and discards it. No CompletableFuture, no executor.

#### Scenario: Dedicated OkHttpClient instance
- **WHEN** the sync client is constructed
- **THEN** it creates a dedicated OkHttpClient with 2-second connect timeout and 3-second read timeout, separate from the TTS client

#### Scenario: Non-blocking call from UI thread
- **WHEN** syncPosition() is called from the content-load callback on the main thread
- **THEN** OkHttp enqueue returns immediately — the POST executes on OkHttp's dispatcher thread pool

### Requirement: Device ID derivation
The sync client SHALL derive the device ID as `Build.MODEL + "_" + Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)`. This value is computed once in the constructor and reused for all calls. No permissions are required.

#### Scenario: Device ID stability
- **WHEN** the app is used across multiple sessions without factory reset
- **THEN** the device ID remains the same (ANDROID_ID is stable per app installation)

### Requirement: ReaderFragment integration
ReaderFragment SHALL call `syncClient.syncPosition(...)` in the content-load success callback, after the prefetch trigger and before notes restoration. The sync client instance is created in `onViewCreated()`.

#### Scenario: Integration point ordering
- **WHEN** content load succeeds
- **THEN** the execution order is: set tempText → update currentLink → trigger prefetch → sync position → restore notes

#### Scenario: Novel URL derivation in fragment
- **WHEN** ReaderFragment calls syncPosition
- **THEN** it passes `extractNovelBaseUrl(currentLink)` as the novel URL, `titleAndHost` as the title, and `currentLink`, `previousLink`, `nextLink` as chapter URLs

#### Scenario: Novel URL extraction from chapter URL
- **WHEN** the chapter URL is `https://lightnovelreader.me/chrysalis/chapter-42`
- **THEN** `extractNovelBaseUrl()` returns `https://lightnovelreader.me/chrysalis` (last path segment stripped, no trailing slash)

#### Scenario: Multi-segment path novel URL extraction
- **WHEN** the chapter URL is `https://example.com/novel/my-story/ch-1`
- **THEN** `extractNovelBaseUrl()` returns `https://example.com/novel/my-story`

#### Scenario: Single path segment URL (no chapter segment to strip)
- **WHEN** the chapter URL has only one path segment (e.g., `https://example.com/novel`)
- **THEN** `extractNovelBaseUrl()` returns the URL unchanged — cannot strip further without losing the novel identifier

#### Scenario: URL parsing failure in extraction
- **WHEN** URL parsing fails (malformed URI) in `extractNovelBaseUrl()`
- **THEN** it returns the full chapter URL as-is (degraded — one doc per chapter instead of per novel)

### Requirement: Observability
The sync client SHALL log each sync attempt at DEBUG level (URL and status code or exception class). Failed syncs SHALL be logged at WARN level with the failure reason. No user-visible errors.

#### Scenario: Successful sync logging
- **WHEN** POST returns 2xx
- **THEN** system logs at DEBUG: sync target URL and response code

#### Scenario: Failed sync logging
- **WHEN** POST fails (IOException, non-2xx)
- **THEN** system logs at WARN: sync target URL and failure reason (exception class or HTTP status)

### Requirement: Server endpoint — POST /reading-position
The Hermes backend SHALL expose a POST /reading-position route that accepts the sync payload, validates it, and upserts into MongoDB collection `hermes.reading_positions` keyed on `novel_url`.

#### Scenario: Successful write (new or newer timestamp)
- **WHEN** the incoming timestamp is strictly greater than the stored document's timestamp (or no document exists)
- **THEN** server upserts the full payload into MongoDB and returns 201 with `{"status": "written"}`

#### Scenario: Stale timestamp (equal or older)
- **WHEN** the incoming timestamp is less than or equal to the stored document's timestamp
- **THEN** server returns 200 with `{"status": "skipped", "reason": "stale"}`

#### Scenario: Future timestamp rejection
- **WHEN** the incoming timestamp is more than 5 minutes ahead of server time
- **THEN** server returns 400 with `{"status": "rejected", "reason": "future_timestamp"}`

#### Scenario: Invalid timestamp format
- **WHEN** the timestamp does not match regex `^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$`
- **THEN** server returns 400 with `{"status": "rejected", "reason": "invalid_timestamp"}`

#### Scenario: Missing required field
- **WHEN** a required field (novel_url, novel_title, current_chapter_url, timestamp, device_id) is missing or null
- **THEN** server returns 400 with `{"status": "rejected", "reason": "missing_field", "field": "<name>"}`

#### Scenario: Invalid field type
- **WHEN** a required field is not a JSON string, or a nullable field is neither a string nor null
- **THEN** server returns 400 with `{"status": "rejected", "reason": "invalid_type", "field": "<name>"}`

#### Scenario: Invalid JSON body
- **WHEN** the request body is not valid JSON or Content-Type is not application/json
- **THEN** server returns 400 with `{"status": "rejected", "reason": "invalid_json"}`

### Requirement: Server datastore failure handling
The server SHALL return 500 with `{"status": "error", "reason": "datastore_unavailable"}` if MongoDB is unreachable or the upsert operation fails due to a database error (connection timeout, write concern error, etc.). The client treats this the same as any other non-2xx — silently dropped.

#### Scenario: MongoDB connection failure
- **WHEN** the server cannot connect to MongoDB during the upsert
- **THEN** server returns 500 with `{"status": "error", "reason": "datastore_unavailable"}`

#### Scenario: MongoDB write error
- **WHEN** the MongoDB write operation fails (e.g., write concern error)
- **THEN** server returns 500 with `{"status": "error", "reason": "datastore_unavailable"}`

### Requirement: MongoDB collection index
The `hermes.reading_positions` collection SHALL have a unique index on `novel_url`. This index serves two purposes: (1) enforces the one-document-per-novel invariant at the database level, and (2) ensures the `update_one` lookups by `novel_url` are indexed scans, not collection scans.

#### Scenario: Index creation
- **WHEN** the Hermes backend starts or the collection is first used
- **THEN** the collection has a unique index on `{"novel_url": 1}` (created via `create_index` with `unique=True` at startup)

### Requirement: Server validation is explicit
The Hermes backend route handler SHALL perform all validation explicitly in Python code — parse JSON, check each required field for presence and correct type, validate timestamp regex, check future guard. The handler SHALL NOT rely on Quart/Pydantic auto-validation. All 400 response bodies SHALL match the contract exactly.

#### Scenario: Validation order
- **WHEN** a request arrives
- **THEN** validation runs in order: check Content-Type is application/json → parse JSON body → check required fields present and non-null → check types → validate timestamp format → check future guard → proceed to upsert. If Content-Type is missing or not application/json, return 400 with `{"status": "rejected", "reason": "invalid_json"}` before attempting to parse the body.

### Requirement: Server monotonicity enforcement
The server SHALL enforce monotonicity using a single atomic `update_one` with an aggregation pipeline update and `upsert=True`. The filter is `{"novel_url": incoming_novel_url}`. The pipeline conditionally replaces the document only when the incoming timestamp is newer or the document is new:

```
update_one(
    {"novel_url": incoming_novel_url},
    [{"$replaceRoot": {"newRoot": {
        "$cond": {
            "if": {"$or": [
                {"$eq": [{"$type": "$timestamp"}, "missing"]},
                {"$lt": ["$timestamp", incoming_timestamp]}
            ]},
            "then": {<all incoming fields>},
            "else": "$$ROOT"
        }
    }}}],
    upsert=True
)
```

Result interpretation:
- `upserted_id is not None` → new document inserted, return 201
- `modified_count > 0` → existing document updated (incoming timestamp was newer), return 201
- `matched_count > 0 and modified_count == 0` → existing document unchanged (incoming timestamp was stale, `$$ROOT` preserved), return 200 "skipped"

This is a single MongoDB operation — fully atomic, no multi-step race possible.

#### Scenario: First write for a novel (no existing document)
- **WHEN** no document exists for the given novel_url
- **THEN** `upsert=True` inserts the document with all incoming fields, server returns 201

#### Scenario: Newer timestamp overwrites existing
- **WHEN** the incoming timestamp is strictly greater than the stored timestamp
- **THEN** the `$cond` evaluates to the incoming fields, replacing the document, server returns 201

#### Scenario: Stale timestamp skipped
- **WHEN** the incoming timestamp is less than or equal to the stored timestamp
- **THEN** the `$cond` evaluates to `$$ROOT` (preserving the existing document), `modified_count == 0`, server returns 200 "skipped"

#### Scenario: Concurrent writes for same novel
- **WHEN** two sync requests arrive nearly simultaneously for the same novel_url
- **THEN** MongoDB's document-level locking serializes the operations; each sees the latest state when it executes, so only the strictly newest timestamp persists

### Requirement: Server timestamp comparison
Timestamps are stored and compared as strings. Lexicographic string comparison is correct because the format is fixed-width canonical ISO 8601 (`YYYY-MM-DDTHH:MM:SS.mmmZ`). The server SHALL NOT parse timestamps into datetime objects for comparison — string comparison is sufficient and simpler.

#### Scenario: String-based timestamp ordering
- **WHEN** comparing `2026-04-08T21:00:00.000Z` and `2026-04-08T22:00:00.000Z`
- **THEN** lexicographic comparison correctly orders the second as newer

### Requirement: Canonical Royal Road novel URL extraction

The shared `NovelUrlExtractor.extractNovelBaseUrl()` SHALL derive a novel-level
URL for recognized Royal Road novel and chapter paths used by both
`ReaderFragment` content-load sync and `ReadingListBootstrapSync`. A recognized
URL SHALL use the canonical origin `https://www.royalroad.com`. Its output path
SHALL be `/fiction/<fiction-id>` with the source novel slug appended when
present. Query and fragment components and a single optional trailing slash
SHALL not appear in the result.

The host SHALL match case-insensitively when it is exactly `royalroad.com` or
ends in the DNS-label suffix `.royalroad.com`, including `www.royalroad.com`.
Look-alike hosts such as `royalroad.com.example` SHALL retain the existing
non-Royal-Road extraction behavior.

Royal Road path recognition SHALL use the raw path split only on literal `/`
characters. Fiction and chapter IDs SHALL be non-empty ASCII decimal digits.
Slugs SHALL be one non-empty raw path segment and SHALL be preserved without
percent-decoding. A percent-encoded slash inside a slug SHALL remain part of
that slug. The accepted paths, each with at most one optional trailing slash,
are:

| Input path | Output path |
| --- | --- |
| `/fiction/<id>` | `/fiction/<id>` |
| `/fiction/<id>/<novel-slug>` | `/fiction/<id>/<novel-slug>` |
| `/fiction/<id>/chapter/<chapter-id>` | `/fiction/<id>` |
| `/fiction/<id>/chapter/<chapter-id>/<chapter-slug>` | `/fiction/<id>` |
| `/fiction/<id>/<novel-slug>/chapter/<chapter-id>` | `/fiction/<id>/<novel-slug>` |
| `/fiction/<id>/<novel-slug>/chapter/<chapter-id>/<chapter-slug>` | `/fiction/<id>/<novel-slug>` |

Empty interior segments, missing required segments, non-numeric IDs, and extra
segments outside these forms SHALL be treated as unrecognized. For a
Royal-Road-host URL with an unrecognized path, or for an input that cannot be
parsed or reconstructed, the extractor SHALL return the original input
unchanged and SHALL NOT throw. For every non-Royal-Road host, extraction SHALL
retain its existing behavior, including generic and freewebnovel.com results.

#### Scenario: Royal Road chapter with and without a chapter slug
- **WHEN** the extractor receives either
  `https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408` or
  `https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement`
- **THEN** it returns `https://www.royalroad.com/fiction/22518/chrysalis`

#### Scenario: Royal Road chapter with trailing slash, query, and fragment
- **WHEN** the extractor receives
  `https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709-judgement/?ref=x#top`
- **THEN** it returns `https://www.royalroad.com/fiction/22518/chrysalis`

#### Scenario: Royal Road chapter path without a novel slug
- **WHEN** the extractor receives either
  `https://royalroad.com/fiction/22518/chapter/2857408` or
  `https://royalroad.com/fiction/22518/chapter/2857408/chapter-1709`
- **THEN** it returns `https://www.royalroad.com/fiction/22518`

#### Scenario: Royal Road URL already at novel level
- **WHEN** the extractor receives
  `https://www.royalroad.com/fiction/22518/chrysalis/`
- **THEN** it returns `https://www.royalroad.com/fiction/22518/chrysalis`

#### Scenario: Royal Road host matching respects DNS label boundaries
- **WHEN** the extractor receives a recognized path on `WWW.RoyalRoad.com:8443`
- **THEN** it recognizes the Royal Road host and emits the canonical HTTPS origin without the input port

#### Scenario: Royal Road look-alike host keeps generic extraction
- **WHEN** the extractor receives `https://royalroad.com.example/fiction/22518/chrysalis/chapter/2857408`
- **THEN** it applies the existing generic extraction behavior and returns `https://royalroad.com.example/fiction/22518/chrysalis/chapter`

#### Scenario: Royal Road raw slug preserves encoded separators
- **WHEN** the extractor receives a recognized path whose novel slug contains `%2F`
- **THEN** it preserves `%2F` in the output slug without treating it as a path separator

#### Scenario: Unsupported Royal Road path is returned unchanged
- **WHEN** the extractor receives a Royal Road path with a non-numeric ID, an empty interior segment, a missing required segment, or extra segments after the chapter route
- **THEN** it returns the original input unchanged without throwing

#### Scenario: Unparseable URL does not throw
- **WHEN** the extractor receives `https://www.royalroad.com/fiction/%ZZ/chrysalis/chapter/2857408`
- **THEN** it returns the original input unchanged without throwing

#### Scenario: Non-Royal-Road extraction remains unchanged
- **WHEN** the extractor receives `https://www.freewebnovel.com/novel/example/chapter-1` or `https://example.com/novel/my-story/ch-1`
- **THEN** it returns `https://www.freewebnovel.com/novel/example` or `https://example.com/novel/my-story`, respectively

### Requirement: Reading-list bootstrap syncs canonical Royal Road addresses

`ReadingListBootstrapSync` SHALL continue to apply its existing reading-status
and chapter-URL resolution rules and derive the `novel_url` from the resolved
chapter URL through the shared extractor. For a recognized Royal Road URL, the
payload SHALL use the canonical novel address as `novel_url` and retain the
selected row's resolved chapter URL as `current_chapter_url`, its title as
`novel_title`, and null previous/next chapter URLs.

The seeded set SHALL continue to contain successfully seeded `novel_url`
strings. If an existing seeded value is a chapter-shaped Royal Road URL, it
does not match the new canonical novel address; bootstrap SHALL therefore send
the canonical address once on the next run. A successful 2xx result SHALL seed
the canonical address while retaining the old value and local rows. A failed
request SHALL leave the canonical address unseeded for the existing later-run
retry behavior. This change SHALL NOT rewrite, re-key, or delete stored phone
or server reading positions, or remove old seeded values.

Within one bootstrap run, eligible rows that resolve to the same recognized
Royal Road canonical address SHALL produce at most one dispatch for that
address. Bootstrap SHALL choose the row with the greatest `lastReadDate`; when
dates tie, it SHALL choose the first row in the existing reading-list query
order. The selected row supplies the title and current chapter URL. The group
retains the first-seen dispatch position. A canonical address already present
in the seeded set skips the whole group. Rows whose inputs are not recognized
Royal Road routes, including unrecognized Royal Road paths that fall back
unchanged, and all non-Royal-Road rows SHALL retain the existing per-row
behavior.

Choosing the most recently read local row avoids sending multiple near-
simultaneous updates for the same canonical key where a newer request timestamp
could otherwise belong to an older local row. Server timestamp enforcement
continues to reject a request older than the stored update. Chapter number is
not a monotonicity rule: a later reread of an earlier chapter is the most
recently read position and is acceptable to sync.

#### Scenario: A changed Royal Road seed is sent once
- **WHEN** the seeded set contains a chapter-shaped Royal Road URL but not the canonical novel address for a reading-list row
- **THEN** bootstrap sends one payload with the canonical address in `novel_url` and the resolved chapter URL in `current_chapter_url`

#### Scenario: Successful canonical Royal Road request seeds the new key
- **WHEN** the request for a canonical Royal Road address succeeds with a 2xx result
- **THEN** bootstrap adds the canonical address to the seeded set, keeps the old seeded value, and skips the canonical address on later runs

#### Scenario: Failed canonical Royal Road seed remains retryable
- **WHEN** a request for a canonical Royal Road address fails
- **THEN** bootstrap does not add that address to the seeded set and may send it again on a later run under the existing retry behavior

#### Scenario: Duplicate Royal Road rows select the latest local reading position
- **WHEN** multiple eligible rows resolve to the same unseeded canonical Royal Road address
- **THEN** bootstrap sends exactly one payload using the row with the greatest `lastReadDate`, breaking a tie with the first row in query order
- **AND** a later reread of an earlier-numbered chapter may be selected because latest read time, rather than chapter number, identifies the current local position

#### Scenario: Seeded Royal Road group is skipped and other rows remain independent
- **WHEN** multiple eligible Royal Road rows resolve to an address already in the seeded set
- **THEN** bootstrap dispatches none of those rows

#### Scenario: Non-Royal-Road and unrecognized rows remain independent
- **WHEN** non-Royal-Road rows or rows with unrecognized Royal Road inputs are pending
- **THEN** bootstrap retains their existing independent-row dispatch behavior

### Requirement: Reading-list bootstrap selects and forwards a valid chapter URL
For each canonical READING novel, `ReadingListBootstrapSync` SHALL select a
chapter URL by evaluating `Novel.currentChapter` first and `Novel.url` second.
Before inspecting either candidate, it SHALL exclude replay-copy rows. This
exclusion SHALL happen before chapter-URL validation, URL extraction, key
coalescing, seeded-set lookup, and sync dispatch. A candidate is valid only
when it is non-null, its trimmed value can be constructed as a `java.net.URL`,
the resulting protocol is `http` or `https` (case-insensitive), and the
resulting host is non-null and non-empty. `java.net.URL` construction and its
protocol and host accessors are the complete validity check; bootstrap SHALL
NOT additionally require parsing as a `java.net.URI`. Bootstrap SHALL select
the trimmed `currentChapter` when it is valid, otherwise the trimmed `url`
when it is valid. When deriving `novel_url`, it SHALL use
`NovelUrlExtractor.extractRecognizedRoyalRoadNovelUrl()` for URLs recognized
as Royal Road and `NovelUrlExtractor.extractNovelBaseUrl()` for every other
URL. It SHALL use the selected trimmed string unchanged as
`current_chapter_url` in the existing reading-position sync payload.

If neither candidate is valid, bootstrap SHALL skip the row before
URL extraction or sync dispatch, emit one warning for that row containing its
database row ID and the fixed reason `no-valid-chapter-url`, and omit both
candidate values from the warning. It SHALL continue processing later rows.

The never-committed `bulk-reading-list-sync` text differs on this behavior; this requirement governs, with reconciliation tracked by Akasha task `6b14df2413b4e577a6d1a5a9`.

#### Scenario: Replay copy with a valid chapter URL is excluded before extraction
- **WHEN** a reading-list bootstrap contains a replay-copy row with a valid chapter URL that derives the same server key as its canonical novel
- **THEN** bootstrap skips the copy before validating or extracting its chapter URL
- **AND** the copy contributes no server key, seeded-set lookup, or sync request
- **AND** the canonical row remains eligible under the existing bootstrap rules

#### Scenario: Invalid currentChapter falls back to a valid url
- **WHEN** a READING novel has display text such as `Chapter 123` in `currentChapter` and a valid absolute HTTP or HTTPS URL in `url`
- **THEN** bootstrap selects the trimmed `url`, passes it to the novel URL extractor, and uses that same string as `current_chapter_url`

#### Scenario: Both candidates are invalid and a later row continues
- **WHEN** a READING novel has no valid absolute HTTP or HTTPS URL in either `currentChapter` or `url`, and a later READING row has a valid candidate
- **THEN** bootstrap skips the invalid row before URL extraction or sync, emits one warning with that row's database ID and `no-valid-chapter-url` but neither candidate value, and continues to process the later row

#### Scenario: java.net.URL-valid raw-space path is preserved
- **WHEN** a READING novel has a candidate such as `https://example.com/chapter one` that `java.net.URL` accepts with protocol `https` and a non-empty host, even though `java.net.URI` rejects it
- **THEN** the candidate is valid and bootstrap passes its trimmed original string unchanged to the extractor and as `current_chapter_url`, without encoding or repairing the path

#### Scenario: Valid currentChapter remains preferred
- **WHEN** a READING novel has valid absolute HTTP or HTTPS URLs in both `currentChapter` and `url`
- **THEN** bootstrap selects the trimmed `currentChapter` and uses that same unchanged string for URL extraction and `current_chapter_url`

## Delta Spec

This specification introduces the `reading-position-sync` capability. It modifies the `reader-ux` capability by adding a position sync call in the content-load success path.
