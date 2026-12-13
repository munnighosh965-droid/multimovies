package com.multimovies.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.net.BundledMovies;
import com.multimovies.app.model.CatalogPage;
import com.multimovies.app.model.TitleItem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Shared filter bar and scrolling results. Each tab has its own cursor and request generation. */
final class GenreFeed extends LinearLayout implements ViewTreeObserver.OnScrollChangedListener {
    private static final String[][] GENRES = {
        {"All",""}, {"Action","action"}, {"Comedy","comedy"}, {"Horror","horror"},
        {"18+","adult"}, {"Thriller","thriller"}, {"Romance","romance"},
        {"Drama","drama"}, {"Sci-Fi","science-fiction"}, {"Adventure","adventure"},
        {"Animation","animation"}, {"Crime","crime"}, {"Mystery","mystery"},
        {"Fantasy","fantasy"}, {"Family","family"}, {"Documentary","documentary"},
        {"Bollywood","bollywood-movies"}, {"South Hindi Dub Movies","south-hindi-dubbed"},
        {"Hollywood","hollywood"}, {"Anime","anime-movies"}
    };
    private final LibraryStore store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final ExecutorService providers = Executors.newFixedThreadPool(3);
    private final LinearLayout chips, pages;
    final HorizontalScrollView bar;
    private final TextView heading, footer;
    private final List<TitleItem> loaded = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Set<String> appended = new HashSet<>();
    private final Runnable window = this::updateWindow;
    private final Rect clip = new Rect();
    private final Runnable check = this::maybeLoad;
    private Future<?> job;
    private int selected, generation, next=1;
    private boolean busy, end, error, disposed;
    private String query="";
    private final boolean home;

    GenreFeed(Context context, LibraryStore store, boolean home, Runnable change) {
        super(context);
        this.store=store;
        this.home=home;
        setOrientation(VERTICAL);
        if(home) setPadding(dp(16),0,dp(16),0);
        if(home){
            bar=null;
            chips=null;
        }else{
            bar=new HorizontalScrollView(context);
            bar.setHorizontalScrollBarEnabled(false);
            chips=new LinearLayout(context);
            chips.setGravity(Gravity.CENTER_VERTICAL);
            chips.setPadding(0,dp(8),0,dp(4));
            bar.addView(chips);
            for(int i=0;i<GENRES.length;i++){
                final int index=i;
                TextView label=text(GENRES[i][0],13);
                label.setGravity(Gravity.CENTER);
                label.setPadding(dp(15),0,dp(15),0);
                LayoutParams params=new LayoutParams(LayoutParams.WRAP_CONTENT,dp(48));
                params.rightMargin=dp(8);
                chips.addView(label,params);
                label.setOnClickListener(v->{
                    if(selected==index) return;
                    selected=index;
                    paintChips();
                    change.run();
                    bar.smoothScrollTo(Math.max(0,v.getLeft()-(bar.getWidth()-v.getWidth())/2),0);
                });
            }
            paintChips();
        }
        heading=text("More movies",18);
        heading.setPadding(0,dp(16),0,dp(12));
        addView(heading);
        pages=new LinearLayout(context);
        pages.setOrientation(VERTICAL);
        addView(pages);
        footer=text("Load more",14);
        footer.setGravity(Gravity.CENTER);
        footer.setTextColor(0xffcdd1dc);
        footer.setMinimumHeight(dp(48));
        footer.setOnClickListener(v->load());
        addView(footer);
        reset("");
    }

