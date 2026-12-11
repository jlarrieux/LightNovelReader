package com.jeannius.lightnovelreader.tts;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;

import com.jeannius.lightnovelreader.JeanniusLogger;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class TtsOfflineQueue {
    private static final String TAG = "TtsOfflineQueue";
    private static final String QUEUE_FILE = "tts_job_queue.jsonl";
    private static final String INFLIGHT_FILE = "tts_job_inflight.jsonl";
    private static final long INITIAL_BACKOFF_MS = 2000;
    private static final long MAX_BACKOFF_MS = 60000;
    private static final double JITTER_FACTOR = 0.25;
    private static final long IO_RETRY_DELAY_MS = 30000;

    public enum TtsUiState {
        IDLE, GENERATING, READY, OFFLINE_READY, ERROR
    }

    public enum ConnectivityState {
        DISCONNECTED, PROBING, BACKING_OFF, CONNECTED
    }

    public interface StateListener {
        void onStateChanged(String chapterUrl, TtsUiState state);
    }

    private final Object fileLock = new Object();
    private final File queueFile;
    private final File inflightFile;
    private final File cacheDir;
    private final ScheduledExecutorService pollExecutor;
    private final TtsServerConfig serverConfig;
    private final OkHttpClient httpClient;
    private final AtomicInteger generation = new AtomicInteger(0);
    private volatile int activeGeneration;
    private volatile ConnectivityState connectivityState = ConnectivityState.DISCONNECTED;
    private volatile long currentBackoffMs = INITIAL_BACKOFF_MS;
    private volatile boolean shutdown = true;
    private ExecutorService cycleExecutor;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private volatile Network defaultNetwork;
    private ScheduledFuture<?> scheduledProbe;
    private final Handler mainHandler;
    private final java.util.concurrent.Executor callbackExecutor;
    private final CopyOnWriteArrayList<ListenerEntry> listeners = new CopyOnWriteArrayList<>();
    private final Map<String, TtsUiState> errorStates =
            java.util.Collections.synchronizedMap(new HashMap<>());
    private final AudioCacheManager audioCacheManager;

    private static class ListenerEntry {
        final StateListener listener;
        volatile int generation;

        ListenerEntry(StateListener listener) {
            this.listener = listener;
            this.generation = 0;
        }
    }

    TtsOfflineQueue(Context context, ScheduledExecutorService pollExecutor,
                    OkHttpClient httpClient) {
        this(context, pollExecutor, httpClient, (java.util.concurrent.Executor) null, null);
    }

    TtsOfflineQueue(Context context, ScheduledExecutorService pollExecutor,
                    OkHttpClient httpClient, AudioCacheManager audioCacheManager) {
        this(context, pollExecutor, httpClient, null, audioCacheManager);
    }

    TtsOfflineQueue(Context context, ScheduledExecutorService pollExecutor,
                    OkHttpClient httpClient,
                    java.util.concurrent.Executor callbackExecutor) {
        this(context, pollExecutor, httpClient, callbackExecutor, null);
    }

    TtsOfflineQueue(Context context, ScheduledExecutorService pollExecutor,
                    OkHttpClient httpClient,
                    java.util.concurrent.Executor callbackExecutor,
                    AudioCacheManager audioCacheManager) {
        File filesDir = context.getFilesDir();
        this.queueFile = new File(filesDir, QUEUE_FILE);
        this.inflightFile = new File(filesDir, INFLIGHT_FILE);
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        this.pollExecutor = pollExecutor;
        this.serverConfig = TtsServerConfig.getInstance(context);
        this.httpClient = httpClient;
        this.audioCacheManager = audioCacheManager;
        if (callbackExecutor != null) {
            this.callbackExecutor = callbackExecutor;
            this.mainHandler = null;
        } else {
            this.mainHandler = new Handler(Looper.getMainLooper());
            this.callbackExecutor = runnable -> mainHandler.post(runnable);
        }
    }

    @MainThread
    public void start(Context context) {
        if (!shutdown) return;
        shutdown = false;
        int startGen = generation.incrementAndGet();
        activeGeneration = startGen;

        pollExecutor.execute(() -> {
            // Queue bytes are never read or submitted, so a failed retirement must not
            // disable the connectivity and in-flight recovery paths. A later start after
            // shutdown will retry the atomic clear.
            retireLegacyQueue();

            runCrashRecovery();

            if (generation.get() != startGen) return;

            connectivityManager = (ConnectivityManager)
                    context.getSystemService(Context.CONNECTIVITY_SERVICE);

            cycleExecutor = Executors.newSingleThreadExecutor();

            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    defaultNetwork = network;
                    onNetworkAvailable();
                }

                @Override
                public void onLost(@NonNull Network network) {
                    if (network.equals(defaultNetwork)) {
                        defaultNetwork = null;
                        onNetworkLost();
                    }
                }
            };

            connectivityManager.registerDefaultNetworkCallback(networkCallback);

            if (generation.get() != startGen) {
                connectivityManager.unregisterNetworkCallback(networkCallback);
                return;
            }

            Network activeNetwork = connectivityManager.getActiveNetwork();
            if (activeNetwork != null) {
                defaultNetwork = activeNetwork;
                NetworkCapabilities caps =
                        connectivityManager.getNetworkCapabilities(activeNetwork);
                if (caps != null &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    connectivityState = ConnectivityState.PROBING;
                    probeHealth();
                } else {
                    connectivityState = ConnectivityState.DISCONNECTED;
                }
            } else {
                connectivityState = ConnectivityState.DISCONNECTED;
            }
        });
    }

    NetworkRequest createInternetNetworkRequest() {
        return new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
    }

    @MainThread
    public void shutdown() {
        shutdown = true;
        generation.incrementAndGet();

        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (IllegalArgumentException ignored) {
            }
            networkCallback = null;
        }

        if (scheduledProbe != null) {
            scheduledProbe.cancel(false);
            scheduledProbe = null;
        }

        if (cycleExecutor != null) {
            cycleExecutor.shutdownNow();
            cycleExecutor = null;
        }
    }

    public TtsUiState getState(String chapterUrl) {
        synchronized (fileLock) {
            // Priority: ERROR > OFFLINE_READY > READY > GENERATING > IDLE
            TtsUiState errorState = errorStates.get(chapterUrl);
            if (errorState == TtsUiState.ERROR) {
                return TtsUiState.ERROR;
            }

            String key = findIdempotencyKeyForChapter(chapterUrl);
            if (key != null && hasCachedAudio(key)) {
                if (connectivityState != ConnectivityState.CONNECTED) {
                    return TtsUiState.OFFLINE_READY;
                }
                return TtsUiState.READY;
            }

            List<String> inflightLines = readAllLines(inflightFile);
            for (String line : inflightLines) {
                try {
                    JSONObject obj = new JSONObject(line);
                    if (chapterUrl.equals(obj.optString("chapter_url", ""))) {
                        return TtsUiState.GENERATING;
                    }
                } catch (JSONException ignored) {
                }
            }

            return TtsUiState.IDLE;
        }
    }

    public ConnectivityState getConnectivityState() {
        return connectivityState;
    }

    public void addStateListener(StateListener listener) {
        ListenerEntry entry = new ListenerEntry(listener);
        listeners.add(entry);

        synchronized (fileLock) {
            Set<String> urls = new HashSet<>();
            for (String line : readAllLines(inflightFile)) {
                try {
                    JSONObject obj = new JSONObject(line);
                    String url = obj.optString("chapter_url", "");
                    if (!url.isEmpty()) urls.add(url);
                } catch (JSONException ignored) {
                }
            }
            for (String url : urls) {
                TtsUiState state = getState(url);
                final int gen = entry.generation;
                callbackExecutor.execute(() -> {
                    if (entry.generation == gen) {
                        listener.onStateChanged(url, state);
                    }
                });
            }
        }
    }

    public void removeStateListener(StateListener listener) {
        Iterator<ListenerEntry> it = listeners.iterator();
        while (it.hasNext()) {
            ListenerEntry entry = it.next();
            if (entry.listener == listener) {
                entry.generation++;
                listeners.remove(entry);
                break;
            }
        }
    }

    // --- Internal methods ---

    List<String> readAllLines(File file) {
        List<String> lines = new ArrayList<>();
        if (!file.exists()) return lines;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    lines.add(line);
                }
            }
        } catch (IOException e) {
            JeanniusLogger.log(TAG, "readAllLines failed: " + e.getMessage());
        }
        return lines;
    }

    void atomicReplace(File target, List<String> lines) throws IOException {
        synchronized (fileLock) {
            File temp = new File(target.getParent(), target.getName() + ".tmp");
            try {
                try (FileOutputStream fos = new FileOutputStream(temp)) {
                    for (String line : lines) {
                        fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    }
                    fos.getFD().sync();
                }
                if (!temp.renameTo(target)) {
                    throw new IOException("rename failed: " + target.getName());
                }
            } catch (IOException e) {
                temp.delete();
                throw e;
            }
        }
    }

    private boolean retireLegacyQueue() {
        synchronized (fileLock) {
            try {
                atomicReplace(queueFile, new ArrayList<>());
                return true;
            } catch (IOException e) {
                JeanniusLogger.log(TAG, "Legacy queue retirement failed: " + e.getMessage());
                return false;
            }
        }
    }

    void runCrashRecovery() {
        synchronized (fileLock) {
            recoverFile(inflightFile);
        }
    }

    private void recoverFile(File file) {
        List<String> lines = readAllLines(file);
        List<String> valid = new ArrayList<>();
        boolean truncated = false;
        for (String line : lines) {
            try {
                new JSONObject(line);
                valid.add(line);
            } catch (JSONException e) {
                truncated = true;
                break;
            }
        }
        if (truncated) {
            try {
                atomicReplace(file, valid);
                JeanniusLogger.log(TAG, "Crash recovery: truncated malformed tail in " +
                        file.getName());
            } catch (IOException e) {
                JeanniusLogger.log(TAG, "Crash recovery atomicReplace failed: " +
                        e.getMessage());
            }
        }
    }

    boolean hasCachedAudio(String idempotencyKey) {
        if (audioCacheManager != null) {
            return audioCacheManager.has(idempotencyKey);
        }
        File audioFile = new File(cacheDir, idempotencyKey + ".opus");
        return audioFile.exists();
    }

    private String findIdempotencyKeyForChapter(String chapterUrl) {
        for (String line : readAllLines(inflightFile)) {
            try {
                JSONObject obj = new JSONObject(line);
                if (chapterUrl.equals(obj.optString("chapter_url", ""))) {
                    return obj.optString("idempotency_key", "");
                }
            } catch (JSONException ignored) {
            }
        }
        return null;
    }

    private void notifyListeners(String chapterUrl, TtsUiState state) {
        for (ListenerEntry entry : listeners) {
            final int gen = entry.generation;
            callbackExecutor.execute(() -> {
                if (entry.generation == gen) {
                    entry.listener.onStateChanged(chapterUrl, state);
                }
            });
        }
    }

    // --- Connectivity and in-flight reconciliation ---

    void onNetworkAvailable() {
        connectivityState = ConnectivityState.PROBING;
        probeHealth();
    }

    void onNetworkLost() {
        if (scheduledProbe != null) {
            scheduledProbe.cancel(false);
            scheduledProbe = null;
        }
        connectivityState = ConnectivityState.DISCONNECTED;
    }

    private void probeHealth() {
        pollExecutor.execute(() -> {
            try {
                String url = serverConfig.getBaseUrl() + "/api/health";
                Request request = new Request.Builder().url(url).build();
                try (Response response = httpClient.newCall(request).execute()) {
                    if (generation.get() != activeGeneration) return;
                    if (response.isSuccessful()) {
                        connectivityState = ConnectivityState.CONNECTED;
                        currentBackoffMs = INITIAL_BACKOFF_MS;
                        submitCycle();
                    } else {
                        scheduleBackoff();
                    }
                }
            } catch (Exception e) {
                if (generation.get() != activeGeneration) return;
                scheduleBackoff();
            }
        });
    }

    private void scheduleBackoff() {
        connectivityState = ConnectivityState.BACKING_OFF;
        long jitter = (long) (currentBackoffMs * JITTER_FACTOR * Math.random());
        long delay = currentBackoffMs + jitter;
        currentBackoffMs = Math.min(currentBackoffMs * 2, MAX_BACKOFF_MS);

        scheduledProbe = pollExecutor.schedule(() -> {
            if (generation.get() != activeGeneration) return;
            connectivityState = ConnectivityState.PROBING;
            probeHealth();
        }, delay, TimeUnit.MILLISECONDS);
    }

    private void submitCycle() {
        if (cycleExecutor == null) return;
        try {
            cycleExecutor.execute(this::runCycle);
        } catch (RejectedExecutionException ignored) {
        }
    }

    void runCycle() {
        reconcile();
    }

    void reconcile() {
        List<String> inflightLines;
        synchronized (fileLock) {
            inflightLines = readAllLines(inflightFile);
            if (inflightLines.isEmpty()) return;
        }

        for (int i = 0; i < inflightLines.size(); i++) {
            if (Thread.interrupted()) return;

            String line = inflightLines.get(i);
            try {
                JSONObject entry = new JSONObject(line);
                String jobId = entry.getString("job_id");
                String chapterUrl = entry.getString("chapter_url");
                String idempotencyKey = entry.getString("idempotency_key");

                TtsJobStatus status = getJobStatus(jobId);
                if (status == null) {
                    connectivityState = ConnectivityState.PROBING;
                    probeHealth();
                    return;
                }

                switch (status) {
                    case COMPLETED:
                        File[] resultHolder = new File[1];
                        int downloadResult = downloadAudioForReconcile(
                                jobId, idempotencyKey, resultHolder);
                        if (downloadResult == DOWNLOAD_OK) {
                            synchronized (fileLock) {
                                inflightLines = readAllLines(inflightFile);
                                List<String> remaining = new ArrayList<>();
                                for (String il : inflightLines) {
                                    try {
                                        JSONObject iObj = new JSONObject(il);
                                        if (!jobId.equals(iObj.optString("job_id", ""))) {
                                            remaining.add(il);
                                        }
                                    } catch (JSONException e) {
                                        remaining.add(il);
                                    }
                                }
                                atomicReplace(inflightFile, remaining);
                                inflightLines = remaining;
                            }
                            i = -1;
                            errorStates.remove(chapterUrl);
                            notifyListeners(chapterUrl, TtsUiState.READY);
                        } else if (downloadResult == DOWNLOAD_NETWORK_ERROR) {
                            connectivityState = ConnectivityState.PROBING;
                            probeHealth();
                            return;
                        } else if (downloadResult == DOWNLOAD_IO_ERROR) {
                            scheduleDelayedRetry();
                            return;
                        }
                        break;

                    case FAILED:
                    case CANCELED:
                        synchronized (fileLock) {
                            inflightLines = readAllLines(inflightFile);
                            List<String> remaining = new ArrayList<>();
                            for (String il : inflightLines) {
                                try {
                                    JSONObject iObj = new JSONObject(il);
                                    if (!jobId.equals(iObj.optString("job_id", ""))) {
                                        remaining.add(il);
                                    }
                                } catch (JSONException e) {
                                    remaining.add(il);
                                }
                            }
                            atomicReplace(inflightFile, remaining);
                            inflightLines = remaining;
                        }
                        i = -1;
                        notifyListeners(chapterUrl, TtsUiState.ERROR);
                        errorStates.put(chapterUrl, TtsUiState.ERROR);
                        break;

                    case UNKNOWN:
                        removeInflightJob(jobId);
                        inflightLines = readAllLines(inflightFile);
                        i = -1;
                        errorStates.put(chapterUrl, TtsUiState.ERROR);
                        notifyListeners(chapterUrl, TtsUiState.ERROR);
                        break;

                    default:
                        break;
                }
            } catch (IOException e) {
                JeanniusLogger.log(TAG, "Reconcile I/O error: " + e.getMessage());
                scheduleDelayedRetry();
                return;
            } catch (JSONException e) {
                JeanniusLogger.log(TAG, "Reconcile JSON error: " + e.getMessage());
            }
        }
    }

    private TtsJobStatus getJobStatus(String jobId) {
        try {
            String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId + "/status";
            Request request = new Request.Builder().url(url).build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.code() == 404) {
                    return TtsJobStatus.UNKNOWN;
                }
                if (response.isSuccessful() && response.body() != null) {
                    JSONObject json = new JSONObject(response.body().string());
                    return TtsJobStatus.fromStatusString(json.getString("status"));
                }
            }
        } catch (IOException e) {
            return null;
        } catch (JSONException e) {
            JeanniusLogger.log(TAG, "Status parse error: " + e.getMessage());
        }
        return null;
    }

    private static final int DOWNLOAD_OK = 0;
    private static final int DOWNLOAD_NETWORK_ERROR = 1;
    private static final int DOWNLOAD_IO_ERROR = 2;
    private static final int DOWNLOAD_OTHER_ERROR = 3;

    private int downloadAudioForReconcile(String jobId, String idempotencyKey,
                                          File[] resultHolder) {
        File finalFile = new File(cacheDir, idempotencyKey + ".opus");
        if (finalFile.exists()) {
            resultHolder[0] = finalFile;
            return DOWNLOAD_OK;
        }

        File tmpFile;
        try {
            tmpFile = File.createTempFile("reconcile-" + idempotencyKey + "-", ".tmp",
                    cacheDir);
        } catch (IOException e) {
            return DOWNLOAD_IO_ERROR;
        }
        try {
            String url = serverConfig.getBaseUrl() + "/api/tts/jobs/" + jobId + "/audio";
            Request request = new Request.Builder().url(url).build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    try (java.io.InputStream in = response.body().byteStream();
                         FileOutputStream out = new FileOutputStream(tmpFile)) {
                        byte[] buffer = new byte[8192];
                        int bytesRead;
                        while ((bytesRead = in.read(buffer)) != -1) {
                            out.write(buffer, 0, bytesRead);
                        }
                    }
                    try {
                        if (audioCacheManager != null) {
                            resultHolder[0] = audioCacheManager.storeAudio(idempotencyKey, tmpFile);
                        } else {
                            if (!tmpFile.renameTo(finalFile)) {
                                throw new IOException("rename failed");
                            }
                            resultHolder[0] = finalFile;
                        }
                        return DOWNLOAD_OK;
                    } catch (IOException e) {
                        tmpFile.delete();
                        return DOWNLOAD_IO_ERROR;
                    }
                }
            }
            return DOWNLOAD_OTHER_ERROR;
        } catch (java.net.SocketException | java.net.UnknownHostException |
                 java.net.SocketTimeoutException e) {
            return DOWNLOAD_NETWORK_ERROR;
        } catch (IOException e) {
            return DOWNLOAD_IO_ERROR;
        } finally {
            if (tmpFile.exists() && !tmpFile.delete()) {
                JeanniusLogger.log(TAG, "Reconciliation temporary file cleanup failed");
            }
        }
    }

    private void removeInflightJob(String jobId) throws IOException {
        synchronized (fileLock) {
            List<String> current = readAllLines(inflightFile);
            List<String> remaining = new ArrayList<>();
            for (String line : current) {
                try {
                    JSONObject entry = new JSONObject(line);
                    if (!jobId.equals(entry.optString("job_id", ""))) {
                        remaining.add(line);
                    }
                } catch (JSONException e) {
                    remaining.add(line);
                }
            }
            if (remaining.size() != current.size()) {
                atomicReplace(inflightFile, remaining);
            }
        }
    }

    private void scheduleDelayedRetry() {
        final int scheduledGen = activeGeneration;
        pollExecutor.schedule(() -> {
            if (generation.get() == scheduledGen) {
                submitCycle();
            }
        }, IO_RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
    }
}
