package com.qinghe.music163pro.activity;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.qinghe.music163pro.R;
import com.qinghe.music163pro.service.LanTransferService;
import com.qinghe.music163pro.util.LanTransferServer;
import com.qinghe.music163pro.util.LocalLibraryCache;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;

import java.lang.ref.WeakReference;

/**
 * 局域网传歌：开一个临时 HTTP 服务，同一 WiFi 下的电脑打开 {@code http://<手表IP>:<端口>}
 * 就能把文件传到手表：音乐落到 {@code /sdcard/Music}，其它文件落到 {@code /sdcard/TransFiles}。
 *
 * <p>服务跑在 {@link LanTransferService}（前台服务）里，关掉本页不会立刻中断传输；
 * 但**用完记得回来点停止** —— 一直监听端口没必要，也不安全。</p>
 *
 * <p><b>2026-12-12 M3E 重做</b>：原来是「居中标题 + 一张地址卡 + 四步说明 + 一个按钮 +
 * 两条设置风动作行」的混排 —— 地址卡是圆角卡、动作行又是另一套 48dp 行，两套底色并存。
 * 现在统一成 M3E 三段式：{@link M3Ui#sectionLabel} 分组标题 + {@link M3Ui#card} 分组卡，
 * 卡内只用「键值行 / 正文 / 可点行」三种构件，与「音乐信息」「编辑更多页面」同一套语言。</p>
 */
public class LanTransferActivity extends BaseWatchActivity {

    private static final int REQ_STORAGE = 5201;

    /** 运行中的状态点颜色（与「设置」页同款成功色）。 */
    private static final int COLOR_ONLINE = 0xFF7EE2A8;

    /**
     * 状态值：运行中 / 已停止。
     *
     * <p>放整页最上，因为「现在到底有没有开端口」是这页唯一需要一眼确认的事 ——
     * 改版前它是一行灰字，颜色和「本次已接收 N 个文件」一样，扫一眼分不出来。</p>
     */
    private TextView tvState;
    /** 浏览器要打开的地址（点按复制）。 */
    private TextView tvUrl;
    private TextView tvUrlHint;
    /** 本次已接收文件数 / 最近一个文件名。 */
    private TextView tvCount;
    private TextView tvLast;
    private MaterialButton btnToggle;
    /** 2026-12-19：页面滚动容器 —— 每秒刷新时保住滚动位置（修「往下滚回顶部」）。 */
    private ScrollView scrollView;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean refreshing;

