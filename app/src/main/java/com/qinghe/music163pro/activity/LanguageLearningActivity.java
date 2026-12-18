package com.qinghe.music163pro.activity;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.util.AiLyricApi;
import com.qinghe.music163pro.util.AiLyricCache;
import com.qinghe.music163pro.util.AiLyricSettings;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.UiScale;
import com.qinghe.music163pro.util.WatchBackButton;
import com.qinghe.music163pro.util.WatchMenuDialog;
import com.qinghe.music163pro.util.WatchPopup;

import java.util.Locale;

/**
 * 高级歌词翻译设置页（2026-12-11 按 M3E 重做）。
 *
 * <p>版式与原版的差别：</p>
 * <ul>
 *   <li>原来每一行都是一张卡片，行间距 4dp 散着铺，长页面看不出分组；
 *       现在按「翻译服务 / 词类配色 / 缓存与用量 / 说明」四组，每组一张卡片；</li>
 *   <li>组标题用 12sp 次级色（原来是彩色小标题混在彩色文字里）；</li>
 *   <li>键值行：左边「名称 + 一句话说明」，右边「当前值」，层级固定，不再每行三种字号乱跳；</li>
 *   <li>词类配色改成两列网格，8 项从 8 行压缩到 4 行，一屏就能看到。</li>
 * </ul>
 *
 * <p>功能新增：<b>自定义 OpenAI 兼容服务</b>（接口地址 / Key / 模型 / 流式开关），
 * 详见 {@link AiLyricSettings} 与 {@link AiLyricApi}。</p>
 */
public class LanguageLearningActivity extends BaseWatchActivity {

    private CompoundButton switchEnabled;
    private CompoundButton switchStream;
    private TextView tvProviderValue;
    private TextView tvKeyValue;
    private TextView tvModelValue;
    private TextView tvBaseValue;
    private TextView tvStatsValue;
    private TextView tvTestState;
    private LinearLayout baseRow;

    private int onSurface;
    private int onSurfaceVariant;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onSurface = ThemeManager.onSurface(this);
        onSurfaceVariant = ThemeManager.onSurfaceVariant(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(M3Ui.px(this, 12), 0, M3Ui.px(this, 12), M3Ui.px(this, 24));
        scroll.addView(root);
        setContentView(scroll);

        addTitleBar(root);

        // ── 翻译服务 ──
        LinearLayout serviceCard = M3Ui.section(root, "翻译服务");
        serviceCard.setPadding(M3Ui.px(this, 6), M3Ui.px(this, 4),
                M3Ui.px(this, 6), M3Ui.px(this, 4));

        serviceCard.addView(buildSwitchRow("高级歌词翻译", "歌词按词性着色；没有翻译的歌交给 AI",
                AiLyricSettings.isEnabled(this), (btn, checked) -> {
                    if (!checked) {
                        AiLyricSettings.setEnabled(this, false);
                        toast("已关闭高级歌词翻译（歌词页「AI」按钮仍可单次激活）");
                        return;
                    }
                    if (!AiLyricSettings.hasApiKey(this)) {
                        btn.setChecked(false);
                        toast(AiLyricSettings.isCustomProvider(this)
                                ? "请先填写自定义服务的 API Key" : "请先填写 DeepSeek API Key");
                        showKeyDialog();
                        return;
                    }
                    AiLyricSettings.setEnabled(this, true);
                    toast("已开启高级歌词翻译");
                }));

        tvProviderValue = addValueRow(serviceCard, "服务来源",
                "官方 Key 或中转站 / 自建服务都在这儿切", this::showProviderMenu);

        tvKeyValue = addValueRow(serviceCard, "API Key", "混淆保存在本机（非明文）",
                this::showKeyDialog);

        tvModelValue = addValueRow(serviceCard, "模型", null, this::showModelDialog);

        baseRow = addValueRowContainer(serviceCard, "接口地址",
                "中转站或自建服务，如 https://xxx.com/v1", this::showBaseDialog);
        tvBaseValue = (TextView) baseRow.getTag();

        serviceCard.addView(buildSwitchRow("流式输出", "边生成边返回；不支持的服务自动回退",
                AiLyricSettings.isStreamEnabled(this), (btn, checked) ->
                        AiLyricSettings.setStreamEnabled(this, checked)));

        tvTestState = addValueRow(serviceCard, "测试连接",
                "发一条最小请求，验证地址 / Key / 模型", this::runTest);

        // ── 词类配色 ──
        LinearLayout legendCard = M3Ui.section(root, "词类配色");
        addLegendGrid(legendCard);

        // ── 缓存与用量 ──
        LinearLayout cacheCard = M3Ui.section(root, "缓存与用量");
        tvStatsValue = addValueRow(cacheCard, "已分析",
                "同一首歌只分析一次，缓存在 /sdcard/163MusicPlus/ai_lyrics",
                this::showCacheMenu);

        // ── 说明 ──
        LinearLayout noteCard = M3Ui.section(root, "说明");
        M3Ui.body(noteCard, "开启后，分析某首歌时会把它的歌词、歌名、歌手、专辑发送到"
                + "你选择的服务；结果缓存在手表上，同一首歌不会重复消耗 token。"
                + "关闭总开关后，歌词页右上角的「AI」按钮仍可对当前这首歌单次激活。");

        refreshValues();
    }

