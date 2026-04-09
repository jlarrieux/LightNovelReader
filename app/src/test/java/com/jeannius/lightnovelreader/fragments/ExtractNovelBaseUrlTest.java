package com.jeannius.lightnovelreader.fragments;

import static org.junit.Assert.*;

import org.junit.Test;

public class ExtractNovelBaseUrlTest {

    @Test
    public void standardTwoSegmentUrl() {
        assertEquals("https://lightnovelreader.me/chrysalis",
                ReaderFragment.extractNovelBaseUrl("https://lightnovelreader.me/chrysalis/chapter-42"));
    }

    @Test
    public void multiSegmentPath() {
        assertEquals("https://example.com/novel/my-story",
                ReaderFragment.extractNovelBaseUrl("https://example.com/novel/my-story/ch-1"));
    }

    @Test
    public void singleSegmentUnchanged() {
        assertEquals("https://example.com/novel",
                ReaderFragment.extractNovelBaseUrl("https://example.com/novel"));
    }

    @Test
    public void queryAndFragmentDropped() {
        assertEquals("https://example.com/novel",
                ReaderFragment.extractNovelBaseUrl("https://example.com/novel/ch-1?ref=foo#bar"));
    }

    @Test
    public void trailingSlashStripped() {
        assertEquals("https://example.com/novel",
                ReaderFragment.extractNovelBaseUrl("https://example.com/novel/ch-1/"));
    }

    @Test
    public void malformedUrlReturnsInput() {
        assertEquals("not a url",
                ReaderFragment.extractNovelBaseUrl("not a url"));
    }

    @Test
    public void urlWithPort() {
        assertEquals("http://10.0.100.1:8880/api",
                ReaderFragment.extractNovelBaseUrl("http://10.0.100.1:8880/api/reading-position"));
    }
}
