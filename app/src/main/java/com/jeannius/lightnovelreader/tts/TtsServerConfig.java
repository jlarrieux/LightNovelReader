package com.jeannius.lightnovelreader.tts;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.net.InetAddress;
import java.net.UnknownHostException;

public class TtsServerConfig {
    private static final String PREF_KEY_SERVER_URL = "tts_server_url";
    private static final String DEFAULT_SERVER_URL = "http://10.0.100.1:8880";

    private static TtsServerConfig instance;
    private final SharedPreferences prefs;

    private TtsServerConfig(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences("tts_config", Context.MODE_PRIVATE);
    }

    public static synchronized TtsServerConfig getInstance(Context context) {
        if (instance == null) {
            instance = new TtsServerConfig(context);
        }
        return instance;
    }

    public String getBaseUrl() {
        return prefs.getString(PREF_KEY_SERVER_URL, DEFAULT_SERVER_URL);
    }

    /**
     * Validates and saves a new server URL. Returns null on success, or an error message on failure.
     */
    public String validateAndSave(String url) {
        if (url == null || url.trim().isEmpty()) {
            return "URL cannot be empty";
        }

        Uri uri = Uri.parse(url.trim());
        String scheme = uri.getScheme();
        if (scheme == null || (!scheme.equals("http") && !scheme.equals("https"))) {
            return "URL must start with http:// or https://";
        }

        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            return "URL must have a valid host";
        }

        // Check HTTPS downgrade
        String currentUrl = getBaseUrl();
        Uri currentUri = Uri.parse(currentUrl);
        if ("https".equals(currentUri.getScheme()) && "http".equals(scheme)) {
            return "Cannot downgrade from HTTPS to HTTP";
        }

        // Validate private IP
        if (!isPrivateHost(host)) {
            return "Server must be on a private network (RFC 1918) or localhost";
        }

        prefs.edit().putString(PREF_KEY_SERVER_URL, url.trim()).apply();
        return null;
    }

    static boolean isPrivateHost(String host) {
        if ("localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host)) {
            return true;
        }
        try {
            InetAddress addr = InetAddress.getByName(host);
            return addr.isSiteLocalAddress() || addr.isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
