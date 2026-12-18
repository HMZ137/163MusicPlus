package com.qinghe.music163pro.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Log;

import com.qinghe.music163pro.api.BilibiliApiHelper;
import com.qinghe.music163pro.model.Song;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Locale;

/**
 * B 站视频字幕 → 歌词（LRC）。
 *
 * <p><b>为什么单独一个类</b>：2026-12-12 排查「获取字幕作为歌词一直修不好」时的结论是——
 * 这一步**从来没有被接上**：{@code BilibiliApiHelper.getSubtitleList()} /
 * {@code getSubtitle()} 写了但全工程零调用，歌词页走的是「只有网易云 songId 才拉歌词」的
 * 老判定，B 站曲目 id 是负数，于是直接落到「暂无歌词」。所以这里把整条链路明确串起来：</p>
 *
 * <ol>
 *   <li>磁盘缓存命中（同一个 bvid + cid 只拉一次；「确实没字幕」也缓存，避免每次开播重试）；</li>
 *   <li>{@code /x/player/wbi/v2}（WBI 签名）拿字幕列表 —— 这一步**必须带登录 Cookie**，
 *       未登录 B 站不返回任何字幕（含 UP 主上传的 CC 字幕），这是最容易踩的坑；</li>
 *   <li>挑一条字幕：优先简体中文（含 AI 字幕），其次任意中文，再次英文，最后取第一条；</li>
 *   <li>下载 {@code subtitle_url} 指向的 JSON（body[] 里是 from/content），转成 LRC。</li>
 * </ol>
 *
 * <p>失败分两种，调用方要能区分：{@code onResult("")} 之外的 {@code onError(hint)} 表示
 * 「确实是没字幕 / 未登录 / 网络失败」，歌词页会把 hint 显示出来，而不是统一「暂无歌词」。</p>
 */
public final class BilibiliLyrics {

    private static final String TAG = "BilibiliLyrics";

    /** 字幕列表拿回来是空的时候，缓存这个标记 24 小时（视频后来补了字幕还能再试）。 */
    private static final long EMPTY_TTL_MS = 24 * 60 * 60 * 1000L;

    /**
     * 「确实没字幕」标记的前缀。2026-12-18 升到 EMPTY2: —— 旧版由于人工 CC 字幕
     * 走 wbi/v2 拿不到而被误判成「无字幕」写下了 EMPTY: 标记，24 小时内会一直命中，
     * 改接口后必须让这些旧标记失效（遇到旧标记直接当没有缓存、重新拉取）。
     */
    private static final String EMPTY_PREFIX = "EMPTY2:";

    public interface Callback {
        /** lrc 非空 → 直接渲染；空串等价于「没有字幕」。 */
        void onResult(String lrc);

        /** 带原因（未登录 / 网络失败 / 视频没字幕），给歌词页做提示文案。 */
        void onError(String message);
    }

    private BilibiliLyrics() {
    }

    public static void load(final Context context, final Song song, final Callback callback) {
        if (song == null || !song.isBilibili() || TextUtils.isEmpty(song.getBvid())) {
            callback.onError("不是B站曲目");
            return;
        }
        final String bvid = song.getBvid();
        final long cid = song.getCid();
        final File cache = cacheFile(context, bvid, cid);

        // 1) 磁盘缓存
        String cached = readFile(cache);
        if (cached != null && cached.startsWith(EMPTY_PREFIX)) {
            long at = parseLong(cached.substring(EMPTY_PREFIX.length()));
            if (System.currentTimeMillis() - at < EMPTY_TTL_MS) {
                Log.i(TAG, "缓存命中(无字幕) bvid=" + bvid + " cid=" + cid);
                callback.onError("该视频没有字幕");
                return;
            }
        } else if (cached != null && !cached.startsWith("EMPTY:") && !cached.trim().isEmpty()) {
            Log.i(TAG, "缓存命中 bvid=" + bvid + " cid=" + cid + " len=" + cached.length());
            callback.onResult(cached);
            return;
        }

        final String cookie = cookie(context);
        Log.i(TAG, "拉字幕列表 bvid=" + bvid + " cid=" + cid
                + " 已登录=" + (!TextUtils.isEmpty(cookie)));

        BilibiliApiHelper.getSubtitleList(bvid, cid, cookie,
                new BilibiliApiHelper.SubtitleListCallback() {
                    @Override
                    public void onResult(List<BilibiliApiHelper.SubtitleInfo> subtitles) {
                        BilibiliApiHelper.SubtitleInfo pick = pickBest(subtitles);
                        if (pick == null) {
                            Log.w(TAG, "字幕列表为空 bvid=" + bvid + " cid=" + cid
                                    + " 已登录=" + (!TextUtils.isEmpty(cookie)));
                            writeMarker(cache);
                            callback.onError(TextUtils.isEmpty(cookie)
                                    ? "B站未登录，拿不到字幕" : "该视频没有字幕");
                            return;
                        }
                        Log.i(TAG, "选中字幕 lan=" + pick.lan + " " + pick.lanDoc
                                + " url=" + pick.subtitleUrl);
                        BilibiliApiHelper.getSubtitle(pick.subtitleUrl,
                                new BilibiliApiHelper.SubtitleCallback() {
                                    @Override
                                    public void onResult(String lrcText) {
                                        if (lrcText == null || lrcText.trim().isEmpty()) {
                                            Log.w(TAG, "字幕体为空 bvid=" + bvid);
                                            writeMarker(cache);
                                            callback.onError("字幕内容为空");
                                            return;
                                        }
                                        writeFile(cache, lrcText);
                                        Log.i(TAG, "字幕转歌词完成 bvid=" + bvid
                                                + " len=" + lrcText.length());
                                        callback.onResult(lrcText);
                                    }

                                    @Override
                                    public void onError(String message) {
                                        Log.e(TAG, "下载字幕失败: " + message);
                                        callback.onError("字幕下载失败");
                                    }
                                });
                    }

                    @Override
                    public void onError(String message) {
                        Log.e(TAG, "字幕列表失败: " + message);
                        callback.onError("字幕接口失败: " + message);
                    }
                });
    }