    private int dp(int n){return GlassStyle.dp(getContext(),n);}
    private TextView text(String s,int size){
        TextView v=new TextView(getContext());
        v.setText(s);v.setTextSize(size);v.setTextColor(Color.WHITE);v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    private void paintChips(){
        for(int i=0;i<chips.getChildCount();i++){
            boolean on=i==selected;
            chips.getChildAt(i).setSelected(on);
            chips.getChildAt(i).setBackground(on?GlassStyle.tintedAccentButton(getContext(),20)
                    :GlassStyle.glassPanel(getContext(),20,0x99171c26,0x32ffffff));
        }
    }
    boolean filtered(){return selected!=0;}
    String label(){return GENRES[selected][0];}
    List<TitleItem> results(){return new ArrayList<>(loaded);}

    void exclude(List<TitleItem> items){
        for(TitleItem item:items) seen.add(key(item));
    }
    boolean alreadyAppended(TitleItem item){return appended.contains(key(item));}
    private String key(TitleItem item){
        return item.isSeries()+"|"+item.title.trim().toLowerCase(Locale.ROOT)+"|"+item.year;
    }

    void reset(String input){
        generation++;
        if(job!=null) job.cancel(true);
        query=input.trim();
        busy=end=error=false;
        next=1;
        loaded.clear(); seen.clear(); appended.clear(); pages.removeAllViews();
        heading.setText(filtered()?label():query.isEmpty()?"More movies":"More results");
        heading.setVisibility(!home&&filtered()?GONE:VISIBLE);
        footer.setText("Load more");
        footer.setEnabled(true);
        footer.setVisibility(VISIBLE);
        setVisibility(VISIBLE);
        onScrollChanged();
    }

    private String path(){
        if(!filtered()&&query.isEmpty())return "/movies";
        Uri.Builder builder=Uri.parse("/catalog").buildUpon();
        if(filtered())builder.appendQueryParameter("genre",GENRES[selected][1]);
        if(!query.isEmpty())builder.appendQueryParameter("q",query);
        return builder.build().toString();
    }
    private void maybeLoad(){
        if(disposed||busy||error||end||!isShown()||!getGlobalVisibleRect(clip))return;
        int ahead = getResources().getDisplayMetrics().heightPixels * 3 / 2;
        if(getLocalVisibleRect(clip) && getHeight()-clip.bottom<=ahead)load();
    }

    void load(){
        if(disposed||busy||end)return;
        busy=true;error=false;
        final int token=generation, page=next;
        final String path=path(), term=query;
        final boolean south="south-hindi-dubbed".equals(GENRES[selected][1]);
        final boolean adult="adult".equals(GENRES[selected][1]);
        footer.setEnabled(false);
        footer.setText("Loading…");
        final android.content.res.AssetManager assets=getResources().getAssets();
        job=workers.submit(()->{
            try{
                if ("/movies".equals(path)) {
                    CatalogPage local = BundledMovies.read(assets,page);
                    if (local != null) {
                        main.post(()->accept(token,page,local));
                        // Surface new releases without delaying or reordering the offline list.
                        if (page == 1 && !Thread.currentThread().isInterrupted()) {
                            try {
                                CatalogPage latest = store.getApi().fetchCatalog(path,1);
                                main.post(()->{
                                    if (!disposed && token==generation) appendFresh(latest);
                                });
                            } catch (java.io.IOException | RuntimeException offline) {
                                // The bundled first page is already visible.
                            }
                        }
                        return;
                    }
                }
                CatalogPage response=adult ? store.getHdPlay4uApi().fetchAdultMovies(page,term)
                        : south ? SouthMovies.search(store,providers,page,term)
                        : store.getApi().fetchCatalog(path,page);
                main.post(()->accept(token,page,response));
            } catch(Exception unavailable){
                main.post(()->accept(token,page,null));
            }
        });
    }

    private boolean appendFresh(CatalogPage result){
        List<TitleItem> fresh=new ArrayList<>();
        for(TitleItem item:result.items) if(seen.add(key(item)))fresh.add(item);
        if(!fresh.isEmpty()){
            loaded.addAll(fresh);
            for(TitleItem item:fresh)appended.add(key(item));
            pages.addView(new Page(fresh));
        }
        return !fresh.isEmpty();
    }

    private void accept(int token,int page,CatalogPage result){
        if(token!=generation||disposed)return;
        busy=false;
        if(result==null){
            error=true;
            footer.setEnabled(true);
            footer.setText("Couldn’t load titles · Tap to retry");
            return;
        }
        boolean added=appendFresh(result);
        String genre=GENRES[selected][1];
        boolean localFilter="adult".equals(genre)||"south-hindi-dubbed".equals(genre);
        next=(localFilter?result.currentPage:page)+1;
        end=!result.hasNext||(!localFilter&&result.items.isEmpty())||result.currentPage<page;
        if(end){
            if(loaded.isEmpty()&&(filtered()||seen.isEmpty())){
                footer.setText("No titles found");
            }else if(loaded.isEmpty())setVisibility(GONE);
            else footer.setVisibility(GONE);
        }else if(localFilter&&!added){
            error=true; // Wait for a tap before scanning another batch.
            footer.setText("No matches on these pages · Check next pages");
            footer.setEnabled(true);
        }else{
            footer.setText("Load more");
            footer.setEnabled(true);
            onScrollChanged();
        }
    }
    // Preserve measured height and scroll position while dropping distant image views.
    private final class Page extends FrameLayout {
        private final List<TitleItem> titles;
        Page(List<TitleItem> titles) {
            super(GenreFeed.this.getContext());
            this.titles=titles;
            attachGrid();
        }
        void attachGrid(){
            if(getChildCount()==0){
                addView(new PosterGrid(getContext(),titles,store,true));
                setMinimumHeight(0);
            }
        }
        void releaseGrid(){
            if(getHeight()>0 && getChildCount()!=0){
                setMinimumHeight(getHeight());
                removeAllViews();
            }
        }
    }
    private boolean framePending;
    private void updateWindow(){
        framePending=false;
        if(disposed || !isAttachedToWindow()) return;
        if(getLocalVisibleRect(clip)){
            int margin=getResources().getDisplayMetrics().heightPixels;
            for(int i=0;i<pages.getChildCount();i++){
                Page page=(Page)pages.getChildAt(i);
                int y=pages.getTop()+page.getTop();
                if(y+page.getHeight()<clip.top-margin || y>clip.bottom+margin)page.releaseGrid();
                else page.attachGrid();
            }
        }
    }
    @Override public void onScrollChanged(){
        if(!framePending && isAttachedToWindow() && !disposed){
            framePending=true;
            postOnAnimation(window);
        }
        main.removeCallbacks(check);
        if(!disposed&&!busy&&!end&&!error)main.post(check);
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(this);
        onScrollChanged();
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        super.onLayout(changed,l,t,r,b);
        if(changed)onScrollChanged();
    }
    @Override protected void onDetachedFromWindow(){
        getViewTreeObserver().removeOnScrollChangedListener(this);
        main.removeCallbacks(check);
        removeCallbacks(window);
        framePending=false;
        super.onDetachedFromWindow();
    }
    void destroy(){
        disposed=true;
        main.removeCallbacksAndMessages(null);
        workers.shutdownNow();
        providers.shutdownNow();
    }
}
