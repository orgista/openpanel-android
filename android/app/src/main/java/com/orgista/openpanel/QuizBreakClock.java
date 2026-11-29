package com.orgista.openpanel;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.util.Calendar;
import java.util.List;

/** Persisted separately from the daily budget: time in OpenPanel does not count toward a break. */
final class QuizBreakClock {
    private static volatile QuizBreakClock instance;
    private final SharedPreferences prefs;
    private final Context context;
    private final QuizBreakState state;

    /** Call only from a worker: the first load replays Android's usage log. */
    static synchronized QuizBreakClock get(Context context) {
        if (instance == null) instance = new QuizBreakClock(context.getApplicationContext());
        return instance;
    }

    static QuizBreakClock current() { return instance; }

    private QuizBreakClock(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("quiz_break", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long persistedTick = prefs.getLong("tick", now);
        long from = QuizBreakDecisions.replayFrom(persistedTick, now);
        state = new QuizBreakState(prefs.getLong("used", 0), persistedTick, prefs.getLong("offSince", 0),
                prefs.getBoolean("inUse", false), prefs.getBoolean("away", false), prefs.getLong("generation", 0));
        state.truncateReplay(from, midnight(from));
        boolean wasArmed = prefs.getLong("interval", 0) > 0;
        if (!wasArmed) state.used = 0;
        List<long[]> events = wasArmed ? ScreenUseLog.events(context, from, now) : null;
        boolean screenOn = persistedTick == from && (state.inUse || state.offSince == 0);
        boolean locked = !state.inUse && screenOn;
        if (events != null) {
            for (long[] event : events) {
                int type = (int) event[1];
                state.replay(event[0], midnight(event[0]));
                if (type == ScreenUseLog.SCREEN_OFF) { state.offSince = event[0]; screenOn = false; }
                if (type == ScreenUseLog.SCREEN_ON) { state.offSince = 0; screenOn = true; }
                if (type == ScreenUseLog.LOCKED) locked = true;
                if (type == ScreenUseLog.UNLOCKED) { locked = false; screenOn = true; state.offSince = 0; }
                if (type == ScreenUseLog.FOREGROUND) state.away = event[2] == 0;
                state.inUse = screenOn && !locked;
            }
        } else {
            // Without a usage log, do not treat a dead process's entire gap as game time.
            state.inUse = false;
        }
        state.replay(now, midnight(now));
        state.startLive(now, SystemClock.elapsedRealtime());
        save();
    }

    private static long midnight(long now) {
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(now);
        day.set(Calendar.HOUR_OF_DAY, 0); day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0); day.set(Calendar.MILLISECOND, 0);
        return day.getTimeInMillis();
    }

    synchronized void sample(long now, boolean screenInUse, boolean isAway) {
        android.os.PowerManager power = (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
        state.sample(now, SystemClock.elapsedRealtime(), screenInUse, isAway,
                power != null && power.isInteractive(), midnight(now));
        save();
    }

    synchronized void configure(long value) { state.configure(value); save(); }
    synchronized void complete() { state.complete(); save(); }
    synchronized long generation() { return state.generation; }
    synchronized boolean pending() { return state.pending && state.interval > 0; }
    synchronized long remaining() { return state.remaining(); }

    private void save() {
        prefs.edit().putLong("generation", state.generation).putLong("used", state.used).putLong("tick", state.tick).putLong("offSince", state.offSince)
                .putLong("interval", state.interval).putBoolean("inUse", state.inUse).putBoolean("away", state.away)
                .putBoolean("pending", state.pending).apply();
    }
}
