package com.jeannius.lightnovelreader.tts;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import androidx.annotation.VisibleForTesting;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class AudioCacheManager implements ComponentCallbacks2 {
    private static final String TAG = "AudioCacheManager";
    private static final String META_FILE = "tts_cache_meta.json";
    private static final String PREF_KEY_MAX_SIZE = "tts_cache_max_bytes";
    private static final long DEFAULT_MAX_SIZE = 2147483648L; // 2 GB

    static class CacheEntry {
        long size;
        long lastAccess;

        CacheEntry(long size, long lastAccess) {
            this.size = size;
            this.lastAccess = lastAccess;
        }
    }

    public static final class CacheRevision {
    }

    public static final class CacheSnapshot {
        public final String key;
        public final File file;
        public final long size;
        public final long lastModified;
        public final CacheRevision token;

        CacheSnapshot(String key, File file, long size, long lastModified,
                      CacheRevision token) {
            this.key = key;
            this.file = file;
            this.size = size;
            this.lastModified = lastModified;
            this.token = token;
        }
    }

    static final class ReplacementResult {
        final boolean committed;
        final CacheSnapshot snapshot;

        ReplacementResult(boolean committed, CacheSnapshot snapshot) {
            this.committed = committed;
            this.snapshot = snapshot;
        }
    }

    static final class StoredAudio {
        final File file;
        final CacheRevision revision;
        final CacheSnapshot snapshot;

        StoredAudio(File file, CacheRevision revision, CacheSnapshot snapshot) {
            this.file = file;
            this.revision = revision;
            this.snapshot = snapshot;
        }
    }

    private final Object metaLock = new Object();
    private final LinkedHashMap<String, CacheEntry> entries = new LinkedHashMap<>();
    private final HashMap<String, Long> orphanSizes = new HashMap<>();
    private final HashMap<String, CacheRevision> revisions = new HashMap<>();
    private String loadedKey;
    @VisibleForTesting
    volatile Runnable beforeEvictionDeleteForTesting;
    @VisibleForTesting
    volatile Runnable beforeReplacementRenameForTesting;
    private long totalSize = 0;
    private final long maxSize;
    private final File cacheDir;
    private final File metaFile;

    AudioCacheManager(Context context) {
        this.cacheDir = new File(context.getCacheDir(), "tts_audio");
        this.cacheDir.mkdirs();
        this.metaFile = new File(context.getCacheDir(), META_FILE);

        SharedPreferences prefs = context.getSharedPreferences("tts_config", Context.MODE_PRIVATE);
        long configuredMax = prefs.getLong(PREF_KEY_MAX_SIZE, DEFAULT_MAX_SIZE);
        this.maxSize = configuredMax > 0 ? configuredMax : DEFAULT_MAX_SIZE;

        initializeFromDisk();

        try {
            context.getApplicationContext().registerComponentCallbacks(this);
        } catch (Exception ignored) {
        }
    }

    // Test-only constructor
    AudioCacheManager(File cacheDir, File metaFile, long maxSize) {
        this.cacheDir = cacheDir;
        this.cacheDir.mkdirs();
        this.metaFile = metaFile;
        this.maxSize = maxSize;

        initializeFromDisk();
    }

    private void initializeFromDisk() {
        Map<String, CacheEntry> loadedEntries = loadMetadata();
        File[] files = cacheDir.listFiles((dir, name) ->
                name.endsWith(".opus") && !name.endsWith(".tmp"));
        Map<String, File> fileMap = new HashMap<>();
        if (files != null) {
            for (File file : files) {
                String key = file.getName().substring(0, file.getName().length() - 5);
                fileMap.put(key, file);
            }
        }

        synchronized (metaLock) {
            for (Map.Entry<String, CacheEntry> loaded : loadedEntries.entrySet()) {
                String key = loaded.getKey();
                File file = fileMap.remove(key);
                if (file == null) continue;
                long size = file.length();
                entries.put(key, new CacheEntry(size, loaded.getValue().lastAccess));
                revisions.put(key, new CacheRevision());
                totalSize += size;
            }
            for (Map.Entry<String, File> orphan : fileMap.entrySet()) {
                long size = orphan.getValue().length();
                orphanSizes.put(orphan.getKey(), size);
                revisions.put(orphan.getKey(), new CacheRevision());
                totalSize += size;
            }
            persistMetadata();
        }
        enforceSizeLimit();
    }

    public File storeAudio(String key, File tmpFile) throws IOException {
        return storeAudioWithRevision(key, tmpFile).file;
    }

    void ensureCacheDirectory() throws IOException {
        if (!cacheDir.isDirectory() && !cacheDir.mkdirs() && !cacheDir.isDirectory()) {
            throw new IOException("cache directory unavailable: " + cacheDir.getName());
        }
    }

    StoredAudio storeAudioWithRevision(String key, File tmpFile) throws IOException {
        ensureCacheDirectory();
        File finalFile = new File(cacheDir, key + ".opus");
        CacheRevision revision;
        StoredAudio storedAudio;
        synchronized (metaLock) {
            if (key.equals(loadedKey)) {
                throw new IOException("cannot replace audio loaded for playback");
            }
            if (!tmpFile.renameTo(finalFile)) {
                throw new IOException("rename failed: " + tmpFile.getName() + " -> " + finalFile.getName());
            }

            long newSize = finalFile.length();

            CacheEntry existing = entries.get(key);
            if (existing != null) {
                totalSize -= existing.size;
            } else if (orphanSizes.containsKey(key)) {
                totalSize -= orphanSizes.get(key);
                orphanSizes.remove(key);
            }

            totalSize += newSize;
            entries.put(key, new CacheEntry(newSize, System.currentTimeMillis()));
            revision = new CacheRevision();
            revisions.put(key, revision);
            persistMetadata();
            CacheSnapshot snapshot = snapshotLocked(key);
            if (snapshot == null) {
                throw new IOException("stored audio is unavailable: " + finalFile.getName());
            }
            // Capture the installed revision before size enforcement can evict it.
            storedAudio = new StoredAudio(finalFile, revision, snapshot);
        }
        enforceSizeLimit();
        return storedAudio;
    }

    public CacheSnapshot snapshot(String key) {
        if (!has(key)) return null;
        synchronized (metaLock) {
            return snapshotLocked(key);
        }
    }

    boolean isCurrent(CacheSnapshot snapshot) {
        if (snapshot == null) return false;
        synchronized (metaLock) {
            return sameSnapshot(snapshot, snapshotLocked(snapshot.key));
        }
    }

    private CacheSnapshot snapshotLocked(String key) {
        File file = new File(cacheDir, key + ".opus");
        if (!file.isFile()) return null;
        CacheRevision token = revisions.get(key);
        if (token == null) {
            token = new CacheRevision();
            revisions.put(key, token);
        }
        return new CacheSnapshot(key, file, file.length(), file.lastModified(), token);
    }

    CacheSnapshot markLoaded(String key) {
        if (!has(key)) return null;
        synchronized (metaLock) {
            CacheSnapshot current = snapshotLocked(key);
            if (current == null) return null;
            loadedKey = key;
            return current;
        }
    }

    boolean markLoadedIfCurrent(CacheSnapshot snapshot) {
        if (snapshot == null) return false;
        synchronized (metaLock) {
            if (!sameSnapshot(snapshot, snapshotLocked(snapshot.key))) return false;
            loadedKey = snapshot.key;
            return true;
        }
    }

    void clearLoadedKey(String key) {
        synchronized (metaLock) {
            if (key == null || key.equals(loadedKey)) loadedKey = null;
        }
    }

    boolean isLoaded(String key) {
        synchronized (metaLock) {
            return key != null && key.equals(loadedKey);
        }
    }

    ReplacementResult replaceIfCurrent(CacheSnapshot snapshot, File verifiedTempFile)
            throws IOException {
        if (snapshot == null) throw new IllegalArgumentException("snapshot is required");
        ensureCacheDirectory();
        File expectedParent = cacheDir.getCanonicalFile();
        if (!verifiedTempFile.isFile() ||
                !verifiedTempFile.getCanonicalFile().getParentFile().equals(expectedParent)) {
            throw new IOException("replacement must be a regular file in the cache directory");
        }

        synchronized (metaLock) {
            CacheSnapshot current = snapshotLocked(snapshot.key);
            if (!sameSnapshot(snapshot, current) || snapshot.key.equals(loadedKey)) {
                return new ReplacementResult(false, current);
            }

            Runnable beforeRename = beforeReplacementRenameForTesting;
            if (beforeRename != null) beforeRename.run();
            File finalFile = new File(cacheDir, snapshot.key + ".opus");
            if (!verifiedTempFile.renameTo(finalFile)) {
                return new ReplacementResult(false, snapshotLocked(snapshot.key));
            }

            CacheEntry oldEntry = entries.get(snapshot.key);
            Long oldOrphanSize = orphanSizes.remove(snapshot.key);
            long oldSize = oldEntry != null ? oldEntry.size
                    : oldOrphanSize != null ? oldOrphanSize : snapshot.size;
            long newSize = finalFile.length();
            totalSize = Math.max(0, totalSize - oldSize) + newSize;
            entries.put(snapshot.key, new CacheEntry(newSize, System.currentTimeMillis()));
            CacheRevision newToken = new CacheRevision();
            revisions.put(snapshot.key, newToken);
            persistMetadata();
            CacheSnapshot replacement = snapshotLocked(snapshot.key);
            return new ReplacementResult(true, replacement);
        }
    }

    private static boolean sameSnapshot(CacheSnapshot expected, CacheSnapshot current) {
        return current != null && expected.key.equals(current.key)
                && expected.file.equals(current.file) && expected.size == current.size
                && expected.lastModified == current.lastModified
                && expected.token == current.token;
    }

    /** Removes one cached audio entry and keeps its file, accounting, and metadata in sync. */
    public boolean removeAudio(String key) throws IOException {
        synchronized (metaLock) {
            if (key.equals(loadedKey)) return false;
            File audioFile = new File(cacheDir, key + ".opus");
            boolean fileExists = audioFile.exists();
            long fileSize = fileExists ? audioFile.length() : 0;
            if (fileExists && !audioFile.delete() && audioFile.exists()) {
                throw new IOException("delete failed: " + audioFile.getName());
            }

            CacheEntry entry = entries.remove(key);
            Long orphanSize = orphanSizes.remove(key);
            boolean changed = fileExists || entry != null || orphanSize != null;
            if (!changed) return false;

            long removedSize = 0;
            if (entry != null) removedSize += entry.size;
            if (orphanSize != null) removedSize += orphanSize;
            if (entry == null && orphanSize == null && fileExists) {
                removedSize = fileSize;
            }
            totalSize = Math.max(0, totalSize - removedSize);
            revisions.remove(key);
            persistMetadata();
            return true;
        }
    }

    boolean removeAudioIfCurrent(String key, CacheRevision revision) throws IOException {
        synchronized (metaLock) {
            if (revisions.get(key) != revision || key.equals(loadedKey)) return false;
            File audioFile = new File(cacheDir, key + ".opus");
            boolean fileExists = audioFile.exists();
            long fileSize = fileExists ? audioFile.length() : 0;
            if (fileExists && !audioFile.delete() && audioFile.exists()) {
                throw new IOException("delete failed: " + audioFile.getName());
            }

            CacheEntry entry = entries.remove(key);
            Long orphanSize = orphanSizes.remove(key);
            boolean changed = fileExists || entry != null || orphanSize != null;
            if (!changed) return false;

            long removedSize = 0;
            if (entry != null) removedSize += entry.size;
            if (orphanSize != null) removedSize += orphanSize;
            if (entry == null && orphanSize == null && fileExists) {
                removedSize = fileSize;
            }
            totalSize = Math.max(0, totalSize - removedSize);
            revisions.remove(key);
            persistMetadata();
            return true;
        }
    }

    public boolean has(String key) {
        File file = new File(cacheDir, key + ".opus");
        if (!file.exists()) {
            synchronized (metaLock) {
                boolean changed = false;
                CacheEntry stale = entries.remove(key);
                if (stale != null) {
                    totalSize -= stale.size;
                    changed = true;
                }
                Long orphanSize = orphanSizes.remove(key);
                if (orphanSize != null) {
                    totalSize -= orphanSize;
                    changed = true;
                }
                boolean tokenChanged = revisions.remove(key) != null;
                if (changed || tokenChanged) persistMetadata();
            }
            return false;
        }

        synchronized (metaLock) {
            if (entries.containsKey(key)) {
                revisions.computeIfAbsent(key, ignored -> new CacheRevision());
                return true;
            }

            if (orphanSizes.containsKey(key)) {
                long size = orphanSizes.remove(key);
                entries.put(key, new CacheEntry(size, System.currentTimeMillis()));
                revisions.computeIfAbsent(key, ignored -> new CacheRevision());
                persistMetadata();
                return true;
            }

            long actualSize = file.length();
            totalSize += actualSize;
            entries.put(key, new CacheEntry(actualSize, System.currentTimeMillis()));
            revisions.put(key, new CacheRevision());
            persistMetadata();
            return true;
        }
    }

    public void touchAccess(String key) {
        synchronized (metaLock) {
            CacheEntry entry = entries.get(key);
            if (entry == null) return;
            entry.lastAccess = System.currentTimeMillis();
            persistMetadata();
        }
    }

    private static final class EvictionCandidate {
        final String key;
        final CacheRevision token;

        EvictionCandidate(String key, CacheRevision token) {
            this.key = key;
            this.token = token;
        }
    }

    private void enforceSizeLimit() {
        evict(true, 0);
    }

    private void evictByCount(int count) {
        evict(false, count);
    }

    private void evict(boolean untilUnderLimit, int count) {
        Set<String> attemptedKeys = new HashSet<>();
        int deletedCount = 0;
        while (true) {
            EvictionCandidate candidate;
            synchronized (metaLock) {
                if (untilUnderLimit ? totalSize <= maxSize : deletedCount >= count) return;
                candidate = nextEvictionCandidateLocked(attemptedKeys);
            }
            if (candidate == null) return;
            attemptedKeys.add(candidate.key);

            Runnable beforeDelete = beforeEvictionDeleteForTesting;
            if (beforeDelete != null) beforeDelete.run();

            synchronized (metaLock) {
                if (revisions.get(candidate.key) != candidate.token
                        || candidate.key.equals(loadedKey)) {
                    continue;
                }
                File file = new File(cacheDir, candidate.key + ".opus");
                if (!file.exists()) {
                    removeMissingEntryLocked(candidate.key);
                    continue;
                }
                if (!file.delete() && file.exists()) {
                    JeanniusLogger.log(TAG, "Eviction delete failed: " + file.getName());
                    continue;
                }
                CacheEntry entry = entries.remove(candidate.key);
                Long orphanSize = orphanSizes.remove(candidate.key);
                long removedSize = entry != null ? entry.size
                        : orphanSize != null ? orphanSize : 0;
                totalSize = Math.max(0, totalSize - removedSize);
                revisions.remove(candidate.key);
                persistMetadata();
                deletedCount++;
            }
        }
    }

    private EvictionCandidate nextEvictionCandidateLocked(Set<String> attemptedKeys) {
        for (String key : orphanSizes.keySet()) {
            if (!attemptedKeys.contains(key)) {
                return new EvictionCandidate(key,
                        revisions.computeIfAbsent(key, ignored -> new CacheRevision()));
            }
        }
        List<Map.Entry<String, CacheEntry>> sorted = new ArrayList<>(entries.entrySet());
        sorted.sort((a, b) -> Long.compare(a.getValue().lastAccess, b.getValue().lastAccess));
        for (Map.Entry<String, CacheEntry> entry : sorted) {
            String key = entry.getKey();
            if (!attemptedKeys.contains(key)) {
                return new EvictionCandidate(key,
                        revisions.computeIfAbsent(key, ignored -> new CacheRevision()));
            }
        }
        return null;
    }

    private void removeMissingEntryLocked(String key) {
        CacheEntry entry = entries.remove(key);
        Long orphanSize = orphanSizes.remove(key);
        if (entry != null) totalSize = Math.max(0, totalSize - entry.size);
        else if (orphanSize != null) totalSize = Math.max(0, totalSize - orphanSize);
        revisions.remove(key);
        persistMetadata();
    }

    @Override
    public void onTrimMemory(int level) {
        if (level < TRIM_MEMORY_RUNNING_LOW) return;

        int toDelete;
        synchronized (metaLock) {
            int trackedCount = (int) Math.ceil(entries.size() * 0.25);
            if (trackedCount == 0 && !entries.isEmpty()) trackedCount = 1;
            toDelete = orphanSizes.size() + trackedCount;
        }
        if (toDelete > 0) evictByCount(toDelete);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
    }

    @Override
    public void onLowMemory() {
    }

    // --- Metadata persistence ---

    void persistMetadata() {
        try {
            JSONObject json = new JSONObject();
            for (Map.Entry<String, CacheEntry> e : entries.entrySet()) {
                JSONObject entry = new JSONObject();
                entry.put("size", e.getValue().size);
                entry.put("lastAccess", e.getValue().lastAccess);
                json.put(e.getKey(), entry);
            }

            File tmpFile = new File(metaFile.getParent(), META_FILE + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
                fos.write(json.toString().getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmpFile.renameTo(metaFile)) {
                tmpFile.delete();
                JeanniusLogger.log(TAG, "persistMetadata rename failed");
            }
        } catch (IOException | JSONException e) {
            JeanniusLogger.log(TAG, "persistMetadata failed: " + e.getMessage());
        }
    }

    private Map<String, CacheEntry> loadMetadata() {
        Map<String, CacheEntry> result = new HashMap<>();
        if (!metaFile.exists()) return result;

        try (BufferedReader reader = new BufferedReader(new FileReader(metaFile))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            JSONObject json = new JSONObject(sb.toString());
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = json.getJSONObject(key);
                result.put(key, new CacheEntry(
                        entry.getLong("size"),
                        entry.getLong("lastAccess")));
            }
        } catch (IOException | JSONException e) {
            JeanniusLogger.log(TAG, "loadMetadata failed (treating as empty): " + e.getMessage());
        }
        return result;
    }

    // --- Getters for testing ---

    long getTotalSize() {
        synchronized (metaLock) {
            return totalSize;
        }
    }

    int getEntryCount() {
        synchronized (metaLock) {
            return entries.size();
        }
    }

    int getOrphanCount() {
        synchronized (metaLock) {
            return orphanSizes.size();
        }
    }

    public File getCacheDir() {
        return cacheDir;
    }
}
