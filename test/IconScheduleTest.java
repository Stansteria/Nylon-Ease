import com.lzg.studentschedule.IconSchedule;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Desktop accelerated 24h test for the time-of-day icon logic
 * (v1.21(beta): "after the eating icon it never changed again",
 * plus the 17:01 reopen-didn't-refresh / changed-by-itself-later
 * launcher-cache evidence). Pure JVM: IconSchedule has no Android
 * imports. Run via run_tests.sh.
 *
 * Simulates a full day minute by minute (1440 steps) and the
 * failure scenarios: a boundary alarm swallowed by an OEM saver,
 * the armed-cache veto, and a launcher serving a stale bitmap
 * after PackageManager was already written.
 */
public final class IconScheduleTest {
    private static int checks = 0;
    private static int failures = 0;

    private static void check(boolean cond, String what) {
        checks++;
        if (!cond) {
            failures++;
            System.out.println("FAIL: " + what);
        }
    }

    private static long at(int dayOffset, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.DECEMBER, 27, hour, minute, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_YEAR, dayOffset);
        return c.getTimeInMillis();
    }

    private static int expectedPeriod(int hour) {
        // 06-09 sleepy, 09-11 reading, 11-13 eating, 13-17 laptop,
        // 17-19 fun, 19-23 library, 23-01 bedtime, 01-06 allnight
        int[] table = {
            6, 7, 7, 7, 7, 7,       // 00-05
            0, 0, 0,                // 06-08
            1, 1,                   // 09-10
            2, 2,                   // 11-12
            3, 3, 3, 3,             // 13-16
            4, 4,                   // 17-18
            5, 5, 5, 5,             // 19-22
            6,                      // 23
        };
        return table[hour];
    }

    public static void main(String[] args) {
        // ---- 1. 1440 minutes: period mapping + next boundary ----
        long prevBoundary = -1;
        Set<Integer> periodsSeen = new TreeSet<Integer>();
        for (int minute = 0; minute < 1440; minute++) {
            int hour = minute / 60;
            long now = at(0, hour, minute % 60);
            int p = IconSchedule.periodForHour(hour);
            check(p == expectedPeriod(hour),
                    "period at " + hour + ":00 = " + p);
            periodsSeen.add(p);

            long nb = IconSchedule.nextBoundaryMillis(now);
            check(nb > now, "next boundary after now at minute " + minute);
            check(nb - now <= 5L * 3600_000L + 60_000L,
                    "next boundary within longest gap at minute " + minute);
            Calendar bc = Calendar.getInstance();
            bc.setTimeInMillis(nb);
            check(bc.get(Calendar.MINUTE) == 0
                            && bc.get(Calendar.SECOND) == 5,
                    "boundary is HH:00:05 at minute " + minute);
            boolean isStart = false;
            for (int h : IconSchedule.START_HOUR) {
                if (bc.get(Calendar.HOUR_OF_DAY) == h) isStart = true;
            }
            check(isStart, "boundary hour is a period start, minute "
                    + minute);
            // The period right after the boundary differs from now's
            // period unless we are exactly at a boundary minute.
            check(IconSchedule.periodForHour(bc.get(Calendar.HOUR_OF_DAY))
                            != p || minute % 60 == 0,
                    "boundary flips period, minute " + minute);
            check(nb >= prevBoundary,
                    "next boundary monotonic, minute " + minute);
            prevBoundary = nb;
        }
        check(periodsSeen.size() == 8, "all 8 periods occur in a day");

        // ---- 2. Armed set covers all 8 boundaries in next 24h ----
        int[][] probeTimes = {{0, 0}, {6, 0}, {11, 5}, {12, 59},
                {16, 59}, {17, 1}, {23, 59}};
        for (int[] t : probeTimes) {
            long now = at(0, t[0], t[1]);
            long[] b = IconSchedule.boundariesNext24h(now);
            check(b.length == 8, "8 boundaries armed at " + t[0] + ":" + t[1]);
            Set<Long> distinct = new HashSet<Long>();
            long min = Long.MAX_VALUE;
            for (int p = 0; p < 8; p++) {
                distinct.add(b[p]);
                min = Math.min(min, b[p]);
                check(b[p] > now && b[p] <= now + 24L * 3600_000L + 60_000L,
                        "boundary p" + p + " within 24h at " + t[0] + ":" + t[1]);
                Calendar bc = Calendar.getInstance();
                bc.setTimeInMillis(b[p]);
                check(bc.get(Calendar.HOUR_OF_DAY)
                                == IconSchedule.START_HOUR[p],
                        "boundary p" + p + " at its start hour");
            }
            check(distinct.size() == 8, "boundaries distinct");
            check(min == IconSchedule.nextBoundaryMillis(now),
                    "nearest armed == next boundary");
        }

        // ---- 3. 13:00 alarm swallowed: icon must leave eating ----
        // Armed at 11:05 (eating). OEM saver eats the 13:00 alarm.
        long armedAt = at(0, 11, 5);
        long[] armed = IconSchedule.boundariesNext24h(armedAt);
        Set<Long> liveAlarms = new HashSet<Long>();
        for (long b : armed) liveAlarms.add(b);
        liveAlarms.remove(at(0, 13, 0) + 5_000L); // swallowed
        check(liveAlarms.contains(at(0, 17, 0) + 5_000L),
                "17:00 alarm still armed after 13:00 swallowed");
        check(liveAlarms.contains(at(0, 19, 0) + 5_000L),
                "19:00 alarm still armed after 13:00 swallowed");
        // Alarm-only chain: pm stays eating until the 17:00 alarm,
        // then calibration flips it to fun — not stuck forever.
        int pm = 2; // eating
        for (int minute = 11 * 60 + 5; minute < 20 * 60; minute++) {
            long now = at(0, minute / 60, minute % 60);
            if (liveAlarms.contains(now + 5_000L)
                    || liveAlarms.contains(now)) {
                pm = IconSchedule.periodForHour(minute / 60);
            }
            if (minute == 16 * 60 + 59) {
                check(pm == 2, "still eating at 16:59 (13:00 lost)");
            }
            if (minute == 17 * 60 + 1) {
                check(pm == 4, "flipped to fun at 17:00 alarm");
            }
            if (minute == 19 * 60 + 1) {
                check(pm == 5, "flipped to library at 19:00 alarm");
            }
        }
        // Job chain (15-min periodic) heals it far sooner: by 13:15.
        pm = 2;
        for (long t = armedAt; t <= at(0, 14, 0); t += 15L * 60_000L) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(t);
            pm = IconSchedule.periodForHour(c.get(Calendar.HOUR_OF_DAY));
            if (t >= at(0, 13, 0)) break;
        }
        check(pm == 3, "15-min job flips eating->laptop by 13:15");

        // ---- 4. Armed-cache can no longer veto re-arming ----
        long nb = IconSchedule.nextBoundaryMillis(at(0, 11, 5));
        check(IconSchedule.shouldRearm(true, nb, nb, at(0, 11, 6),
                at(0, 11, 5)), "force always re-arms");
        check(IconSchedule.shouldRearm(false, nb + 3600_000L, nb,
                at(0, 11, 6), at(0, 11, 5)), "boundary change re-arms");
        check(!IconSchedule.shouldRearm(false, nb, nb, at(0, 11, 34),
                at(0, 11, 5)), "same boundary, 29min: no re-arm");
        check(IconSchedule.shouldRearm(false, nb, nb, at(0, 11, 35),
                at(0, 11, 5)), "same boundary, 30min: re-arm");

        // ---- 5. Launcher-cache nudge + delayed re-assert ----
        // 17:01 evidence: boundary alarm already wrote PM=fun, the
        // launcher still shows eating; reopening the app calibrates
        // (nudge write) but the desktop does not refresh instantly;
        // the +30s re-assert refreshes it.
        int pmPeriod = 4;        // fun, already correct in PM
        int launcherShown = 2;   // eating bitmap still on desktop
        int lastPeriod = 2;      // last calibration was eating
        boolean pmCorrect = pmPeriod == 4;
        boolean nudge = IconSchedule.shouldNudge(pmCorrect, lastPeriod, 4);
        check(nudge, "period change + PM correct => nudge");
        boolean wrote = nudge;
        // Model: the nudge write alone does not refresh the launcher.
        check(launcherShown == 2, "desktop still stale right after reopen");
        boolean delayed = IconSchedule.shouldScheduleDelayedReassert(
                wrote, pmPeriod, 4, nudge, false);
        check(delayed, "delayed +30s re-assert scheduled after nudge");
        // +30s: forced re-assert write; launcher refreshes.
        launcherShown = pmPeriod;
        check(launcherShown == 4, "desktop shows fun after re-assert");
        check(!IconSchedule.shouldScheduleDelayedReassert(
                        true, 4, 4, false, true),
                "forced re-assert does not schedule another (no loop)");
        // Same period again: no nudge, no write, launcher calm.
        check(!IconSchedule.shouldNudge(true, 4, 4),
                "same period: no nudge");
        check(!IconSchedule.shouldNudge(true, -1, 4),
                "first run (no record): no nudge");
        check(!IconSchedule.shouldNudge(false, 2, 4),
                "PM wrong: normal switch, not a nudge");
        // Real switch also schedules the delayed re-assert.
        check(IconSchedule.shouldScheduleDelayedReassert(
                        true, 2, 3, false, false),
                "real switch eating->laptop schedules re-assert");
        check(!IconSchedule.shouldScheduleDelayedReassert(
                        false, 3, 3, false, false),
                "no write: no re-assert");

        // ---- 6. Full-day state machine: alarms + job + nudge ----
        // Every minute: boundary alarms and 15-min job ticks
        // calibrate; PM must match the period at all times after
        // 13:00-style single-alarm loss, with bounded writes.
        pm = IconSchedule.periodForHour(0);
        lastPeriod = pm;
        int writes = 0;
        long[] dayArmed = IconSchedule.boundariesNext24h(at(0, 0, 0));
        Set<Long> dayAlarms = new HashSet<Long>();
        for (long b : dayArmed) dayAlarms.add(b);
        dayAlarms.remove(at(0, 13, 0) + 5_000L); // lose one alarm
        for (int minute = 0; minute < 1440; minute++) {
            long now = at(0, minute / 60, minute % 60);
            boolean trigger = dayAlarms.contains(now + 5_000L)
                    || minute % 15 == 0; // job tick
            if (!trigger) continue;
            int want = IconSchedule.periodForHour(minute / 60);
            boolean correct = pm == want;
            boolean n = IconSchedule.shouldNudge(correct, lastPeriod, want);
            if (!correct || n) {
                writes++;
                pm = want;
            }
            lastPeriod = want;
            check(pm == want, "PM correct at minute " + minute);
        }
        check(writes <= 12,
                "bounded writes over a day (got " + writes + ")");

        System.out.println("IconScheduleTest: " + checks + " checks, "
                + failures + " failures");
        if (failures > 0) System.exit(1);
        System.out.println("IconScheduleTest OK (1440-minute accelerated day)");
    }
}
