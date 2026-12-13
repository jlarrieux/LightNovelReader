package com.jeannius.lightnovelreader.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.SharedPreferences;

import com.jeannius.lightnovelreader.model.Novel;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class ReadingListBootstrapSyncTest {

    private Context context;
    private FakePrefs prefs;
    private List<Novel> novels;
    private RecordingClient syncClient;
    private RecordingLogger log;

    @Before
    public void setUp() {
        context = mock(Context.class);
        when(context.getApplicationContext()).thenReturn(context);
        prefs = new FakePrefs();
        novels = new ArrayList<>();
        syncClient = new RecordingClient();
        log = new RecordingLogger();

        ReadingListBootstrapSync.resetForTest();
        ReadingListBootstrapSync.setRunInlineForTest(true);
        ReadingListBootstrapSync.setPrefsForTest(prefs);
        ReadingListBootstrapSync.setNovelSourceForTest(() -> novels);
        ReadingListBootstrapSync.setSyncClientForTest(syncClient);
        ReadingListBootstrapSync.setBaseUrlForTest("http://test.local:8880");
        ReadingListBootstrapSync.setLoggerForTest(log);
        // Default tests are steady-state w.r.t. baseUrl; tests that want to
        // exercise the first-launch or change paths override this.
        prefs.presetString("seeded_novel_urls_v1_base_url", "http://test.local:8880");
    }

    private void reinstallBootstrapHooks() {
        ReadingListBootstrapSync.resetForTest();
        ReadingListBootstrapSync.setRunInlineForTest(true);
        ReadingListBootstrapSync.setPrefsForTest(prefs);
        ReadingListBootstrapSync.setNovelSourceForTest(() -> novels);
        ReadingListBootstrapSync.setSyncClientForTest(syncClient);
        ReadingListBootstrapSync.setBaseUrlForTest("http://test.local:8880");
        ReadingListBootstrapSync.setLoggerForTest(log);
    }

    @After
    public void tearDown() {
        ReadingListBootstrapSync.resetForTest();
    }

    private Novel novel(String title, String currentChapter, Novel.Status status) {
        Novel n = new Novel();
        n.setTitle(title);
        n.setUrl(currentChapter);
        n.setCurrentChapter(currentChapter);
        n.setStatus(status);
        return n;
    }

    @Test
    public void firstInvocationRunsBootstrap() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertTrue(prefs.seeded().contains("https://host/a"));
    }

    @Test
    public void replayCopyIsExcludedBeforeRoyalRoadRowsCoalesce() {
        String canonicalChapter =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/100/chapter-1";
        String replayChapter =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/101/chapter-2";
        Novel canonical = novel("Chrysalis", canonicalChapter, Novel.Status.READING);
        canonical.setId(10L);
        canonical.setLastReadDate(100L);

        Novel replayCopy = novel("Chrysalis (replay)", replayChapter, Novel.Status.READING);
        replayCopy.setId(11L);
        replayCopy.setReplayOfNovelId(10L);
        replayCopy.setLastReadDate(200L);
        novels.add(canonical);
        novels.add(replayCopy);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals("https://www.royalroad.com/fiction/22518/chrysalis",
                syncClient.calls.get(0).novelUrl);
        assertEquals("Chrysalis", syncClient.calls.get(0).novelTitle);
        assertEquals(canonicalChapter, syncClient.calls.get(0).currentChapterUrl);
    }

    @Test
    public void secondInvocationIsRejectedByGuard() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);
        int firstCount = syncClient.calls.size();

        ReadingListBootstrapSync.run(context);
        assertEquals("second run must not fire more syncs", firstCount, syncClient.calls.size());
    }

    @Test
    public void concurrentInvocationRace() throws Exception {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        ReadingListBootstrapSync.setRunInlineForTest(false);
        CountDownLatch gate = new CountDownLatch(1);
        syncClient.beforeSync = () -> {
            try { gate.await(1, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        };

        Thread t1 = new Thread(() -> ReadingListBootstrapSync.run(context));
        Thread t2 = new Thread(() -> ReadingListBootstrapSync.run(context));
        t1.start();
        t2.start();
        gate.countDown();
        t1.join(2000);
        t2.join(2000);

        long deadline = System.currentTimeMillis() + 1000;
        while (syncClient.calls.size() < 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertEquals("exactly one thread should win the guard", 1, syncClient.calls.size());
    }

    @Test
    public void noBaseUrlSkipsEntirely() {
        ReadingListBootstrapSync.setBaseUrlForTest("");
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));

        ReadingListBootstrapSync.run(context);

        assertEquals(0, syncClient.calls.size());
        assertTrue(prefs.seeded().isEmpty());
    }

    @Test
    public void emptyReadingListDispatchesNothing() {
        ReadingListBootstrapSync.run(context);
        assertEquals(0, syncClient.calls.size());
    }

    @Test
    public void allAlreadySeededDispatchesNothing() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        prefs.presetSeeded(new HashSet<>(Arrays.asList("https://host/a")));

        ReadingListBootstrapSync.run(context);

        assertEquals(0, syncClient.calls.size());
    }

    @Test
    public void mixedEligibleAndAlreadySeeded() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        novels.add(novel("B", "https://host/b/ch-1", Novel.Status.READING));
        novels.add(novel("C", "https://host/c/ch-1", Novel.Status.READING));
        prefs.presetSeeded(new HashSet<>(Arrays.asList("https://host/b")));
        syncClient.respondNextWith(true, 201, null);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(2, syncClient.calls.size());
        Set<String> dispatched = new HashSet<>();
        for (RecordingClient.Call c : syncClient.calls) dispatched.add(c.novelUrl);
        assertTrue(dispatched.contains("https://host/a"));
        assertTrue(dispatched.contains("https://host/c"));
        assertFalse(dispatched.contains("https://host/b"));
    }

    @Test
    public void novelWithNullCurrentChapterIsSkipped() {
        novels.add(novel("A", null, Novel.Status.READING));
        novels.add(novel("B", "", Novel.Status.READING));
        novels.add(novel("C", "   ", Novel.Status.READING));

        ReadingListBootstrapSync.run(context);

        assertEquals(0, syncClient.calls.size());
        assertTrue(prefs.seeded().isEmpty());
    }

    @Test
    public void fallsBackToNovelUrlWhenCurrentChapterIsEmpty() {
        Novel n = new Novel();
        n.setTitle("FallbackNovel");
        n.setStatus(Novel.Status.READING);
        n.setCurrentChapter(null);
        n.setUrl("https://freewebnovel.com/novel/defiance/chapter-1355");
        novels.add(n);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals("https://freewebnovel.com/novel/defiance",
                syncClient.calls.get(0).novelUrl);
        assertTrue(prefs.seeded().contains("https://freewebnovel.com/novel/defiance"));
    }

    @Test
    public void fallsBackToNovelUrlWhenCurrentChapterIsDisplayText() {
        Novel n = new Novel();
        n.setTitle("DisplayTextNovel");
        n.setStatus(Novel.Status.READING);
        n.setCurrentChapter("Chapter 123");
        n.setUrl("  https://freewebnovel.com/novel/defiance/chapter-1355  ");
        novels.add(n);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals("https://freewebnovel.com/novel/defiance",
                syncClient.calls.get(0).novelUrl);
        assertEquals("https://freewebnovel.com/novel/defiance/chapter-1355",
                syncClient.calls.get(0).currentChapterUrl);
    }

    @Test
    public void skipsInvalidChapterCandidatesWithoutLoggingValuesAndContinues() {
        Novel invalid = new Novel();
        invalid.setId(73L);
        invalid.setTitle("InvalidNovel");
        invalid.setStatus(Novel.Status.READING);
        invalid.setCurrentChapter("display-secret-731");
        invalid.setUrl("relative-secret-842");
        novels.add(invalid);

        Novel later = new Novel();
        later.setTitle("LaterNovel");
        later.setStatus(Novel.Status.READING);
        later.setCurrentChapter("https://example.com/later/chapter-1");
        novels.add(later);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals("https://example.com/later/chapter-1",
                syncClient.calls.get(0).currentChapterUrl);
        assertEquals(1, log.warnCount("skipped novel id=73 reason=no-valid-chapter-url"));
        assertEquals(1, log.warnCount());
        RecordingLogger.Entry warning =
                log.firstMatchingWarn("skipped novel id=73 reason=no-valid-chapter-url");
        assertNotNull(warning);
        assertFalse(warning.message.contains("display-secret-731"));
        assertFalse(warning.message.contains("relative-secret-842"));
    }

    @Test
    public void forwardsUrlValidRawSpacePathUnchanged() {
        String chapterUrl = "https://example.com/story/chapter one";
        Novel n = new Novel();
        n.setTitle("RawSpaceNovel");
        n.setStatus(Novel.Status.READING);
        n.setCurrentChapter("  " + chapterUrl + "  ");
        n.setUrl("https://fallback.example/other/chapter-1");
        novels.add(n);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals(chapterUrl, syncClient.calls.get(0).novelUrl);
        assertEquals(chapterUrl, syncClient.calls.get(0).currentChapterUrl);
    }

    @Test
    public void prefersCurrentChapterOverUrlWhenBothPresent() {
        Novel n = new Novel();
        n.setTitle("BothNovel");
        n.setStatus(Novel.Status.READING);
        n.setCurrentChapter("https://host/novel/ch-42");
        n.setUrl("https://host/novel/ch-99");
        novels.add(n);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals("current_chapter should win when both are set",
                "https://host/novel", syncClient.calls.get(0).novelUrl);
    }

    @Test
    public void nonReadingNovelsAreExcluded() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.COMPLETED));
        novels.add(novel("B", "https://host/b/ch-1", Novel.Status.DROPPED));
        novels.add(novel("C", "https://host/c/ch-1", Novel.Status.PLAN_TO_READ));

        ReadingListBootstrapSync.run(context);

        assertEquals("novel source returned these three but they are not READING — "
                + "in production the DB query filters; here our NovelSource is the filter",
                0, syncClient.calls.size());
    }

    @Test
    public void successCallbackAddsToSeededSet() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertTrue(prefs.seeded().contains("https://host/a"));
    }

    @Test
    public void non2xxCallbackDoesNotMutateSeededSet() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(false, 500, null);

        ReadingListBootstrapSync.run(context);

        assertTrue(prefs.seeded().isEmpty());
    }

    @Test
    public void transportFailureDoesNotMutateSeededSet() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(false, -1, new IOException("boom"));

        ReadingListBootstrapSync.run(context);

        assertTrue(prefs.seeded().isEmpty());
    }

    @Test
    public void synchronousEnqueueFailureFiresCallbackOnCallerThreadExactlyOnce() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        AtomicLong clientCallerThread = new AtomicLong();
        AtomicInteger callbackCount = new AtomicInteger();
        syncClient.syncBehaviour = call -> {
            clientCallerThread.set(Thread.currentThread().getId());
            ReadingPositionSyncClient.SyncCallback orig = call.callback;
            orig.onResult(call.novelUrl, false, -1, new RuntimeException("sync fail"));
            callbackCount.incrementAndGet();
        };

        long outerThread = Thread.currentThread().getId();
        ReadingListBootstrapSync.run(context);

        assertEquals("synchronous enqueue failure must fire callback on caller thread",
                outerThread, clientCallerThread.get());
        assertEquals("callback must fire exactly once for sync enqueue failure", 1, callbackCount.get());
        assertTrue(prefs.seeded().isEmpty());
    }

    @Test
    public void callbackThrowIsContained() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        FakePrefs throwingPrefs = new FakePrefs() {
            @Override
            public Editor edit() {
                throw new RuntimeException("editor boom");
            }
        };
        // Match the default baseUrl so the invalidation step is steady-state
        // and does not call edit(); only the callback path should hit the throw.
        throwingPrefs.presetString("seeded_novel_urls_v1_base_url", "http://test.local:8880");
        ReadingListBootstrapSync.setPrefsForTest(throwingPrefs);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertTrue(throwingPrefs.seeded().isEmpty());
    }

    @Test
    public void wholePassAbortWhenNovelSourceThrows() {
        ReadingListBootstrapSync.setNovelSourceForTest(() -> {
            throw new RuntimeException("db boom");
        });

        ReadingListBootstrapSync.run(context);

        assertEquals(0, syncClient.calls.size());
        assertTrue(prefs.seeded().isEmpty());
    }

    @Test
    public void royalRoadLegacySeedResendsAndSeedsCanonicalNovelAddress() {
        String chapterUrl =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709";
        String oldChapterKey =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408";
        String canonicalKey = "https://www.royalroad.com/fiction/22518/chrysalis";
        novels.add(novel("Chrysalis", chapterUrl, Novel.Status.READING));
        prefs.presetSeeded(new HashSet<>(Collections.singletonList(oldChapterKey)));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals(canonicalKey, syncClient.calls.get(0).novelUrl);
        assertEquals(chapterUrl, syncClient.calls.get(0).currentChapterUrl);
        assertTrue(prefs.seeded().contains(oldChapterKey));
        assertTrue(prefs.seeded().contains(canonicalKey));
    }

    @Test
    public void failedRoyalRoadCanonicalSeedRetriesOnLaterBootstrapRun() {
        String chapterUrl =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408";
        String canonicalKey = "https://www.royalroad.com/fiction/22518/chrysalis";
        novels.add(novel("Chrysalis", chapterUrl, Novel.Status.READING));
        syncClient.respondNextWith(false, 500, null);

        ReadingListBootstrapSync.run(context);
        assertEquals(1, syncClient.calls.size());
        assertFalse(prefs.seeded().contains(canonicalKey));

        reinstallBootstrapHooks();
        syncClient.respondNextWith(true, 201, null);
        ReadingListBootstrapSync.run(context);

        assertEquals(2, syncClient.calls.size());
        assertEquals(canonicalKey, syncClient.calls.get(1).novelUrl);
        assertTrue(prefs.seeded().contains(canonicalKey));
    }

    @Test
    public void royalRoadGroupSelectsLatestReadAndFirstRowWhenDatesTie() {
        String firstUrl =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/100";
        String latestFirstUrl =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/200";
        String latestTieUrl =
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/300";
        Novel older = novel("Older", firstUrl, Novel.Status.READING);
        Novel latestFirst = novel("Latest first", latestFirstUrl, Novel.Status.READING);
        Novel latestTie = novel("Latest tie", latestTieUrl, Novel.Status.READING);
        older.setLastReadDate(10L);
        latestFirst.setLastReadDate(20L);
        latestTie.setLastReadDate(20L);
        novels.add(older);
        novels.add(latestFirst);
        novels.add(latestTie);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, syncClient.calls.size());
        assertEquals("Latest first", syncClient.calls.get(0).novelTitle);
        assertEquals(latestFirstUrl, syncClient.calls.get(0).currentChapterUrl);
    }

    @Test
    public void royalRoadGroupsKeepFirstSeenDispatchPosition() {
        Novel firstGroupRow = novel("First group older",
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/100",
                Novel.Status.READING);
        Novel middleGenericRow = novel("Middle generic",
                "https://example.com/story/chapter-1", Novel.Status.READING);
        Novel lastGroupRow = novel("Last group",
                "https://www.royalroad.com/fiction/33333/other/chapter/200",
                Novel.Status.READING);
        Novel firstGroupLatestRow = novel("First group latest",
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/300",
                Novel.Status.READING);
        firstGroupRow.setLastReadDate(1L);
        firstGroupLatestRow.setLastReadDate(5L);
        novels.add(firstGroupRow);
        novels.add(middleGenericRow);
        novels.add(lastGroupRow);
        novels.add(firstGroupLatestRow);
        for (int i = 0; i < 3; i++) {
            syncClient.respondNextWith(true, 201, null);
        }

        ReadingListBootstrapSync.run(context);

        assertEquals(3, syncClient.calls.size());
        assertEquals("https://www.royalroad.com/fiction/22518/chrysalis",
                syncClient.calls.get(0).novelUrl);
        assertEquals("First group latest", syncClient.calls.get(0).novelTitle);
        assertEquals("https://example.com/story",
                syncClient.calls.get(1).novelUrl);
        assertEquals("https://www.royalroad.com/fiction/33333/other",
                syncClient.calls.get(2).novelUrl);
    }

    @Test
    public void seededRoyalRoadGroupSkipsWhileOtherRowsRemainIndependent() {
        String canonicalKey = "https://www.royalroad.com/fiction/22518/chrysalis";
        String genericChapterUrl = "https://example.com/story/chapter-1";
        String unsupportedRoyalRoadUrl =
                "https://www.royalroad.com/fiction/not-numeric/story/chapter/10";
        novels.add(novel("Seeded one",
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/100",
                Novel.Status.READING));
        novels.add(novel("Seeded two",
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/200",
                Novel.Status.READING));
        novels.add(novel("Generic one", genericChapterUrl, Novel.Status.READING));
        novels.add(novel("Generic two", genericChapterUrl, Novel.Status.READING));
        novels.add(novel("Unsupported one", unsupportedRoyalRoadUrl, Novel.Status.READING));
        novels.add(novel("Unsupported two", unsupportedRoyalRoadUrl, Novel.Status.READING));
        prefs.presetSeeded(new HashSet<>(Collections.singletonList(canonicalKey)));
        for (int i = 0; i < 4; i++) {
            syncClient.respondNextWith(true, 201, null);
        }

        ReadingListBootstrapSync.run(context);

        assertEquals(4, syncClient.calls.size());
        assertEquals("https://example.com/story", syncClient.calls.get(0).novelUrl);
        assertEquals("https://example.com/story", syncClient.calls.get(1).novelUrl);
        assertEquals(unsupportedRoyalRoadUrl, syncClient.calls.get(2).novelUrl);
        assertEquals(unsupportedRoyalRoadUrl, syncClient.calls.get(3).novelUrl);
        assertTrue(prefs.seeded().contains(canonicalKey));
    }

    @Test
    public void perNovelExceptionContainedAndRemainingDispatch() {
        Novel a = novel("A", "https://host/a/ch-1", Novel.Status.READING);
        Novel b = novel("B", "https://host/b/ch-1", Novel.Status.READING);
        novels.add(a);
        novels.add(b);

        syncClient.syncBehaviour = call -> {
            if ("https://host/a".equals(call.novelUrl)) {
                throw new RuntimeException("per-novel boom");
            }
            call.callback.onResult(call.novelUrl, true, 201, null);
        };

        ReadingListBootstrapSync.run(context);

        assertEquals("both novels attempted", 2, syncClient.calls.size());
        assertTrue("B should have seeded despite A throwing", prefs.seeded().contains("https://host/b"));
        assertFalse(prefs.seeded().contains("https://host/a"));
    }

    // --- log-assertion tests (severity matrix) ---

    @Test
    public void entryAndExitInfoLinesEmittedOnHappyPath() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.infoCount("run pending=1 already=0 baseUrl=http://test.local:8880"));
        assertEquals(1, log.infoCount("done dispatched=1"));
        assertEquals(1, log.debugCount("seeded novel=https://host/a"));
        assertEquals(0, log.warnCount());
        assertEquals(0, log.errorCount());
    }

    @Test
    public void alreadyCountMatchesEligibleIntersectSeeded() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        novels.add(novel("B", "https://host/b/ch-1", Novel.Status.READING));
        prefs.presetSeeded(new HashSet<>(Arrays.asList("https://host/a")));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertTrue(log.hasInfo("run pending=1 already=1 baseUrl="));
    }

    @Test
    public void non2xxFailureLogsWarnWithoutStackTrace() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(false, 500, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.warnCount("failed novel=https://host/a httpCode=500"));
        RecordingLogger.Entry warn = log.firstMatchingWarn("failed novel=https://host/a httpCode=500");
        assertNotNull(warn);
        assertEquals("no-error WARN must not carry a throwable", null, warn.throwable);
    }

    @Test
    public void transportFailureLogsWarnWithStackTrace() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        IOException ioException = new IOException("boom");
        syncClient.respondNextWith(false, -1, ioException);

        ReadingListBootstrapSync.run(context);

        RecordingLogger.Entry warn = log.firstMatchingWarn("failed novel=https://host/a httpCode=-1");
        assertNotNull(warn);
        assertEquals("transport failure must carry the IOException", ioException, warn.throwable);
    }

    @Test
    public void noBaseUrlEmitsWarnAndNothingElse() {
        ReadingListBootstrapSync.setBaseUrlForTest("");
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.warnCount("skipped no-base-url"));
        assertEquals(0, log.infoCount());
        assertEquals(0, log.debugCount());
        assertEquals(0, log.errorCount());
    }

    @Test
    public void wholePassAbortEmitsOnlyErrorLineWithThrowableCause() {
        RuntimeException dbBoom = new RuntimeException("db boom");
        ReadingListBootstrapSync.setNovelSourceForTest(() -> { throw dbBoom; });

        ReadingListBootstrapSync.run(context);

        assertEquals("exactly one ERROR line", 1, log.errorCount("aborted before enqueue"));
        assertEquals("zero DEBUG lines", 0, log.debugCount());
        assertEquals("zero WARN lines", 0, log.warnCount());
        assertEquals("zero INFO entry line", 0, log.infoCount("run pending="));
        assertEquals("zero INFO done dispatched line", 0, log.infoCount("done dispatched="));

        RecordingLogger.Entry err = null;
        for (RecordingLogger.Entry e : log.entries) {
            if (e.severity == 'E' && e.message.contains("aborted before enqueue")) { err = e; break; }
        }
        assertNotNull(err);
        assertEquals("ERROR line must carry the thrown Throwable as the cause", dbBoom, err.throwable);
    }

    @Test
    public void perNovelSkipEmitsWarnAndDispatchesRemaining() {
        Novel a = novel("A", "https://host/a/ch-1", Novel.Status.READING);
        Novel b = novel("B", "https://host/b/ch-1", Novel.Status.READING);
        novels.add(a);
        novels.add(b);
        syncClient.syncBehaviour = call -> {
            if ("https://host/a".equals(call.novelUrl)) {
                throw new RuntimeException("per-novel boom");
            }
            call.callback.onResult(call.novelUrl, true, 201, null);
        };

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.warnCount("skipped novel title=A reason=RuntimeException"));
        assertEquals(1, log.debugCount("seeded novel=https://host/b"));
        assertTrue(log.hasInfo("done dispatched=1"));
    }

    @Test
    public void callbackThrowEmitsCallbackErrorWarn() {
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        FakePrefs throwingPrefs = new FakePrefs() {
            @Override public Editor edit() { throw new RuntimeException("editor boom"); }
        };
        throwingPrefs.presetString("seeded_novel_urls_v1_base_url", "http://test.local:8880");
        ReadingListBootstrapSync.setPrefsForTest(throwingPrefs);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.warnCount("callback error novel=https://host/a"));
        assertEquals("no seeded DEBUG line on callback throw", 0, log.debugCount("seeded novel=https://host/a"));
    }

    // --- baseUrl-change invalidation tests (Decision 12) ---

    @Test
    public void firstLaunchEmitsInvalidationAndPersistsBaseUrl() {
        // Override default setUp which preloads a matching stored baseUrl; simulate first launch.
        prefs.edit().remove("seeded_novel_urls_v1_base_url").apply();
        ReadingListBootstrapSync.setBaseUrlForTest("http://test.local:8880");
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.infoCount("baseUrl changed from=null to=http://test.local:8880 — invalidating"));
        assertEquals("http://test.local:8880",
                prefs.stringVal("seeded_novel_urls_v1_base_url"));
        assertTrue(prefs.seeded().contains("https://host/a"));
    }

    @Test
    public void steadyStateEmitsNoInvalidationAndDoesNotRewriteBaseUrl() {
        prefs.presetString("seeded_novel_urls_v1_base_url", "http://test.local:8880");
        prefs.presetSeeded(new HashSet<>(Arrays.asList("https://host/a")));
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));

        ReadingListBootstrapSync.run(context);

        assertEquals("no invalidation log in steady-state", 0,
                log.infoCount("baseUrl changed"));
        assertEquals("baseUrl unchanged", "http://test.local:8880",
                prefs.stringVal("seeded_novel_urls_v1_base_url"));
        assertEquals("novel was already seeded and stays so", 1, prefs.seeded().size());
        assertEquals(0, syncClient.calls.size());
    }

    @Test
    public void baseUrlChangeClearsSeededSetAndIsIdempotentAcrossLaunches() {
        prefs.presetString("seeded_novel_urls_v1_base_url", "http://old.example:8880");
        prefs.presetSeeded(new HashSet<>(Arrays.asList(
                "https://host/a", "https://host/b", "https://host/c")));
        ReadingListBootstrapSync.setBaseUrlForTest("http://new.example:8880");
        Novel a = novel("A", "https://host/a/ch-1", Novel.Status.READING);
        novels.add(a);
        syncClient.respondNextWith(true, 201, null);

        ReadingListBootstrapSync.run(context);

        assertEquals(1, log.infoCount(
                "baseUrl changed from=http://old.example:8880 to=http://new.example:8880 — invalidating"));
        assertEquals("new baseUrl persisted", "http://new.example:8880",
                prefs.stringVal("seeded_novel_urls_v1_base_url"));
        assertTrue("A was rediscovered as pending (previously-seeded cleared)",
                prefs.seeded().contains("https://host/a"));
        assertFalse("stale b cleared", prefs.seeded().contains("https://host/b"));
        assertFalse("stale c cleared", prefs.seeded().contains("https://host/c"));
        assertEquals(1, syncClient.calls.size());

        // Simulate a second process launch — new pass at the same baseUrl must be steady-state.
        ReadingListBootstrapSync.resetForTest();
        ReadingListBootstrapSync.setRunInlineForTest(true);
        ReadingListBootstrapSync.setPrefsForTest(prefs);
        ReadingListBootstrapSync.setNovelSourceForTest(() -> novels);
        ReadingListBootstrapSync.setSyncClientForTest(syncClient);
        ReadingListBootstrapSync.setBaseUrlForTest("http://new.example:8880");
        ReadingListBootstrapSync.setLoggerForTest(log);

        ReadingListBootstrapSync.run(context);

        assertEquals("cumulative invalidation count across both simulated launches == 1",
                1, log.infoCount("baseUrl changed"));
    }

    @Test
    public void noBaseUrlSkipPreservesStoredBaseUrl() {
        prefs.presetString("seeded_novel_urls_v1_base_url", "http://still.here:8880");
        ReadingListBootstrapSync.setBaseUrlForTest("");
        novels.add(novel("A", "https://host/a/ch-1", Novel.Status.READING));

        ReadingListBootstrapSync.run(context);

        assertEquals("http://still.here:8880",
                prefs.stringVal("seeded_novel_urls_v1_base_url"));
        assertEquals(0, log.infoCount("baseUrl changed"));
    }

    // --- helpers ---

    private static class RecordingLogger implements ReadingListBootstrapSync.Logger {
        final List<Entry> entries = new ArrayList<>();

        @Override public synchronized void d(String msg) { entries.add(new Entry('D', msg, null)); }
        @Override public synchronized void i(String msg) { entries.add(new Entry('I', msg, null)); }
        @Override public synchronized void w(String msg) { entries.add(new Entry('W', msg, null)); }
        @Override public synchronized void w(String msg, Throwable t) { entries.add(new Entry('W', msg, t)); }
        @Override public synchronized void e(String msg, Throwable t) { entries.add(new Entry('E', msg, t)); }

        int infoCount() { return countBySeverity('I'); }
        int debugCount() { return countBySeverity('D'); }
        int warnCount() { return countBySeverity('W'); }
        int errorCount() { return countBySeverity('E'); }

        int infoCount(String substring) { return countMatching('I', substring); }
        int debugCount(String substring) { return countMatching('D', substring); }
        int warnCount(String substring) { return countMatching('W', substring); }
        int errorCount(String substring) { return countMatching('E', substring); }

        boolean hasInfo(String substring) { return infoCount(substring) > 0; }

        Entry firstMatchingWarn(String substring) {
            for (Entry e : entries) {
                if (e.severity == 'W' && e.message.contains(substring)) return e;
            }
            return null;
        }

        private int countBySeverity(char sev) {
            int n = 0;
            for (Entry e : entries) if (e.severity == sev) n++;
            return n;
        }

        private int countMatching(char sev, String substring) {
            int n = 0;
            for (Entry e : entries) if (e.severity == sev && e.message.contains(substring)) n++;
            return n;
        }

        static class Entry {
            final char severity;
            final String message;
            final Throwable throwable;
            Entry(char s, String m, Throwable t) { severity = s; message = m; throwable = t; }
        }
    }

    private static class RecordingClient extends ReadingPositionSyncClient {
        final List<Call> calls = new ArrayList<>();
        final List<CallResponse> queued = new ArrayList<>();
        Runnable beforeSync;
        SyncBehaviour syncBehaviour;

        RecordingClient() {
            super("http://test.local", "TestDevice", new okhttp3.OkHttpClient());
        }

        void respondNextWith(boolean success, int httpCode, Throwable error) {
            queued.add(new CallResponse(success, httpCode, error));
        }

        @Override
        public void syncPosition(String novelUrl, String novelTitle, String currentChapterUrl,
                                  String previousChapterUrl, String nextChapterUrl,
                                  SyncCallback callback) {
            Call call = new Call(novelUrl, novelTitle, currentChapterUrl,
                    previousChapterUrl, nextChapterUrl, callback);
            calls.add(call);
            if (beforeSync != null) beforeSync.run();
            if (syncBehaviour != null) {
                syncBehaviour.onSync(call);
                return;
            }
            if (!queued.isEmpty() && callback != null) {
                CallResponse r = queued.remove(0);
                callback.onResult(novelUrl, r.success, r.httpCode, r.error);
            }
        }

        static class Call {
            final String novelUrl;
            final String novelTitle;
            final String currentChapterUrl;
            final String previousChapterUrl;
            final String nextChapterUrl;
            final SyncCallback callback;
            Call(String u, String title, String chapter, String previous, String next,
                 SyncCallback c) {
                novelUrl = u;
                novelTitle = title;
                currentChapterUrl = chapter;
                previousChapterUrl = previous;
                nextChapterUrl = next;
                callback = c;
            }
        }

        static class CallResponse {
            final boolean success;
            final int httpCode;
            final Throwable error;
            CallResponse(boolean s, int c, Throwable e) { success = s; httpCode = c; error = e; }
        }

        interface SyncBehaviour {
            void onSync(Call call);
        }
    }

    private static class FakePrefs implements SharedPreferences {
        private Set<String> stored = new HashSet<>();
        private final java.util.Map<String, String> strings = new java.util.HashMap<>();

        void presetSeeded(Set<String> s) { stored = new HashSet<>(s); }
        void presetString(String k, String v) { strings.put(k, v); }
        Set<String> seeded() { return stored; }
        String stringVal(String k) { return strings.get(k); }

        @Override public Set<String> getStringSet(String key, Set<String> defValues) {
            return new HashSet<>(stored);
        }
        @Override public Editor edit() { return new FakeEditor(); }
        @Override public boolean contains(String key) { return false; }
        @Override public int getInt(String key, int def) { return def; }
        @Override public long getLong(String key, long def) { return def; }
        @Override public float getFloat(String key, float def) { return def; }
        @Override public boolean getBoolean(String key, boolean def) { return def; }
        @Override public String getString(String key, String def) {
            return strings.containsKey(key) ? strings.get(key) : def;
        }
        @Override public java.util.Map<String, ?> getAll() { return Collections.emptyMap(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}

        private class FakeEditor implements Editor {
            @Override public Editor putStringSet(String key, Set<String> values) {
                stored = new HashSet<>(values);
                return this;
            }
            @Override public void apply() {}
            @Override public boolean commit() { return true; }
            @Override public Editor putString(String k, String v) { strings.put(k, v); return this; }
            @Override public Editor putInt(String k, int v) { return this; }
            @Override public Editor putLong(String k, long v) { return this; }
            @Override public Editor putFloat(String k, float v) { return this; }
            @Override public Editor putBoolean(String k, boolean v) { return this; }
            @Override public Editor remove(String k) { strings.remove(k); return this; }
            @Override public Editor clear() { strings.clear(); return this; }
        }
    }
}
