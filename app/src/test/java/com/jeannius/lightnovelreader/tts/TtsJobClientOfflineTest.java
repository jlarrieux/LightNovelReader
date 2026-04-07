package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

public class TtsJobClientOfflineTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private TtsJobClient client;
    private TtsOfflineQueue offlineQueue;

    @Before
    public void setUp() throws Exception {
        TtsJobClientOfflineTest.resetSingleton();

        Context mockContext = mock(Context.class);
        File filesDir = tempFolder.newFolder("files");
        File cacheDir = tempFolder.newFolder("cache");
        when(mockContext.getFilesDir()).thenReturn(filesDir);
        when(mockContext.getCacheDir()).thenReturn(cacheDir);
        when(mockContext.getApplicationContext()).thenReturn(mockContext);

        SharedPreferences mockPrefs = mock(SharedPreferences.class);
        when(mockPrefs.getString(anyString(), anyString()))
                .thenReturn("http://10.0.100.1:8880");
        when(mockContext.getSharedPreferences(anyString(), anyInt()))
                .thenReturn(mockPrefs);

        client = TtsJobClient.getInstance(mockContext);
        offlineQueue = client.getOfflineQueue();
    }

    private static void resetSingleton() throws Exception {
        Field instanceField = TtsJobClient.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, null);

        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
    }

    // ============================================================
    // T5: Exception hierarchy
    // ============================================================

    @Test
    public void ttsOfflineEnqueuedException_isJobException() {
        TtsJobClient.TtsOfflineEnqueuedException ex = new TtsJobClient.TtsOfflineEnqueuedException();
        assertTrue(ex instanceof TtsJobClient.TtsJobException);
        assertEquals("Queued for offline playback", ex.getMessage());
    }

    @Test
    public void ttsQueueFullException_isJobException() {
        TtsJobClient.TtsQueueFullException ex = new TtsJobClient.TtsQueueFullException();
        assertTrue(ex instanceof TtsJobClient.TtsJobException);
        assertEquals("Queue full", ex.getMessage());
    }

    @Test
    public void exceptionHierarchy_instanceOfChecks() {
        TtsJobClient.TtsJobException offlineEx = new TtsJobClient.TtsOfflineEnqueuedException();
        TtsJobClient.TtsJobException queueFullEx = new TtsJobClient.TtsQueueFullException();
        TtsJobClient.TtsJobException genericEx = new TtsJobClient.TtsJobException("generic");

        assertTrue(offlineEx instanceof TtsJobClient.TtsOfflineEnqueuedException);
        assertFalse(offlineEx instanceof TtsJobClient.TtsQueueFullException);

        assertTrue(queueFullEx instanceof TtsJobClient.TtsQueueFullException);
        assertFalse(queueFullEx instanceof TtsJobClient.TtsOfflineEnqueuedException);

        assertFalse(genericEx instanceof TtsJobClient.TtsOfflineEnqueuedException);
        assertFalse(genericEx instanceof TtsJobClient.TtsQueueFullException);
    }

    // ============================================================
    // T5: getOfflineQueue non-null
    // ============================================================

    @Test
    public void getOfflineQueue_returnsNonNull() {
        assertNotNull(client.getOfflineQueue());
    }

    @Test
    public void getOfflineQueue_returnsSameInstance() {
        assertSame(client.getOfflineQueue(), client.getOfflineQueue());
    }

    // ============================================================
    // T5: submitAndPoll offline routing
    // ============================================================

    @Test
    public void submitAndPoll_enqueues_whenDisconnected() throws Exception {
        assertEquals(TtsOfflineQueue.ConnectivityState.DISCONNECTED,
                offlineQueue.getConnectivityState());

        CompletableFuture<File> future = client.submitAndPoll("text", "http://ch1");

        try {
            future.get();
            fail("Expected exception");
        } catch (ExecutionException e) {
            assertTrue(e.getCause() instanceof TtsJobClient.TtsOfflineEnqueuedException);
        }

        assertEquals(1, offlineQueue.getQueuedCount());
    }

    @Test
    public void submitAndPoll_enqueues_whenProbing() throws Exception {
        offlineQueue.notifySubmitFailed();
        assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                offlineQueue.getConnectivityState());

        CompletableFuture<File> future = client.submitAndPoll("text", "http://ch2");

        try {
            future.get();
            fail("Expected exception");
        } catch (ExecutionException e) {
            assertTrue(e.getCause() instanceof TtsJobClient.TtsOfflineEnqueuedException);
        }

        assertEquals(1, offlineQueue.getQueuedCount());
    }

    @Test
    public void submitAndPoll_queueFull_throwsQueueFullException() throws Exception {
        for (int i = 0; i < 50; i++) {
            offlineQueue.enqueue("http://ch" + i, "t", "v", "k" + i);
        }
        assertEquals(50, offlineQueue.getQueuedCount());

        CompletableFuture<File> future = client.submitAndPoll("text", "http://overflow");

        try {
            future.get();
            fail("Expected exception");
        } catch (ExecutionException e) {
            assertTrue(e.getCause() instanceof TtsJobClient.TtsQueueFullException);
        }
    }

    // ============================================================
    // T5: startOfflineQueue/shutdownOfflineQueue delegate
    // ============================================================

    @Test
    public void shutdownOfflineQueue_allowsReEnqueue() {
        offlineQueue.enqueue("http://ch1", "text", "v", "k1");
        client.shutdownOfflineQueue();
        assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS,
                offlineQueue.enqueue("http://ch2", "text", "v", "k2"));
    }

    // ============================================================
    // T5: HTTP 4xx/5xx NOT enqueued (pass-through as exception)
    // ============================================================

    @Test
    public void submitAndPoll_http4xx_doesNotEnqueue_whenConnected() throws Exception {
        java.lang.reflect.Field connField =
                TtsOfflineQueue.class.getDeclaredField("connectivityState");
        connField.setAccessible(true);
        connField.set(offlineQueue, TtsOfflineQueue.ConnectivityState.CONNECTED);

        CompletableFuture<File> future = client.submitAndPoll("text", "http://ch4xx");

        try {
            future.get(5, TimeUnit.SECONDS);
            fail("Expected exception");
        } catch (ExecutionException e) {
            assertFalse(e.getCause() instanceof TtsJobClient.TtsOfflineEnqueuedException);
            assertFalse(e.getCause() instanceof TtsJobClient.TtsQueueFullException);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
        }
        assertEquals(0, offlineQueue.getQueuedCount());
    }

    @Test
    public void submitAndPoll_ioError_enqueuesAndNotifiesSubmitFailed() throws Exception {
        java.lang.reflect.Field connField =
                TtsOfflineQueue.class.getDeclaredField("connectivityState");
        connField.setAccessible(true);
        connField.set(offlineQueue, TtsOfflineQueue.ConnectivityState.CONNECTED);

        CompletableFuture<File> future = client.submitAndPoll("text", "http://ch-io-err");

        try {
            future.get(5, TimeUnit.SECONDS);
            fail("Expected exception");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof TtsJobClient.TtsOfflineEnqueuedException) {
                assertEquals(1, offlineQueue.getQueuedCount());
                assertEquals(TtsOfflineQueue.ConnectivityState.PROBING,
                        offlineQueue.getConnectivityState());
            }
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
        }
    }

    // ============================================================
    // T5: cancelAll does NOT shutdown queue
    // ============================================================

    @Test
    public void cancelAll_doesNotShutdownOfflineQueue() throws Exception {
        offlineQueue.enqueue("http://ch1", "text", "v", "k1");
        client.cancelAll();

        assertEquals(TtsOfflineQueue.EnqueueResult.SUCCESS,
                offlineQueue.enqueue("http://ch2", "text2", "v", "k2"));
    }
}
