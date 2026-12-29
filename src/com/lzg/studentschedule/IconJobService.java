package com.lzg.studentschedule;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Independent icon-calibration trigger chain (v1.21(beta)): a
 * persisted 15-minute periodic job. Alarms are the precise trigger,
 * but an OEM battery saver can swallow an alarm outright; the job
 * is scheduled by the system through a different path and keeps
 * firing (batched with other jobs) even when the app has not been
 * opened for days, so a missed boundary self-heals within one
 * period instead of stranding the icon (user: stuck on the eating
 * icon). Calibration itself is write-only-on-mismatch, so the
 * periodic wakeups are cheap no-ops when the icon is right.
 */
public final class IconJobService extends JobService {
    @Override public boolean onStartJob(JobParameters params) {
        try {
            IconSwitcher.applyAndSchedule(this);
        } catch (Throwable ignored) {
            // Icon cosmetics must never crash anything.
        }
        return false; // work done synchronously
    }

    @Override public boolean onStopJob(JobParameters params) {
        return true; // ask the system to reschedule
    }
}
