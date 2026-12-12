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
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.ImageLoader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Full-screen zoomed 3D cylindrical movie poster wall with edge-less panoramic curvature,
 * infinite swipe/slide loading across all sources, and zero UI text clutter.
 */
public class RoundPosterWellView extends View {

    public interface OnPosterListener {
        void onPosterSelected(TitleItem item);
        void onNeedMoreMovies();
    }

    private static final class VisiblePanel {
        TitleItem item;
        float absTheta;
        float scale;
        float screenX;
        float screenY;
        float halfW;
        float halfH;
        final Matrix matrix = new Matrix();
    }

    private static final float STEP_THETA = 0.42f; // ~24 deg per column so curved dome fills viewport edge-to-edge
    private static final int MAX_PENDING_WALL = 36;

    private final ImageLoader imageLoader;
    private final int touchSlop;
    private final ScaleGestureDetector scaleDetector;
    private float zoom = 1f;
    private boolean multiTouch;

    private final List<TitleItem> catalogItems = new ArrayList<TitleItem>();
    private final android.util.LruCache<Long, Integer> cellToCatalogIdx =
            new android.util.LruCache<Long, Integer>(1024);
    private final List<VisiblePanel> drawPanels = new ArrayList<VisiblePanel>(48);
    private final android.util.LruCache<String, Long> retryAfter = new android.util.LruCache<>(96);
    private final Set<String> pendingUrls = new HashSet<String>();

    private final Camera camera3d = new Camera();
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowCenterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final Path clipPath = new Path();
    private final Matrix invMatrix = new Matrix();

    private OnPosterListener listener;
    private float scrollCol = 0f;
    private float scrollRow = 0f;
    private float velCol = 0f;
    private float velRow = 0f;
    private int nextAssignIdx = 0;
    private int lastMoreReqCount = -1;

    private long lastFrameMs = 0L;
    private boolean isDragging = false;
    private boolean touchDown = false;
    private float downX = 0f;
    private float downY = 0f;
    private float lastMoveX = 0f;
    private float lastMoveY = 0f;
    private long downTimeMs = 0L;
    private boolean animScheduled = false;
    private int cachedW = -1;
    private int cachedH = -1;

    private final Comparator<VisiblePanel> depthComparator = new Comparator<VisiblePanel>() {
        @Override
        public int compare(VisiblePanel a, VisiblePanel b) {
            // Draw outer edge cards first, center foreground cards last
            return Float.compare(b.absTheta, a.absTheta);
        }
    };

