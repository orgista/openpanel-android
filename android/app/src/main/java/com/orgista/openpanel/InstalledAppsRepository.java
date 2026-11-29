package com.orgista.openpanel;

import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Package metadata shared by the bridge and Compose; callers load it off the UI thread. */
final class InstalledAppsRepository {
    static final class App {
        final String packageName, label, installer;
        final ApplicationInfo applicationInfo;
        final boolean system, lockTaskPermitted;
        final long lastUpdateTime;

        App(String packageName, String label, String installer, ApplicationInfo info, boolean permitted, long lastUpdateTime) {
            this.lastUpdateTime = lastUpdateTime;
            this.packageName = packageName;
            this.label = label;
            this.installer = installer;
            this.applicationInfo = info;
            this.system = (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            this.lockTaskPermitted = permitted;
        }
    }

    static List<App> read(Context context) {
        PackageManager pm = context.getPackageManager();
        DevicePolicyManager policy = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        Set<String> seen = new HashSet<>();
        List<App> apps = new ArrayList<>();
        for (ResolveInfo activity : LaunchableAppCatalog.query(pm)) {
            String pkg = activity.activityInfo.packageName;
            if (pkg.equals(context.getPackageName()) || !LaunchableAppCatalog.isVisiblePackage(pkg) || !seen.add(pkg)) continue;
            try {
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                String installer;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    InstallSourceInfo source = pm.getInstallSourceInfo(pkg);
                    installer = source.getInstallingPackageName();
                    if (installer == null) installer = source.getInitiatingPackageName();
                } else {
                    installer = pm.getInstallerPackageName(pkg);
                }
                apps.add(new App(pkg, pm.getApplicationLabel(info).toString(), installer, info, permitted(policy, pkg), pm.getPackageInfo(pkg, 0).lastUpdateTime));
            } catch (Exception ignored) {
                // Packages can disappear while Android is updating the catalog.
            }
        }
        return apps;
    }

    static Drawable icon(PackageManager pm, ApplicationInfo info) {
        Drawable best = drawableForDensity(pm, info.packageName, info.icon);
        return best != null ? best : pm.getApplicationIcon(info);
    }

    /** Densest available variant of one drawable resource, or null. */
    static Drawable drawableForDensity(PackageManager pm, String pkg, int resId) {
        if (resId == 0 || pkg == null) return null;
        Resources res;
        try {
            res = pm.getResourcesForApplication(pkg);
        } catch (Exception ignored) {
            return null;
        }
        int[] ladder = {
            DisplayMetrics.DENSITY_XXXHIGH,
            DisplayMetrics.DENSITY_XXHIGH,
            DisplayMetrics.DENSITY_XHIGH,
        };
        for (int density : ladder) {
            try {
                Drawable candidate = res.getDrawableForDensity(resId, density, null);
                if (candidate != null) return candidate;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static boolean permitted(DevicePolicyManager policy, String pkg) {
        if (policy == null) return false;
        try {
            return policy.isLockTaskPermitted(pkg);
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
