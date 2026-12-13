package com.jeannius.lightnovelreader.utils;

import android.content.Context;
import android.util.Log;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.drive.Drive;
import com.google.api.services.drive.DriveScopes;
import com.google.api.services.drive.model.File;
import com.google.api.services.drive.model.FileList;
import com.google.api.client.http.FileContent;
import android.widget.Toast;
import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import androidx.annotation.VisibleForTesting;

public class CloudBackupManager {
    private static final String TAG = "CloudBackupManager";
    private static final String BACKUP_FILENAME = "lightnovel_backup.db";
    private static final String APP_FOLDER = "appDataFolder";

    private static CloudBackupManager instance;
    private static boolean signInPromptShown = false;

    private Context context;
    private Drive driveService;
    private GoogleSignInClient googleSignInClient;
    private final Executor executor;
    private final BackupAdmission backupAdmission;
    private final SnapshotUploader snapshotUploader;

    public interface BackupCallback {
        void onSuccess();
        void onError(String error);
        void onProgress(String message);
    }

    interface BackupAdmission {
        String refusalReason();
    }

    interface SnapshotUploader {
        void upload(java.io.File databaseFile, ProgressReporter progressReporter) throws Exception;
    }

    interface ProgressReporter {
        void onProgress(String message);
    }

    public static synchronized CloudBackupManager getInstance(Context context) {
        if (instance == null) {
            instance = new CloudBackupManager(context.getApplicationContext());
        }
        return instance;
    }

    @VisibleForTesting
    public static void resetForTesting() {
        if (instance != null && instance.executor instanceof ExecutorService) {
            ((ExecutorService) instance.executor).shutdownNow();
        }
        instance = null;
    }

    @VisibleForTesting
    public static void resetSignInPromptForTesting() {
        signInPromptShown = false;
    }

    @VisibleForTesting
    public void setGoogleSignInClientForTesting(GoogleSignInClient client) {
        this.googleSignInClient = client;
    }

    @VisibleForTesting
    public Boolean testAccountOverride;

    @VisibleForTesting
    public boolean isSignedInForBackup() {
        if (testAccountOverride != null) return testAccountOverride;
        return GoogleSignIn.getLastSignedInAccount(context) != null;
    }

    private CloudBackupManager(Context context) {
        this.context = context;
        this.executor = Executors.newSingleThreadExecutor();
        this.backupAdmission = () -> {
            if (!isConfigured()) {
                return "Google services not properly configured. Please check Google Play Services and app configuration.";
            }
            if (driveService == null) {
                return "Drive service not initialized. Please sign out and sign in again to Google.";
            }
            return null;
        };
        this.snapshotUploader = this::uploadDatabaseToDrive;
        if (isGooglePlayServicesAvailable()) {
            initializeGoogleSignIn();
        }
    }

    CloudBackupManager(Executor executor, BackupAdmission backupAdmission,
            SnapshotUploader snapshotUploader) {
        this.context = null;
        this.executor = executor;
        this.backupAdmission = backupAdmission;
        this.snapshotUploader = snapshotUploader;
    }

