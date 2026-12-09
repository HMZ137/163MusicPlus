package com.qinghe.music163pro.util;

import android.content.Context;
import android.os.Environment;

import com.qinghe.music163pro.model.Song;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 每日推荐的本地历史（2026-12-07）。
 *
 * <p>每次成功加载当天日推后按日期存一份快照，用户可以从「每日推荐 · ☰ → 浏览历史日推」
 * 回看以前的推荐。网易没有公开的历史日推接口（官方是本地记录），所以完全本地实现：
 * 放在公共外部存储 {@code /sdcard/163Music/daily_history/}，与 Cookie 备份同目录树，
 * 卸载应用后仍在（符合项目持久化约定）。只存必要字段，单日约几 KB。</p>
 */
public final class DailyRecommendHistory {

    private static final String DIR_NAME = "163Music";
    private static final String SUB_DIR = "daily_history";
    /** 最多保留天数（2026-12-10 需求方：从 10 天提到 20 天）。 */
    private static final int MAX_DAYS = 20;
    private static final SimpleDateFormat DATE_FMT =
            new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);

    /** 「自动保存日推」开关所在的 SharedPreferences 与键名。 */
    public static final String PREF_NAME = "music163_settings";
    public static final String KEY_AUTO_SAVE = "auto_save_daily";

    /** 本次启动是否已经跑过自动保存（避免 onResume 反复触发）。 */
    private static volatile boolean autoSaveDoneThisLaunch = false;

    private DailyRecommendHistory() {
    }

    private static File dir() {
        return new File(new File(Environment.getExternalStorageDirectory(), DIR_NAME), SUB_DIR);
    }

    private static File fileFor(String date) {
        return new File(dir(), date + ".json");
    }

    /** 保存某一天的日推快照（同日覆盖）。返回是否成功。 */
    public static boolean save(String date, List<Song> songs) {
        if (date == null || songs == null) {
            return false;
        }
        File dir = dir();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return false;
        }
        FileOutputStream out = null;
        try {
            JSONArray arr = new JSONArray();
            for (Song s : songs) {
                JSONObject o = new JSONObject();
                o.put("id", s.getId());
                o.put("name", s.getName());
                o.put("artist", s.getArtist());
                o.put("album", s.getAlbum());
                o.put("coverUrl", s.getCoverUrl());
                o.put("fee", s.getFee());
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("date", date);
            root.put("songs", arr);
            out = new FileOutputStream(fileFor(date));
            out.write(root.toString().getBytes("UTF-8"));
            out.flush();
            pruneOld();
            return true;
        } catch (Exception e) {
            MusicLog.w("DailyRecommendHistory", "保存失败: " + e.getMessage());
            return false;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 读取某一天的日推；文件不存在或损坏返回空列表。 */
    public static List<Song> load(String date) {
        List<Song> result = new ArrayList<>();
        if (date == null) {
            return result;
        }
        File file = fileFor(date);
        if (!file.exists()) {
            return result;
        }
        FileInputStream in = null;
        try {
            byte[] buf = new byte[(int) file.length()];
            in = new FileInputStream(file);
            int n = in.read(buf);
            if (n <= 0) {
                return result;
            }
            JSONObject root = new JSONObject(new String(buf, 0, n, "UTF-8"));
            JSONArray arr = root.optJSONArray("songs");
            if (arr == null) {
                return result;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Song s = new Song();
                s.setId(o.optLong("id"));
                s.setName(o.optString("name"));
                s.setArtist(o.optString("artist"));
                s.setAlbum(o.optString("album"));
                s.setCoverUrl(o.optString("coverUrl"));
                s.setFee(o.optInt("fee"));
                result.add(s);
            }
        } catch (Exception e) {
            MusicLog.w("DailyRecommendHistory", "读取失败: " + e.getMessage());
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
        return result;
    }

    /** 已有历史的日期列表，按日期倒序（最近在前）。 */
    public static List<String> listDates() {
        List<String> dates = new ArrayList<>();
        File dir = dir();
        File[] files = dir.listFiles();
        if (files == null) {
            return dates;
        }
        for (File f : files) {
            String name = f.getName();
            if (name.endsWith(".json")) {
                dates.add(name.substring(0, name.length() - 5));
            }
        }
        Collections.sort(dates, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return b.compareTo(a); // 倒序
            }
        });
        return dates;
    }

    /** 今天的日期串（yyyy-MM-dd）。 */
    public static String today() {
        return DATE_FMT.format(new Date());
    }

    /** 某天是否已经有快照。 */
    public static boolean has(String date) {
        return date != null && fileFor(date).exists();
    }

    // ==================== 自动保存日推（2026-12-10） ====================

    /** 「自动保存日推」是否开启（默认关，不打扰也不偷跑流量）。 */
    public static boolean isAutoSaveEnabled(Context context) {
        if (context == null) {
            return false;
        }
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_SAVE, false);
    }

    public static void setAutoSaveEnabled(Context context, boolean enabled) {
        if (context == null) {
            return;
        }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_SAVE, enabled).apply();
    }

    /**
     * 每次启动时在后台拉一次今日推荐并落快照（开关打开时才做）。
     *
     * <p>几个刻意的取舍：</p>
     * <ul>
     *   <li>今天已经有快照就直接跳过 —— 省一次网络（也避免同一天重复写盘）；</li>
     *   <li>没登录（Cookie 里没有 MUSIC_U）就跳过，日推接口本来也需要登录态；</li>
     *   <li>整个方法立即返回，网络与解析都在后台线程里做，不影响启动速度；</li>
     *   <li>每次进程启动只跑一次（{@code autoSaveDoneThisLaunch}），旋转屏/回前台不重复发。</li>
     * </ul>
     */
    public static void autoSaveOnLaunchIfEnabled(final Context context) {
        if (context == null || autoSaveDoneThisLaunch || !isAutoSaveEnabled(context)) {
            return;
        }
        final String date = today();
        if (has(date)) {
            autoSaveDoneThisLaunch = true;
            return;     // 今天已经存过（可能是用户自己打开日推页时存的）
        }
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        final String cookie = com.qinghe.music163pro.player.MusicPlayerManager
                .getInstance().getCookie();
        if (cookie == null || !cookie.contains("MUSIC_U")) {
            // 这时可能只是 Cookie 还没加载完 —— 不置"本次已做"标记，下次调用再试
            return;
        }
        autoSaveDoneThisLaunch = true;
        MusicLog.i("DailyRecommendHistory", "自动保存日推：开始拉取 " + date);
        com.qinghe.music163pro.api.MusicApiHelper.getDailyRecommendSongs(cookie,
                new com.qinghe.music163pro.api.MusicApiHelper.SearchCallback() {
                    @Override
                    public void onResult(List<Song> result) {
                        if (result == null || result.isEmpty()) {
                            MusicLog.w("DailyRecommendHistory", "自动保存日推：接口返回空");
                            return;
                        }
                        boolean ok = save(date, result);
                        MusicLog.i("DailyRecommendHistory", "自动保存日推 "
                                + (ok ? "成功 " : "失败 ") + date + " 共 " + result.size() + " 首");
                    }

                    @Override
                    public void onError(String message) {
                        MusicLog.w("DailyRecommendHistory", "自动保存日推失败: " + message);
                    }
                });
    }

    /** 清理超过 MAX_DAYS 的旧文件。 */
    private static void pruneOld() {
        List<String> dates = listDates();
        for (int i = MAX_DAYS; i < dates.size(); i++) {
            File f = fileFor(dates.get(i));
            if (f.exists()) {
                f.delete();
            }
        }
    }
}
