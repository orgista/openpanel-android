package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

/** Tracked package sets must stay StringSets in the plugin's prefs file, or upgraded tablets lose them. */
public class OptionalAppsTest {
    @Test public void trackedPackagesRoundTripAsStringSetsInTheSharedPrefsFile() {
        FakePrefs prefs = new FakePrefs();
        Map<String, FakePrefs> files = new HashMap<>();
        Context context = new ContextWrapper(null) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return files.computeIfAbsent(name, ignored -> prefs);
            }
        };
        OptionalApps.writeTracked(context, OptionalApps.PREF_HIDDEN_PACKAGES, new HashSet<>(Arrays.asList("com.a", "com.b")));
        assertEquals(new HashSet<>(Arrays.asList("com.a", "com.b")), OptionalApps.readTracked(context, OptionalApps.PREF_HIDDEN_PACKAGES));
        assertTrue(prefs.values.get("hidden_packages") instanceof Set);
        assertEquals(1, files.size());
        assertTrue(files.containsKey(NotificationBlockPolicy.PREFS));
        Set<String> read = OptionalApps.readTracked(context, OptionalApps.PREF_NOTIFICATION_PACKAGES);
        assertTrue(read.isEmpty());
        read.add("mutable"); // callers mutate the returned set before writing it back
    }

    @Test public void notificationPrefsKeyIsTheBlockPolicyFlag() {
        assertEquals(NotificationBlockPolicy.PREF_ENABLED, OptionalApps.PREF_MANAGE_NOTIFICATIONS);
        assertEquals("notification_packages", OptionalApps.PREF_NOTIFICATION_PACKAGES);
    }

    private static final class FakePrefs implements SharedPreferences {
        final Map<String, Object> values = new HashMap<>();
        @Override public Map<String, ?> getAll() { return values; }
        @Override public String getString(String key, String def) { Object v = values.get(key); return v == null ? def : (String) v; }
        @SuppressWarnings("unchecked")
        @Override public Set<String> getStringSet(String key, Set<String> def) { Object v = values.get(key); return v == null ? def : (Set<String>) v; }
        @Override public int getInt(String key, int def) { return def; }
        @Override public long getLong(String key, long def) { return def; }
        @Override public float getFloat(String key, float def) { return def; }
        @Override public boolean getBoolean(String key, boolean def) { Object v = values.get(key); return v == null ? def : (Boolean) v; }
        @Override public boolean contains(String key) { return values.containsKey(key); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public Editor edit() {
            return new Editor() {
                @Override public Editor putString(String k, String v) { values.put(k, v); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { values.put(k, new HashSet<>(v)); return this; }
                @Override public Editor putInt(String k, int v) { values.put(k, v); return this; }
                @Override public Editor putLong(String k, long v) { values.put(k, v); return this; }
                @Override public Editor putFloat(String k, float v) { values.put(k, v); return this; }
                @Override public Editor putBoolean(String k, boolean v) { values.put(k, v); return this; }
                @Override public Editor remove(String k) { values.remove(k); return this; }
                @Override public Editor clear() { values.clear(); return this; }
                @Override public boolean commit() { return true; }
                @Override public void apply() {}
            };
        }
    }
}
