package com.multimovies.app.data;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import com.multimovies.app.model.TitleDetail;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.model.UserAccount;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Main-thread coordinator. A tap and its Activity share one provider request. */
public final class DetailLoader {
    public interface Listener {
        void update(TitleDetail result, boolean complete, Exception failure);
    }
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newFixedThreadPool(4);
    private static final LruCache<String, Job> recent = new LruCache<>(20);
    private static final HashMap<String, Job> pending = new HashMap<>();
    private static final class Job {
        final ArrayList<Listener> listeners = new ArrayList<>();
        TitleDetail value;
        long finished;
    }
    private DetailLoader() {}

    public static void begin(LibraryStore store, TitleItem item) {
        if (item == null || item.url == null || item.url.isEmpty()) return;
        String src = item.isMovieNation() ? LibraryStore.SOURCE_MOVIENATION :
                item.isHdPlay4u() ? LibraryStore.SOURCE_HDPLAY4U : LibraryStore.SOURCE_MULTIMOVIES;
        request(store,src,item.url,0,null);
    }

    public static void detach(Listener listener) {
        for (Job job : pending.values()) job.listeners.remove(listener);
    }

    public static void request(LibraryStore store, String src, String url, int season, Listener listener) {
        String mirror = LibraryStore.SOURCE_MOVIENATION.equals(src) ? store.getMovieNationBaseUrl() :
                LibraryStore.SOURCE_HDPLAY4U.equals(src) ? store.getHdPlay4uBaseUrl() : "";
        UserAccount user = store.getUser();
        String key = src+"\n"+mirror+"\n"+(user==null?"guest":user.id)+"\n"+season+"\n"+url;
        Job hit = recent.get(key);
        if (hit != null && SystemClock.elapsedRealtime()-hit.finished < 90000L) {
            if(listener!=null) listener.update(hit.value.snapshot(),true,null);
            return;
        }
        Job running = pending.get(key);
        if(running!=null) {
            if(listener!=null) {
                running.listeners.add(listener);
                if(running.value!=null) listener.update(running.value.snapshot(),false,null);
            }
            return;
        }
        Job job = new Job();
        if(listener!=null) job.listeners.add(listener);
        pending.put(key,job);
        IO.execute(()->{
            try {
                TitleDetail result;
                if(LibraryStore.SOURCE_MOVIENATION.equals(src)) {
                    result=store.getMovieNationApi().fetchDetail(url, preview ->
                            UI.post(()->publish(key,job,preview,false,null)));
                } else if(LibraryStore.SOURCE_HDPLAY4U.equals(src)) {
                    result=store.getHdPlay4uApi().fetchDetail(url,season);
                } else if(LibraryStore.SOURCE_CINEHD.equals(src)) {
                    result=store.getCinehdApi().fetchDetail(url);
                } else result=store.getApi().fetchDetail(url,season);
                UI.post(()->publish(key,job,result,true,null));
            } catch(Exception ex) {
                UI.post(()->publish(key,job,null,true,ex));
            }
        });
    }

    private static void publish(String key, Job job, TitleDetail value, boolean complete, Exception error) {
        if (pending.get(key)!=job) return;
        job.value=value;
        if(complete) {
            pending.remove(key);
            if(value!=null && (!value.servers.isEmpty() || !value.episodes.isEmpty())) {
                job.finished=SystemClock.elapsedRealtime();
                recent.put(key,job);
            }
        }
        ArrayList<Listener> notify = new ArrayList<>(job.listeners);
        if(complete) job.listeners.clear();
        for(Listener listener:notify) listener.update(value==null?null:value.snapshot(),complete,error);
    }
}
