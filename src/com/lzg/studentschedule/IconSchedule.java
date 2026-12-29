package com.lzg.studentschedule;

import java.util.Calendar;

/**
 * Pure time-of-day icon scheduling logic (no Android imports, so the
 * desktop 24h accelerated test in test/IconScheduleTest.java can run
 * it on a plain JVM). IconSwitcher delegates here.
 *
 * Periods (local time), index parallel to IconSwitcher.ALIASES:
 *   0 sleepy 06-09   1 reading 09-11   2 eating 11-13
 *   3 laptop 13-17   4 fun     17-19   5 library 19-23
 *   6 bedtime 23-01  7 allnight 01-06
 *
 * v1.21(beta) reliability rework (user: after the eating icon the
 * icon never changed again). Root cause chain: only the NEXT
 * boundary was armed, so one alarm swallowed by an OEM battery
 * saver meant no later boundary alarm existed at all. Now every
 * schedule arms ALL eight boundaries in the next 24 hours, the
 * armed-cache can no longer veto re-arming for more than 30
 * minutes, and a period change re-asserts the alias once even when
 * PackageManager already looks correct (launcher bitmap cache).
 */
public final class IconSchedule {
    private IconSchedule() {}

    /** Start hour of each period, parallel to IconSwitcher.ALIASES. */
    public static final int[] START_HOUR = {6, 9, 11, 13, 17, 19, 23, 1};
    /** End hour (exclusive) of each period. */
    public static final int[] END_HOUR = {9, 11, 13, 17, 19, 23, 1, 6};

    /** Re-arm alarms at least this often, cache or no cache. */
    public static final long REARM_AFTER_MS = 30L * 60_000L;

    public static int periodForHour(int hour) {
        if (hour >= 6 && hour < 9) return 0;
        if (hour >= 9 && hour < 11) return 1;
        if (hour >= 11 && hour < 13) return 2;
        if (hour >= 13 && hour < 17) return 3;
        if (hour >= 17 && hour < 19) return 4;
        if (hour >= 19 && hour < 23) return 5;
        if (hour >= 23 || hour < 1) return 6;
        return 7; // 01-06
    }

    /** Boundary instant (HH:00:05) for a period start at/after now. */
    static long boundaryAtOrAfter(int period, long nowMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, START_HOUR[period]);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 5);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }
        return cal.getTimeInMillis();
    }

    /** Next period boundary strictly after now. */
    public static long nextBoundaryMillis(long nowMs) {
        long best = Long.MAX_VALUE;
        for (int p = 0; p < START_HOUR.length; p++) {
            best = Math.min(best, boundaryAtOrAfter(p, nowMs));
        }
        return best;
    }

    /**
     * All eight period boundaries in the next 24 hours, indexed by
     * period. Arming every one of them means a single swallowed
     * alarm (OEM saver / freeze) cannot strand the icon: the next
     * boundary still has its own alarm.
     */
    public static long[] boundariesNext24h(long nowMs) {
        long[] out = new long[START_HOUR.length];
        for (int p = 0; p < START_HOUR.length; p++) {
            out[p] = boundaryAtOrAfter(p, nowMs);
        }
        return out;
    }

    /**
     * Whether scheduleNext must (re-)arm the boundary alarms.
     * The old cache vetoed re-arming whenever the next boundary was
     * unchanged, so alarms an OEM saver silently cancelled stayed
     * cancelled until the boundary passed. Now: force, a changed
     * boundary, or 30 minutes since the last arm all re-arm
     * (same PendingIntents, so re-arming is idempotent).
     */
    public static boolean shouldRearm(boolean force, long nextBoundary,
                                      long armedBoundary, long nowMs,
                                      long lastArmedAtMs) {
        if (force) return true;
        if (nextBoundary != armedBoundary) return true;
        return nowMs - lastArmedAtMs >= REARM_AFTER_MS;
    }

    /**
     * Whether calibrate should re-assert the enabled alias once as a
     * launcher-cache nudge: PackageManager already correct, but the
     * period changed since the last calibration we recorded, so the
     * launcher may still be showing the previous period's bitmap.
     * Never nudges twice for the same period (lastPeriod is updated
     * after every calibration), and never on first run (no record).
     */
    public static boolean shouldNudge(boolean pmCorrect, int lastPeriod,
                                      int period) {
        return pmCorrect && lastPeriod >= 0 && lastPeriod != period;
    }

    /** Delay before the one-shot launcher-cache re-assert. */
    public static final long REASSERT_DELAY_MS = 30_000L;

    /**
     * Whether a calibration that just wrote to PackageManager should
     * also schedule a one-shot re-assert ~30s later. Evidence
     * (2026-12-27 17:01-17:03): just past the 17:00 boundary the
     * user reopened the app and the desktop icon still did not
     * change, then it changed by itself shortly after — PM had
     * been written, but the launcher refreshed its cached bitmap
     * late. A delayed second write gives the launcher another
     * PACKAGE_CHANGED nudge. Scheduled after a real period switch
     * or a cache nudge; never after a forced re-assert itself, so
     * it cannot loop.
     */
    public static boolean shouldScheduleDelayedReassert(
            boolean changed, int enabledBefore, int period,
            boolean nudge, boolean force) {
        if (!changed || force) return false;
        return enabledBefore != period || nudge;
    }
}
