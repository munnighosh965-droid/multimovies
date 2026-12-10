package com.multimovies.app.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.ImageLoader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Interactive 3D cylindrical Rotunda poster well matching the MultiMovies website aesthetic.
 * Renders rounded movie posters in tilted orbital tiers with metallic ring rails, crimson/amber
 * sanctuary lighting, touch spin inertia, ring paging across all catalog items, and tap hit-testing.
 */
public class RoundPosterWellView extends View {

    public interface OnPosterListener {
        void onPosterSelected(TitleItem item);
        void onFocusedChanged(TitleItem item, int indexInCatalog, int ringPage, int totalRingPages);
    }

    private static final int TIERS = 5;
    private static final int SLOTS_PER_RING = 16;
    public static final int PANELS_PER_PAGE = TIERS * SLOTS_PER_RING; // 80 panels at once like website rotunda

    private static final class PanelSlot {
        int tier;
        int slotIdx;
        int catalogIdx;
        TitleItem item;
        float theta;
        float depth;
        float screenX;
        float screenY;
        float scale;
        float halfW;
        float halfH;
        final Matrix matrix = new Matrix();
    }

    private final ImageLoader imageLoader;
    private final int touchSlop;

    private final List<TitleItem> allItems = new ArrayList<TitleItem>();
    private final List<PanelSlot> activePanels = new ArrayList<PanelSlot>(PANELS_PER_PAGE);
    private final List<PanelSlot> sortedPanels = new ArrayList<PanelSlot>(PANELS_PER_PAGE);
    private final Map<String, Bitmap> slotBitmaps = new HashMap<String, Bitmap>();
    private final Set<String> pendingUrls = new HashSet<String>();

    private final Camera camera3d = new Camera();
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowCrimsonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowAmberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint railPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint floorRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF ovalRect = new RectF();
    private final Path clipPath = new Path();
    private final Matrix drawMatrix = new Matrix();
    private final float[] cornerPts = new float[8];

    private OnPosterListener listener;
    private int ringPage = 0;
    private float spinAngle = 0f;
    private float spinVel = 0f;
    private float verticalShift = 0f;
    private int topSafePx = 0;
    private int bottomSafePx = 0;
    private long lastFrameMs = 0L;
    private int dragMode = 0; // 0=none, 1=horizontal, 2=vertical
    private boolean touchDown = false;
    private float downX = 0f;
    private float downY = 0f;
    private float lastMoveX = 0f;
    private float lastMoveY = 0f;
    private long downTimeMs = 0L;
    private int lastFocusedCatalogIdx = -1;
    private boolean animScheduled = false;
    private int cachedW = -1;
    private int cachedH = -1;

    private final Comparator<PanelSlot> depthComparator = new Comparator<PanelSlot>() {
        @Override
        public int compare(PanelSlot a, PanelSlot b) {
            return Float.compare(a.depth, b.depth);
        }
    };

    public RoundPosterWellView(Context context) {
        super(context);
        this.imageLoader = ImageLoader.get(context);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setLayerType(LAYER_TYPE_HARDWARE, null);
        initPaints(context);
    }

