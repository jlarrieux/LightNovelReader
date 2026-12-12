package com.jeannius.lightnovelreader.sync;

import static com.jeannius.lightnovelreader.SaverLoaderUtils.loadNovelMapFromLocal;
import static com.jeannius.lightnovelreader.SaverLoaderUtils.saveLocally;

import android.app.Activity;
import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.model.Novel;
import com.jeannius.lightnovelreader.tts.TtsServerConfig;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;

import java.util.Map;

/** Writes the app's existing local and server reading-position records. */
public final class ReadingPositionRepository {
    private static final String TAG = "ReadingPositionRepository";
    private static final String CURRENT_LINK_FILE_NAME = "currentLinkFileName";
    private static final String NEXT_LINK_FILE_NAME = "nextLinkFileName";
    private static final String PREVIOUS_LINK_FILE_NAME = "previousLinkFileName";
    private static final String NOVEL_MAP_FILE_NAME = "novelMapFileName";

    private static ReadingPositionRepository instance;

    private final Context appContext;
    private final NovelDatabaseHelper databaseHelper;
    private ReadingPositionSyncClient syncClient;
    private String syncClientBaseUrl;

    private ReadingPositionRepository(@NonNull Context context) {
        appContext = context.getApplicationContext();
        databaseHelper = NovelDatabaseHelper.getInstance(appContext);
    }

    @NonNull
    public static synchronized ReadingPositionRepository getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new ReadingPositionRepository(context);
        }
        return instance;
    }

    /** Saves a loaded or actually-playing chapter without requiring an Activity. */
    @Nullable
    public synchronized Novel saveReadingPosition(@NonNull String chapterUrl,
                                                  @Nullable String titleAndHost,
                                                  @Nullable String previousLink,
                                                  @Nullable String nextLink,
                                                  @Nullable Activity backupPromptActivity) {
        if (chapterUrl.isEmpty()) return null;

        try {
            saveLocally(chapterUrl, CURRENT_LINK_FILE_NAME, appContext);
            saveIfPresent(previousLink, PREVIOUS_LINK_FILE_NAME);
            saveIfPresent(nextLink, NEXT_LINK_FILE_NAME);
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to save local reading position — "
                    + error.getClass().getSimpleName());
        }

        if (isBlank(titleAndHost)) return null;

        Novel novel = null;
        try {
            Map<String, String> novelMap = loadNovelMapFromLocal(NOVEL_MAP_FILE_NAME, appContext);
            novelMap.put(titleAndHost, chapterUrl);
            saveLocally(novelMap, NOVEL_MAP_FILE_NAME, appContext);

            novel = databaseHelper.getNovelByTitle(titleAndHost);
            if (novel == null) novel = new Novel(titleAndHost, chapterUrl);
            novel.setUrl(chapterUrl);
            novel.setLastReadDate(System.currentTimeMillis());

            String chapter = extractChapterFromTitle(titleAndHost);
            if (chapter != null) novel.setCurrentChapter(chapter);
            databaseHelper.insertOrUpdateNovel(novel);
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to save novel reading position — "
                    + error.getClass().getSimpleName());
            novel = null;
        }

        if (novel != null) {
            try {
                CloudBackupManager.getInstance(appContext)
                        .backupToCloudIfSignedIn(databaseHelper, backupPromptActivity);
            } catch (RuntimeException error) {
                Log.w(TAG, "Unable to start reading-position backup — "
                        + error.getClass().getSimpleName());
            }
        }

        try {
            syncClient().syncPosition(
                    NovelUrlExtractor.extractNovelBaseUrl(chapterUrl), titleAndHost, chapterUrl,
                    nullableLink(previousLink), nullableLink(nextLink));
        } catch (RuntimeException error) {
            Log.w(TAG, "Unable to start reading-position sync — "
                    + error.getClass().getSimpleName());
        }
        return novel;
    }

    private ReadingPositionSyncClient syncClient() {
        String baseUrl = TtsServerConfig.getInstance(appContext).getBaseUrl();
        if (syncClient == null || !baseUrl.equals(syncClientBaseUrl)) {
            syncClient = new ReadingPositionSyncClient(appContext, baseUrl);
            syncClientBaseUrl = baseUrl;
        }
        return syncClient;
    }

    private void saveIfPresent(@Nullable String link, @NonNull String fileName) {
        if (link != null && !link.isEmpty()) saveLocally(link, fileName, appContext);
    }

    @Nullable
    private static String nullableLink(@Nullable String link) {
        return link == null || link.isEmpty() ? null : link;
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isEmpty();
    }

    @Nullable
    private static String extractChapterFromTitle(@NonNull String title) {
        String lowerTitle = title.toLowerCase();
        int chapterIndex = lowerTitle.indexOf("chapter");
        if (chapterIndex == -1) chapterIndex = lowerTitle.indexOf("ch.");
        if (chapterIndex == -1) chapterIndex = lowerTitle.indexOf("ch ");
        if (chapterIndex == -1) return null;

        String afterChapter = title.substring(chapterIndex);
        int digitStart = -1;
        for (int i = 0; i < afterChapter.length(); i++) {
            if (Character.isDigit(afterChapter.charAt(i))) {
                digitStart = i;
                break;
            }
        }
        if (digitStart == -1) return null;

        int digitEnd = digitStart;
        while (digitEnd < afterChapter.length()
                && (Character.isDigit(afterChapter.charAt(digitEnd))
                || afterChapter.charAt(digitEnd) == '.'
                || afterChapter.charAt(digitEnd) == '-')) {
            digitEnd++;
        }
        return digitEnd > digitStart
                ? "Chapter " + afterChapter.substring(digitStart, digitEnd) : null;
    }
}
