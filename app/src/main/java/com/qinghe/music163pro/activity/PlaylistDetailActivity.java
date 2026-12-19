package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MusicApiHelper;
import com.qinghe.music163pro.manager.PlaylistManager;
import com.qinghe.music163pro.model.PlaylistInfo;
import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;
import com.qinghe.music163pro.util.BatchFavoriteHelper;
import com.qinghe.music163pro.manager.DownloadManager;
import com.qinghe.music163pro.util.MultiSelectController;
import com.qinghe.music163pro.util.NetworkImageLoader;
import com.qinghe.music163pro.util.PinyinUtils;
import com.qinghe.music163pro.util.SongQuery;
import com.qinghe.music163pro.util.ScriptSort;
import com.qinghe.music163pro.util.WatchConfirmDialog;
import com.qinghe.music163pro.util.WatchUiUtils;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Playlist detail activity - shows songs in a playlist and allows playing them.
 * Supports cloud mode (subscribe/unsubscribe via API) and local mode (local save).
 * Rules:
 * - Cloud mode: "我喜欢的音乐" → no unsub/delete; my created → no unsub, can delete;
 *   others' → can unsub, no delete.
 * - Local mode: all can unsub (local remove), no delete.
 * Designed for watch screen (320x360 dpi).
 */
public class PlaylistDetailActivity extends BaseWatchActivity {

    private ListView lvSongs;
    private final List<Song> displayList = new ArrayList<>();
    private ArrayAdapter<Song> adapter;
    private MusicPlayerManager playerManager;
    private PlaylistManager playlistManager;
    private TextView tvStatus;
    private TextView tvTitle;
    private TextView tvCreatorLabel;
    private long playlistId;
    private String playlistName;
    private int trackCount;
    private String creator;

    private long creatorUserId;
    private boolean isLikedPlaylist;
    /** 多选控制器（删除 / 收藏 / 下载）。 */
    private MultiSelectController multiSelect;
    /** 全量曲目快照：搜索与排序的基准（displayList 是过滤后的当前视图）。 */
    private final List<Song> allTracks = new ArrayList<>();
    private String searchQuery = "";
    /** 0 原顺序 / 1 曲名 / 2 曲师 / 3 专辑。 */
    private int sortMode = 0;

    // ── A-Z 首字母跳转（与「我的歌单」页同一套 LetterPicker 交互） ──────────
    private static final int REQUEST_LETTER_PICKER = 0x52;
    /** 分组首字母（与 starts/counts 等长），传给字母选择页。 */
    private final List<Character> groupLetters = new ArrayList<>();
    private int[] groupStarts = new int[0];
    private int[] groupCounts = new int[0];
    /** 字母跳转的目标位：列表重建（applyFilter）后应用，避免被刷新冲掉。 */
    private int pendingScrollTo = -1;

    private long currentUserId = -1;
    private boolean isCloudMode;
    private boolean isSubscribed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences prefs = getSharedPreferences("music163_settings", MODE_PRIVATE);
        isCloudMode = prefs.getBoolean("fav_mode_cloud", false);

        playlistId = getIntent().getLongExtra("playlist_id", 0);
        playlistName = getIntent().getStringExtra("playlist_name");
        trackCount = getIntent().getIntExtra("track_count", 0);
        creator = getIntent().getStringExtra("creator");
        creatorUserId = getIntent().getLongExtra("creator_user_id", 0);
        isLikedPlaylist = getIntent().getBooleanExtra("is_liked_playlist", false);

        playerManager = MusicPlayerManager.getInstance();
        playlistManager = new PlaylistManager();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(com.qinghe.music163pro.util.UiKit.COLOR_BG_SURFACE);
        root.setPadding(px(6), px(6), px(6), px(6));

