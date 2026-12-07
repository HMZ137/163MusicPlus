package com.qinghe.music163pro.util;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import com.qinghe.music163pro.model.Song;
import com.qinghe.music163pro.player.MusicPlayerManager;

import org.json.JSONArray;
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
     * 反馈服务端点。Forminit（原 Getform.io）表单，形如
     * {@code https://forminit.com/f/<form_id>}。留空则反馈页提示「反馈服务未配置」。
     */
    public static final String ENDPOINT = "https://forminit.com/f/m1f3n9hzx01";

    /** 日志最多带多少字节（读文件末尾）。 */
    private static final int LOG_TAIL_BYTES = 8 * 1024;
    /** 日志字段最终字符上限（Forminit 单字段约 5KB 限制，留足余量）。 */
    private static final int LOG_MAX_CHARS = 4000;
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
                // Forminit 要求 JSON 用 block 格式：{"blocks":[{type,name,value}]}，
                // 直接用扁平字段会被拒（INVALID_JSON）。
                JSONArray blocks = new JSONArray();
                addTextBlock(blocks, "category", category);
                addTextBlock(blocks, "message", message);
                addTextBlock(blocks, "device", Build.BRAND + " " + Build.MODEL);
                addTextBlock(blocks, "android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
                addTextBlock(blocks, "appVersion", appVersion(appContext));
                addTextBlock(blocks, "playback", playbackState());
                if (attachLog) {
                    addTextBlock(blocks, "log", readLogTail());
                }
                JSONObject body = new JSONObject();
                body.put("blocks", blocks);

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
                    // 把服务端错误体记下来，便于定位字段/格式问题
                    String detail = readErrorStream(conn);
                    MusicLog.w(TAG, "反馈被拒 HTTP " + code + ": " + detail);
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

    /** 读取错误响应体（失败时服务端会给出具体原因）。 */
    private static String readErrorStream(HttpURLConnection conn) {
        java.io.InputStream err = null;
        try {
            err = conn.getErrorStream();
            if (err == null) {
                return "";
            }
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = err.read(buf)) != -1 && bos.size() < 4096) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        } finally {
            if (err != null) {
                try {
                    err.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 追加一个 text block；值为空则跳过（Forminit 空值字段无意义）。 */
    private static void addTextBlock(JSONArray blocks, String name, String value) throws Exception {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        JSONObject block = new JSONObject();
        block.put("type", "text");
        block.put("name", name);
        block.put("value", value);
        blocks.put(block);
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
     * 日志脱敏 + 截断。
     *
     * <p>{@link MusicLog#api} 会写入完整响应体（含歌单、歌曲详情等），既超长又涉及隐私：
     * ① 整行丢弃「响应:」续行；② 内联在 [API] 行里的响应也替换成占位；
     * ③ 最终硬裁剪到 {@value #LOG_MAX_CHARS} 字符（Forminit 单字段约 5KB 上限）。</p>
     */
    private static String redact(String log) {
        StringBuilder sb = new StringBuilder(log.length());
        for (String line : log.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("响应:")) {
                continue;   // 响应体整行丢弃
            }
            int idx = line.indexOf("响应:");
            if (idx >= 0) {
                line = line.substring(0, idx) + "响应: (已省略)";
            }
            sb.append(line).append('\n');
        }
        String out = sb.toString();
        if (out.length() > LOG_MAX_CHARS) {
            out = "…(前略)\n" + out.substring(out.length() - LOG_MAX_CHARS);
        }
        return out;
    }
}
