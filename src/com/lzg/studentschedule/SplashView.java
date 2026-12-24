package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Opening CG, zipper style (v0.14 rework per user feedback:
 * "动画背景可以换成原本的纯色+小棍子装饰，而且动画快一点，
 * 中间不要卡顿"):
 *
 * <ol>
 *   <li>Plain solid deep-purple curtain (no gradient, no fabric
 *       folds) scattered with small hand-drawn stick / sparkle
 *       marks, closed by a vertical zipper down the middle with
 *       "NYLON" printed across it. Nylon hangs at the top
 *       gripping the zipper pull.</li>
 *   <li>Nylon hauls the pull down the centre; the teeth part
 *       above the slider and the two halves peel open in a
 *       widening wedge (print and sticks split with them),
 *       revealing the homepage already laid out underneath —
 *       this view is a transparent overlay, so there is no
 *       flash or black frame.</li>
 *   <li>The sweep-off overlaps the end of the zip pull (no
 *       dead beat between phases) and Nylon hops aside waving.</li>
 * </ol>
 *
 * ~1.7s total, tap to skip, cold start only. Anti-stutter:
 * bitmaps and the typeface are decoded once in the constructor
 * (before {@link #start()}), stick / teeth / stitch geometry is
 * pre-allocated in {@link #onSizeChanged}, and the frame loop is
 * a single reused Choreographer callback clocked by the vsync
 * frame timestamp. {@link #onDraw} allocates nothing, triggers
 * no layout, and batches teeth / stitches / sticks into a few
 * {@code drawLines} calls instead of hundreds of save/rotate/
 * round-rect draws. The motion curves keep a non-zero minimum
 * velocity and the phases overlap, so there is no point where
 * everything momentarily stops ("中间卡顿").
 */
public final class SplashView extends View {
    private static final long DURATION_MS = 1700;

    // Timeline (seconds). The pull moves from the very first
    // frame (the grip dip is just body language, not a hold),
    // and the sweep starts while the pull is still travelling,
    // so the two phases hand over with no dead segment.
    private static final float GRAB_END = 0.18f;    // grip dip only
    private static final float ZIP_END = 1.22f;     // pull reaches bottom
    private static final float SWEEP_START = 0.98f; // halves start off
    private static final float SWEEP_END = 1.68f;   // halves gone, wave done

    private static final int CURTAIN = Color.rgb(56, 32, 98);   // solid deep purple
    private static final int TAPE = Color.rgb(38, 20, 68);      // zipper tape
    private static final int TEETH = Color.rgb(216, 202, 238);  // pale teeth
    private static final int TEETH_DARK = Color.rgb(150, 130, 190);
    private static final int METAL = Color.rgb(226, 220, 240);  // slider / pull
    private static final int METAL_DARK = Color.rgb(140, 126, 170);
    private static final int STITCH = Color.argb(90, 230, 220, 250);
    private static final int STICK = Color.argb(100, 216, 202, 238);
    private static final int SUBTITLE = Color.argb(200, 216, 202, 238);
    private static final int HIGHLIGHT = Color.argb(160, 255, 255, 255);

    // Small-stick decoration: sticks plus a few 2-segment
    // sparkles, all batched into one drawLines per curtain half.
    private static final int STICK_COUNT = 34;
    private static final int SPARKLE_COUNT = 6;
    private static final int SEG_COUNT = STICK_COUNT + SPARKLE_COUNT * 2;

    private final Runnable onDone;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float density;
    private final Typeface displayFont;
    private Bitmap nylonBmp;   // gripping / pulling pose
    private Bitmap waveBmp;    // goodbye wave at the end

    // Stick spec (normalised centre, angle, half-length in dp),
    // generated once; scaled to pixels in onSizeChanged.
    private final float[] stickSpec = new float[SEG_COUNT * 4];
    private final float[] stickSegs = new float[SEG_COUNT * 4];
    // Pre-allocated batch buffers (sized in onSizeChanged).
    private float[] teethEven = new float[0];
    private float[] teethOdd = new float[0];
    private float[] stitchSegs = new float[0];
    private float printSize;
    private float printBaseline;

    private long startNs;      // vsync timestamp of the first frame
    private long frameNs;      // vsync timestamp of the latest frame
    private boolean finished;
    private boolean running;

    // One reused callback for the whole animation (no per-frame
    // or per-start allocation), clocked by the Choreographer
    // frame timestamp so drawing matches the display vsync.
    private final Choreographer.FrameCallback frameCallback =
            new Choreographer.FrameCallback() {
                @Override public void doFrame(long frameTimeNs) {
                    if (finished) return;
                    if (startNs == 0L) startNs = frameTimeNs;
                    frameNs = frameTimeNs;
                    invalidate();
                    if (elapsedMs() >= DURATION_MS) {
                        finish();
                    } else {
                        Choreographer.getInstance()
                                .postFrameCallback(this);
                    }
                }
            };

    public SplashView(Context c, Runnable onDone) {
        super(c);
        this.onDone = onDone;
        setClickable(true);
        density = getResources().getDisplayMetrics().density;
        // Pre-decode everything the animation needs up front, so
        // no decode / font load can hitch a mid-animation frame.
        displayFont = Fonts.display(c);
        nylonBmp = load(c, R.drawable.nylon_pet_idle);
        waveBmp = load(c, R.drawable.nylon_pet_wave);
        makeSticks();
        textPaint.setTypeface(displayFont);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    private static Bitmap load(Context c, int res) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 2;
            return BitmapFactory.decodeResource(c.getResources(), res, opts);
        } catch (Exception e) {
            return null;
        }
    }

    /** Deterministic scatter of little sticks / sparkles. */
    private void makeSticks() {
        Random r = new Random(20261224L);
        int i = 0;
        for (int n = 0; n < STICK_COUNT; n++, i += 4) {
            float fx = 0.04f + r.nextFloat() * 0.92f;
            float fy = 0.03f + r.nextFloat() * 0.94f;
            // Keep the NYLON print band clear so the wordmark
            // stays clean; sticks live above and below it.
            if (fy > 0.34f && fy < 0.54f && fx > 0.16f && fx < 0.84f) {
                fy = fy < 0.44f ? 0.26f + r.nextFloat() * 0.06f
                        : 0.58f + r.nextFloat() * 0.06f;
            }
            stickSpec[i] = fx;
            stickSpec[i + 1] = fy;
            stickSpec[i + 2] = r.nextFloat() * (float) Math.PI;
            stickSpec[i + 3] = 4.5f + r.nextFloat() * 5.5f; // half-len dp
        }
        for (int n = 0; n < SPARKLE_COUNT; n++) {
            float fx = 0.08f + r.nextFloat() * 0.84f;
            float fy = r.nextBoolean()
                    ? 0.06f + r.nextFloat() * 0.22f
                    : 0.62f + r.nextFloat() * 0.32f;
            float ang = r.nextFloat() * (float) Math.PI;
            float half = 5f + r.nextFloat() * 3f;
            // Two crossing segments per sparkle.
            stickSpec[i] = fx;
            stickSpec[i + 1] = fy;
            stickSpec[i + 2] = ang;
            stickSpec[i + 3] = half;
            i += 4;
            stickSpec[i] = fx;
            stickSpec[i + 1] = fy;
            stickSpec[i + 2] = ang + (float) Math.PI / 2f;
            stickSpec[i + 3] = half * 0.72f;
            i += 4;
        }
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w == 0 || h == 0) return;
        // Scale the stick decoration once per size, not per frame.
        for (int i = 0; i < SEG_COUNT * 4; i += 4) {
            float cx = stickSpec[i] * w;
            float cy = stickSpec[i + 1] * h;
            float dx = (float) Math.cos(stickSpec[i + 2])
                    * stickSpec[i + 3] * density;
            float dy = (float) Math.sin(stickSpec[i + 2])
                    * stickSpec[i + 3] * density;
            stickSegs[i] = cx - dx;
            stickSegs[i + 1] = cy - dy;
            stickSegs[i + 2] = cx + dx;
            stickSegs[i + 3] = cy + dy;
        }
        // Batch buffers sized for the tallest possible seam.
        int maxTeeth = (int) (h / dp(10f)) + 3;
        teethEven = new float[maxTeeth * 4];
        teethOdd = new float[maxTeeth * 4];
        stitchSegs = new float[((int) (h / dp(11f)) + 3) * 4];
        printSize = Math.min(w, h) * 0.155f;
        printBaseline = h * 0.44f;
    }

    public void start() {
        if (running) return;
        running = true;
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    private long elapsedMs() {
        return startNs == 0L ? 0L : (frameNs - startNs) / 1_000_000L;
    }

    private void finish() {
        if (finished) return;
        finished = true;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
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
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        super.onDetachedFromWindow();
    }

    private float dp(float v) {
        return v * density;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }

    /**
     * Smoothstep blended with a linear term: eased at both ends
     * but the velocity never reaches zero inside the phase, so
     * the pull / sweep never visibly stalls mid-animation.
     */
    private static float flowCurve(float u, float linearShare) {
        u = clamp01(u);
        float smooth = u * u * (3f - 2f * u);
        return linearShare * u + (1f - linearShare) * smooth;
    }

    private static float easeOutCubic(float t) {
        t = clamp01(t);
        float u = 1f - t;
        return 1f - u * u * u;
    }

    /**
     * Inner edge x of one curtain half at height y. Above the
     * slider the halves have parted: the gap is widest at the top
     * and narrows to the slider point (a zipper wedge). Below the
     * slider the zipper is still closed, edge on the centre line.
     */
    private float edgeX(boolean left, float cx, float y,
                        float pullY, float gapTop) {
        float dir = left ? -1f : 1f;
        if (y >= pullY) return cx;
        float f = pullY <= 0f ? 1f : clamp01(1f - y / pullY);
        // Slight S-curve so the peeled fabric bellies outward.
        float belly = f * f * (3f - 2f * f);
        return cx + dir * gapTop * belly;
    }

    /** One curtain half (un-transformed; caller applies the sweep). */
    private void curtainPath(boolean left, float cx, float w, float h,
                             float pullY, float gapTop) {
        float outerX = left ? -w * 0.06f : w * 1.06f;
        path.reset();
        path.moveTo(outerX, -h * 0.04f);
        int steps = 20;
        for (int i = 0; i <= steps; i++) {
            float y = h * i / steps;
            path.lineTo(edgeX(left, cx, y, pullY, gapTop), y);
        }
        path.lineTo(outerX, h * 1.04f);
        path.close();
    }

    /**
     * Zipper teeth along one side, batched: each tooth is a short
     * thick round-capped segment (a pill), even/odd teeth in two
     * drawLines calls. No per-tooth save/rotate/alloc.
     */
    private void drawTeeth(Canvas canvas, boolean left, float cx,
                           float h, float pullY, float gapTop) {
        float dir = left ? -1f : 1f;
        float pitch = dp(10f);
        int even = 0, odd = 0, index = 0;
        for (float y = dp(4f); y < h; y += pitch, index++) {
            float ex = edgeX(left, cx, y, pullY, gapTop);
            boolean open = y < pullY - dp(6f);
            // Closed seam: left/right teeth interlock, so offset
            // the two sides by half a pitch.
            float yy = open ? y : y + (left ? 0f : pitch * 0.5f);
            float toothCx = ex + dir * dp(2f);
            float[] buf = (index % 2 == 0) ? teethEven : teethOdd;
            int at = (index % 2 == 0) ? even : odd;
            if (at + 4 > buf.length) break;
            buf[at] = toothCx - dp(1.3f);
            buf[at + 1] = yy;
            buf[at + 2] = toothCx + dp(1.3f);
            buf[at + 3] = yy;
            if (index % 2 == 0) even += 4; else odd += 4;
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(4.6f));
        paint.setColor(TEETH);
        canvas.drawLines(teethEven, 0, even, paint);
        paint.setColor(TEETH_DARK);
        canvas.drawLines(teethOdd, 0, odd, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** The slider body + pull tab Nylon is hauling on. */
    private void drawSlider(Canvas canvas, float cx, float pullY,
                            float wobbleDeg, int alpha) {
        canvas.save();
        canvas.translate(cx, pullY);
        canvas.rotate(wobbleDeg);
        // Slider body: rounded trapezoid, metal with a dark throat.
        paint.setColor(METAL);
        paint.setAlpha(alpha);
        rect.set(-dp(11f), -dp(13f), dp(11f), dp(10f));
        canvas.drawRoundRect(rect, dp(5f), dp(5f), paint);
        paint.setColor(METAL_DARK);
        paint.setAlpha(alpha);
        rect.set(-dp(6.5f), -dp(9f), dp(6.5f), dp(4f));
        canvas.drawRoundRect(rect, dp(3f), dp(3f), paint);
        paint.setColor(HIGHLIGHT);
        paint.setAlpha(alpha * 160 / 255);
        rect.set(-dp(9f), -dp(12f), dp(9f), -dp(8.5f));
        canvas.drawRoundRect(rect, dp(2f), dp(2f), paint);
        // Bridge + pull tab hanging below, swinging a little.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(3.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(METAL_DARK);
        paint.setAlpha(alpha);
        canvas.drawLine(0f, dp(8f), 0f, dp(16f), paint);
        paint.setColor(METAL);
        paint.setAlpha(alpha);
        rect.set(-dp(7.5f), dp(15f), dp(7.5f), dp(38f));
        canvas.drawRoundRect(rect, dp(7f), dp(7f), paint);
        paint.setStrokeWidth(dp(2.4f));
        paint.setColor(METAL_DARK);
        paint.setAlpha(alpha);
        rect.set(-dp(3.6f), dp(21f), dp(3.6f), dp(32f));
        canvas.drawRoundRect(rect, dp(3.6f), dp(3.6f), paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        canvas.restore();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = elapsedMs() / 1000f;
        float cx = w / 2f;
        float unit = Math.min(w, h);

        // Zipper progress: one continuous pull from the first
        // frame to the bottom, velocity never zero mid-phase.
        float zip = flowCurve(t / ZIP_END, 0.38f);
        float pullTop = h * 0.10f;
        float pullBottom = h * 0.90f;
        float pullY = pullTop + (pullBottom - pullTop) * zip;
        // Wedge gap at the top grows as more zipper opens; the
        // sweep (overlapping the pull's tail) then carries the
        // halves off-screen.
        float gapTop = w * 0.30f * easeOutCubic(zip * 1.15f);
        float sweep = flowCurve((t - SWEEP_START)
                / (SWEEP_END - SWEEP_START), 0.30f);
        float wordAlpha = 1f - clamp01(sweep * 1.6f);

        for (int side = 0; side < 2; side++) {
            boolean left = side == 0;
            float dir = left ? -1f : 1f;
            canvas.save();
            if (sweep > 0f) {
                canvas.translate(dir * sweep * w * 0.66f,
                        -sweep * h * 0.02f);
                canvas.rotate(dir * sweep * 6f, left ? 0f : w, h * 0.5f);
            }

            // Curtain half: one flat solid colour, and the same
            // path reused as the clip (built once per half).
            curtainPath(left, cx, w, h, pullY, gapTop);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(CURTAIN);
            paint.setAlpha(255);
            canvas.drawPath(path, paint);

            canvas.save();
            canvas.clipPath(path);

            // Small-stick decoration, clipped to this half so it
            // splits and sweeps away with the curtain.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(2.2f));
            paint.setColor(STICK);
            canvas.drawLines(stickSegs, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);

            // Zipper tape + stitching beside the seam (closed part).
            paint.setColor(TAPE);
            float tapeW = dp(15f);
            rect.set(left ? cx - tapeW : cx, pullY - dp(8f),
                    left ? cx : cx + tapeW, h);
            canvas.drawRect(rect, paint);
            float stitchX = cx + dir * dp(11f);
            int stitches = 0;
            for (float y = pullY + dp(2f); y < h; y += dp(11f)) {
                if (stitches + 4 > stitchSegs.length) break;
                stitchSegs[stitches] = stitchX;
                stitchSegs[stitches + 1] = y;
                stitchSegs[stitches + 2] = stitchX;
                stitchSegs[stitches + 3] = y + dp(6f);
                stitches += 4;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            paint.setColor(STITCH);
            canvas.drawLines(stitchSegs, 0, stitches, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);

            // Printed brand, clipped to this half so it splits
            // open with the curtain.
            textPaint.setTextSize(printSize);
            textPaint.setColor(Color.WHITE);
            textPaint.setAlpha(Math.round(255 * wordAlpha));
            canvas.drawText("NYLON", cx, printBaseline, textPaint);
            textPaint.setTextSize(dp(29f));
            textPaint.setColor(SUBTITLE);
            textPaint.setAlpha(Math.round(200 * wordAlpha));
            canvas.drawText("N y l o n   E a s e", cx,
                    printBaseline + dp(56f), textPaint);
            textPaint.setAlpha(255);
            canvas.restore();

            // Teeth ride on top of the fabric edge.
            drawTeeth(canvas, left, cx, h, pullY, gapTop);
            canvas.restore();
        }

        // Slider + pull tab (above both halves), fading as the
        // halves sweep off.
        float wobble = zip > 0f && zip < 1f
                ? 5f * (float) Math.sin(t * 11f) : 0f;
        if (sweep < 0.55f) {
            drawSlider(canvas, cx, pullY, wobble,
                    Math.round(255 * (1f - clamp01(sweep * 2f))));
        }

        // Nylon: grips the pull and hauls it down with a working
        // bob + lean; as the sweep overlaps in, the same base
        // position gains the hop-aside offset, so the hand-over
        // is continuous (no pose/position jump, no stall).
        Bitmap bmp = sweep > 0.15f && waveBmp != null ? waveBmp : nylonBmp;
        if (bmp != null) {
            float petH = Math.min(dp(150f), unit * 0.34f);
            float aspect = bmp.getWidth() / (float) bmp.getHeight();
            float petW = petH * aspect;
            float grab = clamp01(t / GRAB_END);
            float dip = (float) Math.sin(grab * Math.PI) * dp(7f)
                    * (1f - sweep);
            float tug = zip > 0f && zip < 1f
                    ? (float) Math.sin(t * 11f) * (1f - sweep) : 0f;
            float hop = (float) Math.sin(clamp01(sweep) * Math.PI);
            float petCx = cx + petW * 0.34f + sweep * w * 0.34f;
            float petCy = pullY + dp(26f) + petH * 0.30f + dip
                    + tug * dp(3.5f)
                    - hop * dp(46f) - sweep * h * 0.06f;
            float rot = (-7f + tug * 3.5f + zip * 4f) * (1f - sweep)
                    + 6f * (float) Math.sin(t * 9f) * sweep * (1f - sweep);
            float alpha = 1f - clamp01((sweep - 0.55f) / 0.45f);
            canvas.save();
            canvas.translate(petCx, petCy);
            canvas.rotate(rot);
            rect.set(-petW / 2f, -petH / 2f, petW / 2f, petH / 2f);
            paint.setAlpha(Math.round(255 * alpha));
            canvas.drawBitmap(bmp, null, rect, paint);
            paint.setAlpha(255);
            canvas.restore();
        }
    }
}
