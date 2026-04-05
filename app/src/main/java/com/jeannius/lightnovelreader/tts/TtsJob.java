package com.jeannius.lightnovelreader.tts;

public final class TtsJob {
    private final String jobId;
    private final TtsJobStatus status;
    private final int progress;
    private final String error;
    private final String createdAt;

    public TtsJob(String jobId, TtsJobStatus status, int progress, String error, String createdAt) {
        this.jobId = jobId;
        this.status = status;
        this.progress = progress;
        this.error = error;
        this.createdAt = createdAt;
    }

    public String getJobId() {
        return jobId;
    }

    public TtsJobStatus getStatus() {
        return status;
    }

    public int getProgress() {
        return progress;
    }

    public String getError() {
        return error;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public boolean isTerminal() {
        return status.isTerminal();
    }
}
