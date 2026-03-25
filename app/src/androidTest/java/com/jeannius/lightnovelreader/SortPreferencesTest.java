package com.jeannius.lightnovelreader;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.utils.SortPreferences;
import com.jeannius.lightnovelreader.utils.SortPreferences.SortType;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SortPreferencesTest {

    private Context context;
    private SortPreferences sortPreferences;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        // Clear SortPreferences shared prefs before each test
        context.getSharedPreferences("SortPreferences", Context.MODE_PRIVATE)
                .edit().clear().commit();
        sortPreferences = new SortPreferences(context);
    }

    @After
    public void tearDown() {
        context.getSharedPreferences("SortPreferences", Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    @Test
    public void tabSortType_savedAndRestored() {
        sortPreferences.saveSortType("READING", SortType.DATE_ADDED_NEWEST);

        // Create a fresh instance to simulate app restart
        SortPreferences freshPrefs = new SortPreferences(context);
        SortType restored = freshPrefs.getSortType("READING");

        assertEquals(SortType.DATE_ADDED_NEWEST, restored);
    }

    @Test
    public void globalSortType_savedAndRestored() {
        sortPreferences.saveGlobalSortType(SortType.ALPHABETICAL_DESC);

        SortPreferences freshPrefs = new SortPreferences(context);
        SortType restored = freshPrefs.getGlobalSortType();

        assertEquals(SortType.ALPHABETICAL_DESC, restored);
    }

    @Test
    public void defaultSortType_isAlphabeticalAsc() {
        SortType defaultSort = sortPreferences.getSortType("READING");
        assertEquals(SortType.ALPHABETICAL_ASC, defaultSort);
    }

    @Test
    public void differentTabs_haveSeparateSortTypes() {
        sortPreferences.saveSortType("READING", SortType.DATE_ADDED_NEWEST);
        sortPreferences.saveSortType("COMPLETED", SortType.ALPHABETICAL_DESC);

        assertEquals(SortType.DATE_ADDED_NEWEST, sortPreferences.getSortType("READING"));
        assertEquals(SortType.ALPHABETICAL_DESC, sortPreferences.getSortType("COMPLETED"));
    }

    @Test
    public void overwriteSortType_replacesOldValue() {
        sortPreferences.saveSortType("READING", SortType.DATE_ADDED_OLDEST);
        sortPreferences.saveSortType("READING", SortType.ALPHABETICAL_DESC);

        assertEquals(SortType.ALPHABETICAL_DESC, sortPreferences.getSortType("READING"));
    }

    @Test
    public void invalidSortType_fallsBackToDefault() {
        // Manually write an invalid value to SharedPreferences
        context.getSharedPreferences("SortPreferences", Context.MODE_PRIVATE)
                .edit().putString("sort_type_READING", "INVALID_VALUE").commit();

        SortPreferences freshPrefs = new SortPreferences(context);
        assertEquals(SortType.ALPHABETICAL_ASC, freshPrefs.getSortType("READING"));
    }
}
