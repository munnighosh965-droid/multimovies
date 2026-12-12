package com.multimovies.app.data;

import android.content.Context;

import com.multimovies.app.model.HomeFeed;
import com.multimovies.app.model.SourceCatalog;
import com.multimovies.app.model.TitleItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Loads pre-bundled starter catalogs & artwork metadata from APK assets/bootstrap/feed.json
 * so Home, Explore, and Search display posters immediately on cold launch with zero network wait.
 */
public final class BootstrapCache {

    private static volatile JSONObject cachedRoot;

    private BootstrapCache() {
    }

    private static JSONObject loadRoot(Context ctx) {
        if (cachedRoot != null) {
            return cachedRoot;
        }
        if (ctx == null) {
            return null;
        }
        synchronized (BootstrapCache.class) {
            if (cachedRoot != null) {
                return cachedRoot;
            }
            try (InputStream is = ctx.getApplicationContext().getAssets().open("bootstrap/feed.json")) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(32768);
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
                cachedRoot = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                cachedRoot = new JSONObject();
            }
            return cachedRoot;
        }
    }

    private static List<TitleItem> parseItemArray(JSONArray arr) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            TitleItem item = TitleItem.fromJson(arr.optJSONObject(i));
            if (item != null && item.url != null && !item.url.isEmpty()) {
                out.add(item);
            }
        }
        return out;
    }

    private static HomeFeed parseProviderFeed(JSONObject prov, int slot) {
        if (prov == null) return null;
        HomeFeed feed = new HomeFeed();
        feed.heroSlides.addAll(parseItemArray(prov.optJSONArray("hero")));
        JSONArray shelvesArr = prov.optJSONArray("shelves");
        if (shelvesArr != null) {
            for (int i = 0; i < shelvesArr.length(); i++) {
                JSONObject sObj = shelvesArr.optJSONObject(i);
                if (sObj == null) continue;
                HomeFeed.Shelf shelf = new HomeFeed.Shelf(
                        sObj.optString("kicker", ""),
                        sObj.optString("title", ""),
                        sObj.optString("path", "/"));
                shelf.items.addAll(parseItemArray(sObj.optJSONArray("items")));
                if (!shelf.items.isEmpty()) {
                    feed.shelves.add(shelf);
                }
            }
        }
        feed.topMovies.addAll(parseItemArray(prov.optJSONArray("topMovies")));
        feed.topSeries.addAll(parseItemArray(prov.optJSONArray("topSeries")));

        if (slot == 0) {
            feed.networks.add(new HomeFeed.NetworkBadge("Latest", "/?cat=latest", 0xFFE50914));
            feed.networks.add(new HomeFeed.NetworkBadge("Movies", "/?type=movie", 0xFF38BDF8));
            feed.networks.add(new HomeFeed.NetworkBadge("Series", "/?type=series", 0xFFA855F7));
            feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/?tag=netflix", 0xFFD9232E));
            feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/?tag=prime-video", 0xFF00A8E1));
            feed.networks.add(new HomeFeed.NetworkBadge("JioHotstar", "/?tag=jiohotstar", 0xFF1D4ED8));
            feed.networks.add(new HomeFeed.NetworkBadge("Bollywood", "/?industry=bollywood", 0xFFF59E0B));
            feed.networks.add(new HomeFeed.NetworkBadge("Hollywood", "/?industry=hollywood", 0xFF22C55E));
        } else if (slot == 1) {
            feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/provider/netflix", 0xFFE50914));
            feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/provider/amazon-prime", 0xFF00A8E1));
            feed.networks.add(new HomeFeed.NetworkBadge("Jio Hotstar", "/provider/disney-hotstar", 0xFF1F80E0));
            feed.networks.add(new HomeFeed.NetworkBadge("Anime", "/genre/anime", 0xFFFF6B35));
            feed.networks.add(new HomeFeed.NetworkBadge("K-Drama", "/provider/k-drama", 0xFFE94B8B));
            feed.networks.add(new HomeFeed.NetworkBadge("Sony Liv", "/provider/sony-liv", 0xFF8B5CF6));
            feed.networks.add(new HomeFeed.NetworkBadge("MX Player", "/provider/mx-player", 0xFF2563EB));
            feed.networks.add(new HomeFeed.NetworkBadge("Zee 5", "/provider/zee-5", 0xFFA855F7));
        } else {
            feed.networks.add(new HomeFeed.NetworkBadge("Bollywood", "/bollywood-movies/", 0xFFE50914));
            feed.networks.add(new HomeFeed.NetworkBadge("Hollywood Hindi", "/hollywood-hindi-movies/", 0xFF38BDF8));
            feed.networks.add(new HomeFeed.NetworkBadge("South Hindi", "/south-hindi-dubbed/", 0xFFF59E0B));
            feed.networks.add(new HomeFeed.NetworkBadge("Web Series", "/web-series/", 0xFFA855F7));
            feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/netflix/", 0xFFD9232E));
            feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/amazon-prime-video/", 0xFF00A8E1));
            feed.networks.add(new HomeFeed.NetworkBadge("Disney+", "/disney-hotstar/", 0xFF1D4ED8));
            feed.networks.add(new HomeFeed.NetworkBadge("Animation", "/animation-movies/", 0xFF22C55E));
        }

        return (feed.heroSlides.isEmpty() && feed.shelves.isEmpty()) ? null : feed;
    }

    /** Returns [0]=HDPlay4u, [1]=MultiMovies, [2]=MovieNation starter feeds. */
    public static HomeFeed[] loadHomeFeeds(Context ctx) {
        HomeFeed[] feeds = new HomeFeed[3];
        JSONObject root = loadRoot(ctx);
        if (root == null) return feeds;
        feeds[0] = parseProviderFeed(root.optJSONObject("hdplay4u"), 0);
        feeds[1] = parseProviderFeed(root.optJSONObject("mm"), 1);
        feeds[2] = parseProviderFeed(root.optJSONObject("movienation"), 2);
        return feeds;
    }

    /** Returns starter merged Explore titles from all 3 sources. */
    private static volatile List<TitleItem> starter;

    public static List<TitleItem> loadExploreStarter(Context ctx) {
        List<TitleItem> saved=starter;
        if (saved!=null) return new ArrayList<>(saved);
        JSONObject root = loadRoot(ctx);
        if (root == null) return new ArrayList<TitleItem>();
        List<TitleItem> hdp = parseProviderCatalog(root.optJSONObject("hdplay4u"));
        List<TitleItem> mm = parseProviderCatalog(root.optJSONObject("mm"));
        List<TitleItem> mn = parseProviderCatalog(root.optJSONObject("movienation"));
        List<TitleItem> merged=SourceCatalog.merge(Arrays.asList(hdp, mm, mn));
        starter=merged;
        return new ArrayList<>(merged);
    }

    /** Returns starter Smart Suggestions for Search scope (0=All, 1=MM, 2=MN, 3=HDP). */
    public static List<TitleItem> loadSuggestions(Context ctx, int scope) {
        if (scope==0) {
            List<TitleItem> all=loadExploreStarter(ctx);
            return new ArrayList<>(all.subList(0,Math.min(36,all.size())));
        }
        JSONObject root = loadRoot(ctx);
        if (root == null) return new ArrayList<TitleItem>();
        List<TitleItem> mm = parseProviderCatalog(root.optJSONObject("mm"));
        List<TitleItem> mn = parseProviderCatalog(root.optJSONObject("movienation"));
        List<TitleItem> hdp = parseProviderCatalog(root.optJSONObject("hdplay4u"));
        List<TitleItem> picked;
        if (scope == 1) picked = mm;
        else if (scope == 2) picked = mn;
        else if (scope == 3) picked = hdp;
        else picked = SourceCatalog.merge(Arrays.asList(hdp, mm, mn));
        return picked.size() > 36 ? new ArrayList<TitleItem>(picked.subList(0, 36)) : picked;
    }

    /** Matches bundled starter catalog locally for instant results while network searches run. */
    public static List<TitleItem> searchStarter(Context ctx, String query, int scope) {
        if (query == null || query.trim().isEmpty()) return new ArrayList<TitleItem>();
        String[] tokens = query.trim().toLowerCase(Locale.US).split("\\s+");
        List<TitleItem> pool = loadExploreStarter(ctx);
        List<TitleItem> out = new ArrayList<TitleItem>();
        for (TitleItem it : pool) {
            if (scope == 1 && (it.isMovieNation() || it.isHdPlay4u())) continue;
            if (scope == 2 && !it.isMovieNation()) continue;
            if (scope == 3 && !it.isHdPlay4u()) continue;
            String hay = ((it.title != null ? it.title : "") + " " + (it.year != null ? it.year : "")
                    + " " + (it.quality != null ? it.quality : "")).toLowerCase(Locale.US);
            boolean ok = true;
            for (String tok : tokens) {
                if (!tok.isEmpty() && !hay.contains(tok)) {
                    ok = false;
                    break;
                }
            }
            if (ok) out.add(it);
        }
        return out;
    }

    private static List<TitleItem> parseProviderCatalog(JSONObject prov) {
        if (prov == null) return new ArrayList<TitleItem>();
        List<TitleItem> list = parseItemArray(prov.optJSONArray("catalog"));
        if (list.isEmpty()) {
            list = parseItemArray(prov.optJSONArray("hero"));
        }
        return list;
    }
}
