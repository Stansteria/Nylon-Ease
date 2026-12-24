package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

/**
 * Opening CG, zipper style (v0.13, per user direction — replaces
 * the torn-paper opening):
 *
 * <ol>
 *   <li>The whole screen is a deep-purple curtain closed by a
 *       vertical zipper down the middle, "NYLON" printed across
 *       it. Nylon hangs at the top gripping the zipper pull.</li>
 *   <li>Nylon hauls the pull down the centre; the teeth part
 *       above the slider, the two curtain halves peel open in a
 *       widening wedge (the printed letters split with them),
 *       revealing the homepage already laid out underneath —
 *       this view is a transparent overlay, so there is no
 *       flash or black frame.</li>
 *   <li>At the bottom the halves sweep off to the sides and
 *       Nylon hops aside waving goodbye.</li>
 * </ol>
 *
 * ~2.4s, tap to skip, cold start only. Choreographer-driven
 * (display vsync), paints/paths pre-allocated, the timeline is
 * a pure function of elapsed time.
 */
public final class SplashView extends View {
    private static final long DURATION_MS = 2400;

    // Timeline (seconds).
    private static final float GRAB_END = 0.35f;    // Nylon grips, anticipation
    private static final float ZIP_START = 0.35f;   // pull starts down
    private static final float ZIP_END = 1.75f;     // pull reaches the bottom
    private static final float SWEEP_END = 2.35f;   // halves sweep off, wave

    private static final int CURTAIN = Color.rgb(56, 32, 98);       // deep purple
    private static final int CURTAIN_DARK = Color.rgb(44, 23, 80);
    private static final int CURTAIN_BACK = Color.rgb(104, 74, 158); // peeled-back side
    private static final int TAPE = Color.rgb(38, 20, 68);           // zipper tape
    private static final int TEETH = Color.rgb(216, 202, 238);       // pale teeth
    private static final int TEETH_DARK = Color.rgb(150, 130, 190);
    private static final int METAL = Color.rgb(226, 220, 240);       // slider / pull
    private static final int METAL_DARK = Color.rgb(140, 126, 170);
    private static final int STITCH = Color.argb(90, 230, 220, 250);

    private final Runnable onDone;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Rect textBounds = new Rect();
    private Bitmap nylonBmp;   // gripping / pulling pose
    private Bitmap waveBmp;    // goodbye wave at the end

    private long startNs;
    private boolean finished;
    private boolean running;
    private LinearGradient curtainGradL;
    private LinearGradient curtainGradR;
    private int gradW = -1, gradH = -1;

