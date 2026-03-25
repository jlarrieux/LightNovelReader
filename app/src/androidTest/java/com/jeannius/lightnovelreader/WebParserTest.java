package com.jeannius.lightnovelreader;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.jeannius.lightnovelreader.webparser.FreeWebNovel;
import com.jeannius.lightnovelreader.webparser.WebParser;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class WebParserTest {

    @Test
    public void emptyElementList_returnsErrorMessage() throws Exception {
        String html = loadFixture("WebParser_empty_elements.html");
        Document doc = Jsoup.parse(html);

        // Use FreeWebNovel which looks for class "txt" — won't find it in this fixture
        FreeWebNovel parser = new FreeWebNovel("freewebnovel.com", new HashSet<>());
        StringBuffer result = parser.parseDocument(doc);

        assertNotNull(result);
        assertTrue(result.toString().contains("Content not found"));
    }

    @Test
    public void emptyElementList_noException() {
        Document doc = Jsoup.parse("<html><body></body></html>");
        List<Element> emptyList = doc.getElementsByClass("nonexistent-class");

        assertTrue(emptyList.isEmpty());

        // Directly test handleParsing via parseDocument with no matching elements
        FreeWebNovel parser = new FreeWebNovel("freewebnovel.com", new HashSet<>());
        StringBuffer result = parser.parseDocument(doc);

        assertNotNull(result);
        assertTrue(result.length() > 0);
    }

    private String loadFixture(String filename) throws Exception {
        InputStream is = InstrumentationRegistry.getInstrumentation()
                .getContext().getAssets().open(filename);
        byte[] bytes = new byte[is.available()];
        is.read(bytes);
        is.close();
        return new String(bytes);
    }
}
