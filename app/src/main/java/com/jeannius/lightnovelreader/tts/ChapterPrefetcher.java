package com.jeannius.lightnovelreader.tts;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.jeannius.lightnovelreader.JeanniusLogger;
import com.jeannius.lightnovelreader.URLHandler;
import com.jeannius.lightnovelreader.webparser.WebParserResponse;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

public class ChapterPrefetcher {
    private static final String TAG = "ChapterPrefetcher";
    private static final String VOICE = "s1-mini";

    private final Context context;
    private final TtsJobClient ttsClient;
    private final AudioCacheManager cacheManager;
    private final ExecutorService prefetchExecutor;
    private final AtomicInteger generation = new AtomicInteger(0);
    private volatile Future<?> activeFuture;
    private volatile String activeJobId;

    public ChapterPrefetcher(Context context, TtsJobClient ttsClient,
                             AudioCacheManager cacheManager) {
        this.context = context;
        this.ttsClient = ttsClient;
        this.cacheManager = cacheManager;
        this.prefetchExecutor = Executors.newSingleThreadExecutor();
    }

    public void prefetch(String nextLink, Set<String> synonyms, Set<String> blocklist) {
        if (nextLink == null || nextLink.isEmpty()) return;

        cancelPrefetch();
        int gen = generation.incrementAndGet();

        if (isWifiOnlyEnabled() && !isOnWifi()) {
            JeanniusLogger.log(TAG, "WiFi-only prefetch enabled, not on WiFi — skipping");
            return;
        }

        activeFuture = prefetchExecutor.submit(() -> {
            try {
                runPipeline(gen, nextLink, synonyms, blocklist);
            } catch (Exception e) {
                JeanniusLogger.log(TAG, "Prefetch failed: " + e.getMessage());
            }
        });
    }

    private void runPipeline(int gen, String nextLink, Set<String> synonyms,
                             Set<String> blocklist) throws Exception {
        if (generation.get() != gen) return;

        WebParserResponse response = URLHandler.getInstance()
                .handleURL(nextLink, synonyms, blocklist).get();

        if (generation.get() != gen) return;

        String text = response.text.toString();
        String key = ttsClient.buildIdempotencyKey(nextLink, text, VOICE);

        if (cacheManager.has(key)) {
            JeanniusLogger.log(TAG, "N+1 already cached — skipping prefetch");
            return;
        }

        if (generation.get() != gen) return;

        TtsOfflineQueue offlineQueue = ttsClient.getOfflineQueue();
        if (offlineQueue.getConnectivityState() != TtsOfflineQueue.ConnectivityState.CONNECTED) {
            TtsOfflineQueue.EnqueueResult result = offlineQueue.enqueue(nextLink, text, VOICE, key);
            if (result == TtsOfflineQueue.EnqueueResult.SUCCESS) {
                JeanniusLogger.log(TAG, "Offline — enqueued N+1 for later");
            } else {
                JeanniusLogger.log(TAG, "Offline enqueue failed: " + result);
            }
            return;
        }

        TtsJob job;
        try {
            job = ttsClient.submitJob(text, nextLink).get();
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            Throwable rootCause = cause.getCause();
            if (cause instanceof SocketException ||
                    cause instanceof UnknownHostException ||
                    cause instanceof SocketTimeoutException ||
                    (rootCause instanceof SocketException) ||
                    (rootCause instanceof UnknownHostException) ||
                    (rootCause instanceof SocketTimeoutException)) {
                TtsOfflineQueue.EnqueueResult result = offlineQueue.enqueue(nextLink, text, VOICE, key);
                offlineQueue.notifySubmitFailed();
                if (result == TtsOfflineQueue.EnqueueResult.SUCCESS) {
                    JeanniusLogger.log(TAG, "Connection error — enqueued N+1 offline");
                } else {
                    JeanniusLogger.log(TAG, "Connection error + enqueue failed: " + result);
                }
            } else {
                JeanniusLogger.log(TAG, "Submit failed: " + e.getMessage());
            }
            return;
        }

        synchronized (this) {
            if (generation.get() != gen) {
                ttsClient.cancelJob(job.getJobId());
                return;
            }
            activeJobId = job.getJobId();
        }

        TtsJob polled = ttsClient.pollUntilTerminal(activeJobId).get();

        if (generation.get() != gen) return;

        if (polled.getStatus() != TtsJobStatus.COMPLETED) {
            JeanniusLogger.log(TAG, "Prefetch job " + polled.getStatus() + " — skipping download");
            return;
        }

        ttsClient.downloadAudio(activeJobId, key).get();
        JeanniusLogger.log(TAG, "Prefetch N+1 complete: " + nextLink);
    }

    public void cancelPrefetch() {
        generation.incrementAndGet();
        Future<?> f = activeFuture;
        if (f != null) {
            f.cancel(true);
        }
        synchronized (this) {
            if (activeJobId != null) {
                ttsClient.cancelJob(activeJobId);
                activeJobId = null;
            }
        }
        activeFuture = null;
    }

    public void shutdown() {
        cancelPrefetch();
        prefetchExecutor.shutdownNow();
    }

    private boolean isWifiOnlyEnabled() {
        return context.getSharedPreferences("tts_config", Context.MODE_PRIVATE)
                .getBoolean("tts_prefetch_wifi_only", false);
    }

    private boolean isOnWifi() {
        ConnectivityManager cm = (ConnectivityManager)
                context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network network = cm.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
}
