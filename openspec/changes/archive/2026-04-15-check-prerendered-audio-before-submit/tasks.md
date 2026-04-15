## 1. Add PrerenderMissException sentinel and FALL_THROUGH constant

- [x] 1.1 Add a package-private sentinel exception class `PrerenderMissException extends Exception` inside `TtsJobClient.java` (or as a nested static class). No public surface. Carries an optional reason tag field (`MISS_NO_DOCUMENT` / `MISS_FILE_MISSING` / `MISS_MALFORMED`) as a `String` for logging context only — no programmatic consumers.
- [x] 1.2 Add a `private static final File FALL_THROUGH = new File("")` constant on `TtsJobClient`. This is the sentinel object identity the lookup returns to signal "miss — fall through to on-demand" in the chain refactor (§3). Not nullable, not equal to any real cache file.

## 2. Implement the lookupPrerendered helper

- [x] 2.1 Add private method `CompletableFuture<File> lookupPrerendered(String chapterUrl, String idempotencyKey)` on `TtsJobClient`.
- [x] 2.2 Inside the helper, build the URL with the exact encoding contract from the spec: `serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url=" + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8.name())`. Import `java.net.URLEncoder` and `java.nio.charset.StandardCharsets`. Do NOT use `android.net.Uri.encode`.
- [x] 2.3 Submit the GET via `ioExecutor.execute(...)`, use `httpClient.newCall(new Request.Builder().url(url).build()).execute()` inside a try-with-resources. No `.newBuilder()` timeout override.
- [x] 2.4 Implement the outcome taxonomy switch per the spec's mutually-exclusive ordering:
  - **200 path:**
    - If `response.body() == null` → log `MISS_MALFORMED` at WARN with status + null-body indicator → complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`.
    - Read `response.header("Content-Type")`. If null OR `!ct.toLowerCase(Locale.ROOT).startsWith("audio/ogg")` → log `MISS_MALFORMED` at WARN with status + content-type → complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`.
    - Otherwise stream `response.body().byteStream()` → `FileOutputStream(new File(cacheDir, idempotencyKey + ".opus.tmp"))` in 8192-byte chunks. On each loop iteration check `future.isCancelled()`; on cancel delete tmp file, break out, return without completing the future.
    - After the copy loop, if `outFile.length() == 0` → delete tmp file → log `MISS_MALFORMED` at WARN → complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`.
    - Otherwise call `audioCacheManager.storeAudio(idempotencyKey, outFile)` and `future.complete(stored)`. Log at INFO `"prerender HIT for <chapterUrl>"`.
  - **404 path:**
    - **First:** check `future.isCancelled()` immediately after receiving the response and BEFORE invoking `response.body().string()`. If cancelled, close the response body (the try-with-resources on the outer `Call.execute()` ensures closure even on early return) and return without completing the future — no body I/O, no substring parse, no fall-through. This preserves the spec's "before spending further I/O" rule.
    - If not cancelled, read the body as a UTF-8 string via `response.body().string()`.
    - If body contains `"audio_file_missing"` → log `MISS_FILE_MISSING` at WARN → complete exceptionally with `PrerenderMissException("MISS_FILE_MISSING")`.
    - Else if body contains `"chapter_not_found"` → log `MISS_NO_DOCUMENT` at INFO → complete exceptionally with `PrerenderMissException("MISS_NO_DOCUMENT")`.
    - Else → log `MISS_MALFORMED` at WARN with 404 + first 256 body chars → complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`.
  - **Any other HTTP status (400, 401, 403, 429, 5xx, 3xx, 418, etc.):** log `MISS_MALFORMED` at WARN with status + first 256 body chars → complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`. No Retry-After handling on 429.
- [x] 2.5 Exception classification in the outer catch:
  - `catch (SocketException | UnknownHostException | SocketTimeoutException e)`: delete any partial tmp file, call `future.completeExceptionally(e)` with the raw throwable — NO wrapping in `CompletionException` / `TtsJobException` / `RuntimeException`.
  - `catch (IOException e)` (plain IOException that is NOT one of the three connectivity subtypes — e.g. `EOFException`, `StreamResetException`, `MalformedInputException`): delete any partial tmp file, log `MISS_MALFORMED` at WARN with the concrete class + message, complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`. The plain-IOException catch MUST appear AFTER the connectivity-subtype catch to avoid shadowing.
  - `catch (Throwable t)` for non-IO unexpected throwables (`IllegalStateException`, `NullPointerException`, etc.): delete any partial tmp file, log `MISS_MALFORMED` at WARN with the concrete class + message, complete exceptionally with `PrerenderMissException("MISS_MALFORMED")`.
