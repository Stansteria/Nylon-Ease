package com.lzg.studentschedule;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Receives the period-boundary alarm plus boot / clock / timezone /
 * package-replaced broadcasts, then re-applies the time-of-day icon
 * and re-arms the next boundary alarm.
 */
public final class IconSwitchReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        IconSwitcher.applyAndSchedule(ctx);
    }
}
