package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MessageApiHelper;
import com.qinghe.music163pro.player.MusicPlayerManager;
import com.qinghe.music163pro.util.BilibiliUi;
import com.qinghe.music163pro.util.MessageActions;
import com.qinghe.music163pro.util.MessageUi;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 消息中心（入口：更多 → 消息）。
 *
 * <p>对齐 PC 端网易云「消息」入口的两块内容：</p>
 * <ul>
 *   <li><b>私信</b>：会话列表 → 点进 {@link PrivateChatActivity} 看聊天记录、点 JSON 卡片；</li>
 *   <li><b>通知</b>：评论我的 / 回复我的 / 赞 / @我 / 系统通知，混排按时间倒序，点条目跳资源。</li>
 * </ul>
 */
public class MessageCenterActivity extends BaseWatchActivity {

    private static final int TAB_CHAT = 0;
    private static final int TAB_NOTICE = 1;

    private int currentTab = TAB_CHAT;

    private TextView tvTabChat;
    private TextView tvTabNotice;
    private View indChat;
    private View indNotice;
    private TextView statusView;
    private LinearLayout listContainer;

    private String cookie = "";
    private long myUid = 0L;
    private boolean loading = false;
    /** 通知每次多拉 30 条，「加载更多」靠它。 */
    private int noticeLimit = 30;

    /** 用请求批次号丢弃过期回调（切换 tab / 离开页面后旧请求回来不乱画）。 */
    private int requestSeq = 0;

    @Override
    protected boolean shouldShowBackButton() {
        return !BilibiliUi.useInlineBack(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 2026-12-18：标题与「私信 / 通知」标签固定在顶部，只有下面的列表滚动
        // （之前整页塞进 ScrollView，列表一滚标签就被滚走，想切 tab 得先滚回顶部）。
        int pad = BilibiliUi.px(this, 8);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getResources().getColor(R.color.bg_dark));
        root.setPadding(pad, BilibiliUi.px(this, 6), pad, 0);

        root.addView(BilibiliUi.titleRow(this, "消息"));
        root.addView(buildTabRow());

        statusView = BilibiliUi.statusLine(this);
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setPadding(0, 0, 0, pad);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listContainer = BilibiliUi.listContainer(this);
        scrollView.addView(listContainer);
        root.addView(scrollView);

        setContentView(root);

        currentTab = TAB_CHAT;
        updateTabStyles();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    // ==================== 顶部 Tab ====================

    private View buildTabRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = BilibiliUi.px(this, 4);
        row.setLayoutParams(rlp);

        View tabChat = buildTab("私信", true);
        tvTabChat = (TextView) ((ViewGroup) tabChat).getChildAt(0);
        indChat = ((ViewGroup) tabChat).getChildAt(1);
        row.addView(tabChat);

        View tabNotice = buildTab("通知", false);
        tvTabNotice = (TextView) ((ViewGroup) tabNotice).getChildAt(0);
        indNotice = ((ViewGroup) tabNotice).getChildAt(1);
        row.addView(tabNotice);

        BilibiliUi.safeMargins(this, row);
        return row;
    }

    private View buildTab(String label, boolean chat) {
        LinearLayout tab = new LinearLayout(this);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setGravity(Gravity.CENTER);
        tab.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tab.setPadding(0, BilibiliUi.px(this, 6), 0, 0);
        tab.setClickable(true);
        tab.setFocusable(true);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setGravity(Gravity.CENTER);
        tab.addView(tv);

        View ind = new View(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                BilibiliUi.px(this, 22), BilibiliUi.px(this, 2));
        ilp.topMargin = BilibiliUi.px(this, 3);
        ind.setLayoutParams(ilp);
        tab.addView(ind);

        tab.setOnClickListener(v -> {
            int target = chat ? TAB_CHAT : TAB_NOTICE;
            if (target == currentTab) {
                return;
            }
            currentTab = target;
            updateTabStyles();
            reload();
        });
        return tab;
    }

    private void updateTabStyles() {
        int accent = ThemeManager.accentColor(this);
        int variant = ThemeManager.onSurfaceVariant(this);
        boolean chatSelected = currentTab == TAB_CHAT;
        if (tvTabChat != null) {
            tvTabChat.setTextColor(chatSelected ? accent : variant);
            tvTabChat.setTypeface(null, chatSelected ? Typeface.BOLD : Typeface.NORMAL);
        }
        if (tvTabNotice != null) {
            tvTabNotice.setTextColor(!chatSelected ? accent : variant);
            tvTabNotice.setTypeface(null, !chatSelected ? Typeface.BOLD : Typeface.NORMAL);
        }
        if (indChat != null) {
            indChat.setBackgroundColor(chatSelected ? accent : 0x00000000);
        }
        if (indNotice != null) {
            indNotice.setBackgroundColor(!chatSelected ? accent : 0x00000000);
        }
    }

