package com.multimovies.app.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.LongSparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-window shared-artwork open/close transition over a translucent Detail window.
 * Avoids Android's cross-window ActivityTransition black flash and OEM slide-out fallback.
 */
final class DetailTransition {

    private static final Interpolator MOTION_EASE = new PathInterpolator(0.22f, 0.72f, 0.18f, 1f);
    private static final Interpolator FADE_EASE = new DecelerateInterpolator(1.5f);
    private static final long ENTER_MS = 275L;
    private static final long CLOSE_MORPH_MS = 220L;
    private static final long CLOSE_FADE_MS = 175L;

    private static final AtomicLong NEXT_ID = new AtomicLong(1L);
    private static final LongSparseArray<Handoff> PENDING = new LongSparseArray<Handoff>();

    private DetailTransition() {
    }

    static final class Handoff {
        final WeakReference<ImageView> sourceView;
        final WeakReference<Activity> sourceActivity;
        final Bitmap bitmap;
        final float startLeft;
        final float startTop;
        final float startWidth;
        final float startHeight;
        final float startRotationY;
        final int startCornerDp;
        final boolean wide;

        Handoff(ImageView view, Activity activity, Bitmap bitmap,
                float left, float top, float width, float height,
                float rotationY, int cornerDp, boolean wide) {
            this.sourceView = new WeakReference<ImageView>(view);
            this.sourceActivity = new WeakReference<Activity>(activity);
            this.bitmap = bitmap;
            this.startLeft = left;
            this.startTop = top;
            this.startWidth = width;
            this.startHeight = height;
            this.startRotationY = rotationY;
            this.startCornerDp = cornerDp;
            this.wide = wide;
        }
    }

    static long capture(ImageView art, boolean wide, int cornerDp) {
        if (art == null || !art.isAttachedToWindow() || !art.isShown()
                || art.getWidth() <= 0 || art.getHeight() <= 0) {
            return -1L;
        }
        Context ctx = art.getContext();
        if (!(ctx instanceof Activity)) {
            return -1L;
        }
        Drawable d = art.getDrawable();
        Bitmap bmp = null;
        if (d instanceof BitmapDrawable) {
            Bitmap candidate = ((BitmapDrawable) d).getBitmap();
            if (candidate != null && !candidate.isRecycled()) {
                bmp = candidate;
            }
        }
        if (bmp == null) {
            return -1L;
        }

        Bounds bounds = measureScreenBounds(art, wide);
        if (bounds.width <= 1f || bounds.height <= 1f) {
            return -1L;
        }

        long id = NEXT_ID.getAndIncrement();
        PENDING.put(id, new Handoff(
                art, (Activity) ctx, bmp,
                bounds.left, bounds.top, bounds.width, bounds.height,
                bounds.rotationY, cornerDp, wide));
        return id;
    }

    static Handoff take(long id) {
        if (id <= 0L) {
            return null;
        }
        Handoff h = PENDING.get(id);
        if (h != null) {
            PENDING.remove(id);
        }
        return h;
    }

    static void discard(long id) {
        if (id > 0L) {
            PENDING.remove(id);
        }
    }

    private static final class Bounds {
        float left;
        float top;
        float width;
        float height;
        float rotationY;
    }

    private static Bounds measureScreenBounds(ImageView art, boolean wide) {
        Bounds out = new Bounds();
        // Hero backdrops scale inside their parent clip; use parent bounds when overscanned.
        View anchor = art;
        if (wide && (art.getScaleX() > 1.005f || art.getScaleY() > 1.005f)
                && art.getParent() instanceof View) {
            anchor = (View) art.getParent();
        }
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);

