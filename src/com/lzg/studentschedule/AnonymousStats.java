package com.lzg.studentschedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Anonymous install statistics (v0.18), visible only to the author.
 *
 * On first launch a random UUID is generated and stored locally; it is
 * not derived from any personal information or device identifier
 * (no IMEI / Android ID / account). At most once per calendar day the
 * app POSTs {id, appVersion, platform} to {@link #ENDPOINTS} so the
 * author can count installs / daily actives on his own server
 * (see stats-server/ for the Cloudflare Worker that receives this).
 *
 * v1.20 hardening (1.19 ping never arrived from the author's phone
 * although the Worker and the domain were reachable): ping() is now
 * called from both onCreate and onResume, failures retry up to 3
 * attempts with backoff, the request uses fixed-length streaming, an
 * explicit User-Agent and fully drains the response body, and the
 * v1.22: ping goes through Net (OkHttp, IPv4-first DNS) after the
 * campus-network IPv6 blackhole timed out HttpURLConnection.
 * v1.23: workers.dev still timed out on the author's phone even on
 * mobile data, so pages.dev is primary and workers.dev is fallback.
 * latest outcome (time / HTTP code / exception type) is recorded in
 * prefs so the settings page can show it for diagnosis. Still
 * fire-and-forget: stats must never affect using the app.
 */
public final class AnonymousStats {
    private AnonymousStats() {}

    /** Primary first, fallback second; tried in order with retries. */
    static final String[] ENDPOINTS = {
            "https://nylon-ease-stats.pages.dev/ping",
            "https://nylon-ease-stats.stansteria.workers.dev/ping",
    };

    private static final String PREFS = "anonymous_stats";
    private static final String KEY_ID = "install_id";
    private static final String KEY_LAST_DAY = "last_ping_day";
    private static final String KEY_LAST_VERSION = "last_ping_version";
    private static final String KEY_STATUS = "last_status";
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static final int MAX_ATTEMPTS = 3;

    /** Fire-and-forget daily ping; safe to call on every launch/resume. */
    public static void ping(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        // Beta builds never report (author's rule): the dashboard
        // only ever shows formal releases.
        if (currentVersion(app).toLowerCase(Locale.US).contains("beta")) {
            return;
        }
        // Cheap same-day check on the calling thread so onResume
        // doesn't spawn a thread every time after success.
        SharedPreferences prefs = app.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        // Report once per day, and again right after an update so
        // the dashboard's version distribution stays current.
        if (today().equals(prefs.getString(KEY_LAST_DAY, ""))
                && currentVersion(app).equals(
                        prefs.getString(KEY_LAST_VERSION, ""))) return;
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

    private static String currentVersion(Context app) {
        try {
            PackageInfo info = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0);
            if (info.versionName != null) return info.versionName;
        } catch (Exception ignored) {
        }
        return "unknown";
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
        String version = currentVersion(app);
        if (version.toLowerCase(Locale.US).contains("beta")) return;
        if (today.equals(prefs.getString(KEY_LAST_DAY, ""))
                && version.equals(
                        prefs.getString(KEY_LAST_VERSION, ""))) return;
        String id = prefs.getString(KEY_ID, "");
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(KEY_ID, id).apply();
        }
        String json = "{\"id\":\"" + id
                + "\",\"appVersion\":\"" + version
                + "\",\"platform\":\"android\"}";
        byte[] body = json.getBytes(StandardCharsets.UTF_8);

        String lastFailure = "未知错误";
        for (String endpoint : ENDPOINTS) {
          String host = "";
          try { host = new URL(endpoint).getHost(); } catch (Exception ignored) {}
          for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                Request req = new Request.Builder()
                        .url(endpoint)
                        .header("User-Agent",
                                "NylonEase/" + version + " (Android)")
                        .post(RequestBody.create(body,
                                MediaType.get(
                                        "application/json; charset=utf-8")))
                        .build();
                try (Response resp = Net.client().newCall(req).execute()) {
                    int code = resp.code();
                    if (resp.body() != null) resp.body().string();
                    if (code >= 200 && code < 300) {
                        prefs.edit()
                                .putString(KEY_LAST_DAY, today)
                                .putString(KEY_LAST_VERSION, version)
                                .putString(KEY_STATUS,
                                        "成功 " + clock()
                                                + "（HTTP " + code
                                                + " @ " + host + "）")
                                .apply();
                        return;
                    }
                    lastFailure = "HTTP " + code + " @ " + host;
                }
            } catch (Exception e) {
                lastFailure = e.getClass().getSimpleName()
                        + (e.getMessage() != null
                                ? ": " + trim(e.getMessage()) : "")
                        + " @ " + host;
            }
            if (attempt < MAX_ATTEMPTS) {
                try {
                    Thread.sleep(attempt == 1 ? 2000 : 5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    prefs.edit()
                            .putString(KEY_STATUS,
                                    "失败 " + clock() + "（" + lastFailure + "）")
                            .apply();
                    return;
                }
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
}
