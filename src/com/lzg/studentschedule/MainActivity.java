package com.lzg.studentschedule;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Nylon Ease — student schedule: today / timetable / events / todos /
 * settings, starring Nylon the little purple devil. Light purple +
 * gold liquid-glass UI, spring motion, torn-paper opening CG,
 * time-of-day launcher icon. Android 14+.
 */
public class MainActivity extends Activity {
    private static final int TAB_TODAY = 0, TAB_TABLE = 1, TAB_EVENTS = 2,
            TAB_TODOS = 3, TAB_SETTINGS = 4;
    private static final int REQ_PICK_IMAGE = 42;
    private static final String[] TAB_NAMES = {"今天", "课程表", "日程", "待办", "设置"};
    private static final String[] WD_NAMES = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private Db db;
    private FrameLayout content;
    private FrameLayout tabBar;
    private View tabIndicator;
    private ImageView skateView;
    private float skatePrevX;
    // Skateboard facing locks to the last slide direction (v0.9):
    // slide left -> keeps facing left, slide right -> facing right.
    private static int skateDir = 1;
    private Spring.Animation skateAnim;
    // Nylon peek / reminder overlays (events + todos, v0.9).
    private final Handler overlayHandler = new Handler(Looper.getMainLooper());
    private View nylonOverlay;
    private static long lastEventPeekMs;
    private static long lastTodoRemindMs;
    private TextView[] tabLabels;
    private View[] tabCells;
    private View[] tabIcons;
    private int currentTab = TAB_TODAY;
    private View heroView;
    private Glass.GoldFlowDrawable heroGold;
    private FrameLayout rootView;
    // v1.21 rotation stability: geometry is derived from the
    // Configuration's screen dp (updated atomically on rotation),
    // never from rootView's not-yet-relaid-out pixel size. Reading
    // the stale root size in onConfigurationChanged rebuilt the
    // grid with portrait geometry in landscape, then a later
    // rebuild flipped it again — the back-and-forth jumping.
    private float cfgWidthDp = -1f, cfgHeightDp = -1f;
    private int lastCfgW = -1, lastCfgH = -1;
    private ScrollView pageScroll;
    private final boolean[] enteredTabs = new boolean[5];
    private TextView heroChip;
    private String todaySignature = "";
    // todos state
    private boolean showDoneTodos;
    private LinearLayout todoListBox;
    private LinearLayout doneBox;
    private TextView todoSubtitle;
    private View undoBar;
    private final Handler undoHandler = new Handler(Looper.getMainLooper());
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private Runnable tickRunnable;
    // Events page week/month mode (v0.17). Mode persists in prefs;
    // displayed month + selected day are session state.
    private boolean eventsMonthMode;
    private int monthYear = -1, monthMonth = -1; // month 0-based
    private String monthSelectedDate = "";
    private LinearLayout monthBox;
    // Month-cell tap bounce (v1.22): tapping a date rebuilds the whole
    // grid, so the tapped date is remembered and the freshly built
    // selected cell plays the bounce. Only one bounce runs at a time.
    private String monthBounceDate = "";
    private android.animation.ValueAnimator monthBounceAnim;
    private View monthBounceView;
    // Week/month seg sticky spring (parity with web SW v27): tapping
    // rebuilds the page, so the previous mode is remembered and the
    // freshly built indicator springs from the old side to the new
    // one, left/right edges on different stiffnesses (stretch then
    // settle). Null = place directly (first build / rotation).
    private Boolean segAnimFromMonth;
    private Spring.Animation segAnimL, segAnimR;
    // Week view selected weekday (1=Mon..7=Sun); 0 = today.
    private int weekSelectedWd = 0;
    // Dynamic unlock/clock receiver for icon calibration (v0.17):
    // belt-and-braces alongside the manifest receiver, in case an
    // OEM build does not deliver USER_PRESENT to manifest receivers.
    private android.content.BroadcastReceiver iconCalibReceiver;
    // Auto update prompt (v1.21): at most one dialog at a time.
    private boolean updateDialogOpen;

