package com.jeannius.lightnovelreader.reader;

import com.jeannius.lightnovelreader.sync.ReaderPositionRestorePolicy;

/** Android-free reader identity and copy-session decisions. */
public final class ReaderSession {
    private final boolean replayCopySession;
    private final long replayCopyId;

    private ReaderSession(boolean replayCopySession, long replayCopyId) {
        this.replayCopySession = replayCopySession;
        this.replayCopyId = replayCopyId;
    }

    public static ReaderSession canonical() {
        return new ReaderSession(false, 0L);
    }

    public static ReaderSession replayCopy(long replayCopyId) {
        return new ReaderSession(true, replayCopyId);
    }

    public static boolean hasReplayCopyId(long replayCopyId) {
        return replayCopyId > 0;
    }

    public boolean isReplayCopySession() {
        return replayCopySession;
    }

    public long getReplayCopyId() {
        return replayCopyId;
    }

    public boolean shouldRestoreReplayRow(long rowId) {
        return replayCopySession && replayCopyId > 0 && replayCopyId == rowId;
    }

    public boolean shouldUseReplayRowForRestore(String restoredUrl, String replayRowUrl,
                                                 long restoredRowId, long replayRowId,
                                                 long restoredLastReadDate,
                                                 long replayLastReadDate) {
        return shouldRestoreReplayRow(replayRowId)
                && ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, restoredUrl, replayRowUrl, restoredRowId, replayRowId,
                restoredLastReadDate, replayLastReadDate);
    }

    public boolean shouldUseRestoredReplayPosition(String restoredUrl, String replayRowUrl,
                                                    long restoredRowId, long replayRowId,
                                                    long restoredLastReadDate,
                                                    long replayLastReadDate) {
        boolean replayRowIsNewer = shouldUseReplayRowForRestore(restoredUrl, replayRowUrl,
                restoredRowId, replayRowId, restoredLastReadDate, replayLastReadDate);
        return shouldRestoreReplayRow(replayRowId) && !replayRowIsNewer
                && restoredRowId == replayCopyId
                && restoredLastReadDate > replayLastReadDate;
    }

    public String selectInitialUrl(String currentUrl, String rememberedStartUrl) {
        if (!replayCopySession || !isBlank(currentUrl)) return currentUrl;
        return rememberedStartUrl;
    }

    public boolean shouldLoadCopyAfterCandidateClear(boolean serviceBound,
                                                     boolean candidateClearPending) {
        return replayCopySession && serviceBound && !candidateClearPending;
    }

    public boolean shouldAcceptPrefetchedCandidate(long candidateReplayCopyId) {
        return candidateReplayCopyId == replayCopyId;
    }

    public boolean shouldDeliverPrefetchedCandidate(boolean serviceBound,
                                                   long candidateReplayCopyId,
                                                   Long playingReplayCopyId) {
        return serviceBound && shouldAcceptPrefetchedCandidate(candidateReplayCopyId)
                && playingReplayCopyId != null
                && playingReplayCopyId == candidateReplayCopyId;
    }

    public boolean shouldSaveCanonicalPosition() {
        return !replayCopySession;
    }

    public boolean shouldSaveCopyPosition(boolean chapterHasContent) {
        return replayCopySession && chapterHasContent;
    }

    public boolean shouldRestoreCanonicalNotes() {
        return !replayCopySession;
    }

    public boolean shouldStartManualPlayback(boolean hasChapterContent) {
        return hasChapterContent;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isEmpty();
    }
}
