package com.lzg.studentschedule;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

/**
 * Apple-style wheel time picker (hour / minute dual drum) in a floating
 * purple-and-gold glass sheet, with a typed-input mode as an alternative.
 *
 * <p>Usage: {@code TimeWheel.show(activity, "开始时间", 8 * 60 + 30, true, cb)}
 * where {@code cb.onTime(minutes)} receives minutes since midnight, or
 * {@code -1} when the user taps 「清除」 (only offered if allowClear).
 * Cancelling (button, back key, tapping outside) never calls back.
 *
 * <p>The wheels are custom-drawn on Canvas: numbers shrink, fade and
 * compress vertically with distance from the centre row (drum projection),
 * dragging has rubber-band overscroll at both ends, and release flings
 * into a spring snap with a slight rebound. Tapping a visible number
 * rolls the wheel to it.
 */
public final class TimeWheel {
    private TimeWheel() {}

    public interface Callback {
        /** @param minutes minutes since midnight (0–1439), or -1 for 清除. */
        void onTime(int minutes);
    }

    private static final int ERROR_INK = Color.rgb(214, 69, 91);
    private static final float WHEEL_HEIGHT_DP = 220f;   // 5 rows × 44dp
    private static final float ITEM_HEIGHT_DP = 44f;

    /**
     * Show the picker sheet.
     *
     * @param initialMinutes 0–1439; any other value (e.g. -1 for "unset")
     *                       starts at the current time.
     * @param allowClear     whether to offer a 「清除」 button (onTime(-1)).
     */
    public static void show(final Activity activity, String title,
                            int initialMinutes, final boolean allowClear,
                            final Callback cb) {
        if (activity == null || activity.isFinishing()) return;
        final Context c = activity;

        int initial = initialMinutes;
        if (initial < 0 || initial > 1439) {
            java.util.Calendar now = java.util.Calendar.getInstance();
            initial = now.get(java.util.Calendar.HOUR_OF_DAY) * 60
                    + now.get(java.util.Calendar.MINUTE);
        }
        final int initHour = initial / 60;
        final int initMinute = initial % 60;

        // ---- sheet skeleton -------------------------------------------------
        final Dialog dialog = new Dialog(activity,
                android.R.style.Theme_Translucent_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout root = new FrameLayout(c);
        root.setPadding(Ui.dpi(c, 12), Ui.dpi(c, 24), Ui.dpi(c, 12), Ui.dpi(c, 12));

        // Tapping the dimmed margin around the sheet cancels; the sheet
        // itself swallows touches so they don't fall through to the root.
        root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        final LinearLayout panel = Ui.column(c);
        panel.setClickable(true);
        panel.setBackground(Ui.glass(c, Theme.RADIUS_CARD, Theme.GLASS_STRONG));
        panel.setPadding(Ui.dpi(c, 20), Ui.dpi(c, 18), Ui.dpi(c, 20), Ui.dpi(c, 16));
        panel.setElevation(0f); // v0.5: no floating shadow
        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- header: gold bar + title + mode toggle -------------------------
        LinearLayout header = Ui.row(c);
        View goldBar = new View(c);
        goldBar.setBackground(Ui.pill(c, Theme.GOLD));
        header.addView(goldBar, Ui.lp(Ui.dpi(c, 4), Ui.dpi(c, 20)));
        TextView titleView = Ui.text(c, title == null ? "选择时间" : title,
                17, Theme.INK, true);
        LinearLayout.LayoutParams titleLp = Ui.lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = Ui.dpi(c, 10);
        header.addView(titleView, titleLp);

        final TextView toggle = Ui.text(c, "输入", 14, Theme.PURPLE, true);
        toggle.setGravity(Gravity.CENTER);
        toggle.setBackground(Ui.pill(c,
                ColorUtils.setAlphaComponent(Theme.PURPLE_LIGHT, 130)));
        toggle.setPadding(Ui.dpi(c, 16), Ui.dpi(c, 7), Ui.dpi(c, 16), Ui.dpi(c, 7));
        toggle.setContentDescription("切换到键盘输入");
        Spring.pressable(toggle);
        header.addView(toggle, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(header, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- content: wheels or typed input, same height to avoid jumps -----
        final FrameLayout content = new FrameLayout(c);
        LinearLayout.LayoutParams contentLp = Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dpi(c, WHEEL_HEIGHT_DP));
        contentLp.topMargin = Ui.dpi(c, 10);
        panel.addView(content, contentLp);

        // Wheel page: highlight band behind both drums + colon.
        final FrameLayout wheelPage = new FrameLayout(c);
        BandView band = new BandView(c);
        FrameLayout.LayoutParams bandLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dpi(c, ITEM_HEIGHT_DP));
        bandLp.gravity = Gravity.CENTER_VERTICAL;
        bandLp.leftMargin = Ui.dpi(c, 6);
        bandLp.rightMargin = Ui.dpi(c, 6);
        wheelPage.addView(band, bandLp);

        LinearLayout wheelRow = Ui.row(c);
        final WheelView hourWheel = new WheelView(c, 23, "时", initHour);
        final WheelView minuteWheel = new WheelView(c, 59, "分", initMinute);
        TextView colon = Ui.text(c, ":", 22, Theme.INK, true);
        colon.setGravity(Gravity.CENTER);
        wheelRow.addView(hourWheel, Ui.lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        wheelRow.addView(colon, Ui.lp(Ui.dpi(c, 16), ViewGroup.LayoutParams.MATCH_PARENT));
        wheelRow.addView(minuteWheel, Ui.lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        wheelPage.addView(wheelRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(wheelPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Input page: two big number fields 时 : 分.
        final LinearLayout inputPage = Ui.column(c);
        inputPage.setGravity(Gravity.CENTER);
        inputPage.setVisibility(View.GONE);
        final LinearLayout inputRow = Ui.row(c);
        inputRow.setGravity(Gravity.CENTER);
        final EditText hourInput = numberField(c, "时");
        final EditText minuteInput = numberField(c, "分");
        hourInput.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        minuteInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        TextView inputColon = Ui.text(c, ":", 28, Theme.INK, true);
        inputColon.setGravity(Gravity.CENTER);
        inputRow.addView(hourInput, Ui.lp(Ui.dpi(c, 92), Ui.dpi(c, 68)));
        inputRow.addView(inputColon, Ui.lp(Ui.dpi(c, 24), Ui.dpi(c, 68)));
        inputRow.addView(minuteInput, Ui.lp(Ui.dpi(c, 92), Ui.dpi(c, 68)));
        inputPage.addView(inputRow, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout captionRow = Ui.row(c);
        captionRow.setGravity(Gravity.CENTER);
        TextView hourCaption = Ui.text(c, "时（0–23）", 12, Theme.INK_SECONDARY, false);
        hourCaption.setGravity(Gravity.CENTER);
        TextView minuteCaption = Ui.text(c, "分（0–59）", 12, Theme.INK_SECONDARY, false);
        minuteCaption.setGravity(Gravity.CENTER);
        captionRow.addView(hourCaption, Ui.lp(Ui.dpi(c, 92), ViewGroup.LayoutParams.WRAP_CONTENT));
        captionRow.addView(new View(c), Ui.lp(Ui.dpi(c, 24), 1));
        captionRow.addView(minuteCaption, Ui.lp(Ui.dpi(c, 92), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams captionLp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        captionLp.topMargin = Ui.dpi(c, 8);
        inputPage.addView(captionRow, captionLp);
        content.addView(inputPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- error line (space reserved so the sheet never jumps) -----------
        final TextView errorView = Ui.text(c, "", 13, ERROR_INK, false);
        errorView.setGravity(Gravity.CENTER);
        errorView.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams errorLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dpi(c, 20));
        errorLp.topMargin = Ui.dpi(c, 2);
        panel.addView(errorView, errorLp);

        // ---- buttons ---------------------------------------------------------
        LinearLayout buttons = Ui.row(c);
        if (allowClear) {
            TextView clear = Ui.text(c, "清除", 15, ERROR_INK, true);
            clear.setGravity(Gravity.CENTER);
            clear.setBackground(Ui.glass(c, 999f, Theme.GLASS_STRONG));
            clear.setPadding(Ui.dpi(c, 18), Ui.dpi(c, 11), Ui.dpi(c, 18), Ui.dpi(c, 11));
            Spring.pressable(clear);
            clear.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                    if (cb != null) cb.onTime(-1);
                }
            });
            buttons.addView(clear, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        buttons.addView(new View(c), Ui.lp(0, 1, 1f));

        TextView cancel = Ui.text(c, "取消", 15, Theme.INK_SECONDARY, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(Ui.glass(c, 999f, Theme.GLASS_STRONG));
        cancel.setPadding(Ui.dpi(c, 20), Ui.dpi(c, 11), Ui.dpi(c, 20), Ui.dpi(c, 11));
        Spring.pressable(cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        buttons.addView(cancel, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView confirm = Ui.text(c, "确定", 15, Color.WHITE, true);
        confirm.setGravity(Gravity.CENTER);
        GradientDrawable confirmBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Theme.PURPLE, ColorUtils.blendARGB(Theme.PURPLE, Theme.GOLD, 0.22f)});
        confirmBg.setCornerRadius(Ui.dp(c, 999f));
        confirm.setBackground(confirmBg);
        confirm.setPadding(Ui.dpi(c, 26), Ui.dpi(c, 11), Ui.dpi(c, 26), Ui.dpi(c, 11));
        confirm.setElevation(0f); // v0.5: no floating shadow
        Spring.pressable(confirm);
        LinearLayout.LayoutParams confirmLp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        confirmLp.leftMargin = Ui.dpi(c, 10);
        buttons.addView(confirm, confirmLp);

        LinearLayout.LayoutParams buttonsLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = Ui.dpi(c, 6);
        panel.addView(buttons, buttonsLp);

        // ---- mode switching + validation -------------------------------------
        final boolean[] inputMode = {false};

        final Runnable clearError = new Runnable() {
            @Override public void run() {
                errorView.setText("");
                errorView.setVisibility(View.INVISIBLE);
            }
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable s) { clearError.run(); }
        };
        hourInput.addTextChangedListener(watcher);
        minuteInput.addTextChangedListener(watcher);
        // Two hour digits typed -> hop to minutes, like a PIN field.
        hourInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable s) {
                if (s.length() == 2 && hourInput.hasFocus()) {
                    minuteInput.requestFocus();
                    minuteInput.selectAll();
                }
            }
        });

        // Returns minutes, or -2 after showing the reason in the error line.
        final java.util.concurrent.Callable<Integer> readInput =
                new java.util.concurrent.Callable<Integer>() {
            @Override public Integer call() {
                String hs = hourInput.getText().toString().trim();
                String ms = minuteInput.getText().toString().trim();
                if (hs.isEmpty() || ms.isEmpty()) {
                    showError(c, errorView, inputRow, "请填写时和分");
                    (hs.isEmpty() ? hourInput : minuteInput).requestFocus();
                    return -2;
                }
                int h, m;
                try {
                    h = Integer.parseInt(hs);
                    m = Integer.parseInt(ms);
                } catch (NumberFormatException e) {
                    showError(c, errorView, inputRow, "只能输入数字");
                    return -2;
                }
                if (h < 0 || h > 23) {
                    showError(c, errorView, inputRow, "小时需在 0–23 之间");
                    hourInput.requestFocus();
                    hourInput.selectAll();
                    return -2;
                }
                if (m < 0 || m > 59) {
                    showError(c, errorView, inputRow, "分钟需在 0–59 之间");
                    minuteInput.requestFocus();
                    minuteInput.selectAll();
                    return -2;
                }
                return h * 60 + m;
            }
        };

        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!inputMode[0]) {
                    // Wheels -> input: prefill from the wheels' resting value.
                    hourInput.setText(two(hourWheel.getTargetValue()));
                    minuteInput.setText(two(minuteWheel.getTargetValue()));
                    clearError.run();
                    wheelPage.setVisibility(View.GONE);
                    inputPage.setVisibility(View.VISIBLE);
                    toggle.setText("滚轮");
                    toggle.setContentDescription("切换到滚轮选择");
                    inputMode[0] = true;
                    hourInput.requestFocus();
                    hourInput.selectAll();
                    InputMethodManager imm = (InputMethodManager)
                            c.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(hourInput, InputMethodManager.SHOW_IMPLICIT);
                    }
                } else {
                    // Input -> wheels: only switch when the typed time is valid.
                    int minutes;
                    try {
                        minutes = readInput.call();
                    } catch (Exception e) {
                        minutes = -2;
                    }
                    if (minutes < 0) return;
                    clearError.run();
                    hideKeyboard(c, panel);
                    inputPage.setVisibility(View.GONE);
                    wheelPage.setVisibility(View.VISIBLE);
                    toggle.setText("输入");
                    toggle.setContentDescription("切换到键盘输入");
                    inputMode[0] = false;
                    hourWheel.animateTo(minutes / 60);
                    minuteWheel.animateTo(minutes % 60);
                }
            }
        });

