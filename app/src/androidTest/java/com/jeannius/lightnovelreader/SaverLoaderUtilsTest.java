package com.jeannius.lightnovelreader;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SaverLoaderUtilsTest {

    private Context context;
    private static final String TEST_FILE = "test_saver_loader";

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        context.deleteFile(TEST_FILE);
    }

    @After
    public void tearDown() {
        context.deleteFile(TEST_FILE);
    }

    @Test
    public void multilineString_roundTrips() {
        String multiline = "Line one\nLine two\nLine three\nLine four";

        SaverLoaderUtils.saveLocally(multiline, TEST_FILE, context);
        String loaded = SaverLoaderUtils.loadFromLocal(TEST_FILE, context);

        assertEquals(multiline, loaded);
    }

    @Test
    public void emptyString_roundTrips() {
        SaverLoaderUtils.saveLocally("", TEST_FILE, context);
        String loaded = SaverLoaderUtils.loadFromLocal(TEST_FILE, context);

        assertEquals("", loaded);
    }

    @Test
    public void singleLineString_roundTrips() {
        String single = "Just a single line of text with no newlines";

        SaverLoaderUtils.saveLocally(single, TEST_FILE, context);
        String loaded = SaverLoaderUtils.loadFromLocal(TEST_FILE, context);

        assertEquals(single, loaded);
    }

    @Test
    public void loadFromLocal_nonExistentFile_returnsEmpty() {
        String loaded = SaverLoaderUtils.loadFromLocal("nonexistent_file_xyz", context);
        assertEquals("", loaded);
    }

    @Test
    public void largeMultilineString_roundTrips() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            if (i > 0) sb.append("\n");
            sb.append("This is line number ").append(i).append(" with some content to make it longer.");
        }
        String large = sb.toString();

        SaverLoaderUtils.saveLocally(large, TEST_FILE, context);
        String loaded = SaverLoaderUtils.loadFromLocal(TEST_FILE, context);

        assertEquals(large, loaded);
    }
}
