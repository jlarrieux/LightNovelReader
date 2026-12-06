package com.jeannius.lightnovelreader.sync;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NovelUrlExtractorTest {

    @Test
    public void nullInputReturnsEmptyString() {
        assertEquals("", NovelUrlExtractor.extractNovelBaseUrl(null));
    }

    @Test
    public void emptyInputReturnsEmptyString() {
        assertEquals("", NovelUrlExtractor.extractNovelBaseUrl(""));
    }

    @Test
    public void whitespaceOnlyInputReturnsUnchanged() {
        assertEquals("   ", NovelUrlExtractor.extractNovelBaseUrl("   "));
    }

    @Test
    public void unparseableInputReturnsUnchanged() {
        assertEquals("not a url", NovelUrlExtractor.extractNovelBaseUrl("not a url"));
    }

    @Test
    public void twoSegmentUrlStripsFinalSegment() {
        assertEquals(
                "https://lightnovelreader.me/chrysalis",
                NovelUrlExtractor.extractNovelBaseUrl("https://lightnovelreader.me/chrysalis/chapter-42"));
    }

    @Test
    public void threeSegmentUrlStripsFinalSegment() {
        assertEquals(
                "https://example.com/novel/my-story",
                NovelUrlExtractor.extractNovelBaseUrl("https://example.com/novel/my-story/ch-1"));
    }

    @Test
    public void singleSegmentUrlReturnsUnchanged() {
        assertEquals(
                "https://example.com/novel",
                NovelUrlExtractor.extractNovelBaseUrl("https://example.com/novel"));
    }

    @Test
    public void trailingSlashIsStrippedThenSegmentStripped() {
        assertEquals(
                "https://host/a",
                NovelUrlExtractor.extractNovelBaseUrl("https://host/a/b/"));
    }

    @Test
    public void urlWithNoPathReturnsUnchanged() {
        assertEquals("https://host", NovelUrlExtractor.extractNovelBaseUrl("https://host"));
    }

    @Test
    public void urlWithOnlySlashPathReturnsUnchanged() {
        assertEquals("https://host/", NovelUrlExtractor.extractNovelBaseUrl("https://host/"));
    }

    @Test
    public void portIsPreserved() {
        assertEquals(
                "http://localhost:8080/novel",
                NovelUrlExtractor.extractNovelBaseUrl("http://localhost:8080/novel/ch-1"));
    }

    @Test
    public void noPortMeansNoPortInOutput() {
        assertEquals(
                "https://host/a",
                NovelUrlExtractor.extractNovelBaseUrl("https://host/a/b"));
    }

    @Test
    public void queryAndFragmentAreDropped() {
        assertEquals(
                "https://example.com/novel",
                NovelUrlExtractor.extractNovelBaseUrl("https://example.com/novel/ch-1?ref=x#top"));
    }

    @Test
    public void userinfoIsDropped() {
        assertEquals(
                "https://host/a",
                NovelUrlExtractor.extractNovelBaseUrl("https://user:pass@host/a/b"));
    }

    @Test
    public void percentEncodedSegmentsPreservedVerbatim() {
        assertEquals(
                "https://host/a%2Fb",
                NovelUrlExtractor.extractNovelBaseUrl("https://host/a%2Fb/ch-1"));
    }

    @Test
    public void ipv6HostWithPortPreserved() {
        String result = NovelUrlExtractor.extractNovelBaseUrl("http://[::1]:8080/novel/ch-1");
        assertEquals("http://[::1]:8080/novel", result);
    }

    @Test
    public void schemelessInputReturnsUnchanged() {
        assertEquals("//host/a/b", NovelUrlExtractor.extractNovelBaseUrl("//host/a/b"));
    }

    @Test
    public void portZeroProducesNoPortInOutput() {
        assertEquals("http://host/a", NovelUrlExtractor.extractNovelBaseUrl("http://host:0/a/b"));
    }

    @Test
    public void schemeWithoutHostReturnsUnchanged() {
        assertEquals("file:/a/b", NovelUrlExtractor.extractNovelBaseUrl("file:/a/b"));
    }

    @Test
    public void multiLevelTrailingSlashCollapsesOnce() {
        assertEquals("https://host/a", NovelUrlExtractor.extractNovelBaseUrl("https://host/a/b/"));
    }

    @Test
    public void opaqueUriWithNullPathReturnsInputUnchanged() {
        assertEquals("mailto:user@example.com",
                NovelUrlExtractor.extractNovelBaseUrl("mailto:user@example.com"));
    }

    @Test
    public void royalRoadNovelAndChapterRouteShapesCanonicalize() {
        String[] inputs = {
                "https://www.royalroad.com/fiction/22518",
                "https://www.royalroad.com/fiction/22518/chrysalis",
                "https://www.royalroad.com/fiction/22518/chapter/2857408",
                "https://www.royalroad.com/fiction/22518/chapter/2857408/prologue",
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408",
                "https://www.royalroad.com/fiction/22518/chrysalis/chapter/2857408/chapter-1709"
        };
        String[] expected = {
                "https://www.royalroad.com/fiction/22518",
                "https://www.royalroad.com/fiction/22518/chrysalis",
                "https://www.royalroad.com/fiction/22518",
                "https://www.royalroad.com/fiction/22518",
                "https://www.royalroad.com/fiction/22518/chrysalis",
                "https://www.royalroad.com/fiction/22518/chrysalis"
        };

        for (int i = 0; i < inputs.length; i++) {
            assertEquals("route " + inputs[i], expected[i],
                    NovelUrlExtractor.extractNovelBaseUrl(inputs[i]));
        }
    }

    @Test
    public void royalRoadHostUsesDnsLabelBoundaryAndCanonicalOrigin() {
        assertEquals("https://www.royalroad.com/fiction/22518/chrysalis",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "https://WWW.RoyalRoad.com:8443/fiction/22518/chrysalis/chapter/2857408"));
        assertEquals("https://www.royalroad.com/fiction/22518/chrysalis",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "http://reader.royalroad.com/fiction/22518/chrysalis"));
        assertEquals("https://royalroad.com.example/fiction/22518/chrysalis/chapter",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "https://royalroad.com.example/fiction/22518/chrysalis/chapter/2857408"));
    }

    @Test
    public void royalRoadPreservesRawSlugAndIgnoresQueryFragmentAndTrailingSlash() {
        assertEquals("https://www.royalroad.com/fiction/22518/a%2Fb",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "https://www.royalroad.com/fiction/22518/a%2Fb/chapter/2857408/chapter-1/?ref=x#top"));
        assertEquals("https://www.royalroad.com/fiction/22518/slug%2fpart",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "https://www.royalroad.com/fiction/22518/slug%2fpart/?page=2#chapter"));
    }

    @Test
    public void unsupportedRoyalRoadPathsRemainUnchanged() {
        String[] inputs = {
                "https://www.royalroad.com/fiction/not-numeric/slug/chapter/2857408",
                "https://www.royalroad.com/fiction/22518/chapter",
                "https://www.royalroad.com/fiction/22518/chapter/not-numeric",
                "https://www.royalroad.com/fiction/22518//chapter/2857408",
                "https://www.royalroad.com/fiction/22518/slug/chapter/2857408/part/extra",
                "https://www.royalroad.com/fiction/٢٢٥١٨/slug",
                "https://www.royalroad.com/fiction/22518/chapter/2857408//"
        };

        for (String input : inputs) {
            assertEquals("unsupported path " + input, input,
                    NovelUrlExtractor.extractNovelBaseUrl(input));
        }
    }

    @Test
    public void genericAndFreewebnovelExtractionRemainUnchanged() {
        assertEquals("https://freewebnovel.com/novel/defiance",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "https://freewebnovel.com/novel/defiance/chapter-1355"));
        assertEquals("https://example.com/novel/my-story",
                NovelUrlExtractor.extractNovelBaseUrl(
                        "https://example.com/novel/my-story/ch-1"));
    }
}
