package com.qinghe.music163pro.util;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地音乐歌曲信息缓存（需求 2026-11-21 任务 2 / 任务 5）。
 *
 * <p>除了曲目列表，还缓存**排好序的顺序 + 字母分组**——这两样都要跑拼音比较，
 * 每次进页重算是「点本地音乐卡几秒」的根因。缓存命中时直接填充，零排序开销。</p>
 */
public final class LocalMusicCache {

    private static final String FILE_NAME = "local_music_cache.json";

    /**
     * 排序 / 分组口径的版本号。口径一变（例：2026-12-15 的「标签由排序键派生」、
     * 「缓存里的曲目顺序必须与分组同源」），旧缓存里的顺序与分组就是错的 ——
     * 读到时把 sortMode 置为 -1，让页面触发一次后台重排，
     * 而不是拿旧分组去喂字母跳转（那正是「字母查找失效」的表现）。
     *
     * <p>2026-12-15 升到 3：之前的写入把**未排序**的 allSongs 和排序后算出的分组一起落盘
     * （顺序与分组对不上）。除了版本号，读时还会 {@link #groupsConsistent} 自检。</p>
     */
    private static final int SORT_ALGO = 3;

    private LocalMusicCache() {
    }

    /** 缓存快照。 */
    public static final class Snapshot {
        public final List<com.qinghe.music163pro.model.Song> songs = new ArrayList<>();
        public int sortMode = -1;
        public char[] letters = new char[0];
        public int[] starts = new int[0];
        public int[] counts = new int[0];

