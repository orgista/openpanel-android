package com.orgista.openpanel;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.UiModeManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static com.orgista.openpanel.OptionalApps.put;

/**
 * Standalone kiosk start/stop for native Admin. Callers own the admin gate.
 */
final class KioskController {
    private static final String LOG_TAG = "OpenPanel";
    private static final long KIOSK_START_POLL_MS = 500L;
    /**
     * Without Device Owner, startLockTask() shows Android's "App is pinned"
     * prompt and lock task only starts after Got it. OpenPanel can't see the
     * prompt or its answer (its window keeps focus), so it waits long enough
     * for an adult to read it: 60 seconds.
     */
    private static final int KIOSK_START_MAX_POLLS = 120;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private KioskController() {}

    private static DevicePolicyManager dpm(Context context) {
        return (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    static boolean isTelevisionDevice(Context context) {
        PackageManager pm = context.getPackageManager();
        int uiModeType = ((UiModeManager) context
                .getSystemService(Context.UI_MODE_SERVICE)).getCurrentModeType();
        return uiModeType == Configuration.UI_MODE_TYPE_TELEVISION
            || pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }

    static boolean isDefaultLauncher(Context context) {
        return LauncherState.isDefaultLauncher(context.getPackageName(), DeviceAccess.resolvedHomePackage(context));
    }

    static ComponentName findSystemHomeComponent(Context context) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        return SystemHomeSelection.selectSystemHomeComponent(
            context.getPackageManager().queryIntentActivities(home, 0), context.getPackageName());
    }

    /**
     * The literal recovery instruction for a non-Device-Owner Google TV where OpenPanel cannot
     * become the HOME resolver by itself. Shared between the kiosk rejection and the Admin
     * Panel's "Set OpenPanel as Home launcher" row so the two say exactly the same thing.
     */
    static String nonDoTvHomeRecoveryMessage(Context context) {
        ComponentName currentHome = findSystemHomeComponent(context);
        String recoveryPackage = currentHome != null
            ? currentHome.getPackageName() : "<the device's current launcher>";
        return "OpenPanel can't become this TV's Home launcher on its own without Device Owner. "
            + "Run \"adb shell pm disable-user --user 0 " + recoveryPackage
            + "\" from a computer on the same network, then reopen Admin Panel and try again.";
    }

    static void enable(Activity activity, List<String> extra, Consumer<JSONObject> success,
            BiConsumer<String, String> reject) {
        if (!KioskState.MODE_STANDALONE.equals(KioskState.getMode(activity))) {
            reject.accept("OpenPanel only starts its own kiosk lock in standalone mode", "WRONG_MODE");
            return;
        }
        final DevicePolicyManager dpm = dpm(activity);
        final String pkg = activity.getPackageName();
        final boolean deviceOwner = dpm != null && dpm.isDeviceOwnerApp(pkg);
        final boolean fireDevice = LandscapeOrientationLock.isFireDevice(
            Build.MANUFACTURER, Build.BRAND);
        if (!deviceOwner && !fireDevice && isTelevisionDevice(activity) && !isDefaultLauncher(activity)) {
            reject.accept(nonDoTvHomeRecoveryMessage(activity), "NO_SAFE_LAUNCHER");
            return;
        }
        if (KioskState.shouldUseFireRedirectKiosk(deviceOwner, fireDevice)) {
            DeviceGrants.setOpenPanelHomeEnabled(activity, true);
            if (!DeviceAccess.isAccessibilityServiceEnabled(activity)) {
                KioskState.setEnabled(activity, false);
                reject.accept(
                    "Enable OpenPanel's accessibility service before starting the Fire kiosk.",
                    "FIRE_KIOSK_NEEDS_ACCESSIBILITY"
                );
                return;
            }
            KioskState.setEnabled(activity, true);
            JSONObject result = new JSONObject();
            put(result, "status", LauncherState.MODE_FIRE_REDIRECT);
            put(result, "deviceOwner", false);
            put(result, "allowlisted", false);
            success.accept(result);
            return;
        }
        DeviceGrants.setOpenPanelHomeEnabled(activity, true);

        // As Device Owner, allowlist OpenPanel + the caller-supplied apps and hide
        // the status bar/notifications so startLockTask() below enters the strong,
        // silent LOCKED kiosk (like Fully) and launched apps stay inside it.
        // Otherwise startLockTask() falls back to user-confirmed screen pinning.
        final boolean strongLock = KioskLock.applyDeviceOwnerLockdown(activity, extra);
        if (deviceOwner && !strongLock) {
            Log.w(LOG_TAG, "Device-owner lockdown failed; kiosk will be screen-pinning only");
        }

        // Recorded as on only once lock task is active (waitForStart), so a
        // pinning prompt confirmed late or declined can't leave the saved state
        // disagreeing with Android's.
        activity.runOnUiThread(() -> {
            try {
                activity.startLockTask();
                waitForStart(activity, success, reject, deviceOwner, strongLock, 0);
            } catch (Exception e) {
                KioskState.setEnabled(activity, false);
                restoreStatusBarIfLockdownApplied(activity, deviceOwner, strongLock);
                reject.accept("Could not enter kiosk lock: " + e.getMessage(), "LOCK_FAILED");
            }
        });
    }

    /**
     * C3: applyDeviceOwnerLockdown() hides the status bar before startLockTask() runs. If lock
     * task never actually starts, nothing else restores it, so undo that one side effect.
     */
    private static void restoreStatusBarIfLockdownApplied(Context context, boolean deviceOwner, boolean lockdownApplied) {
        if (!deviceOwner || !lockdownApplied) return;
        KioskLock.markLockdownStale();
        DevicePolicyManager policy = dpm(context);
        if (policy == null) return;
        try {
            policy.setStatusBarDisabled(
                OpenPanelDeviceAdminReceiver.getComponentName(context), false);
        } catch (Exception error) {
            Log.w(LOG_TAG, "Could not restore status bar after a failed kiosk lock", error);
        }
    }

    private static void waitForStart(Activity activity, Consumer<JSONObject> success, BiConsumer<String, String> reject,
            boolean deviceOwner, boolean allowlisted, int polls) {
        int state = DeviceGrants.lockTaskState(activity);
        if (KioskState.isLockTaskActive(state)) {
            KioskState.setEnabled(activity, true);
            JSONObject ret = new JSONObject();
            put(ret, "status", DeviceGrants.lockTaskModeName(state));
            put(ret, "deviceOwner", deviceOwner);
            put(ret, "allowlisted", allowlisted);
            success.accept(ret);
            return;
        }
        if (polls >= KIOSK_START_MAX_POLLS) {
            KioskState.setEnabled(activity, false);
            restoreStatusBarIfLockdownApplied(activity, deviceOwner, allowlisted);
            reject.accept(
                "Android's pinning prompt wasn't confirmed. Tap Lock again and choose Got it.",
                "LOCK_NOT_ACTIVE");
            return;
        }
        MAIN.postDelayed(
            () -> waitForStart(activity, success, reject, deviceOwner, allowlisted, polls + 1),
            KIOSK_START_POLL_MS);
    }

    static void disable(Activity activity, Runnable success, BiConsumer<String, String> reject) {
        KioskState.setEnabled(activity, false);
        // Restore the status bar / notification shade that enable() hid as Device
        // Owner, so exiting the kiosk returns a normal, usable device.
        KioskLock.releaseStatusBar(activity);
        activity.runOnUiThread(() -> {
            try {
                if (DeviceGrants.lockTaskState(activity) != ActivityManager.LOCK_TASK_MODE_NONE) {
                    activity.stopLockTask();
                }
                success.run();
            } catch (Exception e) {
                reject.accept("Could not exit kiosk lock: " + e.getMessage(), "UNLOCK_FAILED");
            }
        });
    }

    /**
     * Record the effective management mode. In companion mode, turn the standalone kiosk off
     * and leave lock task. Returns the mode.
     */
    static String applyManagementMode(Activity activity, String requestedMode) {
        boolean fireDevice = LandscapeOrientationLock.isFireDevice(Build.MANUFACTURER, Build.BRAND);
        String mode = KioskState.normalizeModeForDevice(requestedMode, fireDevice);
        boolean wasEnabled = KioskState.isEnabled(activity);
        KioskState.setMode(activity, mode);
        if (KioskState.MODE_STANDALONE.equals(mode)) recordVerifierSetIfPresent(activity);
        if (KioskState.MODE_COMPANION.equals(mode)) {
            KioskState.setEnabled(activity, false);
            if (wasEnabled) {
                activity.runOnUiThread(() -> {
                    try {
                        if (DeviceGrants.lockTaskState(activity) != ActivityManager.LOCK_TASK_MODE_NONE) {
                            activity.stopLockTask();
                        }
                    } catch (Exception ignored) {}
                });
            }
        }
        return mode;
    }

    static void recordVerifierSetIfPresent(Context context) {
        android.content.SharedPreferences prefs = OptionalApps.prefs(context);
        String stored = prefs.getString("kiosk_admin_verifier", null);
        if (stored != null && !stored.isEmpty()) prefs.edit().putBoolean("kiosk_admin_verifier_set", true).apply();
    }
}
