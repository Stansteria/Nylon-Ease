package com.lzg.studentschedule;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Home-screen widgets, semi-transparent frosted glass style (see res/drawable/widget_bg).
 *
 * Five providers:
 *   TodayWidget     今日安排   4x2, opens tab 0
 *   NextWidget      下一节课   2x2, opens tab 1
 *   ScheduleWidget  日程       4x2, today's events, scrollable list
 *   TodoWidget      待办       2x2, opens tab 3
 *   TimetableWidget 课程表     2x4, scrollable list, prev/next day
 *
 * Frosted background: widget_bg is a translucent (~55%) white
 * gradient with a highlight stroke, tinted at runtime with a
 * FIXED light purple (v0.16). The v0.9-v0.15 build blended in
 * the wallpaper dynamic colour (system_accent1_100) at 55%
 * weight, so a green wallpaper turned the widgets green; the
 * tint is now locked to the purple family. RemoteViews cannot
 * blur the wallpaper, so translucency is the approximation;
 * past/finished items fade + strike through.
 *
 * RemoteViews notes: only LinearLayout/FrameLayout/TextView are used.
 * Coloured dots are "●" TextViews tinted at runtime (per-course colour),
 * fixed dots/rings are oval drawable backgrounds on TextViews. Dynamic
 * rows/blocks are child RemoteViews added with addView after
 * removeAllViews clears the preview placeholders baked into the layouts.
 * Row counts adapt to the placed height via AppWidget options, and
 * onAppWidgetOptionsChanged rebuilds after a resize.
 */
public final class Widgets {
    private Widgets() {}

    // Palette on the deep-purple glass.
    // v0.8: widgets sit on light purple (#E8E0F8 family), so text
    // is dark ink / deep purple, never white-on-dark.
    private static final int INK = 0xFF1E1A2C;      // primary text
    private static final int LAV = 0xFF544C6C;      // secondary text
    private static final int DIM = 0xFF6E6390;      // tertiary / past items
    private static final int GOLD = 0xFF8A6414;     // accent: today / current
    private static final int CORAL = 0xFFC0392B;    // overdue
    private static final int EVENT_BLUE = 0xFF3B6FB5;

    private static final String[] WD = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    // MainActivity tabs.
    private static final int TAB_TODAY = 0;
    private static final int TAB_TABLE = 1;
    private static final int TAB_EVENTS = 2;
    private static final int TAB_TODOS = 3;

    // ---------- providers ----------