        public boolean hasGroups() {
            return letters.length > 0 && starts.length == letters.length
                    && counts.length == letters.length;
        }
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /** 读缓存；无缓存或损坏返回空快照。 */
    public static Snapshot read(Context context) {
        Snapshot out = new Snapshot();
        if (context == null) {
            return out;
        }
        File f = file(context);
        if (!f.exists() || f.length() == 0) {
            return out;
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int n = fis.read(buf);
            String raw = new String(buf, 0, Math.max(0, n), "UTF-8");
            JSONObject obj = new JSONObject(raw);
            out.sortMode = obj.optInt("sortAlgo", 0) == SORT_ALGO
                    ? obj.optInt("sortMode", -1) : -1;
            JSONArray arr = obj.optJSONArray("songs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    com.qinghe.music163pro.model.Song s = new com.qinghe.music163pro.model.Song(
                            o.optLong("id", 0),
                            o.optString("name", ""),
                            o.optString("artist", ""),
                            o.optString("album", ""));
                    s.setUrl(o.optString("url", ""));
                    s.setCoverUrl(o.optString("cover", ""));
                    out.songs.add(s);
                }
            }
            JSONArray lettersArr = obj.optJSONArray("letters");
            JSONArray startsArr = obj.optJSONArray("starts");
            JSONArray countsArr = obj.optJSONArray("counts");
            if (lettersArr != null && startsArr != null && countsArr != null
                    && lettersArr.length() == startsArr.length()
                    && lettersArr.length() == countsArr.length()) {
                int size = lettersArr.length();
                out.letters = new char[size];
                out.starts = new int[size];
                out.counts = new int[size];
                for (int i = 0; i < size; i++) {
                    String s = lettersArr.optString(i, "#");
                    out.letters[i] = s.isEmpty() ? '#' : s.charAt(0);
                    out.starts[i] = startsArr.optInt(i, 0);
                    out.counts[i] = countsArr.optInt(i, 0);
                }
                // 自检：分组必须与缓存里的曲目顺序对得上（首尾相接、下标不越界、
                // 每组首曲的标签确实等于该组字母、字母 A→Z 且 # 在最后、同字母只有一段）。
                // 对不上就把分组当没有、强制重排 —— 绝不拿脏分组去喂字母跳转。
                if (!groupsConsistent(out)) {
                    out.letters = new char[0];
                    out.starts = new int[0];
                    out.counts = new int[0];
                    out.sortMode = -1;
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 写缓存（含排序方式与字母分组）。 */
    public static void write(Context context, List<com.qinghe.music163pro.model.Song> songs,
                             int sortMode, List<Character> letters,
                             int[] starts, int[] counts) {
        if (context == null || songs == null || songs.isEmpty()) {
            return;
        }
        try {
            JSONArray arr = new JSONArray();
            for (com.qinghe.music163pro.model.Song s : songs) {
                JSONObject o = new JSONObject();
                o.put("id", s.getId());
                o.put("name", s.getName() == null ? "" : s.getName());
                o.put("artist", s.getArtist() == null ? "" : s.getArtist());
                o.put("album", s.getAlbum() == null ? "" : s.getAlbum());
                o.put("url", s.getUrl() == null ? "" : s.getUrl());
                o.put("cover", s.getCoverUrl() == null ? "" : s.getCoverUrl());
                arr.put(o);
            }
            JSONObject obj = new JSONObject();
            obj.put("sortMode", sortMode);
            obj.put("sortAlgo", SORT_ALGO);
            obj.put("savedAt", System.currentTimeMillis());
            obj.put("songs", arr);
            if (letters != null && starts != null && counts != null
                    && letters.size() == starts.length && letters.size() == counts.length) {
                JSONArray la = new JSONArray();
                JSONArray sa = new JSONArray();
                JSONArray ca = new JSONArray();
                for (int i = 0; i < letters.size(); i++) {
                    la.put(String.valueOf(letters.get(i)));
                    sa.put(starts[i]);
                    ca.put(counts[i]);
                }
                obj.put("letters", la);
                obj.put("starts", sa);
                obj.put("counts", ca);
            }
            FileOutputStream fos = new FileOutputStream(file(context));
            fos.write(obj.toString(1).getBytes("UTF-8"));
            fos.flush();
            fos.close();
        } catch (Throwable ignored) {
        }
    }

    /** 排序方式对应的字段（与分组口径一致：0 曲名 / 1 曲师 / 2 专辑）。 */
    private static String keyOf(com.qinghe.music163pro.model.Song song, int sortMode) {
        if (song == null) {
            return "";
        }
        switch (sortMode) {
            case 1:
                return song.getArtist() == null ? "" : song.getArtist();
            case 2:
                return song.getAlbum() == null ? "" : song.getAlbum();
            default:
                return song.getName() == null ? "" : song.getName();
        }
    }

    /**
     * 校验缓存里的字母分组是否与曲目顺序自洽。
     *
     * <p>字母跳转按「连续段」记首曲下标，所以要求：每段条数 &gt; 0、下标首尾相接且不越界；
     * 段标签必须是 A–Z 或 {@code #}，按 A→Z 递增且 {@code #} 只在最后；同一字母只允许一段；
     * 每段第一首的标签确实等于该段字母。任意一条不满足，这份分组就是脏的。</p>
     */
    private static boolean groupsConsistent(Snapshot snap) {
        int n = snap.songs.size();
        if (n == 0 || snap.letters.length == 0) {
            return false;
        }
        int expectStart = 0;
        char prev = 0;
        for (int i = 0; i < snap.letters.length; i++) {
            char c = snap.letters[i];
            int start = snap.starts[i];
            int count = snap.counts[i];
            if (count <= 0 || start != expectStart || start + count > n) {
                return false;
            }
            boolean other = c == ScriptSort.OTHER;
            boolean upper = c >= 'A' && c <= 'Z';
            if (!other && !upper) {
                return false;
            }
            if (i > 0) {
                if (other) {
                    return false;   // # 之后不能再有组
                }
                if (prev == ScriptSort.OTHER || c <= prev) {
                    return false;   // 严格递增，且 # 只会在最后
                }
            }
            char firstLabel = ScriptSort.labelCharOf(keyOf(snap.songs.get(start), snap.sortMode));
            if (firstLabel != c) {
                return false;
            }
            expectStart = start + count;
            prev = c;
        }
        return expectStart == n;
    }

    /** 手动失效（下次进页必须重新扫描）。 */
    public static void invalidate(Context context) {
        if (context == null) {
            return;
        }
        file(context).delete();
    }
}
