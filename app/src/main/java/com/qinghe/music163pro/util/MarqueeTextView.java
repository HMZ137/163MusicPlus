package com.qinghe.music163pro.util;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

import androidx.appcompat.widget.AppCompatTextView;

/**
 * 跑马灯文字：文字超宽时自己滚动，宽度够就静止不动。
 *
 * <p><b>为什么不用系统 marquee（2026-12-12 性能改造）：</b>系统 marquee 每收到一次
 * vsync 就 {@code invalidate()} 一次，实测播放页静置时仍稳定跑 62~65fps，每帧 9ms ——
 * 一块手表上的「歌名滚动」把 RenderThread 吃到 38%。现在改成自绘：</p>
 * <ul>
 *   <li>每 {@link #STEP_MS}（50ms，即 20fps）推进一次，滚动线速度与系统 marquee 一致；</li>
 *   <li>重绘次数降到原来的 1/3，且只 invalidate 自己这一小块；</li>
 *   <li>窗口不可见 / 未 attach / 文字不超宽时定时器完全不跑。</li>
 * </ul>
 *
 * <p><b>为什么不再让 TextView 自己排版（2026-12-12 第二版）：</b>上一版把
 * {@code ellipsize} 摘成 null 后交给 {@code canvas.translate} 平移 —— 但 TextView 的
 * {@code Layout} 是按<b>可视宽度</b>排的（而且 ellipsize 为 null 时连省略号都没有），
 * 于是只有第一屏那几个字存在，平移时看到的是「一截被截断的标题在滑动」，
 * 后面的字根本不在 Layout 里。现在自己用 {@link StaticLayout} 按**整段文字的自然宽度**
 * 排一次，平移时才有完整内容。</p>
 *
 * <p><b>两侧渐隐：</b>滚动时在可视区两端叠一条「透明 → 字色 → 字色 → 透明」的
 * {@link LinearGradient} 作为文字画笔的 shader，文字滑到边缘自然淡出。用 shader 而不是
 * {@code saveLayer + DST_OUT}，省掉每帧一次离屏合成（手表上很贵）。</p>
 */
public class MarqueeTextView extends AppCompatTextView {

    /** 推进节拍：66ms ≈ 15fps。20fps（50ms）时播放页静置 RenderThread 仍占 13%，再降到 15fps 观感无差别。 */
    private static final long STEP_MS = 66L;
    /** 滚动线速度（dp/s）：与系统 marquee 在实机上的观感（约 40px/s @2x）对齐。 */
    private static final float SPEED_DP_PER_SEC = 22f;
    /** 每轮回位后的停顿，给眼睛一个「从头开始」的断点。 */
    private static final long REST_MS = 1200L;
    /** 两遍文字之间的空隙（相对可视宽度），太小会看着粘在一起。 */
    private static final float GAP_RATIO = 0.18f;
    /** 两侧渐隐的宽度（dp）。 */
    private static final float FADE_DP = 12f;
    /**
     * 渐隐「零透明点」外移到可视边沿之外的距离（px）。
     *
     * <p>TextView 有 16dp 的 start padding，左沿那道渐隐的零点原先落在 padding 内侧边界上，
     * 于是 padding 那一条（约 32px）里还留着 alpha 2%~8% 的笔画 —— 深色表盘上「仔细看能看出
     * 一点字」。零点外移 2px 后，边沿处的 alpha 严格为 0，再配合 clipRect 裁掉边沿外笔画，
     * 就不会有任何残影。</p>
     */
    private static final float EDGE_PAD_PX = 2f;
    /**
     * 左沿内侧保留的「全透明」死区宽度（px，随左渐隐强度从 0 长到该值）。
     *
     * <p>没有死区时，渐隐的零点就在边沿上，紧贴边沿的那几像素 alpha 只有 2%~3% ——
     * 深色表盘上看起来像「边沿里侧还残留一点字」。滚动时留 3px 死区即可彻底干净；
     * 停住时死区为 0，首字与下方分割线的左端同一条竖线（视觉上更整齐）。</p>
     */
    private static final float LEFT_CLEAR_PX = 3f;

