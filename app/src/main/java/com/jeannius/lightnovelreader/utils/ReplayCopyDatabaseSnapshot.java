package com.jeannius.lightnovelreader.utils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** Owns a closed, replay-filtered sibling copy of the live novels database. */
public final class ReplayCopyDatabaseSnapshot implements ReplayCopySnapshotHandle {
    public static final String DATABASE_PREFIX = "novels-drive-backup-";
    public static final String DATABASE_SUFFIX = ".db";

    public interface DatabaseOperations {
        DatabaseSession open(File databaseFile) throws Exception;
    }

    public interface SnapshotConsumer {
        void accept(ReplayCopyDatabaseSnapshot snapshot) throws Exception;
    }

    /** Android-free operations required to filter and verify the copied database. */
    public interface DatabaseSession extends AutoCloseable {
        void enableForeignKeys() throws Exception;

        void beginTransaction() throws Exception;

        void deleteReplayCopies() throws Exception;

        void markTransactionSuccessful() throws Exception;

        void endTransaction() throws Exception;

        boolean hasReplayCopies() throws Exception;

        boolean integrityCheckOk() throws Exception;

        void checkpoint() throws Exception;

        @Override
        void close() throws Exception;
    }

    private final File databaseFile;
    private boolean closed;

    private ReplayCopyDatabaseSnapshot(File databaseFile) {
        this.databaseFile = databaseFile;
    }

    public static ReplayCopyDatabaseSnapshot create(File liveDatabase,
            DatabaseOperations operations) throws Exception {
        if (liveDatabase == null || !liveDatabase.isFile()) {
            throw new IOException("Live database is unavailable");
        }
        if (operations == null) throw new IllegalArgumentException("operations is required");

        File parent = liveDatabase.getAbsoluteFile().getParentFile();
        if (parent == null || !parent.isDirectory()) {
            throw new IOException("Live database parent directory is unavailable");
        }

        File snapshotFile = File.createTempFile(DATABASE_PREFIX, DATABASE_SUFFIX, parent);
        try {
            copyFile(liveDatabase, snapshotFile);
            try (DatabaseSession database = operations.open(snapshotFile)) {
                database.enableForeignKeys();
                database.beginTransaction();
                try {
                    database.deleteReplayCopies();
                    database.markTransactionSuccessful();
                } finally {
                    database.endTransaction();
                }

                if (database.hasReplayCopies()) {
                    throw new IOException("Replay rows remain in the Drive snapshot");
                }
                if (!database.integrityCheckOk()) {
                    throw new IOException("Drive snapshot integrity check failed");
                }
                database.checkpoint();
            }
            return new ReplayCopyDatabaseSnapshot(snapshotFile);
        } catch (Exception error) {
            try {
                deleteOwnedFiles(snapshotFile);
            } catch (IOException cleanupError) {
                error.addSuppressed(cleanupError);
            }
            throw error;
        }
    }

    /** Transfers ownership only after a fully prepared snapshot reaches the consumer. */
    public static void prepareAndTransfer(File liveDatabase, DatabaseOperations operations,
            SnapshotConsumer consumer) throws Exception {
        if (consumer == null) throw new IllegalArgumentException("consumer is required");
        ReplayCopyDatabaseSnapshot snapshot = create(liveDatabase, operations);
        try {
            consumer.accept(snapshot);
        } catch (Exception error) {
            try {
                snapshot.close();
            } catch (IOException cleanupError) {
                error.addSuppressed(cleanupError);
            }
            throw error;
        }
    }

    @Override
    public File databaseFile() {
        return databaseFile;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        deleteOwnedFiles(databaseFile);
        closed = true;
    }

    private static void copyFile(File source, File destination) throws IOException {
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(destination, false)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = input.read(buffer)) != -1) {
                output.write(buffer, 0, bytesRead);
            }
            output.getFD().sync();
        }
    }

    private static void deleteOwnedFiles(File databaseFile) throws IOException {
        IOException failure = null;
        String path = databaseFile.getAbsolutePath();
        File[] ownedFiles = {
                new File(path + "-wal"),
                new File(path + "-shm"),
                new File(path + "-journal"),
                databaseFile
        };
        for (File file : ownedFiles) {
            if (!file.exists() || file.delete()) continue;
            IOException deleteError = new IOException("Unable to delete Drive snapshot file");
            if (failure == null) failure = deleteError;
            else failure.addSuppressed(deleteError);
        }
        if (failure != null) throw failure;
    }
}

interface ReplayCopySnapshotHandle extends AutoCloseable {
    File databaseFile();

    @Override
    void close() throws IOException;
}
