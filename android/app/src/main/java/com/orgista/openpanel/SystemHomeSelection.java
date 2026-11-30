package com.orgista.openpanel;

import android.content.ComponentName;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;

import java.util.List;

/** Chooses the launcher Exit Kiosk hands HOME to; pure so it is unit-testable without PackageManager. */
final class SystemHomeSelection {
    private SystemHomeSelection() {}

    /**
     * Plain (package, class) pair, used instead of ComponentName inside the
     * pure selection/matching helpers below. android.content.ComponentName's
     * methods all throw "not mocked" under the plain JVM unit-test jar (no
     * Robolectric in this project — see other *Test.java files), so the
     * unit-testable core avoids calling any ComponentName method; only the
     * PackageManager-facing wrappers (findSystemHomeComponent,
     * findDisabledLauncherComponent) construct/read real ComponentName
     * objects, and those aren't exercised by unit tests.
     */
    static final class HomeCandidate {
        final String packageName;
        final String className;
        HomeCandidate(String packageName, String className) {
            this.packageName = packageName;
            this.className = className;
        }
    }

    /**
     * Pure selection logic over a candidate list, split out from
     * KioskController so it is unit-testable without PackageManager.
     *
     * Answers "does any non-fallback HOME resolver exist?" rather than
     * returning the first FLAG_SYSTEM candidate: iterates every candidate,
     * skips OpenPanel itself and anything looksLikeFallbackHomeClassName()
     * flags, then among what remains prefers a system candidate but accepts a
     * non-system one. Returns null only when every candidate is a fallback
     * (or the list is empty) — that is the one case Exit Kiosk should refuse.
     */
    static HomeCandidate selectSystemHomeCandidate(List<ResolveInfo> candidates, String selfPackage) {
        HomeCandidate systemCandidate = null;
        HomeCandidate nonSystemCandidate = null;

        for (ResolveInfo candidate : candidates) {
            if (candidate == null || candidate.activityInfo == null) continue;
            String packageName = candidate.activityInfo.packageName;
            if (selfPackage != null && selfPackage.equals(packageName)) continue;
            if ("com.android.settings".equals(packageName)) continue;

            String className = candidate.activityInfo.name;
            if (looksLikeFallbackHomeClassName(className)) continue;

            boolean isSystem = candidate.activityInfo.applicationInfo != null
                && (candidate.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            HomeCandidate resolved = new HomeCandidate(packageName, className);
            if (isSystem) {
                if (systemCandidate == null) systemCandidate = resolved;
            } else {
                if (nonSystemCandidate == null) nonSystemCandidate = resolved;
            }
        }

        if (systemCandidate != null) return systemCandidate;
        return nonSystemCandidate; // null when every candidate was a fallback
    }

    static ComponentName selectSystemHomeComponent(List<ResolveInfo> candidates, String selfPackage) {
        HomeCandidate selected = selectSystemHomeCandidate(candidates, selfPackage);
        return selected != null ? new ComponentName(selected.packageName, selected.className) : null;
    }

    /**
     * exitKioskToSystemHome() disables OpenPanel's HOME alias so Android falls
     * back to whatever other HOME resolver is enabled. On a non-Device-Owner TV
     * where the OEM launcher was disabled by hand to arm kiosk (this app cannot
     * re-enable it — no permission, see README "Google TV and Android TV"), the
     * only thing left to resolve HOME can be a minimal system "fallback" screen
     * that just shows black and never runs KioskBootReceiver on a reboot either.
     * Launching Home into that component stranded a real device on 2026-08-17
     * (see BRIEF.md).
     *
     * Tried and rejected: requiring the candidate to also answer
     * CATEGORY_LAUNCHER/CATEGORY_LEANBACK_LAUNCHER. That seemed like a generic
     * "is this a real launcher" signal, but on-device testing (TCL, Android 9)
     * showed the real OEM launcher (com.google.android.tvlauncher) does *not*
     * register itself under those categories either — a launcher lists other
     * apps under LEANBACK_LAUNCHER, it doesn't have to list itself. That check
     * would have refused Exit Kiosk even in the ordinary, safe case.
     *
     * What actually is OEM-independent: AOSP's TV framework and every fallback
     * implementation observed so far (TCL's own, and AOSP TV Settings' own) name
     * the component class literally "FallbackHome" — it is the documented AOSP
     * convention (frameworks/base ... FallbackHome), not a TCL-specific string.
     * Matching the short class name is therefore the accurate, still-generic
     * signal, not a package-name allowlist.
     */
    /**
     * ComponentName-accepting convenience wrapper. Only called from
     * PackageManager-facing code (real device); not used by unit tests
     * because ComponentName's getters throw under the plain unit-test jar.
     */
    static boolean looksLikeFallbackHomeComponent(ComponentName home) {
        if (home == null) return true; // nothing resolved at all — treat as unsafe
        return looksLikeFallbackHomeClassName(home.getClassName());
    }

    /**
     * Pure string form, safe to unit test without any Android framework
     * class. Matches a "FallbackHome" prefix on the class's simple name (not
     * just an exact match) so OEM variants like "FallbackHomeActivity" are
     * still caught per stage2-opus.md's hardening note. className may be a
     * short form (e.g. ".FallbackHome") or fully-qualified.
     */
    static boolean looksLikeFallbackHomeClassName(String className) {
        if (className == null) return true; // nothing resolved at all — treat as unsafe
        int lastDot = className.lastIndexOf('.');
        String simpleName = lastDot >= 0 ? className.substring(lastDot + 1) : className;
        return simpleName.startsWith("FallbackHome");
    }
}
