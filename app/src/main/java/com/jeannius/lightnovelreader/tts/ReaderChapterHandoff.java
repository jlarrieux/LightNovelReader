package com.jeannius.lightnovelreader.tts;

/** Tracks which reader load owns a candidate and one candidate awaiting service binding. */
public final class ReaderChapterHandoff {
    private long generation;
    private String sourceChapterUrl;
    private String nextChapterUrl;
    private PendingCandidate pendingCandidate;

    public synchronized long beginLoad(String sourceUrl) {
        generation++;
        sourceChapterUrl = sourceUrl;
        nextChapterUrl = null;
        pendingCandidate = null;
        return generation;
    }

    public synchronized boolean isCurrentLoad(long loadGeneration, String sourceUrl) {
        return matchesSource(loadGeneration, sourceUrl);
    }

    public synchronized boolean setNextChapter(long loadGeneration, String sourceUrl,
                                               String nextUrl) {
        if (!matchesSource(loadGeneration, sourceUrl)) return false;
        nextChapterUrl = nextUrl;
        if (pendingCandidate != null
                && !matchesPair(loadGeneration, sourceUrl,
                        pendingCandidate.candidate.chapterUrl)) {
            pendingCandidate = null;
        }
        return true;
    }

    public synchronized boolean isCurrent(long loadGeneration, String sourceUrl,
                                          String nextUrl) {
        return matchesPair(loadGeneration, sourceUrl, nextUrl);
    }

    public synchronized boolean acceptCandidate(long loadGeneration,
                                                NextChapterCandidate candidate) {
        if (candidate == null || !matchesPair(loadGeneration, candidate.sourceChapterUrl,
                candidate.chapterUrl)) {
            return false;
        }
        pendingCandidate = new PendingCandidate(loadGeneration, candidate);
        return true;
    }

    public synchronized NextChapterCandidate pendingCandidate() {
        if (pendingCandidate == null) return null;
        NextChapterCandidate candidate = pendingCandidate.candidate;
        if (!matchesPair(pendingCandidate.generation, candidate.sourceChapterUrl,
                candidate.chapterUrl)) {
            pendingCandidate = null;
            return null;
        }
        return candidate;
    }

    public synchronized long pendingGeneration() {
        return pendingCandidate == null ? -1 : pendingCandidate.generation;
    }

    public synchronized void completeDelivery(NextChapterCandidate candidate) {
        if (pendingCandidate != null && pendingCandidate.candidate == candidate) {
            pendingCandidate = null;
        }
    }

    public synchronized void discardPending() {
        pendingCandidate = null;
    }

    public synchronized void invalidate() {
        generation++;
        sourceChapterUrl = null;
        nextChapterUrl = null;
        pendingCandidate = null;
    }

    private boolean matchesSource(long loadGeneration, String sourceUrl) {
        return generation == loadGeneration && same(sourceChapterUrl, sourceUrl);
    }

    private boolean matchesPair(long loadGeneration, String sourceUrl, String nextUrl) {
        return matchesSource(loadGeneration, sourceUrl) && same(nextChapterUrl, nextUrl);
    }

    private static boolean same(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private static final class PendingCandidate {
        final long generation;
        final NextChapterCandidate candidate;

        PendingCandidate(long generation, NextChapterCandidate candidate) {
            this.generation = generation;
            this.candidate = candidate;
        }
    }
}
