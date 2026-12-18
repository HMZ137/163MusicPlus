package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.util.LanPageBackground;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;

/**
 * 局域网传歌网页背景（需求 2026-11-21 任务 1）：选图 + 模糊档位。
 *
 * <p><b>2026-12-12 M3E 重做</b>：改版前是三个长得一模一样的大圆角按钮 ——
 * 全是「主色文字 + 深灰底」，看不出哪个是主操作、哪个是清除、当前又是什么状态；
 * 标题也用 15sp sp 字号配手写 padding，和别的 M3E 页不同源。</p>
 *
 * <p>现在：状态进「键值行」，动作进「可点行」，说明进「正文」；模糊档位单独成组。</p>
 */
public class LanPageBackgroundActivity extends BaseWatchActivity {

    private static final int REQ_PICK = 4101;

    private static final String[] BLUR_LABELS = {"关闭", "弱", "中", "强"};

    /** 当前是否已设置背景图（键值行右侧的值）。 */
    private TextView tvHasImage;
    /** 模糊档位（键值行右侧的值）。 */
    private TextView tvBlur;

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
        title.setText("局域网网页背景");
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

        // ── 组 1：背景图 ──
        LinearLayout imageCard = M3Ui.section(root, "背景图");
        tvHasImage = M3Ui.keyValueEditable(imageCard, "当前", "未设置");
        M3Ui.actionRow(imageCard, "选择图片", "从相册挑一张，作为上传页背景", () ->
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT)
                        .setType("image/*"), REQ_PICK));
        M3Ui.actionRow(imageCard, "清除背景", "恢复上传页默认深色", () -> {
            LanPageBackground.clear(this);
            refresh();
            UiKit.toast(this, "已清除，网页恢复默认深色");
        });

        // ── 组 2：模糊 ──
        LinearLayout blurCard = M3Ui.section(root, "模糊");
        tvBlur = M3Ui.keyValueEditable(blurCard, "强度", "关闭");
        M3Ui.actionRow(blurCard, "切换档位", "关闭 → 弱 → 中 → 强，循环切换", () -> {
            int next = (LanPageBackground.getBlurLevel(this) + 1) % BLUR_LABELS.length;
            LanPageBackground.setBlurLevel(this, next);
            refresh();
        });
        M3Ui.body(blurCard, "模糊越强，网页上的歌名与按钮越清楚；纯色背景图可以放心用强档。");

        // ── 组 3：说明 ──
        LinearLayout helpCard = M3Ui.section(root, "说明");
        M3Ui.body(helpCard,
                "背景图由手表通过 /api/lan-bg 下发给上传页，只在局域网内传输，不上传任何服务器。"
                        + "没设置时上传页用默认深色。");

        refresh();
    }

    private void refresh() {
        if (tvHasImage != null) {
            tvHasImage.setText(LanPageBackground.has(this) ? "已设置" : "未设置");
        }
        if (tvBlur != null) {
            int level = LanPageBackground.getBlurLevel(this);
            tvBlur.setText(BLUR_LABELS[Math.max(0, Math.min(BLUR_LABELS.length - 1, level))]);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            LanPageBackground.save(this, data.getData());
            refresh();
            UiKit.toast(this, "已保存网页背景");
        }
    }
}
