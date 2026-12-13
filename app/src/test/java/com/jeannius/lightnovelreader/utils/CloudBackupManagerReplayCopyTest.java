package com.jeannius.lightnovelreader.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

public class CloudBackupManagerReplayCopyTest {
    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void successfulUploadCleansSnapshotBeforeOneSuccessCallback() throws Exception {
        TestSnapshot snapshot = new TestSnapshot(temporaryFolder.newFile());
        CallbackRecorder callback = new CallbackRecorder(snapshot);
        AtomicInteger uploadCalls = new AtomicInteger();
        CloudBackupManager manager = manager(Runnable::run, () -> null, (file, progress) -> {
            uploadCalls.incrementAndGet();
            assertTrue(file.exists());
            progress.onProgress("uploading");
        });

        manager.backupSnapshot(snapshot, callback);

        assertEquals(1, uploadCalls.get());
        assertEquals(1, callback.successCount);
        assertEquals(0, callback.errorCount);
        assertEquals(1, callback.terminalCount);
        assertTrue(callback.snapshotClosedAtTerminal);
        assertFalse(snapshot.file.exists());
    }

    @Test
    public void uploadFailureCleansSnapshotBeforeOneErrorCallback() throws Exception {
        TestSnapshot snapshot = new TestSnapshot(temporaryFolder.newFile());
        CallbackRecorder callback = new CallbackRecorder(snapshot);
        CloudBackupManager manager = manager(Runnable::run, () -> null,
                (file, progress) -> { throw new IOException("network unavailable"); });

        manager.backupSnapshot(snapshot, callback);

        assertEquals(0, callback.successCount);
        assertEquals(1, callback.errorCount);
        assertEquals(1, callback.terminalCount);
        assertTrue(callback.snapshotClosedAtTerminal);
        assertTrue(callback.error.contains("network unavailable"));
        assertFalse(snapshot.file.exists());
    }

    @Test
    public void cleanupFailureAfterUploadSuccessReturnsOneErrorCallback() throws Exception {
        TestSnapshot snapshot = new TestSnapshot(temporaryFolder.newFile());
        snapshot.failCleanup = true;
        CallbackRecorder callback = new CallbackRecorder(snapshot);
        CloudBackupManager manager = manager(Runnable::run, () -> null, (file, progress) -> { });

        manager.backupSnapshot(snapshot, callback);

        assertEquals(0, callback.successCount);
        assertEquals(1, callback.errorCount);
        assertEquals(1, callback.terminalCount);
        assertTrue(snapshot.cleanupAttempted);
        assertTrue(callback.error.contains("cleanup failed"));
        assertTrue(snapshot.file.exists());
        assertFalse(callback.snapshotClosedAtTerminal);
        assertTrue(snapshot.file.delete());
    }

    @Test
    public void synchronousAdmissionFailureCleansSnapshot() throws Exception {
        TestSnapshot snapshot = new TestSnapshot(temporaryFolder.newFile());
        CallbackRecorder callback = new CallbackRecorder(snapshot);
        AtomicInteger uploadCalls = new AtomicInteger();
        CloudBackupManager manager = manager(Runnable::run, () -> "not configured",
                (file, progress) -> uploadCalls.incrementAndGet());

        manager.backupSnapshot(snapshot, callback);

        assertEquals(0, uploadCalls.get());
        assertEquals(0, callback.successCount);
        assertEquals(1, callback.errorCount);
        assertEquals(1, callback.terminalCount);
        assertTrue(callback.snapshotClosedAtTerminal);
        assertFalse(snapshot.file.exists());
    }

    @Test
    public void executorSubmissionFailureCleansSnapshot() throws Exception {
        TestSnapshot snapshot = new TestSnapshot(temporaryFolder.newFile());
        CallbackRecorder callback = new CallbackRecorder(snapshot);
        AtomicInteger uploadCalls = new AtomicInteger();
        CloudBackupManager manager = manager(command -> {
            throw new RejectedExecutionException("executor rejected work");
        }, () -> null, (file, progress) -> uploadCalls.incrementAndGet());

        manager.backupSnapshot(snapshot, callback);

        assertEquals(0, uploadCalls.get());
        assertEquals(0, callback.successCount);
        assertEquals(1, callback.errorCount);
        assertEquals(1, callback.terminalCount);
        assertTrue(callback.snapshotClosedAtTerminal);
        assertTrue(callback.error.contains("executor rejected work"));
        assertFalse(snapshot.file.exists());
    }

    private static CloudBackupManager manager(java.util.concurrent.Executor executor,
            CloudBackupManager.BackupAdmission admission,
            CloudBackupManager.SnapshotUploader uploader) {
        return new CloudBackupManager(executor, admission, uploader);
    }

    private static final class TestSnapshot implements ReplayCopySnapshotHandle {
        private final File file;
        private boolean cleanupAttempted;
        private boolean closed;
        private boolean failCleanup;

        TestSnapshot(File file) {
            this.file = file;
        }

        @Override
        public File databaseFile() {
            return file;
        }

        @Override
        public void close() throws IOException {
            cleanupAttempted = true;
            if (failCleanup) throw new IOException("cleanup failed");
            if (file.exists() && !file.delete()) throw new IOException("delete failed");
            closed = true;
        }
    }

    private static final class CallbackRecorder implements CloudBackupManager.BackupCallback {
        private final TestSnapshot snapshot;
        private int successCount;
        private int errorCount;
        private int terminalCount;
        private boolean snapshotClosedAtTerminal;
        private String error;

        CallbackRecorder(TestSnapshot snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public void onSuccess() {
            successCount++;
            terminalCount++;
            snapshotClosedAtTerminal = snapshot.closed;
        }

        @Override
        public void onError(String error) {
            this.error = error;
            errorCount++;
            terminalCount++;
            snapshotClosedAtTerminal = snapshot.closed;
        }

        @Override
        public void onProgress(String message) { }
    }
}
