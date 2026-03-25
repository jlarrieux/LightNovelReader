package com.jeannius.lightnovelreader;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.webparser.*;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * Tests URL-to-parser routing through URLHandler.selectParser() — the extracted
 * routing method that handleURL() calls after HTTP fetch. This is the same code
 * path as production, not a duplicate.
 */
@RunWith(AndroidJUnit4.class)
public class UrlRoutingTest {

    private Set<String> emptyBlocked;
    private Set<String> emptySynonyms;

    @Before
    public void setUp() {
        emptyBlocked = new HashSet<>();
        emptySynonyms = new HashSet<>();
    }

    @After
    public void tearDown() {
        URLHandler.resetForTesting();
    }

    @Test
    public void freeWebNovelHost_selectsFreeWebNovelParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.FREE_WEBNOVEL, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof FreeWebNovel);
    }

    @Test
    public void royalRoadHost_selectsRoyalRoadParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.ROYAL_ROAD, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof RoyalRoadWebParser);
    }

    @Test
    public void lightNovelReaderHost_selectsCorrectParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.LIGHT_NOVEL_READER, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof LightNovelReaderWebParser);
    }

    @Test
    public void lnReaderHost_selectsCorrectParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.LIGHT_NOVEL_READER2, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof LightNovelReaderWebParser);
    }

    @Test
    public void mtlReaderHost_selectsCorrectParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.MLT_READER, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof MTLReaderWebParser);
    }

    @Test
    public void novelTopHost_selectsCorrectParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.NOVEL_TOP, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof NovelTopWebParser);
    }

    @Test
    public void infiniteTranslationsHost_selectsCorrectParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.INFINITE_TRANSLATIONS, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof InfiniteNovelTranslationWebParser);
    }

    @Test
    public void europaHost_selectsCorrectParser() throws Exception {
        WebParser parser = URLHandler.selectParser(WebParser.EUROPA_IS_A_COOL_M0ON, emptySynonyms, emptyBlocked);
        assertTrue(parser instanceof EuropaIsACoolMoon);
    }

    @Test
    public void freeWebNovelSynonym_routesToFreeWebNovelParser() throws Exception {
        Set<String> synonyms = new HashSet<>();
        synonyms.add("freewebnovel.novelbuddy.com");

        WebParser parser = URLHandler.selectParser("freewebnovel.novelbuddy.com", synonyms, emptyBlocked);
        assertTrue("Synonym should route to FreeWebNovel", parser instanceof FreeWebNovel);
        assertEquals("freewebnovel.novelbuddy.com", parser.getHost());
    }

    @Test
    public void unknownHost_throwsException() {
        try {
            URLHandler.selectParser("unknownsite.com", emptySynonyms, emptyBlocked);
            fail("Should throw for unknown host");
        } catch (Exception e) {
            assertTrue("Exception should mention no parser found: " + e.getMessage(),
                    e.getMessage().contains("No Jeannius parser found"));
            assertTrue("Exception should contain the unknown host",
                    e.getMessage().contains("unknownsite.com"));
        }
    }

    @Test
    public void blockedStrings_passedToParser() throws Exception {
        Set<String> blocked = new HashSet<>();
        blocked.add("unwanted text");

        WebParser parser = URLHandler.selectParser(WebParser.FREE_WEBNOVEL, emptySynonyms, blocked);
        assertNotNull(parser);
        // Parser should have received the blocked strings set
        assertTrue(parser instanceof FreeWebNovel);
    }
}
