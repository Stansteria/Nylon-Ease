package com.lzg.studentschedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Anonymous install statistics (v0.18), visible only to the author.
 *
 * On first launch a random UUID is generated and stored locally; it is
 * not derived from any personal information or device identifier
 * (no IMEI / Android ID / account). At most once per calendar day the
 * app POSTs {id, appVersion, platform} to {@link #ENDPOINT} so the
 * author can count installs / daily actives on his own server
 * (see stats-server/ for the Cloudflare Worker that receives this).
 *
 * v1.20 hardening (1.19 ping never arrived from the author's phone
 * although the Worker and the domain were reachable): ping() is now
 * called from both onCreate and onResume, failures retry up to 3
 * attempts with backoff, the request uses fixed-length streaming, an
 * explicit User-Agent and fully drains the response body, and the
 * latest outcome (time / HTTP code / exception type) is recorded in
 * prefs so the settings page can show it for diagnosis. Still
 * fire-and-forget: stats must never affect using the app.
 */
public final class AnonymousStats {
    private AnonymousStats() {}

    static final String ENDPOINT =
            "https://nylon-ease-stats.stansteria.workers.dev/ping";

    private static final String PREFS = "anonymous_stats";
    private static final String KEY_ID = "install_id";
    private static final String KEY_LAST_DAY = "last_ping_day";
    private static final String KEY_STATUS = "last_status";
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static final int MAX_ATTEMPTS = 3;

    /** Fire-and-forget daily ping; safe to call on every launch/resume. */
    public static void ping(final Context ctx) {
        if (ENDPOINT == null || ENDPOINT.trim().isEmpty()) return;
        final Context app = ctx.getApplicationContext();
        // Cheap same-day check on the calling thread so onResume
        // doesn't spawn a thread every time after success.
        SharedPreferences prefs = app.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        if (today().equals(prefs.getString(KEY_LAST_DAY, ""))) return;
        if (!IN_FLIGHT.compareAndSet(false, true)) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    report(app);
                } finally {
                    IN_FLIGHT.set(false);
                }
            }
        }).start();
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date());
    }

    private static String clock() {
        return new SimpleDateFormat("HH:mm", Locale.US)
                .format(new Date());
    }

    private static void report(Context app) {
        SharedPreferences prefs = app.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        String today = today();
        if (today.equals(prefs.getString(KEY_LAST_DAY, ""))) return;
        String id = prefs.getString(KEY_ID, "");
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_ID, id).apply();
        }
        String version = "unknown";
        try {
            PackageInfo info = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0);
            if (info.versionName != null) version = info.versionName;
        } catch (Exception ignored) {
        }
        String json = "{\"id\":\"" + id
                + "\",\"appVersion\":\"" + version
                + "\",\"platform\":\"android\"}";
        byte[] body = json.getBytes(StandardCharsets.UTF_8);

        String lastFailure = "未知错误";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection)
                        new URL(ENDPOINT).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setDoOutput(true);
                conn.setUseCaches(false);
                conn.setFixedLengthStreamingMode(body.length);
                conn.setRequestProperty("Content-Type",
                        "application/json; charset=utf-8");
                conn.setRequestProperty("User-Agent",
                        "NylonEase/" + version + " (Android)");
                OutputStream os = conn.getOutputStream();
                os.write(body);
                os.close();
                int code = conn.getResponseCode();
                drain(code >= 400 ? conn.getErrorStream()
                        : conn.getInputStream());
                if (code >= 200 && code < 300) {
                    prefs.edit()
                            .putString(KEY_LAST_DAY, today)
                            .putString(KEY_STATUS,
                                    "成功 " + clock() + "（HTTP " + code + "）")
                            .apply();
                    return;
                }
                lastFailure = "HTTP " + code;
            } catch (Exception e) {
                lastFailure = e.getClass().getSimpleName()
                        + (e.getMessage() != null
                                ? ": " + trim(e.getMessage()) : "");
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (attempt < MAX_ATTEMPTS) {
                try {
                    Thread.sleep(attempt == 1 ? 2000 : 5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        prefs.edit()
                .putString(KEY_STATUS,
                        "失败 " + clock() + "（" + lastFailure + "）")
                .apply();
    }

    private static String trim(String s) {
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    private static void drain(InputStream in) {
        if (in == null) return;
        try {
            byte[] buf = new byte[1024];
            ByteArrayOutputStream sink = new ByteArrayOutputStream();
            int n;
            while ((n = in.read(buf)) > 0) sink.write(buf, 0, n);
            in.close();
        } catch (Exception ignored) {
        }
    }

    /** One-line status for the settings page, e.g. 成功 01:40（HTTP 200）. */
    public static String statusLine(Context ctx) {
        SharedPreferences prefs = ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String s = prefs.getString(KEY_STATUS, "");
        return "统计上报：" + (s == null || s.isEmpty() ? "尚未上报" : s);
    }
}
