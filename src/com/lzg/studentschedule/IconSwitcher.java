package com.lzg.studentschedule;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.SharedPreferences;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.util.Calendar;

/**
 * Time-of-day launcher icon: eight activity-aliases, one per Nylon
 * mood. Exactly one alias is enabled at a time; we calibrate on app
 * launch/resume and arm an exact alarm for the next period boundary
 * so the icon flips by itself even if the app is not opened.
 *
 * Periods (local time):
 *   06-09 sleepy   09-11 reading   11-13 eating   13-17 laptop
 *   17-19 fun      19-23 library   23-01 bedtime  01-06 allnight
 *
 * v0.10(beta) reliability rework (user: icon sometimes never flips,
 * and switching occasionally crashes the app):
 *  - The new alias is enabled FIRST and the old ones disabled only
 *    afterwards, so there is never a moment with zero launcher
 *    entries (the old loop disabled in index order, which could
 *    leave no entry at all mid-switch; some OEM launchers then
 *    drop the icon or kill the task rooted at the disabled alias).
 *  - Every setComponentEnabledSetting carries DONT_KILL_APP and the
 *    whole switch is wrapped in try/catch: icon cosmetics must
 *    never crash the app.
 *  - No static "already applied" cache: apply() always compares
 *    against the real PackageManager state and only writes on
 *    mismatch. The old static cache meant that if the system/OEM
 *    reset component states (package replace, launcher cleanup),
 *    a long-lived process believed the icon was correct forever.
 *  - Exact alarms: USE_EXACT_ALARM (auto-granted, declared in the
 *    manifest) + setExactAndAllowWhileIdle. The old inexact
 *    setAndAllowWhileIdle alarm is batched/deferred by Doze and
 *    OEM battery savers, sometimes by hours — that is why eating /
 *    study icons "did not change at the time". A second backup
 *    alarm 2 minutes after the boundary covers OEMs that drop the
 *    first one. Degrades to inexact if exact is unavailable.
 *  - scheduleNext() is cached: onResume no longer re-arms alarms
 *    (and wakes the alarm service) when the boundary is unchanged.
 *
 * v0.17(beta) tablet hardening (user: the tablet icon never
 * updates, phone is fine). Root-cause judgement: the alias logic
 * itself was already correct (real-state compare, enable-first),
 * so on the tablet one of these system/OEM layers is eating the
 * update — (a) the boundary alarm / boot broadcast never runs
 * because the OEM battery saver froze the app or autostart is off
 * (very common on tablets that sit unused for days; a force-stopped
 * or frozen app receives NO alarms or broadcasts at all), (b) the
 * exact-alarm permission is off on that device, (c) PackageManager
 * state is right but the OEM launcher serves a cached icon bitmap
 * (or the user pinned a shortcut, which never follows alias
 * changes), or (d) the app was simply never opened and has no
 * widget, so no calibration ever ran. Measures:
 *  - Many more calibration triggers, all cheap and write-only-on-
 *    mismatch: boundary exact alarm + backups at +2min/+15min,
 *    BOOT_COMPLETED / LOCKED_BOOT_COMPLETED, USER_PRESENT
 *    (unlock), TIME_SET / TIMEZONE_CHANGED / DATE_CHANGED,
 *    MY_PACKAGE_REPLACED (overlay install), app foreground
 *    (onCreate/onResume + per-minute while foregrounded), and
 *    every widget update (30-min period wakes the app even if it
 *    is never opened — as long as a widget is placed).
 *  - scheduleNext(force) on boot/unlock/clock/package triggers:
 *    the static armed-boundary cache must not stop us re-arming
 *    alarms an OEM saver silently cancelled.
 *  - After every switch the PackageManager state is re-read and
 *    verified; one retry if it did not stick.
 *  - Manual calibration entry point calibrate(force=true)
 *    (the Settings card UI was removed in 0.18 at user request):
 *    fixes a mismatch, or — if already correct — re-asserts the
 *    enabled state once so the launcher gets a fresh
 *    PACKAGE_CHANGED nudge to drop its cached bitmap. This is the
 *    ONLY path that writes when already correct, and only on an
 *    explicit tap; automatic paths never write on match, so the
 *    launcher is not churned.
 *  - Settings shows the current period, its icon, the alias
 *    PackageManager actually has enabled and the exact-alarm
 *    permission state, plus the OEM autostart/battery hint — so
 *    "icon wrong" can be told apart from "launcher cache" on the
 *    device itself.
 *
 * v1.21(beta) (user: after the eating icon it never changed
 * again). The chain had three single points of failure, all fixed
 * in IconSchedule + here: (a) only the NEXT boundary was armed, so
 * one alarm swallowed by an OEM saver left no later alarm at all —
 * now all eight boundaries in the next 24h are armed, each with
 * its own PendingIntent; (b) the armed-boundary cache vetoed
 * re-arming on the non-force path, so silently cancelled alarms
 * stayed cancelled — now re-arming also happens when 30 minutes
 * have passed since the last arm; (c) a launcher serving a cached
 * bitmap was never nudged on automatic paths — now a period change
 * since the last recorded calibration re-asserts the alias once.
 * Plus (d) an independent persisted 15-minute JobScheduler chain
 * (IconJobService) that self-heals a missed boundary even if every
 * alarm is swallowed.
 */
