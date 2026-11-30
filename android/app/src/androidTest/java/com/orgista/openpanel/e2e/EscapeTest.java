package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.UserManager;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.FixMethodOrder;
import org.junit.runners.MethodSorters;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class EscapeTest extends E2eTest {
    @Test
    public void a_systemKeysAndNotificationShadeCannotEscape() throws Exception {
        home();
        openAdmin();
        tap("General");
        scrollTo("Lock device into kiosk");
        tap("Lock device into kiosk");
        closeSettings();
        home();
        assertTrue("Device Owner lock task must be LOCKED", shell("dumpsys activity activities").contains("mLockTaskModeState=LOCKED"));
        device.pressBack();
        home();
        device.pressHome();
        home();
        device.pressRecentApps();
        home();
        device.swipe(device.getDisplayWidth() / 2, 0, device.getDisplayWidth() / 2,
                device.getDisplayHeight() * 3 / 4, 40);
        home();
        assertTrue("Notification shade took focus", shell("dumpsys window").lines()
                .noneMatch(line -> line.contains("mCurrentFocus=") && line.contains("NotificationShade")));
    }

    @Test
    public void b_dateAndTimeCannotBeChanged() throws Exception {
        home();
        UserManager users = (UserManager) InstrumentationRegistry.getInstrumentation().getTargetContext()
            .getSystemService(Context.USER_SERVICE);
        assertTrue("Date & time settings are not locked", users.hasUserRestriction(UserManager.DISALLOW_CONFIG_DATE_TIME));
        assertTrue("Automatic time is off", "1".equals(shell("settings get global auto_time").trim()));
    }
}
