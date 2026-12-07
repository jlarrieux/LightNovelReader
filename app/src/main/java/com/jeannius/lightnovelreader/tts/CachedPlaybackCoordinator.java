package com.jeannius.lightnovelreader.tts;

import java.io.File;
import java.io.IOException;

/** Android-free ownership and replacement decisions for cached playback. */
public final class CachedPlaybackCoordinator {
    public interface ReleaseOperation {
        void release() throws Exception;
    }

    public interface CacheReplacementOperation {
        AudioCacheManager.ReplacementResult commit() throws IOException;
    }

    public interface PlaybackInstaller {
        void installAndPlay(File file, long startPositionMs);
    }

    public static final class Request {
        public final long generation;
        public final String chapterUrl;
        public final String cacheKey;

        private Request(long generation, String chapterUrl, String cacheKey) {
            this.generation = generation;
            this.chapterUrl = chapterUrl;
            this.cacheKey = cacheKey;
        }
    }

    private long generation;
    private Request activeRequest;

    public synchronized Request begin(String chapterUrl, String cacheKey) {
        activeRequest = new Request(++generation, chapterUrl, cacheKey);
        return activeRequest;
    }

    public synchronized boolean isCurrent(Request request) {
        return request != null && activeRequest == request
                && request.generation == generation;
    }

    public synchronized boolean finish(Request request) {
        if (!isCurrent(request)) return false;
        activeRequest = null;
        return true;
    }

    public synchronized boolean invalidate() {
        boolean hadActiveRequest = activeRequest != null;
        generation++;
        activeRequest = null;
        return hadActiveRequest;
    }

    public static AudioCacheManager.ReplacementResult releaseThenCommit(
            boolean keyIsLoaded, ReleaseOperation release,
            CacheReplacementOperation replacement) throws Exception {
        if (keyIsLoaded && release != null) release.release();
        return replacement.commit();
    }

    public static boolean skipLoadedPrefetchReplacement(boolean playback, boolean keyIsLoaded) {
        return !playback && keyIsLoaded;
    }

    public static void installFromStart(File file, PlaybackInstaller installer) {
        if (file != null && installer != null) installer.installAndPlay(file, 0L);
    }
}
