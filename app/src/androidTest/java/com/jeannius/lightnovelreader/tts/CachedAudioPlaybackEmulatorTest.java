package com.jeannius.lightnovelreader.tts;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.util.Base64;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ServiceTestRule;

import com.jeannius.lightnovelreader.URLHandler;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;

@RunWith(AndroidJUnit4.class)
public class CachedAudioPlaybackEmulatorTest {
    private static final String CHAPTER_URL = "https://example.test/novel/chapter-1";
    private static final String CHAPTER_TEXT = "A short fixture chapter.";
    private static final String SERVER_URL_PREF = "tts_server_url";
    private static final String ORIGINAL_AUDIO_BASE64 =
            "T2dnUwACAAAAAAAAAABo6w1hAAAAAFqJXIgBE09wdXNIZWFkAQE4AYC7AAAAAABPZ2dTAAAA" +
            "AAAAAAAAAGjrDWEBAAAAcmsarwE+T3B1c1RhZ3MNAAAATGF2ZjYwLjE2LjEwMAEAAAAdAAAA" +
            "ZW5jb2Rlcj1MYXZjNjAuMzEuMTAyIGxpYm9wdXNPZ2dTAAS4cQAAAAAAAGjrDWECAAAAMAgk" +
            "3B9fQjs4Pj5CPT85MzQ2NTAxLE5NSEpHS0lKTEpOTU91eIGnXWyemawAAAgK4FrVEZxEMRUF" +
            "ez3mfhy4+Q1ZWV8h0Lo6pY51ODwaGB+5+vFq2fXVcJFPCzga/phDsLVDqvBZa+L0NQ4NAGXE" +
            "DRLh4XJsQY0ykTiyyEiUgOWl6gR4n2cB5/yVTU6qGKcZ3+VcWd/7bqEzZfWopUkN5Fd3h48K" +
            "QtCSRpH9H9Q7cD/31ZeoOFaCUiVwC7qWPBwPT0H3ib14mrLfdZz8SzpFfihacofGg4g7HEcq" +
            "FigYE0QB/7oPk8Kx4XXYo/yU0WxOgXG28yAjp5/11uf3LN18BXiast91nPxF7dcznxNj3xAT" +
            "2Q/vwLeheLwnaLmJv2ivyIrw2Qcyo8ih6dUeJsffxQ6td29ZSxNMeJqy33Wc/Ekzv0r3JSNo" +
            "RB8RDPxmDS/Wj25d+iXppT3fyz6rLQdTbu60S+Foz6FdnXYlYYyaad/gaA9J5QR4mo3ysJKg" +
            "UC1psOVDCPdjiqv7kyGuM67oHawqUZW+fELLKCWSl2Ke2JFKqgR2+A/yJJnXJAtq1Rui7C7s" +
            "TXiaOp9zLdIt719U9sapt/bhklEnlv4D7I39efVo8c1zCrSu/iaOSre9YF/enbQU4OjTAGAh" +
            "3U9Wt11KmFMV4E9BBHiaOp91nPxLOkV51y7CqxGNOsux8BAueedjL4B0H02YCd6qLhKcx+qV" +
            "hovOLlltZU4HRmTXd1ge0t/owAR4mjqfdZz8Re3XfkhRx7lhABuvTIlaTSWkH45pdaMI9jGD" +
            "z7hb5+QvCqS/0Q5mvuaJzxdMtWgU9O13omSe+wxImcJfcy3SMTOyJyJWlykWH3Afs2uakCoj" +
            "m3PfZoskQqepVAkX9AQhz5hG0gRC7ubohrxIjNa4F9RImcJfdZz8SQtephph8oOHlMJ9Vriu" +
            "lcHMliBajXt4OSp6TTc52mjmqxPnnLS0TqB8ZFBImcJfcy3SMUovwYjsryUKbsYjW+qv1fdD" +
            "C66DzLeKWHTHTv38tmckyQlttkZsHCnYJjj4SJlKH3Wc/Es6TZdEzMGociTYQmHqJAHegGlt" +
            "aj2E9vCZ6ClpoIOyTaU+3xlPZj0n1cTP8AsYSJlKH3Wc/ElKN27njU8+pcH18s3jbfr+mzFN" +
            "skRNOU6Lz9/nIgvm8KWmbNrNVmbCi56LTYBImUofcy3SM1US2hH1xsqYsqzIncxiabsXMtmu" +
            "t5ijNK6Nt2PDJQyQcPp6Dw5MlEBImUofdZz8S1NBRrzQy6L2FNShurGt6MTV7cgPEWyw3EHo" +
            "xro9p1HPaexpqV9hXsUQSJlKH3Mt0i3vTOLrdlt4Reoa/GzrnwFjBbSLWhXaI/QxWSpupCtg" +
            "BdgCiNhImUofcy3SM1UcNVR4SYZUXjVglO+RPuYV0TJUeYHpLaZTwMpAaBk7bFNS054d9JZl" +
            "C6TtiHkcsuj+A3eNOrugAfBMyo612gX3G4z3O0O4rH264s/3pQH9ROuFiuWoq8MbaJU+GHIO" +
            "roVykt00Qsg3GeIIb7FCRqjKVUoRISnyoM4jX5X96DBHuMVtprlAqBZBlIySniJai3xNrriv" +
            "6VBVEwjwaH3LYS7zXTVk4swWOOub7RyN494nwrVr0+nGLj/S8ZH+K3uVoDRwYZPzx1MUhOiX" +
            "x/2yrBMqeu9yWFgKR38LrritaQc2orm2CQxrEoArdGukasaJgJG6sWeJcHzMM0eRcAMoMlua" +
            "ZUVnqQgiGHzUjBN6J3DOG0usf2NxCCT+b3FVvgOPxNOibMOuuKyqEBjVfQnT5pYjSkK1uiq1" +
            "sJe+9ZPISGB3J+nAM+5zpbbiWD3rOigJOVauDJ+UdeSnAXnHIf+/mjgIhm8ePci9oDyYSa64" +
            "sE3PKgUJVn0KLpWgm8ML9cXA3DUoZEenAtqwEpEfIV0eI5BViiQ99cl4UVJFqKzRPWFikrWF" +
            "qGgkHGW5FDUeI9gVEZjG3MpP4664rKe1nkjlujSbpsbE8rrmE9a4JknQzhDhaQfsOdu3gFqL" +
            "rSVQMOH9Gn7V1cLduvHmtYjP0hUxcklEafNs5odwGgTH9FYhE9euuK/qdE+RI8jWfaxOlh+U" +
            "bHTdubWdGn2S0RZ0sw1UJZh/drY1+omwgr+tXXXHnv2jhMuB546mKcFxL4/7lVgN5/fe5LBF" +
            "0KdLra64rWkHNqK5tgkMaxKAKGGKRvAkz61OSEPMOw28UNC2K1Hzj6TTw4z/GkWbIDIYX/wf" +
            "B9XidwzhtnYk+wSr1Cx4fcU6RXMeiNOjbMGuuKyqEBjJRtEjJYyylouUSmmF4kJQzCr45SDq" +
            "+210Va5XpAAODDEyiWzGuFZ9MU/4NzN9MqkEynAXnHIfGxQwcZV2l477IDxYSa64sE3PKgQw" +
            "kwbJYGJKmHyy9kQ2eEI6haNzcgeb4a2pqYbzJ2LF4Osc7XA5c+pDIYJildOMbljmkA44nIdv" +
            "ysSds+UsgROt5yGM3MpH4664rKe1nWKpPjsi0ywBsJ4wLVChfN3059vVVFqJiJnT4nmdYytc" +
            "MFNnX+khyFB5MQuWUKypE5lxyAiQNjvljeDJ82+14Xqlj4isQqfXrriv6nRPmrGMrVXVpbhq" +
            "htp3U09seHb9r8Vg7iVz3ru4yRTb9oZBqopN9BGQ+vBFqVQTXNNym67cyhTZS3i9AFky6VCY" +
            "XlVRpSR7oU6Xra7YtTea5NXXANXvNHe1qqSHkttTqCtRc8FBerX5aXv+SZmcImU/fgt9s0LP" +
            "QxSnHE1q/HQI4wkESKbFYHpa/vFRAUQHQT/xSjKLOME4p8nw156OiEdwvvkQpKevujhTfyeD" +
            "oEh1OyOUAY89+x4OlbCpGP7mkKw=";
    private static final String REPLACEMENT_AUDIO_BASE64 =
            "T2dnUwACAAAAAAAAAACRs4psAAAAAJbPUD0BE09wdXNIZWFkAQE4AYC7AAAAAABPZ2dTAAAA" +
            "AAAAAAAAAJGzimwBAAAAyflikQE+T3B1c1RhZ3MNAAAATGF2ZjYwLjE2LjEwMAEAAAAdAAAA" +
            "ZW5jb2Rlcj1MYXZjNjAuMzEuMTAyIGxpYm9wdXNPZ2dTAAS4cQAAAAAAAJGzimwCAAAAwikz" +
            "3h9QOi81OD88NTcxKSUbIiwpIBkpKkNZT09OT09RUVJyeIJaUoGLz7yH5gJje5qTAjCPfYfy" +
            "CPxTImMIDsZCm6jv2KgWNVC8Zq5kBwMnh3U38uuC+cjxus9pW2fK9QHXnxZlJ39AlczYpB8t" +
            "ICAtsFR4nF8UCLrCM/mDphrccpWyDQ1fHVKzjMowShTlueRvTSuX1p2pYMHNoMyrc13nIwA/" +
            "e4KhGMeIfCOfeJqvrzc3AQlWwZ95KqNKSX6GPWtukmdnDl6Rd1rzmopC++WRTNCqDEafi6hD" +
            "f8x4mrLd/+z80UIMEOzvB9Qusr8inkstdWk4tWqxEem/wMW/BeT3j36R6uCyFFeL+U+ZdDEG" +
            "zHiast33X9L9UqpUcs9WiUBBuDo+8TCHv6yQqtOCa1ZZTpBtbARthQUZeIPEPk4XY7gfcmzr" +
            "ZU7LeJqy3gASIR1SqX+ob8G5nBAynSjv50EkQ/K/We7vL+UbSkygB/SP3ouUI0kgqgtQxgr/" +
            "8kDV0b8B3Nib18vMeJqy3gASIR1SrBDL921v9wS18G5cf0plYqEbPfNsSspFdK/qDSDh3hVC" +
            "/x5NPT1jGiKVCMfvcMeIfCPMeJqvrzc3AQlWwZ/QIU7uG/jix/JneAnpTOoL4pOFBOUl9BDR" +
            "CoP3WUxSuhIRL8eTQ3+LqMx4mrLd/+z80UIKG5AwqqN2MqT1RONLMpD5GGvdf8zt2zrn1LBr" +
            "0ioCr8E7c6BBuneh1zEGmXRMSJnCXfdf0v1Sq1DWoNEIusCLdFd/R9G/g3+6tOl+Q5FnbLGE" +
            "F0l/tWSQcS5hLQeEzkiZvy83NwEJVsGfgl238C05vagf9Eqff4WULi+Y+QG0Rl3a5b1pKJxA" +
            "SJnCXlDyD8yagID1bo5pJgxTtZ6l/ARn61IGCySQ0dvhxcsOYEiZvy87jHfdM4u/YMMv3tGU" +
            "/6MrILA/uEOegEiZwl3/7PzRQgsV3EumPC2nTDsW0ZEEMTrZZEbx2HIzz9BImcJd91/S/VKp" +
            "e12ulfipC5M97GQMlWwJD3txCk4auRgi3z17zr84OFoLYEiZvy83NwEJVsGgHHECtB1B7QNk" +
            "UAWbRevSIzUiWCJI+qYS95/ppXjASJnCXlDyD8yaeZuDfDMcgSPeIl/i+CIbKCWu2XlOKlRI" +
            "mb8vO4xsx8ixBHpdjHH5rO4f2kqKRN3aSJnCXf/s/NFCCxgwnq44j6AUFINbZNGKsRXS58kI" +
            "/OgTz2HCLK5JwAdImcJd91/S/VKpf4/8DlLRFTz4gbs7Jj6OcliCX3OWteF8/LjpFfXOrMRI" +
            "mb8vNzcBCVbBn4OD383GD1c4ije6Ohr/aud8I1axZz5UbGIAbRoZO8JqoX+RsdHP7bUo6mKs" +
            "sS7hViTgu/o2SJONuJzw0pNPO9D86m5Me4DBJyRZZBQcVanXJBu3Tuot2ii6+bDP0M/Yehaq" +
            "TG6jwvtXAbzzVMtji4EJkfhHAcSD9j7+H5sLU1xi8PViuIydz0SWy500AbNnZNi4nNUHXr1/" +
            "p03JcBDLaPohge2nml2Mg+SReAGb/Ky46nGjg8tNSeED/hXfWo2Y280018E4DfW//RdamKmX" +
            "EAsaYR82XObl8SWSjT3jGDPYuJztI5Pp3xnYqMCRzYSDFt3ixucjg2CLJ07IhWI/kyMmypcS" +
            "SRA7llUHiqeSIa3A0hJQGON1pG69x2fB59mzOX+VYbArvkYF3Spd6oI517ic7DusghSFpHQE" +
            "1fVPETgSPzYe9RKGdGs17zVdbLUxygHA8vJRV7B/RPm3chhbW3Quaw2p/Ix/Jn0ta0x6/2Dw" +
            "Flkl/PG6bPhW8XTi17icGOi2PG2R+R+8gyJJi5cqf3+UnIqdcUNWm1osasc7kVXihztt3SYy" +
            "2ocr5JVkgKaHF5GjmSzqpQdeFmJE5EcqtkORcTP4fZwF5M61Qde4nOmMRLcjKleus+WNImCe" +
            "uOS/gBsyjs1LfyRp3uUb3RukLrsWbRYiBQSfQFxDvFn+84P8si5f5TeRYHiYT09lcgU5dDEn" +
            "2FzcwAmgQa3YuJztI35rx2jbfjLdDFJl6ECMbwA2q+T5UrXNPBktcdCkv2IcsibyE1AXUifI" +
            "8K3nYrNeXgSvfLP+hq3DimV/S2NM7k7GGzcviSiY9579sC3YuJztI5QHfeSmX67+bzCIv5Qk" +
            "sIFKZoP/+UUiSkcX34wP67dZ/x/p6RC/1W+wWBuG4W+BpZIeNHG7LdG7R2fB+uhMZGsGrDYF" +
            "iPvB1LnqgjnXuJzsO6xjLMrMW775nQcUHAl0Xfkmab3TyrKUWE9CJDz3rhd1WHBBbWFbgjik" +
            "r5jzUjjTyvyBTdTXn5yMfyN2oshGbCa7xOeWSRgObJhX8XTi19if2s0Qle3icsv3QKyJbH36" +
            "bpp2ocnbGgkooDpdP5MWjpQnNUN8IyzQ91iOGAyeID3QI48m7y9EgwFi00lv+tKcFgNkT6Cj" +
            "SKMzbN0R4mD5olWBgHvsMUim7Tz3SNWvtKneB9UZaFfqMAiaoC0onpDHdg==";

