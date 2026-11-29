package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.BitmapFactory;
import android.os.Bundle;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.UiObject2;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Captures every screen for one layout and compares it with the WebView reference screenshots.
 * The gate pushes docs/reference (visual-gate.json and, once it exists, webview-ui/) to files/visual-ref/.
 * With {@code -e referenceMode live} the references are this build's own WebView captures in
 * files/visual-ref/live/&lt;layout&gt;/&lt;name&gt;.png instead. Captures, side-by-sides and results.json are
 * written to files/visual-gate/&lt;layout&gt;/.
 */
@RunWith(AndroidJUnit4.class)
public class VisualGateTest extends E2eTest {
    private static final String[][] SETTINGS = {
        {"settings-wifi", "Wi-Fi"}, {"settings-bluetooth", "Bluetooth"},
        {"settings-appearance", "Appearance"}, {"settings-weather", "Weather"},
    };
    private static final String[][] ADMIN = {
        {"admin-this-tablet", "This Tablet"}, {"admin-apps", "Apps"}, {"admin-content", "Content"},
        {"admin-time-limits", "Time Limits"}, {"admin-general", "General"}, {"admin-health", "Health"},
    };

    private static final String[][] ONBOARDING = {
        {"onboarding-mode", "mode"}, {"onboarding-admin-enter", "admin-enter"},
        {"onboarding-admin-confirm", "admin-confirm"}, {"onboarding-recovery", "recovery"},
        {"onboarding-permissions", "permissions"}, {"onboarding-health", "health"},
        {"onboarding-apps", "apps"}, {"onboarding-library", "library"}, {"onboarding-optional", "optional"},
    };

    private final Map<String, File> shots = new LinkedHashMap<>();
    private File output;

    @Test
    public void captureEveryScreenAndCompareWithWebViewReference() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Bundle arguments = InstrumentationRegistry.getArguments();
        String layout = arguments.getString("layout", "tablet");
        File files = context.getExternalFilesDir(null);
        File referenceRoot = new File(files, "visual-ref");
        output = new File(files, "visual-gate/" + layout);
        deleteTree(output);
        assertTrue("Cannot create " + output, new File(output, "compare").mkdirs());
        JSONObject config = new JSONObject(new String(Files.readAllBytes(
            new File(referenceRoot, "visual-gate.json").toPath()), StandardCharsets.UTF_8));

        E2eSupport.applyLayoutOrientation();
        captureScreens();
        for (String[] screen : ONBOARDING) {
            File source = new File(files, "native-onboarding/" + (NATIVE ? "native-" : "web-") + screen[1] + ".png");
            File target = new File(output, screen[0] + ".png");
            Files.copy(source.toPath(), target.toPath());
            shots.put(screen[0], target);
        }

        boolean live = "live".equals(arguments.getString("referenceMode"));
        File references = new File(referenceRoot, live ? "live" : config.optString("referenceDirectory", "webview-ui"));
        boolean compare = references.isDirectory();
        JSONArray results = new JSONArray();
        List<String> failures = new ArrayList<>();
        JSONArray screens = config.getJSONArray("screens");
        for (int i = 0; i < screens.length(); i++) {
            JSONObject screen = screens.getJSONObject(i);
            JSONArray layouts = screen.optJSONArray("layouts");
            if (layouts != null && !layouts.toString().contains("\"" + layout + "\"")) continue;
            String name = screen.getString("name");
            JSONObject result = new JSONObject().put("name", name).put("layout", layout);
            results.put(result);
            File shot = shots.get(name);
            if (shot == null) {
                failures.add(name + ": no capture recipe");
                result.put("status", "fail").put("detail", "no capture recipe");
                continue;
            }
            result.put("capture", shot.getName());
            if (!compare) {
                result.put("status", "skipped").put("detail", "no reference folder");
                continue;
            }
            String pattern = live ? name + ".png" : screen.getString("reference");
            File reference = match(new File(references, layout), pattern);
            if (reference == null) {
                failures.add(name + ": no reference matches " + pattern);
                result.put("status", "fail").put("detail", "no reference matches " + pattern);
                continue;
            }
            double threshold = screen.has("thresholds") && screen.getJSONObject("thresholds").has(layout)
                ? screen.getJSONObject("thresholds").getDouble(layout)
                : screen.optDouble("threshold", config.getDouble("defaultThreshold"));
            Bitmap nativeShot = BitmapFactory.decodeFile(shot.getPath());
            Bitmap referenceShot = BitmapFactory.decodeFile(reference.getPath());
            assertTrue("Unreadable image for " + name, nativeShot != null && referenceShot != null);
            VisualDiff.Result diff = VisualDiff.compare(nativeShot, referenceShot);
            try (OutputStream out = new FileOutputStream(new File(output, "compare/" + name + ".png"))) {
                diff.sideBySide.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            boolean passed = diff.score <= threshold;
            result.put("status", passed ? "pass" : "fail").put("score", diff.score)
                .put("threshold", threshold).put("reference", reference.getName());
            if (!passed) failures.add(String.format("%s: score %.3f > %.3f", name, diff.score, threshold));
        }
        Files.write(new File(output, "results.json").toPath(),
            new JSONObject().put("layout", layout).put("compared", compare).put("referenceMode", live ? "live" : "docs").put("captured", shots.size())
                .put("screens", results).toString(2).getBytes(StandardCharsets.UTF_8));
        assertTrue("Visual differences: " + failures, failures.isEmpty());
    }

