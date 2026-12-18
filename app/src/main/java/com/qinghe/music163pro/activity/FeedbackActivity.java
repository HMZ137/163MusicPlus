package com.qinghe.music163pro.activity;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.qinghe.music163pro.util.FeedbackSender;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;
import com.qinghe.music163pro.util.WatchMenuDialog;

/**
 * 意见反馈页（2026-12-07）。
 *
 * <p>手表上打字成本高，所以只需：选分类 → 写一句话（可留空）→ 决定是否附带日志 → 提交。
 * 机型 / 系统 / 版本 / 播放状态 / 日志尾部由 {@link FeedbackSender} 自动采集，
 * 通过第三方表单服务转发到维护者邮箱，项目本身不需要服务器。</p>
 */
public class FeedbackActivity extends BaseWatchActivity {

    private static final String[] CATEGORIES = {
            "播放异常", "识曲不准", "界面问题", "功能建议", "其他"
    };

    private TextView tvCategory;
    private EditText etMessage;
    private com.google.android.material.materialswitch.MaterialSwitch switchLog;
    private TextView tvSubmit;
    private TextView tvStatus;

    private String selectedCategory = CATEGORIES[0];
    private boolean submitting;

    // 2026-12-07 M3E：颜色跟随主题
    private int onSurface;
    private int onSurfaceVariant;
    private int surfaceCont;
    private int surfaceHigh;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        onSurface = com.qinghe.music163pro.util.ThemeManager.onSurface(this);
        onSurfaceVariant = com.qinghe.music163pro.util.ThemeManager.onSurfaceVariant(this);
        surfaceCont = com.qinghe.music163pro.util.ThemeManager.surfaceContainer(this);
        surfaceHigh = com.qinghe.music163pro.util.ThemeManager.surfaceContainerHigh(this);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(surfaceCont);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(14), px(12), px(14), px(18));

        TextView title = new TextView(this);
        title.setText("意见反馈");
        title.setTextColor(onSurface);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(20));
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        addSpacer(root, px(12));

        // 分类行：点一下弹菜单选
        tvCategory = new TextView(this);
        tvCategory.setTextColor(onSurface);
        tvCategory.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(14));
        tvCategory.setGravity(Gravity.CENTER_VERTICAL);
        tvCategory.setPadding(px(12), px(12), px(12), px(12));
        tvCategory.setBackground(roundedBg(surfaceHigh));
        tvCategory.setClickable(true);
        tvCategory.setFocusable(true);
        tvCategory.setOnClickListener(v -> pickCategory());
        root.addView(tvCategory);
        updateCategoryText();

        addSpacer(root, px(10));

        // 简述输入
        etMessage = new EditText(this);
        etMessage.setHint("简单描述一下问题（可留空）");
        etMessage.setHintTextColor(onSurfaceVariant);
        etMessage.setTextColor(onSurface);
        etMessage.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(13));
        etMessage.setGravity(Gravity.TOP | Gravity.START);
        etMessage.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        etMessage.setMinLines(3);
        etMessage.setMaxLines(5);
        etMessage.setPadding(px(12), px(10), px(12), px(10));
        etMessage.setBackground(roundedBg(surfaceHigh));
        root.addView(etMessage);

        addSpacer(root, px(10));

        // 日志开关
        LinearLayout logRow = new LinearLayout(this);
        logRow.setOrientation(LinearLayout.HORIZONTAL);
        logRow.setGravity(Gravity.CENTER_VERTICAL);
        logRow.setPadding(px(12), px(6), px(12), px(6));

        TextView logLabel = new TextView(this);
        logLabel.setText("附带运行日志");
        logLabel.setTextColor(onSurface);
        logLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(14));
        logLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        logRow.addView(logLabel);

        switchLog = new com.google.android.material.materialswitch.MaterialSwitch(this);
        // MD2 主题下 getTextOn() 为 null 会在 onMeasure 里 NPE，必须显式给空串
        switchLog.setTextOn("");
        switchLog.setTextOff("");
        switchLog.setChecked(true);
        logRow.addView(switchLog);
        root.addView(logRow);

        TextView logHint = new TextView(this);
        logHint.setText("含机型、版本与最近操作记录；接口响应已截断，不含 Cookie");
        logHint.setTextColor(onSurfaceVariant);
        logHint.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(11));
        logHint.setPadding(px(12), 0, px(12), px(8));
        root.addView(logHint);

        addSpacer(root, px(8));

        // 状态文字放按钮上方：放在按钮下方会超出 496px 屏高被裁掉
        tvStatus = new TextView(this);
        tvStatus.setTextColor(onSurfaceVariant);
        tvStatus.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(12));
        tvStatus.setGravity(Gravity.CENTER);
        root.addView(tvStatus);

        addSpacer(root, px(6));

        tvSubmit = new TextView(this);
        tvSubmit.setText("提交反馈");
        tvSubmit.setTextColor(0xFF000000);
        tvSubmit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(15));
        tvSubmit.setTypeface(tvSubmit.getTypeface(), android.graphics.Typeface.BOLD);
        tvSubmit.setGravity(Gravity.CENTER);
        tvSubmit.setPadding(0, px(12), 0, px(12));
        GradientDrawable btnBg = roundedBg(UiKit.COLOR_ACCENT);
        btnBg.setCornerRadius(px(999));
        tvSubmit.setBackground(btnBg);
        tvSubmit.setClickable(true);
        tvSubmit.setFocusable(true);
        tvSubmit.setOnClickListener(v -> submit());
        root.addView(tvSubmit);

        if (!FeedbackSender.isConfigured()) {
            tvStatus.setText("反馈服务未配置，暂不可提交");
        } else {
            updateQuotaHint();
        }

        scroll.addView(root);
        setContentView(scroll);
        WatchBackButton.applyTitleBarInset(this, title);
    }

    /** 状态行显示剩余额度（每 24 小时 2 条）。 */
    private void updateQuotaHint() {
        int left = FeedbackSender.remaining(this);
        if (left > 0) {
            tvStatus.setText("24 小时内还可提交 " + left + " 条");
        } else {
            tvStatus.setText("今日额度已用完，" + FeedbackSender.waitText(this) + "可再提交");
        }
    }

    private void pickCategory() {        WatchMenuDialog.show(this, "问题分类", CATEGORIES, which -> {
            if (which >= 0 && which < CATEGORIES.length) {
                selectedCategory = CATEGORIES[which];
                updateCategoryText();
            }
        });
    }

    private void updateCategoryText() {
        tvCategory.setText("分类：" + selectedCategory);
    }

    private void submit() {
        if (submitting) {
            return;
        }
        if (!FeedbackSender.isConfigured()) {
            UiKit.toast(this, "反馈服务未配置");
            return;
        }
        // 2026-12-11：同一台设备每 24 小时最多提交 2 条（滑动窗口，只计成功提交）
        if (FeedbackSender.remaining(this) <= 0) {
            com.qinghe.music163pro.util.WatchPopup.confirm(this, "提交太频繁",
                    "同一台设备每 24 小时最多提交 2 条。" + FeedbackSender.waitText(this)
                            + "可再次提交。",
                    "知道了", false, () -> {
                    });
            return;
        }
        submitting = true;
        tvSubmit.setEnabled(false);
        tvSubmit.setAlpha(0.6f);
        tvStatus.setText("正在提交...");
        FeedbackSender.send(this, selectedCategory, etMessage.getText().toString(),
                switchLog.isChecked(), new FeedbackSender.Callback() {
                    @Override
                    public void onSuccess() {
                        submitting = false;
                        tvSubmit.setEnabled(true);
                        tvSubmit.setAlpha(1f);
                        int left = FeedbackSender.remaining(FeedbackActivity.this);
                        tvStatus.setText(left > 0
                                ? "已提交，感谢反馈 · 24 小时内还可提交 " + left + " 条"
                                : "已提交，感谢反馈 · 今日额度已用完");
                        etMessage.setText("");
                        UiKit.toast(FeedbackActivity.this, "反馈已提交");
                    }

                    @Override
                    public void onError(String message) {
                        submitting = false;
                        tvSubmit.setEnabled(true);
                        tvSubmit.setAlpha(1f);
                        tvStatus.setText("提交失败：" + message);
                        UiKit.toast(FeedbackActivity.this, "提交失败，请稍后重试");
                    }
                });
    }

    private GradientDrawable roundedBg(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(px(UiKit.DP_CARD_RADIUS));
        return bg;
    }

    private void addSpacer(LinearLayout parent, int heightPx) {
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, heightPx));
        parent.addView(spacer);
    }
}
