package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Opening CG, torn-paper style (v0.5, per user direction):
 *
 * <ol>
 *   <li>The whole screen is one sheet of deep-purple paper.</li>
 *   <li>The paper tears open the white letters "NYLON" — a jagged tear
 *       front sweeps across the monogram, paper fibres and a cream
 *       torn edge showing as the white letters are revealed.</li>
 *   <li>Then the whole sheet tears in two along a jagged vertical
 *       seam; the two halves curl and slide apart, revealing the
 *       homepage that is already laid out underneath (this view is a
 *       transparent overlay, so there is no flash or black frame).</li>
 * </ol>
 *
 * ~2.4s, tap to skip, cold start only. Canvas only, paints and paths
 * pre-allocated; the timeline is a pure function of elapsed time.
 */
public final class SplashView extends View {
    private static final long DURATION_MS = 2400;

    // Timeline (seconds).
    private static final float CE_TEAR_START = 0.25f;
    private static final float CE_TEAR_END = 1.10f;
    private static final float WORD_START = 0.95f;
    private static final float SHEET_TEAR_START = 1.35f;
    private static final float SHEET_TEAR_END = 2.30f;

    private static final int PAPER = Color.rgb(52, 28, 92);        // deep purple
    private static final int PAPER_DARK = Color.rgb(42, 21, 76);
    private static final int PAPER_BACK = Color.rgb(96, 66, 148);  // curled back side
    private static final int TORN_EDGE = Color.rgb(246, 240, 226); // cream paper core
    private static final int FIBRE = Color.argb(70, 255, 255, 255);

    private final Runnable onDone;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path clipPath = new Path();
    private final Rect textBounds = new Rect();

    // Deterministic jagged seam: x offsets (fractions of width) per segment.
    private static final int SEAM_SEGMENTS = 26;
    private final float[] seamJitter = new float[SEAM_SEGMENTS + 1];
    // Deterministic paper fibres: x, y, angle, length (fractions).
    private static final int FIBRES = 90;
    private final float[][] fibres = new float[FIBRES][4];

    private long startNs;
    private boolean finished;
    private boolean running;

    public SplashView(Context c, Runnable onDone) {
        super(c);
        this.onDone = onDone;
        setClickable(true);
        Random r = new Random(20261223L);
        for (int i = 0; i <= SEAM_SEGMENTS; i++) {
            seamJitter[i] = (r.nextFloat() - 0.5f) * 0.022f;
        }
        seamJitter[0] = 0f;
        seamJitter[SEAM_SEGMENTS] = 0f;
        for (int i = 0; i < FIBRES; i++) {
            fibres[i][0] = r.nextFloat();
            fibres[i][1] = r.nextFloat();
            fibres[i][2] = r.nextFloat() * (float) Math.PI;
            fibres[i][3] = 0.006f + r.nextFloat() * 0.014f;
        }
    }

