package com.jeannius.lightnovelreader.sync;

/** Pure decision rule for reconciling a recreated reader with its saved position. */
public final class ReaderPositionRestorePolicy {
    private ReaderPositionRestorePolicy() {}

    public static boolean shouldReconcileSavedPosition(
            boolean restoringSavedInstanceState,
            boolean freshLaunchWithExplicitUrl,
            String restoredUrl,
            String savedPositionUrl,
            long restoredNovelId,
            long savedPositionNovelId,
            long restoredChapterLastReadDate,
            long savedPositionLastReadDate) {
        if (!restoringSavedInstanceState || freshLaunchWithExplicitUrl) return false;
        if (isBlank(restoredUrl) || isBlank(savedPositionUrl)) return false;
        if (restoredUrl.equals(savedPositionUrl)) return false;
        if (restoredNovelId <= 0 || savedPositionNovelId <= 0) return false;
        if (restoredChapterLastReadDate <= 0 || savedPositionLastReadDate <= 0) return false;

        return restoredNovelId == savedPositionNovelId
                && savedPositionLastReadDate > restoredChapterLastReadDate;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
