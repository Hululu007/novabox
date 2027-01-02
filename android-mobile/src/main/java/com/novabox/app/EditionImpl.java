package com.novabox.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.pilipala.source.WebdavBindCrypto;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/** Mobile edition UI bridge compiled exclusively into {@code -android-mobile.apk}. */
final class EditionImpl {
    static final boolean IS_TV = false;

    private EditionImpl() {}

    static void showHome(MainActivity a) {
        MobileRootShell.show(a);
    }

    static void showContentHome(MainActivity a, Cms.Site site) {
        MobileRootShell.show(a);
    }

    static boolean resumeScreen(MainActivity a, MainActivity.Screen screen) {
        return screen != null && screen.mobileHome != null && screen.mobileHome.resume();
    }

    static boolean handleBackOnHome(MainActivity a) {
        if (a.mobileShell != null && a.mobileShell.handleBack()) {
            return true;
        }
        return false;
    }

    static void showImportDialog(MainActivity a) {
        UiWidgets.showMobileImportDialog(a);
    }

    static void showLanReceiver(MainActivity a) {
        showMobileLanTransferSheet(a);
    }

    static void showDetail(MainActivity a, Cms.Site site, Cms.Video listing, Cms.Video ready) {
        MobileDetailScreen.show(a, site, listing, ready);
    }

    static void openLiveSources(MainActivity a) {
        MobileRootShell.openTab(a, MobileRootShell.TAB_LIVE);
    }

    static void openSearch(MainActivity a, String initial) {
        MobileRootShell.openSearch(a, initial);
    }

    static void openSettings(MainActivity a) {
        MobileRootShell.openTab(a, MobileRootShell.TAB_SETTINGS);
    }

    static void onStartupReady(MainActivity a, boolean layoutIntro) {}

    static void closeSearchIfOpen(MainActivity a) {
        if (a.inlinePlayer != null) {
            a.inlinePlayer.detach();
            a.inlinePlayer = null;
        }
    }

    static void resetHomeDock(MainActivity a, boolean createDock) {}

    static boolean isAnchorInHomeDock(MainActivity a, View anchor) {
        return false;
    }

    static boolean dispatchIntroKey(MainActivity a, KeyEvent event) {
        return false;
    }

    static boolean dispatchHomeKey(MainActivity a, KeyEvent event) {
        return false;
    }

    static void onActivityStop(MainActivity a) {
        if (a.inlinePlayer != null && !a.mobilePrefs().getBoolean(Prefs.BACKGROUND_PLAY, false)) {
            a.inlinePlayer.pause();
        }
    }

    static void onActivityDestroy(MainActivity a) {
        LanCastMediaRelay.revokeActive();
        MobileFloatingMiniPlayer.closeIfActive(a, false);
        if (a.inlinePlayer != null) {
            a.inlinePlayer.detach();
            a.inlinePlayer = null;
        }
        if (a.mobilePlayerOverlay != null) {
            a.mobilePlayerOverlay.detach();
            a.mobilePlayerOverlay = null;
        }
    }

    static void onPrivacySwitch(MainActivity a) {
        LanCastMediaRelay.revokeActive();
        MobileFloatingMiniPlayer.closeIfActive(a, false);
        MobileRootShell.resetStaticState();
    }

    static void onSourceSaved(MainActivity a) {
        MobileRootShell.show(a);
    }

    static void minimizePlayback(MainActivity a) {}

    static void expandPlayback(MainActivity a) {}

    static void clearMiniDetails(MainActivity a) {
        if (a.mobilePlayerOverlay != null) {
            a.mobilePlayerOverlay.detach();
            a.mobilePlayerOverlay = null;
        }
    }

    static boolean interceptResolvedPlayback(
            MainActivity a, Cms.Site s, Cms.Video v, Cms.Episode e) {
        if (a.inlinePlayer != null && a.inlinePlayer.acceptsResolved(s, v)) {
            a.inlinePlayer.playResolved(s, v, e);
            return true;
        }
        return false;
    }

