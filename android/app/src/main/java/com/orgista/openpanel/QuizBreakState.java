package com.orgista.openpanel;

/** Clock state kept separate from Android storage and usage-log access. */
final class QuizBreakState {
    long used, tick, offSince, interval, generation;
    boolean inUse, away, pending;
    private long elapsedTick, offElapsed;

    QuizBreakState(long used, long tick, long offSince, boolean inUse, boolean away, long generation) {
        this.used = used;
        this.tick = tick;
        this.offSince = offSince;
        this.inUse = inUse;
        this.away = away;
        this.generation = generation;
        // The runtime configures the interval after loading the clock.
    }

    void truncateReplay(long from, long midnight) {
        if (from != tick) {
            inUse = false;
            replay(from, midnight);
        }
    }

    void startLive(long now, long elapsed) {
        elapsedTick = elapsed;
        offElapsed = offSince > 0 ? elapsed - Math.max(0, now - offSince) : 0;
        tick = now;
    }

    void replay(long now, long midnight) {
        resetIfNeeded(midnight > tick || offSince > 0 && now - offSince >= 300_000);
        used = QuizBreakDecisions.advance(used, tick, now, inUse, away, offSince, midnight);
        tick = now;
    }

    void sample(long now, long elapsed, boolean screenInUse, boolean isAway, boolean screenOn, long midnight) {
        long delta = Math.max(0, Math.min(elapsed - elapsedTick, 2 * TimeGuardController.TICK_MS));
        boolean newDay = midnight > tick;
        resetIfNeeded(newDay || offSince > 0 && elapsed - offElapsed >= 300_000);
        if (newDay) delta = Math.min(delta, Math.max(0, now - midnight));
        if (interval > 0 && inUse && away) used += delta;
        tick = now;
        elapsedTick = elapsed;
        if (!screenOn && offSince == 0) { offSince = now; offElapsed = elapsed; }
        if (screenOn) offSince = 0;
        inUse = screenInUse;
        away = isAway;
        if (QuizBreakDecisions.due(used, interval, false, false)) pending = true;
    }

    private void resetIfNeeded(boolean reset) {
        if (reset && (used > 0 || pending)) { used = 0; pending = false; generation++; }
    }

    void configure(long value) {
        interval = Math.max(0, value);
        if (interval == 0) { used = 0; pending = false; }
        if (QuizBreakDecisions.due(used, interval, false, false)) pending = true;
    }

    void complete() { used = 0; pending = false; generation++; }
    long remaining() { return interval > 0 ? pending ? 0 : Math.max(0, interval - used) : -1; }
}
