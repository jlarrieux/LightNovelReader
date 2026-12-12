package com.jeannius.lightnovelreader.fragments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.jeannius.lightnovelreader.tts.CachedPlaybackCoordinator;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Verifies T3 integration ordering by statically analyzing the ReaderFragment source.
 * The spec requires: prefetch → save/sync → loadNotesForCurrentNovel (notes restoration).
 */
public class ReaderFragmentIntegrationOrderTest {

    @Test
    public void saveReadingPosition_calledAfterPrefetch_andBeforeNotesRestoration() throws IOException {
        Path sourcePath = Paths.get("src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java");
        String source = new String(Files.readAllBytes(sourcePath));

        int prefetchIdx = source.indexOf("prefetcher.prefetch(");
        int saveIdx = source.indexOf("readingPositionRepository.saveReadingPosition(");
        int notesIdx = source.indexOf("loadNotesForCurrentNovel(", saveIdx > 0 ? saveIdx : 0);

        assertTrue("prefetcher.prefetch() should exist in source", prefetchIdx > 0);
        assertTrue("readingPositionRepository.saveReadingPosition() should exist in source", saveIdx > 0);
        assertTrue("loadNotesForCurrentNovel() should exist after position save in source", notesIdx > 0);

        assertTrue("position save must come after prefetch in source order",
                saveIdx > prefetchIdx);
        assertTrue("loadNotesForCurrentNovel must come after position save in source order",
                notesIdx > saveIdx);
    }

    @Test
    public void playNotReadyResultUsesCacheFirstLookupAndSkipsSpinnerAndFallback() throws IOException {
        Path sourcePath = Paths.get("src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java");
        String source = new String(Files.readAllBytes(sourcePath));
        int flowStart = source.indexOf("private void initiateTtsProviderFlow()");
        int flowEnd = source.indexOf("private void startCachedPlayRevalidation(", flowStart);
        assertTrue("play provider flow should exist", flowStart >= 0);
        assertTrue("play provider flow should end before cached revalidation", flowEnd > flowStart);
        String flow = source.substring(flowStart, flowEnd);

        int cacheCheck = flow.indexOf("cacheManager.snapshot(cacheKey)");
        int lookup = flow.indexOf("client.fetchPrerenderedAudio(text, chapterUrl)");
        int cancellation = flow.indexOf("cause instanceof CancellationException");
        int notReady = flow.indexOf("cause instanceof TtsJobClient.TtsNotReadyException");
        int notReadyMessage = flow.indexOf("toastUser(\"not ready yet\")", notReady);
        int fallback = flow.indexOf("ttsProviderManager.suggestFallback(");

        assertTrue("cached Play audio must be checked before any remote lookup", cacheCheck >= 0);
        assertTrue("Play must use only the pre-render lookup", lookup > cacheCheck);
        assertTrue("cancellation must not be turned into a provider prompt", cancellation > lookup);
        assertTrue("typed not-ready must be handled", notReady > lookup);
        assertTrue("not-ready must show the exact plain message", notReadyMessage > notReady);
        assertTrue("unexpected errors retain fallback behavior", fallback > notReadyMessage);
        assertFalse("Play not-ready handling must not show queue status", flow.contains("Queued for when online"));
        assertFalse("Play must not call the old submission flow", flow.contains("submitAndPoll"));
        assertFalse("Play must not show a spinner while looking up audio", flow.contains("View.VISIBLE"));
    }

