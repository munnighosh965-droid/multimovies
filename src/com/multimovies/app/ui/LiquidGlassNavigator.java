package com.multimovies.app.ui;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Apple-style Liquid Glass floating bottom navigator matching the reference video:
 * - Captures live backdrop content behind the floating capsule dock and blurs/refracts it via AGSL
 * - Renders underlying unselected tabs into a RenderNode
 * - Moves a spring-physics clear refracting GlassLens pill that magnifies and bends light
 *   across the icons as you tap, scrub across the bar, or swipe between pages.
 */
public class LiquidGlassNavigator extends FrameLayout implements GlassBackdropHost.BackdropListener {

    public interface OnTabListener {
        void onTabSelected(int index);
        void onTabScrub(float fraction);
        void onTabScrubEnd(int targetIndex);
    }

    private final GlassBackdropHost backdropHost;
    private final String[] labels;
    private final int[] iconRes;

    private BarBackdropView barBackdrop;
    private TabsLayerView baseTabsLayer;
    private LensSliceView lensView;
    private LinearLayout foregroundTabs;
    private ImageView[] baseIcons;
    private TextView[] baseLabels;
    private ImageView[] fgIcons;
    private TextView[] fgLabels;

    private OnTabListener listener;

    private int selectedIndex = 0;
    private int lastBaseSelected = -1;
    private boolean lastShowAllBase = false;
    private float targetLensPos = 0f;
    private float springPos = 0f;
    private float springVel = 0f;
    private float swellPos = 0f;
    private float swellVel = 0f;
    private boolean isPressedOrDragging = false;
    private boolean externalScrub = false;
    private long lastFrameNanos = 0L;
    private boolean animRunning = false;
    private float touchLocalX = 0f;
    private float downX = 0f;
    private boolean movedDuringTouch = false;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!animRunning) {
                return;
            }
            float dt = lastFrameNanos == 0L
                    ? (1f / 60f)
                    : Math.min(0.033f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f);
            lastFrameNanos = frameTimeNanos;

            // Spring for horizontal lens travel
            float kPos = externalScrub ? 340f : 260f;
            float dPos = externalScrub ? 32f : 24f;
            float accelPos = (targetLensPos - springPos) * kPos - springVel * dPos;
            springVel += accelPos * dt;
            springPos += springVel * dt;

            // Spring for glass swell/magnification during press or movement
            boolean traveling = Math.abs(targetLensPos - springPos) > 0.04f || Math.abs(springVel) > 0.15f;
            float targetSwell = (isPressedOrDragging || traveling) ? 1f : 0f;
            float accelSwell = (targetSwell - swellPos) * 280f - swellVel * 22f;
            swellVel += accelSwell * dt;
            swellPos += swellVel * dt;

            layoutLens();

            boolean settled = !isPressedOrDragging && !externalScrub
                    && Math.abs(targetLensPos - springPos) < 0.002f
                    && Math.abs(springVel) < 0.005f
                    && Math.abs(targetSwell - swellPos) < 0.004f
                    && Math.abs(swellVel) < 0.005f;
            if (settled) {
                springPos = targetLensPos;
                springVel = 0f;
                swellPos = 0f;
                swellVel = 0f;
                layoutLens();
                animRunning = false;
                lastFrameNanos = 0L;
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
        }
    };

    public LiquidGlassNavigator(Context context, GlassBackdropHost backdropHost,
                                String[] labels, int[] iconRes) {
        super(context);
        this.backdropHost = backdropHost;
        this.labels = labels;
        this.iconRes = iconRes;
        this.baseIcons = new ImageView[labels.length];
        this.baseLabels = new TextView[labels.length];
        this.fgIcons = new ImageView[labels.length];
        this.fgLabels = new TextView[labels.length];

        buildUi();
        if (backdropHost != null) {
            backdropHost.addBackdropListener(this);
        }
    }

    public void setOnTabListener(OnTabListener listener) {
        this.listener = listener;
    }

    public void setPageFraction(float fraction, boolean activeSwipe) {
        this.externalScrub = activeSwipe;
        this.targetLensPos = Math.max(0f, Math.min(labels.length - 1, fraction));
        if (activeSwipe) {
            this.springPos = this.targetLensPos;
        }
        int nearest = Math.round(this.targetLensPos);
        if (nearest != selectedIndex) {
            selectedIndex = nearest;
            updateForegroundColors();
        }
        startSpring();
    }

    public void setSelectedIndex(int index) {
        int clamped = Math.max(0, Math.min(labels.length - 1, index));
        this.selectedIndex = clamped;
        this.externalScrub = false;
        this.targetLensPos = clamped;
        updateForegroundColors();
        startSpring();
    }

    private void buildUi() {
        Context ctx = getContext();
        setClipChildren(false);
        setClipToPadding(false);

        int barRadius = GlassStyle.dp(ctx, 34);
        setElevation(GlassStyle.dp(ctx, 18));
        setBackground(GlassStyle.glassPanel(ctx, 34, 0xA80E1119, 0x3CFFFFFF));

        // 1. Real-time blurred & refracted backdrop slice inside pill
        barBackdrop = new BarBackdropView(ctx);
        if (Build.VERSION.SDK_INT < 31) {
            barBackdrop.setVisibility(View.GONE);
        }
        GlassStyle.clipRounded(barBackdrop, 34);
        addView(barBackdrop, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Container inset matching pill padding
        int pad = GlassStyle.dp(ctx, 5);
        FrameLayout inner = new FrameLayout(ctx);
        inner.setClipChildren(false);
        inner.setClipToPadding(false);
        LayoutParams innerLp = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        innerLp.setMargins(pad, pad, pad, pad);
        addView(inner, innerLp);

        // 2. Underlying muted tabs layer (recorded into RenderNode for lens refraction)
        baseTabsLayer = new TabsLayerView(ctx);
        LinearLayout baseRow = buildTabRow(false);
        baseTabsLayer.addView(baseRow, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        inner.addView(baseTabsLayer, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Traveling Clear Refracting Liquid Glass Lens pill
        lensView = new LensSliceView(ctx);
        inner.addView(lensView, new LayoutParams(GlassStyle.dp(ctx, 72), ViewGroup.LayoutParams.MATCH_PARENT));

        // 4. Crisp active foreground labels/icons
        foregroundTabs = buildTabRow(true);
        inner.addView(foregroundTabs, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        updateForegroundColors();
        post(new Runnable() {
            @Override
            public void run() {
                layoutLens();
            }
        });
    }

    private LinearLayout buildTabRow(boolean isForeground) {
        Context ctx = getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        for (int i = 0; i < labels.length; i++) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);

            ImageView iv = new ImageView(ctx);
            iv.setImageResource(iconRes[i]);
            iv.setColorFilter(isForeground ? Color.TRANSPARENT : 0xFF939BAE);
            col.addView(iv, new LinearLayout.LayoutParams(
                    GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 20)));

            TextView tv = new TextView(ctx);
            tv.setText(labels[i]);
            tv.setTextSize(9.5f);
            tv.setLetterSpacing(0.05f);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setMaxLines(1);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(isForeground ? Color.TRANSPARENT : 0xFF939BAE);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tvLp.topMargin = GlassStyle.dp(ctx, 2);
            col.addView(tv, tvLp);

            if (isForeground) {
                fgIcons[i] = iv;
                fgLabels[i] = tv;
            } else {
                baseIcons[i] = iv;
                baseLabels[i] = tv;
            }
            row.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        return row;
    }

    private void updateForegroundColors() {
        boolean showAllBase = swellPos > 0.12f || isPressedOrDragging;
        boolean baseChanged = (showAllBase != lastShowAllBase) || (selectedIndex != lastBaseSelected);
        lastShowAllBase = showAllBase;
        lastBaseSelected = selectedIndex;
        for (int i = 0; i < labels.length; i++) {
            boolean active = i == selectedIndex;
            int fg = active ? Color.WHITE : Color.TRANSPARENT;
            if (fgIcons[i] != null) {
                fgIcons[i].setColorFilter(fg);
            }
            if (fgLabels[i] != null) {
                fgLabels[i].setTextColor(fg);
            }
            int baseColor = (!showAllBase && active) ? Color.TRANSPARENT : 0xFF939BAE;
            if (baseIcons[i] != null) {
                baseIcons[i].setColorFilter(baseColor);
            }
            if (baseLabels[i] != null) {
                baseLabels[i].setTextColor(baseColor);
            }
        }
        if (baseChanged && baseTabsLayer != null) {
            baseTabsLayer.invalidate();
        }
    }

    private void startSpring() {
        if (!animRunning) {
            animRunning = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (barBackdrop != null && w > 2 && h > 2) {
            LiquidGlassEngine.applyGlassEffect(
                    barBackdrop, w, h, h * 0.5f,
                    LiquidGlassEngine.GlassSpec.floatingBar(),
                    0f, 0f, 0f);
        }
        layoutLens();
    }

    private void layoutLens() {
        if (lensView == null || baseTabsLayer == null) {
            return;
        }
        int totalW = baseTabsLayer.getWidth();
        int totalH = baseTabsLayer.getHeight();
        if (totalW <= 0 || totalH <= 0) {
            return;
        }
        float count = labels.length;
        float tabW = totalW / count;
        float swell = Math.max(0f, Math.min(1.15f, swellPos));

        float lensW = tabW * (1f + 0.11f * swell);
        float lensH = totalH * (1f + 0.14f * swell);
        float centerX = tabW * (springPos + 0.5f);
        float left = centerX - lensW * 0.5f;
        float top = (totalH - lensH) * 0.5f;

        LayoutParams lp = (LayoutParams) lensView.getLayoutParams();
        int intW = Math.max(4, Math.round(lensW));
        int intH = Math.max(4, Math.round(lensH));
        if (lp.width != intW || lp.height != intH) {
            lp.width = intW;
            lp.height = intH;
            lensView.setLayoutParams(lp);
        }
        lensView.setTranslationX(left);
        lensView.setTranslationY(top);
        lensView.updateOptics(intW, intH, swell, touchLocalX - centerX);
        lensView.invalidate();

        updateForegroundColors();
        if (foregroundTabs != null) {
            foregroundTabs.setAlpha(Math.max(0f, 1f - swell * 1.15f));
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int innerW = baseTabsLayer.getWidth();
        if (innerW <= 0) {
            return super.onTouchEvent(event);
        }
        float pad = GlassStyle.dp(getContext(), 5);
        float relX = Math.max(0f, Math.min(innerW, event.getX() - pad));
        touchLocalX = relX;
        float tabW = (float) innerW / labels.length;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if(SpatialMotion.enabled(getContext()))animate().scaleX(.98f).scaleY(.94f).setDuration(95).start();
                downX = relX;
                movedDuringTouch = false;
                isPressedOrDragging = true;
                externalScrub = true;
                startSpring();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (Math.abs(relX - downX) > GlassStyle.dp(getContext(), 8)) {
                    movedDuringTouch = true;
                }
                if (movedDuringTouch) {
                    float frac = (relX / tabW) - 0.5f;
                    frac = Math.max(0f, Math.min(labels.length - 1, frac));
                    targetLensPos = frac;
                    selectedIndex = Math.round(frac);
                    updateForegroundColors();
                    if (listener != null) {
                        listener.onTabScrub(frac);
                    }
                    startSpring();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().scaleX(1).scaleY(1).setInterpolator(new android.view.animation.OvershootInterpolator(.9f)).setDuration(240).start();
                isPressedOrDragging = false;
                externalScrub = false;
                int target = event.getActionMasked() == MotionEvent.ACTION_CANCEL && !movedDuringTouch
                        ? selectedIndex : movedDuringTouch
                        ? Math.round(targetLensPos)
                        : Math.max(0, Math.min(labels.length - 1, (int) (relX / tabW)));
                selectedIndex = target;
                targetLensPos = target;
                updateForegroundColors();
                startSpring();
                if (listener != null && (movedDuringTouch || event.getActionMasked() == MotionEvent.ACTION_UP)) {
                    if (movedDuringTouch) {
                        listener.onTabScrubEnd(target);
                    } else {
                        listener.onTabSelected(target);
                    }
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public void onBackdropUpdated() {
        if (barBackdrop != null) {
            barBackdrop.postInvalidateOnAnimation();
        }
        if (lensView != null) {
            lensView.postInvalidateOnAnimation();
        }
    }

    public void destroy() {
        animRunning = false;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        if (backdropHost != null) {
            backdropHost.removeBackdropListener(this);
        }
    }

    /** Samples live screen content behind the bottom navigator capsule. */
    private final class BarBackdropView extends View {
        BarBackdropView(Context ctx) {
            super(ctx);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (backdropHost != null && backdropHost.canSample()) {
                canvas.drawColor(0xFF0E1118);
                backdropHost.drawSliceForView(canvas, this);
            }
        }
    }

    /** Records underlying unselected tab icons/labels into a RenderNode on API 31+. */
    private static final class TabsLayerView extends FrameLayout {
        private Object nodeObj;
        private boolean hasRecorded = false;
        private final int[] myLoc = new int[2];

        TabsLayerView(Context ctx) {
            super(ctx);
            if (Build.VERSION.SDK_INT >= 31) {
                nodeObj = Api31TabsHelper.createNode("mm_nav_tabs");
            }
        }

        void drawSliceForLens(Canvas canvas, View lens) {
            if (Build.VERSION.SDK_INT < 31 || !hasRecorded || nodeObj == null || !canvas.isHardwareAccelerated()) {
                return;
            }
            getLocationInWindow(myLoc);
            int[] lensLoc = new int[2];
            lens.getLocationInWindow(lensLoc);
            canvas.save();
            canvas.translate(myLoc[0] - lensLoc[0], myLoc[1] - lensLoc[1]);
            Api31TabsHelper.draw(canvas, nodeObj);
            canvas.restore();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            if (Build.VERSION.SDK_INT >= 31 && nodeObj != null && canvas.isHardwareAccelerated()
                    && getWidth() > 0 && getHeight() > 0) {
                Api31TabsHelper.beginAndRecord(this, nodeObj, getWidth(), getHeight(), canvas);
                hasRecorded = true;
                return;
            }
            super.dispatchDraw(canvas);
        }

        void superDispatch(Canvas canvas) {
            super.dispatchDraw(canvas);
        }

        @TargetApi(31)
        private static final class Api31TabsHelper {
            static Object createNode(String name) {
                return new RenderNode(name);
            }

            static void beginAndRecord(TabsLayerView view, Object nodeObj, int w, int h, Canvas out) {
                RenderNode node = (RenderNode) nodeObj;
                node.setPosition(0, 0, w, h);
                RecordingCanvas rc = node.beginRecording(w, h);
                try {
                    view.superDispatch(rc);
                } finally {
                    node.endRecording();
                }
                out.drawRenderNode(node);
            }

            static void draw(Canvas canvas, Object nodeObj) {
                canvas.drawRenderNode((RenderNode) nodeObj);
            }
        }
    }

    /** Traveling refracting clear glass pill over the tabs. */
    private final class LensSliceView extends View {
        private int lastW = 0;
        private int lastH = 0;

        LensSliceView(Context ctx) {
            super(ctx);
            GlassStyle.clipRounded(this, 30);
            setBackground(GlassStyle.glassPanel(ctx, 30, 0x36FFFFFF, 0x58FFFFFF));
        }

        void updateOptics(int w, int h, float swell, float glowOffsetX) {
            if (w < 2 || h < 2) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 33) {
                setBackground(null);
                LiquidGlassEngine.GlassSpec spec = LiquidGlassEngine.GlassSpec.clearLens();
                float frost = Math.max(0.08f, 0.20f - 0.10f * swell);
                spec.tintColor = 0xFF3A4256;
                spec.frostAlpha = frost;
                spec.magnify = 0.14f * swell;
                spec.refractionPx = 6f + 16f * swell;
                spec.dispersion = 0.15f + 0.25f * swell;
                spec.blurRadiusPx = 0f;
                spec.rimIntensity = 0.65f + 0.30f * swell;
                spec.borderAlpha = 0.44f;
                spec.transparentLens = true;
                LiquidGlassEngine.applyGlassEffect(
                        this, w, h, h * 0.5f, spec, glowOffsetX, 0f, 0.35f * swell);
            } else if (w != lastW || h != lastH) {
                lastW = w;
                lastH = h;
                GlassStyle.clipRounded(this, Math.round(h / getResources().getDisplayMetrics().density * 0.5f));
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (Build.VERSION.SDK_INT >= 31 && baseTabsLayer != null) {
                baseTabsLayer.drawSliceForLens(canvas, this);
            }
            super.onDraw(canvas);
        }
    }
}
