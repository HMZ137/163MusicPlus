package com.qinghe.music163pro.util;

import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Centralized logger for 163Music Pro.
 * - Writes to Android LogCat
 * - Writes to /sdcard/163Music/app.log (max ~500 KB, then rotated)
 *
 * <p><b>2026-12-12 性能改造（CPU / 功耗）：</b>以前每写一行都
 * {@code new SimpleDateFormat} + {@code new Date} + 一次 {@code FileWriter} 的 open/close。
 * 播放页跑马灯满帧、切歌时一次刷出几十行日志（含整段 API 响应 JSON），叠加起来就是
 * 持续的文件系统调用 —— 每次 syscall 都要过内核、可能触发 flash 写放大。</p>
 *
 * <p>现在改成「主线程只入队，writer 线程批量落盘」：</p>
 * <ul>
 *   <li>格式化用一个复用的 {@link SimpleDateFormat}（加锁使用，日志量小，锁竞争可忽略）；</li>
 *   <li>攒满 {@link #FLUSH_EVERY_LINES} 行立即刷，否则最多等 {@link #FLUSH_DELAY_MS}；</li>
 *   <li>落盘在单线程里一次 open/close 写完一整批 —— 文件系统调用从「每行一次」降到「每秒一次」。</li>
 * </ul>
 *
 * <p>Logcat 输出保持原样（release 下也是几微秒的 write，不构成瓶颈）。</p>
 */
public class MusicLog {

    private static final String APP_TAG = "Music163Pro";
    private static final long MAX_LOG_SIZE = 500 * 1024; // 500 KB

    /** 攒够这么多行就立刻落盘（切歌时的一次性爆发走这条，避免日志延迟）。 */
    private static final int FLUSH_EVERY_LINES = 48;
    /** 没攒满时的最大延迟：最多一秒写一次盘。 */
    private static final long FLUSH_DELAY_MS = 1000L;

    private static File logFile;
    private static boolean fileLoggingReady = false;

    /** 待落盘的行。只在 {@link #LOCK} 内读写。 */
    private static final ArrayDeque<String> PENDING = new ArrayDeque<>(FLUSH_EVERY_LINES * 2);
    private static final Object LOCK = new Object();
    /** 复用的格式化器：日志量级下 synchronized 的开销远小于反复 new。 */
    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    /** 单线程写盘，避免多条线程同时 open 同一个文件。 */
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MusicLog-writer");
        t.setDaemon(true);
        return t;
    });
    /** 是否已有一个「延迟刷盘」任务在跑（避免每个入队都排一个任务）。 */
    private static boolean flushScheduled = false;

    // ──────────────────────────────────────────────────────
    //  Init
    // ──────────────────────────────────────────────────────

    /**
     * Call once at app startup (e.g. MainActivity.onCreate) to enable file logging.
     * @param sdcardBaseDir  the app's log directory, e.g. new File("/sdcard/163Music")
     */
    public static void init(File sdcardBaseDir) {
        try {
            if (!sdcardBaseDir.exists()) {
                sdcardBaseDir.mkdirs();
            }
            logFile = new File(sdcardBaseDir, "app.log");
            fileLoggingReady = true;
            i("MusicLog", "=== 日志初始化完成，文件: " + logFile.getAbsolutePath() + " ===");
        } catch (Exception e) {
            Log.e(APP_TAG, "日志文件初始化失败", e);
        }
    }

    // ──────────────────────────────────────────────────────
    //  Public API
    // ──────────────────────────────────────────────────────

    public static void d(String tag, String msg) {
        Log.d(APP_TAG + "/" + tag, msg);
        writeToFile("D", tag, msg, null);
    }

    public static void i(String tag, String msg) {
        Log.i(APP_TAG + "/" + tag, msg);
        writeToFile("I", tag, msg, null);
    }

    public static void w(String tag, String msg) {
        Log.w(APP_TAG + "/" + tag, msg);
        writeToFile("W", tag, msg, null);
    }

    public static void w(String tag, String msg, Throwable t) {
        Log.w(APP_TAG + "/" + tag, msg, t);
        writeToFile("W", tag, msg, t);
    }

    public static void e(String tag, String msg) {
        Log.e(APP_TAG + "/" + tag, msg);
        writeToFile("E", tag, msg, null);
    }

    public static void e(String tag, String msg, Throwable t) {
        Log.e(APP_TAG + "/" + tag, msg, t);
        writeToFile("E", tag, msg, t);
    }

    /**
     * Log a full API call (URL, status code, full response body).
     */
    public static void api(String tag, String method, String url, int httpCode, String responseBody) {
        String msg = String.format("[API] %s %s → HTTP %d\n  响应: %s",
                method, url, httpCode,
                responseBody != null ? responseBody : "(empty)");
        i(tag, msg);
    }

    /**
     * Log a functional operation event.
     */
    public static void op(String tag, String operation, String detail) {
        i(tag, "[OP] " + operation + (detail != null ? " | " + detail : ""));
    }

    // ──────────────────────────────────────────────────────
    //  Internal
    // ──────────────────────────────────────────────────────

    /** 把一行日志排进队列；真正的磁盘 IO 在 {@link #WRITER} 里批量做。 */
    private static void writeToFile(String level, String tag, String msg, Throwable t) {
        if (!fileLoggingReady || logFile == null) return;
        StringBuilder sb = new StringBuilder((msg != null ? msg.length() : 0) + 96);
        synchronized (LOCK) {
            sb.append(FMT.format(new Date()))
                    .append(' ').append(level)
                    .append('/').append(tag)
                    .append(": ").append(msg != null ? msg : "");
            if (t != null) {
                sb.append('\n').append("  Exception: ")
                        .append(t.getClass().getName()).append(": ").append(t.getMessage());
                for (StackTraceElement el : t.getStackTrace()) {
                    sb.append('\n').append("    at ").append(el.toString());
                }
            }
            PENDING.add(sb.toString());
            boolean full = PENDING.size() >= FLUSH_EVERY_LINES;
            if (flushScheduled && !full) {
                return; // 已有一个延迟任务在排队，交给它一起写
            }
            if (!flushScheduled) {
                flushScheduled = true;
                WRITER.execute(() -> {
                    try {
                        Thread.sleep(FLUSH_DELAY_MS);
                    } catch (InterruptedException ignored) {
                        // 退出流程里被打断，照常落盘
                    }
                    drain();
                });
                if (!full) {
                    return;
                }
            }
        }
        // 攒满了：不等延迟，立刻再排一次（与延迟任务并发时由 LOCK 保证只写一份）
        WRITER.execute(MusicLog::drain);
    }

    /** 取走当前队列并一次性落盘。 */
    private static void drain() {
        ArrayDeque<String> batch;
        synchronized (LOCK) {
            if (PENDING.isEmpty()) {
                flushScheduled = false;
                return;
            }
            batch = new ArrayDeque<>(PENDING);
            PENDING.clear();
            flushScheduled = false;
        }
        try {
            appendBatch(batch);
        } catch (IOException ignored) {
            // File logging is best-effort; never crash the app
        }
        // 落盘期间可能又进新行：补一个延迟任务，避免它们等到下次写日志才落盘
        boolean again;
        synchronized (LOCK) {
            again = !PENDING.isEmpty();
            if (again) flushScheduled = true;
        }
        if (again) {
            WRITER.execute(() -> {
                try {
                    Thread.sleep(FLUSH_DELAY_MS);
                } catch (InterruptedException ignored) {
                }
                drain();
            });
        }
    }

    /** 一整批只 open/close 一次文件。 */
    private static void appendBatch(ArrayDeque<String> batch) throws IOException {
        File file = logFile;
        if (file == null) return;
        // Rotate if too large（每批检查一次即可，一批最多几十 KB）
        if (file.exists() && file.length() > MAX_LOG_SIZE) {
            File backup = new File(file.getParent(), "app.log.bak");
            if (backup.exists()) {
                //noinspection ResultOfMethodCallIgnored
                backup.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            file.renameTo(backup);
        }
        StringBuilder sb = new StringBuilder(4096);
        for (String line : batch) {
            sb.append(line).append('\n');
        }
        try (BufferedWriter bw = new BufferedWriter(new FileWriter(file, true))) {
            bw.write(sb.toString());
        }
    }
}
