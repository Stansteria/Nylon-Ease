package com.lzg.studentschedule;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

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
 */
public final class IconSwitcher {
    private IconSwitcher() {}

    static final String[] ALIASES = {
            ".IconSleepy", ".IconReading", ".IconEating", ".IconLaptop",
            ".IconFun", ".IconLibrary", ".IconBedtime", ".IconAllnight",
    };
    /** Start hour of each period, parallel to ALIASES. */
    private static final int[] START_HOUR = {6, 9, 11, 13, 17, 19, 23, 1};
    /** The alias enabled by default in the manifest (before first run). */
    private static final int MANIFEST_DEFAULT = 3; // IconLaptop
    private static long armedBoundaryMs = -1;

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

    /** Enable the current period's alias, disable the rest, re-arm alarm. */
    public static synchronized void applyAndSchedule(Context ctx) {
        try {
            apply(ctx);
        } catch (Throwable ignored) {
            // Icon switching must never take the app down.
        }
        try {
            scheduleNext(ctx);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void apply(Context ctx) {
        int want = periodForHour(
                Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
        PackageManager pm = ctx.getPackageManager();
        ComponentName[] names = new ComponentName[ALIASES.length];
        boolean[] effective = new boolean[ALIASES.length];
        for (int i = 0; i < ALIASES.length; i++) {
            names[i] = new ComponentName(ctx,
                    "com.lzg.studentschedule" + ALIASES[i]);
            int state = pm.getComponentEnabledSetting(names[i]);
            effective[i] =
                    state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                            && i == MANIFEST_DEFAULT);
        }
        // Already exactly right: touch nothing (launcher stays calm,
        // no icon refresh, no wakeups).
        boolean correct = effective[want];
        for (int i = 0; i < ALIASES.length && correct; i++) {
            if (i != want && effective[i]) correct = false;
        }
        if (correct) return;
        // 1) Enable the new entry first — at no instant is the app
        //    without a launcher entry.
        if (!effective[want]) {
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
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMs);
        long best = Long.MAX_VALUE;
        for (int h : START_HOUR) {
            Calendar c = (Calendar) cal.clone();
            c.set(Calendar.HOUR_OF_DAY, h);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 5);
            c.set(Calendar.MILLISECOND, 0);
            if (c.getTimeInMillis() <= nowMs) c.add(Calendar.DAY_OF_YEAR, 1);
            best = Math.min(best, c.getTimeInMillis());
        }
        return best;
    }

    public static synchronized void scheduleNext(Context ctx) {
        long at = nextBoundaryMillis(System.currentTimeMillis());
        if (at == armedBoundaryMs) return; // already armed (energy)
        AlarmManager am = (AlarmManager)
                ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        arm(ctx, am, 6001, at);
        // Backup 2 minutes later in case an OEM battery saver drops
        // or indefinitely defers the first alarm.
        arm(ctx, am, 6002, at + 120_000L);
        armedBoundaryMs = at;
    }

    private static void arm(Context ctx, AlarmManager am,
                            int requestCode, long at) {
        Intent intent = new Intent(ctx, IconSwitchReceiver.class);
        intent.setAction("com.lzg.studentschedule.ICON_SWITCH");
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
