package com.qinghe.music163pro.activity;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MessageApiHelper;
import com.qinghe.music163pro.model.MessageCard;
import com.qinghe.music163pro.player.MusicPlayerManager;
import com.qinghe.music163pro.util.BilibiliUi;
import com.qinghe.music163pro.util.MessageActions;
import com.qinghe.music163pro.util.MessageUi;
import com.qinghe.music163pro.util.NetworkImageLoader;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 私信聊天页：加载历史消息、渲染气泡与 JSON 卡片、发送文字。
 *
 * <p>历史接口按时间倒序返回；这里统一按「旧 → 新」渲染，新消息在底部。
 * 卡片点按由 {@link MessageActions#openCard} 分发（歌曲→播放、歌单/专辑/视频→对应详情页）。</p>
 */
public class PrivateChatActivity extends BaseWatchActivity {

    private static final int PAGE_SIZE = 30;

    private long peerId;
    private String peerNickname = "私信";
    private String peerAvatar = "";
    private String cookie = "";

    private ScrollView scrollView;
    private LinearLayout messagesContainer;
    private EditText etInput;
    private MaterialButton btnSend;
    private View loadOlderView;
    private boolean loading = false;
    /** 2026-12-19：发送中锁 —— 防键盘回车/按钮连点把同一条私信发两遍。 */
    private boolean sending = false;

    /** 按「旧 → 新」存放。 */
    private final List<MessageApiHelper.ChatMessage> messages = new ArrayList<>();
    private boolean hasMore = false;
    private int loadSeq = 0;

    @Override
    protected boolean shouldShowBackButton() {
        return !BilibiliUi.useInlineBack(this);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        peerId = getIntent().getLongExtra("user_id", 0);
        String nick = getIntent().getStringExtra("nickname");
        if (nick != null && !nick.trim().isEmpty()) {
            peerNickname = nick.trim();
        }
        String avatar = getIntent().getStringExtra("avatar_url");
        if (avatar != null) {
            peerAvatar = avatar;
        }
        cookie = MusicPlayerManager.getInstance().getCookie();
        if (cookie == null) {
            cookie = "";
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getResources().getColor(R.color.bg_dark));

        // 2026-12-19：标题行右侧加「主页」按钮进对方用户主页（标题本身不再可点）
        FrameLayout topBar = new FrameLayout(this);
        topBar.addView(BilibiliUi.titleRow(this, peerNickname),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        if (peerId > 0) {
            // 2026-12-19：右侧「主页」文字按钮改为 ic_person 图标圆钮
            ImageView btnProfile = new ImageView(this);
            btnProfile.setImageResource(R.drawable.ic_person);
            btnProfile.setColorFilter(ThemeManager.onSurface(this));
            GradientDrawable pbg = new GradientDrawable();
            pbg.setShape(GradientDrawable.OVAL);
            pbg.setColor(0x22FFFFFF);
            btnProfile.setBackground(pbg);
            btnProfile.setPadding(BilibiliUi.px(this, 4), BilibiliUi.px(this, 4),
                    BilibiliUi.px(this, 4), BilibiliUi.px(this, 4));
            btnProfile.setContentDescription("查看用户主页");
            btnProfile.setClickable(true);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    BilibiliUi.px(this, 32), BilibiliUi.px(this, 32));
            plp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            plp.setMarginEnd(BilibiliUi.px(this, 10));
            btnProfile.setOnClickListener(v -> {
                Intent it = new Intent(this, UserProfileActivity.class);
                it.putExtra("user_id", peerId);
                it.putExtra("nickname", peerNickname);
                it.putExtra("avatar_url", peerAvatar);
                startActivity(it);
            });
            topBar.addView(btnProfile, plp);
        }
        root.addView(topBar);

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        messagesContainer = new LinearLayout(this);
        messagesContainer.setOrientation(LinearLayout.VERTICAL);
        messagesContainer.setPadding(BilibiliUi.px(this, 8), BilibiliUi.px(this, 4),
                BilibiliUi.px(this, 8), BilibiliUi.px(this, 8));
        scrollView.addView(messagesContainer);
        root.addView(scrollView);

        root.addView(buildInputBar());
        setContentView(root);

        if (peerId <= 0) {
            showCenterText("会话信息缺失");
            return;
        }
        if (cookie.trim().isEmpty()) {
            showCenterText("请先登录网易云账号");
            return;
        }
        reloadLatest();
    }

    private View buildInputBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(BilibiliUi.px(this, 8), BilibiliUi.px(this, 4),
                BilibiliUi.px(this, 8), BilibiliUi.px(this, 6));

        // 2026-12-19：输入框左侧「分享」按钮 —— 把正在播放的歌曲 / 歌单以卡片发到当前会话
        ImageView btnShare = new ImageView(this);
        btnShare.setImageResource(R.drawable.ic_add_box);
        btnShare.setColorFilter(ThemeManager.onSurfaceVariant(this));
        GradientDrawable shareBg = new GradientDrawable();
        shareBg.setShape(GradientDrawable.OVAL);
        shareBg.setColor(0x22FFFFFF);
        btnShare.setBackground(shareBg);
        btnShare.setPadding(BilibiliUi.px(this, 6), BilibiliUi.px(this, 6),
                BilibiliUi.px(this, 6), BilibiliUi.px(this, 6));
        btnShare.setContentDescription("分享歌曲或歌单");
        btnShare.setClickable(true);
        LinearLayout.LayoutParams shareLp = new LinearLayout.LayoutParams(
                BilibiliUi.px(this, 30), BilibiliUi.px(this, 30));
        shareLp.setMarginEnd(BilibiliUi.px(this, 5));
        btnShare.setOnClickListener(v -> showShareMenu());
        bar.addView(btnShare, shareLp);

        etInput = BilibiliUi.input(this, "发消息…");
        etInput.setSingleLine(true);
        etInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        etInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                // 硬件回车会分别回调 ACTION_DOWN / ACTION_UP 两次，只认 DOWN，
                // 否则一次回车打两条；另有 sending 锁兜底。
                if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) {
                    sendText();
                }
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                0, BilibiliUi.px(this, 38), 1f);
        etInput.setLayoutParams(elp);
        bar.addView(etInput);

        btnSend = BilibiliUi.primaryButton(this, "发送");
        // 2026-12-18 用户反馈：发送按钮偏大/偏宽，收窄到 46dp
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                BilibiliUi.px(this, 46), BilibiliUi.px(this, 34));
        blp.setMarginStart(BilibiliUi.px(this, 5));
        btnSend.setLayoutParams(blp);
        btnSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnSend.setMinWidth(0);
        btnSend.setMinimumWidth(0);
        btnSend.setMinHeight(0);
        btnSend.setMinimumHeight(0);
        btnSend.setInsetTop(0);
        btnSend.setInsetBottom(0);
        btnSend.setPadding(0, 0, 0, 0);
        btnSend.setOnClickListener(v -> sendText());
        bar.addView(btnSend);

        BilibiliUi.safeMargins(this, bar);
        return bar;
    }

    // ==================== 加载 ====================

    private void showCenterText(String text) {
        if (messagesContainer == null) {
            return;
        }
        messagesContainer.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ThemeManager.onSurfaceVariant(this));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, BilibiliUi.px(this, 30), 0, 0);
        messagesContainer.addView(tv);
    }

    private void reloadLatest() {
        final int seq = ++loadSeq;
        loading = true;
        if (messages.isEmpty()) {
            showCenterText("加载中…");
        }
        MessageApiHelper.getHistory(cookie, peerId, 0, PAGE_SIZE,
                new MessageApiHelper.Callback<MessageApiHelper.HistoryPage>() {
                    @Override
                    public void onResult(MessageApiHelper.HistoryPage data) {
                        if (seq != loadSeq) {
                            return;
                        }
                        loading = false;
                        messages.clear();
                        hasMore = data != null && data.more;
                        if (data != null) {
                            // 接口按新 → 旧返回，反转成旧 → 新
                            for (int i = data.messages.size() - 1; i >= 0; i--) {
                                messages.add(data.messages.get(i));
                            }
                        }
                        renderMessages();
                        scrollToBottom();
                    }

                    @Override
                    public void onError(String message) {
                        if (seq != loadSeq) {
                            return;
                        }
                        loading = false;
                        if (messages.isEmpty()) {
                            showCenterText("加载失败：" + message);
                        } else {
                            UiKit.toast(PrivateChatActivity.this, "刷新失败：" + message);
                        }
                    }
                });
    }

    private void loadOlder() {
        if (loading || messages.isEmpty()) {
            return;
        }
        final int seq = ++loadSeq;
        loading = true;
        if (loadOlderView != null) {
            ((TextView) loadOlderView).setText("加载中…");
        }
        long oldest = messages.get(0).time;
        MessageApiHelper.getHistory(cookie, peerId, oldest, PAGE_SIZE,
                new MessageApiHelper.Callback<MessageApiHelper.HistoryPage>() {
                    @Override
                    public void onResult(MessageApiHelper.HistoryPage data) {
                        if (seq != loadSeq) {
                            return;
                        }
                        loading = false;
                        hasMore = data != null && data.more;
                        if (data != null) {
                            // 拉回来的更旧消息同样按新→旧，反转后插到最前
                            for (int i = data.messages.size() - 1; i >= 0; i--) {
                                messages.add(0, data.messages.get(i));
                            }
                        }
                        renderMessages();
                    }

                    @Override
                    public void onError(String message) {
                        if (seq != loadSeq) {
                            return;
                        }
                        loading = false;
                        if (loadOlderView instanceof TextView) {
                            ((TextView) loadOlderView).setText("加载更早的消息");
                        }
                        UiKit.toast(PrivateChatActivity.this, "加载失败：" + message);
                    }
                });
    }

    private void scrollToBottom() {
        if (scrollView == null) {
            return;
        }
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    // ==================== 发送 ====================

    private void sendText() {
        if (btnSend == null || etInput == null) {
            return;
        }
        final String text = etInput.getText() == null ? "" : etInput.getText().toString().trim();
        if (text.isEmpty()) {
            UiKit.toast(this, "请输入消息内容");
            return;
        }
        if (cookie.trim().isEmpty()) {
            UiKit.toast(this, "请先登录网易云账号");
            return;
        }
        if (sending) {
            return;
        }
        sending = true;
        btnSend.setEnabled(false);
        MessageApiHelper.sendText(cookie, peerId, text, new MessageApiHelper.Callback<Boolean>() {
            @Override
            public void onResult(Boolean data) {
                sending = false;
                btnSend.setEnabled(true);
                etInput.setText("");
                reloadLatest();
            }

            @Override
            public void onError(String message) {
                sending = false;
                btnSend.setEnabled(true);
                UiKit.toast(PrivateChatActivity.this, "发送失败：" + message);
            }
        });
    }

    // ==================== 分享卡片（eapi：song / playlist） ====================

    private void showShareMenu() {
        if (cookie.trim().isEmpty()) {
            UiKit.toast(this, "请先登录网易云账号");
            return;
        }
        com.qinghe.music163pro.util.WatchMenuDialog.show(this, "分享到当前会话",
                new String[]{"分享正在播放的歌曲", "分享歌单"}, which -> {
                    if (which == 0) {
                        shareCurrentSong();
                    } else if (which == 1) {
                        choosePlaylistToShare();
                    }
                });
    }

    private void shareCurrentSong() {
        com.qinghe.music163pro.model.Song cur =
                MusicPlayerManager.getInstance().getCurrentSong();
        if (cur == null || cur.getId() <= 0 || cur.isBilibili()) {
            UiKit.toast(this, "当前没有可分享的在线歌曲");
            return;
        }
        sendCard(MessageApiHelper.CARD_SONG, cur.getId(), "已分享歌曲");
    }

    private void choosePlaylistToShare() {
        UiKit.toast(this, "正在加载歌单…");
        com.qinghe.music163pro.api.MusicApiHelper.getUserPlaylists(cookie,
                new com.qinghe.music163pro.api.MusicApiHelper.UserPlaylistsCallback() {
                    @Override
                    public void onResult(final List<com.qinghe.music163pro.model.PlaylistInfo> playlists) {
                        runOnUiThread(() -> {
                            if (isFinishing() || playlists == null || playlists.isEmpty()) {
                                UiKit.toast(PrivateChatActivity.this, "没有可用歌单");
                                return;
                            }
                            String[] names = new String[playlists.size()];
                            for (int i = 0; i < playlists.size(); i++) {
                                com.qinghe.music163pro.model.PlaylistInfo p = playlists.get(i);
                                // 隐私歌单（privacy=10）服务端拒绝生成卡片（实测 401），这里直接标出来
                                names[i] = p.getName() + "（" + p.getTrackCount() + " 首）"
                                        + (p.isPrivate() ? " · 隐私" : "");
                            }
                            com.qinghe.music163pro.util.WatchMenuDialog.show(PrivateChatActivity.this,
                                    "选择要分享的歌单", names, which -> {
                                        if (which < 0 || which >= playlists.size()) {
                                            return;
                                        }
                                        com.qinghe.music163pro.model.PlaylistInfo picked = playlists.get(which);
                                        long pid = picked.getId();
                                        if (pid <= 0) {
                                            UiKit.toast(PrivateChatActivity.this, "该歌单无法分享");
                                            return;
                                        }
                                        if (picked.isPrivate()) {
                                            UiKit.toast(PrivateChatActivity.this,
                                                    "「" + picked.getName() + "」是隐私歌单，先改成公开才能分享");
                                            return;
                                        }
                                        sendCard(MessageApiHelper.CARD_PLAYLIST, pid, "已分享歌单");
                                    });
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> UiKit.toast(PrivateChatActivity.this,
                                "获取歌单失败：" + message));
                    }
                });
    }

    private void sendCard(final String type, final long resourceId, final String okToast) {
        if (sending) {
            return;
        }
        if (cookie.trim().isEmpty()) {
            UiKit.toast(this, "请先登录网易云账号");
            return;
        }
        sending = true;
        btnSend.setEnabled(false);
        // msg 传空串：服务端只生成卡片本身，不会再多带一条文字气泡
        MessageApiHelper.sendCard(cookie, peerId, type, resourceId, "",
                new MessageApiHelper.Callback<Boolean>() {
                    @Override
                    public void onResult(Boolean data) {
                        sending = false;
                        btnSend.setEnabled(true);
                        UiKit.toast(PrivateChatActivity.this, okToast);
                        reloadLatest();
                    }

                    @Override
                    public void onError(String message) {
                        sending = false;
                        btnSend.setEnabled(true);
                        UiKit.toast(PrivateChatActivity.this, "分享失败：" + message);
                    }
                });
    }

    // ==================== 渲染 ====================

    private void renderMessages() {
        messagesContainer.removeAllViews();
        if (messages.isEmpty()) {
            showCenterText("还没有聊天记录，发条消息打个招呼吧");
            return;
        }
        if (hasMore) {
            TextView older = new TextView(this);
            older.setText("加载更早的消息");
            older.setTextColor(ThemeManager.accentColor(this));
            older.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            older.setGravity(Gravity.CENTER);
            older.setPadding(0, BilibiliUi.px(this, 6), 0, BilibiliUi.px(this, 6));
            older.setClickable(true);
            older.setOnClickListener(v -> loadOlder());
            loadOlderView = older;
            messagesContainer.addView(older);
        } else {
            loadOlderView = null;
        }

        long lastShownTime = 0L;
        for (MessageApiHelper.ChatMessage m : messages) {
            // 间隔超过 10 分钟插一条时间分隔
            if (lastShownTime == 0 || m.time - lastShownTime > 10 * 60 * 1000L) {
                messagesContainer.addView(buildTimeLabel(m.time));
            }
            lastShownTime = m.time;

            MessageCard card = m.card;
            boolean hasResourceCard = card != null && card.kind != MessageCard.KIND_TEXT
                    && card.kind != MessageCard.KIND_UNKNOWN;
            boolean hasText = card != null && card.rawText != null && !card.rawText.trim().isEmpty();
            if (!hasResourceCard && !hasText) {
                // 完全空内容：给个占位，避免气泡消失
                messagesContainer.addView(buildTextRow(m.fromMe, "（空消息）"));
                continue;
            }
            if (hasText) {
                messagesContainer.addView(buildTextRow(m.fromMe, card.rawText.trim()));
            }
            if (hasResourceCard) {
                messagesContainer.addView(buildCardRow(m, card));
            }
        }
    }

    private View buildTimeLabel(long time) {
        TextView tv = new TextView(this);
        tv.setText(formatChatTime(time));
        tv.setTextColor(ThemeManager.onSurfaceVariant(this));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BilibiliUi.px(this, 6);
        lp.bottomMargin = BilibiliUi.px(this, 2);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View buildTextRow(boolean fromMe, String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(fromMe ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = BilibiliUi.px(this, 3);
        row.setLayoutParams(rlp);

        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        bubble.setTextColor(fromMe ? UiKit.COLOR_ON_ACCENT : ThemeManager.onSurface(this));
        bubble.setPadding(BilibiliUi.px(this, 10), BilibiliUi.px(this, 6),
                BilibiliUi.px(this, 10), BilibiliUi.px(this, 6));
        bubble.setBackground(roundedBg(fromMe
                ? ThemeManager.accentColor(this)
                : ThemeManager.surfaceContainerHigh(this), 14));
        int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.76f);
        bubble.setMaxWidth(maxW);
        row.addView(bubble);
        return row;
    }

    private View buildCardRow(final MessageApiHelper.ChatMessage m, final MessageCard card) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(m.fromMe ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = BilibiliUi.px(this, 3);
        row.setLayoutParams(rlp);

        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.HORIZONTAL);
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        bubble.setPadding(BilibiliUi.px(this, 8), BilibiliUi.px(this, 8),
                BilibiliUi.px(this, 8), BilibiliUi.px(this, 8));
        int bgColor = ThemeManager.surfaceContainerHigh(this);
        bubble.setBackground(roundedBg(bgColor, 14));
        boolean clickable = card.isClickable();
        if (clickable) {
            bubble.setClickable(true);
            bubble.setFocusable(true);
            bubble.setOnClickListener(v -> {
                if (!MessageActions.openCard(PrivateChatActivity.this, card, cookie)) {
                    UiKit.toast(PrivateChatActivity.this, "该卡片暂不支持在手表上打开");
                }
            });
        }

        // 封面 42dp：没有封面时放一个音符占位圆
        int coverSize = BilibiliUi.px(this, 42);
        if (card.coverUrl != null && !card.coverUrl.isEmpty()) {
            ImageView cover = new ImageView(this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setClipToOutline(true);
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(BilibiliUi.px(this, 8));
            cbg.setColor(UiKit.withAlpha(ThemeManager.onSurface(this), 0x22));
            cover.setBackground(cbg);
            cover.setLayoutParams(new LinearLayout.LayoutParams(coverSize, coverSize));
            NetworkImageLoader.load(cover, card.coverUrl);
            bubble.addView(cover);
        } else {
            LinearLayout iconWrap = new LinearLayout(this);
            iconWrap.setGravity(Gravity.CENTER);
            iconWrap.setBackground(roundedBg(UiKit.withAlpha(ThemeManager.accentColor(this), 0x33), 8));
            iconWrap.setLayoutParams(new LinearLayout.LayoutParams(coverSize, coverSize));
            ImageView icon = new ImageView(this);
            icon.setImageResource(R.drawable.ic_music_note);
            icon.setImageTintList(ColorStateList.valueOf(ThemeManager.accentColor(this)));
            icon.setLayoutParams(new LinearLayout.LayoutParams(
                    BilibiliUi.px(this, 22), BilibiliUi.px(this, 22)));
            iconWrap.addView(icon);
            bubble.addView(iconWrap);
        }

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(BilibiliUi.px(this, 8));
        bubble.addView(texts, tlp);

        TextView tvTag = new TextView(this);
        String tag = card.tag == null || card.tag.isEmpty() ? "消息" : card.tag;
        if (clickable) {
            tag = tag + " · 点击打开";
        }
        tvTag.setText(tag);
        tvTag.setTextColor(ThemeManager.accentColor(this));
        tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tvTag.setSingleLine(true);
        texts.addView(tvTag);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(card.title == null || card.title.isEmpty() ? "未命名" : card.title);
        tvTitle.setTextColor(ThemeManager.onSurface(this));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvTitle.setMaxLines(2);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(tvTitle);

        if (card.subtitle != null && !card.subtitle.trim().isEmpty()) {
            TextView tvSub = new TextView(this);
            tvSub.setText(card.subtitle.trim());
            tvSub.setTextColor(ThemeManager.onSurfaceVariant(this));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(tvSub);
        }

        row.addView(bubble);
        return row;
    }

    private GradientDrawable roundedBg(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(BilibiliUi.px(this, radiusDp));
        return g;
    }

    private String formatChatTime(long ms) {
        if (ms <= 0) {
            return "";
        }
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        boolean sameYear = now.get(Calendar.YEAR) == t.get(Calendar.YEAR);
        boolean sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR);
        String hm = String.format(Locale.ROOT, "%02d:%02d",
                t.get(Calendar.HOUR_OF_DAY), t.get(Calendar.MINUTE));
        if (sameDay) {
            return hm;
        }
        String md = (t.get(Calendar.MONTH) + 1) + "月" + t.get(Calendar.DAY_OF_MONTH) + "日 " + hm;
        if (sameYear) {
            return md;
        }
        return t.get(Calendar.YEAR) + "年" + md;
    }
}
