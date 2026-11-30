package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NetworkPrivacyDecisionsTest {
    @Test
    public void attributesVpnFromUidAlwaysOnOrRedactedOwnerDnsEvidence() {
        assertTrue(NetworkPrivacyState.isVpnOwnedByFilter(true, true, true, true, false, false));
        assertTrue(NetworkPrivacyState.isVpnOwnedByFilter(true, false, false, true, false, true));
        assertTrue(NetworkPrivacyState.isVpnOwnedByFilter(true, false, false, true, true, false));
        assertFalse(NetworkPrivacyState.isVpnOwnedByFilter(true, false, false, false, true, false));
        assertFalse(NetworkPrivacyState.isVpnOwnedByFilter(true, false, false, true, false, false));
        assertFalse(NetworkPrivacyState.isVpnOwnedByFilter(false, true, true, true, true, true));
    }

    @Test
    public void doesNotAttributeAnotherKnownVpnFromItsDnsServers() {
        assertFalse(NetworkPrivacyState.isVpnOwnedByFilter(true, false, true, true, true, false));
    }

    @Test
    public void configuredAlwaysOnDoesNotMeanTheFilterIsRunning() {
        boolean ownsVpn = NetworkPrivacyState.isVpnOwnedByFilter(false, false, false, true, true, true);
        assertFalse(NetworkPrivacyState.isFilterActive(true, true, ownsVpn));
    }

    @Test
    public void missingOrDisabledFilterCannotBeActiveEvenWithAlwaysOnConfigured() {
        boolean ownsVpn = NetworkPrivacyState.isVpnOwnedByFilter(true, false, false, false, false, true);
        assertFalse(NetworkPrivacyState.isFilterActive(false, false, ownsVpn));
        assertFalse(NetworkPrivacyState.isFilterActive(true, false, ownsVpn));
        assertTrue(NetworkPrivacyState.isFilterActive(true, true, ownsVpn));
    }

    @Test
    public void standaloneOwnerKnowsWhenAlwaysOnIsUnset() {
        assertTrue(NetworkPrivacyState.isAlwaysOnKnown(null, true));
        assertTrue(NetworkPrivacyState.isAlwaysOnKnown(NetworkPrivacyState.DNS_FILTER_PACKAGE, true));
    }

    @Test
    public void arborXrCompanionCannotAssumeRedactedAlwaysOnIsUnset() {
        assertFalse(NetworkPrivacyState.isAlwaysOnKnown(null, false));
        assertTrue(NetworkPrivacyState.isAlwaysOnKnown(NetworkPrivacyState.DNS_FILTER_PACKAGE, false));
        assertTrue(NetworkPrivacyState.isAlwaysOnKnown("another.vpn", false));
    }

    @Test
    public void onlyStandaloneOwnerOnSupportedAndroidCanManageAlwaysOn() {
        assertFalse(NetworkPrivacyState.canManageAlwaysOn(23, true));
        assertTrue(NetworkPrivacyState.canManageAlwaysOn(24, true));
        assertTrue(NetworkPrivacyState.canManageAlwaysOn(35, true));
        assertFalse(NetworkPrivacyState.canManageAlwaysOn(23, false));
        assertFalse(NetworkPrivacyState.canManageAlwaysOn(24, false));
        assertFalse(NetworkPrivacyState.canManageAlwaysOn(35, false));
    }

    @Test
    public void privateDnsBypassWarningRequiresAnActiveFilterForEveryMode() {
        String[] modes = {null, "", "off", "opportunistic", "hostname", "vendor-mode", "HOSTNAME"};
        for (String mode : modes) {
            String normalized = NetworkPrivacyState.normalizePrivateDnsMode(mode);
            assertFalse(NetworkPrivacyState.privateDnsMayBypassFilter(false, normalized));
            assertEquals("mode " + mode, "opportunistic".equals(mode) || "hostname".equals(mode),
                NetworkPrivacyState.privateDnsMayBypassFilter(true, normalized));
        }
    }
}