    public RoundPosterWellView(Context context) {
        super(context);
        this.imageLoader = ImageLoader.get(context);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setLayerType(LAYER_TYPE_NONE, null);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                zoomBy(detector.getScaleFactor());
                return true;
            }
        });
        scaleDetector.setQuickScaleEnabled(false);
        initPaints(context);
    }

    public void zoomBy(float factor) {
        zoom = Math.max(.65f, Math.min(2f, zoom * factor));
        velCol = velRow = 0f;
        invalidate();
    }

    private void initPaints(Context ctx) {
        bgPaint.setColor(0xFF05070C);
        cardFillPaint.setStyle(Paint.Style.FILL);
        cardFillPaint.setColor(0xFF101521);
        shadePaint.setStyle(Paint.Style.FILL);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, GlassStyle.dp(ctx, 1)));
        rimPaint.setColor(0x38FFFFFF);
    }

    public void setOnPosterListener(OnPosterListener listener) {
        this.listener = listener;
    }

    public void clearAll() {
        catalogItems.clear();
        cellToCatalogIdx.evictAll();
        drawPanels.clear();
        nextAssignIdx = 0;
        lastMoreReqCount = -1;
        scrollCol = 0f;
        scrollRow = 0f;
        velCol = 0f;
        velRow = 0f;
        invalidate();
    }

    public void setCatalog(List<TitleItem> freshItems) {
        catalogItems.clear();
        if (freshItems == null || freshItems.isEmpty()) {
            return;
        }
        for (int i = 0; i < freshItems.size(); i++) {
            TitleItem item = freshItems.get(i);
            if (item != null) {
                catalogItems.add(item);

            }
        }
        invalidate();
    }

    private static long cellKey(int col, int row) {
        return (((long) col) << 32) | (row & 0xFFFFFFFFL);
    }

    private TitleItem itemForCell(int col, int row) {
        int total = catalogItems.size();
        if (total == 0) {
            return null;
        }
        long key = cellKey(col, row);
        Integer existing = cellToCatalogIdx.get(key);
        if (existing != null && existing >= 0 && existing < total) {
            return catalogItems.get(existing);
        }
        int chosen = nextAssignIdx % total;
        nextAssignIdx++;
        cellToCatalogIdx.put(key, chosen);

        if (listener != null && nextAssignIdx >= Math.max(12, total - 36) && lastMoreReqCount != total) {
            lastMoreReqCount = total;
            post(new Runnable() {
                @Override
                public void run() {
                    if (listener != null) {
                        listener.onNeedMoreMovies();
                    }
                }
            });
        }
        return catalogItems.get(chosen);
    }

    private static String bestPosterUrl(TitleItem item) {
        if (item == null) {
            return "";
        }
        return (item.poster != null && !item.poster.isEmpty()) ? item.poster : item.backdrop;
    }

    public int getThumbnailWidth() {
        return 342;
    }

    private void requestBitmapIfNeeded(final String url, final int thumbWidth, int priority) {
        if (url.isEmpty() || pendingUrls.size() >= MAX_PENDING_WALL || pendingUrls.contains(url)) return;
        if (imageLoader.getCachedBitmap(url, thumbWidth) != null) return;
        Long retry = retryAfter.get(url);
        if (retry != null && SystemClock.uptimeMillis() < retry) return;
        pendingUrls.add(url);
        imageLoader.loadBitmapPrioritized(url, thumbWidth, priority, (loadedUrl, bitmap) -> {
            pendingUrls.remove(loadedUrl);
            if (bitmap == null) retryAfter.put(loadedUrl, SystemClock.uptimeMillis() + 4000L);
            postInvalidateOnAnimation();
        });
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cachedW = w;
        cachedH = h;
        if (w > 0 && h > 0) {
            glowCenterPaint.setShader(new RadialGradient(
                    w * 0.5f, h * 0.48f, Math.max(w, h) * 0.65f,
                    new int[]{0x2EE50922, 0x12FF8A2B, 0x0005070C},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            bgPaint.setShader(new LinearGradient(
                    0f, 0f, 0f, h,
                    new int[]{0xFF04060B, 0xFF070A12, 0xFF05070C},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }
    }

    @Override
    public boolean canScrollHorizontally(int direction) {
        return !catalogItems.isEmpty();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (catalogItems.isEmpty()) {
            return super.onTouchEvent(ev);
        }
        scaleDetector.onTouchEvent(ev);
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) multiTouch = false;
        if (ev.getPointerCount() > 1) {
            multiTouch = true;
            isDragging = true;
            velCol = velRow = 0f;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDown = true;
                isDragging = false;
                downX = lastMoveX = ev.getX();
                downY = lastMoveY = ev.getY();
                downTimeMs = SystemClock.uptimeMillis();
                velCol = 0f;
                velRow = 0f;
                ViewParent p = getParent();
                if (p != null) {
                    p.requestDisallowInterceptTouchEvent(true);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (multiTouch) return true;
                float dxTotal = ev.getX() - downX;
                float dyTotal = ev.getY() - downY;
                if (!isDragging && Math.hypot(dxTotal, dyTotal) > touchSlop * 1.15f) {
                    isDragging = true;
                }
                float stepDx = ev.getX() - lastMoveX;
                float stepDy = ev.getY() - lastMoveY;
                lastMoveX = ev.getX();
                lastMoveY = ev.getY();

                float w = Math.max(1f, getWidth());
                float h = Math.max(1f, getHeight());
                float colStep = -(stepDx / (w * 0.30f * zoom));
                float rowStep = -(stepDy / (h * 0.24f * zoom));
                scrollCol += colStep;
                scrollRow += rowStep;
                velCol = colStep * 0.72f;
                velRow = rowStep * 0.72f;
                invalidate();
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                if (ev.getPointerCount() == 2) {
                    int remain = (ev.getActionIndex() == 0) ? 1 : 0;
                    lastMoveX = ev.getX(remain);
                    lastMoveY = ev.getY(remain);
                    multiTouch = false;
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchDown = false;
                ViewParent pr = getParent();
                if (pr != null) {
                    pr.requestDisallowInterceptTouchEvent(false);
                }
                if (!isDragging && ev.getActionMasked() == MotionEvent.ACTION_UP
                        && (SystemClock.uptimeMillis() - downTimeMs) < 420L) {
                    float dist = (float) Math.hypot(ev.getX() - downX, ev.getY() - downY);
                    if (dist < touchSlop * 1.6f) {
                        TitleItem hit = hitTestPanel(ev.getX(), ev.getY());
                        if (hit != null && listener != null) {
                            listener.onPosterSelected(hit);
                        }
                    }
                }
                isDragging = false;
                scheduleNextFrame();
                invalidate();
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private TitleItem hitTestPanel(float x, float y) {
        float[] pt = new float[2];
        float pad = GlassStyle.dp(getContext(), 4);
        for (int i = drawPanels.size() - 1; i >= 0; i--) {
            VisiblePanel vp = drawPanels.get(i);
            if (vp.matrix.invert(invMatrix)) {
                pt[0] = x;
                pt[1] = y;
                invMatrix.mapPoints(pt);
                if (pt[0] >= (-vp.halfW - pad) && pt[0] <= (vp.halfW + pad)
                        && pt[1] >= (-vp.halfH - pad) && pt[1] <= (vp.halfH + pad)) {
                    return vp.item;
                }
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

    private boolean rendering;
    public void setRendering(boolean value) {
        rendering=value;
        if(value) scheduleNextFrame();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed,visibility);
        if(rendering && visibility==VISIBLE) scheduleNextFrame();
    }

    private void scheduleNextFrame() {
        if(!rendering || getVisibility()!=VISIBLE) return;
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

            if (!touchDown && !catalogItems.isEmpty()) {
                boolean hasFling = Math.abs(velCol) > 0.0008f || Math.abs(velRow) > 0.0008f;
                if (hasFling) {
                    scrollCol += velCol;
                    scrollRow += velRow;
                    velCol *= 0.93f;
                    velRow *= 0.93f;
                } else {
                    velCol = 0f;
                    velRow = 0f;
                    // Rest until the next user gesture.
                }
                invalidate();
            }
            if (velCol!=0 || velRow!=0) scheduleNextFrame();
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

        canvas.drawRect(0f, 0f, w, h, bgPaint);
        canvas.drawRect(0f, 0f, w, h, glowCenterPaint);

        if (catalogItems.isEmpty()) {
            return;
        }

        // Zoomed-in 3D curved dome: radius exceeds viewport half-width so outer round edges stay off-screen
        float cx = w * 0.5f;
        float cy = h * 0.49f;
        float rx = w * 0.72f;
        float baseCardW = w * 0.305f * zoom;
        float baseCardH = baseCardW * 1.46f;
        float rowGap = baseCardH * 1.11f;
        float cornerRadius = GlassStyle.dp(getContext(), 12);

        int centerCol = Math.round(scrollCol);
        int centerRow = Math.round(scrollRow);
        int rowSpan = Math.max(2, (int) Math.ceil((h * 0.65f) / Math.max(1f, rowGap)) + 1);
        int colSpan = (int) Math.ceil(1.38f / (STEP_THETA * zoom)) + 1;
        drawPanels.clear();

        for (int r = centerRow - rowSpan; r <= centerRow + rowSpan; r++) {
            float stagger = ((r & 1) != 0) ? 0.5f : 0f;
            float relRow = r - scrollRow;

            for (int c = centerCol - colSpan; c <= centerCol + colSpan; c++) {
                float relCol = (c + stagger) - scrollCol;
                float theta = relCol * STEP_THETA * zoom;
                if (Math.abs(theta) > 1.38f) {
                    continue;
                }

                TitleItem item = itemForCell(c, r);
                if (item == null) {
                    continue;
                }


                float sinT = (float) Math.sin(theta);
                float cosT = (float) Math.cos(theta);

                VisiblePanel vp = new VisiblePanel();
                vp.item = item;
                vp.absTheta = Math.abs(theta) + Math.abs(relRow) * 0.08f;
                vp.scale = 0.82f + 0.24f * cosT;
                vp.screenX = cx + sinT * rx;
                vp.screenY = cy + relRow * rowGap + (1f - cosT) * (h * 0.055f);
                vp.halfW = baseCardW * 0.5f;
                vp.halfH = baseCardH * 0.5f;

                camera3d.save();
                camera3d.setLocation(0f, 0f, -20f);
                camera3d.rotateX(-relRow * 5.5f);
                camera3d.rotateY((float) -Math.toDegrees(theta) * 0.68f);
                camera3d.getMatrix(vp.matrix);
                camera3d.restore();

                vp.matrix.preScale(vp.scale, vp.scale);
                vp.matrix.postTranslate(vp.screenX, vp.screenY);

                drawPanels.add(vp);
            }
        }

        Collections.sort(drawPanels, depthComparator);
        final int thumbW = getThumbnailWidth();
        // Priority 1: Visible dome panels (front center outward)
        for (int i = drawPanels.size() - 1; i >= 0 && pendingUrls.size() < MAX_PENDING_WALL; i--) {
            VisiblePanel panel = drawPanels.get(i);
            if (panel.screenY + panel.halfH > 0 && panel.screenY - panel.halfH < h
                    && panel.screenX + panel.halfW > 0 && panel.screenX - panel.halfW < w) {
                String art = bestPosterUrl(panel.item);
                requestBitmapIfNeeded(art, thumbW, ImageLoader.PRIORITY_VISIBLE);
                if (cachedW > 1000 && imageLoader.getCachedBitmap(art, thumbW) != null)
                    requestBitmapIfNeeded(art, 500, ImageLoader.PRIORITY_PRELOAD);
            }
        }
        // Priority 2: Adjacent off-screen ring panels ready before swipe reveals them
        for (int i = drawPanels.size() - 1; i >= 0 && pendingUrls.size() < MAX_PENDING_WALL; i--) {
            VisiblePanel panel = drawPanels.get(i);
            if (panel.screenY + panel.halfH <= 0 || panel.screenY - panel.halfH >= h
                    || panel.screenX + panel.halfW <= 0 || panel.screenX - panel.halfW >= w) {
                requestBitmapIfNeeded(bestPosterUrl(panel.item), thumbW, ImageLoader.PRIORITY_PRELOAD);
            }
        }

        for (int i = 0; i < drawPanels.size(); i++) {
            VisiblePanel vp = drawPanels.get(i);
            float hw = vp.halfW;
            float hh = vp.halfH;
            dstRect.set(-hw, -hh, hw, hh);

            int save = canvas.save();
            canvas.concat(vp.matrix);

            clipPath.reset();
            clipPath.addRoundRect(dstRect, cornerRadius, cornerRadius, Path.Direction.CW);
            canvas.clipPath(clipPath);

            canvas.drawRect(dstRect, cardFillPaint);

            String url = bestPosterUrl(vp.item);
            Bitmap bmp = cachedW > 1000 && !url.isEmpty() ? imageLoader.getCachedBitmap(url, 500) : null;
            if (bmp == null && !url.isEmpty()) bmp = imageLoader.getCachedBitmap(url, thumbW);
            if (bmp != null && !bmp.isRecycled()) {
                int bw = bmp.getWidth();
                int bh = bmp.getHeight();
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
            }

            float shade = Math.min(0.45f, Math.max(0f, (vp.absTheta - 0.15f) * 0.28f));
            if (shade > 0.02f) {
                shadePaint.setColor(Color.argb(Math.round(shade * 255f), 5, 7, 12));
                canvas.drawRect(dstRect, shadePaint);
            }

            canvas.restoreToCount(save);

            int rimSave = canvas.save();
            canvas.concat(vp.matrix);
            canvas.drawRoundRect(dstRect, cornerRadius, cornerRadius, rimPaint);
            canvas.restoreToCount(rimSave);
        }
    }
}
