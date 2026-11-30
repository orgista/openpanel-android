package com.orgista.openpanel;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Screen-on, unlocked time from Android's own usage log, for stretches when OpenPanel's process was not running. */
final class ScreenUseLog {
    static final int FOREGROUND = 1;
    static final int SCREEN_ON = 15, SCREEN_OFF = 16, LOCKED = 17, UNLOCKED = 18;

    private ScreenUseLog() {}

    static long inUseMs(Context context, long from, long to, boolean inUseAtFrom) {
        List<long[]> events = events(context, QuizBreakDecisions.replayFrom(from, to), to);
        return events == null ? 0 : inUseMs(events, from, to, inUseAtFrom);
    }

    static List<long[]> events(Context context, long from, long to) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || to <= from) return null;
        UsageStatsManager usage = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usage == null) return null;
        List<long[]> events = new ArrayList<>();
        try {
            UsageEvents log = usage.queryEvents(from, to);
            UsageEvents.Event event = new UsageEvents.Event();
            while (log.hasNextEvent()) {
                log.getNextEvent(event);
                int type = event.getEventType();
                if (isRelevantEvent(type)) events.add(new long[] {event.getTimeStamp(), type,
                        context.getPackageName().equals(event.getPackageName()) ? 1 : 0});
            }
        } catch (SecurityException e) {
            Log.w("OpenPanel", "Usage access not granted; time while OpenPanel was stopped is not counted", e);
            return null;
        }
        return events;
    }

    static boolean isRelevantEvent(int type) {
        return type == FOREGROUND || type == SCREEN_ON || type == SCREEN_OFF || type == LOCKED || type == UNLOCKED;
    }

    /** Each event is {time, type}, in time order; other event types are ignored. */
    static long inUseMs(List<long[]> events, long from, long to, boolean inUseAtFrom) {
        long boundedFrom = QuizBreakDecisions.replayFrom(from, to);
        boolean on = inUseAtFrom && boundedFrom == from, locked = false;
        from = boundedFrom;
        long since = from, total = 0;
        for (long[] event : events) {
            long at = Math.max(from, Math.min(to, event[0]));
            if (on && !locked) total += at - since;
            since = at;
            switch ((int) event[1]) {
                case SCREEN_ON: on = true; break;
                case SCREEN_OFF: on = false; break;
                case LOCKED: locked = true; break;
                case UNLOCKED: on = true; locked = false; break;
                default: break;
            }
        }
        if (on && !locked) total += to - since;
        return total;
    }
}
