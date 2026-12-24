package com.lzg.studentschedule;

import android.graphics.Color;

/**
 * Central design tokens (Nylon Ease).
 * Direction: one unified light-purple ground everywhere (v0.5 user
 * feedback: no white centre, no glow gradient), CUHK-inspired
 * light purple as the primary colour, gold as a sparing accent.
 * Real typographic hierarchy, no stacked glow gradients.
 */
public final class Theme {
    private Theme() {}

    // Brand purple / gold.
    public static final int PURPLE_DEEP = Color.rgb(52, 28, 92);    // #341C5C
    public static final int PURPLE = Color.rgb(91, 52, 143);        // #5B348F
    public static final int PURPLE_MID = Color.rgb(124, 92, 181);   // #7C5CB5
    public static final int PURPLE_LIGHT = Color.rgb(167, 139, 219); // #A78BDB
    public static final int PURPLE_PALE = Color.rgb(232, 224, 248);
    public static final int GOLD = Color.rgb(193, 154, 61);         // #C19A3D
    public static final int GOLD_LIGHT = Color.rgb(232, 201, 122);  // #E8C97A
    public static final int GOLD_DEEP = Color.rgb(150, 112, 32);

    // Page background: ONE flat light purple on every page (v0.5).
    // No gradient, no glow blobs, no white centre.
    public static final int BG = Color.rgb(232, 224, 248); // #E8E0F8
    public static final int BG_TOP = BG;
    public static final int BG_MID = BG;
    public static final int BG_BOTTOM = BG;
    public static final int GLOW_BLUE = Color.TRANSPARENT;
    public static final int GLOW_VIOLET = Color.TRANSPARENT;
    public static final int GLOW_PINK = Color.TRANSPARENT;

    // Glass surfaces (near-opaque for readability; Glass.java adds the
    // liquid-glass edge light / dispersion on top of these tints).
    // Card surfaces: solid light purple, a touch lighter than the page
    // ground so cards read by tone + hairline, never by shadow (v0.5).
    public static final int GLASS = Color.rgb(243, 238, 252);
    public static final int GLASS_STRONG = Color.rgb(246, 242, 253);
    public static final int GLASS_SOFT = Color.rgb(238, 232, 250);
    public static final int GLASS_BORDER = Color.argb(150, 196, 182, 224);
    public static final int GLASS_SHADOW = Color.TRANSPARENT;

    // Text.
    public static final int INK = Color.rgb(30, 26, 44);
    public static final int INK_SECONDARY = Color.rgb(84, 76, 108);
    public static final int INK_TERTIARY = Color.rgb(128, 120, 150);

    // Accents (purple-led, muted supporting hues).
    public static final int ACCENT = PURPLE;
    public static final int ACCENT_VIOLET = PURPLE_MID;
    public static final int ACCENT_PINK = Color.rgb(196, 84, 130);
    public static final int ACCENT_GREEN = Color.rgb(46, 150, 96);
    public static final int ACCENT_ORANGE = Color.rgb(205, 124, 44);
    public static final int DANGER = Color.rgb(214, 54, 48);

    /** Course block palette: muted solid fills + deep ink. */
    public static final int[][] COURSE_COLORS = {
        {Color.rgb(226, 216, 246), Color.rgb(74, 44, 128)},    // lavender
        {Color.rgb(216, 228, 248), Color.rgb(44, 82, 160)},    // blue
        {Color.rgb(248, 222, 232), Color.rgb(168, 58, 104)},   // rose
        {Color.rgb(216, 240, 226), Color.rgb(30, 124, 78)},    // green
        {Color.rgb(250, 232, 204), Color.rgb(166, 104, 24)},   // amber
        {Color.rgb(210, 240, 242), Color.rgb(22, 118, 132)},   // teal
        {Color.rgb(246, 238, 206), Color.rgb(146, 112, 26)},   // gold tint
        {Color.rgb(240, 216, 240), Color.rgb(138, 62, 148)},   // orchid
    };

    // Shape / spacing tokens (dp).
    public static final float RADIUS_CARD = 26f;
    public static final float RADIUS_SMALL = 18f;
    public static final float RADIUS_PILL = 999f;
    public static final float PAGE_PADDING = 20f;
    public static final float CARD_PADDING = 18f;
    public static final float GAP = 14f;

    // Spring physics tokens (stiffness / damping ratio).
    public static final float SPRING_STIFFNESS = 320f;
    public static final float SPRING_DAMPING = 0.82f;
    public static final float SPRING_STIFFNESS_SOFT = 170f;
    public static final float SPRING_DAMPING_SOFT = 0.9f;
}