    @Rule
    public final ServiceTestRule serviceRule = new ServiceTestRule();

    private Context context;
    private Context clientContext;
    private SharedPreferences preferences;
    private String originalServerUrl;
    private MockWebServer server;
    private TtsJobClient client;
    private AudioCacheManager cacheManager;
    private TtsPlaybackService playbackService;
    private String cacheKey;
    private File isolatedClientRoot;

    @Before
    public void setUp() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        preferences = context.getSharedPreferences("tts_config", Context.MODE_PRIVATE);
        originalServerUrl = preferences.getString(SERVER_URL_PREF, null);
        server = new MockWebServer();
        server.start();
        String serverUrl = server.url("/").toString();
        if (serverUrl.endsWith("/")) serverUrl = serverUrl.substring(0, serverUrl.length() - 1);
        preferences.edit().putString(SERVER_URL_PREF, serverUrl).commit();
        isolatedClientRoot = new File(context.getCacheDir(),
                "cached-audio-emulator-" + UUID.randomUUID());
        File isolatedCache = new File(isolatedClientRoot, "cache");
        File isolatedFiles = new File(isolatedClientRoot, "files");
        if (!isolatedCache.mkdirs() || !isolatedFiles.mkdirs()) {
            throw new IllegalStateException("could not create isolated emulator test storage");
        }
        clientContext = new ContextWrapper(context) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getCacheDir() {
                return isolatedCache;
            }

