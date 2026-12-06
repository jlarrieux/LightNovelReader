package com.jeannius.lightnovelreader.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.net.URI;
import java.util.Locale;

public final class NovelUrlExtractor {
    private static final String ROYALROAD_HOST = "royalroad.com";
    private static final String ROYALROAD_ORIGIN = "https://www.royalroad.com";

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
            if (isRoyalRoadHost(uri.getHost())) {
                String royalRoadNovelUrl = extractRoyalRoadNovelUrl(uri);
                return royalRoadNovelUrl != null ? royalRoadNovelUrl : chapterUrl;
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

    /**
     * Returns the canonical novel URL only when {@code chapterUrl} has a recognized
     * Royal Road route. Other hosts and unsupported Royal Road paths return null.
     */
    @Nullable
    public static String extractRecognizedRoyalRoadNovelUrl(@Nullable String chapterUrl) {
        if (chapterUrl == null || chapterUrl.isEmpty()) {
            return null;
        }
        try {
            return extractRoyalRoadNovelUrl(new URI(chapterUrl));
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static String extractRoyalRoadNovelUrl(@NonNull URI uri) {
        if (!isRoyalRoadHost(uri.getHost())) {
            return null;
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            return null;
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }

        String[] segments = path.split("/", -1);
        if (segments.length < 3 || !segments[0].isEmpty()
                || !"fiction".equals(segments[1]) || !isAsciiDigits(segments[2])) {
            return null;
        }
        for (int i = 3; i < segments.length; i++) {
            if (segments[i].isEmpty()) {
                return null;
            }
        }

        String fictionPath = "/fiction/" + segments[2];
        if (segments.length == 3) {
            return ROYALROAD_ORIGIN + fictionPath;
        }

        if (segments.length == 4) {
            if ("chapter".equals(segments[3])) {
                return null;
            }
            return ROYALROAD_ORIGIN + fictionPath + "/" + segments[3];
        }

        if ("chapter".equals(segments[3])) {
            if ((segments.length == 5 || segments.length == 6)
                    && isAsciiDigits(segments[4])) {
                return ROYALROAD_ORIGIN + fictionPath;
            }
            return null;
        }

        String novelPath = fictionPath + "/" + segments[3];
        if (segments.length == 6 && "chapter".equals(segments[4])
                && isAsciiDigits(segments[5])) {
            return ROYALROAD_ORIGIN + novelPath;
        }
        if (segments.length == 7 && "chapter".equals(segments[4])
                && isAsciiDigits(segments[5])) {
            return ROYALROAD_ORIGIN + novelPath;
        }
        return null;
    }

    private static boolean isRoyalRoadHost(@Nullable String host) {
        if (host == null) {
            return false;
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        return ROYALROAD_HOST.equals(normalizedHost)
                || normalizedHost.endsWith("." + ROYALROAD_HOST);
    }

    private static boolean isAsciiDigits(@NonNull String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character < '0' || character > '9') {
                return false;
            }
        }
        return true;
    }
}