    /**
     * Cross-device sync and login were removed (privacy): wipe any
     * stored account/token left by earlier betas. Local data stays.
     */
    private void clearLegacySyncData() {
        getSharedPreferences("sync", MODE_PRIVATE).edit().clear().apply();
        try {
            java.security.KeyStore ks =
                    java.security.KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias("nylon_sync_token")) {
                ks.deleteEntry("nylon_sync_token");
            }
        } catch (Exception ignored) {
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        db = Db.get(this);
        clearLegacySyncData();
        IconSwitcher.applyAndSchedule(this);
        AnonymousStats.ping(this);
        eventsMonthMode = getSharedPreferences("ui", MODE_PRIVATE)
                .getBoolean("events_month_mode", false);
        iconCalibReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c,
                                            Intent i) {
                IconSwitcher.applyAndSchedule(c, true);
            }
        };
        android.content.IntentFilter iconFilter =
                new android.content.IntentFilter();
        iconFilter.addAction(Intent.ACTION_USER_PRESENT);
        // SCREEN_ON can only be received dynamically; calibrating
        // on screen-on (before unlock) flips a stale icon as soon
        // as the user looks at the phone. Write-only-on-mismatch.
        iconFilter.addAction(Intent.ACTION_SCREEN_ON);
        iconFilter.addAction(Intent.ACTION_TIME_CHANGED);
        iconFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        iconFilter.addAction(Intent.ACTION_DATE_CHANGED);
        try {
            registerReceiver(iconCalibReceiver, iconFilter);
        } catch (Exception ignored) {
        }
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        // v0.15: extend into the display-cutout area on the short
        // edges. Without this the system letterboxes landscape
        // (empty bars on both sides of a punch-hole phone) even
        // though every page layout is MATCH_PARENT.
        android.view.WindowManager.LayoutParams winLp =
                getWindow().getAttributes();
        winLp.layoutInDisplayCutoutMode = android.view.WindowManager
                .LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(winLp);
        getWindow().setNavigationBarContrastEnforced(false);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.addView(new Ui.AmbientView(this),
                new FrameLayout.LayoutParams(-1, -1));

        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        root.addView(buildTabBar());
        // Skateboarding Nylon rides on top of the tab indicator pill.
        skateView = new ImageView(this);
        skateView.setImageResource(R.drawable.nylon_pet_skate);
        skateView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        skateView.setElevation(0f);
        FrameLayout.LayoutParams skateLp = new FrameLayout.LayoutParams(
                Ui.dpi(this, 54), Ui.dpi(this, 40));
        skateLp.gravity = Gravity.BOTTOM | Gravity.LEFT;
        // Floating oval bar: 16dp gap + 74dp tall; the skateboard
        // rides just above the indicator capsule.
        skateLp.bottomMargin = Ui.dpi(this, 78);
        skateView.setScaleX(skateDir);
        skateView.setLayoutParams(skateLp);
        root.addView(skateView);
        setContentView(root);
        int startTab = getIntent() != null
                ? getIntent().getIntExtra("tab", TAB_TODAY) : TAB_TODAY;
        showPage(startTab, false);

        // Opening CG v4 on cold start from the launcher (not widget
        // taps): "Nylon Ease" letters bounce in, cheer Nylon pops up
        // below the wordmark, hops on the skateboard and rides to
        // the tab-bar spot. Tap to skip.
        boolean fromWidget = getIntent() != null && getIntent().hasExtra("tab");
        if (saved == null && !fromWidget) {
            // The splash Nylon ends its ride exactly on the
            // tab-bar skate spot; hide the home skateView until
            // the overlay is removed so there are never two
            // Nylons and the hand-over does not jump.
            skateView.setVisibility(View.INVISIBLE);
            final SplashView[] splashRef = new SplashView[1];
            SplashView splash = new SplashView(this, new Runnable() {
                @Override public void run() {
                    // Splash done: backdrop already faded to reveal
                    // the homepage; just remove the overlay.
                    final SplashView sp = splashRef[0];
                    if (sp != null && sp.getParent() != null) {
                        ((FrameLayout) sp.getParent()).removeView(sp);
                    }
                    skateView.setVisibility(View.VISIBLE);
                }
            });
            splashRef[0] = splash;
            root.addView(splash, new FrameLayout.LayoutParams(-1, -1));
            splash.start();
        }

        tickRunnable = new Runnable() {
            @Override public void run() {
                // v0.7 refresh fix: do NOT rebuild the whole Today page
                // every minute (that replayed entrance springs and
                // reset scroll = the visible "screen refresh"). Only
                // the countdown chip text updates in place; a full
                // rebuild happens only when the current/next course
                // identity actually changes.
                // v0.17: while foregrounded, calibrate the launcher
                // icon once a minute (PM read only; writes solely
                // on period mismatch) so a boundary crossed with
                // the app open still flips the desktop icon.
                IconSwitcher.applyAndSchedule(MainActivity.this);
                if (currentTab == TAB_TODAY) {
                    String sig = todaySignature();
                    if (!sig.equals(todaySignature)) {
                        showPage(TAB_TODAY, false);
                    } else if (heroChip != null) {
                        String txt = heroChipText();
                        if (txt != null && !txt.equals(heroChip.getText().toString())) {
                            heroChip.setText(txt);
                        }
                    }
                }
                ticker.postDelayed(this, 60_000);
            }
        };
        ticker.postDelayed(tickRunnable, 60_000);
    }

    @Override protected void onPause() {
        // No minute ticker while backgrounded (energy, v0.10).
        ticker.removeCallbacks(tickRunnable);
        super.onPause();
    }

    @Override protected void onDestroy() {
        ticker.removeCallbacks(tickRunnable);
        if (iconCalibReceiver != null) {
            try { unregisterReceiver(iconCalibReceiver); }
            catch (Exception ignored) { }
            iconCalibReceiver = null;
        }
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("tab")) {
            showPage(intent.getIntExtra("tab", TAB_TODAY), true);
        }
    }

    @Override public void onConfigurationChanged(
            android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int w = newConfig.screenWidthDp, h = newConfig.screenHeightDp;
        if (w > 0 && h > 0) { cfgWidthDp = w; cfgHeightDp = h; }
        // Rebuild once per actual size change; duplicate config
        // callbacks with the same size must not rebuild again.
        if (w == lastCfgW && h == lastCfgH) return;
        lastCfgW = w; lastCfgH = h;
        showPage(currentTab, false);
        tabBar.post(new Runnable() {
            @Override public void run() { moveIndicator(currentTab, false); }
        });
    }

    @Override protected void onResume() {
        super.onResume();
        ticker.removeCallbacks(tickRunnable);
        ticker.postDelayed(tickRunnable, 60_000);
        // IconSwitcher now no-ops when the period is unchanged, and
        // widgets refresh on data change + their own 30-min period —
        // refreshing everything on every resume contributed to the
        // perceived screen refresh (v0.7).
        IconSwitcher.applyAndSchedule(this);
        // v1.20: also ping on resume (same-day success is a no-op);
        // 1.19's onCreate-only ping never reached the stats server.
        AnonymousStats.ping(this);
        // v1.21: daily automatic update check on launch / resume.
        maybeAutoCheckUpdate();
    }

    /** Identity of what the Today hero shows (not the minute count). */
    private String todaySignature() {
        Calendar now = Calendar.getInstance();
        int wd = Db.weekdayOf(now);
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60
                + now.get(Calendar.MINUTE);
        long cur = -1, nxt = -1;
        for (Db.Course c : db.coursesOnWeekday(wd)) {
            if (nowMin >= c.startMin && nowMin < c.endMin) cur = c.id;
            else if (c.startMin > nowMin && nxt < 0) nxt = c.id;
        }
        return Db.fmtDate(now) + "|" + cur + "|" + nxt + "|"
                + db.openTodoCount();
    }

    private String heroChipText() {
        Calendar now = Calendar.getInstance();
        int wd = Db.weekdayOf(now);
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60
                + now.get(Calendar.MINUTE);
        for (Db.Course c : db.coursesOnWeekday(wd)) {
            if (nowMin >= c.startMin && nowMin < c.endMin) {
                return "正在上课 · 还剩 " + (c.endMin - nowMin) + " 分钟";
            }
            if (c.startMin > nowMin) {
                int diff = c.startMin - nowMin;
                String when = diff >= 60
                        ? (diff / 60) + " 小时 " + (diff % 60) + " 分钟后"
                        : diff + " 分钟后";
                return "下一节课 · " + when;
            }
        }
        return null;
    }

    private void changed() {
        Widgets.refreshAll(this);
        showPage(currentTab, false);
    }

    // ---------- tab bar ----------
    private View buildTabBar() {
        tabBar = new FrameLayout(this);
        // v0.10: back to the floating oval bar (user reversed the
        // v0.9 merge-with-bottom), remade as a liquid-glass bubble
        // capsule after the reference photo: translucent milky
        // fill, specular band on top, luminous rim, soft purple
        // shadow so it floats above the page.
        tabBar.setBackground(Glass.bubble(this, Theme.GLASS_STRONG, true));
        tabBar.setElevation(0f);
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                -1, Ui.dpi(this, 74));
        barLp.gravity = Gravity.BOTTOM;
        barLp.setMargins(Ui.dpi(this, 20), 0, Ui.dpi(this, 20),
                Ui.dpi(this, 16));
        tabBar.setLayoutParams(barLp);

        tabIndicator = new View(this);
        // v0.11: no blue/purple ellipse inside the translucent
        // floating bar (user: too busy). The selected tab is
        // marked only by a small deep-purple dot under its label,
        // the bold scaled-up label and the skateboarding Nylon.
        android.graphics.drawable.GradientDrawable dot =
                new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(Theme.PURPLE);
        tabIndicator.setBackground(dot);
        tabIndicator.setElevation(0f);
        tabBar.addView(tabIndicator,
                new FrameLayout.LayoutParams(10, Ui.dpi(this, 56)));

        LinearLayout row = Ui.row(this);
        tabLabels = new TextView[TAB_NAMES.length];
        tabCells = new View[TAB_NAMES.length];
        tabIcons = new View[TAB_NAMES.length];
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int tab = i;
            // v1.20(beta): poster-style icon above the label.
            // All five are simple line icons in the same colour;
            // settings is a little line-drawn Nylon head (user:
            // same colour as the others, like the poster).
            LinearLayout cell = Ui.column(this);
            cell.setGravity(Gravity.CENTER);
            cell.setElevation(0f);
            cell.setPadding(0, Ui.dpi(this, 6), 0, 0);
            View icon = new TabIconView(this, tab);
            icon.setElevation(0f);
            cell.addView(icon, Ui.lp(Ui.dpi(this, 26), Ui.dpi(this, 26)));
            TextView t = Ui.text(this, TAB_NAMES[i], 12,
                    Theme.INK_TERTIARY, true);
            t.setGravity(Gravity.CENTER);
            t.setElevation(0f);
            Ui.margins(t, this, 0, 1, 0, 0);
            cell.addView(t, Ui.lp(-2, -2));
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // Haptic tick on every menu tap (v0.10): stronger
                    // when switching, a whisper on the current tab.
                    vibrate(tab != currentTab ? 22 : 10,
                            tab != currentTab ? 110 : 60);
                    if (tab != currentTab) showPage(tab, true);
                }
            });
            tabLabels[i] = t;
            tabCells[i] = cell;
            tabIcons[i] = icon;
            row.addView(cell, Ui.lp(0, -1, 1));
        }
        FrameLayout.LayoutParams rowLp = new FrameLayout.LayoutParams(
                -1, Ui.dpi(this, 64));
        rowLp.gravity = Gravity.TOP;
        tabBar.addView(row, rowLp);
        row.bringToFront(); // labels always above the indicator pill

        tabBar.post(new Runnable() {
            @Override public void run() { moveIndicator(currentTab, false); }
        });
        return tabBar;
    }

    /** Short, crisp vibration-motor feedback (VIBRATE permission). */
    private void vibrate(long ms, int amplitude) {
        try {
            android.os.Vibrator vib;
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                android.os.VibratorManager vm = (android.os.VibratorManager)
                        getSystemService(VIBRATOR_MANAGER_SERVICE);
                vib = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vib = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            }
            if (vib == null || !vib.hasVibrator()) return;
            vib.vibrate(android.os.VibrationEffect.createOneShot(
                    ms, amplitude));
        } catch (Exception ignored) {
        }
    }

    private void moveIndicator(int tab, boolean animate) {
        int barW = tabBar.getWidth();
        if (barW == 0) return;
        int seg = barW / TAB_NAMES.length;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) tabIndicator.getLayoutParams();
        lp.width = Ui.dpi(this, 7);
        lp.height = Ui.dpi(this, 7);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.topMargin = Ui.dpi(this, 64);
        lp.leftMargin = seg / 2 - Ui.dpi(this, 3);
        tabIndicator.setLayoutParams(lp);
        float target = tab * seg;
        if (skateView != null) {
            FrameLayout.LayoutParams slp =
                    (FrameLayout.LayoutParams) skateView.getLayoutParams();
            slp.leftMargin = Ui.dpi(this, 20) + seg / 2 - Ui.dpi(this, 27);
            skateView.setLayoutParams(slp);
        }
        if (animate) {
            final float from = tabIndicator.getTranslationX();
            skatePrevX = from;
            // Facing locks to the slide direction for the whole
            // ride and stays that way after stopping (v0.9). The
            // old code flipped on instantaneous velocity, so the
            // spring overshoot flipped it back, and Spring.pop
            // reset scaleX to +1 — left slides ended facing right.
            if (target > from + 1f) skateDir = 1;
            else if (target < from - 1f) skateDir = -1;
            if (skateView != null) skateView.setScaleX(skateDir);
            if (skateAnim != null) skateAnim.cancel();
            skateAnim = Spring.animate(from, target, 0f,
                    Theme.SPRING_STIFFNESS, Theme.SPRING_DAMPING,
                    new Spring.Update() {
                        @Override public void onUpdate(float v) {
                            tabIndicator.setTranslationX(v);
                            if (skateView != null) {
                                float vel = v - skatePrevX;
                                skatePrevX = v;
                                skateView.setTranslationX(v);
                                skateView.setScaleX(skateDir);
                                float lean = Math.max(-14f,
                                        Math.min(14f, vel * 0.45f));
                                skateView.setRotation(lean);
                                float hop = Math.min(1f,
                                        Math.abs(vel) / 26f);
                                skateView.setTranslationY(
                                        -Ui.dpi(MainActivity.this, 5) * hop);
                            }
                        }
                    }, new Spring.Done() {
                        @Override public void onDone() {
                            if (skateView == null) return;
                            skateView.setRotation(0f);
                            skateView.setTranslationY(0f);
                            // Landing pop that preserves facing.
                            Spring.animate(0.82f, 1f, 420f, 0.55f,
                                    new Spring.Update() {
                                        @Override public void onUpdate(float v) {
                                            skateView.setScaleX(skateDir * v);
                                            skateView.setScaleY(v);
                                        }
                                    });
                        }
                    });
        } else {
            tabIndicator.setTranslationX(target);
            if (skateView != null) {
                skateView.setTranslationX(target);
                skateView.setRotation(0f);
                skateView.setTranslationY(0f);
                skateView.setScaleX(skateDir);
                skateView.setScaleY(1f);
            }
        }
        for (int i = 0; i < TAB_NAMES.length; i++) {
            // v1.20(beta): selected = deep purple icon + label +
            // dot; unselected = muted. No extra decoration.
            boolean sel = i == tab;
            tabLabels[i].setTextColor(sel ? Theme.PURPLE_DEEP
                    : Theme.INK_TERTIARY);
            tabLabels[i].setAlpha(1f);
            ((TabIconView) tabIcons[i]).setTabSelected(sel);
            final View cell = tabCells[i];
            final float targetScale = sel ? 1.08f : 1f;
            Spring.animate(cell.getScaleX(), targetScale,
                    Theme.SPRING_STIFFNESS, Theme.SPRING_DAMPING,
                    new Spring.Update() {
                        @Override public void onUpdate(float v) {
                            cell.setScaleX(v);
                            cell.setScaleY(v);
                        }
                    });
        }
    }

    /** Simple hand-drawn-feel line icons for the tab bar (v1.20 beta),
     *  after the promo poster: home / timetable grid / calendar /
     *  checklist. Settings uses the Nylon bitmap instead. */
    private static final class TabIconView extends View {
        private final int tab;
        private boolean selected;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private static android.graphics.Bitmap nylonIcon;

        TabIconView(android.content.Context c, int tab) {
            super(c);
            this.tab = tab;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        void setTabSelected(boolean sel) {
            if (selected != sel) { selected = sel; invalidate(); }
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight();
            float u = Math.min(w, h) / 24f; // 24-unit grid
            paint.setColor(selected ? Theme.PURPLE_DEEP
                    : Theme.INK_TERTIARY);
            paint.setStrokeWidth(1.9f * u);
            android.graphics.Path p = new android.graphics.Path();
            // Slight hand-drawn wobble: endpoints offset by ~0.3u.
            switch (tab) {
                case TAB_TODAY: // house
                    p.moveTo(4.2f * u, 11f * u);
                    p.lineTo(12f * u, 4.3f * u);
                    p.lineTo(19.8f * u, 11f * u);
                    p.moveTo(6.3f * u, 9.6f * u);
                    p.lineTo(6.3f * u, 19.6f * u);
                    p.lineTo(17.7f * u, 19.6f * u);
                    p.lineTo(17.7f * u, 9.6f * u);
                    p.moveTo(10f * u, 19.6f * u);
                    p.lineTo(10f * u, 14.6f * u);
                    p.quadTo(12f * u, 13.4f * u, 14f * u, 14.6f * u);
                    p.lineTo(14f * u, 19.6f * u);
                    break;
                case TAB_TABLE: // timetable grid
                    p.addRoundRect(new android.graphics.RectF(
                            4.5f * u, 4.5f * u, 19.5f * u, 19.5f * u),
                            2.2f * u, 2.2f * u,
                            android.graphics.Path.Direction.CW);
                    p.moveTo(4.5f * u, 9.5f * u);
                    p.lineTo(19.5f * u, 9.3f * u);
                    p.moveTo(9.5f * u, 9.5f * u);
                    p.lineTo(9.4f * u, 19.5f * u);
                    p.moveTo(14.6f * u, 9.4f * u);
                    p.lineTo(14.7f * u, 19.5f * u);
                    p.moveTo(4.5f * u, 14.6f * u);
                    p.lineTo(19.5f * u, 14.5f * u);
                    break;
                case TAB_EVENTS: // calendar
                    p.addRoundRect(new android.graphics.RectF(
                            4.5f * u, 5.5f * u, 19.5f * u, 19.5f * u),
                            2.2f * u, 2.2f * u,
                            android.graphics.Path.Direction.CW);
                    p.moveTo(4.5f * u, 10f * u);
                    p.lineTo(19.5f * u, 9.8f * u);
                    p.moveTo(8.5f * u, 3.8f * u);
                    p.lineTo(8.6f * u, 7.2f * u);
                    p.moveTo(15.5f * u, 3.8f * u);
                    p.lineTo(15.4f * u, 7.2f * u);
                    break;
                case TAB_SETTINGS: // hand-drawn Nylon head bitmap
                    break;
                default: // TAB_TODOS checklist
                    p.moveTo(9.5f * u, 6.2f * u);
                    p.lineTo(19.5f * u, 6f * u);
                    p.moveTo(9.5f * u, 12.1f * u);
                    p.lineTo(19.5f * u, 12f * u);
                    p.moveTo(9.5f * u, 18f * u);
                    p.lineTo(16.5f * u, 17.9f * u);
                    p.moveTo(4.2f * u, 6f * u);
                    p.lineTo(5.6f * u, 7.4f * u);
                    p.lineTo(7.6f * u, 4.6f * u);
                    p.moveTo(4.2f * u, 12f * u);
                    p.lineTo(5.6f * u, 13.4f * u);
                    p.lineTo(7.6f * u, 10.6f * u);
                    break;
            }
            if (tab == TAB_SETTINGS) {
                // Hand-drawn Nylon head (big horns, dorsal bumps,
                // grumpy wedge eyes) as an alpha mask, tinted the
                // same ink as the other tab icons.
                if (nylonIcon == null) {
                    nylonIcon = BitmapFactory.decodeResource(
                            getResources(), R.drawable.nylon_tab_icon);
                }
                if (nylonIcon != null) {
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    paint.setColorFilter(new android.graphics
                            .PorterDuffColorFilter(
                            selected ? Theme.PURPLE_DEEP
                                    : Theme.INK_TERTIARY,
                            android.graphics.PorterDuff.Mode.SRC_IN));
                    float inset = 0.8f * u;
                    cv.drawBitmap(nylonIcon, null,
                            new android.graphics.RectF(inset, inset,
                                    w - inset, h - inset), paint);
                    paint.setColorFilter(null);
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                }
            } else {
                cv.drawPath(p, paint);
            }
            if (tab == TAB_EVENTS) { // calendar dots
                paint.setStyle(android.graphics.Paint.Style.FILL);
                float[][] dots = {{8.5f, 13.8f}, {12f, 13.8f},
                        {15.5f, 13.8f}, {8.5f, 17f}, {12f, 17f}};
                for (float[] d : dots) {
                    cv.drawCircle(d[0] * u, d[1] * u, 0.8f * u, paint);
                }
                paint.setStyle(android.graphics.Paint.Style.STROKE);
            }
        }
    }

    /** Dashed vertical timeline rail with a dot (events list). */
    private static final class TimelineRailView extends View {
        private final int dotColor;
        private final boolean first;
        private final boolean last;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        TimelineRailView(android.content.Context c, int dotColor,
                         boolean first, boolean last) {
            super(c);
            this.dotColor = dotColor;
            this.first = first;
            this.last = last;
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            float cx = getWidth() / 2f;
            float dotY = Ui.dp(getContext(), 22);
            paint.setColor(Color.argb(170, 167, 139, 219));
            paint.setStrokeWidth(Ui.dp(getContext(), 1.6f));
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setPathEffect(new android.graphics.DashPathEffect(
                    new float[]{Ui.dp(getContext(), 4),
                            Ui.dp(getContext(), 4)}, 0));
            float top = first ? dotY : 0;
            float bottom = last ? dotY : getHeight();
            cv.drawLine(cx, top, cx, bottom, paint);
            paint.setPathEffect(null);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            cv.drawCircle(cx, dotY, Ui.dp(getContext(), 6), paint);
            paint.setColor(dotColor);
            cv.drawCircle(cx, dotY, Ui.dp(getContext(), 4.2f), paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
        }
    }

    /** Horizontal dashed separator (week-view day list). */
    private static final class DashedLineView extends View {
        private final int color;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        DashedLineView(android.content.Context c, int color) {
            super(c);
            this.color = color;
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            float y = getHeight() / 2f;
            paint.setColor(Color.argb(170, Color.red(color),
                    Color.green(color), Color.blue(color)));
            paint.setStrokeWidth(Ui.dp(getContext(), 1.6f));
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setPathEffect(new android.graphics.DashPathEffect(
                    new float[]{Ui.dp(getContext(), 5),
                            Ui.dp(getContext(), 5)}, 0));
            cv.drawLine(0, y, getWidth(), y, paint);
        }
    }

    /** Long-press hint line (user, matching web): grows from the
     *  centre of its own bounds to both ends over 650ms, shrinks
     *  back to the centre in 120ms on release. Bounds are exactly
     *  the dashed line (week) or the date cell inset (month), so
     *  it never extends beyond them. */
    private static final class LongPressHintView extends View {
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float fraction = 0f;
        private android.animation.ValueAnimator animator;

        LongPressHintView(android.content.Context c) {
            super(c);
            setClickable(false);
            setFocusable(false);
        }

        void startExpand() {
            cancelAnimator();
            fraction = 0f;
            animator = android.animation.ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(LongPressHint.EXPAND_MS);
            animator.setInterpolator(
                    new android.view.animation.LinearInterpolator());
            animator.addUpdateListener(
                    new android.animation.ValueAnimator.AnimatorUpdateListener() {
                        @Override public void onAnimationUpdate(
                                android.animation.ValueAnimator a) {
                            fraction = (Float) a.getAnimatedValue();
                            invalidate();
                        }
                    });
            animator.start();
        }

        void shrink() {
            if (fraction <= 0f) { cancelAnimator(); return; }
            cancelAnimator();
            animator = android.animation.ValueAnimator.ofFloat(fraction, 0f);
            animator.setDuration(LongPressHint.SHRINK_MS);
            animator.setInterpolator(
                    new android.view.animation.DecelerateInterpolator());
            animator.addUpdateListener(
                    new android.animation.ValueAnimator.AnimatorUpdateListener() {
                        @Override public void onAnimationUpdate(
                                android.animation.ValueAnimator a) {
                            fraction = (Float) a.getAnimatedValue();
                            invalidate();
                        }
                    });
            animator.start();
        }

        /** Long-press fired: show the full line, then retract. */
        void finish() {
            cancelAnimator();
            fraction = 1f;
            invalidate();
            shrink();
        }

        private void cancelAnimator() {
            if (animator != null) { animator.cancel(); animator = null; }
        }

        @Override protected void onDetachedFromWindow() {
            cancelAnimator();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            if (fraction <= 0f) return;
            float cx = getWidth() / 2f;
            float half = LongPressHint.halfWidth(getWidth(), fraction);
            float y = getHeight() / 2f;
            paint.setColor(Theme.PURPLE_DEEP);
            paint.setStrokeWidth(Ui.dp(getContext(), 3f));
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            cv.drawLine(cx - half, y, cx + half, y, paint);
        }
    }

    /** Timetable purple grid with cute rounded corners (user:
     *  small rounded corners on all four sides, like Nylon).
     *  Draws the outer rounded frame plus inner day/hour lines
     *  with round caps, clipped to the rounded frame so no line
     *  pokes out of a corner. Sits behind the course blocks;
     *  the time labels live in the gutter to its left. */
    private static final class TimetableGridView extends View {
        private final int colW, gridH;
        private final float pxPerMin;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        TimetableGridView(android.content.Context c, int colW,
                          int gridH, float pxPerMin) {
            super(c);
            this.colW = colW;
            this.gridH = gridH;
            this.pxPerMin = pxPerMin;
        }

        @Override protected void onDraw(android.graphics.Canvas cv) {
            float r = Ui.dp(getContext(), 14);
            float w = colW * 7f, h = gridH;
            float inset = Ui.dp(getContext(), 0.8f);
            android.graphics.RectF frame = new android.graphics.RectF(
                    inset, inset, w - inset, h - inset);
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(frame, r, r,
                    android.graphics.Path.Direction.CW);
            cv.save();
            cv.clipPath(clip);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            // Inner vertical day lines.
            paint.setColor(Color.argb(120, 158, 138, 210));
            paint.setStrokeWidth(Math.max(1f, Ui.dp(getContext(), 1)));
            for (int wd = 1; wd < 7; wd++) {
                float x = wd * colW;
                cv.drawLine(x, 0, x, h, paint);
            }
            // Inner horizontal two-hour lines (06:00 top and
            // 24:00 bottom are the frame itself).
            paint.setColor(Color.argb(150, 158, 138, 210));
            for (int hour = 8; hour < 24; hour += 2) {
                float y = Math.round((hour * 60 - 360) * pxPerMin);
                cv.drawLine(0, y, w, y, paint);
            }
            cv.restore();
            // Outer rounded frame, a touch stronger.
            paint.setColor(Color.argb(190, 140, 118, 200));
            paint.setStrokeWidth(Ui.dp(getContext(), 1.6f));
            cv.drawRoundRect(frame, r, r, paint);
        }
    }

    /**
     * True long-press (v0.11 semantics, reused by the events list):
     * fires only after 650ms of continuous contact; release, cancel
     * or moving >14dp (scroll) cancels it. suppressClick[0] is set
     * when it fires so the following click is ignored.
     */
    private void attachTrueLongPress(final View v,
                                     final Runnable action,
                                     final boolean[] suppressClick,
                                     final boolean consumeDown) {
        attachTrueLongPress(v, action, suppressClick, consumeDown, null);
    }

    private void attachTrueLongPress(final View v,
                                     final Runnable action,
                                     final boolean[] suppressClick,
                                     final boolean consumeDown,
                                     final LongPressHintView hint) {
        final float[] downAt = new float[2];
        final boolean[] pressing = {false};
        final long[] startMs = {0};
        final Runnable fire = new Runnable() {
            @Override public void run() {
                if (!pressing[0]) return;
                if (System.currentTimeMillis() - startMs[0] < 650) return;
                pressing[0] = false;
                if (hint != null) hint.finish();
                if (suppressClick != null) suppressClick[0] = true;
                v.performHapticFeedback(
                        android.view.HapticFeedbackConstants.LONG_PRESS);
                action.run();
            }
        };
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view,
                    android.view.MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downAt[0] = ev.getX();
                        downAt[1] = ev.getY();
                        pressing[0] = true;
                        startMs[0] = System.currentTimeMillis();
                        view.removeCallbacks(fire);
                        view.postDelayed(fire, 650);
                        if (hint != null) hint.startExpand();
                        return consumeDown;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (pressing[0]
                                && (Math.abs(ev.getX() - downAt[0])
                                        > Ui.dp(MainActivity.this, 14)
                                || Math.abs(ev.getY() - downAt[1])
                                        > Ui.dp(MainActivity.this, 14))) {
                            pressing[0] = false;
                            view.removeCallbacks(fire);
                            if (hint != null) hint.shrink();
                        }
                        return consumeDown;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        pressing[0] = false;
                        view.removeCallbacks(fire);
                        if (hint != null) hint.shrink();
                        return consumeDown;
                    default:
                        return false;
                }
            }
        });
    }

    /** Window width in dp (root view once laid out, else metrics). */
    private float windowWidthDp() {
        android.util.DisplayMetrics dm =
                getResources().getDisplayMetrics();
        if (cfgWidthDp > 0) return cfgWidthDp;
        int wPx = rootView != null && rootView.getWidth() > 0
                ? rootView.getWidth() : dm.widthPixels;
        return wPx / dm.density;
    }

    /** Window height in dp (root view once laid out, else metrics). */
    private float windowHeightDp() {
        android.util.DisplayMetrics dm =
                getResources().getDisplayMetrics();
        if (cfgHeightDp > 0) return cfgHeightDp;
        int hPx = rootView != null && rootView.getHeight() > 0
                ? rootView.getHeight() : dm.heightPixels;
        return hPx / dm.density;
    }

    private boolean isLandscape() {
        return windowWidthDp() > windowHeightDp();
    }

    /** Page side padding shrinks on narrow phones so content
     *  (especially the week grids) uses the full width. */
    private float pagePadDp() {
        float w = windowWidthDp();
        if (w < 360f) return 12f;
        if (w < 600f) return 16f;
        return Theme.PAGE_PADDING;
    }

    /** Shared week-grid geometry (timetable + events, v0.15):
     *  column width is derived from the actual available width
     *  instead of a fixed 84/92dp floor that pushed days off a
     *  phone screen. Portrait phones always fit Mon-Fri (5 days,
     *  weekend by horizontal scroll); whenever 7 columns fit at
     *  >=64dp each (landscape / tablet) all 7 show at once.
     *  Gutter and fonts shrink with the column width. */
    private static final class WeekGeom {
        int gutterW, colW, visibleDays;
        float nameSp, metaSp, headSp, dateSp, timeSp, blockPadDp;
        float pxPerMin;      // vertical scale, height-adaptive (v0.16)
        boolean landscape;
        boolean compact;     // short rows: tighter block text
    }

    private WeekGeom weekGeom() {
        return weekGeom(pagePadDp());
    }

    private WeekGeom weekGeom(float sidePadDp) {
        android.util.DisplayMetrics dm =
                getResources().getDisplayMetrics();
        WeekGeom g = new WeekGeom();
        g.landscape = windowWidthDp() > windowHeightDp();
        float widthDp = windowWidthDp();
        // v1.21 fix: derive from the actual window width, not
        // dm.widthPixels — on devices where the window is narrower
        // than the display (insets/cutout) the grid came out too
        // wide and the negative side margins pushed the time
        // gutter and month label off the left edge (user screenshot:
        // "08:00" showing as "8:00", "12月" as "2月").
        int availW = Math.round(widthDp * dm.density)
                - Ui.dpi(this, sidePadDp * 2);
        // Wider gutter so "HH:00" at timeSp fits whole inside the
        // white area with margin to spare. The user's phone is
        // ~360dp wide with enlarged system font: at 46dp gutter
        // the label box (gutter-6) was narrower than the scaled
        // text, and TextView shifted the line left, eating the
        // first digit ("06:00" -> "6:00"). 52dp + an 8dp left
        // inset keeps the whole label, leading zero included,
        // inside the white area even at 1.3x font scale.
        // v1.21 (user): no white backing, purple grid only, and
        // the empty gap between the time labels and the grid
        // halved — gutter 52 -> 42dp on phones (label box 38dp
        // still fits "06:00" at 1.3x font scale, ~33.8dp).
        float gutterDp = widthDp < 360f ? 40f
                : widthDp < 600f ? 42f : 50f;
        g.gutterW = Ui.dpi(this, gutterDp);
        float col7Dp = (availW - g.gutterW) / dm.density / 7f;
        g.visibleDays = (col7Dp >= 64f
                || (g.landscape && widthDp >= 560f)) ? 7 : 5;
        g.colW = (availW - g.gutterW) / g.visibleDays;
        float colDp = g.colW / dm.density;
        if (colDp >= 84f) {
            g.nameSp = 13f; g.metaSp = 11f; g.headSp = 14f;
            g.dateSp = 16f; g.timeSp = 11f; g.blockPadDp = 7f;
        } else if (colDp >= 64f) {
            g.nameSp = 12f; g.metaSp = 10.5f; g.headSp = 13f;
            g.dateSp = 15f; g.timeSp = 10.5f; g.blockPadDp = 6f;
        } else if (colDp >= 52f) {
            g.nameSp = 11f; g.metaSp = 9.5f; g.headSp = 12f;
            g.dateSp = 14f; g.timeSp = 10f; g.blockPadDp = 4f;
        } else {
            g.nameSp = 10.5f; g.metaSp = 9f; g.headSp = 11f;
            g.dateSp = 13f; g.timeSp = 9.5f; g.blockPadDp = 3f;
        }
        // v1.21 (user): rows were too short to read course info
        // at a glance. One screen now shows 06:00-18:00 (12h)
        // instead of nearly the whole 18h axis; evening rows
        // scroll. Vertical scale derived from viewport height
        // (minus page chrome) over 12h:
        //   800dp phone portrait -> ~0.65dp/min, 2h row ~78dp
        //     (was ~55dp), 80-min block ~52dp, full block text
        //   932dp tall phone     -> ~0.84dp/min, 2h row ~100dp
        //   tablet portrait      -> capped 1.10dp/min
        //   phone landscape      -> floor 0.50dp/min
        float heightDp = windowHeightDp();
        float chromeDp = g.landscape ? 185f : 330f;
        float dpPerMin = (heightDp - chromeDp) / (12f * 60f);
        float lo = g.landscape ? 0.36f : 0.60f;
        float hi = g.landscape ? 0.90f : 1.10f;
        dpPerMin = Math.max(lo, Math.min(hi, dpPerMin));
        g.pxPerMin = Ui.dp(this, dpPerMin);
        g.compact = dpPerMin < 0.62f;
        if (g.compact) {
            g.nameSp = Math.max(10f, g.nameSp - 0.5f);
            g.metaSp = Math.max(8.5f, g.metaSp - 0.5f);
        }
        return g;
    }

    // ---------- page dispatch ----------
    private void showPage(int tab, boolean animateTab) {
        // Same-tab rebuilds (edits)
        // must keep the scroll position instead of jumping back
        // to the top; only real tab switches start at the top.
        // Capture fresh on every rebuild: the old cross-rebuild
        // field got stuck at 0 after a top-of-page rebuild and
        // never captured the real position again.
        final int restoreY = ScrollPolicy.restoreY(animateTab,
                tab == currentTab,
                pageScroll != null ? pageScroll.getScrollY() : 0);
        currentTab = tab;
        hideNylonOverlay(false);
        overlayHandler.removeCallbacksAndMessages(null);
        moveIndicator(tab, animateTab);
        ScrollView scroll = new ScrollView(this);
        pageScroll = scroll;
        scroll.setVerticalScrollBarEnabled(false);
        // v1.21 root-cause fix (time labels clipped three builds
        // running): the timetable widens itself into the page
        // padding with negative side margins, but ScrollView's
        // default clipToPadding=true clips all content at the
        // page-padding edge (16dp), slicing the first digit off
        // every time label ("06:00" -> "6:00") no matter how wide
        // the gutter is. Pixel-measured on the user's screenshot:
        // clip boundary at exactly 16dp. Turn clipping off so
        // content may draw into the padding area.
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        LinearLayout page = Ui.column(this);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        int pad = Ui.dpi(this, pagePadDp());
        // Landscape phones are short: less top/bottom padding so
        // content fills the height too (v0.15).
        boolean gridPage = tab == TAB_TABLE || tab == TAB_EVENTS;
        page.setPadding(pad, Ui.dpi(this, isLandscape() ? 36
                        : gridPage ? 48 : 64),
                pad, Ui.dpi(this, isLandscape() ? 116 : 140));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        heroView = null;
        heroGold = null;
        switch (tab) {
            case TAB_TODAY: buildToday(page); break;
            case TAB_TABLE: buildTimetable(page); break;
            case TAB_EVENTS: buildEvents(page); break;
            case TAB_SETTINGS: buildSettings(page); break;
            default: buildTodos(page); break;
        }
        // Build the new page fully BEFORE swapping it in, and
        // keep the old page on screen until then. Removing all
        // views first left one blank frame (background only)
        // on every rebuild: the visible flicker. Adding the
        // new page on top and only then dropping the old one
        // makes the swap atomic within a single frame.
        content.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            View child = content.getChildAt(i);
            if (child != scroll) content.removeViewAt(i);
        }
        // Home hero oval reacts to scrolling with gentle
        // scale/parallax only. The gold flow is purely
        // time-driven at constant speed (user): scrolling must
        // not change its phase or speed.
        scroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y,
                                                 int oldX, int oldY) {
                if (heroView == null) return;
                float f = Math.min(1f, y / (float) Ui.dpi(MainActivity.this, 320));
                float scale = 1f - 0.035f * f;
                heroView.setScaleX(scale);
                heroView.setScaleY(scale);
                heroView.setTranslationY(-y * 0.06f);
            }
        });
        // Staggered spring entrance only the first time a tab is
        // shown; rebuilds (data change, minute tick, returning to a
        // tab) must not replay it — that read as a screen refresh.
        if (!enteredTabs[tab]) {
            enteredTabs[tab] = true;
            for (int i = 0; i < page.getChildCount(); i++) {
                Spring.enter(page.getChildAt(i), i * 45L);
            }
        }
        // Random, low-frequency Nylon cameos (v0.9).
        if (restoreY > 0) {
            // Restore once the new page is laid out (scrollTo
            // before layout clamps to 0 = jump to top), still
            // before its first frame is drawn so there is no
            // visible flash of the top either.
            scroll.getViewTreeObserver().addOnPreDrawListener(
                    new android.view.ViewTreeObserver
                            .OnPreDrawListener() {
                        @Override public boolean onPreDraw() {
                            scroll.getViewTreeObserver()
                                    .removeOnPreDrawListener(this);
                            scroll.scrollTo(0, restoreY);
                            return true;
                        }
                    });
            // Backup: if content height settled after pre-draw
            // and the restore got clamped, re-apply once.
            scroll.post(new Runnable() {
                @Override public void run() {
                    if (scroll.getScrollY() == 0
                            && pageScroll == scroll) {
                        scroll.scrollTo(0, restoreY);
                    }
                }
            });
        }
        if (tab == TAB_EVENTS) scheduleEventPeek();
        else if (tab == TAB_TODOS) scheduleTodoReminder();
    }

    // ---------- Nylon cameo overlays (v0.9) ----------

    /** Events page: after a random delay Nylon peeks in from the
     *  top with a bubble about today's schedule (group meeting /
     *  lecture called out by name and time), or a mailbox reminder
     *  when today is clear. At most once per 40 seconds (v0.10: a bit more often). */
    private void scheduleEventPeek() {
        long now = System.currentTimeMillis();
        if (now - lastEventPeekMs < 40_000) return;
        long delay = 900 + (long) (Math.random() * 2000);
        overlayHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (currentTab != TAB_EVENTS) return;
                lastEventPeekMs = System.currentTimeMillis();
                Calendar cal = Calendar.getInstance();
                String todayStr = Db.fmtDate(cal);
                List<Db.Event> today = new ArrayList<>();
                for (Db.Event e : db.events()) {
                    if (todayStr.equals(e.date)) today.add(e);
                }
                Db.Event key = null;
                for (Db.Event e : today) {
                    String t = e.title;
                    if (t.contains("组会") || t.contains("讲座")
                            || t.contains("会议") || t.contains("报告")
                            || t.contains("考试") || t.contains("答辩")) {
                        key = e;
                        break;
                    }
                }
                int pose;
                String msg;
                if (key != null) {
                    pose = R.drawable.nylon_pet_peek;
                    msg = "今天" + (key.startMin >= 0
                            ? " " + Db.fmtMin(key.startMin) : "")
                            + " 有「" + key.title + "」，别迟到！";
                } else if (!today.isEmpty()) {
                    pose = R.drawable.nylon_pet_peek;
                    Db.Event first = today.get(0);
                    msg = "今天有 " + today.size() + " 个日程"
                            + (first.startMin >= 0
                                    ? "，最近的是 " + Db.fmtMin(first.startMin)
                                            + "「" + first.title + "」"
                                    : "，记得看一眼哦");
                } else {
                    pose = R.drawable.nylon_pet_mail;
                    msg = "今天没有日程，记得查看邮箱哦～";
                }
                showNylonOverlay(pose, msg, true);
            }
        }, delay);
    }

    /** Todos page: Nylon pops up beside the list with an alarm
     *  pose when an important / near-deadline todo needs attention.
     *  At most once per 40 seconds; nothing urgent -> occasional wave. */
    private void scheduleTodoReminder() {
        long now = System.currentTimeMillis();
        if (now - lastTodoRemindMs < 40_000) return;
        long delay = 800 + (long) (Math.random() * 1800);
        overlayHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (currentTab != TAB_TODOS) return;
                Calendar cal = Calendar.getInstance();
                long nowMs = cal.getTimeInMillis();
                Db.Todo urgent = null;
                long urgentDueMs = Long.MAX_VALUE;
                for (Db.Todo t : db.todos()) {
                    if (t.done) continue;
                    long dueMs = todoDueMs(t);
                    boolean near = dueMs != Long.MAX_VALUE
                            && dueMs - nowMs < 36L * 3600 * 1000;
                    if (t.priority > 0 || near) {
                        if (dueMs < urgentDueMs) {
                            urgentDueMs = dueMs;
                            urgent = t;
                        }
                    }
                }
                lastTodoRemindMs = System.currentTimeMillis();
                if (urgent != null) {
                    String when;
                    if (urgentDueMs == Long.MAX_VALUE) {
                        when = "抓紧完成，不要错过 DDL！";
                    } else {
                        long diff = urgentDueMs - nowMs;
                        if (diff < 0) when = "已经逾期啦，快补上！";
                        else if (diff < 3600_000L) {
                            when = "还剩 " + Math.max(1, diff / 60000)
                                    + " 分钟，冲！";
                        } else if (diff < 24L * 3600 * 1000) {
                            when = "还剩约 " + (diff / 3600000)
                                    + " 小时，别错过 DDL！";
                        } else {
                            when = "DDL 在 " + urgent.dueDate
                                    + "，抓紧完成！";
                        }
                    }
                    showNylonOverlay(R.drawable.nylon_pet_alarm,
                            "「" + urgent.title + "」" + when, false);
                } else if (Math.random() < 0.5) {
                    showNylonOverlay(R.drawable.nylon_pet_wave,
                            "待办都稳稳的，尼龙给你点赞！", false);
                }
            }
        }, delay);
    }

    private static long todoDueMs(Db.Todo t) {
        if (t.dueDate == null || t.dueDate.length() != 10) {
            return Long.MAX_VALUE;
        }
        try {
            Calendar c = Calendar.getInstance();
            int min = t.dueMin >= 0 ? t.dueMin : 23 * 60 + 59;
            c.set(Integer.parseInt(t.dueDate.substring(0, 4)),
                    Integer.parseInt(t.dueDate.substring(5, 7)) - 1,
                    Integer.parseInt(t.dueDate.substring(8, 10)),
                    min / 60, min % 60, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return Long.MAX_VALUE;
        }
    }

    /** Peek (from top) or pop-up (right side) Nylon + bubble.
     *  Auto-hides after ~6s; tapping it dismisses immediately. */
    private void showNylonOverlay(int poseRes, String message,
                                  boolean fromTop) {
        hideNylonOverlay(false);
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView img = new ImageView(this);
        img.setImageResource(poseRes);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        TextView bubble = Ui.text(this, message, 14, Theme.PURPLE_DEEP, true);
        bubble.setBackground(Glass.drawable(this, 18,
                Color.argb(248, 255, 255, 255), true));
        bubble.setPadding(Ui.dpi(this, 14), Ui.dpi(this, 9),
                Ui.dpi(this, 14), Ui.dpi(this, 9));
        bubble.setMaxWidth(Ui.dpi(this, 270));
        if (fromTop) {
            // Head peeks from the top edge, bubble below it.
            box.addView(img, Ui.lp(Ui.dpi(this, 104), Ui.dpi(this, 84)));
            Ui.margins(bubble, this, 0, 2, 0, 0);
            box.addView(bubble, Ui.lp(-2, -2));
        } else {
            Ui.margins(bubble, this, 0, 0, 0, 2);
            box.addView(bubble, Ui.lp(-2, -2));
            box.addView(img, Ui.lp(Ui.dpi(this, 96), Ui.dpi(this, 96)));
        }
        box.setElevation(0f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
        if (fromTop) {
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = Ui.dpi(this, 34);
        } else {
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.RIGHT;
            lp.rightMargin = Ui.dpi(this, 10);
        }
        box.setLayoutParams(lp);
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideNylonOverlay(true);
            }
        });
        nylonOverlay = box;
        rootView.addView(box);
        // Alive, not a sliding sticker (v0.10): the cameo Nylon
        // breathes, sways and hops in place while visible; the
        // loop stops the moment the overlay hides (15fps).
        final ImageView aliveImg = img;
        final boolean peekStyle = fromTop;
        final long bornMs = System.currentTimeMillis();
        final Runnable[] alive = new Runnable[1];
        alive[0] = new Runnable() {
            @Override public void run() {
                if (nylonOverlay == null
                        || aliveImg.getParent() == null) return;
                float t = (System.currentTimeMillis() - bornMs) / 1000f;
                float breathe = 1f + 0.035f
                        * (float) Math.sin(t * 3.4f);
                aliveImg.setScaleX(breathe);
                aliveImg.setScaleY(2f - breathe > 1.035f ? 1f
                        : 1f + 0.02f * (float) Math.sin(t * 3.4f + 1.2f));
                aliveImg.setRotation(peekStyle
                        ? 5f * (float) Math.sin(t * 2.6f)
                        : 4f * (float) Math.sin(t * 5.5f));
                aliveImg.setTranslationY(peekStyle
                        ? Ui.dp(MainActivity.this, 2.5f)
                                * (float) Math.sin(t * 2.6f)
                        : -Math.abs((float) Math.sin(t * 5.5f))
                                * Ui.dp(MainActivity.this, 5f));
                overlayHandler.postDelayed(alive[0], 16);
            }
        };
        overlayHandler.postDelayed(alive[0], 16);
        final float fromY = fromTop ? -Ui.dpi(this, 150)
                : Ui.dpi(this, 60);
        box.setTranslationY(fromY);
        box.setAlpha(0f);
        Spring.animate(0f, 1f, Theme.SPRING_STIFFNESS_SOFT,
                Theme.SPRING_DAMPING_SOFT, new Spring.Update() {
                    @Override public void onUpdate(float v) {
                        if (nylonOverlay == null) return;
                        nylonOverlay.setAlpha(
                                Math.max(0f, Math.min(1f, v)));
                        nylonOverlay.setTranslationY(fromY * (1f - v));
                    }
                });
        overlayHandler.postDelayed(new Runnable() {
            @Override public void run() { hideNylonOverlay(true); }
        }, 6000);
    }

    private void hideNylonOverlay(boolean animate) {
        final View box = nylonOverlay;
        nylonOverlay = null;
        if (box == null) return;
        if (!animate || box.getParent() == null) {
            if (box.getParent() != null) {
                ((ViewGroup) box.getParent()).removeView(box);
            }
            return;
        }
        final float startY = box.getTranslationY();
        Spring.animate(0f, 1f, 0f, Theme.SPRING_STIFFNESS_SOFT,
                Theme.SPRING_DAMPING_SOFT, new Spring.Update() {
                    @Override public void onUpdate(float v) {
                        box.setAlpha(Math.max(0f, 1f - v));
                        box.setTranslationY(startY - Ui.dpi(
                                MainActivity.this, 90) * v);
                    }
                }, new Spring.Done() {
                    @Override public void onDone() {
                        if (box.getParent() != null) {
                            ((ViewGroup) box.getParent()).removeView(box);
                        }
                    }
                });
    }

    private LinearLayout header(String title, String subtitle, String action,
                                View.OnClickListener actionClick) {
        LinearLayout h = Ui.row(this);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.text(this, title, 32, Theme.INK, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = Ui.text(this, subtitle, 14, Theme.INK_SECONDARY, false);
            Ui.margins(sub, this, 0, 2, 0, 0);
            titles.addView(sub);
        }
        h.addView(titles, Ui.lp(0, -2, 1));
        if (action != null) {
            TextView btn = Ui.ghostButton(this, action, Theme.ACCENT);
            btn.setOnClickListener(actionClick);
            h.addView(btn, Ui.lp(-2, -2));
        }
        return h;
    }

    private LinearLayout card() {
        LinearLayout c = Ui.column(this);
        c.setBackground(Ui.glass(this, Theme.RADIUS_CARD));
        int p = Ui.dpi(this, Theme.CARD_PADDING);
        c.setPadding(p, p, p, p);
        c.setElevation(0f); // v0.5: flat cards, no floating shadow
        Ui.margins(c, this, 0, Theme.GAP, 0, 0);
        return c;
    }

    private TextView emptyHint(String s) {
        TextView t = Ui.text(this, s, 15, Theme.INK_SECONDARY, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dpi(this, 18), 0, Ui.dpi(this, 18));
        return t;
    }

    // ---------- today ----------
    private void buildToday(LinearLayout page) {
        Calendar now = Calendar.getInstance();
        int wd = Db.weekdayOf(now);
        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        String dateStr = (now.get(Calendar.MONTH) + 1) + "月"
                + now.get(Calendar.DAY_OF_MONTH) + "日 " + WD_NAMES[wd];
        // v0.7: gold "Nylon Ease" brand line removed to save space.
        todaySignature = todaySignature();
        heroChip = null;
        // Header: titles + settings, then a full-width runway
        // underneath where Nylon walks back and forth (v0.8: the
        // big empty space at the top is the pet's patrol ground).
        LinearLayout headRow = Ui.row(this);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.text(this, "今天", 32, Theme.INK, true));
        TextView dateSub = Ui.text(this, dateStr, 14, Theme.INK_SECONDARY, false);
        Ui.margins(dateSub, this, 0, 2, 0, 0);
        titles.addView(dateSub);
        headRow.addView(titles, Ui.lp(0, -2, 1));
        TextView settingsBtn = Ui.ghostButton(this, "设置", Theme.ACCENT);
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPage(TAB_SETTINGS, true); }
        });
        headRow.addView(settingsBtn, Ui.lp(-2, -2));
        page.addView(headRow);
        NylonPetView pet = new NylonPetView(this);
        page.addView(pet, Ui.lp(-1, Ui.dpi(this, 132)));
        Ui.margins(pet, this, 0, 2, 0, 0);

        List<Db.Course> today = db.coursesOnWeekday(wd);
        Db.Course current = null, next = null;
        for (Db.Course c : today) {
            if (nowMin >= c.startMin && nowMin < c.endMin) current = c;
            else if (c.startMin > nowMin && next == null) next = c;
        }

        LinearLayout hero = Ui.column(this);
        // Smaller gold-flow frame, corner radius matching the
        // cards below it (RADIUS_CARD), tighter padding.
        heroGold = new Glass.GoldFlowDrawable(this, Theme.RADIUS_CARD);
        android.graphics.drawable.LayerDrawable heroBg =
                new android.graphics.drawable.LayerDrawable(
                        new android.graphics.drawable.Drawable[]{
                                Glass.drawable(this, Theme.RADIUS_CARD,
                                        Theme.GLASS_STRONG, true),
                                heroGold});
        hero.setBackground(heroBg);
        hero.setPadding(Ui.dpi(this, 20), Ui.dpi(this, 15),
                Ui.dpi(this, 20), Ui.dpi(this, 15));
        hero.setElevation(0f); // no floating shadow
        Ui.margins(hero, this, 0, 12, 0, 0);
        heroView = hero;
        heroGold.startFlow(hero);
        if (current != null) {
            heroChip = Ui.chip(this, "正在上课 · 还剩 " + (current.endMin - nowMin) + " 分钟",
                    Color.argb(64, 124, 92, 181), Theme.PURPLE_DEEP);
            hero.addView(heroChip);
            addHeroCourse(hero, current);
            if (next != null) {
                TextView n = Ui.text(this, "下一节 " + Db.fmtMin(next.startMin) + " · "
                        + next.name + (next.room.isEmpty() ? "" : " · " + next.room),
                        14, Theme.INK_SECONDARY, false);
                Ui.margins(n, this, 0, 10, 0, 0);
                hero.addView(n);
            }
        } else if (next != null) {
            int diff = next.startMin - nowMin;
            String when = diff >= 60 ? (diff / 60) + " 小时 " + (diff % 60) + " 分钟后"
                    : diff + " 分钟后";
            heroChip = Ui.chip(this, "下一节课 · " + when,
                    Color.argb(46, 124, 92, 181), Theme.PURPLE);
            hero.addView(heroChip);
            addHeroCourse(hero, next);
        } else {
            hero.addView(Ui.text(this, today.isEmpty() ? "今天没有课" : "今天的课都上完啦",
                    21, Theme.INK, true));
            TextView sub = Ui.text(this, "去看看日程和待办，或者好好休息一下。",
                    14, Theme.INK_SECONDARY, false);
            Ui.margins(sub, this, 0, 6, 0, 0);
            hero.addView(sub);
        }
        page.addView(hero);

        // Import entry
        LinearLayout importCard = card();
        LinearLayout importRow = Ui.row(this);
        LinearLayout importTexts = Ui.column(this);
        importTexts.addView(Ui.text(this, "拍照导入课表", 17, Theme.INK, true));
        importTexts.addView(Ui.text(this, "选一张课表图片，自动识别课程并导入",
                13, Theme.INK_SECONDARY, false));
        importRow.addView(importTexts, Ui.lp(0, -2, 1));
        importRow.addView(Ui.chip(this, "图片识别",
                Color.argb(46, 124, 92, 181), Theme.PURPLE), Ui.lp(-2, -2));
        importCard.addView(importRow);
        Spring.pressable(importCard);
        importCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickImage(); }
        });
        page.addView(importCard);

        // Today's courses
        TextView sec = Ui.label(this, "今日课程 · " + today.size() + " 节");
        Ui.margins(sec, this, 4, 22, 0, 0);
        page.addView(sec);
        if (today.isEmpty()) {
            LinearLayout c = card();
            c.addView(emptyHint("今天没有课程安排"));
            page.addView(c);
        } else {
            for (Db.Course c : today) page.addView(courseRow(c, nowMin));
        }

        // Events + todos summary
        String todayStr = Db.fmtDate(now);
        List<Db.Event> todayEvents = new ArrayList<>();
        for (Db.Event e : db.events()) if (e.date.equals(todayStr)) todayEvents.add(e);
        List<Db.Todo> open = new ArrayList<>();
        for (Db.Todo t : db.todos()) if (!t.done) open.add(t);

        TextView sec2 = Ui.label(this, "日程与待办");
        Ui.margins(sec2, this, 4, 22, 0, 0);
        page.addView(sec2);
        LinearLayout sum = card();
        if (todayEvents.isEmpty() && open.isEmpty()) {
            sum.addView(emptyHint("今天没有日程，待办也都完成了"));
        } else {
            for (Db.Event e : todayEvents) {
                int endEff = e.endMin > e.startMin ? e.endMin
                        : e.startMin + 60;
                boolean past = e.startMin >= 0 && endEff <= nowMin;
                sum.addView(summaryLine("日程",
                        (e.startMin >= 0 ? Db.fmtMin(e.startMin)
                                + (e.endMin > e.startMin
                                        ? "-" + Db.fmtMin(e.endMin) : "")
                                + " " : "") + e.title,
                        Theme.PURPLE, past));
            }
            int shown = 0;
            for (Db.Todo t : open) {
                if (shown++ >= 3) break;
                sum.addView(summaryLine("待办", t.title, Theme.PURPLE));
            }
            if (open.size() > 3) {
                TextView more = Ui.text(this, "还有 " + (open.size() - 3) + " 项待办…",
                        13, Theme.INK_TERTIARY, false);
                Ui.margins(more, this, 0, 8, 0, 0);
                sum.addView(more);
            }
        }
        page.addView(sum);
    }

    private void addHeroCourse(LinearLayout hero, Db.Course c) {
        TextView name = Ui.text(this, c.name, 23, Theme.INK, true);
        Ui.margins(name, this, 0, 8, 0, 0);
        hero.addView(name);
        String meta = Db.fmtMin(c.startMin) + " - " + Db.fmtMin(c.endMin);
        if (!c.room.isEmpty()) meta += " · " + c.room;
        if (!c.teacher.isEmpty()) meta += " · " + c.teacher;
        TextView m = Ui.text(this, meta, 15, Theme.INK_SECONDARY, false);
        Ui.margins(m, this, 0, 4, 0, 0);
        hero.addView(m);
    }

    private View summaryLine(String tag, String text, int color) {
        return summaryLine(tag, text, color, false);
    }

    private View summaryLine(String tag, String text, int color,
                             boolean past) {
        // v0.7: no coloured tag chip (the yellow "待办" block is gone);
        // a small dot + plain text keeps it clean. v0.9: finished /
        // past items fade + strike through so what's left stands out.
        LinearLayout row = Ui.row(this);
        TextView dot = Ui.text(this, "●", 9,
                past ? Theme.INK_TERTIARY : color, false);
        row.addView(dot, Ui.lp(-2, -2));
        TextView t = Ui.text(this, tag + " · " + text, 15,
                past ? Theme.INK_TERTIARY : Theme.INK, false);
        if (past) {
            t.setPaintFlags(t.getPaintFlags()
                    | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        }
        Ui.margins(t, this, 8, 0, 0, 0);
        row.addView(t, Ui.lp(0, -2, 1));
        Ui.margins(row, this, 0, 5, 0, 5);
        return row;
    }

    private View courseRow(final Db.Course c, int nowMin) {
        LinearLayout card = card();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        // v0.5: no coloured left bar on course rows (user feedback).
        LinearLayout texts = Ui.column(this);
        boolean past = nowMin >= c.endMin && nowMin > 0;
        TextView nameView = Ui.text(this, c.name, 17,
                past ? Theme.INK_TERTIARY : Theme.INK, true);
        if (past) {
            nameView.setPaintFlags(nameView.getPaintFlags()
                    | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        }
        texts.addView(nameView);
        String meta = Db.fmtMin(c.startMin) + " - " + Db.fmtMin(c.endMin);
        if (!c.room.isEmpty()) meta += " · " + c.room;
        if (!c.teacher.isEmpty()) meta += " · " + c.teacher;
        texts.addView(Ui.text(this, meta, 13,
                past ? Theme.INK_TERTIARY : Theme.INK_SECONDARY, false));
        card.addView(texts, Ui.lp(0, -2, 1));
        if (nowMin >= c.startMin && nowMin < c.endMin) {
            card.addView(Ui.chip(this, "上课中",
                    Color.argb(64, 124, 92, 181), Theme.PURPLE_DEEP), Ui.lp(-2, -2));
        }
        Spring.pressable(card);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editCourse(c, null); }
        });
        return card;
    }

    // ---------- timetable ----------
    private void buildTimetable(LinearLayout page) {
        Calendar now = Calendar.getInstance();
        int todayWd = Db.weekdayOf(now);
        // v0.9: semester-start setting removed (user request);
        // any previously stored date is left untouched in prefs.
        String title = "课程表  " + WD_NAMES[todayWd];
        String subtitle = String.format("%04d/%02d/%02d",
                now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1,
                now.get(Calendar.DAY_OF_MONTH));
        page.addView(header(title, subtitle, "＋ 添加",
                new View.OnClickListener() {
                    @Override public void onClick(View v) { editCourse(null, null); }
                }));
        TextView importBtn = Ui.ghostButton(this, "图片识别导入课表", Theme.PURPLE);
        Ui.margins(importBtn, this, 0, isLandscape() ? 2 : 10, 0, 0);
        if (isLandscape()) importBtn.setTextSize(13f);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickImage(); }
        });
        page.addView(importBtn);

        List<Db.Course> all = db.courses();

        // Adaptive geometry (v0.15): columns sized to the real
        // available width — Mon-Fri always fit a portrait phone,
        // 7 days whenever they fit at >=64dp each.
        // v1.21 (user, corrected): purple strips stay on both
        // sides but about a third thinner than the original 16dp
        // page padding — 10dp each side, not the 2dp near-edge
        // version that clipped the time labels.
        // 12dp side strip + 2dp label inset = time labels start
        // 14dp from the screen edge, safely inside (>=12dp).
        float tableSidePadDp = 12f;
        WeekGeom geom = weekGeom(tableSidePadDp);
        boolean landscape = geom.landscape;
        int gutterW = geom.gutterW;
        int colW = geom.colW;
        float pxPerMin = geom.pxPerMin; // v0.16 height-adaptive

        // Fixed axis 06:00-24:00 every day (v0.10); courses outside
        // are clamped to the edge when drawn.
        int dayStart = 6 * 60, dayEnd = 24 * 60;
        int gridH = Math.round((dayEnd - dayStart) * pxPerMin);

        // Monday of the current week, for the date row.
        Calendar monday = Calendar.getInstance();
        monday.add(Calendar.DAY_OF_YEAR, -(todayWd - 1));

        HorizontalScrollView hscroll = new HorizontalScrollView(this);
        hscroll.setHorizontalScrollBarEnabled(false);
        LinearLayout gridWrap = Ui.column(this);

        // Date header, generously spaced below the page title.
        LinearLayout headRow = Ui.row(this);
        TextView monthLab = Ui.text(this,
                (monday.get(Calendar.MONTH) + 1) + "月", geom.headSp,
                Theme.INK_SECONDARY, true);
        monthLab.setGravity(Gravity.CENTER);
        monthLab.setSingleLine(true);
        headRow.addView(monthLab, Ui.lp(gutterW, Ui.dpi(this, 46)));
        String[] wdShort = {"", "一", "二", "三", "四", "五", "六", "日"};
        for (int wd = 1; wd <= 7; wd++) {
            Calendar d = (Calendar) monday.clone();
            d.add(Calendar.DAY_OF_YEAR, wd - 1);
            LinearLayout cell = Ui.column(this);
            cell.setGravity(Gravity.CENTER);
            TextView w = Ui.text(this, wdShort[wd], geom.headSp,
                    wd == todayWd ? Theme.PURPLE_DEEP : Theme.INK_TERTIARY,
                    wd == todayWd);
            w.setGravity(Gravity.CENTER);
            cell.addView(w, Ui.lp(-1, -2));
            TextView dn = Ui.text(this,
                    String.valueOf(d.get(Calendar.DAY_OF_MONTH)), geom.dateSp,
                    wd == todayWd ? Color.WHITE : Theme.INK_TERTIARY,
                    wd == todayWd);
            dn.setGravity(Gravity.CENTER);
            if (wd == todayWd) {
                dn.setBackground(Glass.drawable(this, 10f, Theme.PURPLE_DEEP, true));
                dn.setPadding(Ui.dpi(this, 8), Ui.dpi(this, 2),
                        Ui.dpi(this, 8), Ui.dpi(this, 2));
            }
            LinearLayout dnWrap = Ui.row(this);
            dnWrap.setGravity(Gravity.CENTER);
            dnWrap.addView(dn, Ui.lp(-2, -2));
            cell.addView(dnWrap, Ui.lp(-1, -2));
            headRow.addView(cell, Ui.lp(colW, Ui.dpi(this, 46)));
        }
        gridWrap.addView(headRow);

        FrameLayout grid = new FrameLayout(this);
        // v1.21 (user): white backing removed — purple grid
        // lines directly on the light-purple page background.
        // v1.21 (user, simpler scheme): pull the whole timetable
        // down a little inside the white area, leaving room at
        // the top so the 06:00 label shows in full; time labels
        // all hug the left. No more half-hidden 06:00.
        // 10dp is just enough for the 06:00 label (centred on
        // its line, ~7dp half-height) to sit fully inside the
        // white area; 16dp left too big a gap above the grid
        // (user).
        final int gridTopPad = Ui.dpi(this, 10);
        // Purple grid with small rounded corners (user), drawn
        // as one view behind the course blocks.
        TimetableGridView gridLines =
                new TimetableGridView(this, colW, gridH, pxPerMin);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                colW * 7, gridH);
        glp.topMargin = gridTopPad;
        glp.leftMargin = gutterW;
        grid.addView(gridLines, glp);
        // Left time labels kept inside the gutter. Their left
        // edge sits 14dp from the screen edge (12dp side strip
        // + 2dp inset); showPage disables ScrollView padding
        // clipping, which was slicing off the first digit.
        for (int hour = dayStart / 60; hour * 60 <= dayEnd; hour += 2) {
            int y = gridTopPad
                    + Math.round((hour * 60 - dayStart) * pxPerMin);
            TextView lab = Ui.text(this, String.format("%02d:00", hour), geom.timeSp,
                    Theme.INK_SECONDARY, false);
            lab.setGravity(Gravity.LEFT);
            lab.setSingleLine(true);
            lab.setEllipsize(null);
            lab.setIncludeFontPadding(false);
            FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
                    gutterW - Ui.dpi(this, 4), -2);
            llp.topMargin = y - Ui.dpi(this, 7);
            llp.leftMargin = Ui.dpi(this, 2);
            grid.addView(lab, llp);
        }
        // Overlapping courses get side-by-side lanes.
        java.util.Map<Db.Course, int[]> lanes = new java.util.HashMap<>();
        for (int wd = 1; wd <= 7; wd++) {
            List<Db.Course> day = new ArrayList<>();
            for (Db.Course c : all) if (c.weekday == wd) day.add(c);
            java.util.Collections.sort(day,
                    new java.util.Comparator<Db.Course>() {
                        @Override public int compare(Db.Course x, Db.Course y) {
                            return Integer.compare(x.startMin, y.startMin);
                        }
                    });
            int i = 0;
            while (i < day.size()) {
                int j = i, clusterEnd = day.get(i).endMin;
                while (j + 1 < day.size()
                        && day.get(j + 1).startMin < clusterEnd) {
                    j++;
                    clusterEnd = Math.max(clusterEnd, day.get(j).endMin);
                }
                List<Integer> laneEnds = new ArrayList<>();
                for (int k = i; k <= j; k++) {
                    Db.Course c = day.get(k);
                    int lane = 0;
                    while (lane < laneEnds.size()
                            && laneEnds.get(lane) > c.startMin) lane++;
                    if (lane == laneEnds.size()) laneEnds.add(c.endMin);
                    else laneEnds.set(lane, c.endMin);
                    lanes.put(c, new int[]{lane, 1});
                }
                for (int k = i; k <= j; k++) {
                    lanes.get(day.get(k))[1] = laneEnds.size();
                }
                i = j + 1;
            }
        }
        for (final Db.Course c : all) {
            int[] colors = Theme.COURSE_COLORS[
                    Math.abs(c.colorIndex) % Theme.COURSE_COLORS.length];
            LinearLayout block = Ui.column(this);
            // v1.20(beta): squarer bubbles, radius halved 14 -> 7
            // (still rounded, no sharp corners).
            block.setBackground(Ui.glassTint(this, 7, colors[0],
                    Color.argb(190, Color.red(colors[1]),
                            Color.green(colors[1]), Color.blue(colors[1]))));
            block.setPadding(Ui.dpi(this, geom.blockPadDp),
                    Ui.dpi(this, geom.compact ? 3 : 6),
                    Ui.dpi(this, geom.blockPadDp),
                    Ui.dpi(this, geom.compact ? 3 : 6));
            TextView nm = Ui.text(this, c.name, geom.nameSp, colors[1], true);
            nm.setMaxLines(geom.compact ? 2 : 3);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            block.addView(nm);
            String meta = Db.fmtMin(c.startMin) + "-" + Db.fmtMin(c.endMin);
            if (!c.room.isEmpty()
                    && (!geom.compact || c.endMin - c.startMin >= 100)) {
                meta += "\n" + c.room;
            }
            TextView mt = Ui.text(this, meta, geom.metaSp, colors[1], false);
            mt.setMaxLines(geom.compact ? 2 : 3);
            block.addView(mt);
            int cStart = Math.max(dayStart, Math.min(dayEnd - 30, c.startMin));
            int cEnd = Math.max(cStart + 30, Math.min(dayEnd, c.endMin));
            int top = Math.round((cStart - dayStart) * pxPerMin);
            int height = Math.max(Ui.dpi(this, geom.compact ? 34 : 52),
                    Math.round((cEnd - cStart) * pxPerMin) - Ui.dpi(this, 4));
            int[] laneInfo = lanes.get(c);
            int lane = laneInfo == null ? 0 : laneInfo[0];
            int laneCount = laneInfo == null ? 1 : laneInfo[1];
            int laneW = colW / laneCount;
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    laneW - Ui.dpi(this, 6), height);
            blp.leftMargin = gutterW + (c.weekday - 1) * colW
                    + lane * laneW + Ui.dpi(this, 3);
            blp.topMargin = gridTopPad + top + Ui.dpi(this, 2);
            grid.addView(block, blp);
            Glass.applyPressFeedback(block);
            block.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { editCourse(c, null); }
            });
            block.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    confirmDelete("删除课程", "确定删除「" + c.name + "」吗？",
                            new Runnable() {
                                @Override public void run() {
                                    db.deleteCourse(c.id);
                                    changed();
                                }
                            });
                    return true;
                }
            });
        }
        // Extra bottom room so the last time label (e.g. 00:00)
        // is fully visible instead of clipped (v0.9).
        gridWrap.addView(grid, Ui.lp(gutterW + colW * 7,
                gridTopPad + gridH + Ui.dpi(this, 30)));
        hscroll.addView(gridWrap);
        // Clear breathing room between the date row and the grid;
        // negative side margins widen the white area into the page
        // padding so only a narrow purple strip remains (v1.21).
        float widenDp = pagePadDp() - tableSidePadDp;
        Ui.margins(hscroll, this, -widenDp, 12, -widenDp, 0);
        page.addView(hscroll);

        if (all.isEmpty()) {
            LinearLayout c = card();
            c.addView(emptyHint("还没有课程\n点「添加」手动录入，或用图片识别导入"));
            page.addView(c);
        }
        TextView tip = Ui.text(this,
                landscape ? "点课程可编辑，长按删除"
                        : "左右滑动查看整周 · 上下滑动查看全天 · 点课程编辑",
                12, Theme.INK_TERTIARY, false);
        tip.setGravity(Gravity.CENTER);
        Ui.margins(tip, this, 0, 12, 0, 0);
        page.addView(tip);
    }

    // ---------- events (dashed timeline list, v1.20 beta) ----------
    // Only the current week (Mon-Sun), grouped by day on a
    // dashed timeline (poster style). Tap a card to edit,
    // long-press a card to delete, long-press a day to add.
    private void buildEvents(LinearLayout page) {
        Calendar now = Calendar.getInstance();
        int todayWd = Db.weekdayOf(now);
        Calendar monday = Calendar.getInstance();
        monday.add(Calendar.DAY_OF_YEAR, -(todayWd - 1));
        Calendar sunday = (Calendar) monday.clone();
        sunday.add(Calendar.DAY_OF_YEAR, 6);
        String todayStr = Db.fmtDate(now);
        String range = (monday.get(Calendar.MONTH) + 1) + "月"
                + monday.get(Calendar.DAY_OF_MONTH) + "日 - "
                + (sunday.get(Calendar.MONTH) + 1) + "月"
                + sunday.get(Calendar.DAY_OF_MONTH) + "日";
        final String fTodayStr = todayStr;
        Calendar selCal = (Calendar) monday.clone();
        selCal.add(Calendar.DAY_OF_YEAR,
                (weekSelectedWd >= 1 && weekSelectedWd <= 7
                        ? weekSelectedWd : todayWd) - 1);
        final String fWeekSelStr = Db.fmtDate(selCal);
        page.addView(header("日程",
                eventsMonthMode ? "月视图 · 点日期看当天，长按添加"
                        : "本周 " + range,
                "＋ 添加",
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        // Add defaults to the selected day.
                        editEvent(null, eventsMonthMode
                                ? (!monthSelectedDate.isEmpty()
                                        ? monthSelectedDate : fTodayStr)
                                : fWeekSelStr);
                    }
                }));
        page.addView(eventsModeToggle());
        if (eventsMonthMode) {
            monthBox = Ui.column(this);
            page.addView(monthBox);
            buildMonthContent(monthBox);
            return;
        }

        // This week's events, split per weekday.
        String[] dateStrs = new String[8];
        Calendar[] dates = new Calendar[8];
        for (int wd = 1; wd <= 7; wd++) {
            Calendar d = (Calendar) monday.clone();
            d.add(Calendar.DAY_OF_YEAR, wd - 1);
            dates[wd] = d;
            dateStrs[wd] = Db.fmtDate(d);
        }
        java.util.Map<String, Integer> wdOfDate = new java.util.HashMap<>();
        for (int wd = 1; wd <= 7; wd++) wdOfDate.put(dateStrs[wd], wd);
        List<List<Db.Event>> timed = new ArrayList<>();
        List<List<Db.Event>> allDay = new ArrayList<>();
        for (int wd = 0; wd <= 7; wd++) {
            timed.add(new ArrayList<Db.Event>());
            allDay.add(new ArrayList<Db.Event>());
        }
        int weekCount = 0;
        for (Db.Event e : db.events()) {
            Integer wd = wdOfDate.get(e.date);
            if (wd == null) continue;
            weekCount++;
            if (e.startMin < 0) allDay.get(wd).add(e);
            else timed.get(wd).add(e);
        }

        // v1.20(beta) week view (user reference): a row of
        // weekday+date blocks on top (selected/today = deep purple
        // with white text, Sunday in red), below it only the
        // selected day's events: time on the left, horizontal
        // dashed separators, coloured rounded cards. Tap a date
        // block to switch day; true long-press (650ms) on the list
        // blank / empty row adds on the selected day; tap a card
        // to edit, long-press a card to delete. Month view and
        // the Nylon peek overlay are unchanged.
        if (weekSelectedWd < 1 || weekSelectedWd > 7) {
            weekSelectedWd = todayWd;
        }
        final int selWd = weekSelectedWd;
        String[] wdChars = {"", "一", "二", "三", "四", "五", "六", "日"};
        // No panel (user): the week view sits transparently on
        // the light-purple page background, like the timetable.
        LinearLayout panel = Ui.column(this);
        panel.setElevation(0f);
        Ui.margins(panel, this, 0, 14, 0, 0);
        page.addView(panel);
        // Date strip exactly like the timetable header (user):
        // weekday char over date number, no month label, all
        // seven days always shown (equal adaptive columns).
        // Selected day = deep-purple pill on the number, same
        // as "today" in the timetable; today unselected keeps a
        // deep-purple weekday char.
        WeekGeom geom = weekGeom();
        LinearLayout strip = Ui.row(this);
        for (int wd = 1; wd <= 7; wd++) {
            final int fWd = wd;
            boolean sel = wd == selWd;
            LinearLayout cell = Ui.column(this);
            cell.setGravity(Gravity.CENTER);
            cell.setElevation(0f);
            cell.setPadding(0, Ui.dpi(this, 4), 0, Ui.dpi(this, 3));
            TextView w = Ui.text(this, wdChars[wd], geom.headSp,
                    sel || wd == todayWd
                            ? Theme.PURPLE_DEEP : Theme.INK_TERTIARY,
                    sel || wd == todayWd);
            w.setGravity(Gravity.CENTER);
            cell.addView(w, Ui.lp(-1, -2));
            TextView dnum = Ui.text(this,
                    String.valueOf(dates[wd].get(Calendar.DAY_OF_MONTH)),
                    geom.dateSp, sel ? Color.WHITE : Theme.INK_TERTIARY,
                    sel);
            dnum.setGravity(Gravity.CENTER);
            if (sel) {
                dnum.setBackground(Glass.drawable(this, 10f,
                        Theme.PURPLE_DEEP, true));
                dnum.setPadding(Ui.dpi(this, 8), Ui.dpi(this, 2),
                        Ui.dpi(this, 8), Ui.dpi(this, 2));
            }
            LinearLayout dnWrap = Ui.row(this);
            dnWrap.setGravity(Gravity.CENTER);
            dnWrap.addView(dnum, Ui.lp(-2, -2));
            cell.addView(dnWrap, Ui.lp(-1, -2));
            // Small dot under days that have events.
            boolean has = !allDay.get(wd).isEmpty()
                    || !timed.get(wd).isEmpty();
            TextView dot = Ui.text(this, has ? "●" : " ", 6,
                    Theme.PURPLE_MID, false);
            dot.setGravity(Gravity.CENTER);
            cell.addView(dot, Ui.lp(-2, -2));
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (weekSelectedWd == fWd) return;
                    weekSelectedWd = fWd;
                    vibrate(12, 80);
                    showPage(TAB_EVENTS, false);
                }
            });
            strip.addView(cell, Ui.lp(0, -2, 1));
        }
        panel.addView(strip);

        int nowMin = now.get(Calendar.HOUR_OF_DAY) * 60
                + now.get(Calendar.MINUTE);
        boolean isToday = selWd == todayWd;
        boolean isPastDay = selWd < todayWd;
        List<Db.Event> day = new ArrayList<>();
        day.addAll(allDay.get(selWd));
        List<Db.Event> dayTimed = new ArrayList<>(timed.get(selWd));
        java.util.Collections.sort(dayTimed,
                new java.util.Comparator<Db.Event>() {
                    @Override public int compare(Db.Event x, Db.Event y) {
                        return Integer.compare(x.startMin, y.startMin);
                    }
                });
        day.addAll(dayTimed);

        // Resident timeline (user): 06:00-24:00, one row per
        // hour, always shown whether or not the day has events.
        // Time on the left, light-purple dashed line across,
        // coloured card in the row where an event starts.
        // True long-press (650ms) on an hour row adds an event
        // at that hour; tap a card to edit, long-press to delete.
        LinearLayout list = Ui.column(this);
        Ui.margins(list, this, 0, 8, 0, 0);
        if (isPastDay) list.setAlpha(0.65f);
        final String fDate = dateStrs[selWd];

        // All-day events sit above the timeline.
        for (Db.Event e : allDay.get(selWd)) {
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.TOP);
            TextView t = Ui.text(this, "全天", weekGeom().timeSp,
                    eventKindColors(e)[1], true);
            t.setGravity(Gravity.LEFT);
            t.setPadding(0, Ui.dpi(this, 12), 0, 0);
            t.setSingleLine(true);
            row.addView(t, Ui.lp(Ui.dpi(this, 50), -2));
            LinearLayout right = Ui.column(this);
            Ui.margins(right, this, 12, 0, 0, 0);
            right.addView(new DashedLineView(this, Theme.PURPLE_LIGHT),
                    Ui.lp(-1, Ui.dpi(this, 10)));
            right.addView(eventCard(e, isPastDay));
            row.addView(right, Ui.lp(0, -2, 1));
            list.addView(row);
        }

        for (int hour = 6; hour <= 24; hour++) {
            final int fHour = hour;
            boolean nowHour = isToday && nowMin >= hour * 60
                    && nowMin < (hour + 1) * 60;
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.TOP);
            // Time hint hugs the left edge at the same size as
            // the timetable's time labels (user).
            TextView t = Ui.text(this,
                    String.format("%02d:00", hour), weekGeom().timeSp,
                    nowHour ? Theme.ACCENT_PINK : Theme.INK_SECONDARY,
                    nowHour);
            t.setGravity(Gravity.LEFT);
            t.setPadding(0, Ui.dpi(this, 3), 0, 0);
            t.setSingleLine(true);
            row.addView(t, Ui.lp(Ui.dpi(this, 50), -2));

            LinearLayout right = Ui.column(this);
            Ui.margins(right, this, 12, 0, 0, 0);
            // Hint line shares the dashed line's exact bounds:
            // grows centre->ends inside the horizontal line only.
            FrameLayout lineFrame = new FrameLayout(this);
            lineFrame.addView(new DashedLineView(this,
                    nowHour ? Theme.ACCENT_PINK : Theme.PURPLE_LIGHT),
                    new FrameLayout.LayoutParams(-1, -1));
            final LongPressHintView hint = new LongPressHintView(this);
            lineFrame.addView(hint,
                    new FrameLayout.LayoutParams(-1, -1));
            right.addView(lineFrame, Ui.lp(-1, Ui.dpi(this, 10)));
            boolean any = false;
            for (Db.Event e : dayTimed) {
                int eh = e.startMin / 60;
                if (eh < 6) eh = 6;
                if (eh > 24) eh = 24;
                if (eh != hour) continue;
                any = true;
                boolean past = isPastDay
                        || (isToday && eventEnd(e) <= nowMin);
                right.addView(eventCard(e, past));
            }
            if (!any) {
                View blank = new View(this);
                right.addView(blank, Ui.lp(-1, Ui.dpi(this, 34)));
            }
            row.addView(right, Ui.lp(0, -2, 1));
            // Long-press an hour row: add at that hour (24:00
            // row adds at 23:00 so the form stays valid).
            attachTrueLongPress(row, new Runnable() {
                @Override public void run() {
                    toast(WD_NAMES[selWd] + " · 添加日程");
                    editEvent(null, fDate,
                            Math.min(fHour, 23) * 60);
                }
            }, null, true, hint);
            list.addView(row);
        }
        panel.addView(list);

        TextView tip = Ui.text(this,
                "点日期切换 · 点卡片编辑 · 长按卡片删除 · 长按时间行添加",
                12, Theme.INK_TERTIARY, false);
        tip.setGravity(Gravity.CENTER);
        Ui.margins(tip, this, 0, 10, 0, 0);
        page.addView(tip);
    }

    /** Card colours by event kind (user reference): 组会 purple,
     *  讲座 amber/yellow, 作业/DDL pink, else rotating palette. */
    private int[] eventKindColors(Db.Event e) {
        String t = e.title + e.note;
        if (t.contains("组会") || t.contains("会议") || t.contains("meeting")
                || t.contains("Meeting")) {
            return new int[]{Color.rgb(226, 216, 246),
                    Color.rgb(74, 44, 128)};
        }
        if (t.contains("讲座") || t.contains("lecture")
                || t.contains("Lecture") || t.contains("报告")) {
            return new int[]{Color.rgb(250, 232, 204),
                    Color.rgb(166, 104, 24)};
        }
        if (t.contains("作业") || t.contains("截止") || t.contains("DDL")
                || t.contains("ddl") || t.contains("提交")
                || t.contains("考试")) {
            return new int[]{Color.rgb(248, 222, 232),
                    Color.rgb(168, 58, 104)};
        }
        return Theme.COURSE_COLORS[
                Math.abs((int) e.id) % Theme.COURSE_COLORS.length];
    }

    private String eventKindIcon(Db.Event e) {
        String t = e.title + e.note;
        if (t.contains("组会") || t.contains("会议")) return "👥";
        if (t.contains("讲座") || t.contains("报告")) return "🎤";
        if (t.contains("作业") || t.contains("截止") || t.contains("DDL")
                || t.contains("ddl") || t.contains("提交")) return "⏰";
        if (t.contains("考试")) return "📝";
        if (t.contains("邮箱") || t.contains("邮件")) return "✉️";
        return "📌";
    }

    /** Coloured event card (tap edit, true long-press delete). */
    private View eventCard(final Db.Event e, boolean past) {
        int[] colors = eventKindColors(e);
        LinearLayout cardView = Ui.column(this);
        if (past) cardView.setAlpha(0.55f);
        cardView.setBackground(Ui.glassTint(this, 14, colors[0],
                Color.argb(80, Color.red(colors[1]),
                        Color.green(colors[1]), Color.blue(colors[1]))));
        cardView.setElevation(0f);
        int cp = Ui.dpi(this, 14);
        cardView.setPadding(cp, Ui.dpi(this, 11), cp, Ui.dpi(this, 11));
        Ui.margins(cardView, this, 0, 2, 0, 6);

        LinearLayout titleRow = Ui.row(this);
        TextView icon = Ui.text(this, eventKindIcon(e), 15,
                colors[1], false);
        titleRow.addView(icon, Ui.lp(-2, -2));
        TextView nm = Ui.text(this, e.title, 16, Theme.INK, true);
        nm.setMaxLines(2);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ui.margins(nm, this, 8, 0, 0, 0);
        titleRow.addView(nm, Ui.lp(0, -2, 1));
        cardView.addView(titleRow);

        String meta = "";
        if (e.startMin >= 0) {
            meta = Db.fmtMin(e.startMin) + " - "
                    + Db.fmtMin(eventEnd(e));
        }
        if (!e.place.isEmpty()) {
            meta += (meta.isEmpty() ? "" : " · ") + "📍" + e.place;
        }
        if (!e.note.isEmpty()) {
            meta += (meta.isEmpty() ? "" : " · ") + e.note;
        }
        if (!meta.isEmpty()) {
            TextView mt = Ui.text(this, meta, 13,
                    Theme.INK_SECONDARY, false);
            mt.setMaxLines(2);
            mt.setEllipsize(android.text.TextUtils.TruncateAt.END);
            Ui.margins(mt, this, 0, 3, 0, 0);
            cardView.addView(mt);
        }
        final boolean[] suppressClick = {false};
        cardView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (suppressClick[0]) { suppressClick[0] = false; return; }
                editEvent(e);
            }
        });
        attachTrueLongPress(cardView, new Runnable() {
            @Override public void run() {
                confirmDelete("删除日程",
                        "确定删除「" + e.title + "」吗？",
                        new Runnable() {
                            @Override public void run() {
                                db.deleteEvent(e.id);
                                changed();
                            }
                        });
            }
        }, suppressClick, false);
        return cardView;
    }

    /** "现在 HH:mm" row on today's dashed timeline. */
    private View nowMarkerRow(int nowMin) {
        LinearLayout row = Ui.row(this);
        TextView t = Ui.text(this, "现在", 12, Theme.ACCENT_PINK, true);
        t.setGravity(Gravity.RIGHT);
        row.addView(t, Ui.lp(Ui.dpi(this, 58), -2));
        row.addView(new TimelineRailView(this, Theme.ACCENT_PINK,
                false, false), Ui.lp(Ui.dpi(this, 22), Ui.dpi(this, 30)));
        View line = new View(this);
        line.setBackgroundColor(Color.argb(140, 196, 84, 130));
        Ui.margins(line, this, 6, 0, 0, 0);
        row.addView(line, Ui.lp(0, Math.max(2, Ui.dpi(this, 2)), 1));
        TextView clock = Ui.text(this, Db.fmtMin(nowMin), 12,
                Theme.ACCENT_PINK, true);
        Ui.margins(clock, this, 8, 0, 0, 0);
        row.addView(clock, Ui.lp(-2, -2));
        return row;
    }

    /** One dashed-timeline row: time | rail | event card. */
    private View eventTimelineRow(final Db.Event e, boolean first,
                                  boolean last, boolean past) {
        int[] colors = Theme.COURSE_COLORS[
                Math.abs((int) e.id) % Theme.COURSE_COLORS.length];
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.TOP);
        if (past) row.setAlpha(0.55f);

        LinearLayout times = Ui.column(this);
        times.setGravity(Gravity.RIGHT);
        times.setPadding(0, Ui.dpi(this, 12), 0, 0);
        if (e.startMin < 0) {
            TextView t = Ui.text(this, "全天", 14, colors[1], true);
            t.setGravity(Gravity.RIGHT);
            times.addView(t, Ui.lp(-1, -2));
        } else {
            TextView t = Ui.text(this, Db.fmtMin(e.startMin),
                    15, colors[1], true);
            t.setGravity(Gravity.RIGHT);
            times.addView(t, Ui.lp(-1, -2));
            TextView t2 = Ui.text(this, Db.fmtMin(eventEnd(e)),
                    12, Theme.INK_TERTIARY, false);
            t2.setGravity(Gravity.RIGHT);
            times.addView(t2, Ui.lp(-1, -2));
        }
        row.addView(times, Ui.lp(Ui.dpi(this, 58), -2));
        row.addView(new TimelineRailView(this, colors[1], first, last),
                Ui.lp(Ui.dpi(this, 22), -1));

        LinearLayout cardView = Ui.column(this);
        // Squarer bubbles like the timetable (radius halved).
        cardView.setBackground(Ui.glassTint(this, 7, colors[0],
                Color.argb(170, Color.red(colors[1]),
                        Color.green(colors[1]), Color.blue(colors[1]))));
        cardView.setElevation(0f);
        int cp = Ui.dpi(this, 12);
        cardView.setPadding(cp, Ui.dpi(this, 10), cp, Ui.dpi(this, 10));
        Ui.margins(cardView, this, 6, 4, 0, 4);
        TextView nm = Ui.text(this, e.title, 16, Theme.INK, true);
        nm.setMaxLines(2);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cardView.addView(nm);
        String meta = "";
        if (!e.place.isEmpty()) meta += e.place;
        if (!e.note.isEmpty()) {
            meta += (meta.isEmpty() ? "" : " · ") + e.note;
        }
        if (!meta.isEmpty()) {
            TextView mt = Ui.text(this, meta, 13,
                    Theme.INK_SECONDARY, false);
            mt.setMaxLines(2);
            mt.setEllipsize(android.text.TextUtils.TruncateAt.END);
            Ui.margins(mt, this, 0, 2, 0, 0);
            cardView.addView(mt);
        }
        // No applyPressFeedback here: it installs a touch listener
        // that attachTrueLongPress would replace anyway.
        final boolean[] suppressClick = {false};
        cardView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (suppressClick[0]) { suppressClick[0] = false; return; }
                editEvent(e);
            }
        });
        attachTrueLongPress(cardView, new Runnable() {
            @Override public void run() {
                confirmDelete("删除日程",
                        "确定删除「" + e.title + "」吗？",
                        new Runnable() {
                            @Override public void run() {
                                db.deleteEvent(e.id);
                                changed();
                            }
                        });
            }
        }, suppressClick, false);
        row.addView(cardView, Ui.lp(0, -2, 1));
        return row;
    }

    // ---------- events month view (v0.17) ----------
    // Light-purple take on the reference month calendar: year/month
    // title + prev/next/today, Mon-Sun columns, date cells with
    // event colour bars (max 2, 3 on wide screens, then "+N"),
    // today highlighted, other-month days dimmed, holidays labelled.
    // Tap a date -> that day's list below; long-press a date -> add
    // an event on it; swipe left/right on the grid -> change month.
    // Week view above is the dashed timeline list. The Nylon
    // peek overlay is scheduled by
    // showPage for the whole events tab, so it shows in both modes.

    /** Week/month capsule toggle under the events header. The
     *  selected pill is a sticky-spring indicator (same two-edge
     *  springs as the web seg: leading edge stiffer, trailing edge
     *  softer, so it stretches then settles). */
    private View eventsModeToggle() {
        final FrameLayout bar = new FrameLayout(this);
        bar.setBackground(Ui.pill(this, Theme.GLASS_STRONG));
        bar.setElevation(0f);
        final int p = Ui.dpi(this, 4);
        Ui.margins(bar, this, 0, 14, 0, 0);
        final View indicator = new View(this);
        indicator.setBackground(Ui.pill(this, Theme.PURPLE));
        indicator.setElevation(0f);
        final FrameLayout.LayoutParams ilp =
                new FrameLayout.LayoutParams(0, -1);
        ilp.gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
        ilp.setMargins(p, p, 0, p);
        indicator.setLayoutParams(ilp);
        bar.addView(indicator);
        LinearLayout row = Ui.row(this);
        row.setPadding(p, p, p, p);
        String[] labels = {"周视图", "月视图"};
        for (int i = 0; i < 2; i++) {
            final boolean month = i == 1;
            boolean selected = eventsMonthMode == month;
            TextView t = Ui.text(this, labels[i], 15,
                    selected ? Color.WHITE : Theme.INK_SECONDARY, true);
            t.setGravity(Gravity.CENTER);
            t.setElevation(0f);
            t.setPadding(0, Ui.dpi(this, 9), 0, Ui.dpi(this, 9));
            Glass.applyPressFeedback(t);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (eventsMonthMode == month) return;
                    vibrate(16, 90);
                    segAnimFromMonth = eventsMonthMode;
                    eventsMonthMode = month;
                    getSharedPreferences("ui", MODE_PRIVATE).edit()
                            .putBoolean("events_month_mode", month)
                            .apply();
                    showPage(TAB_EVENTS, false);
                }
            });
            row.addView(t, Ui.lp(0, -2, 1));
        }
        bar.addView(row, new FrameLayout.LayoutParams(-1, -2));
        final boolean monthMode = eventsMonthMode;
        bar.post(new Runnable() {
            @Override public void run() {
                int segW = (bar.getWidth() - 2 * p) / 2;
                if (segW <= 0) return;
                final float targetL = p + (monthMode ? segW : 0);
                final float targetR = targetL + segW;
                Boolean from = segAnimFromMonth;
                segAnimFromMonth = null;
                if (segAnimL != null) segAnimL.cancel();
                if (segAnimR != null) segAnimR.cancel();
                if (from == null || from == monthMode) {
                    ilp.leftMargin = (int) targetL;
                    ilp.width = segW;
                    indicator.setLayoutParams(ilp);
                    return;
                }
                float fromL = p + (from ? segW : 0);
                final float[] edges = {fromL, fromL + segW};
                boolean movingRight = targetL > fromL;
                // Web makeSegSpring: stiffness 280/460, damping
                // coefficient 30 -> ratio = 30 / (2*sqrt(k)).
                segAnimL = Spring.animate(edges[0], targetL,
                        movingRight ? 280f : 460f,
                        movingRight ? 0.90f : 0.70f,
                        new Spring.Update() {
                            @Override public void onUpdate(float v) {
                                edges[0] = v;
                                placeSeg(indicator, ilp, edges);
                            }
                        });
                segAnimR = Spring.animate(edges[1], targetR,
                        movingRight ? 460f : 280f,
                        movingRight ? 0.70f : 0.90f,
                        new Spring.Update() {
                            @Override public void onUpdate(float v) {
                                edges[1] = v;
                                placeSeg(indicator, ilp, edges);
                            }
                        });
            }
        });
        return bar;
    }

    private void placeSeg(View indicator,
                          FrameLayout.LayoutParams ilp, float[] edges) {
        ilp.leftMargin = (int) edges[0];
        ilp.width = Math.max(Ui.dpi(this, 10),
                (int) (edges[1] - edges[0]));
        indicator.setLayoutParams(ilp);
    }

    /** Holiday label for a date, or "" (fixed dates + 2026/2027 lunar). */
    private static String holidayName(int year, int month0, int day) {
        // Lunar-calendar holidays: known dates for 2026-2027 only;
        // beyond that the fixed-date ones below still show.
        String key = String.format("%04d-%02d-%02d", year, month0 + 1, day);
        if (key.equals("2026-02-16") || key.equals("2027-02-05")) return "除夕";
        if (key.equals("2026-02-17") || key.equals("2027-02-06")) return "春节";
        if (key.equals("2026-03-03") || key.equals("2027-02-20")) return "元宵节";
        if (key.equals("2026-04-05") || key.equals("2027-04-05")) return "清明节";
        if (key.equals("2026-06-19") || key.equals("2027-06-09")) return "端午节";
        if (key.equals("2026-09-25") || key.equals("2027-09-15")) return "中秋节";
        switch ((month0 + 1) * 100 + day) {
            case 101: return "元旦";
            case 214: return "情人节";
            case 308: return "妇女节";
            case 501: return "劳动节";
            case 601: return "儿童节";
            case 910: return "教师节";
            case 1001: return "国庆节";
            case 1224: return "平安夜";
            case 1225: return "圣诞节";
            case 1231: return "跨年夜";
            default: return "";
        }
    }

    private void shiftMonth(int delta) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.YEAR, monthYear);
        c.set(Calendar.MONTH, monthMonth);
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.add(Calendar.MONTH, delta);
        monthYear = c.get(Calendar.YEAR);
        monthMonth = c.get(Calendar.MONTH);
        // Keep the selection inside the displayed month, same
        // day-of-month clamped to the month length.
        int selDay = 1;
        try {
            selDay = Integer.parseInt(monthSelectedDate.substring(8, 10));
        } catch (Exception ignored) {
        }
        int maxDay = c.getActualMaximum(Calendar.DAY_OF_MONTH);
        c.set(Calendar.DAY_OF_MONTH, Math.min(selDay, maxDay));
        monthSelectedDate = Db.fmtDate(c);
        if (monthBox != null) buildMonthContent(monthBox);
    }

    /**
     * Bounce for a tapped month date cell: scale 0.90 -> 1.08 -> 1.0
     * (small undershoot on the way back) over 320ms. Transform only,
     * so layout never shifts; the selected highlight is already on the
     * cell when this runs. Re-tapping cancels the previous bounce and
     * restarts from 0.90 instead of stacking animations.
     */
    private void bounceMonthCell(final View cell) {
        if (monthBounceAnim != null) monthBounceAnim.cancel();
        cell.setScaleX(0.90f);
        cell.setScaleY(0.90f);
        android.animation.Keyframe[] frames = {
                android.animation.Keyframe.ofFloat(0f, 0.90f),
                android.animation.Keyframe.ofFloat(0.38f, 1.08f),
                android.animation.Keyframe.ofFloat(0.68f, 0.99f),
                android.animation.Keyframe.ofFloat(0.86f, 1.012f),
                android.animation.Keyframe.ofFloat(1f, 1f),
        };
        final android.animation.ObjectAnimator anim =
                android.animation.ObjectAnimator.ofPropertyValuesHolder(cell,
                        android.animation.PropertyValuesHolder.ofKeyframe(
                                "scaleX", frames),
                        android.animation.PropertyValuesHolder.ofKeyframe(
                                "scaleY", frames));
        anim.setDuration(320);
        anim.setInterpolator(
                new android.view.animation.AccelerateDecelerateInterpolator());
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(
                    android.animation.Animator animation) {
                if (monthBounceAnim == anim) {
                    monthBounceAnim = null;
                    monthBounceView = null;
                    cell.setScaleX(1f);
                    cell.setScaleY(1f);
                }
            }
        });
        monthBounceAnim = anim;
        monthBounceView = cell;
        anim.start();
    }

    /** Stop a running month bounce (month swipe / nav / today jump). */
    private void cancelMonthBounce() {
        if (monthBounceAnim != null) monthBounceAnim.cancel();
        if (monthBounceView != null) {
            monthBounceView.setScaleX(1f);
            monthBounceView.setScaleY(1f);
            monthBounceView = null;
        }
    }

    private void buildMonthContent(LinearLayout box) {
        // Rebuilds not caused by a date tap (swipe, nav arrows, today)
        // must not leave a bounce running on a detached cell.
        if (monthBounceDate.isEmpty()) cancelMonthBounce();
        box.removeAllViews();
        Calendar now = Calendar.getInstance();
        String todayStr = Db.fmtDate(now);
        if (monthYear < 0) {
            monthYear = now.get(Calendar.YEAR);
            monthMonth = now.get(Calendar.MONTH);
        }
        if (monthSelectedDate.isEmpty()) monthSelectedDate = todayStr;

        // Events grouped by date (Db returns date/start order;
        // all-day first within a day for the bars and the list).
        java.util.Map<String, List<Db.Event>> byDate =
                new java.util.HashMap<>();
        int monthCount = 0;
        String monthPrefix = String.format("%04d-%02d-",
                monthYear, monthMonth + 1);
        for (Db.Event e : db.events()) {
            List<Db.Event> day = byDate.get(e.date);
            if (day == null) {
                day = new ArrayList<>();
                byDate.put(e.date, day);
            }
            day.add(e);
            if (e.date.startsWith(monthPrefix)) monthCount++;
        }
        for (List<Db.Event> day : byDate.values()) {
            java.util.Collections.sort(day,
                    new java.util.Comparator<Db.Event>() {
                        @Override public int compare(Db.Event x, Db.Event y) {
                            int xs = x.startMin < 0 ? -1 : x.startMin;
                            int ys = y.startMin < 0 ? -1 : y.startMin;
                            return Integer.compare(xs, ys);
                        }
                    });
        }

        float widthDp = windowWidthDp();
        boolean wide = widthDp >= 600f;
        boolean landscape = isLandscape();
        // Cell height / bar count adapt: tablet & wide screens get
        // taller cells with 3 bars; phones 2 bars + "+N".
        int cellHDp = wide ? 112 : landscape ? 70 : 94;
        int maxBars = wide ? 3 : 2;
        float dateSp = wide ? 17f : widthDp < 380f ? 14f : 15.5f;
        float barSp = wide ? 11f : 9.5f;
        float holidaySp = wide ? 10.5f : 9f;

        // --- month navigation row ---
        LinearLayout nav = Ui.row(this);
        Ui.margins(nav, this, 0, 16, 0, 0);
        nav.addView(monthNavButton("‹", new View.OnClickListener() {
            @Override public void onClick(View v) { shiftMonth(-1); }
        }), Ui.lp(-2, -2));
        LinearLayout titles = Ui.column(this);
        titles.setGravity(Gravity.CENTER);
        TextView title = Ui.text(this,
                monthYear + "年" + (monthMonth + 1) + "月",
                wide ? 28 : 24, Theme.INK, true);
        title.setGravity(Gravity.CENTER);
        titles.addView(title);
        TextView sub = Ui.text(this, "本月 " + monthCount + " 个日程"
                + " · 左右滑切换月份", 12, Theme.INK_TERTIARY, false);
        sub.setGravity(Gravity.CENTER);
        titles.addView(sub);
        nav.addView(titles, Ui.lp(0, -2, 1));
        boolean showingTodayMonth = monthYear == now.get(Calendar.YEAR)
                && monthMonth == now.get(Calendar.MONTH);
        if (!showingTodayMonth || !todayStr.equals(monthSelectedDate)) {
            nav.addView(monthNavButton("今天", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Calendar t = Calendar.getInstance();
                    monthYear = t.get(Calendar.YEAR);
                    monthMonth = t.get(Calendar.MONTH);
                    monthSelectedDate = Db.fmtDate(t);
                    if (monthBox != null) buildMonthContent(monthBox);
                }
            }), Ui.lp(-2, -2));
            View gap = new View(this);
            nav.addView(gap, Ui.lp(Ui.dpi(this, 8), 1));
        }
        nav.addView(monthNavButton("›", new View.OnClickListener() {
            @Override public void onClick(View v) { shiftMonth(1); }
        }), Ui.lp(-2, -2));
        box.addView(nav);

        // --- weekday header (Mon-Sun) ---
        LinearLayout head = Ui.row(this);
        Ui.margins(head, this, 0, 12, 0, 0);
        String[] wdShort = {"一", "二", "三", "四", "五", "六", "日"};
        for (int i = 0; i < 7; i++) {
            TextView w = Ui.text(this, wdShort[i], wide ? 14 : 13,
                    i >= 5 ? Theme.ACCENT_PINK : Theme.INK_SECONDARY, true);
            w.setGravity(Gravity.CENTER);
            head.addView(w, Ui.lp(0, -2, 1));
        }
        box.addView(head);

        // --- 6x7 date grid, swipe to change month ---
        Calendar first = Calendar.getInstance();
        first.set(Calendar.YEAR, monthYear);
        first.set(Calendar.MONTH, monthMonth);
        first.set(Calendar.DAY_OF_MONTH, 1);
        Calendar cellDate = (Calendar) first.clone();
        cellDate.add(Calendar.DAY_OF_YEAR, -(Db.weekdayOf(first) - 1));

        final float[] swipeDown = new float[2];
        final boolean[] swiping = {false};
        FrameLayout gridFrame = new FrameLayout(this) {
            @Override public boolean onInterceptTouchEvent(
                    android.view.MotionEvent ev) {
                if (ev.getActionMasked()
                        == android.view.MotionEvent.ACTION_DOWN) {
                    swipeDown[0] = ev.getX();
                    swipeDown[1] = ev.getY();
                    swiping[0] = false;
                } else if (ev.getActionMasked()
                        == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = ev.getX() - swipeDown[0];
                    float dy = ev.getY() - swipeDown[1];
                    if (Math.abs(dx) > Ui.dp(MainActivity.this, 36)
                            && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        swiping[0] = true;
                        return true; // claim horizontal swipe
                    }
                }
                return false;
            }
            @Override public boolean onTouchEvent(
                    android.view.MotionEvent ev) {
                if (ev.getActionMasked()
                        == android.view.MotionEvent.ACTION_UP
                        && swiping[0]) {
                    float dx = ev.getX() - swipeDown[0];
                    swiping[0] = false;
                    if (dx < -Ui.dp(MainActivity.this, 48)) {
                        vibrate(12, 70);
                        shiftMonth(1);
                    } else if (dx > Ui.dp(MainActivity.this, 48)) {
                        vibrate(12, 70);
                        shiftMonth(-1);
                    }
                    return true;
                }
                return swiping[0];
            }
        };
        // Let a bouncing cell's 1.08 overshoot draw over its neighbours
        // instead of being clipped at the row/grid bounds.
        gridFrame.setClipChildren(false);
        gridFrame.setClipToPadding(false);
        LinearLayout grid = Ui.column(this);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        Ui.margins(grid, this, 0, 6, 0, 0);
        for (int row = 0; row < 6; row++) {
            LinearLayout rowView = Ui.row(this);
            rowView.setClipChildren(false);
            rowView.setClipToPadding(false);
            rowView.setGravity(Gravity.TOP);
            for (int col = 0; col < 7; col++) {
                final Calendar d = (Calendar) cellDate.clone();
                final String dateStr = Db.fmtDate(d);
                boolean inMonth = d.get(Calendar.MONTH) == monthMonth;
                boolean isToday = dateStr.equals(todayStr);
                boolean isSelected = dateStr.equals(monthSelectedDate);
                String holiday = holidayName(d.get(Calendar.YEAR),
                        d.get(Calendar.MONTH),
                        d.get(Calendar.DAY_OF_MONTH));
                List<Db.Event> dayEvents = byDate.get(dateStr);
                if (dayEvents == null) dayEvents = new ArrayList<>();

                LinearLayout cell = Ui.column(this);
                cell.setElevation(0f);
                int cp = Ui.dpi(this, wide ? 6 : 4);
                cell.setPadding(cp, Ui.dpi(this, 4), cp, Ui.dpi(this, 4));
                if (isSelected) {
                    cell.setBackground(Ui.glassTint(this, 14,
                            Color.rgb(214, 198, 242), Theme.PURPLE_MID));
                } else if (isToday) {
                    cell.setBackground(Ui.glassTint(this, 14,
                            Theme.GLASS_STRONG, Theme.PURPLE_LIGHT));
                }
                if (!inMonth) cell.setAlpha(0.42f);

                LinearLayout dateRow = Ui.row(this);
                TextView dn = Ui.text(this,
                        String.valueOf(d.get(Calendar.DAY_OF_MONTH)),
                        dateSp,
                        isToday ? Color.WHITE
                                : col >= 5 ? Theme.ACCENT_PINK : Theme.INK,
                        isToday || isSelected);
                dn.setGravity(Gravity.CENTER);
                if (isToday) {
                    dn.setBackground(Glass.drawable(this, 10f,
                            Theme.PURPLE_DEEP, true));
                    dn.setPadding(Ui.dpi(this, 8), Ui.dpi(this, 1),
                            Ui.dpi(this, 8), Ui.dpi(this, 1));
                }
                dateRow.addView(dn, Ui.lp(-2, -2));
                if (!holiday.isEmpty()) {
                    TextView hol = Ui.text(this, holiday, holidaySp,
                            Theme.ACCENT_PINK, true);
                    hol.setMaxLines(1);
                    hol.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    hol.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                    Ui.margins(hol, this, 3, 0, 0, 0);
                    dateRow.addView(hol, Ui.lp(0, -2, 1));
                }
                cell.addView(dateRow, Ui.lp(-1, -2));

                for (int i = 0; i < Math.min(maxBars, dayEvents.size()); i++) {
                    Db.Event e = dayEvents.get(i);
                    int[] colors = Theme.COURSE_COLORS[
                            Math.abs((int) e.id) % Theme.COURSE_COLORS.length];
                    TextView bar = Ui.text(this, e.title, barSp, colors[1], true);
                    bar.setMaxLines(1);
                    bar.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    bar.setBackground(Ui.glassTint(this, 6, colors[0],
                            Color.argb(150, Color.red(colors[1]),
                                    Color.green(colors[1]),
                                    Color.blue(colors[1]))));
                    bar.setPadding(Ui.dpi(this, 4), Ui.dpi(this, 1.5f),
                            Ui.dpi(this, 4), Ui.dpi(this, 1.5f));
                    Ui.margins(bar, this, 0, 3, 0, 0);
                    cell.addView(bar, Ui.lp(-1, -2));
                }
                if (dayEvents.size() > maxBars) {
                    TextView more = Ui.text(this,
                            "+" + (dayEvents.size() - maxBars) + " 项",
                            holidaySp, Theme.INK_TERTIARY, true);
                    Ui.margins(more, this, 2, 2, 0, 0);
                    cell.addView(more, Ui.lp(-1, -2));
                }

                // Hint line inside the cell, near its bottom edge.
                final LongPressHintView cellHint =
                        new LongPressHintView(this);
                final boolean[] suppressCellClick = {false};
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (suppressCellClick[0]) {
                            suppressCellClick[0] = false;
                            return;
                        }
                        if (dateStr.equals(monthSelectedDate)) {
                            // Already selected: bounce in place, no
                            // rebuild (no flash, list untouched).
                            bounceMonthCell((View) v.getParent());
                            return;
                        }
                        monthSelectedDate = dateStr;
                        // Tapping a dimmed other-month day also
                        // brings that month into view.
                        monthYear = d.get(Calendar.YEAR);
                        monthMonth = d.get(Calendar.MONTH);
                        // The rebuild replaces this cell; the new
                        // selected cell plays the bounce.
                        monthBounceDate = dateStr;
                        if (monthBox != null) buildMonthContent(monthBox);
                    }
                });
                // True long-press (650ms) like week view/web:
                // hint line grows centre->ends inside the cell,
                // release shrinks it back; a tap never adds.
                attachTrueLongPress(cell, new Runnable() {
                    @Override public void run() {
                        vibrate(22, 110);
                        monthSelectedDate = dateStr;
                        editEvent(null, dateStr);
                    }
                }, suppressCellClick, false, cellHint);
                FrameLayout cellFrame = new FrameLayout(this);
                cellFrame.setClipChildren(false);
                cellFrame.setClipToPadding(false);
                cellFrame.addView(cell,
                        new FrameLayout.LayoutParams(-1, -1));
                FrameLayout.LayoutParams hintLp =
                        new FrameLayout.LayoutParams(-1, Ui.dpi(this, 8));
                hintLp.gravity = Gravity.BOTTOM;
                hintLp.setMargins(Ui.dpi(this, 8), 0,
                        Ui.dpi(this, 8), Ui.dpi(this, 4));
                cellFrame.addView(cellHint, hintLp);
                if (dateStr.equals(monthBounceDate)) {
                    monthBounceDate = "";
                    // Scale is set synchronously inside, before the
                    // first draw, so the cell never flashes at 1.0.
                    bounceMonthCell(cellFrame);
                }
                LinearLayout.LayoutParams cellLp =
                        Ui.lp(0, Ui.dpi(this, cellHDp), 1);
                cellLp.setMargins(Ui.dpi(this, 2), Ui.dpi(this, 2),
                        Ui.dpi(this, 2), Ui.dpi(this, 2));
                rowView.addView(cellFrame, cellLp);
                cellDate.add(Calendar.DAY_OF_YEAR, 1);
            }
            grid.addView(rowView);
        }
        gridFrame.addView(grid, new FrameLayout.LayoutParams(-1, -2));
        box.addView(gridFrame);

        TextView tip = Ui.text(this,
                "点日期看当天日程 · 长按日期添加 · 左右滑切换月份",
                12, Theme.INK_TERTIARY, false);
        tip.setGravity(Gravity.CENTER);
        Ui.margins(tip, this, 0, 10, 0, 0);
        box.addView(tip);

        // --- selected day's event list ---
        box.addView(monthDayList(byDate.get(monthSelectedDate)));
        // A bounce request that matched no cell must not fire on a
        // later unrelated rebuild.
        monthBounceDate = "";
    }

    private TextView monthNavButton(String label,
                                    View.OnClickListener click) {
        TextView t = Ui.text(this, label, 16, Theme.PURPLE, true);
        t.setGravity(Gravity.CENTER);
        t.setElevation(0f);
        t.setBackground(Glass.flatPillButton(this, Theme.GLASS_STRONG));
        t.setPadding(Ui.dpi(this, 16), Ui.dpi(this, 8),
                Ui.dpi(this, 16), Ui.dpi(this, 8));
        Glass.applyPressFeedback(t);
        t.setOnClickListener(click);
        return t;
    }

    /** Event list card for the month view's selected day. */
    private View monthDayList(List<Db.Event> dayEvents) {
        if (dayEvents == null) dayEvents = new ArrayList<>();
        Calendar sel = Calendar.getInstance();
        try {
            sel.set(Integer.parseInt(monthSelectedDate.substring(0, 4)),
                    Integer.parseInt(monthSelectedDate.substring(5, 7)) - 1,
                    Integer.parseInt(monthSelectedDate.substring(8, 10)));
        } catch (Exception ignored) {
        }
        String holiday = holidayName(sel.get(Calendar.YEAR),
                sel.get(Calendar.MONTH), sel.get(Calendar.DAY_OF_MONTH));
        LinearLayout card = card();
        LinearLayout head = Ui.row(this);
        TextView title = Ui.text(this,
                (sel.get(Calendar.MONTH) + 1) + "月"
                        + sel.get(Calendar.DAY_OF_MONTH) + "日 "
                        + WD_NAMES[Db.weekdayOf(sel)],
                17, Theme.INK, true);
        head.addView(title, Ui.lp(-2, -2));
        if (!holiday.isEmpty()) {
            TextView chip = Ui.chip(this, holiday,
                    Color.argb(40, 196, 84, 130), Theme.ACCENT_PINK);
            Ui.margins(chip, this, 10, 0, 0, 0);
            head.addView(chip, Ui.lp(-2, -2));
        }
        View spacer = new View(this);
        head.addView(spacer, Ui.lp(0, 1, 1));
        final String selDate = monthSelectedDate;
        TextView add = Ui.ghostButton(this, "＋ 添加", Theme.PURPLE);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                editEvent(null, selDate);
            }
        });
        head.addView(add, Ui.lp(-2, -2));
        card.addView(head);

        if (dayEvents.isEmpty()) {
            card.addView(emptyHint("这天还没有日程\n长按日期格或点「添加」记一个"));
            return card;
        }
        for (final Db.Event e : dayEvents) {
            int[] colors = Theme.COURSE_COLORS[
                    Math.abs((int) e.id) % Theme.COURSE_COLORS.length];
            LinearLayout row = Ui.row(this);
            row.setElevation(0f);
            row.setBackground(Ui.glassTint(this, 8, colors[0],
                    Color.argb(120, Color.red(colors[1]),
                            Color.green(colors[1]),
                            Color.blue(colors[1]))));
            int rp = Ui.dpi(this, 12);
            row.setPadding(rp, Ui.dpi(this, 10), rp, Ui.dpi(this, 10));
            Ui.margins(row, this, 0, 10, 0, 0);
            String time = e.startMin < 0 ? "全天"
                    : Db.fmtMin(e.startMin)
                            + (e.endMin > e.startMin
                                    ? "\n–" + Db.fmtMin(e.endMin) : "");
            TextView timeView = Ui.text(this, time, 13, colors[1], true);
            timeView.setGravity(Gravity.CENTER);
            row.addView(timeView, Ui.lp(Ui.dpi(this, 58), -2));
            LinearLayout texts = Ui.column(this);
            Ui.margins(texts, this, 10, 0, 0, 0);
            TextView name = Ui.text(this, e.title, 16, Theme.INK, true);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name);
            String meta = "";
            if (!e.place.isEmpty()) meta += e.place;
            if (!e.note.isEmpty()) {
                meta += (meta.isEmpty() ? "" : " · ") + e.note;
            }
            if (!meta.isEmpty()) {
                TextView metaView = Ui.text(this, meta, 13,
                        Theme.INK_SECONDARY, false);
                metaView.setMaxLines(2);
                metaView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(metaView);
            }
            row.addView(texts, Ui.lp(0, -2, 1));
            Glass.applyPressFeedback(row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { editEvent(e); }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    confirmDelete("删除日程",
                            "确定删除「" + e.title + "」吗？",
                            new Runnable() {
                                @Override public void run() {
                                    db.deleteEvent(e.id);
                                    changed();
                                }
                            });
                    return true;
                }
            });
            card.addView(row);
        }
        TextView tip = Ui.text(this, "点日程编辑 · 长按删除", 12,
                Theme.INK_TERTIARY, false);
        tip.setGravity(Gravity.CENTER);
        Ui.margins(tip, this, 0, 12, 0, 0);
        card.addView(tip);
        return card;
    }

    private static int eventEnd(Db.Event e) {
        return e.endMin > e.startMin ? e.endMin : e.startMin + 60;
    }

    // ---------- todos (complete = eliminate + hide, v0.7) ----------
    private void buildTodos(LinearLayout page) {
        int open = db.openTodoCount();
        LinearLayout head = header("待办",
                open == 0 ? "全部完成，太棒了" : "还有 " + open + " 项未完成",
                "＋ 添加", new View.OnClickListener() {
                    @Override public void onClick(View v) { editTodo(null); }
                });
        // keep a handle on the subtitle so counts update in place
        LinearLayout titles = (LinearLayout) head.getChildAt(0);
        todoSubtitle = (TextView) titles.getChildAt(1);
        page.addView(head);
        todoListBox = Ui.column(this);
        page.addView(todoListBox);
        doneBox = Ui.column(this);
        page.addView(doneBox);
        refreshTodoSections();
    }

    private void refreshTodoSections() {
        if (todoListBox == null) return;
        todoListBox.removeAllViews();
        doneBox.removeAllViews();
        int open = db.openTodoCount();
        if (todoSubtitle != null) {
            todoSubtitle.setText(open == 0 ? "全部完成，太棒了"
                    : "还有 " + open + " 项未完成");
        }
        List<Db.Todo> todos = db.todos();
        List<Db.Todo> done = new ArrayList<>();
        boolean anyOpen = false;
        for (Db.Todo t : todos) {
            if (t.done) done.add(t);
            else { anyOpen = true; todoListBox.addView(todoCard(t)); }
        }
        if (!anyOpen) {
            LinearLayout c = card();
            c.addView(emptyHint(todos.isEmpty()
                    ? "没有待办事项\n作业、复习计划都可以记在这里"
                    : "全部完成，太棒了"));
            todoListBox.addView(c);
        }
        if (!done.isEmpty()) {
            TextView toggle = Ui.ghostButton(this,
                    (showDoneTodos ? "▾ " : "▸ ") + "已完成 " + done.size() + " 条",
                    Theme.INK_SECONDARY);
            Ui.margins(toggle, this, 0, 18, 0, 0);
            toggle.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showDoneTodos = !showDoneTodos;
                    refreshTodoSections();
                }
            });
            doneBox.addView(toggle, Ui.lp(-1, -2));
            if (showDoneTodos) {
                for (Db.Todo t : done) doneBox.addView(todoCard(t));
            }
        }
    }

    private View todoCard(final Db.Todo t) {
        final LinearLayout card = card();
        LinearLayout row = Ui.row(this);
        final TextView check = Ui.text(this, t.done ? "✓" : "", 16,
                Color.WHITE, true);
        check.setGravity(Gravity.CENTER);
        check.setBackground(t.done
                ? Ui.circle(this, Theme.ACCENT_GREEN, 0)
                : Ui.circle(this, Theme.GLASS_STRONG,
                        Color.argb(255, 150, 162, 190)));
        int sz = Ui.dpi(this, 30);
        row.addView(check, Ui.lp(sz, sz));

        LinearLayout texts = Ui.column(this);
        Ui.margins(texts, this, 14, 0, 0, 0);
        final TextView title = Ui.text(this, t.title, 16,
                t.done ? Theme.INK_TERTIARY : Theme.INK, false);
        if (t.done) {
            title.setPaintFlags(title.getPaintFlags()
                    | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        }
        texts.addView(title);
        String meta = "";
        if (!t.courseName.isEmpty()) meta += t.courseName + " · ";
        if (!t.dueDate.isEmpty()) {
            meta += "截止 " + t.dueDate;
            if (t.dueMin >= 0) meta += " " + Db.fmtMin(t.dueMin);
        }
        if (!meta.isEmpty()) {
            texts.addView(Ui.text(this, meta, 13, Theme.INK_SECONDARY, false));
        }
        row.addView(texts, Ui.lp(0, -2, 1));
        if (t.priority == 1 && !t.done) {
            row.addView(Ui.chip(this, "重要", Color.argb(46, 124, 92, 181),
                    Theme.PURPLE), Ui.lp(-2, -2));
        }
        card.addView(row);

        check.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (t.done) {
                    // restore from the done section
                    t.done = false;
                    db.saveTodo(t);
                    Widgets.refreshAll(MainActivity.this);
                    refreshTodoSections();
                    return;
                }
                // Complete: check fills, title strikes through, then the
                // card eliminates (spring shrink + fade + slide) and its
                // height collapses so the list closes up. Undo bar shows.
                t.done = true;
                db.saveTodo(t);
                Widgets.refreshAll(MainActivity.this);
                check.setText("✓");
                check.setBackground(Ui.circle(MainActivity.this,
                        Theme.ACCENT_GREEN, 0));
                title.setPaintFlags(title.getPaintFlags()
                        | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                title.setTextColor(Theme.INK_TERTIARY);
                Spring.pop(check);
                eliminateCard(card, t);
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { editTodo(t); }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                confirmDelete("删除待办", "确定删除「" + t.title + "」吗？",
                        new Runnable() {
                            @Override public void run() {
                                db.deleteTodo(t.id);
                                Widgets.refreshAll(MainActivity.this);
                                refreshTodoSections();
                            }
                        });
                return true;
            }
        });
        return card;
    }

    /** Elimination animation, then hide + offer undo. */
    private void eliminateCard(final View card, final Db.Todo t) {
        final int startH = card.getHeight();
        final LinearLayout.LayoutParams lp =
                (LinearLayout.LayoutParams) card.getLayoutParams();
        final int startTop = lp.topMargin;
        android.animation.ValueAnimator anim =
                android.animation.ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(460);
        anim.setStartDelay(240); // let the check pop land first
        anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
        anim.addUpdateListener(new android.animation.ValueAnimator
                .AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(
                    android.animation.ValueAnimator a) {
                float f = (Float) a.getAnimatedValue();
                float shrink = 1f - 0.14f * f;
                card.setScaleX(shrink);
                card.setScaleY(shrink);
                card.setAlpha(1f - f);
                card.setTranslationX(Ui.dpi(MainActivity.this, 56) * f);
                if (f > 0.45f && startH > 0) {
                    float g = (f - 0.45f) / 0.55f;
                    lp.height = Math.max(0, Math.round(startH * (1f - g)));
                    lp.topMargin = Math.round(startTop * (1f - g));
                    card.setLayoutParams(lp);
                }
            }
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                refreshTodoSections(); // card gone, done count updated
                showUndoBar(t);
            }
        });
        anim.start();
    }

    private void showUndoBar(final Db.Todo t) {
        hideUndoBar();
        LinearLayout bar = Ui.row(this);
        bar.setBackground(Glass.drawable(this, Theme.RADIUS_PILL,
                Theme.PURPLE_DEEP, true));
        bar.setPadding(Ui.dpi(this, 20), Ui.dpi(this, 12),
                Ui.dpi(this, 12), Ui.dpi(this, 12));
        bar.setElevation(0f);
        TextView msg = Ui.text(this, "已完成「" + t.title + "」", 14,
                Color.WHITE, false);
        msg.setMaxLines(1);
        msg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(msg, Ui.lp(0, -2, 1));
        TextView undo = Ui.text(this, "撤销", 15,
                Color.rgb(255, 214, 130), true);
        undo.setPadding(Ui.dpi(this, 14), Ui.dpi(this, 6),
                Ui.dpi(this, 14), Ui.dpi(this, 6));
        undo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                t.done = false;
                db.saveTodo(t);
                Widgets.refreshAll(MainActivity.this);
                hideUndoBar();
                if (currentTab == TAB_TODOS) refreshTodoSections();
            }
        });
        bar.addView(undo, Ui.lp(-2, -2));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(Ui.dpi(this, 20), 0, Ui.dpi(this, 20), Ui.dpi(this, 104));
        bar.setLayoutParams(lp);
        undoBar = bar;
        rootView.addView(bar);
        Spring.enter(bar, 0);
        undoHandler.postDelayed(new Runnable() {
            @Override public void run() { hideUndoBar(); }
        }, 4500);
    }

    private void hideUndoBar() {
        undoHandler.removeCallbacksAndMessages(null);
        if (undoBar != null && undoBar.getParent() != null) {
            ((ViewGroup) undoBar.getParent()).removeView(undoBar);
        }
        undoBar = null;
    }

    // ---------- dialogs & forms ----------
    private Dialog glassDialog(View contentView) {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout panel = Ui.column(this);
        panel.setBackground(Glass.drawable(this, 32, Theme.GLASS_STRONG, true));
        int p = Ui.dpi(this, 22);
        panel.setPadding(p, p, p, p);
        panel.addView(contentView);
        scroll.addView(panel);
        d.setContentView(scroll);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.92),
                    Ui.dpi(this, 560)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
        }
        // Spring entrance.
        panel.setAlpha(0f);
        panel.setScaleX(0.92f);
        panel.setScaleY(0.92f);
        panel.post(new Runnable() {
            @Override public void run() {
                Spring.animate(0f, 1f, Theme.SPRING_STIFFNESS, Theme.SPRING_DAMPING,
                        new Spring.Update() {
                            @Override public void onUpdate(float v) {
                                panel.setAlpha(Math.max(0f, Math.min(1f, v)));
                                float s = 0.92f + 0.08f * v;
                                panel.setScaleX(s);
                                panel.setScaleY(s);
                            }
                        });
            }
        });
        return d;
    }

    private EditText field(LinearLayout parent, String label, String value, String hint) {
        TextView lab = Ui.label(this, label);
        Ui.margins(lab, this, 2, 14, 0, 6);
        parent.addView(lab);
        EditText e = new EditText(this);
        e.setTypeface(Fonts.regular(this));
        e.setText(value == null ? "" : value);
        e.setHint(hint);
        e.setTextSize(16);
        e.setTextColor(Theme.INK);
        e.setHintTextColor(Theme.INK_TERTIARY);
        e.setBackground(Glass.drawable(this, Theme.RADIUS_SMALL, Theme.GLASS_SOFT, false));
        e.setPadding(Ui.dpi(this, 14), Ui.dpi(this, 12),
                Ui.dpi(this, 14), Ui.dpi(this, 12));
        e.setSingleLine(true);
        parent.addView(e, Ui.lp(-1, -2));
        return e;
    }

    /**
     * Segmented choice chips inside the form (v1.21(beta), replaces
     * the native Spinner whose dropdown was a system-white box that
     * clashed with the light-purple glass forms — user feedback on
     * the todo priority picker). Selected = purple pill, white
     * text; unselected = pale glass pill, dark text; no shadow,
     * press feedback on every chip. More than four options wrap to
     * two rows so weekday chips fit a 360dp screen with enlarged
     * system font. Returns a one-element holder with the selected
     * index, updated on tap.
     */
    private int[] chipGroup(LinearLayout parent, String label,
                            String[] items, int selected) {
        TextView lab = Ui.label(this, label);
        Ui.margins(lab, this, 2, 14, 0, 6);
        parent.addView(lab);
        final int[] holder = {
                Math.max(0, Math.min(items.length - 1, selected))};
        final TextView[] chips = new TextView[items.length];
        int perRow = items.length <= 4 ? items.length
                : (items.length + 1) / 2;
        LinearLayout row = null;
        for (int i = 0; i < items.length; i++) {
            if (i % perRow == 0) {
                row = Ui.row(this);
                if (i > 0) Ui.margins(row, this, 0, 8, 0, 0);
                parent.addView(row, Ui.lp(-1, -2));
            }
            final int idx = i;
            TextView chip = Ui.text(this, items[i], 15, Theme.INK, true);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(Ui.dpi(this, 6), Ui.dpi(this, 10),
                    Ui.dpi(this, 6), Ui.dpi(this, 10));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    holder[0] = idx;
                    paintChips(chips, holder[0]);
                }
            });
            chips[i] = chip;
            LinearLayout.LayoutParams lp = Ui.lp(0, -2, 1);
            if (i % perRow > 0) lp.leftMargin = Ui.dpi(this, 8);
            row.addView(chip, lp);
        }
        paintChips(chips, holder[0]);
        return holder;
    }

    private void paintChips(TextView[] chips, int selected) {
        for (int i = 0; i < chips.length; i++) {
            boolean on = i == selected;
            chips[i].setBackground(Glass.drawable(this,
                    Theme.RADIUS_PILL,
                    on ? Theme.PURPLE : Theme.GLASS_SOFT, on));
            chips[i].setTextColor(on ? Color.WHITE : Theme.INK);
            chips[i].setElevation(0f);
            // Re-attach press feedback to the fresh background.
            Glass.applyPressFeedback(chips[i]);
        }
    }

    /** Tappable time field: wheel picker with direct-input mode. */
    private TextView timeField(LinearLayout parent, String label,
                               final int[] holder, final boolean allowClear) {
        TextView lab = Ui.label(this, label);
        Ui.margins(lab, this, 2, 14, 0, 6);
        parent.addView(lab);
        final TextView t = Ui.text(this, holder[0] >= 0 ? Db.fmtMin(holder[0]) : "未设置",
                16, Theme.INK, false);
        t.setBackground(Glass.drawable(this, Theme.RADIUS_SMALL,
                Theme.GLASS_SOFT, false));
        t.setPadding(Ui.dpi(this, 14), Ui.dpi(this, 12),
                Ui.dpi(this, 14), Ui.dpi(this, 12));
        Glass.applyPressFeedback(t);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int init = holder[0] >= 0 ? holder[0] : 8 * 60;
                TimeWheel.show(MainActivity.this, label, init, allowClear,
                        new TimeWheel.Callback() {
                            @Override public void onTime(int minutes) {
                                holder[0] = minutes;
                                t.setText(minutes >= 0
                                        ? Db.fmtMin(minutes) : "未设置");
                            }
                        });
            }
        });
        parent.addView(t, Ui.lp(-1, -2));
        return t;
    }

    private TextView dateField(LinearLayout parent, String label, final String[] holder) {
        TextView lab = Ui.label(this, label);
        Ui.margins(lab, this, 2, 14, 0, 6);
        parent.addView(lab);
        final TextView t = Ui.text(this,
                holder[0] == null || holder[0].isEmpty() ? "未设置" : holder[0],
                16, Theme.INK, false);
        t.setBackground(Glass.drawable(this, Theme.RADIUS_SMALL, Theme.GLASS_SOFT, false));
        t.setPadding(Ui.dpi(this, 14), Ui.dpi(this, 12),
                Ui.dpi(this, 14), Ui.dpi(this, 12));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Calendar cal = Calendar.getInstance();
                if (holder[0] != null && holder[0].length() == 10) {
                    cal.set(Integer.parseInt(holder[0].substring(0, 4)),
                            Integer.parseInt(holder[0].substring(5, 7)) - 1,
                            Integer.parseInt(holder[0].substring(8, 10)));
                }
                new DatePickerDialog(MainActivity.this,
                        new DatePickerDialog.OnDateSetListener() {
                            @Override public void onDateSet(android.widget.DatePicker view,
                                                            int y, int m, int d) {
                                holder[0] = String.format("%04d-%02d-%02d", y, m + 1, d);
                                t.setText(holder[0]);
                            }
                        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                        cal.get(Calendar.DAY_OF_MONTH)).show();
            }
        });
        parent.addView(t, Ui.lp(-1, -2));
        return t;
    }

    private void formButtons(LinearLayout parent, final Dialog dialog,
                             String saveLabel, final Runnable onSave,
                             final Runnable onDelete) {
        formButtons(parent, dialog, saveLabel, onSave, onDelete, "取消");
    }

    private void formButtons(LinearLayout parent, final Dialog dialog,
                             String saveLabel, final Runnable onSave,
                             final Runnable onDelete, String cancelLabel) {
        LinearLayout row = Ui.row(this);
        Ui.margins(row, this, 0, 22, 0, 0);
        if (onDelete != null) {
            TextView del = Ui.ghostButton(this, "删除", Theme.DANGER);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    onDelete.run();
                }
            });
            row.addView(del, Ui.lp(-2, -2));
            View spacer = new View(this);
            row.addView(spacer, Ui.lp(0, 1, 1));
        } else {
            TextView cancel = Ui.ghostButton(this, cancelLabel, Theme.INK_SECONDARY);
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { dialog.dismiss(); }
            });
            row.addView(cancel, Ui.lp(-2, -2));
            View spacer = new View(this);
            row.addView(spacer, Ui.lp(0, 1, 1));
        }
        TextView save = Ui.primaryButton(this, saveLabel);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (onSave != null) onSave.run();
            }
        });
        row.addView(save, Ui.lp(-2, -2));
        parent.addView(row);
    }

    private void confirmDelete(String title, String message, final Runnable onConfirm) {
        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, title, 20, Theme.INK, true));
        TextView msg = Ui.text(this, message, 15, Theme.INK_SECONDARY, false);
        Ui.margins(msg, this, 0, 8, 0, 0);
        box.addView(msg);
        final Dialog d = glassDialog(box);
        formButtons(box, d, "删除", new Runnable() {
            @Override public void run() {
                d.dismiss();
                onConfirm.run();
            }
        }, null);
        d.show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- course form ----------
    /** onSavedOverride: when non-null, receives the edited course instead of DB save. */
    private void editCourse(Db.Course existing,
                            final java.util.function.Consumer<Db.Course> onSavedOverride) {
        final Db.Course c = existing == null ? new Db.Course() : existing;
        if (existing == null) {
            c.weekday = Db.weekdayOf(Calendar.getInstance());
            c.startMin = 8 * 60;
            c.endMin = 9 * 60 + 40;
            c.colorIndex = db.courses().size() % Theme.COURSE_COLORS.length;
        }
        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, existing == null ? "添加课程" : "编辑课程",
                22, Theme.INK, true));
        final EditText name = field(box, "课程名称", c.name, "如：高等数学");
        final int[] wd = chipGroup(box, "星期",
                new String[]{"周一", "周二", "周三", "周四", "周五", "周六", "周日"},
                c.weekday - 1);
        final int[] start = {c.startMin};
        final int[] end = {c.endMin};
        timeField(box, "开始时间", start, false);
        timeField(box, "结束时间", end, false);
        final EditText room = field(box, "教室", c.room, "如：教学一楼 201");
        final EditText teacher = field(box, "教师", c.teacher, "选填");
        final EditText weeks = field(box, "周次备注", c.weeks, "如：1-16周 / 单周");

        final Dialog d = glassDialog(box);
        Runnable delete = null;
        if (existing != null && existing.id > 0 && onSavedOverride == null) {
            delete = new Runnable() {
                @Override public void run() {
                    db.deleteCourse(c.id);
                    changed();
                }
            };
        }
        formButtons(box, d, "保存", new Runnable() {
            @Override public void run() {
                String n = name.getText().toString().trim();
                if (n.isEmpty()) { toast("请填写课程名称"); return; }
                if (end[0] <= start[0]) { toast("结束时间要晚于开始时间"); return; }
                c.name = n;
                c.weekday = wd[0] + 1;
                c.startMin = start[0];
                c.endMin = end[0];
                c.room = room.getText().toString().trim();
                c.teacher = teacher.getText().toString().trim();
                c.weeks = weeks.getText().toString().trim();
                c.sample = false;
                d.dismiss();
                if (onSavedOverride != null) {
                    onSavedOverride.accept(c);
                } else {
                    db.saveCourse(c);
                    changed();
                }
            }
        }, delete);
        d.show();
    }

    // ---------- event form ----------
    private void editEvent(Db.Event existing) { editEvent(existing, null); }

    private void editEvent(Db.Event existing, String presetDate) {
        editEvent(existing, presetDate, -1);
    }

    private void editEvent(Db.Event existing, String presetDate,
                           int presetStartMin) {
        final Db.Event e = existing == null ? new Db.Event() : existing;
        if (existing == null) {
            e.date = presetDate != null && !presetDate.isEmpty()
                    ? presetDate : Db.fmtDate(Calendar.getInstance());
            e.startMin = presetStartMin >= 0 ? presetStartMin : 19 * 60;
            e.endMin = Math.min(e.startMin + 60, 23 * 60 + 59);
        }
        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, existing == null ? "添加日程" : "编辑日程",
                22, Theme.INK, true));
        final EditText title = field(box, "标题", e.title, "如：期中考试");
        final String[] date = {e.date};
        dateField(box, "日期", date);
        final int[] start = {e.startMin};
        final int[] end = {e.endMin};
        timeField(box, "开始时间", start, true);
        timeField(box, "结束时间", end, true);
        final EditText place = field(box, "地点", e.place, "选填");
        final EditText note = field(box, "备注", e.note, "选填");

        final Dialog d = glassDialog(box);
        Runnable delete = null;
        if (existing != null && existing.id > 0) {
            delete = new Runnable() {
                @Override public void run() {
                    db.deleteEvent(e.id);
                    changed();
                }
            };
        }
        formButtons(box, d, "保存", new Runnable() {
            @Override public void run() {
                String t = title.getText().toString().trim();
                if (t.isEmpty()) { toast("请填写标题"); return; }
                if (date[0] == null || date[0].isEmpty()) { toast("请选择日期"); return; }
                if (start[0] >= 0 && end[0] >= 0 && end[0] <= start[0]) {
                    toast("结束时间要晚于开始时间");
                    return;
                }
                e.title = t;
                e.date = date[0];
                e.startMin = start[0];
                e.endMin = end[0];
                e.place = place.getText().toString().trim();
                e.note = note.getText().toString().trim();
                e.sample = false;
                db.saveEvent(e);
                d.dismiss();
                changed();
            }
        }, delete);
        d.show();
    }

    // ---------- todo form ----------
    private void editTodo(Db.Todo existing) {
        final Db.Todo t = existing == null ? new Db.Todo() : existing;
        if (existing == null) {
            t.dueDate = Db.fmtDate(Calendar.getInstance());
            t.dueMin = 23 * 60;
        }
        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, existing == null ? "添加待办" : "编辑待办",
                22, Theme.INK, true));
        final EditText title = field(box, "内容", t.title, "如：完成高数作业");
        final EditText course = field(box, "关联课程", t.courseName, "选填，如：高等数学");
        final String[] due = {t.dueDate};
        dateField(box, "截止日期", due);
        final int[] dueMin = {t.dueMin};
        timeField(box, "截止时间", dueMin, true);
        final int[] pri = chipGroup(box, "优先级",
                new String[]{"普通", "重要"}, t.priority);

        final Dialog d = glassDialog(box);
        Runnable delete = null;
        if (existing != null && existing.id > 0) {
            delete = new Runnable() {
                @Override public void run() {
                    db.deleteTodo(t.id);
                    changed();
                }
            };
        }
        formButtons(box, d, "保存", new Runnable() {
            @Override public void run() {
                String s = title.getText().toString().trim();
                if (s.isEmpty()) { toast("请填写待办内容"); return; }
                t.title = s;
                t.courseName = course.getText().toString().trim();
                t.dueDate = due[0] == null ? "" : due[0];
                t.dueMin = dueMin[0];
                t.priority = pri[0];
                t.sample = false;
                db.saveTodo(t);
                d.dismiss();
                changed();
            }
        }, delete);
        d.show();
    }

