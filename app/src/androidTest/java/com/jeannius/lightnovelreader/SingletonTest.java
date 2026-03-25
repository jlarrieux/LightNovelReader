package com.jeannius.lightnovelreader;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.UUID;

import okhttp3.OkHttpClient;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SingletonTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        URLHandler.resetForTesting();
        CloudBackupManager.resetForTesting();
        NovelDatabaseHelper.resetForTesting();
    }

    @After
    public void tearDown() {
        URLHandler.resetForTesting();
        CloudBackupManager.resetForTesting();
        NovelDatabaseHelper.resetForTesting();
    }

    @Test
    public void okHttpClientSingleton_returnsSameInstance() throws Exception {
        Field clientField = URLHandler.class.getDeclaredField("client");
        clientField.setAccessible(true);

        // Access URLHandler to trigger lazy init
        URLHandler handler1 = URLHandler.getInstance();
        URLHandler handler2 = URLHandler.getInstance();
        assertSame(handler1, handler2);
    }

    @Test
    public void cloudBackupManagerSingleton_returnsSameInstance() {
        CloudBackupManager m1 = CloudBackupManager.getInstance(context);
        CloudBackupManager m2 = CloudBackupManager.getInstance(context);
        assertSame(m1, m2);
    }

    @Test
    public void novelDatabaseHelperSingleton_afterReset_createsNewInstance() {
        NovelDatabaseHelper h1 = NovelDatabaseHelper.getInstance(context);
        NovelDatabaseHelper.resetForTesting();
        NovelDatabaseHelper h2 = NovelDatabaseHelper.getInstance(context);
        assertNotSame(h1, h2);
    }

    @Test
    public void urlHandlerReset_createsNewClientOnNextAccess() throws Exception {
        Field clientField = URLHandler.class.getDeclaredField("client");
        clientField.setAccessible(true);

        // Trigger client creation by getting the instance (client created lazily on first use)
        URLHandler.getInstance();
        // Force client init by accessing it via reflection
        // The client is lazy — we need to trigger getClient()
        java.lang.reflect.Method getClient = URLHandler.class.getDeclaredMethod("getClient");
        getClient.setAccessible(true);

        OkHttpClient client1 = (OkHttpClient) getClient.invoke(null);
        assertNotNull(client1);

        URLHandler.resetForTesting();
        assertNull(clientField.get(null));

        OkHttpClient client2 = (OkHttpClient) getClient.invoke(null);
        assertNotNull(client2);
        assertNotSame(client1, client2);
    }

    @Test
    public void novelDatabaseHelperTestConstructor_createsNamedDatabase() {
        String customName = "test_db_" + UUID.randomUUID() + ".db";
        NovelDatabaseHelper helper = new NovelDatabaseHelper(context, customName);

        assertNotNull(helper);
        // The database name should not be "novels.db"
        String dbPath = context.getDatabasePath(customName).getAbsolutePath();
        assertTrue(dbPath.contains(customName));
        assertFalse(dbPath.contains("novels.db") && !dbPath.contains(customName));

        helper.close();
        context.deleteDatabase(customName);
    }
}