    public void backupToCloudIfSignedIn(NovelDatabaseHelper databaseHelper, android.app.Activity activity) {
        if (isSignedInForBackup()) {
            GoogleSignInAccount account = GoogleSignIn.getLastSignedInAccount(context);
            if (account == null) return;
            databaseHelper.backupToCloud(this, new BackupCallback() {
                @Override
                public void onSuccess() {
                    if (activity != null && !activity.isFinishing()) {
                        activity.runOnUiThread(() ->
                            Toast.makeText(activity, "Auto backup successful", Toast.LENGTH_SHORT).show());
                    }
                }
                @Override
                public void onError(String error) {
                    if (activity != null && !activity.isFinishing()) {
                        activity.runOnUiThread(() ->
                            Toast.makeText(activity, "Auto backup failed: " + error, Toast.LENGTH_SHORT).show());
                    }
                }
                @Override
                public void onProgress(String message) { }
            });
        } else if (!signInPromptShown && activity != null && !activity.isFinishing()) {
            signInPromptShown = true;
            activity.runOnUiThread(() ->
                new androidx.appcompat.app.AlertDialog.Builder(activity)
                    .setTitle("Cloud Backup")
                    .setMessage("Sign in to Google Drive to automatically backup your reading progress?")
                    .setPositiveButton("Sign In", (dialog, which) -> {
                        if (activity instanceof com.jeannius.lightnovelreader.MainActivityWithBottomNav) {
                            ((com.jeannius.lightnovelreader.MainActivityWithBottomNav) activity).navigateToSettings();
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show());
        }
    }
    
    private boolean isGooglePlayServicesAvailable() {
        GoogleApiAvailability googleAPI = GoogleApiAvailability.getInstance();
        int resultCode = googleAPI.isGooglePlayServicesAvailable(context);
        if (resultCode != ConnectionResult.SUCCESS) {
            Log.e(TAG, "Google Play Services not available. Result code: " + resultCode);
            return false;
        }
        return true;
    }
    
    private void initializeGoogleSignIn() {
        GoogleSignInOptions gso = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .requestScopes(new Scope(DriveScopes.DRIVE_APPDATA))
                .build();
        
        googleSignInClient = GoogleSignIn.getClient(context, gso);
    }
    
    private void executeWithRetry(Runnable operation, BackupCallback callback, int maxRetries) {
        new Thread(() -> {
            int attempts = 0;
            while (attempts < maxRetries) {
                try {
                    operation.run();
                    return;
                } catch (Exception e) {
                    attempts++;
                    if (attempts >= maxRetries) {
                        callback.onError("Operation failed after " + maxRetries + " attempts: " + e.getMessage());
                        return;
                    }
                    
                    try {
                        Thread.sleep(2000 * attempts); // Exponential backoff
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        callback.onError("Operation interrupted");
                        return;
                    }
                }
            }
        }).start();
    }
    
    public GoogleSignInClient getSignInClient() {
        if (googleSignInClient == null) {
            Log.w(TAG, "GoogleSignInClient is null. Google Play Services may not be available.");
        }
        return googleSignInClient;
    }
    
    public boolean isConfigured() {
        return googleSignInClient != null && isGooglePlayServicesAvailable();
    }
    
    public void initializeDriveService(GoogleSignInAccount account) {
        if (account == null) {
            Log.w(TAG, "Cannot initialize drive service: GoogleSignInAccount is null");
            return;
        }
        
        android.accounts.Account androidAccount = account.getAccount();
        if (androidAccount == null) {
            Log.w(TAG, "Cannot initialize drive service: Android account is null");
            return;
        }
        
        if (androidAccount.name == null || androidAccount.name.trim().isEmpty()) {
            Log.w(TAG, "Cannot initialize drive service: Account name is null or empty");
            return;
        }
        
        GoogleAccountCredential credential = GoogleAccountCredential.usingOAuth2(
                context, Collections.singletonList(DriveScopes.DRIVE_APPDATA));
        credential.setSelectedAccount(androidAccount);
        
        driveService = new Drive.Builder(
                new NetHttpTransport(),
                new GsonFactory(),
                credential)
                .setApplicationName("Light Novel Reader")
                .build();
        
        Log.d(TAG, "Drive service initialized successfully for account: " + androidAccount.name);
    }
    
    public void backupDatabase(ReplayCopyDatabaseSnapshot snapshot, BackupCallback callback) {
        backupSnapshot(snapshot, callback);
    }

    void backupSnapshot(ReplayCopySnapshotHandle snapshot, BackupCallback callback) {
        AtomicBoolean terminalDelivered = new AtomicBoolean();
        String refusalReason;
        try {
            refusalReason = backupAdmission.refusalReason();
        } catch (RuntimeException error) {
            finishBackup(snapshot, callback, terminalDelivered,
                    "Backup admission failed: " + errorMessage(error));
            return;
        }
        if (refusalReason != null) {
            finishBackup(snapshot, callback, terminalDelivered, refusalReason);
            return;
        }

        try {
            executor.execute(() -> {
                String uploadError = null;
                try {
                    snapshotUploader.upload(snapshot.databaseFile(), callback::onProgress);
                } catch (Exception error) {
                    uploadError = "Backup failed: " + errorMessage(error);
                }
                finishBackup(snapshot, callback, terminalDelivered, uploadError);
            });
        } catch (RuntimeException error) {
            finishBackup(snapshot, callback, terminalDelivered,
                    "Backup could not be scheduled: " + errorMessage(error));
        }
    }

    private void finishBackup(ReplayCopySnapshotHandle snapshot, BackupCallback callback,
            AtomicBoolean terminalDelivered, String operationError) {
        if (!terminalDelivered.compareAndSet(false, true)) return;
        String finalError = operationError;
        try {
            snapshot.close();
        } catch (Exception cleanupError) {
            String cleanupMessage = "Drive snapshot cleanup failed: " + errorMessage(cleanupError);
            finalError = finalError == null ? cleanupMessage : finalError + "; " + cleanupMessage;
        }
        if (finalError == null) callback.onSuccess();
        else callback.onError(finalError);
    }

    private static String errorMessage(Exception error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private void uploadDatabaseToDrive(java.io.File databaseFile,
            ProgressReporter progressReporter) throws IOException {
        progressReporter.onProgress("Searching for existing backup...");
        FileList result = driveService.files().list()
                .setSpaces(APP_FOLDER)
                .setQ("name='" + BACKUP_FILENAME + "'")
                .execute();

        List<File> files = result.getFiles();
        FileContent mediaContent = new FileContent("application/x-sqlite3", databaseFile);
        File uploadedFile;
        if (files != null && !files.isEmpty()) {
            progressReporter.onProgress("Updating existing backup...");
            String fileId = files.get(0).getId();
            File updateMetadata = new File();
            updateMetadata.setName(BACKUP_FILENAME);
            uploadedFile = driveService.files().update(fileId, updateMetadata, mediaContent)
                    .execute();
            Log.d(TAG, "Updated existing backup file: " + uploadedFile.getId());
        } else {
            progressReporter.onProgress("Creating new backup...");
            File createMetadata = new File();
            createMetadata.setName(BACKUP_FILENAME);
            createMetadata.setParents(Collections.singletonList(APP_FOLDER));
            uploadedFile = driveService.files().create(createMetadata, mediaContent).execute();
            Log.d(TAG, "Created new backup file: " + uploadedFile.getId());
        }
    }
    
    public void restoreDatabase(java.io.File destinationFile, BackupCallback callback) {
        if (!isConfigured()) {
            callback.onError("Google services not properly configured. Please check Google Play Services and app configuration.");
            return;
        }
        
        if (driveService == null) {
            callback.onError("Drive service not initialized. Please sign out and sign in again to Google.");
            return;
        }
        
        executor.execute(() -> {
            try {
                callback.onProgress("Searching for backup file...");
                
                // Search for backup file in app folder
                FileList result = driveService.files().list()
                        .setSpaces(APP_FOLDER)
                        .setQ("name='" + BACKUP_FILENAME + "'")
                        .execute();
                
                List<File> files = result.getFiles();
                if (files == null || files.isEmpty()) {
                    callback.onError("No backup file found in Google Drive");
                    return;
                }
                
                callback.onProgress("Downloading backup...");
                String fileId = files.get(0).getId();
                
                // Download file content
                java.io.InputStream inputStream = driveService.files().get(fileId).executeMediaAsInputStream();
                
                // Write to destination file
                java.io.FileOutputStream outputStream = new java.io.FileOutputStream(destinationFile);
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, bytesRead);
                }
                
                inputStream.close();
                outputStream.close();
                
                Log.d(TAG, "Database restored successfully");
                callback.onSuccess();
                
            } catch (IOException e) {
                Log.e(TAG, "Error restoring database", e);
                callback.onError("Restore failed: " + e.getMessage());
            }
        });
    }
    
    public void checkBackupExists(BackupExistsCallback callback) {
        if (driveService == null) {
            callback.onResult(false, null);
            return;
        }
        
        executor.execute(() -> {
            try {
                FileList result = driveService.files().list()
                        .setSpaces(APP_FOLDER)
                        .setQ("name='" + BACKUP_FILENAME + "'")
                        .setFields("files(id,name,modifiedTime)")
                        .execute();
                
                List<File> files = result.getFiles();
                if (files != null && !files.isEmpty()) {
                    File backupFile = files.get(0);
                    callback.onResult(true, backupFile.getModifiedTime().toString());
                } else {
                    callback.onResult(false, null);
                }
                
            } catch (IOException e) {
                Log.e(TAG, "Error checking backup existence", e);
                callback.onResult(false, null);
            }
        });
    }
    
    public interface BackupExistsCallback {
        void onResult(boolean exists, String lastModified);
    }
    
    // App-lifetime singleton: executor is never shut down during normal operation.
    // OS reclaims resources on process death.
}
