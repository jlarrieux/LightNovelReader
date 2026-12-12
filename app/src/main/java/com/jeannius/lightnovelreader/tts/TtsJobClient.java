package com.jeannius.lightnovelreader.tts;

import android.content.Context;

import com.jeannius.lightnovelreader.JeanniusLogger;
import com.jeannius.lightnovelreader.URLHandler;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import androidx.annotation.VisibleForTesting;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class TtsJobClient {
    private static final String TAG = "TtsJobClient";
    private static final String PENDING_CANCELS_FILE = "tts_pending_cancels.txt";
    private static final long PENDING_CANCEL_TTL_SECONDS = 24 * 60 * 60;
    private static final int PENDING_CANCEL_MAX_ATTEMPTS = 3;
    private static final int MAX_CACHE_DIRECTORY_ENTRIES_TO_INSPECT = 512;
    private static final int MAX_STALE_TEMP_FILES_TO_DELETE = 128;
    static final long PLAYBACK_HEADER_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(3);
    public static final String VOICE = "male";

    private static TtsJobClient instance;
    private static final Set<String> CLEANED_TEMP_DIRECTORIES = new HashSet<>();
    private final OkHttpClient httpClient;
    private final ScheduledExecutorService pollExecutor;
    private final ScheduledExecutorService headerDeadlineExecutor;
    private final ExecutorService ioExecutor;
    private final ExecutorService playbackRevalidationExecutor;
    private final TtsServerConfig serverConfig;
    private final File cacheDir;
    private final File pendingCancelsFile;
    private final TtsOfflineQueue offlineQueue;
    private final AudioCacheManager audioCacheManager;
    private int offlineQueueLeaseCount;
    private OfflineQueueLease legacyOfflineQueueLease;
    private final LongSupplier monotonicClock;
    private final DeadlineScheduler deadlineScheduler;
    private final CopyOnWriteArrayList<CompletableFuture<?>> activeFutures = new CopyOnWriteArrayList<>();

    @VisibleForTesting
    volatile Runnable beforePrerenderCacheCommitForTesting;

    @VisibleForTesting
    volatile Runnable afterPrerenderCacheCommitForTesting;

    @VisibleForTesting
    volatile Runnable beforeCachedReplacementCommitForTesting;

    @VisibleForTesting
    volatile Runnable afterCachedResponseHeadersForTesting;

    @VisibleForTesting
    volatile Runnable afterCachedReplacementCommitForTesting;

    @VisibleForTesting
    volatile String lastCachedRevalidationOutcomeForTesting;

    interface DeadlineHandle {
        void cancel();
    }

    interface DeadlineScheduler {
        DeadlineHandle schedule(Runnable deadline, long delayNanos);
    }

    public interface CachedReplacementGate {
        CompletableFuture<Void> beforeReplacement(String key, BooleanSupplier stillActive);
    }

    private TtsJobClient(Context context) {
        this(context, new AudioCacheManager(context), URLHandler.getClient(),
                System::nanoTime, null);
    }

    // Package-private constructor for test injection
    TtsJobClient(Context context, AudioCacheManager audioCacheManager) {
        this(context, audioCacheManager, URLHandler.getClient(), System::nanoTime, null);
    }

    TtsJobClient(Context context, AudioCacheManager audioCacheManager, OkHttpClient httpClient,
                 LongSupplier monotonicClock, DeadlineScheduler deadlineScheduler) {
        this.httpClient = httpClient;
        this.pollExecutor = Executors.newScheduledThreadPool(2);
        this.headerDeadlineExecutor = Executors.newSingleThreadScheduledExecutor();
        this.ioExecutor = Executors.newSingleThreadExecutor();
        this.playbackRevalidationExecutor = Executors.newSingleThreadExecutor();
        this.serverConfig = TtsServerConfig.getInstance(context);
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        cleanupStaleTemporaryFilesOnce(this.cacheDir);
        this.pendingCancelsFile = new File(context.getCacheDir(), PENDING_CANCELS_FILE);
        this.audioCacheManager = audioCacheManager;
        this.monotonicClock = monotonicClock;
        this.deadlineScheduler = deadlineScheduler != null ? deadlineScheduler
                : (deadline, delayNanos) -> {
                    ScheduledFuture<?> scheduled = headerDeadlineExecutor.schedule(
                            deadline, Math.max(0L, delayNanos), TimeUnit.NANOSECONDS);
                    return () -> scheduled.cancel(false);
                };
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
        synchronized (this) {
            if (legacyOfflineQueueLease == null) {
                legacyOfflineQueueLease = acquireOfflineQueueLease(context);
            }
        }
    }

    public void shutdownOfflineQueue() {
        synchronized (this) {
            if (legacyOfflineQueueLease != null) {
                OfflineQueueLease lease = legacyOfflineQueueLease;
                legacyOfflineQueueLease = null;
                lease.release();
            } else if (offlineQueueLeaseCount == 0) {
                offlineQueue.shutdown();
            }
        }
    }

    /** Holds the shared connectivity and offline-job queue for one active owner. */
    public synchronized OfflineQueueLease acquireOfflineQueueLease(Context context) {
        if (offlineQueueLeaseCount == 0) {
            offlineQueue.start(context);
        }
        offlineQueueLeaseCount++;
        return new OfflineQueueLease();
    }

    private synchronized void releaseOfflineQueueLease(OfflineQueueLease lease) {
        if (lease.released) return;
        lease.released = true;
        offlineQueueLeaseCount--;
        if (offlineQueueLeaseCount == 0) {
            offlineQueue.shutdown();
        }
    }

    public class OfflineQueueLease implements AutoCloseable {
        private boolean released;

        private OfflineQueueLease() {
        }

        public void release() {
            releaseOfflineQueueLease(this);
        }

        @Override
        public void close() {
            release();
        }
    }

    public TtsOfflineQueue getOfflineQueue() {
        return offlineQueue;
    }

    public AudioCacheManager getAudioCacheManager() {
        return audioCacheManager;
    }

    private static synchronized void cleanupStaleTemporaryFilesOnce(File directory) {
        String directoryPath;
        try {
            directoryPath = directory.getCanonicalPath();
        } catch (IOException e) {
            JeanniusLogger.log(TAG, "Stale temporary-file cleanup skipped: cache path unavailable");
            CLEANED_TEMP_DIRECTORIES.add(directory.getAbsolutePath());
            return;
        }
        if (!CLEANED_TEMP_DIRECTORIES.add(directoryPath)) return;

        File[] entries = directory.listFiles();
        if (entries == null) {
            JeanniusLogger.log(TAG, "Stale temporary-file cleanup skipped: cache listing unavailable");
            return;
        }

        int inspected = 0;
        int deleted = 0;
        for (File entry : entries) {
            if (inspected >= MAX_CACHE_DIRECTORY_ENTRIES_TO_INSPECT ||
                    deleted >= MAX_STALE_TEMP_FILES_TO_DELETE) break;
            inspected++;
            if (!isOwnedTemporaryFileName(entry.getName())) continue;
            try {
                File expectedPath = new File(directoryPath, entry.getName());
                if (!entry.getCanonicalFile().equals(expectedPath) || !entry.isFile()) continue;
            } catch (IOException e) {
                continue;
            }
            if (entry.delete()) {
                deleted++;
            } else {
                JeanniusLogger.log(TAG, "Stale temporary-file cleanup could not remove an entry");
            }
        }
    }

    private static boolean isOwnedTemporaryFileName(String name) {
        if ((name.startsWith("prerender-") || name.startsWith("cached-")
                || name.startsWith("reconcile-")) &&
                name.endsWith(".tmp")) {
            return true;
        }
        if (name.length() != 73 || !name.endsWith(".opus.tmp")) return false;
        for (int i = 0; i < 64; i++) {
            char character = name.charAt(i);
            if (!((character >= '0' && character <= '9') ||
                    (character >= 'a' && character <= 'f'))) {
                return false;
            }
        }
        return true;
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

    public CompletableFuture<File> fetchPrerenderedAudio(String text, String chapterUrl) {
        return fileView(fetchPrerenderedAudioWithSnapshot(text, chapterUrl));
    }

    public CompletableFuture<AudioCacheManager.CacheSnapshot> fetchPrerenderedAudioWithSnapshot(
            String text, String chapterUrl) {
        String idempotencyKey = buildIdempotencyKey(chapterUrl, text, VOICE);
        PrerenderFuture future = new PrerenderFuture();
        trackFuture(future);

        TtsOfflineQueue.ConnectivityState connState = offlineQueue.getConnectivityState();
        JeanniusLogger.log(TAG, "fetchPrerenderedAudio: connState=" + connState + " url=" + chapterUrl);
        if (connState != TtsOfflineQueue.ConnectivityState.CONNECTED) {
            future.completeExceptionally(new TtsNotReadyException());
            return future;
        }

        runPrerenderLookup(chapterUrl, idempotencyKey, future);
        return future;
    }

    public CompletableFuture<File> revalidateCachedAudio(String chapterUrl,
                                                         AudioCacheManager.CacheSnapshot snapshot,
                                                         boolean playback,
                                                         CachedReplacementGate replacementGate) {
        return fileView(revalidateCachedAudioWithSnapshot(
                chapterUrl, snapshot, playback, replacementGate));
    }

    public CompletableFuture<AudioCacheManager.CacheSnapshot> revalidateCachedAudioWithSnapshot(
            String chapterUrl, AudioCacheManager.CacheSnapshot snapshot, boolean playback,
            CachedReplacementGate replacementGate) {
        RevalidationFuture future = new RevalidationFuture();
        future.startedAtNanos = monotonicClock.getAsLong();
        trackFuture(future);
        if (snapshot == null) {
            completeRevalidationNotReady(future, "not_ready");
            return future;
        }
        if (offlineQueue.getConnectivityState() !=
                TtsOfflineQueue.ConnectivityState.CONNECTED) {
            completeWithCurrentCache(future, snapshot, "offline_cached");
            return future;
        }
        ExecutorService executor = playback ? playbackRevalidationExecutor : ioExecutor;
        executor.execute(() -> runCachedRevalidation(
                chapterUrl, snapshot, playback, replacementGate, future));
        return future;
    }

    private static CompletableFuture<File> fileView(
            CompletableFuture<AudioCacheManager.CacheSnapshot> snapshotFuture) {
        FileResultFuture fileFuture = new FileResultFuture(snapshotFuture);
        snapshotFuture.whenComplete((snapshot, error) -> {
            if (error != null) {
                fileFuture.completeExceptionally(error);
            } else {
                fileFuture.complete(snapshot == null ? null : snapshot.file);
            }
        });
        return fileFuture;
    }

    private void runCachedRevalidation(String chapterUrl,
                                       AudioCacheManager.CacheSnapshot snapshot,
                                       boolean playback,
                                       CachedReplacementGate replacementGate,
                                       RevalidationFuture future) {
        File tempFile = null;
        long budgetStart = 0;
        try {
            if (future.isCancelled()) return;
            String cachedDigest = sha256File(snapshot.file, future);
            if (cachedDigest == null || future.isCancelled()) return;
            if (!audioCacheManager.isCurrent(snapshot)) {
                completeWithCurrentCache(future, snapshot, "stale_before_request");
                return;
            }

            String baseUrl = serverConfig.getBaseUrl() +
                    "/api/tts/prerendered-audio?chapter_url=" +
                    URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8.name());
            String validator = "\"sha256-" + cachedDigest + "\"";
            Request conditionalRequest = new Request.Builder().url(baseUrl)
                    .header("If-None-Match", validator).build();
            budgetStart = monotonicClock.getAsLong();
            Response response = executeCachedRequest(conditionalRequest, future,
                    playback, budgetStart);
            if (response == null) {
                completeWithCurrentCache(future, snapshot, "header_timeout");
                return;
            }
            Runnable afterHeaders = afterCachedResponseHeadersForTesting;
            if (afterHeaders != null) afterHeaders.run();

            if (response.code() == 304) {
                boolean exactValidator = hasSingleHeader(response, "ETag")
                        && validator.equals(response.header("ETag"));
                response.close();
                if (exactValidator) {
                    completeWithCurrentCache(future, snapshot, "not_modified");
                    return;
                }
                Request retry = new Request.Builder().url(baseUrl).build();
                response = executeCachedRequest(retry, future, playback, budgetStart);
                if (response == null) {
                    completeWithCurrentCache(future, snapshot, "retry_header_timeout");
                    return;
                }
                afterHeaders = afterCachedResponseHeadersForTesting;
                if (afterHeaders != null) afterHeaders.run();
            }

            try (Response received = response) {
                if (future.isCancelled()) return;
                if (received.code() != 200 || received.body() == null) {
                    completeWithCurrentCache(future, snapshot, "unusable_response");
                    return;
                }
                List<String> etags = received.headers("ETag");
                boolean etagPresent = !etags.isEmpty();
                String responseEtag = etags.size() == 1 ? etags.get(0) : null;
                String expectedDigest = etagPresent ? parseStrongAudioEtag(responseEtag) : null;
                if ((etagPresent && expectedDigest == null)
                        || !isAudioContentType(received.header("Content-Type"))) {
                    completeWithCurrentCache(future, snapshot, "invalid_headers");
                    return;
                }
                long expectedLength = contentLength(received);
                if (expectedLength == INVALID_CONTENT_LENGTH) {
                    completeWithCurrentCache(future, snapshot, "invalid_content_length");
                    return;
                }

                audioCacheManager.ensureCacheDirectory();
                tempFile = File.createTempFile("cached-" + snapshot.key + "-", ".tmp",
                        cacheDir);
                String downloadedDigest = copyAndHashBody(received, tempFile, future);
                if (downloadedDigest == null || future.isCancelled()) return;
                if (tempFile.length() == 0 ||
                        (expectedLength >= 0 && tempFile.length() != expectedLength) ||
                        (expectedDigest != null && !expectedDigest.equals(downloadedDigest))) {
                    completeWithCurrentCache(future, snapshot, "invalid_body");
                    return;
                }
                if (cachedDigest.equals(downloadedDigest)) {
                    completeWithCurrentCache(future, snapshot, "same_audio");
                    return;
                }

                Runnable beforeCommit = beforeCachedReplacementCommitForTesting;
                if (beforeCommit != null) beforeCommit.run();
                boolean keyIsLoaded = audioCacheManager.isLoaded(snapshot.key);
                if (CachedPlaybackCoordinator.skipLoadedPrefetchReplacement(
                        playback, keyIsLoaded)) {
                    completeWithCurrentCache(future, snapshot, "loaded_prefetch");
                    return;
                }
                CachedPlaybackCoordinator.ReleaseOperation release =
                        playback && replacementGate != null && keyIsLoaded
                                ? () -> replacementGate.beforeReplacement(snapshot.key,
                                        () -> !future.isCancelled()).get()
                                : null;
                File verifiedTempFile = tempFile;
                AudioCacheManager.ReplacementResult result =
                        CachedPlaybackCoordinator.releaseThenCommit(keyIsLoaded, release, () -> {
                            synchronized (future) {
                                if (future.isCancelled()) return null;
                                AudioCacheManager.ReplacementResult replacement =
                                        audioCacheManager.replaceIfCurrent(
                                                snapshot, verifiedTempFile);
                                if (replacement.committed) {
                                    future.logOutcome("replaced", monotonicClock.getAsLong());
                                    future.complete(replacement.snapshot);
                                }
                                return replacement;
                            }
                        });
                if (result == null) return;
                if (result.committed) {
                    tempFile = null;
                    Runnable afterCommit = afterCachedReplacementCommitForTesting;
                    if (afterCommit != null) afterCommit.run();
                } else if (result.snapshot != null) {
                    completeWithCurrentCache(future, snapshot, "stale_current");
                } else {
                    completeRevalidationNotReady(future, "stale_missing");
                }
            }
        } catch (Exception error) {
            if (!future.isCancelled()) {
                completeWithCurrentCache(future, snapshot,
                        error instanceof SocketTimeoutException ? "network_timeout" : "fetch_failed",
                        error.getClass().getSimpleName());
            }
        } finally {
            if (tempFile != null && tempFile.exists() && !tempFile.delete()) {
                JeanniusLogger.log(TAG, "Cached revalidation temporary cleanup failed");
            }
        }
    }

    private Response executeCachedRequest(Request request, RevalidationFuture future,
                                          boolean playback, long budgetStart) throws IOException {
        if (future.isCancelled()) return null;
        Call call = httpClient.newCall(request);
        future.attachCall(call);
        DeadlineHandle deadlineHandle = null;
        if (playback) {
            long elapsed = monotonicClock.getAsLong() - budgetStart;
            long remaining = PLAYBACK_HEADER_BUDGET_NANOS - elapsed;
            if (remaining <= 0) {
                call.cancel();
                return null;
            }
            deadlineHandle = deadlineScheduler.schedule(call::cancel, remaining);
        }
        try {
            Response response = call.execute();
            if (playback && monotonicClock.getAsLong() - budgetStart
                    >= PLAYBACK_HEADER_BUDGET_NANOS) {
                response.close();
                return null;
            }
            return response;
        } catch (IOException error) {
            if (playback && call.isCanceled() && !future.isCancelled()) return null;
            throw error;
        } finally {
            if (deadlineHandle != null) deadlineHandle.cancel();
        }
    }

    private static boolean hasSingleHeader(Response response, String name) {
        return response.headers(name).size() == 1;
    }

    private static String parseStrongAudioEtag(String value) {
        if (value == null || value.length() != 73 || !value.startsWith("\"sha256-")
                || value.charAt(72) != '"') return null;
        String digest = value.substring(8, 72);
        for (int i = 0; i < digest.length(); i++) {
            char ch = digest.charAt(i);
            if (!((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f'))) return null;
        }
        return digest;
    }

    private static boolean isAudioContentType(String contentType) {
        return contentType != null
                && contentType.toLowerCase(Locale.ROOT).startsWith("audio/ogg");
    }

    private static final long INVALID_CONTENT_LENGTH = -2;

    private static long contentLength(Response response) {
        List<String> values = response.headers("Content-Length");
        if (values.isEmpty()) return -1;
        if (values.size() != 1) return INVALID_CONTENT_LENGTH;
        try {
            long length = Long.parseLong(values.get(0));
            return length >= 0 ? length : INVALID_CONTENT_LENGTH;
        } catch (NumberFormatException e) {
            return INVALID_CONTENT_LENGTH;
        }
    }

    private String sha256File(File file, RevalidationFuture future) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new java.io.FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (future.isCancelled()) return null;
                    digest.update(buffer, 0, count);
                }
            }
            return hexDigest(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String copyAndHashBody(Response response, File destination,
                                   RevalidationFuture future) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            audioCacheManager.ensureCacheDirectory();
            try (InputStream input = response.body().byteStream();
                 FileOutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (future.isCancelled()) return null;
                    output.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                }
            }
            return hexDigest(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static String hexDigest(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return hex.toString();
    }

    private void completeWithCurrentCache(RevalidationFuture future,
                                          AudioCacheManager.CacheSnapshot snapshot,
                                          String outcome) {
        completeWithCurrentCache(future, snapshot, outcome, null);
    }

    private void completeWithCurrentCache(RevalidationFuture future,
                                          AudioCacheManager.CacheSnapshot snapshot,
                                          String outcome, String exceptionClass) {
        if (!audioCacheManager.isCurrent(snapshot)) {
            completeRevalidationNotReady(future, "not_ready", exceptionClass);
        } else {
            completeRevalidation(future, snapshot, outcome, exceptionClass);
        }
    }

    private void completeRevalidation(RevalidationFuture future,
                                      AudioCacheManager.CacheSnapshot snapshot,
                                      String outcome) {
        completeRevalidation(future, snapshot, outcome, null);
    }

    private void completeRevalidation(RevalidationFuture future,
                                      AudioCacheManager.CacheSnapshot snapshot,
                                      String outcome, String exceptionClass) {
        synchronized (future) {
            if (future.isCancelled()) return;
            future.logOutcome(outcome, monotonicClock.getAsLong(), exceptionClass);
            future.complete(snapshot);
        }
    }

    private void completeRevalidationNotReady(RevalidationFuture future, String outcome) {
        completeRevalidationNotReady(future, outcome, null);
    }

    private void completeRevalidationNotReady(RevalidationFuture future, String outcome,
                                              String exceptionClass) {
        synchronized (future) {
            if (future.isCancelled()) return;
            future.logOutcome(outcome, monotonicClock.getAsLong(), exceptionClass);
            future.completeExceptionally(new TtsNotReadyException());
        }
    }

    private final class RevalidationFuture
            extends CompletableFuture<AudioCacheManager.CacheSnapshot> {
        private volatile Call activeCall;
        private volatile long startedAtNanos;
        private final AtomicBoolean logged = new AtomicBoolean();

        void attachCall(Call call) {
            activeCall = call;
            if (isCancelled()) call.cancel();
        }

        void logOutcome(String outcome, long nowNanos) {
            logOutcome(outcome, nowNanos, null);
        }

        void logOutcome(String outcome, long nowNanos, String exceptionClass) {
            if (!logged.compareAndSet(false, true)) return;
            lastCachedRevalidationOutcomeForTesting = outcome;
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(
                    Math.max(0L, nowNanos - startedAtNanos));
            JeanniusLogger.log(TAG, "cached revalidation outcome=" + outcome
                    + (exceptionClass == null ? "" : " exception=" + exceptionClass)
                    + " elapsed_ms=" + elapsedMs);
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled;
            synchronized (this) {
                cancelled = super.cancel(mayInterruptIfRunning);
                if (cancelled) logOutcome("cancelled", monotonicClock.getAsLong());
            }
            Call call = activeCall;
            if (cancelled && call != null) call.cancel();
            return cancelled;
        }
    }

    private static final class PrerenderFuture
            extends CompletableFuture<AudioCacheManager.CacheSnapshot> {
        private volatile Call activeCall;

        void attachCall(Call call) {
            activeCall = call;
            if (isCancelled()) call.cancel();
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled;
            synchronized (this) {
                cancelled = super.cancel(mayInterruptIfRunning);
            }
            Call call = activeCall;
            if (cancelled && call != null) call.cancel();
            return cancelled;
        }
    }

    private static final class FileResultFuture extends CompletableFuture<File> {
        private final CompletableFuture<AudioCacheManager.CacheSnapshot> source;

        FileResultFuture(CompletableFuture<AudioCacheManager.CacheSnapshot> source) {
            this.source = source;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled = super.cancel(mayInterruptIfRunning);
            if (cancelled) source.cancel(mayInterruptIfRunning);
            return cancelled;
        }
    }

    private void runPrerenderLookup(String chapterUrl, String idempotencyKey,
                                    CompletableFuture<AudioCacheManager.CacheSnapshot> future) {
        ioExecutor.execute(() -> {
            File outFile = null;
            try {
                if (future.isCancelled()) return;
                audioCacheManager.ensureCacheDirectory();
                outFile = File.createTempFile("prerender-" + idempotencyKey + "-", ".tmp",
                        cacheDir);
                String url = serverConfig.getBaseUrl() + "/api/tts/prerendered-audio?chapter_url="
                        + URLEncoder.encode(chapterUrl, StandardCharsets.UTF_8.name());
                Request request = new Request.Builder().url(url).build();
                Call call = httpClient.newCall(request);
                if (future instanceof PrerenderFuture) {
                    ((PrerenderFuture) future).attachCall(call);
                }
                try (Response response = call.execute()) {
                    int code = response.code();
                    if (code == 200) {
                        handle200Response(response, chapterUrl, idempotencyKey, outFile, future);
                        return;
                    }
                    if (future.isCancelled()) return;
                    String body = response.body() != null ? response.body().string() : "";
                    if (code == 404) {
                        if (body.contains("audio_file_missing")) {
                            JeanniusLogger.log(TAG, "[WARN] prerender MISS_FILE_MISSING for " + chapterUrl);
                        } else if (body.contains("chapter_not_found")) {
                            JeanniusLogger.log(TAG, "[INFO] prerender MISS_NO_DOCUMENT for " + chapterUrl);
                        } else {
                            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (404, body=" + excerpt(body) + ") for " + chapterUrl);
                        }
                    } else {
                        JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (code=" + code + ", body=" + excerpt(body) + ") for " + chapterUrl);
                    }
                    completeNotReady(future);
                }
            } catch (SocketException | UnknownHostException | SocketTimeoutException e) {
                if (!future.isCancelled()) {
                    future.completeExceptionally(new TtsNotReadyException());
                }
            } catch (IOException e) {
                JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (IOException " + e.getClass().getSimpleName() + ": " + e.getMessage() + ") for " + chapterUrl);
                completeNotReady(future);
            } catch (Throwable t) {
                JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (" + t.getClass().getSimpleName() + ": " + t.getMessage() + ") for " + chapterUrl);
                completeNotReady(future);
            } finally {
                if (outFile != null && outFile.exists() && !outFile.delete()) {
                    JeanniusLogger.log(TAG, "Failed to remove prerender temporary file");
                }
            }
        });
    }

    /**
     * Dispatches a 200 response: validates Content-Type + non-null body + non-zero bytes, streams
     * to the cache via audioCacheManager.storeAudio(...) on HIT, or completes the future
     * exceptionally with TtsNotReadyException on any 200-branch validation
     * failure. Honors future.isCancelled() on every 8192-byte copy-loop iteration.
     */
    private void handle200Response(Response response, String chapterUrl, String idempotencyKey,
                                   File outFile,
                                   CompletableFuture<AudioCacheManager.CacheSnapshot> future) {
        if (response.body() == null) {
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200, null body) for " + chapterUrl);
            completeNotReady(future);
            return;
        }
        String ct = response.header("Content-Type");
        if (ct == null || !ct.toLowerCase(Locale.ROOT).startsWith("audio/ogg")) {
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200, content-type=" + ct + ") for " + chapterUrl);
            completeNotReady(future);
            return;
        }
        try {
            audioCacheManager.ensureCacheDirectory();
        } catch (IOException e) {
            completeNotReady(future);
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
        } catch (SocketException | UnknownHostException | SocketTimeoutException e) {
            if (outFile.exists()) outFile.delete();
            if (!future.isCancelled()) {
                future.completeExceptionally(new TtsNotReadyException());
            }
            return;
        } catch (IOException e) {
            if (outFile.exists()) outFile.delete();
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200 IOException " + e.getClass().getSimpleName() + ": " + e.getMessage() + ") for " + chapterUrl);
            completeNotReady(future);
            return;
        }
        if (outFile.length() == 0) {
            outFile.delete();
            JeanniusLogger.log(TAG, "[WARN] prerender MISS_MALFORMED (200, zero-byte body) for " + chapterUrl);
            completeNotReady(future);
            return;
        }
        Runnable beforeCommit = beforePrerenderCacheCommitForTesting;
        if (beforeCommit != null) beforeCommit.run();
        if (future.isCancelled()) {
            outFile.delete();
            return;
        }
        try {
            AudioCacheManager.StoredAudio stored;
            synchronized (future) {
                if (future.isCancelled()) {
                    outFile.delete();
                    return;
                }
                stored = audioCacheManager.storeAudioWithRevision(idempotencyKey, outFile);
            }
            JeanniusLogger.log(TAG, "[INFO] prerender HIT for " + chapterUrl);
            Runnable afterCommit = afterPrerenderCacheCommitForTesting;
            if (afterCommit != null) afterCommit.run();
            boolean completed;
            synchronized (future) {
                completed = future.complete(stored.snapshot);
            }
            if (!completed) {
                try {
                    audioCacheManager.removeAudioIfCurrent(idempotencyKey, stored.revision);
                } catch (IOException cleanupEx) {
                    JeanniusLogger.log(TAG, "Failed to remove cancelled prerender cache entry: " + cleanupEx.getMessage());
                }
            }
        } catch (IOException storeEx) {
            outFile.delete();
            future.completeExceptionally(new TtsJobException("Cache store failed: " + storeEx.getMessage(), storeEx));
        }
    }

    private static void completeNotReady(CompletableFuture<?> future) {
        if (future.isCancelled()) return;
        future.completeExceptionally(new TtsNotReadyException());
    }

    private static String excerpt(String body) {
        if (body == null) return "";
        return body.length() > 256 ? body.substring(0, 256) : body;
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

    private void trackFuture(CompletableFuture<?> future) {
        activeFutures.add(future);
        future.whenComplete((result, error) -> activeFutures.remove(future));
    }

    public void cancelAll() {
        for (CompletableFuture<?> future : activeFutures) {
            future.cancel(true);
        }
    }

    private void reconcilePendingCancels() {
        if (!pendingCancelsFile.exists()) return;
        pollExecutor.execute(() -> {
            try {
                List<String> remaining = new ArrayList<>();
                long nowSeconds = System.currentTimeMillis() / 1000;
                try (BufferedReader reader = new BufferedReader(
                        new FileReader(pendingCancelsFile))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String[] parts = line.split("\\|");
                        if (parts.length < 3) continue;

                        String jobId = parts[0];
                        long epoch = Long.parseLong(parts[1]);
                        int attempts = Integer.parseInt(parts[2]);
                        if (nowSeconds - epoch > PENDING_CANCEL_TTL_SECONDS
                                || attempts >= PENDING_CANCEL_MAX_ATTEMPTS) {
                            continue;
                        }

                        boolean completed = false;
                        try {
                            String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId;
                            Request request = new Request.Builder().url(url).delete().build();
                            OkHttpClient cancelClient = httpClient.newBuilder()
                                    .callTimeout(3, TimeUnit.SECONDS)
                                    .build();
                            try (Response response = cancelClient.newCall(request).execute()) {
                                int code = response.code();
                                completed = code == 200 || code == 404 || code == 409;
                            }
                        } catch (Exception e) {
                            // Keep the pending cancellation for the next launch.
                        }

                        if (!completed) {
                            remaining.add(jobId + "|" + epoch + "|" + (attempts + 1));
                        }
                    }
                }

                if (remaining.isEmpty()) {
                    pendingCancelsFile.delete();
                } else {
                    try (BufferedWriter writer = new BufferedWriter(
                            new FileWriter(pendingCancelsFile))) {
                        for (String line : remaining) {
                            writer.write(line);
                            writer.newLine();
                        }
                    }
                }
            } catch (Exception e) {
                JeanniusLogger.log(TAG,
                        "Pending cancel reconciliation failed: " + e.getMessage());
            }
        });
    }

    public static class TtsJobException extends Exception {
        public TtsJobException(String message) { super(message); }
        public TtsJobException(String message, Throwable cause) { super(message, cause); }
    }

    public static class TtsNotReadyException extends TtsJobException {
        public TtsNotReadyException() { super("not ready yet"); }
    }

}
