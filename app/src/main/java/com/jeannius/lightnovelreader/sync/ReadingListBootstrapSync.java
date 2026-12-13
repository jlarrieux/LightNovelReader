package com.jeannius.lightnovelreader.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.model.Novel;
import com.jeannius.lightnovelreader.tts.TtsServerConfig;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ReadingListBootstrapSync {
    private static final String TAG = "ReadingListBootstrap";
    private static final String PREFS_NAME = "tts_config";
    private static final String KEY_SEEDED = "seeded_novel_urls_v1";
    private static final String KEY_SEEDED_BASE_URL = "seeded_novel_urls_v1_base_url";

    private static final AtomicBoolean bootstrapStarted = new AtomicBoolean(false);
    private static final Object SEEDED_SET_LOCK = new Object();

    @Nullable
    private static ReadingPositionSyncClient testClient;
    @Nullable
    private static NovelSource testNovelSource;
    @Nullable
    private static String testBaseUrl;
    @Nullable
    private static SharedPreferences testPrefs;
    private static boolean runInlineForTest = false;
    private static Logger logger = new AndroidLogger();

    interface NovelSource {
        List<Novel> getReadingNovels();
    }

    interface Logger {
        void d(String msg);
        void i(String msg);
        void w(String msg);
        void w(String msg, Throwable t);
        void e(String msg, Throwable t);
    }

    private static final class AndroidLogger implements Logger {
        @Override public void d(String msg) { Log.d(TAG, msg); }
        @Override public void i(String msg) { Log.i(TAG, msg); }
        @Override public void w(String msg) { Log.w(TAG, msg); }
        @Override public void w(String msg, Throwable t) { Log.w(TAG, msg, t); }
        @Override public void e(String msg, Throwable t) { Log.e(TAG, msg, t); }
    }

    private static final class PendingSync {
        final String novelUrl;
        Novel novel;
        String chapterUrl;

        PendingSync(String novelUrl, Novel novel, String chapterUrl) {
            this.novelUrl = novelUrl;
            this.novel = novel;
            this.chapterUrl = chapterUrl;
        }

        void selectIfMoreRecentlyRead(Novel candidate, String candidateChapterUrl) {
            if (candidate.getLastReadDate() > novel.getLastReadDate()) {
                novel = candidate;
                chapterUrl = candidateChapterUrl;
            }
        }
    }

    private ReadingListBootstrapSync() {}

    public static void run(@NonNull Context context) {
        if (!bootstrapStarted.compareAndSet(false, true)) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        if (runInlineForTest) {
            bootstrapThreadBody(appContext);
            return;
        }
        Thread thread = new Thread(() -> bootstrapThreadBody(appContext), "ReadingListBootstrap");
        thread.setDaemon(true);
        thread.start();
    }

    private static void bootstrapThreadBody(@NonNull Context appContext) {
        try {
            String baseUrl = testBaseUrl != null
                    ? testBaseUrl
                    : TtsServerConfig.getInstance(appContext).getBaseUrl();
            if (baseUrl == null || baseUrl.trim().isEmpty()) {
                logger.w("ReadingListBootstrap: skipped no-base-url");
                return;
            }

            SharedPreferences prefs = getPrefs(appContext);
            String storedBaseUrl = prefs.getString(KEY_SEEDED_BASE_URL, null);
            if (!java.util.Objects.equals(storedBaseUrl, baseUrl)) {
                logger.i("ReadingListBootstrap: seeded-set baseUrl changed from=" + storedBaseUrl
                        + " to=" + baseUrl + " — invalidating");
                synchronized (SEEDED_SET_LOCK) {
                    prefs.edit()
                            .putStringSet(KEY_SEEDED, Collections.emptySet())
                            .putString(KEY_SEEDED_BASE_URL, baseUrl)
                            .apply();
                }
            }
            Set<String> seeded;
            synchronized (SEEDED_SET_LOCK) {
                seeded = new HashSet<>(prefs.getStringSet(KEY_SEEDED, Collections.emptySet()));
            }

            List<Novel> readingNovels;
            if (testNovelSource != null) {
                readingNovels = testNovelSource.getReadingNovels();
            } else {
                NovelDatabaseHelper dbHelper = new NovelDatabaseHelper(appContext);
                readingNovels = dbHelper.getNovelsByStatus(Novel.Status.READING);
            }

            List<PendingSync> pending = new ArrayList<>();
            Map<String, PendingSync> pendingRoyalRoad = new HashMap<>();
            Set<String> alreadySeededRoyalRoad = new HashSet<>();
            Set<Novel> pendingIndependentRows = new LinkedHashSet<>();
            int alreadyCount = 0;
            for (Novel novel : readingNovels) {
                if (novel == null || novel.isReplayCopy()) {
                    continue;
                }
                if (novel.getStatus() != Novel.Status.READING) {
                    continue;
                }
                String chapterUrl = resolveChapterUrl(novel);
                if (chapterUrl == null) {
                    logger.w("ReadingListBootstrap: skipped novel id=" + novel.getId()
                            + " reason=no-valid-chapter-url");
                    continue;
                }
                String novelUrl = NovelUrlExtractor.extractRecognizedRoyalRoadNovelUrl(chapterUrl);
                if (novelUrl != null) {
                    if (seeded.contains(novelUrl)) {
                        if (alreadySeededRoyalRoad.add(novelUrl)) {
                            alreadyCount++;
                        }
                        continue;
                    }
                    PendingSync existing = pendingRoyalRoad.get(novelUrl);
                    if (existing != null) {
                        existing.selectIfMoreRecentlyRead(novel, chapterUrl);
                        continue;
                    }
                    PendingSync dispatch = new PendingSync(novelUrl, novel, chapterUrl);
                    pending.add(dispatch);
                    pendingRoyalRoad.put(novelUrl, dispatch);
                    continue;
                }

                novelUrl = NovelUrlExtractor.extractNovelBaseUrl(chapterUrl);
                if (seeded.contains(novelUrl)) {
                    alreadyCount++;
                } else if (pendingIndependentRows.add(novel)) {
                    pending.add(new PendingSync(novelUrl, novel, chapterUrl));
                }
            }

            logger.i("ReadingListBootstrap: run pending=" + pending.size()
                    + " already=" + alreadyCount + " baseUrl=" + baseUrl);

            ReadingPositionSyncClient syncClient = testClient != null
                    ? testClient
                    : new ReadingPositionSyncClient(appContext, baseUrl);

            int dispatched = 0;
            for (PendingSync item : pending) {
                Novel novel = item.novel;
                String title = novel.getTitle();
                try {
                    ReadingPositionSyncClient.SyncCallback callback =
                            buildCallback(appContext, item.novelUrl);
                    syncClient.syncPosition(
                            item.novelUrl, title, item.chapterUrl, null, null, callback);
                    dispatched++;
                } catch (Throwable t) {
                    logger.w("ReadingListBootstrap: skipped novel title=" + title
                            + " reason=" + t.getClass().getSimpleName(), t);
                }
            }

            logger.i("ReadingListBootstrap: done dispatched=" + dispatched);
        } catch (Throwable t) {
            logger.e("ReadingListBootstrap: aborted before enqueue", t);
        }
    }

    @Nullable
    private static String resolveChapterUrl(@NonNull Novel novel) {
        String current = null;
        try {
            current = novel.getCurrentChapter();
        } catch (Exception ignored) {
            // A failed currentChapter accessor makes only this candidate invalid.
        }
        String validCurrent = validateChapterUrl(current);
        if (validCurrent != null) {
            return validCurrent;
        }

        String url = null;
        try {
            url = novel.getUrl();
        } catch (Exception ignored) {
            // A failed url accessor makes only this candidate invalid.
        }
        return validateChapterUrl(url);
    }

    @Nullable
    private static String validateChapterUrl(@Nullable String candidate) {
        if (candidate == null) {
            return null;
        }
        String trimmed = candidate.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            URL parsed = new URL(trimmed);
            String protocol = parsed.getProtocol();
            String host = parsed.getHost();
            if (("http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol))
                    && host != null && !host.isEmpty()) {
                return trimmed;
            }
        } catch (Exception ignored) {
            // Parser and URL accessor failures make this candidate invalid.
        }
        return null;
    }

    private static ReadingPositionSyncClient.SyncCallback buildCallback(
            @NonNull Context appContext, @NonNull String novelUrl) {
        return (url, success, httpCode, error) -> {
            try {
                if (success) {
                    SharedPreferences prefs = getPrefs(appContext);
                    synchronized (SEEDED_SET_LOCK) {
                        Set<String> current = new HashSet<>(
                                prefs.getStringSet(KEY_SEEDED, Collections.emptySet()));
                        current.add(url);
                        prefs.edit().putStringSet(KEY_SEEDED, current).apply();
                    }
                    logger.d("ReadingListBootstrap: seeded novel=" + url);
                } else {
                    if (error != null) {
                        logger.w("ReadingListBootstrap: failed novel=" + url + " httpCode=" + httpCode, error);
                    } else {
                        logger.w("ReadingListBootstrap: failed novel=" + url + " httpCode=" + httpCode);
                    }
                }
            } catch (Throwable t) {
                logger.w("ReadingListBootstrap: callback error novel=" + url, t);
            }
        };
    }

    @VisibleForTesting
    static void setSyncClientForTest(@Nullable ReadingPositionSyncClient client) {
        testClient = client;
    }

    @VisibleForTesting
    static void setNovelSourceForTest(@Nullable NovelSource source) {
        testNovelSource = source;
    }

    @VisibleForTesting
    static void setBaseUrlForTest(@Nullable String baseUrl) {
        testBaseUrl = baseUrl;
    }

    @VisibleForTesting
    static void setPrefsForTest(@Nullable SharedPreferences prefs) {
        testPrefs = prefs;
    }

    @VisibleForTesting
    static void setLoggerForTest(@Nullable Logger l) {
        logger = l != null ? l : new AndroidLogger();
    }

    private static SharedPreferences getPrefs(@NonNull Context appContext) {
        return testPrefs != null
                ? testPrefs
                : appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @VisibleForTesting
    static void setRunInlineForTest(boolean inline) {
        runInlineForTest = inline;
    }

    @VisibleForTesting
    static void resetForTest() {
        bootstrapStarted.set(false);
        testClient = null;
        testNovelSource = null;
        testBaseUrl = null;
        testPrefs = null;
        runInlineForTest = false;
        logger = new AndroidLogger();
    }
}