    public SplashView(Context c, Runnable onDone) {
        super(c);
        this.onDone = onDone;
        setClickable(true);
        nylonBmp = load(c, R.drawable.nylon_pet_idle);
        waveBmp = load(c, R.drawable.nylon_pet_wave);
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

    private static float easeInOut(float t) {
        t = clamp01(t);
        return t * t * (3f - 2f * t);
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
        int steps = 28;
        for (int i = 0; i <= steps; i++) {
            float y = h * i / steps;
            path.lineTo(edgeX(left, cx, y, pullY, gapTop), y);
        }
        path.lineTo(outerX, h * 1.04f);
        path.close();
    }

    /** Zipper teeth along one side of the opening / closed seam. */
    private void drawTeeth(Canvas canvas, boolean left, float cx,
                           float h, float pullY, float gapTop) {
        float dir = left ? -1f : 1f;
        float toothW = dp(7f), toothH = dp(4.6f), pitch = dp(9.5f);
        // Teeth on the parted edges above the slider, tilted
        // with the edge; interleaved teeth on the closed seam.
        for (float y = dp(4f); y < h; y += pitch) {
            float ex = edgeX(left, cx, y, pullY, gapTop);
            boolean open = y < pullY - dp(6f);
            // Closed seam: left/right teeth interlock, so offset
            // the two sides by half a pitch.
            float yy = open ? y : y + (left ? 0f : pitch * 0.5f);
            float tilt = 0f;
            if (open) {
                float ex2 = edgeX(left, cx, y + pitch, pullY, gapTop);
                tilt = (float) Math.toDegrees(
                        Math.atan2(ex2 - ex, pitch)) * 0.8f;
            }
            canvas.save();
            canvas.translate(ex, yy);
            canvas.rotate(tilt);
            paint.setColor(((int) (y / pitch) % 2 == 0) ? TEETH : TEETH_DARK);
            rect.set(dir > 0 ? -dp(1.5f) : -toothW + dp(1.5f),
                    -toothH / 2f,
                    dir > 0 ? toothW - dp(1.5f) : dp(1.5f),
                    toothH / 2f);
            canvas.drawRoundRect(rect, dp(1.8f), dp(1.8f), paint);
            canvas.restore();
        }
    }

    /** The slider body + pull tab Nylon is hauling on. */
    private void drawSlider(Canvas canvas, float cx, float pullY,
                            float wobbleDeg) {
        canvas.save();
        canvas.translate(cx, pullY);
        canvas.rotate(wobbleDeg);
        // Slider body: rounded trapezoid, metal with a dark throat.
        paint.setColor(METAL);
        rect.set(-dp(11f), -dp(13f), dp(11f), dp(10f));
        canvas.drawRoundRect(rect, dp(5f), dp(5f), paint);
        paint.setColor(METAL_DARK);
        rect.set(-dp(6.5f), -dp(9f), dp(6.5f), dp(4f));
        canvas.drawRoundRect(rect, dp(3f), dp(3f), paint);
        paint.setColor(Color.argb(160, 255, 255, 255));
        rect.set(-dp(9f), -dp(12f), dp(9f), -dp(8.5f));
        canvas.drawRoundRect(rect, dp(2f), dp(2f), paint);
        // Bridge + pull tab hanging below, swinging a little.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(3.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(METAL_DARK);
        canvas.drawLine(0f, dp(8f), 0f, dp(16f), paint);
        paint.setColor(METAL);
        rect.set(-dp(7.5f), dp(15f), dp(7.5f), dp(38f));
        canvas.drawRoundRect(rect, dp(7f), dp(7f), paint);
        paint.setStrokeWidth(dp(2.4f));
        paint.setColor(METAL_DARK);
        rect.set(-dp(3.6f), dp(21f), dp(3.6f), dp(32f));
        canvas.drawRoundRect(rect, dp(3.6f), dp(3.6f), paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = elapsedMs() / 1000f;
        Context c = getContext();
        float cx = w / 2f;
        float unit = Math.min(w, h);

        if (gradW != w || gradH != h) {
            gradW = w;
            gradH = h;
            curtainGradL = new LinearGradient(0f, 0f, cx, 0f,
                    new int[]{CURTAIN_DARK, CURTAIN, CURTAIN_BACK},
                    new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP);
            curtainGradR = new LinearGradient(cx, 0f, w, 0f,
                    new int[]{CURTAIN_BACK, CURTAIN, CURTAIN_DARK},
                    new float[]{0f, 0.28f, 1f}, Shader.TileMode.CLAMP);
        }

        // Zipper progress: Nylon grips (anticipation dip), then
        // hauls the pull from near the top to near the bottom
        // with a slight ease at both ends and a working rhythm.
        float zip = easeInOut((t - ZIP_START) / (ZIP_END - ZIP_START));
        float pullTop = h * 0.10f;
        float pullBottom = h * 0.90f;
        float pullY = pullTop + (pullBottom - pullTop) * zip;
        // Wedge gap at the top grows as more zipper opens; the
        // final sweep then carries the halves off-screen.
        float gapTop = w * 0.30f * easeOutCubic(zip * 1.15f);
        float sweep = easeInOut((t - ZIP_END) / (SWEEP_END - ZIP_END));

        // NYLON print geometry (split with the curtain).
        textPaint.setTypeface(Fonts.display(c));
        textPaint.setTextAlign(Paint.Align.CENTER);
        float printSize = unit * 0.155f;
        textPaint.setTextSize(printSize);
        textPaint.getTextBounds("NYLON", 0, 5, textBounds);
        float printBaseline = h * 0.44f;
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

            // Curtain half.
            curtainPath(left, cx, w, h, pullY, gapTop);
            paint.setShader(left ? curtainGradL : curtainGradR);
            canvas.drawPath(path, paint);
            paint.setShader(null);

            canvas.save();
            curtainPath(left, cx, w, h, pullY, gapTop);
            canvas.clipPath(path);

            // Soft vertical fabric folds.
            paint.setColor(Color.argb(26, 255, 255, 255));
            float foldW = w * 0.055f;
            for (float fx = foldW; fx < w; fx += foldW * 2f) {
                rect.set(fx, 0f, fx + foldW * 0.55f, h);
                canvas.drawRect(rect, paint);
            }
            paint.setColor(Color.argb(30, 0, 0, 0));
            for (float fx = foldW * 1.55f; fx < w; fx += foldW * 2f) {
                rect.set(fx, 0f, fx + foldW * 0.4f, h);
                canvas.drawRect(rect, paint);
            }

            // Peeled-back lining strip along the opening edge.
            if (gapTop > dp(4f)) {
                path.reset();
                int steps = 28;
                for (int i = 0; i <= steps; i++) {
                    float y = h * i / steps;
                    float ex = edgeX(left, cx, y, pullY, gapTop);
                    if (i == 0) path.moveTo(ex, y);
                    else path.lineTo(ex, y);
                }
                for (int i = steps; i >= 0; i--) {
                    float y = h * i / steps;
                    float ex = edgeX(left, cx, y, pullY, gapTop);
                    float openF = y < pullY
                            ? clamp01(1f - y / Math.max(1f, pullY)) : 0f;
                    path.lineTo(ex + dir * dp(26f) * openF, y);
                }
                path.close();
                paint.setColor(Color.argb(120,
                        Color.red(CURTAIN_BACK),
                        Color.green(CURTAIN_BACK),
                        Color.blue(CURTAIN_BACK)));
                canvas.drawPath(path, paint);
            }

            // Zipper tape + stitching beside the seam (closed part).
            paint.setColor(TAPE);
            float tapeW = dp(15f);
            rect.set(left ? cx - tapeW : cx, pullY - dp(8f),
                    left ? cx : cx + tapeW, h);
            canvas.drawRect(rect, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            paint.setColor(STITCH);
            float stitchX = cx + dir * dp(11f);
            for (float y = pullY + dp(2f); y < h; y += dp(11f)) {
                canvas.drawLine(stitchX, y, stitchX, y + dp(6f), paint);
            }
            paint.setStyle(Paint.Style.FILL);

            // Printed brand, clipped to this half so it splits
            // open with the curtain.
            textPaint.setTextSize(printSize);
            textPaint.setColor(Color.WHITE);
            textPaint.setAlpha(Math.round(255 * wordAlpha));
            canvas.drawText("NYLON", cx, printBaseline, textPaint);
            textPaint.setTextSize(dp(29f));
            canvas.drawText("N y l o n   E a s e", cx,
                    printBaseline + dp(56f), textPaint);
            textPaint.setAlpha(255);
            canvas.restore();

            // Teeth ride on top of the fabric edge.
            drawTeeth(canvas, left, cx, h, pullY, gapTop);
            canvas.restore();
        }

        // Slider + pull tab (above both halves).
        float wobble = zip > 0f && zip < 1f
                ? 5f * (float) Math.sin(t * 11f) : 0f;
        if (sweep < 0.55f) {
            paint.setAlpha(Math.round(255 * (1f - clamp01(sweep * 2f))));
            drawSlider(canvas, cx, pullY, wobble);
            paint.setAlpha(255);
        }

        // Nylon: grips the pull, hauls it down with a working
        // bob + lean, then hops aside waving as the curtain
        // sweeps away.
        Bitmap bmp = sweep > 0.25f && waveBmp != null ? waveBmp : nylonBmp;
        if (bmp != null) {
            float petH = Math.min(dp(150f), unit * 0.34f);
            float aspect = bmp.getWidth() / (float) bmp.getHeight();
            float petW = petH * aspect;
            float petCx, petCy, rot, alpha = 1f;
            if (sweep <= 0f) {
                // Anticipation dip while gripping, then the haul:
                // body hangs right of the pull, paw on the tab,
                // bobbing with each tug.
                float grab = clamp01(t / GRAB_END);
                float dip = (float) Math.sin(grab * Math.PI) * dp(7f);
                float tug = zip > 0f && zip < 1f
                        ? (float) Math.sin(t * 11f) : 0f;
                petCx = cx + petW * 0.34f;
                petCy = pullY + dp(26f) + petH * 0.30f + dip
                        + tug * dp(3.5f);
                rot = -7f + tug * 3.5f + zip * 4f;
            } else {
                // Hop aside to the right, wave, fade out.
                float hop = (float) Math.sin(clamp01(sweep) * Math.PI);
                petCx = cx + petW * 0.34f + sweep * w * 0.34f;
                petCy = pullY + dp(26f) + petH * 0.30f
                        - hop * dp(46f) - sweep * h * 0.06f;
                rot = 6f * (float) Math.sin(t * 9f) * (1f - sweep);
                alpha = 1f - clamp01((sweep - 0.55f) / 0.45f);
            }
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
