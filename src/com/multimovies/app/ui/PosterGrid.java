package com.multimovies.app.ui;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.Space;
import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.TitleItem;
import java.util.ArrayList;
import java.util.List;

/** Construct the visible rows and a small scroll buffer. Keep the full scroll range. */
final class PosterGrid extends LinearLayout implements ViewTreeObserver.OnScrollChangedListener {
    private final LibraryStore store;
    private final List<TitleItem> items;
    private final boolean badges;
    private final int columns, gap, width, height;
    private final Rect visible = new Rect();
    private final Runnable fill = this::fillWindow;
    private boolean scheduled;

    PosterGrid(Context ctx, List<TitleItem> items, LibraryStore store, boolean badges) {
        super(ctx);
        setOrientation(VERTICAL);
        this.store = store;
        this.items = new ArrayList<>(items);
        this.badges = badges;
        int screen = getResources().getDisplayMetrics().widthPixels;
        columns = screen > GlassStyle.dp(ctx,640) ? 4 : 3;
        gap = GlassStyle.dp(ctx,10);
        width = Math.max(GlassStyle.dp(ctx,88),(screen-GlassStyle.dp(ctx,32)-gap*(columns-1))/columns);
        height = (int)(width*1.48f);
        int estimate = height + GlassStyle.dp(ctx,39);
        int rows = (items.size()+columns-1)/columns;
        for(int i=0;i<rows;i++){
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,estimate);
            lp.bottomMargin=GlassStyle.dp(ctx,14);
            addView(new Space(ctx),lp);
        }
        int initial = 1+(getResources().getDisplayMetrics().heightPixels+estimate-1)/estimate;
        for(int i=0;i<Math.min(rows,initial);i++) bind(i);
    }

    private void bind(int row) {
        View old = getChildAt(row);
        if (!(old instanceof Space)) return;
        LinearLayout line = new LinearLayout(getContext());
        line.setOrientation(HORIZONTAL);
        for(int c=0;c<columns;c++){
            int index=row*columns+c;
            if(index>=items.size()) break;
            View card=CardViews.createPosterCard(getContext(),items.get(index),width,height,store,badges,342);
            LayoutParams lp=new LayoutParams(width,LayoutParams.WRAP_CONTENT);
            if(c<columns-1) lp.rightMargin=gap;
            line.addView(card,lp);
        }
        LayoutParams lp=(LayoutParams)old.getLayoutParams();
        lp.height=LayoutParams.WRAP_CONTENT;
        removeViewAt(row);
        addView(line,row,lp);
    }

    private void fillWindow(){
        scheduled=false;
        if(!getLocalVisibleRect(visible))return;
        int first=Math.max(0,visible.top/(height+GlassStyle.dp(getContext(),14)));
        while(first>0 && (first>=getChildCount() || getChildAt(first).getTop()>visible.top))first--;
        for(int i=Math.max(0,first-1);i<getChildCount();i++){
            if(getChildAt(i).getTop()>visible.bottom+height*3)break;
            bind(i);
        }
    }

    @Override public void onScrollChanged(){
        if(!scheduled){scheduled=true;postOnAnimation(fill);}
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(this);
        onScrollChanged();
    }
    @Override protected void onDetachedFromWindow(){
        getViewTreeObserver().removeOnScrollChangedListener(this);
        removeCallbacks(fill);
        scheduled=false;
        super.onDetachedFromWindow();
    }
}
