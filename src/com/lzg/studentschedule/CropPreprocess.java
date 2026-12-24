package com.lzg.studentschedule;

/**
 * Per-block OCR preprocessing (pure Java, shared by Android and the
 * desktop fixture test).
 *
 * On-device ML Kit reads small coloured-cell text noticeably worse
 * than desktop RapidOCR (v0.18 user report: course names came out
 * garbled), so each block is prepared in several variants and the
 * OCR results compete (see TimetableParser.pickBestBlockText):
 *   variant 0: soft distance-from-fill grey (the original mapping) —
 *              pixels near the dominant fill colour become white,
 *              everything else towards black;
 *   variant 1: hard binarisation of the same distance — crisper
 *              strokes for ML Kit's detector on pastel cells;
 *   variant 2: luminance contrast stretch — best when the cell is a
 *              plain light fill with dark text (web timetables).
 * All variants are bilinear-upscaled (nearest-neighbour pixelation
 * hurt ML Kit) so the crop reaches ~900px wide, with a generous
 * white border so edge lines are not clipped by the detector.
 */
public final class CropPreprocess {
    private CropPreprocess() {}

    public static final int VARIANTS = 3;

    public static final class Result {
        public int[] argb;
        public int width, height;
    }

    public static Result process(int[] argb, int w, int h) {
        return processVariant(argb, w, h, 0);
    }

    public static Result processVariant(int[] argb, int w, int h,
                                        int variant) {
        // Dominant colour bucket (5 bits per channel) = fill colour.
        int[] hist = new int[32 * 32 * 32];
        for (int px : argb) {
            int r = ((px >> 16) & 0xFF) >> 3;
            int g = ((px >> 8) & 0xFF) >> 3;
            int b = (px & 0xFF) >> 3;
            hist[(r << 10) | (g << 5) | b]++;
        }
        int best = 0;
        for (int i = 1; i < hist.length; i++) if (hist[i] > hist[best]) best = i;
        int fr = (((best >> 10) & 31) << 3) + 4;
        int fg = (((best >> 5) & 31) << 3) + 4;
        int fb = ((best & 31) << 3) + 4;

        int[] gray = new int[w * h]; // 0..255, 255 = paper
        if (variant == 2) {
            int lo = 255, hi = 0;
            int[] lum = new int[w * h];
            for (int i = 0; i < argb.length; i++) {
                int px = argb[i];
                int v = (int) (0.299 * ((px >> 16) & 0xFF)
                        + 0.587 * ((px >> 8) & 0xFF)
                        + 0.114 * (px & 0xFF));
                lum[i] = v;
                if (v < lo) lo = v;
                if (v > hi) hi = v;
            }
            // If the fill is dark and text light, luminance would
            // invert; fall back to distance mapping in that case.
            int fillLum = (int) (0.299 * fr + 0.587 * fg + 0.114 * fb);
            if (fillLum >= 110 && hi > lo) {
                for (int i = 0; i < lum.length; i++) {
                    int v = (lum[i] - lo) * 255 / Math.max(1, hi - lo);
                    // Slight gamma to thicken dark strokes.
                    gray[i] = (int) (255 * Math.pow(v / 255.0, 1.25));
                }
            } else {
                distanceGray(argb, fr, fg, fb, gray, false);
            }
        } else {
            distanceGray(argb, fr, fg, fb, gray, variant == 1);
        }

        // Bilinear upscale to a readable width + white border.
        int scale = 1;
        while (w * scale < 900 && scale < 6) scale++;
        while ((long) w * scale * h * scale > 2600000L && scale > 1) {
            scale--;
        }
        int border = 28;
        int ow = w * scale + border * 2;
        int oh = h * scale + border * 2;
        int[] out = new int[ow * oh];
        java.util.Arrays.fill(out, 0xFFFFFFFF);
        for (int y = 0; y < h * scale; y++) {
            double sy = (y + 0.5) / scale - 0.5;
            int y0 = clampInt((int) Math.floor(sy), 0, h - 1);
            int y1 = Math.min(h - 1, y0 + 1);
            double fy = clamp01(sy - y0);
            for (int x = 0; x < w * scale; x++) {
                double sx = (x + 0.5) / scale - 0.5;
                int x0 = clampInt((int) Math.floor(sx), 0, w - 1);
                int x1 = Math.min(w - 1, x0 + 1);
                double fx = clamp01(sx - x0);
                double v = gray[y0 * w + x0] * (1 - fx) * (1 - fy)
                        + gray[y0 * w + x1] * fx * (1 - fy)
                        + gray[y1 * w + x0] * (1 - fx) * fy
                        + gray[y1 * w + x1] * fx * fy;
                int iv = clampInt((int) Math.round(v), 0, 255);
                out[(y + border) * ow + x + border] =
                        0xFF000000 | (iv << 16) | (iv << 8) | iv;
            }
        }
        Result r = new Result();
        r.argb = out;
        r.width = ow;
        r.height = oh;
        return r;
    }

    private static void distanceGray(int[] argb, int fr, int fg, int fb,
                                     int[] gray, boolean hard) {
        for (int i = 0; i < argb.length; i++) {
            int px = argb[i];
            int dr = ((px >> 16) & 0xFF) - fr;
            int dg = ((px >> 8) & 0xFF) - fg;
            int db = (px & 0xFF) - fb;
            double dist = Math.sqrt(dr * dr + dg * dg + db * db);
            int v;
            if (hard) {
                v = dist < 72 ? 255 : 0;
            } else if (dist < 38) {
                v = 255;
            } else if (dist > 118) {
                v = 0;
            } else {
                v = (int) (255 * (118 - dist) / 80.0);
            }
            gray[i] = v;
        }
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }
}