public final class IconSwitcher {
    private IconSwitcher() {}

    private static final String TAG = "IconSwitcher";

    static final String[] ALIASES = {
            ".IconSleepy", ".IconReading", ".IconEating", ".IconLaptop",
            ".IconFun", ".IconLibrary", ".IconBedtime", ".IconAllnight",
    };
    /** Start/end hours live in IconSchedule (pure, desktop-tested). */
    private static final int[] START_HOUR = IconSchedule.START_HOUR;
    private static final int[] END_HOUR = IconSchedule.END_HOUR;
    /** Display names, parallel to ALIASES (Settings preview). */
    public static final String[] PERIOD_NAMES = {
            "犯困尼龙", "看书尼龙", "干饭尼龙", "看电脑尼龙",
            "娱乐尼龙", "图书馆尼龙", "睡觉尼龙", "通宵代码尼龙",
    };
    /** The alias enabled by default in the manifest (before first run). */
    private static final int MANIFEST_DEFAULT = 3; // IconLaptop
    private static long armedBoundaryMs = -1;
    private static long lastArmedAtMs = 0;
    private static final String PREFS = "icon_state";
    private static final String KEY_LAST_PERIOD = "last_period";
    private static final int JOB_ID = 6200;

    public static int periodForHour(int hour) {
        return IconSchedule.periodForHour(hour);
    }

    public static int currentPeriod() {
        return periodForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
    }

    /** "06:00–09:00" style range for a period. */
    public static String periodRange(int period) {
        return String.format("%02d:00–%02d:00",
                START_HOUR[period], END_HOUR[period]);
    }

    /** Launcher icon resource for a period (Settings preview). */
    public static int iconRes(int period) {
        switch (period) {
            case 0: return R.mipmap.ic_nylon_sleepy;
            case 1: return R.mipmap.ic_nylon_reading;
            case 2: return R.mipmap.ic_nylon_eating;
            case 4: return R.mipmap.ic_nylon_fun;
            case 5: return R.mipmap.ic_nylon_library;
            case 6: return R.mipmap.ic_nylon_bedtime;
            case 7: return R.mipmap.ic_nylon_allnight;
            case 3:
            default: return R.mipmap.ic_nylon_laptop;
        }
    }

    /** Outcome of one calibration, for the Settings status line. */
    public static final class Result {
        public int period;          // period that should be showing
        public int enabledBefore;   // alias PM had enabled (-1 = none/many)
        public boolean changed;     // we wrote to PackageManager
        public boolean verified;    // PM state re-read == desired
    }

    /** Enable the current period's alias, disable the rest, re-arm alarm. */
    public static synchronized void applyAndSchedule(Context ctx) {
        applyAndSchedule(ctx, false);
    }

    /**
     * @param forceRearm re-arm boundary alarms even if this process
     *        believes they are already armed (boot / unlock / clock
     *        change / package replaced: an OEM saver may have
     *        cancelled them behind our back).
     */
    public static synchronized void applyAndSchedule(Context ctx,
                                                     boolean forceRearm) {
        try {
            apply(ctx);
        } catch (Throwable t) {
            // Icon switching must never take the app down.
            Log.w(TAG, "apply failed", t);
        }
        try {
            scheduleNext(ctx, forceRearm);
        } catch (Throwable t) {
            Log.w(TAG, "scheduleNext failed", t);
        }
        try {
            ensureJob(ctx);
        } catch (Throwable t) {
            Log.w(TAG, "ensureJob failed", t);
        }
    }

    public static synchronized void apply(Context ctx) {
        calibrate(ctx, false);
    }

