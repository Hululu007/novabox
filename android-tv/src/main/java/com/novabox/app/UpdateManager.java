// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.novabox.app;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Separate network queue; installs only an official same-signed newer APK after explicit user action. */
final class UpdateManager {
    static final class Release extends UpdateRelease {
        Release(JSONObject o, String channel, boolean mobile) throws Exception {
            super(o, channel, mobile);
        }
    }

    private static UpdateManager instance;

    static synchronized UpdateManager get(Context c) {
        if (instance == null) instance = new UpdateManager(c.getApplicationContext());
        return instance;
    }

    final Context context;
    final SharedPreferences prefs;
    final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    r -> {
                        Thread t =
                                new Thread(
                                        () -> {
                                            try {
                                                android.os.Process.setThreadPriority(
                                                        android.os.Process
                                                                .THREAD_PRIORITY_BACKGROUND);
                                            } catch (Throwable ignored) {
                                            }
                                            r.run();
                                        },
                                        "tv-update-check");
                        t.setDaemon(true);
                        return t;
                    });
    final Handler main = new Handler(Looper.getMainLooper());
    volatile Release available;
    volatile String message = "尚未检查更新";
    volatile boolean busy;
    volatile int percent = -1;
    private volatile boolean cancel;
    private volatile HttpURLConnection activeConnection;
    private Runnable listener;
    private long noticedCode;

    boolean cancelled() {
        return cancel;
    }

    void resetCancellation() {
        cancel = false;
    }

    interface Connector {
        HttpURLConnection open(String address, long offset) throws Exception;
    }

    final Connector connector;

    private UpdateManager(Context c) {
        this(c, c.getSharedPreferences("updates", 0), UpdateManager::open);
    }

    UpdateManager(Context c, SharedPreferences preferences, Connector connection) {
        context = c;
        prefs = preferences;
        connector = connection;
        int code = installedCode(c), old = prefs.getInt("installed_code", code);
        if (code > old) {
            prefs.edit()
                    .putString("result", "已升级至 " + installedVersion(context) + "。" + bridgeNote())
                    .remove("download_sha")
                    .remove("pending_code")
                    .apply();
            apk().delete();
            cleanupStagedInstallApks();
        } else if (prefs.contains("pending_code"))
            prefs.edit()
                    .putString("result", "上次安装未完成，当前版本仍可使用。可重新选择安装。")
                    .remove("pending_code")
                    .apply();
        prefs.edit().putInt("installed_code", code).apply();
        try {
            available =
                    new Release(
                            new JSONObject(prefs.getString("metadata", "")),
                            channel(),
                            mobileEdition());
        } catch (Exception ignored) {
        }
        if (available != null
                && (available.code <= code || available.minSdk > Build.VERSION.SDK_INT))
            available = null;
        message = prefs.getString("result", "尚未检查更新");
    }

    static int installedCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    private boolean mobileEdition() {
        return mobileEdition(context);
    }

    private static boolean mobileEdition(Context context) {
        try {
            android.content.pm.ApplicationInfo info =
                    context.getPackageManager()
                            .getApplicationInfo(
                                    context.getPackageName(), PackageManager.GET_META_DATA);
            return UpdatePolicy.mobileEdition(
                    info.metaData == null
                            ? null
                            : info.metaData.getString("com.novabox.app.EDITION"));
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException("无法识别安装版本", e);
        }
    }

    String channel() {
        return prefs.getString("channel", "preview");
    }

    boolean preferGithub() {
        return prefs.getBoolean("prefer_github", false);
    }

    synchronized void setPreferGithub(boolean prefer) {
        if (prefer == preferGithub()) return;
        prefs.edit().putBoolean("prefer_github", prefer).apply();
        changed();
    }

    String mode() {
        return prefs.getString("mode", "notify");
    }

    static String installedVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "未知";
        }
    }

    String bridgeNote() {
        return "配置、收藏与观看记录保留在本机。";
    }

    synchronized void listen(Runnable callback) {
        listener = callback;
    }

    private void changed() {
        main.post(
                () -> {
                    Runnable callback;
                    synchronized (this) {
                        callback = listener;
                    }
                    if (callback != null) callback.run();
                });
    }

    File folder() {
        File f = new File(context.getCacheDir(), "updates");
        f.mkdirs();
        return f;
    }

    File apk() {
        return new File(folder(), "release.apk");
    }

    boolean ready() {
        Release r = available;
        return r != null
                && r.code > installedCode(context)
                && apk().isFile()
                && apk().length() == r.size
                && r.sha.equals(prefs.getString("download_sha", ""));
    }

    boolean consumeNotice() {
        Release r = available;
        if (r == null
                || r.code <= installedCode(context)
                || noticedCode == r.code
                || "off".equals(mode())) return false;
        noticedCode = r.code;
        return true;
    }

    void setMode(String value) {
        if (!Arrays.asList("notify", "download", "off").contains(value)) return;
        prefs.edit().putString("mode", value).apply();
        if ("off".equals(value)) cancel = true;
        changed();
    }

    synchronized boolean setChannel(String value) {
        if (busy || !Arrays.asList("stable", "preview").contains(value)) return false;
        prefs.edit()
                .putString("channel", value)
                .remove("metadata")
                .remove("download_sha")
                .remove("last_attempt")
                .apply();
        available = null;
        apk().delete();
        cleanupStagedInstallApks();
        new File(folder(), "release.part").delete();
        prefs.edit().remove("partial_sha").apply();
        noticedCode = 0;
        message = "渠道已切换，请检查更新";
        changed();
        return true;
    }

    void automatic() {
        automatic(null);
    }

    boolean automatic(Runnable onFinished) {
        if (!"off".equals(mode())
                && System.currentTimeMillis() - prefs.getLong("last_attempt", 0)
                        >= 6 * 60 * 60 * 1000L) {
            return check(false, onFinished);
        }
        return false;
    }

    synchronized void check(boolean manual) {
        check(manual, null);
    }

    synchronized boolean check(boolean manual, final Runnable onFinished) {
        if (busy) return false;
        busy = true;
        cancel = false;
        message = "正在检查更新…";
        percent = -1;
        changed();
        final String channel = channel();
        prefs.edit().putLong("last_attempt", System.currentTimeMillis()).apply();
        worker.execute(
                () -> {
                    try {
                        JSONObject data = readRelease(channel);
                        Release r = new Release(data, channel, mobileEdition());
                        if (cancel) throw new InterruptedIOException();
                        if (!UpdatePolicy.newer(r.code, installedCode(context))) {
                            clearOffer();
                            message = "当前渠道暂无更高版本（本机 " + installedVersion(context) + "）";
                        } else if (r.minSdk > Build.VERSION.SDK_INT) {
                            clearOffer();
                            message = "发现新版，但其系统版本要求不适合本机，已停止下载";
                        } else {
                            available = r;
                            message = "发现新版 " + r.version;
                            prefs.edit().putString("metadata", data.toString()).apply();
                            if ("download".equals(mode()) && !ready()) downloadFile(r);
                        }
                    } catch (InterruptedIOException e) {
                        message = cancel ? "已取消，当前版本不受影响" : "网络连接超时；若已有下载进度，再次下载可继续";
                    } catch (Exception e) {
                        message = "检查或下载失败，请检查网络后重试；现有版本仍可使用";
                        AppLog.w("UpdateManager", "Check failed", e);
                    } finally {
                        busy = false;
                        percent = -1;
                        changed();
                        if (onFinished != null) {
                            try {
                                onFinished.run();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
        return true;
    }

    synchronized void download() {
        if (busy || available == null) return;
        Release r = available;
        if (r.minSdk > Build.VERSION.SDK_INT || r.code <= installedCode(context)) return;
        busy = true;
        cancel = false;
        worker.execute(
                () -> {
                    try {
                        downloadFile(r);
                    } catch (InterruptedIOException e) {
                        message = cancel ? "下载已取消" : "下载超时，已保留进度，可再次下载继续";
                    } catch (Exception e) {
                        message = "下载或校验失败，未安装。请重试或从官方发布页下载";
                        AppLog.w("UpdateManager", "Download failed", e);
                    } finally {
                        busy = false;
                        percent = -1;
                        changed();
                    }
                });
    }

    private void clearOffer() {
        available = null;
        prefs.edit().remove("metadata").remove("download_sha").apply();
        apk().delete();
        cleanupStagedInstallApks();
    }

    void cleanupStagedInstallApks() {
        try {
            File extCache = context.getExternalCacheDir();
            if (extCache != null) {
                new File(new File(extCache, "updates"), "release.apk").delete();
                new File(new File(extCache, "updates"), "release.apk.tmp").delete();
                new File(new File(extCache, "updates"), "pushed.apk").delete();
                new File(new File(extCache, "updates"), "pushed.apk.tmp").delete();
            }
        } catch (Throwable ignored) {
        }
        try {
            File extDl = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (extDl != null) {
                new File(extDl, "NovaBox-update.apk").delete();
                new File(extDl, "NovaBox-update.apk.tmp").delete();
                new File(extDl, "NovaBox-pushed.apk").delete();
                new File(extDl, "NovaBox-pushed.apk.tmp").delete();
            }
        } catch (Throwable ignored) {
        }
    }

    void cancel() {
        cancel = true;
        HttpURLConnection active = activeConnection;
        if (active != null) workerCancel(active);
        message = "正在取消…";
        changed();
    }

    private void workerCancel(HttpURLConnection active) {
        new Thread(active::disconnect, "NovaBox-cancel-update").start();
    }

    private void downloadFile(Release r) throws Exception {
        if (folder().getUsableSpace() < r.size + 16 * 1024 * 1024L) throw new IOException("space");
        File part = new File(folder(), "release.part");
        if (!r.sha.equals(prefs.getString("partial_sha", "")) || part.length() > r.size) {
            part.delete();
            prefs.edit().putString("partial_sha", r.sha).apply();
        }
        percent = (int) (part.length() * 100 / r.size);
        boolean verified = false;
        try {
            Exception failure = null;
            boolean valid = false;
            String[] sources = UpdatePolicy.reorderDownloads(r.downloads, preferGithub());
            for (int source = 0; source < sources.length && !valid; source++) {
                for (int attempt = 0; attempt < 2 && part.length() < r.size; attempt++) {
                    if (cancel) throw new InterruptedIOException();
                    long beforeLen = part.length();
                    message =
                            (sources[source].startsWith(UpdatePolicy.MIRROR)
                                            ? "正在从镜像站下载 "
                                            : "正在从 GitHub 下载 ")
                                    + r.version;
                    changed();
                    try {
                        transfer(r, part, sources[source]);
                        failure = null;
                    } catch (IOException e) {
                        failure = e;
                        if (cancel) throw new InterruptedIOException();
                        String errMsg = e.getMessage() == null ? "" : e.getMessage();
                        if (beforeLen > 0
                                && (errMsg.contains("range")
                                        || errMsg.contains("size")
                                        || errMsg.contains("limit")
                                        || errMsg.contains("HTTP 416"))) {
                            part.delete();
                            percent = 0;
                            continue;
                        }
                        if (errMsg.contains("404")) break;
                        if (sources.length > 1
                                && source == 0
                                && attempt == 0
                                && part.length() == beforeLen) {
                            break;
                        }
                    }
                }
                if (part.length() == r.size) {
                    try {
                        verifyApk(context, part, r);
                        valid = true;
                    } catch (Exception e) {
                        failure = e;
                        if (!part.delete()) throw new IOException("discard invalid APK", e);
                    }
                }
            }
            if (!valid) {
                if (failure != null) throw failure;
                throw new IOException("short download");
            }
            if (cancel) throw new InterruptedIOException();
            if (apk().exists() && !apk().delete()) throw new IOException("replace");
            if (!part.renameTo(apk())) throw new IOException("rename");
            prefs.edit().putString("download_sha", r.sha).remove("partial_sha").apply();
            message = "新版已下载并校验，选择“安装已下载版本”继续";
            verified = true;
        } finally {
            if (cancel) {
                part.delete();
                prefs.edit().remove("partial_sha").apply();
            }
            if (!verified && !cancel && part.exists()) message = "下载中断，已保留进度，可再次下载继续";
        }
    }

    private void transfer(Release r, File part, String address) throws Exception {
        long offset = part.length();
        HttpURLConnection conn = connector.open(address, offset);
        activeConnection = conn;
        try {
            long start =
                    UpdatePolicy.resumeOffset(
                            offset,
                            conn.getResponseCode(),
                            conn.getHeaderField("Content-Range"),
                            r.size);
            long declared =
                    Build.VERSION.SDK_INT >= 24
                            ? conn.getContentLengthLong()
                            : conn.getContentLength();
            if (declared > 0 && declared != r.size - start) throw new IOException("size");
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 128 * 1024);
                    OutputStream out =
                            new BufferedOutputStream(
                                    new FileOutputStream(part, start > 0), 128 * 1024)) {
                byte[] bytes = new byte[128 * 1024];
                long total = start;
                int n, last = -1;
                while ((n = in.read(bytes)) != -1) {
                    if (cancel) throw new InterruptedIOException();
                    total += n;
                    if (total > r.size) throw new IOException("limit");
                    out.write(bytes, 0, n);
                    int now = (int) (total * 100 / r.size);
                    if (now != last) {
                        last = now;
                        percent = now;
                        changed();
                    }
                }
                out.flush();
                if (total != r.size) throw new IOException("short download");
            }
        } finally {
            activeConnection = null;
            conn.disconnect();
        }
    }

    static void verifyApk(Context c, File file, Release r) throws Exception {
        if (file.length() != r.size || !sha(file).equals(r.sha)) throw new IOException("digest");
        PackageManager pm = c.getPackageManager();
        int flags =
                Build.VERSION.SDK_INT >= 28
                        ? PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES
                        : PackageManager.GET_SIGNATURES;
        PackageInfo next =
                pm.getPackageArchiveInfo(
                        file.getAbsolutePath(), flags | PackageManager.GET_META_DATA);
        PackageInfo current = pm.getPackageInfo(c.getPackageName(), flags);
        if (next == null
                || !c.getPackageName().equals(next.packageName)
                || next.versionCode != r.code
                || next.versionCode <= current.versionCode
                || !r.version.equals(next.versionName)
                || next.applicationInfo == null
                || (Build.VERSION.SDK_INT >= 24
                        && (next.applicationInfo.minSdkVersion != r.minSdk
                                || next.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)))
            throw new IOException("package identity or compatibility");
        boolean nextMobile =
                UpdatePolicy.mobileEdition(
                        next.applicationInfo.metaData == null
                                ? null
                                : next.applicationInfo.metaData.getString(
                                        "com.novabox.app.EDITION"));
        if (nextMobile != mobileEdition(c)) throw new IOException("安装包类型不匹配");
        Set<String> a = packageSignatures(current), b = packageSignatures(next);
        if (a.isEmpty() || !a.equals(b)) throw new IOException("signer");
    }

    static final class PushedApk {
        final String versionName;
        final int versionCode;
        /** Empty for NovaBox's own TV package; the APK's own package name for third-party pushes. */
        final String packageName;
        final String label;
        /** True when the pushed APK is not NovaBox's TV package (any other app). */
        final boolean foreign;

        PushedApk(String versionName, int versionCode) {
            this(versionName, versionCode, "", "", false);
        }

        PushedApk(
                String versionName,
                int versionCode,
                String packageName,
                String label,
                boolean foreign) {
            this.versionName = versionName == null ? "" : versionName;
            this.versionCode = versionCode;
            this.packageName = packageName == null ? "" : packageName;
            this.label = label == null ? "" : label;
            this.foreign = foreign;
        }
    }

    /**
     * Validates an APK uploaded from the mobile app before it can be installed on TV. NovaBox's own
     * TV package keeps the strict identity / edition / signature / version checks; any other APK is
     * accepted after basic parse, minSdk and downgrade checks so it can be installed as a
     * third-party app.
     */
    static PushedApk verifyPushedApk(Context c, File file) throws Exception {
        if (file == null || !file.isFile() || file.length() <= 0L)
            throw new IOException("安装包为空");
        if (file.length() > 300L * 1024L * 1024L) throw new IOException("安装包超过 300 MB 限制");
        PackageManager pm = c.getPackageManager();
        int flags =
                Build.VERSION.SDK_INT >= 28
                        ? PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES
                        : PackageManager.GET_SIGNATURES;
        PackageInfo next =
                pm.getPackageArchiveInfo(
                        file.getAbsolutePath(), flags | PackageManager.GET_META_DATA);
        if (next == null || next.applicationInfo == null)
            throw new IOException("安装包损坏或不是有效的 APK");
        if (Build.VERSION.SDK_INT >= 24
                && next.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)
            throw new IOException("安装包要求更高的 Android 系统版本");
        if (!c.getPackageName().equals(next.packageName))
            return verifyForeignPushedApk(pm, next, file);
        String edition =
                next.applicationInfo.metaData == null
                        ? null
                        : next.applicationInfo.metaData.getString("com.novabox.app.EDITION");
        if ("mobile".equals(edition))
            throw new IOException("这是手机端安装包，请选择 TV 版 APK");
        if (!"tv".equals(edition)) throw new IOException("安装包缺少 TV 版类型标记");
        PackageInfo current = pm.getPackageInfo(c.getPackageName(), flags);
        if (next.versionCode < current.versionCode)
            throw new IOException(
                    "安装包版本低于电视当前版本（"
                            + installedVersion(c)
                            + "），不能降级安装");
        Set<String> a = packageSignatures(current), b = packageSignatures(next);
        if (a.isEmpty() || !a.equals(b)) throw new IOException("安装包签名与电视端应用不一致");
        return new PushedApk(next.versionName, next.versionCode);
    }

    /**
     * Third-party APK path: no NovaBox signature / edition requirements, but still rejects broken
     * packages, incompatible minSdk and downgrades of an already installed app.
     */
    private static PushedApk verifyForeignPushedApk(PackageManager pm, PackageInfo next, File file)
            throws IOException {
        final String pkg = next.packageName == null ? "" : next.packageName.trim();
        if (pkg.isEmpty()) throw new IOException("安装包缺少包名，无法安装");
        int installedCode = -1;
        try {
            PackageInfo installed = pm.getPackageInfo(pkg, 0);
            if (installed != null) installedCode = installed.versionCode;
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        if (installedCode >= 0 && next.versionCode < installedCode)
            throw new IOException("安装包版本低于电视已安装的「" + pkg + "」版本，不能降级安装");
        next.applicationInfo.sourceDir = file.getAbsolutePath();
        next.applicationInfo.publicSourceDir = file.getAbsolutePath();
        String label = "";
        try {
            CharSequence cs = pm.getApplicationLabel(next.applicationInfo);
            if (cs != null) label = cs.toString().trim();
        } catch (Throwable ignored) {
        }
        if (label.isEmpty()) label = pkg;
        return new PushedApk(next.versionName, next.versionCode, pkg, label, true);
    }

    /** Cache slot for a third-party APK pushed from the phone; never the NovaBox update slot. */
    File pushedForeignApk() {
        return new File(folder(), "pushed-other.apk");
    }

    /**
     * Moves a verified third-party APK into its own cache slot so in-app update state ({@code
     * release.apk}) stays untouched.
     */
    synchronized File stagePushedForeignApk(File source) throws Exception {
        if (source == null || !source.isFile()) throw new IOException("安装包已失效");
        File folder = folder();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建更新缓存目录");
        File tmp = new File(folder, "pushed-other.apk.tmp");
        File dest = pushedForeignApk();
        try {
            try (InputStream in = new FileInputStream(source);
                    OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                out.flush();
            }
            if (dest.exists() && !dest.delete()) throw new IOException("无法替换旧安装包");
            if (!tmp.renameTo(dest)) throw new IOException("无法保存安装包");
        } catch (Exception err) {
            tmp.delete();
            throw err;
        }
        return dest;
    }

    /** Moves a verified mobile-pushed APK into the provider-backed update cache slot. */
    synchronized void stagePushedApk(File source) throws Exception {
        if (source == null || !source.isFile()) throw new IOException("安装包已失效");
        File folder = folder();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建更新缓存目录");
        File tmp = new File(folder, "release.apk.push");
        try {
            try (InputStream in = new FileInputStream(source);
                    OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                out.flush();
            }
            File dest = apk();
            if (dest.exists() && !dest.delete()) throw new IOException("无法替换旧安装包");
            if (!tmp.renameTo(dest)) throw new IOException("无法保存安装包");
        } catch (Exception err) {
            tmp.delete();
            throw err;
        }
        prefs.edit()
                .remove("download_sha")
                .remove("partial_sha")
                .remove("pending_code")
                .apply();
        available = null;
        message = "已收到手机推送的安装包，请确认安装";
        changed();
    }

    @SuppressWarnings("deprecation")
    private static Set<String> packageSignatures(PackageInfo info) {
        if (info == null) return Collections.emptySet();
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            android.content.pm.Signature[] certs =
                    info.signingInfo.hasMultipleSigners()
                            ? info.signingInfo.getApkContentsSigners()
                            : info.signingInfo.getSigningCertificateHistory();
            Set<String> modern = signatures(certs);
            if (!modern.isEmpty()) return modern;
        }
        return signatures(info.signatures);
    }

    private static Set<String> signatures(android.content.pm.Signature[] signatures) {
        Set<String> result = new HashSet<>();
        if (signatures != null)
            for (android.content.pm.Signature s : signatures) result.add(s.toCharsString());
        return result;
    }

    static String sha(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) != -1) digest.update(b, 0, n);
        }
        StringBuilder out = new StringBuilder();
        for (byte b : digest.digest()) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    static HttpURLConnection open(String address) throws Exception {
        return open(address, 0);
    }

    private static HttpURLConnection open(String address, long offset) throws Exception {
        Cms.ensureApi23RootTrust();
        boolean forceDoh = false;
        for (int hops = 0; hops < 6; hops++) {
            if (!UpdatePolicy.transferUrl(address)) throw new IOException("untrusted host");
            URL targetUrl = new URL(address);
            HttpURLConnection c = openTransferConnection(targetUrl, offset, forceDoh);
            int status;
            try {
                status = c.getResponseCode();
            } catch (Exception e) {
                c.disconnect();
                if (!forceDoh && isRetryableDnsOrTlsError(e)) {
                    forceDoh = true;
                    c = openTransferConnection(targetUrl, offset, true);
                    try {
                        status = c.getResponseCode();
                    } catch (Exception retryErr) {
                        c.disconnect();
                        throw retryErr;
                    }
                } else {
                    throw e;
                }
            }
            if (status == 200 || (offset > 0 && status == 206)) return c;
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String next = c.getHeaderField("Location");
                c.disconnect();
                if (next == null) throw new IOException("redirect");
                address = new URI(address).resolve(next).toString();
                forceDoh = false;
            } else {
                c.disconnect();
                throw new IOException("HTTP " + status);
            }
        }
        throw new IOException("redirect limit");
    }

    private static HttpURLConnection openTransferConnection(URL url, long offset, boolean preferDoh)
            throws IOException {
        List<java.net.InetAddress> doh = Collections.emptyList();
        if (preferDoh && url.getHost() != null && !url.getHost().isEmpty()) {
            List<java.net.InetAddress> resolved = Cms.resolveViaDoh(url.getHost());
            if (resolved != null && !resolved.isEmpty()) {
                doh = Cms.orderDualStackAddresses(resolved);
            }
        }
        HttpURLConnection c = TvDualStackHttp.openConnection(url, doh, !doh.isEmpty(), false);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(10000);
        c.setReadTimeout(25000);
        if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
        c.setRequestProperty("User-Agent", "NovaBox-Updater");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setUseCaches(false);
        return c;
    }

    private static boolean isRetryableDnsOrTlsError(Throwable err) {
        return err instanceof java.net.UnknownHostException
                || err instanceof java.net.ConnectException
                || err instanceof java.net.SocketTimeoutException
                || err instanceof javax.net.ssl.SSLException;
    }

    private JSONObject readRelease(String channel) throws Exception {
        Exception failure = null;
        for (String address : UpdatePolicy.feeds(channel, mobileEdition(), preferGithub())) {
            if (cancel) throw new InterruptedIOException();
            try {
                JSONObject data = new JSONObject(new String(readFeed(address), "UTF-8"));
                new Release(data, channel, mobileEdition());
                return data;
            } catch (Exception e) {
                failure = e;
                if (cancel) throw new InterruptedIOException();
            }
        }
        throw failure == null ? new IOException("no update source") : failure;
    }

    private byte[] readFeed(String address) throws Exception {
        HttpURLConnection c = connector.open(address, 0);
        activeConnection = c;
        try (InputStream in = c.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[4096];
            int n;
            while ((n = in.read(bytes)) != -1) {
                if (cancel) throw new InterruptedIOException();
                if (out.size() + n > 32768) throw new IOException("feed limit");
                out.write(bytes, 0, n);
            }
            return out.toByteArray();
        } finally {
            activeConnection = null;
            c.disconnect();
        }
    }
}
