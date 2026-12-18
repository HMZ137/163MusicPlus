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
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;

/**
 * 背景设置（hub）：播放页/歌词页背景、局域网传歌网页背景、默认封面。
 *
 * <p><b>2026-12-19 M3E 完全重构</b>：改版前是旧写法 —— 硬编码 #1E1F24 底、14dp 圆角、
 * {@code RippleDrawable} 白色 mask（之前反馈过 mask 会退化成矩形）、15sp 居中大标题、
 * 14sp/10sp 文案，与 {@link LanPageBackgroundActivity} / {@link LanTransferActivity}
 * 等 M3E 页面完全不是一套语言。</p>
 *
 * <p>现在与其它 M3E 页同一骨架：标题栏（watch_title_text_size + {@code alignTitleStart}，
 * 悬浮返回键占位由 {@code applyTitleBarInset} 给） + {@link M3Ui#section} 分组卡 +
 * {@link M3Ui#actionRow} 可点行；整页包在 {@link ScrollView} 里可纵向滚动。</p>
 */
public class BackgroundHubActivity extends BaseWatchActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 滚动容器（与其余 M3E 页面一致：fillViewport + 语义底色）
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(M3Ui.px(this, 12), 0, M3Ui.px(this, 12), M3Ui.px(this, 24));
        scroll.addView(root);
        setContentView(scroll);

        // ── 标题栏（G5 规范：居中文本 + alignTitleStart 顶格；预留浮动返回键占位）──
        // 2026-12-19：标题栏统一为设置页同款（15sp + applyTitleBarInset 直接作用在 TextView，高度撑到返回键底边）。
        // 原来 watch_title_text_size 大标题 + RelativeLayout 容器占位不足，首个分组标题会被浮动返回键压住。
        TextView title = new TextView(this);
        title.setText("背景设置");
        title.setTextColor(ThemeManager.onSurface(this));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, M3Ui.px(this, 6), 0, M3Ui.px(this, 10));
        root.addView(title);
        WatchBackButton.applyTitleBarInset(this, title);

        // ── 组：背景入口（与 LanPageBackground / LanTransfer 同一套 section + actionRow）──
        LinearLayout card = M3Ui.section(root, "背景");
        M3Ui.actionRow(card, "播放页 / 歌词页背景", "封面 / 自定义图 / 流体 / 模糊",
                () -> startActivity(new Intent(this, BackgroundSettingsActivity.class)));
        M3Ui.actionRow(card, "局域网传歌网页背景", "浏览器上传页的背景图与模糊",
                () -> startActivity(new Intent(this, LanPageBackgroundActivity.class)));
        M3Ui.actionRow(card, "默认封面", "歌曲无封面信息时的兜底图",
                () -> startActivity(new Intent(this, DefaultCoverActivity.class)));

        // ── 组：说明 ──
        LinearLayout noteCard = M3Ui.section(root, "说明");
        M3Ui.body(noteCard,
                "「播放页 / 歌词页背景」作用在主播放界面下方；"
                        + "「局域网传歌网页背景」只影响同一 Wi-Fi 下的浏览器上传页。");
    }
}
