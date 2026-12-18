package com.qinghe.music163pro.util;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/**
 * 消息中心 / 聊天页共用的小组件：头像、未读角标、相对时间。
 */
public final class MessageUi {

    private static final int[] AVATAR_COLORS = {
            0xFF5C6BC0, 0xFF26A69A, 0xFFEF5350, 0xFFFFA726,
            0xFFAB47BC, 0xFF66BB6A, 0xFFEC407A, 0xFF42A5F5
    };

    private MessageUi() {
    }

    /** 圆形头像：有 URL 走网络图，失败/无图退化成「首字色块」。 */
    public static View avatar(Activity a, String nickname, long userId, String avatarUrl, int sizeDp) {
        int size = BilibiliUi.px(a, sizeDp);
        int colorIndex = (int) (Math.abs(userId) % AVATAR_COLORS.length);
        if (avatarUrl != null && !avatarUrl.isEmpty()) {
            ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(AVATAR_COLORS[colorIndex]);
            iv.setBackground(bg);
            iv.setClipToOutline(true);
            iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            NetworkImageLoader.load(iv, avatarUrl);
            return iv;
        }
        TextView tv = new TextView(a);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, BilibiliUi.px(a, Math.round(sizeDp * 0.46f)));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        String initial = "";
        if (nickname != null && !nickname.isEmpty()) {
            initial = new String(Character.toChars(nickname.codePointAt(0)));
        }
        tv.setText(initial);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(AVATAR_COLORS[colorIndex]);
        tv.setBackground(bg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return tv;
    }

    /** 未读角标（数字圆点）；count<=0 返回 null。 */
    public static TextView unreadBadge(Activity a, int count) {
        if (count <= 0) {
            return null;
        }
        TextView tv = new TextView(a);
        tv.setText(count > 99 ? "99+" : String.valueOf(count));
        tv.setTextColor(UiKit.COLOR_ON_ACCENT);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, BilibiliUi.px(a, 9));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(BilibiliUi.px(a, 16));
        tv.setPadding(BilibiliUi.px(a, 4), 0, BilibiliUi.px(a, 4), 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, BilibiliUi.px(a, 16)));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(BilibiliUi.px(a, 8));
        bg.setColor(ThemeManager.accentColor(a));
        tv.setBackground(bg);
        return tv;
    }

    /** 消息时间：今天 HH:mm / 昨天 / M月d日 / yyyy-MM-dd。 */
    public static String formatTime(long ms) {
        if (ms <= 0) {
            return "";
        }
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        boolean sameYear = now.get(Calendar.YEAR) == t.get(Calendar.YEAR);
        boolean sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR);
        if (sameDay) {
            return pad(t.get(Calendar.HOUR_OF_DAY)) + ":" + pad(t.get(Calendar.MINUTE));
        }
        Calendar y = Calendar.getInstance();
        y.add(Calendar.DAY_OF_YEAR, -1);
        if (sameYear && y.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)) {
            return "昨天";
        }
        if (sameYear) {
            return (t.get(Calendar.MONTH) + 1) + "月" + t.get(Calendar.DAY_OF_MONTH) + "日";
        }
        return t.get(Calendar.YEAR) + "-" + pad(t.get(Calendar.MONTH) + 1)
                + "-" + pad(t.get(Calendar.DAY_OF_MONTH));
    }

    private static String pad(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }
}
