package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;

/**
 * Badge-style bundled font (v0.8): the chunky rounded lettering of
 * the "NYLON LITTLE DEVIL" badge. Latin/digits are Fredoka,
 * Chinese is ZCOOL KuaiLe (站酷快乐体), merged into single TTFs in
 * res/font (OFL 1.1 — see assets/fonts/NOTICE.txt and
 * tools/make_fonts.py). Widget layouts reference the same files
 * via @font/nylon, so home-screen widgets match the app.
 *
 * The Chinese subset covers GB2312 level-1 hanzi + surnames/campus
 * terms + every string in the app. Characters outside the subset
 * (rare hanzi in course/teacher names) fall back to the system
 * font via {@link Typeface.CustomFallbackBuilder#setSystemFallback},
 * so text never renders as tofu.
 */
public final class Fonts {
    private Fonts() {}

    private static Typeface regular;
    private static Typeface bold;
    private static boolean tried;

    private static synchronized void ensure(Context c) {
        if (tried) return;
        tried = true;
        regular = load(c, R.font.nylon_regular, 400);
        bold = load(c, R.font.nylon_bold, 700);
        if (regular == null) regular = Typeface.create("sans-serif", Typeface.NORMAL);
        if (bold == null) bold = Typeface.create("sans-serif", Typeface.BOLD);
    }

    private static Typeface load(Context c, int fontRes, int weight) {
        try {
            Font font = new Font.Builder(c.getResources(), fontRes)
                    .setWeight(weight)
                    .setSlant(FontStyle.FONT_SLANT_UPRIGHT)
                    .build();
            FontFamily family = new FontFamily.Builder(font).build();
            return new Typeface.CustomFallbackBuilder(family)
                    .setSystemFallback("sans-serif")
                    .setStyle(new FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT))
                    .build();
        } catch (Exception e) {
            try {
                return c.getResources().getFont(fontRes);
            } catch (Exception e2) {
                return null;
            }
        }
    }

    public static Typeface regular(Context c) {
        ensure(c.getApplicationContext());
        return regular;
    }

    public static Typeface bold(Context c) {
        ensure(c.getApplicationContext());
        return bold;
    }

    /** Display weight for brand moments (Nylon Ease wordmark, splash). */
    public static Typeface display(Context c) {
        return bold(c);
    }

    public static Typeface of(Context c, boolean boldWeight) {
        return boldWeight ? bold(c) : regular(c);
    }
}
