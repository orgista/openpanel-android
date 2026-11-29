package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiObject2;
import com.orgista.openpanel.OpenPanelDeviceAdminReceiver;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ManagedConfigTest extends E2eTest {
    @Test
    public void managedNameAppliesAndClearingRestoresLocalName() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        DevicePolicyManager policy = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        ComponentName admin = OpenPanelDeviceAdminReceiver.getComponentName(context);
        Bundle original = policy.getApplicationRestrictions(admin, PACKAGE);
        SharedPreferences preferences = context.getSharedPreferences("openpanel.kiosk", Context.MODE_PRIVATE);
        Object localEnabled = preferences.getAll().get("volumeLimitEnabled");
        Object localPercent = preferences.getAll().get("volumeLimitPercent");
        String localName = null;
        try {
            policy.setApplicationRestrictions(admin, PACKAGE, new Bundle());
            home();
            openAdmin();
            tap("This Tablet");
            localName = tabletName().getText();
            setTabletName("Local E2E");
            closeSettings();
            require("Local E2E");
            Bundle restrictions = new Bundle();
            restrictions.putString("openpanel_config", "{\"version\":2,\"volumeCap\":10,\"tablet\":{\"name\":\"Managed E2E\"}}");
            policy.setApplicationRestrictions(admin, PACKAGE, restrictions);
            require("Managed E2E");
            awaitManagedVolume(preferences, 10);
            assertTrue("Local name still shown", gone("Local E2E", TIMEOUT));
            policy.setApplicationRestrictions(admin, PACKAGE, new Bundle());
            require("Local E2E");
            assertTrue("Managed name still shown", gone("Managed E2E", TIMEOUT));
            awaitManagedVolume(preferences, -1);
            assertEquals(localEnabled, preferences.getAll().get("volumeLimitEnabled"));
            assertEquals(localPercent, preferences.getAll().get("volumeLimitPercent"));
        } finally {
            try {
                if (localName != null) {
                    policy.setApplicationRestrictions(admin, PACKAGE, new Bundle());
                    require("Local E2E");
                    openAdmin();
                    tap("This Tablet");
                    setTabletName(localName);
                    closeSettings();
                }
            } finally {
                policy.setApplicationRestrictions(admin, PACKAGE, original);
            }
        }
    }

    private void awaitManagedVolume(SharedPreferences preferences, int percent) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (preferences.getInt("managedVolumeLimitPercent", -1) != percent
            && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
        assertEquals(percent, preferences.getInt("managedVolumeLimitPercent", -1));
        assertEquals(percent != -1, preferences.contains("managedVolumeLimitPercent"));
    }

    private UiObject2 tabletName() {
        UiObject2 field = NATIVE ? require("Tablet name")
            : require("Name").getParent().findObject(By.clazz("android.widget.EditText"));
        if (NATIVE) while (field != null && !"android.widget.EditText".equals(field.getClassName())) field = field.getParent();
        assertTrue("Tablet name field missing", field != null);
        return field;
    }

    /** The native field saves on Done, like the keyboard's Done key; the WebView field saves on input. */
    private void setTabletName(String name) {
        if (NATIVE) {
            tabletName().click();
            device.waitForIdle();
        }
        tabletName().setText(name);
        if (NATIVE) {
            device.pressEnter();
            device.waitForIdle();
            assertEquals(name, tabletName().getText());
        }
    }
}
