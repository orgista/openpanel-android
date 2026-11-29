package com.orgista.openpanel;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Process-wide time guard, away-time clock, and screen-off observer independent of WebView/Capacitor.
 * Counts screen-on, unlocked time spent in other apps and wakes OpenPanel when a budget, downtime,
 * midnight refresh, or quiz break comes due.
 */
public final class TimeGuardController {
    static final long TICK_MS = 5_000;

    public static final class UsageClockSnapshot {
        public final long wall;
        public final long monotonic;
        public final long foregroundSince;
        public final boolean quizBreakDue;
        public final long quizBreakGeneration;
        public final long awayMs;
        public final long awaySession;
        public final int boot;
        public final boolean interactive;
        public final boolean locked;

        UsageClockSnapshot(
                long wall,
                long monotonic,
                long foregroundSince,
                boolean quizBreakDue,
                long quizBreakGeneration,
                long awayMs,
                long awaySession,
                int boot,
                boolean interactive,
                boolean locked
        ) {
            this.wall = wall;
            this.monotonic = monotonic;
            this.foregroundSince = foregroundSince;
            this.quizBreakDue = quizBreakDue;
            this.quizBreakGeneration = quizBreakGeneration;
            this.awayMs = awayMs;
            this.awaySession = awaySession;
            this.boot = boot;
            this.interactive = interactive;
            this.locked = locked;
        }
    }

    private static volatile TimeGuardController instance;

