package com.qinghe.music163pro.activity;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.util.LanTransferServer;
import com.qinghe.music163pro.util.M3Ui;
import com.qinghe.music163pro.util.ThemeManager;
import com.qinghe.music163pro.util.UiKit;
import com.qinghe.music163pro.util.WatchBackButton;
import com.qinghe.music163pro.util.WatchConfirmDialog;
import com.qinghe.music163pro.util.WatchMenuDialog;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 局域网传歌 → 「浏览 TransFiles」（2026-11-28 需求；2026-12-12 M3E 重做）。
 *
 * <p>发送端传过来的「非音乐文件」都落在 {@code /sdcard/TransFiles}（音乐进 Music），
 * 手表本身没有文件管理器，传完的 APK / 文档没法打开。这里给一个极简浏览器：</p>
 * <ul>
 *   <li>目录优先排序，点目录进去、返回键退到上一级（到根目录再返回才退页）；</li>
 *   <li>点文件：按扩展名给 MIME，交给系统打开（APK 会直接拉起安装器）；</li>
 *   <li>长按文件：打开方式（选择器）/ 删除。</li>
 * </ul>
 *
 * <p><b>版式变化</b>：原来是 {@code ListView} + 每行一张自带宽描边的 {@code bg_card_tile}
 * 卡片，一屏里全是等重色块，和 M3E 的「一张分组卡、卡内多行不画分割线」不是一个语言。
 * 现在改成 {@link ScrollView} + 单张 {@link M3Ui#card}，行用 {@link M3Ui#clickableRow}
 * （16sp 标题 / 12sp 副标题、透明涟漪），目录行右侧加箭头表示「还能往里走」。</p>
 */
public class TransFileBrowserActivity extends BaseWatchActivity {

    /** 当前目录的行容器（每次 load 重建，避免脏 View 残留）。 */
    private LinearLayout listHost;
    private TextView tvPath;
    private File root;
    private File currentDir;
    private final List<File> entries = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        root = LanTransferServer.defaultTransFilesDir();
        if (!root.exists()) {
            //noinspection ResultOfMethodCallIgnored
            root.mkdirs();
        }
        currentDir = root;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.COLOR_BG_SURFACE);
        scroll.setFillViewport(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(M3Ui.px(this, 12), 0, M3Ui.px(this, 12), M3Ui.px(this, 20));
        scroll.addView(content);
        setContentView(scroll);

        RelativeLayout titleBar = new RelativeLayout(this);
        titleBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        WatchBackButton.applyTitleBarInset(this, titleBar);

        TextView title = new TextView(this);
        title.setText("TransFiles");
        title.setTextColor(ThemeManager.onSurface(this));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimensionPixelSize(R.dimen.watch_title_text_size));
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setLayoutParams(new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT));
        titleBar.addView(title);
        content.addView(titleBar);
        WatchBackButton.alignTitleStart(this, title);

        // 当前路径：长路径优先保留尾部（开头省略），因为「现在在哪一层」比「根在哪」有用
        tvPath = new TextView(this);
        tvPath.setTextColor(ThemeManager.onSurfaceVariant(this));
        tvPath.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 12));
        tvPath.setSingleLine(true);
        tvPath.setEllipsize(android.text.TextUtils.TruncateAt.START);
        tvPath.setPadding(M3Ui.px(this, 4), M3Ui.px(this, 2), M3Ui.px(this, 4), M3Ui.px(this, 8));
        content.addView(tvPath);

        listHost = new LinearLayout(this);
        listHost.setOrientation(LinearLayout.VERTICAL);
        content.addView(listHost);

        TextView hint = new TextView(this);
        hint.setText("点按打开（APK 会直接安装），长按可选打开方式或删除");
        hint.setTextColor(ThemeManager.onSurfaceVariant(this));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 12));
        hint.setLineSpacing(M3Ui.px(this, 2), 1f);
        hint.setPadding(M3Ui.px(this, 4), M3Ui.px(this, 10), M3Ui.px(this, 4), 0);
        content.addView(hint);

        // 返回键：目录里先往上级退，退到根目录再交给系统（退出本页）
        addBackInterceptor(() -> {
            if (currentDir != null && root != null && !currentDir.equals(root)) {
                File parent = currentDir.getParentFile();
                load(parent != null && parent.getAbsolutePath().startsWith(root.getAbsolutePath())
                        ? parent : root);
                return true;
            }
            return false;
        });

        load(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从安装器 / 其它应用回来时刷新一下（可能刚删掉或新增了文件）
        load(currentDir == null ? root : currentDir);
    }

    /** 读目录并重建列表（一张卡，卡内多行，不画分割线）。 */
    private void load(File dir) {
        if (dir == null || !dir.isDirectory()) {
            dir = root;
        }
        currentDir = dir;
        entries.clear();
        File[] files = dir.listFiles();
        if (files != null) {
            Arrays.sort(files, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                return a.getName().compareToIgnoreCase(b.getName());
            });
            for (File f : files) {
                if (f.getName().startsWith(".")) {
                    continue;   // 隐藏文件不展示
                }
                entries.add(f);
            }
        }
        tvPath.setText(relativePath(dir));

        listHost.removeAllViews();
        LinearLayout card = M3Ui.card(this);
        if (entries.isEmpty()) {
            card.setPadding(M3Ui.px(this, 12), M3Ui.px(this, 14),
                    M3Ui.px(this, 12), M3Ui.px(this, 14));
            TextView empty = M3Ui.body(card, "这里还没有文件。\n用电脑浏览器传一个过来试试。");
            empty.setGravity(Gravity.CENTER);
        } else {
            for (File f : entries) {
                card.addView(fileRow(f));
            }
        }
        listHost.addView(card);
    }

    private String relativePath(File dir) {
        if (dir == null || root == null) {
            return "";
        }
        String full = dir.getAbsolutePath();
        String base = root.getAbsolutePath();
        String rel = full.startsWith(base) ? full.substring(base.length()) : full;
        rel = rel.replace('\\', '/');
        return "TransFiles" + (rel.isEmpty() ? "" : rel);
    }

    /** 一行文件：名称 + （大小 · 类型）+（目录显示箭头）。 */
    private LinearLayout fileRow(final File f) {
        String sub;
        if (f.isDirectory()) {
            sub = "文件夹 · 点按进入";
        } else {
            String ext = extensionOf(f.getName());
            sub = formatSize(f.length())
                    + (ext.isEmpty() ? "" : " · " + ext.toUpperCase(Locale.ROOT))
                    + (isApk(f.getName()) ? " · 点按安装" : "");
        }
        LinearLayout row = M3Ui.clickableRow(this, f.getName(), sub);
        if (f.isDirectory()) {
            TextView arrow = new TextView(this);
            arrow.setText("\u203A");
            arrow.setTextColor(ThemeManager.onSurfaceVariant(this));
            arrow.setTextSize(TypedValue.COMPLEX_UNIT_PX, M3Ui.px(this, 16));
            row.addView(arrow);
        }
        row.setOnClickListener(v -> {
            if (f.isDirectory()) {
                load(f);
            } else {
                openFile(f);
            }
        });
        row.setOnLongClickListener(v -> {
            showFileMenu(f);
            return true;
        });
        return row;
    }

    /** 用系统默认应用打开文件（APK 会拉起安装器）。 */
    private void openFile(File f) {
        try {
            Intent intent = buildViewIntent(f);
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException e) {
            // 没有默认处理者时退一步给「打开方式」选择器；仍失败就明确告知
            try {
                startActivity(Intent.createChooser(buildViewIntent(f), "打开方式"));
            } catch (Exception ignored) {
                UiKit.toast(this, "没有可以打开该文件的应用");
            }
        } catch (Exception e) {
            UiKit.toast(this, "打开失败：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private Intent buildViewIntent(File f) {
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeOf(f.getName()));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    private void showFileMenu(File f) {
        if (f.isDirectory()) {
            WatchMenuDialog.show(this, f.getName(), new String[]{"打开", "删除文件夹"}, which -> {
                if (which == 0) {
                    load(f);
                } else {
                    confirmDelete(f);
                }
            });
            return;
        }
        WatchMenuDialog.show(this, f.getName(),
                new String[]{"打开", "打开方式…", "删除"}, which -> {
                    if (which == 0) {
                        openFile(f);
                    } else if (which == 1) {
                        try {
                            startActivity(Intent.createChooser(buildViewIntent(f), "打开方式"));
                        } catch (Exception e) {
                            UiKit.toast(this, "没有可以打开该文件的应用");
                        }
                    } else {
                        confirmDelete(f);
                    }
                });
    }

    private void confirmDelete(File f) {
        WatchConfirmDialog.show(this, "确认删除",
                "确定删除「" + f.getName() + "」？\n删除后无法恢复。",
                () -> {
                    boolean ok = f.isDirectory() ? deleteRecursive(f) : f.delete();
                    UiKit.toast(this, ok ? "已删除" : "删除失败");
                    load(currentDir);
                }, WatchConfirmDialog.Options.defaultOptions());
    }

    private boolean deleteRecursive(File f) {
        if (f == null) {
            return false;
        }
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursive(c);
                }
            }
        }
        return f.delete();
    }

    private static String extensionOf(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 ? name.substring(dot + 1) : "";
    }

    private static boolean isApk(String name) {
        return "apk".equalsIgnoreCase(extensionOf(name));
    }

    /** 扩展名 → MIME；认不出的给 *\/*，让系统自己挑应用。 */
    private static String mimeOf(String name) {
        switch (extensionOf(name).toLowerCase(Locale.ROOT)) {
            case "apk": return "application/vnd.android.package-archive";
            case "mp3": return "audio/mpeg";
            case "flac": return "audio/flac";
            case "wav": return "audio/wav";
            case "m4a": return "audio/mp4";
            case "aac": return "audio/aac";
            case "ogg": return "audio/ogg";
            case "lrc": return "text/plain";
            case "txt": return "text/plain";
            case "json": return "application/json";
            case "pdf": return "application/pdf";
            case "jpg":
            case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "zip": return "application/zip";
            default: return "*/*";
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        }
        return String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
    }
}
