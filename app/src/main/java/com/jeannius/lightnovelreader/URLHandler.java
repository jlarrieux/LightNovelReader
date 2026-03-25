package com.jeannius.lightnovelreader;


import com.jeannius.lightnovelreader.webparser.EuropaIsACoolMoon;
import com.jeannius.lightnovelreader.webparser.FreeWebNovel;
import com.jeannius.lightnovelreader.webparser.InfiniteNovelTranslationWebParser;
import com.jeannius.lightnovelreader.webparser.LightNovelReaderWebParser;
import com.jeannius.lightnovelreader.webparser.MTLReaderWebParser;
import com.jeannius.lightnovelreader.webparser.NovelTopWebParser;
import com.jeannius.lightnovelreader.webparser.RoyalRoadWebParser;
import com.jeannius.lightnovelreader.webparser.WebParser;
import com.jeannius.lightnovelreader.webparser.WebParserResponse;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import androidx.annotation.VisibleForTesting;

public class URLHandler {

    private static OkHttpClient client;

    private static synchronized OkHttpClient getClient() {
        if (client == null) {
            client = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .writeTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .build();
        }
        return client;
    }

    @VisibleForTesting
    public static void resetForTesting() {
        client = null;
    }

    private static final URLHandler INSTANCE = new URLHandler();

    public static URLHandler getInstance() {
        return INSTANCE;
    }

    public CompletableFuture<WebParserResponse> handleURL(String url, Set<String> freeWebNovelSynonyms, Set<String> blockedStrings) {
        Request request = new Request.Builder().url(url).build();

        CompletableFuture<WebParserResponse> future = new CompletableFuture<>();

        getClient().newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                future.completeExceptionally(e);
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                try (ResponseBody responseBody = response.body()) {
                    if (!response.isSuccessful()) throw new IOException("Unexpected code " + response);

                    StringBuffer value = new StringBuffer(responseBody.string());
                    Document doc = Jsoup.parse(value.toString());
                    doc.select("script").remove();

                    String host = getUrlHost(url);
                    WebParser webParser = selectParser(host, freeWebNovelSynonyms, blockedStrings);
                    String nextLink = webParser.getNextLink(doc);

                    String previousLink = webParser.getPreviousLink(doc);

                    String title = webParser.getTitle(doc);

                    String chapterTitle = webParser.getChapterTitle(doc);

                    StringBuffer temp = webParser.parseDocument(doc);

                    WebParserResponse webParserResponse = new WebParserResponse(previousLink, nextLink, temp, title, webParser.getHost(), chapterTitle);
                    future.complete(webParserResponse);
                } catch (Exception e) {
                    future.completeExceptionally(e);
                }
            }
        });

        return future;
    }


    @VisibleForTesting
    public static WebParser selectParser(String host, Set<String> freeWebNovelSynonyms, Set<String> blockedStrings) throws Exception {
        switch(host) {
            case WebParser.LIGHT_NOVEL_READER:
            case WebParser.LIGHT_NOVEL_READER2:
                return new LightNovelReaderWebParser(host, blockedStrings);
            case WebParser.ROYAL_ROAD:
                return new RoyalRoadWebParser(host, blockedStrings);
            case WebParser.MLT_READER:
                return new MTLReaderWebParser(host, blockedStrings);
            case WebParser.NOVEL_TOP:
                return new NovelTopWebParser(host, blockedStrings);
            case WebParser.INFINITE_TRANSLATIONS:
                return new InfiniteNovelTranslationWebParser(host, blockedStrings);
            case WebParser.EUROPA_IS_A_COOL_M0ON:
                return new EuropaIsACoolMoon(host, blockedStrings);
            case WebParser.FREE_WEBNOVEL:
                return new FreeWebNovel(host, blockedStrings);
            default:
                if(freeWebNovelSynonyms.contains(host)){
                    return new FreeWebNovel(host, blockedStrings);
                }
                String message = String.format("No Jeannius parser found for url: %s", host);
                throw new Exception(message);
        }
    }

    private String getUrlHost(String red){
        try {
            URL url = new URL(red);
            return url.getHost();
        } catch (MalformedURLException e) {
            e.printStackTrace();
        }
        return "";
    }

}