    private int onSurfaceVariant;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        onSurfaceVariant = ThemeManager.onSurfaceVariant(this);
        LocalLibraryCache.init(this);

        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);
        // 2026-12-19：子项（tvUrl 是可选中文本、按钮可聚焦）抢焦点会让 ScrollView 自动滚回顶部
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(M3Ui.px(this, 12), 0, M3Ui.px(this, 12), M3Ui.px(this, 24));
        scroll.addView(root);
        setContentView(scroll);

        // 2026-12-19：标题栏统一为设置页同款（15sp + applyTitleBarInset 直接作用在 TextView，高度撑到返回键底边）。
        // 原来 watch_title_text_size 大标题 + RelativeLayout 容器占位不足，首个分组标题会被浮动返回键压住。
        TextView title = new TextView(this);
        title.setText("局域网传歌");
        title.setTextColor(ThemeManager.onSurface(this));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, M3Ui.px(this, 6), 0, M3Ui.px(this, 10));
        root.addView(title);
        WatchBackButton.applyTitleBarInset(this, title);

        // ── 组 1：服务（状态 + 地址 + 主按钮） ──
        LinearLayout serviceCard = M3Ui.section(root, "服务");
        tvState = M3Ui.keyValueEditable(serviceCard, "状态", "已停止");

        tvUrl = new TextView(this);
        tvUrl.setText("—");
        tvUrl.setTextColor(ThemeManager.accentColor(this));
        tvUrl.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 19));
        tvUrl.setTypeface(Typeface.DEFAULT_BOLD);
        tvUrl.setGravity(Gravity.CENTER);
        tvUrl.setTextIsSelectable(true);
        tvUrl.setPadding(0, M3Ui.px(this, 10), 0, M3Ui.px(this, 2));
        serviceCard.addView(tvUrl);

        tvUrlHint = new TextView(this);
        tvUrlHint.setText("开始后这里显示地址");
        tvUrlHint.setTextColor(onSurfaceVariant);
        tvUrlHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 12));
        tvUrlHint.setGravity(Gravity.CENTER);
        tvUrlHint.setPadding(0, 0, 0, M3Ui.px(this, 4));
        serviceCard.addView(tvUrlHint);

        // 整张卡可点：地址行太窄，手指按不准
        serviceCard.setClickable(true);
        serviceCard.setFocusable(true);
        serviceCard.setOnClickListener(v -> copyUrl());
        tvUrl.setOnClickListener(v -> copyUrl());

        btnToggle = UiKit.m3Button(this, "开始", true);
        btnToggle.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 16));
        btnToggle.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.bottomMargin = M3Ui.px(this, 4);
        root.addView(btnToggle, btnLp);

        // ── 组 2：本次接收 ──
        LinearLayout receiveCard = M3Ui.section(root, "本次接收");
        tvCount = M3Ui.keyValueEditable(receiveCard, "已接收", "0 个文件");
        tvLast = M3Ui.body(receiveCard, "还没有收到文件，传一个试试");

        // ── 组 3：怎么用 ──
        LinearLayout helpCard = M3Ui.section(root, "怎么用");
        M3Ui.body(helpCard,
                "① 手表和电脑连同一个 Wi-Fi\n"
                        + "② 浏览器打开上面的地址\n"
                        + "③ 选文件上传：音乐进 Music，其它进 TransFiles\n"
                        + "④ 传完回来点「停止」关端口");
        M3Ui.body(helpCard,
                "音乐存到 /sdcard/Music，其它文件在 /sdcard/TransFiles。"
                        + "全程只走局域网，不消耗移动数据。");

        // ── 组 4：相关页面 ──
        LinearLayout moreCard = M3Ui.section(root, "相关");
        M3Ui.actionRow(moreCard, "浏览 TransFiles", "传过来的文件都在这里", () ->
                startActivity(new Intent(this, TransFileBrowserActivity.class)));
        M3Ui.actionRow(moreCard, "发送文件到其它设备", "扫描同一 Wi-Fi 的手表，用系统选择器挑文件", () ->
                startActivity(new Intent(this, LanSendActivity.class)));

        refresh();
    }

    /** 点地址卡片：复制到剪贴板，省去手动抄 IP。 */
    private void copyUrl() {
        String url = tvUrl.getText() != null ? tvUrl.getText().toString() : "";
        if (!url.startsWith("http")) {
            UiKit.toast(this, "服务未启动，暂无地址可复制");
            return;
        }
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("url", url));
            UiKit.toast(this, "地址已复制");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshing = true;
        mainHandler.post(new RefreshTick(this));
        // 兜底：安装器返回、或页面切回来时把队列里剩下的接着问（支持连续装多个）
        promptPendingApk();
    }

    @Override
    protected void onPause() {
        refreshing = false;
        super.onPause();
    }

    /** 定时刷新状态（上传计数会变），用弱引用避免 Activity 泄漏。 */
    private static final class RefreshTick implements Runnable {
        private final WeakReference<LanTransferActivity> ref;

        RefreshTick(LanTransferActivity a) {
            ref = new WeakReference<>(a);
        }

        @Override
        public void run() {
            LanTransferActivity a = ref.get();
            if (a == null || !a.refreshing) {
                return;
            }
            a.refresh();
            a.mainHandler.postDelayed(this, 1000);
        }
    }

    private void toggle() {
        LanTransferServer server = LanTransferService.getServer();
        if (server != null && server.isRunning()) {
            stopService(new Intent(this, LanTransferService.class));
            refresh();
            return;
        }
        if (!hasStoragePermission()) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_STORAGE);
            return;
        }
        startServer();
    }

    private void startServer() {
        // 需求方 2026-11-15：只在 WiFi 下开端口，禁止走移动数据
        if (!com.qinghe.music163pro.util.LanNetwork.isWifiConnected(this)) {
            UiKit.toast(this, "请连接 WiFi 后再开启局域网传歌（不使用移动数据）");
            tvState.setText("未连 WiFi");
            tvState.setTextColor(onSurfaceVariant);
            return;
        }
        Intent intent = new Intent(this, LanTransferService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        // 服务 onCreate→onStartCommand 有一点延迟，稍后再刷一次状态
        mainHandler.postDelayed(this::refresh, 400);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startServer();
        } else if (requestCode == REQ_STORAGE) {
            tvState.setText("需要存储权限");
            tvState.setTextColor(onSurfaceVariant);
        }
    }

    private boolean hasStoragePermission() {
        return ContextCompat.checkSelfPermission(this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** 只在文本真的变化时 setText —— 每秒刷新不重复触发布局（之前每秒 6 次 setText 会把滚动顶回去）。 */
    private static void setIfChanged(TextView tv, String text) {
        if (tv == null || text == null) {
            return;
        }
        CharSequence cur = tv.getText();
        if (cur != null && text.equals(cur.toString())) {
            return;
        }
        tv.setText(text);
    }

    private void refresh() {
        // 2026-12-19：记录刷新前的滚动位置，刷新后若被顶回去就恢复（修「往下滚回顶部」）
        final int keepY = scrollView == null ? -1 : scrollView.getScrollY();
        LanTransferServer server = LanTransferService.getServer();
        boolean on = server != null && server.isRunning();
        if (on) {
            setIfChanged(tvState, "运行中");
            tvState.setTextColor(COLOR_ONLINE);
            String ip = LanTransferServer.getLanAddress(this);
            boolean hasIp = ip != null && !ip.isEmpty();
            setIfChanged(tvUrl, hasIp ? "http://" + ip + ":" + server.getPort() : "未获取到局域网 IP");
            setIfChanged(tvUrlHint, hasIp ? "在电脑浏览器打开上面这个地址" : "请确认手表已连上 Wi-Fi");
            int count = server.getUploadedCount();
            setIfChanged(tvCount, count + " 个文件");
            setIfChanged(tvLast, count > 0
                    ? "最近：" + server.getLastFileName()
                    : "还没有收到文件，传一个试试");
            setIfChanged(btnToggle, "停止");
        } else {
            setIfChanged(tvState, "已停止");
            tvState.setTextColor(onSurfaceVariant);
            setIfChanged(tvUrl, "—");
            setIfChanged(tvUrlHint, "点下面的「开始」启动临时 HTTP 服务");
            setIfChanged(tvCount, "0 个文件");
            setIfChanged(tvLast, "服务没开，浏览器打不开手表上的地址");
            setIfChanged(btnToggle, "开始");
        }
        if (scrollView != null && keepY > 0) {
            scrollView.post(() -> {
                if (scrollView != null && scrollView.getScrollY() < keepY - 60) {
                    scrollView.scrollTo(0, keepY);
                }
            });
        }
    }

    // ==================== 收到 APK：提示安装（2026-11-28） ====================

    /** 正在弹「是否安装」，避免监听回调与 onResume 兜底同时弹两个框。 */
    private boolean apkPromptShowing;

    @Override
    protected void onStart() {
        super.onStart();
        // 只在本页可见时接 APK 回调；离开页面就取消，避免持有已销毁的 Activity
        LanTransferServer.setApkReceivedListener(apk -> promptPendingApk());
    }

    @Override
    protected void onStop() {
        LanTransferServer.setApkReceivedListener(null);
        super.onStop();
    }

    /**
     * 从队列里取一个 APK 问用户是否安装。
     *
     * <p>装完回到本页会再走一次 onResume → 继续问下一个，直到队列空。</p>
     */
    private void promptPendingApk() {
        if (apkPromptShowing || isFinishing()) {
            return;
        }
        final java.io.File apk = LanTransferServer.pollPendingApk();
        if (apk == null) {
            return;
        }
        apkPromptShowing = true;
        int remain = LanTransferServer.pendingApkCount();
        final com.qinghe.music163pro.util.WatchPopup popup =
                com.qinghe.music163pro.util.WatchPopup.create(this)
                        .title("检测到安装包")
                        .content("收到「" + apk.getName() + "」，是否立即安装？"
                                + (remain > 0 ? "\n装完还有 " + remain + " 个待安装" : ""));
        popup.button("跳过", com.qinghe.music163pro.util.WatchPopup.STYLE_SECONDARY, () -> {
            apkPromptShowing = false;
            promptPendingApk();     // 跳过这个，接着问下一个
        });
        popup.button("安装", com.qinghe.music163pro.util.WatchPopup.STYLE_PRIMARY, () -> {
            apkPromptShowing = false;
            com.qinghe.music163pro.util.ApkInstallHelper.install(this, apk);
            // 装完从安装器返回会走 onResume，继续问队列里剩下的
        });
        popup.show();
    }
}
