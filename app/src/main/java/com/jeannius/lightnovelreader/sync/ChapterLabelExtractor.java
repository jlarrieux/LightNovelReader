package com.jeannius.lightnovelreader.sync;

/** Pure extraction of the chapter label already used by canonical position saves. */
public final class ChapterLabelExtractor {
    private ChapterLabelExtractor() {}

    public static String extractChapterFromTitle(String title) {
        if (title == null || title.isEmpty()) return null;
        String lowerTitle = title.toLowerCase();
        int chapterIndex = lowerTitle.indexOf("chapter");
        if (chapterIndex == -1) chapterIndex = lowerTitle.indexOf("ch.");
        if (chapterIndex == -1) chapterIndex = lowerTitle.indexOf("ch ");
        if (chapterIndex == -1) return null;

        String afterChapter = title.substring(chapterIndex);
        int digitStart = -1;
        for (int i = 0; i < afterChapter.length(); i++) {
            if (Character.isDigit(afterChapter.charAt(i))) {
                digitStart = i;
                break;
            }
        }
        if (digitStart == -1) return null;

        int digitEnd = digitStart;
        while (digitEnd < afterChapter.length()
                && (Character.isDigit(afterChapter.charAt(digitEnd))
                || afterChapter.charAt(digitEnd) == '.'
                || afterChapter.charAt(digitEnd) == '-')) {
            digitEnd++;
        }
        return digitEnd > digitStart
                ? "Chapter " + afterChapter.substring(digitStart, digitEnd) : null;
    }
}
