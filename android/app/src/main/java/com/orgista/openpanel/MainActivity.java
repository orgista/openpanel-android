package com.orgista.openpanel;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.splashscreen.SplashScreen;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Hosts the native Compose surfaces; since 2026-11-27 there is no WebView UI behind them. */
public class MainActivity extends AppCompatActivity {
    private NativeHomeSlot nativeHome;
    private NativeSessionSlot nativeSession;
    private NativeSettingsSlot nativeSettings;
    private NativeYouTubeHost nativeYouTube;
    private boolean homeReadyReported;
    private boolean nativeStartupEligible;
    private static final String LOG_TAG = "OpenPanel";
    // Device-policy binder calls stay off the main thread.
    private static final ExecutorService LOCKDOWN_EXECUTOR = Executors.newSingleThreadExecutor();
    private boolean lockdownPending;
    @Override
    public void onCreate(Bundle savedInstanceState) {
        nativeStartupEligible = savedInstanceState == null;
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        LegacyWebStorage.updateDebugFlag(this, getIntent());
        // Theme.SplashScreen on pre-Android 12 devices needs the compat handoff before the first frame.
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        // setContentView installs the lifecycle, view model and saved state owners the native ComposeViews need.
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(android.graphics.Color.BLACK);
        setContentView(root);
        AppStartup.start(this);
        logLifecycle("created");
        installRemoteBackHandler();
        LandscapeOrientationLock.enforce(this);
        hideSystemBars();
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (view, insets) -> {
            if (hasWindowFocus() && (insets.isVisible(WindowInsetsCompat.Type.statusBars())
                    || insets.isVisible(WindowInsetsCompat.Type.navigationBars()))) {
                view.post(this::hideSystemBars);
            }
            return insets;
        });
        KioskVolumePolicy.enforceTarget(this);
        nativeHome = new NativeHomeSlot(this);
        nativeSession = new NativeSessionSlot(this);
        nativeSettings = new NativeSettingsSlot(this);
        new NativeTimeWarningHost(this);
    }

    public void onHomeSurfaceChanged() {
        onHomeSurfaceChanged(null);
    }

    public void onHomeSurfaceChanged(String surface) {
        if (nativeHome != null) nativeHome.surfaceChanged(surface);
        if (nativeYouTube != null) nativeYouTube.surfaceChanged(surface);
    }

    /** Created on first use from native Home. */
    public NativeYouTubeHost nativeYouTube() {
        if (nativeYouTube == null) nativeYouTube = new NativeYouTubeHost(this);
        return nativeYouTube;
    }

    public boolean takeNativeStartupAnimation() {
        boolean animate = nativeStartupEligible && !homeReadyReported;
        nativeStartupEligible = false;
        return animate;
    }

    @Override
    public void onDestroy() {
        PanelRuntime.get(this).releaseActivitySessions();
        super.onDestroy();
    }

    public void reportHomeReady(String surface) {
        if (homeReadyReported) return;
        homeReadyReported = true;
        Log.i(LOG_TAG, "Home ready surface=" + surface);
        reportFullyDrawn();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        PanelRuntime.get(this).userActivity();
        if (nativeHome != null) nativeHome.userActivity();
        if (nativeSession != null) nativeSession.userActivity();
        if (nativeSettings != null) nativeSettings.userActivity();
        if (nativeYouTube != null) nativeYouTube.userActivity();
    }

    @Override
    public void onStart() {
        super.onStart();
        logLifecycle("started");
    }

    @Override
    public void onResume() {
        // The time guard and the usage clock follow the activity itself.
        TimeGuardController.get(this).onResume();
        PanelRuntime.get(this).setActivityPaused(false);
        super.onResume();
        LandscapeOrientationLock.enforce(this);
        hideSystemBars();
        KioskVolumePolicy.enforceTarget(this);
        logLifecycle("resumed");
    }

    @Override
    public void onPause() {
        PanelRuntime.get(this).setActivityPaused(true);
        TimeGuardController.get(this).onPause();
        logLifecycle("paused");
        super.onPause();
    }

    @Override
    public void onStop() {
        PanelRuntime.get(this).setActivityPaused(true);
        logLifecycle("stopped");
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Log.i(LOG_TAG, "Activity received new intent action="
            + (intent != null ? intent.getAction() : "null"));
    }

    private void logLifecycle(String state) {
        ActivityManager activityManager =
            (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        int lockState = activityManager != null
            ? activityManager.getLockTaskModeState()
            : ActivityManager.LOCK_TASK_MODE_NONE;
        Log.i(LOG_TAG, "Activity " + state + " lockTask=" + lockState);
    }

    /**
     * Native screens register their own Back handlers above this one. Back on Home itself does nothing: a
     * launcher must never finish, which the platform default would do.
     */
    private void installRemoteBackHandler() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                Log.i(LOG_TAG, "Remote Back on Home ignored");
            }
        });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            LandscapeOrientationLock.enforce(this);
            hideSystemBars();
            getWindow().getDecorView().post(this::hideSystemBars);
            KioskVolumePolicy.enforceTarget(this);
            if (KioskState.shouldAutoPin(this)) pinKioskIfUnlocked();
        } else {
            // Losing window focus while still resumed means something is sitting
            // on top of us — on this TCL the remote-pairing prompt does exactly
            // that ("press and hold HOME and OK…"), and it swallows every key.
            // To the user the remote looks dead: the TV's LED still blinks
            // because the remote is transmitting, but OpenPanel never sees a
            // KeyEvent. Nothing here can take focus back from a system overlay,
            // but recording it turns an unreproducible "the remote stopped
            // working" report into a line in the Logs tab.
            Log.w(LOG_TAG, "Window focus lost while resumed — another window is "
                + "on top and is receiving remote input");
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (KioskVolumePolicy.shouldConsumeKey(this, event.getKeyCode())) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                KioskVolumePolicy.enforceTarget(this);
                KioskVolumePolicy.onConsumedKeyDown(this, event.getKeyCode());
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // In explicitly enabled standalone mode, screen pinning closes the
    // gesture-nav app dock and Overview/Recents. Companion mode never starts
    // its own lock task because ArborXR owns device policy there. Re-engages
    // whenever this activity regains focus (e.g. backing out of a launched app);
    // AppLauncher unpins first whenever it deliberately starts another
    // activity (launching an app, opening a settings screen).
    private void pinKioskIfUnlocked() {
        if (!lockTaskModeIsNone()) return;
        if (KioskLock.isLockdownApplied()) {
            startLockTaskQuietly();
            return;
        }
        if (lockdownPending) return;
        // As Device Owner, allowlist ourselves + hide the status bar first so
        // startLockTask() enters silent LOCKED mode. Without this it falls back
        // to user-confirmed screen pinning and Android shows the "App is pinned"
        // dialog every time. Not DO -> plain pinning (unchanged fallback).
        lockdownPending = true;
        Context application = getApplicationContext();
        LOCKDOWN_EXECUTOR.execute(() -> {
            KioskLock.applyDeviceOwnerLockdown(application, null);
            runOnUiThread(() -> {
                lockdownPending = false;
                if (isFinishing() || isDestroyed() || !hasWindowFocus()) return;
                if (KioskState.shouldAutoPin(this) && lockTaskModeIsNone()) startLockTaskQuietly();
            });
        });
    }

    private boolean lockTaskModeIsNone() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        return am != null && am.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_NONE;
    }

    private void startLockTaskQuietly() {
        try {
            startLockTask();
        } catch (Exception ignored) {
            // Retried on the next focus-gain if the platform briefly refused it.
        }
    }

    private void hideSystemBars() {
        // Decor keeps fitting system windows (the default): opting out of it
        // disables adjustResize, so the screens would no longer shrink when the
        // soft keyboard opens and their lower controls would hide behind the IME.
        WindowInsetsControllerCompat controller =
            WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.hide(WindowInsetsCompat.Type.systemBars());
        // Bars stay hidden; a swipe from the edge reveals them briefly.
        controller.setSystemBarsBehavior(
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        // Fire OS 8 keeps a black gesture-navigation inset when only the
        // WindowInsets API is used. The legacy immersive-layout flags are
        // still honored there and let the app fill the full 1024x600
        // display while preserving transient edge reveals.
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        );
    }
}
