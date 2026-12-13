package com.jeannius.lightnovelreader.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import com.jeannius.lightnovelreader.model.Novel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ReplayCopyBackupPolicyTest {

    @Test
    public void jsonExportFiltersByReplayIdentityAndKeepsCanonicalReplaySuffix()
            throws JSONException {
        Novel canonical = novel("Canonical (replay)", null);
        canonical.setCurrentChapter("Chapter 1");
        Novel replayCopy = novel("Canonical copy (replay)", 11L);

        JSONObject payload = BackupHelper.createBackupPayload(
                Arrays.asList(canonical, replayCopy), "2026-12-13 00:00:00");
        JSONArray novels = payload.getJSONArray("novels");
        JSONObject exportedNovel = novels.getJSONObject(0);

        assertEquals(2, payload.getInt("version"));
        assertEquals(1, novels.length());
        assertEquals(7, exportedNovel.length());
        assertEquals("Canonical (replay)", exportedNovel.getString("title"));
        assertFalse(exportedNovel.has("replay_of_novel_id"));
        assertFalse(exportedNovel.has("replay_start_chapter_url"));
    }

    @Test
    public void importSkipsExactReplaySuffixBeforeUpsertAndCountsIt() throws JSONException {
        JSONArray rows = new JSONArray()
                .put(new JSONObject().put("title", "Series (replay)"))
                .put(importRow("Series"));
        List<Novel> written = new ArrayList<>();

        ReplayCopyBackupPolicy.ImportCounts counts = BackupHelper.importNovels(
                rows, 2, written::add);

        assertEquals(1, counts.getImportedCount());
        assertEquals(1, counts.getSkippedReplayLabelCount());
        assertEquals(1, written.size());
        assertEquals("Series", written.get(0).getTitle());
        assertFalse(written.get(0).isReplayCopy());
    }

    @Test
    public void importSuffixDecisionIsCaseSensitive() throws JSONException {
        JSONArray rows = new JSONArray().put(importRow("Series (Replay)"));
        List<Novel> written = new ArrayList<>();

        ReplayCopyBackupPolicy.ImportCounts counts = BackupHelper.importNovels(
                rows, 2, written::add);

        assertFalse(ReplayCopyBackupPolicy.shouldSkipImportedTitle("Series (Replay)"));
        assertEquals(1, counts.getImportedCount());
        assertEquals(0, counts.getSkippedReplayLabelCount());
        assertEquals("Series (Replay)", written.get(0).getTitle());
    }

    @Test
    public void importSummaryIncludesImportedAndSkippedCountsWhenZeroOrNonzero() {
        ReplayCopyBackupPolicy.ImportCounts empty = ReplayCopyBackupPolicy.importCounts(0, 0);
        ReplayCopyBackupPolicy.ImportCounts mixed = ReplayCopyBackupPolicy.importCounts(4, 2);

        assertEquals(0, empty.getImportedCount());
        assertEquals(0, empty.getSkippedReplayLabelCount());
        assertEquals(4, mixed.getImportedCount());
        assertEquals(2, mixed.getSkippedReplayLabelCount());
    }

    private static JSONObject importRow(String title) throws JSONException {
        return new JSONObject()
                .put("title", title)
                .put("url", "https://example.test/novel")
                .put("currentChapter", "Chapter 1")
                .put("lastReadDate", 1L)
                .put("dateAdded", 1L)
                .put("status", Novel.Status.READING.name())
                .put("personalNotes", "");
    }

    private static Novel novel(String title, Long replayParentId) {
        Novel novel = new Novel(title, "https://example.test/novel");
        novel.setReplayOfNovelId(replayParentId);
        return novel;
    }
}