    // ==================== 加载 ====================

    private void reload() {
        cookie = MusicPlayerManager.getInstance().getCookie();
        if (cookie == null) {
            cookie = "";
        }
        if (cookie.trim().isEmpty()) {
            showStatus("请先登录网易云账号");
            listContainer.removeAllViews();
            return;
        }
        showStatus("加载中…");
        final int seq = ++requestSeq;
        if (myUid > 0) {
            doLoad(seq);
            return;
        }
        MessageApiHelper.getMyUid(cookie, new MessageApiHelper.Callback<Long>() {
            @Override
            public void onResult(Long data) {
                if (seq != requestSeq) {
                    return;
                }
                myUid = data == null ? 0 : data;
                doLoad(seq);
            }

            @Override
            public void onError(String message) {
                if (seq != requestSeq) {
                    return;
                }
                showStatus("登录信息失效：" + message);
            }
        });
    }

    private void doLoad(final int seq) {
        if (currentTab == TAB_CHAT) {
            loadConversations(seq);
        } else {
            loadNotices(seq);
        }
    }

    private void loadConversations(final int seq) {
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

    private void loadNotices(final int seq) {
        final List<MessageApiHelper.NoticeItem> all = new ArrayList<>();
        final int[] pending = {3};
        final int[] errors = {0};
        final String[] lastError = {""};

        MessageApiHelper.Callback<MessageApiHelper.NoticesPage> doneCallback =
                new MessageApiHelper.Callback<MessageApiHelper.NoticesPage>() {
                    @Override
                    public void onResult(MessageApiHelper.NoticesPage data) {
                        if (seq != requestSeq) {
                            return;
                        }
                        if (data != null) {
                            all.addAll(data.items);
                        }
                        finishOne();
                    }

                    @Override
                    public void onError(String message) {
                        if (seq != requestSeq) {
                            return;
                        }
                        errors[0]++;
                        lastError[0] = message;
                        finishOne();
                    }

                    private void finishOne() {
                        if (--pending[0] > 0) {
                            return;
                        }
                        if (all.isEmpty() && errors[0] >= 3) {
                            showStatus("加载失败：" + lastError[0]);
                            listContainer.removeAllViews();
                            return;
                        }
                        showStatus(null);
                        Collections.sort(all, new Comparator<MessageApiHelper.NoticeItem>() {
                            @Override
                            public int compare(MessageApiHelper.NoticeItem a,
                                               MessageApiHelper.NoticeItem b) {
                                return Long.compare(b.time, a.time);
                            }
                        });
                        renderNotices(all);
                    }
                };

        MessageApiHelper.getComments(cookie, myUid, -1, noticeLimit, doneCallback);
        MessageApiHelper.getNotices(cookie, -1, noticeLimit, doneCallback);
        MessageApiHelper.getForwards(cookie, 0, noticeLimit, doneCallback);
    }

    // ==================== 渲染 ====================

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

    private void renderConversations(List<MessageApiHelper.Conversation> items) {
        listContainer.removeAllViews();
        if (items == null || items.isEmpty()) {
            listContainer.addView(BilibiliUi.emptyState(this, "还没有私信"));
            return;
        }
        for (final MessageApiHelper.Conversation c : items) {
            listContainer.addView(buildConversationRow(c));
        }
    }

    private View buildConversationRow(final MessageApiHelper.Conversation c) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(BilibiliUi.px(this, 56));
        row.setPadding(BilibiliUi.px(this, 10), BilibiliUi.px(this, 7),
                BilibiliUi.px(this, 10), BilibiliUi.px(this, 7));
        row.setBackground(BilibiliUi.cardBg(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BilibiliUi.px(this, 5);
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);

        // 2026-12-19：点头像查看用户主页（整行点击仍是进私聊）
        View avatarView = MessageUi.avatar(this, c.nickname, c.userId, c.avatarUrl, 34);
        avatarView.setOnClickListener(v -> {
            Intent it = new Intent(this, UserProfileActivity.class);
            it.putExtra("user_id", c.userId);
            it.putExtra("nickname", c.nickname);
            it.putExtra("avatar_url", c.avatarUrl);
            startActivity(it);
        });
        row.addView(avatarView);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(BilibiliUi.px(this, 8));
        row.addView(texts, tlp);

        LinearLayout topLine = new LinearLayout(this);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);
        texts.addView(topLine);

        TextView tvName = new TextView(this);
        tvName.setText(c.nickname);
        tvName.setTextColor(ThemeManager.onSurface(this));
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        topLine.addView(tvName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTime = new TextView(this);
        tvTime.setText(MessageUi.formatTime(c.lastMsgTime));
        tvTime.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tvTime.setSingleLine(true);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timeLp.setMarginStart(BilibiliUi.px(this, 4));
        topLine.addView(tvTime, timeLp);

        TextView tvPreview = new TextView(this);
        tvPreview.setText(c.preview);
        tvPreview.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tvPreview.setSingleLine(true);
        tvPreview.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = BilibiliUi.px(this, 1);
        texts.addView(tvPreview, plp);

        TextView badge = MessageUi.unreadBadge(this, c.newMsgCount);
        if (badge != null) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, BilibiliUi.px(this, 16));
            blp.setMarginStart(BilibiliUi.px(this, 4));
            row.addView(badge, blp);
        }