    @Test
    public void cachedPlayWaitsForPlaybackServiceBinding() throws IOException {
        Path sourcePath = Paths.get("src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java");
        String source = new String(Files.readAllBytes(sourcePath));

        int flowStart = source.indexOf("private void initiateTtsProviderFlow()");
        int flowEnd = source.indexOf("private void updateTtsStatusDisplay(", flowStart);
        assertTrue("play provider flow should exist", flowStart >= 0);
        assertTrue("play provider flow should end before queue status rendering", flowEnd > flowStart);
        String flow = source.substring(flowStart, flowEnd);
        int cacheHit = flow.indexOf("if (cachedSnapshot != null)");
        int deferredPlay = flow.indexOf("startCachedPlayRevalidation(", cacheHit);

        assertTrue("cached Play should start revalidation before service playback", deferredPlay > cacheHit);

        int connectedStart = source.indexOf("public void onServiceConnected(");
        int disconnectedStart = source.indexOf("public void onServiceDisconnected(", connectedStart);
        assertTrue("service connection callback should exist", connectedStart >= 0);
        assertTrue("service disconnection callback should follow connection callback",
                disconnectedStart > connectedStart);
        String connectedCallback = source.substring(connectedStart, disconnectedStart);
        assertTrue("pending playback should run after the service is connected",
                connectedCallback.indexOf("playPendingAudioWhenServiceConnected()")
                        > connectedCallback.indexOf("restorePlaybackUI()"));

        int helperStart = source.indexOf("private void playOrDeferUntilServiceBound(");
        int pendingHelperStart = source.indexOf("private void playPendingAudioWhenServiceConnected(", helperStart);
        int nextMethodStart = source.indexOf("private boolean isCurrentPlaybackRequest(", pendingHelperStart);
        assertTrue("service-bound playback helpers should exist", helperStart >= 0
                && pendingHelperStart > helperStart && nextMethodStart > pendingHelperStart);
        String helpers = source.substring(helperStart, nextMethodStart);
        assertTrue("deferred playback should retain the chapter URL",
                helpers.contains("pendingPlaybackChapterUrl = chapterUrl"));
        assertTrue("deferred playback should retain the cache key",
                helpers.contains("pendingPlaybackCacheKey = cacheKey"));
        assertTrue("pending playback should clear its state before starting",
                helpers.indexOf("pendingPlaybackChapterUrl = null")
                        > helpers.indexOf("String cacheKey = pendingPlaybackCacheKey"));
        assertTrue("pending playback should use the normal playback path",
                helpers.contains("checkNotificationPermissionAndPlay(chapterUrl, cacheKey)"));
    }

    @Test
    public void cachedPlayWaitsForRevalidationBeforeStartingPlayback() throws IOException {
        String source = readReaderSource();
        int start = source.indexOf("private void startCachedPlayRevalidation(");
        int end = source.indexOf("private void cancelCachedPlayCheck(", start);
        assertTrue(start >= 0 && end > start);
        String method = source.substring(start, end);
        int request = method.indexOf("client.revalidateCachedAudio(");
        int completion = method.indexOf("future.whenCompleteAsync(", request);
        int install = method.indexOf("CachedPlaybackCoordinator.installFromStart(", completion);
        int play = method.indexOf("playOrDeferUntilServiceBound(", install);

        assertTrue("cached playback must start the shared revalidation", request >= 0);
        assertTrue("playback waits for the revalidation result", completion > request);
        assertTrue("the selected result is installed only after revalidation", install > completion);
        assertTrue("the normal service play path follows file selection", play > install);
    }

    @Test
    public void checkingIndicatorKeepsChapterAndNavigationUsable() throws IOException {
        String source = readReaderSource();
        String layout = new String(Files.readAllBytes(
                Paths.get("src/main/res/layout/fragment_reader.xml")));
        int start = source.indexOf("private void startCachedPlayRevalidation(");
        int end = source.indexOf("private void cancelCachedPlayCheck(", start);
        String method = source.substring(start, end);
        assertTrue(method.contains("loadingText.setText(\"Checking cached audio...\")"));
        assertTrue(method.contains("loadingLayout.setVisibility(View.VISIBLE)"));
        assertFalse("checking must not hide the chapter text", method.contains("fullTextEditText.setVisibility"));
        assertTrue("chapter text remains in the reader layout", layout.contains("@+id/fullText"));
        assertTrue("navigation controls stay outside the loading indicator",
                layout.indexOf("@+id/next") < layout.indexOf("@+id/loading_layout"));

        String next = methodBody(source, "private void executeNext()", "private void executePrevious()");
        String previous = methodBody(source, "private void executePrevious()", "private boolean isValidURL(");
        assertTrue(next.contains("cancelCachedPlayCheck()"));
        assertTrue(previous.contains("cancelCachedPlayCheck()"));
    }

