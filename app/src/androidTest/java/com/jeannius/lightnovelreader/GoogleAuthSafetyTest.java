package com.jeannius.lightnovelreader;

import android.content.Context;
import android.widget.Button;

import androidx.fragment.app.Fragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.fragments.SettingsFragment;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class GoogleAuthSafetyTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        CloudBackupManager.resetForTesting();
        CloudBackupManager.resetSignInPromptForTesting();
    }

    @After
    public void tearDown() {
        CloudBackupManager.resetForTesting();
    }

    private void forceIsSignedIn(Fragment fragment, boolean value) throws Exception {
        Field field = SettingsFragment.class.getDeclaredField("isSignedIn");
        field.setAccessible(true);
        field.set(fragment, value);
    }

    @Test
    public void signInWithNullClient_showsToast_noCrash() {
        // Force isSignedIn=false so button enters signInToGoogle() regardless of device account
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                activity.navigateToSettings();
                activity.getSupportFragmentManager().executePendingTransactions();

                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                assertTrue(fragment instanceof SettingsFragment);

                CloudBackupManager.getInstance(context).setGoogleSignInClientForTesting(null);
                try {
                    forceIsSignedIn(fragment, false);
                } catch (Exception e) {
                    fail("Could not force isSignedIn: " + e.getMessage());
                }

                Button signInButton = fragment.getView().findViewById(R.id.sign_in_google_button);
                signInButton.performClick();

                // No crash = signInToGoogle() null-client guard works
                assertNull(CloudBackupManager.getInstance(context).getSignInClient());
            });
        }
    }

    @Test
    public void signOutWithNullClient_showsToast_noCrash() {
        // Force isSignedIn=true so button enters signOutFromGoogle()
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                activity.navigateToSettings();
                activity.getSupportFragmentManager().executePendingTransactions();

                Fragment fragment = activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_container);
                assertTrue(fragment instanceof SettingsFragment);

                CloudBackupManager.getInstance(context).setGoogleSignInClientForTesting(null);
                try {
                    forceIsSignedIn(fragment, true);
                } catch (Exception e) {
                    fail("Could not force isSignedIn: " + e.getMessage());
                }

                Button signInButton = fragment.getView().findViewById(R.id.sign_in_google_button);
                signInButton.performClick();

                // No crash = signOutFromGoogle() null-client guard works
                assertNull(CloudBackupManager.getInstance(context).getSignInClient());
            });
        }
    }

    @Test
    public void isConfigured_falseWhenClientNull() {
        CloudBackupManager manager = CloudBackupManager.getInstance(context);
        manager.setGoogleSignInClientForTesting(null);
        assertFalse(manager.isConfigured());
    }
}
