package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.api.MusicApiHelper;
import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.MusicLog;
import com.qinghe.music163pro.util.NetworkImageLoader;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * 音乐信息页（2026-12-11 按 M3E 重做版式）。
 *
 * <p>数据来源不变（v3/song/detail、song/play/about/block/page、artist/introduction），
 * 变的是<b>组织方式</b>：原来是一长串 label:value 文本 + 彩色小节标题 + 分割线 + 缩进假标题，
 * 信息一多就分不清主次。现在按 M3E 分成三层：</p>
 * <ol>
 *   <li><b>Hero</b>：封面 / 歌曲名 / 歌手·专辑 / 胶囊标签（时长、最高音质、收费类型）；</li>
 *   <li><b>分组卡片</b>：歌曲、音质、探索、技术信息，每组一张 surfaceContainerHigh 卡片，
 *       组内只靠「标签 12sp variant ↔ 值 14sp 主体色」的层级区分，不画分割线；</li>
 *   <li><b>百科内容</b>：歌手简介、歌曲百科各块，条目用「封面 + 标题 / 副标题」的行，
 *       正好替换原来的「•」「▶」纯文本堆叠。</li>
 * </ol>
 *
 * <p>技术性字段（歌曲 ID / 专辑 ID / 歌手 ID）收进最底部一张「技术信息」卡，
 * 不再和歌曲信息混在一起 —— 这是本页「杂乱」的主因。</p>
 */
public class SongInfoActivity extends BaseWatchActivity {

    private static final String TAG = "SongInfoActivity";
    private static final String PREFS_NAME = "music163_settings";

    private long songId;
    private String songName;
    private String artistName;
    private long artistId;
    private String cookie;

    private LinearLayout contentLayout;
    private TextView tvStatus;

    private String currentBlockCode = "";
    /** 当前块收集到的歌曲（相似/推荐），点击播放时用整块作队列。 */
    private final List<Song> currentBlockSongs = new ArrayList<>();

    private boolean exploreAdded;
    private boolean artistSectionAdded;
    /** Hero 里要突出显示的那枚胶囊（当前是「最高音质」）。 */
    private String bestQuality = "";

    private int onSurface;
    private int onSurfaceVariant;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        onSurface = ThemeManager.onSurface(this);
        onSurfaceVariant = ThemeManager.onSurfaceVariant(this);

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        if (prefs.getBoolean("keep_screen_on", false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        songId = getIntent().getLongExtra("song_id", 0);
        songName = getIntent().getStringExtra("song_name");
        artistName = getIntent().getStringExtra("artist_name");
        artistId = getIntent().getLongExtra("artist_id", 0);
        cookie = getIntent().getStringExtra("cookie");

        MusicLog.op(TAG, "打开音乐信息", "songId=" + songId + " songName=" + songName);

        buildUi();
        fetchSongDetail();
    }

    // ==================== 骨架 ====================

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);

        contentLayout = new LinearLayout(this);
        contentLayout.setOrientation(LinearLayout.VERTICAL);
        contentLayout.setPadding(M3Ui.px(this, 12), 0, M3Ui.px(this, 12), M3Ui.px(this, 24));
        scroll.addView(contentLayout);
        setContentView(scroll);

        RelativeLayout titleBar = new RelativeLayout(this);
        titleBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        WatchBackButton.applyTitleBarInset(this, titleBar);