    /** 按整段文字自然宽度排的版，用于滚动绘制（系统那份是按可视宽度截断的）。 */
    private StaticLayout textLayout;
    private float contentWidth;

    /**
     * 首字墨迹相对文字原点的左侧留白（px）。
     *
     * <p>「【」「《」「（」这类全角标点自带一大截左侧留白（实测约 11dp），
     * 排版上文字框确实从 16dp 开始，但肉眼看到的第一个字却往右缩了一截 ——
     * 和下面分割线的左端对不齐。这里把这段留白量出来，绘制时整体左移同样距离，
     * 让**停住时首字的墨迹**正好压在分割线左端（普通汉字留白只有 1~2px，几乎看不出来）。</p>
     */
    private float firstBearingPx;

    private float offsetPx;
    private float stepPx = -1f;
    private float gapPx;
    private float fadePx = -1f;
    private boolean scrolling;
    private boolean ticking;
    private boolean windowVisible = true;
    private long restUntilMs;

    private Shader fadeShader;
    private int fadeColor;
    private float fadeLen;
    private float fadeLeft;
    private float fadeCw;
    private int fadeAvail;
    private final Matrix fadeMatrix = new Matrix();

    /**
     * 是否有调用方**显式**指定过 {@code setSelected(...)}。
     *
     * <p>列表里的用法（{@code MarqueeTextView} 直接塞进 adapter）从来不动 selected，
     * 这种情况按「超宽就滚」自动开；主界面播放页要能在进入后台时把滚动关掉，
     * 它就会显式 setSelected(true/false) —— 一旦显式指定过，一切以调用方为准。</p>
     */
    private boolean externalSelect;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!scrolling || !windowVisible) {
                ticking = false;
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (now >= restUntilMs) {
                offsetPx += stepPx;
                if (offsetPx >= contentWidth + gapPx) {
                    offsetPx = 0f;
                    restUntilMs = now + REST_MS;
                }
                invalidate();
            }
            postDelayed(this, STEP_MS);
        }
    };

    public MarqueeTextView(Context context) {
        super(context);
        init();
    }

    public MarqueeTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public MarqueeTextView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setSingleLine(true);
        // 只影响 measure（wrap_content 时量到整段文字宽度）；绘制走 buildTextLayout()
        setHorizontallyScrolling(true);
        // 系统 marquee 必须彻底关掉，否则它会和自绘的偏移叠加
        setMarqueeRepeatLimit(0);
        if (getEllipsize() == TextUtils.TruncateAt.MARQUEE) {
            super.setEllipsize(null);
        }
    }

    /** 吞掉一切 MARQUEE 请求：系统的 marquee 由 {@link #ticker} 取代。 */
    @Override
    public void setEllipsize(TextUtils.TruncateAt where) {
        super.setEllipsize(where == TextUtils.TruncateAt.MARQUEE ? null : where);
    }

    @Override
    public void setSelected(boolean selected) {
        externalSelect = true;
        super.setSelected(selected);
        post(this::evaluate);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        windowVisible = getWindowVisibility() == View.VISIBLE && isShown();
        post(this::evaluate);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTicker();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowVisible = visibility == View.VISIBLE;
        if (windowVisible) {
            post(this::evaluate);
        } else {
            stopTicker();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        offsetPx = 0f;
        post(this::evaluate);
    }

    @Override
    protected void onTextChanged(CharSequence text, int start, int before, int count) {
        super.onTextChanged(text, start, before, count);
        offsetPx = 0f;
        // 换歌后第一帧就要正确判断「超不超宽」，这里同步重建，避免先闪一下截断态
        rebuildTextLayout();
        post(this::evaluate);
    }

    /** 判断「要不要滚」，并按结果启动 / 停止定时器。可反复调用。 */
    private void evaluate() {
        int avail = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        if (avail <= 0 || !isAttachedToWindow()) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        if (stepPx <= 0f) {
            stepPx = Math.max(1f, SPEED_DP_PER_SEC * density * STEP_MS / 1000f);
        }
        if (fadePx <= 0f) {
            fadePx = FADE_DP * density;
        }
        gapPx = Math.max(stepPx * 6f, avail * GAP_RATIO);
        rebuildTextLayout();
        boolean overflow = contentWidth > avail + 0.5f;
        // 没被显式指定 selected 的场景（列表行）默认「超宽就滚」
        boolean allowed = externalSelect ? isSelected() : true;
        boolean want = allowed && overflow && windowVisible;
        if (want == scrolling) {
            if (want) {
                if (!ticking) {
                    startTicker();
                }
            } else {
                // 不滚时保证有省略号（首帧 attach 时 ellipsize 可能还是 init 里清掉的 null）
                applyEndEllipsize();
            }
            return;
        }
        scrolling = want;
        offsetPx = 0f;
        if (want) {
            if (getEllipsize() != null) {
                super.setEllipsize(null);
            }
            restUntilMs = SystemClock.uptimeMillis() + REST_MS;
            startTicker();
        } else {
            stopTicker();
            applyEndEllipsize();
        }
        invalidate();
    }

    private void applyEndEllipsize() {
        if (getEllipsize() != TextUtils.TruncateAt.END) {
            super.setEllipsize(TextUtils.TruncateAt.END);
        }
    }

    private void startTicker() {
        if (ticking) {
            return;
        }
        ticking = true;
        removeCallbacks(ticker);
        postDelayed(ticker, STEP_MS);
    }

    private void stopTicker() {
        ticking = false;
        removeCallbacks(ticker);
    }

    /**
     * 按**整段文字的自然宽度**排一次版。
     *
     * <p><b>不能读 {@code getLayout()}：</b>那是按可视宽度排的，滚动时会把它平移，
     * 视觉上就是「截断的标题在滑」。{@link Layout#getDesiredWidth} 只按 {@code TextPaint}
     * 量整段文字，用它来决定自建 {@link StaticLayout} 的宽度。</p>
     */
    private void rebuildTextLayout() {
        CharSequence text = getText();
        if (text == null) {
            text = "";
        }
        android.text.TextPaint paint = getPaint();
        firstBearingPx = measureFirstBearing(text, paint);
        float width = Layout.getDesiredWidth(text, paint);
        contentWidth = width;
        int layoutWidth = Math.max(1, (int) Math.ceil(width) + 2);
        if (textLayout != null && textLayout.getWidth() == layoutWidth
                && textLayout.getText().toString().contentEquals(text)) {
            return;
        }
        // 必须用 TextView 自己的 TextPaint 实例：Layout/TextLine 只持有引用，
        // 后面把渐隐 shader set 到它上面，绘制时才会生效（换副本就丢了）
        textLayout = StaticLayout.Builder
                .obtain(text, 0, text.length(), paint, layoutWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(getIncludeFontPadding())
                .setLineSpacing(0f, 1f)
                .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build();
    }

    /**
     * 量首字墨迹的左边留白。
     *
     * <p>用 {@link android.graphics.Paint#getTextBounds} 取首字的 ink 矩形：{@code left} 就是
     * 「文字原点 → 墨迹左沿」的距离。普通汉字只有 1~2px，「【《（」这类全角标点能到 20px 以上。
     * 上限取半个字高，避免某些字体给出离谱的值把整行推歪。</p>
     */
    private static float measureFirstBearing(CharSequence text, android.text.TextPaint paint) {
        if (text == null || text.length() == 0) {
            return 0f;
        }
        android.graphics.Rect r = new android.graphics.Rect();
        try {
            paint.getTextBounds(text.toString(), 0, 1, r);
        } catch (Exception e) {
            return 0f;
        }
        float bearing = Math.max(0f, r.left);
        return Math.min(bearing, paint.getTextSize() * 0.5f);
    }

    /**
     * 建（或复用）两侧渐隐的 shader。
     *
     * <p><b>坐标域必须覆盖整段文字，不能只覆盖可视宽度：</b>{@link Shader.TileMode#CLAMP}
     * 会把域外延伸到最近一端的颜色，若 shader 只铺 [0, avail]，域外就全是「透明」——
     * 平移过去的那部分文字会被整段抹掉（实测表现为标题时隐时现、只剩中间一截）。
     * 所以这里把域做成 [−cw, avail+cw]，只让两个可视边沿各淡出一段，其余保持实色。</p>
     *
     * <p><b>零透明点放在可视边沿之外 {@link #EDGE_PAD_PX} 像素：</b>渐变按像素中心采样，
     * 若零透明点正落在边沿上，边沿处的 alpha 会是 1/255 量级的非零值 —— 也就是
     * 「边沿外面能隐约看到一点字」。把零点外移一点，边沿处的 alpha 恰好为 0，
     * 配合 {@code clipRect} 裁掉边沿外的笔画，就彻底看不到残影。</p>
     * <p><b>左沿的渐隐宽度跟着滚动量走：</b>左沿淡出多少，取决于「已经滚出去多少像素」。
     * 停在起点（{@code offsetPx == 0}）时左侧完全不淡，首字左边缘正好落在 16dp 处，
     * 与下方分割线左端对齐；一开始滚动，左侧才逐渐淡出（最多 {@link #FADE_DP}）。
     * 原来无论停没停都淡 {@link #FADE_DP}，停住时首字左半边被吃掉，看起来像标题比分割线往右缩。</p>
     */
    private void ensureFadeShader(int avail, int color) {
        float cw = Math.max(1f, contentWidth);
        float fade = Math.min(fadePx, avail / 3f);
        // 左侧渐隐的宽度 = 真正已经滚出去的像素数（上限 fade）。
        // 否则停在起点时首字的左半边也会被吃掉，标题看起来比下面的分割线往右缩了一截。
        float leftFade = Math.min(fade, Math.max(0f, offsetPx));
        if (fadeShader != null && color == fadeColor && avail == fadeAvail
                && Math.abs(fade - fadeLen) < 0.5f && Math.abs(leftFade - fadeLeft) < 1f
                && Math.abs(cw - fadeCw) < 0.5f) {
            return;
        }
        int solid = color | 0xFF000000;
        int clear = color & 0x00FFFFFF;
        // 域：-cw .. avail+cw；位置换算成 0..1
        float pad = EDGE_PAD_PX;
        float total = cw + avail + cw;
        // 左沿：先是「全透明」的一小段（宽度随 leftFade 从 0 长到 LEFT_CLEAR_PX），
        // 再花 leftFade 的距离回到实色。留这段死区，边沿内侧几像素才是严格的 0，
        // 刚滚出去的字不会在边沿上留一条 2%~3% 的残影（深色表盘上肉眼可见）。
        float ease = fade <= 0f ? 0f : Math.min(1f, leftFade / fade);
        float leftClearX = -pad;                               // 左沿更外侧：完全透明
        float leftClearEndX = LEFT_CLEAR_PX * ease;            // 死区结束位置
        float leftSolidX = leftClearEndX + Math.max(0.5f, leftFade);
        float rightClearX = avail + pad;                       // 右沿：这里已完全透明
        float rightSolidX = rightClearX - fade;
        fadeShader = new LinearGradient(-cw, 0f, avail + cw, 0f,
                new int[]{solid, clear, clear, solid, solid, clear, solid},
                new float[]{
                        0f,
                        (leftClearX + cw) / total,
                        (leftClearEndX + cw) / total,
                        (leftSolidX + cw) / total,
                        (rightSolidX + cw) / total,
                        (rightClearX + cw) / total,
                        1f},
                Shader.TileMode.CLAMP);
        fadeColor = color;
        fadeLen = fade;
        fadeLeft = leftFade;
        fadeCw = cw;
        fadeAvail = avail;
    }

    /**
     * 把渐隐渐变挪到指定锚点。
     *
     * <p>渐变坐标 {@code s} 与画布局部坐标 {@code localX} 的关系是 {@code s = localX - shift}：
     * shift 越大，渐变整体越靠右。正本的 anchor 是 {@code offsetPx + firstBearingPx}；
     * 副本在局部坐标里还多出 {@code cw + gap} 的位移（canvas 平移造成的），
     * 所以它的 anchor 要减掉这一段，渐变才仍然钉在屏幕上那两条边沿。</p>
     */
    private void applyFadeShift(float shift) {
        if (fadeShader == null) {
            return;
        }
        fadeMatrix.setTranslate(shift, 0f);
        fadeShader.setLocalMatrix(fadeMatrix);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!scrolling || textLayout == null) {
            // 不滚时交给 TextView 自己画（含省略号），但要按同一份首字留白左移，
            // 否则「开始滚动」的那一刻整行会突然横跳 firstBearingPx。
            if (firstBearingPx > 0f) {
                canvas.save();
                canvas.translate(-firstBearingPx, 0f);
                super.onDraw(canvas);
                canvas.restore();
            } else {
                super.onDraw(canvas);
            }
            return;
        }
        int avail = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        if (avail <= 0) {
            super.onDraw(canvas);
            return;
        }
        Paint paint = getPaint();
        ensureFadeShader(avail, getCurrentTextColor());
        // 画布左移 offsetPx ⇒ 文字区左端在局部坐标里是 +offsetPx（shader 要反向补偿）；
        // firstBearingPx 也要补回去：渐隐的零点必须钉在文字区边沿，而不是被留白推走
        final float fadeShift = offsetPx + firstBearingPx;
        applyFadeShift(fadeShift);
        paint.setShader(fadeShader);

        canvas.save();
        // 裁到文字区：slide 出去的字只允许出现在 [padL, padL+avail] 内。
        // 不裁的话，文字会画进 start padding（16dp）里 —— 那一条在渐隐零点左侧，
        // alpha 还有 2%~8%，深色表盘上就是「左沿外隐约漏出一点字符」。
        canvas.clipRect(getCompoundPaddingLeft(), 0f,
                getCompoundPaddingLeft() + avail, (float) getHeight());
        // -firstBearingPx：把首字自带的左留白抵掉，停住时首字墨迹与分割线左端同一竖线
        canvas.translate(getCompoundPaddingLeft() - offsetPx - firstBearingPx, getTotalPaddingTop());
        textLayout.draw(canvas);

        // 第二遍：文字跑出左边后，把开头接在尾部。注意画布此刻**已经**左移了 offsetPx，
        // 所以这里只用「一整段文字 + 空隙」做位移 —— 再减一次 offset 会把副本推到屏幕外
        // （上一版就是这个 bug：副本位置算成了 padL + cw + gap − 2*offset）。
        float second = contentWidth + gapPx - offsetPx;
        if (second < avail) {
            canvas.save();
            canvas.translate(contentWidth + gapPx, 0f);
            // 副本整段右移了 cw+gap，渐变的零点也必须跟着右移同样的距离。
            //
            // 2026-12-13 修：原先没换矩阵，副本在局部坐标里比正本多出 cw+gap，
            // 算出来的渐变位置就成了「远小于 0」的一串负数 —— 被 CLAMP 全钉在域首的实色上，
            // 右沿的淡入整个失效。表现是：滚动的文字不是渐隐进来，而是硬生生从边沿冒出来
            // （停住时副本还在屏外，所以「停顿时看着正常」）。
            applyFadeShift(fadeShift - (contentWidth + gapPx));
            textLayout.draw(canvas);
            canvas.restore();
            applyFadeShift(fadeShift);   // 还原，后续绘制仍按正本对齐
        }
        canvas.restore();

        paint.setShader(null);
    }
}
