package com.qinghe.music163pro.util;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 「随机播放」的统一入口（2026-12-12）。
 *
 * <p>需求：<b>所有歌曲列表都要能随机播</b>。以前只有本地音乐页手写了一份洗牌逻辑，
 * 收藏 / 歌单 / 每日推荐 / 专辑 / 歌手 / 云盘 / 排行榜 / 历史 这些列表都只有顺序播放。
 * 各页各写一遍容易漂移（有的切随机模式、有的不切），这里收成一处：</p>
 *
 * <ol>
 *   <li>复制一份队列再洗牌 —— 不动调用方自己的列表（列表还在屏幕上显示，顺序不能变）；</li>
 *   <li>{@code setPlaylist(shuffled, 0)} + 切到 {@link MusicPlayerManager.PlayMode#RANDOM}：
 *       不只是播第一首随机歌，后续自动切歌也保持随机；</li>
 *   <li>空列表给一句提示，不静默失败。</li>
 * </ol>
 *
 * <p>{@link #button} 顺手提供统一外观的洗牌按钮（{@code ic_shuffle} + 圆形涟漪底），
 * 让没有 ☰ 菜单的列表页也能一行代码挂上入口。</p>
 */
public final class ShufflePlay {

    /** 延迟取列表：页面上的歌曲大多是异步加载的，按钮要在数据到位后才拿得到。 */
    public interface Songs {
        List<Song> get();
    }

    private ShufflePlay() {
    }

    /** 洗牌播放整份列表。返回是否真的开播（空列表返回 false 并 toast）。 */
    public static boolean start(Context context, List<Song> songs) {
        if (songs == null || songs.isEmpty()) {
            Toast.makeText(context, "列表里还没有歌曲", Toast.LENGTH_SHORT).show();
            return false;
        }
        List<Song> shuffled = new ArrayList<>(songs);
        Collections.shuffle(shuffled);
        MusicPlayerManager player = MusicPlayerManager.getInstance();
        player.setPlaylist(shuffled, 0);
        player.setPlayMode(MusicPlayerManager.PlayMode.RANDOM);
        player.playCurrent();
        return true;
    }

    /** 洗牌按钮：34dp 圆形涟漪 + 强调色洗牌图标，标题栏右侧可直接挂。 */
    public static ImageView button(Context context, final Songs provider) {
        int size = WatchUiUtils.px(context, 34);
        ImageView btn = new ImageView(context);
        btn.setImageResource(R.drawable.ic_shuffle);
        btn.setColorFilter(ThemeManager.accentColor(context));
        btn.setBackgroundResource(R.drawable.bg_icon_circle_ripple);
        btn.setClickable(true);
        btn.setFocusable(true);
        btn.setContentDescription("随机播放");
        btn.setPadding(size / 5, size / 5, size / 5, size / 5);
        btn.setLayoutParams(new ViewGroup.LayoutParams(size, size));
        btn.setOnClickListener(v -> start(context, provider.get()));
        return btn;
    }

    /** 把按钮挂到一个水平容器的末尾（标题栏右侧），并留出与相邻图标一致的间距。 */
    public static void attach(LinearLayout container, ImageView btn) {
        Context c = container.getContext();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(WatchUiUtils.px(c, 2));
        container.addView(btn, lp);
    }
}
