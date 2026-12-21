package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import androidx.media3.common.MediaItem;

import org.junit.Test;

public class PlaybackMediaItemFactoryTest {

    @Test
    public void createsItemWithChapterAndNovelMetadata() {
        MediaItem item = PlaybackMediaItemFactory.create("file:///chapter.mp3",
                "My Novel", "Chapter 12: The Start");

        assertEquals("Chapter 12", item.mediaMetadata.title.toString());
        assertEquals("My Novel", item.mediaMetadata.artist.toString());
        assertEquals("My Novel", item.mediaMetadata.albumTitle.toString());
        assertEquals(Integer.valueOf(12), item.mediaMetadata.trackNumber);
    }

    @Test
    public void omitsTrackNumberWhenChapterNumberCannotBeExtracted() {
        MediaItem item = PlaybackMediaItemFactory.create("file:///chapter.mp3",
                "My Novel", "Prologue");

        assertEquals("Prologue", item.mediaMetadata.title.toString());
        assertNull(item.mediaMetadata.trackNumber);
    }

    @Test
    public void usesNovelNameInsteadOfUrlWhenChapterLabelIsUnavailable() {
        MediaItem item = PlaybackMediaItemFactory.create("file:///chapter.mp3",
                "My Novel", "https://example.com/novel/chapter");

        assertEquals("My Novel", item.mediaMetadata.title.toString());
        assertEquals("My Novel", item.mediaMetadata.artist.toString());
    }

    @Test
    public void derivesNovelNameForEverySupportedChapterMarker() {
        assertEquals("My Novel", PlaybackMediaItemFactory.novelNameFromTitleAndHost(
                "My Novel - example.com - Ch. 12: Start", "Chapter 12"));
        assertEquals("My Novel", PlaybackMediaItemFactory.novelNameFromTitleAndHost(
                "My Novel - example.com - Ch 13: Start", "Chapter 13"));
    }
}
