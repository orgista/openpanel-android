package com.orgista.openpanel;

/** Pure decisions used by the TV DNS-filter status bridge and unit tests. */
final class NetworkPrivacyState {
    static final String DNS_FILTER_PACKAGE = "dnsfilter.android";

    private NetworkPrivacyState() {}

    static String normalizePrivateDnsMode(String mode) {
        if ("off".equals(mode)
                || "opportunistic".equals(mode)
                || "hostname".equals(mode)) {
            return mode;
        }
        return "unknown";
    }

    static boolean isFilterActive(
        boolean installed,
        boolean enabled,
        boolean vpnOwnedByFilter
    ) {
        return installed && enabled && vpnOwnedByFilter;
    }

    static boolean isVpnOwnedByFilter(
        boolean vpnActive,
        boolean ownerUidMatches,
        boolean filterIsAlwaysOn
    ) {
        // Some Fire OS builds redact NetworkCapabilities#getOwnerUid even for
        // the active VPN. Android permits one VPN per user, so an active VPN
        // plus this package being configured as always-on is authoritative.
        return vpnActive && (ownerUidMatches || filterIsAlwaysOn);
    }

    static boolean isVpnOwnedByFilter(
        boolean vpnActive,
        boolean ownerUidMatches,
        boolean ownerKnown,
        boolean installed,
        boolean filterDnsSignature,
        boolean filterIsAlwaysOn
    ) {
        return isVpnOwnedByFilter(vpnActive,
            ownerUidMatches || (!ownerKnown && installed && filterDnsSignature),
            filterIsAlwaysOn);
    }

    static boolean isAlwaysOnKnown(String alwaysOnPackage, boolean openPanelDeviceOwner) {
        return alwaysOnPackage != null || openPanelDeviceOwner;
    }

    static boolean canManageAlwaysOn(int sdk, boolean openPanelDeviceOwner) {
        return sdk >= 24 && openPanelDeviceOwner;
    }

    static boolean hasFilterDnsSignature(java.util.List<java.net.InetAddress> servers) {
        boolean ipv4 = false;
        boolean ipv6 = false;
        for (java.net.InetAddress server : servers) {
            // The filter app's fixed DNS pair, not a LAN address. leak-check: allow
            ipv4 |= "10.10.10.10".equals(server.getHostAddress()); // leak-check: allow
            ipv6 |= "fdc8:1095:91e1:aaaa:aaaa:aaaa:aaaa:aaa1".equals(server.getHostAddress());
        }
        return ipv4 && ipv6;
    }

    static boolean privateDnsMayBypassFilter(boolean filterActive, String privateDnsMode) {
        return filterActive && ("hostname".equals(privateDnsMode)
            || "opportunistic".equals(privateDnsMode));
    }
}