    /** 清掉某首歌的字幕缓存（调试 / 字幕更新后用）。 */
    public static void invalidate(Context context, Song song) {
        if (song == null || TextUtils.isEmpty(song.getBvid())) {
            return;
        }
        File f = cacheFile(context, song.getBvid(), song.getCid());
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    // ==================== 选字幕 ====================

    /**
     * 选字幕优先级：简中（zh-CN / zh-Hans / ai-zh）→ 其他中文 → 英文 → 第一条有 url 的。
     *
     * <p>B 站 AI 字幕的 lan 现在是 {@code ai-zh}，UP 主上传的常见 {@code zh-CN} / {@code zh-Hans}；
     * 顺序不对会出现「明明有中文却挑了英文」。</p>
     */
    private static BilibiliApiHelper.SubtitleInfo pickBest(
            List<BilibiliApiHelper.SubtitleInfo> subtitles) {
        if (subtitles == null || subtitles.isEmpty()) {
            return null;
        }
        BilibiliApiHelper.SubtitleInfo zhSimplified = null;
        BilibiliApiHelper.SubtitleInfo zhAny = null;
        BilibiliApiHelper.SubtitleInfo en = null;
        BilibiliApiHelper.SubtitleInfo first = null;
        for (BilibiliApiHelper.SubtitleInfo s : subtitles) {
            if (s == null || TextUtils.isEmpty(s.subtitleUrl)) {
                continue;
            }
            if (first == null) {
                first = s;
            }
            String lan = s.lan == null ? "" : s.lan.toLowerCase(Locale.US);
            if (zhSimplified == null && ("zh-cn".equals(lan) || "zh-hans".equals(lan)
                    || "ai-zh".equals(lan))) {
                zhSimplified = s;
            } else if (zhAny == null && lan.startsWith("zh")) {
                zhAny = s;
            } else if (en == null && lan.startsWith("en")) {
                en = s;
            }
        }
        if (zhSimplified != null) {
            return zhSimplified;
        }
        if (zhAny != null) {
            return zhAny;
        }
        if (en != null) {
            return en;
        }
        return first;
    }

    // ==================== 缓存 ====================

    private static File cacheFile(Context context, String bvid, long cid) {
        if (context == null) {
            return null;
        }
        File dir = new File(context.getCacheDir(), "bili_lyrics");
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        String name = bvid + "_" + cid + ".lrc";
        return new File(dir, name.replaceAll("[^A-Za-z0-9_.-]", "_"));
    }

    private static String readFile(File f) {
        if (f == null || !f.isFile() || f.length() == 0) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 256 * 1024)];
            int read = fis.read(buf);
            if (read <= 0) {
                return null;
            }
            return new String(buf, 0, read, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeFile(File f, String text) {
        if (f == null || text == null) {
            return;
        }
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(text.getBytes("UTF-8"));
        } catch (Exception e) {
            Log.w(TAG, "写字幕缓存失败: " + e.getMessage());
        }
    }

    private static void writeMarker(File f) {
        writeFile(f, EMPTY_PREFIX + System.currentTimeMillis());
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String cookie(Context context) {
        if (context == null) {
            return "";
        }
        SharedPreferences prefs = context.getSharedPreferences("music163_settings",
                Context.MODE_PRIVATE);
        String cookie = prefs.getString("bilibili_cookie", "");
        return cookie == null ? "" : cookie;
    }
}
