package com.multimovies.app.ui;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.animation.OvershootInterpolator;

/**
 * Android adaptation of glass-layer.tsx from bilalgursen/liquid-glass
 * 4715a2b100851dd073d2a92a814738b84d6a6629. See assets/licenses/liquid-glass.txt.
 * Animate only the material so text and hit targets remain stable.
 */
final class GlassSurface extends LayerDrawable {
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF edge = new RectF();
    private final float radius, density;
    private float response, target;
    private ValueAnimator motion;

    GlassSurface(Drawable ripple, float radius, float density) {
        super(new Drawable[]{ripple});
        this.radius = radius;
        this.density = density;
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1f, density * .85f));
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        if (bounds.isEmpty()) return;
        edge.set(bounds);
        edge.inset(rim.getStrokeWidth() / 2, rim.getStrokeWidth() / 2);
        rim.setShader(new LinearGradient(edge.left, edge.top, edge.right, edge.bottom,
                new int[]{0xA8FFFFFF,0x23FFFFFF,0x08BCD7FF,0x65E0EFFF},
                new float[]{0,.32f,.62f,1}, Shader.TileMode.CLAMP));
    }

    @Override public boolean isStateful() { return true; }

    @Override protected boolean onStateChange(int[] state) {
        boolean changed = super.onStateChange(state);
        boolean pressed = false, hovered = false, enabled = false;
        for (int id : state) {
            if (id == android.R.attr.state_pressed) pressed = true;
            if (id == android.R.attr.state_hovered) hovered = true;
            if (id == android.R.attr.state_enabled) enabled = true;
        }
        float next = !enabled ? 0 : pressed ? .08f : hovered ? .04f : 0;
        if (next == target) return changed;
        target = next;
        if (motion != null) motion.cancel();
        motion = ValueAnimator.ofFloat(response, target);
        motion.setDuration(target > 0 ? 155 : 270);
        motion.setInterpolator(new OvershootInterpolator(target > 0 ? .45f : 1.25f));
        motion.addUpdateListener(a -> {
            response = (Float) a.getAnimatedValue();
            invalidateSelf();
        });
        motion.start();
        return true;
    }

    @Override public void jumpToCurrentState() {
        super.jumpToCurrentState();
        if (motion != null) motion.end();
    }

    @Override public void draw(Canvas canvas) {
        if (edge.isEmpty()) return;
        int save = canvas.save();
        float scale = 1 + Math.min(response, 12 * density / Math.max(1, edge.width()));
        canvas.scale(scale, scale, edge.centerX(), edge.centerY());
        super.draw(canvas);
        rim.setAlpha(Math.min(255, Math.round((.63f + 4 * response) * getAlpha())));
        if (radius < 0) canvas.drawOval(edge, rim);
        else canvas.drawRoundRect(edge, radius, radius, rim);
        canvas.restoreToCount(save);
    }
}
