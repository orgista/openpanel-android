package com.orgista.openpanel;

import android.Manifest;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Reversible debloating of reviewed optional apps and the notification policy for native Admin
 * and onboarding screens. Callers own the admin gate.
 */
final class OptionalApps {
    private static final String LOG_TAG = "OpenPanel";
    private static final String ARBORXR_DPC = NotificationBlockPolicy.ARBORXR_DPC_PACKAGE;
    static final String PREFS = NotificationBlockPolicy.PREFS;
    static final String PREF_MANAGE_NOTIFICATIONS = NotificationBlockPolicy.PREF_ENABLED;
    static final String PREF_HIDDEN_PACKAGES = "hidden_packages";
    static final String PREF_NOTIFICATION_PACKAGES = "notification_packages";

    private OptionalApps() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static DevicePolicyManager dpm(Context context) {
        return (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    static boolean isDeviceOwner(Context context) {
        DevicePolicyManager policy = dpm(context);
        return policy != null && policy.isDeviceOwnerApp(context.getPackageName());
    }

    static Set<String> readTracked(Context context, String key) {
        return new HashSet<>(prefs(context).getStringSet(key, Collections.emptySet()));
    }

    static void writeTracked(Context context, String key, Set<String> packages) {
        prefs(context).edit().putStringSet(key, new HashSet<>(packages)).apply();
    }

    static ApplicationInfo findApplication(Context context, String packageName) {
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(
                packageName,
                PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_UNINSTALLED_PACKAGES
            );
            return (info.flags & ApplicationInfo.FLAG_INSTALLED) != 0 ? info : null;
        } catch (PackageManager.NameNotFoundException ignored) {
            return null;
        }
    }

    static boolean isPackageHidden(Context context, String packageName) {
        DevicePolicyManager policy = dpm(context);
        if (policy == null || !isDeviceOwner(context)) return false;
        try {
            return policy.isApplicationHidden(
                OpenPanelDeviceAdminReceiver.getComponentName(context), packageName);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static boolean isSystemApplication(ApplicationInfo info) {
        return info != null && (info.flags
            & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    static JSONObject appJson(Context context, DebloatCatalog.Rule rule, Set<String> tracked) {
        PackageManager packageManager = context.getPackageManager();
        ApplicationInfo info = findApplication(context, rule.packageName);
        if (info == null) return null;

        boolean hidden = isPackageHidden(context, rule.packageName);
        boolean managedByOpenPanel = tracked.contains(rule.packageName);
        JSONObject app = new JSONObject();
        put(app, "packageName", rule.packageName);
        put(app, "label", rule.label);
        put(app, "installedLabel", packageManager.getApplicationLabel(info).toString());
        put(app, "category", rule.category);
        put(app, "reason", rule.reason);
        put(app, "profile", rule.profile);
        put(app, "isSystem", isSystemApplication(info));
        put(app, "enabled", info.enabled);
        put(app, "hidden", hidden);
        put(app, "managedByOpenPanel", managedByOpenPanel);
        put(app, "canUninstall", !isSystemApplication(info));
        put(app, "status", hidden
            ? "hidden"
            : (!info.enabled ? "disabled-externally" : "active"));
        return app;
    }

    static JSONArray installed(Context context) {
        Set<String> tracked = readTracked(context, PREF_HIDDEN_PACKAGES);
        JSONArray apps = new JSONArray();
        for (DebloatCatalog.Rule rule : DebloatCatalog.rulesFor(
                Build.MANUFACTURER, Build.BRAND)) {
            JSONObject app = appJson(context, rule, tracked);
            if (app != null) apps.put(app);
        }
        return apps;
    }

    static JSONObject capabilityResult(Context context, boolean available, String message) {
        JSONObject result = new JSONObject();
        put(result, "available", available);
        put(result, "deviceOwner", isDeviceOwner(context));
        DevicePolicyManager policy = dpm(context);
        put(result, "arborXrManaged", policy != null && policy.isDeviceOwnerApp(ARBORXR_DPC));
        put(result, "message", message);
        return result;
    }

    /** The package currently providing the on-screen keyboard/IME, if any. */
    private static String activeInputMethodPackage(Context context) {
        String ime = Settings.Secure.getString(
            context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (ime == null) return null;
        int slash = ime.indexOf('/');
        return slash >= 0 ? ime.substring(0, slash) : ime;
    }

    static boolean setHidden(Context context, String packageName, boolean hidden, Set<String> tracked) {
        if (DebloatCatalog.isProtectedPackage(packageName)) return false;
        // M6: only enforced for hides — restoring (hidden=false) a package that
        // happens to now be the live Home/IME is still safe and desired.
        // isNotificationPolicyProtected() already treats the resolved Home as
        // protected; mirror that here so both guards agree.
        if (hidden && packageName != null
                && (packageName.equals(DeviceAccess.resolvedHomePackage(context))
                    || packageName.equals(activeInputMethodPackage(context)))) {
            Log.w(LOG_TAG, "Refusing to hide " + packageName
                + " — it currently resolves Home or is the active input method");
            return false;
        }
        DebloatCatalog.Rule rule = DebloatCatalog.findRule(
            packageName, Build.MANUFACTURER, Build.BRAND);
        if (rule == null || findApplication(context, packageName) == null) return false;
        DevicePolicyManager policy = dpm(context);
        if (policy == null || !isDeviceOwner(context)) return false;
        try {
            boolean changed = policy.setApplicationHidden(
                OpenPanelDeviceAdminReceiver.getComponentName(context), packageName, hidden);
            if (changed || isPackageHidden(context, packageName) == hidden) {
                if (hidden) tracked.add(packageName);
                else tracked.remove(packageName);
                return true;
            }
        } catch (RuntimeException error) {
            Log.w(LOG_TAG, "Could not change package visibility for " + packageName, error);
        }
        return false;
    }

    static JSONObject applyRecommended(Context context, boolean manageNotifications) {
        Set<String> tracked = readTracked(context, PREF_HIDDEN_PACKAGES);
        int changed = 0;
        int skipped = 0;
        for (DebloatCatalog.Rule rule : DebloatCatalog.rulesFor(
                Build.MANUFACTURER, Build.BRAND)) {
            ApplicationInfo info = findApplication(context, rule.packageName);
            if (info == null || DebloatCatalog.isProtectedPackage(rule.packageName)) continue;
            if (isPackageHidden(context, rule.packageName)) {
                skipped++;
                continue;
            }
            if (setHidden(context, rule.packageName, true, tracked)) changed++;
            else skipped++;
        }
        writeTracked(context, PREF_HIDDEN_PACKAGES, tracked);
        JSONObject notificationResult = applyNotificationPolicy(context, manageNotifications);
        JSONObject result = capabilityResult(context, true,
            "Recommended apps were hidden reversibly.");
        put(result, "changed", changed);
        put(result, "skipped", skipped);
        put(result, "apps", installed(context));
        put(result, "notifications", notificationResult);
        return result;
    }

    static JSONObject restoreAll(Context context) {
        Set<String> tracked = readTracked(context, PREF_HIDDEN_PACKAGES);
        Set<String> remaining = new HashSet<>(tracked);
        int restored = 0;
        for (String packageName : new HashSet<>(tracked)) {
            if (setHidden(context, packageName, false, remaining)) restored++;
        }
        writeTracked(context, PREF_HIDDEN_PACKAGES, remaining);
        JSONObject result = capabilityResult(context, true,
            "Apps hidden by OpenPanel were restored.");
        put(result, "restored", restored);
        put(result, "remaining", remaining.size());
        put(result, "apps", installed(context));
        return result;
    }

    static boolean isNotificationPolicyProtected(Context context, String packageName) {
        if (packageName == null
                || packageName.equals(context.getPackageName())
                || packageName.equals(DeviceAccess.resolvedHomePackage(context))
                || DebloatCatalog.isProtectedPackage(packageName)) {
            return true;
        }
        ApplicationInfo info = findApplication(context, packageName);
        if (info == null) return true;
        // System apps can provide setup, documents, networking, telephony, and
        // other critical surfaces whose notifications are operational rather
        // than promotional. Only the reviewed consumer catalog is eligible
        // when such an app happens to be preinstalled as a system package.
        return isSystemApplication(info) && DebloatCatalog.findRule(
            packageName, Build.MANUFACTURER, Build.BRAND) == null;
    }

    private static boolean requestsPostNotifications(Context context, String packageName) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(
                packageName, PackageManager.GET_PERMISSIONS);
            if (info.requestedPermissions == null) return false;
            for (String permission : info.requestedPermissions) {
                if (Manifest.permission.POST_NOTIFICATIONS.equals(permission)) return true;
            }
        } catch (PackageManager.NameNotFoundException ignored) {}
        return false;
    }

    static JSONObject applyNotificationPolicy(Context context, boolean enabled) {
        NotificationBlockPolicy.setEnabled(context, enabled);
        boolean notificationAccess = DeviceAccess.isNotificationListenerEnabled(context);
        if (enabled && notificationAccess) {
            OpenPanelNotificationListenerService.applyNow();
        }
        JSONObject result = capabilityResult(context, notificationAccess,
            enabled
                ? (notificationAccess
                    ? "Nonessential notifications are blocked."
                    : "Grant Notification Access to block nonessential notifications on this device.")
                : "OpenPanel notification blocking is off.");
        put(result, "enabled", enabled);
        put(result, "notificationAccess", notificationAccess);
        if (!isDeviceOwner(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            put(result, "changed", 0);
            put(result, "remaining", readTracked(context, PREF_NOTIFICATION_PACKAGES).size());
            return result;
        }

        DevicePolicyManager policy = dpm(context);
        PackageManager packageManager = context.getPackageManager();
        ComponentName admin = OpenPanelDeviceAdminReceiver.getComponentName(context);
        Set<String> tracked = readTracked(context, PREF_NOTIFICATION_PACKAGES);
        int changed = 0;

        if (enabled) {
            // A policy update, launcher change, or OEM update can make a
            // previously managed package protected. Restore it before applying
            // the current policy so tracked permissions never get stranded.
            for (String packageName : new HashSet<>(tracked)) {
                if (findApplication(context, packageName) == null) {
                    tracked.remove(packageName);
                    continue;
                }
                if (!isNotificationPolicyProtected(context, packageName)) continue;
                try {
                    if (policy.setPermissionGrantState(admin, packageName,
                            Manifest.permission.POST_NOTIFICATIONS,
                            DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)) {
                        tracked.remove(packageName);
                        changed++;
                    }
                } catch (RuntimeException error) {
                    Log.w(LOG_TAG, "Could not restore protected notifications for "
                        + packageName, error);
                }
            }
            for (ApplicationInfo info : packageManager.getInstalledApplications(
                    PackageManager.MATCH_DISABLED_COMPONENTS)) {
                String packageName = info.packageName;
                if (isNotificationPolicyProtected(context, packageName)
                        || !requestsPostNotifications(context, packageName)) continue;
                try {
                    if (packageManager.checkPermission(Manifest.permission.POST_NOTIFICATIONS,
                            packageName) != PackageManager.PERMISSION_GRANTED) continue;
                    if (policy.setPermissionGrantState(admin, packageName,
                            Manifest.permission.POST_NOTIFICATIONS,
                            DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED)) {
                        tracked.add(packageName);
                        changed++;
                    }
                } catch (RuntimeException error) {
                    Log.w(LOG_TAG, "Could not suppress notifications for " + packageName, error);
                }
            }
        } else {
            for (String packageName : new HashSet<>(tracked)) {
                if (findApplication(context, packageName) == null) {
                    tracked.remove(packageName);
                    continue;
                }
                try {
                    if (policy.setPermissionGrantState(admin, packageName,
                            Manifest.permission.POST_NOTIFICATIONS,
                            DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)) {
                        tracked.remove(packageName);
                        changed++;
                    }
                } catch (RuntimeException error) {
                    Log.w(LOG_TAG, "Could not restore notifications for " + packageName, error);
                }
            }
        }

        writeTracked(context, PREF_NOTIFICATION_PACKAGES, tracked);
        put(result, "available", true);
        put(result, "message", enabled
            ? "Notifications were disabled for eligible apps."
            : "Notification grants changed by OpenPanel were restored.");
        put(result, "changed", changed);
        put(result, "remaining", tracked.size());
        return result;
    }

    // ---- Native Admin / onboarding entry points ----

    static void optimize(Context context, boolean manageNotifications) {
        if (!isDeviceOwner(context)) throw new SecurityException("Device Owner required");
        prefs(context).edit().putBoolean(PREF_MANAGE_NOTIFICATIONS, manageNotifications).apply();
        applyRecommended(context, manageNotifications);
    }

    static void restore(Context context) {
        if (!isDeviceOwner(context)) throw new SecurityException("Device Owner required");
        restoreAll(context);
    }

    static void setOptionalApp(Context context, String packageName, boolean hidden) {
        if (!isDeviceOwner(context) || packageName == null
                || DebloatCatalog.findRule(packageName, Build.MANUFACTURER, Build.BRAND) == null
                || DebloatCatalog.isProtectedPackage(packageName)) {
            throw new SecurityException("Package is not in the reviewed device policy");
        }
        Set<String> tracked = readTracked(context, PREF_HIDDEN_PACKAGES);
        if (!setHidden(context, packageName, hidden, tracked)) throw new IllegalStateException("App action unavailable");
        writeTracked(context, PREF_HIDDEN_PACKAGES, tracked);
    }

    static void setNotifications(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(PREF_MANAGE_NOTIFICATIONS, enabled).apply();
        applyNotificationPolicy(context, enabled);
    }

    static void uninstall(Activity activity, String packageName) {
        DebloatCatalog.Rule rule = DebloatCatalog.findRule(packageName, Build.MANUFACTURER, Build.BRAND);
        ApplicationInfo info = packageName == null ? null : findApplication(activity, packageName);
        if (rule == null || info == null || DebloatCatalog.isProtectedPackage(packageName) || isSystemApplication(info)) {
            throw new SecurityException("Only reviewed non-system optional apps may be uninstalled");
        }
        Set<String> tracked = readTracked(activity, PREF_HIDDEN_PACKAGES);
        if (tracked.contains(packageName) && isDeviceOwner(activity)) {
            setHidden(activity, packageName, false, tracked);
            writeTracked(activity, PREF_HIDDEN_PACKAGES, tracked);
        }
        DeviceGrants.unpinIfPinned(activity);
        activity.startActivity(new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + packageName)));
    }

    static void put(JSONObject target, String key, Object value) {
        try {
            target.put(key, value);
        } catch (JSONException impossible) {
            // Only non-finite doubles or a null key throw; callers pass neither.
            throw new IllegalArgumentException(impossible);
        }
    }
}
