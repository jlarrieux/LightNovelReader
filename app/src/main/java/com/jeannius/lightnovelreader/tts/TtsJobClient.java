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
    public static final String VOICE = "male";

    private static TtsJobClient instance;
    private static final Set<String> CLEANED_TEMP_DIRECTORIES = new HashSet<>();
    private final OkHttpClient httpClient;
    private final ScheduledExecutorService pollExecutor;
    private final ExecutorService ioExecutor;
    private final TtsServerConfig serverConfig;
    private final File cacheDir;
    private final File pendingCancelsFile;
    private final TtsOfflineQueue offlineQueue;
    private final AudioCacheManager audioCacheManager;
    private final CopyOnWriteArrayList<CompletableFuture<?>> activeFutures = new CopyOnWriteArrayList<>();

    @VisibleForTesting
    volatile Runnable beforePrerenderCacheCommitForTesting;

    @VisibleForTesting
    volatile Runnable afterPrerenderCacheCommitForTesting;

    private TtsJobClient(Context context) {
        this.httpClient = URLHandler.getClient();
        this.pollExecutor = Executors.newScheduledThreadPool(2);
        this.ioExecutor = Executors.newSingleThreadExecutor();
        this.serverConfig = TtsServerConfig.getInstance(context);
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        cleanupStaleTemporaryFilesOnce(this.cacheDir);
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
        this.serverConfig = TtsServerConfig.getInstance(context);
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        cleanupStaleTemporaryFilesOnce(this.cacheDir);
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
        if ((name.startsWith("prerender-") || name.startsWith("reconcile-")) &&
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

    private static final class PrerenderFuture extends CompletableFuture<File> {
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

    private void runPrerenderLookup(String chapterUrl, String idempotencyKey,
                                    CompletableFuture<File> future) {
        ioExecutor.execute(() -> {
            File outFile = null;
            try {
                if (future.isCancelled()) return;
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
                                   File outFile, CompletableFuture<File> future) {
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
                completed = future.complete(stored.file);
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

    private static void completeNotReady(CompletableFuture<File> future) {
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