        row.setOnClickListener(v -> {
            Intent it = new Intent(this, PrivateChatActivity.class);
            it.putExtra("user_id", c.userId);
            it.putExtra("nickname", c.nickname);
            it.putExtra("avatar_url", c.avatarUrl);
            startActivity(it);
        });
        return row;
    }

    private void renderNotices(List<MessageApiHelper.NoticeItem> items) {
        listContainer.removeAllViews();
        if (items == null || items.isEmpty()) {
            listContainer.addView(BilibiliUi.emptyState(this, "还没有通知"));
            return;
        }
        for (final MessageApiHelper.NoticeItem item : items) {
            listContainer.addView(buildNoticeRow(item));
        }
        if (noticeLimit < 150) {
            MaterialButton more = BilibiliUi.ghostButton(this, "加载更多");
            BilibiliUi.gapAbove(this, more, 8);
            more.setOnClickListener(v -> {
                noticeLimit += 30;
                reload();
            });
            listContainer.addView(more);
        }
    }

    private View buildNoticeRow(final MessageApiHelper.NoticeItem item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(BilibiliUi.px(this, 10), BilibiliUi.px(this, 7),
                BilibiliUi.px(this, 10), BilibiliUi.px(this, 7));
        row.setBackground(BilibiliUi.cardBg(this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BilibiliUi.px(this, 5);
        row.setLayoutParams(lp);
        boolean clickable = item.targetId > 0 && item.targetKind != null
                && !"none".equals(item.targetKind);
        if (clickable) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                if (!MessageActions.openNotice(this, item, cookie)) {
                    UiKit.toast(this, "该内容暂不支持在手表上打开");
                }
            });
        }

        View avatar = MessageUi.avatar(this, item.nickname, item.userId, item.avatarUrl, 30);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                BilibiliUi.px(this, 30), BilibiliUi.px(this, 30));
        alp.topMargin = BilibiliUi.px(this, 1);
        row.addView(avatar, alp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(BilibiliUi.px(this, 8));
        row.addView(texts, tlp);

        LinearLayout topLine = new LinearLayout(this);
        topLine.setOrientation(LinearLayout.HORIZONTAL);
        topLine.setGravity(Gravity.CENTER_VERTICAL);
        texts.addView(topLine);

        TextView tvName = new TextView(this);
        String name = (item.nickname == null || item.nickname.isEmpty()) ? "网易云音乐" : item.nickname;
        tvName.setText(name + " · " + item.category);
        tvName.setTextColor(ThemeManager.onSurface(this));
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        topLine.addView(tvName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTime = new TextView(this);
        tvTime.setText(MessageUi.formatTime(item.time));
        tvTime.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tvTime.setSingleLine(true);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timeLp.setMarginStart(BilibiliUi.px(this, 4));
        topLine.addView(tvTime, timeLp);

        if (item.text != null && !item.text.trim().isEmpty()) {
            TextView tvText = new TextView(this);
            tvText.setText(item.text.trim());
            tvText.setTextColor(ThemeManager.onSurface(this));
            tvText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tvText.setMaxLines(2);
            tvText.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            xlp.topMargin = BilibiliUi.px(this, 2);
            texts.addView(tvText, xlp);
        }

        if (item.replyTo != null && !item.replyTo.trim().isEmpty()) {
            TextView tvReply = new TextView(this);
            tvReply.setText("回复：" + item.replyTo.trim());
            tvReply.setTextColor(ThemeManager.onSurfaceVariant(this));
            tvReply.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tvReply.setSingleLine(true);
            tvReply.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rlp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp2.topMargin = BilibiliUi.px(this, 1);
            texts.addView(tvReply, rlp2);
        }

        if (item.resourceTitle != null && !item.resourceTitle.trim().isEmpty()) {
            TextView tvRes = new TextView(this);
            tvRes.setText("▶ " + item.resourceTitle.trim());
            tvRes.setTextColor(ThemeManager.accentColor(this));
            tvRes.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tvRes.setSingleLine(true);
            tvRes.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = BilibiliUi.px(this, 2);
            texts.addView(tvRes, slp);
        }
        return row;
    }
}
