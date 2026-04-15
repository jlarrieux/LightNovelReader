## Context

`TtsJobClient.submitAndPoll(String text, String chapterUrl)` is the single entry point for all synthesis requests in the Android app. Today it always POSTs to `/api/tts/jobs`, polls `/status`, and downloads from `/jobs/{id}/audio`. The backend's `rendered_audio` collection and its lookup endpoint (`GET /api/tts/prerendered-audio?chapter_url=<url>`) have been live since 2026-04-11 but are unused. On the backend, the `render-daemon` shares the s1-mini GPU queue with on-demand jobs, so in practice every on-demand tap now sits behind a multi-hour pre-render backlog — the proposal documents the concrete incident.

Both legs (pre-rendered path and on-demand path) must end at the same place: a file inside `AudioCacheManager` keyed by `idempotencyKey`. `downloadAudio(jobId, idempotencyKey)` already provides the template — `tmp file → audioCacheManager.storeAudio(idempotencyKey, outFile)` — and the tmp-file naming (`idempotencyKey + ".opus.tmp"`) is shared cache-slot state that both legs must respect without colliding.

## Goals / Non-Goals

**Goals:**
- A single new private helper `lookupPrerendered(String chapterUrl, String idempotencyKey) → CompletableFuture<File>` that either (a) completes with a cached `File` via `audioCacheManager.storeAudio(...)` on `HIT`, (b) completes exceptionally with a sentinel `PrerenderMissException` on any of the three `MISS_*` outcomes (`MISS_NO_DOCUMENT`, `MISS_FILE_MISSING`, `MISS_MALFORMED`), or (c) completes exceptionally with the raw IO exception on `OFFLINE`.
- `submitAndPoll` gains exactly one new branch, placed AFTER the connectivity check and BEFORE `submitJob(text, chapterUrl)`. On `PrerenderMissException` it falls through to the unchanged on-demand code. On IO exception it re-throws so the existing `.exceptionally(...)` offline-queue handler runs.
- Byte-equivalence of `chapter_url` with the render-daemon's key — the lookup succeeds iff the exact URL the reader opened was the exact URL the daemon rendered. No normalization on either side.
- Observability: the `MISS_*` reason is logged via `JeanniusLogger` at the level specified in the proposal, so a tail of the device log answers "was this a pre-render hit, a real miss, or a malformed response?"

**Non-Goals:**
- No change to the backend API, the `rendered_audio` schema, or the render-daemon.
- No change to `ReaderFragment`, `TtsPlaybackService`, `AudioCacheManager`, or the offline queue.
- No new Prometheus counter on the device — hit/miss telemetry stays on the backend (`tts_prerendered_audio_miss_total`).
- No pre-fetching, pre-warming, or background prerender probe — the lookup only runs inside `submitAndPoll`, driven by a user tap.
- No `ETag` / `If-None-Match` / `Cache-Control` handling. The lookup is a one-shot check per submit.
- No change to `idempotencyKey` derivation (`buildIdempotencyKey(chapterUrl, text, VOICE)`). The pre-rendered file is stored under the same key as an on-demand download would have been, so a subsequent tap on the same chapter hits the local cache either way.

## Decisions

### Decision 1 — Place the lookup as a single new branch in `submitAndPoll`, not in a new public entry point

The alternative was a new `fetchAudio(chapterUrl)` method that tries prerender first and delegates to `submitAndPoll` on miss. Rejected: every caller today goes through `submitAndPoll` and the offline-queue short-circuit at its top is a load-bearing invariant; forking callers would risk someone calling `fetchAudio` directly and skipping the offline check. One method, one new branch, invariant preserved.

### Decision 2 — Signal miss vs. offline via a sentinel exception, not a tagged result object

`lookupPrerendered` returns `CompletableFuture<File>`. On any `MISS_*`, it completes exceptionally with `PrerenderMissException extends Exception` (package-private, no public surface). `submitAndPoll`'s `.exceptionally(ex -> ...)` already inspects exception types; adding one more `instanceof PrerenderMissException` branch that falls through to the on-demand chain is symmetric with the existing SocketException/UnknownHostException handling. A tagged result enum (`HIT | MISS | OFFLINE`) would have required rewriting the existing `.thenCompose` chain; exception-based signalling fits the current code shape.

Concretely the flow becomes:

```
submitAndPoll(text, chapterUrl):
    if connState != CONNECTED → enqueueOffline(...)        // unchanged
    return lookupPrerendered(chapterUrl, idempotencyKey)
        .exceptionally(ex → {
            if (cause instanceof PrerenderMissException) → fallThrough
            throw ex                                        // IO exceptions re-thrown
        })
        .thenCompose(file → {
            if (file != fallThrough) → completedFuture(file)
            return existingSubmitJobChain(text, chapterUrl, idempotencyKey)
        })
        .exceptionally(existingOfflineQueueHandler)          // unchanged
```

The `fallThrough` sentinel is a `static final File FALL_THROUGH = new File("")` — not nullable, distinct object identity. Nulls in `CompletableFuture<File>` are ambiguous; a sentinel is unambiguous and avoids `@Nullable` propagation into the existing chain.