        confirm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int minutes;
                if (inputMode[0]) {
                    try {
                        minutes = readInput.call();
                    } catch (Exception e) {
                        minutes = -2;
                    }
                    if (minutes < 0) return; // error already shown
                } else {
                    minutes = hourWheel.getTargetValue() * 60
                            + minuteWheel.getTargetValue();
                }
                hideKeyboard(c, panel);
                dialog.dismiss();
                if (cb != null) cb.onTime(minutes);
            }
        });
        minuteInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId,
                                                    KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    confirm.performClick();
                    return true;
                }
                return false;
            }
        });

        // ---- window + entrance ------------------------------------------------
        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screenW = c.getResources().getDisplayMetrics().widthPixels;
            int width = Math.min(screenW, Ui.dpi(c, 560));
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.32f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        dialog.show();

        panel.setAlpha(0f);
        panel.setTranslationY(Ui.dp(c, 56));
        Spring.animate(0f, 1f, Theme.SPRING_STIFFNESS_SOFT, Theme.SPRING_DAMPING_SOFT,
                new Spring.Update() {
                    @Override public void onUpdate(float value) {
                        panel.setAlpha(Math.max(0f, Math.min(1f, value)));
                        panel.setTranslationY(Ui.dp(c, 56) * (1f - value));
                    }
                });
    }

    /**
     * Parse a typed time into minutes since midnight.
     * Accepts "8:30", "08:30", "8：30", "0830", "830", "8时30分", "8时", "8".
     *
     * @return 0–1439, or -2 if the text is not a valid time
     *         (-1 is reserved for the 清除 callback and never returned here).
     */
    public static int parseTime(String s) {
        if (s == null) return -2;
        String t = s.trim()
                .replace('：', ':')
                .replace(" ", "")
                .replace("　", "");
        if (t.isEmpty()) return -2;
        if (t.endsWith("分")) t = t.substring(0, t.length() - 1);
        t = t.replace("时", ":");
        if (t.endsWith(":")) t = t.substring(0, t.length() - 1);
        if (t.isEmpty()) return -2;

        int hour, minute;
        int colon = t.indexOf(':');
        if (colon >= 0) {
            if (t.indexOf(':', colon + 1) >= 0) return -2;
            String hs = t.substring(0, colon);
            String ms = t.substring(colon + 1);
            if (hs.length() < 1 || hs.length() > 2
                    || ms.length() < 1 || ms.length() > 2
                    || !isDigits(hs) || !isDigits(ms)) return -2;
            hour = Integer.parseInt(hs);
            minute = Integer.parseInt(ms);
        } else {
            if (!isDigits(t)) return -2;
            if (t.length() <= 2) {
                hour = Integer.parseInt(t);
                minute = 0;
            } else if (t.length() == 3) {
                hour = Integer.parseInt(t.substring(0, 1));
                minute = Integer.parseInt(t.substring(1));
            } else if (t.length() == 4) {
                hour = Integer.parseInt(t.substring(0, 2));
                minute = Integer.parseInt(t.substring(2));
            } else {
                return -2;
            }
        }
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return -2;
        return hour * 60 + minute;
    }

    /** "08:30" for 510; "" for unset/invalid values. */
    public static String formatTime(int minutes) {
        if (minutes < 0 || minutes > 1439) return "";
        return two(minutes / 60) + ":" + two(minutes % 60);
    }

    // ------------------------------------------------------------------ bits

    private static String two(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }

    private static boolean isDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return s.length() > 0;
    }

    private static EditText numberField(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(ColorUtils.setAlphaComponent(Theme.INK_SECONDARY, 110));
        e.setTextColor(Theme.PURPLE);
        e.setTextSize(30);
        e.setTypeface(Fonts.bold(c));
        e.setGravity(Gravity.CENTER);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        // setInputType resets typeface to system default; re-apply.
        e.setTypeface(Fonts.bold(c));
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        e.setSelectAllOnFocus(true);
        e.setSingleLine(true);
        e.setPadding(Ui.dpi(c, 8), Ui.dpi(c, 8), Ui.dpi(c, 8), Ui.dpi(c, 8));
        e.setBackground(fieldBackground(c, false));
        e.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                v.setBackground(fieldBackground(v.getContext(), hasFocus));
            }
        });
        return e;
    }

    private static GradientDrawable fieldBackground(Context c, boolean focused) {
        return Ui.glassTint(c, 18f,
                ColorUtils.setAlphaComponent(Theme.PURPLE_LIGHT, focused ? 110 : 65),
                ColorUtils.setAlphaComponent(Theme.PURPLE, focused ? 200 : 80));
    }

    private static void showError(Context c, TextView errorView, View shakeTarget,
                                  String message) {
        errorView.setText(message);
        errorView.setVisibility(View.VISIBLE);
        final float amplitude = Ui.dp(c, 9);
        Spring.animate(0f, 1f, 0f, 520f, 0.32f, new Spring.Update() {
            @Override public void onUpdate(float value) {
                float decay = Math.max(0f, 1f - value);
                shakeTarget.setTranslationX(
                        (float) Math.sin(value * Math.PI * 3) * amplitude * decay);
            }
        }, new Spring.Done() {
            @Override public void onDone() { shakeTarget.setTranslationX(0f); }
        });
        if (Build.VERSION.SDK_INT >= 30) {
            shakeTarget.performHapticFeedback(HapticFeedbackConstants.REJECT);
        }
    }

    private static void hideKeyboard(Context c, View anchor) {
        InputMethodManager imm = (InputMethodManager)
                c.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && anchor.getWindowToken() != null) {
            imm.hideSoftInputFromWindow(anchor.getWindowToken(), 0);
        }
    }

    /** Centre selection band: pale purple glass with gold hairlines. */
    private static final class BandView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

        BandView(Context c) {
            super(c);
            fill.setColor(ColorUtils.setAlphaComponent(Theme.PURPLE_LIGHT, 105));
            line.setColor(ColorUtils.setAlphaComponent(Theme.GOLD, 170));
            line.setStrokeWidth(Math.max(1f, Ui.dp(c, 1f)));
        }

        @Override protected void onDraw(Canvas canvas) {
            float r = Ui.dp(getContext(), 14f);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), r, r, fill);
            float inset = Ui.dp(getContext(), 14f);
            float half = line.getStrokeWidth() / 2f;
            canvas.drawLine(inset, half, getWidth() - inset, half, line);
            canvas.drawLine(inset, getHeight() - half,
                    getWidth() - inset, getHeight() - half, line);
        }
    }

    /**
     * One drum. {@code offset} is the fractional selected index; numbers are
     * projected onto a cylinder (vertical compression + scale + alpha falloff
     * with distance from centre) and faded out at both ends.
     */
    private static final class WheelView extends View {
        private final int maxValue;
        private final String unit;
        private final String[] labels;
        private final float itemH;
        private final float baseTextPx;
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fadePaint = new Paint();
        private final Typeface bold;
        private final Typeface regular;
        private Shader fadeTop;
        private Shader fadeBottom;

        private float offset;
        private float rawOffset;        // unclamped drag position (rubber band)
        private int targetValue;        // resting value while animating
        private boolean animating;
        private Spring.Animation animation;
        private VelocityTracker tracker;
        private float lastY;
        private float downY;
        private long downTime;
        private boolean moved;
        private int lastTickValue;

        WheelView(Context c, int maxValue, String unit, int initial) {
            super(c);
            this.bold = Fonts.bold(c);
            this.regular = Fonts.regular(c);
            this.maxValue = maxValue;
            this.unit = unit;
            this.labels = new String[maxValue + 1];
            for (int i = 0; i <= maxValue; i++) labels[i] = two(i);
            this.itemH = Ui.dp(c, ITEM_HEIGHT_DP);
            this.baseTextPx = 22f * c.getResources().getDisplayMetrics().scaledDensity;
            this.offset = clamp(initial);
            this.rawOffset = offset;
            this.targetValue = initial;
            this.lastTickValue = initial;

            textPaint.setTextAlign(Paint.Align.CENTER);
            unitPaint.setTextAlign(Paint.Align.LEFT);
            unitPaint.setTypeface(regular);
            unitPaint.setTextSize(13f * c.getResources().getDisplayMetrics().scaledDensity);
            unitPaint.setColor(ColorUtils.setAlphaComponent(Theme.INK_SECONDARY, 170));

            setFocusable(true);
            setContentDescription(initial + " " + unit);
        }

        int getValue() {
            return clamp(Math.round(offset));
        }

        /** Value the wheel will rest at (target mid-fling, else current). */
        int getTargetValue() {
            return animating ? targetValue : getValue();
        }

        void animateTo(int value) {
            animateTo(value, 0f, Theme.SPRING_STIFFNESS, Theme.SPRING_DAMPING);
        }

        private void animateTo(final int value, float velocityItemsPerSec,
                               float stiffness, float damping) {
            if (animation != null) animation.cancel();
            targetValue = clamp(value);
            animating = true;
            animation = Spring.animate(offset, targetValue, velocityItemsPerSec,
                    stiffness, damping, new Spring.Update() {
                        @Override public void onUpdate(float v) {
                            offset = v;
                            rawOffset = v;
                            tickIfChanged();
                            invalidate();
                        }
                    }, new Spring.Done() {
                        @Override public void onDone() {
                            animating = false;
                            offset = targetValue;
                            rawOffset = offset;
                            invalidate();
                        }
                    });
        }

        private int clamp(int v) {
            return Math.max(0, Math.min(maxValue, v));
        }

        private float rubber(float raw) {
            if (raw < 0f) return raw * 0.35f;
            if (raw > maxValue) return maxValue + (raw - maxValue) * 0.35f;
            return raw;
        }

        private void tickIfChanged() {
            int v = getValue();
            if (v != lastTickValue) {
                lastTickValue = v;
                setContentDescription(v + " " + unit);
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) {
                w = Ui.dpi(getContext(), 96);
            }
            setMeasuredDimension(w, Math.round(itemH * 5));
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            // Fade to the sheet colour (near-opaque glass) at both ends.
            int solid = Color.rgb(Color.red(Theme.GLASS_STRONG),
                    Color.green(Theme.GLASS_STRONG), Color.blue(Theme.GLASS_STRONG));
            int clear = ColorUtils.setAlphaComponent(solid, 0);
            float fadeH = itemH * 1.7f;
            fadeTop = new LinearGradient(0, 0, 0, fadeH,
                    new int[]{solid, clear}, null, Shader.TileMode.CLAMP);
            fadeBottom = new LinearGradient(0, h - fadeH, 0, h,
                    new int[]{clear, solid}, null, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float radius = itemH * 3.2f; // drum radius for the projection
            int centre = Math.round(offset);
            for (int i = centre - 3; i <= centre + 3; i++) {
                if (i < 0 || i > maxValue) continue;
                float dist = i - offset;                 // in rows, signed
                float adist = Math.abs(dist);
                if (adist > 3.05f) continue;
                double theta = (dist * itemH) / radius;  // drum angle
                float y = cy + (float) (radius * Math.sin(theta));
                float squash = (float) Math.cos(theta);  // 1 centre -> ~0.59 edge
                float scale = (1f - Math.min(adist, 3f) * 0.11f) * (0.72f + 0.28f * squash);
                float closeness = Math.max(0f, 1f - adist); // 1 only at centre row

                textPaint.setTypeface(adist < 0.5f ? bold : regular);
                textPaint.setTextSize(baseTextPx * scale);
                int ink = ColorUtils.blendARGB(Theme.INK_SECONDARY, Theme.PURPLE, closeness);
                int alpha = Math.round(255f * (1f - Math.min(adist, 3f) * 0.26f));
                textPaint.setColor(ColorUtils.setAlphaComponent(ink, alpha));

                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float baseline = y - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(labels[i], cx, baseline, textPaint);
            }

            // Unit suffix beside the selected number, inside the band.
            Paint.FontMetrics ufm = unitPaint.getFontMetrics();
            canvas.drawText(unit, cx + Ui.dp(getContext(), 30f),
                    cy - (ufm.ascent + ufm.descent) / 2f, unitPaint);

            // Top / bottom fade.
            float fadeH = itemH * 1.7f;
            fadePaint.setShader(fadeTop);
            canvas.drawRect(0, 0, getWidth(), fadeH, fadePaint);
            fadePaint.setShader(fadeBottom);
            canvas.drawRect(0, getHeight() - fadeH, getWidth(), getHeight(), fadePaint);
            fadePaint.setShader(null);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    if (animation != null) animation.cancel();
                    animating = false;
                    rawOffset = offset;
                    lastY = e.getY();
                    downY = e.getY();
                    downTime = e.getEventTime();
                    moved = false;
                    if (tracker != null) tracker.recycle();
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(e);
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (tracker != null) tracker.addMovement(e);
                    float dy = e.getY() - lastY;
                    lastY = e.getY();
                    if (Math.abs(e.getY() - downY)
                            > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                        moved = true;
                    }
                    rawOffset -= dy / itemH;
                    offset = rubber(rawOffset);
                    tickIfChanged();
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float velocity = 0f; // items per second, + = value increasing
                    if (tracker != null) {
                        tracker.addMovement(e);
                        tracker.computeCurrentVelocity(1000);
                        velocity = -tracker.getYVelocity() / itemH;
                        tracker.recycle();
                        tracker = null;
                    }
                    boolean tap = !moved
                            && e.getEventTime() - downTime < 300
                            && e.getActionMasked() == MotionEvent.ACTION_UP;
                    if (tap) {
                        int tapped = clamp(Math.round(
                                offset + (e.getY() - getHeight() / 2f) / itemH));
                        if (tapped != getValue()) {
                            animateTo(tapped, 0f,
                                    Theme.SPRING_STIFFNESS, Theme.SPRING_DAMPING);
                        } else {
                            animateTo(getValue(), 0f, 260f, 0.85f);
                        }
                        performClick();
                    } else {
                        // Project the fling, then spring-snap with rebound.
                        float capped = Math.max(-24f, Math.min(24f, velocity));
                        int target = clamp(Math.round(offset + capped * 0.28f));
                        if (Math.abs(capped) < 0.6f) {
                            animateTo(clamp(Math.round(offset)), 0f, 260f, 0.82f);
                        } else {
                            animateTo(target, capped, 170f, 0.86f);
                        }
                    }
                    return true;
                }
                default:
                    return super.onTouchEvent(e);
            }
        }

        @Override public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    || keyCode == KeyEvent.KEYCODE_PLUS) {
                animateTo(clamp(getTargetValue() + 1));
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                    || keyCode == KeyEvent.KEYCODE_MINUS) {
                animateTo(clamp(getTargetValue() - 1));
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        @Override protected void onDetachedFromWindow() {
            if (animation != null) animation.cancel();
            if (tracker != null) {
                tracker.recycle();
                tracker = null;
            }
            super.onDetachedFromWindow();
        }
    }
}
