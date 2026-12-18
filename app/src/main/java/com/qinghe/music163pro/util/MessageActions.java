package com.qinghe.music163pro.util;

import android.app.Activity;
import android.content.Intent;

import com.qinghe.music163pro.activity.AlbumDetailActivity;
import com.qinghe.music163pro.activity.CommentActivity;
import com.qinghe.music163pro.activity.MainActivity;
import com.qinghe.music163pro.activity.MvDetailActivity;
import com.qinghe.music163pro.activity.PlaylistDetailActivity;
import com.qinghe.music163pro.api.MessageApiHelper;
import com.qinghe.music163pro.model.MessageCard;
import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 消息卡片 / 通知条目的点击跳转集中在这里：
 * 歌曲→播放并回到播放页；歌单→歌单详情；专辑→专辑详情；视频→MV 详情；
 * 评论通知→对应资源（歌曲评论直接进评论页）。
 */
public final class MessageActions {

    private MessageActions() {
    }

    /** 点击私信里的卡片。返回 true 表示已处理。 */
    public static boolean openCard(Activity a, MessageCard card, String cookie) {
        if (a == null || card == null || !card.isClickable()) {
            return false;
        }
        switch (card.kind) {
            case MessageCard.KIND_SONG:
                if (card.song != null && card.song.getId() > 0) {
                    playSingleAndBack(a, card.song);
                    return true;
                }
                return false;
            case MessageCard.KIND_PLAYLIST:
                openPlaylist(a, card.targetId, card.title);
                return true;
            case MessageCard.KIND_ALBUM:
                openAlbum(a, card.targetId, card.title, card.coverUrl);
                return true;
            case MessageCard.KIND_MV:
                openMv(a, card.targetId, card.title, cookie);
                return true;
            case MessageCard.KIND_RADIO:
                UiKit.toast(a, "暂不支持在手表上打开电台");
                return false;
            case MessageCard.KIND_PROGRAM:
                UiKit.toast(a, "暂不支持在手表上打开电台节目");
                return false;
            default:
                return false;
        }
    }

    /** 点击通知列表里的条目。 */
    public static boolean openNotice(Activity a, MessageApiHelper.NoticeItem item, String cookie) {
        if (a == null || item == null || item.targetKind == null || item.targetId <= 0) {
            return false;
        }
        String name = item.resourceTitle == null || item.resourceTitle.isEmpty()
                ? "网易云音乐" : item.resourceTitle;
        switch (item.targetKind) {
            case "song_comment":
                openComment(a, item.targetId, name, cookie);
                return true;
            case "playlist":
                openPlaylist(a, item.targetId, name);
                return true;
            case "album":
                openAlbum(a, item.targetId, name, "");
                return true;
            case "mv":
                openMv(a, item.targetId, name, cookie);
                return true;
            default:
                return false;
        }
    }

    private static void playSingleAndBack(Activity a, Song song) {
        MusicPlayerManager pm = MusicPlayerManager.getInstance();
        List<Song> list = new ArrayList<>();
        list.add(song);
        pm.setPlaylist(list, 0);
        pm.playCurrent();
        Intent intent = new Intent(a, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        a.startActivity(intent);
        a.finish();
    }

    private static void openPlaylist(Activity a, long id, String name) {
        Intent intent = new Intent(a, PlaylistDetailActivity.class);
        intent.putExtra("playlist_id", id);
        intent.putExtra("playlist_name", name);
        intent.putExtra("track_count", 0);
        intent.putExtra("creator", "");
        intent.putExtra("creator_user_id", 0L);
        intent.putExtra("is_liked_playlist", false);
        a.startActivity(intent);
    }

    private static void openAlbum(Activity a, long id, String name, String coverUrl) {
        Intent intent = new Intent(a, AlbumDetailActivity.class);
        intent.putExtra("album_id", id);
        intent.putExtra("album_name", name);
        intent.putExtra("album_cover_url", coverUrl);
        a.startActivity(intent);
    }

    private static void openMv(Activity a, long id, String name, String cookie) {
        Intent intent = new Intent(a, MvDetailActivity.class);
        intent.putExtra("mv_id", id);
        intent.putExtra("mv_name", name);
        intent.putExtra("cookie", cookie);
        a.startActivity(intent);
    }

    private static void openComment(Activity a, long songId, String songName, String cookie) {
        Intent intent = new Intent(a, CommentActivity.class);
        intent.putExtra("song_id", songId);
        intent.putExtra("song_name", songName);
        intent.putExtra("cookie", cookie);
        a.startActivity(intent);
    }
}
