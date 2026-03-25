package com.jeannius.lightnovelreader;

import android.widget.EditText;

import androidx.fragment.app.Fragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.fragments.ReaderFragment;
import com.jeannius.lightnovelreader.model.Novel;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReaderStatePersistenceTest {

    @Before
    public void setUp() {
        NovelDatabaseHelper.resetForTesting();
    }

    @After
    public void tearDown() {
        NovelDatabaseHelper.resetForTesting();
        ApplicationProvider.getApplicationContext().deleteFile("readerContentCache");
    }

    @Test
    public void contentSurvivesActivityRecreation() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {

            // Simulate loaded content state by setting fragment fields directly
            // (loadNovelContent requires network; design says no MockWebServer)
            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                assertTrue(fragment instanceof ReaderFragment);

                try {
                    setField(fragment, "currentLink", "https://freewebnovel.com/test/chapter-5.html");
                    setField(fragment, "nextLink", "https://freewebnovel.com/test/chapter-6.html");
                    setField(fragment, "previousLink", "https://freewebnovel.com/test/chapter-4.html");
                    setField(fragment, "tempText", new StringBuffer("Chapter 5 content\nWith multiple paragraphs"));

                    // Set UI to match
                    EditText urlEditText = fragment.getView().findViewById(R.id.url);
                    urlEditText.setText("https://freewebnovel.com/test/chapter-5.html");
                    EditText fullText = fragment.getView().findViewById(R.id.fullText);
                    fullText.setText("Chapter 5 content\nWith multiple paragraphs");
                } catch (Exception e) {
                    fail("Could not set fragment state: " + e.getMessage());
                }
            });

            // Recreate the activity (simulates process death)
            scenario.recreate();

            // Verify restored state
            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                assertNotNull("Fragment should survive recreation", fragment);
                assertTrue(fragment instanceof ReaderFragment);

                try {
                    // Links should be restored from saved instance Bundle
                    String currentLink = (String) getField(fragment, "currentLink");
                    assertEquals("https://freewebnovel.com/test/chapter-5.html", currentLink);

                    String nextLink = (String) getField(fragment, "nextLink");
                    assertEquals("https://freewebnovel.com/test/chapter-6.html", nextLink);

                    String previousLink = (String) getField(fragment, "previousLink");
                    assertEquals("https://freewebnovel.com/test/chapter-4.html", previousLink);

                    // URL should be restored in EditText
                    EditText urlEditText = fragment.getView().findViewById(R.id.url);
                    assertEquals("https://freewebnovel.com/test/chapter-5.html",
                            urlEditText.getText().toString());

                    // Content should be restored from cache file (not blank)
                    EditText fullText = fragment.getView().findViewById(R.id.fullText);
                    String restoredContent = fullText.getText().toString();
                    assertTrue("Content should be restored from cache",
                            restoredContent.contains("Chapter 5 content"));
                    assertTrue("Multiline content should survive",
                            restoredContent.contains("multiple paragraphs"));
                } catch (Exception e) {
                    fail("Could not verify restored state: " + e.getMessage());
                }
            });
        }
    }

    @Test
    public void personalNotesFunctionalAfterRestore() {
        android.content.Context context = ApplicationProvider.getApplicationContext();
        // Insert a novel in the database that matches the URL we'll restore
        NovelDatabaseHelper dbHelper = NovelDatabaseHelper.getInstance(context);
        Novel novel = new Novel("Test Novel", "https://freewebnovel.com/test/chapter-5.html");
        novel.setPersonalNotes("My personal notes about this chapter");
        novel.setStatus(Novel.Status.READING);
        dbHelper.insertOrUpdateNovel(novel);

        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {

            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                try {
                    setField(fragment, "currentLink", "https://freewebnovel.com/test/chapter-5.html");
                    setField(fragment, "tempText", new StringBuffer("Some content"));
                    EditText urlEditText = fragment.getView().findViewById(R.id.url);
                    urlEditText.setText("https://freewebnovel.com/test/chapter-5.html");
                } catch (Exception e) {
                    fail(e.getMessage());
                }
            });

            scenario.recreate();

            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                try {
                    // After restore, titleAndHost and currentNovel should be rebound from DB
                    String titleAndHost = (String) getField(fragment, "titleAndHost");
                    assertNotNull("titleAndHost should be rebound", titleAndHost);
                    assertTrue("titleAndHost should contain novel title",
                            titleAndHost.contains("Test Novel"));

                    Novel currentNovel = (Novel) getField(fragment, "currentNovel");
                    assertNotNull("currentNovel should be rebound from DB", currentNovel);
                    assertEquals("Test Novel", currentNovel.getTitle());
                    assertEquals("My personal notes about this chapter",
                            currentNovel.getPersonalNotes());
                } catch (Exception e) {
                    fail("Could not verify notes restoration: " + e.getMessage());
                }
            });
        }
    }

    @Test
    public void noNetworkFetchOnRestore() {
        // Verify that onViewStateRestored does NOT call loadNovelContent
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {

            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                try {
                    setField(fragment, "currentLink", "https://freewebnovel.com/test/chapter-5.html");
                    setField(fragment, "tempText", new StringBuffer("Cached content"));
                } catch (Exception e) {
                    fail(e.getMessage());
                }
            });

            scenario.recreate();

            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                // loadingLayout should NOT be visible (would be visible if loadNovelContent was called)
                android.view.View loadingLayout = fragment.getView().findViewById(R.id.loading_layout);
                assertNotEquals("Loading layout should not be visible (no network fetch)",
                        android.view.View.VISIBLE, loadingLayout.getVisibility());
            });
        }
    }

    @Test
    public void freshNavigation_hasEmptyLinks() throws Exception {
        ReaderFragment fragment = new ReaderFragment();
        assertEquals("", getField(fragment, "currentLink"));
        assertEquals("", getField(fragment, "nextLink"));
        assertEquals("", getField(fragment, "previousLink"));
    }

    private void setField(Object obj, String fieldName, Object value) throws Exception {
        Field field = obj.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(obj, value);
    }

    private Object getField(Object obj, String fieldName) throws Exception {
        Field field = obj.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(obj);
    }
}
