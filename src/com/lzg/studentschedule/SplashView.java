package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

/**
 * Opening CG v4 (user-confirmed sample splash-sample-v4.mp4,
 * 1.22beta vc60), replacing the zipper opening:
 *
 * <ol>
 *   <li>0–0.72s: "Nylon Ease" letters bounce in one by one
 *       (bundled badge font, deep purple) on the flat light
 *       purple background. No shadow anywhere.</li>
 *   <li>0.72–1.18s: cheer Nylon pops up below the wordmark,
 *       screen centre (not over / around the letters).</li>
 *   <li>1.18–1.45s: the skateboard slides in from the right
 *       and stops under Nylon while it crouches to gather.</li>
 *   <li>1.45–1.72s: small hop onto the board; at landing the
 *       cheer pose cross-fades into the riding pose while the
 *       standalone board fades out in sync (never two boards).</li>
 *   <li>1.55–2.05s: the wordmark drifts up and fades out.</li>
 *   <li>1.72–2.28s: facing right, rides to the tab-bar skate
 *       spot (today tab centre, matching MainActivity's hidden
 *       skateView) while the light-purple backdrop fades away
 *       to reveal the homepage and floating nav bar beneath.
 *       Nylon itself stays fully opaque the whole way.</li>
 *   <li>2.28–2.40s: tiny settle bounce ending exactly on the
 *       home skateView position/size for a seamless hand-over.</li>
 * </ol>
 *
 * 2.4s total, tap to skip, cold start only (MainActivity gates
 * it). Anti-stutter: bitmaps + typeface decoded in the
 * constructor before {@link #start()}, letter metrics measured
 * once in {@link #onSizeChanged}, one reused Choreographer
 * callback clocked by vsync, and {@link #onDraw} allocates
 * nothing. Every motion segment is a quintic smootherstep /
 * zero-end-velocity Hermite or a smootherstep tent bump, so
 * velocity is continuous at every phase seam.
 */
public final class SplashView extends View {
    private static final long DURATION_MS = 2400;

    // Timeline (seconds), mirrors the confirmed v4 sample.
    private static final float TEXT_END = 0.72f;    // letters in
    private static final float POP_END = 1.18f;     // Nylon up
    private static final float BOARD_END = 1.45f;   // board stops
    private static final float ABOARD_END = 1.72f;  // on the board
    private static final float FADE_START = 1.55f;  // wordmark out
    private static final float FADE_END = 2.05f;
    private static final float RIDE_END = 2.28f;    // at nav spot
    private static final float SETTLE_END = 2.40f;  // settled

    private static final String WORD = "Nylon Ease";
    private static final float LETTER_STAGGER = 0.045f;
    private static final float LETTER_DUR = 0.36f;

    private final Runnable onDone;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private Bitmap cheerBmp;
    private Bitmap skateBmp;
    private Bitmap boardBmp;

    // Letter layout, measured once per size (no per-frame alloc).
    private final float[] letterX = new float[WORD.length()];
    private float textSize;
    private float textBaseline;

