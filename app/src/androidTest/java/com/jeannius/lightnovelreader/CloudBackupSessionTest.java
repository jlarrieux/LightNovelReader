package com.jeannius.lightnovelreader;

import android.content.Context;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CloudBackupSessionTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        CloudBackupManager.resetForTesting();
        CloudBackupManager.resetSignInPromptForTesting();
        NovelDatabaseHelper.resetForTesting();
    }

    @After
    public void tearDown() {
        // Clean up the test override
        CloudBackupManager manager = CloudBackupManager.getInstance(context);
        manager.testAccountOverride = null;
        CloudBackupManager.resetForTesting();
        CloudBackupManager.resetSignInPromptForTesting();
        NovelDatabaseHelper.resetForTesting();
    }

    @Test
    public void signInPromptShownOnce_withRealActivity() throws Exception {
        Field promptField = CloudBackupManager.class.getDeclaredField("signInPromptShown");
        promptField.setAccessible(true);
        assertFalse("signInPromptShown should start false", promptField.getBoolean(null));

        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                CloudBackupManager manager = CloudBackupManager.getInstance(context);
                NovelDatabaseHelper dbHelper = NovelDatabaseHelper.getInstance(context);

                // Force "not signed in" via the account-state seam — deterministic
                manager.testAccountOverride = false;

                // First call — enters prompt branch, sets signInPromptShown=true
                manager.backupToCloudIfSignedIn(dbHelper, activity);

                try {
                    assertTrue("signInPromptShown should be true after first call",
                            promptField.getBoolean(null));
                } catch (IllegalAccessException e) {
                    fail(e.getMessage());
                }

                // Second call — signInPromptShown already true, prompt suppressed
                manager.backupToCloudIfSignedIn(dbHelper, activity);

                // signInPromptShown should still be true (not reset to false)
                try {
                    assertTrue("signInPromptShown should remain true after second call",
                            promptField.getBoolean(null));
                } catch (IllegalAccessException e) {
                    fail(e.getMessage());
                }
            });
        }
    }

    @Test
    public void resetSignInPrompt_enablesPromptAgain() throws Exception {
        Field promptField = CloudBackupManager.class.getDeclaredField("signInPromptShown");
        promptField.setAccessible(true);

        promptField.set(null, true);
        assertTrue(promptField.getBoolean(null));

        CloudBackupManager.resetSignInPromptForTesting();
        assertFalse(promptField.getBoolean(null));
    }

    @Test
    public void backupToCloudIfSignedIn_nullActivity_doesNotSetPromptFlag() throws Exception {
        Field promptField = CloudBackupManager.class.getDeclaredField("signInPromptShown");
        promptField.setAccessible(true);

        CloudBackupManager manager = CloudBackupManager.getInstance(context);
        NovelDatabaseHelper dbHelper = NovelDatabaseHelper.getInstance(context);

        // Force "not signed in"
        manager.testAccountOverride = false;

        manager.backupToCloudIfSignedIn(dbHelper, null);

        assertFalse("signInPromptShown should remain false with null activity",
                promptField.getBoolean(null));
    }
}
