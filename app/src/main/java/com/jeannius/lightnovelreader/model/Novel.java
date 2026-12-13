package com.jeannius.lightnovelreader.model;

public class Novel {
    public enum Status {
        READING("Currently Reading"),
        COMPLETED("Completed"),
        DROPPED("Dropped"),
        PLAN_TO_READ("Plan to Read");
        
        private final String displayName;
        
        Status(String displayName) {
            this.displayName = displayName;
        }
        
        public String getDisplayName() {
            return displayName;
        }
    }
    
    private long id;
    private String title;
    private String url;
    private String currentChapter;
    private long lastReadDate;
    private long dateAdded;
    private Status status;
    private String personalNotes;
    private Long replayOfNovelId;
    private String replayStartChapterUrl;
    private String replayPreviousChapterUrl;
    private String replayNextChapterUrl;
    
    public Novel() {
        this.status = Status.READING; // Default status
        this.lastReadDate = System.currentTimeMillis();
        this.dateAdded = System.currentTimeMillis();
        this.personalNotes = "";
    }
    
    public Novel(String title, String url) {
        this();
        this.title = title;
        this.url = url;
    }
    
    // Getters and Setters
    public long getId() {
        return id;
    }
    
    public void setId(long id) {
        this.id = id;
    }
    
    public String getTitle() {
        return title;
    }
    
    public void setTitle(String title) {
        this.title = title;
    }
    
    public String getUrl() {
        return url;
    }
    
    public void setUrl(String url) {
        this.url = url;
    }
    
    public String getCurrentChapter() {
        return currentChapter;
    }
    
    public void setCurrentChapter(String currentChapter) {
        this.currentChapter = currentChapter;
    }
    
    public long getLastReadDate() {
        return lastReadDate;
    }
    
    public void setLastReadDate(long lastReadDate) {
        this.lastReadDate = lastReadDate;
    }
    
    public Status getStatus() {
        return status;
    }
    
    public void setStatus(Status status) {
        this.status = status;
    }
    
    public String getStatusDisplayName() {
        return status.getDisplayName();
    }
    
    public long getDateAdded() {
        return dateAdded;
    }
    
    public void setDateAdded(long dateAdded) {
        this.dateAdded = dateAdded;
    }
    
    public String getPersonalNotes() {
        return personalNotes;
    }
    
    public void setPersonalNotes(String personalNotes) {
        this.personalNotes = personalNotes;
    }

    public boolean isReplayCopy() {
        return replayOfNovelId != null;
    }

    public Long getReplayOfNovelId() {
        return replayOfNovelId;
    }

    public void setReplayOfNovelId(Long replayOfNovelId) {
        this.replayOfNovelId = replayOfNovelId;
    }

    public String getReplayStartChapterUrl() {
        return replayStartChapterUrl;
    }

    public void setReplayStartChapterUrl(String replayStartChapterUrl) {
        this.replayStartChapterUrl = replayStartChapterUrl;
    }

    public String getReplayPreviousChapterUrl() {
        return replayPreviousChapterUrl;
    }

    public void setReplayPreviousChapterUrl(String replayPreviousChapterUrl) {
        this.replayPreviousChapterUrl = replayPreviousChapterUrl;
    }

    public String getReplayNextChapterUrl() {
        return replayNextChapterUrl;
    }

    public void setReplayNextChapterUrl(String replayNextChapterUrl) {
        this.replayNextChapterUrl = replayNextChapterUrl;
    }
}