    @Test
    public void staleCompletionCannotStartPlaybackOrHideNewerIndicator() throws IOException {
        String source = readReaderSource();
        int start = source.indexOf("private void startCachedPlayRevalidation(");
        int end = source.indexOf("private void cancelCachedPlayCheck(", start);
        String method = source.substring(start, end);
        int ownershipGuard = method.indexOf("!cachedPlaybackCoordinator.isCurrent(request)");
        int finish = method.indexOf("cachedPlaybackCoordinator.finish(request)");
        int hide = method.indexOf("loadingLayout.setVisibility(View.GONE)", finish);
        int install = method.indexOf("CachedPlaybackCoordinator.installFromStart(", finish);
        assertTrue(ownershipGuard >= 0);
        assertTrue("stale completion is rejected before clearing request ownership",
                ownershipGuard < finish);
        assertTrue("only the owned request hides the indicator", hide > finish);
        assertTrue("only the owned request installs playback", install > finish);

        CachedPlaybackCoordinator coordinator = new CachedPlaybackCoordinator();
        CachedPlaybackCoordinator.Request old = coordinator.begin("chapter-1", "key-1");
        CachedPlaybackCoordinator.Request current = coordinator.begin("chapter-2", "key-2");
        assertFalse(coordinator.isCurrent(old));
        assertFalse(coordinator.finish(old));
        assertTrue(coordinator.isCurrent(current));
        assertTrue(coordinator.finish(current));
    }

    @Test
    public void cancellingPendingCachedPlayHidesItsOwnedIndicator() throws IOException {
        String source = readReaderSource();
        String cancel = methodBody(source, "private void cancelCachedPlayCheck()",
                "private void updateTtsStatusDisplay(");
        int invalidation = cancel.indexOf(
                "boolean ownsCheckingIndicator = cachedPlaybackCoordinator.invalidate()");
        int cancelFuture = cancel.indexOf("future.cancel(true)");
        int ownedHide = cancel.indexOf("if (ownsCheckingIndicator && loadingLayout != null)");
        assertTrue(invalidation >= 0);
        assertTrue(cancelFuture > invalidation);
        assertTrue("cancellation hides only the indicator owned by the active request",
                ownedHide > cancelFuture);
        assertTrue(cancel.substring(ownedHide).contains("loadingLayout.setVisibility(View.GONE)"));

        CachedPlaybackCoordinator coordinator = new CachedPlaybackCoordinator();
        CachedPlaybackCoordinator.Request pending = coordinator.begin("chapter-1", "key-1");
        assertTrue(coordinator.invalidate());
        assertFalse(coordinator.isCurrent(pending));
        assertFalse("a second cancellation cannot hide a different indicator",
                coordinator.invalidate());

        String next = methodBody(source, "private void executeNext()",
                "private void executePrevious()");
        String previous = methodBody(source, "private void executePrevious()",
                "private boolean isValidURL(");
        assertTrue(next.indexOf("cancelCachedPlayCheck()") < next.indexOf("if (nextLink == null"));
        assertTrue(previous.indexOf("cancelCachedPlayCheck()")
                < previous.indexOf("if (previousLink == null"));
    }

