package com.multimovies.app.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.multimovies.app.model.PlaylistItem;
import com.multimovies.app.model.ServerSource;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.model.UserAccount;
import com.multimovies.app.net.HdPlay4uApi;
import com.multimovies.app.net.HttpClient;
import com.multimovies.app.net.MovieNationApi;
import com.multimovies.app.net.MultiMoviesApi;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local-first library, playback progress, and cloud account sync store. */
public class LibraryStore {

    public interface OnLibraryChangedListener {
        void onLibraryChanged();
    }

    public interface OnSourceChangedListener {
        void onSourceChanged(String activeSource);
    }

    public static final String SOURCE_MULTIMOVIES = "mm";
    public static final String SOURCE_MOVIENATION = "movienation";
    public static final String SOURCE_HDPLAY4U = "hdplay4u";
    public static final String SOURCE_CINEHD = "cinehd";
    public static final String DEFAULT_MOVIENATION_URL = "https://movienation.bond";
    public static final String DEFAULT_HDPLAY4U_URL = "https://hdplay4u.tv";

    private static final String PREFS = "mm_library_v2";
    private static final String KEY_WATCHLIST = "watchlist";
    private static final String KEY_FAVORITES = "favorites";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_WATCHED = "watched";
    private static final String KEY_PLAYLISTS = "playlists";
    private static final String KEY_USER = "user";
    private static final String KEY_PREF_SRV_ID = "pref_srv_id";
    private static final String KEY_PREF_SRV_NAME = "pref_srv_name";
    private static final String KEY_SPEED = "playback_speed";
    private static final String KEY_ACTIVE_SOURCE = "active_source";
    private static final String KEY_MOVIENATION_URL = "movienation_base_url";
    private static final String KEY_HDPLAY4U_URL = "hdplay4u_base_url";
    private static final String KEY_MN_MIRROR_SRC = "mn_mirror_src";
    private static final String KEY_MN_MIRROR_DEST = "mn_mirror_dest";
    private static final String KEY_MN_MIRROR_TS = "mn_mirror_ts";
    private static final long MIRROR_PERSIST_MS = 6 * 60 * 60 * 1000L;

    private static volatile LibraryStore instance;

    private final SharedPreferences prefs;
    private final MultiMoviesApi api;
    private final MovieNationApi movieNationApi;
    private final HdPlay4uApi hdPlay4uApi;
    private final com.multimovies.app.net.CinehdApi cinehdApi;
    private final ExecutorService syncExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<OnLibraryChangedListener> listeners = new CopyOnWriteArraySet<OnLibraryChangedListener>();
    private final Set<OnSourceChangedListener> sourceListeners = new CopyOnWriteArraySet<OnSourceChangedListener>();

    private long lastCloudHistoryPushMs = 0L;
    private String lastCloudHistoryKey = "";

    private LibraryStore(Context context) {
        Context app = context.getApplicationContext();
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        HttpClient client = new HttpClient(app);
        this.api = new MultiMoviesApi(client);
        String configuredMn = getMovieNationBaseUrl();
        String savedSrc = prefs.getString(KEY_MN_MIRROR_SRC, "");
        String savedDest = prefs.getString(KEY_MN_MIRROR_DEST, "");
        long savedTs = prefs.getLong(KEY_MN_MIRROR_TS, 0L);
        if (configuredMn.equals(savedSrc)
                && !savedDest.isEmpty()
                && !savedDest.equals(configuredMn)
                && (System.currentTimeMillis() - savedTs) < MIRROR_PERSIST_MS) {
            HttpClient.seedOriginMapping(configuredMn, savedDest, MIRROR_PERSIST_MS);
        }
        this.movieNationApi = new MovieNationApi(client, new MovieNationApi.BaseUrlProvider() {
            @Override
            public String getBaseUrl() {
                return getMovieNationBaseUrl();
            }
        });
        this.movieNationApi.setMirrorListener(new MovieNationApi.MirrorListener() {
            @Override
            public void onMirrorResolved(String configuredBase, String canonicalBase) {
                prefs.edit()
                        .putString(KEY_MN_MIRROR_SRC, configuredBase)
                        .putString(KEY_MN_MIRROR_DEST, canonicalBase)
                        .putLong(KEY_MN_MIRROR_TS, System.currentTimeMillis())
                        .apply();
            }
        });
        this.movieNationApi.warmupAsync();
        this.hdPlay4uApi = new HdPlay4uApi(client, new HdPlay4uApi.BaseUrlProvider() {
            @Override
            public String getBaseUrl() {
                return getHdPlay4uBaseUrl();
            }
        });
        this.cinehdApi = new com.multimovies.app.net.CinehdApi(client);
    }

