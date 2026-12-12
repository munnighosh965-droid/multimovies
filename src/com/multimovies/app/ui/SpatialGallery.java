package com.multimovies.app.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import android.widget.Toast;
import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.ImageLoader;
import java.io.*;
import java.util.*;

final class SpatialGallery {
    private static final String ROOT = "https://appassets.androidplatform.net/";
    private final ExploreTabView host;
    private final RoundPosterWellView fallback;
    private final LibraryStore store;
    private final Runnable more;
    private final ImageLoader images;
    private volatile List<TitleItem> items = Collections.emptyList();
    private volatile int generation;
    private WebView web;
    private boolean active, ready, failed, returning, painted;
    private final Runnable timeout = () -> { if (!painted && active && !items.isEmpty()) fail(); };

    SpatialGallery(ExploreTabView host, RoundPosterWellView fallback, LibraryStore store, Runnable more) {
        this.host=host;
        this.fallback=fallback;
        this.store=store;
        this.more=more;
        images=ImageLoader.get(host.getContext());
    }

    void submit(List<TitleItem> data, boolean reset) {
        if (reset) generation++;
        items=new ArrayList<>(data);
        fallback.setCatalog(data);
        if (ready) sync();
        if(active && !painted && !items.isEmpty() && web!=null) {
            host.removeCallbacks(timeout);
            host.postDelayed(timeout,12000);
        }
    }

    private void sync() {
        js("catalog("+generation+","+items.size()+")");
    }

    void active(boolean on) {
        if(active==on) return;
        active=on;
        if (on && web==null && !failed && Build.VERSION.SDK_INT>=23) {
            try { create(); } catch (RuntimeException | LinkageError unsupported) { fail(); }
        }
        if (web==null) return;
        host.removeCallbacks(timeout);
        if (on) {
            web.onResume();
            if (!painted) host.postDelayed(timeout, 12000);
            if(ready) {
                sync();
                js("resume("+returning+")");
                returning=false;
            }
        } else {
            js("pause()");
            web.onPause();
        }
    }

    private void js(String command) {
        if (web!=null) web.evaluateJavascript("window.gallery && window.gallery."+command,null);
    }

    private void create() {
        Context ctx=host.getContext();
        web=new WebView(ctx);
        web.setBackgroundColor(0xff05070c);
        web.setAlpha(.01f);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setLongClickable(false);
        if (Build.VERSION.SDK_INT>=26) web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        WebSettings s=web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setOnTouchListener((v,e)->{
            if (e.getActionMasked()==MotionEvent.ACTION_DOWN) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,String url){ return true; }
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){ return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest req) {
                return resource(req.getUrl(),req.getMethod());
            }
            @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail detail) {
                fail();
                return true;
            }
        });
        host.addView(web,1,new FrameLayout.LayoutParams(-1,-1));
        web.loadUrl(ROOT+"index.html");
    }

    // Everything, including commands, is served locally. No Java object is exposed to JS.
    private WebResourceResponse resource(Uri uri,String method) {
        try {
            if ("GET".equals(method) && uri.toString().startsWith(ROOT)) {
                String path=uri.getPath();
                if ("/index.html".equals(path)||"/scene.js".equals(path)||"/three.js".equals(path)) {
                    return new WebResourceResponse(path.endsWith(".js")?"text/javascript":"text/html",
                            "UTF-8",host.getContext().getAssets().open("three"+path));
                }
                if ("/event".equals(path)) {
                    String action=uri.getQueryParameter("action");
                    int token=Integer.parseInt(uri.getQueryParameter("g"));
                    int id=Integer.parseInt(uri.getQueryParameter("id"));
                    host.post(()->event(action,token,id));
                    return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
                }
                if ("/image".equals(path)) {
                    int token=Integer.parseInt(uri.getQueryParameter("g"));
                    int id=Integer.parseInt(uri.getQueryParameter("id"));
                    List<TitleItem> snapshot=items;
                    if(token==generation && id>=0 && id<snapshot.size()) {
                        TitleItem item=snapshot.get(id);
                        String size=uri.getQueryParameter("width");
                        int width="780".equals(size)?780:"500".equals(size)?500:342;
                        byte[] data=images.galleryArtwork(item.poster==null||item.poster.isEmpty()?item.backdrop:item.poster,width);
                        if(data!=null && data.length>12){
                            String mime=data[0]==(byte)137?"image/png":data[0]=='R'?"image/webp":"image/jpeg";
                            return new WebResourceResponse(mime,null,new ByteArrayInputStream(data));
                        }
                    }
                }
            }
        } catch(Exception ignored) {}
        return new WebResourceResponse("text/plain","UTF-8",404,"Missing",null,new ByteArrayInputStream(new byte[0]));
    }

    private void event(String action,int token,int id) {
        if (failed || web==null) return;
        if ("fail".equals(action)) { fail(); return; }
        if ("ready".equals(action)) {
            ready=true;
            sync();
            js(active?"resume(false)":"pause()");
            return;
        }
        if (token!=generation) return;
        if ("paint".equals(action)) {
            painted=true;
            host.removeCallbacks(timeout);
            web.setAlpha(1f);
            fallback.setVisibility(View.GONE);
            return;
        }
        if (!active) {
            if("open".equals(action)) returning=true;
            return;
        }
        if ("more".equals(action)) { more.run(); return; }
        if (id<0 || id>=items.size()) return;
        TitleItem item=items.get(id);
        if ("prepare".equals(action)) {
            com.multimovies.app.data.DetailLoader.begin(store,item);
        } else if ("open".equals(action)) {
            returning=true;
            CardViews.openDetail(host.getContext(),item);
            if (SpatialMotion.enabled(host.getContext()) && host.getContext() instanceof android.app.Activity)
                ((android.app.Activity)host.getContext()).overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out);
        } else if ("menu".equals(action)) {
            js("release()");
            web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            Context ctx=host.getContext();
            String[] labels={"Play","Details",store.isInWatchlist(item.titleId)?"Remove from Watchlist":"Add to Watchlist",
                    store.isFavorite(item.titleId)?"Remove from Favorites":"Add to Favorites"};
            new AlertDialog.Builder(ctx,android.R.style.Theme_Material_Dialog_Alert).setTitle(item.title)
                .setItems(labels,(dialog,which)->{
                    if(which<2) CardViews.openDetail(ctx,item,which==0);
                    else {
                        boolean saved=which==2?store.toggleWatchlist(item):store.toggleFavorite(item);
                        Toast.makeText(ctx,saved?"Saved":"Removed",Toast.LENGTH_SHORT).show();
                    }
                }).show();
        }
    }

    private void fail() {
        failed=true;
        ready=false;
        host.removeCallbacks(timeout);
        fallback.setVisibility(View.VISIBLE);
        if(web!=null) {
            host.removeView(web);
            web.destroy();
            web=null;
        }
    }
    void destroy(){fail();}
}
