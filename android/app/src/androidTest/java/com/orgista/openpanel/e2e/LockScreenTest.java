package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;

import com.orgista.openpanel.PanelRuntime;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class LockScreenTest extends E2eTest {
    @Test
    public void wakeHonorsShowLockScreenPreference() throws Exception {
        home();
        sleepAndWake();
        require("Wake tablet");
        tap("Wake tablet");
        home();
        tap(OPEN_SETTINGS);
        tap("Appearance");
        scrollTo("Show lock screen");
        assertTrue("Guest can disable the lock screen", visible(0,
                By.checkable(true).enabled(false).hasDescendant(By.desc("Show lock screen"))));
        requireLockScreenPreference(true);
        closeSettings();
        openAdmin();
        if (visible("Sections", 0)) tap("Sections");
        tap("Appearance");
        scrollTo("Show lock screen");
        tap("Show lock screen");
        requireLockScreenPreference(false);
        closeSettings();
        sleepAndWake();
        home();
        assertFalse("Disabled lock screen appeared", visible("Wake tablet", 2_000));
        tap("Open settings");
        tap("Appearance");
        scrollTo("Show lock screen");
        tap("Show lock screen");
        requireLockScreenPreference(true);
        closeSettings();
        sleepAndWake();
        tap("Wake tablet");
        home();
    }

    private void requireLockScreenPreference(boolean enabled) throws Exception {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        PanelRuntime runtime = PanelRuntime.get(InstrumentationRegistry.getInstrumentation().getTargetContext());
        do {
            String saved = runtime.getStore().getState().getValue().getValues().get("openpanel.adminSettings.v1");
            boolean stored = saved != null && new org.json.JSONObject(saved).optBoolean("lockScreenEnabled", true) == enabled;
            boolean shown = visible(0, By.checkable(true).checked(enabled).hasDescendant(By.desc("Show lock screen")),
                    By.desc("Show lock screen").checkable(true).checked(enabled));
            if (stored && shown) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Lock screen preference did not become " + enabled);
    }
}