    static void attachPlayerOverlay(
            MainActivity a,
            VideoOutput surface,
            Cms.Site site,
            Cms.Video video,
            Cms.Episode episode) {
        TouchPlayerGesture.attach(a, surface);
        if (a.mobilePlayerOverlay != null) {
            a.mobilePlayerOverlay.detach();
        }
        a.mobilePlayerOverlay = new MobilePlayerOverlay(a, site, video, episode);
    }

    /**
     * Mobile-as-controller/sender LAN utility: push current subscription URL to a NovaBox TV on
     * the same LAN or open a temporary QR receiver for peer-to-peer LAN sync.
     */
    static void showMobileLanTransferSheet(MainActivity a) {
        final MobileTheme.Palette p = MobileTheme.of(a);
        LinearLayout panel = a.vertical();
        panel.setPadding(a.dp(2), a.dp(4), a.dp(2), a.dp(4));
        TextView tip =
                a.text("输入同一局域网内 NovaBox 电视端显示的配对地址，即可将手机当前片源地址一键推送至电视：", 13f, p.textSecondary);
        tip.setLineSpacing(a.dp(3), 1f);
        panel.addView(tip);
        a.gap(panel, 10);

        final EditText tvUrlInput = new EditText(a);
        tvUrlInput.setHint("http://tv.example.test:端口/...");
        tvUrlInput.setHintTextColor(p.textTertiary);
        tvUrlInput.setTextColor(p.textPrimary);
        tvUrlInput.setTextSize(14f);
        tvUrlInput.setSingleLine(true);
        tvUrlInput.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        tvUrlInput.setBackground(MobileTheme.subtleBg(a, 12));
        panel.addView(tvUrlInput, new LinearLayout.LayoutParams(-1, -2));
        a.gap(panel, 8);

        final Runnable[] scanThenPush = new Runnable[1];
        TextView scanBtn = a.text("扫码获取电视配对地址", 14f, p.textPrimary);
        scanBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        scanBtn.setGravity(Gravity.CENTER);
        scanBtn.setMinimumHeight(a.dp(44));
        scanBtn.setBackground(MobileTheme.subtleBg(a, 14));
        MobileMotion.bindPress(scanBtn, 0.96f);
        scanBtn.setOnClickListener(
                v ->
                        MobileQrScannerDialog.show(
                                a,
                                raw -> {
                                    String paired = tvPairingAddressFromQr(raw);
                                    if (paired == null) {
                                        a.toast("这不是电视配对二维码，请扫描电视「手机扫码配置」里的码");
                                        return;
                                    }
                                    tvUrlInput.setText(paired);
                                    tvUrlInput.setSelection(paired.length());
                                    if (scanThenPush[0] != null) scanThenPush[0].run();
                                }));
        panel.addView(scanBtn, new LinearLayout.LayoutParams(-1, a.dp(44)));
        a.gap(panel, 12);

        final EditText payloadInput = new EditText(a);
        payloadInput.setHint("要推送给电视的配置网址 (https://…)\n每行一个，可批量推送多个源\n也支持海阔口令 / 云剪贴板路径");
        payloadInput.setHintTextColor(p.textTertiary);
        payloadInput.setTextColor(p.textPrimary);
        payloadInput.setTextSize(13.5f);
        payloadInput.setSingleLine(false);
        payloadInput.setMaxLines(6);
        payloadInput.setMinLines(2);
        payloadInput.setGravity(Gravity.TOP | Gravity.START);
        payloadInput.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        payloadInput.setBackground(MobileTheme.subtleBg(a, 12));
        if (a.configOrigin != null && !a.configOrigin.isEmpty()) {
            payloadInput.setText(a.configOrigin);
        }
        panel.addView(payloadInput, new LinearLayout.LayoutParams(-1, -2));
        a.gap(panel, 8);

        final CheckBox mergeCheck = new CheckBox(a);
        mergeCheck.setText("追加到电视已有片源并按源自动分组");
        mergeCheck.setTextColor(p.textSecondary);
        mergeCheck.setTextSize(13f);
        mergeCheck.setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(2));
        panel.addView(mergeCheck, new LinearLayout.LayoutParams(-1, -2));
        a.gap(panel, 10);

