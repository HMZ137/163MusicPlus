package com.qinghe.music163pro.model;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 网易云私信/通知里「JSON 卡片消息」的统一模型。
 *
 * <p>私信里的 {@code msg} 字段是一段 JSON 字符串（会话列表的 {@code lastMsg} 还多包了一层），
 * 不同分享类型（单曲 / 歌单 / 专辑 / 电台 / 视频）放在不同的键里：
 * {@code song} / {@code playlist} / {@code album} / {@code djRadio} / {@code mv} ……
 * 这里统一解析成卡片，UI 只认 {@link #kind} 与展示字段，点击时再按类型跳转。</p>
 *
 * <p>解析原则：<b>先看有没有资源对象，再看数字 type</b>。B 站/网易的 type 枚举改过多次，
 * 但对象键名很稳定；认不出的类型一律降级成纯文本，不丢消息。</p>
 */
public class MessageCard {

    public static final int KIND_TEXT = 0;
    public static final int KIND_SONG = 1;
    public static final int KIND_PLAYLIST = 2;
    public static final int KIND_ALBUM = 3;
    public static final int KIND_RADIO = 4;
    public static final int KIND_PROGRAM = 5;
    public static final int KIND_MV = 6;
    public static final int KIND_UNKNOWN = 7;

    /** 卡片类型。 */
    public int kind = KIND_TEXT;
    /** 原始 type 数字（调试用）。 */
    public int rawType;
    /** 纯文本内容（文本消息 / 兜底文案）。 */
    public String rawText = "";
    /** 卡片小标签：单曲 / 歌单 / 专辑 / 电台 / 节目 / 视频。 */
    public String tag = "";
    public String title = "";
    public String subtitle = "";
    public String coverUrl = "";
    /** 目标资源 id（歌曲 / 歌单 / 专辑 / 电台 / 节目 / MV）。 */
    public long targetId;
    /** 歌曲卡片解析出的完整 Song，可直接播放。 */
    public Song song;

    private MessageCard() {
    }

    // ==================== 解析 ====================

    public static MessageCard parse(String raw) {
        MessageCard card = new MessageCard();
        if (raw == null) {
            return card;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return card;
        }
        if (!s.startsWith("{")) {
            card.rawText = s;
            return card;
        }
        JSONObject outer;
        try {
            outer = new JSONObject(s);
        } catch (Exception e) {
            card.rawText = s;
            return card;
        }

        // 会话列表的 lastMsg 多包了一层：{"msgId":..,"msg":"<消息体 JSON 字符串>","time":..}
        JSONObject j = outer;
        if (!hasResource(outer)) {
            String inner = outer.optString("msg", "");
            if (inner != null && inner.trim().startsWith("{")) {
                try {
                    JSONObject ij = new JSONObject(inner);
                    if (hasResource(ij) || ij.has("type")) {
                        j = ij;
                    }
                } catch (Exception ignored) {
                }
            }
        }

        card.rawType = j.optInt("type", 0);
        // 卡片消息的 title（如「分享单曲」）是卡片标签，不是正文；正文只取 msg/content
        card.rawText = pickBody(j);
        card.tag = j.optString("title", "");

        // 1) 单曲
        JSONObject songObj = j.optJSONObject("song");
        if (songObj != null && songObj.optLong("id", 0) > 0) {
            card.kind = KIND_SONG;
            card.tag = "单曲";
            card.song = parseSong(songObj);
            card.targetId = card.song.getId();
            card.title = card.song.getName();
            String artist = card.song.getArtist();
            card.subtitle = artist;
            card.coverUrl = card.song.getCoverUrl();
            if (card.subtitle.isEmpty()) {
                card.subtitle = card.song.getAlbum();
            }
            return card;
        }

        // 2) 歌单
        JSONObject playlist = firstObject(j, "playlist", "resource");
        if (playlist != null && playlist.optLong("id", 0) > 0
                && (j.has("playlist") || j.optInt("type", 0) == 3)) {
            card.kind = KIND_PLAYLIST;
            card.tag = "歌单";
            card.targetId = playlist.optLong("id", 0);
            card.title = nonEmpty(playlist.optString("name", ""), "歌单");
            card.coverUrl = firstUrl(playlist, "coverImgUrl", "coverUrl", "picUrl", "imgUrl");
            JSONObject creator = playlist.optJSONObject("creator");
            String creatorName = creator == null ? "" : creator.optString("nickname", "");
            int count = playlist.optInt("trackCount", 0);
            StringBuilder sb = new StringBuilder();
            if (!creatorName.isEmpty()) {
                sb.append(creatorName);
            }
            if (count > 0) {
                if (sb.length() > 0) {
                    sb.append(" · ");
                }
                sb.append(count).append(" 首");
            }
            card.subtitle = sb.toString();
            return card;
        }

        // 3) 专辑
        JSONObject album = j.optJSONObject("album");
        if (album != null && album.optLong("id", 0) > 0) {
            card.kind = KIND_ALBUM;
            card.tag = "专辑";
            card.targetId = album.optLong("id", 0);
            card.title = nonEmpty(album.optString("name", ""), "专辑");
            card.coverUrl = firstUrl(album, "picUrl", "blurPicUrl", "coverUrl");
            String artistName = artistNameOf(album.optJSONObject("artist"));
            if (artistName.isEmpty()) {
                artistName = joinArtists(album.optJSONArray("artists"));
            }
            card.subtitle = artistName;
            return card;
        }

        // 4) 电台 / 节目
        JSONObject radio = firstObject(j, "djRadio", "radio");
        if (radio != null && radio.optLong("id", 0) > 0) {
            card.kind = KIND_RADIO;
            card.tag = "电台";
            card.targetId = radio.optLong("id", 0);
            card.title = nonEmpty(radio.optString("name", ""), "电台");
            card.coverUrl = firstUrl(radio, "picUrl", "coverUrl", "coverImgUrl");
            card.subtitle = radio.optString("desc", "");
            return card;
        }
        JSONObject program = firstObject(j, "djProgram", "program");
        if (program != null && program.optLong("id", 0) > 0) {
            card.kind = KIND_PROGRAM;
            card.tag = "节目";
            card.targetId = program.optLong("id", 0);
            card.title = nonEmpty(program.optString("name", ""), "电台节目");
            card.coverUrl = firstUrl(program, "coverUrl", "picUrl", "coverImgUrl");
            card.subtitle = program.optString("description", "");
            return card;
        }

        // 5) MV / 视频
        JSONObject mv = firstObject(j, "mv", "video", "mlog");
        if (mv != null && mv.optLong("id", 0) > 0) {
            card.kind = KIND_MV;
            card.tag = "视频";
            card.targetId = mv.optLong("id", 0);
            card.title = nonEmpty(firstNonEmpty(mv.optString("name"), mv.optString("title")), "视频");
            card.coverUrl = firstUrl(mv, "cover", "coverUrl", "picUrl", "imgUrl");
            String creator = artistNameOf(mv.optJSONObject("creator"));
            if (creator.isEmpty()) {
                creator = artistNameOf(mv.optJSONObject("artist"));
            }
            card.subtitle = creator;
            return card;
        }

        // 6) 纯文本 / 未知类型
        card.rawText = pickText(j);
        if (card.rawText.isEmpty()) {
            card.kind = KIND_UNKNOWN;
            if (card.tag.isEmpty()) {
                card.tag = "消息";
            }
        } else {
            card.kind = KIND_TEXT;
        }
        return card;
    }

    /** 卡片附带的正文（不含 title，title 是「分享单曲」这种卡片标签）。 */
    private static String pickBody(JSONObject j) {
        return pickFrom(j, new String[]{"msg", "content", "pushMsg"});
    }

    /** 读文本消息的正文：依次取 msg / content / pushMsg / title。 */
    private static String pickText(JSONObject j) {
        return pickFrom(j, new String[]{"msg", "content", "pushMsg", "title", "desc"});
    }

    private static String pickFrom(JSONObject j, String[] keys) {
        for (String k : keys) {
            String v = j.optString(k, "");
            if (v != null) {
                v = v.trim();
                // msg 是嵌套 JSON 时不算正文
                if (v.startsWith("{") && v.endsWith("}") && v.contains("\"type\"")) {
                    continue;
                }
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        return "";
    }

    private static boolean hasResource(JSONObject j) {
        if (j == null) {
            return false;
        }
        return idOf(firstObject(j, "song")) > 0
                || idOf(firstObject(j, "playlist")) > 0
                || idOf(firstObject(j, "album")) > 0
                || idOf(firstObject(j, "djRadio", "radio")) > 0
                || idOf(firstObject(j, "djProgram", "program")) > 0
                || idOf(firstObject(j, "mv", "video", "mlog")) > 0;
    }

    private static long idOf(JSONObject o) {
        return o == null ? 0 : o.optLong("id", 0);
    }

    private static JSONObject firstObject(JSONObject j, String... keys) {
        for (String k : keys) {
            JSONObject o = j.optJSONObject(k);
            if (o != null) {
                return o;
            }
        }
        return null;
    }

    private static String firstUrl(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (v != null && !v.trim().isEmpty()) {
                String out = v.trim();
                if (out.startsWith("http://")) {
                    out = "https://" + out.substring("http://".length());
                }
                return out;
            }
        }
        return "";
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.trim().isEmpty()) {
            return a;
        }
        return b == null ? "" : b;
    }

    private static String nonEmpty(String s, String fallback) {
        return (s == null || s.trim().isEmpty()) ? fallback : s.trim();
    }

    // ==================== 歌曲对象 → Song ====================

    private static Song parseSong(JSONObject songObj) {
        long id = songObj.optLong("id", 0);
        String name = songObj.optString("name", "");
        String artist = joinArtists(songObj.optJSONArray("artists"));
        JSONObject album = songObj.optJSONObject("album");
        String albumName = album == null ? "" : album.optString("name", "");
        Song song = new Song(id, name, artist, albumName);
        if (album != null) {
            song.setAlbumId(album.optLong("id", 0));
            song.setCoverUrl(firstUrl(album, "picUrl", "blurPicUrl"));
        }
        song.setFee(songObj.optInt("fee", 0));
        String transName = songObj.optString("transName", "");
        if (transName == null || transName.trim().isEmpty()) {
            JSONArray transNames = songObj.optJSONArray("transNames");
            if (transNames != null && transNames.length() > 0) {
                transName = transNames.optString(0, "");
            }
        }
        song.setTransName(transName);
        return song;
    }

    private static String artistNameOf(JSONObject artist) {
        if (artist == null) {
            return "";
        }
        String n = artist.optString("name", "");
        return n == null ? "" : n.trim();
    }

    private static String joinArtists(JSONArray artists) {
        if (artists == null || artists.length() == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < artists.length(); i++) {
            JSONObject a = artists.optJSONObject(i);
            String n = a == null ? "" : a.optString("name", "");
            if (n == null || n.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("/");
            }
            sb.append(n.trim());
        }
        return sb.toString();
    }

    // ==================== 展示 ====================

    /** 会话列表里的一行预览。 */
    public String preview() {
        String line;
        switch (kind) {
            case KIND_SONG:
                line = "[单曲] " + title + (subtitle.isEmpty() ? "" : " - " + subtitle);
                break;
            case KIND_PLAYLIST:
                line = "[歌单] " + title;
                break;
            case KIND_ALBUM:
                line = "[专辑] " + title + (subtitle.isEmpty() ? "" : " - " + subtitle);
                break;
            case KIND_RADIO:
                line = "[电台] " + title;
                break;
            case KIND_PROGRAM:
                line = "[节目] " + title;
                break;
            case KIND_MV:
                line = "[视频] " + title;
                break;
            case KIND_UNKNOWN:
                line = rawText.isEmpty() ? "[消息]" : rawText;
                break;
            case KIND_TEXT:
            default:
                line = rawText.isEmpty() ? "" : rawText;
                break;
        }
        line = line.replace('\n', ' ').replace('\r', ' ').trim();
        if (line.length() > 60) {
            line = line.substring(0, 60) + "…";
        }
        return line;
    }

    /** 卡片是否可点击跳转。 */
    public boolean isClickable() {
        if (targetId <= 0) {
            return false;
        }
        return kind == KIND_SONG || kind == KIND_PLAYLIST || kind == KIND_ALBUM
                || kind == KIND_RADIO || kind == KIND_PROGRAM || kind == KIND_MV;
    }
}