    public static final class TodayWidget extends AppWidgetProvider {
        @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
            // v0.17: widget period (30min) wakes the app even if it is
            // never opened; piggyback an icon calibration (writes only
            // on period mismatch) so a tablet with a widget placed
            // keeps its launcher icon in sync.
            IconSwitcher.applyAndSchedule(ctx);
            for (int id : ids) mgr.updateAppWidget(id, buildToday(ctx, mgr.getAppWidgetOptions(id)));
        }
        @Override public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr,
                int id, Bundle options) {
            mgr.updateAppWidget(id, buildToday(ctx, options));
        }
    }

    public static final class NextWidget extends AppWidgetProvider {
        @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
            // v0.17: widget period (30min) wakes the app even if it is
            // never opened; piggyback an icon calibration (writes only
            // on period mismatch) so a tablet with a widget placed
            // keeps its launcher icon in sync.
            IconSwitcher.applyAndSchedule(ctx);
            for (int id : ids) mgr.updateAppWidget(id, buildNext(ctx, mgr.getAppWidgetOptions(id)));
        }
        @Override public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr,
                int id, Bundle options) {
            mgr.updateAppWidget(id, buildNext(ctx, options));
        }
    }

    public static final class ScheduleWidget extends AppWidgetProvider {
        @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
            // v0.17: widget period (30min) wakes the app even if it is
            // never opened; piggyback an icon calibration (writes only
            // on period mismatch) so a tablet with a widget placed
            // keeps its launcher icon in sync.
            IconSwitcher.applyAndSchedule(ctx);
            for (int id : ids) {
                mgr.updateAppWidget(id, buildSchedule(ctx, id));
                mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_sched_list);
            }
        }
        @Override public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr,
                int id, Bundle options) {
            mgr.updateAppWidget(id, buildSchedule(ctx, id));
            mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_sched_list);
        }
    }

    public static final class TodoWidget extends AppWidgetProvider {
        @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
            // v0.17: widget period (30min) wakes the app even if it is
            // never opened; piggyback an icon calibration (writes only
            // on period mismatch) so a tablet with a widget placed
            // keeps its launcher icon in sync.
            IconSwitcher.applyAndSchedule(ctx);
            for (int id : ids) mgr.updateAppWidget(id, buildTodo(ctx, mgr.getAppWidgetOptions(id)));
        }
        @Override public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr,
                int id, Bundle options) {
            mgr.updateAppWidget(id, buildTodo(ctx, options));
        }
    }

    public static final class TimetableWidget extends AppWidgetProvider {
        @Override public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
            // v0.17: widget period (30min) wakes the app even if it is
            // never opened; piggyback an icon calibration (writes only
            // on period mismatch) so a tablet with a widget placed
            // keeps its launcher icon in sync.
            IconSwitcher.applyAndSchedule(ctx);
            for (int id : ids) {
                mgr.updateAppWidget(id, buildTimetable(ctx, id));
                mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_tt_list);
            }
        }
        @Override public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager mgr,
                int id, Bundle options) {
            mgr.updateAppWidget(id, buildTimetable(ctx, id));
            mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_tt_list);
        }
        @Override public void onReceive(Context ctx, Intent intent) {
            super.onReceive(ctx, intent);
            String action = intent.getAction();
            if (ACTION_TT_PREV.equals(action)
                    || ACTION_TT_NEXT.equals(action)) {
                int id = intent.getIntExtra(
                        AppWidgetManager.EXTRA_APPWIDGET_ID,
                        AppWidgetManager.INVALID_APPWIDGET_ID);
                if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return;
                int delta = ACTION_TT_NEXT.equals(action) ? 1 : -1;
                setTtOffset(ctx, id, clamp(ttOffset(ctx, id) + delta, -7, 7));
                AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
                mgr.updateAppWidget(id, buildTimetable(ctx, id));
                mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_tt_list);
            }
        }
        @Override public void onDeleted(Context ctx, int[] ids) {
            SharedPreferences.Editor ed = prefs(ctx).edit();
            for (int id : ids) {
                ed.remove("tt_offset_" + id).remove("tt_date_" + id);
            }
            ed.apply();
        }
    }

    static final String ACTION_TT_PREV =
            "com.lzg.studentschedule.TT_PREV_DAY";
    static final String ACTION_TT_NEXT =
            "com.lzg.studentschedule.TT_NEXT_DAY";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("widget_state", Context.MODE_PRIVATE);
    }

    /** Shown-day offset for a timetable widget; resets to today
     *  when the calendar day rolls over. */
    static int ttOffset(Context ctx, int widgetId) {
        String today = Db.fmtDate(Calendar.getInstance());
        SharedPreferences p = prefs(ctx);
        if (!today.equals(p.getString("tt_date_" + widgetId, ""))) {
            p.edit().putString("tt_date_" + widgetId, today)
                    .putInt("tt_offset_" + widgetId, 0).apply();
            return 0;
        }
        return p.getInt("tt_offset_" + widgetId, 0);
    }

    private static void setTtOffset(Context ctx, int widgetId, int offset) {
        prefs(ctx).edit()
                .putString("tt_date_" + widgetId,
                        Db.fmtDate(Calendar.getInstance()))
                .putInt("tt_offset_" + widgetId, offset).apply();
    }

    private interface Builder {
        RemoteViews build(Context ctx, Bundle options, int id);
    }

    /** Refresh every placed widget of all five kinds after data changes. */
    public static void refreshAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        refresh(ctx, mgr, TodayWidget.class, new Builder() {
            @Override public RemoteViews build(Context c, Bundle o, int id) {
                return buildToday(c, o);
            }
        });
        refresh(ctx, mgr, NextWidget.class, new Builder() {
            @Override public RemoteViews build(Context c, Bundle o, int id) {
                return buildNext(c, o);
            }
        });
        refresh(ctx, mgr, ScheduleWidget.class, new Builder() {
            @Override public RemoteViews build(Context c, Bundle o, int id) {
                return buildSchedule(c, id);
            }
        });
        refresh(ctx, mgr, TodoWidget.class, new Builder() {
            @Override public RemoteViews build(Context c, Bundle o, int id) {
                return buildTodo(c, o);
            }
        });
        refresh(ctx, mgr, TimetableWidget.class, new Builder() {
            @Override public RemoteViews build(Context c, Bundle o, int id) {
                return buildTimetable(c, id);
            }
        });
    }

    private static void refresh(Context ctx, AppWidgetManager mgr,
            Class<? extends AppWidgetProvider> cls, Builder builder) {
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, cls));
        for (int id : ids) {
            mgr.updateAppWidget(id,
                    builder.build(ctx, mgr.getAppWidgetOptions(id), id));
            mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_sched_list);
            mgr.notifyAppWidgetViewDataChanged(id, R.id.widget_tt_list);
        }
    }

    // ---------- clicks ----------

    private static PendingIntent openApp(Context ctx, int tab, int requestCode) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setAction("com.lzg.studentschedule.OPEN_TAB");
        i.setData(Uri.parse("studentschedule://tab/" + tab));
        i.putExtra("tab", tab);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx, requestCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Whole widget opens the tab; the round "+" (if present) does too,
     *  under its own requestCode so the two PendingIntents stay distinct. */
    private static void setClicks(RemoteViews rv, Context ctx, int tab, int baseCode,
            boolean hasPlus) {
        rv.setOnClickPendingIntent(R.id.widget_root, openApp(ctx, tab, baseCode));
        if (hasPlus) rv.setOnClickPendingIntent(R.id.widget_plus, openApp(ctx, tab, baseCode + 1));
    }

    /** Frosted tint: FIXED light purple (v0.16). Do NOT blend in
     *  the wallpaper dynamic colour here: v0.9-v0.15 mixed
     *  system_accent1_100 at 55% weight, so a green wallpaper
     *  made every widget background green. The drawable itself is
     *  ~55% alpha white, so this tint keeps the frosted
     *  translucent light-purple look on any wallpaper. */
    private static final int FROST_TINT = 0xFFE8E0F8;

    private static void applyFrost(RemoteViews rv, Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setColorStateList(R.id.widget_root,
                        "setBackgroundTintList",
                        ColorStateList.valueOf(FROST_TINT));
            }
        } catch (Exception ignored) {
            // Tint is best-effort; the translucent drawable remains.
        }
    }

    /** Fade + strike through a finished/past item's title. */
    private static void strike(RemoteViews rv, int viewId, boolean past) {
        rv.setInt(viewId, "setPaintFlags", past
                ? Paint.STRIKE_THRU_TEXT_FLAG | Paint.ANTI_ALIAS_FLAG
                : Paint.ANTI_ALIAS_FLAG);
    }

    // ---------- shared helpers ----------

    private static int heightOf(Bundle options, int fallbackDp) {
        if (options == null) return fallbackDp;
        int h = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
        return h > 0 ? h : fallbackDp;
    }

    private static int widthOf(Bundle options, int fallbackDp) {
        if (options == null) return fallbackDp;
        int w = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
        return w > 0 ? w : fallbackDp;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int nowMin(Calendar now) {
        return now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
    }

    /** Deep course ink as a dot colour (reads well on light purple). */
    private static int courseDot(Db.Course c) {
        int n = Theme.COURSE_COLORS.length;
        int idx = ((c.colorIndex % n) + n) % n;
        return Theme.COURSE_COLORS[idx][1] | 0xFF000000;
    }

    private static String fmtRange(int startMin, int endMin) {
        if (startMin < 0) return "全天";
        if (endMin > startMin) return Db.fmtMin(startMin) + "–" + Db.fmtMin(endMin);
        return Db.fmtMin(startMin);
    }

    /** 8:30 instead of 08:30, for the narrow five-day columns. */
    private static String fmtShort(int min) {
        if (min < 0) return "";
        return (min / 60) + ":" + String.format("%02d", min % 60);
    }

    private static String eventTime(Db.Event e, boolean narrow) {
        if (e.startMin < 0) return "全天";
        if (e.endMin > e.startMin) {
            return narrow ? fmtShort(e.startMin) + "–" + fmtShort(e.endMin)
                    : Db.fmtMin(e.startMin) + "–" + Db.fmtMin(e.endMin);
        }
        return narrow ? fmtShort(e.startMin) : Db.fmtMin(e.startMin);
    }

    private static String joinMeta(String a, String b) {
        if (a == null || a.isEmpty()) return b == null ? "" : b;
        if (b == null || b.isEmpty()) return a;
        return a + " · " + b;
    }

    private static String relLabel(int mins) {
        if (mins < 60) return mins + " 分钟";
        int h = mins / 60, m = mins % 60;
        return m > 0 ? h + " 小时 " + m + " 分" : h + " 小时";
    }

    static final class Snapshot {
        Db.Course current;
        Db.Course next;
        int nextOffset;          // days from today until `next`
        int todayCount;
        int openTodos;
        String nextEvent = "";
        List<Db.Course> todayCourses = new ArrayList<>();
    }

    static Snapshot snapshot(Context ctx) {
        Db db = Db.get(ctx);
        Calendar now = Calendar.getInstance();
        int wd = Db.weekdayOf(now);
        int nowMin = nowMin(now);
        Snapshot s = new Snapshot();
        s.todayCourses = db.coursesOnWeekday(wd);
        s.todayCount = s.todayCourses.size();
        for (Db.Course c : s.todayCourses) {
            if (nowMin >= c.startMin && nowMin < c.endMin) s.current = c;
        }
        // Next course: later today, else scan up to a week ahead.
        for (int offset = 0; offset <= 7 && s.next == null; offset++) {
            int dayWd = (wd - 1 + offset) % 7 + 1;
            for (Db.Course c : db.coursesOnWeekday(dayWd)) {
                if (offset == 0 && c.startMin <= nowMin) continue;
                s.next = c;
                s.nextOffset = offset;
                break;
            }
        }
        s.openTodos = db.openTodoCount();
        String todayStr = Db.fmtDate(now);
        for (Db.Event e : db.events()) {
            if (e.date.compareTo(todayStr) >= 0) {
                s.nextEvent = e.title;
                break;
            }
        }
        return s;
    }

    // ---------- 1. 今日安排 (4x2) ----------

    private static final class TodayItem {
        int start;
        String title;
        String meta;
        int dot;
        boolean current;
        boolean past;
    }

    private static RemoteViews buildToday(Context ctx, Bundle options) {
        Db db = Db.get(ctx);
        Snapshot s = snapshot(ctx);
        Calendar now = Calendar.getInstance();
        int nowMin = nowMin(now);
        String todayStr = Db.fmtDate(now);

        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_today);
        rv.setTextViewText(R.id.widget_date,
                (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH)
                        + "日 " + WD[Db.weekdayOf(now)]);
        rv.setTextViewText(R.id.widget_sub,
                (s.todayCount > 0 ? "今日 " + s.todayCount + " 节课" : "今天没课")
                        + " · 待办 " + s.openTodos + " 项");

        List<TodayItem> items = new ArrayList<>();
        for (Db.Course c : s.todayCourses) {
            TodayItem it = new TodayItem();
            it.start = c.startMin;
            it.title = c.name;
            it.meta = joinMeta(fmtRange(c.startMin, c.endMin), c.room);
            it.dot = courseDot(c);
            it.current = nowMin >= c.startMin && nowMin < c.endMin;
            it.past = c.endMin <= nowMin;
            items.add(it);
        }
        for (Db.Event e : db.events()) {
            if (!todayStr.equals(e.date)) continue;
            TodayItem it = new TodayItem();
            it.start = e.startMin;
            it.title = e.title;
            it.meta = joinMeta(eventTime(e, false), e.place);
            it.dot = EVENT_BLUE;
            int endEff = e.endMin > e.startMin ? e.endMin : e.startMin + 60;
            it.current = e.startMin >= 0 && nowMin >= e.startMin && nowMin < endEff;
            it.past = e.startMin >= 0 && endEff <= nowMin;
            items.add(it);
        }
        Collections.sort(items, new Comparator<TodayItem>() {
            @Override public int compare(TodayItem a, TodayItem b) {
                if (a.start != b.start) return a.start - b.start;
                return a.title.compareTo(b.title);
            }
        });

        rv.removeAllViews(R.id.widget_today_list);
        if (items.isEmpty()) {
            rv.setViewVisibility(R.id.widget_main, View.VISIBLE);
            rv.setTextViewText(R.id.widget_main, "今天没有安排");
            rv.setViewVisibility(R.id.widget_today_more, View.VISIBLE);
            rv.setTextViewText(R.id.widget_today_more,
                    s.nextEvent.isEmpty() ? "点 + 添加课程或日程" : "接下来 · " + s.nextEvent);
        } else {
            rv.setViewVisibility(R.id.widget_main, View.GONE);
            int maxRows = clamp((heightOf(options, 160) - 70) / 26, 2, 5);
            int startIdx = 0;
            if (items.size() > maxRows) {
                // Window onto what's still ahead; fall back to the tail.
                startIdx = items.size() - maxRows;
                for (int i = 0; i < items.size(); i++) {
                    if (!items.get(i).past) {
                        startIdx = Math.min(i, items.size() - maxRows);
                        break;
                    }
                }
            }
            int shown = Math.min(maxRows, items.size() - startIdx);
            for (int i = startIdx; i < startIdx + shown; i++) {
                TodayItem it = items.get(i);
                RemoteViews row = new RemoteViews(ctx.getPackageName(),
                        R.layout.widget_today_row);
                row.setTextViewText(R.id.widget_today_row_title, it.title);
                row.setTextViewText(R.id.widget_today_row_meta, it.meta);
                row.setTextColor(R.id.widget_today_row_dot,
                        it.current ? GOLD : it.past ? DIM : it.dot);
                row.setTextColor(R.id.widget_today_row_title, it.past ? DIM : INK);
                strike(row, R.id.widget_today_row_title, it.past);
                row.setTextColor(R.id.widget_today_row_meta,
                        it.current ? GOLD : it.past ? DIM : LAV);
                rv.addView(R.id.widget_today_list, row);
            }
            int after = items.size() - (startIdx + shown);
            String more = after > 0 ? "还有 " + after + " 项安排"
                    : startIdx > 0 ? "已结束 " + startIdx + " 项" : "";
            rv.setViewVisibility(R.id.widget_today_more,
                    more.isEmpty() ? View.GONE : View.VISIBLE);
            rv.setTextViewText(R.id.widget_today_more, more);
        }
        setClicks(rv, ctx, TAB_TODAY, 10, true);
        applyFrost(rv, ctx);
        return rv;
    }

    // ---------- 2. 下一节课 (2x2) ----------

    private static RemoteViews buildNext(Context ctx, Bundle options) {
        Snapshot s = snapshot(ctx);
        Calendar now = Calendar.getInstance();
        int nowMin = nowMin(now);
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_next);
        if (s.current != null) {
            rv.setTextViewText(R.id.widget_next_label, "正在上课");
            rv.setInt(R.id.widget_next_label, "setBackgroundResource", R.drawable.widget_chip_gold);
            rv.setTextColor(R.id.widget_next_label, GOLD);
            rv.setTextColor(R.id.widget_next_dot, GOLD);
            rv.setTextViewText(R.id.widget_next_name, s.current.name);
            rv.setTextViewText(R.id.widget_next_meta,
                    joinMeta(fmtRange(s.current.startMin, s.current.endMin), s.current.room));
            rv.setViewVisibility(R.id.widget_next_count, View.VISIBLE);
            rv.setTextViewText(R.id.widget_next_count,
                    "还有 " + relLabel(Math.max(1, s.current.endMin - nowMin)) + "下课");
        } else if (s.next != null) {
            String label;
            if (s.nextOffset == 0) label = "下一节";
            else if (s.nextOffset == 1) label = "明天";
            else if (s.nextOffset == 7) label = "下周" + WD[s.next.weekday].substring(1);
            else label = WD[s.next.weekday];
            rv.setTextViewText(R.id.widget_next_label, label);
            rv.setInt(R.id.widget_next_label, "setBackgroundResource", R.drawable.widget_chip);
            rv.setTextColor(R.id.widget_next_label, LAV);
            rv.setTextColor(R.id.widget_next_dot, courseDot(s.next));
            rv.setTextViewText(R.id.widget_next_name, s.next.name);
            rv.setTextViewText(R.id.widget_next_meta,
                    joinMeta(fmtRange(s.next.startMin, s.next.endMin), s.next.room));
            rv.setViewVisibility(R.id.widget_next_count, View.VISIBLE);
            rv.setTextViewText(R.id.widget_next_count, s.nextOffset == 0
                    ? "还有 " + relLabel(Math.max(1, s.next.startMin - nowMin)) + "开始"
                    : Db.fmtMin(s.next.startMin) + " 开始");
        } else {
            rv.setTextViewText(R.id.widget_next_label, "下一节");
            rv.setInt(R.id.widget_next_label, "setBackgroundResource", R.drawable.widget_chip);
            rv.setTextColor(R.id.widget_next_label, LAV);
            rv.setTextColor(R.id.widget_next_dot, DIM);
            rv.setTextViewText(R.id.widget_next_name, "暂无课程");
            rv.setTextViewText(R.id.widget_next_meta, "点开添加课程");
            rv.setViewVisibility(R.id.widget_next_count, View.GONE);
        }
        setClicks(rv, ctx, TAB_TABLE, 20, false);
        applyFrost(rv, ctx);
        return rv;
    }

    // ---------- 3. 日程 (scrollable today list, v0.9) ----------

    private static RemoteViews buildSchedule(Context ctx, int widgetId) {
        Db db = Db.get(ctx);
        Calendar now = Calendar.getInstance();
        String todayStr = Db.fmtDate(now);
        int count = 0;
        for (Db.Event e : db.events()) {
            if (todayStr.equals(e.date)) count++;
        }
        RemoteViews rv = new RemoteViews(ctx.getPackageName(),
                R.layout.widget_schedule);
        rv.setTextViewText(R.id.widget_sched_date,
                "今天 " + (now.get(Calendar.MONTH) + 1) + "月"
                        + now.get(Calendar.DAY_OF_MONTH) + "日 "
                        + WD[Db.weekdayOf(now)]);
        rv.setTextViewText(R.id.widget_sched_count,
                count > 0 ? count + " 项 · 可上下滑动" : "");
        Intent svc = new Intent(ctx, ListService.class);
        svc.putExtra("kind", "schedule");
        svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        svc.setData(Uri.parse("studentschedule://widget/schedule/"
                + widgetId));
        rv.setRemoteAdapter(R.id.widget_sched_list, svc);
        rv.setEmptyView(R.id.widget_sched_list, R.id.widget_sched_empty);
        setClicks(rv, ctx, TAB_EVENTS, 30, true);
        applyFrost(rv, ctx);
        return rv;
    }

    // ---------- 4. 待办 (2x2) ----------

    /** -1 overdue, 0 due today, 1 future, 2 no due date. */
    private static int dueState(Db.Todo t, String todayStr) {
        if (t.dueDate == null || t.dueDate.isEmpty()) return 2;
        int cmp = t.dueDate.compareTo(todayStr);
        return cmp < 0 ? -1 : cmp == 0 ? 0 : 1;
    }

    private static String dueLabel(Db.Todo t, Calendar today) {
        if (t.dueDate == null || t.dueDate.isEmpty()) return "";
        String todayStr = Db.fmtDate(today);
        Calendar tomorrow = (Calendar) today.clone();
        tomorrow.add(Calendar.DAY_OF_YEAR, 1);
        String label;
        if (t.dueDate.compareTo(todayStr) < 0) label = "已逾期";
        else if (t.dueDate.equals(todayStr)) label = "今天";
        else if (t.dueDate.equals(Db.fmtDate(tomorrow))) label = "明天";
        else {
            // yyyy-MM-dd -> M月d日
            try {
                int m = Integer.parseInt(t.dueDate.substring(5, 7));
                int d = Integer.parseInt(t.dueDate.substring(8, 10));
                label = m + "月" + d + "日";
            } catch (Exception ex) {
                label = t.dueDate;
            }
        }
        if (t.dueMin >= 0) label += " " + Db.fmtMin(t.dueMin);
        return label;
    }

    private static int dueColor(int state, int normal) {
        return state < 0 ? CORAL : state == 0 ? GOLD : normal;
    }

    private static RemoteViews buildTodo(Context ctx, Bundle options) {
        Db db = Db.get(ctx);
        Calendar now = Calendar.getInstance();
        String todayStr = Db.fmtDate(now);
        List<Db.Todo> open = new ArrayList<>();
        for (Db.Todo t : db.todos()) if (!t.done) open.add(t);

        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_todo);
        rv.setTextViewText(R.id.widget_todo_count, String.valueOf(open.size()));
        rv.removeAllViews(R.id.widget_todo_list);

        if (open.isEmpty()) {
            rv.setTextViewText(R.id.widget_todo_first, "全部完成");
            rv.setInt(R.id.widget_todo_ring, "setBackgroundResource",
                    R.drawable.widget_ring_dim);
            rv.setViewVisibility(R.id.widget_todo_first_meta, View.VISIBLE);
            rv.setTextViewText(R.id.widget_todo_first_meta, "没有待办事项");
            rv.setTextColor(R.id.widget_todo_first_meta, LAV);
            rv.setViewVisibility(R.id.widget_todo_more, View.VISIBLE);
            rv.setTextViewText(R.id.widget_todo_more, "点 + 添加待办");
        } else {
            Db.Todo first = open.get(0);
            rv.setTextViewText(R.id.widget_todo_first, first.title);
            rv.setInt(R.id.widget_todo_ring, "setBackgroundResource",
                    first.priority > 0 ? R.drawable.widget_ring_gold : R.drawable.widget_ring);
            String meta = joinMeta(dueLabel(first, now), first.courseName);
            rv.setViewVisibility(R.id.widget_todo_first_meta,
                    meta.isEmpty() ? View.GONE : View.VISIBLE);
            rv.setTextViewText(R.id.widget_todo_first_meta, meta);
            rv.setTextColor(R.id.widget_todo_first_meta,
                    dueColor(dueState(first, todayStr), LAV));

            int maxExtra = clamp((heightOf(options, 170) - 108) / 28, 1, 6);
            int shown = Math.min(maxExtra, open.size() - 1);
            for (int i = 1; i <= shown; i++) {
                Db.Todo t = open.get(i);
                RemoteViews row = new RemoteViews(ctx.getPackageName(),
                        R.layout.widget_todo_row);
                row.setTextViewText(R.id.widget_todo_row_title, t.title);
                row.setInt(R.id.widget_todo_row_ring, "setBackgroundResource",
                        t.priority > 0 ? R.drawable.widget_ring_gold
                                : R.drawable.widget_ring_dim);
                String rowMeta = dueLabel(t, now);
                row.setViewVisibility(R.id.widget_todo_row_meta,
                        rowMeta.isEmpty() ? View.GONE : View.VISIBLE);
                row.setTextViewText(R.id.widget_todo_row_meta, rowMeta);
                row.setTextColor(R.id.widget_todo_row_meta,
                        dueColor(dueState(t, todayStr), DIM));
                rv.addView(R.id.widget_todo_list, row);
            }
            int rest = open.size() - 1 - shown;
            rv.setViewVisibility(R.id.widget_todo_more,
                    rest > 0 ? View.VISIBLE : View.GONE);
            rv.setTextViewText(R.id.widget_todo_more,
                    rest > 0 ? "还有 " + rest + " 条" : "");
        }
        setClicks(rv, ctx, TAB_TODOS, 40, true);
        applyFrost(rv, ctx);
        return rv;
    }

    // ---------- 5. 课程表 (scrollable, prev/next day, v0.9) ----------

    private static RemoteViews buildTimetable(Context ctx, int widgetId) {
        Db db = Db.get(ctx);
        int offset = ttOffset(ctx, widgetId);
        Calendar shown = Calendar.getInstance();
        shown.add(Calendar.DAY_OF_YEAR, offset);
        int wd = Db.weekdayOf(shown);
        List<Db.Course> courses = db.coursesOnWeekday(wd);

        RemoteViews rv = new RemoteViews(ctx.getPackageName(),
                R.layout.widget_timetable);
        String rel = offset == 0 ? "今天"
                : offset == 1 ? "明天"
                : offset == -1 ? "昨天"
                : offset > 0 ? offset + "天后"
                : (-offset) + "天前";
        // v0.11: one compact date line ("12月24日 周三") between
        // the prev/next buttons, relative day on the count line;
        // the old 30sp month/day split overflowed narrow widgets
        // and covered the buttons.
        rv.setTextViewText(R.id.widget_tt_date,
                (shown.get(Calendar.MONTH) + 1) + "月"
                        + shown.get(Calendar.DAY_OF_MONTH) + "日 "
                        + WD[wd]);
        rv.setTextViewText(R.id.widget_tt_count,
                rel + " · " + courses.size() + "节课");
        rv.setTextColor(R.id.widget_tt_date,
                offset == 0 ? GOLD : INK);

        Intent svc = new Intent(ctx, ListService.class);
        svc.putExtra("kind", "timetable");
        svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        svc.setData(Uri.parse("studentschedule://widget/timetable/"
                + widgetId));
        rv.setRemoteAdapter(R.id.widget_tt_list, svc);
        rv.setEmptyView(R.id.widget_tt_list, R.id.widget_tt_empty);

        rv.setOnClickPendingIntent(R.id.widget_tt_prev,
                dayNavIntent(ctx, widgetId, ACTION_TT_PREV, 61));
        rv.setOnClickPendingIntent(R.id.widget_tt_next,
                dayNavIntent(ctx, widgetId, ACTION_TT_NEXT, 62));
        setClicks(rv, ctx, TAB_TABLE, 50, true);
        applyFrost(rv, ctx);
        return rv;
    }

    private static PendingIntent dayNavIntent(Context ctx, int widgetId,
                                              String action, int code) {
        Intent i = new Intent(ctx, TimetableWidget.class);
        i.setAction(action);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        i.setData(Uri.parse("studentschedule://ttnav/" + widgetId
                + "/" + action));
        return PendingIntent.getBroadcast(ctx,
                code * 100000 + (widgetId & 0xFFFF), i,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---------- scrollable list service ----------

    public static final class ListService extends RemoteViewsService {
        @Override public RemoteViewsFactory onGetViewFactory(Intent intent) {
            return new ListFactory(getApplicationContext(), intent);
        }
    }

    private static final class ListFactory
            implements RemoteViewsService.RemoteViewsFactory {
        private final Context ctx;
        private final String kind;
        private final int widgetId;
        private List<Db.Event> events = new ArrayList<>();
        private List<Db.Course> courses = new ArrayList<>();
        private int offset;
        private int nowMin;

        ListFactory(Context ctx, Intent intent) {
            this.ctx = ctx;
            this.kind = intent.getStringExtra("kind");
            this.widgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID);
        }

        @Override public void onCreate() { reload(); }
        @Override public void onDataSetChanged() { reload(); }
        @Override public void onDestroy() {
            events = new ArrayList<>();
            courses = new ArrayList<>();
        }

        private void reload() {
            Db db = Db.get(ctx);
            Calendar now = Calendar.getInstance();
            nowMin = nowMin(now);
            if ("schedule".equals(kind)) {
                String todayStr = Db.fmtDate(now);
                events = new ArrayList<>();
                for (Db.Event e : db.events()) {
                    if (todayStr.equals(e.date)) events.add(e);
                }
                Collections.sort(events, new Comparator<Db.Event>() {
                    @Override public int compare(Db.Event a, Db.Event b) {
                        return a.startMin - b.startMin;
                    }
                });
            } else {
                offset = ttOffset(ctx, widgetId);
                Calendar shown = Calendar.getInstance();
                shown.add(Calendar.DAY_OF_YEAR, offset);
                courses = db.coursesOnWeekday(Db.weekdayOf(shown));
            }
        }

        @Override public int getCount() {
            return "schedule".equals(kind) ? events.size() : courses.size();
        }

        @Override public RemoteViews getViewAt(int position) {
            if ("schedule".equals(kind)) {
                if (position < 0 || position >= events.size()) return null;
                Db.Event e = events.get(position);
                int endEff = e.endMin > e.startMin
                        ? e.endMin : e.startMin + 60;
                boolean past = e.startMin >= 0 && endEff <= nowMin;
                boolean current = e.startMin >= 0
                        && nowMin >= e.startMin && nowMin < endEff;
                RemoteViews row = new RemoteViews(ctx.getPackageName(),
                        R.layout.widget_event_row);
                row.setTextViewText(R.id.widget_event_title, e.title);
                row.setTextViewText(R.id.widget_event_time,
                        joinMeta(eventTime(e, false), e.place));
                row.setTextColor(R.id.widget_event_dot,
                        current ? GOLD : past ? DIM : EVENT_BLUE);
                row.setTextColor(R.id.widget_event_title,
                        past ? DIM : INK);
                row.setTextColor(R.id.widget_event_time,
                        current ? GOLD : past ? DIM : LAV);
                strike(row, R.id.widget_event_title, past);
                return row;
            }
            if (position < 0 || position >= courses.size()) return null;
            Db.Course c = courses.get(position);
            boolean isToday = offset == 0;
            boolean current = isToday && nowMin >= c.startMin
                    && nowMin < c.endMin;
            boolean past = isToday && c.endMin <= nowMin;
            RemoteViews row = new RemoteViews(ctx.getPackageName(),
                    R.layout.widget_course_row);
            row.setTextViewText(R.id.widget_row_name, c.name);
            row.setTextViewText(R.id.widget_row_time,
                    fmtRange(c.startMin, c.endMin));
            String room = c.room.isEmpty() ? c.teacher : c.room;
            row.setViewVisibility(R.id.widget_row_room,
                    room.isEmpty() ? View.GONE : View.VISIBLE);
            row.setTextViewText(R.id.widget_row_room, room);
            row.setTextColor(R.id.widget_row_dot,
                    current ? GOLD : past ? DIM : courseDot(c));
            row.setTextColor(R.id.widget_row_name,
                    current ? GOLD : past ? DIM : INK);
            row.setTextColor(R.id.widget_row_time,
                    current ? GOLD : past ? DIM : LAV);
            row.setTextColor(R.id.widget_row_room, past ? DIM : LAV);
            strike(row, R.id.widget_row_name, past);
            return row;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
