package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MessageApiHelper;
import com.qinghe.music163pro.api.MusicApiHelper;
import com.qinghe.music163pro.model.PlaylistInfo;
import com.qinghe.music163pro.util.BilibiliUi;
import com.qinghe.music163pro.util.MessageUi;
import com.qinghe.music163pro.util.NetworkImageLoader;
import com.qinghe.music163pro.util.ThemeManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 他人用户主页：资料卡 + 发私信 + 创建/收藏的歌单（2026-12-19）。
 *
 * <p>资料：{@code /api/v1/user/detail/{uid}}；歌单：{@code /api/user/playlist}（见
 * {@link MusicApiHelper#getUserPlaylists(long, String, MusicApiHelper.UserPlaylistsCallback)}）。</p>
 *
 * <p>歌单按 {@link PlaylistInfo#isSubscribed()} 分组：false = 该用户创建，true = 该用户收藏。
 * 点击歌单进入 {@link PlaylistDetailActivity}。</p>
 */
public class UserProfileActivity extends BaseWatchActivity {

    /** 每组歌单最多渲染的条数（收藏可能很多，避免一次性堆几百个 View）。 */
    private static final int PLAYLIST_LIMIT_PER_GROUP = 30;

    private long userId;
    private String nickname = "";
    private String avatarUrl = "";
    private String cookie = "";

    private LinearLayout contentLayout;
    private ScrollView scrollView;

    private MessageApiHelper.UserProfile profile;
    private List<PlaylistInfo> playlists;
    private boolean playlistsRequested;
    private String playlistsError;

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
        scrollView = sv;
        // 防止子项（歌单行等）抢焦点把 ScrollView 自动滚到中间，导致打开时看不到资料卡
        sv.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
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
        loadProfile();
        loadPlaylists();
    }

    private void loadProfile() {
        MessageApiHelper.getUserProfile(cookie, userId,
                new MessageApiHelper.Callback<MessageApiHelper.UserProfile>() {
                    @Override
                    public void onResult(MessageApiHelper.UserProfile data) {
                        profile = data;
                        render();
                    }

                    @Override
                    public void onError(String message) {
                        showHint("加载失败：" + message);
                    }
                });
    }

    private void loadPlaylists() {
        if (playlistsRequested) {
            return;
        }
        playlistsRequested = true;
        MusicApiHelper.getUserPlaylists(userId, cookie,
                new MusicApiHelper.UserPlaylistsCallback() {
                    @Override
                    public void onResult(List<PlaylistInfo> data) {
                        playlists = data == null ? new ArrayList<>() : data;
                        render();
                    }

                    @Override
                    public void onError(String message) {
                        playlistsError = message;
                        playlists = new ArrayList<>();
                        render();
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

    private void addSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurfaceVariant(this));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(BilibiliUi.px(this, 4), BilibiliUi.px(this, 12), 0, BilibiliUi.px(this, 4));
        contentLayout.addView(tv);
    }

    private void addHint(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurfaceVariant(this));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tv.setPadding(BilibiliUi.px(this, 6), BilibiliUi.px(this, 8), 0, BilibiliUi.px(this, 8));
        contentLayout.addView(tv);
    }

    /** 资料 + 歌单都到齐后统一重绘；render 可被多次调用（onResume / 回包），不会丢数据。 */
    private void render() {
        if (contentLayout == null || profile == null) {
            return;
        }
        contentLayout.removeAllViews();
        // 重绘后回到顶部（资料卡优先）
        if (scrollView != null) {
            scrollView.post(() -> scrollView.scrollTo(0, 0));
        }

        MessageApiHelper.UserProfile up = profile;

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

        renderPlaylists();
    }

    private void renderPlaylists() {
        if (playlists == null) {
            addSectionTitle("歌单");
            addHint("正在加载歌单…");
            return;
        }
        if (playlists.isEmpty()) {
            addSectionTitle("歌单");
            addHint(playlistsError != null ? "歌单加载失败：" + playlistsError
                    : "没有公开的歌单");
            return;
        }

        List<PlaylistInfo> created = new ArrayList<>();
        List<PlaylistInfo> subscribed = new ArrayList<>();
        for (PlaylistInfo pl : playlists) {
            if (pl == null) {
                continue;
            }
            if (pl.isSubscribed()) {
                subscribed.add(pl);
            } else {
                created.add(pl);
            }
        }

        addSectionTitle("创建的歌单（" + created.size() + "）");
        if (created.isEmpty()) {
            addHint("没有创建的歌单");
        } else {
            int n = Math.min(created.size(), PLAYLIST_LIMIT_PER_GROUP);
            for (int i = 0; i < n; i++) {
                addPlaylistRow(created.get(i));
            }
            if (created.size() > n) {
                addHint("仅显示前 " + n + " 个，共 " + created.size() + " 个");
            }
        }

        addSectionTitle("收藏的歌单（" + subscribed.size() + "）");
        if (subscribed.isEmpty()) {
            addHint("没有收藏的歌单");
        } else {
            int n = Math.min(subscribed.size(), PLAYLIST_LIMIT_PER_GROUP);
            for (int i = 0; i < n; i++) {
                addPlaylistRow(subscribed.get(i));
            }
            if (subscribed.size() > n) {
                addHint("仅显示前 " + n + " 个，共 " + subscribed.size() + " 个");
            }
        }
    }

    private void addPlaylistRow(final PlaylistInfo pl) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(BilibiliUi.px(this, 8), BilibiliUi.px(this, 5),
                BilibiliUi.px(this, 8), BilibiliUi.px(this, 5));
        row.setBackground(BilibiliUi.cardBg(this));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = BilibiliUi.px(this, 5);

        int size = BilibiliUi.px(this, 40);
        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(BilibiliUi.px(this, 8));
        bg.setColor(0xFF2A2A2A);
        iv.setBackground(bg);
        iv.setClipToOutline(true);
        NetworkImageLoader.load(iv, pl.getCoverUrl());
        row.addView(iv);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(BilibiliUi.px(this, 8));

        TextView tvName = new TextView(this);
        tvName.setText(pl.getName() == null ? "" : pl.getName());
        tvName.setTextColor(ThemeManager.onSurface(this));
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvName.setSingleLine(true);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(tvName);

        TextView tvMeta = new TextView(this);
        String meta = pl.getTrackCount() + " 首";
        if (pl.isLikedPlaylist()) {
            meta += " · 喜欢的音乐";
        } else if (pl.isSubscribed()) {
            String c = pl.getCreator();
            meta += " · 收藏自 " + (c == null ? "" : c);
        }
        tvMeta.setText(meta);
        tvMeta.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tvMeta.setSingleLine(true);
        tvMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(tvMeta);
        row.addView(texts, tlp);

        row.setOnClickListener(v -> {
            Intent it = new Intent(this, PlaylistDetailActivity.class);
            it.putExtra("playlist_id", pl.getId());
            it.putExtra("playlist_name", pl.getName());
            it.putExtra("track_count", pl.getTrackCount());
            it.putExtra("creator", pl.getCreator());
            it.putExtra("creator_user_id", pl.getUserId());
            it.putExtra("is_liked_playlist", pl.isLikedPlaylist());
            startActivity(it);
        });
        contentLayout.addView(row, rlp);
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