    /**
     * Compare against the real PackageManager state and write only
     * on mismatch (force=true additionally re-asserts the enabled
     * state once when already correct — manual Settings tap only,
     * to nudge a launcher serving a cached bitmap). After writing,
     * re-read and verify; retry once if the state did not stick.
     */
    public static synchronized Result calibrate(Context ctx, boolean force) {
        Result r = new Result();
        r.period = currentPeriod();
        PackageManager pm = ctx.getPackageManager();
        ComponentName[] names = componentNames(ctx);
        boolean[] effective = effectiveStates(pm, names);
        r.enabledBefore = singleEnabled(effective);
        boolean correct = isCorrect(effective, r.period);
        // Launcher-cache nudge (v1.21(beta)): PM already correct but
        // the period changed since our last recorded calibration —
        // the launcher may still show the old bitmap, so re-assert
        // once. Same period as last time: never write, stay calm.
        boolean nudge = IconSchedule.shouldNudge(
                correct, lastPeriod(ctx), r.period);
        if (correct && !force && !nudge) {
            r.verified = true;
            rememberPeriod(ctx, r.period);
            return r; // touch nothing: launcher stays calm
        }
        writeState(pm, names, effective, r.period,
                (force || nudge) && correct);
        r.changed = true;
        // Verify against a fresh read; some OEM builds drop the
        // first write when the app is in a restricted bucket.
        boolean[] after = effectiveStates(pm, names);
        if (!isCorrect(after, r.period)) {
            Log.w(TAG, "icon state did not stick, retrying once");
            writeState(pm, names, after, r.period, false);
            after = effectiveStates(pm, names);
        }
        r.verified = isCorrect(after, r.period);
        rememberPeriod(ctx, r.period);
        if (IconSchedule.shouldScheduleDelayedReassert(
                r.changed, r.enabledBefore, r.period, nudge, force)) {
            scheduleDelayedReassert(ctx);
        }
        Log.i(TAG, "calibrate period=" + r.period + " before="
                + r.enabledBefore + " changed=" + r.changed
                + " nudge=" + nudge + " verified=" + r.verified);
        return r;
    }

