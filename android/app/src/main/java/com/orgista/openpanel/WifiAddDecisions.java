package com.orgista.openpanel;

/**
 * Pure decisions for adding a Wi-Fi network: which Android API to use, which
 * security type to configure, and how to name the suggestion approval state.
 * Kept free of Android types so it can be unit tested on the JVM.
 */
final class WifiAddDecisions {
    private WifiAddDecisions() {}

    enum Path { SAVE_NETWORK, SUGGESTION }

    enum Security { OPEN, WPA2_PSK, WPA3_SAE }

    // WifiManager.STATUS_SUGGESTION_APPROVAL_* (API 33), inlined for the JVM tests.
    static final int APPROVAL_UNKNOWN = 0;
    static final int APPROVAL_PENDING = 1;
    static final int APPROVAL_APPROVED_BY_USER = 2;
    static final int APPROVAL_REJECTED_BY_USER = 3;
    static final int APPROVAL_APPROVED_BY_CARRIER = 4;

    /** Device Owner apps may save real networks on Android 10+; others can only suggest. */
    static Path choosePath(boolean openPanelDeviceOwner, int sdk) {
        return openPanelDeviceOwner && sdk >= 29 ? Path.SAVE_NETWORK : Path.SUGGESTION;
    }

    /**
     * SAE only when the scan advertises SAE and no PSK (a WPA2/WPA3 mixed
     * network still accepts WPA2-PSK, which works on every device).
     */
    static Security chooseSecurity(String scanCapabilities, boolean hasPassword) {
        if (!hasPassword) return Security.OPEN;
        String caps = scanCapabilities == null ? "" : scanCapabilities;
        if (caps.contains("SAE") && !caps.contains("PSK")) return Security.WPA3_SAE;
        return Security.WPA2_PSK;
    }

    static String approvalFromStatus(int sdk, int status) {
        if (sdk < 33) return "unknown";
        switch (status) {
            case APPROVAL_APPROVED_BY_USER:
            case APPROVAL_APPROVED_BY_CARRIER:
                return "approved";
            case APPROVAL_PENDING:
                return "pending";
            case APPROVAL_REJECTED_BY_USER:
                return "rejected";
            default:
                return "unknown";
        }
    }

    static String managedBy(boolean arborXrManaged, boolean openPanelDeviceOwner) {
        if (arborXrManaged) return "arborxr";
        return openPanelDeviceOwner ? "deviceOwner" : "none";
    }

    /**
     * A suggestion Android will never activate must not stay registered: it
     * shows as "available via OpenPanel" and nobody can remove it. Remove it
     * when rejected, or when still unapproved in a lock-task kiosk (the prompt
     * cannot appear). A pending one on a normal tablet can still be approved
     * from the system notification, so it stays.
     */
    static boolean shouldRemoveSuggestion(String approval, boolean lockTask) {
        if ("rejected".equals(approval)) return true;
        return "pending".equals(approval) && lockTask;
    }

    /** Load-time cleanup: only when Android clearly reports not approved. */
    static boolean shouldPurgeAtLoad(int sdk, int status) {
        return sdk >= 33 && (status == APPROVAL_PENDING || status == APPROVAL_REJECTED_BY_USER);
    }
}
