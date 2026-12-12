package com.multimovies.app.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewOutlineProvider;

/** Native Liquid Glass drawables, rounded clipping, ripples, and Android 12+ RenderEffect blur. */
public final class GlassStyle {

    public static final int COLOR_BG = 0xFF080A0D;
    public static final int COLOR_CARD = 0xFF131722;
    public static final int COLOR_ACCENT = 0xFFE50922;
    public static final int COLOR_TEXT_PRIMARY = 0xFFF6F8FC;
    public static final int COLOR_TEXT_SECONDARY = 0xFFB0B8C9;
    public static final int COLOR_TEXT_MUTED = 0xFF7B8499;
    public static final int COLOR_GOLD = 0xFFF7C948;

    private GlassStyle() {
    }

    public static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    public static int statusBarHeight(Context ctx) {
        int resId = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? ctx.getResources().getDimensionPixelSize(resId) : dp(ctx, 24);
    }

    public static Drawable glassPanel(Context ctx, int radiusDp, int fillColor, int borderColor) {
        float r = dp(ctx, radiusDp);
        int topHighlight = Color.argb(
                Math.min(255, Color.alpha(fillColor) + 28),
                Math.min(255, Color.red(fillColor) + 26),
                Math.min(255, Color.green(fillColor) + 26),
                Math.min(255, Color.blue(fillColor) + 32));

        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topHighlight, fillColor});
        base.setCornerRadius(r);
        base.setStroke(Math.max(1, Math.round(ctx.getResources().getDisplayMetrics().density * 0.9f)), borderColor);

        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x2EFFFFFF, 0x08FFFFFF, 0x00000000});
        sheen.setCornerRadius(r);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, sheen});
        return new GlassSurface(wrapRipple(layers, r, 0x26FFFFFF), r, ctx.getResources().getDisplayMetrics().density);
    }

    public static Drawable glassCircle(Context ctx, int fillColor, int borderColor) {
        GradientDrawable base = new GradientDrawable();
        base.setShape(GradientDrawable.OVAL);
        base.setColor(fillColor);
        base.setStroke(Math.max(1, dp(ctx, 1)), borderColor);

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        return new GlassSurface(new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), base, mask), -1, ctx.getResources().getDisplayMetrics().density);
    }

    public static Drawable tintedAccentButton(Context ctx, int radiusDp) {
        float r = dp(ctx, radiusDp);
        GradientDrawable grad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFFF4253B, 0xFFC8061C});
        grad.setCornerRadius(r);
        grad.setStroke(Math.max(1, dp(ctx, 1)), 0x60FFFFFF);
        return new GlassSurface(wrapRipple(grad, r, 0x36FFFFFF), r, ctx.getResources().getDisplayMetrics().density);
    }

    public static Drawable heroScrimBottom() {
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00080A0D, 0x66080A0D, 0xE6080A0D, 0xFF080A0D});
    }

    public static Drawable heroScrimTop() {
        return new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xCC080A0D, 0x33080A0D, 0x00080A0D});
    }

    public static Drawable cardBottomFade(float radiusPx) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x22000000, 0xCC06080C});
        gd.setCornerRadii(new float[]{0, 0, 0, 0, radiusPx, radiusPx, radiusPx, radiusPx});
        return gd;
    }

    private static Drawable wrapRipple(Drawable content, float radiusPx, int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(radiusPx);
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static void clipRounded(View view, final int radiusDp) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(v.getContext(), radiusDp));
            }
        });
        view.setClipToOutline(true);
    }

    /** Applies GPU RenderEffect blur on Android 12+ (API 31+) to ambient background layers only. */
    public static void applyAmbientBlur(View view, float radiusPx) {
        if (Build.VERSION.SDK_INT >= 31 && view != null) {
            view.setRenderEffect(RenderEffect.createBlurEffect(
                    radiusPx, radiusPx, Shader.TileMode.CLAMP));
        }
    }
}
