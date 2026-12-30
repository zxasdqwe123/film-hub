package com.filmhub.player;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;

/** 暗黑影院风格 UI 辅助工具(支持手机触控与电视遥控器焦点高亮)。 */
public class UiUtil {
    public static final int BG_DARK = 0xFF0D0F14;
    public static final int BG_SURFACE = 0xFF171B24;
    public static final int BG_CARD = 0xFF1F2430;
    public static final int ACCENT = 0xFF3B82F6;
    public static final int ACCENT_DIM = 0xFF1E3A5F;
    public static final int TEXT_PRIMARY = 0xFFF3F4F6;
    public static final int TEXT_SECONDARY = 0xFF9CA3AF;

    public static int dp(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable roundRect(int fillColor, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable roundRectStroke(int fillColor, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setStroke(strokePx, strokeColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    /** 电视遥控器选中或按压时高亮边框 */
    public static StateListDrawable focusableCard(Context ctx, int normalFill, int radiusDp) {
        int r = dp(ctx, radiusDp);
        int stroke = dp(ctx, 2);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, roundRectStroke(normalFill, ACCENT, stroke, r));
        sld.addState(new int[]{android.R.attr.state_pressed}, roundRectStroke(ACCENT_DIM, ACCENT, stroke, r));
        sld.addState(new int[]{}, roundRect(normalFill, r));
        return sld;
    }

    public static StateListDrawable primaryButtonBg(Context ctx) {
        int r = dp(ctx, 10);
        int stroke = dp(ctx, 2);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, roundRectStroke(ACCENT, Color.WHITE, stroke, r));
        sld.addState(new int[]{android.R.attr.state_pressed}, roundRect(0xFF2563EB, r));
        sld.addState(new int[]{}, roundRect(ACCENT, r));
        return sld;
    }
}