    public static LibraryStore get(Context context) {
        if (instance == null) {
            synchronized (LibraryStore.class) {
                if (instance == null) {
                    instance = new LibraryStore(context);
                }
            }
        }
        return instance;
    }

    public MultiMoviesApi getApi() {
        return api;
    }

    public MovieNationApi getMovieNationApi() {
        return movieNationApi;
    }

    public HdPlay4uApi getHdPlay4uApi() {
        return hdPlay4uApi;
    }

    public com.multimovies.app.net.CinehdApi getCinehdApi() {
        return cinehdApi;
    }

    public String getActiveSource() {
        String raw = prefs.getString(KEY_ACTIVE_SOURCE, SOURCE_HDPLAY4U);
        if ("hdhub4u".equals(raw)) {
            return SOURCE_MOVIENATION;
        }
        if (SOURCE_MOVIENATION.equals(raw)) {
            return SOURCE_MOVIENATION;
        }
        if (SOURCE_HDPLAY4U.equals(raw)) {
            return SOURCE_HDPLAY4U;
        }
        if (SOURCE_CINEHD.equals(raw)) {
            return SOURCE_CINEHD;
        }
        return SOURCE_MULTIMOVIES;
    }

    public String getActiveSourceLabel() {
        String src = getActiveSource();
        if (SOURCE_MOVIENATION.equals(src)) return "MovieNation";
        if (SOURCE_HDPLAY4U.equals(src)) return "HDPlay4u";
        if (SOURCE_CINEHD.equals(src)) return "CineHD";
        return "MultiMovies";
    }

    public boolean isCinehdActive() {
        return SOURCE_CINEHD.equals(getActiveSource());
    }

    public boolean isMovieNationActive() {
        return SOURCE_MOVIENATION.equals(getActiveSource());
    }

    public boolean isHdPlay4uActive() {
        return SOURCE_HDPLAY4U.equals(getActiveSource());
    }

    public void cycleActiveSource() {
        String cur = getActiveSource();
        if (SOURCE_MULTIMOVIES.equals(cur)) {
            setActiveSource(SOURCE_MOVIENATION);
        } else if (SOURCE_MOVIENATION.equals(cur)) {
            setActiveSource(SOURCE_HDPLAY4U);
        } else if (SOURCE_HDPLAY4U.equals(cur)) {
            setActiveSource(SOURCE_CINEHD);
        } else {
            setActiveSource(SOURCE_MULTIMOVIES);
        }
    }

