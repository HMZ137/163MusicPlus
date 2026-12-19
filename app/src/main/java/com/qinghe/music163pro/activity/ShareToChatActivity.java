package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MessageApiHelper;
import com.qinghe.music163pro.player.MusicPlayerManager;
import com.qinghe.music163pro.util.BilibiliUi;
import com.qinghe.music163pro.util.MessageUi;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;

import java.util.List;

/**
 * 分享到私信：选一位已有私信会话的好友，把单曲 / 歌单以 JSON 卡片发过去（2026-12-19）。
 *
 * <p>入口：播放页「更多功能 → 分享到私信」、歌单详情「歌单操作 → 分享到私信」。
 * 发送走 {@link MessageApiHelper#sendCard}（eapi 通道，weapi 会 400）。
 * 服务端只认内建卡片类型（song / playlist / album），客户端不能自定义卡片内容。</p>
 *
 * <p>Intent extras：{@code share_type}（song / playlist）、{@code share_id}、
 * {@code share_title}、{@code share_subtitle}。</p>
 */
public class ShareToChatActivity extends BaseWatchActivity {

    private String shareType = MessageApiHelper.CARD_SONG;
    private long shareId = 0;
    private String shareTitle = "";
    private String shareSubtitle = "";

    private String cookie = "";
    private long myUid = 0L;
    private TextView statusView;
    private LinearLayout listContainer;
    private int requestSeq = 0;
    private boolean sending = false;

    @Override
    protected boolean shouldShowBackButton() {
        return !BilibiliUi.useInlineBack(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String type = getIntent().getStringExtra("share_type");
        if (!TextUtils.isEmpty(type)) {
            shareType = type;
        }
        shareId = getIntent().getLongExtra("share_id", 0);
        String t = getIntent().getStringExtra("share_title");
        if (t != null) {
            shareTitle = t;
        }
        String sub = getIntent().getStringExtra("share_subtitle");
        if (sub != null) {
            shareSubtitle = sub;
        }
        cookie = MusicPlayerManager.getInstance().getCookie();
        if (cookie == null) {
            cookie = "";
        }

        int pad = BilibiliUi.px(this, 8);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getResources().getColor(R.color.bg_dark));
        root.setPadding(pad, BilibiliUi.px(this, 6), pad, 0);

        root.addView(BilibiliUi.titleRow(this, "分享到私信"));
        root.addView(buildPreviewCard());

        statusView = BilibiliUi.statusLine(this);
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        scrollView.setPadding(0, 0, 0, pad);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listContainer = BilibiliUi.listContainer(this);
        scrollView.addView(listContainer);
        root.addView(scrollView);

        setContentView(root);

        if (shareId <= 0) {
            showStatus("分享内容无效");
            return;
        }
        if (cookie.trim().isEmpty()) {
            showStatus("请先登录网易云账号");
            return;
        }
        loadConversations();
    }

    // ==================== 预览卡 ====================

