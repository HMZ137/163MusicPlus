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
 * 列表顶部的「真·渐隐」遮罩（2026-12-07 最终方案）。
 *
 * <p>之前用「不透明色块盖在列表上」做渐隐，永远做不干净：背景是主题色晕染渐变，
 * 遮罩是纯色，两者必然有色差，看起来就是一块脏斑。而且色块会把卡片硬切断。</p>
 *
 * <p>这里改用 {@link PorterDuff.Mode#DST_OUT}：**把列表已经画好的内容擦成透明**，
 * alpha 从顶部 255 线性降到 0。擦掉的地方露出页面背景（含晕染），
 * 所以颜色天然一致，不存在色差。</p>
 *
 * <p>作为列表的 foreground 使用 —— 只作用在列表自身范围内，
 * 因此不会压到标题栏或左上角浮动返回按钮，也会随列表一起移动。</p>
 */
public final class TopFadeMaskDrawable extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int fadeHeight;
    private int maskAlpha = 255;

    public TopFadeMaskDrawable(int fadeHeightPx) {
        this.fadeHeight = Math.max(1, fadeHeightPx);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        // 顶边完全不透明（擦得最狠），到 fadeHeight 处完全透明（不擦）
        paint.setShader(new LinearGradient(
                bounds.left, bounds.top,
                bounds.left, bounds.top + fadeHeight,
                new int[]{0xFF000000, 0xC0000000, 0x40000000, 0x00000000},
                new float[]{0f, 0.45f, 0.78f, 1f},
                Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect b = getBounds();
        int bottom = Math.min(b.bottom, b.top + fadeHeight);
        if (bottom <= b.top) {
            return;
        }
        canvas.drawRect(b.left, b.top, b.right, bottom, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        this.maskAlpha = alpha;
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    public int getMaskAlpha() {
        return maskAlpha;
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
