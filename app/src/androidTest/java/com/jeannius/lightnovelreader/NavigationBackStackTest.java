package com.jeannius.lightnovelreader;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.fragments.LibraryFragment;
import com.jeannius.lightnovelreader.fragments.ReaderFragment;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class NavigationBackStackTest {

    @Test
    public void tabSwitch_clearsBackStack() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();

                // Switch to Library tab
                activity.findViewById(R.id.navigation_library).performClick();
                fm.executePendingTransactions();

                // Switch to Settings tab
                activity.findViewById(R.id.navigation_settings).performClick();
                fm.executePendingTransactions();

                // Switch to Parsers tab
                activity.findViewById(R.id.navigation_parsers).performClick();
                fm.executePendingTransactions();

                // Back stack should be empty — tab switches call popBackStackImmediate
                assertEquals(0, fm.getBackStackEntryCount());
            });
        }
    }

    @Test
    public void libraryToReaderViaNavigateToReaderWithUrl_addsToBackStack() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();

                // Navigate to library
                activity.findViewById(R.id.navigation_library).performClick();
                fm.executePendingTransactions();

                Fragment libraryFragment = fm.findFragmentById(R.id.fragment_container);
                assertTrue("Should be LibraryFragment", libraryFragment instanceof LibraryFragment);

                // Navigate from library to reader via URL (simulating novel selection)
                activity.navigateToReaderWithUrl("https://freewebnovel.com/test/chapter-1.html");
                fm.executePendingTransactions();

                Fragment readerFragment = fm.findFragmentById(R.id.fragment_container);
                assertTrue("Should be ReaderFragment", readerFragment instanceof ReaderFragment);

                // Back stack should have one entry (the library→reader transition)
                assertEquals(1, fm.getBackStackEntryCount());
            });
        }
    }

    @Test
    public void backFromReaderToLibrary_popsBackStack() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();

                // Navigate to library
                activity.findViewById(R.id.navigation_library).performClick();
                fm.executePendingTransactions();

                // Navigate from library to reader via URL
                activity.navigateToReaderWithUrl("https://freewebnovel.com/test/chapter-1.html");
                fm.executePendingTransactions();

                assertTrue(fm.findFragmentById(R.id.fragment_container) instanceof ReaderFragment);

                // Press back
                activity.onBackPressed();
                fm.executePendingTransactions();

                // Should return to library — back stack is now empty
                assertEquals(0, fm.getBackStackEntryCount());
                Fragment current = fm.findFragmentById(R.id.fragment_container);
                assertTrue("Should return to LibraryFragment", current instanceof LibraryFragment);
            });
        }
    }
}
