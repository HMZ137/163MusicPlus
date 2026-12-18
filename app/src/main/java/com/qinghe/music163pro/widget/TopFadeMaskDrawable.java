package com.qinghe.music163pro.widget;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 列表的「真·渐隐」遮罩（2026-12-07 顶部；2026-12-15 加底部）。
 *
 * <p>之前用「不透明色块盖在列表上」做渐隐，永远做不干净：背景是主题色晕染渐变，
 * 遮罩是纯色，两者必然有色差，看起来就是一块脏斑。而且色块会把卡片硬切断。</p>
 *
 * <p>这里用 {@link PorterDuff.Mode#DST_OUT}：**把列表已经画好的内容擦成透明**，
 * alpha 从边缘 255 线性降到 0。擦掉的地方露出页面背景（含晕染），
 * 所以颜色天然一致，不存在色差 —— 与歌词页 ScrollView 的 fadingEdge 观感一致。</p>
 *
 * <p>作为列表的 foreground 使用 —— 只作用在列表自身范围内，
 * 因此不会压到标题栏或左上角浮动返回按钮，也会随列表一起移动。</p>
 *
 * <p><b>底部渐隐</b>（2026-12-15 用户要求「歌词页的渐隐复用到列表页」）：
 * 与顶部对称，只在列表还能向下滚时显示，静止在最后一屏时不擦。</p>
 */
public final class TopFadeMaskDrawable extends Drawable {

    private final Paint topPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int fadeHeight;

    private int topAlpha = 255;
    private int bottomAlpha = 255;

    public TopFadeMaskDrawable(int fadeHeightPx) {
        this.fadeHeight = Math.max(1, fadeHeightPx);
        topPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        bottomPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        // 顶边完全不透明（擦得最狠），到 fadeHeight 处完全透明（不擦）
        topPaint.setShader(new LinearGradient(
                bounds.left, bounds.top,
                bounds.left, bounds.top + fadeHeight,
                new int[]{0xFF000000, 0xC0000000, 0x40000000, 0x00000000},
                new float[]{0f, 0.45f, 0.78f, 1f},
                Shader.TileMode.CLAMP));
        // 底部镜像：底边擦得最狠
        bottomPaint.setShader(new LinearGradient(
                bounds.left, bounds.bottom - fadeHeight,
                bounds.left, bounds.bottom,
                new int[]{0x00000000, 0x40000000, 0xC0000000, 0xFF000000},
                new float[]{0f, 0.22f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect b = getBounds();
        if (topAlpha != 0) {
            int bottom = Math.min(b.bottom, b.top + fadeHeight);
            if (bottom > b.top) {
                topPaint.setAlpha(topAlpha);
                canvas.drawRect(b.left, b.top, b.right, bottom, topPaint);
            }
        }
        if (bottomAlpha != 0) {
            int top = Math.max(b.top, b.bottom - fadeHeight);
            if (top < b.bottom) {
                bottomPaint.setAlpha(bottomAlpha);
                canvas.drawRect(b.left, top, b.right, b.bottom, bottomPaint);
            }
        }
    }

    /** 兼容旧接口：同时设置上下两侧（旧的「顶部渐隐」调用点仍能工作）。 */
    @Override
    public void setAlpha(int alpha) {
        this.topAlpha = alpha;
        this.bottomAlpha = alpha;
        invalidateSelf();
    }

    /** 顶部渐隐强度（0 = 不擦，255 = 全擦）。静止在首屏时应为 0。 */
    public void setTopAlpha(int alpha) {
        this.topAlpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    /** 底部渐隐强度（0 = 不擦）。静止在末屏时应为 0。 */
    public void setBottomAlpha(int alpha) {
        this.bottomAlpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    /** 旧接口：返回顶部强度。 */
    public int getMaskAlpha() {
        return topAlpha;
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        topPaint.setColorFilter(colorFilter);
        bottomPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
