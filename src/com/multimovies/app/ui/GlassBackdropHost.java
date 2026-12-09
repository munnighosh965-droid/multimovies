package com.multimovies.app.ui;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Records child screen pixels into a RenderNode (API 31+) so sibling Liquid Glass
 * surfaces (bottom navigator, floating bars, lenses) can sample and refract live UI behind them.
 */
public class GlassBackdropHost extends FrameLayout {

    public interface BackdropListener {
        void onBackdropUpdated();
    }

    private final List<BackdropListener> listeners = new ArrayList<BackdropListener>();
    private Object renderNodeObj;
    private boolean hasRecorded = false;
    private boolean isRecording = false;
    private final int[] hostLoc = new int[2];
    private final ViewTreeObserver.OnScrollChangedListener scrollSync =
            new ViewTreeObserver.OnScrollChangedListener() {
                @Override
                public void onScrollChanged() {
                    if (Build.VERSION.SDK_INT >= 31) {
                        invalidate();
                    }
                }
            };

    public GlassBackdropHost(Context context) {
        super(context);
        if (Build.VERSION.SDK_INT >= 31) {
            renderNodeObj = Api31NodeHelper.createNode("mm_content_backdrop");
        }
    }

    public void addBackdropListener(BackdropListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeBackdropListener(BackdropListener listener) {
        listeners.remove(listener);
    }

    public boolean canSample() {
        return Build.VERSION.SDK_INT >= 31 && renderNodeObj != null && hasRecorded && !isRecording;
    }

    public void drawSliceForView(Canvas canvas, View overlayView) {
        if (!canSample() || !canvas.isHardwareAccelerated()) {
            return;
        }
        getLocationInWindow(hostLoc);
        int[] childLoc = new int[2];
        overlayView.getLocationInWindow(childLoc);
        float dx = hostLoc[0] - childLoc[0];
        float dy = hostLoc[1] - childLoc[1];
        canvas.save();
        canvas.translate(dx, dy);
        Api31NodeHelper.draw(canvas, renderNodeObj);
        canvas.restore();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT >= 31) {
            getViewTreeObserver().addOnScrollChangedListener(scrollSync);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 31) {
            getViewTreeObserver().removeOnScrollChangedListener(scrollSync);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (Build.VERSION.SDK_INT >= 31 && renderNodeObj != null && canvas.isHardwareAccelerated()
                && getWidth() > 0 && getHeight() > 0) {
            isRecording = true;
            try {
                Api31NodeHelper.beginAndRecord(this, renderNodeObj, getWidth(), getHeight(), canvas);
                hasRecorded = true;
            } finally {
                isRecording = false;
            }
            for (int i = 0; i < listeners.size(); i++) {
                listeners.get(i).onBackdropUpdated();
            }
            return;
        }
        super.dispatchDraw(canvas);
    }

    private void superDispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
    }

    @TargetApi(31)
    private static final class Api31NodeHelper {
        static Object createNode(String name) {
            return new RenderNode(name);
        }

        static void beginAndRecord(GlassBackdropHost host, Object nodeObj, int w, int h, Canvas out) {
            RenderNode node = (RenderNode) nodeObj;
            node.setPosition(0, 0, w, h);
            RecordingCanvas rc = node.beginRecording(w, h);
            try {
                host.superDispatchDraw(rc);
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
