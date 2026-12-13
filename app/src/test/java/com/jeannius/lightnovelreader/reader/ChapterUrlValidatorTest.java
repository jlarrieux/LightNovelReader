package com.jeannius.lightnovelreader.reader;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ChapterUrlValidatorTest {

    @Test
    public void acceptsHttpChapterLinks() {
        assertTrue(ChapterUrlValidator.isValid("http://example.com/novel/chapter-2"));
        assertTrue(ChapterUrlValidator.isValid("https://example.com/novel/chapter-2?part=1"));
    }

    @Test
    public void rejectsMissingOrEmptyLinks() {
        assertFalse(ChapterUrlValidator.isValid(null));
        assertFalse(ChapterUrlValidator.isValid(""));
    }

    @Test
    public void rejectsMalformedAndWhitespaceLinks() {
        assertFalse(ChapterUrlValidator.isValid("not a URL"));
        assertFalse(ChapterUrlValidator.isValid("https://example.com/chapter 2"));
    }

    @Test
    public void retainsTheReaderUrlParsingRuleForSupportedSchemes() {
        assertTrue(ChapterUrlValidator.isValid("https://example.com/chapter-2"));
        assertTrue(ChapterUrlValidator.isValid("ftp://example.com/chapter-2"));
        assertFalse(ChapterUrlValidator.isValid("http://[invalid"));
    }
}
