package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MusicApiHelper;
import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;
import com.qinghe.music163pro.util.NetworkImageLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Top List Detail activity - shows songs in a specific chart.
 * Designed for watch screen (320x360 dpi).
 */
public class TopListDetailActivity extends BaseWatchActivity {

    private ListView lvSongs;
    private final List<Song> displayList = new ArrayList<>();
    private ArrayAdapter<Song> adapter;
    private MusicPlayerManager playerManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences prefs = getSharedPreferences("music163_settings", MODE_PRIVATE);
        if (prefs.getBoolean("keep_screen_on", false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        long playlistId = getIntent().getLongExtra("playlist_id", 0);
        String playlistName = getIntent().getStringExtra("playlist_name");

        playerManager = MusicPlayerManager.getInstance();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(com.qinghe.music163pro.util.UiKit.COLOR_BG_SURFACE);
        root.setPadding(px(6), px(6), px(6), px(6));

        // Title 行（2026-12-12：右侧加随机播放图标，标题从居中改为让位布局）
        android.widget.RelativeLayout titleBar = new android.widget.RelativeLayout(this);
        titleBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(playlistName != null ? playlistName : "排行榜");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(14));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, px(6));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        android.widget.RelativeLayout.LayoutParams titleLp =
                new android.widget.RelativeLayout.LayoutParams(
                        android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
                        android.widget.RelativeLayout.LayoutParams.WRAP_CONTENT);
        titleLp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
        titleLp.setMargins(0, 0, px(40), 0);
        title.setLayoutParams(titleLp);
        titleBar.addView(title);

        ImageView btnShuffle = com.qinghe.music163pro.util.ShufflePlay.button(this,
                () -> new ArrayList<>(displayList));
        android.widget.RelativeLayout.LayoutParams shuffleLp =
                new android.widget.RelativeLayout.LayoutParams(px(34), px(34));
        shuffleLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
        shuffleLp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
        btnShuffle.setLayoutParams(shuffleLp);
        titleBar.addView(btnShuffle);
        btnShuffle.setOnClickListener(v -> {
            if (com.qinghe.music163pro.util.ShufflePlay.start(
                    this, new ArrayList<>(displayList))) {
                startActivity(new Intent(this, MainActivity.class));
                finish();
            }
        });
        root.addView(titleBar);

        lvSongs = new ListView(this);
        lvSongs.setDividerHeight(1);
        lvSongs.setDivider(getResources().getDrawable(android.R.color.transparent));
        LinearLayout.LayoutParams lvParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
        lvSongs.setLayoutParams(lvParams);
        root.addView(lvSongs);

        setContentView(root);
        com.qinghe.music163pro.util.WatchBackButton.applyTitleBarInset(this, titleBar);
        com.qinghe.music163pro.util.WatchBackButton.alignTitleStart(this, title);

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
                        NetworkImageLoader.load(ivCover, song.getCoverUrl());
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
            Song song = displayList.get(position);
            List<Song> playlist = new ArrayList<>(displayList);
            playerManager.setPlaylist(playlist, position);
            playerManager.playCurrent();
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            finish();
        });

        if (playlistId > 0) {
            loadPlaylistDetail(playlistId);
        }
    }

    private void loadPlaylistDetail(long playlistId) {
        String cookie = playerManager.getCookie();
        MusicApiHelper.getPlaylistDetail(playlistId, cookie, new MusicApiHelper.PlaylistDetailCallback() {
            @Override
            public void onResult(List<Song> songs) {
                displayList.clear();
                displayList.addAll(songs);
                adapter.notifyDataSetChanged();
                if (songs.isEmpty()) {
                    com.qinghe.music163pro.util.UiKit.toast(TopListDetailActivity.this, "暂无歌曲");
                }
            }

            @Override
            public void onError(String message) {
                com.qinghe.music163pro.util.UiKit.toast(TopListDetailActivity.this, "加载失败: " + message);
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        NetworkImageLoader.cancelAll();
    }
}
