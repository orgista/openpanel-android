package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.StaleObjectException;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;

import org.junit.Before;
import org.junit.Rule;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Drives OpenPanel only through what Android exposes to accessibility: the Compose semantics tree. */
public abstract class E2eTest {
    static final String PACKAGE = "com.orgista.openpanel.debug";
    static final long TIMEOUT = 15_000;
    /** Every screen is native since the web UI was deleted; kept so shared helpers read plainly. */
    static final boolean NATIVE = true;
    /** Home's settings button. */
    static final String OPEN_SETTINGS = "Open settings";
    boolean ownedEmulator;
    final UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());

    @Rule
    public final TestWatcher evidence = new TestWatcher() {
        @Override
        protected void failed(Throwable error, Description description) {
            try {
                capture("failure");
            } catch (Exception captureError) {
                error.addSuppressed(captureError);
            }
        }
    };

    @Before
    public void requireOwnedEmulator() throws Exception {
        assertTrue("E2E must run on an emulator", shell("getprop ro.kernel.qemu").trim().equals("1"));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("E2E must target the debug package", PACKAGE.equals(context.getPackageName()));
        DevicePolicyManager policy = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        assertTrue("OpenPanel must be Device Owner", policy.isDeviceOwnerApp(PACKAGE));
        ownedEmulator = true;
        device.wakeUp();
        shell("wm dismiss-keyguard");
        shell("am start -W -n " + PACKAGE + "/com.orgista.openpanel.MainActivity");
        E2eSupport.applyLayoutOrientation();
        resetTimeLimits();
        if (visible("Got it", 2_000)) tap("Got it");
        if (visible("Wake tablet", 2_000)) tap("Wake tablet");
    }

    void capture(String name) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        refreshAccessibility();
        device.dumpWindowHierarchy(new File(context.getCacheDir(), "e2e-" + name + ".xml"));
        assertTrue("Screenshot capture failed", device.takeScreenshot(new File(context.getCacheDir(), "e2e-" + name + ".png")));
    }

    String shell(String command) throws Exception {
        return device.executeShellCommand(command);
    }

    void refreshAccessibility() {
        if (Build.VERSION.SDK_INT >= 34) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().clearCache();
        }
    }

    UiObject2 find(String label) {
        return find(By.desc(label), By.text(label));
    }

    /** The first selector that matches decides; an off-screen match counts as not found. */
    UiObject2 find(BySelector... selectors) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (true) {
            try {
                refreshAccessibility();
                for (BySelector selector : selectors) {
                    UiObject2 object = device.findObject(selector);
                    if (object != null) return !object.getVisibleBounds().isEmpty() ? object : null;
                }
                return null;
            } catch (StaleObjectException error) {
                if (SystemClock.uptimeMillis() >= deadline) throw error;
            }
        }
    }

    boolean visible(String label, long timeout) {
        return visible(timeout, By.desc(label), By.text(label));
    }

    boolean visible(long timeout, BySelector... selectors) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            if (find(selectors) != null) return true;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        return false;
    }

    boolean gone(String label, long timeout) {
        return gone(timeout, By.desc(label), By.text(label));
    }

    boolean gone(long timeout, BySelector... selectors) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        do {
            if (find(selectors) == null) return true;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        return false;
    }

    UiObject2 require(String label) {
        assertTrue("Missing accessibility label: " + label, visible(label, TIMEOUT));
        return find(label);
    }

    void tap(String label) {
        if (NATIVE && label.equals(OPEN_SETTINGS) && E2eSupport.televisionHome()) {
            for (int attempt = 0; attempt < 2; attempt++) {
                if (visible("Close settings", 0)) return;
                require(label);
                device.pressDPadUp();
                device.waitForIdle();
                assertTrue("TV settings could not receive input focus", E2eSupport.focusNativeControl(label));
                assertTrue("TV settings did not become focused", visible(TIMEOUT,
                    By.focused(true).hasDescendant(By.desc(label)), By.desc(label).focused(true)));
                device.pressDPadCenter();
                if (visible("Close settings", 5_000)) return;
            }
            throw new AssertionError("TV settings did not open after remote activation");
        }
        tap(label, () -> require(label));
    }

    /** Taps once the control has held still for 300 ms (sheets and lists animate in). */
    void tap(String label, Supplier<UiObject2> control) {
        tap(label, control, () -> true);
    }

    boolean tap(String label, Supplier<UiObject2> control, BooleanSupplier wanted) {
        if (!wanted.getAsBoolean()) return false;
        Rect bounds = control.get().getVisibleBounds();
        long stableSince = SystemClock.uptimeMillis();
        long deadline = stableSince + TIMEOUT;
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(100);
            if (!wanted.getAsBoolean()) return false;
            Rect current = control.get().getVisibleBounds();
            if (!current.equals(bounds)) {
                bounds = current;
                stableSince = SystemClock.uptimeMillis();
            } else if (SystemClock.uptimeMillis() - stableSince >= 300) {
                if (!wanted.getAsBoolean()) return false;
                device.click(bounds.centerX(), bounds.centerY());
                device.waitForIdle();
                return true;
            }
        }
        throw new AssertionError("Control did not stop moving: " + label);
    }

    void advance(String button, String step, String nextStep) {
        BooleanSupplier onStep = () -> present(step) && !present(nextStep);
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (onStep.getAsBoolean() && SystemClock.uptimeMillis() < deadline) {
            try {
                scrollTo(button);
                if (tap(button, () -> require(button), onStep)) {
                    long settled = SystemClock.uptimeMillis() + 1_000;
                    while (onStep.getAsBoolean() && SystemClock.uptimeMillis() < settled) SystemClock.sleep(100);
                }
            } catch (AssertionError changedDuringLookup) {
                if (onStep.getAsBoolean()) throw changedDuringLookup;
            }
        }
        assertTrue("Did not reach " + nextStep, present(nextStep));
        // A screen can keep its scroll offset when the next setup card opens.
        deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (!visible(nextStep, 500) && SystemClock.uptimeMillis() < deadline) {
            UiObject2 scroll = find(By.scrollable(true));
            if (scroll != null) scroll.scroll(Direction.UP, 1f);
        }
        require(nextStep);
    }

    private boolean present(String label) {
        refreshAccessibility();
        return device.hasObject(By.text(label)) || device.hasObject(By.desc(label));
    }

    void scrollTo(String label) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < deadline) {
            if (visible(label, 500)) return;
            scrollDown();
        }
        require(label);
    }

    private void scrollDown() {
        refreshAccessibility();
        List<UiObject2> scrollables = device.findObjects(By.scrollable(true));
        scrollables.removeIf(object -> object.getVisibleBounds().isEmpty());
        if (!scrollables.isEmpty()) {
            scrollables.get(scrollables.size() - 1).scroll(Direction.DOWN, 0.75f);
            device.waitForIdle();
        }
    }

    void recoveryAnswer(String value) {
        assertTrue("Recovery answer box missing", visible(TIMEOUT, By.clazz("android.widget.EditText")));
        UiObject2 input = find(By.clazz("android.widget.EditText"));
        input.setText(value);
        assertTrue("Recovery answer did not read back", visible(TIMEOUT, By.clazz("android.widget.EditText").text(value)));
        android.app.UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        android.accessibilityservice.AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(info);
        if (imeShown()) {
            device.pressBack();
            long deadline = SystemClock.uptimeMillis() + TIMEOUT;
            while (imeShown() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
            assertFalse("Keyboard did not close", imeShown());
        }
        scrollTo("Save PIN & continue");
    }

    private boolean imeShown() {
        return InstrumentationRegistry.getInstrumentation().getUiAutomation().getWindows().stream()
            .anyMatch(window -> window.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD);
    }

    void pin(String digits) {
        for (char digit : digits.toCharArray()) tap(String.valueOf(digit));
    }

    void home() {
        device.waitForIdle();
        if (visible("Close settings", 0)) closeSettings();
        if (visible("Wake tablet", 0)) tap("Wake tablet");
        require(OPEN_SETTINGS);
        assertFalse("Onboarding still shown", visible("Set up standalone kiosk", 0));
        assertFalse("Mode picker still shown", visible("How is this device managed?", 0));
        assertFalse("Management detection still pending", visible("Checking device management…", 0));
        assertTrue("Settings still open", gone("Close settings", 3_000));
        assertTrue("Lock screen still shown", gone("Wake tablet", 3_000));
        assertTrue("Downtime still locked", gone("Bedtime", 3_000));
        assertTrue("Daily limit still locked", gone("Time’s up", 3_000));
        assertForeground();
    }

    void assertForeground() {
        assertTrue("OpenPanel is not the foreground package", visible(TIMEOUT, By.pkg(PACKAGE).depth(0)));
        assertEquals("Another package has accessibility focus", PACKAGE, device.getCurrentPackageName());
        assertNative(OPEN_SETTINGS);
    }

    /** The control must be a Compose node: no WebView may host the launcher UI. */
    void assertNative(String label) {
        for (UiObject2 node = require(label); node != null; node = node.getParent()) {
            assertFalse(label + " is still drawn by the WebView", "android.webkit.WebView".equals(node.getClassName()));
        }
    }

    void tapAdminTab() {
        for (int attempt = 0; NATIVE && !visible("Admin", 200) && attempt < 4; attempt++) {
            UiObject2 tabs = find(By.clazz("android.view.View").scrollable(true).hasDescendant(By.text("Weather")));
            assertTrue("Missing settings navigation", tabs != null);
            Rect bounds = tabs.getVisibleBounds();
            tabs.scroll(bounds.width() > bounds.height() ? Direction.RIGHT : Direction.DOWN, .8f);
        }
        tap("Admin");
    }

    void openAdmin() {
        tap(OPEN_SETTINGS);
        tapAdminTab();
        require("Enter Admin PIN");
        pin("4523");
        adminReady();
    }

    void adminReady() {
        String control = NATIVE && visible("Sections", 2_000) ? "Sections" : "Exit Admin";
        require(control);
        if (NATIVE) assertNative(control);
    }

    void closeSettings() {
        if (NATIVE && !visible("Close settings", 0)) device.pressBack();
        tap("Close settings");
        assertTrue("Settings did not close", gone("Close settings", TIMEOUT));
    }

    void resetTimeLimits() {
        if (!ownedEmulator) return;
        E2eSupport.resetTimeLimits(() -> assertTrue("App did not render after recreation", visible(TIMEOUT,
            By.desc(OPEN_SETTINGS), By.text(OPEN_SETTINGS), By.text("Wake tablet"), By.text("Got it"),
            By.text("Enter PIN"), By.text("Time’s up"), By.text("Bedtime"), By.text("How is this device managed?"))));
        device.waitForIdle();
        assertTrue("Downtime survived reset", gone("Bedtime", TIMEOUT));
        assertTrue("Daily limit survived reset", gone("Time’s up", TIMEOUT));
    }

    /** An in-app picker's trigger: a button described by the field label that shows the value as its text. */
    static BySelector pickerTrigger(String label) {
        return By.desc(label);
    }

    /** Scrolls to the picker for {@code label}. */
    UiObject2 selectField(String label) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < deadline) {
            if (visible(500, pickerTrigger(label))) {
                UiObject2 field = find(pickerTrigger(label));
                if (NATIVE) while (field != null && !field.isClickable()) field = field.getParent();
                assertTrue("Picker has no clickable parent: " + label, field != null);
                return field;
            }
            scrollDown();
        }
        throw new AssertionError("Missing picker: " + label);
    }

    /** The value a picker shows, with narrow and no-break spaces as plain spaces. */
    String pickerValue(String label) {
        String value = shownText(selectField(label), label);
        assertTrue("Picker shows no value: " + label, value != null);
        return value.replace(' ', ' ').replace(' ', ' ');
    }

    private static String shownText(UiObject2 node, String label) {
        String text = node.getText();
        if (text != null && !text.isEmpty() && !text.equals(label)) return text;
        for (UiObject2 child : node.getChildren()) {
            String found = shownText(child, label);
            if (found != null) return found;
        }
        return null;
    }

    void selectField(String label, String option) {
        Pattern text = Pattern.compile(Pattern.quote(option).replace(" ", "\\E[\\s\\u00a0\\u202f]+\\Q"));
        Set<Rect> before = scrollableBounds();
        tap(label, () -> selectField(label));
        for (Direction direction : new Direction[] {Direction.UP, Direction.DOWN}) {
            String previousTop = null;
            for (int attempt = 0; attempt < 32; attempt++) {
                UiObject2 list = nativeMenu(label, before);
                Rect target = shownInList(list, text);
                if (target != null) {
                    device.click(target.centerX(), target.centerY());
                    device.waitForIdle();
                    assertTrue("Picker did not close: " + label, menuClosed(before));
                    return;
                }
                if (!list.isScrollable()) break;
                // An unmoved list means this end is reached.
                String top = topOption(list);
                if (top != null && top.equals(previousTop)) break;
                previousTop = top;
                list.scroll(direction, 0.75f);
                device.waitForIdle();
            }
        }
        throw new AssertionError("Picker option missing: " + label + " / " + option);
    }

    /** The Compose menu is the one scrolling container that was not on screen before the trigger was tapped. */
    private UiObject2 nativeMenu(String label, Set<Rect> before) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < deadline) {
            refreshAccessibility();
            for (UiObject2 scrollable : device.findObjects(By.scrollable(true))) {
                try {
                    if (!before.contains(scrollable.getVisibleBounds())) return scrollable;
                } catch (StaleObjectException moved) {
                    // The menu is still animating in; look again.
                }
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("Picker did not open: " + label);
    }

    private boolean menuClosed(Set<Rect> before) {
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        do {
            if (before.containsAll(scrollableBounds())) return true;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        return false;
    }

    private Set<Rect> scrollableBounds() {
        device.waitForIdle();
        Set<Rect> bounds = new HashSet<>();
        refreshAccessibility();
        for (UiObject2 scrollable : device.findObjects(By.scrollable(true))) {
            try {
                bounds.add(scrollable.getVisibleBounds());
            } catch (StaleObjectException gone) {
                // Left the screen while being listed.
            }
        }
        return bounds;
    }

    private String topOption(UiObject2 list) {
        Rect area = list.getVisibleBounds();
        for (UiObject2 option : list.getChildren()) {
            Rect shown = option.getVisibleBounds();
            String text = shownText(option, "");
            if (shown.intersect(area) && shown.height() >= 24 && text != null) return text;
        }
        return null;
    }

    /**
     * Where to tap an option, or null when it is not shown inside the list. Only the part inside the list
     * counts. A scroll can leave the list coasting, so the option must hold still before it is tapped.
     */
    private Rect shownInList(UiObject2 list, Pattern text) {
        Rect previous = null;
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (SystemClock.uptimeMillis() < deadline) {
            UiObject2 choice = list.findObject(By.text(text));
            if (choice == null) return null;
            Rect shown = choice.getVisibleBounds();
            if (!shown.intersect(list.getVisibleBounds()) || shown.height() < 24) return null;
            if (shown.equals(previous)) return shown;
            previous = shown;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Picker list did not stop moving");
    }

    void sleepAndWake() throws Exception {
        device.sleep();
        long deadline = SystemClock.uptimeMillis() + TIMEOUT;
        while (device.isScreenOn() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
        assertFalse("Screen did not turn off", device.isScreenOn());
        device.wakeUp();
        assertTrue("Screen did not turn on", device.isScreenOn());
        shell("wm dismiss-keyguard");
    }
}