**OFFLINE exception propagation contract.** When the OkHttp call throws `IOException`, `SocketException`, `UnknownHostException`, or `SocketTimeoutException`, `lookupPrerendered` SHALL call `future.completeExceptionally(rawThrowable)` with the raw exception as-thrown — never wrapped in a `CompletionException`, `TtsJobException`, `RuntimeException`, or any other adapter type. The existing `.exceptionally(ex -> ...)` handler in `submitAndPoll` already peels one level via `ex.getCause()` (from `CompletableFuture`'s own auto-wrapping) and one more via `cause.getCause()`; it recognizes these three concrete types. Any additional wrapping inside `lookupPrerendered` would push the raw type beyond the two-level peel, silently breaking the `isConnectivityError` check and routing what should be an offline-queue enqueue into a generic exception surface instead. Concretely: catch `IOException ioe` in the lookup's OkHttp `execute()` try-block and immediately `future.completeExceptionally(ioe);` — no logging adapter, no translation, no `new TtsJobException(ioe)`. The `instanceof SocketException|UnknownHostException|SocketTimeoutException` checks downstream then work unchanged with exactly zero behavior change to the offline-queue path.

### Decision 3 — Stream the 200 body straight to the cache tmp file, using the existing `storeAudio` path

The lookup's happy path mirrors `downloadAudio` line-for-line:

```
outFile = new File(cacheDir, idempotencyKey + ".opus.tmp")
stream response.body().byteStream() → FileOutputStream(outFile) in 8192-byte chunks
audioCacheManager.storeAudio(idempotencyKey, outFile)
```

This shares the same tmp-file slot that `downloadAudio` uses. Because `submitAndPoll` is serialized per `idempotencyKey` by the existing caller contract (reader flow never requests the same key twice concurrently), there is no tmp-file race between the two legs in practice. If a collision does occur, `storeAudio` handles atomic rename — the loser's stream-then-store fails on rename and propagates as a normal IO error.

Body is streamed, not buffered — a pre-rendered chapter is ~5–20 MB and must not land in RAM.

### Decision 4 — Content-Type AND non-empty-body gate on 200 responses

The proposal's `MISS_MALFORMED` outcome requires TWO conditions on a 200 before a HIT commits:

1. **Content-Type gate (pre-stream):** `response.header("Content-Type")` matches `audio/ogg` (case-insensitive, `;`-suffix tolerated via `startsWith`). A missing or mismatched header is `MISS_MALFORMED` immediately — no streaming, no tmp-file written. Also: if `response.body() == null` (OkHttp can return this for a response without a body entity even on 200), it is `MISS_MALFORMED` at this gate — do NOT dereference. And any non-IO exception thrown while reading headers or opening the body stream (e.g. `IllegalStateException` from reading the body twice, `NullPointerException` from an adapter bug) is caught at the call-site and mapped to `MISS_MALFORMED` (WARN with exception class name + message). Only raw `IOException` / `SocketException` / `UnknownHostException` / `SocketTimeoutException` escape to the `OFFLINE` path per Decision 2 — every other throwable from the 200-handling code is `MISS_MALFORMED`.
   ```
   String ct = response.header("Content-Type");
   if (ct == null || !ct.toLowerCase(Locale.ROOT).startsWith("audio/ogg")) {
       → MISS_MALFORMED
   }
   if (response.body() == null) {
       → MISS_MALFORMED
   }
   ```
2. **Zero-byte guard (post-stream):** after the copy loop, if `outFile.length() == 0`, the HIT is rejected as `MISS_MALFORMED`. Delete the tmp file and fall through. A zero-byte body would otherwise land in `audioCacheManager.storeAudio` and later fail inside ExoPlayer with a cryptic error; catching it here keeps the failure mode at the lookup boundary.
   ```
   streamResponseBodyToOutFile();
   if (outFile.length() == 0) {
       outFile.delete();
       → MISS_MALFORMED
   }
   audioCacheManager.storeAudio(idempotencyKey, outFile);
   ```

Both gates must pass for a `HIT`. Either gate failing is indistinguishable from a 404 to upstream — the on-demand fallback runs normally.

### Decision 5 — `chapter_url` encoding is the proposal's contract, applied at call-site

The proposal fixes the encoding as `URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8)` appended to `serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url="`. The design adds no parsing, normalization, or pre-stripping on either side of `URLEncoder.encode` — the raw `chapterUrl` field from the caller is the exact value the render-daemon stored in `rendered_audio.chapter_url`. `URLEncoder` produces a `+` for space per the `application/x-www-form-urlencoded` spec; the backend's FastAPI layer decodes either `%20` or `+` to a single space, so both are correct on the wire. The Java `URLEncoder` is the only correct encoder for this query parameter — do NOT use `Uri.encode` (Android-layer, percent-encodes `+` literally).

### Decision 6 — Body parsing on 404 is explicit tri-state, no silent fallback

The backend documents two 404 shapes with disjoint `error` fields (`chapter_not_found` vs `audio_file_missing`). Anything else on a 404 is malformed — we do NOT silently default to `MISS_NO_DOCUMENT`:

```
String body = response.body() != null ? response.body().string() : "";
if (body.contains("\"audio_file_missing\"")) → MISS_FILE_MISSING (WARN)
else if (body.contains("\"chapter_not_found\"")) → MISS_NO_DOCUMENT (INFO)
else → MISS_MALFORMED (WARN with response code + first 256 body chars)
```

An empty body, HTML error page, an unfamiliar JSON key, or a JSON shape with a different `error` value all land as `MISS_MALFORMED`. This makes broken-backend states visible at WARN instead of being silently bucketed as "real miss" — matching the proposal's contract that any non-taxonomy response is `MISS_MALFORMED`.

**All other HTTP status codes route to `MISS_MALFORMED`.** The complete status-code switch is:

| Status | Outcome |
|---|---|
| 200 | `HIT` (subject to Decision 4 gates) or `MISS_MALFORMED` if a gate fails |
| 400 | `MISS_MALFORMED` (WARN with response code + first 256 body chars) — backend received a `chapter_url` it could not process; treat as a malformed request/response pair, not a cache miss |
| 404 with body `"audio_file_missing"` | `MISS_FILE_MISSING` (WARN) |
| 404 with body `"chapter_not_found"` | `MISS_NO_DOCUMENT` (INFO) |
| 404 with any other body | `MISS_MALFORMED` (WARN) |
| 401 / 403 | `MISS_MALFORMED` (WARN) — the endpoint has no auth today, so these indicate a broken middleware path, not a real miss |
| 429 | `MISS_MALFORMED` (WARN) — the pre-render lookup is best-effort and MUST NOT participate in `Retry-After` loops; fall through to on-demand and let that path handle its own backpressure |
| 500–599 | `MISS_MALFORMED` (WARN with response code + first 256 body chars) |
| Any other code (e.g. 3xx, 418) | `MISS_MALFORMED` (WARN with response code + first 256 body chars) |

This enumerates the full HTTP surface — there is no residual "else" bucket with unspecified behavior. Every non-`HIT`, non-`OFFLINE` outcome is one of the three `MISS_*` reasons from the proposal taxonomy. `OFFLINE` (Decision 2 propagation contract) is strictly reserved for the four IO-exception subtypes — it never fires for HTTP-level failures, no matter how malformed.

### Decision 7 — OkHttp timeout budget is the client's default

`URLHandler.getClient()` already provides the shared `OkHttpClient` with the app's tuned timeouts (connect/read/write). The pre-rendered lookup uses the same client unchanged. No custom `.newBuilder()` — one network contract, not two.

## Risks / Trade-offs

- **[Risk]** Backend divergence: a chapter could be in the `rendered_audio` Mongo collection but the `.opus` file could be missing on the NFS share (the `audio_file_missing` 404 shape exists precisely because of this). → Mitigation: WARN-level log + fall through to on-demand. The user sees a normal synthesis delay; operator sees WARNs in device log and the matching `reason="file_missing"` counter increment on the backend.
- **[Risk]** Silent URL drift between reader and daemon: the render-daemon crawls one URL format, the reader displays another, hits always miss. → Mitigation: byte-equivalence is the contract; any drift is visible as a log stream dominated by `MISS_NO_DOCUMENT` even when the chapter is visibly rendered on disk. This is diagnosable post-hoc from the backend `no_document` counter. Out of scope to fix here — would need a separate URL-canonicalization change spanning both sides.
- **[Risk]** Extra round-trip on every miss: adds one HTTP request latency before the real on-demand submission. → Mitigation: the lookup shares the connection pool with the upcoming `/api/tts/jobs` POST, so the second request reuses the open connection. Added latency on miss is a single request-response on a warm TCP/TLS session, dominated by the on-demand synthesis time downstream.
- **[Risk]** Local cache already has the file; pre-render lookup runs anyway and wastes a request. → Mitigation: `submitAndPoll` is called by upstream code (`ReaderFragment`) that already consults `AudioCacheManager.has(idempotencyKey)` before invoking the client. The lookup only runs on a true cache miss.
- **[Trade-off]** Sentinel `File("")` for fall-through is mildly ugly vs. an enum result type. Accepted for minimal diff to the existing chain.

## Migration Plan

- **Rollout:** Android APK-only. Jean installs the new debug build on the Pixel; no staged rollout, no feature flag.
- **Rollback:** Revert the `TtsJobClient.java` change and reinstall the prior APK. No backend state to undo. The `rendered_audio` collection is read-only from the client's perspective.
- **Verification:** Two device-side checks:
  1. Tap a chapter that the render-daemon has already finished (Chrysalis 1709/1710 per 2026-04-15 MongoDB check). Expect: the logcat shows `HIT`, no `Jeannius-TtsJobClient: submitJob` line, playback bar appears within ~1s.
  2. Tap a chapter the daemon has not rendered. Expect: logcat shows `MISS_NO_DOCUMENT`, the existing `submitJob: response code=201` path runs, behavior is identical to today.

## Open Questions

- None. The endpoint contract is stable (documented in `infra-services`), the `AudioCacheManager` shape is stable, and the on-demand chain is unchanged. Proceeding to specs + tasks.
