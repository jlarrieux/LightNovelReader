package com.jeannius.lightnovelreader.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URI;

public final class NovelUrlExtractor {

    private NovelUrlExtractor() {}

    @NonNull
    public static String extractNovelBaseUrl(@Nullable String chapterUrl) {
        if (chapterUrl == null || chapterUrl.isEmpty()) {
            return "";
        }
        try {
            URI uri = new URI(chapterUrl);
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                return chapterUrl;
            }
            if (path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            if (path.isEmpty()) {
                return chapterUrl;
            }
            int lastSlash = path.lastIndexOf('/');
            String scheme = uri.getScheme();
            String host = uri.getHost();
            int port = uri.getPort();
            if (scheme == null || host == null) {
                return chapterUrl;
            }
            String portPart = port > 0 ? ":" + port : "";
            if (lastSlash <= 0) {
                return scheme + "://" + host + portPart + path;
            }
            String parentPath = path.substring(0, lastSlash);
            return scheme + "://" + host + portPart + parentPath;
        } catch (Exception e) {
            return chapterUrl;
        }
    }
}
