package com.multimovies.app.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

/**
 * Horizontal swipeable tab pager so Home, Explore, Search, and Library glide
 * side-by-side in sync with the Liquid Glass bottom navigator.
 */
public class SwipeTabPager extends ViewGroup {

    public interface OnPageListener {
        void onPageOffset(float offset); // 0.0 .. count-1
        void onPageSelected(int index);
    }

    private final int touchSlop;
    private final int minFlingVel;
    private int currentPage = 0;
    private float currentOffset = 0f;
    private float downX = 0f;
    private float downY = 0f;
    private float lastX = 0f;
    private boolean isDragging = false;
    private VelocityTracker velocityTracker;
    private ValueAnimator snapAnimator;
    private OnPageListener pageListener;

    public SwipeTabPager(Context context) {
        super(context);
        ViewConfiguration vc = ViewConfiguration.get(context);
        this.touchSlop = vc.getScaledTouchSlop();
        this.minFlingVel = vc.getScaledMinimumFlingVelocity();
    }

    public void setOnPageListener(OnPageListener listener) {
        this.pageListener = listener;
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public void setPageFraction(float fraction) {
        int max = Math.max(0, getChildCount() - 1);
        float clamped = Math.max(0f, Math.min(max, fraction));
        if (snapAnimator != null) {
            snapAnimator.cancel();
        }
        applyOffset(clamped);
    }

    public void animateToPage(int index) {
        int max = Math.max(0, getChildCount() - 1);
        final int target = Math.max(0, Math.min(max, index));
        boolean changed = target != currentPage;
        currentPage = target;
        if (changed && pageListener != null) {
            pageListener.onPageSelected(target);
        }
        if (snapAnimator != null) {
            snapAnimator.cancel();
        }
        final float start = currentOffset;
        if (Math.abs(start - target) < 0.001f) {
            applyOffset(target);
            return;
        }
        snapAnimator = ValueAnimator.ofFloat(start, (float) target);
        snapAnimator.setDuration(300L);
        snapAnimator.setInterpolator(new DecelerateInterpolator(2.2f));
        snapAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                applyOffset((Float) animation.getAnimatedValue());
            }
        });
        snapAnimator.start();
    }

    private void applyOffset(float offset) {
        currentOffset = offset;
        int w = getWidth();
        if (w > 0) {
            scrollTo(Math.round(offset * w), 0);
        }
        if (pageListener != null) {
            pageListener.onPageOffset(offset);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(w, h);
        int cwSpec = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        int chSpec = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(cwSpec, chSpec);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).layout(i * w, 0, (i + 1) * w, h);
        }
        scrollTo(Math.round(currentOffset * w), 0);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (getChildCount() <= 1) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (snapAnimator != null) {
                    snapAnimator.cancel();
                }
                downX = lastX = ev.getX();
                downY = ev.getY();
                isDragging = false;
                initTracker(ev);
                break;

            case MotionEvent.ACTION_MOVE:
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    if (!canChildScrollHorizontally(this, (int) -dx, (int) ev.getX(), (int) ev.getY())) {
                        isDragging = true;
                        lastX = ev.getX();
                        requestDisallowParent(true);
                        return true;
                    }
                }
                break;

            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                isDragging = false;
                recycleTracker();
                break;
        }
        return isDragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (getChildCount() <= 1) {
            return false;
        }
        initTracker(ev);
        velocityTracker.addMovement(ev);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = ev.getX();
                return true;

            case MotionEvent.ACTION_MOVE:
                float x = ev.getX();
                float deltaX = lastX - x;
                lastX = x;
                if (!isDragging && Math.abs(x - downX) > touchSlop) {
                    isDragging = true;
                }
                if (isDragging && getWidth() > 0) {
                    float next = currentOffset + (deltaX / getWidth());
                    int max = getChildCount() - 1;
                    // Gentle rubber-band resist at edges
                    if (next < 0f) next *= 0.25f;
                    if (next > max) next = max + (next - max) * 0.25f;
                    applyOffset(Math.max(-0.15f, Math.min(max + 0.15f, next)));
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                velocityTracker.computeCurrentVelocity(1000);
                float vx = velocityTracker.getXVelocity();
                recycleTracker();
                int max = getChildCount() - 1;
                int target;
                if (Math.abs(vx) > minFlingVel * 3f) {
                    target = vx < 0 ? currentPage + 1 : currentPage - 1;
                } else {
                    target = Math.round(currentOffset);
                }
                target = Math.max(0, Math.min(max, target));
                isDragging = false;
                animateToPage(target);
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private boolean canChildScrollHorizontally(View view, int dx, int x, int y) {
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            int sx = view.getScrollX();
            int sy = view.getScrollY();
            for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                View child = vg.getChildAt(i);
                if (child.getVisibility() != VISIBLE) continue;
                int cx = x + sx;
                int cy = y + sy;
                if (cx >= child.getLeft() && cx < child.getRight()
                        && cy >= child.getTop() && cy < child.getBottom()) {
                    if (canChildScrollHorizontally(child, dx, cx - child.getLeft(), cy - child.getTop())) {
                        return true;
                    }
                }
            }
        }
        return view != this && view.canScrollHorizontally(dx);
    }

    private void requestDisallowParent(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }

    private void initTracker(MotionEvent ev) {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.addMovement(ev);
    }

    private void recycleTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
