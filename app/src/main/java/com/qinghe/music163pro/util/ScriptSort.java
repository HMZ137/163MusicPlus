package com.qinghe.music163pro.util;

import java.text.Collator;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地 / 下载 / 歌单列表的**统一排序与字母分组口径**。
 *
 * <p>用户拍板的规则（2026-12-12）：</p>
 * <ul>
 *   <li>默认「转写假名与西里尔」<b>开</b>：假名按罗马字、西里尔按音近拉丁参与混排，
 *       于是 {@code Kiss / Кино / カタオモイ / 卡} 落在同一个 K 区，按字母串交错；</li>
 *   <li>关掉转写：假名 / 西里尔不再折算，统一归 {@code #} 组并排在表尾；</li>
 *   <li>汉字按拼音排（例：{@code 雪降 → "xue3 jiang4"}），同名再比声调、再比原字；</li>
 *   <li>数字 / 符号开头的曲目归 {@code #}，固定表尾。</li>
 * </ul>
 *
 * <p><b>核心不变量（2026-12-15 修）</b>：字母索引（{@link LetterGroups}）按「连续段」记录首曲下标，
 * 所以**同一个标签的条目必须在列表里连续**。此前排序键（拼音 / 罗马字）与分组标签（GB2312 区位首字母）
 * 是两条独立计算路径，遇到下列情况就会分叉：</p>
 * <ol>
 *   <li>多音字：「长」GB2312 归 C，拼音表取 {@code zhang3} 排到 Z；</li>
 *   <li>拼音表缺字（繁体 / 日文汉字 / 生僻字，如「飢」「縛」「馬」）：排序键退化成原字，
 *       却仍按 GB2312 首字母归进 E / J 组，条目被扔到表尾；</li>
 *   <li>文件名开头的 BOM（U+FEFF）/ 不换行空格（U+00A0）：被当成「符号」，整首掉进 {@code #}。</li>
 * </ol>
 * <p>分叉后同字母的条目被打散，而跳转只记「第一次出现的位置」，点 K 只能看到半截 —— 即用户报的
 * 「字母查找失效」。现在**标签一律由排序键的首字符派生**（{@link #labelCharOf}），
 * 且 {@link #TEXT_ORDER} 先按标签分区再比键，连续性由构造保证，不再依赖两条路径碰巧一致。</p>
 */
public final class ScriptSort {

    public static final int SCRIPT_LATIN = 0;
    public static final int SCRIPT_HAN = 1;
    public static final int SCRIPT_KANA = 2;
    public static final int SCRIPT_CYRILLIC = 3;
    public static final int SCRIPT_OTHER = 4;

    /** 归不进 A–Z 的组（数字、符号、缺拼音的字等）。 */
    public static final char OTHER = PinyinUtils.OTHER;

    /**
     * 假名 / 西里尔是否转写（「设置 → 字母跳转 → 转写假名与西里尔字母」，默认开）。
     * 由 {@link LetterJumpPrefs#init} 在进程启动时灌入，开关切换时同步更新。
     */
    private static volatile boolean TRANSLIT_SCRIPTS = true;

    public static void setTranslitScripts(boolean on) {
        TRANSLIT_SCRIPTS = on;
    }

    public static boolean isTranslitScripts() {
        return TRANSLIT_SCRIPTS;
    }

    /**
     * 排序键缓存：一次排序会对同一首歌反复取键（n log n 次比较），
     * 而键是逐字转写 + 拼音查表，2~3k 首不缓存会明显掉帧。键与转写开关无关（开关只影响分组），
     * 所以开关切换不需要清缓存。
     */
    private static final Map<String, String> KEY_CACHE = new ConcurrentHashMap<>();
    private static final int KEY_CACHE_LIMIT = 4096;

    /** Collator 有内部比较状态，非线程安全：后台排序线程与主线程会同时用到。 */
    private static final ThreadLocal<Collator> LATIN =
            ThreadLocal.withInitial(() -> Collator.getInstance(Locale.ENGLISH));
    private static final ThreadLocal<Collator> RAW =
            ThreadLocal.withInitial(() -> Collator.getInstance(Locale.ROOT));

    /** 五十音顺：清音 → 浊音/半浊音 → 拗音/促音/长音符。 */
    private static final String GOJUON = "あいうゔえお"
            + "かがきぎくぐけげこご"
            + "さざしじすずせぜそぞ"
            + "ただちぢつづてでとど"
            + "なにぬねの"
            + "はばぱひびぴふぶぷへべぺほぼぽ"
            + "まみむめも"
            + "やゆよ"
            + "らりるれろ"
            + "わをん"
            + "ぁぃぅぇぉゃゅょっゎーゐゑ";

    private static final String CYRILLIC_ORDER = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";

    private static final Map<Character, Integer> KANA_RANK = new HashMap<>();
    private static final Map<Character, Integer> CYRILLIC_RANK = new HashMap<>();
    /** 假名 → 所属「行」的头一个假名（が 归 か 行），保留给索引分组的口径参考。 */
    private static final Map<Character, Character> KANA_ROW_HEAD = new HashMap<>();

    static {
        for (int i = 0; i < GOJUON.length(); i++) {
            KANA_RANK.put(GOJUON.charAt(i), i);
        }
        for (int i = 0; i < CYRILLIC_ORDER.length(); i++) {
            CYRILLIC_RANK.put(CYRILLIC_ORDER.charAt(i), i);
        }
        fillRow("あいうえおぁぃぅぇぉ", 'あ');
        fillRow("かがきぎくぐけげこご", 'か');
        fillRow("さざしじすずせぜそぞ", 'さ');
        fillRow("ただちぢつづてでとどっ", 'た');
        fillRow("なにぬねの", 'な');
        fillRow("はばぱひびぴふぶぷへべぺほぼぽ", 'は');
        fillRow("まみむめも", 'ま');
        fillRow("やゆよゃゅょ", 'や');
        fillRow("らりるれろ", 'ら');
        fillRow("わをゎゐゑ", 'わ');
        KANA_ROW_HEAD.put('ん', 'ん');
        KANA_ROW_HEAD.put('ゔ', 'う');
        KANA_ROW_HEAD.put('ー', 'ー');
    }

    private static void fillRow(String kana, char head) {
        for (int i = 0; i < kana.length(); i++) {
            KANA_ROW_HEAD.put(kana.charAt(i), head);
        }
    }

    private ScriptSort() {
    }

    // ==================== 文字判定 ====================

    /**
     * 该跳过、不参与判定的字符：空白之外还有不换行空格 / BOM / 全角空格。
     *
     * <p>曲名常从文件名或网页标题来，开头带 {@code U+FEFF}、词间用 {@code U+00A0}。
     * 若不跳过，{@code "\uFEFFЯ хотел…"} 会被判成「符号开头」整首掉进 {@code #}；
     * 汉字键也会在首字前多出一个分隔符，破坏「标签 = 键首字符」。</p>
     */
    private static boolean isSkip(char c) {
        return Character.isWhitespace(c) || c == '\u00A0' || c == '\uFEFF' || c == '\u3000';
    }

    /** 文本首字符（跳过空白 / BOM）所属的文字；空串返回 {@link #SCRIPT_OTHER}。 */
    public static int scriptOf(String text) {
        if (text == null) {
            return SCRIPT_OTHER;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isSkip(c)) {
                continue;
            }
            if (isLatin(c)) return SCRIPT_LATIN;
            if (isHan(c)) return SCRIPT_HAN;
            if (isKana(c)) return SCRIPT_KANA;
            if (isCyrillic(c)) return SCRIPT_CYRILLIC;
            // 数字 / 符号开头：按用户口径直接归 # 段
            return SCRIPT_OTHER;
        }
        return SCRIPT_OTHER;
    }

    public static boolean isLatin(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    public static boolean isHan(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }

    public static boolean isKana(char c) {
        return (c >= 0x3040 && c <= 0x309F) || (c >= 0x30A0 && c <= 0x30FF);
    }

    public static boolean isCyrillic(char c) {
        return c >= 0x0400 && c <= 0x04FF;
    }

    // ==================== 排序 ====================

    /**
     * 统一比较器：**先按字母标签分区（A→Z，{@code #} 最后），同区内再比排序键，最后比原串**。
     *
     * <p>先分区是为了保证「同标签连续」这个字母索引依赖的不变量：只要标签相同就必然相邻，
     * 不受多音字、拼音表缺字、大小写、前导符号影响。区内比键则实现用户要的「混排」——
     * 拉丁 / 西里尔 / 假名 / 汉字在同一个字母里按各自转写后的字母串交错。</p>
     */
    public static final Comparator<String> TEXT_ORDER = (left, right) -> {
        String l = left == null ? "" : left;
        String r = right == null ? "" : right;
        char ll = labelCharOf(l);
        char rl = labelCharOf(r);
        if (ll != rl) {
            // '#' 的码点小于 'A'，必须显式压到表尾
            if (ll == OTHER) return 1;
            if (rl == OTHER) return -1;
            return Character.compare(ll, rl);
        }
        if (ll == OTHER) {
            // # 段没有字母表可用：按原串排，只要稳定即可
            return RAW.get().compare(l, r);
        }
        String lk = sortKeyOf(l);
        String rk = sortKeyOf(r);
        int byKey = LATIN.get().compare(lk, rk);
        if (byKey != 0) {
            return byKey;
        }
        // 同键：汉字再比声调（"xue3" < "xue4"），其余按原串兜底
        if (scriptOf(l) == SCRIPT_HAN && scriptOf(r) == SCRIPT_HAN) {
            int byTone = digits(toneKey(l)).compareTo(digits(toneKey(r)));
            if (byTone != 0) {
                return byTone;
            }
        }
        return RAW.get().compare(l, r);
    };

    /** 排序用的字母串（带缓存，见 {@link #KEY_CACHE}）。 */
    public static String sortKeyOf(String text) {
        if (text == null) {
            return "";
        }
        String hit = KEY_CACHE.get(text);
        if (hit != null) {
            return hit;
        }
        String key = computeSortKey(text);
        if (KEY_CACHE.size() >= KEY_CACHE_LIMIT) {
            KEY_CACHE.clear();
        }
        KEY_CACHE.put(text, key);
        return key;
    }

    private static String computeSortKey(String text) {
        switch (scriptOf(text)) {
            case SCRIPT_HAN:
                return hanPinyinKey(text);
            case SCRIPT_CYRILLIC:
                // 西里尔折算成拉丁再比较 —— 这样 К 与拉丁 K、假名 カ 会挨在一起
                return cyrillicToLatinKey(text);
            case SCRIPT_KANA:
                return kanaRomajiKey(text);
            case SCRIPT_LATIN:
                return takeLetters(text);
            default:
                return text == null ? "" : text;   // 数字 / 符号：保留原串
        }
    }

    /** 西里尔整串折算成对应拉丁字母（К→k、Ш→sh、Я→ya），与假名 / 拉丁同长度口径比较。 */
    private static String cyrillicToLatinKey(String text) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isSkip(c)) {
                continue;
            }
            if (!isCyrillic(c)) {
                break;
            }
            sb.append(ScriptTranslit.toLatin(String.valueOf(c)));
        }
        return sb.toString();
    }

    /** 拉丁：整串小写字母（遇非拉丁字符停），保证与假名 / 西里尔的键长度同口径。 */
    private static String takeLetters(String text) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isSkip(c)) {
                continue;
            }
            if (!isLatin(c)) {
                break;
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /**
     * 假名：整串罗马字（促音符不占一个音）。
     *
     * <p>2026-12-14 修：这里原先只取前两个假名，而拉丁键固定取 2 个字母、假名键却是 2~5 个，
     * 长度不齐 ⇒ {@code "ka"} 恒小于 {@code "kaga"}，同字母内假名全被推到尾部聚成一片。
     * 现在一律整串比较。</p>
     */
    private static String kanaRomajiKey(String text) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isSkip(c) || c == 'っ' || c == 'ッ') {
                continue;
            }
            if (!isKana(c)) {
                break;
            }
            sb.append(ScriptTranslit.toLatin(String.valueOf(c)));
        }
        return sb.toString();
    }

    /**
     * 汉字：取前两个汉字的完整拼音（带声调数字），空格分隔。
     *
     * <p>拼音表缺字（繁体 / 日文汉字 / 生僻字）时退化成「GB2312 首字母 + 原字」——
     * 这样键的首字符仍是拉丁字母，标签与排序一致，不会出现「标签是 E、键却是汉字」
     * 导致条目被扔到表尾（用户报的字母查找失效）。首字母也给不出时保留原字，归 {@code #}。</p>
     */
    private static String hanPinyinKey(String text) {
        StringBuilder sb = new StringBuilder();
        int taken = 0;
        for (int i = 0; i < text.length() && taken < 2; i++) {
            char c = text.charAt(i);
            if (isSkip(c) || !isHan(c)) {
                continue;
            }
            String py = PinyinTable.pinyinOf(c);
            if (sb.length() > 0) {
                sb.append(' ');
            }
            if (py != null) {
                sb.append(py);
            } else {
                char initial = PinyinUtils.initialOf(c);
                if (initial != OTHER) {
                    sb.append(Character.toLowerCase(initial));
                }
                sb.append(c);
            }
            taken++;
        }
        return sb.length() > 0 ? sb.toString() : (text == null ? "" : text);
    }

    /** 汉字：整段拼音串（用于声调比较）。 */
    private static String toneKey(String text) {
        return PinyinTable.pinyinOf(text);
    }

    /** 取字符串里的数字序列，用于声调比较（{@code "xue3 jiang4" → "34"}）。 */
    private static String digits(String text) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ==================== 字母索引：分组 ====================

    /**
     * 分组标签字符（A–Z 或 {@code #}）——**唯一来源，排序与索引共用**。
     *
     * <p>取排序键的第一个有效字符：是拉丁字母就用它的大写，否则归 {@code #}。
     * 因为 {@link #TEXT_ORDER} 也按同一个标签先分区，所以「同标签连续」是构造保证的。</p>
     */
    public static char labelCharOf(String text) {
        int script = scriptOf(text);
        if (script == SCRIPT_OTHER) {
            return OTHER;
        }
        // 关掉转写时假名 / 西里尔不折算，统一归 #
        if (!TRANSLIT_SCRIPTS && (script == SCRIPT_KANA || script == SCRIPT_CYRILLIC)) {
            return OTHER;
        }
        String key = sortKeyOf(text);
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c >= 'a' && c <= 'z') {
                return (char) (c - 'a' + 'A');
            }
            if (c >= 'A' && c <= 'Z') {
                return c;
            }
            if (isSkip(c)) {
                continue;
            }
            // 键的首个有效字符不是拉丁（缺拼音的汉字、符号…）→ 归 #
            return OTHER;
        }
        return OTHER;
    }

    /** 分组键（= 显示标签），供歌曲列表 / 索引页共用。 */
    public static String groupKey(String text) {
        return groupLabel(text);
    }

    /** 分组的显示文字：A–Z 或 {@code #}。 */
    public static String groupLabel(String text) {
        char label = labelCharOf(text);
        return label == OTHER ? "#" : String.valueOf(label);
    }

    /** 段的名称，用于索引页的分区标题。 */
    public static String scriptName(int script) {
        switch (script) {
            case SCRIPT_LATIN:
                return "拉丁";
            case SCRIPT_HAN:
                return "汉字";
            case SCRIPT_KANA:
                return "假名";
            case SCRIPT_CYRILLIC:
                return "西里尔";
            default:
                return "其它";
        }
    }
}
