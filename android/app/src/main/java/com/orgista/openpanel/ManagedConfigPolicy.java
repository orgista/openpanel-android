package com.orgista.openpanel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

final class ManagedConfigPolicy {
    static final int MAX_BYTES = 262144;

    private ManagedConfigPolicy() {}

    // -1 means no managed key; 0 is an explicit managed "off".
    static int volumeLimit(Boolean enabled, Integer percent) {
        if (enabled == null) return -1;
        if (!enabled) return 0;
        return Math.min(100, Math.max(1, percent == null ? 20 : percent));
    }

    /** The managed volume cap an accepted document asks for: -1 none, 0 "off", else 1 to 100. */
    static int managedVolume(JSONObject document) {
        if (document == null) return -1;
        Object version = document.opt("version");
        if (!(version instanceof Number) || ((Number) version).doubleValue() != 2 || !document.has("volumeCap")) return -1;
        Object cap = document.opt("volumeCap");
        if ("off".equals(cap)) return 0;
        if (!(cap instanceof Number)) return -1;
        double limit = ((Number) cap).doubleValue();
        return limit >= 1 && limit <= 100 && limit == Math.floor(limit) ? (int) limit : -1;
    }

    static boolean acceptsManagedVolume(boolean initialized, JSONObject document, Boolean enabled, Integer percent) {
        if (!initialized) return false;
        int requested = volumeLimit(enabled, percent);
        if (document == null) return requested == -1;
        Object version = document.opt("version");
        if (!(version instanceof Number)) return false;
        double schema = ((Number) version).doubleValue();
        if (schema != 1 && schema != 2) return false;
        if (schema == 1 || !document.has("volumeCap")) return requested == -1;
        Object cap = document.opt("volumeCap");
        if ("off".equals(cap)) return requested == 0;
        if (!(cap instanceof Number)) return false;
        double limit = ((Number) cap).doubleValue();
        return limit >= 1 && limit <= 100 && limit == Math.floor(limit) && requested == (int) limit;
    }

    static int effectiveVolumeLimit(int managed, int local) {
        return managed == -1 ? local : managed;
    }

    static List<String> sources(String inline, String url, String file) {
        List<String> sources = new ArrayList<>();
        String[] values = { inline, url, file };
        String[] names = { "openpanel_config", "openpanel_config_url", "file" };
        for (int i = 0; i < values.length; i++) {
            if (values[i] != null && !values[i].trim().isEmpty()) sources.add(names[i]);
        }
        return sources;
    }

    static boolean refreshDue(boolean urlChanged, long elapsed, boolean resumed) {
        return urlChanged || elapsed >= TimeUnit.DAYS.toMillis(1)
            || (resumed && elapsed >= TimeUnit.HOURS.toMillis(1));
    }

    static boolean validUrl(String value) {
        try {
            URI url = new URI(value);
            return "https".equalsIgnoreCase(url.getScheme()) && url.getHost() != null && url.getRawUserInfo() == null;
        } catch (URISyntaxException error) {
            return false;
        }
    }

    static byte[] readBody(InputStream stream) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            if (bytes.size() + count > MAX_BYTES) throw new IOException("Config too large");
            bytes.write(buffer, 0, count);
        }
        return bytes.toByteArray();
    }
}
