package com.lzg.studentschedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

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
 * ENDPOINT points at the author's deployed Cloudflare Worker
 * (stats-server/); while empty this would silently do nothing.
 * Failures are swallowed and simply retried on a later day/launch.
 * No secret of any kind lives in the app; the stats-reading key
 * exists only as a server-side environment variable.
 */
public final class AnonymousStats {
    private AnonymousStats() {}

    /**
     * Author's stats endpoint, e.g.
     * "https://nylon-ease-stats.<account>.workers.dev/ping".
     * Leave empty to disable reporting entirely.
     */
    static final String ENDPOINT = "https://nylon-ease-stats.stansteria.workers.dev/ping";

    private static final String PREFS = "anonymous_stats";
    private static final String KEY_ID = "install_id";
    private static final String KEY_LAST_DAY = "last_ping_day";

    /** Fire-and-forget daily ping; safe to call on every launch. */
    public static void ping(final Context ctx) {
        if (ENDPOINT == null || ENDPOINT.trim().isEmpty()) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    SharedPreferences prefs = app.getSharedPreferences(
                            PREFS, Context.MODE_PRIVATE);
                    String today = new SimpleDateFormat("yyyy-MM-dd",
                            Locale.US).format(new Date());
                    if (today.equals(prefs.getString(KEY_LAST_DAY, ""))) {
                        return; // already reported today
                    }
                    String id = prefs.getString(KEY_ID, "");
                    if (id == null || id.isEmpty()) {
                        id = UUID.randomUUID().toString();
                        prefs.edit().putString(KEY_ID, id).apply();
                    }
                    String version = "unknown";
                    try {
                        PackageInfo info = app.getPackageManager()
                                .getPackageInfo(app.getPackageName(), 0);
                        if (info.versionName != null) {
                            version = info.versionName;
                        }
                    } catch (Exception ignored) {
                    }
                    String json = "{\"id\":\"" + id
                            + "\",\"appVersion\":\"" + version
                            + "\",\"platform\":\"android\"}";
                    HttpURLConnection conn = (HttpURLConnection)
                            new URL(ENDPOINT).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type",
                            "application/json");
                    byte[] body = json.getBytes(StandardCharsets.UTF_8);
                    OutputStream os = conn.getOutputStream();
                    os.write(body);
                    os.close();
                    int code = conn.getResponseCode();
                    conn.disconnect();
                    if (code >= 200 && code < 300) {
                        prefs.edit().putString(KEY_LAST_DAY, today)
                                .apply();
                    }
                } catch (Exception ignored) {
                    // Silent: stats must never affect using the app.
                }
            }
        }).start();
    }
}
