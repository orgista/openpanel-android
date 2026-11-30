package com.orgista.openpanel;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.util.Log;

/** Downtime and budget alarms: wake OpenPanel even if Android froze or killed it while a child was in another app. */
public class TimeGuardReceiver extends BroadcastReceiver {
    static final String ACTION_BUDGET = "com.orgista.openpanel.TIME_BUDGET";
    static final String ACTION_QUIZ = "com.orgista.openpanel.QUIZ_BREAK";
    /** True while this process is counting away time; a fresh process after a kill starts false. */
    static volatile boolean counting = false;
    private static final java.util.concurrent.ExecutorService WORKER = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final long RETRY_MS = 60_000;

    @Override
    public void onReceive(Context context, Intent intent) {
        // A live process stops the budget itself from its own count, which leaves out screen-off time.
        boolean quiz = ACTION_QUIZ.equals(intent.getAction());
        if (shouldIgnoreAlarm(ACTION_BUDGET.equals(intent.getAction()) || quiz, counting)) return;
        PendingResult result = goAsync();
        Context application = context.getApplicationContext();
        WORKER.execute(() -> {
            try { handleAlarm(application, intent, quiz); }
            catch (RuntimeException error) { Log.w("OpenPanel", "Time guard alarm failed", error); }
            finally { result.finish(); }
        });
    }

    private void handleAlarm(Context context, Intent intent, boolean quiz) {
        if (shouldIgnoreAlarm(ACTION_BUDGET.equals(intent.getAction()) || quiz, counting)) return;
        long quizRemaining = -1;
        if (quiz) {
            QuizBreakClock clock = QuizBreakClock.get(context);
            quizRemaining = clock.remaining();
            if (quizRemaining < 0) return;
        }
        if (screenInUse(context) && quizRemaining <= 0) {
            bringOpenPanelForward(context);
            return;
        }
        // Non-wakeup retry: unlocking should return a child to an expired guard.
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        boolean budget = ACTION_BUDGET.equals(intent.getAction());
        Intent again = new Intent(context, TimeGuardReceiver.class);
        if (budget) again.setAction(ACTION_BUDGET);
        if (quiz) again.setAction(ACTION_QUIZ);
        PendingIntent retry = PendingIntent.getBroadcast(context, quiz ? 2 : budget ? 1 : 0, again,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        long now = System.currentTimeMillis();
        alarms.setWindow(AlarmManager.RTC, Math.max(retryAt(now), now + quizRemaining), RETRY_MS, retry);
    }

    static boolean shouldIgnoreAlarm(boolean budget, boolean counting) {
        return budget && counting;
    }

    static boolean shouldRearmAlarm(boolean interactive, boolean keyguardLocked) {
        return !interactive || keyguardLocked;
    }

    static long retryAt(long now) {
        return now + RETRY_MS;
    }

    static boolean screenInUse(Context context) {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        boolean interactive = power != null && power.isInteractive();
        return !shouldRearmAlarm(interactive,
                interactive && keyguard != null && keyguard.isKeyguardLocked());
    }

    /** OpenPanel's own lock takes over once it is in front. */
    static void bringOpenPanelForward(Context context) {
        if (!screenInUse(context)) return;
        Intent intent = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try {
            context.startActivity(intent);
        } catch (Exception e) {
            Log.w("OpenPanel", "Time guard could not bring OpenPanel forward", e);
        }
    }
}
