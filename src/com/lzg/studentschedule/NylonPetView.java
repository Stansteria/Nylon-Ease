package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Nylon desktop-pet stage across the top of the Today page (v0.9).
 *
 * Scenes rotate at a calm pace: patrol walk, pause poses (stretch /
 * wave / think / milk tea / book pile), study break (laptop coding
 * or homework) after 5s without a tap, and now and then a little
 * theatre piece — Nylon rides a bicycle across the runway.
 * Tap Nylon and it stops to bounce with a speech
 * bubble (sometimes cheering, sometimes on fire).
 *
 * v0.9 anti-twitch rework (user: "尼龙在抽搐，状态更新太频繁"):
 * every state has a minimum dwell time, transitions are scheduled
 * seconds apart (never per-frame random), and position / rotation /
 * scale / size are all smoothed with frame-rate independent lerp,
 * so nothing jumps. The footprint ovals that followed the pet
 * (read as "three shadow circles") are gone; the stage is the
 * page's plain light purple with a scatter of faint small
 * sticks (v0.14, matching the splash curtain) and a faint
 * dashed ground line.
 *
 * State is static so the pet keeps its place/mood across page
 * rebuilds. The frame loop runs only while attached + visible and
 * invalidates only this view.
 */
public final class NylonPetView extends View {
    private static final String[] LINES = {
            "别戳啦！", "燃起来了！", "学习中…", "尼龙在努力！",
            "今天也要加油", "戳我干嘛～", "代码写完了吗？", "冲鸭！",
            "巡逻中，别挡路", "走走更健康", "喝口奶茶歇歇",
            "这题我会！", "DDL 在追我…",
    };
    private static final int MODE_WALK = 0, MODE_PAUSE = 1,
            MODE_ACTIVITY = 2, MODE_HAPPY = 3, MODE_BIKE = 4,
            MODE_RUN = 6, MODE_GREET = 7;
    // Deterministic scene rotation (v0.10, trimmed v0.14):
    // greeting -> bicycle -> patrol walk -> pause pose
    // -> repeat. Every scene is guaranteed to appear. Tapping
    // pauses the rotation into a study / coding break, then the
    // rotation resumes where it left off.
    private static final int[] SCENES = {
            MODE_GREET, MODE_BIKE, MODE_WALK, MODE_PAUSE};
    private static int sceneIdx = 0;
    private static final Random RANDOM = new Random();
    private static final String[] GLYPHS_CODE = {"</>", "{ }", ";", "01"};
    private static final String[] GLYPHS_HOMEWORK = {"✎", "a²", "√", "…"};

    // Minimum dwell per mode (ms): the pet never flickers between
    // states faster than this (a tap may interrupt into HAPPY).
    private static long minDwell(int m) {
        switch (m) {
            case MODE_WALK: return 6000;
            case MODE_PAUSE: return 3000;
            case MODE_ACTIVITY: return 7000;
            case MODE_HAPPY: return 1400;
            case MODE_BIKE: return 5000;
            case MODE_RUN: return 3000;
            case MODE_GREET: return 3200;
            default: return 3000;
        }
    }

