package com.lzg.studentschedule;

/**
 * Pure decisions for page rebuilds (desktop-testable).
 *
 * Regression background (vc57): scroll restore used a field that
 * survived across rebuilds. A rebuild while at the top stored 0,
 * the restore branch only cleared values > 0, and the capture
 * branch only ran when the field was < 0 — so after the first
 * top-of-page rebuild, the real scroll position was never
 * captured again and every later rebuild (e.g. sync finishing
 * on the settings page) jumped back to the top. Capture must be
 * a fresh local decision on every rebuild.
 */
public final class ScrollPolicy {
    private ScrollPolicy() { }

    /**
     * Scroll Y to restore after rebuilding, or -1 for "start at
     * top". Same-tab rebuilds keep the current position (even 0);
     * real tab switches start at the top.
     */
    public static int restoreY(boolean animateTab, boolean sameTab,
                               int currentScrollY) {
        if (animateTab || !sameTab) return -1;
        return Math.max(0, currentScrollY);
    }

    /**
     * Whether applied remote data should rebuild the visible page.
     * The settings page shows no course/event/todo data, so a sync
     * finishing there must only update the status line in place —
     * rebuilding it is what made it flicker and jump to the top.
     */
    public static boolean rebuildOnDataApplied(int currentTab,
                                               int settingsTab) {
        return currentTab != settingsTab;
    }
}