        // Title row with heart + delete buttons on the right
        android.widget.RelativeLayout titleRow = new android.widget.RelativeLayout(this);
        titleRow.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Title
        tvTitle = new TextView(this);
        updateTitleText();
        // P3：单行标题栏口径 —— 标题居左、右侧只留 ☰ 菜单（收藏/删除收进菜单）
        tvTitle.setTextColor(0xFFFFFFFF);
        tvTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimensionPixelSize(R.dimen.watch_title_text_size));
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.START);
        tvTitle.setPadding(0, 0, px(44), px(4));
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        android.widget.RelativeLayout.LayoutParams titleParams = new android.widget.RelativeLayout.LayoutParams(
                android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
                android.widget.RelativeLayout.LayoutParams.WRAP_CONTENT);
        titleParams.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
        tvTitle.setLayoutParams(titleParams);
        titleRow.addView(tvTitle);

        // P3：右上角只保留 ☰ 矢量菜单（搜索 / 排序 / A-Z / 收藏 / 删除 全收进菜单）
        ImageView btnMore = new ImageView(this);
        btnMore.setImageResource(R.drawable.ic_menu);
        btnMore.setColorFilter(com.qinghe.music163pro.util.ThemeManager.accentColor(this));
        btnMore.setClickable(true);
        btnMore.setFocusable(true);
        btnMore.setContentDescription("更多");
        android.widget.RelativeLayout.LayoutParams moreParams =
                new android.widget.RelativeLayout.LayoutParams(px(40), px(40));
        moreParams.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
        moreParams.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
        btnMore.setLayoutParams(moreParams);
        btnMore.setPadding(px(8), px(8), px(8), px(8));
        btnMore.setOnClickListener(v -> showMoreDialog());
        titleRow.addView(btnMore);

        root.addView(titleRow);

        // P3：独立信息行（口径）——「创建者 · N 首」，搜索时显示命中数；
        // 原先标题里的「(N首)」与这一行重复，已从标题移除。
        tvCreatorLabel = new TextView(this);
        tvCreatorLabel.setTextColor(0xB3FFFFFF);
        tvCreatorLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(11));
        tvCreatorLabel.setGravity(Gravity.START);
        tvCreatorLabel.setSingleLine(true);
        tvCreatorLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvCreatorLabel.setPadding(px(2), px(2), px(2), px(2));
        root.addView(tvCreatorLabel);
        updateInfoRow();

        // Status text
        tvStatus = new TextView(this);
        tvStatus.setText("正在加载...");
        tvStatus.setTextColor(0x80FFFFFF);
        tvStatus.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(11));
        tvStatus.setGravity(Gravity.START);
        tvStatus.setPadding(px(2), px(2), px(2), px(2));
        root.addView(tvStatus);

        lvSongs = new ListView(this);
        lvSongs.setDividerHeight(1);
        lvSongs.setDivider(getResources().getDrawable(android.R.color.transparent));
        LinearLayout.LayoutParams lvParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        lvSongs.setLayoutParams(lvParams);
        lvSongs.setVisibility(View.GONE);
        root.addView(lvSongs);

        setContentView(root);
        // P3：单行标题栏占位与 G5 标题居左统一机制（浮动返回按钮 / 物理圆角避让）
        com.qinghe.music163pro.util.WatchBackButton.applySingleRowTitleBarInset(this, titleRow);

        adapter = new ArrayAdapter<Song>(this, R.layout.item_song, R.id.tv_item_name, displayList) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                Song song = getItem(position);
                if (song != null) {
                    TextView tvName = view.findViewById(R.id.tv_item_name);
                    TextView tvArtist = view.findViewById(R.id.tv_item_artist);
                    ImageView ivCover = view.findViewById(R.id.iv_cover);
                    tvName.setText((position + 1) + ". " + song.getDisplayName());
                    tvArtist.setText(song.getArtist());
                    if (ivCover != null) {
                        // 方案 D：列表封面走缩略图（?param=120y120），省流量也省解码内存
                        NetworkImageLoader.loadThumb(ivCover, song.getCoverUrl());
                    }
                }
                return view;
            }
        };
        lvSongs.setAdapter(adapter);
        NetworkImageLoader.attachListViewOptimization(lvSongs, adapter, position ->
                position >= 0 && position < displayList.size()
                        ? displayList.get(position).getCoverUrl() : null);

        lvSongs.setOnItemClickListener((parent, view, position, id) -> {
            List<Song> playlist = new ArrayList<>(displayList);
            playerManager.setPlaylistFromSource(playlist, position,
                    playlistId, playlistName, trackCount, creator,
                    creatorUserId, isLikedPlaylist);
            playerManager.playCurrent();
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            finish();
        });

        // Long-press to delete song from user's created playlist (not liked playlist)
        // Works in both cloud and local mode (playlist lives on server regardless)
        lvSongs.setOnItemLongClickListener((parent, view, position, id) -> {
            if (isLikedPlaylist) return false;
            if (creatorUserId <= 0 || creatorUserId != currentUserId) return false;

            Song song = displayList.get(position);
            showConfirmDialog("确认删除", "确定从歌单中删除「" + song.getName() + "」？", () -> {
                String cookie = playerManager.getCookie();
                if (cookie == null || cookie.isEmpty()) {
                    com.qinghe.music163pro.util.UiKit.toast(this, "请先登录");
                    return;
                }
                com.qinghe.music163pro.util.UiKit.toast(this, "正在删除...");
                MusicApiHelper.playlistTracks("del", playlistId,
                        new long[]{song.getId()}, cookie,
                        new MusicApiHelper.PlaylistActionCallback() {
                            @Override
                            public void onResult(boolean success) {
                                if (success) {
                                    displayList.remove(position);
                                    adapter.notifyDataSetChanged();
                                    trackCount = displayList.size();
                                    updateTitleText();
                                    updateInfoRow();
                                    updateStatusRow();
                                    com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "已删除");
                                } else {
                                    com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "删除失败");
                                }
                            }

                            @Override
                            public void onError(String message) {
                                com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "删除失败: " + message);
                            }
                        });
            });
            return true;
        });

        // 长按进入多选：删除的**前置条件与原来完全一致**（非「我喜欢的」+ 自己是创建者 + 已登录），
        // 只是从「一次删一首」变成可批量，并顺带提供收藏与批量下载。
        multiSelect = MultiSelectController.attach(this, lvSongs,
                new MultiSelectController.Callback() {
                    @Override
                    public List<MultiSelectController.Action> getActions() {
                        List<MultiSelectController.Action> actions = new ArrayList<>();
                        // 任务 6（2026-11-21）：歌单内的歌曲也要支持「下一首播放」
                        actions.add(MultiSelectController.Action.playNext(PlaylistDetailActivity.this));
                        actions.add(MultiSelectController.Action.delete(PlaylistDetailActivity.this));
                        actions.add(MultiSelectController.Action.favorite(PlaylistDetailActivity.this));
                        actions.add(new MultiSelectController.Action("download", "下载",
                                com.qinghe.music163pro.util.ThemeManager.accentColor(PlaylistDetailActivity.this)));
                        // 任务 3（2026-11-21）：在线歌曲也能加入本地歌单
                        actions.add(new MultiSelectController.Action("add_to_local_playlist", "加入本地歌单",
                                com.qinghe.music163pro.util.ThemeManager.accentColor(PlaylistDetailActivity.this)));
                        return actions;
                    }

                    @Override
                    public void onAction(MultiSelectController.Action action, List<Integer> positions) {
                        if (MultiSelectController.Action.ID_DELETE.equals(action.id)) {
                            confirmDeleteSelected(positions);
                        } else if (MultiSelectController.Action.ID_FAVORITE.equals(action.id)) {
                            favoriteSelected(positions);
                        } else if ("download".equals(action.id)) {
                            downloadSelected(positions);
                        } else if (MultiSelectController.Action.ID_PLAY_NEXT.equals(action.id)) {
                            playNextSelected(positions);
                        } else if ("add_to_local_playlist".equals(action.id)) {
                            com.qinghe.music163pro.util.LocalPlaylistPicker.show(
                                    PlaylistDetailActivity.this, pick(positions), null);
                        }
                    }
                });
        if (multiSelect != null) {
            addBackInterceptor(multiSelect::handleBackPressed);
        }

        // Always get current user ID for playlist type identification (liked/created/others')
        String cookie = playerManager.getCookie();
        if (cookie != null && !cookie.isEmpty()) {
            MusicApiHelper.getUid(cookie, new MusicApiHelper.AccountCallback() {
                @Override
                public void onResult(JSONObject json) {
                    currentUserId = json.optLong("uid", -1);
                    updateActionButtons();
                }
                @Override
                public void onError(String message) {
                    updateActionButtons();
                }
            });
        }

        updateFavButton();
        updateActionButtons();

        if (playlistId > 0) {
            // 2026-12-10（方案 C）：先用本地缓存瞬间铺满列表，再去网络刷新 —— 第二次进大歌单基本零等待
            renderFromCacheThenRefresh(playlistId);
        }
    }

    // ==================== 大歌单加载（A/B/C/D，2026-12-10） ====================

    /** 已按序收到的曲目（逐批累积，用于首批到达就上屏 + 中途落缓存）。 */
    private final List<Song> receivedTracks = new ArrayList<>();
    /** 旧缓存里的曲目（做尾部补齐用：新歌在顶部，尾部一般没变）。 */
    private final List<Song> cacheTail = new ArrayList<>();
    /** 进度行是否正在被加载逻辑占用（避免覆盖「暂无歌曲 / 加载失败」这类终态文案）。 */
    private boolean loadingProgress = false;

    /**
     * 先渲染缓存，再启动网络流式刷新。
     *
     * <p>缓存命中时用户立刻能滚动、能点播；网络回来后再按批 diff 覆盖。
     * 缓存过期（&gt;6h）也照常先显示，只是文案带一句「缓存 · 正在刷新」。</p>
     */
    private void renderFromCacheThenRefresh(final long pid) {
        final com.qinghe.music163pro.util.PlaylistSongCache.Entry[] holder = new com.qinghe.music163pro.util.PlaylistSongCache.Entry[1];
        // 读盘 + 解析放在背景线程，避免进页面时主线程卡一下
        new Thread(() -> {
            holder[0] = com.qinghe.music163pro.util.PlaylistSongCache.load(this, pid);
            runOnUiThread(() -> {
                applyCacheEntry(holder[0]);
                loadPlaylistDetail(pid);
            });
        }, "playlist-cache-read").start();
    }

    private void applyCacheEntry(com.qinghe.music163pro.util.PlaylistSongCache.Entry entry) {
        if (entry == null || entry.songs.isEmpty() || !displayList.isEmpty()) {
            return;
        }
        cacheTail.clear();
        cacheTail.addAll(entry.songs);
        allTracks.clear();
        allTracks.addAll(entry.songs);
        displayList.clear();
        displayList.addAll(entry.songs);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        buildLetterGroups();
        if (trackCount <= 0 || trackCount != entry.songs.size()) {
            trackCount = entry.trackCount > 0 ? entry.trackCount : entry.songs.size();
        }
        updateInfoRow();
        lvSongs.setVisibility(View.VISIBLE);
        tvStatus.setVisibility(View.VISIBLE);
        loadingProgress = true;
        tvStatus.setText(entry.isFresh()
                ? "本地缓存 · 正在刷新…"
                : "缓存（" + Math.max(1, entry.ageMinutes()) + " 分钟前）· 正在刷新…");
    }

    /**
     * 一批歌曲到达：按「首批 + 缓存尾巴未被覆盖的部分」重建列表。
     *
     * <p>需求方（2026-12-10）：新加的歌通常在歌单最上面，所以第一批（前 200 首）
     * 一到就可以直接上屏做 diff —— 用户马上看到新歌出现在顶部，剩下的批次后台继续。
     * 中途每批都落一次缓存，就算这时退出，下次进来也是带最新顶部的那一版。</p>
     */
    private void mergeBatch(List<Song> songs, int startIndex, boolean lastBatch) {
        if (songs == null || songs.isEmpty()) {
            return;
        }
        if (startIndex == receivedTracks.size()) {
            receivedTracks.addAll(songs);
        } else {
            // 理论上不会发生（后端保证按序投递）；防御一下，避免重复堆叠
            java.util.HashSet<Long> have = new java.util.HashSet<>();
            for (Song s : receivedTracks) {
                have.add(s.getId());
            }
            for (Song s : songs) {
                if (have.add(s.getId())) {
                    receivedTracks.add(s);
                }
            }
        }

        // 搜索/排序态下不做增量（顺序口径不同），等 onDone 统一 applyFilter
        if (searchQuery.isEmpty() && sortMode == 0) {
            java.util.HashSet<Long> have = new java.util.HashSet<>();
            for (Song s : receivedTracks) {
                have.add(s.getId());
            }
            displayList.clear();
            displayList.addAll(receivedTracks);
            for (Song s : cacheTail) {
                if (s != null && !have.contains(s.getId())) {
                    displayList.add(s);
                }
            }
            allTracks.clear();
            allTracks.addAll(displayList);
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
            buildLetterGroups();
            updateInfoRow();
        }

        loadingProgress = !lastBatch;
        if (loadingProgress) {
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setText("正在加载 " + receivedTracks.size() + "/"
                    + Math.max(trackCount, receivedTracks.size()) + " 首…");
        }
        // 首批就落一次缓存：即使中途退出，下次也能秒开且顶部是最新的
        if (startIndex == 0 || lastBatch) {
            com.qinghe.music163pro.util.PlaylistSongCache.saveAsync(
                    this, playlistId, trackCount,
                    new ArrayList<>(displayList.isEmpty() ? receivedTracks : displayList));
        }
    }

    // ==================== 多选：删除 / 收藏 / 批量下载 ====================

    /** 取出选中的曲目（按当前显示位置）。 */
    private List<Song> pick(List<Integer> positions) {
        List<Song> targets = new ArrayList<>();
        if (positions == null) {
            return targets;
        }
        for (int position : positions) {
            if (position >= 0 && position < displayList.size()) {
                targets.add(displayList.get(position));
            }
        }
        return targets;
    }

    /**
     * 批量删除歌单内歌曲。
     *
     * <p>前置条件与改动前的「长按删除」**完全一致**，一条都没放松：</p>
     * <ul>
     *   <li>「我喜欢的音乐」不给删（云端本身也不允许）；</li>
     *   <li>不是自己创建的歌单不给删；</li>
     *   <li>没有登录态不给删。</li>
     * </ul>
     * <p>不同之处只是接口本身支持一次传多个 id，所以批量删除仍然**只发一次请求**。</p>
     */
    private void confirmDeleteSelected(List<Integer> positions) {
        final List<Song> targets = pick(positions);
        if (targets.isEmpty()) {
            return;
        }
        if (isLikedPlaylist) {
            com.qinghe.music163pro.util.UiKit.toast(this, "「我喜欢的音乐」不能删除歌曲");
            return;
        }
        if (creatorUserId <= 0 || creatorUserId != currentUserId) {
            com.qinghe.music163pro.util.UiKit.toast(this, "只有自己创建的歌单才能删除歌曲");
            return;
        }
        final String cookie = playerManager.getCookie();
        if (cookie == null || cookie.isEmpty()) {
            com.qinghe.music163pro.util.UiKit.toast(this, "请先登录");
            return;
        }
        String message = targets.size() == 1
                ? "确定从歌单中删除「" + targets.get(0).getName() + "」？"
                : "确定从歌单中删除选中的 " + targets.size() + " 首？";
        showConfirmDialog("确认删除", message, () -> {
            final long[] ids = new long[targets.size()];
            for (int i = 0; i < targets.size(); i++) {
                ids[i] = targets.get(i).getId();
            }
            com.qinghe.music163pro.util.UiKit.toast(this, "正在删除...");
            MusicApiHelper.playlistTracks("del", playlistId, ids, cookie,
                    new MusicApiHelper.PlaylistActionCallback() {
                        @Override
                        public void onResult(boolean success) {
                            if (success) {
                                allTracks.removeAll(targets);
                                if (multiSelect != null) {
                                    multiSelect.exitSelectionMode();
                                }
                                trackCount = allTracks.size();
                                applyFilter();
                                updateTitleText();
                                com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "已删除");
                            } else {
                                com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "删除失败");
                            }
                        }

                        @Override
                        public void onError(String message) {
                            com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "删除失败: " + message);
                        }
                    });
        });
    }

    /** 批量收藏（云端模式走接口、本地模式进本地库，与单曲收藏同口径）。 */
    private void favoriteSelected(List<Integer> positions) {
        final List<Song> targets = pick(positions);
        if (targets.isEmpty()) {
            return;
        }
        BatchFavoriteHelper.favoriteAll(this, targets, new BatchFavoriteHelper.Callback() {
            @Override
            public void onFinished(int added, int skipped, int failed, int total) {
                if (multiSelect != null) {
                    multiSelect.exitSelectionMode();
                }
                Toast.makeText(PlaylistDetailActivity.this,
                        BatchFavoriteHelper.buildResultMessage(PlaylistDetailActivity.this, added, failed),
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onNeedLogin() {
                com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, R.string.multi_select_favorite_need_login);
            }
        });
    }

    /** 批量下载：串行提交，避免一次起一堆请求（与批量收藏同一思路）。 */
    /**
     * 任务 6（2026-11-21）：把选中的歌曲排到「下一首播放」，可叠加、同一首不重复。
     */
    private void playNextSelected(List<Integer> positions) {
        List<Song> targets = pick(positions);
        if (targets.isEmpty()) {
            return;
        }
        int added = 0;
        for (Song song : targets) {
            if (playerManager.queueNextSong(song)) {
                added++;
            }
        }
        com.qinghe.music163pro.util.UiKit.toast(this,
                added > 0 ? "已加入下一首播放：" + added + " 首"
                        : "所选歌曲已在下一首播放队列中");
    }

    private void downloadSelected(List<Integer> positions) {
        final List<Song> targets = pick(positions);
        if (targets.isEmpty()) {
            return;
        }
        final String cookie = playerManager.getCookie();
        if (cookie == null || cookie.isEmpty()) {
            com.qinghe.music163pro.util.UiKit.toast(this, "请先登录");
            return;
        }
        if (multiSelect != null) {
            multiSelect.exitSelectionMode();
        }
        com.qinghe.music163pro.util.UiKit.toast(this, "开始下载 " + targets.size() + " 首");
        downloadNext(targets, 0, cookie);
    }

    private void downloadNext(final List<Song> targets, final int index, final String cookie) {
        if (index >= targets.size()) {
            Toast.makeText(this, "已提交 " + targets.size() + " 首到下载队列（去「下载管理」看进度）",
                    Toast.LENGTH_LONG).show();
            return;
        }
        DownloadManager.downloadSong(targets.get(index), cookie, new DownloadManager.DownloadCallback() {
            @Override
            public void onSuccess(String filePath) {
                downloadNext(targets, index + 1, cookie);
            }

            @Override
            public void onError(String message) {
                // 单首失败不打断整批，继续下一首
                downloadNext(targets, index + 1, cookie);
            }
        });
    }

    // ==================== 更多：搜索 / 排序 ====================

    private void showMoreDialog() {
        final String[] items = {
                searchQuery.isEmpty() ? "搜索歌曲" : "搜索歌曲（当前：「" + searchQuery + "」）",
                searchQuery.isEmpty() ? "" : "清除搜索",
                "排序：原顺序",
                "排序：按曲名",
                "排序：按曲师",
                "排序：按专辑",
        };
        java.util.List<String> labels = new ArrayList<>();
        java.util.List<Runnable> actions = new ArrayList<>();
        labels.add("搜索歌曲");
        actions.add(this::showSearchDialog);
        if (!searchQuery.isEmpty()) {
            labels.add("清除搜索");
            actions.add(() -> {
                searchQuery = "";
                applyFilter();
            });
        }
        labels.add("排序：原顺序");
        actions.add(() -> setSortMode(0));
        labels.add("排序：按曲名");
        actions.add(() -> setSortMode(1));
        labels.add("排序：按曲师");
        actions.add(() -> setSortMode(2));
        labels.add("排序：按专辑");
        actions.add(() -> setSortMode(3));
        labels.add("按字母查找");
        actions.add(this::openLetterPicker);
        // 2026-12-12：所有歌曲列表统一提供随机播放（放在排序项之后，避免打乱上面的选中高亮下标）
        labels.add("随机播放");
        actions.add(this::playShuffled);
        // 任务 6（2026-11-21）：队列里有「下一首播放」时提供清空入口
        com.qinghe.music163pro.player.MusicPlayerManager pm =
                com.qinghe.music163pro.player.MusicPlayerManager.getInstance();
        if (!pm.getPlayNextQueue().isEmpty()) {
            labels.add("清空下一首播放（" + pm.getPlayNextQueue().size() + " 首）");
            actions.add(() -> {
                pm.clearPlayNextQueue();
                android.widget.Toast.makeText(this, "已清空下一首播放",
                        android.widget.Toast.LENGTH_SHORT).show();
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
            });
        }
        // 2026-12-19：把歌单以 JSON 卡片分享给私信好友（eapi /api/msg/private/send type=playlist）
        if (playlistId > 0 && isCloudMode) {
            labels.add("分享到私信");
            actions.add(this::shareToChat);
        }
        // P3：收藏 / 删除也收进同一个 ☰ 菜单（原先是标题栏内联图标）
        if (canFavoritePlaylist()) {
            boolean saved = isCloudMode ? isSubscribed
                    : playlistManager.isPlaylistSaved(playlistId);
            labels.add(saved ? "取消收藏歌单" : "收藏歌单");
            actions.add(this::togglePlaylistFav);
        }
        int dangerIndex = com.qinghe.music163pro.util.WatchMenuDialog.NO_DANGER;
        if (canDeletePlaylist()) {
            labels.add("删除歌单");
            dangerIndex = labels.size() - 1;
            actions.add(this::onDeletePlaylist);
        }

        // 统一菜单弹层（标题单行固定 + 列表独立滚动）：修掉长标题与列表重叠的问题；
        // 当前排序项主色高亮（下标 = 前面「搜索歌曲/清除搜索」的条数 + 排序序号）
        int sortBase = searchQuery.isEmpty() ? 1 : 2;
        int selected = sortBase + Math.max(0, Math.min(3, sortMode));
        com.qinghe.music163pro.util.WatchMenuDialog.show(this,
                "歌单操作（当前排序：" + sortModeLabel() + "）",
                labels.toArray(new String[0]), selected, dangerIndex, which -> {
                    if (which >= 0 && which < actions.size()) {
                        actions.get(which).run();
                    }
                });
    }

    /** 分享到私信：跳到好友选择页（ShareToChatActivity），由它发送歌单卡片。 */
    private void shareToChat() {
        Intent it = new Intent(this, ShareToChatActivity.class);
        it.putExtra("share_type", com.qinghe.music163pro.api.MessageApiHelper.CARD_PLAYLIST);
        it.putExtra("share_id", playlistId);
        it.putExtra("share_title", playlistName == null ? "歌单" : playlistName);
        it.putExtra("share_subtitle", creator == null || creator.isEmpty()
                ? (trackCount > 0 ? trackCount + " 首" : "")
                : creator + (trackCount > 0 ? " · " + trackCount + " 首" : ""));
        startActivity(it);
    }

    /**
     * 随机播放整份歌单（2026-12-12）。
     *
     * <p>队列换成洗牌后的副本，来源信息照旧带上 —— 听歌打卡、队列标题都还认得这是哪个歌单。
     * 同时切到 RANDOM 模式，后续自动切歌继续随机。</p>
     */
    private void playShuffled() {
        if (displayList.isEmpty()) {
            com.qinghe.music163pro.util.UiKit.toast(this, "歌单里还没有歌曲");
            return;
        }
        List<Song> shuffled = new ArrayList<>(displayList);
        java.util.Collections.shuffle(shuffled);
        playerManager.setPlaylistFromSource(shuffled, 0,
                playlistId, playlistName, trackCount, creator,
                creatorUserId, isLikedPlaylist);
        playerManager.setPlayMode(MusicPlayerManager.PlayMode.RANDOM);
        playerManager.playCurrent();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void setSortMode(int mode) {
        sortMode = mode;
        applyFilter();
        com.qinghe.music163pro.util.UiKit.toast(this, "已按「" + sortModeLabel() + "」排列");
    }

    private String sortModeLabel() {
        switch (sortMode) {
            case 1:
                return "曲名";
            case 2:
                return "曲师";
            case 3:
                return "专辑";
            default:
                return "原顺序";
        }
    }

    // ==================== A-Z 首字母跳转（复用 LetterPickerActivity） ====================

    /**
     * 打开独立的字母选择页。分组按当前显示顺序构建（A-Z 跳转语义 = 按「曲名」分组），
     * 首字母用 {@link ScriptSort#groupLabel}：拉丁/汉字/假名/西里尔统一折算成拉丁字母，
     * 与本地音乐页、我的歌单页的合并字母口径一致。
     */
    private void openLetterPicker() {
        if (sortMode != 1) {
            // 按曲名分组跳转只有在曲名排序下才有意义，自动切过去
            sortMode = 1;
            applyFilter();
            com.qinghe.music163pro.util.UiKit.toast(this, "已切到「曲名」排序");
        }
        buildLetterGroups();
        if (groupLetters.isEmpty()) {
            com.qinghe.music163pro.util.UiKit.toast(this, "还没有可跳转的字母");
            return;
        }
        StringBuilder letters = new StringBuilder(groupLetters.size());
        for (Character letter : groupLetters) {
            letters.append(letter.charValue());
        }
        Intent intent = new Intent(this, LetterPickerActivity.class);
        intent.putExtra(LetterPickerActivity.EXTRA_LETTERS, letters.toString());
        intent.putExtra(LetterPickerActivity.EXTRA_STARTS, groupStarts);
        intent.putExtra(LetterPickerActivity.EXTRA_COUNTS, groupCounts);
        intent.putExtra(LetterPickerActivity.EXTRA_CURRENT, lvSongs.getFirstVisiblePosition());
        startActivityForResult(intent, REQUEST_LETTER_PICKER);
    }

    /** 按当前显示顺序建立「首字母 → 第一首下标」的分组（口径与本地音乐页一致，连续段切分）。 */
    private void buildLetterGroups() {
        java.util.List<String> names = new ArrayList<>(displayList.size());
        for (Song song : displayList) {
            names.add(song == null || song.getName() == null ? "" : song.getName());
        }
        com.qinghe.music163pro.util.LetterGroups groups =
                com.qinghe.music163pro.util.LetterGroups.fromNames(names);
        groupLetters.clear();
        groupLetters.addAll(groups.letters);
        groupStarts = groups.starts;
        groupCounts = groups.counts;
    }

    /** 按字母在当前列表里定位（与分组同源：曲名）；字母不在时才退回选择页给的下标。 */
    private int resolveLetterIndex(char letter, int fallback) {
        if (letter != 0) {
            java.util.List<String> names = new ArrayList<>(displayList.size());
            for (Song song : displayList) {
                names.add(song == null || song.getName() == null ? "" : song.getName());
            }
            int byLetter = com.qinghe.music163pro.util.LetterGroups.indexOfLetter(names, letter);
            if (byLetter >= 0) {
                return byLetter;
            }
        }
        if (fallback < 0 || displayList.isEmpty()) {
            return -1;
        }
        return Math.min(fallback, displayList.size() - 1);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_LETTER_PICKER || resultCode != RESULT_OK || data == null) {
            return;
        }
        // 2026-12-15：以回传的「字母」为准，在**当前**列表里重新定位（返回时可能已有新批次合并进来）
        int target = resolveLetterIndex(LetterPickerActivity.resultLetterOf(data),
                LetterPickerActivity.resultIndexOf(data));
        if (target < 0) {
            return;
        }
        // 先记下来再立即跳：万一后续 applyFilter 重建列表，位置也不会丢
        pendingScrollTo = Math.max(0, Math.min(target, displayList.size() - 1));
        lvSongs.setSelection(pendingScrollTo);
    }

    private String sortKey(Song song) {
        if (song == null) {
            return "";
        }
        switch (sortMode) {
            case 2:
                return song.getArtist() == null ? "" : song.getArtist();
            case 3:
                return song.getAlbum() == null ? "" : song.getAlbum();
            default:
                return song.getName() == null ? "" : song.getName();
        }
    }

    /** 按当前搜索词 + 排序方式重建列表（allTracks 是底稿，displayList 是视图）。 */
    private void applyFilter() {
        displayList.clear();
        if (searchQuery.isEmpty()) {
            displayList.addAll(allTracks);
        } else {
            final String needle = SongQuery.normalize(searchQuery);
            for (Song song : allTracks) {
                if (SongQuery.matches(song, needle)) {
                    displayList.add(song);
                }
            }
        }
        if (sortMode != 0) {
            // 2026-12-15：改走 ScriptSort.TEXT_ORDER（与 buildLetterGroups 的分组同源）。
            // 原先这里是独立的「GB2312 首字母 + Collator(zh)」口径，多音字 / 缺拼音的字
            // 会和分组标签分到不同字母，导致字母跳转落到半截（用户报的「字母查找失效」）。
            java.util.Collections.sort(displayList, (l, r) -> {
                int byKey = ScriptSort.TEXT_ORDER.compare(sortKey(l), sortKey(r));
                if (byKey != 0) {
                    return byKey;
                }
                return ScriptSort.TEXT_ORDER.compare(
                        l == null || l.getName() == null ? "" : l.getName(),
                        r == null || r.getName() == null ? "" : r.getName());
            });
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        // A-Z 跳转留下的目标位：列表重建完成后落到目标分组
        if (pendingScrollTo >= 0 && !displayList.isEmpty()) {
            lvSongs.setSelection(Math.min(pendingScrollTo, displayList.size() - 1));
            pendingScrollTo = -1;
        }
        updateInfoRow();
        updateStatusRow();
    }

    private void showSearchDialog() {
        // P5：统一浮窗（输入栏带 × 清空）
        com.qinghe.music163pro.util.WatchPopup.input(this, "搜索歌单内歌曲", null,
                "曲名 / 曲师 / 专辑", searchQuery, "确定", text -> {
                    searchQuery = text;
                    applyFilter();
                });
    }

    private void updateTitleText() {
        // P3：数量移到独立信息行，标题只留歌单名（避免「歌单名 (N首)」+「N 首」重复）
        tvTitle.setText(playlistName != null ? playlistName : "歌单");
    }

    /** P3：独立信息行 ——「创建者 · N 首」；搜索时显示命中数。 */
    private void updateInfoRow() {
        if (tvCreatorLabel == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (creator != null && !creator.isEmpty()) {
            sb.append("创建者: ").append(creator);
        }
        if (!searchQuery.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append("搜索命中 ").append(displayList.size()).append(" 首");
        } else {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            int count = displayList.isEmpty() ? trackCount : displayList.size();
            sb.append(Math.max(0, count)).append(" 首");
        }
        tvCreatorLabel.setText(sb.toString());
        tvCreatorLabel.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** P3：状态行只负责「加载中 / 暂无歌曲 / 没有匹配 / 加载失败」，数量交给信息行。 */
    private void updateStatusRow() {
        if (tvStatus == null) {
            return;
        }
        if (displayList.isEmpty()) {
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setText(searchQuery.isEmpty() ? "暂无歌曲" : "没有匹配的曲目");
        } else {
            tvStatus.setVisibility(View.GONE);
        }
    }

    /** 歌单动态：在创建者一行后面补上播放量/收藏/评论。 */
    private long dynamicLoadedFor = -1L;

    private void loadPlaylistDynamic(final long playlistId) {
        if (dynamicLoadedFor == playlistId) {
            return;
        }
        dynamicLoadedFor = playlistId;
        MusicApiHelper.getPlaylistDynamic(playlistId,
                com.qinghe.music163pro.player.MusicPlayerManager.getInstance().getCookie(),
                new MusicApiHelper.PlaylistDynamicCallback() {
                    @Override
                    public void onResult(long playCount, long subscribedCount,
                                         long commentCount, long shareCount) {
                        if (creator == null || creator.isEmpty()) {
                            return;
                        }
                        StringBuilder sb = new StringBuilder("创建者: ").append(creator);
                        sb.append(" · 播放 ").append(formatCount(playCount));
                        sb.append(" · 收藏 ").append(formatCount(subscribedCount));
                        if (commentCount > 0) {
                            sb.append(" · 评论 ").append(formatCount(commentCount));
                        }
                        sb.append(" · ").append(trackCount).append(" 首");
                        tvCreatorLabel.setText(sb.toString());
                    }

                    @Override
                    public void onError(String message) {
                        // 拿不到动态信息就保持原来的"创建者: xxx"
                    }
                });
    }

    private String formatCount(long n) {
        if (n >= 100000000L) {
            return String.format(java.util.Locale.CHINA, "%.1f亿", n / 100000000.0);
        }
        if (n >= 10000L) {
            return String.format(java.util.Locale.CHINA, "%.1f万", n / 10000.0);
        }
        return String.valueOf(n);
    }

    private void updateCreatorLabel() {
        if (creator != null && !creator.isEmpty()) {
            tvCreatorLabel.setText("创建者: " + creator);
            tvCreatorLabel.setVisibility(View.VISIBLE);
        } else {
            tvCreatorLabel.setVisibility(View.GONE);
        }
    }

    /**
     * 流式加载歌单曲目（方案 A/B）。
     *
     * <p>元信息先到（标题/创建者/统计行立刻刷新），之后每批 200 首到一批刷一批，
     * 全部到齐后再做一次全量对齐（A-Z 分组重算 + 落缓存）。</p>
     */
    private void loadPlaylistDetail(long playlistId) {
        String cookie = playerManager.getCookie();
        receivedTracks.clear();
        MusicApiHelper.streamPlaylistTracks(playlistId, cookie,
                new MusicApiHelper.PlaylistStreamCallback() {
                    @Override
                    public void onMeta(int apiTrackCount, String apiCreator, long apiCreatorUserId,
                                       int specialType, boolean subscribed, int totalTracks) {
                        if (apiCreatorUserId > 0) {
                            creatorUserId = apiCreatorUserId;
                        }
                        isLikedPlaylist = (specialType == 5);
                        isSubscribed = subscribed;
                        if (apiCreator != null && !apiCreator.isEmpty()) {
                            creator = apiCreator;
                        }
                        trackCount = apiTrackCount > 0 ? apiTrackCount : totalTracks;
                        updateTitleText();
                        updateCreatorLabel();
                        loadPlaylistDynamic(playlistId);
                        updateInfoRow();
                        updateActionButtons();
                        if (totalTracks > 0 && displayList.isEmpty()) {
                            loadingProgress = true;
                            tvStatus.setVisibility(View.VISIBLE);
                            tvStatus.setText("正在加载 0/" + totalTracks + " 首…");
                        }
                    }

                    @Override
                    public void onBatch(List<Song> songs, int startIndex, boolean lastBatch) {
                        mergeBatch(songs, startIndex, lastBatch);
                    }

                    @Override
                    public void onDone(List<Song> allSongs) {
                        receivedTracks.clear();
                        receivedTracks.addAll(allSongs);
                        allTracks.clear();
                        allTracks.addAll(allSongs);
                        // applyFilter 会按当前搜索词/排序方式重建 displayList、重算排序并刷新信息行
                        applyFilter();
                        buildLetterGroups();
                        loadingProgress = false;
                        trackCount = allSongs.size();
                        updateInfoRow();
                        updateStatusRow();
                        if (allSongs.isEmpty()) {
                            tvStatus.setVisibility(View.VISIBLE);
                            tvStatus.setText("暂无歌曲");
                        } else {
                            tvStatus.setVisibility(View.GONE);
                            lvSongs.setVisibility(View.VISIBLE);
                            com.qinghe.music163pro.util.PlaylistSongCache.saveAsync(
                                    PlaylistDetailActivity.this, playlistId, trackCount, allSongs);
                        }
                        updateActionButtons();
                    }

                    @Override
                    public void onError(String message) {
                        loadingProgress = false;
                        if (displayList.isEmpty()) {
                            tvStatus.setVisibility(View.VISIBLE);
                            tvStatus.setText("加载失败: " + message);
                        } else {
                            // 有缓存撑着：不清列表，只提示刷新失败
                            tvStatus.setVisibility(View.GONE);
                            com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this,
                                    "刷新失败，当前显示本地缓存");
                        }
                    }
                });
    }

    /**
     * Update button visibility based on playlist type (always identified regardless of mode):
     *   - "我喜欢的音乐" (specialType=5) → no unsub, no delete
     *   - My created playlist → no unsub, can delete
     *   - Others' playlist → can sub/unsub (cloud) or local save/remove, no delete
     */
    /**
     * P3：收藏 / 删除已收进 ☰ 菜单（不再占用标题栏内联图标），
     * 这里只刷新信息行；菜单项按 {@link #canFavoritePlaylist()} / {@link #canDeletePlaylist()} 现算。
     */
    private void updateActionButtons() {
        updateInfoRow();
    }

    private void updateFavButton() {
        // 收藏态由 ☰ 菜单按需渲染（「收藏歌单 / 取消收藏歌单」），不再有独立图标按钮
    }

    /** 别人的歌单才可收藏 / 取消收藏（「我喜欢的音乐」与自建歌单不可）。 */
    private boolean canFavoritePlaylist() {
        return playlistId > 0 && !isLikedPlaylist
                && !(creatorUserId > 0 && creatorUserId == currentUserId);
    }

    /** 只有自建歌单可删除。 */
    private boolean canDeletePlaylist() {
        return playlistId > 0 && !isLikedPlaylist
                && creatorUserId > 0 && creatorUserId == currentUserId;
    }

    private void togglePlaylistFav() {
        if (playlistId <= 0) return;

        if (isCloudMode) {
            // Cloud mode: toggle between subscribe/unsubscribe based on current state
            String cookie = playerManager.getCookie();
            if (cookie == null || cookie.isEmpty()) {
                com.qinghe.music163pro.util.UiKit.toast(this, "请先登录");
                return;
            }
            if (isSubscribed) {
                com.qinghe.music163pro.util.UiKit.toast(this, "正在取消收藏...");
                MusicApiHelper.subscribePlaylist(playlistId, false, cookie,
                        new MusicApiHelper.PlaylistActionCallback() {
                    @Override
                    public void onResult(boolean success) {
                        if (success) {
                            isSubscribed = false;
                            playlistManager.removePlaylist(playlistId);
                            updateFavButton();
                            com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "已取消云端收藏");
                        } else {
                            com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "取消收藏失败");
                        }
                    }
                    @Override
                    public void onError(String message) {
                        com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "取消收藏失败: " + message);
                    }
                });
            } else {
                com.qinghe.music163pro.util.UiKit.toast(this, "正在收藏...");
                MusicApiHelper.subscribePlaylist(playlistId, true, cookie,
                        new MusicApiHelper.PlaylistActionCallback() {
                    @Override
                    public void onResult(boolean success) {
                        if (success) {
                            isSubscribed = true;
                            updateFavButton();
                            com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "已收藏到云端");
                        } else {
                            com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "收藏失败");
                        }
                    }
                    @Override
                    public void onError(String message) {
                        com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "收藏失败: " + message);
                    }
                });
            }
        } else {
            // Local mode: toggle local save
            boolean saved = playlistManager.isPlaylistSaved(playlistId);
            if (saved) {
                playlistManager.removePlaylist(playlistId);
                com.qinghe.music163pro.util.UiKit.toast(this, "已取消收藏歌单");
            } else {
                PlaylistInfo info = new PlaylistInfo(playlistId,
                        playlistName != null ? playlistName : "",
                        trackCount, creator != null ? creator : "",
                        creatorUserId, true, isLikedPlaylist ? "5" : "0");
                playlistManager.addPlaylist(info);
                com.qinghe.music163pro.util.UiKit.toast(this, "已收藏歌单");
            }
            updateFavButton();
        }
    }

    private void onDeletePlaylist() {
        if (playlistId <= 0) return;
        showConfirmDialog("确认删除", "确定从云端删除歌单「" + (playlistName != null ? playlistName : "") + "」？\n此操作不可恢复。", () -> {
            com.qinghe.music163pro.util.UiKit.toast(this, "正在删除...");
            String cookie = playerManager.getCookie();
            MusicApiHelper.deletePlaylist(playlistId, cookie,
                    new MusicApiHelper.PlaylistActionCallback() {
                @Override
                public void onResult(boolean success) {
                    if (success) {
                        playlistManager.removePlaylist(playlistId);
                        com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "已删除歌单");
                        finish();
                    } else {
                        com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "删除失败");
                    }
                }
                @Override
                public void onError(String message) {
                    com.qinghe.music163pro.util.UiKit.toast(PlaylistDetailActivity.this, "删除失败: " + message);
                }
            });
        });
    }

    /**
     * Show a confirmation dialog adapted for watch (360x320 px screen).
     */
    private void showConfirmDialog(String title, String message, Runnable onConfirm) {
        WatchConfirmDialog.show(this, title, message, onConfirm,
                WatchConfirmDialog.Options.defaultOptions());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        NetworkImageLoader.cancelAll();
    }
}