// ---------- settings ----------
    // Deliberately minimal (v0.4): version, data clearing, and the
    // add-a-widget tutorial with one-tap pin buttons. Nothing else.

    private void buildSettings(LinearLayout page) {
        page.addView(header("设置", "Nylon Ease", null, null));

        // Version
        LinearLayout ver = card();
        int verPad = Ui.dpi(this, 14);
        ver.setPadding(verPad, verPad, verPad, verPad);
        LinearLayout verRow = Ui.row(this);
        ImageView petIcon = new ImageView(this);
        petIcon.setImageResource(R.drawable.nylon_pet_idle);
        petIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        verRow.addView(petIcon, Ui.lp(Ui.dpi(this, 48), Ui.dpi(this, 48)));
        LinearLayout verTexts = Ui.column(this);
        // v0.8: generous breathing room between Nylon and the wordmark.
        Ui.margins(verTexts, this, 16, 0, 0, 0);
        // Brand + version on one line (user), website below.
        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(Ui.brand(this, "Nylon Ease", 19,
                Theme.PURPLE_DEEP));
        TextView verSub = Ui.text(this,
                "版本 " + Updater.currentVersionName(this),
                13, Theme.INK_SECONDARY, false);
        verSub.setSingleLine(true);
        Ui.margins(verSub, this, 10, 0, 0, 0);
        titleRow.addView(verSub);
        verTexts.addView(titleRow);
        final String webUrl = "https://nylon-ease-web.stansteria.workers.dev";
        TextView webLink = Ui.text(this, webUrl, 13,
                Theme.PURPLE, false);
        webLink.setSingleLine(true);
        webLink.setEllipsize(android.text.TextUtils
                .TruncateAt.END);
        webLink.setPaintFlags(webLink.getPaintFlags()
                | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        Ui.margins(webLink, this, 0, 4, 0, 0);
        webLink.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(webUrl)));
                } catch (Exception e) {
                    toast("打不开浏览器，长按可复制链接");
                }
            }
        });
        webLink.setOnLongClickListener(
                new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager)
                                        getSystemService(
                                                CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content
                                    .ClipData.newPlainText(
                                            "Nylon Ease", webUrl));
                            toast("链接已复制");
                        }
                        return true;
                    }
                });
        verTexts.addView(webLink);
        verRow.addView(verTexts, Ui.lp(0, -2, 1));
        ver.addView(verRow);
        page.addView(ver);


        // Add-a-widget tutorial + one-tap pin
        TextView secW = Ui.label(this, "添加桌面小组件");
        Ui.margins(secW, this, 4, 16, 0, 0);
        page.addView(secW);
        LinearLayout widgetCard = card();
        widgetCard.addView(Ui.text(this,
                "点按钮直接添加到桌面：",
                14, Theme.INK_SECONDARY, false));
        String[][] pinTargets = {
                {"待办", "Widgets$TodoWidget"},
                {"我的课程表", "Widgets$TimetableWidget"},
                {"日程", "Widgets$ScheduleWidget"},
                {"今日安排", "Widgets$TodayWidget"},
                {"下一节课", "Widgets$NextWidget"},
        };
        // Two compact columns instead of five full-width rows.
        for (int i = 0; i < pinTargets.length; i += 2) {
            LinearLayout row = Ui.row(this);
            Ui.margins(row, this, 0, 10, 0, 0);
            for (int j = i; j < Math.min(i + 2, pinTargets.length); j++) {
                final String[] target = pinTargets[j];
                TextView btn = Ui.ghostButton(this,
                        "添加「" + target[0] + "」", Theme.PURPLE);
                btn.setTextSize(14);
                btn.setPadding(Ui.dpi(this, 8), Ui.dpi(this, 8),
                        Ui.dpi(this, 8), Ui.dpi(this, 8));
                btn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pinWidget(target[1], "添加「" + target[0] + "」小组件");
                    }
                });
                LinearLayout.LayoutParams blp = Ui.lp(0, -2, 1);
                if (j > i) blp.leftMargin = Ui.dpi(this, 10);
                row.addView(btn, blp);
            }
            if (i + 1 >= pinTargets.length) {
                row.addView(new View(this), Ui.lp(0, 1, 1));
            }
            widgetCard.addView(row, Ui.lp(-1, -2));
        }
        TextView manual = Ui.text(this,
                "按钮没反应时：长按桌面空白处 → 小组件 → "
                        + "找到 Nylon Ease → 长按拖到桌面。",
                13, Theme.INK_SECONDARY, false);
        Ui.margins(manual, this, 0, 12, 0, 0);
        widgetCard.addView(manual);
        page.addView(widgetCard);

        // Check for updates (GitHub Releases, v0.9)
        TextView secU = Ui.label(this, "更新");
        Ui.margins(secU, this, 4, 16, 0, 0);
        page.addView(secU);
        LinearLayout updateCard = card();
        updateCard.addView(Ui.text(this,
                "当前版本 " + Updater.currentVersionName(this)
                        + "。点下面按钮自动检测 GitHub 上有没有"
                        + "新版本，有的话下载后自动打开安装。",
                14, Theme.INK_SECONDARY, false));
        final TextView checkBtn = Ui.ghostButton(this, "检查更新",
                Theme.PURPLE);
        Ui.margins(checkBtn, this, 0, 16, 0, 0);
        checkBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                checkForUpdate(checkBtn);
            }
        });
        updateCard.addView(checkBtn, Ui.lp(-1, -2));
        page.addView(updateCard);

        // Data clearing
        TextView secD = Ui.label(this, "数据");
        Ui.margins(secD, this, 4, 16, 0, 0);
        page.addView(secD);
        LinearLayout data = card();
        if (db.hasSampleData()) {
            TextView clearSample = Ui.ghostButton(this, "清空示例数据", Theme.PURPLE);
            clearSample.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    db.clearSampleData();
                    toast("示例数据已清空");
                    changed();
                }
            });
            data.addView(clearSample, Ui.lp(-1, -2));
        }
        TextView clearAll = Ui.ghostButton(this, "清空全部数据", Theme.DANGER);
        if (db.hasSampleData()) Ui.margins(clearAll, this, 0, 20, 0, 0);
        clearAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                confirmDelete("清空全部数据",
                        "课程、日程、待办都会被删除，且无法恢复。确定吗？",
                        new Runnable() {
                            @Override public void run() {
                                db.clearAllData();
                                toast("已清空全部数据");
                                changed();
                            }
                        });
            }
        });
        data.addView(clearAll, Ui.lp(-1, -2));
        page.addView(data);

        // About the author (v0.9)
        TextView secA = Ui.label(this, "作者");
        Ui.margins(secA, this, 4, 16, 0, 0);
        page.addView(secA);
        LinearLayout authorCard = card();
        LinearLayout authorRow = Ui.row(this);
        ImageView authorPet = new ImageView(this);
        authorPet.setImageResource(R.drawable.nylon_pet_laptop);
        authorPet.setScaleType(ImageView.ScaleType.FIT_CENTER);
        authorRow.addView(authorPet,
                Ui.lp(Ui.dpi(this, 72), Ui.dpi(this, 72)));
        LinearLayout authorTexts = Ui.column(this);
        Ui.margins(authorTexts, this, 18, 0, 0, 0);
        authorTexts.addView(Ui.text(this, "光光", 20, Theme.INK, true));
        TextView intro = Ui.text(this,
                "尼龙的铲屎官，白天写代码，晚上被DDL追着杀，通宵做优化。",
                14, Theme.INK_SECONDARY, false);
        Ui.margins(intro, this, 0, 6, 0, 0);
        authorTexts.addView(intro);
        TextView contactHint = Ui.text(this,
                "点我看联系方式 ›", 13, Theme.PURPLE, true);
        Ui.margins(contactHint, this, 0, 8, 0, 0);
        authorTexts.addView(contactHint);
        authorRow.addView(authorTexts, Ui.lp(0, -2, 1));
        authorCard.addView(authorRow);
        // Tapping 光光 opens the contact submenu (v0.10).
        authorRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                vibrate(16, 90);
                showAuthorContacts();
            }
        });
        TextView githubBtn = Ui.ghostButton(this,
                "去 GitHub 看看 · github.com/Stansteria", Theme.PURPLE);
        Ui.margins(githubBtn, this, 0, 18, 0, 0);
        githubBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/Stansteria")));
                } catch (Exception e) {
                    toast("没有可用的浏览器");
                }
            }
        });
        authorCard.addView(githubBtn, Ui.lp(-1, -2));
        page.addView(authorCard);
    }

    /** Author contact submenu: Xiaohongshu + Gmail (v0.10). */
    private void showAuthorContacts() {
        LinearLayout box = Ui.column(this);
        LinearLayout head = Ui.row(this);
        ImageView pet = new ImageView(this);
        pet.setImageResource(R.drawable.nylon_pet_wave);
        pet.setScaleType(ImageView.ScaleType.FIT_CENTER);
        head.addView(pet, Ui.lp(Ui.dpi(this, 54), Ui.dpi(this, 54)));
        TextView title = Ui.text(this, "光光的联系方式", 20,
                Theme.INK, true);
        Ui.margins(title, this, 14, 0, 0, 0);
        head.addView(title, Ui.lp(0, -2, 1));
        box.addView(head);

        final Dialog[] ref = new Dialog[1];
        TextView xhs = Ui.ghostButton(this,
                "小红书 · 95624887333", Theme.PURPLE);
        Ui.margins(xhs, this, 0, 20, 0, 0);
        xhs.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (ref[0] != null) ref[0].dismiss();
                openXiaohongshu();
            }
        });
        box.addView(xhs, Ui.lp(-1, -2));
        TextView xhsHint = Ui.text(this,
                "点上面跳转小红书找我（按小红书号搜索）",
                12, Theme.INK_TERTIARY, false);
        Ui.margins(xhsHint, this, 4, 8, 0, 0);
        box.addView(xhsHint);

        TextView mail = Ui.ghostButton(this,
                "Gmail · stansteria@gmail.com", Theme.PURPLE);
        Ui.margins(mail, this, 0, 16, 0, 0);
        mail.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (ref[0] != null) ref[0].dismiss();
                try {
                    startActivity(new Intent(Intent.ACTION_SENDTO,
                            Uri.parse("mailto:stansteria@gmail.com")));
                } catch (Exception e) {
                    copyText("stansteria@gmail.com");
                    toast("没有邮件应用，邮箱已复制");
                }
            }
        });
        box.addView(mail, Ui.lp(-1, -2));
        TextView mailHint = Ui.text(this,
                "点上面发邮件给我", 12, Theme.INK_TERTIARY, false);
        Ui.margins(mailHint, this, 4, 8, 0, 0);
        box.addView(mailHint);

        Dialog d = glassDialog(box);
        ref[0] = d;
        d.show();
    }

    private void copyText(String text) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData
                        .newPlainText("Nylon Ease", text));
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Open the author's Xiaohongshu. A 小红书号 is not the internal
     * userId a profile deep link needs, so the best available route
     * is the app's search deep link for the number; fall back to
     * launching the app, then the web search, copying the number so
     * it can be pasted either way.
     */
    private void openXiaohongshu() {
        copyText("95624887333");
        String[] deepLinks = {
            "xhsdiscover://search/result?keyword=95624887333",
            "xhsdiscover://search/result?keyword=%E5%85%89%E5%85%89",
        };
        for (String link : deepLinks) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
                i.setPackage("com.xingin.xhs");
                startActivity(i);
                toast("小红书号已复制：95624887333");
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            Intent launch = getPackageManager()
                    .getLaunchIntentForPackage("com.xingin.xhs");
            if (launch != null) {
                startActivity(launch);
                toast("小红书号已复制，粘贴搜索：95624887333");
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://www.xiaohongshu.com/search_result"
                            + "?keyword=95624887333")));
        } catch (Exception e) {
            toast("小红书号已复制：95624887333");
        }
    }

    /**
     * Automatic update push (v1.21): on launch / return to
     * foreground, check GitHub Releases (atom channel, formal
     * releases only — beta tags never prompt) at most once per
     * calendar day. Silent when up to date or offline; a newer
     * formal version pops the update dialog. The day is marked
     * before the request so a failed check does not retry on
     * every resume. Delayed a few seconds so the dialog lands
     * after the opening splash instead of on top of it.
     */
    private void maybeAutoCheckUpdate() {
        final android.content.SharedPreferences prefs =
                getSharedPreferences("update", MODE_PRIVATE);
        final String today = Db.fmtDate(Calendar.getInstance());
        if (today.equals(prefs.getString("last_auto_check_day", ""))) {
            return;
        }
        prefs.edit().putString("last_auto_check_day", today).apply();
        overlayHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                Updater.checkGithub(MainActivity.this,
                        new Updater.CheckCallback() {
                    @Override public void onResult(
                            Updater.UpdateInfo info, boolean hasUpdate) {
                        if (!hasUpdate || isFinishing() || isDestroyed()) {
                            return;
                        }
                        showUpdateDialog(info, null);
                    }

                    @Override public void onError(String message) {
                        // Silent: auto check never nags about network.
                    }
                });
            }
        }, 2500);
    }

    /** Shared "发现新版本" dialog for manual + automatic checks.
     *  btn is the settings button to report download progress on,
     *  or null for the automatic prompt (toast progress). */
    private void showUpdateDialog(final Updater.UpdateInfo info,
                                  final TextView btn) {
        if (updateDialogOpen || isFinishing() || isDestroyed()) return;
        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, "发现新版本 " + info.versionName,
                20, Theme.INK, true));
        if (info.notes != null && !info.notes.trim().isEmpty()) {
            TextView notes = Ui.text(this, info.notes.trim(), 14,
                    Theme.INK_SECONDARY, false);
            notes.setMaxLines(8);
            Ui.margins(notes, this, 0, 10, 0, 0);
            box.addView(notes);
        }
        final Dialog d = glassDialog(box);
        updateDialogOpen = true;
        d.setOnDismissListener(
                new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(
                    android.content.DialogInterface dialog) {
                updateDialogOpen = false;
            }
        });
        formButtons(box, d, "立即更新", new Runnable() {
            @Override public void run() {
                d.dismiss();
                downloadUpdate(btn, info);
            }
        }, null, "稍后");
        d.show();
    }

    /** Settings "检查更新": query GitHub Releases, download and
     *  hand to the system installer when a newer version exists. */
    private void checkForUpdate(final TextView btn) {
        btn.setText("正在检查…");
        btn.setEnabled(false);
        Updater.checkGithub(this, new Updater.CheckCallback() {
            @Override public void onResult(final Updater.UpdateInfo info,
                                           boolean hasUpdate) {
                btn.setText("检查更新");
                btn.setEnabled(true);
                if (!hasUpdate) {
                    toast("已经是最新版本（"
                            + Updater.currentVersionName(MainActivity.this)
                            + "）");
                    return;
                }
                showUpdateDialog(info, btn);
            }

            @Override public void onError(String message) {
                btn.setText("检查更新");
                btn.setEnabled(true);
                toast(message);
            }
        });
    }

    private void downloadUpdate(final TextView btn,
                                Updater.UpdateInfo info) {
        if (btn != null) {
            btn.setEnabled(false);
            btn.setText("正在下载更新…");
        } else {
            toast("正在下载更新…");
        }
        Updater.download(this, info.apkUrl, new Updater.Progress() {
            @Override public void onProgress(int percent) {
                if (btn == null) return;
                btn.setText(percent >= 0
                        ? "正在下载更新… " + percent + "%"
                        : "正在下载更新…");
            }

            @Override public void onDone(java.io.File apk) {
                if (btn != null) {
                    btn.setText("检查更新");
                    btn.setEnabled(true);
                }
                toast("下载完成，正在打开安装");
                Updater.installApk(MainActivity.this, apk);
            }

            @Override public void onError(String message) {
                if (btn != null) {
                    btn.setText("检查更新");
                    btn.setEnabled(true);
                }
                toast("下载失败：" + message);
            }
        });
    }

    /** Ask the launcher to pin a widget (AppWidgetManager, API 26+). */
    private void pinWidget(String providerClass, String label) {
        try {
            android.appwidget.AppWidgetManager mgr =
                    android.appwidget.AppWidgetManager.getInstance(this);
            if (!mgr.isRequestPinAppWidgetSupported()) {
                toast("当前桌面不支持一键添加，请按下面的步骤手动添加");
                return;
            }
            android.content.ComponentName provider =
                    new android.content.ComponentName(this,
                            "com.lzg.studentschedule." + providerClass);
            boolean ok = mgr.requestPinAppWidget(provider, null, null);
            toast(ok ? "已请求添加，请在桌面上确认位置"
                    : "当前桌面不支持一键添加，请按下面的步骤手动添加");
        } catch (Exception e) {
            toast("添加失败，请按下面的步骤手动添加");
        }
    }

    // ---------- image import ----------
    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(i, REQ_PICK_IMAGE);
        } catch (Exception e) {
            toast("没有可用的图片选择器");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_IMAGE || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        LinearLayout loading = Ui.column(this);
        loading.addView(Ui.text(this, "正在识别课表…", 20, Theme.INK, true));
        final TextView hint = Ui.text(this,
                "在手机本地识别，图片不会上传。请稍等。",
                14, Theme.INK_SECONDARY, false);
        Ui.margins(hint, this, 0, 8, 0, 0);
        loading.addView(hint);
        final Dialog loadingDialog = glassDialog(loading);
        loadingDialog.setCancelable(false);
        loadingDialog.show();

        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap bitmap = null;
                String error = null;
                try {
                    bitmap = decodeScaled(uri, 2200);
                    if (bitmap == null) error = "图片读取失败，请换一张图片";
                } catch (Exception e) {
                    error = "图片读取失败：" + e.getMessage();
                }
                final Bitmap bmp = bitmap;
                final String err = error;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (err != null) {
                            loadingDialog.dismiss();
                            toast(err);
                            return;
                        }
                        Ocr.recognizeTimetable(bmp, new Ocr.Callback() {
                            @Override public void onProgress(String message) {
                                hint.setText(message
                                        + "\n在手机本地识别，图片不会上传。");
                            }

                            @Override public void onResult(
                                    List<TimetableParser.Candidate> candidates,
                                    String raw, int blockCount) {
                                loadingDialog.dismiss();
                                showImportPreview(candidates, raw, blockCount);
                            }

                            @Override public void onError(String message) {
                                loadingDialog.dismiss();
                                toast("识别失败：" + message);
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private Bitmap decodeScaled(Uri uri, int maxDim) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = getContentResolver().openInputStream(uri);
        BitmapFactory.decodeStream(in, null, bounds);
        if (in != null) in.close();
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        in = getContentResolver().openInputStream(uri);
        Bitmap bmp = BitmapFactory.decodeStream(in, null, opts);
        if (in != null) in.close();
        return bmp;
    }

    private void showImportPreview(final List<TimetableParser.Candidate> candidates,
                                   final String rawText, final int blockCount) {
        LinearLayout box = Ui.column(this);
        box.addView(Ui.text(this, "识别结果", 22, Theme.INK, true));
        boolean allLow = !candidates.isEmpty();
        for (TimetableParser.Candidate cand : candidates) {
            if (cand.confidence >= 50) allLow = false;
        }
        TextView sub = Ui.text(this, candidates.isEmpty()
                ? "没有识别出课程。可以查看识别原文核对，换一张更清晰、"
                        + "包含星期和时间的课表截图再试，或手动添加。"
                : "共识别出 " + candidates.size() + " 门课程"
                        + (blockCount > 0
                                ? "（定位到 " + blockCount + " 个课程色块）" : "")
                        + "，已按星期和时间排序。勾选要导入的，"
                        + "点任意一门可修改；标「待确认」的请重点核对。"
                        + (allLow
                                ? "这批识别把握都偏低，已默认不勾选，"
                                        + "请核对后手动勾选。"
                                : ""),
                14, Theme.INK_SECONDARY, false);
        Ui.margins(sub, this, 0, 8, 0, 0);
        box.addView(sub);

        final int[] importMode = chipGroup(box, "导入方式",
                new String[]{"替换旧课表", "追加导入"}, 0);
        TextView modeHint = Ui.text(this,
                "替换：删掉之前导入的课，手动添加的保留；"
                        + "追加：不删旧课，直接加进去。",
                13, Theme.INK_SECONDARY, false);
        Ui.margins(modeHint, this, 2, 8, 0, 0);
        box.addView(modeHint);

        final List<CheckBox> checks = new ArrayList<>();
        final List<Db.Course> courses = new ArrayList<>();
        final LinearLayout rowsBox = Ui.column(this);
        box.addView(rowsBox, Ui.lp(-1, -2));
        for (int i = 0; i < candidates.size(); i++) {
            TimetableParser.Candidate cand = candidates.get(i);
            Db.Course c = new Db.Course();
            c.name = cand.name;
            c.weekday = cand.weekday;
            c.startMin = cand.startMin;
            c.endMin = cand.endMin;
            c.room = cand.room;
            c.teacher = cand.teacher;
            c.weeks = cand.weeks;
            c.imported = true;
            c.colorIndex = i % Theme.COURSE_COLORS.length;
            // Low-confidence candidates stay unchecked, even when
            // every candidate is low: never auto-select a batch the
            // recognizer itself distrusts into a replacing import.
            addImportCandidateRow(rowsBox, courses, checks, c,
                    cand.confidence >= 50, candidateWarning(cand));
        }

        final TextView rawView = Ui.text(this, rawText == null ? "" : rawText,
                12, Theme.INK_SECONDARY, false);
        rawView.setVisibility(View.GONE);
        rawView.setBackground(Ui.glass(this, Theme.RADIUS_SMALL,
                Theme.GLASS_SOFT));
        rawView.setPadding(Ui.dpi(this, 12), Ui.dpi(this, 10),
                Ui.dpi(this, 12), Ui.dpi(this, 10));
        Ui.margins(rawView, this, 0, 12, 0, 0);

        TextView manualBtn = Ui.ghostButton(this, "手动添加一门课程", Theme.ACCENT);
        Ui.margins(manualBtn, this, 0, 16, 0, 0);
        manualBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Keep the preview (and every edit/check in it) alive:
                // the补录 course joins the candidate list and is
                // imported together with the rest.
                editCourse(null,
                        new java.util.function.Consumer<Db.Course>() {
                            @Override public void accept(Db.Course added) {
                                added.imported = true;
                                added.colorIndex = courses.size()
                                        % Theme.COURSE_COLORS.length;
                                addImportCandidateRow(rowsBox, courses,
                                        checks, added, true,
                                        "\n手动补录");
                                toast("已加入候选列表，导入时一起导入");
                            }
                        });
            }
        });
        box.addView(manualBtn, Ui.lp(-1, -2));

        TextView toggleRaw = Ui.ghostButton(this, "查看识别原文", Theme.INK_SECONDARY);
        Ui.margins(toggleRaw, this, 0, 16, 0, 0);
        toggleRaw.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                rawView.setVisibility(rawView.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
            }
        });
        box.addView(toggleRaw, Ui.lp(-1, -2));
        box.addView(rawView, Ui.lp(-1, -2));

        final Dialog d = glassDialog(box);
        formButtons(box, d, "导入所选课程",
                new Runnable() {
                    @Override public void run() {
                        List<Db.Course> selected = new ArrayList<>();
                        for (int i = 0; i < courses.size(); i++) {
                            if (checks.get(i).isChecked()) {
                                selected.add(courses.get(i));
                            }
                        }
                        if (selected.isEmpty()) {
                            toast("没有勾选课程，旧课表未改动");
                            return; // keep preview open
                        }
                        boolean append = importMode[0] == 1;
                        try {
                            // One transaction either way: replace
                            // inserts first and deletes old imported
                            // rows only on success; append deletes
                            // nothing. Failure rolls back untouched.
                            int n = append
                                    ? db.appendImportedCourses(selected)
                                    : db.replaceImportedCourses(selected);
                            d.dismiss();
                            toast(append
                                    ? "已追加导入 " + n + " 门课程"
                                    : "已导入 " + n + " 门课程，旧课表已替换");
                            currentTab = TAB_TABLE;
                            changed();
                        } catch (Exception e) {
                            toast("导入失败，旧课表已保留："
                                    + e.getMessage());
                        }
                    }
                }, null);
        d.show();
    }

    /** One candidate row in the import preview; manual补录 reuses it. */
    private void addImportCandidateRow(LinearLayout rowsBox,
                                       final List<Db.Course> courses,
                                       List<CheckBox> checks,
                                       Db.Course c, boolean checked,
                                       String warning) {
        final int idx = courses.size();
        courses.add(c);
        LinearLayout row = Ui.row(this);
        row.setBackground(Ui.glass(this, Theme.RADIUS_SMALL,
                Theme.GLASS_SOFT));
        row.setPadding(Ui.dpi(this, 12), Ui.dpi(this, 10),
                Ui.dpi(this, 12), Ui.dpi(this, 10));
        Ui.margins(row, this, 0, 10, 0, 0);
        CheckBox cb = new CheckBox(this);
        cb.setTypeface(Fonts.regular(this));
        cb.setChecked(checked);
        checks.add(cb);
        row.addView(cb, Ui.lp(-2, -2));
        final TextView label = Ui.text(this,
                courseSummary(c) + warning, 15, Theme.INK, false);
        Ui.margins(label, this, 8, 0, 0, 0);
        row.addView(label, Ui.lp(0, -2, 1));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                editCourse(courses.get(idx),
                        new java.util.function.Consumer<Db.Course>() {
                            @Override public void accept(Db.Course edited) {
                                courses.set(idx, edited);
                                label.setText(courseSummary(edited));
                            }
                        });
            }
        });
        rowsBox.addView(row, Ui.lp(-1, -2));
    }

    private String candidateWarning(TimetableParser.Candidate cand) {
        StringBuilder sb = new StringBuilder();
        if (cand.weekdayInferred) sb.append("星期为推断");
        if (cand.timeInferred) {
            if (sb.length() > 0) sb.append("、");
            sb.append("时间为推断");
        }
        if (cand.confidence < 50) {
            if (sb.length() > 0) sb.append("、");
            sb.append("识别把握低");
        }
        return sb.length() == 0 ? "" : "\n⚠ 待确认：" + sb;
    }

    private String courseSummary(Db.Course c) {
        String s = c.name + "\n" + WD_NAMES[c.weekday] + " "
                + Db.fmtMin(c.startMin) + "-" + Db.fmtMin(c.endMin);
        if (!c.room.isEmpty()) s += " · " + c.room;
        if (!c.teacher.isEmpty()) s += " · " + c.teacher;
        if (!c.weeks.isEmpty()) s += " · " + c.weeks;
        return s;
    }
}
