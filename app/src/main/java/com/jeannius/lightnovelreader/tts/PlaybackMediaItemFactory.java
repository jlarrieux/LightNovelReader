package com.jeannius.lightnovelreader.tts;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import com.jeannius.lightnovelreader.sync.ChapterLabelExtractor;

/** Builds playback items with the chapter metadata exposed to media-session controllers. */
final class PlaybackMediaItemFactory {
    private PlaybackMediaItemFactory() {}

    static MediaItem create(String uri, String novelName, String chapterLabel) {
        String extractedChapter = ChapterLabelExtractor.extractChapterFromTitle(chapterLabel);
        String title = extractedChapter != null ? extractedChapter : readableChapterLabel(
                chapterLabel, novelName);
        Integer trackNumber = extractTrackNumber(extractedChapter);
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(novelName)
                .setAlbumTitle(novelName);
        if (trackNumber != null) metadata.setTrackNumber(trackNumber);
        return new MediaItem.Builder().setUri(uri).setMediaMetadata(metadata.build()).build();
    }

    static String novelNameFromTitleAndHost(String titleAndHost, String extractedChapter) {
        if (titleAndHost == null || titleAndHost.isEmpty()) return "Light Novel Reader";
        String novelName = titleAndHost;
        if (extractedChapter != null) {
            String lower = titleAndHost.toLowerCase();
            int marker = lower.indexOf("chapter");
            if (marker < 0) marker = lower.indexOf("ch.");
            if (marker < 0) marker = lower.indexOf("ch ");
            if (marker > 0) novelName = titleAndHost.substring(0, marker);
        }
        novelName = novelName.trim();
        while (novelName.endsWith("-") || novelName.endsWith(".")) {
            novelName = novelName.substring(0, novelName.length() - 1).trim();
        }
        int hostSeparator = novelName.lastIndexOf(" - ");
        if (hostSeparator > 0) novelName = novelName.substring(0, hostSeparator).trim();
        return novelName.isEmpty() ? "Light Novel Reader" : novelName;
    }

    private static String readableChapterLabel(String chapterLabel, String novelName) {
        if (chapterLabel == null || chapterLabel.isEmpty()
                || chapterLabel.contains("://")) {
            return novelName == null || novelName.isEmpty() ? "Light Novel Reader" : novelName;
        }
        return chapterLabel;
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
