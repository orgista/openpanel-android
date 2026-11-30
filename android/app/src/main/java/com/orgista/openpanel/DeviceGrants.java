package com.orgista.openpanel;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Permission grants, system/network settings, Home launcher choice, Device Owner removal and
 * settings export for native screens. Callers own the admin gate.
 */
final class DeviceGrants {
    private static final String LOG_TAG = "OpenPanel";

    private DeviceGrants() {}

    static int lockTaskState(Context context) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        return am != null ? am.getLockTaskModeState() : ActivityManager.LOCK_TASK_MODE_NONE;
    }

    static String lockTaskModeName(int state) {
        if (state == ActivityManager.LOCK_TASK_MODE_LOCKED) return "locked";
        if (state == ActivityManager.LOCK_TASK_MODE_PINNED) return "pinned";
        return "none";
    }

    /**
     * MainActivity auto-pins (plain screen pinning) whenever it's the foreground screen. Plain
     * pinning blocks switching to any other task, so anything that deliberately leaves
     * OpenPanel's task must unpin first; MainActivity re-pins when it regains focus. Locked mode
     * is left alone: Android already permits switching among allowlisted packages.
     */
    static void unpinIfPinned(Activity activity) {
        if (lockTaskState(activity) == ActivityManager.LOCK_TASK_MODE_PINNED) {
            try { activity.stopLockTask(); } catch (Exception ignored) {}
        }
    }

    static void setOpenPanelHomeEnabled(Context context, boolean enabled) {
        context.getPackageManager().setComponentEnabledSetting(
            new ComponentName(context.getPackageName(), DeviceAccess.HOME_ALIAS_CLASS),
            enabled
                ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        );
    }

    static void launchLauncherSettings(Activity activity) {
        // Exit Kiosk disables the HOME alias. Re-enable it before presenting
        // the chooser so an operator can deliberately select OpenPanel again.
        setOpenPanelHomeEnabled(activity, true);
        if (KioskLock.claimHome(activity)) return;
        Intent intent = new Intent(Settings.ACTION_HOME_SETTINGS);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        unpinIfPinned(activity);
        try {
            activity.startActivity(intent);
        } catch (Exception e) {
            // Some OEM builds lack the Home settings screen — fall back to Settings.
            activity.startActivity(new Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    static void openSystemSettings(Activity activity) {
        Intent intent = new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Log.i(LOG_TAG, "Full Android settings requested lockTask=" + lockTaskModeName(lockTaskState(activity)));
        unpinIfPinned(activity);
        activity.startActivity(intent);
        Log.i(LOG_TAG, "Full Android settings launch accepted");
    }

    static void grant(Activity activity, String key) {
        Uri uri = Uri.parse("package:" + activity.getPackageName());
        Intent intent;
        switch (key) {
            case "launcher":
                launchLauncherSettings(activity);
                return;
            case "admin":
                intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, OpenPanelDeviceAdminReceiver.getComponentName(activity));
                break;
            case "accessibility": intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS); break;
            case "notifications": intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS); break;
            case "overlay": intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri); break;
            case "usage": intent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS); break;
            case "write": intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, uri); break;
            case "battery": intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri); break;
            case "wifi":
            case "bluetooth":
                String[] permissions = key.equals("bluetooth") && Build.VERSION.SDK_INT >= 31
                    ? new String[] { Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN }
                    : new String[] { Manifest.permission.ACCESS_FINE_LOCATION };
                unpinIfPinned(activity);
                activity.requestPermissions(permissions, 9403);
                return;
            default: throw new IllegalArgumentException("Unknown permission");
        }
        unpinIfPinned(activity);
        try {
            activity.startActivity(intent);
        } catch (android.content.ActivityNotFoundException error) {
            activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    static boolean isNetworkSettingsAction(String action) {
        return Settings.ACTION_VPN_SETTINGS.equals(action) || Settings.ACTION_WIRELESS_SETTINGS.equals(action);
    }

    static void openNetworkSettings(Activity activity, String action) {
        if (!isNetworkSettingsAction(action)) {
            throw new IllegalArgumentException("Unknown network settings");
        }
        unpinIfPinned(activity);
        activity.startActivity(new Intent(action));
    }

    /** Native Admin entry point: the checks nativeClearDeviceOwner made, then the shared removal. */
    static void clearDeviceOwner(Activity activity) throws Exception {
        if (!OptionalApps.isDeviceOwner(activity)) throw new SecurityException("Device Owner required");
        KioskState.setEnabled(activity, false);
        removeDeviceOwner(activity);
    }

    static void removeDeviceOwner(Activity activity) throws Exception {
        DevicePolicyManager dpm = (DevicePolicyManager) activity.getSystemService(Context.DEVICE_POLICY_SERVICE);
        String pkg = activity.getPackageName();
        KioskLock.markLockdownStale();
        ComponentName adminName = OpenPanelDeviceAdminReceiver.getComponentName(activity);
        try { dpm.setStatusBarDisabled(adminName, false); } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try { dpm.setLockTaskFeatures(adminName,
                    DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS); } catch (Exception ignored) {}
        }
        try { dpm.setLockTaskPackages(adminName, new String[0]); } catch (Exception ignored) {}
        if (lockTaskState(activity) != ActivityManager.LOCK_TASK_MODE_NONE) {
            try { activity.stopLockTask(); } catch (Exception ignored) {}
        }
        KioskLock.releaseHome(activity);
        dpm.clearDeviceOwnerApp(pkg);
    }

    static void exportSettings(Context context, String contents) throws IOException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw new IOException("Downloads requires Android 10 or later");
        ContentResolver resolver = context.getContentResolver();
        Uri uri = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, "openpanel-managed.json");
            values.put(MediaStore.Downloads.MIME_TYPE, "application/json");
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("Downloads unavailable");
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) throw new IOException("Downloads unavailable");
                out.write(contents.getBytes(StandardCharsets.UTF_8));
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(uri, ready, null, null) != 1) throw new IOException("Could not finish download");
        } catch (IOException | RuntimeException error) {
            if (uri != null) {
                try { resolver.delete(uri, null, null); }
                catch (RuntimeException cleanupError) { Log.w(LOG_TAG, "Could not remove unfinished export", cleanupError); }
            }
            throw error;
        }
    }
}