        final MobileBottomSheet.SheetHandle[] hRef = new MobileBottomSheet.SheetHandle[1];
        final Runnable dismissSheet =
                () -> {
                    if (hRef[0] != null) hRef[0].dismiss();
                };
        final Runnable pushAction =
                () -> pushSourceToTv(a, tvUrlInput, payloadInput, mergeCheck, dismissSheet);
        scanThenPush[0] = pushAction;
        TextView pushBtn = a.text("推送至电视", 15f, p.accentOnFill);
        pushBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        pushBtn.setGravity(Gravity.CENTER);
        pushBtn.setMinimumHeight(a.dp(46));
        pushBtn.setBackground(a.bg(p.accent, 14));
        MobileMotion.bindPress(pushBtn, 0.96f);
        pushBtn.setOnClickListener(v -> pushAction.run());
        panel.addView(pushBtn, new LinearLayout.LayoutParams(-1, a.dp(46)));
        a.gap(panel, 8);

        TextView qrBtn = a.text("打开本机局域网同步码", 14.5f, p.textPrimary);
        qrBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        qrBtn.setGravity(Gravity.CENTER);
        qrBtn.setMinimumHeight(a.dp(44));
        qrBtn.setBackground(MobileTheme.subtleBg(a, 14));
        MobileMotion.bindPress(qrBtn, 0.96f);
        qrBtn.setOnClickListener(
                v -> {
                    if (hRef[0] != null) hRef[0].dismiss();
                    showLocalSyncQr(a);
                });
        panel.addView(qrBtn, new LinearLayout.LayoutParams(-1, a.dp(44)));

