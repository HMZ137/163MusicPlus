package com.qinghe.music163pro.util;

import android.content.Context;

import com.qinghe.music163pro.model.Song;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 歌单曲目本地缓存（方案 C，2026-12-10）。
 *
 * <p>大歌单（&gt;500 首）每次进页面都要重新走 3~5 个网络来回，白屏很久。
 * 这里把「歌单 id → 曲目精简列表」落到 cacheDir，进页面先用缓存瞬间铺满，
 * 网络回来后再 diff/覆盖，第二次开始基本没有等待。</p>
 *
 * <p>只存列表渲染需要的字段（id/曲名/曲师/专辑/封面/付费标记/专辑 id），
 * 1000 首约 120~180KB；写盘放在单线程低优先级队列里，不干扰播放和滚动。</p>
 *
 * <p>失效策略：TTL 6 小时；另外上层在拿到新的总曲目数后如果和缓存 trackCount 不一致，
 * 会直接用新数据覆盖（不能只靠 TTL，歌单一天内可能加歌）。</p>
 */
public final class PlaylistSongCache {

    private static final String TAG = "PlaylistSongCache";
    private static final String DIR_NAME = "playlist_songs";
    private static final int FORMAT_VERSION = 1;
    /** 缓存新鲜期：6 小时。超过这个时间上层会明确提示「缓存·正在刷新」。 */
    public static final long TTL_MS = 6L * 60L * 60L * 1000L;

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "playlist-song-cache");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private PlaylistSongCache() {
    }

    /** 一次读取的结果。 */
    public static final class Entry {
        public final long savedAt;
        public final int trackCount;
        public final List<Song> songs;

        Entry(long savedAt, int trackCount, List<Song> songs) {
            this.savedAt = savedAt;
            this.trackCount = trackCount;
            this.songs = songs;
        }

        public boolean isFresh() {
            return savedAt > 0 && System.currentTimeMillis() - savedAt < TTL_MS;
        }

        /** 缓存年龄（分钟），用于「缓存(23 分钟前)·正在刷新」这类提示。 */
        public long ageMinutes() {
            if (savedAt <= 0) {
                return -1;
            }
            return Math.max(0, (System.currentTimeMillis() - savedAt) / 60000L);
        }
    }

    /** 同步读（调用方在背景线程里用；解析 1000 首约 10~20ms）。 */
    public static Entry load(Context context, long playlistId) {
        if (context == null || playlistId <= 0) {
            return null;
        }
        File f = fileFor(context, playlistId);
        if (f == null || !f.exists() || f.length() <= 0) {
            return null;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 1 << 20));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            JSONObject json = new JSONObject(new String(bos.toByteArray(), UTF8));
            if (json.optInt("v", 0) != FORMAT_VERSION) {
                return null;
            }
            JSONArray arr = json.optJSONArray("s");
            if (arr == null) {
                return null;
            }
            List<Song> songs = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONArray row = arr.optJSONArray(i);
                if (row == null || row.length() < 5) {
                    continue;
                }
                Song s = new Song(row.optLong(0, 0), row.optString(1, ""),
                        row.optString(2, ""), row.optString(3, ""));
                String cover = row.optString(4, "");
                if (!cover.isEmpty()) {
                    s.setCoverUrl(cover);
                }
                s.setFee(row.optInt(5, 0));
                long albumId = row.optLong(6, 0);
                if (albumId > 0) {
                    s.setAlbumId(albumId);
                }
                songs.add(s);
            }
            return new Entry(json.optLong("ts", 0), json.optInt("n", songs.size()), songs);
        } catch (Exception e) {
            // 缓存坏了就当没有：删掉，下次写入会重建。
            MusicLog.w(TAG, "歌单缓存读取失败，已丢弃: " + playlistId, e);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            return null;
        } finally {
            closeQuietly(in);
        }
    }

    /** 异步写（同一歌单重复调用会排队覆盖，最后一次的内容胜出）。 */
    public static void saveAsync(final Context context, final long playlistId,
                                 final int trackCount, final List<Song> songs) {
        if (context == null || playlistId <= 0 || songs == null || songs.isEmpty()) {
            return;
        }
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        final List<Song> snapshot = new ArrayList<>(songs);
        IO.execute(() -> saveSync(app, playlistId, trackCount, snapshot));
    }

    private static void saveSync(Context context, long playlistId, int trackCount, List<Song> songs) {
        File f = fileFor(context, playlistId);
        if (f == null) {
            return;
        }
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            JSONArray arr = new JSONArray();
            for (Song s : songs) {
                if (s == null) {
                    continue;
                }
                JSONArray row = new JSONArray();
                row.put(s.getId());
                row.put(s.getName() == null ? "" : s.getName());
                row.put(s.getArtist() == null ? "" : s.getArtist());
                row.put(s.getAlbum() == null ? "" : s.getAlbum());
                row.put(s.getCoverUrl() == null ? "" : s.getCoverUrl());
                row.put(s.getFee());
                row.put(s.getAlbumId());
                arr.put(row);
            }
            JSONObject json = new JSONObject();
            json.put("v", FORMAT_VERSION);
            json.put("ts", System.currentTimeMillis());
            json.put("n", trackCount > 0 ? trackCount : songs.size());
            json.put("s", arr);

            byte[] bytes = json.toString().getBytes(UTF8);
            out = new FileOutputStream(tmp);
            out.write(bytes);
            out.flush();
            out.close();
            out = null;
            // 先写临时文件再改名：中途被杀不会留下半个 JSON
            if (!tmp.renameTo(f)) {
                // 某些机型 rename 会失败，退化成直接覆盖
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                FileOutputStream direct = new FileOutputStream(f);
                direct.write(bytes);
                direct.close();
            }
        } catch (Exception e) {
            MusicLog.w(TAG, "歌单缓存写入失败: " + playlistId, e);
        } finally {
            closeQuietly(out);
        }
    }

    /** 清掉某个歌单的缓存（歌单被取消收藏/删除时用）。 */
    public static void evictAsync(final Context context, final long playlistId) {
        if (context == null || playlistId <= 0) {
            return;
        }
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        IO.execute(() -> {
            File f = fileFor(app, playlistId);
            if (f != null && f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        });
    }

    private static File fileFor(Context context, long playlistId) {
        try {
            File dir = new File(context.getCacheDir(), DIR_NAME);
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            return new File(dir, playlistId + ".json");
        } catch (Exception e) {
            return null;
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (Exception ignored) {
        }
    }
}
