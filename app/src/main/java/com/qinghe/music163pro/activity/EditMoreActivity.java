package com.qinghe.music163pro.activity;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.MoreMenuPreferences;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 「编辑更多页面」（2026-12-12 M3E 重构）。
 *
 * <p><b>改版前</b>：16 个条目每个都是一张 52dp 的独立卡片，卡片里再挂一个红色 × 角标，
 * 两个分组标题用强调色大字 —— 一屏看下去全是等重的块，分不清「已加入 / 未加入」，
 * 也和「音乐信息 / 高级歌词翻译」那两页的 M3E 版式不是一套语言。</p>
 *
 * <p><b>现在</b>：</p>
 * <ul>
 *   <li>分组标题走 {@link M3Ui#sectionLabel}（12sp、onSurfaceVariant），强调色只留给可点元素；</li>
 *   <li>每组一张 {@link M3Ui#card}（surfaceContainerHigh + 18dp 圆角），组内行不再各包一张卡、
 *       也不画分割线，靠行高与文字层级区分；</li>
 *   <li>「已加入」行：左侧 ≡ 拖动把手 + 名称 + 右侧 × 移除，整行长按可拖动排序；</li>
 *   <li>「未加入」行：名称 + 右侧 ＋，点整行添加。</li>
 * </ul>
 *
 * <p>交互行为与改版前完全一致：× 只隐藏不删除（{@link MoreMenuPreferences} 记顺序与开关），
 * 长按 350ms 进入拖动、松手落位并持久化。</p>
 */
public class EditMoreActivity extends BaseWatchActivity {

    /** 行高（设计单位）。拖动落位的步长直接用它，行内不能再加外边距。 */
    private static final int ROW_H = 52;

    private final Map<String, String> itemLabels = new LinkedHashMap<>();
    private SharedPreferences prefs;
    private LinearLayout enabledContainer;
    private LinearLayout disabledContainer;
    private final List<String> enabledKeys = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        itemLabels.put(MoreMenuPreferences.KEY_FAVORITES, "收藏列表");
        itemLabels.put(MoreMenuPreferences.KEY_MY_PLAYLISTS, "我的歌单");
        itemLabels.put(MoreMenuPreferences.KEY_DAILY_RECOMMEND, "每日推荐");
        itemLabels.put(MoreMenuPreferences.KEY_RADAR_PLAYLIST, "雷达歌单");
        itemLabels.put(MoreMenuPreferences.KEY_MUSIC_CLOUD, "音乐云盘");
        itemLabels.put(MoreMenuPreferences.KEY_SEARCH, "搜索");
        itemLabels.put(MoreMenuPreferences.KEY_SONG_RECOGNITION, "听歌识曲");
        itemLabels.put(MoreMenuPreferences.KEY_DOWNLOADS, "下载管理");
        itemLabels.put(MoreMenuPreferences.KEY_RINGTONES, "铃声管理");
        itemLabels.put(MoreMenuPreferences.KEY_TOPLIST, "排行榜");
        itemLabels.put(MoreMenuPreferences.KEY_HISTORY, "历史记录");
        itemLabels.put(MoreMenuPreferences.KEY_PROFILE, "个人中心");
        itemLabels.put(MoreMenuPreferences.KEY_PERSONAL_FM, "私人漫游");
        itemLabels.put(MoreMenuPreferences.KEY_LOGIN, "登录");
        itemLabels.put(MoreMenuPreferences.KEY_BILIBILI, "听bilibili");
        itemLabels.put(MoreMenuPreferences.KEY_MESSAGES, "消息");
        itemLabels.put(MoreMenuPreferences.KEY_OPEN_LINK, "打开链接");

        prefs = MoreMenuPreferences.getPrefs(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(8), px(8), px(8), px(12));
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("编辑更多页面");
        title.setTextColor(ThemeManager.onSurface(this));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(15));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, px(6));
        root.addView(title);
        // 顺序硬约束：先 applyTitleBarInset（让出浮动返回按钮的位），再 alignTitleStart，
        // 否则避让会被计两次（见技术文档 [1-11] / [1-12]）。
        WatchBackButton.applyTitleBarInset(this, title);
        WatchBackButton.alignTitleStart(this, title);

        root.addView(M3Ui.sectionLabel(this, "已加入（长按拖动排序）"));
        LinearLayout enabledCard = M3Ui.card(this);
        enabledContainer = new LinearLayout(this);
        enabledContainer.setOrientation(LinearLayout.VERTICAL);
        enabledCard.addView(enabledContainer);
        root.addView(enabledCard);

        root.addView(M3Ui.sectionLabel(this, "未加入（点击添加）"));
        LinearLayout disabledCard = M3Ui.card(this);
        disabledContainer = new LinearLayout(this);
        disabledContainer.setOrientation(LinearLayout.VERTICAL);
        disabledCard.addView(disabledContainer);
        root.addView(disabledCard);

        rebuild();
    }

    /** 按当前顺序重建两个分组。 */
    private void rebuild() {
        enabledContainer.removeAllViews();
        disabledContainer.removeAllViews();
        enabledKeys.clear();

        List<String> order = MoreMenuPreferences.getOrder(prefs);
        for (String key : order) {
            if (!itemLabels.containsKey(key)) {
                continue;
            }
            if (MoreMenuPreferences.isEnabled(prefs, key)) {
                enabledKeys.add(key);
                enabledContainer.addView(buildEnabledRow(key));
            } else {
                disabledContainer.addView(buildDisabledRow(key));
            }
        }

        // 全部隐藏时给一句提示，避免「未加入」卡片空着看起来像渲染失败
        if (enabledKeys.isEmpty()) {
            enabledContainer.addView(M3Ui.body(enabledContainer, "还没有加入任何入口，点下面的 ＋ 添加"));
        }
        if (MoreMenuPreferences.getOrder(prefs).size() <= enabledKeys.size()) {
            disabledContainer.addView(M3Ui.body(disabledContainer, "全部入口都已加入"));
        }
    }

    /** 已加入行：≡ 把手 + 名称 + ×。整行可长按拖动。 */
    private View buildEnabledRow(final String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_row_transparent_ripple);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(ROW_H)));
        row.setPadding(px(6), 0, px(2), 0);

        TextView handle = new TextView(this);
        handle.setText("≡");
        handle.setTextColor(ThemeManager.onSurfaceVariant(this));
        handle.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(15));
        handle.setGravity(Gravity.CENTER);
        handle.setPadding(px(4), 0, px(6), 0);
        handle.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(handle);

        TextView label = new TextView(this);
        label.setText(itemLabels.get(key));
        label.setTextColor(ThemeManager.onSurface(this));
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(16));
        label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        label.setSingleLine(true);
        label.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        row.addView(label);

        TextView remove = new TextView(this);
        remove.setText("×");
        remove.setTextColor(0xFFCF6679);
        remove.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(17));
        remove.setGravity(Gravity.CENTER);
        remove.setBackgroundResource(R.drawable.bg_row_transparent_ripple);
        remove.setClickable(true);
        remove.setFocusable(true);
        remove.setLayoutParams(new LinearLayout.LayoutParams(px(34), px(34)));
        remove.setOnClickListener(v -> {
            MoreMenuPreferences.setEnabled(prefs, key, false);
            rebuild();
        });
        row.addView(remove);

        attachDrag(row, key);
        return row;
    }

    /** 未加入行：名称 + ＋，点整行添加。 */
    private View buildDisabledRow(final String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_row_transparent_ripple);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(ROW_H)));
        row.setPadding(px(10), 0, px(4), 0);
        row.setClickable(true);
        row.setFocusable(true);

        TextView label = new TextView(this);
        label.setText(itemLabels.get(key));
        label.setTextColor(ThemeManager.onSurfaceVariant(this));
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(16));
        label.setSingleLine(true);
        label.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        row.addView(label);

        TextView plus = new TextView(this);
        plus.setText("＋");
        plus.setTextColor(ThemeManager.accentColor(this));
        plus.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(17));
        plus.setGravity(Gravity.CENTER);
        plus.setLayoutParams(new LinearLayout.LayoutParams(px(34), px(34)));
        row.addView(plus);

        row.setOnClickListener(v -> {
            MoreMenuPreferences.setEnabled(prefs, key, true);
            rebuild();
        });
        return row;
    }

    /** 长按 350ms 进拖动；拖动中把其它行让位，松手交换并持久化。 */
    private void attachDrag(final View row, final String key) {
        final int touchSlop = px(8);
        final int rowStep = px(ROW_H);
        row.setOnTouchListener(new View.OnTouchListener() {
            float fingerOffsetInRow;
            float downRawY;
            int containerScreenY;
            boolean dragging;
            int fromIndex = -1;
            int currentTarget = -1;
            final Handler handler = new Handler();
            Runnable longPressRunnable;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawY = e.getRawY();
                        int[] loc = new int[2];
                        enabledContainer.getLocationOnScreen(loc);
                        containerScreenY = loc[1];
                        fingerOffsetInRow = e.getRawY() - containerScreenY - row.getTop();
                        dragging = false;
                        longPressRunnable = () -> {
                            dragging = true;
                            fromIndex = enabledContainer.indexOfChild(row);
                            currentTarget = fromIndex;
                            row.getParent().requestDisallowInterceptTouchEvent(true);
                            row.animate().scaleX(1.03f).scaleY(1.03f).setDuration(80).start();
                            row.setElevation(px(6));
                        };
                        handler.postDelayed(longPressRunnable, 350);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging) {
                            if (Math.abs(e.getRawY() - downRawY) > touchSlop) {
                                handler.removeCallbacks(longPressRunnable);
                            }
                            return true;
                        }
                        float fingerY = e.getRawY() - containerScreenY;
                        float rowTop = fingerY - fingerOffsetInRow;
                        row.setTranslationY(rowTop - row.getTop());
                        int count = enabledContainer.getChildCount();
                        int target = (int) Math.floor((rowTop + row.getHeight() / 2f) / rowStep);
                        target = Math.max(0, Math.min(target, count - 1));
                        if (target != currentTarget) {
                            currentTarget = target;
                            shiftOtherRows(row, fromIndex, target, rowStep);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        handler.removeCallbacks(longPressRunnable);
                        if (dragging) {
                            dragging = false;
                            row.getParent().requestDisallowInterceptTouchEvent(false);
                            if (currentTarget >= 0 && currentTarget != fromIndex) {
                                enabledContainer.removeView(row);
                                enabledContainer.addView(row, currentTarget);
                                enabledKeys.remove(key);
                                enabledKeys.add(currentTarget, key);
                            }
                            for (int i = 0; i < enabledContainer.getChildCount(); i++) {
                                View child = enabledContainer.getChildAt(i);
                                child.animate().translationY(0).scaleX(1f).scaleY(1f)
                                        .setDuration(120).start();
                                child.setElevation(0f);
                            }
                            persistOrder();
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void shiftOtherRows(View draggedRow, int fromIndex, int target, int rowStep) {
        int count = enabledContainer.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = enabledContainer.getChildAt(i);
            if (child == draggedRow) {
                continue;
            }
            float ty = 0;
            if (target > fromIndex) {
                if (i > fromIndex && i <= target) {
                    ty = -rowStep;
                }
            } else if (target < fromIndex) {
                if (i >= target && i < fromIndex) {
                    ty = rowStep;
                }
            }
            child.animate().translationY(ty).setDuration(100).start();
        }
    }

    private void persistOrder() {
        List<String> order = MoreMenuPreferences.getOrder(prefs);
        List<String> disabled = new ArrayList<>();
        for (String key : order) {
            if (!enabledKeys.contains(key) && itemLabels.containsKey(key)) {
                disabled.add(key);
            }
        }
        List<String> newOrder = new ArrayList<>(enabledKeys);
        newOrder.addAll(disabled);
        MoreMenuPreferences.setOrder(prefs, newOrder);
    }
}