    @Test
    public void restoredPositionLoadsOnceAndFallsBackWithoutRetry() throws IOException {
        String source = readReaderSource();
        String reconciliation = methodBody(source,
                "private void reconcileSavedPositionIfNewer()",
                "private ReaderRestorationSnapshot captureRestorationSnapshot()");
        int attemptGuard = reconciliation.indexOf("savedPositionReconciliationAttempted = true");
        int load = reconciliation.indexOf("loadNovelContent(restorationFallback);");

        assertTrue(reconciliation.contains(
                "ReaderPositionRestorePolicy.shouldReconcileSavedPosition("));
        assertEquals("a qualifying restoration has one ordinary-load call", 1,
                countOccurrences(reconciliation, "loadNovelContent(restorationFallback);"));
        assertTrue("the one-attempt guard is set before the load",
                attemptGuard >= 0 && load > attemptGuard);

        String contentLoad = methodBody(source,
                "private void loadNovelContent(@Nullable ReaderRestorationSnapshot restorationFallback)",
                "private boolean hasChapterContent(");
        assertEquals("the successful ordinary path saves the position once", 1,
                countOccurrences(contentLoad, "readingPositionRepository.saveReadingPosition("));
        assertTrue(contentLoad.contains("!hasChapterContent(webParserResponse)"));
        assertTrue(contentLoad.contains("Saved-position open failed; restored cached chapter"));
        assertTrue(contentLoad.contains("restoreReaderSnapshot(restorationFallback)"));

        String fallback = methodBody(source, "private void restoreReaderSnapshot(",
                "private static final class ReaderRestorationSnapshot");
        assertTrue(fallback.contains("snapshot.cachedText"));
        assertTrue(fallback.contains("currentLink = snapshot.currentLink"));
        assertTrue(fallback.contains("nextLink = snapshot.nextLink"));
        assertTrue(fallback.contains("previousLink = snapshot.previousLink"));
        assertFalse("fallback restores the cached chapter without starting another load",
                fallback.contains("loadNovelContent("));
    }

    @Test
    public void readerReleasesOnlyItsQueueLeaseAndInvalidatesPrefetchOnContextChanges()
            throws IOException {
        String source = readReaderSource();
        String teardown = methodBody(source, "public void onDestroyView()",
                "public void onDestroy()");
        assertTrue(teardown.contains("prefetcher.shutdown()"));
        assertTrue(teardown.contains("offlineQueueLease.release()"));
        assertFalse("reader teardown must not cancel service-owned client futures",
                teardown.contains("client.cancelAll()"));
        assertFalse("reader teardown must release only its own queue lease",
                teardown.contains("client.shutdownOfflineQueue()"));
        assertFalse("reader teardown must leave active service prefetch intact",
                teardown.contains("playbackService.clearNextChapterCandidate()")
                        || teardown.contains("playbackService.stop()"));

        String navigation = methodBody(source, "private void clearCandidateBeforeExplicitNavigation()",
                "private void invalidateServicePrefetchForContextChange()");
        assertTrue(navigation.contains("prefetcher.cancelPrefetch()"));

        String providerFlow = methodBody(source, "private void initiateTtsProviderFlow()",
                "private long beginInAppPlaybackRequest()");
        assertEquals("both provider choices invalidate stale prefetch context", 2,
                countOccurrences(providerFlow,
                        "invalidateServicePrefetchForProviderSelection();"));
        String invalidation = methodBody(source,
                "private void invalidateServicePrefetchForContextChange()",
                "private void invalidateServicePrefetchForProviderSelection()");
        assertTrue(invalidation.contains("playbackService.clearNextChapterCandidate()"));
        assertTrue(invalidation.contains("clearServiceCandidateOnBind = true"));

        String next = methodBody(source, "private void executeNext()",
                "private void executePrevious()");
        String previous = methodBody(source, "private void executePrevious()",
                "private boolean isValidURL(");
        assertFalse("chapter navigation must not cancel unrelated client futures",
                next.contains("cancelAll()") || previous.contains("cancelAll()"));
        String playbackCancellation = methodBody(source,
                "private void cancelCachedPlayCheck()",
                "private void cancelPlaybackDownload()");
        assertTrue("reader cancellation remains scoped to its own download",
                playbackCancellation.contains("cancelPlaybackDownload()"));
    }

    private static String readReaderSource() throws IOException {
        Path sourcePath = Paths.get("src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java");
        return new String(Files.readAllBytes(sourcePath));
    }

    private static String methodBody(String source, String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        int end = source.indexOf(endMarker, start);
        assertTrue(start >= 0 && end > start);
        return source.substring(start, end);
    }

    private static int countOccurrences(String source, String value) {
        int count = 0;
        int offset = 0;
        while ((offset = source.indexOf(value, offset)) >= 0) {
            count++;
            offset += value.length();
        }
        return count;
    }
}
