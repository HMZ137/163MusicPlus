package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MessageApiHelper;
import com.qinghe.music163pro.util.BilibiliUi;
import com.qinghe.music163pro.util.MessageUi;
import com.qinghe.music163pro.util.ThemeManager;

/**
 * 他人用户主页：资料卡（头像 / 昵称 / 等级 / 累计听歌 / 签名 / 关注·粉丝·歌单数）+ 发私信（2026-12-19）。
 *
 * <p>数据来自 {@code /api/v1/user/detail/{uid}}（见 {@link MessageApiHelper#getUserProfile}）。
 * Intent 参数：{@code user_id}（必填），{@code nickname} / {@code avatar_url}（可选，仅作加载前占位）。</p>
 */
public class UserProfileActivity extends BaseWatchActivity {

    private long userId;
    private String nickname = "";
    private String avatarUrl = "";
    private String cookie = "";

    private LinearLayout contentLayout;

    @Override
    protected boolean shouldShowBackButton() {
        return !BilibiliUi.useInlineBack(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        userId = getIntent().getLongExtra("user_id", 0);
        String nick = getIntent().getStringExtra("nickname");
        if (nick != null && !nick.trim().isEmpty()) {
            nickname = nick.trim();
        }
        String av = getIntent().getStringExtra("avatar_url");
        if (av != null) {
            avatarUrl = av;
        }
        cookie = getSharedPreferences("music163_settings", MODE_PRIVATE)
                .getString("cookie", "");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getResources().getColor(R.color.bg_dark));
        root.addView(BilibiliUi.titleRow(this, "用户主页"));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        contentLayout = new LinearLayout(this);
        contentLayout.setOrientation(LinearLayout.VERTICAL);
        contentLayout.setPadding(BilibiliUi.px(this, 10), BilibiliUi.px(this, 6),
                BilibiliUi.px(this, 10), BilibiliUi.px(this, 14));
        sv.addView(contentLayout);
        root.addView(sv);
        setContentView(root);

        if (userId <= 0) {
            showHint("用户信息缺失");
            return;
        }
        if (cookie.trim().isEmpty()) {
            showHint("请先登录网易云账号");
            return;
        }
        showHint("加载中…");
        MessageApiHelper.getUserProfile(cookie, userId,
                new MessageApiHelper.Callback<MessageApiHelper.UserProfile>() {
                    @Override
                    public void onResult(MessageApiHelper.UserProfile data) {
                        render(data);
                    }

                    @Override
                    public void onError(String message) {
                        showHint("加载失败：" + message);
                    }
                });
    }

    private void showHint(String text) {
        if (contentLayout == null) {
            return;
        }
        contentLayout.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurfaceVariant(this));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, BilibiliUi.px(this, 28), 0, BilibiliUi.px(this, 28));
        contentLayout.addView(tv);
    }

    private void render(MessageApiHelper.UserProfile up) {
        if (contentLayout == null) {
            return;
        }
        contentLayout.removeAllViews();

        // ── 资料卡 ──
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(BilibiliUi.cardBg(this));
        card.setPadding(BilibiliUi.px(this, 12), BilibiliUi.px(this, 12),
                BilibiliUi.px(this, 12), BilibiliUi.px(this, 12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(MessageUi.avatar(this, up.nickname, up.userId, up.avatarUrl, 46));

        LinearLayout nameBox = new LinearLayout(this);
        nameBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nlp.setMarginStart(BilibiliUi.px(this, 10));
        nameBox.setLayoutParams(nlp);

        TextView tvName = new TextView(this);
        tvName.setText(up.nickname.isEmpty() ? "用户" : up.nickname);
        tvName.setTextColor(ThemeManager.onSurface(this));
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvName.setTypeface(null, Typeface.BOLD);
        tvName.setSingleLine(true);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameBox.addView(tvName);

        TextView tvLv = new TextView(this);
        tvLv.setText("Lv." + up.level + "  ·  累计听歌 " + up.listenSongs + " 首");
        tvLv.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvLv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        nameBox.addView(tvLv);

        head.addView(nameBox);
        card.addView(head);

        if (up.signature != null && !up.signature.trim().isEmpty()) {
            TextView tvSig = new TextView(this);
            tvSig.setText(up.signature.trim());
            tvSig.setTextColor(ThemeManager.onSurfaceVariant(this));
            tvSig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.topMargin = BilibiliUi.px(this, 8);
            card.addView(tvSig, slp);
        }

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = BilibiliUi.px(this, 8);
        addStat(stats, "关注", up.follows);
        addStat(stats, "粉丝", up.followeds);
        addStat(stats, "歌单", up.playlistCount);
        card.addView(stats, stlp);

        contentLayout.addView(card);

        // ── 发私信 ──
        MaterialButton btnMsg = BilibiliUi.primaryButton(this, "发私信");
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BilibiliUi.px(this, 38));
        blp.topMargin = BilibiliUi.px(this, 12);
        btnMsg.setOnClickListener(v -> {
            Intent it = new Intent(this, PrivateChatActivity.class);
            it.putExtra("user_id", up.userId);
            it.putExtra("nickname", up.nickname);
            it.putExtra("avatar_url", up.avatarUrl);
            startActivity(it);
        });
        contentLayout.addView(btnMsg, blp);
    }

    private void addStat(LinearLayout parent, String label, int value) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView tvV = new TextView(this);
        tvV.setText(String.valueOf(value));
        tvV.setTextColor(ThemeManager.onSurface(this));
        tvV.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvV.setTypeface(null, Typeface.BOLD);
        tvV.setGravity(Gravity.CENTER);
        col.addView(tvV);
        TextView tvL = new TextView(this);
        tvL.setText(label);
        tvL.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvL.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tvL.setGravity(Gravity.CENTER);
        col.addView(tvL);
        parent.addView(col);
    }
}
