package com.jeannius.lightnovelreader.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import javax.xml.parsers.DocumentBuilderFactory;

public class BackupRestoreDocumentationTest {

    @Test
    public void androidBackupRuleFilesDocumentFileBackupWithoutChangingRules() throws Exception {
        Path fullRulesPath = Paths.get("src/main/res/xml/backup_rules.xml");
        Path extractionRulesPath = Paths.get("src/main/res/xml/data_extraction_rules.xml");
        String fullRulesText = read(fullRulesPath);
        String extractionRulesText = read(extractionRulesPath);
        Document fullRules = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(fullRulesPath.toFile());
        Document extractionRules = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(extractionRulesPath.toFile());

        assertEquals("full-backup-content", fullRules.getDocumentElement().getNodeName());
        assertEquals(0, childElementCount(fullRules.getDocumentElement()));
        assertEquals("data-extraction-rules", extractionRules.getDocumentElement().getNodeName());
        assertEquals(1, childElementCount(extractionRules.getDocumentElement()));
        assertEquals("cloud-backup", firstChildElement(extractionRules.getDocumentElement())
                .getNodeName());
        assertEquals(0, extractionRules.getElementsByTagName("device-transfer").getLength());
        assertTrue(fullRulesText.contains("Android backs up the database file"));
        assertTrue(extractionRulesText.contains("Android backs up the database file"));
        assertTrue(fullRulesText.contains("no custom BackupAgent filters rows"));
        assertTrue(extractionRulesText.contains("no custom BackupAgent filters rows"));
    }

    @Test
    public void settingsRestoreSuccessUsesExactMessageAndClearsTransientReaderNavigation()
            throws Exception {
        String strings = read(Paths.get("src/main/res/values/strings.xml"));
        String settings = read(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/fragments/SettingsFragment.java"));
        String mainActivity = read(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/MainActivityWithBottomNav.java"));
        String reader = read(Paths.get(
                "src/main/java/com/jeannius/lightnovelreader/fragments/ReaderFragment.java"));

        assertTrue(strings.contains("New Google Drive backups omit replay copies. Older backups may still include them; you can recreate missing copies from the Library menu."));
        assertTrue(settings.contains("clearTransientReaderNavigation();"));
        assertTrue(settings.contains("Toast.makeText(requireContext(), R.string.drive_restore_success"));
        assertTrue(settings.contains("popBackStackImmediate(null,"));
        assertTrue(mainActivity.contains("popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE)"));
        assertTrue(reader.contains("outState.putLong(STATE_REPLAY_COPY_ID, replayCopyId)"));
        assertFalse(settings.contains("currentLinkFileName"));
        assertFalse(settings.contains("novelMapFileName"));
    }

    @Test
    public void readmeStatesInventoryAndSQLiteVerificationBoundary() throws Exception {
        String readme = read(Paths.get("../README.md"));

        assertTrue(readme.contains("380 declared tests in 36 Java/Kotlin test files"));
        assertTrue(readme.contains("The server2 JVM suite does not execute the real playback service, the actual SQLite copy-row save, or screen-off listening; only phone checks cover those behaviors, which the Overlord adds to T007."));
        assertTrue(readme.contains("does not execute SQLite snapshot filtering"));
        assertTrue(readme.contains("Android file restore"));
        assertTrue(readme.contains("foreign-key cascade behavior"));
        assertTrue(readme.contains("migration of an old Drive database"));
        assertTrue(readme.contains("Real-device behavior is unverified"));
        assertTrue(readme.contains("it backs up the database file"));
        assertTrue(readme.contains("ordinary replay copies"));
        assertTrue(readme.contains("remembered start URL"));
        assertTrue(readme.contains("No custom `BackupAgent` filters database rows"));
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static int childElementCount(Element parent) {
        NodeList children = parent.getChildNodes();
        int count = 0;
        for (int index = 0; index < children.getLength(); index++) {
            if (children.item(index).getNodeType() == Node.ELEMENT_NODE) count++;
        }
        return count;
    }

    private static Element firstChildElement(Element parent) {
        NodeList children = parent.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            Node child = children.item(index);
            if (child.getNodeType() == Node.ELEMENT_NODE) return (Element) child;
        }
        return null;
    }
}
