## Why

The app currently syncs novel data only to Google Drive for cloud backup. The homelab infrastructure has no visibility into Jean's reading position — it can't know which chapter is current, which novels are being actively read, or when the last reading session occurred. Adding a reading position sync to the homelab enables dashboards showing what Jean is currently reading, and smarter TTS prefetching decisions based on actual reading progress. The position reflects the latest read across any device (global latest, not per-device).

## What Changes

- **Add a reading position sync client** that sends the current novel/chapter state to the TTS API server via HTTP POST whenever a chapter content load completes successfully (the existing `loadNovelContent()` success callback). This covers both initial novel opens and chapter navigation — any time new content is displayed.
- **Sync payload** — JSON POST body:
  ```json
  {
    "novel_url": "https://example.com/novel-name",
    "novel_title": "Novel Title",
    "current_chapter_url": "https://example.com/novel-name/chapter-42",
    "previous_chapter_url": "https://example.com/novel-name/chapter-41",
    "next_chapter_url": "https://example.com/novel-name/chapter-43",
    "timestamp": "2026-04-08T21:00:00.000Z",
    "device_id": "Pixel 10_a1b2c3d4"
  }
  ```
  The `novel_url` is the upsert key (one document per novel, required, never null). `device_id` is derived from `android.os.Build.MODEL + "_" + android.provider.Settings.Secure.ANDROID_ID` — model for human readability, ANDROID_ID for uniqueness per device. No user configuration. `previous_chapter_url` and `next_chapter_url` are nullable (null when at first/last chapter respectively). All other fields are required and non-null.
- **Fire-and-forget sync** — on each successful content load, attempt a single HTTP POST on a background thread. Connect timeout: 2 seconds. Read timeout: 3 seconds. The client treats any 2xx response as success and drops the result — it does not distinguish "applied" from "accepted-but-stale." Server response codes: 201 = position written, 200 = accepted but skipped (stale timestamp), 400 = rejected (future timestamp or invalid payload). The client ignores the distinction; any non-2xx or failure is silently dropped — no queue, no retry. The next successful content load will send the latest position, so failures are self-healing.
- **Monotonicity rule** — the server SHALL only apply the upsert if the incoming `timestamp` is strictly newer than the stored document's `timestamp`. Equal or older timestamps are skipped (200). Additionally, the server SHALL reject timestamps more than 5 minutes ahead of server time (returns 400) to prevent a bad client clock from pinning a novel to an unreachable future timestamp.
- **Observability** — the sync client logs each attempt at DEBUG level (URL, status code or exception class). Failed syncs are logged at WARN level with the failure reason. No user-visible errors. On the server side, the TTS API logs upserts and skipped-stale writes, enabling detection of persistent sync failures via log monitoring.
- **Does NOT replace Google Drive backup** — this is an additive sync path. Google Drive remains the canonical backup for full novel library data. This sync is a lightweight position-only write for homelab consumption.
- **Minimal UI footprint** — no new user-facing settings or screens. Sync happens silently in the background on a worker thread. Errors are logged, not surfaced to the user.

## Capabilities

### New Capabilities
- `reading-position-sync`: HTTP sync client, sync payload schema, fire-and-forget POST on content load, and device identification.

### Modified Capabilities
- `reader-ux`: ReaderFragment triggers a position sync on content load success — a new side effect in the existing content-load flow.

## Out of Scope

- **Full library sync** — only the current reading position is synced, not the entire novel database.
- **Read path** — the app does not read positions back from the homelab. This is write-only from the app's perspective.
- **Settings UI** — no toggle to enable/disable sync. Always on when the TTS API server is reachable.
- **Conflict resolution** — newest-timestamp-wins on the server side (per monotonicity rule). No merge logic — the most recent position always replaces the older one.
- **Authentication** — the TTS API server is on the private homelab network (accessible via LAN and WireGuard on cellular). No auth required, consistent with all other homelab services.

## Impact

- **Transport:** HTTP POST via OkHttp to the TTS API server's `/api/reading-position` endpoint. The TTS API already runs on the homelab and already serves the Android app for TTS job submission. However, the TTS API currently uses filesystem storage (no database). This change requires adding MongoDB access to the TTS API — a new dependency for that service (pymongo + connection to 192.168.1.252:27017). This is a non-trivial server-side scope addition, not just a route.
- **New dependency:** None on the Android side — reuses existing OkHttp and the TTS API server URL already configured in `TtsServerConfig`.
- **Server-side prerequisite (rollout gate):** The `/api/reading-position` endpoint must be added to the TTS API and deployed before the Android client update ships. This is a cross-repo change to the `tts-api` repo. The Android sync client SHALL gracefully handle the endpoint not existing (404 → silently drop, same as any other failure).
- **New file:** `sync/ReadingPositionSyncClient.java` — new `sync` package to maintain separation of concerns from the `tts` package.
- **ReaderFragment:** Gains a sync call in the content-load success callback — one additional line.
- **Network:** Reuses the existing TTS API connection (same host, same WireGuard tunnel). No new ports or firewall rules.
