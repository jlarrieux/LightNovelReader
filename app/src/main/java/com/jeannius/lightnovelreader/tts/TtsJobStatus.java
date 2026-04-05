package com.jeannius.lightnovelreader.tts;

public enum TtsJobStatus {
    QUEUED("queued"),
    PROCESSING("processing"),
    COMPLETED("completed"),
    FAILED("failed"),
    CANCELED("canceled"),
    UNKNOWN("unknown");

    private final String value;

    TtsJobStatus(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELED || this == UNKNOWN;
    }

    public static TtsJobStatus fromStatusString(String status) {
        if (status == null) {
            return UNKNOWN;
        }
        for (TtsJobStatus s : values()) {
            if (s.value.equals(status)) {
                return s;
            }
        }
        return UNKNOWN;
    }
}
