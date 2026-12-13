package com.jeannius.lightnovelreader.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NovelReplayCopyTest {

    @Test
    public void ordinaryNovelHasNoReplayIdentityOrChapterLinks() {
        Novel novel = new Novel("Novel", "https://example.test/chapter-1");

        assertFalse(novel.isReplayCopy());
        assertNull(novel.getReplayOfNovelId());
        assertNull(novel.getReplayStartChapterUrl());
        assertNull(novel.getReplayPreviousChapterUrl());
        assertNull(novel.getReplayNextChapterUrl());
    }

    @Test
    public void replayNovelRetainsParentAndItsOwnChapterLinks() {
        Novel novel = new Novel("Novel (replay)", "");
        novel.setId(42L);
        novel.setReplayOfNovelId(7L);
        novel.setCurrentChapter("Chapter 12");
        novel.setReplayPreviousChapterUrl("https://example.test/chapter-11");
        novel.setReplayNextChapterUrl("https://example.test/chapter-13");

        assertTrue(novel.isReplayCopy());
        assertEquals(42L, novel.getId());
        assertEquals(Long.valueOf(7L), novel.getReplayOfNovelId());
        assertEquals("Novel (replay)", novel.getTitle());
        assertEquals("", novel.getUrl());
        assertEquals("Chapter 12", novel.getCurrentChapter());
        assertEquals("https://example.test/chapter-11", novel.getReplayPreviousChapterUrl());
        assertEquals("https://example.test/chapter-13", novel.getReplayNextChapterUrl());
    }

    @Test
    public void remembersNullableReplayStartChapterUrl() {
        Novel novel = new Novel("Novel (replay)", "");

        assertNull(novel.getReplayStartChapterUrl());
        novel.setReplayStartChapterUrl("https://example.com/chapter-4");
        assertEquals("https://example.com/chapter-4", novel.getReplayStartChapterUrl());
    }
}
