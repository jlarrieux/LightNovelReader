package com.jeannius.lightnovelreader.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ChapterLabelExtractorTest {

    @Test
    public void extractsChapterWordLabels() {
        assertEquals("Chapter 12", ChapterLabelExtractor.extractChapterFromTitle(
                "Novel - Chapter 12"));
    }

    @Test
    public void extractsAbbreviatedChapterLabels() {
        assertEquals("Chapter 12.5-2", ChapterLabelExtractor.extractChapterFromTitle(
                "Novel - Ch. 12.5-2: Return"));
        assertEquals("Chapter 3", ChapterLabelExtractor.extractChapterFromTitle(
                "Novel - Ch 3"));
    }

    @Test
    public void skipsTitlesWithoutChapterNumbers() {
        assertNull(ChapterLabelExtractor.extractChapterFromTitle("Novel - Prologue"));
        assertNull(ChapterLabelExtractor.extractChapterFromTitle("Novel - Chapter"));
    }

    @Test
    public void returnsNullForNullOrEmptyTitles() {
        assertNull(ChapterLabelExtractor.extractChapterFromTitle(null));
        assertNull(ChapterLabelExtractor.extractChapterFromTitle(""));
    }

    @Test
    public void retainsChapterDigitsAndSupportedSeparators() {
        assertEquals("Chapter 1.2-3", ChapterLabelExtractor.extractChapterFromTitle(
                "CHAPTER 1.2-3"));
    }
}