    private void initPaints(Context ctx) {
        bgPaint.setColor(0xFF05070C);

        railPaint.setStyle(Paint.Style.STROKE);
        railPaint.setStrokeWidth(Math.max(1.2f, GlassStyle.dp(ctx, 1)));
        railPaint.setColor(0x28FFFFFF);

        floorRingPaint.setStyle(Paint.Style.STROKE);
        floorRingPaint.setStrokeWidth(Math.max(2f, GlassStyle.dp(ctx, 2)));
        floorRingPaint.setColor(0x6CE50922);

        cardFillPaint.setStyle(Paint.Style.FILL);
        cardFillPaint.setColor(0xFF121824);

        shadePaint.setStyle(Paint.Style.FILL);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, GlassStyle.dp(ctx, 1)));
        rimPaint.setColor(0x36FFFFFF);

        focusRimPaint.setStyle(Paint.Style.STROKE);
        focusRimPaint.setStrokeWidth(Math.max(2f, GlassStyle.dp(ctx, 2)));
        focusRimPaint.setColor(0xCCE50922);

        textPaint.setColor(0xB8FFFFFF);
        textPaint.setTextSize(GlassStyle.dp(ctx, 10));
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnPosterListener(OnPosterListener listener) {
        this.listener = listener;
    }

    public void setSafeInsets(int topPx, int bottomPx) {
        this.topSafePx = Math.max(0, topPx);
        this.bottomSafePx = Math.max(0, bottomPx);
        invalidate();
    }

    public int getRingPage() {
        return ringPage;
    }

    public int getTotalRingPages() {
        if (allItems.isEmpty()) {
            return 1;
        }
        return Math.max(1, (allItems.size() + PANELS_PER_PAGE - 1) / PANELS_PER_PAGE);
    }

    public void setRingPage(int page) {
        int totalPages = getTotalRingPages();
        int next = ((page % totalPages) + totalPages) % totalPages;
        if (next != ringPage) {
            ringPage = next;
            rebuildActivePanels();
            invalidate();
        }
    }

    public void nextRingPage() {
        setRingPage(ringPage + 1);
    }

    public void prevRingPage() {
        setRingPage(ringPage - 1);
    }

    public void setItems(List<TitleItem> items, boolean resetToFirstRing) {
        allItems.clear();
        if (items != null) {
            allItems.addAll(items);
        }
        if (resetToFirstRing) {
            ringPage = 0;
            spinAngle = 0f;
            spinVel = 0f;
            verticalShift = 0f;
            lastFocusedCatalogIdx = -1;
        } else if (ringPage >= getTotalRingPages()) {
            ringPage = Math.max(0, getTotalRingPages() - 1);
        }
        rebuildActivePanels();
        invalidate();
    }

    private void rebuildActivePanels() {
        activePanels.clear();
        sortedPanels.clear();
        if (allItems.isEmpty()) {
            notifyFocus(-1);
            return;
        }

        int total = allItems.size();
        int startIdx = ringPage * PANELS_PER_PAGE;
        int sliceLen = Math.min(PANELS_PER_PAGE, Math.max(1, total - startIdx));
        float stepTheta = (float) (Math.PI * 2.0 / SLOTS_PER_RING);

        for (int tier = 0; tier < TIERS; tier++) {
            float stagger = (tier % 2 == 1) ? (stepTheta * 0.5f) : 0f;
            for (int slot = 0; slot < SLOTS_PER_RING; slot++) {
                int localSlot = tier * SLOTS_PER_RING + slot;
                int catIdx = startIdx + (localSlot % sliceLen);
                if (catIdx >= total) {
                    catIdx = localSlot % total;
                }
                TitleItem item = allItems.get(catIdx);

                PanelSlot ps = new PanelSlot();
                ps.tier = tier;
                ps.slotIdx = slot;
                ps.catalogIdx = catIdx;
                ps.item = item;
                ps.theta = slot * stepTheta + stagger;
                activePanels.add(ps);
                sortedPanels.add(ps);

                String url = bestPosterUrl(item);
                requestBitmapIfNeeded(url);
            }
        }
    }

    private static String bestPosterUrl(TitleItem item) {
        if (item == null) {
            return "";
        }
        return (item.poster != null && !item.poster.isEmpty()) ? item.poster : item.backdrop;
    }

    private void requestBitmapIfNeeded(final String url) {
        if (url == null || url.isEmpty() || slotBitmaps.containsKey(url)) {
            return;
        }
        Bitmap cached = imageLoader.getCachedBitmap(url, 260);
        if (cached != null) {
            slotBitmaps.put(url, cached);
            return;
        }
        if (!pendingUrls.add(url)) {
            return;
        }
        imageLoader.loadBitmap(url, 260, new ImageLoader.BitmapCallback() {
            @Override
            public void onBitmap(String loadedUrl, Bitmap bitmap) {
                pendingUrls.remove(loadedUrl);
                if (bitmap != null && !bitmap.isRecycled()) {
                    if (slotBitmaps.size() > 180) {
                        slotBitmaps.clear();
                    }
                    slotBitmaps.put(loadedUrl, bitmap);
                    postInvalidate();
                }
            }
        });
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cachedW = w;
        cachedH = h;
        if (w > 0 && h > 0) {
            glowCrimsonPaint.setShader(new RadialGradient(
                    w * 0.5f, h * 0.80f, Math.max(w, h) * 0.52f,
                    new int[]{0x4CE50922, 0x1AE50922, 0x0005070C},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP));
            glowAmberPaint.setShader(new RadialGradient(
                    w * 0.52f, h * 0.25f, w * 0.55f,
                    new int[]{0x28FF8A2B, 0x0FFF8A2B, 0x0005070C},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
            bgPaint.setShader(new LinearGradient(
                    0f, 0f, 0f, h,
                    new int[]{0xFF070A12, 0xFF05070C, 0xFF0A0910},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
        }
    }

    @Override
    public boolean canScrollHorizontally(int direction) {
        return !allItems.isEmpty();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (allItems.isEmpty()) {
            return super.onTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDown = true;
                dragMode = 0;
                downX = lastMoveX = ev.getX();
                downY = lastMoveY = ev.getY();
                downTimeMs = SystemClock.uptimeMillis();
                spinVel = 0f;
                ViewParent p = getParent();
                if (p != null) {
                    p.requestDisallowInterceptTouchEvent(true);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                float dxTotal = ev.getX() - downX;
                float dyTotal = ev.getY() - downY;
                if (dragMode == 0) {
                    if (Math.abs(dxTotal) > touchSlop * 1.15f && Math.abs(dxTotal) >= Math.abs(dyTotal)) {
                        dragMode = 1;
                    } else if (Math.abs(dyTotal) > touchSlop * 1.15f && Math.abs(dyTotal) > Math.abs(dxTotal)) {
                        dragMode = 2;
                    }
                }
                if (dragMode == 2) {
                    float stepDy = ev.getY() - lastMoveY;
                    lastMoveY = ev.getY();
                    float h = Math.max(1f, getHeight());
                    float maxShift = h * 0.22f;
                    verticalShift = Math.max(-maxShift, Math.min(maxShift, verticalShift + stepDy * 0.85f));
                    invalidate();
                    return true;
                }
                float stepDx = ev.getX() - lastMoveX;
                lastMoveX = ev.getX();
                lastMoveY = ev.getY();
                float w = Math.max(1f, getWidth());
                float dAngle = (stepDx / w) * 3.1f;
                spinAngle += dAngle;
                spinVel = dAngle * 0.72f;
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchDown = false;
                ViewParent pr = getParent();
                if (pr != null) {
                    pr.requestDisallowInterceptTouchEvent(false);
                }
                if (dragMode == 0 && ev.getActionMasked() == MotionEvent.ACTION_UP
                        && (SystemClock.uptimeMillis() - downTimeMs) < 420L) {
                    float dist = (float) Math.hypot(ev.getX() - downX, ev.getY() - downY);
                    if (dist < touchSlop * 1.6f) {
                        TitleItem hit = hitTestPanel(ev.getX(), ev.getY());
                        if (hit != null && listener != null) {
                            listener.onPosterSelected(hit);
                        }
                    }
                }
                dragMode = 0;
                invalidate();
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private TitleItem hitTestPanel(float x, float y) {
        // Test front-most sorted panels using inverse 3D perspective matrix for exact poster hit detection
        float[] pt = new float[2];
        float pad = GlassStyle.dp(getContext(), 4);
        for (int i = sortedPanels.size() - 1; i >= 0; i--) {
            PanelSlot ps = sortedPanels.get(i);
            if (ps.matrix.invert(drawMatrix)) {
                pt[0] = x;
                pt[1] = y;
                drawMatrix.mapPoints(pt);
                if (pt[0] >= (-ps.halfW - pad) && pt[0] <= (ps.halfW + pad)
                        && pt[1] >= (-ps.halfH - pad) && pt[1] <= (ps.halfH + pad)) {
                    return ps.item;
                }
            }
            float hw = ps.halfW * ps.scale * 1.05f;
            float hh = ps.halfH * ps.scale * 1.05f;
            if (x >= (ps.screenX - hw) && x <= (ps.screenX + hw)
                    && y >= (ps.screenY - hh) && y <= (ps.screenY + hh)) {
                return ps.item;
            }
        }
        return null;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        lastFrameMs = SystemClock.uptimeMillis();
        scheduleNextFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        animScheduled = false;
    }

    private void scheduleNextFrame() {
        if (!animScheduled && isAttachedToWindow()) {
            animScheduled = true;
            postOnAnimation(frameTask);
        }
    }

    private final Runnable frameTask = new Runnable() {
        @Override
        public void run() {
            animScheduled = false;
            if (!isAttachedToWindow()) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(0.05f, Math.max(0.004f, (now - lastFrameMs) / 1000f));
            lastFrameMs = now;

            if (!touchDown && !allItems.isEmpty()) {
                if (Math.abs(spinVel) > 0.0005f) {
                    spinAngle += spinVel;
                    spinVel *= 0.93f;
                } else {
                    spinVel = 0f;
                    // Gentle architectural rotunda drift
                    spinAngle += dt * 0.14f;
                }
                invalidate();
            }
            scheduleNextFrame();
        }
    };

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = cachedW > 0 ? cachedW : getWidth();
        int h = cachedH > 0 ? cachedH : getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        // 1. Dark architectural Rotunda chamber & sanctuary glow
        canvas.drawRect(0f, 0f, w, h, bgPaint);
        canvas.drawRect(0f, 0f, w, h, glowAmberPaint);
        canvas.drawRect(0f, 0f, w, h, glowCrimsonPaint);

        float topPad = topSafePx > 0 ? topSafePx : h * 0.16f;
        float bottomPad = bottomSafePx > 0 ? bottomSafePx : h * 0.11f;
        float usableH = Math.max(GlassStyle.dp(getContext(), 240), h - topPad - bottomPad);

        float cx = w * 0.5f;
        float cy = topPad + usableH * 0.50f + verticalShift;
        float rx = w * 0.44f;
        float ry = rx * 0.23f;
        float tierGap = Math.max(GlassStyle.dp(getContext(), 84), usableH * 0.175f);
        float baseCardW = Math.min(w * 0.185f, Math.min(tierGap * 0.78f, GlassStyle.dp(getContext(), 98)));
        float baseCardH = baseCardW * 1.46f;
        float radiusCorner = GlassStyle.dp(getContext(), 9);

        // 2. Floor sanctuary crimson halo ring
        float floorY = cy + 2.15f * tierGap;
        ovalRect.set(cx - rx * 0.72f, floorY - ry * 0.65f,
                cx + rx * 0.72f, floorY + ry * 0.65f);
        canvas.drawOval(ovalRect, floorRingPaint);

        if (activePanels.isEmpty()) {
            return;
        }

        // 3. Project every curved poster slot into 3D perspective & depth-sort back-to-front
        PanelSlot frontFocus = null;
        float bestFrontScore = -999f;

        float tiltOffset = (verticalShift / Math.max(1f, usableH)) * 18f;
        for (int i = 0; i < activePanels.size(); i++) {
            PanelSlot ps = activePanels.get(i);
            float t = ps.theta + spinAngle;
            float sinT = (float) Math.sin(t);
            float cosT = (float) Math.cos(t); // +1 front center, -1 back center

            ps.depth = cosT;
            ps.scale = 0.58f + 0.44f * ((cosT + 1f) * 0.5f);
            float tierCenterY = cy + (ps.tier - 2.0f) * tierGap;

            ps.screenX = cx + sinT * rx;
            ps.screenY = tierCenterY + cosT * ry;
            ps.halfW = baseCardW * 0.5f;
            ps.halfH = baseCardH * 0.5f;

            // Compute 3D Camera rotation so side cards curve along the cylinder perimeter
            camera3d.save();
            camera3d.setLocation(0f, 0f, -18f);
            camera3d.rotateX(-10f - tiltOffset);
            camera3d.rotateY((float) -Math.toDegrees(Math.atan2(sinT, cosT)) * 0.62f);
            camera3d.getMatrix(ps.matrix);
            camera3d.restore();

            ps.matrix.preScale(ps.scale, ps.scale);
            ps.matrix.postTranslate(ps.screenX, ps.screenY);

            // Prefer middle tier front-most card as the focused spotlight
            float midBonus = ps.tier == 2 ? 0.35f : 0f;
            float score = cosT + midBonus;
            if (score > bestFrontScore) {
                bestFrontScore = score;
                frontFocus = ps;
            }
        }

        Collections.sort(sortedPanels, depthComparator);

        // 4. Draw metallic orbital ring rails uniting all 5 tiers
        for (int tier = 0; tier < TIERS; tier++) {
            float ty = cy + (tier - 2.0f) * tierGap;
            ovalRect.set(cx - rx * 1.01f, ty - ry * 1.02f, cx + rx * 1.01f, ty + ry * 1.02f);
            canvas.drawOval(ovalRect, railPaint);
        }

        // 5. Render back-to-front curved poster panels with rounded corners & depth shading
        for (int i = 0; i < sortedPanels.size(); i++) {
            PanelSlot ps = sortedPanels.get(i);
            float hw = ps.halfW;
            float hh = ps.halfH;
            dstRect.set(-hw, -hh, hw, hh);

            int save = canvas.save();
            canvas.concat(ps.matrix);

            clipPath.reset();
            clipPath.addRoundRect(dstRect, radiusCorner, radiusCorner, Path.Direction.CW);
            canvas.clipPath(clipPath);

            canvas.drawRect(dstRect, cardFillPaint);

            String url = bestPosterUrl(ps.item);
            Bitmap bmp = url.isEmpty() ? null : slotBitmaps.get(url);
            if (bmp != null && !bmp.isRecycled()) {
                int bw = bmp.getWidth();
                int bh = bmp.getHeight();
                // Center-crop image nicely inside poster aspect ratio
                float targetRatio = baseCardW / baseCardH;
                float srcRatio = (float) bw / Math.max(1f, (float) bh);
                if (srcRatio > targetRatio) {
                    int cw = Math.round(bh * targetRatio);
                    int ox = Math.max(0, (bw - cw) / 2);
                    srcRect.set(ox, 0, ox + cw, bh);
                } else {
                    int ch = Math.round(bw / targetRatio);
                    int oy = Math.max(0, (bh - ch) / 2);
                    srcRect.set(0, oy, bw, oy + ch);
                }
                canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint);
            } else if (ps.item != null && ps.item.title != null) {
                String label = ps.item.title.length() > 14
                        ? ps.item.title.substring(0, 12) + "…"
                        : ps.item.title;
                canvas.drawText(label, 0f, 4f, textPaint);
            }

            // Atmospheric cylinder depth dimming (back arc sits in soft shadow; front gleams cleanly)
            float tNorm = Math.max(0f, Math.min(1f, (ps.depth + 1f) * 0.5f));
            int shadeAlpha = Math.round((1f - tNorm) * 145f);
            if (shadeAlpha > 6) {
                shadePaint.setColor(Color.argb(shadeAlpha, 5, 7, 12));
                canvas.drawRect(dstRect, shadePaint);
            }

            canvas.restoreToCount(save);

            // Crisp rounded glass rim (crimson accent glow on front-focused spotlight)
            int rimSave = canvas.save();
            canvas.concat(ps.matrix);
            canvas.drawRoundRect(dstRect, radiusCorner, radiusCorner,
                    ps == frontFocus ? focusRimPaint : rimPaint);
            canvas.restoreToCount(rimSave);
        }

        if (frontFocus != null && frontFocus.catalogIdx != lastFocusedCatalogIdx) {
            lastFocusedCatalogIdx = frontFocus.catalogIdx;
            final int focusIdx = frontFocus.catalogIdx;
            post(new Runnable() {
                @Override
                public void run() {
                    notifyFocus(focusIdx);
                }
            });
        }
    }

    private void notifyFocus(int catIdx) {
        if (listener == null) {
            return;
        }
        TitleItem focused = (catIdx >= 0 && catIdx < allItems.size()) ? allItems.get(catIdx) : null;
        listener.onFocusedChanged(focused, catIdx, ringPage, getTotalRingPages());
    }
}
