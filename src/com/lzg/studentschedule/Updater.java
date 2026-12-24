package com.lzg.studentschedule;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Self-update without any store: check a JSON manifest on a server,
 * download the APK, hand it to the system installer — or install an APK
 * the user picks from local storage.
 *
 * <p>Update manifest format (served at {@code updateUrl}, HTTPS strongly
 * recommended; cleartext HTTP is blocked by default on targetSdk 34):
 * <pre>{@code
 * {
 *   "versionCode": 4,
 *   "versionName": "0.4",
 *   "apkUrl": "https://example.com/student-schedule-v0.4.apk",
 *   "notes": "更新说明…"
 * }
 * }</pre>
 * An update is offered when {@code versionCode} is greater than the
 * installed app's versionCode.
 *
 * <p>Host-app requirements:
 * <ul>
 *   <li>Manifest permission {@code android.permission.REQUEST_INSTALL_PACKAGES}
 *       (without it {@link #canInstall} can never become true) and
 *       {@code android.permission.INTERNET}.</li>
 *   <li>A FileProvider with authority {@code <package>.fileprovider}
 *       whose file_paths cover both {@code cache-path} (local picks) and
 *       {@code external-files-path} (downloads), e.g.
 *       {@code <cache-path name="cache" path="."/>} and
 *       {@code <external-files-path name="ext" path="."/>}.</li>
 * </ul>
 *
 * <p>All callbacks are delivered on the main thread. Network and file
 * work happens on short-lived background threads.
 */
public final class Updater {
    private Updater() {}

    public static final class UpdateInfo {
        public int versionCode;
        public String versionName;
        public String apkUrl;
        public String notes;

        @Override public String toString() {
            return "UpdateInfo{" + versionName + " (" + versionCode + ") " + apkUrl + "}";
        }
    }

    public interface CheckCallback {
        /** @param hasUpdate true when info.versionCode &gt; installed versionCode. */
        void onResult(UpdateInfo info, boolean hasUpdate);
        void onError(String message);
    }

    public interface Progress {
        /** @param percent 0–100, or -1 when the total size is unknown. */
        void onProgress(int percent);
        void onDone(File apk);
        void onError(String message);
    }

    private static final String MIME_APK = "application/vnd.android.package-archive";
    private static final String USER_AGENT = "NylonEase-Updater/1.0 (Android)";
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_MANIFEST_BYTES = 256 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------- versions

    public static String currentVersionName(Context ctx) {
        PackageInfo info = packageInfo(ctx);
        return info != null && info.versionName != null ? info.versionName : "";
    }

    /** Installed versionCode, or -1 if it cannot be read. */
    public static int currentVersionCode(Context ctx) {
        PackageInfo info = packageInfo(ctx);
        if (info == null) return -1;
        long code = Build.VERSION.SDK_INT >= 28
                ? info.getLongVersionCode() : info.versionCode;
        return code > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) code;
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo packageInfo(Context ctx) {
        if (ctx == null) return null;
        try {
            PackageManager pm = ctx.getPackageManager();
            if (Build.VERSION.SDK_INT >= 33) {
                return pm.getPackageInfo(ctx.getPackageName(),
                        PackageManager.PackageInfoFlags.of(0));
            }
            return pm.getPackageInfo(ctx.getPackageName(), 0);
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- check

    /**
     * Fetch and parse the update manifest, compare with the installed
     * version. An empty {@code updateUrl} fails immediately with a clear
     * "not configured" error so the UI can say so instead of spinning.
     */
    public static void check(final Context ctx, final String updateUrl,
                             final CheckCallback cb) {
        if (cb == null) return;
        if (updateUrl == null || updateUrl.trim().isEmpty()) {
            postError(cb, "未配置更新源地址");
            return;
        }
        if (!isHttpUrl(updateUrl.trim())) {
            postError(cb, "更新源地址无效（需以 http:// 或 https:// 开头）");
            return;
        }
        final Context app = ctx != null ? ctx.getApplicationContext() : null;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection conn = null;
                try {
                    conn = openFollowingRedirects(updateUrl.trim(), 8000, 8000);
                    int code = conn.getResponseCode();
                    if (code != HttpURLConnection.HTTP_OK) {
                        throw new Exception("更新源返回 HTTP " + code);
                    }
                    String body = readFully(conn.getInputStream(), MAX_MANIFEST_BYTES);
                    JSONObject json = new JSONObject(body);
                    UpdateInfo info = new UpdateInfo();
                    info.versionCode = json.optInt("versionCode", -1);
                    info.versionName = json.optString("versionName", "");
                    info.apkUrl = json.optString("apkUrl", "").trim();
                    info.notes = json.optString("notes", "");
                    if (info.versionCode < 0) {
                        throw new Exception("更新源缺少有效的 versionCode");
                    }
                    final boolean hasUpdate = app != null
                            && info.versionCode > currentVersionCode(app);
                    if (hasUpdate && info.apkUrl.isEmpty()) {
                        throw new Exception("更新源缺少 apkUrl");
                    }
                    final UpdateInfo result = info;
                    MAIN.post(new Runnable() {
                        @Override public void run() { cb.onResult(result, hasUpdate); }
                    });
                } catch (final Exception e) {
                    postError(cb, "检查更新失败：" + describe(e));
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }, "updater-check");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------- GitHub Releases

    /** Update source: the author's GitHub repo releases. The primary
     *  channel is the public Atom feed (v1.21): api.github.com limits
     *  unauthenticated calls to 60/hour/IP, which shared campus/NAT
     *  IPs exhaust easily ("GitHub 接口限流"). The API is kept only
     *  as a silent fallback; its failures never reach the user. */
    public static final String GITHUB_LATEST_RELEASE_URL =
            UpdateFeed.API_LATEST_URL;

    /**
     * Check GitHub Releases for a newer formal version. Atom feed
     * first (tag + notes parsed, APK URL built from the naming
     * rule), API as fallback (first .apk asset). Only formal
     * releases (x&gt;=1) with a larger y prompt an update.
     */
    public static void checkGithub(final Context ctx,
                                   final CheckCallback cb) {
        if (cb == null) return;
        final Context app = ctx != null ? ctx.getApplicationContext() : null;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                UpdateInfo info = null;
                try {
                    info = fetchFromAtom();
                } catch (Exception ignored) {
                    // Fall through to the API channel silently.
                }
                if (info == null) {
                    try {
                        info = fetchFromApi();
                    } catch (Exception ignored) {
                        // Both channels failed: friendly message below.
                    }
                }
                if (info == null || info.versionName.isEmpty()) {
                    postError(cb, "网络不太好，稍后再试");
                    return;
                }
                String current = app != null
                        ? currentVersionName(app) : "";
                final boolean hasUpdate =
                        isFormalUpdate(info.versionName, current);
                if (hasUpdate && info.apkUrl.isEmpty()) {
                    postError(cb, "新版本暂时无法下载，稍后再试");
                    return;
                }
                final UpdateInfo result = info;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        cb.onResult(result, hasUpdate);
                    }
                });
            }
        }, "updater-github");
        t.setDaemon(true);
        t.start();
    }

    /** Primary channel: releases.atom (not API-rate-limited). */
    private static UpdateInfo fetchFromAtom() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(UpdateFeed.ATOM_URL, 8000, 8000);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new Exception("atom HTTP " + conn.getResponseCode());
            }
            String body = readFully(conn.getInputStream(),
                    MAX_MANIFEST_BYTES * 4);
            UpdateFeed.Entry e = UpdateFeed.parseAtom(body);
            if (e == null) throw new Exception("atom parse failed");
            UpdateInfo info = new UpdateInfo();
            info.versionName = e.version;
            info.notes = e.notes;
            info.apkUrl = UpdateFeed.apkUrlFor(e.version);
            return info;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Fallback channel: REST API latest release (rate-limited). */
    private static UpdateInfo fetchFromApi() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(
                    UpdateFeed.API_LATEST_URL, 8000, 8000);
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                // Includes 403/429 rate limiting: stay silent, the
                // caller turns total failure into a friendly message.
                throw new Exception("api HTTP " + conn.getResponseCode());
            }
            String body = readFully(conn.getInputStream(),
                    MAX_MANIFEST_BYTES * 4);
            JSONObject json = new JSONObject(body);
            UpdateInfo info = new UpdateInfo();
            info.versionName = json.optString("tag_name", "")
                    .replaceFirst("^[vV]", "").trim();
            info.notes = json.optString("body", "");
            JSONArray assets = json.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "")
                            .toLowerCase(java.util.Locale.US);
                    if (name.endsWith(".apk")) {
                        info.apkUrl = a.optString(
                                "browser_download_url", "").trim();
                        break;
                    }
                }
            }
            if (info.apkUrl.isEmpty() && !info.versionName.isEmpty()) {
                info.apkUrl = UpdateFeed.apkUrlFor(info.versionName);
            }
            return info;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Parse "x.y" (tolerates v-prefix / (beta) suffix). */
    static int[] parseXY(String v) {
        return UpdateFeed.parseXY(v);
    }

    /** True only for a formal (x>=1) release with a larger y. */
    static boolean isFormalUpdate(String remote, String current) {
        return UpdateFeed.isFormalUpdate(remote, current);
    }

    /** Compare dotted numeric versions ("0.10" > "0.9"). */
    static int compareVersions(String a, String b) {
        String[] pa = a.split("[^0-9]+");
        String[] pb = b.split("[^0-9]+");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length && !pa[i].isEmpty()
                    ? Integer.parseInt(pa[i]) : 0;
            int vb = i < pb.length && !pb[i].isEmpty()
                    ? Integer.parseInt(pb[i]) : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    // ------------------------------------------------------------- download

    /**
     * Download an APK to {@code update.apk} in the app-specific external
     * files dir (falling back to cacheDir). Written via a .tmp file and
     * renamed only after the byte count matches Content-Length (when the
     * server sends one) and the ZIP/APK magic bytes check out, so a
     * truncated or HTML error page is never handed to the installer.
     */
    public static void download(final Context ctx, final String apkUrl,
                                final Progress p) {
        if (p == null) return;
        if (apkUrl == null || apkUrl.trim().isEmpty()) {
            postProgressError(p, "未配置安装包下载地址");
            return;
        }
        if (!isHttpUrl(apkUrl.trim())) {
            postProgressError(p, "安装包下载地址无效（需以 http:// 或 https:// 开头）");
            return;
        }
        final Context app = ctx != null ? ctx.getApplicationContext() : null;
        if (app == null) {
            postProgressError(p, "无法下载：Context 为空");
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection conn = null;
                File tmp = null;
                try {
                    File dir = app.getExternalFilesDir(null);
                    if (dir == null) dir = app.getCacheDir();
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new Exception("无法创建下载目录");
                    }
                    File dest = new File(dir, "update.apk");
                    tmp = new File(dir, "update.apk.tmp");

                    conn = openFollowingRedirects(apkUrl.trim(), 10000, 30000);
                    int code = conn.getResponseCode();
                    if (code != HttpURLConnection.HTTP_OK) {
                        throw new Exception("下载失败，服务器返回 HTTP " + code);
                    }
                    long total = conn.getContentLengthLong();
                    long written = copyWithProgress(
                            conn.getInputStream(), tmp, total, p);
                    if (total > 0 && written != total) {
                        throw new Exception("下载不完整（" + written + " / " + total + " 字节）");
                    }
                    finishApkFile(tmp, dest);
                    tmp = null; // renamed; nothing to clean up
                    final File apk = dest;
                    MAIN.post(new Runnable() {
                        @Override public void run() {
                            p.onProgress(100);
                            p.onDone(apk);
                        }
                    });
                } catch (final Exception e) {
                    if (tmp != null && tmp.exists()) tmp.delete();
                    postProgressError(p, describe(e));
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }, "updater-download");
        t.setDaemon(true);
        t.start();
    }

    // -------------------------------------------------------------- install

    /** Whether the system currently allows this app to install packages. */
    public static boolean canInstall(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < 26) return true;
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    /**
     * Launch the system installer for {@code apk}. If the "install unknown
     * apps" permission is missing, sends the user to the per-app settings
     * page with a Toast explaining why (call again after they return —
     * e.g. from onResume, guarded by {@link #canInstall}).
     *
     * <p>Uses FileProvider authority {@code <package>.fileprovider}.
     */
    public static void installApk(final Activity activity, File apk) {
        if (activity == null) return;
        if (apk == null || !apk.exists() || apk.length() == 0) {
            toast(activity, "安装包不存在或已损坏");
            return;
        }
        if (!canInstall(activity)) {
            toast(activity, "请先允许「安装未知应用」，然后重新点击安装");
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            settings.setData(Uri.parse("package:" + activity.getPackageName()));
            try {
                activity.startActivity(settings);
            } catch (ActivityNotFoundException e) {
                try {
                    activity.startActivity(
                            new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
                } catch (ActivityNotFoundException ignored) {
                    toast(activity, "无法打开系统设置，请手动允许安装未知应用");
                }
            }
            return;
        }
        Uri uri;
        try {
            uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apk);
        } catch (IllegalArgumentException e) {
            // Authority not registered, or apk path not covered by file_paths.
            toast(activity, "无法打开安装包（FileProvider 未正确配置）");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, MIME_APK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newUri(
                activity.getContentResolver(), "apk", uri));
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast(activity, "未找到可用的安装程序");
        }
    }

    /** Let the user pick an APK from local storage (result via onActivityResult). */
    public static void pickLocalApk(Activity activity, int requestCode) {
        if (activity == null) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        // File managers label APKs inconsistently; accept the common ones.
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                MIME_APK, "application/octet-stream", "application/zip"});
        try {
            activity.startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            toast(activity, "未找到可用的文件选择器");
        }
    }

    /**
     * Copy a picked document into cacheDir as {@code update_local.apk}
     * (content Uris cannot be handed to the installer directly), validate
     * it looks like an APK, then {@link #installApk}. {@code onDone} fires
     * with the copied file just before the installer is launched;
     * {@code p} may be null if the caller only wants the install.
     */
    public static void installFromUri(final Activity activity, final Uri uri,
                                      final Progress p) {
        if (activity == null) return;
        if (uri == null) {
            if (p != null) postProgressError(p, "未选择文件");
            return;
        }
        final Context app = activity.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                File tmp = null;
                try {
                    File dir = app.getCacheDir();
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new Exception("无法创建缓存目录");
                    }
                    File dest = new File(dir, "update_local.apk");
                    tmp = new File(dir, "update_local.apk.tmp");

                    long total = querySize(app, uri);
                    InputStream in = app.getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("无法打开所选文件");
                    long written = copyWithProgress(in, tmp, total, p);
                    if (total > 0 && written != total) {
                        throw new Exception("文件复制不完整");
                    }
                    finishApkFile(tmp, dest);
                    tmp = null;
                    final File apk = dest;
                    MAIN.post(new Runnable() {
                        @Override public void run() {
                            if (p != null) {
                                p.onProgress(100);
                                p.onDone(apk);
                            }
                            if (!activity.isFinishing() && !activity.isDestroyed()) {
                                installApk(activity, apk);
                            }
                        }
                    });
                } catch (final Exception e) {
                    if (tmp != null && tmp.exists()) tmp.delete();
                    if (p != null) {
                        postProgressError(p, "安装失败：" + describe(e));
                    } else {
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                toast(activity, "安装失败：" + describe(e));
                            }
                        });
                    }
                }
            }
        }, "updater-local");
        t.setDaemon(true);
        t.start();
    }

    // ----------------------------------------------------------------- bits

    private static boolean isHttpUrl(String url) {
        String lower = url.toLowerCase(java.util.Locale.US);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    /**
     * GET connection with manual redirect following (HttpURLConnection
     * refuses http→https hops, which CDNs commonly use). Caller must
     * disconnect. Response code is left for the caller to check.
     */
    private static HttpURLConnection openFollowingRedirects(
            String url, int connectTimeoutMs, int readTimeoutMs) throws Exception {
        URL current = new URL(url);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = (HttpURLConnection) current.openConnection();
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json, */*");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new Exception("服务器重定向缺少目标地址");
                }
                current = new URL(current, location.trim());
                if (!"http".equals(current.getProtocol())
                        && !"https".equals(current.getProtocol())) {
                    throw new Exception("重定向到不支持的协议：" + current.getProtocol());
                }
                continue;
            }
            return conn;
        }
        throw new Exception("重定向次数过多");
    }

    private static String readFully(InputStream in, int maxBytes) throws Exception {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                if (out.size() > maxBytes) {
                    throw new Exception("更新源内容过大");
                }
            }
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    /**
     * Stream {@code in} to {@code tmp}, reporting throttled progress
     * (-1 once when the total is unknown). Returns bytes written.
     * Rejects non-APK content via the ZIP magic bytes ("PK").
     */
    private static long copyWithProgress(InputStream in, File tmp, long total,
                                         final Progress p) throws Exception {
        OutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[16 * 1024];
            long written = 0;
            int lastPercent = Integer.MIN_VALUE;
            int firstByte = -1, secondByte = -1;
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n == 0) continue;
                if (firstByte < 0) {
                    firstByte = buf[0] & 0xFF;
                    if (n > 1) secondByte = buf[1] & 0xFF;
                } else if (secondByte < 0) {
                    secondByte = buf[0] & 0xFF;
                }
                out.write(buf, 0, n);
                written += n;
                if (p != null) {
                    int percent = total > 0
                            ? (int) Math.min(100, written * 100 / total) : -1;
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        final int report = percent;
                        MAIN.post(new Runnable() {
                            @Override public void run() { p.onProgress(report); }
                        });
                    }
                }
            }
            out.flush();
            if (written == 0) throw new Exception("文件为空");
            if (firstByte != 'P' || secondByte != 'K') {
                throw new Exception("下载内容不是有效的安装包");
            }
            return written;
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            if (out != null) {
                try { out.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** Atomically-ish replace dest with the verified tmp file. */
    private static void finishApkFile(File tmp, File dest) throws Exception {
        if (dest.exists() && !dest.delete()) {
            throw new Exception("无法替换旧安装包");
        }
        if (!tmp.renameTo(dest)) {
            throw new Exception("无法保存安装包");
        }
    }

    private static long querySize(Context ctx, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(
                    uri, new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx);
            }
        } catch (Exception ignored) {
            // Size is best-effort; progress just reports -1 without it.
        } finally {
            if (cursor != null) cursor.close();
        }
        return -1;
    }

    private static String describe(Exception e) {
        String msg = e.getMessage();
        if (msg != null && !msg.trim().isEmpty()) return msg;
        return e.getClass().getSimpleName();
    }

    private static void postError(final CheckCallback cb, final String message) {
        MAIN.post(new Runnable() {
            @Override public void run() { cb.onError(message); }
        });
    }

    private static void postProgressError(final Progress p, final String message) {
        MAIN.post(new Runnable() {
            @Override public void run() { p.onError(message); }
        });
    }

    private static void toast(Context ctx, String message) {
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show();
    }
}
