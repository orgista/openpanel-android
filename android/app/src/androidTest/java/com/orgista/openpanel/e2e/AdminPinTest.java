package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AdminPinTest extends E2eTest {
    @Test
    public void wrongPinRefusedAndClosingSettingsEndsAdmin() {
        home();
        tap(OPEN_SETTINGS);
        tap("Admin");
        pin("0000");
        assertTrue("Wrong PIN must show an error", visible(TIMEOUT, By.textContains("Incorrect PIN")));
        assertFalse("Wrong PIN opened Admin", visible("Exit Admin", 500));
        pin("4523");
        require("Exit Admin");
        require("Time Limits");
        closeSettings();
        home();
        tap(OPEN_SETTINGS);
        assertFalse("Closing Settings retained admin", visible("Exit Admin", 500));
        tap("Admin");
        require("Enter Admin PIN");
        closeSettings();
        home();
    }
}
