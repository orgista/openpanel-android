package com.orgista.openpanel;

import android.content.Context;
import android.os.Environment;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;


final class ManagedSettingsFile {
    private ManagedSettingsFile() {}

    private static volatile String accepted;
    private static volatile boolean initialized;
    private static JSONObject parsed;

    static String acceptedContents() { return accepted; }
    static boolean isInitialized() { return initialized; }

    static synchronized void accept(String contents) {
        if (initialized && java.util.Objects.equals(accepted, contents)) return;
        JSONObject settings = null;
        if (contents != null) {
            try { settings = new JSONObject(contents); }
            catch (org.json.JSONException error) { throw new IllegalStateException("Accepted managed settings are invalid", error); }
        }
        parsed = settings;
        accepted = contents;
        initialized = true;
    }

    static SafeJson read(Context context) {
        File media = new File(Environment.getExternalStorageDirectory(),
            "Android/media/" + context.getPackageName() + "/openpanel-managed.json");
        File external = context.getExternalFilesDir(null);
        File[] candidates = external == null ? new File[] { media }
            : new File[] { media, new File(external, "openpanel-managed.json") };
        SafeJson result = new SafeJson();
        result.put("contents", JSONObject.NULL);
        for (File file : candidates) {
            if (!file.exists()) continue;
            result.put("source", file.getAbsolutePath());
            result.put("folderPath", file.getParentFile().getAbsolutePath());
            result.put("wallpaperFiles", new JSONObject(ManagedWallpaperFiles.read(file.getParentFile())));
            try {
                if (file.length() > ManagedConfigPolicy.MAX_BYTES) throw new java.io.IOException("File too large");
                try (java.io.InputStream stream = new java.io.FileInputStream(file)) {
                    result.put("contents", new String(ManagedConfigPolicy.readBody(stream), StandardCharsets.UTF_8));
                }
            } catch (java.io.IOException | SecurityException error) {
                result.put("error", "unreadable");
            }
            return result;
        }
        return result;
    }

    static synchronized JSONObject acceptedSettings() {
        return parsed;
    }

    static boolean containsLink(Context context, String requested) {
        try {
            String contents = initialized ? accepted : read(context).getString("contents");
            if (contents == null) return false;
            JSONObject settings = new JSONObject(contents);
            if (settings.optInt("version") != 1 && settings.optInt("version") != 2) return false;
            JSONArray links = settings.optJSONArray("links");
            if (links == null) return false;
            for (int i = 0; i < links.length(); i++) {
                if (okhttp3.HttpUrl.get(requested).equals(okhttp3.HttpUrl.parse(links.getJSONObject(i).optString("url")))) return true;
            }
        } catch (org.json.JSONException ignored) {
            return false;
        }
        return false;
    }
}
