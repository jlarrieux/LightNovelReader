## Tasks

### 1. Create TtsJobStatus enum and TtsJob model
- [x] Create `TtsJobStatus.java` enum with values: QUEUED, PROCESSING, COMPLETED, FAILED, CANCELED, and `isTerminal()` method
- [x] Create `TtsJob.java` immutable model with fields: jobId, status, progress, error, createdAt
- [x] Add `fromStatusString(String)` factory method that maps unknown values to terminal failure

### 2. Extract shared OkHttpClient factory from URLHandler
- [x] Extract OkHttpClient creation from URLHandler into a shared static factory method
- [x] Update URLHandler to use the shared factory
- [x] Verify existing URLHandler behavior is unchanged

### 3. Implement TtsServerConfig
- [x] Create `TtsServerConfig.java` singleton reading server URL from SharedPreferences (default: `http://10.0.100.1:8880`)
- [x] Implement URL validation: valid URI with scheme, private IP (RFC 1918) or localhost, no HTTPS→HTTP downgrade
- [x] Implement hostname→IP resolution check for private IP enforcement

### 4. Implement TtsJobClient core (submit, health check)
- [x] Create `TtsJobClient.java` singleton with 2-thread ScheduledExecutorService (poll) and 1-thread ExecutorService (IO)
- [x] Implement `checkHealth()` returning `CompletableFuture<Boolean>` with soft-fail (2 retries, 2s backoff)
- [x] Implement `submitJob(String text, String chapterUrl)` returning `CompletableFuture<TtsJob>` with idempotency key construction, gzip compression, and 500KB pre-compression guard
- [x] Implement `buildIdempotencyKey(String chapterUrl, String text, String voice)` with URL normalization and SHA-256 hashing

### 5. Implement TtsJobClient polling and download
- [x] Implement `pollStatus(String jobId)` with exponential backoff (2s→30s cap, 10min hard timeout)
- [x] Implement HTTP response classification per design tables: /status (404=terminal, 429=retriable with Retry-After, 5xx=retriable, unknown status=terminal) and /audio (404=non-terminal with 3 retries)
- [x] Implement `downloadAudio(String jobId, String idempotencyKey)` streaming to `getCacheDir()/tts_audio/{key}.opus` with Content-Length tracking
- [x] Implement `submitAndPoll(String text, String chapterUrl)` orchestrating submit→poll→download as single CompletableFuture chain

### 6. Implement cancellation and cleanup
- [x] Implement `cancelJob(String jobId)` sending DELETE with 3s timeout
- [x] Implement persistent pending cancels file (`tts_pending_cancels.txt`) with format `job_id|epoch_seconds|attempts`, set-based dedup on write
- [x] Implement startup reconciliation: read pending cancels, retry DELETE, evict entries >24h old or with 3+ attempts
- [x] Implement `cancelAll()` for fragment cleanup, partial download file deletion
- [x] Wire `cancelAll()` into TtsJobClient lifecycle (called from external cleanup)

### 7. Implement TtsProviderManager
- [x] Create `TtsProviderManager.java` with SharedPreferences-backed provider preference (key: `tts_provider_preference`)
- [x] Implement `getPreferredProvider()` returning s1_mini, voice_aloud_reader, or always_ask
- [x] Implement `showProviderDialog(Context, Callback)` AlertDialog with three options
- [x] Implement `suggestFallback(Context)` dialog for "Server unreachable — use Voice Aloud Reader?"
- [x] Implement provider flow: preference check → dialog if needed → health check → submit or fallback

### 8. Integrate into ReaderFragment
- [x] Modify Speak button handler to route through TtsProviderManager instead of direct `launchTtsApp()`
- [x] Wire `launchTtsAfterLoad` flag to use provider selection flow on content load callback
- [x] Add `cancelAll()` call in `onDestroyView()` to prevent executor leaks
- [x] Ensure all CompletableFuture UI callbacks use `.thenAcceptAsync(callback, ContextCompat.getMainExecutor(context))`

### 9. Add TTS settings to SettingsFragment
- [x] Add "TTS" preference category with "TTS Provider" list preference (S1-mini Server / Voice Aloud Reader / Always Ask)
- [x] Add "TTS Server URL" EditText preference with validation on save (private IP, valid URI, no HTTPS downgrade)
- [x] Wire preferences to SharedPreferences keys `tts_provider_preference` and `tts_server_url`

### 10. Write unit tests
- [x] Set up test directory at `app/src/test/java/com/jeannius/lightnovelreader/tts/`
- [x] Test TtsJobStatus: known/unknown/null parsing, terminal checks (TtsJobStatusTest.java)
- [x] Test TtsJob: construction, terminal delegation (TtsJobTest.java)
- [x] Test URL validation: private IP accepted, public IP rejected, invalid host (TtsServerConfigTest.java)
- [ ] **Deferred to instrumented tests**: TtsJobClient contract tests (submit→poll→download, idempotency, error classification, /audio 404 race, cancellation, reconciliation, 500KB guard) — requires Android Context for cache dir and SharedPreferences, not testable in plain JUnit without Robolectric (out of scope per no-new-dependencies constraint)
