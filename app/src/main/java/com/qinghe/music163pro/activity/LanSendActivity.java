package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.qinghe.music163pro.R;
import com.qinghe.music163pro.util.LanDiscovery;
import com.qinghe.music163pro.util.LanTransferServer;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;
import com.qinghe.music163pro.util.WatchMenuDialog;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 手表端「发送文件」（2026-11-28 组网互传；2026-12-12 M3E 重做）。
 *
 * <p>文件选择改用<b>系统文件选择器</b>（SAF，任意目录都能选），不再只扫 Music / TransFiles。</p>
 *
 * <p><b>这次重做只动版式，不动收发逻辑</b>：改版前是「居中标题 + 两张自带底色的行卡 +
 * 一行灰字 + 一个手搓圆角按钮」，行卡是 {@code bg_card_tile}（自带内缩 + 1dp 描边），
 * 和「局域网传歌 / 音乐信息」的 M3E 分组卡不是一套皮。现在统一成：</p>
 * <ul>
 *   <li>分组标题 {@link M3Ui#sectionLabel}；</li>
 *   <li>每组一张 {@link M3Ui#card}，卡内用可点行（目标 / 文件）与正文（进度）；</li>
 *   <li>主按钮走 {@link UiKit#m3Button}（胶囊 + 主色），不再自绘 GradientDrawable。</li>
 * </ul>
 */
public class LanSendActivity extends BaseWatchActivity {

    private static final int REQ_PICK = 0x2A;

    /** 选中的文件（content:// 或 file:// 都能读）。 */
    private static final class Picked {
        final Uri uri;
        final String name;
        final long size;

        Picked(Uri uri, String name, long size) {
            this.uri = uri;
            this.name = name;
            this.size = size;
        }
    }

    private TextView tvDevice;
    private TextView tvDeviceSub;
    private TextView tvFiles;
    private TextView tvFilesSub;
    private TextView tvProgress;
    private MaterialButton btnSend;

    private LanDiscovery.Peer target;
    /** 目标是「网页端」：文件复制到 TransFiles 并登记进收件箱，网页可下载。 */
    private boolean webTarget;
    private final List<Picked> picked = new ArrayList<>();
    private boolean sending;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(M3Ui.px(this, 12), 0, M3Ui.px(this, 12), M3Ui.px(this, 24));
        scroll.addView(root);
        setContentView(scroll);

        RelativeLayout titleBar = new RelativeLayout(this);
        titleBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        WatchBackButton.applyTitleBarInset(this, titleBar);

        TextView title = new TextView(this);
        title.setText("发送文件");
        title.setTextColor(ThemeManager.onSurface(this));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimensionPixelSize(R.dimen.watch_title_text_size));
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setLayoutParams(new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT));
        titleBar.addView(title);
        root.addView(titleBar);
        WatchBackButton.alignTitleStart(this, title);

        // ── 组 1：发给谁 ──
        LinearLayout targetCard = M3Ui.section(root, "发给谁");
        LinearLayout deviceRow = M3Ui.actionRow(targetCard,
                "选择目标设备", "扫描同一 Wi-Fi 的手表或网页端", this::scanDevices);
        // actionRow 的标题 / 副标题由 clickableRow 生成：标题是第 0 个子 View 的第 0 个子 View，
        // 这里直接按结构取回来，供扫描完刷新文案（不额外造一套行）。
        tvDevice = firstTextOf(deviceRow, 0);
        tvDeviceSub = firstTextOf(deviceRow, 1);

        // ── 组 2：发什么 ──
        LinearLayout fileCard = M3Ui.section(root, "发什么");
        LinearLayout fileRow = M3Ui.actionRow(fileCard,
                "选择文件", "打开系统文件选择器，可多选", this::pickFiles);
        tvFiles = firstTextOf(fileRow, 0);
        tvFilesSub = firstTextOf(fileRow, 1);

        // ── 组 3：进度 ──
        LinearLayout progressCard = M3Ui.section(root, "进度");
        tvProgress = M3Ui.body(progressCard, "先选目标设备，再选文件");

        btnSend = UiKit.m3Button(this, "发送", true);
        btnSend.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 16));
        btnSend.setOnClickListener(v -> startSend());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = M3Ui.px(this, 4);
        root.addView(btnSend, btnLp);

        refreshSummary();
    }

    /**
     * 取可点行里的第 {@code index} 个 TextView（0 = 标题，1 = 副标题）。
     *
     * <p>这样刷新文案不用另存一套排版，行本身还是 M3Ui 出的那一份。</p>
     */
    private static TextView firstTextOf(LinearLayout row, int index) {
        if (row.getChildCount() == 0 || !(row.getChildAt(0) instanceof LinearLayout)) {
            return null;
        }
        LinearLayout column = (LinearLayout) row.getChildAt(0);
        if (index < 0 || index >= column.getChildCount()) {
            return null;
        }
        return column.getChildAt(index) instanceof TextView
                ? (TextView) column.getChildAt(index) : null;
    }

    // ==================== 选设备 ====================

    private void scanDevices() {
        setRowText(tvDevice, tvDeviceSub, "正在扫描…", "同一 Wi-Fi 下的设备，几秒就好");
        new Thread(() -> {
            String selfIp = LanTransferServer.getLanAddress(LanSendActivity.this);
            int selfPort = 0;
            try {
                LanTransferServer running =
                        com.qinghe.music163pro.service.LanTransferService.getServer();
                if (running != null && running.isRunning()) {
                    selfPort = running.getPort();
                }
            } catch (Throwable ignored) {
            }
            final List<LanDiscovery.Peer> peers = LanDiscovery.scan(selfPort, selfIp);
            runOnUiThread(() -> {
                if (isFinishing()) {
                    return;
                }
                // 第 0 项固定是「网页端」：手表不能主动推给浏览器，
                // 选它就把文件登记进收件箱，网页「已接收」里能直接下载
                String[] labels = new String[peers.size() + 1];
                labels[0] = "网页端（浏览器下载）";
                for (int i = 0; i < peers.size(); i++) {
                    LanDiscovery.Peer p = peers.get(i);
                    labels[i + 1] = p.name + " · " + p.ip + ":" + p.port;
                }
                if (target == null && !webTarget) {
                    setRowText(tvDevice, tvDeviceSub,
                            "选择目标设备",
                            peers.isEmpty() ? "没发现其它手表，仍可发给网页端"
                                    : "发现 " + peers.size() + " 台，点这里选");
                }
                WatchMenuDialog.show(this, "选择设备", labels, which -> {
                    if (which == 0) {
                        target = null;
                        webTarget = true;
                        refreshSummary();
                        return;
                    }
                    int idx = which - 1;
                    if (idx < 0 || idx >= peers.size()) {
                        return;
                    }
                    target = peers.get(idx);
                    webTarget = false;
                    refreshSummary();
                });
            });
        }, "lan-scan").start();
    }

    // ==================== 选文件（系统选择器） ====================

    private void pickFiles() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQ_PICK);
        } catch (Exception e) {
            UiKit.toastLong(this, "系统没有可用的文件选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) {
            return;
        }
        picked.clear();
        try {
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    addPicked(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                addPicked(data.getData());
            }
        } catch (Exception e) {
            UiKit.toastLong(this, "读取所选文件失败");
        }
        refreshSummary();
    }

    private void addPicked(Uri uri) {
        if (uri == null) {
            return;
        }
        String name = null;
        long size = -1;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = c.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0) {
                    name = c.getString(nameIdx);
                }
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    size = c.getLong(sizeIdx);
                }
            }
        } catch (Exception ignored) {
        }
        if (name == null || name.isEmpty()) {
            name = uri.getLastPathSegment() == null ? "文件" : uri.getLastPathSegment();
        }
        picked.add(new Picked(uri, name, size));
        try {
            // 长期授权：发送时（甚至重进页面后）还能读这个 Uri
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
    }

    // ==================== 发送 ====================

    private void refreshSummary() {
        if (webTarget) {
            setRowText(tvDevice, tvDeviceSub, "网页端（浏览器下载）", "点这里重选");
        } else if (target != null) {
            setRowText(tvDevice, tvDeviceSub, target.name, target.ip + ":" + target.port + " · 点这里重选");
        }
        if (picked.isEmpty()) {
            setRowText(tvFiles, tvFilesSub, "选择文件", "打开系统文件选择器，可多选");
        } else {
            setRowText(tvFiles, tvFilesSub,
                    picked.size() + " 个文件",
                    picked.get(0).name + (picked.size() > 1 ? " 等" : ""));
        }
        boolean ready = (webTarget || target != null) && !picked.isEmpty() && !sending;
        btnSend.setAlpha(ready ? 1f : 0.45f);
    }

    /** 同时改一行可点行的标题与副标题（副标题可能不存在）。 */
    private static void setRowText(TextView title, TextView sub, String t, String s) {
        if (title != null) {
            title.setText(t);
        }
        if (sub != null) {
            sub.setText(s);
        }
    }

    private void startSend() {
        if (sending) {
            return;
        }
        if (target == null && !webTarget) {
            UiKit.toast(this, "请先选择目标设备");
            return;
        }
        if (picked.isEmpty()) {
            UiKit.toast(this, "请先选择要发送的文件");
            return;
        }
        sending = true;
        btnSend.setAlpha(0.45f);
        final List<Picked> files = new ArrayList<>(picked);
        final LanDiscovery.Peer peer = target;
        new Thread(() -> {
            if (webTarget) {
                sendToWeb(files);
                return;
            }
            int ok = 0;
            for (int i = 0; i < files.size(); i++) {
                final int index = i;
                final Picked f = files.get(i);
                runOnUiThread(() -> tvProgress.setText("发送中 " + (index + 1) + "/" + files.size()
                        + "：" + f.name));
                if (postFile(f, peer)) {
                    ok++;
                }
            }
            final int done = ok;
            runOnUiThread(() -> {
                sending = false;
                tvProgress.setText("发送完成：" + done + "/" + files.size() + " 个成功");
                refreshSummary();
                UiKit.toast(LanSendActivity.this, "已发送 " + done + " 个文件到 " + peer.name);
            });
        }, "lan-send").start();
    }

    /**
     * 「发给网页端」：把文件复制到 TransFiles 并登记进收件箱，
     * 网页的「已接收」里立刻能下载（不需要浏览器一直开着）。
     */
    private void sendToWeb(List<Picked> files) {
        LanTransferServer server = com.qinghe.music163pro.service.LanTransferService.getServer();
        java.io.File dir = LanTransferServer.defaultTransFilesDir();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
        int ok = 0;
        for (int i = 0; i < files.size(); i++) {
            final int index = i;
            final Picked f = files.get(i);
            runOnUiThread(() -> tvProgress.setText("发送到网页端 " + (index + 1) + "/" + files.size()
                    + "：" + f.name));
            java.io.File out = new java.io.File(dir, f.name);
            try (InputStream in = getContentResolver().openInputStream(f.uri);
                 OutputStream os = new java.io.FileOutputStream(out)) {
                if (in == null) {
                    continue;
                }
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    os.write(buf, 0, n);
                }
                if (server != null && server.publishToWeb(out, "本机")) {
                    ok++;
                }
            } catch (Exception e) {
                com.qinghe.music163pro.util.MusicLog.w("LanSend", "投递网页端失败 " + f.name, e);
            }
        }
        final int done = ok;
        runOnUiThread(() -> {
            sending = false;
            tvProgress.setText("已投递到网页端：" + done + "/" + files.size()
                    + " 个（在网页「已接收」里下载）");
            refreshSummary();
            UiKit.toast(LanSendActivity.this, "已投递 " + done + " 个文件，去网页下载");
        });
    }

    /** 直接 POST 到对方的 /upload（复用现有接收服务，不另开端口）。 */
    private boolean postFile(Picked file, LanDiscovery.Peer peer) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            String name = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20");
            StringBuilder url = new StringBuilder(peer.url())
                    .append("/upload?name=").append(name);
            if (file.name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                url.append("&kind=apk");
            }
            in = getContentResolver().openInputStream(file.uri);
            if (in == null) {
                return false;
            }
            long length = file.size;
            conn = (HttpURLConnection) new URL(url.toString()).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            if (length > 0) {
                conn.setFixedLengthStreamingMode(length);
            } else {
                // 部分 provider 不给 SIZE，退化成 chunked（服务端按 Content-Length 读，
                // 这种情况下可能记成 0 字节，属已知限制）
                conn.setChunkedStreamingMode(32 * 1024);
            }
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(60000);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            OutputStream out = conn.getOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            out.close();
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            com.qinghe.music163pro.util.MusicLog.w("LanSend", "发送失败 " + file.name, e);
            return false;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
