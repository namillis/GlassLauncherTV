package tv.glass.launcher;

/**
 * Pure rules for the Control Center's Sleep timer: the choices, and the time
 * left as the tile and the page show it. The timer itself runs in
 * {@link HomeButtonService}, which keeps running while other apps play and
 * puts the TV to sleep when it is due. Times are
 * {@code SystemClock.elapsedRealtime()} values; no Android state here, so it
 * is unit-tested on the JVM.
 */
final class SleepTimer {
    private SleepTimer() {}

    /** The choices on the Sleep timer page, in minutes. 0 is Off. */
    static final int[] CHOICES = {0, 15, 30, 45, 60, 90, 120};

    private static final long MINUTE_MS = 60_000L;

    /** When a timer set now for {@code minutes} is due; 0 (off) for 0 or less. */
    static long dueAt(int minutes, long now) {
        return minutes > 0 ? now + minutes * MINUTE_MS : 0L;
    }

    /** Whole minutes left, rounded up, so "1 min left" shows until it sleeps.
     *  0 when there is no timer or it is already due. */
    static int minutesLeft(long dueAt, long now) {
        if (dueAt <= 0L || dueAt <= now) return 0;
        return (int) ((dueAt - now + MINUTE_MS - 1) / MINUTE_MS);
    }

    /** Milliseconds until {@link #minutesLeft} next changes, so an open
     *  Control Center can redraw the tile then. -1 when there is no timer. */
    static long untilNextChange(long dueAt, long now) {
        if (dueAt <= 0L || dueAt <= now) return -1L;
        long left = dueAt - now;
        long rest = left % MINUTE_MS;
        return rest == 0L ? MINUTE_MS : rest;
    }

    /** A choice from {@link #CHOICES}, or 0 (Off) for anything else, so only
     *  the page's own values can start a timer. */
    static int checkedChoice(int minutes) {
        for (int c : CHOICES) if (c == minutes) return c;
        return 0;
    }
}
