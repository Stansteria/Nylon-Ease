package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Liquid-glass building blocks: ambient gradient, frosted cards, type. */
public final class Ui {
    private Ui() {}

    public static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    public static int dpi(Context c, float v) { return Math.round(dp(c, v)); }

    /** Liquid-glass surface (edge light + dispersion via Glass.java). */
    public static android.graphics.drawable.Drawable glass(Context c, float radiusDp) {
        return Glass.drawable(c, radiusDp, Theme.GLASS, false);
    }

    public static android.graphics.drawable.Drawable glass(Context c, float radiusDp, int fill) {
        return Glass.drawable(c, radiusDp, fill, false);
    }

    public static GradientDrawable glassTint(Context c, float radiusDp, int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, radiusDp));
        d.setColor(fill);
        d.setStroke(Math.max(1, dpi(c, 1.4f)), stroke);
        return d;
    }

    public static GradientDrawable pill(Context c, int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, Theme.RADIUS_PILL));
        d.setColor(fill);
        return d;
    }

    public static GradientDrawable circle(Context c, int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (stroke != 0) d.setStroke(Math.max(1, dpi(c, 1.5f)), stroke);
        return d;
    }

    /**
     * v0.5: NO shadows anywhere. The user asked for every floating
     * shadow (purple or grey) to be removed, so this is now a no-op
     * that also pins elevation to zero. Kept for call-site compatibility.
     */
    public static void shadow(View v, Context c, float elevationDp) {
        v.setElevation(0f);
        v.setOutlineAmbientShadowColor(Color.TRANSPARENT);
        v.setOutlineSpotShadowColor(Color.TRANSPARENT);
    }

    public static TextView text(Context c, String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(c, bold));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    public static TextView label(Context c, String s) {
        TextView t = text(c, s, 13, Theme.INK_SECONDARY, true);
        t.setLetterSpacing(0.04f);
        return t;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    public static void margins(View v, Context c, float l, float t, float r, float b) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
        if (p == null) p = lp(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(dpi(c, l), dpi(c, t), dpi(c, r), dpi(c, b));
        v.setLayoutParams(p);
    }

    public static TextView chip(Context c, String s, int fill, int ink) {
        TextView t = text(c, s, 12, ink, true);
        t.setBackground(pill(c, fill));
        t.setPadding(dpi(c, 10), dpi(c, 4), dpi(c, 10), dpi(c, 4));
        return t;
    }

    public static TextView primaryButton(Context c, String s) {
        TextView t = text(c, s, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Glass.pillButton(c, Theme.PURPLE));
        t.setElevation(0f);
        t.setPadding(dpi(c, 22), dpi(c, 13), dpi(c, 22), dpi(c, 13));
        Glass.applyPressFeedback(t);
        return t;
    }

    /**
     * Flat glass pill button with NO purple shadow — the style of the
     * timetable page's "设置开学日期，自动显示周次" button, now used for
     * every header/floating action button (今天/日程/待办/课程表).
     */
    public static TextView ghostButton(Context c, String s, int ink) {
        TextView t = text(c, s, 15, ink, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Glass.flatPillButton(c, Theme.GLASS_STRONG));
        t.setElevation(0f);
        t.setPadding(dpi(c, 18), dpi(c, 11), dpi(c, 18), dpi(c, 11));
        Glass.applyPressFeedback(t);
        return t;
    }

    /** Badge-style display text for brand moments (Nylon Ease). */
    public static TextView brand(Context c, String s, float sizeSp, int color) {
        TextView t = text(c, s, sizeSp, color, true);
        t.setTypeface(Fonts.display(c));
        t.setLetterSpacing(0.02f);
        return t;
    }

    /**
     * Page background: one flat light purple everywhere (v0.5).
     * No gradient, no glow blobs, no white centre — the whole page is
     * a single colour, before and after the spring entrance.
     */
    public static final class AmbientView extends View {
        public AmbientView(Context c) {
            super(c);
            setBackgroundColor(Theme.BG);
            setWillNotDraw(true); // flat colour only (energy)
        }
    }
}
