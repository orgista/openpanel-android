package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class BridgeAccessPolicyTest {
    private static final String APP = "https://localhost";

    @Test
    public void keepsPanelNavigationOnTheAppOrigin() {
        assertEquals(BridgeAccessPolicy.Navigation.APP, BridgeAccessPolicy.navigation(APP, "https://localhost/"));
        assertEquals(BridgeAccessPolicy.Navigation.APP, BridgeAccessPolicy.navigation(APP, "https://localhost/index.html#admin"));
        assertEquals(BridgeAccessPolicy.Navigation.APP, BridgeAccessPolicy.navigation(APP, "blob:https://localhost/3f2a"));
    }

    @Test
    public void blocksEveryOtherOrigin() {
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "https://www.youtube.com/watch?v=abc"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "http://localhost/"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "https://localhost:8443/"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "https://localhost.example.com/"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "blob:https://example.com/3f2a"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "intent://scan/#Intent;scheme=zxing;end"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "data:text/html,hi"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "market://details?id=x"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, null));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(null, "https://localhost/"));
    }

    @Test
    public void sendsOnlyEncryptedKiddleLinksToTheSafeBrowser() {
        assertEquals(BridgeAccessPolicy.Navigation.SAFE_BROWSER, BridgeAccessPolicy.navigation(APP, "https://www.kiddle.co/s.php?q=owls"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "http://www.kiddle.co/"));
        assertEquals(BridgeAccessPolicy.Navigation.BLOCK, BridgeAccessPolicy.navigation(APP, "https://kiddle.co.example.com/"));
    }

    @Test
    public void kioskEscapeAppsNeedAnAdmin() {
        Set<String> restricted = new HashSet<>(Arrays.asList(
            "com.android.settings", "com.android.chrome", "com.google.android.packageinstaller",
            "com.orgista.openpanel", "com.google.android.apps.nexuslauncher"));
        String self = "com.orgista.openpanel";
        assertTrue(BridgeAccessPolicy.mayLaunch("com.example.game", self, restricted, false));
        assertTrue(BridgeAccessPolicy.mayLaunch(self, self, restricted, false));
        assertFalse(BridgeAccessPolicy.mayLaunch("com.android.settings", self, restricted, false));
        assertFalse(BridgeAccessPolicy.mayLaunch("com.android.chrome", self, restricted, false));
        assertFalse(BridgeAccessPolicy.mayLaunch("com.google.android.packageinstaller", self, restricted, false));
        assertFalse(BridgeAccessPolicy.mayLaunch("com.google.android.apps.nexuslauncher", self, restricted, false));
        assertTrue(BridgeAccessPolicy.mayLaunch("com.android.settings", self, restricted, true));
    }


}
