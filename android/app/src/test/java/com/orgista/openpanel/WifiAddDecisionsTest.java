package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WifiAddDecisionsTest {
    @Test public void deviceOwnerOnQOrNewerSavesTheNetwork() {
        assertEquals(WifiAddDecisions.Path.SAVE_NETWORK, WifiAddDecisions.choosePath(true, 29));
        assertEquals(WifiAddDecisions.Path.SAVE_NETWORK, WifiAddDecisions.choosePath(true, 34));
    }

    @Test public void everyoneElseUsesSuggestions() {
        assertEquals(WifiAddDecisions.Path.SUGGESTION, WifiAddDecisions.choosePath(false, 34));
        assertEquals(WifiAddDecisions.Path.SUGGESTION, WifiAddDecisions.choosePath(true, 28));
    }

    @Test public void noPasswordIsOpen() {
        assertEquals(WifiAddDecisions.Security.OPEN, WifiAddDecisions.chooseSecurity("[WPA2-PSK-CCMP]", false));
    }

    @Test public void saeOnlyUsesWpa3() {
        assertEquals(WifiAddDecisions.Security.WPA3_SAE, WifiAddDecisions.chooseSecurity("[RSN-SAE-CCMP][ESS]", true));
    }

    @Test public void mixedOrPskUsesWpa2() {
        assertEquals(WifiAddDecisions.Security.WPA2_PSK, WifiAddDecisions.chooseSecurity("[RSN-PSK-CCMP][RSN-SAE-CCMP]", true));
        assertEquals(WifiAddDecisions.Security.WPA2_PSK, WifiAddDecisions.chooseSecurity("[WPA2-PSK-CCMP]", true));
        assertEquals(WifiAddDecisions.Security.WPA2_PSK, WifiAddDecisions.chooseSecurity(null, true));
    }

    @Test public void approvalStatusMapping() {
        assertEquals("approved", WifiAddDecisions.approvalFromStatus(34, 2));
        assertEquals("approved", WifiAddDecisions.approvalFromStatus(34, 4));
        assertEquals("pending", WifiAddDecisions.approvalFromStatus(34, 1));
        assertEquals("rejected", WifiAddDecisions.approvalFromStatus(34, 3));
        assertEquals("unknown", WifiAddDecisions.approvalFromStatus(34, 0));
        assertEquals("unknown", WifiAddDecisions.approvalFromStatus(34, 99));
        assertEquals("unknown", WifiAddDecisions.approvalFromStatus(32, 2));
    }

    @Test public void managedByNames() {
        assertEquals("arborxr", WifiAddDecisions.managedBy(true, false));
        assertEquals("deviceOwner", WifiAddDecisions.managedBy(false, true));
        assertEquals("none", WifiAddDecisions.managedBy(false, false));
    }

    @Test public void removesSuggestionsAndroidWillNeverActivate() {
        assertTrue(WifiAddDecisions.shouldRemoveSuggestion("rejected", false));
        assertTrue(WifiAddDecisions.shouldRemoveSuggestion("pending", true));
        assertFalse(WifiAddDecisions.shouldRemoveSuggestion("pending", false));
        assertFalse(WifiAddDecisions.shouldRemoveSuggestion("approved", true));
        assertFalse(WifiAddDecisions.shouldRemoveSuggestion("unknown", true));
    }

    @Test public void loadCleanupSkipsUnknownAndOldAndroid() {
        assertTrue(WifiAddDecisions.shouldPurgeAtLoad(34, 1));
        assertTrue(WifiAddDecisions.shouldPurgeAtLoad(34, 3));
        assertFalse(WifiAddDecisions.shouldPurgeAtLoad(34, 0));
        assertFalse(WifiAddDecisions.shouldPurgeAtLoad(34, 2));
        assertFalse(WifiAddDecisions.shouldPurgeAtLoad(32, 1));
    }
}
