package com.jeannius.lightnovelreader.tts;

public interface PlaybackStateListener {
    void onPlaybackStateChanged(TtsPlaybackState state, String chapterUrl);
    void onPlaybackProgressChanged(String chapterUrl, long positionMs, long durationMs);
}
