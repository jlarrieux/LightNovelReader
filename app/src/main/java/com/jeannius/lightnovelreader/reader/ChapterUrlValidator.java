package com.jeannius.lightnovelreader.reader;

import java.net.URL;

/** Pure URL syntax check shared by the reader and replay-copy start prompt. */
public final class ChapterUrlValidator {
    private ChapterUrlValidator() {}

    public static boolean isValid(String value) {
        if (value == null || value.isEmpty()) return false;
        try {
            new URL(value).toURI();
            return true;
        } catch (Exception error) {
            return false;
        }
    }
}
