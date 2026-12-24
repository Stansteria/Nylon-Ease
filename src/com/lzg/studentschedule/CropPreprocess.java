package com.lzg.studentschedule;

/**
 * Per-block OCR preprocessing (pure Java, shared by Android and the
 * desktop fixture test): estimate the block's fill colour (dominant
 * colour bucket), map pixels near the fill to white and everything
 * else towards black. White text on a pastel block and dark text on a
 * light-green block both become black-on-white, which OCR engines
 * handle far better than the raw coloured crop. The crop is also
 * upscaled so small blocks reach a readable width, with a white border.
 */
public final class CropPreprocess {
    private CropPreprocess() {}

    public static final class Result {
        public int[] argb;
        public int width, height;
    }

    public static Result process(int[] argb, int w, int h) {
        // Dominant colour bucket (5 bits per channel).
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

        int[] gray = new int[w * h];
        for (int i = 0; i < argb.length; i++) {
            int px = argb[i];
            int dr = ((px >> 16) & 0xFF) - fr;
            int dg = ((px >> 8) & 0xFF) - fg;
            int db = (px & 0xFF) - fb;
            double dist = Math.sqrt(dr * dr + dg * dg + db * db);
            int v;
            if (dist < 38) v = 255;
            else if (dist > 118) v = 0;
            else v = (int) (255 * (118 - dist) / 80.0);
            gray[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }

        int scale = 1;
        while (w * scale < 640 && scale < 4) scale++;
        int border = 18;
        int ow = w * scale + border * 2;
        int oh = h * scale + border * 2;
        int[] out = new int[ow * oh];
        java.util.Arrays.fill(out, 0xFFFFFFFF);
        for (int y = 0; y < h * scale; y++) {
            int sy = y / scale;
            for (int x = 0; x < w * scale; x++) {
                out[(y + border) * ow + x + border] = gray[sy * w + x / scale];
            }
        }
        Result r = new Result();
        r.argb = out;
        r.width = ow;
        r.height = oh;
        return r;
    }
}
