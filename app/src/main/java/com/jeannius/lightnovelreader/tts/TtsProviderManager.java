package com.jeannius.lightnovelreader.tts;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

public class TtsProviderManager {
    private static final String PREF_KEY_PROVIDER = "tts_provider_preference";
    public static final String PROVIDER_S1_MINI = "s1_mini";
    public static final String PROVIDER_VOICE_ALOUD = "voice_aloud_reader";
    public static final String PROVIDER_ALWAYS_ASK = "always_ask";

    public interface ProviderCallback {
        void onS1MiniSelected();
        void onVoiceAloudSelected();
    }

    private final SharedPreferences prefs;

    public TtsProviderManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences("tts_config", Context.MODE_PRIVATE);
    }

    public String getPreferredProvider() {
        return prefs.getString(PREF_KEY_PROVIDER, PROVIDER_ALWAYS_ASK);
    }

    public void setPreferredProvider(String provider) {
        prefs.edit().putString(PREF_KEY_PROVIDER, provider).apply();
    }

    public void resolveProvider(Context context, ProviderCallback callback) {
        String preferred = getPreferredProvider();
        if (PROVIDER_S1_MINI.equals(preferred)) {
            callback.onS1MiniSelected();
        } else if (PROVIDER_VOICE_ALOUD.equals(preferred)) {
            callback.onVoiceAloudSelected();
        } else {
            showProviderDialog(context, callback);
        }
    }

    public void showProviderDialog(Context context, ProviderCallback callback) {
        String[] options = {"Use S1-mini Server", "Use Voice Aloud Reader", "Always ask"};
        new AlertDialog.Builder(context)
                .setTitle("Choose TTS Provider")
                .setItems(options, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            setPreferredProvider(PROVIDER_S1_MINI);
                            callback.onS1MiniSelected();
                            break;
                        case 1:
                            setPreferredProvider(PROVIDER_VOICE_ALOUD);
                            callback.onVoiceAloudSelected();
                            break;
                        case 2:
                            setPreferredProvider(PROVIDER_ALWAYS_ASK);
                            // Don't recursively reopen — dismiss and do nothing this time.
                            // Next TTS action will show the dialog again since preference is "always_ask".
                            break;
                    }
                })
                .setCancelable(true)
                .show();
    }

    public void suggestFallback(Context context, String reason, ProviderCallback callback) {
        new AlertDialog.Builder(context)
                .setTitle("TTS Server Issue")
                .setMessage(reason + "\n\nUse Voice Aloud Reader instead?")
                .setPositiveButton("Yes", (dialog, which) -> callback.onVoiceAloudSelected())
                .setNegativeButton("Cancel", null)
                .show();
    }
}
