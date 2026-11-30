package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertTrue;


import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.uiautomator.By;

import java.util.regex.Pattern;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class FirstRunTest extends E2eTest {
    @Test
    public void standaloneOnboardingCreatesAdminAndOpensHome() throws Exception {
        if (NATIVE) {
            tap("Standalone");
        } else {
            assertTrue("Standalone mode did not become available", visible(60_000, By.clazz("android.widget.Button").textStartsWith("Standalone ")));
            tap(find(By.clazz("android.widget.Button").textStartsWith("Standalone ")).getText());
        }
        createPin();
        answerRecoveryQuestion();
        if (NATIVE) {
            tap("Save PIN & continue");
            require("Kid PIN (optional)");
            tap("Skip for now");
            require("Step 2 of 6 · Grant permissions");
        } else {
            advance("Save PIN & continue", "Step 1 of 6 · Create an admin PIN", "Step 2 of 6 · Grant permissions");
        }
        require("Kiosk admin");
        advance("Continue", "Step 2 of 6 · Grant permissions", "Step 3 of 6 · Optimize this device");
        advance("Continue", "Step 3 of 6 · Optimize this device", "Step 4 of 6 · Choose apps");
        assertTrue("App selection is still loading", gone(TIMEOUT, By.textContains("Loading apps")));
        assertTrue("App selection did not load", visible(TIMEOUT, By.text(Pattern.compile("Continue with [0-9]+ apps?"))));
        tap(find(By.text(Pattern.compile("Continue with [0-9]+ apps?"))).getText());
        require("Step 5 of 6 · Books & Audio");
        advance("Continue", "Step 5 of 6 · Books & Audio", "Step 6 of 6 · Wi-Fi & YouTube");
        scrollTo("Finish setup");
        tap("Finish setup");
        assertTrue("Onboarding did not close", gone("Set up standalone kiosk", TIMEOUT));
        if (visible("Wake tablet", 2_000)) tap("Wake tablet");
        home();
    }

    private void createPin() {
        require("Set a 4-digit PIN");
        if (NATIVE) assertNative("Set a 4-digit PIN");
        pin("4523");
        require("Re-enter to confirm");
        pin("4523");
    }

    private void answerRecoveryQuestion() {
        require("Recovery question");
        require("Answer");
        recoveryAnswer("openpanel");
    }

}
