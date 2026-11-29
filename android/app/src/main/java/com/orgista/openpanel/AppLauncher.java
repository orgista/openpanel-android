package com.orgista.openpanel;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.admin.DevicePolicyManager;
import android.os.Build;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import java.util.Set;
import java.util.HashSet;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.util.Collections;

/** The external-app transition used by both launcher surfaces. */
final class AppLauncher {
    static final class AdminRequired extends RuntimeException {}
    static final class NotLaunchable extends RuntimeException {}

    static void launch(Activity activity, String pkg) {
        launch(activity, pkg, false);
    }

    static void launch(Activity activity, String pkg, boolean admin) {
        launch(activity, pkg, admin, null);
    }

    static void launchFromHome(Activity activity, String pkg, boolean motion) {
        ActivityOptions options = ActivityOptions.makeCustomAnimation(activity,
            motion ? R.anim.home_app_enter : 0, motion ? R.anim.home_app_exit : 0);
        launch(activity, pkg, false, options);
    }

    private static void launch(Activity activity, String pkg, boolean admin, ActivityOptions options) {
        Context context = activity.getApplicationContext();
        if (!BridgeAccessPolicy.mayLaunch(pkg, context.getPackageName(), kioskEscapePackages(context), admin)) throw new AdminRequired();
        Intent intent = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) throw new NotLaunchable();
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        int state = am == null ? ActivityManager.LOCK_TASK_MODE_NONE : am.getLockTaskModeState();
        Log.i("OpenPanel", "External launch requested package=" + pkg + " lockTask=" + mode(state));
        try {
            if (state == ActivityManager.LOCK_TASK_MODE_LOCKED) {
                KioskLock.applyDeviceOwnerLockdown(context, Collections.singletonList(pkg));
                DevicePolicyManager policy = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
                if (policy == null || !policy.isLockTaskPermitted(pkg)) throw new NotLaunchable();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    if (options == null) options = ActivityOptions.makeBasic();
                    options.setLockTaskEnabled(true);
                }
            }
            if (state == ActivityManager.LOCK_TASK_MODE_PINNED) {
                try { activity.stopLockTask(); } catch (Exception ignored) {}
            }
            activity.startActivity(intent, options == null ? null : options.toBundle());
            Log.i("OpenPanel", "External launch accepted package=" + pkg);
        } catch (RuntimeException error) {
            Log.e("OpenPanel", "External launch failed package=" + pkg, error);
            throw error;
        }
    }

    /** Packages that handle system settings, app installs, web browsing or Home. */
    @SuppressWarnings("deprecation")
    private static Set<String> kioskEscapePackages(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent[] probes = {
            new Intent(Settings.ACTION_SETTINGS),
            new Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(Uri.parse("content://openpanel/app.apk"), "application/vnd.android.package-archive"),
            new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"))
                .addCategory(Intent.CATEGORY_BROWSABLE),
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        };
        Set<String> packages = new HashSet<>();
        for (Intent probe : probes) {
            for (ResolveInfo info : pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)) {
                if (info.activityInfo != null) packages.add(info.activityInfo.packageName);
            }
        }
        return packages;
    }

    private static String mode(int state) {
        if (state == ActivityManager.LOCK_TASK_MODE_LOCKED) return "locked";
        if (state == ActivityManager.LOCK_TASK_MODE_PINNED) return "pinned";
        return "none";
    }
}
