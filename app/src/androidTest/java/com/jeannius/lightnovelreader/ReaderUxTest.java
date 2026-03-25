package com.jeannius.lightnovelreader;

import android.widget.Button;
import android.widget.EditText;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.fragments.ReaderFragment;
import com.jeannius.lightnovelreader.webparser.WebParserResponse;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReaderUxTest {

    @Test
    public void speakButton_setsFlag_thenClearedOnEmptyUrl() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();
                fm.executePendingTransactions();

                Fragment fragment = fm.findFragmentById(R.id.fragment_container);
                assertTrue(fragment instanceof ReaderFragment);

                try {
                    Field flagField = ReaderFragment.class.getDeclaredField("launchTtsAfterLoad");
                    flagField.setAccessible(true);

                    EditText urlEditText = fragment.getView().findViewById(R.id.url);
                    urlEditText.setText("");

                    Button speakButton = fragment.getView().findViewById(R.id.button);
                    speakButton.performClick();

                    assertFalse("launchTtsAfterLoad should be cleared on empty URL",
                            flagField.getBoolean(fragment));
                } catch (Exception e) {
                    fail(e.getMessage());
                }
            });
        }
    }

    @Test
    public void speakButton_setsFlag_thenClearedOnInvalidUrl() {
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();
                fm.executePendingTransactions();

                Fragment fragment = fm.findFragmentById(R.id.fragment_container);
                try {
                    Field flagField = ReaderFragment.class.getDeclaredField("launchTtsAfterLoad");
                    flagField.setAccessible(true);

                    EditText urlEditText = fragment.getView().findViewById(R.id.url);
                    urlEditText.setText("not-a-valid-url");

                    Button speakButton = fragment.getView().findViewById(R.id.button);
                    speakButton.performClick();

                    assertFalse("launchTtsAfterLoad should be cleared on invalid URL",
                            flagField.getBoolean(fragment));
                } catch (Exception e) {
                    fail(e.getMessage());
                }
            });
        }
    }

    @Test
    public void speakButton_withFakeContent_flagClearedAfterCallback() {
        // Uses the testFuture seam to inject a completed future, exercising the
        // real callback path in loadNovelContent without network
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();
                fm.executePendingTransactions();

                ReaderFragment fragment = (ReaderFragment) fm.findFragmentById(R.id.fragment_container);

                // Inject a pre-completed future with fake content
                WebParserResponse fakeResponse = new WebParserResponse(
                        "https://example.com/prev", "https://example.com/next",
                        new StringBuffer("Fake chapter content"),
                        "Test Novel", "example.com", "Chapter 1");
                fragment.testFuture = CompletableFuture.completedFuture(fakeResponse);

                try {
                    Field flagField = ReaderFragment.class.getDeclaredField("launchTtsAfterLoad");
                    flagField.setAccessible(true);

                    // Set a valid URL
                    EditText urlEditText = fragment.getView().findViewById(R.id.url);
                    urlEditText.setText("https://example.com/chapter-1");

                    // Click speak — sets flag to true, calls loadNovelContent,
                    // which uses the test future, callback runs synchronously on UI thread
                    Button speakButton = fragment.getView().findViewById(R.id.button);
                    speakButton.performClick();

                    // The callback should have cleared the flag after processing
                    // (launchTtsAfterLoad is set to false in the callback when TTS launches
                    // or when tempText is empty. With content present and no real TTS engine,
                    // launchTtsApp() will be called and the flag cleared to false)
                    assertFalse("launchTtsAfterLoad should be cleared after callback",
                            flagField.getBoolean(fragment));

                    // Verify content was loaded
                    EditText fullText = fragment.getView().findViewById(R.id.fullText);
                    assertTrue("Content should be displayed",
                            fullText.getText().toString().contains("Fake chapter content"));
                } catch (Exception e) {
                    fail(e.getMessage());
                } finally {
                    fragment.testFuture = null;
                }
            });
        }
    }

    @Test
    public void loadContent_withoutSpeak_doesNotLaunchTts() {
        // Triggers loadNovelContent() via the next button (not speak), with a fake future.
        // Verifies the callback completes with launchTtsAfterLoad still false and content rendered.
        try (ActivityScenario<MainActivityWithBottomNav> scenario =
                     ActivityScenario.launch(MainActivityWithBottomNav.class)) {
            scenario.onActivity(activity -> {
                FragmentManager fm = activity.getSupportFragmentManager();
                fm.executePendingTransactions();

                ReaderFragment fragment = (ReaderFragment) fm.findFragmentById(R.id.fragment_container);

                // Inject a pre-completed future
                WebParserResponse fakeResponse = new WebParserResponse(
                        "", "https://example.com/next",
                        new StringBuffer("Content without TTS"),
                        "Test Novel", "example.com", "Chapter 1");
                fragment.testFuture = CompletableFuture.completedFuture(fakeResponse);

                try {
                    Field flagField = ReaderFragment.class.getDeclaredField("launchTtsAfterLoad");
                    flagField.setAccessible(true);

                    // Set nextLink so the next button triggers loadNovelContent
                    Field nextLinkField = ReaderFragment.class.getDeclaredField("nextLink");
                    nextLinkField.setAccessible(true);
                    nextLinkField.set(fragment, "https://example.com/chapter-2");

                    // Click next button — triggers loadNovelContent WITHOUT setting launchTtsAfterLoad
                    Button nextButton = fragment.getView().findViewById(R.id.next);
                    nextButton.performClick();

                    // After callback, flag should still be false (non-TTS load)
                    assertFalse("launchTtsAfterLoad should remain false on non-TTS load",
                            flagField.getBoolean(fragment));

                    // Content should be rendered
                    EditText fullText = fragment.getView().findViewById(R.id.fullText);
                    assertTrue("Content should be displayed after non-TTS load",
                            fullText.getText().toString().contains("Content without TTS"));
                } catch (Exception e) {
                    fail(e.getMessage());
                } finally {
                    fragment.testFuture = null;
                }
            });
        }
    }
}
