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
        assertTrue("manual playback source is handed off before the reader owner shuts down",
                teardown.indexOf("handOffManualPlaybackPrefetchSource()")
                        < teardown.indexOf("prefetcher.shutdown()"));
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
        assertTrue(next.contains("clearCandidateBeforeExplicitNavigation();"));
        assertTrue(previous.contains("clearCandidateBeforeExplicitNavigation();"));
        assertFalse("chapter navigation must not cancel unrelated client futures",
                next.contains("cancelAll()") || previous.contains("cancelAll()"));
        String playbackCancellation = methodBody(source,
                "private void cancelCachedPlayCheck()",
                "private void cancelPlaybackDownload()");
        assertTrue("reader cancellation remains scoped to its own download",
                playbackCancellation.contains("cancelPlaybackDownload()"));
    }

    @Test
    public void copyEntryClearsServiceCandidateBeforeLoading() throws IOException {
        String source = readReaderSource();
        String create = methodBody(source, "public void onCreate(@Nullable Bundle savedInstanceState)",
                "public View onCreateView(");
        int identityResolution = create.indexOf("resolveReplayCopyIdentity(savedInstanceState)");
        int repositoryCreation = create.indexOf("ReadingPositionRepository.getInstance(");
        int backupInitialization = create.indexOf("cloudBackupManager.initializeDriveService(");
        assertTrue(identityResolution >= 0 && repositoryCreation > identityResolution);
        assertTrue(backupInitialization > identityResolution);
        assertTrue(create.contains("if (!replayCopySession)"));

        String entry = methodBody(source, "public void onViewCreated(",
                "public void onSaveInstanceState(");
        int handoffInvalidation = entry.indexOf("chapterHandoff.invalidate()");
        int fragmentPrefetchCancellation = entry.indexOf("prefetcher.cancelPrefetch()");
        int binding = entry.indexOf("requestPlaybackServiceBinding()");
        assertTrue(handoffInvalidation >= 0);
        assertTrue(fragmentPrefetchCancellation > handoffInvalidation);
        assertFalse("copy entry relies on the identity acknowledgement before loading",
                entry.contains("invalidateServicePrefetchForContextChange()"));
        assertTrue(binding > fragmentPrefetchCancellation);

        String identity = methodBody(source, "private void resolveReplayCopyIdentity(",
                "private void loadReplayCopyRow(");
        assertTrue(identity.contains("readerSession = ReaderSession.replayCopy(replayCopyId)"));
        assertFalse(identity.contains("clearServiceCandidateOnBind = true"));

        String contentLoad = methodBody(source,
                "private void loadNovelContent(@Nullable ReaderRestorationSnapshot restorationFallback)",
                "private boolean hasChapterContent(");
        int boundCopyInvalidation = contentLoad.indexOf(
                "if (replayCopySession && serviceBound) {");
        int clearAcknowledgementGate = boundCopyInvalidation < 0 ? -1
                : contentLoad.indexOf("if (!replayCopyCandidateCleared) return;",
                        boundCopyInvalidation);
        int loadStart = contentLoad.indexOf("long loadGeneration = chapterHandoff.beginLoad(url);");
        assertTrue("a bound copy reader clears service-owned candidates before starting a new load",
                boundCopyInvalidation >= 0 && boundCopyInvalidation < loadStart);
        assertTrue("copy loading waits for successful service candidate invalidation",
                clearAcknowledgementGate > boundCopyInvalidation
                        && clearAcknowledgementGate < loadStart);
        assertTrue("canonical loads retain their existing independent invalidation path",
                contentLoad.indexOf(
                        "if (!replayCopySession) invalidateServicePrefetchForContextChange();")
                        > loadStart);

        String copyUrlEntry = methodBody(source, "private void setupClickListeners()",
                "private void loadSavedData()");
        assertTrue(copyUrlEntry.contains("if (replayCopySession)"));
        assertTrue(copyUrlEntry.contains("urlEditText.setOnEditorActionListener("));
        assertTrue(copyUrlEntry.contains("clearCandidateBeforeExplicitNavigation()"));

        int connectedStart = source.indexOf("public void onServiceConnected(");
        int disconnectedStart = source.indexOf("public void onServiceDisconnected(", connectedStart);
        String connected = source.substring(connectedStart, disconnectedStart);
        int identityInstall = connected.indexOf("playbackService.bindReaderIdentity(");
        int clearBeforeLoad = connected.indexOf("playbackService.clearNextChapterCandidate()");
        int continueCopy = connected.indexOf("continueReplayCopyAfterCandidateClear()");
        assertTrue(identityInstall >= 0
                && connected.indexOf("readerSession.getReplayCopyId()", identityInstall)
                > identityInstall);
        assertTrue("copy load follows identity acknowledgement", continueCopy > identityInstall);
        assertTrue("an explicit pending context clear precedes copy loading",
                clearBeforeLoad < 0 || continueCopy > clearBeforeLoad);

        String gate = methodBody(source,
                "private void continueReplayCopyAfterCandidateClear()",
                "private void showReplayCopyError(");
        assertTrue(gate.contains("readerSession.shouldLoadCopyAfterCandidateClear("));
        int copyLoadGate = gate.indexOf("readerSession.shouldLoadCopyAfterCandidateClear(");
        int copyLoad = gate.indexOf("loadNovelContent()");
        assertTrue(copyLoadGate >= 0 && copyLoad > copyLoadGate);

        String canonicalEntry = methodBody(source, "public View onCreateView(",
                "public void onViewCreated(");
        assertTrue("canonical URL loads remain independent of service binding",
                canonicalEntry.contains("loadNovelContent()"));
        assertFalse(canonicalEntry.contains("requestPlaybackServiceBinding()"));

        String invalidation = methodBody(source,
                "private void invalidateServicePrefetchForContextChange()",
                "private void invalidateServicePrefetchForProviderSelection()");
        int serviceCandidateClear = invalidation.indexOf(
                "playbackService.clearNextChapterCandidate()");
        assertTrue(invalidation.indexOf("replayCopyCandidateCleared = false")
                < serviceCandidateClear);
        assertTrue(invalidation.indexOf("replayCopyCandidateCleared = true")
                > serviceCandidateClear);
        assertTrue(invalidation.contains("playbackService.clearNextChapterCandidate()"));
        assertFalse("candidate invalidation must not depend on a different chapter URL",
                invalidation.contains("equals("));

        String service = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java")));
        String serviceBinding = methodBody(service, "public boolean bindReaderIdentity(",
                "public Long getPlayingReplayCopyId()");
        assertTrue(serviceBinding.contains("changed || replayCopyId > 0L"));
        assertTrue(serviceBinding.indexOf("clearNextChapterCandidate()")
                < serviceBinding.indexOf("boundReaderReplayCopyId = replayCopyId"));
        String candidateAcceptance = methodBody(service,
                "private boolean acceptNextChapterCandidate(",
                "private boolean matchesPlaybackIdentity(");
        assertTrue(candidateAcceptance.contains("audioCacheManager.isCurrent(candidate.cacheSnapshot)"));
        assertTrue(candidateAcceptance.contains("matchesPlaybackIdentity(candidate, serviceOwned)"));
        assertTrue(candidateAcceptance.contains(
                "!currentChapterUrl.equals(candidate.sourceChapterUrl)"));
        String identityMatch = methodBody(service, "private boolean matchesPlaybackIdentity(",
                "public void clearNextChapterCandidate(");
        assertTrue(identityMatch.contains("playingReplayCopyId != candidate.replayCopyId"));
        assertTrue(identityMatch.contains("boundReaderReplayCopyId != candidate.replayCopyId"));
        assertTrue(identityMatch.contains("return readerIdentityBound || serviceOwned"));
    }

    @Test
    public void copySessionDoesNotTouchSharedPositionFiles() throws IOException {
        String source = readReaderSource();
        String savedData = methodBody(source, "private void loadSavedData()",
                "private void resolveReplayCopyIdentity(");
        int copyBranch = savedData.indexOf("if (replayCopySession)");
        assertTrue(copyBranch >= 0);
        assertTrue(savedData.indexOf("loadFromLocal(CURRENT_LINK_FILE_NAME") > copyBranch);
        assertTrue(savedData.indexOf("loadFromLocal(NEXT_LINK_FILE_NAME") > copyBranch);
        assertTrue(savedData.indexOf("loadFromLocal(PREVIOUS_LINK_FILE_NAME") > copyBranch);

        String reconciliation = methodBody(source,
                "private void reconcileSavedPositionIfNewer()",
                "private ReaderRestorationSnapshot captureRestorationSnapshot()");
        int copyRestoreGuard = reconciliation.indexOf("if (replayCopySession) return");
        int sharedCurrentRead = reconciliation.indexOf("loadFromLocal(CURRENT_LINK_FILE_NAME");
        assertTrue(copyRestoreGuard >= 0 && sharedCurrentRead > copyRestoreGuard);

        String rowRestore = methodBody(source, "private void bindRestoredNovelById(",
                "private void reconcileSavedPositionIfNewer(");
        assertTrue(rowRestore.contains("databaseHelper.getReplayCopyById(novelId)"));
        assertFalse(rowRestore.contains("getNovelByTitle("));
        assertFalse(rowRestore.contains("getNovelByUrl("));

        String copyRestore = methodBody(source, "private void restoreReplayCopyState(",
                "private void continueReplayCopyAfterCandidateClear(");
        assertTrue(copyRestore.contains("STATE_REPLAY_COPY_ID"));
        assertTrue(copyRestore.contains("readerSession.shouldUseRestoredReplayPosition("));
        assertTrue(copyRestore.contains("loadReplayCopyRow()"));

        String contentLoad = methodBody(source,
                "private void loadNovelContent(@Nullable ReaderRestorationSnapshot restorationFallback)",
                "private boolean hasChapterContent(");
        int canonicalGate = contentLoad.indexOf(
                "readerSession.shouldSaveCanonicalPosition()");
        int canonicalSave = contentLoad.indexOf(
                "readingPositionRepository.saveReadingPosition(");
        int readerPrefetch = contentLoad.indexOf("prefetcher.prefetch(url, nextLink");
        int copySave = contentLoad.indexOf(
                "else if (readerSession.shouldSaveCopyPosition(chapterHasContent))");
        assertTrue(canonicalGate >= 0 && canonicalSave > canonicalGate);
        assertTrue(readerPrefetch >= 0 && canonicalGate > readerPrefetch);
        assertTrue("copy and canonical reader prefetches carry the session ID",
                contentLoad.contains("readerSession.getReplayCopyId()"));
        assertTrue(copySave > canonicalSave);
        assertFalse(source.contains("ReadingPositionSyncClient"));
        assertFalse(source.contains("novelMapFileName"));
        assertTrue(source.contains("readerContentCacheName()"));

        String repository = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/sync/ReadingPositionRepository.java")));
        assertTrue(repository.contains("currentLinkFileName"));
        assertTrue(repository.contains("previousLinkFileName"));
        assertTrue(repository.contains("nextLinkFileName"));
        assertTrue(repository.contains("novelMapFileName"));

        String notes = methodBody(source, "private void loadNotesForCurrentNovel(",
                "private void savePersonalNotes(");
        assertTrue(notes.contains("if (replayCopySession)"));
        assertTrue(notes.contains("personalNotesEditText.setText(\"\")"));
        String saveNotes = methodBody(source, "private void savePersonalNotes()",
                "private void setupPlaybackControls()");
        int noCopyNotesWrite = saveNotes.indexOf("if (replayCopySession)");
        int notesWrite = saveNotes.indexOf("databaseHelper.updatePersonalNotes(");
        assertTrue(noCopyNotesWrite >= 0 && notesWrite > noCopyNotesWrite);
        String notesUi = methodBody(source, "private void configureCopyNotesUi()",
                "private String readerContentCacheName()");
        assertTrue(notesUi.contains("personalNotesEditText.setText(\"\")"));
        assertTrue(notesUi.contains("personalNotesEditText.setEnabled(false)"));
        assertTrue(notesUi.contains("saveNotesButton.setVisibility(View.GONE)"));

        String copyError = methodBody(source, "private void showReplayCopyError(",
                "private void configureCopyNotesUi(");
        assertTrue(copyError.contains("Toast.makeText("));
        assertTrue(copyError.contains("getParentFragmentManager().popBackStack()"));

        String library = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/fragments/NovelListFragment.java")));
        String firstStart = methodBody(library, "private void showReplayStartPrompt(",
                "private void navigateToReplayCopy(");
        String startOver = methodBody(library, "private void resetReplayCopy(",
                "private void openReplayCopy(");
        assertTrue(firstStart.contains("initializeReplayCopyStart("));
        assertTrue(firstStart.contains("getReplayCopyById("));
        assertFalse(firstStart.contains("backupToCloudIfSignedIn("));
        assertFalse(firstStart.contains("ReadingPositionRepository"));
        assertFalse(startOver.contains("backupToCloudIfSignedIn("));
        assertFalse(startOver.contains("ReadingPositionSyncClient"));
        assertTrue(library.contains("setMenuItemVisible(popup, R.id.action_start_over_replay_copy, true)"));

        String adapter = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/adapter/NovelAdapter.java")));
        assertTrue(adapter.contains("replay_copy_choose_start"));
        assertTrue(adapter.contains("replay_copy_remembered_start"));
        assertTrue(adapter.contains("replay_copy_position_and_start"));

        String mainActivity = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/MainActivityWithBottomNav.java")));
        String replayRoute = methodBody(mainActivity, "public void navigateToReplayCopy(",
                "public void navigateToSettings()");
        assertTrue(replayRoute.contains("args.putLong(\"replay_copy_id\", replayCopyId)"));

        String service = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/tts/TtsPlaybackService.java")));
        assertEquals("the service has one position writer", 1,
                countOccurrences(service, "repository.saveReadingPosition("));
        String positionWriter = methodBody(service,
                "protected void onReadingPositionAdvanced(",
                "protected int saveReplayCopyPosition(");
        int copyWriter = positionWriter.indexOf("if (candidate.replayCopyId > 0L)");
        int serviceCopySave = positionWriter.indexOf(
                "saveReplayCopyPosition(candidate.replayCopyId");
        int copyReturn = positionWriter.indexOf("return;", serviceCopySave);
        int canonicalWriter = positionWriter.indexOf("repository.saveReadingPosition(");
        assertTrue(copyWriter >= 0 && serviceCopySave > copyWriter);
        assertTrue(copyReturn > serviceCopySave && canonicalWriter > copyReturn);
        assertFalse(positionWriter.substring(copyWriter, copyReturn)
                .contains("repository.saveReadingPosition("));
        assertTrue(positionWriter.contains("rows == 0"));
        assertTrue(positionWriter.contains("Replay-copy row is missing; position save skipped"));
        String copyPersistence = methodBody(service, "protected int saveReplayCopyPosition(",
                "private void startServicePrefetchAfterAdvance(");
        assertTrue(copyPersistence.contains("NovelDatabaseHelper.getInstance(appContext)"));
        assertTrue(copyPersistence.contains("replayCopyId, chapterUrl, chapterLabel"));
        assertFalse(copyPersistence.contains("repository.saveReadingPosition("));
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
