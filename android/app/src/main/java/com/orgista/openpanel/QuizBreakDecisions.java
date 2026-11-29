package com.orgista.openpanel;

final class QuizBreakDecisions {
    private QuizBreakDecisions() {}

    static long armedRemaining(long interval, long remaining) {
        return interval > 0 ? remaining < 0 ? interval : remaining : -1;
    }

    static long replayFrom(long tick, long now) {
        return Math.min(now, Math.max(tick, now - 86_400_000));
    }

    static long advance(long used, long from, long to, boolean inUse, boolean away, long offSince, long midnight) {
        if (to < from) return used;
        if (midnight > from) used = 0;
        if (offSince > 0 && to - offSince >= 300_000) used = 0;
        return used + (inUse && away ? Math.max(0, to - Math.max(from, midnight)) : 0);
    }

    static boolean due(long used, long interval, boolean spent, boolean downtime) {
        return interval > 0 && used >= interval && !spent && !downtime;
    }
}
