package com.lzg.studentschedule;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.util.Random;

/**
 * Apple-style "liquid glass" material, drawn entirely with Canvas.
 *
 * <p>Layers, back to front: a solid light-purple tinted fill (nearly flat,
 * only a whisper brighter at the top — v0.5 removed the white centre), a
 * faint top specular sheen, an inner glow, a hairline edge whose left side
 * fringes cyan and whose right side fringes magenta (chromatic dispersion),
 * and a press highlight that follows the finger.</p>
 *
 * <p><b>No shadows, anywhere (v0.5).</b> The user asked for every floating
 * shadow to be removed, so the shadow layer is gone: surfaces fill their
 * view bounds exactly, reserve no shadow padding, and every factory below
 * produces shadowScale 0 regardless of the legacy {@code withShadow} flag.</p>
 *
 * <p>Note on real backdrop blur: Android has no general backdrop-blur API.
 * {@code RenderEffect} (API 31+) blurs a view's <em>own</em> rendering —
 * including its children — which is the opposite of what a frosted bar wants,
 * so it is intentionally not used here. {@link FrostedBar} simulates frost
 * with translucent fill + fine noise + specular highlight instead.</p>
 */
public final class Glass {
    private Glass() {}

    /** Legacy shadow insets: all zero since v0.5 (no shadows anywhere). */
    public static final float SHADOW_INSET_DP = 0f;
    public static final float SHADOW_INSET_TOP_DP = 0f;
    public static final float SHADOW_INSET_BOTTOM_DP = 0f;

    /** Legacy shadow colour: transparent since v0.5. */
    public static final int SHADOW_PURPLE = Color.TRANSPARENT;

    // ------------------------------------------------------------------
    // Factories
    // ------------------------------------------------------------------

    /**
     * Liquid-glass surface.
     *
     * @param radiusDp corner radius of the glass surface
     * @param tint     fill colour; may be translucent (e.g. {@link Theme#GLASS})
     *                 or opaque (e.g. {@link Theme#PURPLE} for a solid glass button)
     * @param strong   stronger fill, shadow and highlight (primary surfaces)
     */
    public static Drawable drawable(Context c, float radiusDp, int tint, boolean strong) {
        return new GlassDrawable(c, radiusDp, tint, strong, 0f);
    }

    /** Legacy overload; {@code withShadow} is ignored since v0.5 (never any shadow). */
    public static Drawable drawable(Context c, float radiusDp, int tint, boolean strong,
                                    boolean withShadow) {
        return new GlassDrawable(c, radiusDp, tint, strong, 0f);
    }

    /**
     * Pill-shaped glass button background with a built-in pressed state:
     * pressing deepens the tint, drops the specular sheen and blooms a
     * highlight. Pair with {@link #applyPressFeedback(View)} for the liquid
     * squash + finger-tracking highlight; used alone it still reacts to the
     * pressed state.
     */
    public static Drawable pillButton(Context c, int tint) {
        return bubble(c, tint, true);
    }

    /**
     * Bubble-capsule liquid glass (v0.10, after the user's reference
     * photo of translucent chat bubbles): milky translucent fill you
     * can see the ground through, a bright specular band hugging the
     * top edge, a luminous rim with chromatic fringe, inner glow
     * rising from the bottom (refraction), and a soft coloured
     * shadow underneath so the capsule floats. Used for the tab bar,
     * its selected capsule and pill buttons. (Cards keep the flat
     * no-shadow glass from v0.5; the floating shadow here is the
     * explicit v0.10 request for the tab bar.)
     */
    public static Drawable bubble(Context c, int tint, boolean strong) {
        return new BubbleDrawable(c, tint, strong);
    }

    /** Deep-purple pill button. */
    public static Drawable pillButton(Context c) {
        return pillButton(c, Theme.PURPLE);
    }

    /**
     * Pill glass button with NO shadow at all (shadowScale 0): the surface
     * fills the view bounds and nothing violet bleeds around it. This is
     * the flat style of the timetable "设置开学日期，自动显示周次" button,
     * used for all header/floating action buttons.
     */
    public static Drawable flatPillButton(Context c, int tint) {
        return bubble(c, tint, false);
    }

    /**
     * Frosted bar container (tab bar / toolbar): translucent glass, fine
     * noise grain and a top highlight. Add children as to any FrameLayout.
     * See the class comment for why this is a simulation, not a real blur.
     */
    public static View frostedBar(Context c, float radiusDp) {
        return new FrostedBar(c, radiusDp);
    }

    /** Turns any view's background into frosted glass. */
    public static void frost(View v) {
        frost(v, Theme.RADIUS_CARD);
    }

    /** Turns any view's background into frosted glass with the given radius. */
    public static void frost(View v, float radiusDp) {
        if (v instanceof FrostedBar) return;
        v.setBackground(new GlassDrawable(v.getContext(), radiusDp, Theme.GLASS_STRONG, true, 0f));
    }

    /** Flowing gold hairline, inset to overlay a {@link #drawable} surface exactly. */
    public static GoldFlowDrawable goldFlow(Context c, float radiusDp) {
        return new GoldFlowDrawable(c, radiusDp, 1.2f, 1f, 1f, 1f, 1f);
    }

