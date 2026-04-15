package com.jeannius.lightnovelreader.tts;

import android.content.Context;

import com.jeannius.lightnovelreader.JeanniusLogger;
import com.jeannius.lightnovelreader.URLHandler;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import androidx.annotation.VisibleForTesting;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class TtsJobClient {
    private static final String TAG = "TtsJobClient";
    private static final int MAX_TEXT_SIZE = 500 * 1024; // 500 KB pre-compression
    private static final long POLL_INITIAL_DELAY_MS = 2000;
    private static final long POLL_MAX_DELAY_MS = 30000;
    private static final long POLL_HARD_TIMEOUT_MS = 10 * 60 * 1000; // 10 minutes
    private static final int AUDIO_RETRY_COUNT = 3;
    private static final long AUDIO_RETRY_DELAY_MS = 2000;
    private static final int MAX_CONSECUTIVE_FAILURES = 5;
    public static final String VOICE = "male";
    private static final String PENDING_CANCELS_FILE = "tts_pending_cancels.txt";
    private static final long PENDING_CANCEL_TTL_MS = 24 * 60 * 60 * 1000; // 24 hours
    private static final int PENDING_CANCEL_MAX_ATTEMPTS = 3;

    private static TtsJobClient instance;
    private final OkHttpClient httpClient;
    private final ScheduledExecutorService pollExecutor;
    private final ExecutorService ioExecutor;
    private final TtsServerConfig serverConfig;
    private final File cacheDir;
    private final File pendingCancelsFile;
    private final TtsOfflineQueue offlineQueue;
    private final AudioCacheManager audioCacheManager;
    private final CopyOnWriteArrayList<CompletableFuture<?>> activeFutures = new CopyOnWriteArrayList<>();
    private final Set<String> activeJobIds = java.util.Collections.synchronizedSet(new HashSet<>());

    /** Sentinel file identity signalling "pre-rendered lookup missed — fall through to on-demand". */
    private static final File FALL_THROUGH = new File("");

    /**
     * Executor used for the pre-rendered-lookup compose chain's handleAsync/thenComposeAsync stages.
     * Defaults to ioExecutor; tests override this to a pausable executor so they can inject
     * cancellation between stages (see TtsJobClientPrerenderTest §5.20 pattern).
     */
    @VisibleForTesting
    Executor chainExecutor;

    /**
     * Test-observable flag set by handle200Response after the body-stream copy loop completes.
     * Used by §5.5 to assert that the tmp file was physically created before the zero-byte
     * guard deleted it. Set to true iff the copy-loop exited normally and the tmp path was
     * written (possibly with zero bytes). Null in production-only code paths.
     */
    @VisibleForTesting
    volatile Boolean lastTmpCreatedAfterCopy;

    /**
     * Test-observable reason string assigned on the miss-classification path (one of
     * "MISS_NO_DOCUMENT", "MISS_FILE_MISSING", "MISS_MALFORMED") right before the
     * completeExceptionally(PrerenderMissException(...)) call. Used by §5.9 to assert the
     * 404 ordering rule resolves audio_file_missing before chapter_not_found. Null in
     * non-miss paths.
     */
    @VisibleForTesting
    volatile String lastMissReason;

    /** Package-private sentinel carrying a miss-reason tag for log context only. */
    @VisibleForTesting
    static final class PrerenderMissException extends Exception {
        final String reason;
        PrerenderMissException(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    private TtsJobClient(Context context) {
        this.httpClient = URLHandler.getClient();
        this.pollExecutor = Executors.newScheduledThreadPool(2);
        this.ioExecutor = Executors.newSingleThreadExecutor();
        this.chainExecutor = this.ioExecutor;
        this.serverConfig = TtsServerConfig.getInstance(context);
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        this.pendingCancelsFile = new File(context.getCacheDir(), PENDING_CANCELS_FILE);
        this.audioCacheManager = new AudioCacheManager(context);
        this.offlineQueue = new TtsOfflineQueue(context, pollExecutor, httpClient, audioCacheManager);
        reconcilePendingCancels();
    }

    // Package-private constructor for test injection
    TtsJobClient(Context context, AudioCacheManager audioCacheManager) {
        this.httpClient = URLHandler.getClient();
        this.pollExecutor = Executors.newScheduledThreadPool(2);
        this.ioExecutor = Executors.newSingleThreadExecutor();
        this.chainExecutor = this.ioExecutor;
        this.serverConfig = TtsServerConfig.getInstance(context);
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        this.pendingCancelsFile = new File(context.getCacheDir(), PENDING_CANCELS_FILE);
        this.audioCacheManager = audioCacheManager;
        this.offlineQueue = new TtsOfflineQueue(context, pollExecutor, httpClient, audioCacheManager);
        reconcilePendingCancels();
    }

    public static synchronized TtsJobClient getInstance(Context context) {
        if (instance == null) {
            instance = new TtsJobClient(context);
        }
        return instance;
    }

    public void startOfflineQueue(Context context) {
        offlineQueue.start(context);
    }

    public void shutdownOfflineQueue() {
        offlineQueue.shutdown();
    }

    public TtsOfflineQueue getOfflineQueue() {
        return offlineQueue;
    }

    public AudioCacheManager getAudioCacheManager() {
        return audioCacheManager;
    }

    public CompletableFuture<Boolean> checkHealth() {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        pollExecutor.execute(() -> {
            int retries = 0;
            while (retries <= 2) {
                try {
                    String url = serverConfig.getBaseUrl() + "/api/health";
                    Request request = new Request.Builder().url(url).build();
                    try (Response response = httpClient.newCall(request).execute()) {
                        if (response.isSuccessful() && response.body() != null) {
                            JSONObject json = new JSONObject(response.body().string());
                            boolean available = "available".equals(json.optString("s1_mini"));
                            future.complete(available);
                            return;
                        }
                    }
                } catch (Exception e) {
                    JeanniusLogger.log(TAG, "Health check attempt " + retries + " failed: " + e.getMessage());
                }
                retries++;
                if (retries <= 2) {
                    try { Thread.sleep(2000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
            future.complete(false);
        });
        trackFuture(future);
        return future;
    }

    public CompletableFuture<TtsJob> submitJob(String text, String chapterUrl) {
        CompletableFuture<TtsJob> future = new CompletableFuture<>();
        pollExecutor.execute(() -> {
            try {
                JeanniusLogger.log(TAG, "submitJob: url=" + chapterUrl + " textLen=" + text.length());
                if (text.getBytes(StandardCharsets.UTF_8).length > MAX_TEXT_SIZE) {
                    future.completeExceptionally(new TtsTextTooLargeException(
                            "Chapter too long for server TTS — use Voice Aloud Reader"));
                    return;
                }

                String idempotencyKey = buildIdempotencyKey(chapterUrl, text, VOICE);
                JSONObject body = new JSONObject();
                body.put("text", text);
                body.put("voice", VOICE);
                body.put("idempotency_key", idempotencyKey);

                byte[] gzipped = gzipCompress(body.toString().getBytes(StandardCharsets.UTF_8));

                String url = serverConfig.getBaseUrl() + "/api/tts/jobs";
                Request request = new Request.Builder()
                        .url(url)
                        .post(RequestBody.create(gzipped, MediaType.parse("application/json")))
                        .header("Content-Encoding", "gzip")
                        .build();

                try (Response response = httpClient.newCall(request).execute()) {
                    int code = response.code();
                    JeanniusLogger.log(TAG, "submitJob: response code=" + code);
                    if (code == 201 || code == 200) {
                        JSONObject json = new JSONObject(response.body().string());
                        String jobId = json.getString("job_id");
                        JeanniusLogger.log(TAG, "submitJob: success jobId=" + jobId);
                        TtsJob job = new TtsJob(
                                jobId,
                                TtsJobStatus.fromStatusString(json.getString("status")),
                                0, null,
                                json.optString("created_at", null));
                        future.complete(job);
                    } else if (code == 413) {
                        future.completeExceptionally(new TtsTextTooLargeException("Server rejected: payload too large"));
                    } else if (code == 409) {
                        future.completeExceptionally(new TtsJobException("Idempotency conflict — payload mismatch"));
                    } else {
                        future.completeExceptionally(new TtsJobException("Submit failed with status " + code));
                    }
                }
            } catch (Exception e) {
                future.completeExceptionally(new TtsJobException("Submit failed: " + e.getMessage(), e));
            }
        });
        trackFuture(future);
        return future;
    }

    public CompletableFuture<TtsJob> pollUntilTerminal(String jobId) {
        CompletableFuture<TtsJob> future = new CompletableFuture<>();
        long startTime = System.currentTimeMillis();
        schedulePoll(jobId, future, startTime, POLL_INITIAL_DELAY_MS, 0);
        trackFuture(future);
        return future;
    }

    private void schedulePoll(String jobId, CompletableFuture<TtsJob> future, long startTime, long delayMs, int consecutiveFailures) {
        if (future.isCancelled()) return;

        ScheduledFuture<?> scheduled = pollExecutor.schedule(() -> {
            if (future.isCancelled()) return;

            if (System.currentTimeMillis() - startTime > POLL_HARD_TIMEOUT_MS) {
                future.completeExceptionally(new TtsJobException("Polling timed out after 10 minutes"));
                return;
            }

            try {
                String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId + "/status";
                Request request = new Request.Builder().url(url).build();
                try (Response response = httpClient.newCall(request).execute()) {
                    int code = response.code();

                    if (code == 200) {
                        JSONObject json = new JSONObject(response.body().string());
                        TtsJobStatus status = TtsJobStatus.fromStatusString(json.getString("status"));
                        TtsJob job = new TtsJob(jobId, status, json.optInt("progress", 0),
                                json.optString("error", null), null);

                        if (status.isTerminal()) {
                            future.complete(job);
                        } else {
                            long nextDelay = Math.min(delayMs * 2, POLL_MAX_DELAY_MS);
                            schedulePoll(jobId, future, startTime, nextDelay, 0);
                        }
                    } else if (code == 404) {
                        future.complete(new TtsJob(jobId, TtsJobStatus.FAILED, 0, "Job not found or expired", null));
                    } else if (code == 429) {
                        String retryAfter = response.header("Retry-After");
                        long retryDelay = retryAfter != null ? Long.parseLong(retryAfter) * 1000 : delayMs * 2;
                        schedulePoll(jobId, future, startTime, Math.min(retryDelay, POLL_MAX_DELAY_MS), 0);
                    } else if (code == 401 || code == 403) {
                        future.complete(new TtsJob(jobId, TtsJobStatus.FAILED, 0, "Authentication error (" + code + ")", null));
                    } else if (code == 408 || code == 502 || code == 503 || code == 504 || code >= 500) {
                        int newFailures = consecutiveFailures + 1;
                        if (newFailures >= MAX_CONSECUTIVE_FAILURES) {
                            future.complete(new TtsJob(jobId, TtsJobStatus.FAILED, 0,
                                    "Server error after " + MAX_CONSECUTIVE_FAILURES + " consecutive failures", null));
                        } else {
                            long nextDelay = Math.min(delayMs * 2, POLL_MAX_DELAY_MS);
                            schedulePoll(jobId, future, startTime, nextDelay, newFailures);
                        }
                    } else {
                        future.complete(new TtsJob(jobId, TtsJobStatus.FAILED, 0, "Unexpected status code: " + code, null));
                    }
                }
            } catch (Exception e) {
                int newFailures = consecutiveFailures + 1;
                if (newFailures >= MAX_CONSECUTIVE_FAILURES) {
                    future.completeExceptionally(new TtsJobException("Network error after " + MAX_CONSECUTIVE_FAILURES + " consecutive failures"));
                } else {
                    long nextDelay = Math.min(delayMs * 2, POLL_MAX_DELAY_MS);
                    schedulePoll(jobId, future, startTime, nextDelay, newFailures);
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    public CompletableFuture<File> downloadAudio(String jobId, String idempotencyKey) {
        CompletableFuture<File> future = new CompletableFuture<>();
        ioExecutor.execute(() -> {
            File finalFile = new File(cacheDir, idempotencyKey + ".opus");
            File outFile = new File(cacheDir, idempotencyKey + ".opus.tmp");
            int attempt = 0;
            int consecutiveServerErrors = 0;
            int totalAttempts = 0;
            int maxTotalAttempts = AUDIO_RETRY_COUNT + MAX_CONSECUTIVE_FAILURES;
            while (totalAttempts < maxTotalAttempts) {
                totalAttempts++;
                if (future.isCancelled()) {
                    outFile.delete();
                    return;
                }
                try {
                    String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId + "/audio";
                    Request request = new Request.Builder().url(url).build();
                    try (Response response = httpClient.newCall(request).execute()) {
                        int code = response.code();
                        if (code == 200 && response.body() != null) {
                            try (InputStream in = response.body().byteStream();
                                 FileOutputStream out = new FileOutputStream(outFile)) {
                                byte[] buffer = new byte[8192];
                                int bytesRead;
                                while ((bytesRead = in.read(buffer)) != -1) {
                                    out.write(buffer, 0, bytesRead);
                                }
                            }
                            try {
                                File stored = audioCacheManager.storeAudio(idempotencyKey, outFile);
                                future.complete(stored);
                            } catch (IOException storeEx) {
                                outFile.delete();
                                future.completeExceptionally(new TtsJobException("Cache store failed: " + storeEx.getMessage(), storeEx));
                            }
                            return;
                        } else if (code == 404) {
                            // Non-terminal: race condition with /status
                            attempt++;
                            if (attempt < AUDIO_RETRY_COUNT) {
                                Thread.sleep(AUDIO_RETRY_DELAY_MS);
                            }
                        } else if (code == 410) {
                            future.completeExceptionally(new TtsJobException("Audio expired — re-submit or use Voice Aloud Reader"));
                            return;
                        } else if (code == 429) {
                            // Honor Retry-After header
                            String retryAfter = response.header("Retry-After");
                            long delay = retryAfter != null ? Long.parseLong(retryAfter) * 1000 : AUDIO_RETRY_DELAY_MS * 2;
                            attempt++;
                            if (attempt < MAX_CONSECUTIVE_FAILURES) {
                                Thread.sleep(delay);
                            }
                        } else if (code >= 500) {
                            // 5xx: retriable with backoff, terminal after MAX_CONSECUTIVE_FAILURES
                            consecutiveServerErrors++;
                            if (consecutiveServerErrors >= MAX_CONSECUTIVE_FAILURES) {
                                outFile.delete();
                                future.completeExceptionally(new TtsJobException("Download failed: server error after " + MAX_CONSECUTIVE_FAILURES + " retries"));
                                return;
                            }
                            Thread.sleep(AUDIO_RETRY_DELAY_MS * (long) Math.pow(2, consecutiveServerErrors - 1));
                        } else {
                            // Other errors: terminal
                            outFile.delete();
                            future.completeExceptionally(new TtsJobException("Download failed with status " + code));
                            return;
                        }
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    outFile.delete();
                    future.cancel(true);
                    return;
                } catch (Exception e) {
                    attempt++;
                    if (attempt >= AUDIO_RETRY_COUNT) {
                        outFile.delete();
                        future.completeExceptionally(new TtsJobException("Download failed: " + e.getMessage()));
                        return;
                    }
                    try { Thread.sleep(AUDIO_RETRY_DELAY_MS); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        outFile.delete();
                        future.cancel(true);
                        return;
                    }
                }
            }
            // After 3 failed retries, re-check /status for authoritative state (race recovery)
            try {
                String statusUrl = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId + "/status";
                Request statusRequest = new Request.Builder().url(statusUrl).build();
                try (Response statusResponse = httpClient.newCall(statusRequest).execute()) {
                    if (statusResponse.isSuccessful() && statusResponse.body() != null) {
                        JSONObject json = new JSONObject(statusResponse.body().string());
                        TtsJobStatus status = TtsJobStatus.fromStatusString(json.getString("status"));
                        if (status == TtsJobStatus.COMPLETED) {
                            // Job is still completed but audio not ready — report as transient failure
                            outFile.delete();
                            future.completeExceptionally(new TtsJobException("Audio not available after retries — try again"));
                        } else {
                            outFile.delete();
                            future.completeExceptionally(new TtsJobException("Job status changed to " + status.getValue() + " during download"));
                        }
                    } else {
                        outFile.delete();
                        future.completeExceptionally(new TtsJobException("Download failed after " + AUDIO_RETRY_COUNT + " retries"));
                    }
                }
            } catch (Exception statusEx) {
                outFile.delete();
                future.completeExceptionally(new TtsJobException("Download failed after " + AUDIO_RETRY_COUNT + " retries"));
            }
        });
        trackFuture(future);
        return future;
    }

    public CompletableFuture<File> submitAndPoll(String text, String chapterUrl) {
        String idempotencyKey = buildIdempotencyKey(chapterUrl, text, VOICE);

        TtsOfflineQueue.ConnectivityState connState = offlineQueue.getConnectivityState();
        JeanniusLogger.log(TAG, "submitAndPoll: connState=" + connState + " url=" + chapterUrl);
        if (connState != TtsOfflineQueue.ConnectivityState.CONNECTED) {
            JeanniusLogger.log(TAG, "submitAndPoll: NOT CONNECTED, enqueuing offline");
            return enqueueOffline(chapterUrl, text, idempotencyKey);
        }

        @SuppressWarnings("unchecked")
        final CompletableFuture<File>[] outerRef = new CompletableFuture[1];
        CompletableFuture<File> outer = lookupPrerendered(chapterUrl, idempotencyKey)
                .handleAsync((file, ex) -> {
                    if (ex != null) {
                        Throwable cause = (ex instanceof CompletionException && ex.getCause() != null)
                                ? ex.getCause() : ex;
                        if (cause instanceof PrerenderMissException) {
                            return FALL_THROUGH;
                        }
                        // Re-throw connectivity exceptions so the downstream .exceptionally() handler
                        // routes to the offline queue unchanged. Wrap in CompletionException so the
                        // handler's ex.getCause() peel finds the raw SocketException/etc.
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
                .exceptionally(ex -> {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    Throwable rootCause = cause.getCause();
                    boolean isConnectivityError =
                            cause instanceof SocketException ||
                            cause instanceof UnknownHostException ||
                            cause instanceof SocketTimeoutException ||
                            (rootCause instanceof SocketException) ||
                            (rootCause instanceof UnknownHostException) ||
                            (rootCause instanceof SocketTimeoutException);
                    if (isConnectivityError) {
                        TtsOfflineQueue.EnqueueResult result = offlineQueue.enqueue(
                                chapterUrl, text, VOICE, idempotencyKey);
                        offlineQueue.notifySubmitFailed();
                        switch (result) {
                            case SUCCESS:
                                throw new CompletionException(new TtsOfflineEnqueuedException());
                            case QUEUE_FULL:
                                throw new CompletionException(new TtsQueueFullException());
                            default:
                                throw new CompletionException(new IOException("Queue write failed"));
                        }
                    }
                    throw (ex instanceof RuntimeException) ?
                            (RuntimeException) ex :
                            new CompletionException(ex);
                });
        outerRef[0] = outer;
        return outer;
    }

    /**
     * Runs the existing on-demand synthesis chain (POST /api/tts/jobs → poll /status → GET /audio).
     * Extracted so the pre-rendered lookup can fall through to it on miss, and so tests can spy.
     */
    @VisibleForTesting
    CompletableFuture<File> onFallThrough(String text, String chapterUrl, String idempotencyKey) {
        return submitJob(text, chapterUrl)
                .thenCompose(job -> {
                    activeJobIds.add(job.getJobId());
                    if (job.getStatus() == TtsJobStatus.COMPLETED) {
                        activeJobIds.remove(job.getJobId());
                        return downloadAudio(job.getJobId(), idempotencyKey);
                    }
                    return pollUntilTerminal(job.getJobId())
                            .thenCompose(polledJob -> {
                                activeJobIds.remove(polledJob.getJobId());
                                if (polledJob.getStatus() == TtsJobStatus.COMPLETED) {
                                    return downloadAudio(polledJob.getJobId(), idempotencyKey);
                                }
                                CompletableFuture<File> failed = new CompletableFuture<>();
                                String error = polledJob.getError() != null ? polledJob.getError() : "Job failed";
                                if (polledJob.getStatus() == TtsJobStatus.UNKNOWN) {
                                    error = "Unexpected server response";
                                }
                                failed.completeExceptionally(new TtsJobException(error));
                                return failed;
                            });
                });
    }

    /**
     * Issues GET /api/tts/prerendered-audio?chapter_url=<encoded> and dispatches the response
     * per the spec's five-outcome taxonomy (HIT / MISS_NO_DOCUMENT / MISS_FILE_MISSING /
     * MISS_MALFORMED / OFFLINE). See openspec/specs/tts-job-client/spec.md for the full contract.
     */
    @VisibleForTesting
    CompletableFuture<File> lookupPrerendered(String chapterUrl, String idempotencyKey) {
        CompletableFuture<File> future = new CompletableFuture<>();
        ioExecutor.execute(() -> {
            File outFile = new File(cacheDir, idempotencyKey + ".opus.tmp");
            String url;
            try {
                url = serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url="
                        + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8.name());
            } catch (java.io.UnsupportedEncodingException e) {
                // UTF-8 is guaranteed by every JVM; this branch is unreachable but required
                // by the String-overload's checked-exception signature.
                PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
                if (future.isCancelled()) return;
                future.completeExceptionally(missEx);
                return;
            }
            Request request = new Request.Builder().url(url).build();
            try (Response response = httpClient.newCall(request).execute()) {
                int code = response.code();
                if (code == 200) {
                    handle200Response(response, chapterUrl, idempotencyKey, outFile, future);
                    return;
                }
                if (code == 404) {
                    // Cancellation guard BEFORE spending body-read I/O.
                    if (future.isCancelled()) {
                        return;
                    }
                    String body = response.body() != null ? response.body().string() : "";
                    PrerenderMissException missEx;
                    if (body.contains("audio_file_missing")) {
                        JeanniusLogger.log(TAG, "[WARN] prerender MISS_FILE_MISSING for " + chapterUrl);
                        missEx = new PrerenderMissException("MISS_FILE_MISSING");
                    } else if (body.contains("chapter_not_found")) {
                        JeanniusLogger.log(TAG, "[INFO] prerender MISS_NO_DOCUMENT for " + chapterUrl);
                        missEx = new PrerenderMissException("MISS_NO_DOCUMENT");
                    } else {
                        JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (404, body=" + excerpt(body) + ") for " + chapterUrl);
                        missEx = new PrerenderMissException("MISS_MALFORMED");
                    }
                    lastMissReason = missEx.reason;
                    // §4.3 cancellation guard — immediately before completeExceptionally.
                    if (future.isCancelled()) return;
                    future.completeExceptionally(missEx);
                    return;
                }
                // Any other HTTP status — 3xx, 400, 401, 403, 429, 5xx, 418, etc.
                String body = "";
                try {
                    if (response.body() != null) body = response.body().string();
                } catch (IOException ignored) {
                }
                JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (code=" + code + ", body=" + excerpt(body) + ") for " + chapterUrl);
                PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
                // §4.3 cancellation guard — immediately before completeExceptionally.
                if (future.isCancelled()) return;
                future.completeExceptionally(missEx);
            } catch (SocketException | UnknownHostException | SocketTimeoutException e) {
                // OFFLINE — propagate raw, unwrapped. Clean any partial tmp file.
                if (outFile.exists()) outFile.delete();
                future.completeExceptionally(e);
            } catch (IOException e) {
                // Plain IOException (non-connectivity subtype) → MISS_MALFORMED, fall through to on-demand.
                if (outFile.exists()) outFile.delete();
                JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (IOException " + e.getClass().getSimpleName() + ": " + e.getMessage() + ") for " + chapterUrl);
                PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
                if (future.isCancelled()) return;
                future.completeExceptionally(missEx);
            } catch (Throwable t) {
                // Any other unexpected throwable → MISS_MALFORMED.
                if (outFile.exists()) outFile.delete();
                JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (" + t.getClass().getSimpleName() + ": " + t.getMessage() + ") for " + chapterUrl);
                PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
                if (future.isCancelled()) return;
                future.completeExceptionally(missEx);
            }
        });
        return future;
    }

    /**
     * Dispatches a 200 response: validates Content-Type + non-null body + non-zero bytes, streams
     * to the cache via audioCacheManager.storeAudio(...) on HIT, or completes the future
     * exceptionally with PrerenderMissException("MISS_MALFORMED") on any 200-branch validation
     * failure. Honors future.isCancelled() on every 8192-byte copy-loop iteration.
     */
    @VisibleForTesting
    void handle200Response(Response response, String chapterUrl, String idempotencyKey,
                           File outFile, CompletableFuture<File> future) {
        if (response.body() == null) {
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200, null body) for " + chapterUrl);
            PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
            if (future.isCancelled()) return;
            future.completeExceptionally(missEx);
            return;
        }
        String ct = response.header("Content-Type");
        if (ct == null || !ct.toLowerCase(Locale.ROOT).startsWith("audio/ogg")) {
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200, content-type=" + ct + ") for " + chapterUrl);
            PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
            if (future.isCancelled()) return;
            future.completeExceptionally(missEx);
            return;
        }
        try (InputStream in = response.body().byteStream();
             FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                if (future.isCancelled()) {
                    out.close();
                    outFile.delete();
                    return;
                }
                out.write(buffer, 0, bytesRead);
            }
            // Post-copy test-observable marker: the tmp file was physically created.
            lastTmpCreatedAfterCopy = outFile.exists();
        } catch (SocketException | UnknownHostException | SocketTimeoutException e) {
            if (outFile.exists()) outFile.delete();
            future.completeExceptionally(e);
            return;
        } catch (IOException e) {
            if (outFile.exists()) outFile.delete();
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200 IOException " + e.getClass().getSimpleName() + ": " + e.getMessage() + ") for " + chapterUrl);
            PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
            if (future.isCancelled()) return;
            future.completeExceptionally(missEx);
            return;
        }
        if (outFile.length() == 0) {
            outFile.delete();
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200, zero-byte body) for " + chapterUrl);
            PrerenderMissException missEx = new PrerenderMissException("MISS_MALFORMED");
            if (future.isCancelled()) return;
            future.completeExceptionally(missEx);
            return;
        }
        try {
            File stored = audioCacheManager.storeAudio(idempotencyKey, outFile);
            JeanniusLogger.log(TAG, "[INFO] prerender HIT for " + chapterUrl);
            future.complete(stored);
        } catch (IOException storeEx) {
            outFile.delete();
            future.completeExceptionally(new TtsJobException("Cache store failed: " + storeEx.getMessage(), storeEx));
        }
    }

    private static String excerpt(String body) {
        if (body == null) return "";
        return body.length() > 256 ? body.substring(0, 256) : body;
    }

    private CompletableFuture<File> enqueueOffline(String chapterUrl, String text,
                                                    String idempotencyKey) {
        TtsOfflineQueue.EnqueueResult result = offlineQueue.enqueue(
                chapterUrl, text, VOICE, idempotencyKey);
        CompletableFuture<File> future = new CompletableFuture<>();
        switch (result) {
            case SUCCESS:
                future.completeExceptionally(new TtsOfflineEnqueuedException());
                break;
            case QUEUE_FULL:
                future.completeExceptionally(new TtsQueueFullException());
                break;
            case EXPIRED_ENTRY:
            case IO_ERROR:
            default:
                future.completeExceptionally(new IOException("Queue write failed"));
                break;
        }
        return future;
    }

    public void cancelJob(String jobId) {
        pollExecutor.execute(() -> {
            try {
                String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId;
                Request request = new Request.Builder().url(url).delete().build();
                OkHttpClient cancelClient = httpClient.newBuilder()
                        .callTimeout(3, TimeUnit.SECONDS).build();
                try (Response response = cancelClient.newCall(request).execute()) {
                    int code = response.code();
                    JeanniusLogger.log(TAG, "Cancel job " + jobId + ": " + code);
                    if (code != 200 && code != 404 && code != 409) {
                        // Non-success, non-already-terminal — persist for retry
                        addPendingCancel(jobId);
                    }
                }
            } catch (Exception e) {
                JeanniusLogger.log(TAG, "Cancel failed for " + jobId + ", persisting for reconciliation");
                addPendingCancel(jobId);
            }
        });
    }

    public void cancelAll() {
        // Cancel all active futures first
        for (CompletableFuture<?> future : activeFutures) {
            future.cancel(true);
        }
        activeFutures.clear();

        // Send DELETE for all tracked in-flight job IDs
        Set<String> jobIds = new HashSet<>(activeJobIds);
        activeJobIds.clear();
        for (String jobId : jobIds) {
            cancelJob(jobId);
        }

        // Only clean up partial/in-progress downloads (.tmp files), not completed cached audio
        File[] files = cacheDir.listFiles((dir, name) -> name.endsWith(".tmp"));
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
    }

    public static String buildIdempotencyKey(String chapterUrl, String text, String voice) {
        String normalizedUrl = normalizeUrl(chapterUrl);
        String textHash = sha256(text);
        return sha256(normalizedUrl + "|" + textHash + "|" + voice);
    }

    private static String normalizeUrl(String url) {
        try {
            URI uri = new URI(url);
            String host = uri.getHost() != null ? uri.getHost().toLowerCase() : "";
            String path = uri.getPath() != null ? uri.getPath().replaceAll("/+$", "") : "";
            String query = uri.getQuery();
            if (query != null) {
                String[] params = query.split("&");
                Arrays.sort(params);
                query = String.join("&", params);
            }
            return host + path + (query != null ? "?" + query : "");
        } catch (URISyntaxException e) {
            return url;
        }
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }

    private static byte[] gzipCompress(byte[] data) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            gzip.write(data);
        }
        return baos.toByteArray();
    }

    private void trackFuture(CompletableFuture<?> future) {
        activeFutures.add(future);
        future.whenComplete((result, error) -> activeFutures.remove(future));
    }

    private void addPendingCancel(String jobId) {
        try {
            Set<String> existingIds = new HashSet<>();
            List<String> lines = new ArrayList<>();
            if (pendingCancelsFile.exists()) {
                try (BufferedReader reader = new BufferedReader(new FileReader(pendingCancelsFile))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String id = line.split("\\|")[0];
                        existingIds.add(id);
                        lines.add(line);
                    }
                }
            }
            if (!existingIds.contains(jobId)) {
                lines.add(jobId + "|" + System.currentTimeMillis() / 1000 + "|0");
            }
            try (BufferedWriter writer = new BufferedWriter(new FileWriter(pendingCancelsFile))) {
                for (String l : lines) {
                    writer.write(l);
                    writer.newLine();
                }
            }
        } catch (IOException e) {
            JeanniusLogger.log(TAG, "Failed to persist pending cancel: " + e.getMessage());
        }
    }

    private void reconcilePendingCancels() {
        if (!pendingCancelsFile.exists()) return;
        pollExecutor.execute(() -> {
            try {
                List<String> remaining = new ArrayList<>();
                long nowSecs = System.currentTimeMillis() / 1000;
                try (BufferedReader reader = new BufferedReader(new FileReader(pendingCancelsFile))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String[] parts = line.split("\\|");
                        if (parts.length < 3) continue;
                        String jobId = parts[0];
                        long epoch = Long.parseLong(parts[1]);
                        int attempts = Integer.parseInt(parts[2]);

                        // Evict entries older than 24h or with 3+ attempts
                        if ((nowSecs - epoch) > PENDING_CANCEL_TTL_MS / 1000 || attempts >= PENDING_CANCEL_MAX_ATTEMPTS) {
                            continue;
                        }

                        boolean success = false;
                        try {
                            String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId;
                            Request request = new Request.Builder().url(url).delete().build();
                            OkHttpClient cancelClient = httpClient.newBuilder()
                                    .callTimeout(3, TimeUnit.SECONDS).build();
                            try (Response response = cancelClient.newCall(request).execute()) {
                                int code = response.code();
                                success = code == 200 || code == 404 || code == 409;
                            }
                        } catch (Exception e) {
                            // Keep for next reconciliation
                        }

                        if (!success) {
                            remaining.add(jobId + "|" + epoch + "|" + (attempts + 1));
                        }
                    }
                }

                if (remaining.isEmpty()) {
                    pendingCancelsFile.delete();
                } else {
                    try (BufferedWriter writer = new BufferedWriter(new FileWriter(pendingCancelsFile))) {
                        for (String l : remaining) {
                            writer.write(l);
                            writer.newLine();
                        }
                    }
                }
            } catch (Exception e) {
                JeanniusLogger.log(TAG, "Pending cancel reconciliation failed: " + e.getMessage());
            }
        });
    }

    public static class TtsJobException extends Exception {
        public TtsJobException(String message) { super(message); }
        public TtsJobException(String message, Throwable cause) { super(message, cause); }
    }

    public static class TtsTextTooLargeException extends TtsJobException {
        public TtsTextTooLargeException(String message) { super(message); }
    }

    public static class TtsOfflineEnqueuedException extends TtsJobException {
        public TtsOfflineEnqueuedException() { super("Queued for offline playback"); }
    }

    public static class TtsQueueFullException extends TtsJobException {
        public TtsQueueFullException() { super("Queue full"); }
    }
}