        float sx = 1f;
        float sy = 1f;
        float rotY = 0f;
        View cur = anchor;
        while (cur != null) {
            sx *= cur.getScaleX();
            sy *= cur.getScaleY();
            rotY += cur.getRotationY();
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        float cos = (float) Math.cos(Math.toRadians(rotY));
        out.width = anchor.getWidth() * sx;
        out.height = anchor.getHeight() * sy;
        // Compensate for pivot-centered 3D foreshortening so the rotated left edge aligns with loc[0].
        out.left = loc[0] - out.width * (1f - Math.abs(cos)) * 0.5f;
        out.top = loc[1];
        out.rotationY = rotY;
        return out;
    }

    private static final class MorphImageView extends ImageView {
        float cornerRadiusPx;

        MorphImageView(Context ctx, float cornerRadiusPx) {
            super(ctx);
            this.cornerRadiusPx = cornerRadiusPx;
            setScaleType(ScaleType.CENTER_CROP);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), MorphImageView.this.cornerRadiusPx);
                }
            });
            setClipToOutline(true);
        }

        void setCornerRadiusPx(float radiusPx) {
            if (Math.abs(this.cornerRadiusPx - radiusPx) > 0.25f) {
                this.cornerRadiusPx = radiusPx;
                invalidateOutline();
            }
        }
    }

    static final class Controller {
        private final Activity activity;
        private final Handoff handoff;
        private final FrameLayout root;
        private final View bgView;
        private final View ambientBlurImg;
        private final View foregroundLayer;
        private final ScrollView scroll;
        private final ImageView backdropImg;
        private final ImageView posterImg;
        private final int flyIndex;

        private MorphImageView flyView;
        private ValueAnimator activeAnim;
        private float flyLeft;
        private float flyTop;
        private float flyWidth;
        private float flyHeight;
        private float flyRadiusPx;
        private float flyRotY;
        private boolean sourceHidden;
        private boolean closed;

        Controller(Activity activity, Handoff handoff,
                   FrameLayout root, View bgView, View ambientBlurImg,
                   View foregroundLayer, ScrollView scroll,
                   ImageView backdropImg, ImageView posterImg, int flyIndex) {
            this.activity = activity;
            this.handoff = handoff;
            this.root = root;
            this.bgView = bgView;
            this.ambientBlurImg = ambientBlurImg;
            this.foregroundLayer = foregroundLayer;
            this.scroll = scroll;
            this.backdropImg = backdropImg;
            this.posterImg = posterImg;
            this.flyIndex = flyIndex;
        }

        void startEnter(boolean animate) {
            if (!animate) {
                restoreSource();
                return;
            }
            if (handoff == null) {
                bgView.setAlpha(0f);
                ambientBlurImg.setAlpha(0f);
                foregroundLayer.setAlpha(0f);
                foregroundLayer.setScaleX(0.97f);
                foregroundLayer.setScaleY(0.97f);
                ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                activeAnim = anim;
                anim.setDuration(190L);
                anim.setInterpolator(FADE_EASE);
                anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(ValueAnimator animation) {
                        float t = (Float) animation.getAnimatedValue();
                        bgView.setAlpha(t);
                        ambientBlurImg.setAlpha(0.28f * t);
                        foregroundLayer.setAlpha(t);
                        float s = 0.97f + 0.03f * t;
                        foregroundLayer.setScaleX(s);
                        foregroundLayer.setScaleY(s);
                    }
                });
                anim.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (activeAnim == animation) activeAnim = null;
                    }
                });
                anim.start();
                return;
            }

            final ImageView destination = handoff.wide ? backdropImg : posterImg;
            destination.setVisibility(View.INVISIBLE);
            if (destination.getDrawable() == null && handoff.bitmap != null && !handoff.bitmap.isRecycled()) {
                destination.setImageBitmap(handoff.bitmap);
            }

            bgView.setAlpha(0f);
            ambientBlurImg.setAlpha(0f);
            foregroundLayer.setAlpha(0f);

            final float startRadiusPx = GlassStyle.dp(activity, handoff.startCornerDp);
            final float destRadiusPx = handoff.wide ? 0f : GlassStyle.dp(activity, 12);
            final MorphImageView fly = new MorphImageView(activity, startRadiusPx);
            fly.setImageBitmap(handoff.bitmap);
            this.flyView = fly;
            root.addView(fly, Math.min(flyIndex, root.getChildCount()),
                    new FrameLayout.LayoutParams(
                            Math.max(1, Math.round(handoff.startWidth)),
                            Math.max(1, Math.round(handoff.startHeight))));

            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    ViewTreeObserver vto = root.getViewTreeObserver();
                    if (vto.isAlive()) {
                        vto.removeOnPreDrawListener(this);
                    }
                    if (closed || activity.isFinishing() || fly.getParent() == null) {
                        return true;
                    }
                    int[] rootScreen = new int[2];
                    int[] destScreen = new int[2];
                    root.getLocationOnScreen(rootScreen);
                    destination.getLocationOnScreen(destScreen);

                    final float sLeft = handoff.startLeft - rootScreen[0];
                    final float sTop = handoff.startTop - rootScreen[1];
                    final float dLeft = destScreen[0] - rootScreen[0];
                    final float dTop = destScreen[1] - rootScreen[1];
                    final float dWidth = Math.max(1, destination.getWidth());
                    final float dHeight = Math.max(1, destination.getHeight());

                    applyFlyState(sLeft, sTop, handoff.startWidth, handoff.startHeight,
                            startRadiusPx, handoff.startRotationY);
                    // Leave full-bleed hero backdrop visible so Home titles/scrims stay clean underneath.
            if (!handoff.wide || handoff.startCornerDp > 0) {
                hideSource();
            }

                    ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                    activeAnim = anim;
                    anim.setDuration(ENTER_MS);
                    anim.setInterpolator(MOTION_EASE);
                    anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                        @Override
                        public void onAnimationUpdate(ValueAnimator animation) {
                            float t = (Float) animation.getAnimatedValue();
                            float l = lerp(sLeft, dLeft, t);
                            float top = lerp(sTop, dTop, t);
                            float w = lerp(handoff.startWidth, dWidth, t);
                            float h = lerp(handoff.startHeight, dHeight, t);
                            float r = lerp(startRadiusPx, destRadiusPx, t);
                            float ry = lerp(handoff.startRotationY, 0f, t);
                            applyFlyState(l, top, w, h, r, ry);

                            float bgAlpha = Math.min(1f, t * 1.25f);
                            float fgAlpha = Math.max(0f, Math.min(1f, (t - 0.10f) / 0.85f));
                            bgView.setAlpha(bgAlpha);
                            ambientBlurImg.setAlpha(0.28f * bgAlpha);
                            foregroundLayer.setAlpha(fgAlpha);
                        }
                    });
                    anim.addListener(new AnimatorListenerAdapter() {
                        private boolean cancelled = false;

                        @Override
                        public void onAnimationCancel(Animator animation) {
                            cancelled = true;
                        }

                        @Override
                        public void onAnimationEnd(Animator animation) {
                            if (activeAnim == animation) activeAnim = null;
                            if (cancelled) return;
                            bgView.setAlpha(1f);
                            ambientBlurImg.setAlpha(0.28f);
                            foregroundLayer.setAlpha(1f);
                            if (destination.getDrawable() == null && handoff.bitmap != null
                                    && !handoff.bitmap.isRecycled()) {
                                destination.setImageBitmap(handoff.bitmap);
                            }
                            destination.setVisibility(View.VISIBLE);
                            removeFlyView();
                        }
                    });
                    anim.start();
                    return false;
                }
            });
        }

        void startClose(final boolean animate, final Runnable finishCallback) {
            closed = true;
            if (activeAnim != null) {
                activeAnim.cancel();
                activeAnim = null;
            }
            if (!animate) {
                removeFlyView();
                restoreSource();
                finishCallback.run();
                return;
            }

            final ImageView src = handoff != null ? handoff.sourceView.get() : null;
            final Activity srcAct = handoff != null ? handoff.sourceActivity.get() : null;
            final ImageView destination = (handoff != null && handoff.wide) ? backdropImg : posterImg;

            boolean canMorphBack = handoff != null
                    && src != null && srcAct != null
                    && !srcAct.isFinishing() && !srcAct.isDestroyed()
                    && src.isAttachedToWindow() && src.isShown()
                    && src.getWidth() > 0 && src.getHeight() > 0
                    && scroll.getScrollY() <= GlassStyle.dp(activity, 96)
                    && destination.getWidth() > 0 && destination.getHeight() > 0
                    && isPartiallyOnScreen(src);

            if (!canMorphBack) {
                removeFlyView();
                restoreSource();
                final float startBg = bgView.getAlpha();
                final float startFg = foregroundLayer.getAlpha();
                ValueAnimator fade = ValueAnimator.ofFloat(0f, 1f);
                activeAnim = fade;
                fade.setDuration(CLOSE_FADE_MS);
                fade.setInterpolator(FADE_EASE);
                fade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(ValueAnimator animation) {
                        float t = (Float) animation.getAnimatedValue();
                        float inv = 1f - t;
                        bgView.setAlpha(startBg * inv);
                        ambientBlurImg.setAlpha(0.28f * startBg * inv);
                        foregroundLayer.setAlpha(startFg * inv);
                        float s = 1f - 0.04f * t;
                        foregroundLayer.setScaleX(s);
                        foregroundLayer.setScaleY(s);
                    }
                });
                fade.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (activeAnim == animation) activeAnim = null;
                        finishCallback.run();
                    }
                });
                fade.start();
                return;
            }

            final int[] rootScreen = new int[2];
            root.getLocationOnScreen(rootScreen);

            final float fromLeft;
            final float fromTop;
            final float fromW;
            final float fromH;
            final float fromRadiusPx;
            final float fromRotY;
            final float startBg = bgView.getAlpha();
            final float startFg = foregroundLayer.getAlpha();

            if (flyView != null && flyView.getParent() != null) {
                fromLeft = flyLeft;
                fromTop = flyTop;
                fromW = flyWidth;
                fromH = flyHeight;
                fromRadiusPx = flyRadiusPx;
                fromRotY = flyRotY;
            } else {
                int[] destScreen = new int[2];
                destination.getLocationOnScreen(destScreen);
                fromLeft = destScreen[0] - rootScreen[0];
                fromTop = destScreen[1] - rootScreen[1];
                fromW = destination.getWidth();
                fromH = destination.getHeight();
                fromRadiusPx = handoff.wide ? 0f : GlassStyle.dp(activity, 12);
                fromRotY = 0f;

                MorphImageView fly = new MorphImageView(activity, fromRadiusPx);
                Drawable d = destination.getDrawable();
                if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null
                        && !((BitmapDrawable) d).getBitmap().isRecycled()) {
                    fly.setImageBitmap(((BitmapDrawable) d).getBitmap());
                } else if (handoff.bitmap != null && !handoff.bitmap.isRecycled()) {
                    fly.setImageBitmap(handoff.bitmap);
                } else {
                    fly.setImageDrawable(d);
                }
                this.flyView = fly;
                root.addView(fly, Math.min(flyIndex, root.getChildCount()),
                        new FrameLayout.LayoutParams(Math.max(1, Math.round(fromW)),
                                Math.max(1, Math.round(fromH))));
                applyFlyState(fromLeft, fromTop, fromW, fromH, fromRadiusPx, fromRotY);
            }

            destination.setVisibility(View.INVISIBLE);
            // Leave full-bleed hero backdrop visible so Home titles/scrims stay clean underneath.
            if (!handoff.wide || handoff.startCornerDp > 0) {
                hideSource();
            }

            final Bounds target = measureScreenBounds(src, handoff.wide);
            final float toLeft = target.left - rootScreen[0];
            final float toTop = target.top - rootScreen[1];
            final float toRadiusPx = GlassStyle.dp(activity, handoff.startCornerDp);

            ValueAnimator closeAnim = ValueAnimator.ofFloat(0f, 1f);
            activeAnim = closeAnim;
            closeAnim.setDuration(CLOSE_MORPH_MS);
            closeAnim.setInterpolator(MOTION_EASE);
            closeAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    float t = (Float) animation.getAnimatedValue();
                    applyFlyState(
                            lerp(fromLeft, toLeft, t),
                            lerp(fromTop, toTop, t),
                            lerp(fromW, target.width, t),
                            lerp(fromH, target.height, t),
                            lerp(fromRadiusPx, toRadiusPx, t),
                            lerp(fromRotY, target.rotationY, t));
                    float bgA = startBg * Math.max(0f, 1f - t * 1.15f);
                    float fgA = startFg * Math.max(0f, 1f - t * 1.35f);
                    bgView.setAlpha(bgA);
                    ambientBlurImg.setAlpha(0.28f * bgA);
                    foregroundLayer.setAlpha(fgA);
                    if (handoff.wide && handoff.startCornerDp == 0 && flyView != null && t > 0.65f) {
                        flyView.setAlpha(Math.max(0f, (1f - t) / 0.35f));
                    }
                }
            });
            closeAnim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (activeAnim == animation) activeAnim = null;
                    restoreSource();
                    // Wait one frame while flyView covers the restored source view to avoid any blink.
                    root.post(new Runnable() {
                        @Override
                        public void run() {
                            finishCallback.run();
                        }
                    });
                }
            });
            closeAnim.start();
        }

        void destroy() {
            if (activeAnim != null) {
                activeAnim.cancel();
                activeAnim = null;
            }
            removeFlyView();
            restoreSource();
        }

        private void hideSource() {
            if (handoff != null) {
                ImageView src = handoff.sourceView.get();
                if (src != null) {
                    src.setAlpha(0f);
                    sourceHidden = true;
                }
            }
        }

        private void restoreSource() {
            if (sourceHidden && handoff != null) {
                ImageView src = handoff.sourceView.get();
                if (src != null) {
                    src.setAlpha(1f);
                    src.invalidate();
                }
                sourceHidden = false;
            }
        }

        private void removeFlyView() {
            if (flyView != null) {
                ViewGroup p = (ViewGroup) flyView.getParent();
                if (p != null) {
                    p.removeView(flyView);
                }
                flyView = null;
            }
        }

        private void applyFlyState(float left, float top, float width, float height,
                                   float radiusPx, float rotationY) {
            if (flyView == null) return;
            flyLeft = left;
            flyTop = top;
            flyWidth = width;
            flyHeight = height;
            flyRadiusPx = radiusPx;
            flyRotY = rotationY;

            int wPx = Math.max(1, Math.round(width));
            int hPx = Math.max(1, Math.round(height));
            ViewGroup.LayoutParams lp = flyView.getLayoutParams();
            if (lp != null && (lp.width != wPx || lp.height != hPx)) {
                lp.width = wPx;
                lp.height = hPx;
                flyView.setLayoutParams(lp);
            }
            flyView.setTranslationX(left);
            flyView.setTranslationY(top);
            flyView.setPivotX(width * 0.5f);
            flyView.setPivotY(height * 0.5f);
            flyView.setCameraDistance(Math.max(width, height) * 9f);
            flyView.setRotationY(rotationY);
            flyView.setCornerRadiusPx(radiusPx);
        }

        private boolean isPartiallyOnScreen(View v) {
            Rect r = new Rect();
            if (!v.getGlobalVisibleRect(r)) return false;
            int sw = activity.getResources().getDisplayMetrics().widthPixels;
            int sh = activity.getResources().getDisplayMetrics().heightPixels;
            return r.width() > 8 && r.height() > 8 && r.intersects(0, 0, sw, sh);
        }

        private static float lerp(float a, float b, float t) {
            return a + (b - a) * t;
        }
    }
}
