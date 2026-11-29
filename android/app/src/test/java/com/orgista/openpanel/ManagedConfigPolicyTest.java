package com.orgista.openpanel;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import org.junit.Test;
import org.json.JSONObject;
import static org.junit.Assert.*;

public class ManagedConfigPolicyTest {
    @Test
    public void volumeLimitEncodingDistinguishesRemovalOffAndCap() {
        assertEquals(-1, ManagedConfigPolicy.volumeLimit(null, null));
        assertEquals(-1, ManagedConfigPolicy.volumeLimit(null, 10));
        assertEquals(0, ManagedConfigPolicy.volumeLimit(false, null));
        assertEquals(0, ManagedConfigPolicy.volumeLimit(false, 10));
        assertEquals(10, ManagedConfigPolicy.volumeLimit(true, 10));
        assertEquals(20, ManagedConfigPolicy.volumeLimit(true, null));
        assertEquals(1, ManagedConfigPolicy.volumeLimit(true, 0));
        assertEquals(100, ManagedConfigPolicy.volumeLimit(true, 101));
    }

    @Test public void acceptedManagedVolumeMatchesOnlyTheEffectiveDocumentValue() throws Exception {
        JSONObject cap = new JSONObject().put("version", 2).put("volumeCap", 10);
        assertTrue(ManagedConfigPolicy.acceptsManagedVolume(true, cap, true, 10));
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, cap, true, 100));
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, cap, null, null));
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, cap, false, null));
        JSONObject off = new JSONObject().put("version", 2).put("volumeCap", "off");
        assertTrue(ManagedConfigPolicy.acceptsManagedVolume(true, off, false, null));
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, off, true, 10));
    }

    @Test public void managedVolumeClearRequiresAcceptanceAndNoManagedCap() throws Exception {
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(false, null, null, null));
        assertTrue(ManagedConfigPolicy.acceptsManagedVolume(true, null, null, null));
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, null, true, 20));
        assertTrue(ManagedConfigPolicy.acceptsManagedVolume(true, new JSONObject().put("version", 2), null, null));
        assertTrue(ManagedConfigPolicy.acceptsManagedVolume(true,
                new JSONObject().put("version", 1).put("volumeCap", 10), null, null));
    }

    @Test public void invalidManagedVolumeNeverAuthorizesAClear() throws Exception {
        for (Object cap : new Object[] { JSONObject.NULL, 0, 101, 10.5, "10", true }) {
            JSONObject document = new JSONObject().put("version", 2).put("volumeCap", cap);
            assertFalse(cap.toString(), ManagedConfigPolicy.acceptsManagedVolume(true, document, null, null));
            assertFalse(cap.toString(), ManagedConfigPolicy.acceptsManagedVolume(true, document, true, 10));
        }
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, new JSONObject().put("version", 3), null, null));
        assertFalse(ManagedConfigPolicy.acceptsManagedVolume(true, new JSONObject().put("version", "2"), null, null));
    }

    @Test public void integralJsonNumbersMatchTheWebParser() throws Exception {
        assertTrue(ManagedConfigPolicy.acceptsManagedVolume(true,
                new JSONObject().put("version", 2.0).put("volumeCap", 10.0), true, 10));
    }

    @Test
    public void storedManagedLimitOverridesLocalUntilRemoved() {
        int stored = ManagedConfigPolicy.volumeLimit(true, 10);
        assertEquals(10, ManagedConfigPolicy.effectiveVolumeLimit(stored, 20));
        assertEquals(10, ManagedConfigPolicy.effectiveVolumeLimit(stored, 0));
        stored = ManagedConfigPolicy.volumeLimit(false, null);
        assertEquals(0, ManagedConfigPolicy.effectiveVolumeLimit(stored, 20));
        stored = ManagedConfigPolicy.volumeLimit(null, null);
        assertEquals(20, ManagedConfigPolicy.effectiveVolumeLimit(stored, 20));
        assertEquals(0, ManagedConfigPolicy.effectiveVolumeLimit(stored, 0));
    }

    @Test public void ordersNonEmptySourcesWithoutHidingInvalidValues() {
        assertEquals(Arrays.asList("openpanel_config", "openpanel_config_url", "file"),
            ManagedConfigPolicy.sources("bad json", "https://example.org/config", "file"));
        assertEquals(Arrays.asList("file"), ManagedConfigPolicy.sources("  ", null, "file"));
        assertTrue(ManagedConfigPolicy.sources(null, "", null).isEmpty());
    }

    @Test public void refreshesOnStartHourlyResumeAndDaily() {
        long hour = 3_600_000;
        assertTrue(ManagedConfigPolicy.refreshDue(true, 0, false));
        assertFalse(ManagedConfigPolicy.refreshDue(false, hour - 1, true));
        assertTrue(ManagedConfigPolicy.refreshDue(false, hour, true));
        assertFalse(ManagedConfigPolicy.refreshDue(false, 24 * hour - 1, false));
        assertTrue(ManagedConfigPolicy.refreshDue(false, 24 * hour, false));
    }

    @Test public void acceptsOnlyHttpsWithoutCredentials() {
        assertTrue(ManagedConfigPolicy.validUrl("https://example.org/config.json"));
        for (String url : new String[] { "http://example.org", "https://user:pass@example.org", "file:///config", "https://", "bad" }) {
            assertFalse(url, ManagedConfigPolicy.validUrl(url));
        }
    }

    @Test public void boundsActualBytesEvenWithoutContentLength() throws Exception {
        byte[] body = new byte[ManagedConfigPolicy.MAX_BYTES];
        assertEquals(body.length, ManagedConfigPolicy.readBody(new ByteArrayInputStream(body)).length);
        try {
            ManagedConfigPolicy.readBody(new ByteArrayInputStream(new byte[body.length + 1]));
            fail("Oversized body accepted");
        } catch (IOException expected) {
            assertEquals("Config too large", expected.getMessage());
        }
    }

    @Test
    public void managedVolumeReadsOnlyAValidVersionTwoCap() throws Exception {
        assertEquals(-1, ManagedConfigPolicy.managedVolume(null));
        assertEquals(-1, ManagedConfigPolicy.managedVolume(new org.json.JSONObject("{\"version\":1,\"volumeCap\":10}")));
        assertEquals(-1, ManagedConfigPolicy.managedVolume(new org.json.JSONObject("{\"version\":2}")));
        assertEquals(0, ManagedConfigPolicy.managedVolume(new org.json.JSONObject("{\"version\":2,\"volumeCap\":\"off\"}")));
        assertEquals(10, ManagedConfigPolicy.managedVolume(new org.json.JSONObject("{\"version\":2,\"volumeCap\":10}")));
        assertEquals(-1, ManagedConfigPolicy.managedVolume(new org.json.JSONObject("{\"version\":2,\"volumeCap\":101}")));
        assertEquals(-1, ManagedConfigPolicy.managedVolume(new org.json.JSONObject("{\"version\":2,\"volumeCap\":2.5}")));
    }
}
