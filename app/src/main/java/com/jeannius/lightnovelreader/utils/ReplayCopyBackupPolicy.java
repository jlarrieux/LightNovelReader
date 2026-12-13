package com.jeannius.lightnovelreader.utils;

import com.jeannius.lightnovelreader.model.Novel;

import java.util.ArrayList;
import java.util.List;

/** Pure backup rules for replay-copy rows and legacy replay-label imports. */
public final class ReplayCopyBackupPolicy {
    private static final String REPLAY_LABEL_SUFFIX = " (replay)";

    private ReplayCopyBackupPolicy() { }

    /** Returns canonical rows only, without interpreting a novel's title. */
    public static List<Novel> jsonExportRows(List<Novel> novels) {
        List<Novel> canonicalRows = new ArrayList<>();
        if (novels == null) return canonicalRows;

        for (Novel novel : novels) {
            if (novel != null && !novel.isReplayCopy()) canonicalRows.add(novel);
        }
        return canonicalRows;
    }

    /** A legacy title ending in the exact replay label is ambiguous and must be skipped. */
    public static boolean shouldSkipImportedTitle(String title) {
        return title != null && title.endsWith(REPLAY_LABEL_SUFFIX);
    }

    public static ImportCounts importCounts(int importedCount, int skippedReplayLabelCount) {
        return new ImportCounts(importedCount, skippedReplayLabelCount);
    }

    public static final class ImportCounts {
        private final int importedCount;
        private final int skippedReplayLabelCount;

        private ImportCounts(int importedCount, int skippedReplayLabelCount) {
            this.importedCount = importedCount;
            this.skippedReplayLabelCount = skippedReplayLabelCount;
        }

        public int getImportedCount() {
            return importedCount;
        }

        public int getSkippedReplayLabelCount() {
            return skippedReplayLabelCount;
        }
    }
}
