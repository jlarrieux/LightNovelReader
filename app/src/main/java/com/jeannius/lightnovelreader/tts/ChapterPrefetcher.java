package com.jeannius.lightnovelreader.tts;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.jeannius.lightnovelreader.JeanniusLogger;
import com.jeannius.lightnovelreader.URLHandler;
import com.jeannius.lightnovelreader.webparser.WebParserResponse;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public class ChapterPrefetcher {
    private static final String TAG = "ChapterPrefetcher";

    private final Context context;
    private final TtsJobClient ttsClient;
    private final AudioCacheManager cacheManager;
    private final ExecutorService prefetchExecutor;
    private final AtomicInteger generation = new AtomicInteger(0);
    private volatile Future<?> activeFuture;
    private volatile CompletableFuture<AudioCacheManager.CacheSnapshot> activeLookupFuture;

    public ChapterPrefetcher(Context context, TtsJobClient ttsClient,
                             AudioCacheManager cacheManager) {
        this.context = context;
        this.ttsClient = ttsClient;
        this.cacheManager = cacheManager;
        this.prefetchExecutor = Executors.newSingleThreadExecutor();
    }

    public void prefetch(String nextLink, Set<String> synonyms, Set<String> blocklist) {
        prefetch("", nextLink, null, synonyms, blocklist, null);
    }

    public void prefetch(String sourceChapterUrl, String nextLink, String notificationTitle,
                         Set<String> synonyms, Set<String> blocklist,
                         Consumer<NextChapterCandidate> onCandidate) {
        prefetch(sourceChapterUrl, nextLink, notificationTitle, synonyms, blocklist,
                0L, onCandidate);
    }

    public void prefetch(String sourceChapterUrl, String nextLink, String notificationTitle,
                         Set<String> synonyms, Set<String> blocklist, long replayCopyId,
                         Consumer<NextChapterCandidate> onCandidate) {
        if (nextLink == null || nextLink.isEmpty()) return;
        if (replayCopyId < 0L) {
            throw new IllegalArgumentException("replayCopyId must not be negative");
        }

        cancelPrefetch();
        int gen = generation.incrementAndGet();

        if (isWifiOnlyEnabled() && !isOnWifi()) {
            JeanniusLogger.log(TAG, "WiFi-only prefetch enabled, not on WiFi — skipping");
            return;
        }

        activeFuture = prefetchExecutor.submit(() -> {
            try {
                runPipeline(gen, sourceChapterUrl, nextLink, notificationTitle,
                        synonyms, blocklist, replayCopyId, onCandidate);
            } catch (CancellationException ignored) {
                // Cancellation is expected when the reader moves to another chapter.
            } catch (Exception e) {
                JeanniusLogger.log(TAG, "Prefetch failed: " + e.getMessage());
            }
        });
    }

    private void runPipeline(int gen, String sourceChapterUrl, String nextLink,
                             String notificationTitle, Set<String> synonyms,
                             Set<String> blocklist, long replayCopyId,
                             Consumer<NextChapterCandidate> onCandidate) throws Exception {
        if (generation.get() != gen) return;

        WebParserResponse response = URLHandler.getInstance()
                .handleURL(nextLink, synonyms, blocklist).get();

        if (generation.get() != gen) return;

        String text = response.text.toString();
        String key = TtsJobClient.buildIdempotencyKey(nextLink, text, TtsJobClient.VOICE);
        AudioCacheManager.CacheSnapshot cachedSnapshot = cacheManager.snapshot(key);

        if (generation.get() != gen) return;

        CompletableFuture<AudioCacheManager.CacheSnapshot> lookup = cachedSnapshot != null
                ? ttsClient.revalidateCachedAudioWithSnapshot(
                        nextLink, cachedSnapshot, false, null)
                : ttsClient.fetchPrerenderedAudioWithSnapshot(text, nextLink);
        synchronized (this) {
            if (generation.get() != gen) {
                lookup.cancel(true);
                return;
            }
            activeLookupFuture = lookup;
        }

        try {
            AudioCacheManager.CacheSnapshot confirmedSnapshot = lookup.get();
            if (generation.get() == gen && confirmedSnapshot != null) {
                JeanniusLogger.log(TAG, "Prefetch N+1 complete: " + nextLink);
                if (onCandidate != null && sourceChapterUrl != null
                        && !sourceChapterUrl.isEmpty()
                        && cacheManager.isCurrent(confirmedSnapshot)) {
                    NextChapterCandidate candidate = new NextChapterCandidate(
                            sourceChapterUrl, nextLink, key, confirmedSnapshot,
                            response.getTitleAndHost(), response.chapterTitle,
                            response.prev, response.next, notificationTitle, nextLink,
                            replayCopyId);
                    onCandidate.accept(candidate);
                }
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (!(cause instanceof TtsJobClient.TtsNotReadyException)) {
                JeanniusLogger.log(TAG, "Existing audio unavailable: " + cause.getMessage());
            }
        } finally {
            synchronized (this) {
                if (activeLookupFuture == lookup) {
                    activeLookupFuture = null;
                }
            }
        }
    }

    public void cancelPrefetch() {
        generation.incrementAndGet();
        Future<?> f = activeFuture;
        synchronized (this) {
            CompletableFuture<AudioCacheManager.CacheSnapshot> lookup = activeLookupFuture;
            activeLookupFuture = null;
            if (lookup != null) {
                lookup.cancel(true);
            }
        }
        if (f != null) {
            f.cancel(true);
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
