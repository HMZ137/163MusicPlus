package com.qinghe.music163pro.widget;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 页面顶部的主题色晕染（2026-12-07）。
 *
 * <p>与网页端 {@code --glow} 一致的效果：以屏幕上方为圆心做径向渐变，颜色由主题强调色
 * 派生（降饱和 + 提亮，像一层柔光而不是纯色块），向下扩散覆盖整页，越往下越透明。</p>
 *
 * <p>作为背景的**上层**叠在纯色底上；调用方通过 {@code LayerDrawable} 组合，
 * 因此不会遮挡任何内容。</p>
 */
public final class ThemeGlowDrawable extends Drawable {

    /** 圆心在屏幕上方多少（负值 = 超出顶部），配合大半径得到"从上方晕开"的观感。 */
    private static final float CENTER_Y_RATIO = -0.14f;
    /** 半径相对长边的比例：明显大于 1，光晕一直扩散到页面下半部分。 */
    private static final float RADIUS_RATIO = 1.25f;
    /** 顶部最强处的不透明度（0..255）。 */
    private static final int CORE_ALPHA = 0x5E;
    /** 中段不透明度。 */
    private static final int MID_ALPHA = 0x22;
    /** 扩散到中后段的不透明度（再往外线性收到 0）。 */
    private static final int FAR_ALPHA = 0x08;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int glowColor;

    public ThemeGlowDrawable(int accentColor) {
        this.glowColor = derive(accentColor);
    }

    /** 由强调色派生光晕色：降饱和、提亮，弱化"色块感"。供遮罩等复用。 */
    public static int deriveGlowColor(int accent) {
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 0.72f);
        hsv[2] = Math.min(1f, Math.max(hsv[2], 0.55f) * 1.12f);
        return Color.HSVToColor(hsv);
    }

    /** 由强调色派生光晕色：降饱和、提亮，弱化"色块感"。 */
    private static int derive(int accent) {
        return deriveGlowColor(accent);
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        int w = bounds.width();
        int h = bounds.height();
        if (w <= 0 || h <= 0) {
            return;
        }
        float cx = w * 0.5f;
        float cy = h * CENTER_Y_RATIO;
        float radius = Math.max(w, h) * RADIUS_RATIO;
        int core = withAlpha(glowColor, CORE_ALPHA);
        int mid = withAlpha(glowColor, MID_ALPHA);
        int far = withAlpha(glowColor, FAR_ALPHA);
        int edge = withAlpha(glowColor, 0);
        paint.setShader(new RadialGradient(cx, cy, radius,
                new int[]{core, mid, far, edge},
                new float[]{0f, 0.34f, 0.68f, 1f},
                Shader.TileMode.CLAMP));
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        canvas.drawRect(getBounds(), paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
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
