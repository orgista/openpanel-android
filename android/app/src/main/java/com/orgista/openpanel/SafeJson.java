package com.orgista.openpanel;

import org.json.JSONException;
import org.json.JSONObject;

/** A JSONObject whose put never throws a checked exception and whose getString is null for a missing or non-text value. */
final class SafeJson extends JSONObject {
    @Override
    public SafeJson put(String key, Object value) {
        try {
            super.put(key, value);
        } catch (JSONException error) {
            throw new IllegalArgumentException(error);
        }
        return this;
    }

    @Override
    public String getString(String key) {
        Object value = opt(key);
        return value instanceof String ? (String) value : null;
    }
}