    private long startNs;
    private long frameNs;
    private boolean finished;
    private boolean running;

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
        // Pre-decode everything up front: no mid-animation hitch.
        Typeface font = Fonts.display(c);
        cheerBmp = load(c, R.drawable.nylon_pet_cheer);
        skateBmp = load(c, R.drawable.nylon_pet_skate);
        boardBmp = load(c, R.drawable.nylon_skateboard);
        textPaint.setTypeface(font);
        textPaint.setColor(Theme.PURPLE_DEEP);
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

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w == 0 || h == 0) return;
        // Fit the wordmark inside the width with side margins so
        // it never clips at 360dp (or narrower / landscape).
        float size = dp(56f);
        textPaint.setTextSize(size);
        float wordW = textPaint.measureText(WORD);
        float maxW = w - dp(48f);
        if (wordW > maxW) {
            size *= maxW / wordW;
            textPaint.setTextSize(size);
            wordW = textPaint.measureText(WORD);
        }
        textSize = size;
        textBaseline = h * 0.36f;
        // Per-letter centre x from cumulative advances.
        float x = (w - wordW) / 2f;
        float[] widths = new float[WORD.length()];
        textPaint.getTextWidths(WORD, widths);
        for (int i = 0; i < WORD.length(); i++) {
            letterX[i] = x + widths[i] / 2f;
            x += widths[i];
        }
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

    /** Quintic smootherstep: zero velocity/acceleration at ends. */
    private static float smoother(float u) {
        u = clamp01(u);
        return u * u * u * (u * (u * 6f - 15f) + 10f);
    }

    private static float hermite(float t, float t0, float t1,
                                 float v0, float v1) {
        return v0 + (v1 - v0) * smoother((t - t0) / (t1 - t0));
    }

    /** Smootherstep tent bump over [t0,t1], 1 in the middle. */
    private static float bump(float t, float t0, float t1) {
        if (t <= t0 || t >= t1) return 0f;
        float u = (t - t0) / (t1 - t0);
        return u < 0.5f ? smoother(u * 2f) : smoother(2f - u * 2f);
    }

    /** Overshoot pop for letters / Nylon entrance. */
    private static float pop(float u) {
        u = clamp01(u);
        float s = smoother(u);
        return s + 0.18f * (float) Math.sin(u * Math.PI) * (1f - u);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = elapsedMs() / 1000f;
        float cx = w / 2f;

        // Flat light-purple backdrop; fades only during the ride
        // so the homepage + nav bar are revealed beneath Nylon.
        float bgAlpha = 1f - smoother((t - ABOARD_END)
                / (RIDE_END - ABOARD_END));
        if (bgAlpha > 0f) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Theme.BG);
            paint.setAlpha(Math.round(255f * bgAlpha));
            canvas.drawRect(0f, 0f, w, h, paint);
            paint.setAlpha(255);
        }

        // ---- Wordmark: per-letter bounce in, drift up + fade out.
        float fade = smoother((t - FADE_START) / (FADE_END - FADE_START));
        if (fade < 1f) {
            float rise = fade * dp(55f);
            int alpha = Math.round(255f * (1f - fade));
            textPaint.setTextSize(textSize);
            for (int i = 0; i < WORD.length(); i++) {
                char ch = WORD.charAt(i);
                if (ch == ' ') continue;
                float u = (t - i * LETTER_STAGGER) / LETTER_DUR;
                if (u <= 0f) continue;
                float p = pop(u);
                float scale = 0.3f + 0.7f * p;
                float drop = (1f - smoother(u)) * dp(26f)
                        - bump(t, i * LETTER_STAGGER,
                                i * LETTER_STAGGER + LETTER_DUR)
                                * dp(6f);
                canvas.save();
                canvas.translate(letterX[i],
                        textBaseline - rise + drop);
                canvas.scale(scale, scale);
                textPaint.setAlpha(alpha);
                canvas.drawText(WORD, i, i + 1, 0f, 0f, textPaint);
                canvas.restore();
            }
            textPaint.setAlpha(255);
        }

        if (cheerBmp == null) return;

        // ---- Geometry anchors (dp-based, matches MainActivity).
        float petH = Math.min(dp(150f), Math.min(w, h) * 0.42f);
        float homeCx = cx;
        float homeCy = textBaseline + dp(118f);
        float boardW = dp(112f);
        float boardCy = homeCy + petH * 0.46f;
        float aboardH = dp(132f);
        float aboardCy = boardCy - aboardH * 0.36f;
        float navCx = dp(20f) + (w - dp(40f)) / 10f;
        float navCy = h - dp(98f);

        // ---- Standalone board: slides in from the right, then
        // fades out in sync with the pose cross-fade (no doubles).
        float poseMix = smoother((t - 1.56f) / (ABOARD_END - 1.56f));
        if (boardBmp != null && t >= POP_END && poseMix < 1f) {
            float boardCx = hermite(t, POP_END, BOARD_END,
                    w + boardW * 0.6f, homeCx);
            float bAspect = boardBmp.getWidth()
                    / (float) boardBmp.getHeight();
            float boardH = boardW / bAspect;
            rect.set(boardCx - boardW / 2f, boardCy - boardH / 2f,
                    boardCx + boardW / 2f, boardCy + boardH / 2f);
            paint.setAlpha(Math.round(255f * (1f - poseMix)));
            canvas.drawBitmap(boardBmp, null, rect, paint);
            paint.setAlpha(255);
        }

        if (t < TEXT_END) return; // Nylon not on stage yet

        // ---- Nylon state per phase.
        float petCx, petCy, drawH, rot = 0f, scaleY = 1f;
        if (t < POP_END) {
            // Pop up below the wordmark, screen centre.
            float u = (t - TEXT_END) / (POP_END - TEXT_END);
            float p = pop(u);
            drawH = petH * (0.55f + 0.45f * p);
            petCx = homeCx;
            petCy = homeCy + (1f - smoother(u)) * dp(64f)
                    - bump(t, TEXT_END, POP_END) * dp(10f);
            rot = -3f * bump(t, TEXT_END, POP_END);
        } else if (t < BOARD_END) {
            // Crouch / gather while the board slides in.
            float crouch = bump(t, POP_END, BOARD_END);
            drawH = petH;
            petCx = homeCx;
            petCy = homeCy + crouch * dp(7f);
            scaleY = 1f - 0.07f * crouch;
        } else if (t < ABOARD_END) {
            // Small hop onto the board.
            petCx = homeCx;
            petCy = hermite(t, BOARD_END, ABOARD_END, homeCy, aboardCy)
                    - bump(t, BOARD_END, ABOARD_END) * dp(30f);
            drawH = hermite(t, BOARD_END, ABOARD_END, petH, aboardH);
            rot = -3f * bump(t, BOARD_END, ABOARD_END);
            scaleY = 1f - 0.05f * bump(t, ABOARD_END - 0.07f,
                    ABOARD_END + 0.05f);
        } else if (t < RIDE_END) {
            // Ride facing right to the tab-bar skate spot.
            petCx = hermite(t, ABOARD_END, RIDE_END, homeCx, navCx);
            float u = clamp01((t - ABOARD_END) / (RIDE_END - ABOARD_END));
            float bob = (1f - (float) Math.cos(u * Math.PI * 4f)) * 0.5f
                    * bump(t, ABOARD_END, RIDE_END) * dp(1.5f);
            petCy = hermite(t, ABOARD_END, RIDE_END, aboardCy, navCy)
                    + bob - bump(t, RIDE_END - 0.10f, SETTLE_END)
                            * dp(2f);
            drawH = hermite(t, ABOARD_END, RIDE_END, aboardH, dp(40f));
            rot = 2.5f * bump(t, ABOARD_END, RIDE_END);
        } else {
            // Settled exactly on the home skateView spot.
            petCx = navCx;
            petCy = navCy - bump(t, RIDE_END - 0.10f, SETTLE_END)
                    * dp(2f);
            drawH = dp(40f);
        }
        scaleY -= 0.04f * bump(t, RIDE_END - 0.02f, SETTLE_END);

        // Draw cheer and/or riding pose (cross-fade at landing).
        // Facing: cheer is front-facing, skate pose faces right;
        // scaleX is +1 at every instant, never mirrored.
        if (poseMix < 1f) {
            drawPet(canvas, cheerBmp, petCx, petCy, drawH, rot, scaleY,
                    Math.round(255f * (1f - poseMix)));
        }
        if (poseMix > 0f && skateBmp != null) {
            drawPet(canvas, skateBmp, petCx, petCy, drawH, rot, scaleY,
                    Math.round(255f * poseMix));
        }
    }

    private void drawPet(Canvas canvas, Bitmap bmp, float cx, float cy,
                         float drawH, float rot, float scaleY, int alpha) {
        float aspect = bmp.getWidth() / (float) bmp.getHeight();
        float drawW = drawH * aspect;
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(rot);
        canvas.scale(1f, scaleY); // facing right, always
        rect.set(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f);
        paint.setAlpha(alpha);
        canvas.drawBitmap(bmp, null, rect, paint);
        paint.setAlpha(255);
        canvas.restore();
    }
}