        TextView title = new TextView(this);
        title.setText("音乐信息");
        title.setTextColor(onSurface);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimensionPixelSize(R.dimen.watch_title_text_size));
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        RelativeLayout.LayoutParams titleLp = new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT);
        titleLp.addRule(RelativeLayout.CENTER_VERTICAL);
        title.setLayoutParams(titleLp);
        titleBar.addView(title);
        contentLayout.addView(titleBar);
        // 浮动返回按钮比标题行更高，留一点空隙免得压住封面左上角
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, M3Ui.px(this, 10)));
        contentLayout.addView(gap);

        tvStatus = new TextView(this);
        tvStatus.setText("加载中…");
        tvStatus.setTextColor(onSurfaceVariant);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 13));
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(0, M3Ui.px(this, 16), 0, M3Ui.px(this, 8));
        contentLayout.addView(tvStatus);
    }

    // ==================== Step 1：歌曲详情 ====================

    private void fetchSongDetail() {
        MusicApiHelper.getSongDetail(songId, cookie, new MusicApiHelper.SongDetailCallback() {
            @Override
            public void onResult(JSONObject songDetail) {
                hideStatus();
                renderSong(songDetail);
                fetchArtistDesc();
            }

            @Override
            public void onError(String message) {
                MusicLog.e(TAG, "获取歌曲详情失败: " + message);
                hideStatus();
                renderBasic();
                fetchArtistDesc();
            }
        });
    }

    private void hideStatus() {
        if (tvStatus != null) {
            tvStatus.setVisibility(View.GONE);
        }
    }

    /** 详情拿不到时的兜底：只有传进来的歌名/歌手。 */
    private void renderBasic() {
        List<String> chips = new ArrayList<>();
        chips.add(String.valueOf(songId));
        addHero(songName == null ? "未知歌曲" : songName,
                artistName == null ? "" : artistName, null, null, chips);

        LinearLayout tech = M3Ui.card(this);
        M3Ui.keyValue(tech, "歌曲 ID", String.valueOf(songId));
        addSection("技术信息", tech);

        addExploreCard();
    }

    private void renderSong(JSONObject song) {
        JSONObject al = song.optJSONObject("al");

        String name = song.optString("name", songName == null ? "" : songName);
        String albumName = al == null ? "" : al.optString("name", "");
        String coverUrl = al == null ? "" : al.optString("picUrl", "");

        // 歌手（全部）
        StringBuilder artistStr = new StringBuilder();
        JSONArray ar = song.optJSONArray("ar");
        if (ar != null) {
            for (int i = 0; i < ar.length(); i++) {
                JSONObject a = ar.optJSONObject(i);
                if (a == null) {
                    continue;
                }
                if (artistStr.length() > 0) {
                    artistStr.append(" / ");
                }
                artistStr.append(a.optString("name", ""));
                if (i == 0 && artistId <= 0) {
                    artistId = a.optLong("id", 0);
                }
            }
        }
        if (artistStr.length() == 0 && artistName != null) {
            artistStr.append(artistName);
        }

        // 时长 / 收费 / 音质：进 Hero 的胶囊
        long dt = song.optLong("dt", 0);
        String duration = "";
        if (dt > 0) {
            long totalSec = dt / 1000;
            duration = String.format(Locale.getDefault(), "%d:%02d", totalSec / 60, totalSec % 60);
        }
        JSONObject hr = song.optJSONObject("hr");
        JSONObject sq = song.optJSONObject("sq");
        JSONObject h = song.optJSONObject("h");
        JSONObject m = song.optJSONObject("m");
        JSONObject l = song.optJSONObject("l");
        String bestQuality = hr != null ? "Hi-Res" : sq != null ? "无损" : h != null ? "高品质"
                : m != null ? "标准" : l != null ? "低品质" : "";
        this.bestQuality = bestQuality;

        List<String> chips = new ArrayList<>();
        if (!duration.isEmpty()) {
            chips.add(duration);
        }
        if (!bestQuality.isEmpty()) {
            chips.add(bestQuality);
        }
        String feeText = feeText(song.optInt("fee", -1));
        if (!feeText.isEmpty()) {
            chips.add(feeText);
        }
        addHero(name, artistStr.toString(), albumName, coverUrl, chips);

        // ── 歌曲 ──
        LinearLayout songCard = M3Ui.card(this);
        JSONArray alia = song.optJSONArray("alia");
        if (alia != null && alia.length() > 0) {
            StringBuilder aliases = new StringBuilder();
            for (int i = 0; i < alia.length(); i++) {
                String one = alia.optString(i, "");
                if (one == null || one.isEmpty()) {
                    continue;
                }
                if (aliases.length() > 0) {
                    aliases.append(" / ");
                }
                aliases.append(one);
            }
            M3Ui.keyValue(songCard, "别名", aliases.toString());
        }
        long publishTime = song.optLong("publishTime", 0);
        if (publishTime > 0) {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
            M3Ui.keyValue(songCard, "发行", sdf.format(new Date(publishTime)));
        }
        int cd = song.optInt("cd", 0);
        int no = song.optInt("no", 0);
        if (cd > 1 || no > 1) {
            String disc = "Disc " + Math.max(cd, 1) + " · No." + Math.max(no, 1);
            M3Ui.keyValue(songCard, "碟 / 曲", disc);
        }
        double pop = song.optDouble("pop", 0);
        if (pop > 0) {
            M3Ui.keyValue(songCard, "热度", String.valueOf(Math.round(pop)));
        }
        long mv = song.optLong("mv", 0);
        if (mv > 0) {
            M3Ui.keyValue(songCard, "MV", "有（ID " + mv + "）");
        }
        addSection("歌曲", songCard);

        // ── 音质 ──
        LinearLayout qualityCard = M3Ui.card(this);
        addQualityRow(qualityCard, "Hi-Res", hr);
        addQualityRow(qualityCard, "无损", sq);
        addQualityRow(qualityCard, "高品质", h);
        addQualityRow(qualityCard, "标准", m);
        addQualityRow(qualityCard, "低品质", l);
        addSection("音质", qualityCard);

        addExploreCard();

        // ── 技术信息（原来和歌曲信息混在一起，是「杂乱」的主因）──
        LinearLayout techCard = M3Ui.card(this);
        M3Ui.keyValue(techCard, "歌曲 ID", String.valueOf(song.optLong("id", songId)));
        if (al != null) {
            long albumId = al.optLong("id", 0);
            if (albumId > 0) {
                M3Ui.keyValue(techCard, "专辑 ID", String.valueOf(albumId));
            }
        }
        if (artistId > 0) {
            M3Ui.keyValue(techCard, "歌手 ID", String.valueOf(artistId));
        }
        addSection("技术信息", techCard);
    }

    private String feeText(int fee) {
        switch (fee) {
            case 0:
                return "免费";
            case 1:
                return "VIP";
            case 4:
                return "付费专辑";
            case 8:
                return "免费(低音质)";
            default:
                return "";
        }
    }

    // ==================== Hero / 卡片构件 ====================

    private void addHero(String name, String artist, String album, String coverUrl,
                         List<String> chips) {
        LinearLayout card = M3Ui.card(this);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(M3Ui.px(this, 12), M3Ui.px(this, 14),
                M3Ui.px(this, 12), M3Ui.px(this, 14));

        if (coverUrl != null && !coverUrl.isEmpty()) {
            ImageView cover = new ImageView(this);
            // 2026-12-11：封面按「改版前」的观感放大（原来 300 设计单位≈整屏宽），
            // 这里用 258 留出卡片左右留白，视觉上仍是大幅封面。
            int size = M3Ui.px(this, 258);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ThemeManager.surfaceContainer(this));
            bg.setCornerRadius(UiKit.cardRadiusPx(this));
            cover.setBackground(bg);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.bottomMargin = M3Ui.px(this, 10);
            cover.setLayoutParams(lp);
            NetworkImageLoader.load(cover, coverUrl);
            card.addView(cover);
        }

        TextView tvName = new TextView(this);
        tvName.setText(name == null ? "未知歌曲" : name);
        tvName.setTextColor(onSurface);
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 18));
        tvName.setTypeface(tvName.getTypeface(), Typeface.BOLD);
        tvName.setGravity(Gravity.CENTER);
        card.addView(tvName);

        StringBuilder sub = new StringBuilder();
        if (artist != null && !artist.isEmpty()) {
            sub.append(artist);
        }
        if (album != null && !album.isEmpty()) {
            if (sub.length() > 0) {
                sub.append(" · ");
            }
            sub.append(album);
        }
        if (sub.length() > 0) {
            TextView tvSub = new TextView(this);
            tvSub.setText(sub.toString());
            tvSub.setTextColor(onSurfaceVariant);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 13));
            tvSub.setGravity(Gravity.CENTER);
            tvSub.setPadding(M3Ui.px(this, 2), M3Ui.px(this, 4),
                    M3Ui.px(this, 2), M3Ui.px(this, 2));
            card.addView(tvSub);
        }

        if (chips != null && !chips.isEmpty()) {
            LinearLayout row = M3Ui.chipRow(this, Gravity.CENTER_HORIZONTAL);
            for (String chip : chips) {
                // 只有音质那枚用主色（它是「这首歌能听到什么」的关键结论），其余中性
                row.addView(M3Ui.chip(this, chip, chip.equals(bestQuality)));
            }
            card.addView(row);
        }

        contentLayout.addView(card);
    }

    /** 只有填了内容才把「组标题 + 卡片」放上去。 */
    private void addSection(String label, LinearLayout card) {
        if (card == null || card.getChildCount() == 0) {
            return;
        }
        contentLayout.addView(M3Ui.sectionLabel(this, label));
        contentLayout.addView(card);
    }

    private void addQualityRow(LinearLayout card, String label, JSONObject quality) {
        if (quality == null) {
            return;
        }
        long br = quality.optLong("br", 0);
        long size = quality.optLong("size", 0);
        StringBuilder value = new StringBuilder();
        if (br > 0) {
            value.append(br / 1000).append("kbps");
        }
        if (size > 0) {
            if (value.length() > 0) {
                value.append(" · ");
            }
            value.append(String.format(Locale.getDefault(), "%.1fMB", size / (1024.0 * 1024.0)));
        }
        M3Ui.keyValue(card, label, value.length() > 0 ? value.toString() : "支持");
    }

    /** 「探索」卡：查看歌手主页 / 相似歌曲，两行可点。 */
    private void addExploreCard() {
        if (exploreAdded) {
            return;
        }
        LinearLayout card = M3Ui.card(this);
        card.setPadding(M3Ui.px(this, 6), M3Ui.px(this, 4),
                M3Ui.px(this, 6), M3Ui.px(this, 4));
        if (artistId > 0) {
            LinearLayout row = M3Ui.clickableRow(this, "查看歌手主页", "百科、简介与热门歌曲");
            row.setOnClickListener(v -> openArtistPage());
            card.addView(row);
        }
        if (songId > 0) {
            LinearLayout row = M3Ui.clickableRow(this, "相似歌曲", "按当前这首歌找同类");
            row.setOnClickListener(v -> openSimilarSongs());
            card.addView(row);
        }
        exploreAdded = true;
        addSection("探索", card);
    }

    // ==================== Step 2：歌手百科 ====================

    private void fetchArtistDesc() {
        if (artistId <= 0) {
            MusicLog.d(TAG, "无歌手ID，跳过歌手百科请求");
            fetchSongWiki();
            return;
        }

        LinearLayout card = M3Ui.card(this);
        TextView loading = M3Ui.body(card, "加载歌手百科…");
        addSection("歌手百科", card);
        artistSectionAdded = true;

        MusicLog.op(TAG, "请求歌手百科", "artistId=" + artistId);
        MusicApiHelper.getArtistDesc(artistId, cookie, new MusicApiHelper.ArtistDescCallback() {
            @Override
            public void onResult(String briefDesc, JSONArray introduction) {
                MusicLog.d(TAG, "歌手百科返回: briefDesc长度=" + (briefDesc != null ? briefDesc.length() : 0)
                        + " introduction段数=" + (introduction != null ? introduction.length() : 0));
                card.removeView(loading);
                fillArtistDesc(card, briefDesc, introduction);
                fetchSongWiki();
            }

            @Override
            public void onError(String message) {
                MusicLog.e(TAG, "歌手百科获取失败: " + message);
                loading.setText("歌手百科加载失败");
                fetchSongWiki();
            }
        });
    }

    private void fillArtistDesc(LinearLayout card, String briefDesc, JSONArray introduction) {
        boolean any = false;
        if (briefDesc != null && !briefDesc.isEmpty()) {
            M3Ui.body(card, briefDesc);
            any = true;
        }
        if (introduction != null && introduction.length() > 0) {
            for (int i = 0; i < introduction.length(); i++) {
                JSONObject section = introduction.optJSONObject(i);
                if (section == null) {
                    continue;
                }
                String ti = section.optString("ti", "");
                String txt = section.optString("txt", "");
                if (!ti.isEmpty()) {
                    if (any) {
                        card.addView(M3Ui.gap(this, 6));
                    }
                    M3Ui.cardTitle(card, ti);
                }
                if (!txt.isEmpty()) {
                    M3Ui.body(card, txt);
                }
                any = true;
            }
        }
        if (!any) {
            M3Ui.body(card, "暂无歌手百科");
        }
    }

    // ==================== Step 3：歌曲百科 ====================

    private void fetchSongWiki() {
        MusicApiHelper.getSongWikiSummary(songId, cookie, new MusicApiHelper.SongWikiCallback() {
            @Override
            public void onResult(JSONObject wikiJson) {
                parseSongWiki(wikiJson);
            }

            @Override
            public void onError(String message) {
                MusicLog.e(TAG, "歌曲百科加载失败: " + message);
            }
        });
    }

    private void parseSongWiki(JSONObject wikiJson) {
        try {
            if (wikiJson.optInt("code") != 200) {
                return;
            }
            JSONObject data = wikiJson.optJSONObject("data");
            if (data == null) {
                return;
            }
            JSONArray blocks = data.optJSONArray("blocks");
            if (blocks == null || blocks.length() == 0) {
                return;
            }
            currentBlockSongs.clear();
            for (int i = 0; i < blocks.length(); i++) {
                JSONObject block = blocks.optJSONObject(i);
                if (block != null) {
                    renderWikiBlock(block);
                }
            }
        } catch (Exception e) {
            MusicLog.e(TAG, "解析歌曲百科失败", e);
        }
    }

    private void renderWikiBlock(JSONObject block) {
        currentBlockCode = block.optString("code", "");
        String title = blockTitle(currentBlockCode);

        LinearLayout card = M3Ui.card(this);

        JSONObject blockUiElement = block.optJSONObject("uiElement");
        if (blockUiElement != null) {
            renderUiElement(card, blockUiElement);
        }

        JSONArray creatives = block.optJSONArray("creatives");
        if (creatives != null) {
            for (int c = 0; c < creatives.length(); c++) {
                JSONObject creative = creatives.optJSONObject(c);
                if (creative == null) {
                    continue;
                }
                String headline = creative.optString("headline", "");
                String desc = creative.optString("desc", "");
                if (!headline.isEmpty()) {
                    M3Ui.cardTitle(card, headline);
                }
                if (!desc.isEmpty()) {
                    M3Ui.body(card, desc);
                }
                JSONObject creativeUi = creative.optJSONObject("uiElement");
                if (creativeUi != null) {
                    renderUiElement(card, creativeUi);
                }
                JSONArray resources = creative.optJSONArray("resources");
                if (resources != null) {
                    for (int r = 0; r < resources.length(); r++) {
                        JSONObject resource = resources.optJSONObject(r);
                        if (resource != null) {
                            renderResource(card, resource);
                        }
                    }
                }
            }
        }

        JSONObject extInfo = block.optJSONObject("extInfo");
        if (extInfo != null && (creatives == null || creatives.length() == 0)) {
            renderExtInfo(card, extInfo);
        }

        addSection(title, card);
    }

    private String blockTitle(String blockCode) {
        if (blockCode == null || blockCode.isEmpty()) {
            return "其他信息";
        }
        switch (blockCode) {
            case "SONG_PLAY_ABOUT_SONG_BASIC":
            case "SONG_PLAY_ABOUT_SONG_BLOCK":
            case "SONG_PLAY_ABOUT_SONG_WIKI":
                return "歌曲简介";
            case "SONG_PLAY_ABOUT_SIMILAR_SONG":
            case "SONG_PLAY_ABOUT_SIMILAR_SONG_BLOCK":
                return "相似歌曲";
            case "SONG_PLAY_ABOUT_REC_SONG":
                return "推荐歌曲";
            case "SONG_PLAY_ABOUT_RELATED_PLAYLIST":
            case "SONG_PLAY_ABOUT_PLAYLIST_BLOCK":
                return "相关歌单";
            case "SONG_PLAY_ABOUT_MUSIC_MEMORY":
            case "SONG_PLAY_ABOUT_MEMORY_BLOCK":
                return "回忆坐标";
            case "SONG_PLAY_ABOUT_MUSIC_SONG_GRADE":
                return "歌曲评分";
            case "SONG_PLAY_ABOUT_ARTIST":
            case "SONG_PLAY_ABOUT_ARTIST_BLOCK":
                return "相关歌手";
            case "SONG_PLAY_ABOUT_ALBUM":
            case "SONG_PLAY_ABOUT_ALBUM_BLOCK":
                return "所属专辑";
            case "SONG_PLAY_ABOUT_TOPIC":
                return "相关话题";
            case "SONG_PLAY_ABOUT_RELATED_CREATION":
                return "相关创作";
            default:
                return blockCode.replace("SONG_PLAY_ABOUT_", "")
                        .replace("_BLOCK", "")
                        .replace("_", " ");
        }
    }

    private void renderUiElement(LinearLayout card, JSONObject uiElement) {
        JSONObject mainTitle = uiElement.optJSONObject("mainTitle");
        if (mainTitle != null) {
            String title = mainTitle.optString("title", "");
            if (!title.isEmpty()) {
                M3Ui.cardTitle(card, title);
            }
        }
        JSONObject subTitle = uiElement.optJSONObject("subTitle");
        if (subTitle != null) {
            String title = subTitle.optString("title", "");
            if (!title.isEmpty()) {
                M3Ui.body(card, title);
            }
        }
        JSONArray subTitles = uiElement.optJSONArray("subTitles");
        if (subTitles != null) {
            for (int i = 0; i < subTitles.length(); i++) {
                JSONObject st = subTitles.optJSONObject(i);
                if (st == null) {
                    continue;
                }
                String title = st.optString("title", "");
                if (!title.isEmpty()) {
                    M3Ui.body(card, title);
                }
            }
        }
        String description = uiElement.optString("description", "");
        if (!description.isEmpty()) {
            M3Ui.body(card, description);
        }
    }

    private void renderExtInfo(LinearLayout card, JSONObject extInfo) {
        try {
            JSONArray songs = extInfo.optJSONArray("songs");
            if (songs != null) {
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject song = songs.optJSONObject(i);
                    if (song == null) {
                        continue;
                    }
                    String sName = song.optString("name", "");
                    JSONArray ar = song.optJSONArray("ar");
                    if (ar == null) {
                        ar = song.optJSONArray("artists");
                    }
                    String sArtist = "";
                    if (ar != null && ar.length() > 0) {
                        JSONObject a0 = ar.optJSONObject(0);
                        if (a0 != null) {
                            sArtist = a0.optString("name", "");
                        }
                    }
                    long sId = song.optLong("id", 0);
                    if (sName.isEmpty() || sId <= 0) {
                        continue;
                    }
                    final Song s = new Song(sId, sName, sArtist, "");
                    final List<Song> queue = new ArrayList<>();
                    queue.add(s);
                    LinearLayout row = M3Ui.clickableRow(this, sName, sArtist);
                    row.setOnClickListener(v -> playList(queue, 0));
                    card.addView(row);
                }
                return;
            }

            JSONArray playlists = extInfo.optJSONArray("playlists");
            if (playlists != null) {
                for (int i = 0; i < playlists.length(); i++) {
                    JSONObject pl = playlists.optJSONObject(i);
                    if (pl == null) {
                        continue;
                    }
                    String plName = pl.optString("name", "");
                    if (plName.isEmpty()) {
                        continue;
                    }
                    int playCount = pl.optInt("playCount", 0);
                    final long plId = pl.optLong("id", 0);
                    final int trackCount = pl.optInt("trackCount", 0);
                    LinearLayout row = M3Ui.clickableRow(this, plName,
                            playCount > 0 ? formatCount(playCount) + " 次播放" : "");
                    if (plId > 0) {
                        row.setOnClickListener(v -> openPlaylistDetail(plId, plName, trackCount, ""));
                    }
                    card.addView(row);
                }
                return;
            }

            String text = extInfo.optString("text", "");
            if (!text.isEmpty()) {
                M3Ui.body(card, text);
                return;
            }

            Iterator<String> keys = extInfo.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object val = extInfo.opt(key);
                if (val == null) {
                    continue;
                }
                String valStr = val.toString();
                if (valStr.isEmpty() || "null".equals(valStr)
                        || valStr.startsWith("{") || valStr.startsWith("[")
                        || valStr.length() > 300) {
                    continue;
                }
                M3Ui.body(card, valStr);
            }
        } catch (Exception e) {
            MusicLog.e(TAG, "解析 extInfo 失败", e);
        }
    }

    /** 单条百科资源：封面 + 标题 / 副标题；按块类型决定点击行为。 */
    private void renderResource(LinearLayout card, JSONObject resource) {
        JSONObject resInfo = resource.optJSONObject("resourceInfo");
        JSONObject resUi = resource.optJSONObject("uiElement");

        if (resInfo == null && resUi == null) {
            return;
        }

        String coverUrl = "";
        if (resUi != null) {
            JSONArray images = resUi.optJSONArray("images");
            if (images != null && images.length() > 0) {
                JSONObject img0 = images.optJSONObject(0);
                if (img0 != null) {
                    coverUrl = img0.optString("imageUrl", img0.optString("url", ""));
                }
            }
            if (coverUrl.isEmpty()) {
                JSONObject image = resUi.optJSONObject("image");
                if (image != null) {
                    coverUrl = image.optString("imageUrl", image.optString("url", ""));
                }
            }
        }
        if (coverUrl.isEmpty() && resInfo != null) {
            JSONObject al = resInfo.optJSONObject("al");
            if (al != null) {
                coverUrl = al.optString("picUrl", "");
            }
            if (coverUrl.isEmpty()) {
                coverUrl = resInfo.optString("picUrl", resInfo.optString("coverImgUrl", ""));
            }
        }
        String nameParam = resInfo != null ? resInfo.optString("name", "") : "";
        if (nameParam.isEmpty() && resUi != null) {
            JSONObject mt = resUi.optJSONObject("mainTitle");
            if (mt != null) {
                nameParam = mt.optString("title", "");
            }
        }
        String title = nameParam.isEmpty() ? "" : nameParam;
        String subtitle = "";
        if (resInfo != null) {
            JSONArray artists = resInfo.optJSONArray("ar");
            if (artists == null) {
                artists = resInfo.optJSONArray("artist");
            }
            if (artists == null) {
                artists = resInfo.optJSONArray("artists");
            }
            if (artists != null && artists.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int a = 0; a < artists.length(); a++) {
                    JSONObject art = artists.optJSONObject(a);
                    if (art == null) {
                        continue;
                    }
                    if (sb.length() > 0) {
                        sb.append(" / ");
                    }
                    sb.append(art.optString("name", ""));
                }
                subtitle = sb.toString();
            }
            JSONObject album = resInfo.optJSONObject("album");
            if (album == null) {
                album = resInfo.optJSONObject("al");
            }
            if (album != null) {
                String albumName = album.optString("name", "");
                if (!albumName.isEmpty()) {
                    subtitle = subtitle.isEmpty() ? albumName : subtitle + " · " + albumName;
                }
            }
        }
        if (title.isEmpty()) {
            title = subtitle.isEmpty() ? "未命名" : subtitle;
        }

        LinearLayout row = buildMediaRow(title, subtitle, coverUrl);

        boolean isSongBlock = currentBlockCode.contains("SIMILAR_SONG")
                || currentBlockCode.contains("REC_SONG");
        boolean isPlaylistBlock = currentBlockCode.contains("PLAYLIST");

        if (isSongBlock) {
            long resId = resInfo != null ? resInfo.optLong("id", 0) : 0;
            if (resId <= 0) {
                resId = parseResourceId(resource);
            }
            if (resId > 0) {
                currentBlockSongs.add(new Song(resId, title, subtitle, ""));
                final int idx = currentBlockSongs.size() - 1;
                row.setClickable(true);
                row.setOnClickListener(v -> playList(currentBlockSongs, idx));
            }
        } else if (isPlaylistBlock) {
            long plId = resInfo != null ? resInfo.optLong("id", 0) : 0;
            if (plId <= 0) {
                plId = parseResourceId(resource);
            }
            final long finalId = plId;
            final String finalName = title;
            if (finalId > 0) {
                row.setClickable(true);
                row.setOnClickListener(v -> openPlaylistDetail(finalId, finalName, 0, ""));
            }
        }
        card.addView(row);
    }

    /** 封面 + 标题 / 副标题的行（封面只在有 URL 时占位）。 */
    private LinearLayout buildMediaRow(String title, String subtitle, String coverUrl) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_row_transparent_ripple);
        row.setPadding(M3Ui.px(this, 4), M3Ui.px(this, 6),
                M3Ui.px(this, 4), M3Ui.px(this, 6));

        if (coverUrl != null && !coverUrl.isEmpty()) {
            ImageView iv = new ImageView(this);
            int size = M3Ui.px(this, 40);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ThemeManager.surfaceContainer(this));
            bg.setCornerRadius(M3Ui.px(this, 10));
            iv.setBackground(bg);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(M3Ui.px(this, 10));
            iv.setLayoutParams(lp);
            NetworkImageLoader.loadThumb(iv, coverUrl);
            row.addView(iv);
        }

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(onSurface);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 16));
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        column.addView(tvTitle);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(this);
            tvSub.setText(subtitle);
            tvSub.setTextColor(onSurfaceVariant);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 12));
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            column.addView(tvSub);
        }
        row.addView(column);
        return row;
    }

    private String formatCount(int count) {
        if (count >= 100000000) {
            return String.format(Locale.getDefault(), "%.1f亿", count / 100000000.0);
        } else if (count >= 10000) {
            return String.format(Locale.getDefault(), "%.1f万", count / 10000.0);
        }
        return String.valueOf(count);
    }

    private long parseResourceId(JSONObject resource) {
        long id = resource.optLong("id", 0);
        if (id > 0) {
            return id;
        }
        String rid = resource.optString("resourceId", "");
        if (!rid.isEmpty()) {
            try {
                return Long.parseLong(rid);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    // ==================== 跳转 ====================

    private void playList(List<Song> list, int index) {
        if (list.isEmpty() || index < 0 || index >= list.size()) {
            return;
        }
        MusicPlayerManager.getInstance().setPlaylist(new ArrayList<>(list), index);
        MusicPlayerManager.getInstance().playCurrent();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    private void openPlaylistDetail(long playlistId, String name, int trackCount, String creator) {
        Intent intent = new Intent(this, PlaylistDetailActivity.class);
        intent.putExtra("playlist_id", playlistId);
        intent.putExtra("playlist_name", name != null ? name : "");
        intent.putExtra("track_count", trackCount);
        intent.putExtra("creator", creator != null ? creator : "");
        startActivity(intent);
    }

    private void openArtistPage() {
        Intent intent = new Intent(this, ArtistDetailActivity.class);
        intent.putExtra("artist_id", artistId);
        intent.putExtra("artist_name", artistName);
        startActivity(intent);
    }

    private void openSimilarSongs() {
        Intent intent = new Intent(this, SimilarActivity.class);
        intent.putExtra("mode", SimilarActivity.MODE_SONG);
        intent.putExtra("id", songId);
        intent.putExtra("title", songName == null ? "" : songName);
        startActivity(intent);
    }
}
