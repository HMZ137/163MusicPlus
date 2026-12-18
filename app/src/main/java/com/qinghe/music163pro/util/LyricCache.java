package com.qinghe.music163pro.util;

import android.content.Context;

import com.qinghe.music163pro.model.Song;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * 局部歌词缓存（2026-12-16）。
 *
 * <p>背景：在线歌曲的歌词每次打开歌词页都要联网拉；本地歌曲虽然有过「联网匹配」，
 * 但结果只在匹配过一次之后才存在于 {@link LocalLyricMatcher} 自己的缓存里。
 * 用户要求两个入口：歌词页右上角「缓存歌词」（已经显示出来的歌词，一键存起来）、
 * 本地音乐多选「匹配歌词并缓存」（批量先去匹配再存）。</p>
 *
 * <p>这里把歌词存到应用私有目录 {@code files/lyric_cache/}，按歌曲 id（优先）或
 * 本地路径做 key，内容含原文 / 翻译 / 音译 / 逐字 yrc。{@code MainActivity#loadLyricsForOverlay}
 * 会优先读它，因此缓存后断网也能直接显示。</p>
 */
public final class LyricCache {

    private static final String TAG = "LyricCache";
    private static final String CACHE_DIR = "lyric_cache";

    private LyricCache() {
    }

    /** 一条缓存到的歌词。 */
    public static final class Cached {
        public final String lrc;
        public final String tlyric;
        public final String romalrc;
        public final String yrc;

        Cached(String lrc, String tlyric, String romalrc, String yrc) {
            this.lrc = lrc == null ? "" : lrc;
            this.tlyric = tlyric == null ? "" : tlyric;
            this.romalrc = romalrc == null ? "" : romalrc;
            this.yrc = yrc == null ? "" : yrc;
        }
    }

    /**
     * 缓存 key：网易云曲目优先按 id（同一首歌换来源/路径也能命中）；
     * 本地曲目按绝对路径；都没有时退回「歌名|歌手」。
     */
    private static String keyOf(Song song) {
        if (song == null) {
            return "";
        }
        if (song.getId() > 0) {
            return "id:" + song.getId();
        }
        String url = song.getUrl();
        if (url != null && !url.isEmpty()) {
            return "path:" + url;
        }
        return "name:" + (song.getName() == null ? "" : song.getName())
                + "|" + (song.getArtist() == null ? "" : song.getArtist());
    }

    private static File fileFor(Context context, Song song) {
        if (context == null || song == null) {
            return null;
        }
        String key = keyOf(song);
        if (key.isEmpty()) {
            return null;
        }
        File dir = new File(context.getFilesDir(), CACHE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return new File(dir, md5(key) + ".json");
    }

    /**
     * 写入一条歌词缓存。{@code lrc} 为空（或没有时间轴）时不写，返回 false。
     */
    public static boolean save(Context context, Song song, String lrc, String tlyric,
                               String romalrc, String yrc) {
        if (context == null || song == null || lrc == null || lrc.trim().isEmpty()) {
            return false;
        }
        File file = fileFor(context, song);
        if (file == null) {
            return false;
        }
        try {
            JSONObject json = new JSONObject();
            json.put("ts", System.currentTimeMillis());
            json.put("name", song.getName() == null ? "" : song.getName());
            json.put("artist", song.getArtist() == null ? "" : song.getArtist());
            json.put("lrc", lrc);
            json.put("tlyric", tlyric == null ? "" : tlyric);
            json.put("romalrc", romalrc == null ? "" : romalrc);
            json.put("yrc", yrc == null ? "" : yrc);
            try (FileOutputStream fos = new FileOutputStream(file);
                 OutputStreamWriter writer = new OutputStreamWriter(fos, "UTF-8")) {
                writer.write(json.toString());
                writer.flush();
            }
            MusicLog.op(TAG, "缓存歌词", keyOf(song) + " → " + file.getName()
                    + "（lrc=" + lrc.length() + " t=" + (tlyric == null ? 0 : tlyric.length())
                    + " r=" + (romalrc == null ? 0 : romalrc.length())
                    + " yrc=" + (yrc == null ? 0 : yrc.length()) + "）");
            return true;
        } catch (Exception e) {
            MusicLog.w(TAG, "写歌词缓存失败: " + file.getName(), e);
            return false;
        }
    }

    /** 读一条歌词缓存；没有 / 损坏返回 null。 */
    public static Cached read(Context context, Song song) {
        try {
            File file = fileFor(context, song);
            if (file == null || !file.isFile()) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (FileInputStream fis = new FileInputStream(file);
                 InputStreamReader reader = new InputStreamReader(fis, "UTF-8")) {
                char[] buf = new char[2048];
                int len;
                while ((len = reader.read(buf)) != -1) {
                    sb.append(buf, 0, len);
                }
            }
            if (sb.length() == 0) {
                return null;
            }
            JSONObject json = new JSONObject(sb.toString());
            String lrc = json.optString("lrc", "");
            if (lrc.trim().isEmpty()) {
                return null;
            }
            MusicLog.d(TAG, "命中歌词缓存: " + keyOf(song));
            return new Cached(lrc, json.optString("tlyric", ""),
                    json.optString("romalrc", ""), json.optString("yrc", ""));
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean has(Context context, Song song) {
        return read(context, song) != null;
    }

    /** 清空全部歌词缓存（预留维护入口）。 */
    public static void clear(Context context) {
        if (context == null) {
            return;
        }
        File dir = new File(context.getFilesDir(), CACHE_DIR);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static String md5(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] bytes = md.digest(text.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