    /**
     * Glass surface + flowing gold edge as one background (e.g. the home
     * screen's long oval card). Call {@link #startFlow(View)} on the view to
     * animate the gold; {@link #applyPressFeedback(View)} also works through
     * the layer.
     */
    public static Drawable glassWithGoldFlow(Context c, float radiusDp, int tint, boolean strong) {
        return new LayerDrawable(new Drawable[]{
                drawable(c, radiusDp, tint, strong),
                goldFlow(c, radiusDp)});
    }

    // ------------------------------------------------------------------
    // Press feedback
    // ------------------------------------------------------------------

    /**
     * Liquid press feedback: the view squashes anisotropically (wide pills
     * squash mostly vertically), the glass highlight blooms under the finger
     * and follows it, and on release everything springs back with a slight
     * overshoot via {@link Spring}.
     *
     * <p>Installs an {@code OnTouchListener} (replacing any previous one) and
     * returns {@code false} from it, so click handlers still fire. Call this
     * after setting the background; if the background (or a layer of it) is a
     * {@link GlassDrawable} it is driven directly, otherwise only the squash
     * is applied.</p>
     */
    public static void applyPressFeedback(final View v) {
        if (v == null) return;
        final GlassDrawable glass = findGlass(v.getBackground());
        if (glass != null) glass.setExternalPressControl(true);
        final BubbleDrawable bubble = findBubble(v.getBackground());
        if (bubble != null) bubble.setExternalPressControl(true);
        v.setOnTouchListener(new View.OnTouchListener() {
            private Spring.Animation anim;
            private final float[] value = {0f}; // 0 = rest, 1 = fully pressed

            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        if (!view.isEnabled()) return false;
                        // Pivot at the touch point so the squash feels like
                        // the surface denting under the finger.
                        view.setPivotX(clamp(e.getX(), 0f, view.getWidth()));
                        view.setPivotY(clamp(e.getY(), 0f, view.getHeight()));
                        if (glass != null) glass.setPressPoint(e.getX(), e.getY());
                        animateTo(view, 1f, 540f, 0.9f, false);
                        break;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        if (glass != null) {
                            glass.setPressPoint(e.getX(), e.getY());
                            view.invalidate();
                        }
                        break;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        animateTo(view, 0f, Theme.SPRING_STIFFNESS, Theme.SPRING_DAMPING, true);
                        break;
                    }
                    default:
                        break;
                }
                return false; // let click handlers still fire
            }

