package com.qinghe.music163pro.activity;

import android.os.Bundle;
import android.os.SystemClock;
import android.widget.TextView;
import android.widget.Toast;

import com.qinghe.music163pro.util.LoudnessBalance;
import com.qinghe.music163pro.util.LoudnessIndex;
import com.qinghe.music163pro.util.LoudnessScan;
import com.qinghe.music163pro.util.LocalScanScope;
import com.qinghe.music163pro.util.UiKit;

import java.io.File;
import java.util.List;

/**
 * 「本地音乐」设置页 —— 设置首页一级分类的落地页（2026-12-12 重构）。
 *
 * <p><b>改版前</b>：独立页面 + 独立 xml 布局，6 张卡片各配行内开关/数值，与「工具与更新」
 * 这类次级设置页的写法不是一套；入口也绕：设置首页 → 工具与更新 → 其它工具 →
 * 老 MD2 设置页 → 本地歌曲设置。</p>
 *
 * <p><b>现在</b>：直接继承 {@link SettingsPageActivity}，正文由 {@link #buildContent()} 覆盖，
 * 全部行都用父类那套构件（{@code addRow} / {@code addSwitchRow} / {@code addRowWithSub}）——
 * 行高 52dp、20dp 圆角、涟漪、13sp 标题 + 10.5sp 说明、折叠规则，与「工具与更新」逐像素一致。</p>
 *
 * <p><b>扫描范围归属</b>（用户 2026-12-12 提问）：{@link LocalScanScope} 是全 App 唯一的
 * 扫描范围入口 —— 本地音乐列表、元信息索引、黑名单、<b>响度分析</b>读的都是同一份
 * {@code 163Music/scan-dirs.json}，不存在独立的「响度扫描范围」。页面简介里已写明这点。</p>
 */
public class LocalMusicSettingsActivity extends SettingsPageActivity {

    /** 扫描范围行的副标题（后台统计完原地改字）。 */
    private TextView scanSub;
    /** 响度分析行的副标题（显示 已分析/总数 或进度）。 */
    private TextView loudnessSub;
    /** 去重行的副标题。 */
    private TextView dedupeSub;
    /** 内嵌行的副标题。 */
    private TextView embedSub;