    /** Last period we calibrated for, or -1 (none / storage locked). */
    private static int lastPeriod(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getInt(KEY_LAST_PERIOD, -1);
        } catch (Throwable t) {
            // Direct-boot before first unlock: credential storage is
            // unavailable. Treat as no record (no nudge) rather
            // than failing the calibration.
            return -1;
        }
    }

    private static void rememberPeriod(Context ctx, int period) {
        try {
            SharedPreferences.Editor e = ctx.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE).edit();
            e.putInt(KEY_LAST_PERIOD, period);
            e.apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * One-shot +30s re-assert after a period switch (see
     * IconSchedule.shouldScheduleDelayedReassert): PM is already
     * written, this only nudges a launcher still serving the old
     * bitmap. Exact alarm to IconSwitchReceiver with a distinct
     * action; a second switch inside 30s simply overwrites it.
     */
    private static void scheduleDelayedReassert(Context ctx) {
        try {
            AlarmManager am = (AlarmManager)
                    ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            armAction(ctx, am, 6300,
                    System.currentTimeMillis()
                            + IconSchedule.REASSERT_DELAY_MS,
                    "com.lzg.studentschedule.ICON_REASSERT");
        } catch (Throwable ignored) {
        }
    }

    /** Delayed re-assert entry (receiver): force-write once, re-arm. */
    public static synchronized void reassert(Context ctx) {
        try {
            calibrate(ctx, true);
        } catch (Throwable t) {
            Log.w(TAG, "reassert failed", t);
        }
        try {
            scheduleNext(ctx, false);
            ensureJob(ctx);
        } catch (Throwable ignored) {
        }
    }

    /** Alias index PackageManager currently has enabled, or -1. */
    public static synchronized int enabledPeriod(Context ctx) {
        try {
            return singleEnabled(effectiveStates(
                    ctx.getPackageManager(), componentNames(ctx)));
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Whether exact boundary alarms can be scheduled on this device. */
    public static boolean canScheduleExact(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT < 31) return true;
            AlarmManager am = (AlarmManager)
                    ctx.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Throwable t) {
            return false;
        }
    }

    private static ComponentName[] componentNames(Context ctx) {
        ComponentName[] names = new ComponentName[ALIASES.length];
        for (int i = 0; i < ALIASES.length; i++) {
            names[i] = new ComponentName(ctx,
                    "com.lzg.studentschedule" + ALIASES[i]);
        }
        return names;
    }

    private static boolean[] effectiveStates(PackageManager pm,
                                             ComponentName[] names) {
        boolean[] effective = new boolean[ALIASES.length];
        for (int i = 0; i < ALIASES.length; i++) {
            int state = pm.getComponentEnabledSetting(names[i]);
            effective[i] =
                    state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                            && i == MANIFEST_DEFAULT);
        }
        return effective;
    }

    private static boolean isCorrect(boolean[] effective, int want) {
        if (!effective[want]) return false;
        for (int i = 0; i < effective.length; i++) {
            if (i != want && effective[i]) return false;
        }
        return true;
    }

    private static int singleEnabled(boolean[] effective) {
        int found = -1;
        for (int i = 0; i < effective.length; i++) {
            if (effective[i]) {
                if (found >= 0) return -1; // more than one enabled
                found = i;
            }
        }
        return found;
    }

    private static void writeState(PackageManager pm, ComponentName[] names,
                                   boolean[] effective, int want,
                                   boolean reassert) {
        // 1) Enable the new entry first — at no instant is the app
        //    without a launcher entry. (reassert: write ENABLED
        //    even though it already is, purely as a launcher
        //    cache nudge on explicit manual calibration.)
        if (!effective[want] || reassert) {
            pm.setComponentEnabledSetting(names[want],
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        }
        // 2) Only then disable the others.
        for (int i = 0; i < ALIASES.length; i++) {
            if (i != want && effective[i]) {
                pm.setComponentEnabledSetting(names[i],
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            }
        }
    }

    /** Next period boundary strictly after now. */
    static long nextBoundaryMillis(long nowMs) {
        return IconSchedule.nextBoundaryMillis(nowMs);
    }

    public static synchronized void scheduleNext(Context ctx) {
        scheduleNext(ctx, false);
    }

    public static synchronized void scheduleNext(Context ctx, boolean force) {
        long now = System.currentTimeMillis();
        long at = nextBoundaryMillis(now);
        if (!IconSchedule.shouldRearm(force, at, armedBoundaryMs,
                now, lastArmedAtMs)) {
            return; // armed recently for this boundary
        }
        AlarmManager am = (AlarmManager)
                ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        // Arm EVERY boundary in the next 24h (v1.21(beta)), each
        // with its own PendingIntent: if an OEM saver swallows the
        // 13:00 alarm, 17:00/19:00/... still exist and flip the
        // icon out of the eating period. Re-arming overwrites the
        // same PendingIntents, so this stays idempotent.
        long[] boundaries = IconSchedule.boundariesNext24h(now);
        for (int p = 0; p < boundaries.length; p++) {
            arm(ctx, am, 6100 + p, boundaries[p]);
        }
        // Dual insurance for the NEAREST boundary (v1.20 beta):
        // setAlarmClock is the one alarm class Doze/OEM savers may
        // not defer at all. Same boundary, separate PendingIntent;
        // whichever fires first flips the icon, the rest no-op.
        armAlarmClock(ctx, am, at);
        // Backups in case an OEM battery saver drops or indefinitely
        // defers the nearest boundary alarm: +1/+5/+15min. Each
        // firing re-calibrates (write-only-on-mismatch) and re-arms,
        // so extra firings are harmless.
        arm(ctx, am, 6002, at + 60_000L);
        arm(ctx, am, 6004, at + 300_000L);
        arm(ctx, am, 6003, at + 900_000L);
        armedBoundaryMs = at;
        lastArmedAtMs = now;
    }

    /**
     * Independent trigger chain (v1.21(beta)): persisted periodic
     * job every 15 minutes (the platform minimum). Idempotent —
     * if the job is already pending it is left alone.
     */
    static void ensureJob(Context ctx) {
        JobScheduler js = (JobScheduler)
                ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        if (js.getPendingJob(JOB_ID) != null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID,
                new ComponentName(ctx, IconJobService.class))
                .setPeriodic(15L * 60_000L, 5L * 60_000L)
                .setPersisted(true)
                .build();
        js.schedule(job);
    }

    /** Alarm-clock-class alarm for the boundary (never deferred). */
    private static void armAlarmClock(Context ctx, AlarmManager am,
                                      long at) {
        try {
            Intent intent = new Intent(ctx, IconSwitchReceiver.class);
            intent.setAction("com.lzg.studentschedule.ICON_SWITCH");
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 6000,
                    intent, PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            Intent show = new Intent(ctx, MainActivity.class);
            PendingIntent showPi = PendingIntent.getActivity(ctx, 6000,
                    show, PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(
                    new AlarmManager.AlarmClockInfo(at, showPi), pi);
        } catch (Exception ignored) {
            // Exact+allowWhileIdle above still covers the boundary.
        }
    }

    private static void arm(Context ctx, AlarmManager am,
                            int requestCode, long at) {
        armAction(ctx, am, requestCode, at,
                "com.lzg.studentschedule.ICON_SWITCH");
    }

    private static void armAction(Context ctx, AlarmManager am,
                                  int requestCode, long at,
                                  String action) {
        Intent intent = new Intent(ctx, IconSwitchReceiver.class);
        intent.setAction(action);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, requestCode,
                intent, PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, at, pi);
                return;
            }
        } catch (SecurityException ignored) {
            // fall through to inexact
        }
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (Exception ignored) {
        }
    }
}
