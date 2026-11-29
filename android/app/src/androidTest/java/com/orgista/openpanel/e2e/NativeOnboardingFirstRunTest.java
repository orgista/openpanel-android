package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Until;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class NativeOnboardingFirstRunTest extends E2eTest {
    @Override
    @org.junit.Before
    public void requireOwnedEmulator() throws Exception {
        assertTrue("Emulator only", shell("getprop ro.kernel.qemu").trim().equals("1"));
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(PACKAGE.equals(context.getPackageName()));
        android.app.admin.DevicePolicyManager policy = (android.app.admin.DevicePolicyManager)
                context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE);
        assertTrue("Device Owner required", policy.isDeviceOwnerApp(PACKAGE));
        ownedEmulator = true;
        device.wakeUp();
        shell("wm dismiss-keyguard");
        shell("am start -W -n " + PACKAGE + "/com.orgista.openpanel.MainActivity");
    }

    @Override
    void capture(String name) throws Exception {
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext();
        java.io.File output = new java.io.File(context.getExternalFilesDir(null), "native-onboarding");
        assertTrue(output.isDirectory() || output.mkdirs());
        device.dumpWindowHierarchy(new java.io.File(output, name + ".xml"));
        assertTrue(device.takeScreenshot(new java.io.File(output, name + ".png")));
    }

    private void toggle(String label, boolean checked) {
        scrollTo(label);
        // The description sits on a child of the toggleable Switch node, which is disabled while busy.
        // visible() clears UiAutomation's node cache, which can hold the old checked state.
        assertTrue(visible(TIMEOUT, By.checkable(true).enabled(true).hasDescendant(By.desc(label))));
        tap(label);
        assertTrue("Toggle did not read back: " + label,
                visible(TIMEOUT, By.checkable(true).checked(checked).hasDescendant(By.desc(label))));
    }

    /** Back closes the keyboard only while it shows; otherwise it steps the wizard back. */
    private void hideKeyboard() throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 3_000;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")) {
                device.pressBack();
                device.waitForIdle();
                return;
            }
            android.os.SystemClock.sleep(100);
        }
    }

    private void requireContains(String text) {
        assertTrue("Missing setup step: " + text, device.wait(Until.hasObject(By.textContains(text)), TIMEOUT));
    }

    @Test
    public void wipedDeviceOwnerCompletesNativeFirstRun() throws Exception {
        require("OpenPanel setup");
        require("How is this device managed?");
        assertTrue("Startup cover still blocks setup", gone("Starting OpenPanel", TIMEOUT));
        capture("native-mode");
        tap("Standalone");
        require("Set a 4-digit PIN");
        capture("native-admin-enter");
        pin("4523");
        require("Re-enter to confirm");
        capture("native-admin-confirm");
        pin("4523");
        require("Recovery question");
        capture("native-recovery");
        assertTrue("Recovery answer missing", device.wait(Until.hasObject(By.clazz("android.widget.EditText")), TIMEOUT));
        device.findObject(By.clazz("android.widget.EditText")).click();
        device.waitForIdle();
        device.findObject(By.clazz("android.widget.EditText")).setText("openpanel");
        hideKeyboard();
        tap("Save PIN & continue");
        require("Kid PIN (optional)");
        capture("native-kid");
        tap("Skip for now");
        requireContains("Grant permissions");
        require("Kiosk admin");
        capture("native-permissions");
        toggle("Hide lock screen", true);
        toggle("Hide lock screen", false);
        scrollTo("Continue");
        tap("Continue");
        requireContains("Optimize this device");
        capture("native-health");
        toggle("Block app notifications", false);
        toggle("Block app notifications", true);
        scrollTo("Continue");
        tap("Continue");
        requireContains("Choose apps");
        capture("native-apps");
        java.util.regex.Pattern count = java.util.regex.Pattern.compile("Continue with [0-9]+ apps?");
        assertTrue(device.wait(Until.hasObject(By.text(count)), TIMEOUT));
        androidx.test.uiautomator.UiObject2 next = device.findObject(By.text(count));
        tap(next.getText());
        requireContains("Books & Audio");
        capture("native-library");
        scrollTo("Continue");
        tap("Continue");
        requireContains("Wi-Fi & YouTube");
        capture("native-optional");
        scrollTo("Finish setup");
        tap("Finish setup");
        assertTrue("Native setup did not close", gone("Set up standalone kiosk", TIMEOUT));
        require("Open settings");
        capture("native-finished");
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext();
        com.orgista.openpanel.PanelRuntime runtime = com.orgista.openpanel.PanelRuntime.get(context);
        com.orgista.openpanel.PanelState saved = runtime.getStore().getState().getValue();
        assertTrue("Beta onboarding flag missing", saved.getNativeUi().contains("onboarding"));
        assertEquals("standalone", saved.getValues().get("openpanel.appMode.v1"));
        assertEquals("1", saved.getValues().get("openpanel.standalone.onboarded.v1"));
        assertFalse(saved.getValues().containsKey("openpanel.standalone.onboarding.progress.v1"));
        org.json.JSONObject admin = new org.json.JSONObject(saved.getValues().get("openpanel.admin.v1"));
        assertEquals(32, admin.getString("salt").length());
        assertEquals(64, admin.getString("pinHash").length());
        assertEquals(64, admin.getString("answerHash").length());
        assertTrue(com.orgista.openpanel.NativePinCrypto.INSTANCE.matches(
                new com.orgista.openpanel.NativePinRecord(admin.getString("salt"), admin.getString("pinHash")), "4523"));
        assertEquals(admin.getString("pinHash"), runtime.readNative().getVerifier());
        assertTrue(new org.json.JSONObject(saved.getValues().get("openpanel.adminSettings.v1")).getBoolean("manageNotifications"));
        java.util.concurrent.CountDownLatch restarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<android.app.Activity> previous = new java.util.concurrent.atomic.AtomicReference<>();
        androidx.test.runner.lifecycle.ActivityLifecycleMonitor monitor = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance();
        androidx.test.runner.lifecycle.ActivityLifecycleCallback callback = (activity, stage) -> {
            if (activity instanceof com.orgista.openpanel.MainActivity && activity != previous.get()
                    && stage == androidx.test.runner.lifecycle.Stage.RESUMED) restarted.countDown();
        };
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            previous.set(monitor.getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).stream()
                    .filter(activity -> activity instanceof com.orgista.openpanel.MainActivity).findFirst().orElseThrow());
            monitor.addLifecycleCallback(callback);
            previous.get().recreate();
        });
        try { assertTrue("MainActivity did not recreate", restarted.await(15, java.util.concurrent.TimeUnit.SECONDS)); }
        finally { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> monitor.removeLifecycleCallback(callback)); }
        require("Open settings");
        assertTrue("Mode selection returned after restart", gone("How is this device managed?", 2_000));
        com.orgista.openpanel.PanelState reopened = com.orgista.openpanel.PanelRuntime.get(context).getStore().getState().getValue();
        assertEquals(saved.getValues().get("openpanel.admin.v1"), reopened.getValues().get("openpanel.admin.v1"));
        assertTrue(reopened.getNativeUi().containsAll(com.orgista.openpanel.NativeSurfacePolicy.INSTANCE.getBetaSurfaces()));
    }
}