    private View buildPreviewCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(BilibiliUi.px(this, 10), BilibiliUi.px(this, 7),
                BilibiliUi.px(this, 10), BilibiliUi.px(this, 7));
        card.setBackground(BilibiliUi.cardBg(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BilibiliUi.px(this, 4);
        card.setLayoutParams(lp);

        TextView tvTag = new TextView(this);
        tvTag.setText(MessageApiHelper.CARD_PLAYLIST.equals(shareType) ? "即将分享歌单"
                : (MessageApiHelper.CARD_ALBUM.equals(shareType) ? "即将分享专辑" : "即将分享单曲"));
        tvTag.setTextColor(ThemeManager.accentColor(this));
        tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tvTag.setSingleLine(true);
        card.addView(tvTag);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(TextUtils.isEmpty(shareTitle) ? "未命名" : shareTitle);
        tvTitle.setTextColor(ThemeManager.onSurface(this));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(tvTitle);

        if (!TextUtils.isEmpty(shareSubtitle)) {
            TextView tvSub = new TextView(this);
            tvSub.setText(shareSubtitle);
            tvSub.setTextColor(ThemeManager.onSurfaceVariant(this));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(tvSub);
        }
        return card;
    }

    // ==================== 加载会话 ====================

    private void showStatus(String text) {
        if (statusView == null) {
            return;
        }
        if (text == null || text.isEmpty()) {
            statusView.setVisibility(View.GONE);
        } else {
            statusView.setVisibility(View.VISIBLE);
            statusView.setText(text);
        }
    }

    private void loadConversations() {
        final int seq = ++requestSeq;
        showStatus("加载好友列表…");
        if (myUid > 0) {
            fetchConversations(seq);
            return;
        }
        MessageApiHelper.getMyUid(cookie, new MessageApiHelper.Callback<Long>() {
            @Override
            public void onResult(Long data) {
                if (seq != requestSeq) {
                    return;
                }
                myUid = data == null ? 0 : data;
                fetchConversations(seq);
            }

            @Override
            public void onError(String message) {
                if (seq != requestSeq) {
                    return;
                }
                // 拿不到 uid 也照样拉会话列表：没有 uid 时按「对方」兜底展示
                fetchConversations(seq);
            }
        });
    }

    private void fetchConversations(final int seq) {
        MessageApiHelper.getConversations(cookie, myUid, 0, 100,
                new MessageApiHelper.Callback<List<MessageApiHelper.Conversation>>() {
                    @Override
                    public void onResult(List<MessageApiHelper.Conversation> data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        showStatus(null);
                        renderConversations(data);
                    }

                    @Override
                    public void onError(String message) {
                        if (seq != requestSeq) {
                            return;
                        }
                        showStatus("加载失败：" + message);
                        listContainer.removeAllViews();
                    }
                });
    }

    private void renderConversations(List<MessageApiHelper.Conversation> items) {
        listContainer.removeAllViews();
        if (items == null || items.isEmpty()) {
            listContainer.addView(BilibiliUi.emptyState(this,
                    "还没有私信会话\n先从对方主页点「发私信」打个招呼，再回来分享"));
            return;
        }
        for (final MessageApiHelper.Conversation c : items) {
            listContainer.addView(buildRow(c));
        }
        TextView hint = new TextView(this);
        hint.setText("点击好友即可发送；分享后会自动进入聊天页");
        hint.setTextColor(ThemeManager.onSurfaceVariant(this));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, BilibiliUi.px(this, 8), 0, BilibiliUi.px(this, 4));
        listContainer.addView(hint);
    }

    private View buildRow(final MessageApiHelper.Conversation c) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(BilibiliUi.px(this, 52));
        row.setPadding(BilibiliUi.px(this, 10), BilibiliUi.px(this, 6),
                BilibiliUi.px(this, 10), BilibiliUi.px(this, 6));
        row.setBackground(BilibiliUi.cardBg(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BilibiliUi.px(this, 5);
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> sendTo(c));

        row.addView(MessageUi.avatar(this, c.nickname, c.userId, c.avatarUrl, 30));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(BilibiliUi.px(this, 8));
        row.addView(texts, tlp);

        TextView tvName = new TextView(this);
        tvName.setText(c.nickname);
        tvName.setTextColor(ThemeManager.onSurface(this));
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(tvName);

        TextView tvPreview = new TextView(this);
        tvPreview.setText(c.preview == null ? "" : c.preview);
        tvPreview.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tvPreview.setSingleLine(true);
        tvPreview.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = BilibiliUi.px(this, 1);
        texts.addView(tvPreview, plp);

        return row;
    }

    // ==================== 发送 ====================

    private void sendTo(final MessageApiHelper.Conversation c) {
        if (sending || c == null || c.userId <= 0) {
            return;
        }
        sending = true;
        showStatus("正在分享给 " + c.nickname + "…");
        MessageApiHelper.sendCard(cookie, c.userId, shareType, shareId, "",
                new MessageApiHelper.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean data) {
                        sending = false;
                        UiKit.toast(ShareToChatActivity.this, "已分享给 " + c.nickname);
                        Intent it = new Intent(ShareToChatActivity.this, PrivateChatActivity.class);
                        it.putExtra("user_id", c.userId);
                        it.putExtra("nickname", c.nickname);
                        it.putExtra("avatar_url", c.avatarUrl);
                        startActivity(it);
                        finish();
                    }

                    @Override
                    public void onError(String message) {
                        sending = false;
                        showStatus("分享失败：" + message);
                        UiKit.toast(ShareToChatActivity.this, "分享失败：" + message);
                    }
                });
    }
}
