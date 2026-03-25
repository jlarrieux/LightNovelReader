package com.jeannius.lightnovelreader;

import android.content.Context;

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
public class NovelDatabaseCrudTest {

    private Context context;
    private String testDbName;
    private NovelDatabaseHelper dbHelper;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        testDbName = "test_crud_" + UUID.randomUUID() + ".db";
        dbHelper = new NovelDatabaseHelper(context, testDbName);
    }

    @After
    public void tearDown() {
        if (dbHelper != null) {
            dbHelper.close();
        }
        context.deleteDatabase(testDbName);
    }

    @Test
    public void insertAndRetrieveNovel() {
        Novel novel = new Novel("My Test Novel", "https://example.com/novel");
        novel.setCurrentChapter("Chapter 3");
        novel.setStatus(Novel.Status.READING);

        dbHelper.insertOrUpdateNovel(novel);
        List<Novel> novels = dbHelper.getAllNovels();

        assertEquals(1, novels.size());
        assertEquals("My Test Novel", novels.get(0).getTitle());
        assertEquals("https://example.com/novel", novels.get(0).getUrl());
        assertEquals("Chapter 3", novels.get(0).getCurrentChapter());
    }

    @Test
    public void updateNovelStatus() {
        Novel novel = new Novel("Status Test Novel", "https://example.com/status");
        novel.setStatus(Novel.Status.READING);
        dbHelper.insertOrUpdateNovel(novel);

        dbHelper.updateNovelStatus("Status Test Novel", Novel.Status.COMPLETED);

        List<Novel> completed = dbHelper.getNovelsByStatus(Novel.Status.COMPLETED);
        assertEquals(1, completed.size());
        assertEquals("Status Test Novel", completed.get(0).getTitle());

        List<Novel> reading = dbHelper.getNovelsByStatus(Novel.Status.READING);
        assertEquals(0, reading.size());
    }

    @Test
    public void upsertExistingNovel_updatesNotDuplicates() {
        Novel novel = new Novel("Upsert Novel", "https://example.com/upsert");
        novel.setCurrentChapter("Chapter 1");
        novel.setStatus(Novel.Status.READING);
        dbHelper.insertOrUpdateNovel(novel);

        Novel updated = new Novel("Upsert Novel", "https://example.com/upsert-new");
        updated.setCurrentChapter("Chapter 5");
        updated.setStatus(Novel.Status.READING);
        dbHelper.insertOrUpdateNovel(updated);

        List<Novel> novels = dbHelper.getAllNovels();
        assertEquals(1, novels.size());
        assertEquals("Chapter 5", novels.get(0).getCurrentChapter());
    }

    @Test
    public void deleteNovel() {
        Novel novel = new Novel("Delete Me", "https://example.com/delete");
        novel.setStatus(Novel.Status.READING);
        dbHelper.insertOrUpdateNovel(novel);

        assertEquals(1, dbHelper.getAllNovels().size());

        dbHelper.deleteNovel("Delete Me");

        assertEquals(0, dbHelper.getAllNovels().size());
    }

    @Test
    public void queryByStatus_filtersCorrectly() {
        Novel reading = new Novel("Reading Novel", "https://example.com/r");
        reading.setStatus(Novel.Status.READING);
        dbHelper.insertOrUpdateNovel(reading);

        Novel completed = new Novel("Completed Novel", "https://example.com/c");
        completed.setStatus(Novel.Status.COMPLETED);
        dbHelper.insertOrUpdateNovel(completed);

        Novel dropped = new Novel("Dropped Novel", "https://example.com/d");
        dropped.setStatus(Novel.Status.DROPPED);
        dbHelper.insertOrUpdateNovel(dropped);

        assertEquals(1, dbHelper.getNovelsByStatus(Novel.Status.READING).size());
        assertEquals(1, dbHelper.getNovelsByStatus(Novel.Status.COMPLETED).size());
        assertEquals(1, dbHelper.getNovelsByStatus(Novel.Status.DROPPED).size());
        assertEquals(0, dbHelper.getNovelsByStatus(Novel.Status.PLAN_TO_READ).size());
    }
}
