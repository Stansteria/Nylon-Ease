package com.lzg.studentschedule;

import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

/**
 * Minimal spring-physics animator (semi-implicit Euler integration on
 * Choreographer frames). Used for tab indicator, page entrances, card
 * press rebound, todo check pop and dialog appearance so motion feels
 * physical instead of linear.
 */
public final class Spring {
    private Spring() {}

    public interface Update { void onUpdate(float value); }
    public interface Done { void onDone(); }

    public static final class Animation {
        private boolean cancelled;
        public void cancel() { cancelled = true; }
        boolean isCancelled() { return cancelled; }
    }

    public static Animation animate(float from, float to, float stiffness,
                                    float dampingRatio, final Update update) {
        return animate(from, to, 0f, stiffness, dampingRatio, update, null);
    }

    public static Animation animate(final float from, final float to, float initialVelocity,
                                    final float stiffness, final float dampingRatio,
                                    final Update update, final Done done) {
        final Animation anim = new Animation();
        final float[] state = {from, initialVelocity}; // value, velocity
        final long[] lastNs = {0L};
        final double damping = 2.0 * dampingRatio * Math.sqrt(stiffness);
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNs) {
                if (anim.isCancelled()) return;
                if (lastNs[0] == 0L) {
                    lastNs[0] = frameTimeNs;
                    update.onUpdate(state[0]);
                    Choreographer.getInstance().postFrameCallback(this);
                    return;
                }
                double dt = (frameTimeNs - lastNs[0]) / 1e9;
                lastNs[0] = frameTimeNs;
                if (dt > 0.05) dt = 0.05;
                // Sub-step for stability at high stiffness.
                int steps = 4;
                double h = dt / steps;
                for (int i = 0; i < steps; i++) {
                    double x = state[0] - to;
                    double accel = -stiffness * x - damping * state[1];
                    state[1] += (float) (accel * h);
                    state[0] += (float) (state[1] * h);
                }
                if (Math.abs(state[0] - to) < 0.001f && Math.abs(state[1]) < 0.01f) {
                    update.onUpdate(to);
                    if (done != null) done.onDone();
                    return;
                }
                update.onUpdate(state[0]);
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
        return anim;
    }

    /** Entrance: fade + rise with a soft spring, staggered by delayMs. */
    public static void enter(final View v, long delayMs) {
        v.setAlpha(0f);
        v.setTranslationY(36f);
        v.postDelayed(new Runnable() {
            @Override public void run() {
                animate(0f, 1f, Theme.SPRING_STIFFNESS_SOFT, Theme.SPRING_DAMPING_SOFT,
                        new Update() {
                            @Override public void onUpdate(float value) {
                                v.setAlpha(Math.max(0f, Math.min(1f, value)));
                                v.setTranslationY(36f * (1f - value));
                            }
                        });
            }
        }, delayMs);
    }

    /** Press rebound: scale down on touch, spring back on release. */
    public static void pressable(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            private Animation current;
            @Override public boolean onTouch(View view, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    if (current != null) current.cancel();
                    current = animate(view.getScaleX(), 0.965f, 500f, 0.9f, new Update() {
                        @Override public void onUpdate(float value) {
                            v.setScaleX(value); v.setScaleY(value);
                        }
                    });
                } else if (e.getAction() == MotionEvent.ACTION_UP
                        || e.getAction() == MotionEvent.ACTION_CANCEL) {
                    if (current != null) current.cancel();
                    current = animate(view.getScaleX(), 1f, Theme.SPRING_STIFFNESS,
                            Theme.SPRING_DAMPING, new Update() {
                                @Override public void onUpdate(float value) {
                                    v.setScaleX(value); v.setScaleY(value);
                                }
                            });
                }
                return false; // let click handlers still fire
            }
        });
    }

    /** Pop: quick overshoot scale, e.g. todo check. */
    public static void pop(final View v) {
        animate(0.6f, 1f, 420f, 0.55f, new Update() {
            @Override public void onUpdate(float value) {
                v.setScaleX(value); v.setScaleY(value);
            }
        });
    }
}
