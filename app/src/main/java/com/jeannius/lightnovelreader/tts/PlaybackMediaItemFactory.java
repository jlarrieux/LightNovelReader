package com.jeannius.lightnovelreader.tts;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import com.jeannius.lightnovelreader.sync.ChapterLabelExtractor;

/** Builds playback items with the chapter metadata exposed to media-session controllers. */
final class PlaybackMediaItemFactory {
    private PlaybackMediaItemFactory() {}

    static MediaItem create(String uri, String novelName, String chapterLabel) {
        String extractedChapter = ChapterLabelExtractor.extractChapterFromTitle(chapterLabel);
        String title = extractedChapter != null ? extractedChapter : chapterLabel;
        Integer trackNumber = extractTrackNumber(extractedChapter);
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(novelName)
                .setAlbumTitle(novelName);
        if (trackNumber != null) metadata.setTrackNumber(trackNumber);
        return new MediaItem.Builder().setUri(uri).setMediaMetadata(metadata.build()).build();
    }

    private static Integer extractTrackNumber(String chapterLabel) {
        if (chapterLabel == null) return null;
        int start = 0;
        while (start < chapterLabel.length() && !Character.isDigit(chapterLabel.charAt(start))) {
            start++;
        }
        if (start == chapterLabel.length()) return null;
        int end = start;
        while (end < chapterLabel.length() && Character.isDigit(chapterLabel.charAt(end))) end++;
        try {
            return Integer.valueOf(chapterLabel.substring(start, end));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
