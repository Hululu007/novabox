// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.novabox.app;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Cloud Sync companion: pushes an APK (NovaBox TV update package or any other third-party APK)
 * to a NovaBox TV over the same LAN.
 */
final class TvApkPushDialog {
    private static final long MAX_APK_BYTES = 300L * 1024L * 1024L;

    private TvApkPushDialog() {}

    static String normalizeTvAdminBase(String raw) {
        String s = raw == null ? "" : raw.trim();
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        int query = s.indexOf('?');
        if (query >= 0) s = s.substring(0, query);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            throw new IllegalArgumentException("请填写以 http:// 开头的电视端地址");
        }
        if (!s.contains("/admin/")) {
            throw new IllegalArgumentException("请填写电视「手机扫码配置」显示的完整地址（含 /admin/ 令牌）");
        }
        return s;
    }

    static void show(final MainActivity a) {
        if (a == null || a.isFinishing()) return;
        if (a.privateMode) {
            a.toast("请先退出隐私空间，再推送安装包到电视");
            return;
        }
        final MobileTheme.Palette p = MobileTheme.of(a);
        final LinearLayout panel = a.vertical();
        panel.setPadding(a.dp(2), a.dp(4), a.dp(2), a.dp(4));

        TextView tip =
                a.text(
                        "在同一 Wi-Fi 下，先在电视打开「手机扫码配置」保持局域网服务在线，再选择要推送的 APK（NovaBox TV 版更新包，或其他任意 APK 均可）推送到电视。NovaBox 更新包会校验类型、签名与版本；其他 APK 仅校验安装包格式与系统版本兼容性，电视上会显示应用名与包名，确认后才开始安装。",
                        13f,
                        p.textSecondary);
        tip.setLineSpacing(a.dp(3), 1f);
        panel.addView(tip);
        a.gap(panel, 12);

        final EditText tvUrlInput = new EditText(a);
        tvUrlInput.setTag("tv-apk-push-address");
        tvUrlInput.setHint("电视地址：http://192.168.x.x:端口/admin/令牌");
        tvUrlInput.setHintTextColor(p.textTertiary);
        tvUrlInput.setTextColor(p.textPrimary);
        tvUrlInput.setTextSize(13.5f);
        tvUrlInput.setSingleLine(true);
        tvUrlInput.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        tvUrlInput.setBackground(MobileTheme.subtleBg(a, 12));
        panel.addView(tvUrlInput, new LinearLayout.LayoutParams(-1, -2));
        a.gap(panel, 8);

        final Uri[] selectedUri = new Uri[1];
        final TextView fileLabel = a.text("尚未选择安装包", 12.5f, p.textSecondary);
        fileLabel.setTag("tv-apk-push-file");
        fileLabel.setSingleLine(true);
        fileLabel.setPadding(a.dp(12), a.dp(9), a.dp(12), a.dp(9));
        fileLabel.setBackground(MobileTheme.subtleBg(a, 12));

        LinearLayout pickRow = a.row();
        TextView scanBtn = a.text("扫电视二维码", 13.5f, p.textPrimary);
        scanBtn.setTag("tv-apk-push-scan");
        scanBtn.setTypeface(null, Typeface.BOLD);
        scanBtn.setGravity(Gravity.CENTER);
        scanBtn.setMinimumHeight(a.dp(42));
        scanBtn.setBackground(MobileTheme.subtleBg(a, 12));
        MobileMotion.bindPress(scanBtn, 0.96f);
        scanBtn.setOnClickListener(
                v ->
                        MobileQrScannerDialog.show(
                                a,
                                raw -> {
                                    if (raw == null || raw.trim().isEmpty()) return;
                                    a.ui.post(
                                            () -> {
                                                try {
                                                    tvUrlInput.setText(
                                                            normalizeTvAdminBase(raw.trim()));
                                                    a.toast("已识别电视地址");
                                                } catch (Exception err) {
                                                    a.toast("不是电视配置二维码：" + a.message(err));
                                                }
                                            });
                                }));
        pickRow.addView(scanBtn, new LinearLayout.LayoutParams(0, a.dp(42), 1f));
        View spacer = new View(a);
        pickRow.addView(spacer, new LinearLayout.LayoutParams(a.dp(8), 1));

        TextView pickBtn = a.text("选择 APK 文件", 13.5f, p.textPrimary);
        pickBtn.setTag("tv-apk-push-pick");
        pickBtn.setTypeface(null, Typeface.BOLD);
        pickBtn.setGravity(Gravity.CENTER);
        pickBtn.setMinimumHeight(a.dp(42));
        pickBtn.setBackground(MobileTheme.subtleBg(a, 12));
        MobileMotion.bindPress(pickBtn, 0.96f);
        pickBtn.setOnClickListener(
                v ->
                        a.pickApkForTvPush(
                                uri -> {
                                    if (uri == null) return;
                                    selectedUri[0] = uri;
                                    String desc = describeUri(a, uri);
                                    fileLabel.setText("已选择：" + desc);
                                    fileLabel.setTextColor(p.textPrimary);
                                }));
        pickRow.addView(pickBtn, new LinearLayout.LayoutParams(0, a.dp(42), 1f));
        panel.addView(pickRow, new LinearLayout.LayoutParams(-1, -2));
        a.gap(panel, 8);
        panel.addView(fileLabel, new LinearLayout.LayoutParams(-1, -2));
        a.gap(panel, 10);

        final TextView status = a.text("准备就绪", 12.5f, p.textSecondary);
        status.setTag("tv-apk-push-status");
        status.setLineSpacing(a.dp(2), 1f);
        panel.addView(status);
        a.gap(panel, 12);

        final TextView pushBtn = a.text("推送到电视", 15f, p.accentOnFill);
        pushBtn.setTag("tv-apk-push-submit");
        pushBtn.setTypeface(null, Typeface.BOLD);
        pushBtn.setGravity(Gravity.CENTER);
        pushBtn.setMinimumHeight(a.dp(46));
        pushBtn.setBackground(a.bg(p.accent, 14));
        MobileMotion.bindPress(pushBtn, 0.96f);
        pushBtn.setOnClickListener(
                v -> {
                    final String base;
                    try {
                        base = normalizeTvAdminBase(tvUrlInput.getText().toString());
                    } catch (Exception err) {
                        status.setTextColor(p.danger);
                        status.setText(a.message(err));
                        return;
                    }
                    final Uri uri = selectedUri[0];
                    if (uri == null) {
                        status.setTextColor(p.danger);
                        status.setText("请先选择要推送的 APK");
                        return;
                    }
                    pushApk(a, p, base, uri, pushBtn, status);
                });
        panel.addView(pushBtn, new LinearLayout.LayoutParams(-1, a.dp(46)));

        MobileBottomSheet.showHandle(
                a, "推送 APK 到电视", "云同步 · 局域网直传安装包", null, null, panel, true);
    }

    private static String describeUri(Context ctx, Uri uri) {
        String name = null;
        long size = -1L;
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
            }
        } catch (Exception ignored) {
        }
        if (name == null || name.trim().isEmpty()) {
            name = uri.getLastPathSegment();
            if (name == null || name.trim().isEmpty()) name = "已选择的安装包";
        }
        return size > 0L ? name + "（" + formatBytes(size) + "）" : name;
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024f * 1024f));
        }
        if (bytes >= 1024L) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024f);
        }
        return bytes + " B";
    }

    private static void pushApk(
            final MainActivity a,
            final MobileTheme.Palette p,
            final String base,
            final Uri uri,
            final TextView pushBtn,
            final TextView status) {
        pushBtn.setEnabled(false);
        pushBtn.setAlpha(0.55f);
        status.setTextColor(p.accent);
        status.setText("正在读取安装包…");
        a.worker.execute(
                () -> {
                    File temp = null;
                    try {
                        temp = File.createTempFile("novabox-tv-push-", ".apk", a.getCacheDir());
                        long total = copyUriToFile(a, uri, temp);
                        if (total <= 0L) throw new IOException("所选文件为空");
                        if (total > MAX_APK_BYTES) throw new IOException("安装包超过 300 MB 限制");
                        final String endpoint = base + "/api/apk/push";
                        final File payload = temp;
                        final long totalBytes = total;
                        a.ui.post(
                                () -> {
                                    if (!a.isFinishing()) {
                                        status.setText(
                                                "正在推送到电视… 0%（"
                                                        + formatBytes(totalBytes)
                                                        + "）");
                                    }
                                });
                        HttpURLConnection conn =
                                (HttpURLConnection) new URL(endpoint).openConnection();
                        try {
                            conn.setRequestMethod("POST");
                            conn.setDoOutput(true);
                            conn.setConnectTimeout(10000);
                            conn.setReadTimeout(180000);
                            conn.setUseCaches(false);
                            conn.setFixedLengthStreamingMode(totalBytes);
                            conn.setRequestProperty(
                                    "Content-Type", "application/vnd.android.package-archive");
                            conn.setRequestProperty("Accept", "application/json");
                            conn.setRequestProperty("User-Agent", "NovaBox-Mobile-Push/1.0");
                            try (InputStream in = new FileInputStream(payload);
                                    OutputStream out = conn.getOutputStream()) {
                                byte[] buf = new byte[65536];
                                long sent = 0L;
                                int lastPct = -1;
                                int n;
                                while ((n = in.read(buf)) != -1) {
                                    out.write(buf, 0, n);
                                    sent += n;
                                    int pct = (int) (sent * 100L / totalBytes);
                                    if (pct >= lastPct + 5 && pct < 100) {
                                        lastPct = pct;
                                        final int shown = pct;
                                        a.ui.post(
                                                () -> {
                                                    if (!a.isFinishing()) {
                                                        status.setText(
                                                                "正在推送到电视… "
                                                                        + shown
                                                                        + "%（"
                                                                        + formatBytes(totalBytes)
                                                                        + "）");
                                                    }
                                                });
                                    }
                                }
                                out.flush();
                            }
                            int code = conn.getResponseCode();
                            InputStream respIn =
                                    code >= 200 && code < 300
                                            ? conn.getInputStream()
                                            : conn.getErrorStream();
                            String body = readResponse(respIn);
                            conn.disconnect();
                            JSONObject json = null;
                            try {
                                if (body != null && body.trim().startsWith("{")) {
                                    json = new JSONObject(body);
                                }
                            } catch (Exception ignored) {
                            }
                            boolean ok =
                                    code >= 200
                                            && code < 300
                                            && (json == null || json.optBoolean("ok", false));
                            if (!ok) {
                                String msg = json != null ? json.optString("error", "") : "";
                                if (msg == null || msg.trim().isEmpty()) {
                                    msg = "HTTP " + code;
                                } else {
                                    msg = tvErrorText(msg);
                                }
                                throw new IOException(msg);
                            }
                            final String doneMsg =
                                    json != null && !json.optString("message", "").trim().isEmpty()
                                            ? json.optString("message").trim()
                                            : "已推送到电视，请在电视上确认安装";
                            a.ui.post(
                                    () -> {
                                        pushBtn.setEnabled(true);
                                        pushBtn.setAlpha(1f);
                                        status.setTextColor(p.accent);
                                        status.setText("✓ " + doneMsg);
                                        a.toast(doneMsg);
                                    });
                        } catch (Exception err) {
                            try {
                                conn.disconnect();
                            } catch (Exception ignored) {
                            }
                            throw err;
                        }
                    } catch (final Exception err) {
                        final String msg = a.message(err);
                        a.ui.post(
                                () -> {
                                    pushBtn.setEnabled(true);
                                    pushBtn.setAlpha(1f);
                                    status.setTextColor(p.danger);
                                    status.setText("推送失败：" + msg);
                                    a.toast("推送失败：" + msg);
                                });
                    } finally {
                        if (temp != null) {
                            try {
                                temp.delete();
                            } catch (Exception ignored) {
                            }
                        }
                    }
                });
    }

    private static String tvErrorText(String raw) {
        if (raw == null) return "未知错误";
        String s = raw.trim();
        if ("payload_too_large".equals(s)) return "安装包超过电视端接收上限";
        if ("incomplete_body".equals(s)) return "传输中断，请重试";
        if ("host_mismatch".equals(s) || "missing_host".equals(s)) return "电视地址不匹配，请重新扫码";
        if ("lan_only".equals(s)) return "仅支持同一局域网连接";
        if ("not_supported".equals(s)) return "电视端暂不支持推送安装包";
        return s;
    }

    private static long copyUriToFile(Context ctx, Uri uri, File dest) throws IOException {
        long total = 0L;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new IOException("无法读取所选文件");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_APK_BYTES + 1L) throw new IOException("安装包超过 300 MB 限制");
                out.write(buf, 0, n);
            }
            out.flush();
        }
        return total;
    }

    private static String readResponse(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream src = in; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = src.read(buf)) != -1) {
                if (bos.size() + n > 65536) break;
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
