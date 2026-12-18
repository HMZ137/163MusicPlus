package com.qinghe.music163pro.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.qinghe.music163pro.api.MusicApiHelper;
import com.qinghe.music163pro.model.Song;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地歌曲的「联网匹配歌词」。
 *
 * <p>本地拷进来 / 从别处下的歌既没有网易云 id，也没有下载时存下的 lyrics.lrc，
 * 原来会直接落到「暂无歌词」。这里按「曲名 + 歌手」去网易云搜索，挑一条最像的，
 * 再取它的歌词（含翻译 / 音译）。</p>
 *
 * <p><b>宁可没有歌词，也不要贴错歌词</b>，所以匹配是「打分 + 阈值」的：</p>
 * <ul>
 *   <li>曲名归一化后（去大小写 / 标点 / 括号内容 / 「 / 曲师」后缀）完全相同 → 1.0</li>
 *   <li>互相包含 → 按长度比例给 0.6–0.95（能吃掉「01 起风了」这种编号前缀）</li>
 *   <li>否则用编辑距离算相似度</li>
 *   <li>歌手可信时占 22% 权重；歌手是目录名 / 未知这类噪音时干脆不参与打分</li>
 *   <li>综合低于 {@link #MIN_SCORE} 视为没匹配到</li>
 * </ul>
 *
 * <p>结果按「曲名|歌手」落在应用私有目录里长期缓存；没匹配到的记一条 7 天有效的空结果，
 * 避免每次播放同一首没歌词的歌都重新搜一遍。</p>
 */
public final class LocalLyricMatcher {

    private static final String TAG = "LocalLyricMatcher";
    private static final String PREFS_NAME = "music163_settings";
    private static final String KEY_ENABLED = "local_lyrics_online";
    private static final String CACHE_DIR = "local_lyrics";

    /** 综合分低于这个值就当没匹配到。0.70 约等于「曲名很像 + 歌手不太离谱」。 */
    private static final double MIN_SCORE = 0.70;
    /** 没匹配到时的空结果有效期。 */
    private static final long MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    /** 曲名太短（「01」「AC」这种）搜出来的东西基本是噪音。 */
    private static final int MIN_TITLE_LEN = 2;

    /** 明显是目录名 / 容器名的「歌手」，不该拿去参与匹配打分。 */
    private static final String[] ARTIST_NOISE = {
            "download", "downloads", "music", "musics", "audio", "songs", "song",
            "163music", "music163", "网易云音乐", "music163pro", "unknown", "未知",
            "various artists", "va", "mp3", "sdcard", "storage", "emulated", "sdcard0"
    };

    /** 版本说明词：出现在「名称 - X」的后半段时，X 是版本不是歌手（已归一化，无空格标点）。 */
    private static final String[] VERSION_WORDS = {
            "live", "remaster", "remastered", "remastering", "remix", "version",
            "acoustic", "instrumental", "inst", "karaoke", "demo", "cover", "ost",
            "bgm", "offvocal", "伴奏", "纯音乐", "钢琴版", "现场版", "翻自", "高清", "完整版"
    };

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.regex.Pattern TIME_TAG =
            java.util.regex.Pattern.compile("\\[\\d{1,3}:\\d{2}");

    private LocalLyricMatcher() {
    }

    /** 匹配结果。{@code lrc} 一定是带时间轴、可解析的歌词。 */
    public static final class Result {
        public final String lrc;
        public final String tlyric;
        public final String romalrc;
        /** 2026-12-16：网易逐字歌词（yrc），有就带上 —— 本地匹配的歌也能逐字。 */
        public final String yrc;
        public final long songId;
        public final String matchedName;
        public final String matchedArtist;
        public final boolean fromCache;

        Result(String lrc, String tlyric, String romalrc, String yrc, long songId,
               String matchedName, String matchedArtist, boolean fromCache) {
            this.lrc = lrc;
            this.tlyric = tlyric;
            this.romalrc = romalrc;
            this.yrc = yrc == null ? "" : yrc;
            this.songId = songId;
            this.matchedName = matchedName;
            this.matchedArtist = matchedArtist;
            this.fromCache = fromCache;
        }

        /** 匹配到的曲名与本地曲名归一化后不一致（对上的是同名不同版本，值得提示一句）。 */
        public boolean titleDiffers(String localTitle) {
            String a = normalize(localTitle);
            String b = normalize(matchedName);
            return !a.isEmpty() && !b.isEmpty() && !a.equals(b);
        }
    }

    public interface Callback {
        /** {@code result == null} 表示联网也没找到像样的匹配（不是网络失败）。 */
        void onResult(Result result);

        void onError(String message);
    }

    // ==================== 开关 ====================

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    // ==================== 入口 ====================

    /**
     * 为本地曲目联网找歌词。
     *
     * <p>调用方应先确认这首确实没有任何本地 .lrc（{@code MainActivity.loadLocalLrc} 已试过），
     * 否则会白白多走一次搜索。</p>
     */
    public static void load(final Context context, final Song song, final String cookie,
                            final Callback callback) {
        loadInternal(context, song, cookie, callback, false);
    }

    /**
     * 2026-12-16：多选「匹配歌词并缓存」用 —— 之前记过「没匹配到」的空缓存这次强制重搜；
     * 已经命中过歌词的仍然直接复用缓存，不重复打接口。
     */
    public static void loadFresh(final Context context, final Song song, final String cookie,
                                 final Callback callback) {
        loadInternal(context, song, cookie, callback, true);
    }

    private static void loadInternal(final Context context, final Song song, final String cookie,
                                     final Callback callback, final boolean ignoreMissCache) {
        if (context == null || song == null || callback == null) {
            return;
        }
        if (!isEnabled(context)) {
            MAIN.post(() -> callback.onResult(null));
            return;
        }
        final Guess guess = guess(song);
        if (guess.title.replaceAll("[^\\p{L}\\p{N}]", "").length() < MIN_TITLE_LEN) {
            MusicLog.d(TAG, "曲名太短，跳过联网匹配：" + guess.title);
            MAIN.post(() -> callback.onResult(null));
            return;
        }

        IO.execute(() -> {
            Cached cached = readCache(context, guess);
            if (cached != null) {
                if (cached.miss) {
                    if (!ignoreMissCache) {
                        MusicLog.d(TAG, "命中空缓存：" + guess.title);
                        MAIN.post(() -> callback.onResult(null));
                        return;
                    }
                } else {
                    MusicLog.d(TAG, "命中歌词缓存：" + guess.title + " → " + cached.result.matchedName);
                    MAIN.post(() -> callback.onResult(cached.result));
                    return;
                }
            }
            MAIN.post(() -> search(context, song, guess, cookie, callback));
        });
    }

    private static void search(final Context context, final Song song, final Guess guess,
                               final String cookie, final Callback callback) {
        final String keyword = guess.artist.isEmpty()
                ? guess.title : guess.title + " " + guess.artist;
        MusicLog.op(TAG, "联网匹配歌词", "keyword=" + keyword + " path=" + song.getUrl());

        MusicApiHelper.searchSongs(keyword, cookie, new MusicApiHelper.SearchCallback() {
            @Override
            public void onResult(List<Song> songs) {
                Scored best = pickBest(songs, guess.title, guess.artist);
                if (best == null && !guess.artist.isEmpty()) {
                    // 带着歌手搜不到（歌手标签写法奇怪），退一步只用曲名再搜一次
                    MusicLog.d(TAG, "带歌手未命中，改用曲名重搜：" + guess.title);
                    searchTitleOnly(context, song, guess, cookie, callback);
                    return;
                }
                if (best == null) {
                    saveMiss(context, guess);
                    callback.onResult(null);
                    return;
                }
                fetchLyrics(context, guess, cookie, best, callback);
            }

            @Override
            public void onError(String message) {
                MusicLog.w(TAG, "搜索失败: " + keyword + " → " + message);
                callback.onError("联网找歌词失败");
            }
        });
    }

    private static void searchTitleOnly(final Context context, final Song song, final Guess guess,
                                        final String cookie, final Callback callback) {
        MusicApiHelper.searchSongs(guess.title, cookie, new MusicApiHelper.SearchCallback() {
            @Override
            public void onResult(List<Song> songs) {
                Scored best = pickBest(songs, guess.title, "");
                if (best == null) {
                    saveMiss(context, guess);
                    callback.onResult(null);
                    return;
                }
                fetchLyrics(context, guess, cookie, best, callback);
            }

            @Override
            public void onError(String message) {
                MusicLog.w(TAG, "只用曲名搜索也失败: " + guess.title + " → " + message);
                callback.onError("联网找歌词失败");
            }
        });
    }

    private static void fetchLyrics(final Context context, final Guess guess, final String cookie,
                                    final Scored best, final Callback callback) {
        MusicApiHelper.getLyricsWithTranslation(best.song.getId(), cookie,
                new MusicApiHelper.LyricsFullCallback() {
                    @Override
                    public void onResult(String lrcText, String tlyricText, String romalrcText,
                                         String yrcText) {
                        if (lrcText == null || lrcText.trim().isEmpty()
                                || !TIME_TAG.matcher(lrcText).find()) {
                            // 网易云对部分歌只给纯文本（无时间轴），歌词页靠时间戳高亮，
                            // 贴上去就是一片空白，不如按「没匹配到」处理。
                            MusicLog.d(TAG, "匹配到的歌词没有时间轴，丢弃：" + best.song.getName());
                            saveMiss(context, guess);
                            callback.onResult(null);
                            return;
                        }
                        String tlyric = tlyricText == null ? "" : tlyricText;
                        String romalrc = romalrcText == null ? "" : romalrcText;
                        String yrc = yrcText == null ? "" : yrcText;
                        saveHit(context, guess, best.song.getId(), best.song.getName(),
                                best.song.getArtist(), lrcText, tlyric, romalrc, yrc);
                        MusicLog.op(TAG, "歌词匹配成功",
                                guess.title + " → " + best.song.getName()
                                        + "（score=" + String.format(Locale.ROOT, "%.2f", best.score) + "）");
                        callback.onResult(new Result(lrcText, tlyric, romalrc, yrc,
                                best.song.getId(), best.song.getName(),
                                best.song.getArtist(), false));
                    }

                    @Override
                    public void onError(String message) {
                        MusicLog.w(TAG, "取歌词失败: " + best.song.getName() + " → " + message);
                        callback.onError("联网找歌词失败");
                    }
                });
    }

    // ==================== 曲名 / 歌手推断 ====================

    private static final class Guess {
        final String title;
        final String artist;

        Guess(String title, String artist) {
            this.title = title;
            this.artist = artist;
        }
    }

    /**
     * 曲名与歌手，必要时回退到文件名重新推断。
     *
     * <p>{@link LocalMusicLoader#guessFromFileName} 是按**第一个**「 - 」切的，
     * 遇到「01 - 起风了 - 买辣椒也用券.mp3」会把「01」当曲名、把「起风了 - 买辣椒也用券」
     * 当歌手。这种情况（曲名是纯编号 / 歌手里还带「 - 」）拿文件名重推一次，
     * 否则搜出来的结果和歌完全不沾边。</p>
     */
    private static Guess guess(Song song) {
        String rawName = song.getName() == null ? "" : song.getName().trim();
        String title = cleanTitle(rawName);
        String artist = usableArtist(song.getArtist(), title);

        // ① 曲名是纯编号 / 歌手里还带「 - 」→ 拿文件名重推（见上方说明）
        boolean numericTitle = normalize(title).matches("\\d{1,4}");
        if (numericTitle || artist.contains(" - ")) {
            String base = fileNameStem(song.getUrl());
            if (base != null && !base.isEmpty()) {
                if (numericTitle) {
                    base = base.replaceFirst("^\\s*\\d{1,3}\\s*[-._]\\s*", "");
                }
                int sep = base.indexOf(" - ");
                String t = sep > 0 ? base.substring(0, sep).trim() : base.trim();
                String a = sep > 0 ? base.substring(sep + 3).trim() : "";
                String newTitle = cleanTitle(t);
                // 重推不出来更干净的曲名就别动
                if (!newTitle.isEmpty() && !normalize(newTitle).matches("\\d{1,4}")) {
                    title = newTitle;
                    artist = usableArtist(a, newTitle);
                }
            }
        }

        // ② 标题里还带着曲师（ID3 缺 artist 时很常见）→ 拆出来当歌手，搜索准确度差很多
        if (artist.isEmpty()) {
            Split split = splitTitle(rawName, title);
            if (split != null) {
                title = split.title;
                artist = usableArtist(split.artist, title);
            }
        }
        return new Guess(title, artist);
    }

    /** 从标题里拆出来的「曲名 / 曲师」。 */
    private static final class Split {
        final String title;
        final String artist;

        Split(String title, String artist) {
            this.title = title;
            this.artist = artist;
        }
    }

    /**
     * 把「名称 - 曲师」/「名称 / 曲师」拆成曲名 + 曲师。
     *
     * <p>项目里两种写法都真实存在：下载整理后的文件名是「曲名 - 曲师」，
     * 而歌名展示约定是「曲名 / 曲师」（见设置里的「去曲师」开关）。
     * 只取**看起来像歌手**的后半段（不是版本词、不是数字、长度合理），
     * 免得把「Bohemian Rhapsody - Remastered」的 Remastered 当歌手。</p>
     */
    private static Split splitTitle(String rawName, String currentTitle) {
        if (isEmptyText(rawName)) {
            return null;
        }
        // 「名称 / 曲师」
        int slash = rawName.lastIndexOf(" / ");
        if (slash > 0) {
            String cand = rawName.substring(slash + 3).trim();
            String head = rawName.substring(0, slash).trim();
            if (!head.isEmpty() && looksLikeArtist(cand)) {
                return new Split(head, cand);
            }
        }
        // 「名称 - 曲师」：取第一个分隔，与下载命名规则一致
        String base = isEmptyText(currentTitle) ? rawName : currentTitle;
        int dash = base.indexOf(" - ");
        if (dash > 0) {
            String head = base.substring(0, dash).trim();
            String cand = base.substring(dash + 3).trim();
            if (!head.isEmpty() && looksLikeArtist(cand)) {
                return new Split(head, cand);
            }
        }
        return null;
    }

    /** 只有版本词 / 数字 / 太短太长的后半段，都别当歌手。 */
    private static boolean looksLikeArtist(String raw) {
        if (isEmptyText(raw) || raw.length() > 40 || raw.contains(".")) {
            return false;
        }
        // 「01 - 起风了 - 买辣椒也用券」这种多段式交给文件名重推，别在这里拆歪
        if (raw.contains(" - ")) {
            return false;
        }
        String norm = normalize(raw);
        if (norm.length() < 2 || norm.matches("\\d+")) {
            return false;
        }
        for (String noise : ARTIST_NOISE) {
            if (norm.equals(normalize(noise))) {
                return false;
            }
        }
        for (String versionWord : VERSION_WORDS) {
            if (norm.contains(versionWord) && norm.length() <= versionWord.length() + 4) {
                return false;
            }
        }
        return true;
    }

    private static String fileNameStem(String url) {
        if (isEmptyText(url)) {
            return null;
        }
        try {
            String name = new File(url).getName();
            int dot = name.lastIndexOf('.');
            return dot > 0 ? name.substring(0, dot) : name;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isEmptyText(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** 去掉「 / 曲师」这类展示后缀，得到干净的曲名。 */
    private static String cleanTitle(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim();
        int slash = t.indexOf(" / ");
        if (slash > 0) {
            t = t.substring(0, slash).trim();
        }
        return t;
    }

    /**
     * 歌手是否值得参与打分。目录名兜底出来的「Download」「Music」这类会让
     * 好匹配直接掉到阈值以下，所以宁可不用。
     */
    private static String usableArtist(String raw, String title) {
        String artist = Song.sanitize(raw);
        if (artist.isEmpty()) {
            return "";
        }
        String norm = normalize(artist);
        if (norm.length() < 2 || norm.equals(normalize(title))) {
            return "";
        }
        for (String noise : ARTIST_NOISE) {
            if (norm.equals(normalize(noise))) {
                return "";
            }
        }
        // 「A/B」「A、B」这类多歌手：搜索时只取第一个，避免拼出一长串搜不到
        int cut = indexOfAny(artist, "/", "、", "&", ",", "，", ";", "；");
        if (cut > 0) {
            artist = artist.substring(0, cut).trim();
            if (artist.isEmpty()) {
                return "";
            }
        }
        return artist;
    }

    private static int indexOfAny(String s, String... marks) {
        int best = -1;
        for (String m : marks) {
            int i = s.indexOf(m);
            if (i > 0 && (best < 0 || i < best)) {
                best = i;
            }
        }
        return best;
    }

    // ==================== 打分 ====================

    private static final class Scored {
        final Song song;
        final double score;

        Scored(Song song, double score) {
            this.song = song;
            this.score = score;
        }
    }

    private static Scored pickBest(List<Song> songs, String title, String artist) {
        if (songs == null || songs.isEmpty()) {
            return null;
        }
        Scored best = null;
        boolean artistKnown = artist != null && !artist.isEmpty();
        for (int i = 0; i < songs.size() && i < 20; i++) {
            Song candidate = songs.get(i);
            if (candidate == null || candidate.getId() <= 0) {
                continue;
            }
            double titleSim = similarity(title, candidate.getName());
            double score;
            if (artistKnown) {
                double artistSim = similarity(artist, candidate.getArtist());
                score = titleSim * 0.78 + artistSim * 0.22;
            } else {
                score = titleSim;
            }
            // 搜索结果本身有序，同分时让靠前的略占优
            score -= i * 0.001;
            if (best == null || score > best.score) {
                best = new Scored(candidate, score);
            }
        }
        if (best != null && best.score < MIN_SCORE) {
            MusicLog.d(TAG, "最佳候选分数不足：" + best.song.getName()
                    + " / " + best.song.getArtist()
                    + " score=" + String.format(Locale.ROOT, "%.2f", best.score));
            return null;
        }
        return best;
    }

    /** 归一化后的相似度（0–1）。 */
    private static double similarity(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        if (x.equals(y)) {
            return 1.0;
        }
        int min = Math.min(x.length(), y.length());
        int max = Math.max(x.length(), y.length());
        if (x.contains(y) || y.contains(x)) {
            // 「01 起风了」vs「起风了」这类包含关系：短的一方占比越高越可信
            return 0.6 + 0.35 * ((double) min / max);
        }
        double ratio = 1.0 - (double) levenshtein(x, y) / max;
        return Math.max(0, ratio) * 0.9;
    }

    /**
     * 归一化：小写 → 去括号内容 → 去「 / 曲师」后缀 → 只留字母和数字。
     *
     * <p>中日韩字符在 {@link Character#isLetterOrDigit} 里算字母，所以不会被删。</p>
     */
    static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.toLowerCase(Locale.ROOT);
        t = t.replaceAll("[\\(\\[（【].*?[\\)\\]）】]", " ");
        int slash = t.indexOf(" / ");
        if (slash > 0) {
            t = t.substring(0, slash);
        }
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[b.length()];
    }

    // ==================== 缓存 ====================

    private static final class Cached {
        final boolean miss;
        final Result result;

        Cached(boolean miss, Result result) {
            this.miss = miss;
            this.result = result;
        }
    }

    private static File cacheFile(Context context, Guess guess) {
        File dir = new File(context.getFilesDir(), CACHE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        String key = normalize(guess.title) + "|" + normalize(guess.artist);
        return new File(dir, md5(key) + ".json");
    }

    private static Cached readCache(Context context, Guess guess) {
        File file = cacheFile(context, guess);
        if (file == null || !file.isFile()) {
            return null;
        }
        String text = readText(file);
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            JSONObject json = new JSONObject(text);
            long ts = json.optLong("ts", 0);
            if (json.optBoolean("miss", false)) {
                if (System.currentTimeMillis() - ts < MISS_TTL_MS) {
                    return new Cached(true, null);
                }
                return null;
            }
            String lrc = json.optString("lrc", "");
            if (lrc.isEmpty()) {
                return null;
            }
            return new Cached(false, new Result(lrc,
                    json.optString("tlyric", ""), json.optString("romalrc", ""),
                    json.optString("yrc", ""), json.optLong("songId", 0),
                    json.optString("matchedName", ""),
                    json.optString("matchedArtist", ""), true));
        } catch (Exception e) {
            return null;
        }
    }

    private static void saveHit(Context context, Guess guess, long songId, String matchedName,
                                String matchedArtist, String lrc, String tlyric, String romalrc,
                                String yrc) {
        try {
            JSONObject json = new JSONObject();
            json.put("ts", System.currentTimeMillis());
            json.put("songId", songId);
            json.put("matchedName", matchedName == null ? "" : matchedName);
            json.put("matchedArtist", matchedArtist == null ? "" : matchedArtist);
            json.put("lrc", lrc);
            json.put("tlyric", tlyric == null ? "" : tlyric);
            json.put("romalrc", romalrc == null ? "" : romalrc);
            json.put("yrc", yrc == null ? "" : yrc);
            writeText(cacheFile(context, guess), json.toString());
        } catch (Exception e) {
            MusicLog.w(TAG, "写歌词缓存失败", e);
        }
    }

    private static void saveMiss(Context context, Guess guess) {
        try {
            JSONObject json = new JSONObject();
            json.put("ts", System.currentTimeMillis());
            json.put("miss", true);
            writeText(cacheFile(context, guess), json.toString());
        } catch (Exception e) {
            MusicLog.w(TAG, "写空结果缓存失败", e);
        }
    }

    /** 清掉所有联网匹配来的歌词（维护入口）。 */
    public static void clearCache(Context context) {
        File dir = new File(context.getFilesDir(), CACHE_DIR);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static String readText(File file) {
        try (FileInputStream fis = new FileInputStream(file);
             InputStreamReader reader = new InputStreamReader(fis, "UTF-8")) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[2048];
            int len;
            while ((len = reader.read(buf)) != -1) {
                sb.append(buf, 0, len);
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeText(File file, String text) {
        if (file == null) {
            return;
        }
        try (FileOutputStream fos = new FileOutputStream(file);
             OutputStreamWriter writer = new OutputStreamWriter(fos, "UTF-8")) {
            writer.write(text);
        } catch (Exception e) {
            MusicLog.w(TAG, "写文件失败: " + file.getName(), e);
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