            @Override
            public File getFilesDir() {
                return isolatedFiles;
            }
        };
        resetSingletons();

        client = TtsJobClient.getInstance(clientContext);
        setConnected(client);
        cacheManager = client.getAudioCacheManager();
        cacheKey = TtsJobClient.buildIdempotencyKey(CHAPTER_URL, CHAPTER_TEXT,
                TtsJobClient.VOICE);
        if (cacheManager.has(cacheKey)) cacheManager.removeAudio(cacheKey);
        writeCachedAudio(decode(ORIGINAL_AUDIO_BASE64));

        IBinder binder = serviceRule.bindService(new Intent(context, TtsPlaybackService.class));
        playbackService = ((TtsPlaybackService.LocalBinder) binder).getService();
        onMain(() -> playbackService.setAudioCacheManager(cacheManager));
    }

    @After
    public void tearDown() throws Exception {
        if (playbackService != null) onMain(playbackService::stop);
        if (cacheManager != null && cacheKey != null && cacheManager.has(cacheKey)) {
            cacheManager.removeAudio(cacheKey);
        }
        if (client != null) {
            client.cancelAll();
            client.shutdownOfflineQueue();
            shutdownExecutor(client, "ioExecutor");
            shutdownExecutor(client, "pollExecutor");
        }
        if (server != null) server.shutdown();
        if (isolatedClientRoot != null) deleteTree(isolatedClientRoot);
        if (preferences != null) {
            SharedPreferences.Editor editor = preferences.edit();
            if (originalServerUrl == null) editor.remove(SERVER_URL_PREF);
            else editor.putString(SERVER_URL_PREF, originalServerUrl);
            editor.commit();
        }
        resetSingletons();
    }

    @Test
    public void replacedChapterPlaysNewAudioOnNextOpen() throws Exception {
        byte[] replacement = decode(REPLACEMENT_AUDIO_BASE64);
        String replacementEtag = strongEtag(replacement);
        AudioCacheManager.CacheSnapshot before = cacheManager.snapshot(cacheKey);
        assertNotNull(before);
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "audio/ogg")
                .setHeader("ETag", replacementEtag)
                .setBody(new Buffer().write(replacement)));

        File selected = client.revalidateCachedAudio(CHAPTER_URL, before, true, null)
                .get(10, TimeUnit.SECONDS);

        assertNotNull(selected);
        assertArrayEquals(replacement, java.nio.file.Files.readAllBytes(selected.toPath()));
        assertTrue("the verified replacement must have a new cache generation",
                before.token != cacheManager.snapshot(cacheKey).token);
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(strongEtag(decode(ORIGINAL_AUDIO_BASE64)),
                request.getHeader("If-None-Match"));
        assertPlaybackStarted(CHAPTER_URL);
    }

    @Test
    public void unchangedChapterPlaysFromCacheWithoutBodyDownload() throws Exception {
        byte[] original = decode(ORIGINAL_AUDIO_BASE64);
        AudioCacheManager.CacheSnapshot before = cacheManager.snapshot(cacheKey);
        assertNotNull(before);
        MockResponse notModified = new MockResponse().setResponseCode(304)
                .setHeader("ETag", strongEtag(original));
        assertEquals(0L, notModified.getBody().size());
        server.enqueue(notModified);

        File selected = client.revalidateCachedAudio(CHAPTER_URL, before, true, null)
                .get(10, TimeUnit.SECONDS);

        assertEquals(before.file, selected);
        assertArrayEquals(original, java.nio.file.Files.readAllBytes(selected.toPath()));
        assertTrue("a 304 must retain the same cache generation",
                before.token == cacheManager.snapshot(cacheKey).token);
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals(strongEtag(original), request.getHeader("If-None-Match"));
        assertEquals(1, server.getRequestCount());
        assertPlaybackStarted(CHAPTER_URL);
    }

    private void assertPlaybackStarted(String chapterUrl) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<String> playedChapter = new AtomicReference<>();
        PlaybackStateListener listener = new PlaybackStateListener() {
            @Override
            public void onPlaybackStateChanged(TtsPlaybackState state, String currentUrl) {
                if (state == TtsPlaybackState.PLAYING) {
                    playedChapter.set(currentUrl);
                    started.countDown();
                }
            }

            @Override
            public void onPlaybackProgressChanged(String currentUrl, long positionMs,
                                                  long durationMs) { }
        };
        onMain(() -> {
            playbackService.addPlaybackStateListener(listener);
            playbackService.play(chapterUrl, cacheKey);
        });
        assertTrue("ExoPlayer should begin playing the selected cached file",
                started.await(5, TimeUnit.SECONDS));
        assertEquals(chapterUrl, playedChapter.get());
        onMain(() -> playbackService.removePlaybackStateListener(listener));
    }

    private void writeCachedAudio(byte[] bytes) throws Exception {
        File temporary = File.createTempFile("cached-seed-", ".tmp",
                cacheManager.getCacheDir());
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(bytes);
        }
        cacheManager.storeAudio(cacheKey, temporary);
    }

    private static byte[] decode(String encoded) {
        return Base64.decode(encoded, Base64.DEFAULT);
    }

    private static String strongEtag(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte value : digest) hex.append(String.format("%02x", value & 0xff));
        return "\"sha256-" + hex + "\"";
    }

    private static void setConnected(TtsJobClient target) throws Exception {
        Field field = TtsOfflineQueue.class.getDeclaredField("connectivityState");
        field.setAccessible(true);
        field.set(target.getOfflineQueue(), TtsOfflineQueue.ConnectivityState.CONNECTED);
    }

    private static void onMain(Runnable task) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
    }

    private static void resetSingletons() throws Exception {
        Field clientField = TtsJobClient.class.getDeclaredField("instance");
        clientField.setAccessible(true);
        clientField.set(null, null);
        Field configField = TtsServerConfig.class.getDeclaredField("instance");
        configField.setAccessible(true);
        configField.set(null, null);
        URLHandler.resetForTesting();
    }

    private static void shutdownExecutor(TtsJobClient target, String name) throws Exception {
        Field field = TtsJobClient.class.getDeclaredField(name);
        field.setAccessible(true);
        Object executor = field.get(target);
        if (executor instanceof ExecutorService) ((ExecutorService) executor).shutdownNow();
        else if (executor instanceof ScheduledExecutorService) {
            ((ScheduledExecutorService) executor).shutdownNow();
        }
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        if (!file.delete() && file.exists()) {
            throw new IllegalStateException("could not clean isolated emulator test storage");
        }
    }
}