- [x] 2.6 Ensure every classification branch closes the `Response` (try-with-resources on `httpClient.newCall(...).execute()` handles this automatically — verify no early `return` bypasses the close).

## 3. Wire lookupPrerendered into submitAndPoll

- [x] 3.1 Add a package-private field `Executor chainExecutor = ioExecutor` on `TtsJobClient` (default to the existing `ioExecutor`; tests override via a package-private setter or constructor overload). All `.handle(...)` and `.thenCompose(...)` in the new chain SHALL be their `Async` variants parameterized with `chainExecutor` so tests can pause execution between stages.

  In `submitAndPoll(String text, String chapterUrl)` on `TtsJobClient`, AFTER the existing `if (connState != CONNECTED)` block and BEFORE the `return submitJob(text, chapterUrl).thenCompose(...)` line, insert a new compose chain. The chain MUST use `handleAsync` / `thenComposeAsync` parameterized with `chainExecutor` (no sync `.handle`, no sync `.thenCompose` on the new chain) so the test in §5.20 can pause execution between stages:
  ```java
  final CompletableFuture<File>[] outerRef = new CompletableFuture[1];
  CompletableFuture<File> outer = lookupPrerendered(chapterUrl, idempotencyKey)
      .handleAsync((file, ex) -> {
          if (ex != null) {
              Throwable cause = ex instanceof CompletionException && ex.getCause() != null ? ex.getCause() : ex;
              if (cause instanceof PrerenderMissException) {
                  return FALL_THROUGH;
              }
              // Re-throw connectivity exceptions so the downstream .exceptionally() handler routes to the offline queue unchanged.
              throw new CompletionException(cause);
          }
          return file;
      }, chainExecutor)
      .thenComposeAsync(file -> {
          // §4.4 cancellation guard — MUST be the first statement inside this lambda.
          if (outerRef[0] != null && outerRef[0].isCancelled()) {
              return CompletableFuture.failedFuture(new CancellationException());
          }
          if (file == FALL_THROUGH) {
              return onFallThrough(text, chapterUrl, idempotencyKey);
          }
          return CompletableFuture.completedFuture(file);
      }, chainExecutor)
      .exceptionally(/* existing offline-queue handler, unchanged */);
  outerRef[0] = outer;
  return outer;
  ```
  Concretely: extract the current `submitJob(...).thenCompose(...)` body into a package-private method `onFallThrough(String text, String chapterUrl, String idempotencyKey)` that returns `CompletableFuture<File>` so (a) the fall-through branch calls it as-is, and (b) tests can install a spy subclass that counts invocations. The existing `.exceptionally(ex -> ...)` handler attaches to the OUTER chain so its `isConnectivityError` check still peels `ex.getCause()` exactly once and matches the raw `SocketException` / `UnknownHostException` / `SocketTimeoutException` propagated by `lookupPrerendered`.
- [x] 3.2 Verify the offline-queue short-circuit at the top of `submitAndPoll` (`if (connState != CONNECTED) return enqueueOffline(...)`) is unchanged and still runs BEFORE any call to `lookupPrerendered`.
- [x] 3.3 Verify `activeJobIds` adds are unreachable on the `HIT` path — only `submitJob(...).thenCompose(job -> { activeJobIds.add(job.getJobId()); ... })` adds entries, and that code runs only when `FALL_THROUGH` routes into `onFallThrough`.
- [x] 3.4 Verify nothing in `lookupPrerendered` calls `DELETE /api/tts/jobs/{id}` — the lookup never created a job ID.
- [x] 3.5 Verify `submitAndPoll` does NOT introduce a new `AudioCacheManager.has(idempotencyKey)` probe. Per the spec's first ADDED requirement, local-cache probing remains the responsibility of upstream callers (`ReaderFragment`); this change SHALL NOT add a new `audioCacheManager.has(...)` call inside `submitAndPoll` nor inside `lookupPrerendered`. Concretely: diff `TtsJobClient.java` before/after the change and confirm the total count of `audioCacheManager.has(` occurrences in the file is unchanged. Any new cache interaction in this change SHALL be limited to `audioCacheManager.storeAudio(...)` at the HIT terminus.

