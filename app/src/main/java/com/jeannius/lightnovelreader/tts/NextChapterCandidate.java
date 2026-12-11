package com.jeannius.lightnovelreader.tts;

/** A prefetched chapter tied to the exact cached audio revision that was confirmed. */
public final class NextChapterCandidate {
    public final String sourceChapterUrl;
    public final String chapterUrl;
    public final String cacheKey;
    public final AudioCacheManager.CacheSnapshot cacheSnapshot;
    public final String parsedTitleAndHost;
    public final String chapterTitle;
    public final String previousNeighborUrl;
    public final String nextNeighborUrl;
    public final String notificationTitle;
    public final String notificationText;

    public NextChapterCandidate(String sourceChapterUrl, String chapterUrl, String cacheKey,
                                AudioCacheManager.CacheSnapshot cacheSnapshot,
                                String parsedTitleAndHost, String chapterTitle,
                                String previousNeighborUrl, String nextNeighborUrl,
                                String notificationTitle, String notificationText) {
        if (isBlank(sourceChapterUrl) || isBlank(chapterUrl) || isBlank(cacheKey)
                || cacheSnapshot == null || !cacheKey.equals(cacheSnapshot.key)) {
            throw new IllegalArgumentException("candidate requires matching chapter and cache data");
        }
        this.sourceChapterUrl = sourceChapterUrl;
        this.chapterUrl = chapterUrl;
        this.cacheKey = cacheKey;
        this.cacheSnapshot = cacheSnapshot;
        this.parsedTitleAndHost = parsedTitleAndHost;
        this.chapterTitle = chapterTitle;
        this.previousNeighborUrl = previousNeighborUrl;
        this.nextNeighborUrl = nextNeighborUrl;
        this.notificationTitle = notificationTitle;
        this.notificationText = notificationText;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isEmpty();
    }
}