    private void captureScreens() throws Exception {
        home();
        shot("home");
        sleepAndWake();
        require("Wake tablet");
        if (NATIVE) assertNative("Wake tablet");
        shot("sleep");
        tap("Wake tablet");
        home();
        tap(OPEN_SETTINGS);
        require("Close settings");
        for (String[] section : SETTINGS) {
            section(section[1]);
            if (NATIVE) assertNative(section[1]);
            shot(section[0]);
        }
        section("Admin");
        require("Enter Admin PIN");
        if (NATIVE) assertNative("Enter Admin PIN");
        shot("admin-pin");
        pin("4523");
        adminReady();
        for (String[] section : ADMIN) {
            section(section[1]);
            if (NATIVE) assertNative(section[1]);
            if (section[0].equals("admin-health")) {
                require("RAM in use");
                assertTrue("Health is still detecting the device", gone(TIMEOUT, By.textContains("Detecting this device")));
            }
            shot(section[0]);
        }
        closeSettings();
        home();
        E2eSupport.startDowntime();
        require("Bedtime");
        if (NATIVE) assertNative("Bedtime");
        shot("bedtime");
        resetTimeLimits();
        home();
        E2eSupport.visualSession("daily");
        require("Time’s up");
        if (NATIVE) assertNative("Time’s up");
        shot("daily-limit");
        tap("Quiz");
        assertTrue("Quiz choice missing", visible(TIMEOUT, By.textContains("Numbers")));
        if (NATIVE) assertNative("Back");
        shot("quiz-list");
        tap("Numbers", () -> find(By.textContains("Numbers")));
        require("What is two plus two?");
        if (NATIVE) assertNative("What is two plus two?");
        shot("quiz-question");
        tap("4");
        require("You earned 5 minutes.");
        if (NATIVE) assertNative("You earned 5 minutes.");
        shot("quiz-reward");
        tap("Done");
        E2eSupport.visualSession("kid");
        sleepAndWake();
        require("Enter PIN");
        if (NATIVE) assertNative("Enter PIN");
        shot("kid-pin");
        pin("6789");
        home();
        openAdmin();
        section("This Tablet");
        scrollTo("Remove kid PIN");
        tap("Remove kid PIN");
        if (NATIVE) {
            require("Remove kid PIN?");
            tap("Remove");
        } else {
            tap("Confirm removing kid PIN");
        }
        require("Set kid PIN");
        closeSettings();
        E2eSupport.visualSession("home");
        home();
    }

    /** Opens a settings section; single-pane layouts first go Back from the section shown. */
    private void section(String name) throws Exception {
        if (NATIVE) {
            if (name.equals("Admin")) { tapAdminTab(); return; }
            if (visible("Sections", 0)) tap("Sections");
            for (int attempt = 0; !visible(name, 200) && attempt < 8; attempt++) {
                // The sidebar is the first scroll container; the detail pane follows it.
                UiObject2 navigation = find(By.scrollable(true));
                assertNotNull("Missing navigation for " + name, navigation);
                navigation.scroll(Direction.DOWN, .75f);
            }
            tap(name);
            return;
        }
        throw new AssertionError("Only native settings exist");
    }


    private void shot(String name) throws Exception {
        E2eSupport.awaitFrameCommit();
        File file = new File(output, name + ".png");
        assertTrue("Screenshot failed: " + name, device.takeScreenshot(file));
        shots.put(name, file);
    }

    /** The first file, by name, whose name matches the glob (only * and ? are special). */
    static File match(File directory, String glob) {
        File[] files = directory.listFiles();
        if (files == null) return null;
        Arrays.sort(files);
        StringBuilder regex = new StringBuilder();
        for (char c : glob.toCharArray()) {
            if (c == '*') regex.append(".*");
            else if (c == '?') regex.append('.');
            else regex.append(Pattern.quote(String.valueOf(c)));
        }
        Pattern pattern = Pattern.compile(regex.toString());
        for (File file : files) if (file.isFile() && pattern.matcher(file.getName()).matches()) return file;
        return null;
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (file.exists()) assertTrue("Cannot delete " + file, file.delete());
    }
}
