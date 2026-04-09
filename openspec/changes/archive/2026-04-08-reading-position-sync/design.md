## Context

The app tracks reading state locally (SharedPreferences, SQLite) and backs up to Google Drive, but the homelab has no visibility into reading progress. The Hermes backend at 192.168.1.252:8585 already runs on the NAS with MongoDB access. Adding a `/reading-position` endpoint is a small addition. The Android app already uses OkHttp for TTS API calls.

**Constraints:**
- Java 9 source compatibility
- Fire-and-forget — no retry, no queue, no blocking the UI thread
- Hermes backend is Python/Quart (async) — new route is trivial
- MongoDB `hermes` database already exists on NAS
- Hermes backend is Python/Quart (async), not FastAPI — route wiring uses `@app.route` with async handlers

## Goals / Non-Goals

**Goals:**
- Sync current reading position to homelab on every content load
- Monotonic timestamp guard to prevent out-of-order regression
- Future-timestamp rejection (5-min window) to prevent clock-skew lockout
- Zero user-visible impact — silent background sync

**Non-Goals:**
- Read-back from homelab
- Full library sync
- Offline queue / retry
- Settings UI

## Decisions

### D1: Single-class sync client in new `sync` package

`ReadingPositionSyncClient` is a standalone class with one public method: `syncPosition(novelUrl, novelTitle, currentChapterUrl, previousChapterUrl, nextChapterUrl)`. It constructs the JSON payload, adds `timestamp` (ISO 8601 UTC) and `device_id` (Build.MODEL + "_" + ANDROID_ID), and fires an async OkHttp POST.

**Why a new package?** Sync is not TTS — keeping it in `sync/` avoids coupling to the TTS lifecycle.

**Why not a singleton?** No shared state to protect. The client is stateless — each call is independent. ReaderFragment creates one instance in `onViewCreated()` and calls it from the content-load callback.

### D2: Async via OkHttp enqueue (not CompletableFuture)

Use `OkHttpClient.newCall(request).enqueue(callback)` for the background POST. The callback logs success/failure and discards the result. No `CompletableFuture`, no executor — OkHttp's built-in dispatcher handles threading.

**Why not CompletableFuture?** The TTS pipeline uses CompletableFuture because callers chain on the result. Here nobody consumes the result — fire-and-forget is simpler with enqueue.

**Timeouts:** Dedicated `OkHttpClient` instance with 2s connect timeout and 3s read timeout (not the shared TTS client, which has different timeout needs).

### D3: Hermes backend `/reading-position` endpoint

New Quart route on the Hermes backend:
- `POST /reading-position` — accepts JSON body:
  ```
  novel_url:            string, required (upsert key part 1)
  novel_title:          string, required
  current_chapter_url:  string, required
  previous_chapter_url: string, nullable (null at first chapter)
  next_chapter_url:     string, nullable (null at last chapter)
  timestamp:            string, required (ISO 8601 UTC, exactly "YYYY-MM-DDTHH:MM:SS.mmmZ")
  device_id:            string, required (stored for attribution, NOT part of upsert key)
  ```
  Server validates `timestamp` matches the canonical regex `^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$` before accepting. Non-matching timestamps are rejected (400).
- Upsert key: `novel_url` — one document per novel, as specified in the proposal. The most recent device's position wins (per monotonicity rule). `device_id` is stored in the document for attribution but is NOT part of the upsert key.
- Monotonicity: only writes if incoming `timestamp` is strictly greater than stored `timestamp`. Equal timestamps are skipped (200).
- Timestamps are ISO 8601 UTC with exactly 3 decimal places and trailing Z (e.g., `2026-04-08T22:00:00.000Z`). Client formats via `DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(Instant.now())` — guarantees exactly 3 decimal places regardless of trailing zeros. Server stores as-is and compares as strings (lexicographic comparison is correct for this fixed-width canonical format).
- Future guard: rejects if incoming `timestamp` > server time + 5 minutes (returns 400)
- Response codes and bodies:
  - 201: `{"status": "written"}` — position applied
  - 200: `{"status": "skipped", "reason": "stale"}` — incoming timestamp <= stored, not applied
  - 400: `{"status": "rejected", "reason": "future_timestamp"}` — timestamp > server time + 5min
  - 400: `{"status": "rejected", "reason": "invalid_timestamp"}` — timestamp doesn't match canonical regex
  - 400: `{"status": "rejected", "reason": "missing_field", "field": "<name>"}` — required field missing or null
- Request Content-Type: `application/json`.
- Invalid JSON (malformed body, wrong Content-Type): return 400 with `{"status": "rejected", "reason": "invalid_json"}`.
- Type validation: required fields must be JSON strings (not numbers, booleans, objects, or null). Nullable fields (`previous_chapter_url`, `next_chapter_url`) accept either a JSON string or JSON `null`. Any other type for any field: return 400 with `{"status": "rejected", "reason": "invalid_type", "field": "<name>"}`.
- Validation is explicit in the route handler (not framework defaults): parse JSON body, check each required field for presence and non-null, validate timestamp regex, check future guard. Return the specific 400 response body above. Do NOT rely on Quart/Pydantic auto-validation — the response format must match the contract exactly.

This is a cross-repo change to the `hermes` repository. The endpoint must be deployed before the Android client update.

### D4: Integration point in ReaderFragment

One line in the content-load success callback (after `tempText` is set and `currentLink` is updated):

```java
// novelUrl is the base URL (derived from currentLink by stripping the chapter path segment)
// e.g., "https://lightnovelreader.me/chrysalis" from "https://lightnovelreader.me/chrysalis/chapter-42"
String novelUrl = extractNovelBaseUrl(currentLink);
syncClient.syncPosition(novelUrl, titleAndHost, currentLink, previousLink, nextLink);
```

`extractNovelBaseUrl()` strips the last path segment (chapter identifier) from the chapter URL using `URI` parsing: take scheme + host + all path segments except the last. Trailing slashes are removed. Query parameters and fragments are dropped. Examples:
- `https://lightnovelreader.me/chrysalis/chapter-42` → `https://lightnovelreader.me/chrysalis`
- `https://example.com/novel/my-story/ch-1` → `https://example.com/novel/my-story`
- `https://example.com/novel` (single path segment, no chapter) → `https://example.com/novel` (unchanged — cannot strip further without losing the novel identifier)

If URL parsing fails, use the full chapter URL as-is (degraded but functional — one doc per chapter instead of per novel).

Called after prefetch trigger, before notes restoration. Non-blocking — enqueue returns immediately.

### D5: Device ID derivation

`Build.MODEL + "_" + Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID)`

Computed once in the `ReadingPositionSyncClient` constructor and reused for all calls. ANDROID_ID is stable per app installation (reset on factory reset). No permissions required.

## Risks / Trade-offs

**[Risk] Hermes backend availability** → If the Hermes backend is down, syncs silently fail. Mitigated by fire-and-forget design — no user impact, next navigation retries.

**[Risk] MongoDB collection grows unbounded** → One document per novel (keyed on novel_url), upserted. Growth is proportional to distinct novels read, not chapters navigated or devices used. Acceptable scale for a personal homelab.

**[Trade-off] No offline queue** → Accepted. Position data is ephemeral — the latest value is always correct. Queuing stale positions wastes resources and adds complexity.

**[Trade-off] Cross-repo dependency** → The Hermes backend endpoint must be deployed first. Android client gracefully handles 404 (treated as any other failure — silently dropped).

## Open Questions

None — all decisions are resolved. Implementation can proceed after the Hermes backend endpoint is deployed.