            private void animateTo(final View view, float target, float stiffness,
                                   float damping, final boolean resetPivot) {
                if (anim != null) anim.cancel();
                final float ratio = view.getHeight() > 0
                        ? view.getWidth() / (float) view.getHeight() : 1f;
                // Wide views squash vertically, tall views horizontally.
                final float squashX = ratio > 2f ? 0.986f : (ratio < 0.5f ? 0.94f : 0.968f);
                final float squashY = ratio > 2f ? 0.94f : (ratio < 0.5f ? 0.986f : 0.968f);
                anim = Spring.animate(value[0], target, 0f, stiffness, damping,
                        new Spring.Update() {
                            @Override public void onUpdate(float t) {
                                value[0] = t;
                                view.setScaleX(1f - (1f - squashX) * t);
                                view.setScaleY(1f - (1f - squashY) * t);
                                if (glass != null) glass.setPressAmount(t);
                                if (bubble != null) bubble.setPressAmount(t);
                            }
                        },
                        resetPivot ? new Spring.Done() {
                            @Override public void onDone() {
                                view.setPivotX(view.getWidth() / 2f);
                                view.setPivotY(view.getHeight() / 2f);
                            }
                        } : null);
            }
        });
    }

    // ------------------------------------------------------------------
    // Gold flow control
    // ------------------------------------------------------------------

    /**
     * Starts the flowing gold edge on a view. Finds a {@link GoldFlowDrawable}
     * in the background/foreground (including inside a LayerDrawable); if
     * there is none, installs one as the foreground with
     * {@link Theme#RADIUS_CARD}. Stops automatically when the view detaches.
     */
    public static void startFlow(View v) {
        if (v == null) return;
        GoldFlowDrawable gold = findGold(v.getBackground());
        if (gold == null) gold = findGold(v.getForeground());
        if (gold == null) {
            gold = goldFlow(v.getContext(), Theme.RADIUS_CARD);
            v.setForeground(gold);
        }
        gold.startFlow(v);
    }

    /** Stops the flowing gold edge on a view, if any. */
    public static void stopFlow(View v) {
        if (v == null) return;
        GoldFlowDrawable gold = findGold(v.getBackground());
        if (gold == null) gold = findGold(v.getForeground());
        if (gold != null) gold.stopFlow();
    }

    private static GlassDrawable findGlass(Drawable d) {
        // BubbleDrawable is driven through the same press hooks via
        // findBubble below; GlassDrawable lookup stays as before.
        if (d instanceof GlassDrawable) return (GlassDrawable) d;
        if (d instanceof LayerDrawable) {
            LayerDrawable layer = (LayerDrawable) d;
            for (int i = 0; i < layer.getNumberOfLayers(); i++) {
                GlassDrawable g = findGlass(layer.getDrawable(i));
                if (g != null) return g;
            }
        }
        if (d instanceof StateListDrawable) return findGlass(d.getCurrent());
        return null;
    }

    private static BubbleDrawable findBubble(Drawable d) {
        if (d instanceof BubbleDrawable) return (BubbleDrawable) d;
        if (d instanceof LayerDrawable) {
            LayerDrawable layer = (LayerDrawable) d;
            for (int i = 0; i < layer.getNumberOfLayers(); i++) {
                BubbleDrawable b = findBubble(layer.getDrawable(i));
                if (b != null) return b;
            }
        }
        if (d instanceof StateListDrawable) return findBubble(d.getCurrent());
        return null;
    }

    private static GoldFlowDrawable findGold(Drawable d) {
        if (d instanceof GoldFlowDrawable) return (GoldFlowDrawable) d;
        if (d instanceof LayerDrawable) {
            LayerDrawable layer = (LayerDrawable) d;
            for (int i = 0; i < layer.getNumberOfLayers(); i++) {
                GoldFlowDrawable g = findGold(layer.getDrawable(i));
                if (g != null) return g;
            }
        }
        if (d instanceof StateListDrawable) return findGold(d.getCurrent());
        return null;
    }

    // ------------------------------------------------------------------
    // Colour helpers (package-private; shared with SplashView)
    // ------------------------------------------------------------------

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (clamp255(alpha) << 24);
    }

    static int alphaMul(int color, float factor) {
        return withAlpha(color, Math.round(Color.alpha(color) * clamp(factor, 0f, 1f)));
    }

    /** Linear blend of two colours (alpha included), t in [0,1]. */
    static int mix(int a, int b, float t) {
        t = clamp(t, 0f, 1f);
        return Color.argb(
                Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    // ==================================================================
    // GlassDrawable
    // ==================================================================

    /**
     * The liquid-glass drawable itself. Exposed so callers can drive the
     * press highlight manually via {@link #setPressPoint(float, float)} and
     * {@link #setPressAmount(float)} (coordinates in drawable bounds space,
     * i.e. view coordinates when used as a background).
     */
    public static final class GlassDrawable extends Drawable {
        private final float density;
        private final float radiusDp;
        private final int tint;
        private final boolean strong;
        private final float shadowScale; // 0 = no reserved shadow padding

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dispersionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint overlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final RectF surface = new RectF();
        private final RectF tmp = new RectF();
        private final Path shapePath = new Path();
        private final Path leftEdgePath = new Path();
        private final Path rightEdgePath = new Path();
        private final Matrix pressMatrix = new Matrix();
        private final RadialGradient pressGradient = new RadialGradient(0f, 0f, 1f,
                new int[]{Color.argb(120, 255, 255, 255), Color.argb(0, 255, 255, 255)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);

        private float radiusPx;
        private int alpha = 255;
        private float pressAmount;      // 0 rest .. 1 pressed (may overshoot slightly)
        private float pressX, pressY;
        private boolean hasPressPoint;
        private boolean externalPressControl;
        private Spring.Animation stateAnim;

        public GlassDrawable(Context c, float radiusDp, int tint, boolean strong) {
            this(c, radiusDp, tint, strong, 1f);
        }

        GlassDrawable(Context c, float radiusDp, int tint, boolean strong, float shadowScale) {
            this.density = c.getResources().getDisplayMetrics().density;
            this.radiusDp = radiusDp;
            this.tint = tint;
            this.strong = strong;
            this.shadowScale = 0f; // v0.5: shadows removed globally, ignore legacy scale
            dispersionPaint.setStyle(Paint.Style.STROKE);
            dispersionPaint.setStrokeCap(Paint.Cap.ROUND);
            edgePaint.setStyle(Paint.Style.STROKE);
        }

        private float dp(float v) { return v * density; }

        /** Finger position for the press highlight, in bounds coordinates. */
        public void setPressPoint(float x, float y) {
            pressX = x;
            pressY = y;
            hasPressPoint = true;
            invalidateSelf();
        }

        /** Press depth: 0 = rest, 1 = fully pressed. Slight overshoot is fine. */
        public void setPressAmount(float amount) {
            pressAmount = clamp(amount, -0.2f, 1.15f);
            invalidateSelf();
        }

        public float getPressAmount() { return pressAmount; }

        /**
         * When true, the pressed state no longer animates the highlight —
         * an external driver (applyPressFeedback) owns {@link #setPressAmount}.
         */
        public void setExternalPressControl(boolean external) {
            externalPressControl = external;
            if (external && stateAnim != null) stateAnim.cancel();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            float il = dp(SHADOW_INSET_DP * shadowScale);
            float it = dp(SHADOW_INSET_TOP_DP * shadowScale);
            float ir = dp(SHADOW_INSET_DP * shadowScale);
            float ib = dp(SHADOW_INSET_BOTTOM_DP * shadowScale);
            surface.set(bounds.left + il, bounds.top + it, bounds.right - ir, bounds.bottom - ib);
            if (surface.width() <= 0 || surface.height() <= 0) {
                surface.set(bounds);
            }
            radiusPx = Math.min(dp(radiusDp),
                    Math.min(surface.width(), surface.height()) / 2f);
            buildPaths();
            buildShaders();
        }

        private void buildPaths() {
            float l = surface.left, t = surface.top, r = surface.right, b = surface.bottom;
            float rad = radiusPx;
            shapePath.reset();
            shapePath.addRoundRect(surface, rad, rad, Path.Direction.CW);

            // Left perimeter (corners + side only; the straight top/bottom
            // edges keep the neutral hairline so dispersion reads as fringe).
            leftEdgePath.reset();
            leftEdgePath.moveTo(l + rad, t);
            leftEdgePath.arcTo(new RectF(l, t, l + 2 * rad, t + 2 * rad), -90f, -90f);
            leftEdgePath.lineTo(l, b - rad);
            leftEdgePath.arcTo(new RectF(l, b - 2 * rad, l + 2 * rad, b), 180f, -90f);

            rightEdgePath.reset();
            rightEdgePath.moveTo(r - rad, t);
            rightEdgePath.arcTo(new RectF(r - 2 * rad, t, r, t + 2 * rad), -90f, 90f);
            rightEdgePath.lineTo(r, b - rad);
            rightEdgePath.arcTo(new RectF(r - 2 * rad, b - 2 * rad, r, b), 0f, 90f);
        }

        private void buildShaders() {
            boolean opaque = Color.alpha(tint) > 240;
            // Near-flat solid tint (v0.5): the card is one light-purple
            // colour, only a whisper lighter at the very top. The old
            // 55%-white top made every card look white in the middle.
            int top = mix(tint, Color.WHITE, opaque ? 0.07f : 0.10f);
            int upper = mix(tint, Color.WHITE, 0.02f);
            int lower = tint;
            int bottom = mix(tint, Theme.PURPLE, 0.03f);
            if (!strong) {
                top = alphaMul(top, 0.88f);
                upper = alphaMul(upper, 0.9f);
                lower = alphaMul(lower, 0.92f);
                bottom = alphaMul(bottom, 0.94f);
            }
            fillPaint.setShader(new LinearGradient(0f, surface.top, 0f, surface.bottom,
                    new int[]{top, upper, lower, bottom},
                    new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));

            // Specular sheen fading down from the top edge.
            sheenPaint.setShader(new LinearGradient(0f, surface.top, 0f,
                    surface.top + surface.height() * 0.55f,
                    new int[]{Color.argb(strong ? 26 : 18, 255, 255, 255),
                            Color.argb(0, 255, 255, 255)},
                    null, Shader.TileMode.CLAMP));

            // Warm inner glow rising from the bottom edge (gold-tinged).
            int glow = mix(Theme.GOLD_LIGHT, Theme.PURPLE_LIGHT, 0.55f);
            glowPaint.setShader(new LinearGradient(0f, surface.bottom, 0f,
                    surface.bottom - surface.height() * 0.42f,
                    new int[]{withAlpha(glow, strong ? 18 : 12), withAlpha(glow, 0)},
                    null, Shader.TileMode.CLAMP));

            // Inner edge: bright at the top, dissolving, faint violet at base.
            edgePaint.setShader(new LinearGradient(0f, surface.top, 0f, surface.bottom,
                    new int[]{Color.argb(90, 255, 255, 255),
                            Color.argb(24, 255, 255, 255),
                            withAlpha(Theme.PURPLE_LIGHT, 64)},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            if (surface.width() <= 0 || surface.height() <= 0) return;
            float press = clamp(pressAmount, 0f, 1f);


            // Fill.
            fillPaint.setAlpha(alpha);
            canvas.drawPath(shapePath, fillPaint);

            // Pressed tint deepening (or a lift of light on spring overshoot).
            if (pressAmount > 0.01f) {
                overlayPaint.setShader(null);
                overlayPaint.setColor(withAlpha(mix(tint, Theme.PURPLE, 0.6f),
                        Math.round(30f * press)));
                overlayPaint.setAlpha(Math.round(alpha * press * 30f / 255f) + (press > 0 ? 1 : 0));
                canvas.drawPath(shapePath, overlayPaint);
            } else if (pressAmount < -0.01f) {
                overlayPaint.setShader(null);
                overlayPaint.setColor(Color.WHITE);
                overlayPaint.setAlpha(Math.round(alpha * Math.min(1f, -pressAmount * 4f) * 0.10f));
                canvas.drawPath(shapePath, overlayPaint);
            }

            // Clipped interior light: sheen, bottom glow, finger highlight.
            canvas.save();
            canvas.clipPath(shapePath);
            sheenPaint.setAlpha(alpha);
            canvas.save();
            canvas.translate(0f, dp(3f) * press); // highlight sinks as you press
            tmp.set(surface.left, surface.top - dp(3f), surface.right,
                    surface.top + surface.height() * 0.55f);
            canvas.drawRect(tmp, sheenPaint);
            canvas.restore();

            glowPaint.setAlpha(alpha);
            tmp.set(surface.left, surface.bottom - surface.height() * 0.42f,
                    surface.right, surface.bottom);
            canvas.drawRect(tmp, glowPaint);

            if (hasPressPoint && press > 0.01f) {
                float r = Math.max(surface.width(), surface.height()) * 0.55f;
                pressMatrix.setScale(r, r);
                pressMatrix.postTranslate(pressX, pressY);
                pressGradient.setLocalMatrix(pressMatrix);
                pressPaint.setShader(pressGradient);
                pressPaint.setAlpha(Math.round(alpha * press));
                canvas.drawCircle(pressX, pressY, r, pressPaint);
            }
            canvas.restore();

            // Chromatic dispersion fringe: cyan left, magenta right.
            dispersionPaint.setStrokeWidth(dp(1.1f));
            dispersionPaint.setShader(null);
            canvas.save();
            canvas.translate(-dp(0.8f), 0f);
            dispersionPaint.setColor(Color.argb(strong ? 66 : 48, 94, 224, 210));
            dispersionPaint.setAlpha(Math.round(alpha * (strong ? 66 : 48) / 255f));
            canvas.drawPath(leftEdgePath, dispersionPaint);
            canvas.restore();
            canvas.save();
            canvas.translate(dp(0.8f), 0f);
            dispersionPaint.setColor(Color.argb(strong ? 58 : 42, 240, 120, 190));
            dispersionPaint.setAlpha(Math.round(alpha * (strong ? 58 : 42) / 255f));
            canvas.drawPath(rightEdgePath, dispersionPaint);
            canvas.restore();

            // Hairline edge + inner highlight stroke.
            edgePaint.setStrokeWidth(dp(1f));
            edgePaint.setAlpha(alpha);
            float inset = dp(0.75f);
            tmp.set(surface.left + inset, surface.top + inset,
                    surface.right - inset, surface.bottom - inset);
            canvas.drawRoundRect(tmp,
                    Math.max(0f, radiusPx - inset), Math.max(0f, radiusPx - inset), edgePaint);

            overlayPaint.setShader(null);
            overlayPaint.setStyle(Paint.Style.STROKE);
            overlayPaint.setStrokeWidth(dp(0.8f));
            overlayPaint.setColor(mix(Color.WHITE, tint, 0.35f));
            overlayPaint.setAlpha(Math.round(alpha * 0.32f));
            canvas.drawPath(shapePath, overlayPaint);
            overlayPaint.setStyle(Paint.Style.FILL);
        }

        @Override public boolean isStateful() { return true; }

        @Override protected boolean onStateChange(int[] state) {
            boolean pressed = false;
            for (int s : state) {
                if (s == android.R.attr.state_pressed) { pressed = true; break; }
            }
            if (!externalPressControl) {
                if (stateAnim != null) stateAnim.cancel();
                stateAnim = Spring.animate(pressAmount, pressed ? 1f : 0f,
                        pressed ? 540f : Theme.SPRING_STIFFNESS,
                        pressed ? 0.9f : Theme.SPRING_DAMPING,
                        new Spring.Update() {
                            @Override public void onUpdate(float value) {
                                setPressAmount(value);
                            }
                        });
            }
            return true;
        }

        @Override public boolean getPadding(Rect padding) {
            padding.set(Math.round(dp(SHADOW_INSET_DP * shadowScale)),
                    Math.round(dp(SHADOW_INSET_TOP_DP * shadowScale)),
                    Math.round(dp(SHADOW_INSET_DP * shadowScale)),
                    Math.round(dp(SHADOW_INSET_BOTTOM_DP * shadowScale)));
            return shadowScale > 0f;
        }

        @Override public void setAlpha(int alpha) {
            this.alpha = clamp255(alpha);
            invalidateSelf();
        }

        @Override public int getAlpha() { return alpha; }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            sheenPaint.setColorFilter(colorFilter);
            glowPaint.setColorFilter(colorFilter);
            edgePaint.setColorFilter(colorFilter);
            dispersionPaint.setColorFilter(colorFilter);
            pressPaint.setColorFilter(colorFilter);
            overlayPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
    }

    // ==================================================================
    // GoldFlowDrawable
    // ==================================================================

    /**
     * A restrained gold hairline with light flowing along it: a sweep
     * gradient (two soft glints opposite each other) rotated by
     * {@link #setPhase(float)}. Designed for the home screen's long oval
     * card edge — a fine line, not a neon tube.
     */
    public static final class GoldFlowDrawable extends Drawable {
        /** Seconds for one full revolution of the glints. Slow = expensive. */
        private static final float PERIOD_SECONDS = 4.8f;

        private final float density;
        private final float radiusDp;
        private final float strokeDp;
        private final float insetL, insetT, insetR, insetB;

        private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF surface = new RectF();
        private final Path shapePath = new Path();
        private final Matrix sweepMatrix = new Matrix();
        private SweepGradient sweep;
        private float radiusPx;
        private float phase; // 0..1
        private int alpha = 255;

        private boolean flowing;
        private long lastFrameNs;
        private WeakReference<View> hostRef;
        private View.OnAttachStateChangeListener attachListener;
        private final Choreographer.FrameCallback frameCallback =
                new Choreographer.FrameCallback() {
                    @Override public void doFrame(long frameTimeNs) {
                        if (!flowing) return;
                        View host = hostRef != null ? hostRef.get() : null;
                        if (host == null) {
                            stopFlow();
                            return;
                        }
                        if (!host.isAttachedToWindow()) return; // attach listener resumes
                        // v0.7: throttle (~9fps since v0.10 energy pass). Invalidating the big
                        // hero oval every display frame made the whole
                        // screen feel like it was constantly refreshing.
                        if (lastFrameNs != 0L
                                && frameTimeNs - lastFrameNs < 110_000_000L) {
                            Choreographer.getInstance().postFrameCallback(this);
                            return;
                        }
                        if (lastFrameNs != 0L) {
                            double dt = (frameTimeNs - lastFrameNs) / 1e9;
                            if (dt > 0.05) dt = 0.05;
                            setPhase(phase + (float) (dt / PERIOD_SECONDS));
                        }
                        lastFrameNs = frameTimeNs;
                        Choreographer.getInstance().postFrameCallback(this);
                    }
                };

        /** Gold edge filling the bounds (small uniform inset for its glow). */
        public GoldFlowDrawable(Context c, float radiusDp) {
            this(c, radiusDp, 1.2f, 1f, 1f, 1f, 1f);
        }

        public GoldFlowDrawable(Context c, float radiusDp, float strokeDp,
                                float insetLDp, float insetTDp, float insetRDp, float insetBDp) {
            this.density = c.getResources().getDisplayMetrics().density;
            this.radiusDp = radiusDp;
            this.strokeDp = strokeDp;
            this.insetL = insetLDp;
            this.insetT = insetTDp;
            this.insetR = insetRDp;
            this.insetB = insetBDp;
            basePaint.setStyle(Paint.Style.STROKE);
            flowPaint.setStyle(Paint.Style.STROKE);
            flowPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        private float dp(float v) { return v * density; }

        /** Flow position, 0..1 (wraps). Drives the sweep-gradient rotation. */
        public void setPhase(float phase) {
            this.phase = phase - (float) Math.floor(phase);
            invalidateSelf();
        }

        public float getPhase() { return phase; }

        /**
         * Animates the flow with Choreographer while {@code host} is
         * attached; stops on detach. Safe to call repeatedly.
         */
        public void startFlow(View host) {
            if (flowing || host == null) return;
            flowing = true;
            lastFrameNs = 0L;
            hostRef = new WeakReference<View>(host);
            attachListener = new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    lastFrameNs = 0L;
                    Choreographer.getInstance().postFrameCallback(frameCallback);
                }
                @Override public void onViewDetachedFromWindow(View v) { stopFlow(); }
            };
            host.addOnAttachStateChangeListener(attachListener);
            if (host.isAttachedToWindow()) {
                Choreographer.getInstance().postFrameCallback(frameCallback);
            }
        }

        public void stopFlow() {
            if (!flowing) return;
            flowing = false;
            Choreographer.getInstance().removeFrameCallback(frameCallback);
            View host = hostRef != null ? hostRef.get() : null;
            if (host != null && attachListener != null) {
                host.removeOnAttachStateChangeListener(attachListener);
            }
            attachListener = null;
            hostRef = null;
        }

        public boolean isFlowing() { return flowing; }

        @Override protected void onBoundsChange(Rect bounds) {
            surface.set(bounds.left + dp(insetL), bounds.top + dp(insetT),
                    bounds.right - dp(insetR), bounds.bottom - dp(insetB));
            if (surface.width() <= 0 || surface.height() <= 0) surface.set(bounds);
            radiusPx = Math.min(dp(radiusDp),
                    Math.min(surface.width(), surface.height()) / 2f);
            shapePath.reset();
            shapePath.addRoundRect(surface, radiusPx, radiusPx, Path.Direction.CW);
            int clear = withAlpha(Theme.GOLD, 0);
            sweep = new SweepGradient(surface.centerX(), surface.centerY(),
                    new int[]{clear,
                            withAlpha(Theme.GOLD_LIGHT, 190),
                            withAlpha(Theme.GOLD, 255),
                            withAlpha(Theme.GOLD_LIGHT, 120),
                            clear, clear,
                            withAlpha(Theme.GOLD_LIGHT, 130),
                            withAlpha(Theme.GOLD, 210),
                            clear},
                    new float[]{0f, 0.10f, 0.17f, 0.25f, 0.36f, 0.55f, 0.66f, 0.73f, 0.84f});
        }

        @Override public void draw(Canvas canvas) {
            if (surface.width() <= 0 || surface.height() <= 0 || sweep == null) return;
            // Faint resting hairline so the edge exists between glints.
            basePaint.setShader(null);
            basePaint.setStrokeWidth(dp(strokeDp * 0.8f));
            basePaint.setColor(withAlpha(Theme.GOLD, 58));
            basePaint.setAlpha(Math.round(alpha * 58f / 255f));
            canvas.drawPath(shapePath, basePaint);

            sweepMatrix.setRotate(phase * 360f, surface.centerX(), surface.centerY());
            sweep.setLocalMatrix(sweepMatrix);
            flowPaint.setShader(sweep);
            // Soft halo first, then the fine bright core.
            flowPaint.setStrokeWidth(dp(strokeDp * 3.1f));
            flowPaint.setAlpha(Math.round(alpha * 0.20f));
            canvas.drawPath(shapePath, flowPaint);
            flowPaint.setStrokeWidth(dp(strokeDp));
            flowPaint.setAlpha(alpha);
            canvas.drawPath(shapePath, flowPaint);
        }

        @Override public void setAlpha(int alpha) {
            this.alpha = clamp255(alpha);
            invalidateSelf();
        }

        @Override public int getAlpha() { return alpha; }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            basePaint.setColorFilter(colorFilter);
            flowPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
    }


    // ==================================================================
    // BubbleDrawable — translucent bubble capsule (v0.10)
    // ==================================================================

    public static final class BubbleDrawable extends Drawable {
        private final float density;
        private final int tint;
        private final boolean strong;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF surface = new RectF();
        private final RectF tmp = new RectF();
        private final Path shape = new Path();
        private float radiusPx;
        private int alpha = 255;
        private float pressAmount;
        private boolean externalPressControl;
        private Spring.Animation stateAnim;

        BubbleDrawable(Context c, int tint, boolean strong) {
            this.density = c.getResources().getDisplayMetrics().density;
            this.tint = tint;
            this.strong = strong;
        }

        private float dp(float v) { return v * density; }

        public void setPressAmount(float amount) {
            pressAmount = clamp(amount, -0.2f, 1.15f);
            invalidateSelf();
        }

        public void setPressPoint(float x, float y) { invalidateSelf(); }

        public void setExternalPressControl(boolean external) {
            externalPressControl = external;
            if (external && stateAnim != null) stateAnim.cancel();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            // Reserve room inside the bounds for the soft shadow so
            // the capsule floats above the ground (reference photo).
            surface.set(bounds.left + dp(3), bounds.top + dp(2),
                    bounds.right - dp(3), bounds.bottom - dp(7));
            if (surface.width() <= 0 || surface.height() <= 0) {
                surface.set(bounds);
            }
            radiusPx = Math.min(surface.width(), surface.height()) / 2f;
            shape.reset();
            shape.addRoundRect(surface, radiusPx, radiusPx,
                    Path.Direction.CW);
        }

        @Override public void draw(Canvas canvas) {
            if (surface.width() <= 0 || surface.height() <= 0) return;
            float press = clamp(pressAmount, 0f, 1f);
            float a = alpha / 255f;

            // Soft coloured shadow: layered offset capsules, purple
            // (never grey), tightens as the bubble is pressed.
            for (int i = 3; i >= 1; i--) {
                float grow = dp(i * 1.6f);
                float drop = dp(3.2f + i * 1.1f) * (1f - 0.45f * press);
                tmp.set(surface.left - grow, surface.top + drop,
                        surface.right + grow, surface.bottom + drop);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(
                        Math.round((strong ? 34 : 24) * a / i),
                        96, 64, 168));
                canvas.drawRoundRect(tmp, radiusPx + grow,
                        radiusPx + grow, paint);
            }

            // Milky translucent fill: bright at the top, see-through
            // in the middle, faintly tinted at the base.
            boolean opaqueTint = Color.alpha(tint) > 240
                    && !isLight(tint);
            int topC, midC, botC;
            if (opaqueTint) {
                topC = withAlpha(mix(tint, Color.WHITE, 0.38f),
                        strong ? 235 : 215);
                midC = withAlpha(mix(tint, Color.WHITE, 0.10f),
                        strong ? 238 : 220);
                botC = withAlpha(mix(tint, Theme.PURPLE_DEEP, 0.10f),
                        strong ? 242 : 228);
            } else {
                topC = Color.argb(strong ? 196 : 168, 252, 250, 255);
                midC = Color.argb(strong ? 138 : 112, 240, 234, 252);
                botC = Color.argb(strong ? 158 : 128, 226, 214, 248);
            }
            paint.setShader(new LinearGradient(0f, surface.top, 0f,
                    surface.bottom, new int[]{topC, midC, botC},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            paint.setAlpha(alpha);
            canvas.drawPath(shape, paint);
            paint.setShader(null);

            canvas.save();
            canvas.clipPath(shape);
            // Specular band hugging the top edge (the bright streak
            // along the top of each bubble in the reference).
            float bandH = surface.height() * 0.52f;
            paint.setShader(new LinearGradient(0f, surface.top, 0f,
                    surface.top + bandH,
                    new int[]{Color.argb(strong ? 150 : 120, 255, 255, 255),
                            Color.argb(0, 255, 255, 255)},
                    null, Shader.TileMode.CLAMP));
            paint.setAlpha(alpha);
            tmp.set(surface.left, surface.top, surface.right,
                    surface.top + bandH);
            canvas.drawRect(tmp, paint);
            // Inner glow / refraction rising from the bottom edge.
            float glowH = surface.height() * 0.45f;
            paint.setShader(new LinearGradient(0f, surface.bottom, 0f,
                    surface.bottom - glowH,
                    new int[]{Color.argb(strong ? 84 : 62, 214, 196, 252),
                            Color.argb(0, 214, 196, 252)},
                    null, Shader.TileMode.CLAMP));
            tmp.set(surface.left, surface.bottom - glowH,
                    surface.right, surface.bottom);
            canvas.drawRect(tmp, paint);
            paint.setShader(null);
            // Press deepening.
            if (press > 0.01f) {
                paint.setColor(Color.argb(
                        Math.round(36 * press * a), 91, 52, 143));
                canvas.drawPath(shape, paint);
            }
            canvas.restore();

            // Luminous rim: bright outer edge, softer inner edge.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.3f));
            paint.setColor(Color.argb(Math.round(190 * a), 255, 255, 255));
            canvas.drawPath(shape, paint);
            float in = dp(1.8f);
            tmp.set(surface.left + in, surface.top + in,
                    surface.right - in, surface.bottom - in);
            paint.setStrokeWidth(dp(1f));
            paint.setColor(Color.argb(Math.round(84 * a), 255, 255, 255));
            canvas.drawRoundRect(tmp, Math.max(0f, radiusPx - in),
                    Math.max(0f, radiusPx - in), paint);
            // Bottom refraction line (light bending through the base).
            paint.setStrokeWidth(dp(2f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Color.argb(Math.round(120 * a), 196, 226, 250));
            tmp.set(surface.left + dp(1), surface.top + dp(1),
                    surface.right - dp(1), surface.bottom - dp(1));
            canvas.drawArc(tmp, 25f, 130f, false, paint);
            // Chromatic fringe on the curved ends.
            paint.setStrokeWidth(dp(1.1f));
            paint.setColor(Color.argb(Math.round(88 * a), 94, 224, 210));
            canvas.drawArc(tmp, 130f, 100f, false, paint);
            paint.setColor(Color.argb(Math.round(80 * a), 240, 120, 190));
            canvas.drawArc(tmp, -50f, 100f, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private static boolean isLight(int color) {
            return Color.red(color) + Color.green(color)
                    + Color.blue(color) > 620;
        }

        @Override public boolean isStateful() { return true; }

        @Override protected boolean onStateChange(int[] state) {
            boolean pressed = false;
            for (int st : state) {
                if (st == android.R.attr.state_pressed) pressed = true;
            }
            if (!externalPressControl) {
                if (stateAnim != null) stateAnim.cancel();
                stateAnim = Spring.animate(pressAmount,
                        pressed ? 1f : 0f,
                        pressed ? 540f : Theme.SPRING_STIFFNESS,
                        pressed ? 0.9f : Theme.SPRING_DAMPING,
                        new Spring.Update() {
                            @Override public void onUpdate(float v) {
                                setPressAmount(v);
                            }
                        });
            }
            return true;
        }

        @Override public void setAlpha(int alpha) {
            this.alpha = clamp255(alpha);
            invalidateSelf();
        }

        @Override public int getAlpha() { return alpha; }

        @Override public void setColorFilter(ColorFilter cf) {
            paint.setColorFilter(cf);
            invalidateSelf();
        }

        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
    }

    // ==================================================================
    // FrostedBar
    // ==================================================================

    /**
     * Frosted-glass container. Android offers no backdrop blur (RenderEffect
     * blurs a view's own content, children included), so the frost is
     * simulated: translucent strong glass + a fine deterministic noise grain
     * + the glass drawable's specular sheen. Over the app's soft ambient
     * background this reads as genuine frost.
     */
    public static final class FrostedBar extends FrameLayout {
        private static Bitmap noiseBitmap;
        private static BitmapShader noiseShader;

        private final float radiusDp;
        private final Paint noisePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF surface = new RectF();

        public FrostedBar(Context c, float radiusDp) {
            super(c);
            this.radiusDp = radiusDp;
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            setBackground(new GlassDrawable(c, radiusDp, Theme.GLASS_STRONG, true, 0f));
            setPadding(0, 0, 0, 0); // v0.5: no shadow insets
            ensureNoise();
            noisePaint.setShader(noiseShader);
        }

        private static void ensureNoise() {
            if (noiseBitmap != null) return;
            int size = 160;
            int[] pixels = new int[size * size];
            Random random = new Random(7L); // deterministic grain
            for (int i = 0; i < pixels.length; i++) {
                if (random.nextBoolean()) {
                    pixels[i] = Color.argb(random.nextInt(17), 255, 255, 255);
                } else {
                    pixels[i] = Color.argb(random.nextInt(12), 46, 24, 96);
                }
            }
            noiseBitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
            noiseShader = new BitmapShader(noiseBitmap,
                    Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Context c = getContext();
            surface.set(0, 0, getWidth(), getHeight());
            if (surface.width() <= 0 || surface.height() <= 0) return;
            float r = Math.min(Ui.dp(c, radiusDp),
                    Math.min(surface.width(), surface.height()) / 2f);
            canvas.drawRoundRect(surface, r, r, noisePaint);
        }
    }
}