    public static TimeGuardController get(Context context) {
        TimeGuardController current = instance;
        if (current != null) return current;
        synchronized (TimeGuardController.class) {
            if (instance == null) {
                instance = new TimeGuardController(context.getApplicationContext());
            }
            return instance;
        }
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Object clockLock = new Object();
    private final CopyOnWriteArrayList<Runnable> screenOffListeners = new CopyOnWriteArrayList<>();

    private volatile long usageForegroundSince = SystemClock.elapsedRealtime();
    private long awaySession = SystemClock.elapsedRealtime();
    private long awayMs = 0;
    private long awayTickAt = 0;
    private boolean awayFromApp = false;
    private boolean resumed = false;

    private volatile long guardBudgetMs = -1;
    private volatile long guardDowntimeAt = -1;
    private volatile long guardRefreshAt = -1;
    private volatile long guardQuizIntervalMs = 0;
    private long guardAwayStart = 0;

    private TimeGuardController(Context appContext) {
        this.appContext = appContext;
        restoreAwayClock();
        ioExecutor.execute(() -> QuizBreakClock.get(appContext));
        appContext.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                boolean away;
                synchronized (clockLock) {
                    away = awayFromApp;
                }
                sampleQuizBreak(System.currentTimeMillis(), false, away);
                for (Runnable listener : screenOffListeners) {
                    listener.run();
                }
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    static long awayTimeIncrement(long now, long tickAt, boolean inUse) {
        return inUse ? Math.min(now - tickAt, 2 * TICK_MS) : 0;
    }

    static boolean isBudgetSpent(long budgetMs, long usedMs, long usedAtStart) {
        return budgetMs >= 0 && usedMs - usedAtStart >= budgetMs;
    }

    static boolean isDowntimeDue(long now, long downtimeAt) {
        return downtimeAt > 0 && now >= downtimeAt;
    }

    static long nextGuardWakeAt(long downtimeAt, long refreshAt) {
        if (downtimeAt <= 0) return refreshAt;
        return refreshAt > 0 ? Math.min(downtimeAt, refreshAt) : downtimeAt;
    }

    static long nextGuardRefreshAt(long now, long refreshAt) {
        return isDowntimeDue(now, refreshAt) ? -1 : refreshAt;
    }

    public void addScreenOffListener(Runnable listener) {
        screenOffListeners.addIfAbsent(listener);
    }

    public void removeScreenOffListener(Runnable listener) {
        screenOffListeners.remove(listener);
    }

    public long currentBudgetMs() { return guardBudgetMs; }
    public long currentDowntimeAt() { return guardDowntimeAt; }
    public long currentQuizIntervalMs() { return guardQuizIntervalMs; }

    public boolean isAway() {
        synchronized (clockLock) {
            return awayFromApp;
        }
    }

    public void withQuizBreakClock(Runnable action) {
        if (QuizBreakClock.current() != null) {
            mainHandler.post(action);
            return;
        }
        ioExecutor.execute(() -> {
            QuizBreakClock.get(appContext);
            mainHandler.post(action);
        });
    }

    public void sampleQuizBreak(long now, boolean inUse, boolean away) {
        QuizBreakClock clock = QuizBreakClock.current();
        if (clock != null) clock.sample(now, inUse, away);
    }

    private long quizBreakRemaining() {
        QuizBreakClock clock = QuizBreakClock.current();
        return QuizBreakDecisions.armedRemaining(guardQuizIntervalMs, clock == null ? -1 : clock.remaining());
    }

    private SharedPreferences awayClockPrefs() {
        return appContext.getSharedPreferences("away_clock", Context.MODE_PRIVATE);
    }

    private int bootCount() {
        return Settings.Global.getInt(appContext.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    private void saveAwayClock(boolean inUse) {
        long session;
        long totalAway;
        boolean away;
        synchronized (clockLock) {
            session = awaySession;
            totalAway = awayMs;
            away = awayFromApp;
        }
        awayClockPrefs().edit()
                .putInt("boot", bootCount())
                .putLong("session", session)
                .putLong("awayMs", totalAway)
                .putBoolean("away", away)
                .putLong("tickWall", System.currentTimeMillis())
                .putBoolean("inUse", inUse)
                .apply();
    }

    private void countAwayTime() {
        long now = SystemClock.elapsedRealtime();
        boolean inUse = TimeGuardReceiver.screenInUse(appContext);
        boolean away;
        synchronized (clockLock) {
            away = awayFromApp;
            awayMs += awayTimeIncrement(now, awayTickAt, inUse);
            awayTickAt = now;
        }
        sampleQuizBreak(System.currentTimeMillis(), inUse, away);
        saveAwayClock(inUse);
    }

    /**
     * Away time counted before Android killed the process still counts after restart (same boot only),
     * along with screen-on time during the kill gap recovered from Android's usage log.
     */
    private void restoreAwayClock() {
        SharedPreferences prefs = awayClockPrefs();
        if (prefs.getInt("boot", -1) != bootCount()) return;
        synchronized (clockLock) {
            awaySession = prefs.getLong("session", awaySession);
            awayMs = prefs.getLong("awayMs", 0);
        }
        long now = System.currentTimeMillis();
        long from = prefs.getLong("tickWall", now);
        boolean away = prefs.getBoolean("away", false);
        boolean inUse = prefs.getBoolean("inUse", false);
        ioExecutor.execute(() -> {
            long recovered = away ? ScreenUseLog.inUseMs(appContext, from, now, inUse) : 0;
            mainHandler.post(() -> {
                synchronized (clockLock) {
                    awayMs += recovered;
                    guardAwayStart += recovered;
                }
                saveAwayClock(TimeGuardReceiver.screenInUse(appContext));
            });
        });
    }

    private final Runnable timeGuardTick = new Runnable() {
        @Override
        public void run() {
            countAwayTime();
            long totalAway;
            long awayStart;
            synchronized (clockLock) {
                totalAway = awayMs;
                awayStart = guardAwayStart;
            }
            boolean spent = isBudgetSpent(guardBudgetMs, totalAway, awayStart);
            boolean downtime = isDowntimeDue(System.currentTimeMillis(), guardDowntimeAt);
            long refreshAt = nextGuardRefreshAt(System.currentTimeMillis(), guardRefreshAt);
            boolean refresh = refreshAt != guardRefreshAt;
            guardRefreshAt = refreshAt;
            QuizBreakClock clock = QuizBreakClock.current();
            if (spent || downtime || refresh || (guardQuizIntervalMs > 0 && clock != null && clock.pending())) {
                TimeGuardReceiver.bringOpenPanelForward(appContext);
            }
            mainHandler.postDelayed(this, TICK_MS);
        }
    };

    public void onPause() {
        Runnable pauseWork = () -> {
            synchronized (clockLock) {
                if (awayFromApp) return;
                awayFromApp = true;
                resumed = false;
                awayTickAt = SystemClock.elapsedRealtime();
            }
            sampleQuizBreak(System.currentTimeMillis(), TimeGuardReceiver.screenInUse(appContext), true);
            TimeGuardReceiver.counting = true;
            saveAwayClock(TimeGuardReceiver.screenInUse(appContext));
            mainHandler.removeCallbacks(timeGuardTick);
            mainHandler.postDelayed(timeGuardTick, TICK_MS);
            armBudgetAlarm();
            armQuizBreakAlarm();
            if (TimeGuardService.shouldRun(guardBudgetMs, nextGuardWakeAt(guardDowntimeAt, guardRefreshAt), quizBreakRemaining())) {
                TimeGuardService.start(appContext);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) pauseWork.run();
        else mainHandler.post(pauseWork);
    }

    public void onResume() {
        Runnable resumeWork = () -> {
            boolean wasAway;
            boolean alreadyResumed;
            synchronized (clockLock) {
                wasAway = awayFromApp;
                alreadyResumed = resumed;
            }
            if (alreadyResumed && !wasAway) return;
            mainHandler.removeCallbacks(timeGuardTick);
            AlarmManager alarms = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
            if (alarms != null) {
                alarms.cancel(downtimeAlarm());
                alarms.cancel(budgetAlarm());
                alarms.cancel(quizBreakAlarm());
            }
            TimeGuardService.stop(appContext);
            TimeGuardReceiver.counting = false;
            if (wasAway) countAwayTime();
            synchronized (clockLock) {
                awayFromApp = false;
                resumed = true;
            }
            sampleQuizBreak(System.currentTimeMillis(), TimeGuardReceiver.screenInUse(appContext), false);
            saveAwayClock(true);
            usageForegroundSince = SystemClock.elapsedRealtime();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) resumeWork.run();
        else mainHandler.post(resumeWork);
    }

    public void configure(long budgetMs, long downtimeAt, long refreshAt, long quizIntervalMs, Runnable onDone) {
        configure(budgetMs, downtimeAt, refreshAt, quizIntervalMs, -1, onDone);
    }

    public void configure(long budgetMs, long downtimeAt, long refreshAt, long quizIntervalMs, long sampledAwayMs, Runnable onDone) {
        Runnable apply = () -> {
            guardQuizIntervalMs = quizIntervalMs;
            boolean away;
            synchronized (clockLock) {
                away = awayFromApp;
                guardAwayStart = sampledAwayMs >= 0 ? sampledAwayMs : awayMs;
            }
            QuizBreakClock clock = QuizBreakClock.current();
            if (clock != null) {
                clock.sample(System.currentTimeMillis(), TimeGuardReceiver.screenInUse(appContext), away);
                clock.configure(guardQuizIntervalMs);
            }
            guardBudgetMs = budgetMs;
            guardDowntimeAt = downtimeAt;
            guardRefreshAt = refreshAt;
            AlarmManager alarms = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
            if (alarms != null) {
                long wakeAt = nextGuardWakeAt(guardDowntimeAt, guardRefreshAt);
                if (wakeAt > 0) alarms.setWindow(AlarmManager.RTC, wakeAt, 60_000, downtimeAlarm());
                else alarms.cancel(downtimeAlarm());
            }
            armBudgetAlarm();
            armQuizBreakAlarm();
            if (away && TimeGuardService.shouldRun(guardBudgetMs, nextGuardWakeAt(guardDowntimeAt, guardRefreshAt), quizBreakRemaining())) {
                TimeGuardService.start(appContext);
            } else {
                TimeGuardService.stop(appContext);
            }
            if (clock != null) {
                if (onDone != null) onDone.run();
            } else {
                withQuizBreakClock(() -> {
                    boolean currentAway;
                    synchronized (clockLock) {
                        currentAway = awayFromApp;
                    }
                    sampleQuizBreak(System.currentTimeMillis(), TimeGuardReceiver.screenInUse(appContext), currentAway);
                    QuizBreakClock loaded = QuizBreakClock.current();
                    if (loaded != null) loaded.configure(guardQuizIntervalMs);
                    armQuizBreakAlarm();
                    if (currentAway && TimeGuardService.shouldRun(guardBudgetMs, nextGuardWakeAt(guardDowntimeAt, guardRefreshAt), quizBreakRemaining())) {
                        TimeGuardService.start(appContext);
                    }
                    if (onDone != null) onDone.run();
                });
            }
        };
        if (onDone == null && Looper.myLooper() == Looper.getMainLooper()) apply.run();
        else mainHandler.post(apply);
    }

    public UsageClockSnapshot readUsageClockNow(boolean ensureQuizClock) {
        long wall = System.currentTimeMillis();
        long monotonic = SystemClock.elapsedRealtime();
        boolean inUse = TimeGuardReceiver.screenInUse(appContext);
        long totalAway;
        long session;
        boolean away;
        synchronized (clockLock) {
            totalAway = awayMs;
            session = awaySession;
            away = awayFromApp;
        }
        QuizBreakClock clock = ensureQuizClock ? QuizBreakClock.get(appContext) : QuizBreakClock.current();
        if (clock != null) clock.sample(wall, inUse, away);
        PowerManager power = (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) appContext.getSystemService(Context.KEYGUARD_SERVICE);
        return new UsageClockSnapshot(
                wall,
                monotonic,
                usageForegroundSince,
                clock != null && clock.pending(),
                clock != null ? clock.generation() : 0L,
                totalAway,
                session,
                bootCount(),
                power != null && power.isInteractive(),
                keyguard != null && keyguard.isKeyguardLocked()
        );
    }

    public void withUsageClock(Consumer<UsageClockSnapshot> callback) {
        withQuizBreakClock(() -> callback.accept(readUsageClockNow(false)));
    }

    private void armBudgetAlarm() {
        AlarmManager alarms = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        boolean away;
        synchronized (clockLock) {
            away = awayFromApp;
        }
        if (away && guardBudgetMs >= 0) {
            alarms.setWindow(AlarmManager.RTC, System.currentTimeMillis() + guardBudgetMs, 60_000, budgetAlarm());
        } else {
            alarms.cancel(budgetAlarm());
        }
    }

    private void armQuizBreakAlarm() {
        AlarmManager alarms = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        boolean away;
        synchronized (clockLock) {
            away = awayFromApp;
        }
        long remaining = quizBreakRemaining();
        if (away && remaining >= 0) {
            alarms.setWindow(AlarmManager.RTC, System.currentTimeMillis() + remaining, 60_000, quizBreakAlarm());
        } else {
            alarms.cancel(quizBreakAlarm());
        }
    }

    private PendingIntent quizBreakAlarm() {
        return PendingIntent.getBroadcast(appContext, 2,
                new Intent(appContext, TimeGuardReceiver.class).setAction(TimeGuardReceiver.ACTION_QUIZ),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent downtimeAlarm() {
        return PendingIntent.getBroadcast(appContext, 0, new Intent(appContext, TimeGuardReceiver.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent budgetAlarm() {
        Intent intent = new Intent(appContext, TimeGuardReceiver.class).setAction(TimeGuardReceiver.ACTION_BUDGET);
        return PendingIntent.getBroadcast(appContext, 1, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