    // Static pet state (survives page rebuilds).
    private static float posFrac = 0.18f;      // 0..1 along the runway
    private static int dir = 1;                // 1 right, -1 left
    private static int mode = MODE_GREET;
    private static long modeEnteredMs = System.currentTimeMillis();
    private static long modeUntilMs = modeEnteredMs + 3800;
    private static long lastTapMs = modeEnteredMs;
    private static int idleMode = 0;           // 0 laptop, 1 homework
    private static int pausePose = 0;
    private static int happyPose = 0;
    private static float stepPhase;
    private static long lastFrameMs;
    private static String bubble;
    private static long bubbleUntilMs;
    private static long tapAnimStartMs;
    // Smoothed display values (anti-twitch lerp targets).
    private static float dispFrac = posFrac;
    private static float dispRot, dispScaleX = 1f, dispScaleY = 1f;
    private static float dispDw = -1, dispDh = -1, dispBob;
    // v0.12: each scene spawns at a random spot on the runway
    // (user: not always starting from the left) with a little
    // pop-in so the appearance reads as intentional, not a jump.
    private static long spawnAtMs;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint groundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private Bitmap idleBmp, happyBmp, laptopBmp, homeworkBmp, fireBmp;
    private Bitmap bikeBmp, cheerBmp, stretchBmp, booksBmp;
    private Bitmap thinkBmp, waveBmp, runBmp, milkteaBmp;
    private float petCx = -1, petCy = -1, petHalf = 1;
    private boolean running;
    // v0.11: user said 15fps looked laggy — drive the pet from
    // Choreographer so it animates at display vsync (~60fps).
    // Energy is saved by stopping off-screen and redrawing only
    // this view, not by dropping frames.
    private final Choreographer.FrameCallback frame =
            new Choreographer.FrameCallback() {
                @Override public void doFrame(long frameTimeNs) {
                    if (!running) return;
                    invalidate();
                    Choreographer.getInstance()
                            .postFrameCallback(this);
                }
            };
    private final DashPathEffect groundDash = new DashPathEffect(
            new float[]{18f, 18f}, 8f);
    private final Paint.FontMetrics fontMetrics =
            new Paint.FontMetrics();
    // Small-stick stage decoration (v0.14): faint sticks +
    // sparkles scattered on the plain light-purple ground,
    // matching the splash curtain. Geometry is scaled once in
    // onSizeChanged and batched into one drawLines per frame —
    // no per-frame allocation.
    private static final int STICK_COUNT = 20;
    private static final int SPARKLE_COUNT = 4;
    private static final int SEG_COUNT = STICK_COUNT + SPARKLE_COUNT * 2;
    private final float[] stickSegs = new float[SEG_COUNT * 4];

