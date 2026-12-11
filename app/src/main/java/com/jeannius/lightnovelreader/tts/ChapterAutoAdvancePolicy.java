package com.jeannius.lightnovelreader.tts;

/** Keeps natural playback completion separate from an explicit seek to the chapter end. */
public final class ChapterAutoAdvancePolicy {
    private ChapterAutoAdvancePolicy() {
    }

    public static boolean shouldAdvanceOnNaturalEnd(boolean endOfChapterSleep,
                                                    boolean hasCandidate,
                                                    boolean sourceMatches) {
        return !endOfChapterSleep && hasCandidate && sourceMatches;
    }

    public static boolean shouldAdvanceOnForwardSkipToEnd() {
        return false;
    }
}
