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
 * theatre piece — Nylon rides a bicycle across the runway, or
 * pushes a curling stone that slides over and knocks the other
 * stone away. Tap Nylon and it stops to bounce with a speech
 * bubble (sometimes cheering, sometimes on fire).
 *
 * v0.9 anti-twitch rework (user: "尼龙在抽搐，状态更新太频繁"):
 * every state has a minimum dwell time, transitions are scheduled
 * seconds apart (never per-frame random), and position / rotation /
 * scale / size are all smoothed with frame-rate independent lerp,
 * so nothing jumps. The footprint ovals that followed the pet
 * (read as "three shadow circles") are gone; only a faint dashed
 * ground line remains.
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
            MODE_CURLING = 5, MODE_RUN = 6, MODE_GREET = 7;
    // v0.10 deterministic scene rotation (user never saw the bike /
    // curling when scenes were purely random and the study break
    // kept pre-empting them): greeting -> bicycle -> curling ->
    // patrol walk -> pause pose -> repeat. Every scene is
    // guaranteed to appear. Tapping pauses the rotation into a
    // study / coding break, then the rotation resumes.
    private static final int[] SCENES = {
            MODE_GREET, MODE_BIKE, MODE_CURLING, MODE_WALK, MODE_PAUSE};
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
            case MODE_CURLING: return 6000;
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
    // Curling theatre physics (fractions of the runway).
    private static float stoneFrac, stoneVel, targetFrac, targetVel;
    private static boolean stoneHit;
    // v0.13: a stone whose speed falls to the static-friction
    // threshold is locked stopped (velocity exactly 0, rotation
    // frozen) — it can never creep or restart on its own.
    private static boolean stoneStopped = true, targetStopped = true;
    private static long curlCheerAtMs;
    // v0.11 curling rework: full little scene with phases —
    // slide-in pushing, crouch/wind-up, release, spinning stone
    // with ice trail, collision (target spins away, chips fly,
    // haptic tick), cheer. Times are ms since scene start.
    private static long curlStartMs, curlHitMs;
    private static float stoneRot, targetRot, stoneDeflect;
    private static boolean curlReleased;
    private static float curlRingFrac = 0.80f;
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
    private Bitmap bikeBmp, curlingBmp, cheerBmp, stretchBmp, booksBmp;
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

    public NylonPetView(Context c) {
        super(c);
        setClickable(true);
        setContentDescription("尼龙桌宠，在顶部走动、骑车、打冰壶，点一点有反应");
        idleBmp = load(R.drawable.nylon_pet_idle);
        happyBmp = load(R.drawable.nylon_pet_happy);
        laptopBmp = load(R.drawable.nylon_pet_laptop);
        homeworkBmp = load(R.drawable.nylon_pet_homework);
        fireBmp = load(R.drawable.nylon_pet_fire);
        bikeBmp = load(R.drawable.nylon_pet_bike);
        curlingBmp = load(R.drawable.nylon_pet_curling);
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
    // page rebuilds used to re-decode 14 PNGs on every tab switch.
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
            case MODE_CURLING:
                dir = 1;
                posFrac = randomFrac(0.0f, 0.06f);
                dispFrac = posFrac;
                stoneFrac = posFrac + 0.24f;
                stoneVel = 0f;
                targetFrac = randomFrac(0.74f, 0.86f);
                curlRingFrac = targetFrac;
                targetVel = 0f;
                stoneHit = false;
                stoneStopped = true;
                targetStopped = true;
                curlCheerAtMs = 0;
                curlStartMs = now;
                curlHitMs = 0;
                stoneRot = 0f;
                targetRot = 0f;
                stoneDeflect = 0f;
                curlReleased = false;
                enterMode(m, now, 8200);
                bubble = "看我的冰壶！";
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
        // ACTIVITY (tap break) resumes the rotation afterwards;
        // HAPPY is only the brief curling cheer.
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
            case MODE_CURLING: {
                // Phases: 0-1.15s slide in pushing the stone,
                // 1.15-1.75s crouch / wind-up, release at 1.75s,
                // stone spins down the ice, collision, cheer.
                float e = (now - curlStartMs) / 1000f;
                if (e < 1.15f) {
                    float p = e / 1.15f;
                    float ease = 1f - (1f - p) * (1f - p);
                    posFrac = 0.13f * ease;
                    stoneFrac = posFrac + 0.24f;
                } else if (e < 1.75f) {
                    posFrac = 0.13f;
                    stoneFrac = 0.37f;
                } else {
                    if (!curlReleased) {
                        curlReleased = true;
                        // Launch speed sized to the actual gap so
                        // the stone always arrives with a modest,
                        // readable pace (never dies short, never
                        // rockets in): v^2 = va^2 + 2*a*d.
                        float gap = Math.max(0.05f,
                                (targetFrac - STONE_GAP) - stoneFrac);
                        float va = 0.17f;
                        stoneVel = (float) Math.sqrt(va * va
                                + 2f * STONE_FRICTION * gap);
                        stoneStopped = false;
                    }
                    // Nylon glides a little after the release,
                    // then stops to watch.
                    posFrac = Math.min(0.21f, posFrac + 0.055f * dt);
                    stepCurlingPhysics(now, dt);
                }
                break;
            }
            default:
                break;
        }
        return dt;
    }


    // Curling physics constants (fractions of the runway / second).
    private static final float STONE_GAP = 0.052f;      // centre distance at contact
    private static final float STONE_FRICTION = 0.055f; // own stone decel
    private static final float TARGET_FRICTION = 0.115f;
    private static final float STOP_EPS = 0.015f;       // static-friction threshold
    private static final float TARGET_MAX = 0.965f;

    /**
     * v0.13 physics, done strictly. The old code clamped the
     * target stone's position at the rink edge but left its
     * velocity decaying and its handle rotating, and the own
     * stone's vertical deflect offset kept settling after it
     * had stopped horizontally — so a stone could look stopped
     * and then "move again". Now: friction integrates exactly
     * (a stone that would cross zero speed inside a step travels
     * only its true stopping distance v^2/2a and locks stopped
     * with velocity exactly 0), rotation is driven by actual
     * displacement (frozen when stopped), hitting the edge
     * zeroes velocity, and the collision is an equal-mass
     * restitution exchange that only fires while approaching.
     * Sub-stepped so a long frame cannot tunnel through contact.
     */
    private void stepCurlingPhysics(long now, float dt) {
        float remaining = dt;
        while (remaining > 0f) {
            float h = Math.min(remaining, 1f / 240f);
            remaining -= h;

            // Own stone.
            if (!stoneStopped && stoneVel > 0f) {
                float dx;
                if (stoneVel <= STONE_FRICTION * h + STOP_EPS) {
                    dx = stoneVel * stoneVel / (2f * STONE_FRICTION);
                    stoneVel = 0f;
                    stoneStopped = true;
                } else {
                    float vNext = stoneVel - STONE_FRICTION * h;
                    dx = (stoneVel + vNext) * 0.5f * h;
                    stoneVel = vNext;
                }
                stoneFrac += dx;
                stoneRot += dx * 620f; // rotation from displacement
            }

            // Collision: only while genuinely approaching.
            if (!stoneHit && !stoneStopped
                    && stoneFrac >= targetFrac - STONE_GAP
                    && stoneVel > targetVel) {
                stoneHit = true;
                curlHitMs = now;
                stoneFrac = targetFrac - STONE_GAP; // separate
                float e = 0.82f; // restitution, equal masses
                float v1 = stoneVel, v2 = targetVel;
                stoneVel = ((1f - e) * v1 + (1f + e) * v2) * 0.5f;
                targetVel = ((1f + e) * v1 + (1f - e) * v2) * 0.5f;
                if (stoneVel <= STOP_EPS) {
                    stoneVel = 0f;
                    stoneStopped = true;
                }
                targetStopped = targetVel <= STOP_EPS;
                if (targetStopped) targetVel = 0f;
                stoneDeflect = 1f;
                bubble = "撞到啦！";
                bubbleUntilMs = now + 2100;
                performHapticFeedback(
                        android.view.HapticFeedbackConstants.LONG_PRESS);
            }

            // Target stone.
            if (!targetStopped && targetVel > 0f) {
                float dx;
                if (targetVel <= TARGET_FRICTION * h + STOP_EPS) {
                    dx = targetVel * targetVel / (2f * TARGET_FRICTION);
                    targetVel = 0f;
                    targetStopped = true;
                } else {
                    float vNext = targetVel - TARGET_FRICTION * h;
                    dx = (targetVel + vNext) * 0.5f * h;
                    targetVel = vNext;
                }
                targetFrac += dx;
                targetRot += dx * 620f;
                if (targetFrac >= TARGET_MAX) {
                    // Edge of the runway: stop dead, no residual
                    // velocity, no continued handle spin.
                    targetFrac = TARGET_MAX;
                    targetVel = 0f;
                    targetStopped = true;
                }
            }
        }
        // Deflect is a brief visual kick only while the stone is
        // still sliding; once stopped it is exactly zero so the
        // stone cannot settle/move after coming to rest.
        if (stoneStopped) {
            stoneDeflect = 0f;
        } else {
            stoneDeflect = Math.max(0f, stoneDeflect - dt * 2.2f);
        }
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
            case MODE_CURLING:
                // Cheer in place after the hit (same scene).
                if (curlHitMs > 0
                        && System.currentTimeMillis() - curlHitMs > 480
                        && cheerBmp != null) {
                    return cheerBmp;
                }
                return curlingBmp;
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

        // Faint dashed ground only — no footprints / shadow ovals.
        // v0.13: not during curling either (the purple horizontal
        // line under the rink was called out as ugly).
        if (mode != MODE_CURLING) {
            groundPaint.setColor(Theme.PURPLE_MID);
            groundPaint.setAlpha(64);
            groundPaint.setStrokeWidth(dp(2f));
            groundPaint.setPathEffect(groundDash);
            canvas.drawLine(dp(10), groundY, w - dp(10), groundY, groundPaint);
            groundPaint.setPathEffect(null);
        }

        // Curling (v0.13, simplified per user): NO blue ice
        // floor, NO purple lines — the scene sits directly on
        // the page's light purple. Only the target house, the
        // two stones, ice chips and the collision burst remain.
        if (mode == MODE_CURLING) {
            // The house: concentric target rings in perspective.
            float ringCx = margin + curlRingFrac * travel;
            float ringCy = groundY - dp(7);
            int[] ringCols = {
                    Color.argb(120, 91, 52, 143),
                    Color.argb(170, 255, 255, 255),
                    Color.argb(130, 196, 84, 130),
                    Color.argb(180, 255, 255, 255)};
            float[] ringRx = {dp(40), dp(30), dp(20), dp(10)};
            for (int i = 0; i < ringCols.length; i++) {
                paint.setColor(ringCols[i]);
                paint.setAlpha(255);
                rect.set(ringCx - ringRx[i],
                        ringCy - ringRx[i] * 0.34f,
                        ringCx + ringRx[i],
                        ringCy + ringRx[i] * 0.34f);
                canvas.drawOval(rect, paint);
            }
            paint.setColor(Color.argb(220, 91, 52, 143));
            canvas.drawCircle(ringCx, ringCy, dp(3), paint);
            groundPaint.setAlpha(255);

            float stoneX = margin + stoneFrac * travel;
            float stoneY = groundY - stoneDeflect * dp(7);
            float targetX = margin + targetFrac * travel;
            // Ice-chip trail behind the sliding stone.
            if (curlReleased && !stoneStopped && stoneVel > 0.02f) {
                for (int i = 1; i <= 7; i++) {
                    float tx = stoneX - i * dp(9);
                    float ty = stoneY - dp(1)
                            + dp(2.4f) * (float) Math.sin(
                                    i * 2.3f + t * 14f);
                    paint.setColor(Color.argb(
                            Math.round(170 * (1f - i / 8f)),
                            196, 176, 235));
                    canvas.drawCircle(tx, ty,
                            dp(2.6f) * (1f - i / 10f), paint);
                }
            }
            drawStone(canvas, targetX, groundY, targetRot,
                    Color.rgb(168, 156, 196), Color.rgb(196, 84, 130));
            drawStone(canvas, stoneX, stoneY, stoneRot,
                    Theme.PURPLE_MID, Theme.PURPLE_DEEP);
            // Collision burst: ice chips + spark stars.
            if (curlHitMs > 0 && now - curlHitMs < 650) {
                float p = (now - curlHitMs) / 650f;
                float hx = (stoneX + targetX) / 2f;
                float hy = groundY - dp(12);
                for (int i = 0; i < 14; i++) {
                    double ang = Math.PI * (0.08 + 0.84
                            * ((i * 53 % 97) / 97f));
                    float dist = dp(8) + p * dp(34)
                            * (0.6f + (i * 31 % 40) / 60f);
                    float px = hx + (float) Math.cos(ang) * dist
                            * (i % 2 == 0 ? 1 : -0.7f);
                    float py = hy - (float) Math.sin(ang) * dist
                            + p * p * dp(16);
                    int a = Math.round(235 * (1f - p));
                    if (i % 3 == 0) {
                        drawStar(canvas, px, py, dp(4.5f), a);
                    } else {
                        paint.setColor(Color.argb(a, 214, 196, 245));
                        canvas.drawCircle(px, py, dp(2.2f), paint);
                    }
                }
            }
            paint.setAlpha(255);
        }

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
            case MODE_CURLING: {
                float e = (now - curlStartMs) / 1000f;
                if (curlHitMs > 0 && now - curlHitMs > 480) {
                    // Cheering hops.
                    bob = -Math.abs((float) Math.sin(t * 6.5f))
                            * dp(7f);
                    rotation = 6f * (float) Math.sin(t * 6.5f);
                    scaleY = breathe;
                } else if (e < 1.15f) {
                    // Sliding in: low glide, slight lean forward.
                    bob = dp(1f) * (float) Math.sin(t * 9f);
                    rotation = 3.5f;
                    scaleY = 0.97f;
                    scaleX = 1.02f;
                } else if (e < 1.75f) {
                    // Wind-up crouch, gathering strength.
                    float p = (e - 1.15f) / 0.6f;
                    float crouch = (float) Math.sin(
                            Math.min(1f, p) * Math.PI * 0.5f);
                    scaleY = 1f - 0.10f * crouch;
                    scaleX = 1f + 0.07f * crouch;
                    bob = dp(3f) * crouch;
                    rotation = 4.5f * crouch;
                } else if (e < 2.1f) {
                    // Release lunge.
                    float p = (e - 1.75f) / 0.35f;
                    scaleY = 0.90f + 0.10f * p;
                    scaleX = 1.07f - 0.07f * p;
                    bob = dp(3f) * (1f - p) - dp(2f) * p;
                    rotation = 4.5f * (1f - p);
                } else {
                    // Watching the stone, hopeful little bounce.
                    bob = -Math.abs((float) Math.sin(t * 4.2f))
                            * dp(2.2f);
                    rotation = 2f * (float) Math.sin(t * 4.2f);
                    scaleY = breathe;
                }
                break;
            }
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
        boolean sidePose = mode == MODE_BIKE || mode == MODE_RUN
                || mode == MODE_CURLING;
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

        // Hearts / stars burst on tap (and the curling cheer).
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
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            canvas.drawText(bubble, bx + bw / 2f,
                    by + bh / 2f - (fm.ascent + fm.descent) / 2f, textPaint);
            textPaint.setAlpha(255);
        }
    }

    /** Curling stone: squat granite body in perspective, top
     *  cap, and a handle that visibly rotates as it spins. */
    private void drawStone(Canvas canvas, float cx, float groundY,
                           float rotDeg, int body, int handle) {
        float sw = dp(34), sh = dp(15);
        // Soft ice shadow.
        paint.setColor(Color.argb(46, 120, 92, 180));
        rect.set(cx - sw / 2f, groundY - dp(4),
                cx + sw / 2f, groundY + dp(2));
        canvas.drawOval(rect, paint);
        // Body with a lighter top band (granite sheen).
        paint.setColor(body);
        rect.set(cx - sw / 2f, groundY - sh, cx + sw / 2f, groundY);
        canvas.drawRoundRect(rect, dp(7), dp(7), paint);
        paint.setColor(Color.argb(120, 255, 255, 255));
        rect.set(cx - sw / 2f + dp(2), groundY - sh + dp(1),
                cx + sw / 2f - dp(2), groundY - sh + dp(5));
        canvas.drawRoundRect(rect, dp(3), dp(3), paint);
        // Ink outline, hand-drawn feel.
        groundPaint.setColor(Color.argb(170, 58, 38, 96));
        groundPaint.setAlpha(170);
        groundPaint.setStrokeWidth(dp(1.6f));
        rect.set(cx - sw / 2f, groundY - sh, cx + sw / 2f, groundY);
        canvas.drawRoundRect(rect, dp(7), dp(7), groundPaint);
        groundPaint.setAlpha(255);
        // Top cap ellipse.
        paint.setColor(Color.argb(235, 246, 243, 252));
        rect.set(cx - sw * 0.34f, groundY - sh - dp(4),
                cx + sw * 0.34f, groundY - sh + dp(3));
        canvas.drawOval(rect, paint);
        // Rotating handle: a little bar that swings around the
        // cap centre so the spin reads clearly.
        double a = Math.toRadians(rotDeg);
        float hx = cx + (float) Math.cos(a) * dp(7);
        float hy = groundY - sh - dp(2)
                + (float) Math.sin(a) * dp(2.4f);
        groundPaint.setColor(handle);
        groundPaint.setStrokeWidth(dp(3.4f));
        canvas.drawLine(cx, groundY - sh - dp(2), hx, hy, groundPaint);
        paint.setColor(handle);
        canvas.drawCircle(hx, hy, dp(3.2f), paint);
        paint.setColor(Color.argb(200, 255, 255, 255));
        canvas.drawCircle(hx - dp(1), hy - dp(1), dp(1.1f), paint);
        paint.setAlpha(255);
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
