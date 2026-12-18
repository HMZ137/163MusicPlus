package com.qinghe.music163pro.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 字母分组（2026-11-28 新增，从 {@code LocalMusicFragment.computeGroups} 抽出来复用）。
 *
 * <p>输入是**已按当前排序方式排好序**的一组名称（曲名 / 曲师 / 歌单名都行），
 * 输出：分组字母、每组首个下标、每组条数。</p>
 *
 * <p><b>2026-12-15 修：改成按「连续段」建组</b>。原先用 {@code LinkedHashMap} 记「每个字母第一次出现的
 * 下标」并累加条数，隐含「同字母条目在列表里连续」的假设；一旦排序口径与分组口径分叉
 * （多音字、拼音表缺字、前导 BOM），同字母会被打散到多处，跳转就只到第一段 —— 用户报的
 * 「字母查找失效」。现在 {@link ScriptSort} 的排序与分组已同源（先按标签分区），
 * 正常情况下不会重复；这里再按连续段切分，**万一出现重复字母，会显示成两个相邻的同名格子**
 * （两段都能点到），而不是静默跳到半截。</p>
 */
public final class LetterGroups {

    public final List<Character> letters = new ArrayList<>();
    public int[] starts = new int[0];
    public int[] counts = new int[0];

    private LetterGroups() {
    }

    /** 从名称列表建分组（顺序即列表顺序，调用前请先排序）。 */
    public static LetterGroups fromNames(List<String> names) {
        LetterGroups out = new LetterGroups();
        if (names == null || names.isEmpty()) {
            return out;
        }

        List<Character> rawLetters = new ArrayList<>();
        List<Integer> rawStarts = new ArrayList<>();
        List<Integer> rawCounts = new ArrayList<>();
        char last = 0;
        boolean hasLast = false;
        for (int i = 0; i < names.size(); i++) {
            char letter = ScriptSort.labelCharOf(names.get(i));
            if (!hasLast || letter != last) {
                rawLetters.add(letter);
                rawStarts.add(i);
                rawCounts.add(1);
                last = letter;
                hasLast = true;
            } else {
                int tail = rawCounts.size() - 1;
                rawCounts.set(tail, rawCounts.get(tail) + 1);
            }
        }

        // A→Z 展示，# 固定最后；同字母的重复段保持原先的先后（稳定排序）
        List<Integer> order = new ArrayList<>(rawLetters.size());
        for (int i = 0; i < rawLetters.size(); i++) {
            order.add(i);
        }
        Collections.sort(order, (a, b) -> {
            char ca = rawLetters.get(a);
            char cb = rawLetters.get(b);
            if (ca == ScriptSort.OTHER) {
                return cb == ScriptSort.OTHER ? 0 : 1;
            }
            if (cb == ScriptSort.OTHER) {
                return -1;
            }
            return Character.compare(ca, cb);
        });

        out.starts = new int[order.size()];
        out.counts = new int[order.size()];
        for (int i = 0; i < order.size(); i++) {
            int src = order.get(i);
            out.letters.add(rawLetters.get(src));
            out.starts[i] = rawStarts.get(src);
            out.counts[i] = rawCounts.get(src);
        }
        return out;
    }

    /**
     * 在名称列表里找第一个属于 {@code letter} 组的条目下标；找不到返回 -1。
     *
     * <p><b>2026-12-15：字母跳转改为「按字母锚点」而不是「按下标」</b>。
     * 下标只对生成分组那一刻的列表有效 —— 打开字母选择页到返回之间，
     * 列表可能被扫描收尾 / 读标签 / 缓存首屏 / 重新读盘整体换过，旧下标就落到别处
     * （用户报的「点 Y 又回到顶部」）。这里与 {@link #fromNames} 共用
     * {@link ScriptSort#labelCharOf} 同一口径，落地时在当前列表里重新定位，天然免疫重建。</p>
     */
    public static int indexOfLetter(List<String> names, char letter) {
        if (names == null || names.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < names.size(); i++) {
            if (ScriptSort.labelCharOf(names.get(i)) == letter) {
                return i;
            }
        }
        return -1;
    }
}
