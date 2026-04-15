package com.jeannius.lightnovelreader.sync;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class ReadingPositionSyncClient {
    private static final String TAG = "ReadingPositionSync";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    public interface SyncCallback {
        void onResult(@NonNull String novelUrl, boolean success, int httpCode, @Nullable Throwable error);
    }

    private final String baseUrl;
    private final String deviceId;
    private final OkHttpClient httpClient;

    public ReadingPositionSyncClient(@NonNull Context context, @NonNull String baseUrl) {
        this.baseUrl = baseUrl;
        this.deviceId = Build.MODEL + "_" +
                Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build();
    }

    ReadingPositionSyncClient(@NonNull String baseUrl, @NonNull String deviceId, @NonNull OkHttpClient httpClient) {
        this.baseUrl = baseUrl;
        this.deviceId = deviceId;
        this.httpClient = httpClient;
    }

    public void syncPosition(@NonNull String novelUrl,
                             @NonNull String novelTitle,
                             @NonNull String currentChapterUrl,
                             @Nullable String previousChapterUrl,
                             @Nullable String nextChapterUrl) {
        syncPosition(novelUrl, novelTitle, currentChapterUrl, previousChapterUrl, nextChapterUrl, null);
    }

    public void syncPosition(@NonNull String novelUrl,
                             @NonNull String novelTitle,
                             @NonNull String currentChapterUrl,
                             @Nullable String previousChapterUrl,
                             @Nullable String nextChapterUrl,
                             @Nullable SyncCallback callback) {
        final String url = baseUrl + "/api/reading-position";
        try {
            JSONObject json = new JSONObject();
            json.put("novel_url", novelUrl);
            json.put("novel_title", novelTitle);
            json.put("current_chapter_url", currentChapterUrl);
            json.put("previous_chapter_url", previousChapterUrl != null ? previousChapterUrl : JSONObject.NULL);
            json.put("next_chapter_url", nextChapterUrl != null ? nextChapterUrl : JSONObject.NULL);
            json.put("timestamp", TIMESTAMP_FORMAT.format(Instant.now()));
            json.put("device_id", deviceId);

            Request request = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(json.toString(), JSON))
                    .build();

            httpClient.newCall(request).enqueue(new Callback() {
                @Override
                public void onFailure(@NonNull Call call, @NonNull IOException e) {
                    Log.w(TAG, "sync failed for " + url + " — " + e.getClass().getSimpleName());
                    if (callback != null) {
                        callback.onResult(novelUrl, false, -1, e);
                    }
                }

                @Override
                public void onResponse(@NonNull Call call, @NonNull Response response) {
                    int code = response.code();
                    response.close();
                    boolean success = code >= 200 && code < 300;
                    if (success) {
                        Log.d(TAG, "sync " + url + " — " + code);
                    } else {
                        Log.w(TAG, "sync " + url + " — HTTP " + code);
                    }
                    if (callback != null) {
                        callback.onResult(novelUrl, success, code, null);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "failed to build sync request — " + t.getClass().getSimpleName());
            if (callback != null) {
                callback.onResult(novelUrl, false, -1, t);
            }
        }
    }
}
