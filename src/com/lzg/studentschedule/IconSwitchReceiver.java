package com.lzg.studentschedule;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives the period-boundary alarm plus boot / unlock / clock /
 * timezone / package-replaced broadcasts, then re-applies the
 * time-of-day icon and re-arms the next boundary alarm.
 *
 * v0.17: system triggers force a re-arm (an OEM battery saver may
 * have cancelled the alarms; the static armed-boundary cache in
 * IconSwitcher must not veto re-arming after boot/unlock/clock
 * changes). The plain boundary alarm does not force, so the +2min
 * / +15min backups stay cheap no-ops when the icon is already
 * right.
 */
public final class IconSwitchReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if ("com.lzg.studentschedule.ICON_REASSERT".equals(action)) {
            // +30s launcher-cache nudge after a period switch:
            // force-write the (already correct) alias once more.
            IconSwitcher.reassert(ctx);
            return;
        }
        boolean systemTrigger = action != null
                && !"com.lzg.studentschedule.ICON_SWITCH".equals(action);
        IconSwitcher.applyAndSchedule(ctx, systemTrigger);
    }
}
