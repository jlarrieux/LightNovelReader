package com.jeannius.lightnovelreader.tts;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    static final class CacheRevision {
    }

    static final class StoredAudio {
        final File file;
        final CacheRevision revision;

        StoredAudio(File file, CacheRevision revision) {
            this.file = file;
            this.revision = revision;
        }
    }

    private final Object metaLock = new Object();
    private final LinkedHashMap<String, CacheEntry> entries = new LinkedHashMap<>();
    private final HashMap<String, Long> orphanSizes = new HashMap<>();
    private final HashMap<String, CacheRevision> revisions = new HashMap<>();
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

        Map<String, CacheEntry> loadedEntries = loadMetadata();

        File[] files = cacheDir.listFiles((dir, name) -> name.endsWith(".opus") && !name.endsWith(".tmp"));

        Map<String, File> fileMap = new HashMap<>();
        if (files != null) {
            for (File f : files) {
                String key = f.getName().replace(".opus", "");
                fileMap.put(key, f);
            }
        }

        List<File> toDelete;
        synchronized (metaLock) {
            for (Map.Entry<String, CacheEntry> loaded : loadedEntries.entrySet()) {
                String key = loaded.getKey();
                File file = fileMap.remove(key);
                if (file != null) {
                    long actualSize = file.length();
                    entries.put(key, new CacheEntry(actualSize, loaded.getValue().lastAccess));
                    totalSize += actualSize;
                }
            }

            for (Map.Entry<String, File> orphan : fileMap.entrySet()) {
                long fileSize = orphan.getValue().length();
                orphanSizes.put(orphan.getKey(), fileSize);
                totalSize += fileSize;
            }

            toDelete = totalSize > maxSize ? evictToLimit() : new ArrayList<>();
            persistMetadata();
        }

        deleteEvictionCandidates(toDelete);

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

        Map<String, CacheEntry> loadedEntries = loadMetadata();

        File[] files = cacheDir.listFiles((dir, name) -> name.endsWith(".opus") && !name.endsWith(".tmp"));

        Map<String, File> fileMap = new HashMap<>();
        if (files != null) {
            for (File f : files) {
                String key = f.getName().replace(".opus", "");
                fileMap.put(key, f);
            }
        }

        List<File> toDelete;
        synchronized (metaLock) {
            for (Map.Entry<String, CacheEntry> loaded : loadedEntries.entrySet()) {
                String key = loaded.getKey();
                File file = fileMap.remove(key);
                if (file != null) {
                    long actualSize = file.length();
                    entries.put(key, new CacheEntry(actualSize, loaded.getValue().lastAccess));
                    totalSize += actualSize;
                }
            }

            for (Map.Entry<String, File> orphan : fileMap.entrySet()) {
                long fileSize = orphan.getValue().length();
                orphanSizes.put(orphan.getKey(), fileSize);
                totalSize += fileSize;
            }

            toDelete = totalSize > maxSize ? evictToLimit() : new ArrayList<>();
            persistMetadata();
        }

        deleteEvictionCandidates(toDelete);
    }

    public File storeAudio(String key, File tmpFile) throws IOException {
        return storeAudioWithRevision(key, tmpFile).file;
    }

    StoredAudio storeAudioWithRevision(String key, File tmpFile) throws IOException {
        File finalFile = new File(cacheDir, key + ".opus");
        synchronized (metaLock) {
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
            CacheRevision revision = new CacheRevision();
            revisions.put(key, revision);

            List<File> toDelete = totalSize > maxSize ? evictToLimit() : new ArrayList<>();

            persistMetadata();
            deleteEvictionCandidates(toDelete);
            return new StoredAudio(finalFile, revision);
        }
    }

    /** Removes one cached audio entry and keeps its file, accounting, and metadata in sync. */
    public boolean removeAudio(String key) throws IOException {
        synchronized (metaLock) {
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
            if (revisions.get(key) != revision) return false;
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
                if (changed) {
                    revisions.remove(key);
                    persistMetadata();
                }
            }
            return false;
        }

        synchronized (metaLock) {
            if (entries.containsKey(key)) {
                return true;
            }

            if (orphanSizes.containsKey(key)) {
                long size = orphanSizes.remove(key);
                entries.put(key, new CacheEntry(size, System.currentTimeMillis()));
                persistMetadata();
                return true;
            }

            long actualSize = file.length();
            totalSize += actualSize;
            entries.put(key, new CacheEntry(actualSize, System.currentTimeMillis()));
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

    List<File> evictToLimit() {
        List<File> candidates = new ArrayList<>();

        Iterator<Map.Entry<String, Long>> orphanIt = orphanSizes.entrySet().iterator();
        while (orphanIt.hasNext() && totalSize > maxSize) {
            Map.Entry<String, Long> orphan = orphanIt.next();
            candidates.add(new File(cacheDir, orphan.getKey() + ".opus"));
            revisions.remove(orphan.getKey());
            totalSize -= orphan.getValue();
            orphanIt.remove();
        }

        if (totalSize > maxSize) {
            List<Map.Entry<String, CacheEntry>> sorted = new ArrayList<>(entries.entrySet());
            sorted.sort((a, b) -> Long.compare(a.getValue().lastAccess, b.getValue().lastAccess));

            for (Map.Entry<String, CacheEntry> e : sorted) {
                if (totalSize <= maxSize) break;
                candidates.add(new File(cacheDir, e.getKey() + ".opus"));
                revisions.remove(e.getKey());
                totalSize -= e.getValue().size;
                entries.remove(e.getKey());
            }
        }

        return candidates;
    }

    List<File> evictByCount(int count) {
        List<File> candidates = new ArrayList<>();
        int evicted = 0;

        Iterator<Map.Entry<String, Long>> orphanIt = orphanSizes.entrySet().iterator();
        while (orphanIt.hasNext() && evicted < count) {
            Map.Entry<String, Long> orphan = orphanIt.next();
            candidates.add(new File(cacheDir, orphan.getKey() + ".opus"));
            revisions.remove(orphan.getKey());
            totalSize -= orphan.getValue();
            orphanIt.remove();
            evicted++;
        }

        if (evicted < count) {
            List<Map.Entry<String, CacheEntry>> sorted = new ArrayList<>(entries.entrySet());
            sorted.sort((a, b) -> Long.compare(a.getValue().lastAccess, b.getValue().lastAccess));

            for (Map.Entry<String, CacheEntry> e : sorted) {
                if (evicted >= count) break;
                candidates.add(new File(cacheDir, e.getKey() + ".opus"));
                revisions.remove(e.getKey());
                totalSize -= e.getValue().size;
                entries.remove(e.getKey());
                evicted++;
            }
        }

        return candidates;
    }

    @Override
    public void onTrimMemory(int level) {
        if (level < TRIM_MEMORY_RUNNING_LOW) return;

        List<File> toDelete;
        synchronized (metaLock) {
            int trackedCount = (int) Math.ceil(entries.size() * 0.25);
            if (trackedCount == 0 && !entries.isEmpty()) trackedCount = 1;
            int total = orphanSizes.size() + trackedCount;
            if (total == 0) return;

            toDelete = evictByCount(total);
            persistMetadata();
        }

        deleteEvictionCandidates(toDelete);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
    }

    @Override
    public void onLowMemory() {
    }

    private void deleteEvictionCandidates(List<File> files) {
        for (File f : files) {
            if (!f.delete() && f.exists()) {
                JeanniusLogger.log(TAG, "Eviction delete failed: " + f.getName());
            }
        }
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