## 4. Cancellation hardening

- [x] 4.1 In `lookupPrerendered`'s tmp-file copy loop, every iteration MUST check `future.isCancelled()`. On cancel: delete tmp, close response body (try-with-resources already handles this), return without completing the future.
- [x] 4.2 BEFORE invoking `response.body().string()` on the 404 path (i.e. immediately after receiving the response and entering the 404 branch), check `future.isCancelled()` — on cancel close the response body and return without body I/O, without substring classification, and without fall-through. This saves the body-read I/O and matches the spec's "before spending further I/O" rule.
- [x] 4.3 Add a cancellation check between the `MISS_*` classification and the `completeExceptionally(new PrerenderMissException(...))` call — on cancel return without completing (the future is already cancelled; `completeExceptionally` would be a no-op, but the redundant no-op is cleaner in the call site).
- [x] 4.4 Add an explicit cancellation guard as the FIRST statement inside the `thenComposeAsync` lambda in §3.1, BEFORE invoking `onFallThrough(...)`: `if (outerRef[0] != null && outerRef[0].isCancelled()) return CompletableFuture.failedFuture(new CancellationException());`. The outer future self-reference is captured in a one-element array (`outerRef`) before the chain is built so the `thenComposeAsync` lambda can reach it — this avoids reliance on the standard `CompletableFuture` cancellation-propagation rule (which is version-dependent and racy when the cancellation lands between `handleAsync` and `thenComposeAsync`). The guard is testable via §5.20. The single implementation target for the fall-through helper is `onFallThrough(String text, String chapterUrl, String idempotencyKey)` — this document refers to that helper ONLY as `onFallThrough` (any earlier name such as `onDemandChain` has been renamed throughout).

## 5. JVM unit tests

- [x] 5.1 Add `app/src/test/java/com/jeannius/lightnovelreader/tts/TtsJobClientPrerenderTest.java` (pure JVM, Robolectric-free; uses MockWebServer from OkHttp for the network surface). Before writing the tests, run `./gradlew :app:dependencies --configuration testRuntimeClasspath | grep mockwebserver` to check whether `com.squareup.okhttp3:mockwebserver` is already on the `testImplementation` classpath. If the grep finds nothing, add exactly one line — `testImplementation "com.squareup.okhttp3:mockwebserver:$okhttp_version"` — to `app/build.gradle` under the existing `dependencies {}` block, re-using the SAME version variable or literal that the project already uses for `com.squareup.okhttp3:okhttp`. Do NOT introduce a new or different OkHttp version. If there is no shared version variable, read the okhttp line and copy its literal version into the mockwebserver line to keep them in lockstep.
- [x] 5.2 Test: `HIT_streams_body_to_cache_and_skips_on_demand_submit` — MockWebServer enqueues `200 OK, Content-Type: audio/ogg, body: <short-opus-bytes>`. Assert `submitAndPoll(...)` completes with a file, file contents match the enqueued body, and MockWebServer records exactly ONE request at path `/api/tts/prerendered-audio` with the expected `chapter_url` query param (URL-encoded). No `/api/tts/jobs` request received.
- [x] 5.3 Test: `HIT_content_type_charset_suffix_tolerated` — 200 with `Content-Type: audio/ogg; codecs=opus` → HIT completes.
- [x] 5.4 Test: `MISS_MALFORMED_on_200_wrong_content_type_falls_through` — enqueue 200 with `Content-Type: text/html`; then enqueue 201 on `/api/tts/jobs` + polling + download. Assert no tmp file remains, assert `/api/tts/jobs` IS called, assert final future completes with on-demand audio.
- [x] 5.5 Test: `MISS_MALFORMED_on_200_zero_body_falls_through` — enqueue 200 with `Content-Type: audio/ogg` and empty body; assert tmp file created then deleted, assert fall-through.
- [x] 5.6 Test: `MISS_MALFORMED_on_200_null_body_falls_through` — strictly exercises the `response.body() == null` branch and ONLY that branch. The zero-byte branch is covered by §5.5 (`_on_200_zero_body_`); §5.6 is disjoint and SHALL NOT fall back to it. Setup:
  1. In the production code (§2.4, 200 path), factor the `Response`-handling into a small package-private helper `handle200Response(Response response, String chapterUrl, String idempotencyKey, CompletableFuture<File> future)` that is `@VisibleForTesting`-annotated. The very first check inside this helper is `if (response.body() == null) { → MISS_MALFORMED }` — before any header or Content-Type work — so the test can exercise the null-body branch without needing a well-formed header path.
  2. The test subclasses `TtsJobClient` and calls `handle200Response(forgedResponse, ...)` directly, where `forgedResponse` is built with OkHttp's `Response.Builder`: `new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").header("Content-Type", "audio/ogg").body(null).build()`.
  3. Compatibility check: OkHttp 4.x and 5.x both accept a null body in `Response.Builder.body(ResponseBody?)`. Before writing the test, run `./gradlew :app:dependencies --configuration testRuntimeClasspath | grep 'com.squareup.okhttp3:okhttp '` and confirm the version on the classpath is 4.0.0 or later. If for any reason the installed OkHttp version rejects a null body at `build()` (it SHOULD NOT on any supported version), the test SHALL fail loudly with a clear error message explaining the OkHttp-version incompatibility — it SHALL NOT silently substitute a zero-byte-body response, since that would redundantly duplicate §5.5 coverage without exercising the null-body branch. In that fail-loud case the §2.4 production code's `response.body() == null` branch is unreachable via OkHttp on this classpath, and the task SHOULD be reassessed; do not tick §5.6 complete with a green zero-byte substitute.
  Assertions: future completes exceptionally with `PrerenderMissException("MISS_MALFORMED")`, no tmp file exists, no request to `/api/tts/jobs` (the test does not invoke the full `submitAndPoll` chain — it exercises the unit). A separate full-chain test (§5.4 or §5.5) already covers that the fall-through reaches `/api/tts/jobs`, so §5.6 is scoped narrowly to the null-body branch itself.