    private void addTitleBar(LinearLayout root) {
        RelativeLayout titleBar = new RelativeLayout(this);
        titleBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        WatchBackButton.applyTitleBarInset(this, titleBar);

        TextView title = new TextView(this);
        title.setText("高级歌词翻译");
        title.setTextColor(onSurface);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimensionPixelSize(R.dimen.watch_title_text_size));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT);
        lp.addRule(RelativeLayout.CENTER_VERTICAL);
        title.setLayoutParams(lp);
        titleBar.addView(title);
        root.addView(titleBar);

        // 浮动返回按钮底边低于标题行，补一段空隙，避免压住第一组标题
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, M3Ui.px(this, 28)));
        root.addView(gap);
    }

    // ==================== 行构件 ====================

    /** 开关行：左「标题 + 说明」，右 MaterialSwitch。 */
    private LinearLayout buildSwitchRow(String title, String hint, boolean checked,
                                        CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(M3Ui.px(this, 6), M3Ui.px(this, 6),
                M3Ui.px(this, 6), M3Ui.px(this, 6));

        row.addView(buildTextColumn(title, hint));

        com.google.android.material.materialswitch.MaterialSwitch btn =
                new com.google.android.material.materialswitch.MaterialSwitch(this);
        btn.setTextOn("");
        btn.setTextOff("");
        btn.setChecked(checked);
        btn.setOnCheckedChangeListener(listener);
        // 界面缩放补偿，但设上限：放大系数很大会让开关比整行文字还抢眼
        float scale = Math.min(UiScale.getScale(this), 1.15f);
        btn.setScaleX(scale);
        btn.setScaleY(scale);
        row.addView(btn);

        if ("高级歌词翻译".equals(title)) {
            switchEnabled = btn;
        } else {
            switchStream = btn;
        }
        return row;
    }

    /** 键值行：左「标题 + 说明」，右值（次级→主色），整行可点。 */
    private TextView addValueRow(LinearLayout card, String title, String hint, Runnable onClick) {
        LinearLayout container = addValueRowContainer(card, title, hint, onClick);
        return (TextView) container.getTag();
    }

    private LinearLayout addValueRowContainer(LinearLayout card, String title, String hint,
                                              Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_row_transparent_ripple);
        row.setClickable(true);
        row.setFocusable(true);
        row.setPadding(M3Ui.px(this, 6), M3Ui.px(this, 6),
                M3Ui.px(this, 6), M3Ui.px(this, 6));

        row.addView(buildTextColumn(title, hint));

        TextView value = new TextView(this);
        value.setTextColor(ThemeManager.accentColor(this));
        value.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 13));
        value.setGravity(Gravity.END);
        // 接口地址这类长值不能撑破卡片：限制宽度、最多两行、中间省略
        value.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.42f));
        value.setMaxLines(2);
        value.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(M3Ui.px(this, 8));
        value.setLayoutParams(lp);
        row.addView(value);
        row.setTag(value);

        if (onClick != null) {
            row.setOnClickListener(v -> onClick.run());
        }
        card.addView(row);
        return row;
    }

    private LinearLayout buildTextColumn(String title, String hint) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(onSurface);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 16));
        column.addView(tvTitle);

        if (hint != null && !hint.isEmpty()) {
            TextView tvHint = new TextView(this);
            tvHint.setText(hint);
            tvHint.setTextColor(onSurfaceVariant);
            tvHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 12));
            column.addView(tvHint);
        }
        return column;
    }

    /** 词类配色两列网格：8 项压成 4 行。 */
    private void addLegendGrid(LinearLayout card) {
        String[][] items = {
                {"代词", "0xFF4C9AFF"}, {"动词", "0xFFFF6B6B"},
                {"名词", "0xFF37C978"}, {"形容词", "0xFFB57BFF"},
                {"副词", "0xFF2FD3C9"}, {"介词 / 连词", "0xFFFFC145"},
                {"短语 / 习语", "0xFFE0A33E"}, {"其它", "0xFF8C9BB5"},
        };
        for (int i = 0; i < items.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, M3Ui.px(this, 2), 0, M3Ui.px(this, 2));
            row.addView(buildLegendCell(items[i][0], items[i][1]));
            if (i + 1 < items.length) {
                row.addView(buildLegendCell(items[i + 1][0], items[i + 1][1]));
            }
            card.addView(row);
        }
    }

    private LinearLayout buildLegendCell(String name, String colorHex) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(M3Ui.px(this, 4), M3Ui.px(this, 3),
                M3Ui.px(this, 4), M3Ui.px(this, 3));
        cell.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        View swatch = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((int) Long.parseLong(colorHex.substring(2), 16));
        bg.setCornerRadius(M3Ui.px(this, 3));
        swatch.setBackground(bg);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                M3Ui.px(this, 14), M3Ui.px(this, 10));
        swLp.setMarginEnd(M3Ui.px(this, 6));
        cell.addView(swatch, swLp);

        TextView tv = new TextView(this);
        tv.setText(name);
        tv.setTextColor(onSurfaceVariant);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 12));
        tv.setSingleLine(true);
        cell.addView(tv);
        return cell;
    }

    // ==================== 状态刷新 ====================

    @Override
    protected void onResume() {
        super.onResume();
        refreshValues();
    }

    private void refreshValues() {
        boolean custom = AiLyricSettings.isCustomProvider(this);
        if (switchEnabled != null) {
            switchEnabled.setChecked(AiLyricSettings.isEnabled(this));
        }
        if (switchStream != null) {
            switchStream.setChecked(AiLyricSettings.isStreamEnabled(this));
        }
        if (tvProviderValue != null) {
            tvProviderValue.setText(custom ? "自定义" : "DeepSeek");
        }
        if (tvKeyValue != null) {
            tvKeyValue.setText(AiLyricSettings.maskedActiveApiKey(this));
        }
        if (tvModelValue != null) {
            tvModelValue.setText(AiLyricSettings.getActiveModel(this));
        }
        if (baseRow != null && tvBaseValue != null) {
            baseRow.setVisibility(custom ? View.VISIBLE : View.GONE);
            tvBaseValue.setText(AiLyricSettings.getCustomBase(this));
        }
        if (tvStatsValue != null) {
            tvStatsValue.setText(String.format(Locale.CHINA, "%d 首 · %s\n累计 %d 次 / %d tokens",
                    AiLyricCache.countSongs(), AiLyricCache.sizeText(),
                    AiLyricSettings.getTotalRequests(this), AiLyricSettings.getTotalTokens(this)));
        }
    }

    // ==================== 交互 ====================

    private void showProviderMenu() {
        final String[] labels = {"DeepSeek 官方", "自定义（OpenAI 兼容）"};
        boolean custom = AiLyricSettings.isCustomProvider(this);
        WatchMenuDialog.show(this, "翻译服务" + (custom ? "（当前：自定义）" : "（当前：DeepSeek）"),
                labels, which -> {
                    if (which == 0) {
                        AiLyricSettings.setProvider(this, AiLyricSettings.PROVIDER_DEEPSEEK);
                    } else if (which == 1) {
                        AiLyricSettings.setProvider(this, AiLyricSettings.PROVIDER_CUSTOM);
                    }
                    refreshValues();
                });
    }

    private void showKeyDialog() {
        boolean custom = AiLyricSettings.isCustomProvider(this);
        WatchPopup popup = WatchPopup.create(this)
                .title((custom ? "自定义服务" : "DeepSeek") + " API Key")
                .description("仅保存在本机（混淆存储）")
                .input("sk-…", AiLyricSettings.getActiveApiKey(this));
        popup.cancelButton();
        popup.button("清空", WatchPopup.STYLE_SECONDARY, () -> {
            AiLyricSettings.setActiveApiKey(this, "");
            refreshValues();
        });
        popup.primaryButton("保存", text -> {
            AiLyricSettings.setActiveApiKey(this, text == null ? "" : text);
            refreshValues();
            toast("已保存（混淆存储）");
        });
        popup.show();
    }

    private void showModelDialog() {
        boolean custom = AiLyricSettings.isCustomProvider(this);
        final String def = custom ? AiLyricSettings.DEFAULT_CUSTOM_MODEL
                : AiLyricSettings.DEFAULT_MODEL;
        WatchPopup popup = WatchPopup.create(this)
                .title("模型名")
                .description("默认：" + def)
                .input(def, AiLyricSettings.getActiveModel(this));
        popup.cancelButton();
        popup.button("恢复默认", WatchPopup.STYLE_SECONDARY, () -> {
            AiLyricSettings.setActiveModel(this, def);
            refreshValues();
        });
        popup.primaryButton("保存", text -> {
            AiLyricSettings.setActiveModel(this, text == null ? "" : text);
            refreshValues();
        });
        popup.show();
    }

    private void showBaseDialog() {
        WatchPopup popup = WatchPopup.create(this)
                .title("接口地址")
                .description("填 https://host/v1 即可；已带 /chat/completions 也可")
                .input(AiLyricSettings.DEFAULT_CUSTOM_BASE, AiLyricSettings.getCustomBase(this));
        popup.cancelButton();
        popup.button("恢复默认", WatchPopup.STYLE_SECONDARY, () -> {
            AiLyricSettings.setCustomBase(this, AiLyricSettings.DEFAULT_CUSTOM_BASE);
            refreshValues();
        });
        popup.primaryButton("保存", text -> {
            AiLyricSettings.setCustomBase(this, text == null ? "" : text);
            refreshValues();
        });
        popup.show();
    }

    private void runTest() {
        if (!AiLyricSettings.hasApiKey(this)) {
            toast(AiLyricSettings.isCustomProvider(this)
                    ? "请先填写自定义服务的 API Key" : "请先填写 API Key");
            return;
        }
        tvTestState.setText("测试中…");
        AiLyricApi.testConnection(this, new AiLyricApi.Callback() {
            @Override
            public void onResult(AiLyricApi.Reply reply) {
                tvTestState.setText("连接正常");
                toast("连接正常（" + AiLyricSettings.getActiveModel(LanguageLearningActivity.this) + "）");
                refreshValues();
            }

            @Override
            public void onError(String message) {
                tvTestState.setText("失败");
                toast("测试失败：" + message);
                refreshValues();
            }

            @Override
            public void onDelta(String accumulated) {
                // 流式：露出「已经回来多少字」，证明是真流式而不是等最后一次性返回
                tvTestState.setText("接收中 " + accumulated.length() + " 字");
            }
        });
    }

    private void showCacheMenu() {
        WatchMenuDialog.show(this,
                "缓存与用量（" + AiLyricCache.countSongs() + " 首 · " + AiLyricCache.sizeText() + "）",
                new String[]{"清空 AI 歌词缓存", "重置用量统计"}, which -> {
                    if (which == 0) {
                        WatchPopup.confirm(this, "清空缓存",
                                "将删除 /sdcard/163MusicPlus/ai_lyrics 下的全部分析结果，"
                                        + "下次打开需要重新消耗 token。",
                                "清空", true, () -> {
                                    AiLyricCache.clearAll();
                                    refreshValues();
                                    toast("缓存已清空");
                                });
                    } else {
                        AiLyricSettings.resetUsage(this);
                        refreshValues();
                        toast("用量统计已重置");
                    }
                });
    }

    private void toast(String msg) {
        UiKit.toast(this, msg);
    }
}
