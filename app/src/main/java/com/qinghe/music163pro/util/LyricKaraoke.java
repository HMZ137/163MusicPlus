package com.qinghe.music163pro.util;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.UpdateAppearance;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 逐字歌词（卡拉 OK 式推进）：把一行歌词切成「绘制单元」，每个单元有自己的起止时间，
 * 当前进度落在哪个单元，那个单元就按比例从「未唱」渐变到「已唱」。
 *
 * <p><b>切分粒度（需求 2026-12-13）：中文逐字、英文整词。</b>
 * 一条正则同时满足：{@code [A-Za-z0-9'’]+} 先吃掉整段英文（{@code don't} 算一个词），
 * {@code \\s+} 吃空白，剩下的 {@code [^\\s]} 一个字符一组 —— 中文就是一个字一组。
 * 空白不单独占时间（附着到相邻单元上），否则字与字之间会出现「时间空洞」。</p>
 *
 * <p><b>为什么不用 Spannable 的 ForegroundColorSpan：</b>它只能整段一个颜色，没法表达
 * 「这个字唱到 37%」的中间态。这里用 {@link CharacterStyle}，{@code updateDrawState} 每次
 * 绘制时按当前进度算颜色 —— <b>span 只在换行时建一次</b>，推进时只改静态进度再
 * {@code invalidate()}，不重建 Spannable、不触发重排，手表上这点开销可以忽略。</p>
 *
 * <p><b>颜色语义沿用既有歌词体系：</b>未唱 40% 透明度的歌词基色（与其它行一致），
 * 已唱满不透明；基色由 {@link LyricsTint} 按背景明暗决定，亮背景下自动变成「浅灰 → 深黑」，
 * 这里不写死白色。</p>
 */
public final class LyricKaraoke {

    /**
     * 推进节拍（ms）。
     *
     * <p>80ms ≈ 12.5fps：中文一个字通常 200~400ms，中间能画到 3~5 个过渡帧，肉眼是平滑的；
     * 再快就只是多画几帧给手表加热。整行唱完后 tick 会自己停，间奏期间完全不跑。</p>
     */
    public static final long STEP_MS = 80L;

    /**
     * 未唱部分的透明度。
     *
     * <p>2026-12-13 实测：用和其它行一样的 0xB3 时，与「已唱」只差 12% 不透明度，
     * 手表小屏上几乎看不出逐字分界（帧间平均亮度只涨 1.6/255）。先降到 0x99，
     * 按需求又压到 <b>0x8C</b>：层次变成「普通行 0xA6 &gt; 当前行未唱 0x8C &lt; 当前行已唱 0xFF」，
     * 已唱 / 未唱差 45%，逐字分界在小屏上才看得出来。</p>
     */
    private static final int ALPHA_IDLE = 0x8C;
    /** 已唱部分的透明度：满不透明。 */
    private static final int ALPHA_SUNG = 0xFF;

    /**
     * 绘制单元切分：英文/数字/西里尔整词 → 空白 → 其余每字符一组。
     *
     * <p>{@code '} 与 {@code ’} 都算词内字符，避免 {@code don't} 被切成三段；
     * 用 {@code UNICODE_CASE} 只是为了让撇号这类字符在大小写折叠时行为一致。</p>
     *
     * <p>2026-12-15 加 {@code \u0400-\u04FF}：俄语（西里尔）也要**整词**推进，
     * 不再一个字母一个单元 —— 与英文同口径。</p>
     */
    private static final Pattern UNIT_RE =
            Pattern.compile("[A-Za-z0-9'’\u0400-\u04FF]+|\\s+|[^\\s]", Pattern.UNICODE_CASE);

    /** yrc 行头：{@code [行起始ms,行时长ms]}。 */
    private static final Pattern YRC_HEAD =
            Pattern.compile("\\[(\\d+),(\\d+)\\](.*)");

    /** yrc 逐字片段：{@code (起始ms,时长ms,保留位)文本}；文本里不出现括号。 */
    private static final Pattern YRC_TOKEN =
            Pattern.compile("\\((\\d+),(\\d+),\\d+\\)([^()]*)");

    /** 行内增强 LRC 的时间标签：{@code <mm:ss.xx>} 或 {@code <mm:ss.x>}。 */
    private static final Pattern ENHANCED_TAG =
            Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>");

    /** 当前播放进度（ms）。由 Activity 在主线程推进，绘制时读取。 */
    private static volatile long sNowMs = Long.MIN_VALUE;

    private static final Unit[] EMPTY = new Unit[0];

    private LyricKaraoke() {
    }

    /** 一个绘制单元：字符区间 {@code [start, end)} + 绝对时间区间 {@code [from, to)}。 */
    public static final class Unit {
        public final int start;
        public final int end;
        public final long from;
        public final long to;

        Unit(int start, int end, long from, long to) {
            this.start = start;
            this.end = end;
            this.from = from;
            this.to = to;
        }

        Unit withRange(int start, int end) {
            return new Unit(start, end, from, to);
        }

        @Override
        public String toString() {
            return "[" + start + "," + end + ") " + from + "~" + to;
        }
    }

    /** yrc 的一行：行起始时间 + 拼好的原文 + 单元。 */
    public static final class YrcLine {
        public final long startMs;
        public final long durationMs;
        public final String text;
        public final Unit[] units;

        YrcLine(long startMs, long durationMs, String text, Unit[] units) {
            this.startMs = startMs;
            this.durationMs = durationMs;
            this.text = text;
            this.units = units;
        }
    }

    /** 推进进度。传的是「已经按歌词偏移校正过」的参考时间。 */
    public static void setNow(long referenceMs) {
        sNowMs = referenceMs;
    }

    public static long now() {
        return sNowMs;
    }

    /** 清空进度（关闭歌词 / 切歌时调用，避免下次绘制沿用上一首的时间）。 */
    public static void resetNow() {
        sNowMs = Long.MIN_VALUE;
    }

    // ==================== 生成单元 ====================

    /**
     * 无逐字时间戳时的降级：把整行时长按「单元数」均分。
     *
     * <p>按单元而不是按字符，是因为英文一个词就是一个单元 —— 这样英文整词一起亮，
     * 中文一个字一个字亮，正好是需求要的观感。若按字符均分，英文长词会变成词内逐字母渐亮。</p>
     *
     * @param lineStartMs 本行开始
     * @param lineEndMs   本行结束（取下一行开始；没有下一行时给一个保守值）
     */
    public static Unit[] evenUnits(String text, long lineStartMs, long lineEndMs) {
        if (text == null || text.isEmpty()) {
            return EMPTY;
        }
        List<int[]> spans = splitSpans(text);
        if (spans.isEmpty()) {
            return EMPTY;
        }
        long duration = lineEndMs - lineStartMs;
        Unit[] out = new Unit[spans.size()];
        if (duration <= 0) {
            // 时长未知：全部按「立即已唱」，等价于整行高亮，至少不会出现字永远半亮
            for (int i = 0; i < spans.size(); i++) {
                out[i] = new Unit(spans.get(i)[0], spans.get(i)[1], lineStartMs, lineStartMs);
            }
            return out;
        }
        long per = Math.max(1L, duration / spans.size());
        long cursor = lineStartMs;
        for (int i = 0; i < spans.size(); i++) {
            long to = (i == spans.size() - 1) ? lineEndMs : cursor + per;
            out[i] = new Unit(spans.get(i)[0], spans.get(i)[1], cursor, to);
            cursor = to;
        }
        return out;
    }

    /**
     * 解析增强 LRC 的行内时间标签（{@code <00:12.34>字<00:12.80>字…}）。
     *
     * <p>不少第三方 .lrc 就是这种格式，标签本身就是逐字时间戳，没必要浪费。</p>
     *
     * @return 去掉标签后的文本 + 单元；没有标签时返回 null（交给均分降级）
     */
    public static Parsed parseEnhancedLrc(String raw, long lineEndMs) {
        if (raw == null || raw.indexOf('<') < 0) {
            return null;
        }
        Matcher m = ENHANCED_TAG.matcher(raw);
        StringBuilder text = new StringBuilder();
        List<Unit> units = new ArrayList<>();
        int last = 0;
        long pendingStart = -1L;
        while (m.find()) {
            String between = raw.substring(last, m.start());
            long tagMs = parseTagTime(m);
            if (between.length() > 0) {
                if (pendingStart < 0) {
                    pendingStart = tagMs;   // 行首标签：标记后面这段文字的起点
                }
                int cs = text.length();
                text.append(between);
                units.add(new Unit(cs, text.length(), pendingStart, tagMs));
            } else if (pendingStart < 0) {
                pendingStart = tagMs;
            }
            pendingStart = tagMs;
            last = m.end();
        }
        String tail = raw.substring(last);
        if (tail.length() > 0 && pendingStart >= 0) {
            int cs = text.length();
            text.append(tail);
            long end = lineEndMs > pendingStart ? lineEndMs : pendingStart + 500L;
            units.add(new Unit(cs, text.length(), pendingStart, end));
        }
        if (text.length() == 0 || units.isEmpty()) {
            return null;
        }
        return new Parsed(text.toString(), units.toArray(new Unit[0]));
    }

    /** 增强 LRC 解析结果。 */
    public static final class Parsed {
        public final String text;
        public final Unit[] units;

        Parsed(String text, Unit[] units) {
            this.text = text;
            this.units = units;
        }
    }

    /**
     * 解析网易 yrc（逐字歌词）。
     *
     * <p>格式：每行 {@code [行起始,行时长](字起始,字时长,0)字…}，一个括号就是一个绘制单元。
     * 服务端给的粒度本来就是「字」或「词」，所以这里<b>原样信任</b>，不再重新切分 ——
     * 拼出来的文本与单元下标天然对齐，省掉一次「文本对齐」的麻烦。</p>
     *
     * <p>纯空白片段不单独成单元（会变成时间空洞），直接并到前一个单元尾部。</p>
     */
    public static List<YrcLine> parseYrc(String yrcText) {
        List<YrcLine> out = new ArrayList<>();
        if (yrcText == null || yrcText.isEmpty()) {
            return out;
        }
        for (String raw : yrcText.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) != '[') {
                continue;
            }
            Matcher head = YRC_HEAD.matcher(line);
            if (!head.matches()) {
                continue;
            }
            long lineStart;
            long lineDuration;
            try {
                lineStart = Long.parseLong(head.group(1));
                lineDuration = Long.parseLong(head.group(2));
            } catch (NumberFormatException ignored) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            List<Unit> units = new ArrayList<>();
            Matcher token = YRC_TOKEN.matcher(head.group(3));
            while (token.find()) {
                long from;
                long dur;
                try {
                    from = Long.parseLong(token.group(1));
                    dur = Long.parseLong(token.group(2));
                } catch (NumberFormatException ignored) {
                    continue;
                }
                String word = token.group(3);
                if (word.isEmpty()) {
                    continue;
                }
                boolean blank = isBlank(word, 0, word.length());
                if (blank) {
                    // 空白：并到前一个单元里，不单独占一格时间
                    if (!units.isEmpty()) {
                        Unit prev = units.remove(units.size() - 1);
                        sb.append(word);
                        units.add(prev.withRange(prev.start, sb.length()));
                    }
                    continue;
                }
                int cs = sb.length();
                sb.append(word);
                units.add(new Unit(cs, sb.length(), from, dur <= 0 ? from + 1 : from + dur));
            }
            // 2026-12-15：俄语整词。服务端 yrc 对西里尔常常按**字母**给 token，
            // 直接信任就会变成逐字母闪 —— 与用户要的「按单词」不符。
            // 这里把紧邻（中间只隔空白）的西里尔片段并成一个单元：起始取首段、结束取末段。
            mergeCyrillicWords(sb, units);
            trimTail(sb, units);
            if (units.isEmpty()) {
                continue;
            }
            out.add(new YrcLine(lineStart, lineDuration, sb.toString(),
                    units.toArray(new Unit[0])));
        }
        return out;
    }

    // ==================== 上色 ====================

    /**
     * 把单元套到文本上，返回带 {@link KaraokeSpan} 的 Spannable。
     *
     * <p>每次只在<b>换行</b>时调用一次；推进过程中不重建，见 {@link #setNow(long)}。</p>
     */
    public static CharSequence decorate(CharSequence text, Unit[] units) {
        if (text == null || text.length() == 0 || units == null || units.length == 0) {
            return text;
        }
        SpannableString sp = new SpannableString(text.toString());
        for (Unit u : units) {
            int start = Math.max(0, u.start);
            int end = Math.min(sp.length(), u.end);
            if (start >= end) {
                continue;
            }
            sp.setSpan(new KaraokeSpan(u.from, u.to), start, end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sp;
    }

    /** 该单元在绘制；进度落在 {@code [from, to]} 时按比例插值。 */
    public static final class KaraokeSpan extends CharacterStyle implements UpdateAppearance {

        private final long from;
        private final long to;

        KaraokeSpan(long from, long to) {
            this.from = from;
            this.to = to;
        }

        @Override
        public void updateDrawState(TextPaint ds) {
            long now = sNowMs;
            int alpha;
            if (now == Long.MIN_VALUE) {
                alpha = ALPHA_IDLE;
            } else if (now >= to) {
                alpha = ALPHA_SUNG;
            } else if (now <= from || to <= from) {
                alpha = ALPHA_IDLE;
            } else {
                float p = (now - from) / (float) (to - from);
                alpha = ALPHA_IDLE + Math.round((ALPHA_SUNG - ALPHA_IDLE) * p);
            }
            // 基色跟着 LyricsTint 走：亮背景上会自动变成「浅灰 → 深黑」，不写死白色
            ds.setColor(LyricsTint.textColor(alpha));
        }
    }

    // ==================== 切分 ====================

    /**
     * 切出非空白的字符区间。
     *
     * <p>空白并到前一个单元尾部（行首空白并到后一个单元头部），这样渲染时不会出现
     * 「字与字之间有一段没人负责的时间」，也保证绘制顺序与文本顺序一致。</p>
     */
    private static List<int[]> splitSpans(String text) {
        List<int[]> out = new ArrayList<>();
        Matcher m = UNIT_RE.matcher(text);
        int pendingLeadingSpace = -1;
        while (m.find()) {
            int s = m.start();
            int e = m.end();
            if (isBlank(text, s, e)) {
                if (!out.isEmpty()) {
                    int[] last = out.get(out.size() - 1);
                    last[1] = e;
                } else {
                    pendingLeadingSpace = s;
                }
                continue;
            }
            int start = pendingLeadingSpace >= 0 ? pendingLeadingSpace : s;
            pendingLeadingSpace = -1;
            out.add(new int[]{start, e});
        }
        return out;
    }

    private static boolean isBlank(String s, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                return false;
            }
        }
        return from < to;
    }

    /**
     * 把紧邻的西里尔片段并成「词」。
     *
     * <p>yrc 对俄语常按字母给括号：{@code (0,80,0)п(80,70,0)р(150,90,0)и…}，
     * 直接信任就变成逐字母闪。这里把「中间只隔空白、两边都是西里尔」的相邻单元
     * 合并成一个：起始时间取首段、结束取末段 —— 与英文整词推进同观感。</p>
     */
    private static void mergeCyrillicWords(StringBuilder sb, List<Unit> units) {
        if (units.size() < 2) {
            return;
        }
        List<Unit> out = new ArrayList<>(units.size());
        for (Unit u : units) {
            if (!out.isEmpty()) {
                Unit prev = out.get(out.size() - 1);
                if (prev.end == u.start
                        && isCyrillicText(sb, prev.start, prev.end)
                        && isCyrillicText(sb, u.start, u.end)) {
                    out.set(out.size() - 1,
                            new Unit(prev.start, u.end, prev.from, Math.max(prev.to, u.to)));
                    continue;
                }
            }
            out.add(u);
        }
        units.clear();
        units.addAll(out);
        if (units.isEmpty()) {
            units.clear();
        }
    }

    /** {@code [from,to)} 去掉首尾空白后是否全是西里尔字母（允许词内 ' ’ -）。 */
    private static boolean isCyrillicText(StringBuilder sb, int from, int to) {
        int s = from;
        int e = to;
        while (s < e && Character.isWhitespace(sb.charAt(s))) {
            s++;
        }
        while (e > s && Character.isWhitespace(sb.charAt(e - 1))) {
            e--;
        }
        if (s >= e) {
            return false;
        }
        boolean hasLetter = false;
        for (int i = s; i < e; i++) {
            char c = sb.charAt(i);
            if (c >= 0x0400 && c <= 0x04FF) {
                hasLetter = true;
                continue;
            }
            if (c == '\'' || c == '’' || c == '-') {
                continue;
            }
            return false;
        }
        return hasLetter;
    }

    /** 去掉尾部空白；被截断的单元同步收窄（否则会越界到 trim 之后）。 */
    private static void trimTail(StringBuilder sb, List<Unit> units) {        int len = sb.length();
        int end = len;
        while (end > 0 && Character.isWhitespace(sb.charAt(end - 1))) {
            end--;
        }
        if (end == len) {
            return;
        }
        sb.setLength(end);
        for (int i = units.size() - 1; i >= 0; i--) {
            Unit u = units.get(i);
            if (u.start >= end) {
                units.remove(i);
            } else if (u.end > end) {
                units.set(i, u.withRange(u.start, end));
                break;
            } else {
                break;
            }
        }
    }

    private static long parseTagTime(Matcher m) {
        int min = Integer.parseInt(m.group(1));
        int sec = Integer.parseInt(m.group(2));
        String msStr = m.group(3);
        int ms = 0;
        if (msStr != null && !msStr.isEmpty()) {
            int parsed = Integer.parseInt(msStr);
            if (msStr.length() == 1) {
                ms = parsed * 100;
            } else if (msStr.length() == 2) {
                ms = parsed * 10;
            } else {
                ms = parsed;
            }
        }
        return (long) min * 60_000L + (long) sec * 1000L + ms;
    }
}
