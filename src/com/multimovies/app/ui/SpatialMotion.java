package com.multimovies.app.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import android.animation.ValueAnimator;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.ImageLoader;
import java.util.List;

final class SpatialMotion {
    static boolean enabled(Context c) {
        return Settings.Global.getFloat(c.getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1)>0;
    }
    static void enter(View v,int index){
        if(index>=15||!enabled(v.getContext()))return;
        v.setAlpha(0);v.setScaleX(.91f);v.setScaleY(.91f);v.setRotationY(9);
        v.animate().alpha(1).scaleX(1).scaleY(1).rotationY(0).setStartDelay(index*18L).setDuration(260).start();
    }
    static void curve(HorizontalScrollView scroll,LinearLayout row){
        if(!enabled(scroll.getContext()))return;
        Runnable layout=()->{
            float mid=scroll.getWidth()*.5f;
            if(mid==0)return;
            for(int i=0;i<row.getChildCount();i++){
                View card=row.getChildAt(i);
                float f=(card.getLeft()+card.getWidth()*.5f-scroll.getScrollX()-mid)/mid;
                if(Math.abs(f)>2)continue;
                float a=Math.max(-1,Math.min(1,f));
                card.setCameraDistance(mid*9);
                card.setRotationY(a*15);
                card.setScaleX(1-.085f*a*a);card.setScaleY(card.getScaleX());
                card.setTranslationY(GlassStyle.dp(scroll.getContext(),6)*a*a);
            }
        };
        ViewTreeObserver.OnScrollChangedListener changed=layout::run;
        scroll.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){v.getViewTreeObserver().addOnScrollChangedListener(changed);}
            public void onViewDetachedFromWindow(View v){v.getViewTreeObserver().removeOnScrollChangedListener(changed);}
        });
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->layout.run());
    }
    static void save(View v,TitleItem item){
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        Context ctx=v.getContext();
        if(!enabled(ctx)||!(ctx instanceof Activity))return;
        ViewGroup root=((Activity)ctx).findViewById(android.R.id.content);
        ImageView art=new ImageView(ctx);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GlassStyle.clipRounded(art,6);
        ImageLoader.get(ctx).load(item.poster,art,342);
        int w=GlassStyle.dp(ctx,52);
        int[] pos=new int[2],top=new int[2];
        v.getLocationInWindow(pos);root.getLocationInWindow(top);
        root.addView(art,new ViewGroup.LayoutParams(w,w*3/2));
        art.setX(pos[0]-top[0]);art.setY(pos[1]-top[1]);
        art.animate().x(root.getWidth()*.868f-w/2).y(root.getHeight()-GlassStyle.dp(ctx,81))
                .scaleX(.16f).scaleY(.16f).rotation(9).alpha(.35f).setDuration(430)
                .withEndAction(()->root.removeView(art)).start();
    }
    static void surprise(FrameLayout host,List<TitleItem> options,TitleItem pick){
        final Context c=host.getContext();
        if(!enabled(c)||options.isEmpty()){CardViews.openDetail(c,pick);return;}
        FrameLayout overlay=new FrameLayout(c);
        overlay.setBackgroundColor(0xef05070c);
        host.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
        int size=Math.min(host.getWidth()/2,host.getHeight()/3);
        ImageView[] cards=new ImageView[7];
        for(int i=0;i<cards.length;i++){
            TitleItem it=i==6?pick:options.get(i%options.size());
            ImageView art=cards[i]=new ImageView(c);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GlassStyle.clipRounded(art,14);
            ImageLoader.get(c).load(it.poster,art,342);
            overlay.addView(art,new FrameLayout.LayoutParams(size,size*3/2,Gravity.CENTER));
        }
        ValueAnimator reel=ValueAnimator.ofFloat(0,6);
        reel.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        reel.setDuration(1150);
        reel.addUpdateListener(a->{
            float p=(Float)a.getAnimatedValue();
            for(int i=0;i<cards.length;i++){
                float x=i-p;
                cards[i].setTranslationX(x*size*1.06f);
                cards[i].setRotationY(Math.max(-40,Math.min(40,x*27)));
                cards[i].setAlpha(Math.max(0,1-Math.abs(x)*.67f));
            }
            if(p>=6&&overlay.getParent()!=null){
                host.removeView(overlay);
                if(host.getGlobalVisibleRect(new android.graphics.Rect()))CardViews.openDetail(c,pick);
            }
        });
        overlay.setOnClickListener(v->{reel.cancel();host.removeView(overlay);});
        reel.start();
    }
}
