package com.orgista.openpanel;

import android.content.Context;
import android.content.RestrictionsManager;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import org.json.JSONArray;
import org.json.JSONObject;

final class ManagedConfigSources {
    private final ManagedConfigFetcher fetcher = new ManagedConfigFetcher(
        new OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build(), SystemClock::elapsedRealtime);
    private volatile boolean resumed;

    void resume() { resumed = true; }

    synchronized SafeJson read(Context context) {
        boolean onResume = resumed;
        resumed = false;
        JSONArray candidates = new JSONArray();
        RestrictionsManager manager = (RestrictionsManager) context.getSystemService(Context.RESTRICTIONS_SERVICE);
        Bundle restrictions = manager == null ? Bundle.EMPTY : manager.getApplicationRestrictions();
        String inline = restrictions.getString("openpanel_config");
        String url = restrictions.getString("openpanel_config_url");
        SafeJson file = ManagedSettingsFile.read(context);
        for (String source : ManagedConfigPolicy.sources(inline, url, file.getString("source"))) {
            if (source.equals("openpanel_config")) {
                SafeJson value = candidate("openpanel_config", inline, null);
                if (inline.getBytes(StandardCharsets.UTF_8).length > ManagedConfigPolicy.MAX_BYTES) {
                    value = candidate("openpanel_config", null, "too large");
                }
                candidates.put(value);
            } else if (source.equals("openpanel_config_url")) {
                candidates.put(readUrl(context, url.trim(), onResume));
            } else {
                file.put("source", "file");
                candidates.put(file);
            }
        }
        SafeJson result = new SafeJson();
        result.put("contents", JSONObject.NULL);
        result.put("candidates", candidates);
        return result;
    }

    private SafeJson readUrl(Context context, String url, boolean onResume) {
        ManagedConfigFetcher.Result result = fetcher.read(url, onResume, cache(context));
        return candidate("openpanel_config_url", result.contents, result.error);
    }

    synchronized boolean accept(Context context, String source, String contents) {
        ManagedSettingsFile.accept(contents);
        // Only the web parser can confirm that the complete v1/v2 schema is valid.
        return !"openpanel_config_url".equals(source) || fetcher.accept(cache(context), contents);
    }

    private ManagedConfigFetcher.Cache cache(Context context) {
        SharedPreferences preferences = context.getSharedPreferences("managed_config_cache", Context.MODE_PRIVATE);
        return new ManagedConfigFetcher.Cache() {
            @Override public String read(String url) {
                return url.equals(preferences.getString("url", null)) ? preferences.getString("body", null) : null;
            }

            @Override public boolean write(String url, String body) {
                return preferences.edit().putString("url", url).putString("body", body).commit();
            }
        };
    }

    private SafeJson candidate(String source, String contents, String error) {
        SafeJson result = new SafeJson();
        result.put("source", source);
        result.put("contents", contents == null ? JSONObject.NULL : contents);
        if (error != null) result.put("error", error);
        return result;
    }
}
