package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.os.SystemClock;
import com.orgista.openpanel.OpenPanelDeviceAdminReceiver;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class NativeOnboardingCleanupTest {
    @SuppressWarnings("deprecation")
    @Test
    public void releaseEmulatorDeviceOwnerForUninstall() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.orgista.openpanel.debug", context.getPackageName());
        assertEquals("1", UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                .executeShellCommand("getprop ro.kernel.qemu").trim());
        DevicePolicyManager policy = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        if (policy.isDeviceOwnerApp(context.getPackageName())) policy.clearDeviceOwnerApp(context.getPackageName());
        assertFalse(policy.isDeviceOwnerApp(context.getPackageName()));
        android.content.ComponentName admin = OpenPanelDeviceAdminReceiver.getComponentName(context);
        if (policy.isAdminActive(admin)) policy.removeActiveAdmin(admin);
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        while (policy.isAdminActive(admin) && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50);
        assertFalse("Device admin must be removed before uninstall", policy.isAdminActive(admin));
    }
}