    public void setActiveSource(final String source) {
        final String next;
        if (SOURCE_MOVIENATION.equals(source)) {
            next = SOURCE_MOVIENATION;
        } else if (SOURCE_HDPLAY4U.equals(source)) {
            next = SOURCE_HDPLAY4U;
        } else if (SOURCE_CINEHD.equals(source)) {
            next = SOURCE_CINEHD;
        } else {
            next = SOURCE_MULTIMOVIES;
        }
        if (next.equals(getActiveSource())) {
            return;
        }
        prefs.edit().putString(KEY_ACTIVE_SOURCE, next).apply();
        final String src = next;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (OnSourceChangedListener l : sourceListeners) {
                    l.onSourceChanged(src);
                }
            }
        });
    }

    public String getHdPlay4uBaseUrl() {
        return prefs.getString(KEY_HDPLAY4U_URL, DEFAULT_HDPLAY4U_URL);
    }

    public void setHdPlay4uBaseUrl(String raw) {
        String clean = raw != null ? raw.trim() : DEFAULT_HDPLAY4U_URL;
        if (clean.isEmpty()) {
            clean = DEFAULT_HDPLAY4U_URL;
        }
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "https://" + clean;
        }
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        HttpClient.invalidateOriginMapping(getHdPlay4uBaseUrl());
        HttpClient.invalidateOriginMapping(clean);
        prefs.edit().putString(KEY_HDPLAY4U_URL, clean).apply();
        hdPlay4uApi.invalidateCaches();
        if (SOURCE_HDPLAY4U.equals(getActiveSource())) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    for (OnSourceChangedListener l : sourceListeners) {
                        l.onSourceChanged(SOURCE_HDPLAY4U);
                    }
                }
            });
        }
    }

    public String getMovieNationBaseUrl() {
        return prefs.getString(KEY_MOVIENATION_URL, DEFAULT_MOVIENATION_URL);
    }

    public void setMovieNationBaseUrl(String raw) {
        String clean = raw != null ? raw.trim() : DEFAULT_MOVIENATION_URL;
        if (clean.isEmpty()) {
            clean = DEFAULT_MOVIENATION_URL;
        }
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "https://" + clean;
        }
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        HttpClient.invalidateOriginMapping(getMovieNationBaseUrl());
        HttpClient.invalidateOriginMapping(clean);
        prefs.edit()
                .putString(KEY_MOVIENATION_URL, clean)
                .remove(KEY_MN_MIRROR_SRC)
                .remove(KEY_MN_MIRROR_DEST)
                .remove(KEY_MN_MIRROR_TS)
                .apply();
        movieNationApi.invalidateCaches();
        movieNationApi.warmupAsync();
        if (SOURCE_MOVIENATION.equals(getActiveSource())) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    for (OnSourceChangedListener l : sourceListeners) {
                        l.onSourceChanged(SOURCE_MOVIENATION);
                    }
                }
            });
        }
    }

    public void addSourceListener(OnSourceChangedListener listener) {
        if (listener != null) {
            sourceListeners.add(listener);
        }
    }

    public void removeSourceListener(OnSourceChangedListener listener) {
        sourceListeners.remove(listener);
    }

    public void addListener(OnLibraryChangedListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(OnLibraryChangedListener listener) {
        listeners.remove(listener);
    }

    private void notifyChanged() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (OnLibraryChangedListener l : listeners) {
                    l.onLibraryChanged();
                }
            }
        });
    }

    public synchronized List<TitleItem> getWatchlist() {
        return readTitleList(KEY_WATCHLIST);
    }

    public synchronized List<TitleItem> getFavorites() {
        return readTitleList(KEY_FAVORITES);
    }

    public synchronized List<TitleItem> getHistory() {
        List<TitleItem> list = readTitleList(KEY_HISTORY);
        Collections.sort(list, new Comparator<TitleItem>() {
            @Override
            public int compare(TitleItem a, TitleItem b) {
                return Long.compare(b.updatedAt, a.updatedAt);
            }
        });
        return list;
    }

    public synchronized TitleItem findHistoryEntry(long titleId, int season, int episode) {
        for (TitleItem item : readTitleList(KEY_HISTORY)) {
            if (item.titleId == titleId) {
                if (!item.isSeries() || (item.season == season && item.episode == episode)) {
                    return item;
                }
            }
        }
        return null;
    }

    // Index each saved list once per preference revision, including cloud updates.
    private final java.util.Map<String,String> indexedLists = new java.util.HashMap<>();
    private final java.util.Map<String,java.util.Set<Long>> titleIds = new java.util.HashMap<>();
    private boolean containsTitle(String key, long id) {
        if(id<=0) return false;
        String raw=prefs.getString(key,"[]");
        if(!raw.equals(indexedLists.get(key))){
            java.util.Set<Long> ids=new java.util.HashSet<>();
            for(TitleItem t:readTitleList(key)) ids.add(t.titleId);
            titleIds.put(key,ids);
            indexedLists.put(key,raw);
        }
        return titleIds.get(key).contains(id);
    }
    public synchronized boolean isInWatchlist(long titleId) {
        return containsTitle(KEY_WATCHLIST,titleId);
    }
    public synchronized boolean isFavorite(long titleId) {
        return containsTitle(KEY_FAVORITES,titleId);
    }

    public synchronized boolean toggleWatchlist(final TitleItem item) {
        if (item == null || item.titleId <= 0) {
            return false;
        }
        List<TitleItem> list = readTitleList(KEY_WATCHLIST);
        boolean had = false;
        Iterator<TitleItem> it = list.iterator();
        while (it.hasNext()) {
            if (it.next().titleId == item.titleId) {
                it.remove();
                had = true;
            }
        }
        if (!had) {
            list.add(0, item);
        }
        writeTitleList(KEY_WATCHLIST, list);
        final boolean added = !had;
        notifyChanged();
        if (getUser() != null) {
            syncExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    api.toggleWatchlistRemote(item.titleId, added);
                }
            });
        }
        return added;
    }

    public synchronized boolean toggleFavorite(final TitleItem item) {
        if (item == null || item.titleId <= 0) {
            return false;
        }
        List<TitleItem> list = readTitleList(KEY_FAVORITES);
        boolean had = false;
        Iterator<TitleItem> it = list.iterator();
        while (it.hasNext()) {
            if (it.next().titleId == item.titleId) {
                it.remove();
                had = true;
            }
        }
        if (!had) {
            list.add(0, item);
        }
        writeTitleList(KEY_FAVORITES, list);
        final boolean added = !had;
        notifyChanged();
        if (getUser() != null) {
            syncExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    api.toggleFavoriteRemote(item.titleId, added);
                }
            });
        }
        return added;
    }

    private String watchedRevision;
    private JSONObject watchedIndex;
    public synchronized boolean isWatched(long titleId, int season, int episode) {
        String key = watchedKey(titleId, season, episode);
        String raw = prefs.getString(KEY_WATCHED,"{}");
        if(!raw.equals(watchedRevision)) {
            watchedIndex=loadWatchedMap();
            watchedRevision=raw;
        }
        return watchedIndex.optBoolean(key, false);
    }

    public synchronized boolean toggleWatched(final long titleId, final int season, final int episode) {
        final String key = watchedKey(titleId, season, episode);
        JSONObject map = loadWatchedMap();
        final boolean next = !map.optBoolean(key, false);
        try {
            map.put(key, next);
        } catch (Exception ignored) {
        }
        prefs.edit().putString(KEY_WATCHED, map.toString()).apply();
        notifyChanged();
        if (getUser() != null && titleId > 0) {
            syncExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    api.syncWatchedRemote(titleId, key, next);
                }
            });
        }
        return next;
    }

    public synchronized void rememberHistory(final TitleItem item, boolean throttleRemote) {
        if (item == null || item.titleId <= 0) {
            return;
        }
        List<TitleItem> history = readTitleList(KEY_HISTORY);
        Iterator<TitleItem> it = history.iterator();
        while (it.hasNext()) {
            if (it.next().titleId == item.titleId) {
                it.remove();
            }
        }
        item.updatedAt = System.currentTimeMillis();
        history.add(0, item);
        if (history.size() > 100) {
            history = new ArrayList<TitleItem>(history.subList(0, 100));
        }
        writeTitleList(KEY_HISTORY, history);
        notifyChanged();

        if (getUser() != null) {
            String key = item.titleId + ":" + item.season + ":" + item.episode;
            long now = System.currentTimeMillis();
            if (!throttleRemote || !key.equals(lastCloudHistoryKey) || (now - lastCloudHistoryPushMs) > 12000L) {
                lastCloudHistoryKey = key;
                lastCloudHistoryPushMs = now;
                syncExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        api.syncHistoryRemote(item.titleId, item.season, item.episode,
                                (int) Math.floor(item.timeSec), (int) Math.floor(item.durationSec));
                    }
                });
            }
        }
    }

    public synchronized void removeHistoryItem(final long titleId) {
        List<TitleItem> history = readTitleList(KEY_HISTORY);
        Iterator<TitleItem> it = history.iterator();
        while (it.hasNext()) {
            if (it.next().titleId == titleId) {
                it.remove();
            }
        }
        writeTitleList(KEY_HISTORY, history);
        notifyChanged();
        if (getUser() != null) {
            syncExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    api.removeHistoryRemote(titleId, false);
                }
            });
        }
    }

    public synchronized void clearHistory() {
        prefs.edit().putString(KEY_HISTORY, "[]").apply();
        notifyChanged();
        if (getUser() != null) {
            syncExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    api.removeHistoryRemote(0, true);
                }
            });
        }
    }

    public synchronized UserAccount getUser() {
        if (!api.getHttp().getCookieStore().hasSessionCookie()) {
            return null;
        }
        String raw = prefs.getString(KEY_USER, "");
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return UserAccount.fromJson(new JSONObject(raw));
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized List<PlaylistItem> getPlaylists() {
        List<PlaylistItem> list = new ArrayList<PlaylistItem>();
        String raw = prefs.getString(KEY_PLAYLISTS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                PlaylistItem p = PlaylistItem.fromJson(arr.optJSONObject(i));
                if (p != null) {
                    list.add(p);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public synchronized void savePlaylists(JSONArray arr) {
        if (arr != null) {
            prefs.edit().putString(KEY_PLAYLISTS, arr.toString()).apply();
            notifyChanged();
        }
    }

    public synchronized void savePreferredServer(ServerSource server) {
        if (server == null) {
            return;
        }
        prefs.edit()
                .putString(KEY_PREF_SRV_ID, server.id)
                .putString(KEY_PREF_SRV_NAME, server.name)
                .apply();
    }

    public synchronized ServerSource pickPreferredServer(List<ServerSource> servers) {
        if (servers == null || servers.isEmpty()) {
            return null;
        }
        String id = prefs.getString(KEY_PREF_SRV_ID, "");
        String name = prefs.getString(KEY_PREF_SRV_NAME, "");
        if (!id.isEmpty()) {
            for (ServerSource s : servers) {
                if (id.equals(s.id)) {
                    return s;
                }
            }
        }
        if (!name.isEmpty()) {
            for (ServerSource s : servers) {
                if (name.equalsIgnoreCase(s.name)) {
                    return s;
                }
            }
        }
        return servers.get(0);
    }

    public float getPlaybackSpeed() {
        return prefs.getFloat(KEY_SPEED, 1.0f);
    }

    public void setPlaybackSpeed(float speed) {
        prefs.edit().putFloat(KEY_SPEED, speed).apply();
    }

    public synchronized JSONObject collectLocalPayload() {
        JSONObject payload = new JSONObject();
        try {
            JSONArray wlIds = new JSONArray();
            for (TitleItem t : readTitleList(KEY_WATCHLIST)) {
                wlIds.put(t.titleId);
            }
            JSONArray favIds = new JSONArray();
            for (TitleItem t : readTitleList(KEY_FAVORITES)) {
                favIds.put(t.titleId);
            }
            JSONArray histArr = new JSONArray();
            for (TitleItem t : getHistory()) {
                histArr.put(t.toJson());
            }
            payload.put("watchlist", wlIds);
            payload.put("favorites", favIds);
            payload.put("history", histArr);
            payload.put("watched", loadWatchedMap());
        } catch (Exception ignored) {
        }
        return payload;
    }

    public synchronized void applyCloudSnapshot(JSONObject data) {
        if (data == null) {
            return;
        }
        boolean authed = data.optBoolean("authenticated", data.has("user"));
        if (!authed) {
            prefs.edit().remove(KEY_USER).apply();
            notifyChanged();
            return;
        }
        JSONObject userJson = data.optJSONObject("user");
        if (userJson != null) {
            prefs.edit().putString(KEY_USER, userJson.toString()).apply();
        }
        JSONObject lib = data.optJSONObject("library");
        if (lib != null) {
            saveParsedArray(KEY_WATCHLIST, lib.optJSONArray("watchlist"));
            saveParsedArray(KEY_FAVORITES, lib.optJSONArray("favorites"));
            saveParsedArray(KEY_HISTORY, lib.optJSONArray("history"));
            JSONArray pls = lib.optJSONArray("playlists");
            if (pls != null) {
                prefs.edit().putString(KEY_PLAYLISTS, pls.toString()).apply();
            }
            JSONObject watched = lib.optJSONObject("watched");
            if (watched != null) {
                prefs.edit().putString(KEY_WATCHED, watched.toString()).apply();
            }
        }
        notifyChanged();
    }

    public synchronized void clearSignedInUser() {
        prefs.edit().remove(KEY_USER).putString(KEY_PLAYLISTS, "[]").apply();
        notifyChanged();
    }

    private void saveParsedArray(String key, JSONArray arr) {
        if (arr == null) {
            return;
        }
        List<TitleItem> items = new ArrayList<TitleItem>();
        for (int i = 0; i < arr.length(); i++) {
            TitleItem item = TitleItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                items.add(item);
            }
        }
        writeTitleList(key, items);
    }

    private static String watchedKey(long titleId, int season, int episode) {
        return season > 0 && episode > 0
                ? ("episode:" + titleId + ":" + season + ":" + episode)
                : ("title:" + titleId);
    }

    private List<TitleItem> readTitleList(String key) {
        List<TitleItem> list = new ArrayList<TitleItem>();
        String raw = prefs.getString(key, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                TitleItem t = TitleItem.fromJson(arr.optJSONObject(i));
                if (t != null) {
                    list.add(t);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private void writeTitleList(String key, List<TitleItem> items) {
        JSONArray arr = new JSONArray();
        for (TitleItem t : items) {
            arr.put(t.toJson());
        }
        prefs.edit().putString(key, arr.toString()).apply();
    }

    private JSONObject loadWatchedMap() {
        try {
            return new JSONObject(prefs.getString(KEY_WATCHED, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
