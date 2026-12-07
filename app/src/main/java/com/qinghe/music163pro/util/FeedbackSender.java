package com.qinghe.music163pro.util;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;

import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 意见反馈发送器（2026-12-07）。
 *
 * <p>项目没有自建服务器，反馈走**第三方免费表单服务**（Formspree / Getform 等），
 * 由对方转发到维护者邮箱。手表端只需一次 HTTPS POST，无需账号、无需后端。</p>
 *
 * <p>诊断信息（机型 / 系统 / 版本 / 播放状态 / 最近日志）由本地自动采集，
 * 用户在界面上只选分类、写一句话、决定是否附带日志。</p>
 */
public final class FeedbackSender {

    private static final String TAG = "FeedbackSender";

    /**
     * 反馈服务端点。到 Formspree 建一个表单，把形如
     * {@code https://formspree.io/f/xxxxxxxx} 的地址填在这里。
     * 留空则反馈页会提示「反馈服务未配置」，其它功能不受影响。
     */
    public static final String ENDPOINT = "";

    /** 日志最多带多少字节（取文件末尾，够定位问题又不至于超出表单限制）。 */
    private static final int LOG_TAIL_BYTES = 8 * 1024;
    /** API 响应体保留字符数（超出截断，避免泄露歌单名/昵称等）。 */
    private static final int RESPONSE_KEEP_CHARS = 200;
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onSuccess();
        void onError(String message);
    }

    private FeedbackSender() {
    }

    /** 是否已配置反馈端点。 */
    public static boolean isConfigured() {
        return ENDPOINT != null && !ENDPOINT.trim().isEmpty();
    }

    /**
     * 提交反馈。
     *
     * @param category  分类（播放异常 / 识曲不准 / 界面问题 / 其他）
     * @param message   用户简述
     * @param attachLog 是否附带最近日志
     */
    public static void send(Context context, String category, String message, boolean attachLog,
                            Callback callback) {
        if (!isConfigured()) {
            callback.onError("反馈服务未配置");
            return;
        }
        final Context appContext = context.getApplicationContext();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("_subject", "[163MusicPlus] " + category);
                body.put("category", category);
                body.put("message", message == null ? "" : message.trim());
                body.put("device", Build.BRAND + " " + Build.MODEL);
                body.put("android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
                body.put("appVersion", appVersion(appContext));
                body.put("playback", playbackState());
                if (attachLog) {
                    body.put("log", readLogTail());
                }

                conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Accept", "application/json");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes("UTF-8"));
                    os.flush();
                }

                int code = conn.getResponseCode();
                MusicLog.i(TAG, "反馈提交 HTTP " + code);
                if (code >= 200 && code < 300) {
                    MAIN.post(callback::onSuccess);
                } else {
                    String msg = "提交失败（HTTP " + code + "）";
                    MAIN.post(() -> callback.onError(msg));
                }
            } catch (Exception e) {
                MusicLog.w(TAG, "反馈提交异常: " + e.getMessage());
                String msg = e.getMessage() != null ? e.getMessage() : "网络异常，请稍后重试";
                MAIN.post(() -> callback.onError(msg));
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }).start();
    }

    private static String appVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName + " (" + info.versionCode + ")";
        } catch (Exception e) {
            return "unknown";
        }
    }

    /** 当前播放状态，便于判断问题是否与某首歌/某个模式相关。 */
    private static String playbackState() {
        try {
            MusicPlayerManager pm = MusicPlayerManager.getInstance();
            Song song = pm.getCurrentSong();
            if (song == null) {
                return "idle";
            }
            return String.format(Locale.US, "%s - %s | playing=%s",
                    song.getName(), song.getArtist(), pm.isPlaying());
        } catch (Exception e) {
            return "unknown";
        }
    }

    /** 取日志文件末尾一段（最近的问题通常就在结尾）。 */
    private static String readLogTail() {
        RandomAccessFile raf = null;
        try {
            File logFile = new File(
                    new File(Environment.getExternalStorageDirectory(), "163Music"), "app.log");
            if (!logFile.exists() || logFile.length() == 0) {
                return "";
            }
            long len = logFile.length();
            long start = Math.max(0, len - LOG_TAIL_BYTES);
            byte[] buf = new byte[(int) (len - start)];
            raf = new RandomAccessFile(logFile, "r");
            raf.seek(start);
            raf.readFully(buf);
            return redact(new String(buf, "UTF-8"));
        } catch (Exception e) {
            return "";
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 日志脱敏：{@link MusicLog#api} 会写入完整响应体，里面可能有歌单名、用户昵称等。
     * 这里把「响应:」续行截断到前 {@value #RESPONSE_KEEP_CHARS} 字符 ——
     * 保留接口结构便于排障，又不至于把整份用户数据传出去。
     */
    private static String redact(String log) {
        StringBuilder sb = new StringBuilder(log.length());
        for (String line : log.split("\n", -1)) {
            if (line.trim().startsWith("响应:")) {
                String indent = line.substring(0, line.length() - line.trim().length());
                String body = line.trim();
                if (body.length() > RESPONSE_KEEP_CHARS) {
                    body = body.substring(0, RESPONSE_KEEP_CHARS) + "…(已截断)";
                }
                sb.append(indent).append(body);
            } else {
                sb.append(line);
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
