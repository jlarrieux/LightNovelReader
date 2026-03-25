package com.jeannius.lightnovelreader;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.jeannius.lightnovelreader.webparser.*;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.util.HashSet;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ParserContentExtractionTest {

    private String loadFixture(String filename) throws Exception {
        InputStream is = InstrumentationRegistry.getInstrumentation()
                .getContext().getAssets().open(filename);
        byte[] bytes = new byte[is.available()];
        is.read(bytes);
        is.close();
        return new String(bytes);
    }

    // FreeWebNovel tests
    @Test
    public void freeWebNovel_extractsTitle() throws Exception {
        Document doc = Jsoup.parse(loadFixture("FreeWebNovel_normal.html"));
        FreeWebNovel parser = new FreeWebNovel("freewebnovel.com", new HashSet<>());
        assertEquals("Test Novel Title", parser.getTitle(doc));
    }

    @Test
    public void freeWebNovel_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("FreeWebNovel_normal.html"));
        FreeWebNovel parser = new FreeWebNovel("freewebnovel.com", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }

    @Test
    public void freeWebNovel_extractsPreviousLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("FreeWebNovel_normal.html"));
        FreeWebNovel parser = new FreeWebNovel("freewebnovel.com", new HashSet<>());
        String prevLink = parser.getPreviousLink(doc);
        assertTrue(prevLink.contains("chapter-0"));
    }

    @Test
    public void freeWebNovel_extractsContent() throws Exception {
        Document doc = Jsoup.parse(loadFixture("FreeWebNovel_normal.html"));
        FreeWebNovel parser = new FreeWebNovel("freewebnovel.com", new HashSet<>());
        StringBuffer content = parser.parseDocument(doc);
        assertTrue(content.toString().contains("chapter content for FreeWebNovel"));
    }

    // RoyalRoad tests
    @Test
    public void royalRoad_extractsTitle() throws Exception {
        Document doc = Jsoup.parse(loadFixture("RoyalRoad_normal.html"));
        RoyalRoadWebParser parser = new RoyalRoadWebParser("www.royalroad.com", new HashSet<>());
        String title = parser.getTitle(doc);
        assertEquals("my-test-novel", title);
    }

    @Test
    public void royalRoad_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("RoyalRoad_normal.html"));
        RoyalRoadWebParser parser = new RoyalRoadWebParser("www.royalroad.com", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }

    @Test
    public void royalRoad_extractsChapterTitle() throws Exception {
        Document doc = Jsoup.parse(loadFixture("RoyalRoad_normal.html"));
        RoyalRoadWebParser parser = new RoyalRoadWebParser("www.royalroad.com", new HashSet<>());
        String chapterTitle = parser.getChapterTitle(doc);
        assertEquals("Chapter 1", chapterTitle);
    }

    // LightNovelReader tests
    @Test
    public void lightNovelReader_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("LightNovelReader_normal.html"));
        LightNovelReaderWebParser parser = new LightNovelReaderWebParser("lnreader.org", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }

    @Test
    public void lightNovelReader_extractsContent() throws Exception {
        Document doc = Jsoup.parse(loadFixture("LightNovelReader_normal.html"));
        LightNovelReaderWebParser parser = new LightNovelReaderWebParser("lnreader.org", new HashSet<>());
        StringBuffer content = parser.parseDocument(doc);
        assertTrue(content.toString().contains("LightNovelReader chapter content"));
    }

    // MTLReader tests
    @Test
    public void mtlReader_extractsTitle() throws Exception {
        Document doc = Jsoup.parse(loadFixture("MTLReader_normal.html"));
        MTLReaderWebParser parser = new MTLReaderWebParser("mtlreader.com", new HashSet<>());
        String title = parser.getTitle(doc);
        assertEquals("Test Novel Name", title);
    }

    @Test
    public void mtlReader_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("MTLReader_normal.html"));
        MTLReaderWebParser parser = new MTLReaderWebParser("mtlreader.com", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }

    // NovelTop tests
    @Test
    public void novelTop_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("NovelTop_normal.html"));
        NovelTopWebParser parser = new NovelTopWebParser("noveltop.net", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }

    @Test
    public void novelTop_extractsContent() throws Exception {
        Document doc = Jsoup.parse(loadFixture("NovelTop_normal.html"));
        NovelTopWebParser parser = new NovelTopWebParser("noveltop.net", new HashSet<>());
        StringBuffer content = parser.parseDocument(doc);
        assertTrue(content.toString().contains("NovelTop chapter content"));
    }

    // InfiniteNovelTranslation tests
    @Test
    public void infiniteNovelTranslation_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("InfiniteNovelTranslation_normal.html"));
        InfiniteNovelTranslationWebParser parser = new InfiniteNovelTranslationWebParser(
                "infinitenoveltranslations.net", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }

    // EuropaIsACoolMoon tests
    @Test
    public void europaIsACoolMoon_extractsTitle() throws Exception {
        Document doc = Jsoup.parse(loadFixture("EuropaIsACoolMoon_normal.html"));
        EuropaIsACoolMoon parser = new EuropaIsACoolMoon("europaisacoolmoon.wordpress.com", new HashSet<>());
        String title = parser.getTitle(doc);
        assertEquals("Test Europa Novel", title);
    }

    @Test
    public void europaIsACoolMoon_extractsNextLink() throws Exception {
        Document doc = Jsoup.parse(loadFixture("EuropaIsACoolMoon_normal.html"));
        EuropaIsACoolMoon parser = new EuropaIsACoolMoon("europaisacoolmoon.wordpress.com", new HashSet<>());
        String nextLink = parser.getNextLink(doc);
        assertTrue(nextLink.contains("chapter-2"));
    }
}