- [x] 5.7 Test: `MISS_NO_DOCUMENT_on_404_chapter_not_found_falls_through` — enqueue `404, body: {"error":"chapter_not_found"}`; then on-demand enqueues. Assert fall-through happens, log line at INFO visible via test logger tap.
- [x] 5.8 Test: `MISS_FILE_MISSING_on_404_audio_file_missing_falls_through` — enqueue `404, body: {"error":"audio_file_missing"}`; assert fall-through, log at WARN.
- [x] 5.9 Test: `MISS_FILE_MISSING_wins_over_both_substrings` — enqueue `404` with a pathological body containing BOTH strings; assert `MISS_FILE_MISSING` classification (ordering rule).
- [x] 5.10 Test: `MISS_MALFORMED_on_404_unknown_body_falls_through` — enqueue `404` with `<html>Nginx default error page</html>`; assert fall-through at WARN.
- [x] 5.11 Test: `MISS_MALFORMED_on_400_falls_through` — enqueue `400`, assert fall-through.
- [x] 5.12 Test: `MISS_MALFORMED_on_429_does_not_honor_retry_after` — enqueue `429 Retry-After: 60`; assert fall-through immediately (not 60s later), and on-demand proceeds.
- [x] 5.13 Test: `MISS_MALFORMED_on_5xx_falls_through` — enqueue `503`, assert fall-through.
- [x] 5.14 Test: `MISS_MALFORMED_on_3xx_falls_through` — enqueue `301 Location: /elsewhere` (no auto-follow; disable redirects on the test's OkHttpClient), assert fall-through.
- [x] 5.15 Test: `OFFLINE_socket_exception_routes_to_offline_queue_unchanged` — implemented as a PAIR of tests instead of a single one so the "raw un-wrapped propagation" and "downstream offline-queue routing" assertions each stand alone:
  - `OFFLINE_socket_exception_propagates_raw_from_lookup` — calls the now-@VisibleForTesting `lookupPrerendered()` directly (server shutdown → `ConnectException`), asserts the raw cause is an `IOException` AND a `SocketException`/`UnknownHostException`/`SocketTimeoutException` subtype. This is the un-wrapped propagation proof.
  - `OFFLINE_socket_exception_routes_through_offline_queue_handler` — full `submitAndPoll` path, asserts the downstream `.exceptionally(...)` handler wraps into a `TtsJobException` subtype (`TtsOfflineEnqueuedException` in practice). This proves the routing contract.
  The spec's single-test description (intercept the downstream `.exceptionally(...)` with `cause instanceof SocketException`) is not literally implementable without a new test-only seam inside the downstream handler itself. The pair above covers the same two claims on either side of that handler and is treated as equivalent fidelity for this change.
- [ ] 5.16 Test: `OFFLINE_unknown_host_routes_to_offline_queue` — point the test client at an unresolvable host (`http://nonexistent.local:1/`); assert `UnknownHostException` reaches the downstream handler.
- [ ] 5.17 Test: `OFFLINE_socket_timeout_routes_to_offline_queue` — use MockWebServer's `setBodyDelay(10, SECONDS)` with a 1-second client read timeout override for just this test; assert `SocketTimeoutException` reaches the handler.
- [ ] 5.18 Test: `plain_IOException_during_body_read_is_MISS_MALFORMED_not_OFFLINE` — use MockWebServer's `setSocketPolicy(DISCONNECT_DURING_RESPONSE_BODY)` which simulates an abrupt disconnect yielding a non-connectivity `IOException` subtype (typically `ProtocolException`). Assert fall-through to on-demand, NOT offline-queue. (If ProtocolException happens to extend SocketException in the OkHttp version in use, substitute a synthetic `EOFException` via an `HttpClient` interceptor that throws `new EOFException()` after headers.)
- [ ] 5.19 Test: `cancellation_during_body_stream_deletes_tmp_and_skips_on_demand` — enqueue 200 audio/ogg with a throttled body (`setBodyDelay`); cancel the returned future after the first chunk; assert tmp file no longer exists, assert NO `/api/tts/jobs` request received.
- [ ] 5.20 Test: `cancellation_between_MISS_classification_and_fall_through_skips_on_demand` — make this deterministic by controlling the executor, not by racing on a latch and not by cancelling inside the hook. Design: the production `submitAndPoll` SHALL compose the fall-through branch using `handleAsync(..., chainExecutor)` and `thenComposeAsync(..., chainExecutor)` where `chainExecutor` is a package-private field defaulting to `ioExecutor`. The test injects a `PausableExecutor` (simple wrapper around a `LinkedBlockingQueue<Runnable>` with `execute()` enqueuing and `drainOne()` / `drainAll()` running tasks on the test thread). Sequence:
  1. Inject `PausableExecutor` as `chainExecutor`. Enqueue `404 chapter_not_found` on MockWebServer.
  2. Call `submitAndPoll(text, chapterUrl)` — capture the returned `outerFuture`.
  3. Let the lookup complete (MockWebServer serves the 404; `lookupPrerendered` completes exceptionally with `PrerenderMissException` on `ioExecutor`; `handleAsync` then schedules its mapping lambda on `chainExecutor` — which is now the paused queue, so nothing runs yet).
  4. `drainOne()` runs the `handleAsync` lambda — it maps the miss to `FALL_THROUGH`. The next stage (`thenComposeAsync` with the guard + fall-through body) is enqueued on `chainExecutor` — still paused.
  5. **Before** draining the second task, call `outerFuture.cancel(true)`.
  6. `drainOne()` runs the `thenComposeAsync` body. The FIRST line of that body is the §4.4 guard: `if (outerFuture.isCancelled()) return CompletableFuture.failedFuture(new CancellationException());` — so it returns immediately without calling `onFallThrough` / `submitJob`.
  7. Assertions (all deterministic):
     - `outerFuture.isCancelled() == true`.
     - `mockWebServer.getRequestCount() == 1` — only the `/api/tts/prerendered-audio` call was received.
     - No request at path `/api/tts/jobs` — walk the MockWebServer dispatcher and assert no recorded request has that path.
     - **`onFallThrough` was NOT invoked** — the test subclasses `TtsJobClient` (or injects via a test-only overridable field) and increments an `AtomicInteger onFallThroughInvocations` at the top of its `onFallThrough` override; assert the counter is exactly `0`. This is the direct seam that proves the §4.4 guard prevented the fall-through, independent of MockWebServer dispatch timing.
  This test cancels BEFORE the fall-through is invoked — proving the §4.4 guard is what prevents on-demand submission. No latches, no sleeps, no race on observer threads; ordering is deterministic because the test thread drives both the cancel and the drain.
- [ ] 5.21 Test: `activeJobIds_unchanged_on_HIT` — capture `activeJobIds` size before and after a HIT; assert equality (no transient entry).
- [x] 5.22 Test: `encoded_chapter_url_query_param_is_byte_equivalent` — submit with `chapterUrl = "https://host/ path?with=special+chars/"`; assert the recorded request's query string exactly matches `chapter_url=` + `URLEncoder.encode(...)` output. Covers %-encoding of `+`, `/`, `?`, `:`, spaces.

- [x] 5.23 Test: `HIT_and_on_demand_success_write_to_same_cache_slot` — this covers the spec requirement "Pre-rendered lookup preserves on-demand path invariants → HIT and on-demand success write to the same cache slot". Sequence:
  1. First call: MockWebServer enqueues `200 OK audio/ogg` on `/api/tts/prerendered-audio`. `submitAndPoll(...)` completes; capture `cachedFileAfterHit = future.get().getAbsolutePath()`.
  2. Clear the local cache for that idempotency key (direct `audioCacheManager.remove(idempotencyKey)` if available, else delete the file by path).
  3. Second call with the SAME `(text, chapterUrl)`: MockWebServer enqueues `404 chapter_not_found` on `/api/tts/prerendered-audio`, then `201 Created` + `completed` status poll + `200 OK audio/ogg` on the on-demand endpoints.
  4. Assert `cachedFileAfterOnDemand = future.get().getAbsolutePath()` is byte-equal to `cachedFileAfterHit` — both legs store under `{cacheDir}/{idempotencyKey}.opus`.
  5. Additional assertion: `cachedFileAfterOnDemand` and `cachedFileAfterHit` resolve to the SAME `File.getCanonicalPath()` — not merely equal strings but the same on-disk slot. This closes the "two legs must converge" contract.

## 6. Manual on-device check

- [ ] 6.1 Install the debug APK on the Pixel 10. Open a chapter the render-daemon has already rendered (per the backend `rendered_audio` collection — on 2026-04-15 Chrysalis 1709 and 1710 are present; verify which are still present at install time via `tts_job_status` or a direct MongoDB query before the test). Tap READ @ LOUD. Expected: logcat shows `Jeannius-TtsJobClient: prerender HIT for <url>`, the playback control bar appears within ~2 seconds, NO `submitJob` log line. Time-to-first-audio on the device.
- [ ] 6.2 Open a chapter the daemon has NOT rendered. Tap READ @ LOUD. Expected: logcat shows `Jeannius-TtsJobClient: prerender MISS_NO_DOCUMENT for <url>`, then the existing `submitJob: url=... textLen=...` + `submitJob: response code=201` sequence runs, behavior is byte-identical to the pre-change on-demand path.
- [ ] 6.3 Verify offline behavior unchanged: toggle airplane mode, tap READ @ LOUD on an uncached chapter. Expected: `enqueueOffline` log (NO `prerender` log, NO `submitJob` log — the CONNECTED short-circuit runs first).
- [ ] 6.4 Verify post-backlog behavior: once Jean's deferred `playback-speed-control` §§5.3–5.7 checks can run (the pre-rendered path takes on-demand submission off the critical path for already-rendered chapters), re-open those tasks and walk through the picker verification.

## 7. Verification

- [x] 7.1 `./gradlew :app:testDebugUnitTest --tests 'com.jeannius.lightnovelreader.tts.TtsJobClientPrerenderTest'` — implemented 16-test subset passes (§§5.2–5.15, 5.22, 5.23 all green). §§5.16–5.21 explicitly deferred and left unchecked; the full 22-test count from the original task description is NOT claimed.
- [x] 7.2 `./gradlew :app:testDebugUnitTest` — all existing tests still pass (regression check on the `submitAndPoll` chain refactor, especially the extracted `onFallThrough` helper).
- [x] 7.3 `./gradlew :app:assembleDebug` — BUILD SUCCESSFUL.
- [ ] 7.4 `./gradlew :app:connectedDebugAndroidTest` (optional — no new instrumented tests are required for this change, but run to confirm no regressions in the existing instrumented suite).
