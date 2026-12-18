package com.qinghe.music163pro.util;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * M3E 版式构件（2026-12-11）。
 *
 * <p>「音乐信息」「高级歌词翻译」两个页面原来是一堆 label:value 文本直接堆在
 * ScrollView 里，靠彩色小节标题 + 分割线 + 缩进区分层次，信息一多就糊成一片。
 * 这里把 M3E 的三件套固定下来：</p>
 * <ul>
 *   <li>{@link #sectionLabel} —— 组标题（12sp / onSurfaceVariant / 左缩进 4dp），
 *       不再用强调色（强调色留给可点元素）；</li>
 *   <li>{@link #card} —— 分组容器（surfaceContainerHigh + 18dp 圆角 + 12/10dp 内边距），
 *       组内多行不再画分割线，靠间距与文字层级区分；</li>
 *   <li>{@link #keyValue} —— 卡片内一行「标签 / 值」，标签 12sp variant、值 14sp 主体色。</li>
 * </ul>
 *
 * <p>尺寸统一走 {@link WatchUiUtils#px(Context, int)}，与全站界面缩放系数一致。</p>
 */
public final class M3Ui {

    private M3Ui() {
    }

    public static int px(Context c, int dp) {
        return WatchUiUtils.px(c, dp);
    }

    // ==================== 组标题 ====================

    /** 组标题：12sp、onSurfaceVariant、左 4dp，上 12dp / 下 6dp。 */
    public static TextView sectionLabel(Context c, String text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurfaceVariant(c));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 13));
        tv.setPadding(px(c, 4), px(c, 2), px(c, 4), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(c, 12);
        lp.bottomMargin = px(c, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    // ==================== 卡片 ====================

    /** 分组卡片：surfaceContainerHigh + 18dp 圆角，内边距 12/10，底部 8dp 间距。 */
    public static LinearLayout card(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ThemeManager.surfaceContainerHigh(c));
        bg.setCornerRadius(UiKit.cardRadiusPx(c));
        card.setBackground(bg);
        card.setPadding(px(c, 12), px(c, 10), px(c, 12), px(c, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(c, 8);
        card.setLayoutParams(lp);
        return card;
    }

    /** 小节标题 + 卡片一起挂到 root 上，返回卡片供继续填充。 */
    public static LinearLayout section(LinearLayout root, String label) {
        Context c = root.getContext();
        TextView tv = sectionLabel(c, label);
        root.addView(tv);
        LinearLayout card = card(c);
        root.addView(card);
        return card;
    }

    /** 卡片内一行「标签 / 值」：标签 13sp variant，值 16sp 主体色，右对齐可换行。 */
    public static void keyValue(LinearLayout card, String label, String value) {
        // 空值不占位（沿用改版前行为：音乐信息页里很多字段是可选的）
        if (value == null || value.isEmpty()) {
            return;
        }
        keyValueEditable(card, label, value);
    }

    /**
     * 同 {@link #keyValue}，但把「值」控件返回，供页面自己刷新。
     *
     * <p>2026-12-12：局域网传歌要每秒改「状态 / 已接收」这几行的值，原来的 keyValue
     * 只往卡片里塞 View、不给句柄，调用方只能 addView 之后再翻 lastChild 取，很脆。</p>
     */
    public static TextView keyValueEditable(LinearLayout card, String label, String value) {
        Context c = card.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(c, 4), 0, px(c, 4));

        TextView tvLabel = new TextView(c);
        tvLabel.setText(label);
        tvLabel.setTextColor(ThemeManager.onSurfaceVariant(c));
        tvLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 13));
        row.addView(tvLabel);

        TextView tvValue = new TextView(c);
        tvValue.setText(value);
        tvValue.setTextColor(ThemeManager.onSurface(c));
        tvValue.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 16));
        tvValue.setGravity(Gravity.END);
        tvValue.setMaxLines(2);
        tvValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        vLp.setMarginStart(px(c, 10));
        tvValue.setLayoutParams(vLp);
        row.addView(tvValue);

        card.addView(row);
        return tvValue;
    }

    /**
     * 卡片内的可点行：标题 + 副标题 + 右侧箭头。
     *
     * <p>样式与 {@link #clickableRow} 同源（16sp / 12sp、透明涟漪），只多了箭头 ——
     * 「会跳到别的页面」的行需要这个视觉提示。行挂在 card 里，不再单独包卡片。</p>
     */
    public static LinearLayout actionRow(LinearLayout card, String title, String subtitle,
                                         Runnable action) {
        Context c = card.getContext();
        LinearLayout row = clickableRow(c, title, subtitle);

        TextView arrow = new TextView(c);
        arrow.setText("\u203A");
        arrow.setTextColor(ThemeManager.onSurfaceVariant(c));
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 16));
        row.addView(arrow);

        row.setOnClickListener(v -> {
            if (action != null) {
                action.run();
            }
        });
        card.addView(row);
        return row;
    }

    /** 卡片内一段正文（13sp，secondary 色）。 */
    public static TextView body(LinearLayout card, String text) {
        Context c = card.getContext();
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurfaceVariant(c));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 14));
        tv.setLineSpacing(px(c, 2), 1f);
        tv.setPadding(0, px(c, 2), 0, px(c, 4));
        card.addView(tv);
        return tv;
    }

    /** 卡片内小标题（14sp 加粗，primary 色）。 */
    public static TextView cardTitle(LinearLayout card, String text) {
        Context c = card.getContext();
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurface(c));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 15));
        tv.setTypeface(tv.getTypeface(), Typeface.BOLD);
        tv.setPadding(0, px(c, 2), 0, px(c, 2));
        card.addView(tv);
        return tv;
    }

    /** 卡片间的空白（用于卡片内需要分段的场合）。 */
    public static View gap(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, px(c, dp)));
        return v;
    }

    // ==================== 可点行 ====================

    /**
     * 可点行：左侧可选封面（40dp），右侧标题 + 副标题。
     *
     * <p>背景用透明涟漪（卡片底色透出来），不再给每行单独上卡片底 ——
     * 一行一张卡片正是原来「杂乱」的来源之一。</p>
     */
    public static LinearLayout clickableRow(Context c, String title, String subtitle) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(com.qinghe.music163pro.R.drawable.bg_row_transparent_ripple);
        row.setClickable(true);
        row.setFocusable(true);
        row.setPadding(px(c, 4), px(c, 6), px(c, 4), px(c, 6));

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        column.setPadding(px(c, 8), 0, 0, 0);

        TextView tvTitle = new TextView(c);
        tvTitle.setText(title);
        tvTitle.setTextColor(ThemeManager.onSurface(c));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 16));
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        column.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(c);
            tvSub.setText(subtitle);
            tvSub.setTextColor(ThemeManager.onSurfaceVariant(c));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 12));
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            column.addView(tvSub);
        }

        row.addView(column);
        return row;
    }

    /** 胶囊标签：accent 版为主色底 12% + 主色字；普通版为 surfaceVariant 底 + 次级字。 */
    public static TextView chip(Context c, String text, boolean accent) {
        TextView tv = new TextView(c);
        tv.setText(text);
        int accentColor = ThemeManager.accentColor(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(px(c, 999));
        if (accent) {
            bg.setColor(UiKit.withAlpha(accentColor, 0x24));
            tv.setTextColor(accentColor);
        } else {
            bg.setColor(ThemeManager.surfaceContainer(c));
            tv.setTextColor(ThemeManager.onSurfaceVariant(c));
        }
        tv.setBackground(bg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(c, 12));
        tv.setPadding(px(c, 8), px(c, 3), px(c, 8), px(c, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(px(c, 6));
        tv.setLayoutParams(lp);
        return tv;
    }

    /** 胶囊标签行容器（水平，居中或靠左）。 */
    public static LinearLayout chipRow(Context c, int gravity) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(gravity);
        row.setPadding(0, px(c, 6), 0, 0);
        return row;
    }

    // ==================== 尺寸换算快捷方法 ====================

    public static int sp(Context c, int spValue) {
        return px(c, spValue);
    }
}
