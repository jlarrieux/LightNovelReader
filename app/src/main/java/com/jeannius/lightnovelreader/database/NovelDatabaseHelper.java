package com.jeannius.lightnovelreader.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteStatement;
import android.database.sqlite.SQLiteOpenHelper;

import com.jeannius.lightnovelreader.model.Novel;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;
import com.jeannius.lightnovelreader.utils.ReplayCopyDatabaseSnapshot;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import androidx.annotation.VisibleForTesting;

public class NovelDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "novels.db";
    private static final int DATABASE_VERSION = 6;

    private static NovelDatabaseHelper instance;
    private Context context;

    public static synchronized NovelDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            instance = new NovelDatabaseHelper(context.getApplicationContext());
        }
        return instance;
    }

    @VisibleForTesting
    public static void resetForTesting() {
        instance = null;
    }

    // Table name
    private static final String TABLE_NOVELS = "novels";
    
    // Column names
    private static final String COLUMN_ID = "id";
    private static final String COLUMN_TITLE = "title";
    private static final String COLUMN_URL = "url";
    private static final String COLUMN_CURRENT_CHAPTER = "current_chapter";
    private static final String COLUMN_LAST_READ_DATE = "last_read_date";
    private static final String COLUMN_DATE_ADDED = "date_added";
    private static final String COLUMN_STATUS = "status";
    private static final String COLUMN_PERSONAL_NOTES = "personal_notes";
    private static final String COLUMN_REPLAY_OF_NOVEL_ID = "replay_of_novel_id";
    private static final String COLUMN_REPLAY_START_CHAPTER_URL = "replay_start_chapter_url";
    private static final String COLUMN_REPLAY_PREVIOUS_CHAPTER_URL = "replay_previous_chapter_url";
    private static final String COLUMN_REPLAY_NEXT_CHAPTER_URL = "replay_next_chapter_url";
    private static final String INDEX_REPLAY_PARENT = "index_novels_replay_of_novel_id";
    
    // Create table SQL
    private static final String CREATE_TABLE_NOVELS = "CREATE TABLE " + TABLE_NOVELS + "("
            + COLUMN_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
            + COLUMN_TITLE + " TEXT NOT NULL UNIQUE,"
            + COLUMN_URL + " TEXT NOT NULL,"
            + COLUMN_CURRENT_CHAPTER + " TEXT,"
            + COLUMN_LAST_READ_DATE + " INTEGER,"
            + COLUMN_DATE_ADDED + " INTEGER,"
            + COLUMN_STATUS + " TEXT NOT NULL,"
            + COLUMN_PERSONAL_NOTES + " TEXT,"
            + COLUMN_REPLAY_OF_NOVEL_ID + " INTEGER REFERENCES " + TABLE_NOVELS + "("
            + COLUMN_ID + ") ON DELETE CASCADE,"
            + COLUMN_REPLAY_START_CHAPTER_URL + " TEXT,"
            + COLUMN_REPLAY_PREVIOUS_CHAPTER_URL + " TEXT,"
            + COLUMN_REPLAY_NEXT_CHAPTER_URL + " TEXT"
            + ")";

    private static final String CREATE_REPLAY_PARENT_INDEX = "CREATE UNIQUE INDEX "
            + INDEX_REPLAY_PARENT + " ON " + TABLE_NOVELS + "("
            + COLUMN_REPLAY_OF_NOVEL_ID + ")";
    
    public NovelDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        this.context = context;
    }

    @VisibleForTesting
    public NovelDatabaseHelper(Context context, String databaseName) {
        super(context, databaseName, null, DATABASE_VERSION);
        this.context = context;
    }
    
    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(createTableSql());
        db.execSQL(createReplayParentIndexSql());
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        configureForeignKeys(db);
    }
    
    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // Add date_added column to existing table
            db.execSQL("ALTER TABLE " + TABLE_NOVELS + " ADD COLUMN " + COLUMN_DATE_ADDED + " INTEGER DEFAULT " + System.currentTimeMillis());
        }
        if (oldVersion < 3) {
            // Add personal_notes column to existing table
            db.execSQL("ALTER TABLE " + TABLE_NOVELS + " ADD COLUMN " + COLUMN_PERSONAL_NOTES + " TEXT DEFAULT ''");
        }
        if (oldVersion < 4) {
            // Migration to use title as unique key instead of URL
            migrateTitleAsUniqueKey(db);
        }
        if (oldVersion < 5) {
            for (String statement : replayVersionFiveMigrationSql()) {
                db.execSQL(statement);
            }
        }
        if (oldVersion < 6) {
            for (String statement : replayVersionSixMigrationSql()) {
                db.execSQL(statement);
            }
        }
    }

    @VisibleForTesting
    static String createTableSql() {
        return CREATE_TABLE_NOVELS;
    }

    @VisibleForTesting
    static int databaseVersion() {
        return DATABASE_VERSION;
    }

    @VisibleForTesting
    static String createReplayParentIndexSql() {
        return CREATE_REPLAY_PARENT_INDEX;
    }

    @VisibleForTesting
    static List<String> replayVersionFiveMigrationSql() {
        return Arrays.asList(
                "ALTER TABLE " + TABLE_NOVELS + " ADD COLUMN "
                        + COLUMN_REPLAY_OF_NOVEL_ID + " INTEGER REFERENCES " + TABLE_NOVELS
                        + "(" + COLUMN_ID + ") ON DELETE CASCADE",
                "ALTER TABLE " + TABLE_NOVELS + " ADD COLUMN "
                        + COLUMN_REPLAY_PREVIOUS_CHAPTER_URL + " TEXT",
                "ALTER TABLE " + TABLE_NOVELS + " ADD COLUMN "
                        + COLUMN_REPLAY_NEXT_CHAPTER_URL + " TEXT",
                createReplayParentIndexSql());
    }

    @VisibleForTesting
    static List<String> replayVersionSixMigrationSql() {
        return Arrays.asList("ALTER TABLE " + TABLE_NOVELS + " ADD COLUMN "
                + COLUMN_REPLAY_START_CHAPTER_URL + " TEXT");
    }

    @VisibleForTesting
    static void configureForeignKeys(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @VisibleForTesting
    static String canonicalRowsOnly(String selection) {
        String canonicalFilter = COLUMN_REPLAY_OF_NOVEL_ID + " IS NULL";
        if (selection == null || selection.trim().isEmpty()) {
            return canonicalFilter;
        }
        return "(" + selection + ") AND " + canonicalFilter;
    }

    @VisibleForTesting
    static String replayCopyRowByIdSelection() {
        return COLUMN_ID + " = ? AND " + COLUMN_REPLAY_OF_NOVEL_ID + " IS NOT NULL";
    }

    @VisibleForTesting
    static String replayCopyStartSelection() {
        return replayCopyRowByIdSelection() + " AND "
                + COLUMN_REPLAY_START_CHAPTER_URL + " IS NULL";
    }

    @VisibleForTesting
    static String replayCopyPositionSelection() {
        return replayCopyRowByIdSelection() + " AND "
                + COLUMN_REPLAY_START_CHAPTER_URL + " IS NOT NULL";
    }

    @VisibleForTesting
    static String replayCopyResetSql() {
        return "UPDATE " + TABLE_NOVELS + " SET "
                + COLUMN_URL + " = " + COLUMN_REPLAY_START_CHAPTER_URL + ", "
                + COLUMN_CURRENT_CHAPTER + " = NULL, "
                + COLUMN_LAST_READ_DATE + " = ?, "
                + COLUMN_REPLAY_PREVIOUS_CHAPTER_URL + " = NULL, "
                + COLUMN_REPLAY_NEXT_CHAPTER_URL + " = NULL WHERE "
                + replayCopyPositionSelection();
    }

    @VisibleForTesting
    static String snapshotDeleteReplayCopiesSql() {
        return "DELETE FROM " + TABLE_NOVELS + " WHERE "
                + COLUMN_REPLAY_OF_NOVEL_ID + " IS NOT NULL";
    }

    @VisibleForTesting
    static String snapshotFindReplayCopiesSql() {
        return "SELECT 1 FROM " + TABLE_NOVELS + " WHERE "
                + COLUMN_REPLAY_OF_NOVEL_ID + " IS NOT NULL LIMIT 1";
    }

    @VisibleForTesting
    static String snapshotIntegrityCheckSql() {
        return "PRAGMA integrity_check";
    }

    interface RestoreDatabaseValidation {
        void migrate() throws Exception;

        boolean verifyIntegrity() throws Exception;
    }

    @VisibleForTesting
    static boolean migrateThenVerify(RestoreDatabaseValidation validation) throws Exception {
        validation.migrate();
        return validation.verifyIntegrity();
    }
    
    private void migrateTitleAsUniqueKey(SQLiteDatabase db) {
        for (String statement : duplicateTitleVersionFourMigrationSql()) {
            db.execSQL(statement);
        }
    }

    @VisibleForTesting
    static List<String> duplicateTitleVersionFourMigrationSql() {
        String createNewTable = "CREATE TABLE " + TABLE_NOVELS + "_new ("
                + COLUMN_ID + " INTEGER PRIMARY KEY AUTOINCREMENT,"
                + COLUMN_TITLE + " TEXT NOT NULL UNIQUE,"
                + COLUMN_URL + " TEXT NOT NULL,"
                + COLUMN_CURRENT_CHAPTER + " TEXT,"
                + COLUMN_LAST_READ_DATE + " INTEGER,"
                + COLUMN_DATE_ADDED + " INTEGER,"
                + COLUMN_STATUS + " TEXT NOT NULL,"
                + COLUMN_PERSONAL_NOTES + " TEXT"
                + ")";

        // Insert deduplicated data, keeping the most recent entry per title
        // Uses MIN(ROWID) as tiebreaker when multiple rows share the same MAX(last_read_date)
        String insertQuery = "INSERT INTO " + TABLE_NOVELS + "_new (" +
                COLUMN_TITLE + ", " + COLUMN_URL + ", " + COLUMN_CURRENT_CHAPTER + ", " +
                COLUMN_LAST_READ_DATE + ", " + COLUMN_DATE_ADDED + ", " + COLUMN_STATUS + ", " +
                COLUMN_PERSONAL_NOTES + ") " +
                "SELECT " + COLUMN_TITLE + ", " + COLUMN_URL + ", " + COLUMN_CURRENT_CHAPTER + ", " +
                COLUMN_LAST_READ_DATE + ", " + COLUMN_DATE_ADDED + ", " + COLUMN_STATUS + ", " +
                COLUMN_PERSONAL_NOTES + " " +
                "FROM " + TABLE_NOVELS + " n1 " +
                "WHERE " + COLUMN_LAST_READ_DATE + " = (" +
                    "SELECT MAX(" + COLUMN_LAST_READ_DATE + ") " +
                    "FROM " + TABLE_NOVELS + " n2 " +
                    "WHERE n1." + COLUMN_TITLE + " = n2." + COLUMN_TITLE + ") " +
                "AND ROWID = (" +
                    "SELECT MIN(ROWID) " +
                    "FROM " + TABLE_NOVELS + " n3 " +
                    "WHERE n3." + COLUMN_TITLE + " = n1." + COLUMN_TITLE +
                    " AND n3." + COLUMN_LAST_READ_DATE + " = n1." + COLUMN_LAST_READ_DATE + ")";
        
        return Arrays.asList(
                createNewTable,
                insertQuery,
                "DROP TABLE " + TABLE_NOVELS,
                "ALTER TABLE " + TABLE_NOVELS + "_new RENAME TO " + TABLE_NOVELS);
    }

    @VisibleForTesting
    static final class ReplayRowDefaults {
        final String title;
        final String url;
        final String currentChapter;
        final long lastReadDate;
        final long dateAdded;
        final String status;
        final String personalNotes;
        final Long replayOfNovelId;
        final String replayStartChapterUrl;
        final String previousChapterUrl;
        final String nextChapterUrl;

        ReplayRowDefaults(String title, String url, String currentChapter, long timestamp,
                          String status, String personalNotes, Long replayOfNovelId,
                          String replayStartChapterUrl, String previousChapterUrl,
                          String nextChapterUrl) {
            this.title = title;
            this.url = url;
            this.currentChapter = currentChapter;
            this.lastReadDate = timestamp;
            this.dateAdded = timestamp;
            this.status = status;
            this.personalNotes = personalNotes;
            this.replayOfNovelId = replayOfNovelId;
            this.replayStartChapterUrl = replayStartChapterUrl;
            this.previousChapterUrl = previousChapterUrl;
            this.nextChapterUrl = nextChapterUrl;
        }
    }

    @VisibleForTesting
    static ReplayRowDefaults newReplayRowDefaults(String canonicalTitle, long canonicalId,
                                                   long timestamp) {
        return new ReplayRowDefaults(canonicalTitle + " (replay)", "", null, timestamp,
                Novel.Status.READING.name(), "", canonicalId, null, null, null);
    }

    private static ContentValues replayCopyValues(ReplayRowDefaults defaults) {
        ContentValues values = new ContentValues();
        if (defaults.title != null) {
            values.put(COLUMN_TITLE, defaults.title);
            values.put(COLUMN_DATE_ADDED, defaults.dateAdded);
            values.put(COLUMN_REPLAY_OF_NOVEL_ID, defaults.replayOfNovelId);
        }
        values.put(COLUMN_URL, defaults.url);
        values.put(COLUMN_CURRENT_CHAPTER, defaults.currentChapter);
        values.put(COLUMN_LAST_READ_DATE, defaults.lastReadDate);
        values.put(COLUMN_STATUS, defaults.status);
        values.put(COLUMN_PERSONAL_NOTES, defaults.personalNotes);
        values.put(COLUMN_REPLAY_START_CHAPTER_URL, defaults.replayStartChapterUrl);
        values.put(COLUMN_REPLAY_PREVIOUS_CHAPTER_URL, defaults.previousChapterUrl);
        values.put(COLUMN_REPLAY_NEXT_CHAPTER_URL, defaults.nextChapterUrl);
        return values;
    }

    private static Novel queryNovelById(SQLiteDatabase db, long id, boolean canonicalOnly) {
        String selection = COLUMN_ID + " = ?";
        if (canonicalOnly) {
            selection = canonicalRowsOnly(selection);
        }
        Cursor cursor = db.query(TABLE_NOVELS, null, selection,
                new String[]{String.valueOf(id)}, null, null, null);
        try {
            return cursor.moveToFirst() ? cursorToNovel(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    private static Novel queryReplayCopyForParent(SQLiteDatabase db, long canonicalId) {
        Cursor cursor = db.query(TABLE_NOVELS, null,
                COLUMN_REPLAY_OF_NOVEL_ID + " = ?",
                new String[]{String.valueOf(canonicalId)}, null, null, null);
        try {
            return cursor.moveToFirst() ? cursorToNovel(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    private static Novel queryReplayCopyById(SQLiteDatabase db, long replayCopyId) {
        Cursor cursor = db.query(TABLE_NOVELS, null, replayCopyRowByIdSelection(),
                new String[]{String.valueOf(replayCopyId)}, null, null, null);
        try {
            return cursor.moveToFirst() ? cursorToNovel(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    private static Novel queryNovelByTitle(SQLiteDatabase db, String title) {
        Cursor cursor = db.query(TABLE_NOVELS, null,
                COLUMN_TITLE + " = ?", new String[]{title}, null, null, null);
        try {
            return cursor.moveToFirst() ? cursorToNovel(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    public enum ReplayCopyCreationStatus {
        CREATED,
        ALREADY_EXISTS,
        INVALID_PARENT,
        TITLE_CONFLICT,
        FAILED
    }

    public static final class ReplayCopyCreationResult {
        private final ReplayCopyCreationStatus status;
        private final Novel replayCopy;

        private ReplayCopyCreationResult(ReplayCopyCreationStatus status, Novel replayCopy) {
            this.status = status;
            this.replayCopy = replayCopy;
        }

        public ReplayCopyCreationStatus getStatus() {
            return status;
        }

        public Novel getReplayCopy() {
            return replayCopy;
        }
    }

    private static ReplayCopyCreationResult replayCopyResult(ReplayCopyCreationStatus status,
                                                              Novel replayCopy) {
        return new ReplayCopyCreationResult(status, replayCopy);
    }

    /** Creates or selects the one replay row linked to a canonical novel. */
    public ReplayCopyCreationResult createReplayCopy(long canonicalNovelId) {
        if (canonicalNovelId <= 0) {
            return replayCopyResult(ReplayCopyCreationStatus.INVALID_PARENT, null);
        }

        SQLiteDatabase db = getWritableDatabase();
        String expectedReplayTitle = null;
        db.beginTransaction();
        try {
            Novel canonical = queryNovelById(db, canonicalNovelId, true);
            if (canonical == null) {
                return replayCopyResult(ReplayCopyCreationStatus.INVALID_PARENT, null);
            }

            Novel existingCopy = queryReplayCopyForParent(db, canonicalNovelId);
            if (existingCopy != null) {
                return replayCopyResult(ReplayCopyCreationStatus.ALREADY_EXISTS, existingCopy);
            }

            expectedReplayTitle = canonical.getTitle() + " (replay)";
            if (queryNovelByTitle(db, expectedReplayTitle) != null) {
                return replayCopyResult(ReplayCopyCreationStatus.TITLE_CONFLICT, null);
            }

            ReplayRowDefaults defaults = newReplayRowDefaults(
                    canonical.getTitle(), canonicalNovelId, System.currentTimeMillis());
            long replayId = db.insertOrThrow(TABLE_NOVELS, null, replayCopyValues(defaults));
            Novel replayCopy = queryNovelById(db, replayId, false);
            db.setTransactionSuccessful();
            return replayCopyResult(ReplayCopyCreationStatus.CREATED,
                    replayCopy);
        } catch (SQLiteConstraintException e) {
            Novel existingCopy = queryReplayCopyForParent(db, canonicalNovelId);
            if (existingCopy != null) {
                return replayCopyResult(ReplayCopyCreationStatus.ALREADY_EXISTS, existingCopy);
            }
            Novel titleOwner = expectedReplayTitle == null ? null
                    : queryNovelByTitle(db, expectedReplayTitle);
            return replayCopyResult(titleOwner == null
                    ? ReplayCopyCreationStatus.FAILED : ReplayCopyCreationStatus.TITLE_CONFLICT, null);
        } catch (SQLiteException e) {
            return replayCopyResult(ReplayCopyCreationStatus.FAILED, null);
        } finally {
            db.endTransaction();
        }
    }

    /** Returns the replay copy linked to a canonical novel, if one exists. */
    public Novel getReplayCopyForNovel(long canonicalNovelId) {
        if (canonicalNovelId <= 0) {
            return null;
        }
        return queryReplayCopyForParent(getReadableDatabase(), canonicalNovelId);
    }

    /** Returns a replay row only when the supplied ID identifies a linked copy. */
    public Novel getReplayCopyById(long replayCopyId) {
        if (replayCopyId <= 0) return null;
        return queryReplayCopyById(getReadableDatabase(), replayCopyId);
    }

    /** Returns a canonical row by ID for use as an optional replay-start suggestion. */
    public Novel getCanonicalNovelById(long novelId) {
        if (novelId <= 0) return null;
        return queryNovelById(getReadableDatabase(), novelId, true);
    }

    /** Initializes a replay copy once, using its row ID and retaining no chapter-one guess. */
    public int initializeReplayCopyStart(long replayCopyId, String chapterUrl) {
        if (replayCopyId <= 0 || chapterUrl == null || chapterUrl.isEmpty()) return 0;

        ContentValues values = new ContentValues();
        values.put(COLUMN_REPLAY_START_CHAPTER_URL, chapterUrl);
        values.put(COLUMN_URL, chapterUrl);
        values.putNull(COLUMN_CURRENT_CHAPTER);
        values.put(COLUMN_LAST_READ_DATE, System.currentTimeMillis());
        values.putNull(COLUMN_REPLAY_PREVIOUS_CHAPTER_URL);
        values.putNull(COLUMN_REPLAY_NEXT_CHAPTER_URL);
        return getWritableDatabase().update(TABLE_NOVELS, values,
                replayCopyStartSelection(), new String[]{String.valueOf(replayCopyId)});
    }

    /** Saves a successfully loaded replay chapter by copy row ID only. */
    public int saveReplayCopyPosition(long replayCopyId, String chapterUrl,
                                      String chapterLabel, long lastReadDate,
                                      String previousChapterUrl, String nextChapterUrl) {
        if (replayCopyId <= 0 || chapterUrl == null || chapterUrl.isEmpty()) return 0;

        ContentValues values = new ContentValues();
        values.put(COLUMN_URL, chapterUrl);
        if (shouldUpdateReplayChapterLabel(chapterLabel)) {
            values.put(COLUMN_CURRENT_CHAPTER, chapterLabel);
        }
        values.put(COLUMN_LAST_READ_DATE, lastReadDate);
        putNullableLink(values, COLUMN_REPLAY_PREVIOUS_CHAPTER_URL, previousChapterUrl);
        putNullableLink(values, COLUMN_REPLAY_NEXT_CHAPTER_URL, nextChapterUrl);
        return getWritableDatabase().update(TABLE_NOVELS, values,
                replayCopyPositionSelection(), new String[]{String.valueOf(replayCopyId)});
    }

    @VisibleForTesting
    static boolean shouldUpdateReplayChapterLabel(String chapterLabel) {
        return chapterLabel != null && !chapterLabel.trim().isEmpty();
    }

    private static void putNullableLink(ContentValues values, String column, String link) {
        if (link == null || link.isEmpty()) {
            values.putNull(column);
        } else {
            values.put(column, link);
        }
    }

    public boolean hasReplayCopy(long canonicalNovelId) {
        return getReplayCopyForNovel(canonicalNovelId) != null;
    }

    /** Resets a replay row by ID without changing its canonical parent. */
    public int resetReplayCopy(long replayCopyId) {
        if (replayCopyId <= 0) {
            return 0;
        }
        SQLiteStatement statement = getWritableDatabase().compileStatement(replayCopyResetSql());
        try {
            statement.bindLong(1, System.currentTimeMillis());
            statement.bindLong(2, replayCopyId);
            return statement.executeUpdateDelete();
        } finally {
            statement.close();
        }
    }

    /** Deletes only a replay row identified by its database row ID. */
    public int deleteReplayCopy(long replayCopyId) {
        if (replayCopyId <= 0) {
            return 0;
        }
        return getWritableDatabase().delete(TABLE_NOVELS,
                replayCopyRowByIdSelection(),
                new String[]{String.valueOf(replayCopyId)});
    }
    
    // Insert or update novel
    public long insertOrUpdateNovel(Novel novel) {
        if (novel == null || novel.isReplayCopy()) {
            return -1;
        }
        SQLiteDatabase db = this.getWritableDatabase();
        
        ContentValues values = new ContentValues();
        values.put(COLUMN_TITLE, novel.getTitle());
        values.put(COLUMN_URL, novel.getUrl());
        values.put(COLUMN_CURRENT_CHAPTER, novel.getCurrentChapter());
        values.put(COLUMN_LAST_READ_DATE, novel.getLastReadDate());
        values.put(COLUMN_DATE_ADDED, novel.getDateAdded());
        values.put(COLUMN_STATUS, novel.getStatus().name());
        values.put(COLUMN_PERSONAL_NOTES, novel.getPersonalNotes());
        
        // Check if novel exists
        Novel existing = getNovelByTitle(novel.getTitle());
        if (existing != null) {
            // Update - but preserve original date_added
            values.put(COLUMN_DATE_ADDED, existing.getDateAdded());
            return db.update(TABLE_NOVELS, values,
                    canonicalRowsOnly(COLUMN_TITLE + " = ?"),
                    new String[]{novel.getTitle()});
        } else {
            // Insert
            return db.insert(TABLE_NOVELS, null, values);
        }
    }
    
    // Get novel by title
    public Novel getNovelByTitle(String title) {
        SQLiteDatabase db = this.getReadableDatabase();
        
        Cursor cursor = db.query(TABLE_NOVELS, null,
                canonicalRowsOnly(COLUMN_TITLE + " = ?"), new String[]{title},
                null, null, null);
        
        try {
            return cursor.moveToFirst() ? cursorToNovel(cursor) : null;
        } finally {
            cursor.close();
        }
    }
    
    // Get novel by URL (for backward compatibility during migration)
    public Novel getNovelByUrl(String url) {
        SQLiteDatabase db = this.getReadableDatabase();
        
        Cursor cursor = db.query(TABLE_NOVELS, null,
                canonicalRowsOnly(COLUMN_URL + " = ?"), new String[]{url},
                null, null, null);
        
        try {
            return cursor.moveToFirst() ? cursorToNovel(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    // Get novel by ID without changing its saved reading position
    public Novel getNovelById(long id) {
        if (id <= 0) return null;
        return queryNovelById(getReadableDatabase(), id, false);
    }
    
    // Get all novels
    public List<Novel> getAllNovels() {
        List<Novel> novels = new ArrayList<>();
        SQLiteDatabase db = this.getReadableDatabase();
        
        Cursor cursor = db.query(TABLE_NOVELS, null, null, null, null, null,
                COLUMN_LAST_READ_DATE + " DESC");

        try {
            if (cursor.moveToFirst()) {
                do {
                    novels.add(cursorToNovel(cursor));
                } while (cursor.moveToNext());
            }
        } finally {
            cursor.close();
        }
        return novels;
    }
    
    // Get novels by status
    public List<Novel> getNovelsByStatus(Novel.Status status) {
        List<Novel> novels = new ArrayList<>();
        SQLiteDatabase db = this.getReadableDatabase();
        
        String selection = status == Novel.Status.READING
                ? "(" + COLUMN_STATUS + " = ? OR " + COLUMN_REPLAY_OF_NOVEL_ID + " IS NOT NULL)"
                : canonicalRowsOnly(COLUMN_STATUS + " = ?");
        Cursor cursor = db.query(TABLE_NOVELS, null,
                selection, new String[]{status.name()},
                null, null, COLUMN_LAST_READ_DATE + " DESC");

        try {
            if (cursor.moveToFirst()) {
                do {
                    novels.add(cursorToNovel(cursor));
                } while (cursor.moveToNext());
            }
        } finally {
            cursor.close();
        }
        return novels;
    }
    
    // Update novel status
    public int updateNovelStatus(String title, Novel.Status status) {
        SQLiteDatabase db = this.getWritableDatabase();
        
        ContentValues values = new ContentValues();
        values.put(COLUMN_STATUS, status.name());
        
        return db.update(TABLE_NOVELS, values, canonicalRowsOnly(COLUMN_TITLE + " = ?"),
                new String[]{title});
    }
    
    // Update personal notes
    public int updatePersonalNotes(String title, String notes) {
        SQLiteDatabase db = this.getWritableDatabase();
        
        ContentValues values = new ContentValues();
        values.put(COLUMN_PERSONAL_NOTES, notes);
        
        return db.update(TABLE_NOVELS, values, canonicalRowsOnly(COLUMN_TITLE + " = ?"),
                new String[]{title});
    }
    
    // Delete novel
    public int deleteNovel(String title) {
        SQLiteDatabase db = this.getWritableDatabase();
        return db.delete(TABLE_NOVELS, canonicalRowsOnly(COLUMN_TITLE + " = ?"),
                new String[]{title});
    }

    // Helper method to convert cursor to Novel
    private static Novel cursorToNovel(Cursor cursor) {
        Novel novel = new Novel();
        novel.setId(cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_ID)));
        novel.setTitle(cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_TITLE)));
        novel.setUrl(cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_URL)));
        novel.setCurrentChapter(cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CURRENT_CHAPTER)));
        novel.setLastReadDate(cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_LAST_READ_DATE)));

        // Handle date_added which might be null for existing records (optional column)
        int dateAddedIndex = cursor.getColumnIndex(COLUMN_DATE_ADDED);
        if (dateAddedIndex != -1 && !cursor.isNull(dateAddedIndex)) {
            novel.setDateAdded(cursor.getLong(dateAddedIndex));
        } else {
            // Use last read date as fallback for old records
            novel.setDateAdded(novel.getLastReadDate());
        }

        String statusStr = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_STATUS));
        novel.setStatus(Novel.Status.valueOf(statusStr));
        
        // Handle personal_notes which might be null for existing records
        int notesIndex = cursor.getColumnIndex(COLUMN_PERSONAL_NOTES);
        if (notesIndex != -1 && !cursor.isNull(notesIndex)) {
            novel.setPersonalNotes(cursor.getString(notesIndex));
        } else {
            novel.setPersonalNotes("");
        }

        int replayParentIndex = cursor.getColumnIndex(COLUMN_REPLAY_OF_NOVEL_ID);
        if (replayParentIndex != -1 && !cursor.isNull(replayParentIndex)) {
            novel.setReplayOfNovelId(cursor.getLong(replayParentIndex));
        }
        int replayStartIndex = cursor.getColumnIndex(COLUMN_REPLAY_START_CHAPTER_URL);
        if (replayStartIndex != -1 && !cursor.isNull(replayStartIndex)) {
            novel.setReplayStartChapterUrl(cursor.getString(replayStartIndex));
        }
        int replayPreviousIndex = cursor.getColumnIndex(COLUMN_REPLAY_PREVIOUS_CHAPTER_URL);
        if (replayPreviousIndex != -1 && !cursor.isNull(replayPreviousIndex)) {
            novel.setReplayPreviousChapterUrl(cursor.getString(replayPreviousIndex));
        }
        int replayNextIndex = cursor.getColumnIndex(COLUMN_REPLAY_NEXT_CHAPTER_URL);
        if (replayNextIndex != -1 && !cursor.isNull(replayNextIndex)) {
            novel.setReplayNextChapterUrl(cursor.getString(replayNextIndex));
        }
        
        return novel;
    }
    
    // Cloud backup methods
    
    /**
     * Backs up the database to Google Drive
     * @param cloudBackupManager The CloudBackupManager instance
     * @param callback Callback for backup progress and results
     */
    public void backupToCloud(CloudBackupManager cloudBackupManager, CloudBackupManager.BackupCallback callback) {
        try {
            checkpointAndCloseDatabase();
            File liveDatabase = context.getDatabasePath(DATABASE_NAME);
            ReplayCopyDatabaseSnapshot.prepareAndTransfer(liveDatabase,
                    new SnapshotSqliteOperations(),
                    snapshot -> cloudBackupManager.backupDatabase(snapshot, callback));
        } catch (Exception error) {
            callback.onError("Failed to prepare Drive backup: " + errorMessage(error));
        }
    }

    private void checkpointAndCloseDatabase() throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        Cursor cursor = null;
        try {
            cursor = db.rawQuery("PRAGMA wal_checkpoint(FULL)", null);
            if (cursor == null || !cursor.moveToFirst() || cursor.getInt(0) != 0) {
                throw new IOException("Live database checkpoint was incomplete");
            }
        } finally {
            try {
                if (cursor != null) cursor.close();
            } finally {
                close();
            }
        }
    }

    private static String errorMessage(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private static final class SnapshotSqliteOperations
            implements ReplayCopyDatabaseSnapshot.DatabaseOperations {
        @Override
        public ReplayCopyDatabaseSnapshot.DatabaseSession open(File databaseFile) {
            SQLiteDatabase database = SQLiteDatabase.openDatabase(databaseFile.getAbsolutePath(),
                    null, SQLiteDatabase.OPEN_READWRITE);
            return new SnapshotSqliteSession(database);
        }
    }

    private static final class SnapshotSqliteSession
            implements ReplayCopyDatabaseSnapshot.DatabaseSession {
        private final SQLiteDatabase database;

        SnapshotSqliteSession(SQLiteDatabase database) {
            this.database = database;
        }

        @Override
        public void enableForeignKeys() {
            database.setForeignKeyConstraintsEnabled(true);
        }

        @Override
        public void beginTransaction() {
            database.beginTransaction();
        }

        @Override
        public void deleteReplayCopies() {
            database.execSQL(snapshotDeleteReplayCopiesSql());
        }

        @Override
        public void markTransactionSuccessful() {
            database.setTransactionSuccessful();
        }

        @Override
        public void endTransaction() {
            database.endTransaction();
        }

        @Override
        public boolean hasReplayCopies() {
            Cursor cursor = database.rawQuery(snapshotFindReplayCopiesSql(), null);
            try {
                return cursor.moveToFirst();
            } finally {
                cursor.close();
            }
        }

        @Override
        public boolean integrityCheckOk() {
            Cursor cursor = database.rawQuery(snapshotIntegrityCheckSql(), null);
            try {
                return cursor.moveToFirst() && "ok".equalsIgnoreCase(cursor.getString(0));
            } finally {
                cursor.close();
            }
        }

        @Override
        public void checkpoint() throws IOException {
            Cursor cursor = database.rawQuery("PRAGMA wal_checkpoint(FULL)", null);
            try {
                if (!cursor.moveToFirst() || cursor.getInt(0) != 0) {
                    throw new IOException("Drive snapshot checkpoint was incomplete");
                }
            } finally {
                cursor.close();
            }
        }

        @Override
        public void close() {
            database.close();
        }
    }
    
    /**
     * Restores the database from Google Drive
     * @param cloudBackupManager The CloudBackupManager instance
     * @param callback Callback for restore progress and results
     */
    public void restoreFromCloud(CloudBackupManager cloudBackupManager, CloudBackupManager.BackupCallback callback) {
        // Close current database connections
        close();
        
        // Get the database file path
        File databaseFile = context.getDatabasePath(DATABASE_NAME);
        
        // Create backup of current database before restore
        File backupFile = new File(databaseFile.getParent(), DATABASE_NAME + ".backup");
        if (databaseFile.exists()) {
            try {
                copyFile(databaseFile, backupFile);
            } catch (Exception e) {
                callback.onError("Failed to create local backup: " + e.getMessage());
                return;
            }
        }
        
        // Restore from cloud
        cloudBackupManager.restoreDatabase(databaseFile, new CloudBackupManager.BackupCallback() {
            @Override
            public void onSuccess() {
                boolean restoredDatabaseValid;
                try {
                    restoredDatabaseValid = migrateAndVerifyRestoredDatabase();
                } catch (Exception error) {
                    restoredDatabaseValid = false;
                }

                if (restoredDatabaseValid) {
                    // Clean up backup file on successful restore
                    if (backupFile.exists()) {
                        backupFile.delete();
                    }
                    callback.onSuccess();
                } else {
                    // Restore failed, revert to backup
                    try {
                        close();
                        if (backupFile.exists()) {
                            copyFile(backupFile, databaseFile);
                            backupFile.delete();
                        }
                        callback.onError("Restored database is corrupted. Reverted to local backup.");
                    } catch (Exception e) {
                        callback.onError("Database corruption detected and failed to revert: " + e.getMessage());
                    }
                }
            }
            
            @Override
            public void onError(String error) {
                // Restore local backup on error
                try {
                    close();
                    if (backupFile.exists()) {
                        copyFile(backupFile, databaseFile);
                        backupFile.delete();
                    }
                } catch (Exception e) {
                    // Log but don't override original error
                }
                callback.onError(error);
            }
            
            @Override
            public void onProgress(String message) {
                callback.onProgress(message);
            }
        });
    }

    private boolean migrateAndVerifyRestoredDatabase() throws Exception {
        return migrateThenVerify(new RestoreDatabaseValidation() {
            @Override
            public void migrate() {
                getWritableDatabase();
                close();
            }

            @Override
            public boolean verifyIntegrity() {
                return verifyDatabaseIntegrity();
            }
        });
    }
    
    /**
     * Checks if a cloud backup exists
     * @param cloudBackupManager The CloudBackupManager instance
     * @param callback Callback for backup existence check
     */
    public void checkCloudBackupExists(CloudBackupManager cloudBackupManager, CloudBackupManager.BackupExistsCallback callback) {
        cloudBackupManager.checkBackupExists(callback);
    }
    
    /**
     * Verifies database integrity after restore
     * @return true if database is valid, false otherwise
     */
    private boolean verifyDatabaseIntegrity() {
        SQLiteDatabase testDb = null;
        Cursor integrityCursor = null;
        Cursor countCursor = null;
        try {
            testDb = SQLiteDatabase.openDatabase(
                context.getDatabasePath(DATABASE_NAME).getAbsolutePath(),
                null,
                SQLiteDatabase.OPEN_READONLY
            );

            integrityCursor = testDb.rawQuery(snapshotIntegrityCheckSql(), null);
            if (!integrityCursor.moveToFirst()
                    || !"ok".equalsIgnoreCase(integrityCursor.getString(0))) return false;

            countCursor = testDb.rawQuery("SELECT COUNT(*) FROM " + TABLE_NOVELS, null);
            return countCursor.moveToFirst();
        } catch (Exception e) {
            return false;
        } finally {
            try {
                if (countCursor != null) countCursor.close();
            } finally {
                try {
                    if (integrityCursor != null) integrityCursor.close();
                } finally {
                    if (testDb != null) testDb.close();
                }
            }
        }
    }
    
    /**
     * Copies a file from source to destination
     * @param source Source file
     * @param destination Destination file
     * @throws Exception if copy fails
     */
    private void copyFile(File source, File destination) throws Exception {
        try (java.io.FileInputStream inputStream = new java.io.FileInputStream(source);
             java.io.FileOutputStream outputStream = new java.io.FileOutputStream(destination)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }
            outputStream.getFD().sync();
        }
    }
}
