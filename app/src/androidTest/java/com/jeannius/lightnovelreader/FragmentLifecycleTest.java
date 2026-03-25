package com.jeannius.lightnovelreader;

import android.content.Context;
import android.widget.EditText;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.fragments.ReaderFragment;
import com.jeannius.lightnovelreader.fragments.LibraryFragment;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;
import com.jeannius.lightnovelreader.webparser.WebParserResponse;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class FragmentLifecycleTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        CloudBackupManager.resetForTesting();
        NovelDatabaseHelper.resetForTesting();
    }

    @After
    public void tearDown() {
        CloudBackupManager.resetForTesting();
        NovelDatabaseHelper.resetForTesting();
    }

    @Test
    public void cloudBackupManagerSingleton_returnsSameInstance() {
        CloudBackupManager instance1 = CloudBackupManager.getInstance(context);
        CloudBackupManager instance2 = CloudBackupManager.getInstance(context);
        assertSame(instance1, instance2);
    }

    @Test
    public void novelDatabaseHelperSingleton_returnsSameInstance() {
        NovelDatabaseHelper instance1 = NovelDatabaseHelper.getInstance(context);
        NovelDatabaseHelper instance2 = NovelDatabaseHelper.getInstance(context);
        assertSame(instance1, instance2);
    }

    @Test
    public void isAddedGuard_callbackAfterDetach_noException() {
        // Uses the testFuture seam with a delayed future to simulate a callback
        // firing after the fragment is detached by a tab switch
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();
                fm.executePendingTransactions();

                ReaderFragment fragment = (ReaderFragment) fm.findFragmentById(R.id.fragment_container);
                assertTrue(fragment.isAdded());

                // Create a future that we'll complete AFTER the fragment is detached
                CompletableFuture<WebParserResponse> delayedFuture = new CompletableFuture<>();
                fragment.testFuture = delayedFuture;

                // Set URL and trigger loadNovelContent (which uses our delayed future)
                EditText urlEditText = fragment.getView().findViewById(R.id.url);
                urlEditText.setText("https://freewebnovel.com/test/chapter-1.html");

                // Click speak to trigger loadNovelContent
                fragment.getView().findViewById(R.id.button).performClick();

                // Switch tabs — detaches the fragment while callback is pending
                activity.findViewById(R.id.navigation_library).performClick();
                fm.executePendingTransactions();

                Fragment current = fm.findFragmentById(R.id.fragment_container);
                assertTrue("Should be LibraryFragment", current instanceof LibraryFragment);

                // Now complete the future — callback fires on detached fragment
                // Without isAdded() guards, this would crash with IllegalStateException
                WebParserResponse response = new WebParserResponse(
                        "", "", new StringBuffer("Late content"),
                        "Test", "example.com", "Ch1");
                delayedFuture.complete(response);

                // If we reach here, the isAdded() guard prevented the crash
                fragment.testFuture = null;
            });
        }
    }

    @Test
    public void navigateToReaderWithUrl_thenTabSwitch_noException() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();

                activity.navigateToReaderWithUrl("https://freewebnovel.com/test/chapter-1.html");
                fm.executePendingTransactions();

                // Immediately switch tabs
                activity.findViewById(R.id.navigation_library).performClick();
                fm.executePendingTransactions();

                Fragment current = fm.findFragmentById(R.id.fragment_container);
                assertTrue("Should be LibraryFragment", current instanceof LibraryFragment);
            });
        }
    }

    @Test
    public void activityRecreation_fragmentSurvives() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {

            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                assertTrue(fragment instanceof ReaderFragment);
                assertTrue(fragment.isAdded());
            });

            scenario.recreate();

            scenario.onActivity(activity -> {
                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                assertNotNull("Fragment should survive recreation", fragment);
                assertTrue("Fragment should be added", fragment.isAdded());
            });
        }
    }
}
