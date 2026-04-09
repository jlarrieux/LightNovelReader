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

## Delta Spec

This specification introduces the `reading-position-sync` capability. It modifies the `reader-ux` capability by adding a position sync call in the content-load success path.
