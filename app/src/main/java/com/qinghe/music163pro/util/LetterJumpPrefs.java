package com.qinghe.music163pro.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 「字母跳转 → 转写假名与西里尔字母」开关（2026-12-12）。
 *
 * <p>口径：</p>
 * <ul>
 *   <li><b>开（默认）</b>——假名按罗马字首字母、西里尔按音近拉丁字母归组，
 *       于是 か / К / K 都进 K 组，A–Z 索引里能直接找到；</li>
 *   <li><b>关</b>——假名 / 西里尔不再折算，统一落到 {@code #} 组；
 *       同时排序改成「拉丁 → 汉字 → 假名 → 西里尔 → 其它」分段，
 *       保证 {@code #} 组在列表尾部连续，跳转下标不会错位。</li>
 * </ul>
 *
 * <p>为什么开关要连排序一起改：字母索引是按「连续段」算起始下标的
 * （见 {@link LetterGroups}），如果只改分组口径、排序仍把假名混在拉丁里，
 * {@code #} 组就会散落全表，点进去只能跳到第一首、条数也不对。</p>
 */
public final class LetterJumpPrefs {

    /** true = 转写（默认），false = 不转写。 */
    public static final String PREF_TRANSLIT = "letter_jump_translit_scripts";

    private LetterJumpPrefs() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("music163_settings", Context.MODE_PRIVATE);
    }

    public static boolean isTranslit(Context c) {
        return prefs(c).getBoolean(PREF_TRANSLIT, true);
    }

    public static void setTranslit(Context c, boolean on) {
        prefs(c).edit().putBoolean(PREF_TRANSLIT, on).apply();
        ScriptSort.setTranslitScripts(on);
    }

    /** 进程启动时把偏好灌进 {@link ScriptSort} 的静态快照。 */
    public static void init(Context c) {
        ScriptSort.setTranslitScripts(isTranslit(c));
    }
}