    public NylonPetView(Context c) {
        super(c);
        setClickable(true);
        setContentDescription("尼龙桌宠，在顶部走动、骑车，点一点有反应");
        idleBmp = load(R.drawable.nylon_pet_idle);
        happyBmp = load(R.drawable.nylon_pet_happy);
        laptopBmp = load(R.drawable.nylon_pet_laptop);
        homeworkBmp = load(R.drawable.nylon_pet_homework);
        fireBmp = load(R.drawable.nylon_pet_fire);
        bikeBmp = load(R.drawable.nylon_pet_bike);
        cheerBmp = load(R.drawable.nylon_pet_cheer);
        stretchBmp = load(R.drawable.nylon_pet_stretch);
        booksBmp = load(R.drawable.nylon_pet_books);
        thinkBmp = load(R.drawable.nylon_pet_think);
        waveBmp = load(R.drawable.nylon_pet_wave);
        runBmp = load(R.drawable.nylon_pet_run);
        milkteaBmp = load(R.drawable.nylon_pet_milktea);
        textPaint.setTypeface(Fonts.of(c, true));
        textPaint.setTextAlign(Paint.Align.CENTER);
        groundPaint.setStyle(Paint.Style.STROKE);
        groundPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    // Decoded once per process and shared by every pet instance:
        // page rebuilds used to re-decode every PNG on each tab switch.
    private static final java.util.Map<Integer, Bitmap> BMP_CACHE =
            new java.util.HashMap<Integer, Bitmap>();

    private Bitmap load(int res) {
        Bitmap cached = BMP_CACHE.get(res);
        if (cached != null) return cached;
        try {
            // Decode near display size (pet is ~94dp tall): the
            // 512px sources at sample 2 are plenty and halve the
            // memory / draw cost.
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeResource(getResources(), res, bounds);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= 288) sample *= 2;
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeResource(
                    getResources(), res, opts);
            if (bmp != null) BMP_CACHE.put(res, bmp);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /** Scatter the faint stick decoration for this stage size. */
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w == 0 || h == 0) return;
        Random r = new Random(20261224L);
        int i = 0;
        for (int n = 0; n < STICK_COUNT; n++, i += 4) {
            float cx = (0.03f + r.nextFloat() * 0.94f) * w;
            float cy = (0.08f + r.nextFloat() * 0.84f) * h;
            float ang = r.nextFloat() * (float) Math.PI;
            float half = dp(3.5f + r.nextFloat() * 4.5f);
            stickSegs[i] = cx - (float) Math.cos(ang) * half;
            stickSegs[i + 1] = cy - (float) Math.sin(ang) * half;
            stickSegs[i + 2] = cx + (float) Math.cos(ang) * half;
            stickSegs[i + 3] = cy + (float) Math.sin(ang) * half;
        }
        for (int n = 0; n < SPARKLE_COUNT; n++) {
            float cx = (0.06f + r.nextFloat() * 0.88f) * w;
            float cy = (0.10f + r.nextFloat() * 0.55f) * h;
            float ang = r.nextFloat() * (float) Math.PI;
            float half = dp(4f + r.nextFloat() * 2.5f);
            for (int k = 0; k < 2; k++, i += 4) {
                float a = ang + k * (float) Math.PI / 2f;
                float len = k == 0 ? half : half * 0.72f;
                stickSegs[i] = cx - (float) Math.cos(a) * len;
                stickSegs[i + 1] = cy - (float) Math.sin(a) * len;
                stickSegs[i + 2] = cx + (float) Math.cos(a) * len;
                stickSegs[i + 3] = cy + (float) Math.sin(a) * len;
            }
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lastFrameMs = System.currentTimeMillis();
        running = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    @Override protected void onDetachedFromWindow() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(frame);
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View v, int visibility) {
        super.onVisibilityChanged(v, visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            if (!running) {
                lastFrameMs = System.currentTimeMillis();
                running = true;
                Choreographer.getInstance().postFrameCallback(frame);
            }
        } else {
            running = false;
            Choreographer.getInstance().removeFrameCallback(frame);
        }
    }

    private static void enterMode(int m, long now, long durationMs) {
        mode = m;
        modeEnteredMs = now;
        modeUntilMs = now + durationMs;
    }

    private static boolean dwellOk(long now) {
        return now - modeEnteredMs >= minDwell(mode);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float dx = e.getX() - petCx, dy = e.getY() - petCy;
            float hit = Math.max(petHalf + dp(18), dp(56));
            if (petCx < 0 || dx * dx + dy * dy > hit * hit) {
                return false; // not on the pet: let the page scroll
            }
            long now = System.currentTimeMillis();
            if (now - tapAnimStartMs < 500) {
                return true; // debounce rapid poking
            }
            lastTapMs = now;
            tapAnimStartMs = now;
            // v0.10: touching Nylon pauses the scene rotation and
            // it settles down to study or code for a while, then
            // the rotation resumes where it left off.
            idleMode = RANDOM.nextInt(2);
            enterMode(MODE_ACTIVITY, now, 6500);
            bubble = idleMode == 0 ? "好啦，敲代码…" : "好啦，写作业…";
            bubbleUntilMs = now + 1900;
            performClick();
            invalidate();
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    /** Random spawn spot along the runway (v0.12). */
    private static float randomFrac(float lo, float hi) {
        return lo + RANDOM.nextFloat() * (hi - lo);
    }

    /** Start scene SCENES[idx] (deterministic rotation, v0.10;
     *  random spawn position + direction, v0.12). */
    private static void enterScene(int idx, long now) {
        sceneIdx = ((idx % SCENES.length) + SCENES.length)
                % SCENES.length;
        int m = SCENES[sceneIdx];
        spawnAtMs = now;
        switch (m) {
            case MODE_GREET:
                posFrac = randomFrac(0.08f, 0.92f);
                dispFrac = posFrac;
                dir = RANDOM.nextBoolean() ? 1 : -1;
                enterMode(m, now, 3800);
                bubble = "嗨！今天也要加油";
                bubbleUntilMs = now + 2000;
                break;
            case MODE_BIKE:
                // Spawn mid-runway at a random spot, ride a
                // random direction (bounce at the ends until the
                // scene's dwell is served).
                posFrac = randomFrac(0.12f, 0.88f);
                dispFrac = posFrac;
                dir = RANDOM.nextBoolean() ? 1 : -1;
                enterMode(m, now, 11000);
                bubble = "骑车去上课！";
                bubbleUntilMs = now + 1800;
                break;
            case MODE_PAUSE:
                pausePose = RANDOM.nextInt(5);
                posFrac = randomFrac(0.08f, 0.92f);
                dispFrac = posFrac;
                dir = RANDOM.nextBoolean() ? 1 : -1;
                enterMode(m, now, 4200);
                if (pausePose == 3) {
                    bubble = "喝口奶茶歇歇";
                    bubbleUntilMs = now + 1800;
                }
                break;
            default: // MODE_WALK patrol
                posFrac = randomFrac(0.08f, 0.92f);
                dispFrac = posFrac;
                dir = RANDOM.nextBoolean() ? 1 : -1;
                enterMode(MODE_WALK, now, 7000);
                break;
        }
    }

    /** Advance the calm state machine. Returns dt seconds. */
    private float step(long now, float travelPx) {
        float dt = lastFrameMs == 0 ? 0.066f
                : Math.min(0.12f, (now - lastFrameMs) / 1000f);
        lastFrameMs = now;
        if (travelPx <= 1) return dt;

        // Scene finished -> next in the deterministic rotation.
        // ACTIVITY (tap break) and HAPPY resume the rotation
        // afterwards.
        if (now >= modeUntilMs && dwellOk(now)) {
            if (mode == MODE_ACTIVITY || mode == MODE_HAPPY) {
                enterScene(sceneIdx + 1, now);
            } else {
                enterScene(sceneIdx + 1, now);
            }
            return dt;
        }

        switch (mode) {
            case MODE_WALK:
                stepPhase += dt * 5.6f;
                posFrac += dir * dp(42) * dt / travelPx;
                if (posFrac >= 1f) { posFrac = 1f; dir = -1; }
                else if (posFrac <= 0f) { posFrac = 0f; dir = 1; }
                break;
            case MODE_BIKE:
                stepPhase += dt * 7f;
                posFrac += dir * dp(92) * dt / travelPx;
                if (posFrac >= 1f || posFrac <= 0f) {
                    posFrac = Math.max(0f, Math.min(1f, posFrac));
                    dir = -dir;
                    if (dwellOk(now)) enterScene(sceneIdx + 1, now);
                }
                break;
            default:
                break;
        }
        return dt;
    }


    private Bitmap currentBitmap() {
        switch (mode) {
            case MODE_ACTIVITY:
                return idleMode == 0 ? laptopBmp : homeworkBmp;
            case MODE_HAPPY:
                return happyPose == 2 && fireBmp != null ? fireBmp
                        : happyPose == 1 && cheerBmp != null ? cheerBmp
                        : happyBmp;
            case MODE_GREET:
                return waveBmp;
            case MODE_BIKE:
                return bikeBmp;
            case MODE_RUN:
                return runBmp;
            case MODE_PAUSE:
                switch (pausePose) {
                    case 0: return stretchBmp;
                    case 1: return waveBmp;
                    case 2: return thinkBmp;
                    case 3: return milkteaBmp;
                    default: return booksBmp;
                }
            default:
                return idleBmp;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        long now = System.currentTimeMillis();
        float t = now / 1000f;

        float groundY = h - dp(8);
        float petH = Math.min(dp(94), h - dp(38));
        float margin = petH * 0.62f + dp(6);
        float travel = Math.max(1f, w - margin * 2f);
        float dt = step(now, travel);

        Bitmap bmp = currentBitmap();
        if (bmp == null) bmp = idleBmp;

        // Smooth position (frame-rate independent lerp).
        float k = 1f - (float) Math.exp(-dt * 7f);
        dispFrac += (posFrac - dispFrac) * k;
        float cx = margin + dispFrac * travel;

        float aspect = bmp == null ? 1f
                : bmp.getWidth() / (float) bmp.getHeight();
        float dw = petH * aspect;
        if (dw > dp(150)) dw = dp(150);
        float dh = dw / aspect;
        if (dh > petH) {
            dh = petH;
            dw = dh * aspect;
        }
        if (dispDw < 0) { dispDw = dw; dispDh = dh; }
        float ks = 1f - (float) Math.exp(-dt * 6f);
        dispDw += (dw - dispDw) * ks;
        dispDh += (dh - dispDh) * ks;
        dw = dispDw;
        dh = dispDh;

        // Plain light-purple stage + faint small sticks (v0.14,
        // same decoration language as the splash curtain), then
        // the faint dashed ground line. No shadow ovals.
        groundPaint.setColor(Theme.PURPLE_MID);
        groundPaint.setAlpha(42);
        groundPaint.setStrokeWidth(dp(2f));
        groundPaint.setPathEffect(null);
        canvas.drawLines(stickSegs, groundPaint);
        groundPaint.setAlpha(64);
        groundPaint.setPathEffect(groundDash);
        canvas.drawLine(dp(10), groundY, w - dp(10), groundY, groundPaint);
        groundPaint.setPathEffect(null);
        groundPaint.setAlpha(255);

        // Target motion per mode, then smoothed (no twitch).
        float bob = 0f, rotation = 0f, scaleX = 1f, scaleY = 1f;
        float breathe = 1f + 0.02f * (float) Math.sin(t * 2.1f);
        // Blink: a quick squash dip every ~3.4s so Nylon reads as
        // alive, not a sliding sticker (v0.10).
        float blinkPhase = (t % 3.4f);
        float blink = blinkPhase < 0.14f
                ? (float) Math.sin(blinkPhase / 0.14f * Math.PI) : 0f;
        switch (mode) {
            case MODE_GREET:
                // Waving hello: sway + little hops.
                rotation = 6f * (float) Math.sin(t * 5.2f);
                bob = -Math.abs((float) Math.sin(t * 5.2f)) * dp(4f);
                scaleY = breathe;
                scaleX = 1f;
                break;
            case MODE_WALK:
                bob = -Math.abs((float) Math.sin(stepPhase)) * dp(4.2f);
                rotation = dir * 3.6f * (float) Math.sin(stepPhase);
                scaleY = 1f + 0.035f * (float) Math.sin(stepPhase * 2f);
                scaleX = 1f / scaleY;
                break;
            case MODE_RUN:
                bob = -Math.abs((float) Math.sin(stepPhase)) * dp(5f);
                rotation = dir * 5f;
                break;
            case MODE_BIKE:
                // Pedalling bounce + lean into the ride.
                bob = -Math.abs((float) Math.sin(stepPhase * 1.6f))
                        * dp(3.2f);
                rotation = dir * (2.5f
                        + 2f * (float) Math.sin(stepPhase));
                scaleY = 1f + 0.02f * (float) Math.sin(stepPhase * 3.2f);
                scaleX = 1f / scaleY;
                break;
            case MODE_PAUSE: {
                float p = Math.min(1f,
                        (now - modeEnteredMs) / 900f);
                float stretch = (float) Math.sin(p * Math.PI * 0.5f);
                scaleY = 1f + 0.05f * stretch;
                scaleX = 1f - 0.03f * stretch;
                bob = dp(1.5f) * stretch;
                rotation = 1.6f * (float) Math.sin(t * 1.8f);
                break;
            }
            case MODE_ACTIVITY:
                // Typing / writing: quick paw-bob + head tilt.
                bob = dp(2f) * (float) Math.sin(
                        t * (idleMode == 0 ? 7f : 4.4f));
                rotation = (idleMode == 0 ? 1.2f : 2.4f)
                        * (float) Math.sin(
                                t * (idleMode == 0 ? 3.5f : 2.2f));
                scaleX = scaleY = breathe;
                break;
            case MODE_HAPPY: {
                float p = Math.min(1f, (now - tapAnimStartMs) / 1400f);
                float spring = (float) (Math.sin(p * Math.PI * 2.2f)
                        * (1f - p));
                scaleX = 1f + 0.10f * spring;
                scaleY = 1f - 0.07f * spring;
                rotation = 7f * spring;
                bob = -dp(10) * (float) Math.sin(p * Math.PI);
                break;
            }
            default:
                scaleX = scaleY = breathe;
                break;
        }
        scaleY *= 1f - 0.07f * blink;
        float kr = 1f - (float) Math.exp(-dt * 10f);
        dispRot += (rotation - dispRot) * kr;
        dispScaleX += (scaleX - dispScaleX) * kr;
        dispScaleY += (scaleY - dispScaleY) * kr;
        dispBob += (bob - dispBob) * kr;

        float cy = groundY - dh / 2f + dispBob;
        petCx = cx;
        petCy = cy;
        petHalf = Math.max(dw, dh) / 2f;

        // Side-view poses face the travel direction; front poses
        // never flip (flipping the winking idle read as twitching).
        boolean sidePose = mode == MODE_BIKE || mode == MODE_RUN;
        float face = sidePose ? dir : 1f;

        // Speed lines trailing the bicycle (drawn, not part of the
        // sticker, so the ride reads as motion).
        if (mode == MODE_BIKE) {
            groundPaint.setColor(Theme.PURPLE_MID);
            groundPaint.setAlpha(120);
            groundPaint.setStrokeWidth(dp(2.2f));
            for (int i = 0; i < 3; i++) {
                float ly = cy - dh * 0.28f + i * dh * 0.24f;
                float len = dp(16 + i * 7)
                        * (0.7f + 0.3f * (float) Math.sin(
                                stepPhase * 2f + i));
                float lx = cx - dir * (dw / 2f + dp(6));
                canvas.drawLine(lx, ly, lx - dir * len, ly, groundPaint);
            }
            groundPaint.setAlpha(255);
        }

        if (bmp != null) {
            // Spawn pop-in (v0.12): ease-out-back scale + fade
            // over 450ms so random-position appearances settle
            // in instead of teleporting.
            float spawnP = spawnAtMs == 0 ? 1f : Math.min(1f,
                    (now - spawnAtMs) / 450f);
            float back = 1f + 2.2f * (float) Math.pow(spawnP - 1f, 3)
                    + 1.2f * (float) Math.pow(spawnP - 1f, 2);
            float spawnScale = 0.55f + 0.45f * back;
            canvas.save();
            canvas.translate(cx, cy + (1f - spawnP) * dp(6));
            canvas.rotate(dispRot);
            canvas.scale(face * dispScaleX * spawnScale,
                    dispScaleY * spawnScale);
            rect.set(-dw / 2f, -dh / 2f, dw / 2f, dh / 2f);
            paint.setAlpha(Math.round(255 * Math.min(1f,
                    spawnP * 1.6f)));
            canvas.drawBitmap(bmp, null, rect, paint);
            paint.setAlpha(255);
            canvas.restore();
        }

        // Floating glyphs while studying (slow drift).
        if (mode == MODE_ACTIVITY) {
            String[] glyphs = idleMode == 0 ? GLYPHS_CODE
                    : GLYPHS_HOMEWORK;
            textPaint.setTextSize(dp(11));
            for (int i = 0; i < glyphs.length; i++) {
                float phase = (t * 0.22f + i * 0.27f) % 1f;
                float gx = cx + (i - 1.5f) * dp(22);
                float gy = cy - dh / 2f - dp(2) - phase * dp(18);
                textPaint.setColor(idleMode == 0
                        ? Theme.PURPLE : Theme.GOLD_DEEP);
                textPaint.setAlpha(Math.round(210 * (1f - phase)));
                canvas.drawText(glyphs[i], gx, gy, textPaint);
            }
            textPaint.setAlpha(255);
        }

        // Hearts / stars burst on tap.
        if (mode == MODE_HAPPY
                || (mode == MODE_ACTIVITY
                        && now - tapAnimStartMs < 900)) {
            float p = Math.min(1f, (now - tapAnimStartMs) / 1400f);
            for (int i = 0; i < 7; i++) {
                double ang = -Math.PI / 2 + (i - 3) * 0.42;
                float dist = dp(16) + p * dp(38);
                float px = cx + (float) Math.cos(ang) * dist;
                float py = cy - dp(20) + (float) Math.sin(ang) * dist
                        - p * dp(10);
                int alpha = Math.round(255 * Math.max(0f, 1f - p));
                if (i % 2 == 0) drawHeart(canvas, px, py, dp(6), alpha);
                else drawStar(canvas, px, py, dp(6), alpha);
            }
        }

        // Speech bubble follows the pet, clamped to the runway.
        if (bubble != null && now < bubbleUntilMs) {
            float appear = Math.min(1f, (bubbleUntilMs - now) / 250f);
            textPaint.setTextSize(dp(12.5f));
            float tw = textPaint.measureText(bubble);
            float bw = tw + dp(18), bh = dp(24);
            float bx = Math.max(dp(2), Math.min(w - bw - dp(2), cx - bw / 2f));
            float by = Math.max(dp(1), cy - dh / 2f - bh - dp(10));
            rect.set(bx, by, bx + bw, by + bh);
            paint.setColor(Color.WHITE);
            paint.setAlpha(Math.round(245 * appear));
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, paint);
            path.reset();
            float tailX = Math.max(bx + dp(10),
                    Math.min(bx + bw - dp(10), cx));
            path.moveTo(tailX - dp(5), by + bh - dp(2));
            path.lineTo(tailX + dp(5), by + bh - dp(2));
            path.lineTo(tailX, by + bh + dp(6));
            path.close();
            canvas.drawPath(path, paint);
            paint.setAlpha(255);
            textPaint.setColor(Theme.PURPLE_DEEP);
            textPaint.setAlpha(Math.round(255 * appear));
            textPaint.getFontMetrics(fontMetrics);
            canvas.drawText(bubble, bx + bw / 2f,
                    by + bh / 2f - (fontMetrics.ascent
                            + fontMetrics.descent) / 2f, textPaint);
            textPaint.setAlpha(255);
        }
    }

    private void drawHeart(Canvas canvas, float x, float y, float s, int alpha) {
        path.reset();
        path.moveTo(x, y + s * 0.9f);
        path.cubicTo(x - s * 1.4f, y - s * 0.1f, x - s * 0.7f, y - s * 1.1f,
                x, y - s * 0.35f);
        path.cubicTo(x + s * 0.7f, y - s * 1.1f, x + s * 1.4f, y - s * 0.1f,
                x, y + s * 0.9f);
        path.close();
        paint.setColor(Color.rgb(244, 114, 182));
        paint.setAlpha(alpha);
        canvas.drawPath(path, paint);
        paint.setAlpha(255);
    }

    private void drawStar(Canvas canvas, float x, float y, float s, int alpha) {
        path.reset();
        for (int i = 0; i < 10; i++) {
            double ang = -Math.PI / 2 + i * Math.PI / 5;
            float r = i % 2 == 0 ? s : s * 0.45f;
            float px = x + (float) Math.cos(ang) * r;
            float py = y + (float) Math.sin(ang) * r;
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
        paint.setColor(Color.rgb(217, 164, 65));
        paint.setAlpha(alpha);
        canvas.drawPath(path, paint);
        paint.setAlpha(255);
    }
}
