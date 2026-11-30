package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.ActivityManager;
import android.provider.Settings;

import org.json.JSONObject;
import org.junit.Test;

public class DeviceGrantsTest {
    @Test public void lockTaskModesKeepTheirBridgeNames() {
        assertEquals("locked", DeviceGrants.lockTaskModeName(ActivityManager.LOCK_TASK_MODE_LOCKED));
        assertEquals("pinned", DeviceGrants.lockTaskModeName(ActivityManager.LOCK_TASK_MODE_PINNED));
        assertEquals("none", DeviceGrants.lockTaskModeName(ActivityManager.LOCK_TASK_MODE_NONE));
    }

    @Test public void onlyVpnAndWirelessNetworkScreensOpen() {
        assertTrue(DeviceGrants.isNetworkSettingsAction(Settings.ACTION_VPN_SETTINGS));
        assertTrue(DeviceGrants.isNetworkSettingsAction(Settings.ACTION_WIRELESS_SETTINGS));
        assertFalse(DeviceGrants.isNetworkSettingsAction(Settings.ACTION_SETTINGS));
        assertFalse(DeviceGrants.isNetworkSettingsAction(null));
    }

    @Test public void sharedJsonPutKeepsNullMarkers() throws Exception {
        JSONObject result = new JSONObject();
        OptionalApps.put(result, "thumbnailUrl", JSONObject.NULL);
        OptionalApps.put(result, "available", true);
        assertTrue(result.isNull("thumbnailUrl"));
        assertTrue(result.getBoolean("available"));
    }
}
