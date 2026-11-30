package com.orgista.openpanel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.LongSupplier;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class ManagedConfigFetcher {
    interface Cache {
        String read(String url);
        boolean write(String url, String body);
    }

    static final class Result {
        final String contents;
        final String error;

        Result(String contents, String error) {
            this.contents = contents;
            this.error = error;
        }
    }

    private final OkHttpClient client;
    private final LongSupplier clock;
    private String lastUrl;
    private long lastFetch;
    private String downloaded;
    private String fetchError;

    ManagedConfigFetcher(OkHttpClient client, LongSupplier clock) {
        this.client = client.newBuilder().followRedirects(false).followSslRedirects(false).build();
        this.clock = clock;
    }

    Result read(String url, boolean onResume, Cache cache) {
        if (!ManagedConfigPolicy.validUrl(url)) return new Result(null, "invalid URL");
        long now = clock.getAsLong();
        if (ManagedConfigPolicy.refreshDue(!url.equals(lastUrl), now - lastFetch, onResume)
            || (fetchError != null && now - lastFetch >= 60_000)) {
            lastUrl = url;
            lastFetch = now;
            downloaded = null;
            fetchError = null;
            try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
                if (!response.isSuccessful() || response.body() == null) throw new IOException("Config unavailable");
                if (response.body().contentLength() > ManagedConfigPolicy.MAX_BYTES) throw new IOException("Config too large");
                downloaded = new String(ManagedConfigPolicy.readBody(response.body().byteStream()), StandardCharsets.UTF_8);
            } catch (IOException | IllegalArgumentException error) {
                fetchError = "fetch failed";
            }
        }
        return new Result(downloaded == null ? cache.read(url) : downloaded, fetchError);
    }

    boolean accept(Cache cache, String contents) {
        return downloaded == null || !downloaded.equals(contents) || cache.write(lastUrl, contents);
    }
}
