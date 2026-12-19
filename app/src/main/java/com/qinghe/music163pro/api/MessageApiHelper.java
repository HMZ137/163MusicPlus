package com.qinghe.music163pro.api;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.qinghe.music163pro.model.MessageCard;
import com.qinghe.music163pro.util.MusicLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 网易云「消息」相关接口：私信会话 / 私信历史 / 发送文字 / 通知 / 评论 / @我。
 *
 * <p>接口路径与参数对齐 NeteaseCloudMusicApi 的 module：
 * <ul>
 *   <li>私信会话列表：{@code /api/msg/private/users}（offset / limit / total）</li>
 *   <li>私信内容：{@code /api/msg/private/history}（userId / limit / time / total；返回按时间倒序）</li>
 *   <li>发送文字私信：{@code /weapi/msg/private/send}（type=text / msg / userIds="[uid]"）</li>
 *   <li>发送卡片私信：{@code /eapi/msg/private/send}（type=song|playlist|album / id / msg / userIds，
 *       <b>必须走 eapi</b>：weapi 下 send 一律 400 参数错误，且服务端只认这几种内建类型，
 *       type=json 返回 2001「私信类型不存在」，往 text 的 msg 里塞 JSON 只会被当普通文本）</li>
 *   <li>通知：{@code /api/msg/notices}（limit / time），包含评论回复(type 6)与赞/通用通知(type 10)</li>
 *   <li>评论我的：{@code /api/v1/user/comments/{uid}}（beforeTime / limit / total / uid）</li>
 *   <li>@我：{@code /api/forwards/get}（offset / limit / total）</li>
 * </ul>
 * 净值请求统一走 {@link MusicApiHelper#weapiPost}（weapi 加密 + 账号 cookie）。</p>
 */
public final class MessageApiHelper {

    private static final String TAG = "MessageApi";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    /** 当前账号 uid 缓存（切换账号后 cookie 不同会刷新）。 */
    private static volatile long cachedUid = -1L;
    private static volatile String cachedUidCookie = "";

    private MessageApiHelper() {
    }

    public interface Callback<T> {
        void onResult(T data);

        void onError(String message);
    }

    // ==================== 数据模型 ====================

    public static final class Conversation {
        public long userId;
        public String nickname = "";
        public String avatarUrl = "";
        public String lastMsgRaw = "";
        public String preview = "";
        public long lastMsgTime;
        public int newMsgCount;
        public int msgCount;
    }

    public static final class ChatMessage {
        public long id;
        public long time;
        public long fromUserId;
        public String fromNickname = "";
        public String fromAvatar = "";
        /** 是否自己发出的。 */
        public boolean fromMe;
        public MessageCard card;
        public String raw;
    }

    public static final class HistoryPage {
        public final List<ChatMessage> messages = new ArrayList<>();
        public boolean more;
    }

    /** 通知中心里混排的一项（评论 / 回复 / 赞 / 通知 / @我）。 */
    public static final class NoticeItem {
        /** 评论 / 回复 / 赞 / 通知 / @我。 */
        public String category = "通知";
        public String nickname = "";
        public String avatarUrl = "";
        public long userId;
        public String text = "";
        /** 被回复/被赞的内容（如评论原文）。 */
        public String replyTo = "";
        /** 关联的资源名（歌名 / 歌单名 / 专辑名）。 */
        public String resourceTitle = "";
        public long time;
        /** 点击目标：song_comment / playlist / album / mv / song / none。 */
        public String targetKind = "none";
        public long targetId;
        /** 来自哪个接口，调试用。 */
        public String source = "";
    }

    public static final class NoticesPage {
        public final List<NoticeItem> items = new ArrayList<>();
        public long lastTime;
        public boolean more;
    }

    // ==================== 账号 ====================

    public static void getMyUid(final String cookie, final Callback<Long> callback) {
        if (cookie != null && cookie.equals(cachedUidCookie) && cachedUid > 0) {
            postResult(callback, cachedUid);
            return;
        }
        IO.execute(() -> {
            try {
                JSONObject j = req("/api/w/nuser/account/get", "{}", cookie);
                long uid = 0;
                JSONObject acc = j.optJSONObject("account");
                if (acc != null) {
                    uid = acc.optLong("id", 0);
                }
                if (uid <= 0) {
                    JSONObject profile = j.optJSONObject("profile");
                    if (profile != null) {
                        uid = profile.optLong("userId", 0);
                    }
                }
                if (uid <= 0) {
                    postError(callback, "未获取到登录用户信息");
                    return;
                }
                cachedUid = uid;
                cachedUidCookie = cookie == null ? "" : cookie;
                postResult(callback, uid);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== 私信会话列表 ====================

    public static void getConversations(final String cookie, final long myUid,
                                        final int offset, final int limit,
                                        final Callback<List<Conversation>> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("offset", offset);
                body.put("limit", limit);
                body.put("total", "true");
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/msg/private/users", body.toString(), cookie);
                List<Conversation> out = new ArrayList<>();
                JSONArray arr = j.optJSONArray("msgs");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        if (it == null) {
                            continue;
                        }
                        Conversation c = new Conversation();
                        JSONObject from = it.optJSONObject("fromUser");
                        JSONObject to = it.optJSONObject("toUser");
                        JSONObject peer = from;
                        if (myUid > 0 && from != null && from.optLong("userId", 0) == myUid
                                && to != null) {
                            peer = to;
                        }
                        if (peer == null) {
                            peer = to;
                        }
                        if (peer != null) {
                            c.userId = peer.optLong("userId", 0);
                            c.nickname = peer.optString("nickname", "");
                            c.avatarUrl = https(peer.optString("avatarUrl", ""));
                        }
                        JSONObject meta = it.optJSONObject("user");
                        if (c.userId <= 0 && meta != null) {
                            c.userId = meta.optLong("fromUserId", 0);
                        }
                        c.lastMsgRaw = it.optString("lastMsg", "");
                        c.lastMsgTime = it.optLong("lastMsgTime", 0);
                        c.newMsgCount = it.optInt("newMsgCount", 0);
                        c.msgCount = meta == null ? 0 : meta.optInt("msgCount", 0);
                        MessageCard card = MessageCard.parse(c.lastMsgRaw);
                        c.preview = card.preview();
                        if (c.nickname == null || c.nickname.trim().isEmpty()) {
                            c.nickname = "用户 " + c.userId;
                        }
                        // 没有有效 uid 的条目（极少见）跳过，避免点了进不去
                        if (c.userId > 0) {
                            out.add(c);
                        }
                    }
                }
                postResult(callback, out);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    /**
     * 未读消息数（给「更多 → 消息」入口画红点用）。
     * 口径：会话列表接口顶层的 newMsgCount 与各会话 newMsgCount 之和取较大值。
     */
    public static void getUnreadCount(final String cookie, final Callback<Integer> callback) {
        if (cookie == null || !cookie.contains("MUSIC_U")) {
            postResult(callback, 0);
            return;
        }
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("offset", 0);
                body.put("limit", 30);
                body.put("total", "false");
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/msg/private/users", body.toString(), cookie);
                int total = j.optInt("newMsgCount", 0);
                int sum = 0;
                JSONArray arr = j.optJSONArray("msgs");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        if (it != null) {
                            sum += Math.max(0, it.optInt("newMsgCount", 0));
                        }
                    }
                }
                postResult(callback, Math.max(total, sum));
            } catch (Exception e) {
                // 红点拿不到就按 0 处理，不打扰用户
                postResult(callback, 0);
            }
        });
    }

    // ==================== 私信历史 ====================

    /**
     * @param peerId 对方 userId
     * @param beforeTime 取比该时间更早的消息；0 = 最新一页
     */
    public static void getHistory(final String cookie, final long peerId,
                                  final long beforeTime, final int limit,
                                  final Callback<HistoryPage> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("userId", peerId);
                body.put("limit", limit);
                body.put("time", beforeTime);
                body.put("total", "true");
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/msg/private/history", body.toString(), cookie);
                HistoryPage page = new HistoryPage();
                page.more = j.optBoolean("more", false);
                JSONArray arr = j.optJSONArray("msgs");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        if (it == null) {
                            continue;
                        }
                        ChatMessage m = new ChatMessage();
                        m.id = it.optLong("id", 0);
                        m.time = it.optLong("time", 0);
                        JSONObject from = it.optJSONObject("fromUser");
                        if (from != null) {
                            m.fromUserId = from.optLong("userId", 0);
                            m.fromNickname = from.optString("nickname", "");
                            m.fromAvatar = https(from.optString("avatarUrl", ""));
                        }
                        m.raw = it.optString("msg", "");
                        m.card = MessageCard.parse(m.raw);
                        // 私信是一对一：不是对方发的就是自己发的
                        m.fromMe = peerId > 0 && m.fromUserId != peerId;
                        if (m.fromMe && (m.fromNickname == null || m.fromNickname.isEmpty())) {
                            m.fromNickname = "我";
                        }
                        page.messages.add(m);
                    }
                }
                postResult(callback, page);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== 用户主页（他人资料） ====================

    /** 他人用户主页资料（/api/v1/user/detail/{uid}）。 */
    public static final class UserProfile {
        public long userId;
        public String nickname = "";
        public String avatarUrl = "";
        public String signature = "";
        public int level;
        /** 累计听歌数（首）。 */
        public long listenSongs;
        public int follows;
        public int followeds;
        public int playlistCount;
        public boolean followed;
    }

    /**
     * 用户主页资料（weapi /api/v1/user/detail/{uid}）。
     *
     * <p>uid 走路径参数；实测 /weapi/ 前缀下路径参数可用（不像 query 会被丢）。
     * 返回 profile（nickname/avatarUrl/signature/follows/followeds/followed…）
     * + 顶层 level / listenSongs。</p>
     */
    public static void getUserProfile(final String cookie, final long targetUserId,
                                      final Callback<UserProfile> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/v1/user/detail/" + targetUserId, body.toString(), cookie);
                UserProfile up = new UserProfile();
                up.userId = targetUserId;
                JSONObject p = j.optJSONObject("profile");
                if (p != null) {
                    up.nickname = p.optString("nickname", "");
                    up.avatarUrl = p.optString("avatarUrl", "");
                    up.signature = p.optString("signature", "");
                    up.follows = p.optInt("follows", 0);
                    up.followeds = p.optInt("followeds", 0);
                    up.playlistCount = p.optInt("playlistCount", 0);
                    up.followed = p.optBoolean("followed", false);
                }
                up.level = j.optInt("level", 0);
                up.listenSongs = j.optLong("listenSongs", 0);
                postResult(callback, up);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== 发送文字私信 ====================

    public static void sendText(final String cookie, final long targetUserId,
                                final String text, final Callback<Boolean> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("type", "text");
                body.put("msg", text == null ? "" : text);
                body.put("userIds", "[" + targetUserId + "]");
                body.put("csrf_token", csrf(cookie));
                req("/api/msg/private/send", body.toString(), cookie);
                MusicLog.i(TAG, "私信文字发送成功 → userId=" + targetUserId);
                postResult(callback, Boolean.TRUE);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== 发送卡片私信（eapi） ====================

    /** 卡片类型：单曲（服务端回填完整 song 对象，type=1 / title=分享单曲）。 */
    public static final String CARD_SONG = "song";
    /** 卡片类型：歌单（服务端回填 playlist 对象）。 */
    public static final String CARD_PLAYLIST = "playlist";
    /** 卡片类型：专辑（服务端回填 album 对象）。 */
    public static final String CARD_ALBUM = "album";

    /**
     * 发送资源卡片私信（2026-12-19 实测可行的唯一姿势）。
     *
     * <p>请求体：{@code {type:"song"|"playlist"|"album", id:<资源id>, msg:<附加文字，可空>, userIds:"[uid]"}}，
     * 走 {@link MusicApiHelper#eapiPost}（{@code https://interface.music.163.com/eapi/msg/private/send}）。
     * 服务端负责生成卡片 JSON（song / playlist 等对象 + type + title），客户端无法自定义卡片内容。</p>
     *
     * @param msg 卡片附带的文字；传空串时消息里只有卡片，不会多出一条文字气泡
     */
    public static void sendCard(final String cookie, final long targetUserId,
                                final String type, final long resourceId, final String msg,
                                final Callback<Boolean> callback) {
        IO.execute(() -> {
            try {
                if (TextUtils.isEmpty(type) || resourceId <= 0) {
                    throw new Exception("分享内容无效");
                }
                JSONObject body = new JSONObject();
                body.put("type", type);
                body.put("id", resourceId);
                body.put("msg", msg == null ? "" : msg);
                body.put("userIds", "[" + targetUserId + "]");
                body.put("csrf_token", csrf(cookie));
                String resp = MusicApiHelper.eapiPost("/api/msg/private/send", body.toString(), cookie);
                checkSendResp(resp, type);
                MusicLog.i(TAG, "私信卡片发送成功 → userId=" + targetUserId
                        + " type=" + type + " id=" + resourceId);
                postResult(callback, Boolean.TRUE);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== 通知 ====================

    public static void getNotices(final String cookie, final long lastTime, final int limit,
                                  final Callback<NoticesPage> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("limit", limit);
                body.put("time", lastTime);
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/msg/notices", body.toString(), cookie);
                NoticesPage page = new NoticesPage();
                page.more = j.optBoolean("more", false);
                page.lastTime = j.optLong("lastTime", lastTime);
                JSONArray arr = j.optJSONArray("notices");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject n = arr.optJSONObject(i);
                        if (n == null) {
                            continue;
                        }
                        NoticeItem item = parseNotice(n);
                        if (item != null) {
                            page.items.add(item);
                        }
                    }
                }
                postResult(callback, page);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    private static NoticeItem parseNotice(JSONObject n) {
        NoticeItem item = new NoticeItem();
        item.source = "notices";
        item.time = n.optLong("time", 0);
        String noticeStr = n.optString("notice", "");
        JSONObject nj;
        try {
            nj = noticeStr.startsWith("{") ? new JSONObject(noticeStr) : new JSONObject();
        } catch (Exception e) {
            nj = new JSONObject();
        }
        JSONObject user = nj.optJSONObject("user");
        if (user != null) {
            item.userId = user.optLong("userId", 0);
            item.nickname = user.optString("nickname", "");
            item.avatarUrl = https(user.optString("avatarUrl", ""));
        }

        JSONObject comment = nj.optJSONObject("comment");
        if (comment != null) {
            item.category = "回复";
            JSONObject cu = comment.optJSONObject("user");
            if (item.nickname.isEmpty() && cu != null) {
                item.userId = cu.optLong("userId", 0);
                item.nickname = cu.optString("nickname", "");
                item.avatarUrl = https(cu.optString("avatarUrl", ""));
            }
            item.text = comment.optString("content", "");
            JSONObject bu = comment.optJSONObject("beRepliedUser");
            if (bu != null && !item.nickname.isEmpty()) {
                // 不需要额外展示
            }
            String threadId = comment.optString("threadId", "");
            applyThreadTarget(item, threadId);
            item.replyTo = "";
            return item;
        }

        JSONObject gn = nj.optJSONObject("generalNotice");
        if (gn != null) {
            String action = gn.optString("actionDesc", "");
            item.category = action.contains("赞") ? "赞" : "通知";
            String content = gn.optString("content", "");
            item.text = action + (content.isEmpty() ? "" : "：" + content);
            String nativeUrl = gn.optString("nativeUrl", "");
            applyNativeUrlTarget(item, nativeUrl);
            return item;
        }

        // 其它通知类型：尽量取可读文案
        item.category = "通知";
        item.text = firstNonEmpty(nj.optString("msg", ""), nj.optString("content", ""),
                nj.optString("title", ""));
        return item;
    }

    private static void applyThreadTarget(NoticeItem item, String threadId) {
        if (threadId == null || threadId.isEmpty()) {
            return;
        }
        if (threadId.startsWith("R_SO_4_")) {
            item.targetKind = "song_comment";
            item.targetId = parseLong(threadId.substring("R_SO_4_".length()));
            if (item.resourceTitle == null || item.resourceTitle.isEmpty()) {
                item.resourceTitle = "歌曲评论";
            }
        } else if (threadId.startsWith("A_PL_0_")) {
            item.targetKind = "playlist";
            item.targetId = parseLong(threadId.substring("A_PL_0_".length()));
            if (item.resourceTitle == null || item.resourceTitle.isEmpty()) {
                item.resourceTitle = "歌单";
            }
        } else if (threadId.startsWith("R_AL_3_")) {
            item.targetKind = "album";
            item.targetId = parseLong(threadId.substring("R_AL_3_".length()));
            if (item.resourceTitle == null || item.resourceTitle.isEmpty()) {
                item.resourceTitle = "专辑";
            }
        } else if (threadId.startsWith("R_MV_5_")) {
            item.targetKind = "mv";
            item.targetId = parseLong(threadId.substring("R_MV_5_".length()));
            if (item.resourceTitle == null || item.resourceTitle.isEmpty()) {
                item.resourceTitle = "视频";
            }
        }
    }

    private static void applyNativeUrlTarget(NoticeItem item, String nativeUrl) {
        if (nativeUrl == null || nativeUrl.isEmpty()) {
            return;
        }
        try {
            String decoded = URLDecoder.decode(nativeUrl, "UTF-8");
            if (decoded.contains("/song") || decoded.contains("nm/song")) {
                item.targetKind = "song_comment";
                item.targetId = queryId(decoded);
            } else if (decoded.contains("playlist")) {
                item.targetKind = "playlist";
                item.targetId = queryId(decoded);
            } else if (decoded.contains("album")) {
                item.targetKind = "album";
                item.targetId = queryId(decoded);
            } else if (decoded.contains("mv")) {
                item.targetKind = "mv";
                item.targetId = queryId(decoded);
            }
        } catch (Exception ignored) {
        }
    }

    private static long queryId(String url) {
        int q = url.indexOf("id=");
        if (q < 0) {
            return 0;
        }
        int end = q + 3;
        while (end < url.length() && Character.isDigit(url.charAt(end))) {
            end++;
        }
        return parseLong(url.substring(q + 3, end));
    }

    // ==================== 评论我的 ====================

    public static void getComments(final String cookie, final long uid,
                                   final long beforeTime, final int limit,
                                   final Callback<NoticesPage> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("beforeTime", String.valueOf(beforeTime < 0 ? -1 : beforeTime));
                body.put("limit", limit);
                body.put("total", "true");
                body.put("uid", uid);
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/v1/user/comments/" + uid, body.toString(), cookie);
                NoticesPage page = new NoticesPage();
                page.more = j.optBoolean("more", false);
                JSONArray arr = j.optJSONArray("comments");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject c = arr.optJSONObject(i);
                        if (c == null) {
                            continue;
                        }
                        NoticeItem item = new NoticeItem();
                        item.source = "comments";
                        item.category = "评论";
                        item.time = c.optLong("time", 0);
                        JSONObject user = c.optJSONObject("user");
                        if (user != null) {
                            item.userId = user.optLong("userId", 0);
                            item.nickname = user.optString("nickname", "");
                            item.avatarUrl = https(user.optString("avatarUrl", ""));
                        }
                        item.text = firstNonEmpty(c.optString("content", ""),
                                c.optString("richContent", ""));
                        item.replyTo = c.optString("beRepliedContent", "");
                        String rj = c.optString("resourceJson", "");
                        if (rj != null && rj.startsWith("{")) {
                            try {
                                JSONObject r = new JSONObject(rj);
                                item.resourceTitle = firstNonEmpty(r.optString("name", ""),
                                        r.optString("subTitle", ""));
                                String creator = r.optString("creator", "");
                                if (!creator.isEmpty() && !item.resourceTitle.contains(creator)) {
                                    item.replyTo = item.replyTo; // 保持结构简单
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        applyThreadTarget(item, c.optString("threadId", ""));
                        if (item.targetKind.equals("song_comment")) {
                            item.resourceTitle = firstNonEmpty(item.resourceTitle, "歌曲");
                        }
                        page.items.add(item);
                    }
                }
                postResult(callback, page);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== @我 ====================

    public static void getForwards(final String cookie, final int offset, final int limit,
                                   final Callback<NoticesPage> callback) {
        IO.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("offset", offset);
                body.put("limit", limit);
                body.put("total", "true");
                body.put("csrf_token", csrf(cookie));
                JSONObject j = req("/api/forwards/get", body.toString(), cookie);
                NoticesPage page = new NoticesPage();
                page.more = j.optBoolean("more", false);
                JSONArray arr = j.optJSONArray("forwards");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject f = arr.optJSONObject(i);
                        if (f == null) {
                            continue;
                        }
                        NoticeItem item = new NoticeItem();
                        item.source = "forwards";
                        item.category = "@我";
                        item.time = f.optLong("time", f.optLong("createTime", 0));
                        JSONObject user = f.optJSONObject("user");
                        if (user == null) {
                            user = f.optJSONObject("fromUser");
                        }
                        if (user == null) {
                            user = f.optJSONObject("author");
                        }
                        if (user != null) {
                            item.userId = user.optLong("userId", user.optLong("id", 0));
                            item.nickname = user.optString("nickname", "");
                            item.avatarUrl = https(user.optString("avatarUrl", ""));
                        }
                        JSONObject event = f.optJSONObject("event");
                        String text = firstNonEmpty(f.optString("content", ""), f.optString("msg", ""));
                        if (event != null) {
                            // 尝试当卡片解析（event 里可能直接带 song/playlist 等）
                            MessageCard card = MessageCard.parse(event.toString());
                            if (card.kind != MessageCard.KIND_TEXT
                                    && card.kind != MessageCard.KIND_UNKNOWN) {
                                item.text = card.preview();
                                item.resourceTitle = card.title;
                                if (card.kind == MessageCard.KIND_SONG) {
                                    item.targetKind = "song_comment";
                                    item.targetId = card.targetId;
                                } else if (card.kind == MessageCard.KIND_PLAYLIST) {
                                    item.targetKind = "playlist";
                                    item.targetId = card.targetId;
                                } else if (card.kind == MessageCard.KIND_ALBUM) {
                                    item.targetKind = "album";
                                    item.targetId = card.targetId;
                                } else if (card.kind == MessageCard.KIND_MV) {
                                    item.targetKind = "mv";
                                    item.targetId = card.targetId;
                                }
                            } else if (text.isEmpty()) {
                                text = firstNonEmpty(event.optString("msg", ""),
                                        event.optString("content", ""));
                                JSONObject ej = event.optJSONObject("json");
                                if (text.isEmpty() && ej != null) {
                                    text = firstNonEmpty(ej.optString("msg", ""),
                                            ej.optString("content", ""));
                                }
                            }
                        }
                        item.text = text;
                        if (item.text.isEmpty()) {
                            item.text = "[动态消息]";
                        }
                        page.items.add(item);
                    }
                }
                postResult(callback, page);
            } catch (Exception e) {
                postError(callback, friendly(e));
            }
        });
    }

    // ==================== 内部工具 ====================

    private static JSONObject req(String apiPath, String body, String cookie) throws Exception {
        String resp = MusicApiHelper.weapiPost(apiPath, body, cookie);
        return parseResp(resp);
    }

    /** 走 eapi 通道的请求：只用于 weapi 不接受的接口（目前是 send）。 */
    private static JSONObject reqEapi(String apiPath, String body, String cookie) throws Exception {
        String resp = MusicApiHelper.eapiPost(apiPath, body, cookie);
        return parseResp(resp);
    }

    /**
     * 单独解析 send 的响应（2026-12-19）。
     *
     * <p>不能直接用 {@link #parseResp}：私信 send 的失败响应里既没有 {@code message} 也没有
     * {@code msg}，只有 {@code {"code":401,"id":-1,"sendblacklist":[],"blacklist":[]}}，
     * 走到通用分支只会报出「code=401」这种天书。实测语义：</p>
     * <ul>
     *   <li>401 —— 资源本身不可分享：<b>隐私歌单（privacy=10）</b>是唯一稳定复现的成因
     *       （公开歌单 / 歌曲 / 专辑都返回 200）；</li>
     *   <li>404 —— 「私信发送资源不存在!」，资源已下架或 id 传错；</li>
     *   <li>2001 —— 「私信类型不存在!」，服务端只认 text / song / playlist / album。</li>
     * </ul>
     */
    private static void checkSendResp(String resp, String type) throws Exception {
        if (resp == null || resp.trim().isEmpty()) {
            throw new Exception("空响应");
        }
        JSONObject j = new JSONObject(resp);
        int code = j.optInt("code", -1);
        if (code == 200 || code == 0) {
            return;
        }
        if (code == 401) {
            throw new Exception(CARD_PLAYLIST.equals(type)
                    ? "该歌单是隐私歌单，改成公开后才能分享"
                    : "该内容无法分享（对方不可见或已被限制）");
        }
        if (code == 404) {
            throw new Exception("分享的内容不存在或已下架");
        }
        if (code == 2001) {
            throw new Exception("私信类型不存在");
        }
        String msg = firstNonEmpty(j.optString("message", ""), j.optString("msg", ""));
        throw new Exception(msg.isEmpty() ? "发送失败（code=" + code + "）" : msg);
    }

    private static JSONObject parseResp(String resp) throws Exception {
        if (resp == null || resp.trim().isEmpty()) {
            throw new Exception("空响应");
        }
        JSONObject j = new JSONObject(resp);
        int code = j.optInt("code", -1);
        if (code != 200 && code != 0) {
            String msg = firstNonEmpty(j.optString("message", ""),
                    j.optString("msg", "code=" + code));
            throw new Exception(msg);
        }
        return j;
    }

    private static String csrf(String cookie) {
        return MusicApiHelper.extractCsrfToken(cookie);
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) {
            m = e.getClass().getSimpleName();
        }
        if (m.contains("timeout") || m.contains("Failed to connect")
                || m.contains("Unable to resolve host")) {
            return "网络不可用";
        }
        return m;
    }

    private static String https(String url) {
        if (url == null) {
            return "";
        }
        if (url.startsWith("http://")) {
            return "https://" + url.substring("http://".length());
        }
        return url;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return "";
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static <T> void postResult(final Callback<T> cb, final T data) {
        if (cb == null) {
            return;
        }
        MAIN.post(() -> cb.onResult(data));
    }

    private static <T> void postError(final Callback<T> cb, final String message) {
        if (cb == null) {
            return;
        }
        Log.w(TAG, "请求失败: " + message);
        MAIN.post(() -> cb.onError(message));
    }
}