        hRef[0] =
                MobileBottomSheet.showHandle(
                        a, "发送到电视 / 局域网互联", "同一 Wi-Fi 下快速推源或互传配置", null, null, panel, true);
    }

    /**
     * Extract the TV's LAN pairing address from its QR payload. The TV serves a random
     * {@code /configure/<32-hex>} path that is impractical to type by hand, so the code is the only
     * practical way to address it.
     */
    private static String tvPairingAddressFromQr(String raw) {
        WebdavBindCrypto.ParsedBindTarget target = WebdavBindCrypto.parseBindQrInput(raw);
        if (target == null) return null;
        String base = target.baseEndpointUrl;
        if (base == null || base.isEmpty()) return null;
        if (!base.contains("/configure/")) return null;
        if (!Cms.isHttp(base)) return null;
        return base;
    }

    /** Push one or many subscription URLs to a paired TV over the LAN. */
    private static void pushSourceToTv(
            final MainActivity a,
            final EditText targetInput,
            final EditText payloadInput,
            final CheckBox mergeCheck,
            final Runnable beforeNetwork) {
        final String target = targetInput.getText().toString().trim();
        if (!Cms.isHttp(target)) {
            a.toast("请填写有效的电视配对地址，或先扫码获取");
            return;
        }
        final String payload;
        try {
            payload =
                    SubscriptionManager.validateTransferAddressInput(
                            payloadInput.getText().toString());
        } catch (Exception ex) {
            a.toast(a.message(ex));
            return;
        }
        final boolean merge = mergeCheck != null && mergeCheck.isChecked();
        if (beforeNetwork != null) beforeNetwork.run();
        a.worker.execute(
                () -> {
                    try {
                        HttpURLConnection conn =
                                (HttpURLConnection)
                                        new URL(Cms.normalizeHttp(target)).openConnection();
                        final int code;
                        try {
                            conn.setRequestMethod("POST");
                            conn.setDoOutput(true);
                            conn.setConnectTimeout(8000);
                            conn.setReadTimeout(12000);
                            conn.setRequestProperty(
                                    "Content-Type",
                                    "application/x-www-form-urlencoded; charset=UTF-8");
                            StringBuilder form = new StringBuilder("address=");
                            form.append(URLEncoder.encode(payload, "UTF-8"));
                            if (merge) form.append("&merge=1");
                            byte[] body = form.toString().getBytes("UTF-8");
                            try (OutputStream out = conn.getOutputStream()) {
                                out.write(body);
                            }
                            code = conn.getResponseCode();
                        } finally {
                            conn.disconnect();
                        }
                        final String message = describeTvPushResult(code);
                        a.ui.post(() -> a.toast(message));
                    } catch (Exception ex) {
                        a.ui.post(() -> a.toast("推送失败：" + a.message(ex)));
                    }
                });
    }

    /** Translate the TV's HTTP reply into an actionable hint for the sender. */
    private static String describeTvPushResult(int code) {
        switch (code) {
            case 200:
            case 201:
                return "已推送至电视端，请查看电视";
            case 403:
                return "电视端拒绝接收：请确认与电视在同一局域网，并重新获取配对地址";
            case 404:
                return "电视端找不到接收页面，请重新获取配对地址";
            case 409:
                return "电视端正在导入，请稍候后重试";
            case 410:
                return "二维码已过期，请在电视上重新打开「手机扫码配置」";
            default:
                return "电视端返回状态码：" + code;
        }
    }

    private static void showLocalSyncQr(MainActivity a) {
        try {
            final MobileTheme.Palette p = MobileTheme.of(a);
            String ip = lanIp();
            final ConfigTransferServer server =
                    new ConfigTransferServer(
                            address -> {
                                Cms.Config cfg =
                                        Cms.parseConfig(
                                                SourceController.fetchImport(a, address),
                                                SourceController.importOrigin(address));
                                CountDownLatch latch = new CountDownLatch(1);
                                AtomicReference<Exception> err = new AtomicReference<>();
                                a.ui.post(
                                        () -> {
                                            try {
                                                a.saveConfig(
                                                        cfg,
                                                        SourceController.importOrigin(address));
                                                a.toast("已接收局域网配置");
                                            } catch (Exception e) {
                                                err.set(e);
                                            } finally {
                                                latch.countDown();
                                            }
                                        });
                                latch.await();
                                if (err.get() != null) throw err.get();
                            },
                            CloudSyncDialog.lanSyncHandler(a));
            String url = server.address(ip);
            int size = a.dp(180);
            BitMatrix m = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    px[y * size + x] = m.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888);
            LinearLayout box = a.vertical();
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView qr = new ImageView(a);
            qr.setImageBitmap(bmp);
            qr.setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10));
            qr.setBackground(a.bg(Color.WHITE, 14));
            box.addView(qr, new LinearLayout.LayoutParams(size + a.dp(20), size + a.dp(20)));
            a.gap(box, 10);
            TextView addr = a.text(url, 12.5f, p.textSecondary);
            addr.setGravity(Gravity.CENTER);
            box.addView(addr);
            a.gap(box, 14);
            final MobileBottomSheet.SheetHandle[] hRef = new MobileBottomSheet.SheetHandle[1];
            TextView closeBtn = a.text("关闭并停止监听", 14.5f, p.textPrimary);
            closeBtn.setTypeface(null, android.graphics.Typeface.BOLD);
            closeBtn.setGravity(Gravity.CENTER);
            closeBtn.setMinimumHeight(a.dp(44));
            closeBtn.setBackground(MobileTheme.subtleBg(a, 14));
            MobileMotion.bindPress(closeBtn, 0.96f);
            closeBtn.setOnClickListener(
                    v -> {
                        if (hRef[0] != null) hRef[0].dismiss();
                    });
            box.addView(closeBtn, new LinearLayout.LayoutParams(-1, a.dp(44)));
            hRef[0] =
                    MobileBottomSheet.showHandle(
                            a, "本机局域网同步接收码", "关闭抽屉即停止局域网监听", null, null, box, true);
            if (hRef[0].dialog != null) {
                hRef[0].dialog.setOnDismissListener(d -> server.close());
            } else {
                server.close();
            }
        } catch (Exception e) {
            a.toast("无法启动局域网接收：" + a.message(e));
        }
    }

    private static String lanIp() throws Exception {
        List<NetworkInterface> list = Collections.list(NetworkInterface.getNetworkInterfaces());
        for (NetworkInterface nif : list) {
            if (nif.isUp() && !nif.isLoopback()) {
                for (InetAddress ip : Collections.list(nif.getInetAddresses())) {
                    if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) {
                        return ip.getHostAddress();
                    }
                }
            }
        }
        throw new java.io.IOException("未检测到局域网连接");
    }
}
