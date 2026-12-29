package com.lzg.studentschedule;

/** Pure geometry/timing for the long-press hint line: it grows
 *  from the centre of its bounds to both ends over the 650ms
 *  true-long-press window and shrinks back to the centre in
 *  120ms on release, matching the web version. */
public final class LongPressHint {
    public static final long EXPAND_MS = 650;
    public static final long SHRINK_MS = 120;

    private LongPressHint() {}

    /** Expand fraction 0..1 for elapsed press time. */
    public static float expandFraction(long elapsedMs) {
        if (elapsedMs <= 0) return 0f;
        if (elapsedMs >= EXPAND_MS) return 1f;
        return elapsedMs / (float) EXPAND_MS;
    }

    /** Shrink fraction from {@code from} back to 0. */
    public static float shrinkFraction(float from, long elapsedMs) {
        if (elapsedMs <= 0) return from;
        if (elapsedMs >= SHRINK_MS) return 0f;
        return from * (1f - elapsedMs / (float) SHRINK_MS);
    }

    /** Half-width of the visible line for a bounds width. */
    public static float halfWidth(float boundsWidth, float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        return boundsWidth / 2f * f;
    }
}