    /** 内嵌任务是否在跑（避免连点重复起线程）。 */
    private boolean embedRunning;
    /** 扫描/搬运是否在跑（避免连点重复起线程）。 */
    private boolean dedupeRunning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 复用父类整页骨架（背景、容器内边距、标题与简介、滚动）；
        // page 只用于日志与 introOf 分支，正文由下面的 buildContent() 覆盖。
        getIntent().putExtra(EXTRA_PAGE, "localmusic");
        super.onCreate(savedInstanceState);
    }

    @Override
    protected String titleOf(String p) {
        return "本地音乐";
    }

    @Override
    protected String introOf(String p) {
        return "本地文件的扫描范围、响度平衡与整理工具；扫描范围同时用于本地列表和响度分析。";
    }

    @Override
    protected void buildContent() {
        // ==================== 扫描范围 ====================
        scanSub = addRowWithSub("扫描范围", "统计中…",
                () -> startActivity(new android.content.Intent(this, ScanDirsActivity.class)));

        // ==================== 响度平衡 ====================
        addSwitchRow("响度平衡", "按分析结果统一音量，不会削峰",
                LoudnessBalance.isEnabled(this),
                (btn, on) -> LoudnessBalance.setEnabled(this, on));
        loudnessSub = addRowWithSub("分析响度", "统计中…", this::toggleLoudnessScan);

        // ==================== 曲库整理 ====================
        addRow("本地黑名单", "隐藏不想看到的曲目", () ->
                startActivity(new android.content.Intent(this, HiddenTracksActivity.class)));
        dedupeSub = addRowWithSub("本地歌曲去重", "相同内容的副本移入回收站，可找回",
                this::promptDedupe);
        embedSub = addRowWithSub("内嵌封面歌词", "把封面与歌词写进音频文件标签",
                this::promptEmbed);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 只在 onResume 统计（onCreate 之后框架必然紧接一次 onResume，
        // 两处都调会白遍历两遍目录；本机 650 首约 1.7s/遍）。
        // 从扫描目录页返回时也走这里，目录数会刷新。
        refreshStats();
    }

    // ==================== 统计：目录数 / 曲目数 / 已分析数 ====================

    /** 后台统计扫描根、可分析曲目与已分析条目，回填两行的副标题。 */
    private void refreshStats() {
        final long t0 = SystemClock.elapsedRealtime();
        new Thread(() -> {
            int dirCount = 0;
            int skipped = 0;
            int total = 0;
            int analyzed = 0;
            try {
                List<File> roots = LocalScanScope.getScanRoots(this);
                dirCount = roots == null ? 0 : roots.size();
                List<String> bad = LocalScanScope.getSkippedDirs(this);
                skipped = bad == null ? 0 : bad.size();
                List<File> files = LoudnessScan.collectAudioFiles(this);
                total = files == null ? 0 : files.size();
                analyzed = LoudnessIndex.load(this).size();
            } catch (Throwable t) {
                com.qinghe.music163pro.util.MusicLog.w("LocalMusicSettings", "统计失败: " + t);
            }
            final int dirs = dirCount;
            final int skip = skipped;
            final int all = total;
            final int doneCount = analyzed;
            com.qinghe.music163pro.util.MusicLog.i("LocalMusicSettings",
                    "目录=" + dirs + " 失效=" + skip + " 曲目=" + all + " 已分析=" + doneCount
                            + " 耗时=" + (SystemClock.elapsedRealtime() - t0) + "ms");
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (scanSub != null) {
                    String text = dirs + " 个目录 · " + all + " 首";
                    if (skip > 0) {
                        text = text + " · " + skip + " 个不可用";
                    }
                    scanSub.setText(text);
                }
                if (loudnessSub != null && !LoudnessScan.isRunning()) {
                    loudnessSub.setText("已分析 " + doneCount + " / " + all + " 首");
                }
            });
        }, "local-settings-stat").start();
    }

    // ==================== 响度分析（手动触发；再点一次=中断） ====================

    private void toggleLoudnessScan() {
        if (LoudnessScan.isRunning()) {
            LoudnessScan.cancel();
            UiKit.toast(this, "正在中断（已完成的部分已保存）");
            return;
        }
        boolean started = LoudnessScan.start(getApplicationContext(),
                new LoudnessScan.Listener() {
                    @Override
                    public void onProgress(int done, int total, int analyzedCount, int cached,
                                           int skipped, String name) {
                        runOnUiThread(() -> {
                            if (isFinishing() || loudnessSub == null) {
                                return;
                            }
                            loudnessSub.setText(done + " / " + total);
                        });
                    }

                    @Override
                    public void onFinished(int analyzed, int cached, int skipped,
                                           boolean cancelled, long ms) {
                        runOnUiThread(() -> {
                            if (isFinishing()) {
                                return;
                            }
                            if (loudnessSub != null) {
                                loudnessSub.setText("已分析 " + analyzed + " 首，命中缓存 " + cached);
                            }
                            Toast.makeText(LocalMusicSettingsActivity.this,
                                    (cancelled ? "已中断：" : "完成：") + "新分析 " + analyzed
                                            + " 首，命中缓存 " + cached + " 首，跳过 " + skipped + " 首",
                                    Toast.LENGTH_LONG).show();
                        });
                    }
                });
        Toast.makeText(this, started ? "开始分析响度（后台）…" : "已有分析在跑",
                Toast.LENGTH_SHORT).show();
    }

    // ==================== F4：内嵌封面/歌词 ====================

    /** F4：确认浮窗（带「强制覆盖已内嵌项」复选）→ 后台把 cover.jpg / lyrics.lrc 写进音频文件标签。 */
    private void promptEmbed() {
        if (embedRunning) {
            UiKit.toast(this, "正在内嵌，请稍候…");
            return;
        }
        final com.qinghe.music163pro.util.WatchPopup popup =
                com.qinghe.music163pro.util.WatchPopup.create(this)
                        .title("内嵌封面歌词")
                        .description("把 cover.jpg / lyrics.lrc 写进音频文件标签；原文件备份为 .bak，"
                                + "已内嵌过的默认跳过")
                        .checkbox("强制覆盖已内嵌项", false)
                        .cancelButton();
        popup.primaryButton("开始", text -> startEmbed(popup.isCheckboxChecked()));
        popup.show();
    }

    /** 后台跑 {@link com.qinghe.music163pro.util.AudioTagEmbedder}，逐目录进度与结果回写行副标题。 */
    private void startEmbed(final boolean force) {
        if (embedRunning) {
            return;
        }
        embedRunning = true;
        final java.io.File root = new java.io.File(
                android.os.Environment.getExternalStorageDirectory(), "163Music/Download");
        if (embedSub != null) {
            embedSub.setText("内嵌中…");
        }
        new Thread(() -> {
            final com.qinghe.music163pro.util.AudioTagEmbedder.Result result;
            try {
                result = com.qinghe.music163pro.util.AudioTagEmbedder.embedAll(
                        root, force, (done, total, folder) -> runOnUiThread(() -> {
                            if (isFinishing() || embedSub == null) {
                                return;
                            }
                            embedSub.setText("内嵌中 " + done + "/" + total);
                        }));
            } catch (Throwable t) {
                // 2026-10-17：以前 OOM 会直接把进程打崩（表现为「重启并退回上一页」）。
                // AudioTagEmbedder 已改流式处理，这里再兜一层，任何异常都只提示、不崩。
                com.qinghe.music163pro.util.MusicLog.w("F4-embed",
                        "内嵌任务异常终止: " + t);
                runOnUiThread(() -> {
                    embedRunning = false;
                    if (isFinishing()) {
                        return;
                    }
                    if (embedSub != null) {
                        embedSub.setText("内嵌失败");
                    }
                    Toast.makeText(LocalMusicSettingsActivity.this,
                            "内嵌失败：" + t.getClass().getSimpleName() + "（详见日志）",
                            Toast.LENGTH_LONG).show();
                });
                return;
            }
            runOnUiThread(() -> {
                embedRunning = false;
                if (isFinishing()) {
                    return;
                }
                if (result.total == 0) {
                    if (embedSub != null) {
                        embedSub.setText("把封面与歌词写进音频文件标签");
                    }
                    UiKit.toast(LocalMusicSettingsActivity.this, "下载目录为空，没有可内嵌的歌曲");
                    return;
                }
                if (embedSub != null) {
                    // 副标题单行，只放最关键的「内嵌数/总数」；跳过与失败的明细用 Toast 给全。
                    embedSub.setText("完成 " + result.embedded + "/" + result.total);
                }
                Toast.makeText(LocalMusicSettingsActivity.this, result.summary(),
                        Toast.LENGTH_LONG).show();
            });
        }, "f4-embed").start();
    }

    // ==================== 2026-10-17：本地歌曲去重 ====================

    /**
     * 本地歌曲去重（需求方 2026-10-17 深夜）。
     *
     * <p><b>规则（2026-11-15 放宽）</b>：三级宽容匹配（精确 / 音频指纹 / 归一化曲名），
     * 不要求 100% 不误收，但保证同名不同码率/来源的重复能被清掉；只把副本移入
     * {@code 163Music/DuplicatesTrash/<时间戳>/}（每组保留一份、保留目录结构、写 report.txt，
     * 可随时找回）。同名不同版本（现场版/伴奏）可能被归为一组，故保留最优一份并写报告。</p>
     */
    private void promptDedupe() {
        if (dedupeRunning) {
            UiKit.toast(this, "正在处理，请稍候…");
            return;
        }
        final com.qinghe.music163pro.util.WatchPopup popup =
                com.qinghe.music163pro.util.WatchPopup.create(this)
                        .title("本地歌曲去重")
                        .description("同名或同一音频的副本归为一组，每组留音质最好的一份，"
                                + "其余移入 163Music/DuplicatesTrash，可找回。")
                        .cancelButton();
        popup.primaryButton("扫描", text -> scanDedupe());
        popup.show();
    }

    private void scanDedupe() {
        if (dedupeRunning) {
            return;
        }
        dedupeRunning = true;
        if (dedupeSub != null) {
            dedupeSub.setText("扫描中…");
        }
        new Thread(() -> {
            final com.qinghe.music163pro.util.LocalDedupe.Plan plan =
                    com.qinghe.music163pro.util.LocalDedupe.scan(
                            com.qinghe.music163pro.util.LocalDedupe.defaultMusicDir(), null);
            runOnUiThread(() -> {
                dedupeRunning = false;
                if (isFinishing()) {
                    return;
                }
                if (plan.groups.isEmpty()) {
                    if (dedupeSub != null) {
                        dedupeSub.setText("没有发现重复歌曲");
                    }
                    Toast.makeText(LocalMusicSettingsActivity.this,
                            "没有发现重复歌曲（已扫描 " + plan.scannedFiles + " 个文件）",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                final int dupCount = plan.duplicateCount();
                final long bytes = plan.duplicateBytes();
                if (dedupeSub != null) {
                    dedupeSub.setText("可清理 " + dupCount + " 个 · " + fmtSize(bytes));
                }
                final com.qinghe.music163pro.util.WatchPopup confirm =
                        com.qinghe.music163pro.util.WatchPopup.create(this)
                                .title("发现 " + plan.groups.size() + " 组重复")
                                .description("共 " + fmtSize(bytes) + "。可能误删，已保留在 "
                                        + "DuplicatesTrash 文件夹，可随时恢复。")
                                .cancelButton();
                confirm.dangerButton("移入回收站", () -> doDedupe(plan));
                confirm.show();
            });
        }, "local-dedupe-scan").start();
    }

    private void doDedupe(final com.qinghe.music163pro.util.LocalDedupe.Plan plan) {
        if (dedupeRunning) {
            return;
        }
        dedupeRunning = true;
        if (dedupeSub != null) {
            dedupeSub.setText("正在移入回收站…");
        }
        new Thread(() -> {
            final com.qinghe.music163pro.util.LocalDedupe.Result result =
                    com.qinghe.music163pro.util.LocalDedupe.moveToTrash(plan,
                            com.qinghe.music163pro.util.LocalDedupe.defaultMusicDir(),
                            com.qinghe.music163pro.util.LocalDedupe.defaultTrashDir());
            runOnUiThread(() -> {
                dedupeRunning = false;
                if (isFinishing()) {
                    return;
                }
                String msg = "已移入回收站 " + result.moved.size() + " 个（" + fmtSize(result.bytes) + "）";
                if (dedupeSub != null) {
                    dedupeSub.setText(msg);
                }
                UiKit.toastLong(LocalMusicSettingsActivity.this,
                        msg + "，可在 163Music/DuplicatesTrash 找回");
                // 让下一次进「本机音乐」重新扫描（缓存里还留着被移走的文件）
                com.qinghe.music163pro.util.LocalLibraryCache.clear();
            });
        }, "local-dedupe-move").start();
    }

    private static String fmtSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        }
        return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
    }
}
