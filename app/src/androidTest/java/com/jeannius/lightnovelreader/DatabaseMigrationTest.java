package com.jeannius.lightnovelreader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.model.Novel;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class DatabaseMigrationTest {

    private Context context;
    private String testDbName;
    private NovelDatabaseHelper dbHelper;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        testDbName = "test_novels_" + UUID.randomUUID() + ".db";
    }

    @After
    public void tearDown() {
        if (dbHelper != null) {
            dbHelper.close();
        }
        context.deleteDatabase(testDbName);
    }

    @Test
    public void rowidTiebreakerDedup_keepsLowestRowid() {
        // Create a v3 database manually with duplicates sharing same last_read_date
        SQLiteDatabase db = context.openOrCreateDatabase(testDbName, Context.MODE_PRIVATE, null);

        // Create v3 schema (before UNIQUE on title)
        db.execSQL("CREATE TABLE novels ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "url TEXT NOT NULL,"
                + "current_chapter TEXT,"
                + "last_read_date INTEGER,"
                + "date_added INTEGER,"
                + "status TEXT NOT NULL,"
                + "personal_notes TEXT)");

        // Set user_version to 3 so NovelDatabaseHelper triggers v3→v4 migration
        db.execSQL("PRAGMA user_version = 3");

        long sameDate = 1000L;
        insertRawNovel(db, "Duplicate Novel", "https://site.com/novel-a", "ch1", sameDate, sameDate, "READING", "");
        insertRawNovel(db, "Duplicate Novel", "https://site.com/novel-b", "ch2", sameDate, sameDate, "READING", "notes");

        db.close();

        // Open via helper which triggers v4 migration (onUpgrade with oldVersion=3)
        dbHelper = new NovelDatabaseHelper(context, testDbName);
        List<Novel> novels = dbHelper.getAllNovels();

        assertEquals(1, novels.size());
        assertEquals("Duplicate Novel", novels.get(0).getTitle());
        // The first inserted row (lowest ROWID) should survive
        assertEquals("https://site.com/novel-a", novels.get(0).getUrl());
    }

    @Test
    public void requiredColumnBoundsChecking_cursorToNovel_allFields() {
        dbHelper = new NovelDatabaseHelper(context, testDbName);
        Novel novel = new Novel("Test Novel", "https://example.com/novel");
        novel.setCurrentChapter("Chapter 5");
        novel.setStatus(Novel.Status.READING);
        novel.setPersonalNotes("My notes");

        dbHelper.insertOrUpdateNovel(novel);

        // getAllNovels calls cursorToNovel() which uses getColumnIndexOrThrow for required columns
        List<Novel> novels = dbHelper.getAllNovels();
        assertEquals(1, novels.size());
        Novel retrieved = novels.get(0);
        assertTrue("id should be > 0", retrieved.getId() > 0);
        assertEquals("Test Novel", retrieved.getTitle());
        assertEquals("https://example.com/novel", retrieved.getUrl());
        assertEquals("Chapter 5", retrieved.getCurrentChapter());
        assertTrue("lastReadDate should be > 0", retrieved.getLastReadDate() > 0);
        assertEquals(Novel.Status.READING, retrieved.getStatus());
        assertEquals("My notes", retrieved.getPersonalNotes());

        // getNovelByTitle also calls cursorToNovel
        Novel byTitle = dbHelper.getNovelByTitle("Test Novel");
        assertNotNull(byTitle);
        assertEquals(retrieved.getId(), byTitle.getId());

        // getNovelByUrl also calls cursorToNovel
        Novel byUrl = dbHelper.getNovelByUrl("https://example.com/novel");
        assertNotNull(byUrl);
        assertEquals(retrieved.getId(), byUrl.getId());
    }

    @Test
    public void missingRequiredColumn_cursorToNovel_throwsIllegalArgument() throws Exception {
        // Calls the real cursorToNovel() via reflection with a cursor missing the 'title' column.
        // cursorToNovel uses getColumnIndexOrThrow which should throw IllegalArgumentException.
        String tempDb = "test_missing_" + UUID.randomUUID() + ".db";
        dbHelper = new NovelDatabaseHelper(context, testDbName);
        SQLiteDatabase db = context.openOrCreateDatabase(tempDb, Context.MODE_PRIVATE, null);
        try {
            db.execSQL("CREATE TABLE test_table (id INTEGER, url TEXT, current_chapter TEXT, "
                    + "last_read_date INTEGER, status TEXT)");
            ContentValues cv = new ContentValues();
            cv.put("id", 1);
            cv.put("url", "https://example.com");
            cv.put("current_chapter", "ch1");
            cv.put("last_read_date", 1000);
            cv.put("status", "READING");
            db.insert("test_table", null, cv);

            Cursor cursor = db.rawQuery("SELECT * FROM test_table", null);
            cursor.moveToFirst();

            // Call cursorToNovel via reflection — it should throw because 'title' is missing
            java.lang.reflect.Method cursorToNovel = NovelDatabaseHelper.class
                    .getDeclaredMethod("cursorToNovel", Cursor.class);
            cursorToNovel.setAccessible(true);

            try {
                cursorToNovel.invoke(dbHelper, cursor);
                fail("cursorToNovel should throw for missing 'title' column");
            } catch (java.lang.reflect.InvocationTargetException e) {
                assertTrue("Should be IllegalArgumentException: " + e.getCause().getClass().getName(),
                        e.getCause() instanceof IllegalArgumentException);
            } finally {
                cursor.close();
            }
        } finally {
            db.close();
            context.deleteDatabase(tempDb);
        }
    }

    @Test
    public void optionalColumnFallback_cursorToNovel_returnsDefaults() {
        dbHelper = new NovelDatabaseHelper(context, testDbName);

        // Insert novel with null date_added and personal_notes via raw SQL
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("title", "Old Novel");
        cv.put("url", "https://example.com/old");
        cv.put("current_chapter", "ch1");
        cv.put("last_read_date", 5000L);
        cv.put("status", "READING");
        cv.putNull("date_added");
        cv.putNull("personal_notes");
        db.insert("novels", null, cv);

        // getAllNovels() calls cursorToNovel() which handles optional column fallbacks
        List<Novel> novels = dbHelper.getAllNovels();
        assertEquals(1, novels.size());
        Novel retrieved = novels.get(0);
        // date_added should fall back to lastReadDate when null
        assertEquals("date_added should fall back to lastReadDate", 5000L, retrieved.getDateAdded());
        // personal_notes should fall back to empty string when null
        assertEquals("personal_notes should fall back to empty string", "", retrieved.getPersonalNotes());
    }

    @Test
    public void v1ToV4Migration_addsAllColumns() {
        // Create a v1 database (no date_added, personal_notes, no UNIQUE on title)
        SQLiteDatabase db = context.openOrCreateDatabase(testDbName, Context.MODE_PRIVATE, null);
        db.execSQL("CREATE TABLE novels ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL,"
                + "url TEXT NOT NULL,"
                + "current_chapter TEXT,"
                + "last_read_date INTEGER,"
                + "status TEXT NOT NULL)");
        db.execSQL("PRAGMA user_version = 1");

        insertRawNovelV1(db, "V1 Novel", "https://example.com/v1", "ch1", 1000L, "READING");
        db.close();

        // Open via helper — triggers v1→v2→v3→v4 migration chain
        dbHelper = new NovelDatabaseHelper(context, testDbName);
        List<Novel> novels = dbHelper.getAllNovels();

        assertEquals(1, novels.size());
        Novel retrieved = novels.get(0);
        assertEquals("V1 Novel", retrieved.getTitle());
        // date_added should exist now (added in v2 migration with default)
        assertTrue(retrieved.getDateAdded() > 0);
    }

    private void insertRawNovel(SQLiteDatabase db, String title, String url, String chapter,
                                long lastRead, long dateAdded, String status, String notes) {
        ContentValues cv = new ContentValues();
        cv.put("title", title);
        cv.put("url", url);
        cv.put("current_chapter", chapter);
        cv.put("last_read_date", lastRead);
        cv.put("date_added", dateAdded);
        cv.put("status", status);
        cv.put("personal_notes", notes);
        db.insert("novels", null, cv);
    }

    private void insertRawNovelV1(SQLiteDatabase db, String title, String url, String chapter,
                                  long lastRead, String status) {
        ContentValues cv = new ContentValues();
        cv.put("title", title);
        cv.put("url", url);
        cv.put("current_chapter", chapter);
        cv.put("last_read_date", lastRead);
        cv.put("status", status);
        db.insert("novels", null, cv);
    }
}