    public void start() {
        if (running) return;
        running = true;
        startNs = System.nanoTime();
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNs) {
                if (finished) return;
                invalidate();
                if (elapsedMs() >= DURATION_MS) {
                    finish();
                } else {
                    Choreographer.getInstance().postFrameCallback(this);
                }
            }
        });
    }

    private long elapsedMs() {
        return (System.nanoTime() - startNs) / 1_000_000L;
    }

    private void finish() {
        if (finished) return;
        finished = true;
        if (onDone != null) onDone.run();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            finish();
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override protected void onDetachedFromWindow() {
        finished = true;
        super.onDetachedFromWindow();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }

    private static float easeOutCubic(float t) {
        t = clamp01(t);
        float u = 1f - t;
        return 1f - u * u * u;
    }

    private static float easeInOut(float t) {
        t = clamp01(t);
        return t * t * (3f - 2f * t);
    }

    /** Jagged seam x at a given y (before the halves move). */
    private float seamX(float cx, float w, float y, float h) {
        float f = clamp01(y / h) * SEAM_SEGMENTS;
        int i = Math.min(SEAM_SEGMENTS - 1, (int) f);
        float frac = f - i;
        float j = seamJitter[i] + (seamJitter[i + 1] - seamJitter[i]) * frac;
        return cx + j * w;
    }

    /**
     * Builds one half of the torn sheet. {@code left} picks the side;
     * {@code curl} (0..1) widens the lighter curled-back strip along
     * the torn edge. The path is in un-transformed sheet coordinates;
     * the caller translates/rotates the canvas for the tear-apart.
     */
    private void sheetHalfPath(boolean left, float cx, float w, float h) {
        path.reset();
        if (left) {
            path.moveTo(-w * 0.05f, -h * 0.05f);
            path.lineTo(seamX(cx, w, 0, h), -h * 0.05f);
            for (int i = 1; i <= SEAM_SEGMENTS; i++) {
                float y = h * i / SEAM_SEGMENTS;
                path.lineTo(seamX(cx, w, y, h), y);
            }
            path.lineTo(-w * 0.05f, h * 1.05f);
        } else {
            path.moveTo(w * 1.05f, -h * 0.05f);
            path.lineTo(seamX(cx, w, 0, h), -h * 0.05f);
            for (int i = 1; i <= SEAM_SEGMENTS; i++) {
                float y = h * i / SEAM_SEGMENTS;
                path.lineTo(seamX(cx, w, y, h), y);
            }
            path.lineTo(w * 1.05f, h * 1.05f);
        }
        path.close();
    }

    /** The curled-back strip just inside the torn edge of one half. */
    private void curlStripPath(boolean left, float cx, float w, float h, float curlW) {
        float dir = left ? -1f : 1f;
        path.reset();
        path.moveTo(seamX(cx, w, 0, h), 0);
        for (int i = 1; i <= SEAM_SEGMENTS; i++) {
            float y = h * i / SEAM_SEGMENTS;
            path.lineTo(seamX(cx, w, y, h), y);
        }
        for (int i = SEAM_SEGMENTS; i >= 0; i--) {
            float y = h * i / SEAM_SEGMENTS;
            // Curl is widest mid-sheet, pinched at top/bottom.
            float belly = (float) Math.sin(Math.PI * clamp01(y / h));
            path.lineTo(seamX(cx, w, y, h) + dir * curlW * (0.25f + 0.75f * belly), y);
        }
        path.close();
    }

    private void drawFibres(Canvas canvas, float w, float h) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, dp(0.7f)));
        paint.setColor(FIBRE);
        float unit = Math.min(w, h);
        for (float[] f : fibres) {
            float x = f[0] * w, y = f[1] * h, len = f[3] * unit;
            canvas.drawLine(x, y,
                    x + (float) Math.cos(f[2]) * len,
                    y + (float) Math.sin(f[2]) * len, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = elapsedMs() / 1000f;
        Context c = getContext();
        float cx = w / 2f;
        float cy = h * 0.44f;
        float unit = Math.min(w, h);

        float sheetTear = easeInOut((t - SHEET_TEAR_START)
                / (SHEET_TEAR_END - SHEET_TEAR_START));
        float ceTear = easeInOut((t - CE_TEAR_START)
                / (CE_TEAR_END - CE_TEAR_START));

        // NYLON geometry.
        textPaint.setTypeface(Fonts.display(c));
        textPaint.setTextAlign(Paint.Align.CENTER);
        float ceSize = unit * 0.155f;
        textPaint.setTextSize(ceSize);
        textPaint.getTextBounds("NYLON", 0, 5, textBounds);
        float ceW = textBounds.width();
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float ceBaseline = cy - (fm.ascent + fm.descent) / 2f;
        float ceTop = ceBaseline + fm.ascent;
        float ceBottom = ceBaseline + fm.descent;

        // Draw each paper half (with its half of the NYLON / wordmark) so
        // the letters split with the sheet when it tears apart.
        for (int side = 0; side < 2; side++) {
            boolean left = side == 0;
            canvas.save();
            if (sheetTear > 0f) {
                float dir = left ? -1f : 1f;
                float dx = dir * sheetTear * w * 0.62f;
                float dy = -sheetTear * h * 0.03f;
                canvas.translate(dx, dy);
                // Curl away around the outer edge.
                canvas.rotate(dir * sheetTear * 5f, left ? 0 : w, cy);
            }

            // Paper half.
            sheetHalfPath(left, cx, w, h);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(left ? PAPER : PAPER_DARK);
            canvas.drawPath(path, paint);

            // Paper fibres, clipped to this half.
            canvas.save();
            canvas.clipPath(path);
            drawFibres(canvas, w, h);
            canvas.restore();

            // Curled-back strip + cream torn core along the seam,
            // appearing as the sheet starts to tear.
            if (sheetTear > 0.01f) {
                curlStripPath(left, cx, w, h, dp(46f) * sheetTear);
                paint.setColor(PAPER_BACK);
                canvas.drawPath(path, paint);
                // Cream core line right on the torn edge.
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.2f));
                paint.setColor(TORN_EDGE);
                path.reset();
                path.moveTo(seamX(cx, w, 0, h), 0);
                for (int i = 1; i <= SEAM_SEGMENTS; i++) {
                    float y = h * i / SEAM_SEGMENTS;
                    path.lineTo(seamX(cx, w, y, h), y);
                }
                canvas.drawPath(path, paint);
                paint.setStyle(Paint.Style.FILL);
            }

            // ---- NYLON, torn open -------------------------------------
            // Clip to this half of the sheet, then to the jagged tear
            // front sweeping left-to-right across the letters.
            canvas.save();
            sheetHalfPath(left, cx, w, h);
            canvas.clipPath(path);
            if (ceTear > 0f) {
                float frontX = cx - ceW / 2f - dp(14f)
                        + ceTear * (ceW + dp(28f));
                clipPath.reset();
                clipPath.moveTo(cx - ceW, ceTop - dp(30f));
                clipPath.lineTo(frontX, ceTop - dp(30f));
                // Jagged front edge (deterministic teeth).
                int teeth = 14;
                for (int i = 1; i <= teeth; i++) {
                    float y = ceTop - dp(30f)
                            + (ceBottom - ceTop + dp(60f)) * i / teeth;
                    float tooth = ((i * 37) % 11 - 5) * dp(1.6f);
                    clipPath.lineTo(frontX + tooth, y);
                }
                clipPath.lineTo(cx - ceW, ceBottom + dp(30f));
                clipPath.close();
                canvas.clipPath(clipPath);

                // White NYLON with a soft cream underlay (paper core
                // showing through the tear, offset a hair).
                textPaint.setColor(TORN_EDGE);
                canvas.drawText("NYLON", cx + dp(1.6f), ceBaseline + dp(1.6f),
                        textPaint);
                textPaint.setColor(Color.WHITE);
                canvas.drawText("NYLON", cx, ceBaseline, textPaint);

                // Torn fibres sticking out of the tear front.
                if (ceTear < 1f) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1.4f));
                    paint.setColor(TORN_EDGE);
                    for (int i = 0; i < 12; i++) {
                        float y = ceTop + (ceBottom - ceTop) * (i + 0.5f) / 12f;
                        float tooth = ((i * 53) % 13 - 6) * dp(1.5f);
                        canvas.drawLine(frontX + tooth, y,
                                frontX + tooth + dp(7f + (i % 4) * 3f),
                                y + dp(((i % 5) - 2) * 2f), paint);
                    }
                    paint.setStyle(Paint.Style.FILL);
                }
            }

            // Wordmark under the CE, fading in once it is torn open.
            float wordIn = easeOutCubic((t - WORD_START) / 0.35f);
            if (wordIn > 0f && sheetTear < 0.85f) {
                textPaint.setTypeface(Fonts.display(c));
                textPaint.setTextSize(dp(30f));
                textPaint.setColor(Color.WHITE);
                textPaint.setAlpha(Math.round(255 * wordIn
                        * (1f - clamp01(sheetTear * 1.4f))));
                // Letter-spaced by hand for a printed feel.
                canvas.drawText("N y l o n   E a s e", cx,
                        ceBottom + dp(58f), textPaint);
                textPaint.setAlpha(255);
                // Restore NYLON paint for the other half.
                textPaint.setTypeface(Fonts.display(c));
                textPaint.setTextSize(ceSize);
            }
            canvas.restore();
            canvas.restore();
        }
    }
}
