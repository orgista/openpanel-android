package com.orgista.openpanel;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

import static com.orgista.openpanel.OptionalApps.put;

/**
 * personalDNSfilter status and always-on VPN for native Admin. Callers own the admin gate.
 */
final class DnsStatus {
    private static final String LOG_TAG = "OpenPanel";

    private DnsStatus() {}

    private static DevicePolicyManager dpm(Context context) {
        return (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    private static String alwaysOnVpnPackage(Context context) {
        DevicePolicyManager policy = dpm(context);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                && policy != null && OptionalApps.isDeviceOwner(context)) {
            try {
                String managed = policy.getAlwaysOnVpnPackage(
                    OpenPanelDeviceAdminReceiver.getComponentName(context));
                if (managed != null && !managed.trim().isEmpty()) return managed;
            } catch (RuntimeException ignored) {}
        }
        try {
            String configured = Settings.Secure.getString(
                context.getContentResolver(), "always_on_vpn_app");
            return configured == null || configured.trim().isEmpty() ? null : configured;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isVpnLockdownEnabled(Context context) {
        DevicePolicyManager policy = dpm(context);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && policy != null && OptionalApps.isDeviceOwner(context)) {
            try {
                return policy.isAlwaysOnVpnLockdownEnabled(
                    OpenPanelDeviceAdminReceiver.getComponentName(context));
            } catch (RuntimeException ignored) {}
        }
        try {
            return Settings.Secure.getInt(
                context.getContentResolver(), "always_on_vpn_lockdown", 0) == 1;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static JSONObject read(Context context) {
        PackageManager packageManager = context.getPackageManager();
        ApplicationInfo filterInfo = OptionalApps.findApplication(context, NetworkPrivacyState.DNS_FILTER_PACKAGE);
        boolean installed = filterInfo != null;
        boolean enabled = installed && filterInfo.enabled;
        int filterUid = installed ? filterInfo.uid : -1;
        boolean vpnActive = false;
        boolean vpnOwnedByFilter = false;
        boolean filterDnsSignature = false;
        boolean vpnOwnerKnown = false;
        ConnectivityManager connectivity = (ConnectivityManager) context
            .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivity != null) {
            try {
                for (Network network : connectivity.getAllNetworks()) {
                    NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
                    if (capabilities == null
                            || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        continue;
                    }
                    vpnActive = true;
                    android.net.LinkProperties properties = connectivity.getLinkProperties(network);
                    if (properties != null) {
                        filterDnsSignature |= NetworkPrivacyState.hasFilterDnsSignature(properties.getDnsServers());
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        int ownerUid = capabilities.getOwnerUid();
                        vpnOwnerKnown |= ownerUid >= 0;
                        vpnOwnedByFilter |= ownerUid == filterUid;
                    }
                }
            } catch (RuntimeException error) {
                Log.w(LOG_TAG, "Could not inspect VPN networks", error);
            }
        }

        String alwaysOnPackage = alwaysOnVpnPackage(context);
        boolean alwaysOn = NetworkPrivacyState.DNS_FILTER_PACKAGE.equals(alwaysOnPackage);
        vpnOwnedByFilter = NetworkPrivacyState.isVpnOwnedByFilter(
            vpnActive, vpnOwnedByFilter, vpnOwnerKnown, installed, filterDnsSignature, alwaysOn);
        boolean filterActive = NetworkPrivacyState.isFilterActive(
            installed, enabled, vpnOwnedByFilter);
        String privateDnsMode = NetworkPrivacyState.normalizePrivateDnsMode(
            Settings.Global.getString(context.getContentResolver(), "private_dns_mode"));
        String privateDnsHost = Settings.Global.getString(
            context.getContentResolver(), "private_dns_specifier");
        if (privateDnsHost != null && privateDnsHost.trim().isEmpty()) privateDnsHost = null;

        String versionName = null;
        if (installed) {
            try {
                PackageInfo packageInfo = packageManager.getPackageInfo(
                    NetworkPrivacyState.DNS_FILTER_PACKAGE, 0);
                versionName = packageInfo.versionName;
            } catch (PackageManager.NameNotFoundException ignored) {}
        }

        boolean deviceOwner = OptionalApps.isDeviceOwner(context);
        JSONObject result = new JSONObject();
        put(result, "filterPackage", NetworkPrivacyState.DNS_FILTER_PACKAGE);
        put(result, "versionName", versionName == null ? JSONObject.NULL : versionName);
        put(result, "installed", installed);
        put(result, "enabled", enabled);
        put(result, "vpnActive", vpnActive);
        put(result, "filterActive", filterActive);
        put(result, "alwaysOn", alwaysOn);
        // Android can redact secure VPN settings from a companion app.
        put(result, "alwaysOnKnown", NetworkPrivacyState.isAlwaysOnKnown(alwaysOnPackage, deviceOwner));
        put(result, "lockdown", alwaysOn && isVpnLockdownEnabled(context));
        put(result, "privateDnsMode", privateDnsMode);
        put(result, "privateDnsHost", privateDnsHost == null ? JSONObject.NULL : privateDnsHost);
        put(result, "privateDnsMayBypassFilter",
            NetworkPrivacyState.privateDnsMayBypassFilter(filterActive, privateDnsMode));
        put(result, "canManageAlwaysOn",
            NetworkPrivacyState.canManageAlwaysOn(Build.VERSION.SDK_INT, deviceOwner));
        DevicePolicyManager policy = dpm(context);
        put(result, "arborXrManaged",
            policy != null && policy.isDeviceOwnerApp(NotificationBlockPolicy.ARBORXR_DPC_PACKAGE));
        return result;
    }

    /** No lockdown: a resolver or blocklist mistake must not strand a TV offline; an MDM can add it. */
    static JSONObject applyAlwaysOn(Context context, boolean enabled) throws PackageManager.NameNotFoundException {
        DevicePolicyManager policy = dpm(context);
        ComponentName admin = OpenPanelDeviceAdminReceiver.getComponentName(context);
        policy.setAlwaysOnVpnPackage(admin, enabled ? NetworkPrivacyState.DNS_FILTER_PACKAGE : null, false);
        return read(context);
    }

    static void setAlwaysOn(Context context, boolean enabled) throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !OptionalApps.isDeviceOwner(context)) throw new SecurityException("Device Owner required");
        if (enabled && OptionalApps.findApplication(context, NetworkPrivacyState.DNS_FILTER_PACKAGE) == null) throw new IllegalStateException("personalDNSfilter is not installed");
        applyAlwaysOn(context, enabled);
    }
}
