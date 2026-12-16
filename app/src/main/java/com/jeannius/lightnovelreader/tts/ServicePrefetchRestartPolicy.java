package com.jeannius.lightnovelreader.tts;

/** Pure decisions for restarting the service-owned direct-next lookup. */
final class ServicePrefetchRestartPolicy {
    private ServicePrefetchRestartPolicy() { }

    static boolean shouldRestart(boolean activeChain, boolean acceptedCandidateCurrent,
                                 boolean endOfChapterSleep, boolean playing,
                                 boolean hasNextLink) {
        return activeChain && !acceptedCandidateCurrent && !endOfChapterSleep
                && playing && hasNextLink;
    }

    static boolean isCurrentGeneration(long callbackGeneration, long currentGeneration) {
        return callbackGeneration == currentGeneration;
    }
}
