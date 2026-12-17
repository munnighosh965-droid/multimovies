package com.multimovies.app.net;

import com.multimovies.app.model.CastMember;
import com.multimovies.app.model.CatalogPage;
import com.multimovies.app.model.EpisodeItem;
import com.multimovies.app.model.HomeFeed;
import com.multimovies.app.model.SeasonInfo;
import com.multimovies.app.model.ServerSource;
import com.multimovies.app.model.TitleDetail;
import com.multimovies.app.model.TitleItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fast parallel scraper and ad-free stream resolver for HDPlay4u (https://hdplay4u.tv). */
public class HdPlay4uApi {

    public interface BaseUrlProvider {
        String getBaseUrl();
    }

    public static final String DEFAULT_BASE_URL = "https://hdplay4u.tv";
    private static final long HDPLAY4U_ID_OFFSET = 3_000_000_000L;
    private static final long HOME_CACHE_MS = 90 * 1000L;
    private static final long SEARCH_CACHE_MS = 120 * 1000L;
    private static final long DETAIL_HTML_CACHE_MS = 90 * 1000L;

    private static final Pattern P_CARD = Pattern.compile(
            "<article\\s+class=[\"']poster-card[\"']([^>]*)>([\\s\\S]*?)</article>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern P_RELATED_CARD = Pattern.compile(
            "<article\\s+class=[\"']related-card[\"'][^>]*>([\\s\\S]*?)</article>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern P_HREF = Pattern.compile("href=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_IMG_SRC = Pattern.compile("<img[^>]+src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_ATTR_TITLE = Pattern.compile("data-title=[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_ATTR_YEAR = Pattern.compile("data-year=[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_ATTR_QUALITY = Pattern.compile("data-quality=[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_POSTER_NAME = Pattern.compile("class=[\"'](?:poster|related)-name[\"'][^>]*>([\\s\\S]*?)</(?:span|p|div)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_POSTER_SUB = Pattern.compile("class=[\"'](?:poster|related)-sub[\"'][^>]*>([\\s\\S]*?)</(?:span|p|div)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_PAGE_NUM = Pattern.compile("[?&]page=(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_PA_PLAY = Pattern.compile("window\\.__PA_PLAY__\\s*=\\s*(\\{.*?\\});", Pattern.DOTALL);
    private static final Pattern P_PA_SERIES = Pattern.compile("window\\.__PA_SERIES__\\s*=\\s*(\\{.*?\\});", Pattern.DOTALL);
    private static final Pattern P_YEAR_FOUR = Pattern.compile("\\b(19\\d{2}|20\\d{2})\\b");

    private static final class CachedValue<T> {
        final T value;
        final long fetchedAtMs;

        CachedValue(T value, long fetchedAtMs) {
            this.value = value;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private final HttpClient http;
    private final BaseUrlProvider baseUrlProvider;
    private final ExecutorService netPool = Executors.newFixedThreadPool(4);
    private volatile HomeFeed cachedHomeFeed;
    private volatile String cachedHomeBase = "";
    private volatile long cachedHomeAtMs = 0L;
    private volatile List<TitleItem> cachedRecent = new ArrayList<TitleItem>();
    private volatile long cachedRecentAtMs = 0L;
    private final ConcurrentHashMap<String, CachedValue<List<TitleItem>>> searchCache =
            new ConcurrentHashMap<String, CachedValue<List<TitleItem>>>();
    private final ConcurrentHashMap<String, CachedValue<String>> detailHtmlCache =
            new ConcurrentHashMap<String, CachedValue<String>>();
    private final Map<String, TitleItem> knownCatalog = new LinkedHashMap<String, TitleItem>();

    public HdPlay4uApi(HttpClient http, BaseUrlProvider baseUrlProvider) {
        this.http = http;
        this.baseUrlProvider = baseUrlProvider;
    }

    public void invalidateCaches() {
        cachedHomeFeed = null;
        cachedHomeAtMs = 0L;
        cachedHomeBase = "";
        cachedRecent = new ArrayList<TitleItem>();
        cachedRecentAtMs = 0L;
        searchCache.clear();
        detailHtmlCache.clear();
        synchronized (knownCatalog) {
            knownCatalog.clear();
        }
    }

    public String getBaseUrl() {
        String raw = baseUrlProvider != null ? baseUrlProvider.getBaseUrl() : DEFAULT_BASE_URL;
        if (raw == null || raw.trim().isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = raw.trim();
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "https://" + trimmed;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return http.resolveCanonicalBase(trimmed, siteHeadersFor(trimmed));
    }

    private Map<String, String> siteHeadersFor(String base) {
        Map<String, String> h = new HashMap<String, String>();
        h.put("Origin", base);
        h.put("Referer", base + "/");
        return h;
    }

    public HomeFeed fetchHome() throws IOException {
        final String base = getBaseUrl();
        long now = System.currentTimeMillis();
        HomeFeed cached = cachedHomeFeed;
        if (cached != null && base.equals(cachedHomeBase) && (now - cachedHomeAtMs) < HOME_CACHE_MS) {
            return cached;
        }

        final Map<String, String> headers = siteHeadersFor(base);
        Future<List<TitleItem>> homeFut = fetchShelfAsync("/", base, headers);
        Future<List<TitleItem>> moviesFut = fetchShelfAsync("/?type=movie", base, headers);
        Future<List<TitleItem>> seriesFut = fetchShelfAsync("/?type=series", base, headers);
        Future<List<TitleItem>> bollyFut = fetchShelfAsync("/?industry=bollywood", base, headers);

        List<TitleItem> latest;
        try {
            latest = homeFut.get();
        } catch (Exception e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            throw new IOException(e.getMessage(), e);
        }

        cachedRecent = latest.size() > 24
                ? new ArrayList<TitleItem>(latest.subList(0, 24))
                : new ArrayList<TitleItem>(latest);
        cachedRecentAtMs = System.currentTimeMillis();

        HomeFeed feed = new HomeFeed();
        int heroLimit = Math.min(8, latest.size());
        for (int i = 0; i < heroLimit; i++) {
            TitleItem hero = copyTitle(latest.get(i));
            hero.label = "HDPLAY4U";
            hero.source = "hdplay4u";
            feed.heroSlides.add(hero);
        }

        feed.networks.add(new HomeFeed.NetworkBadge("Latest", "/?cat=latest", 0xFFE50914));
        feed.networks.add(new HomeFeed.NetworkBadge("Movies", "/?type=movie", 0xFF38BDF8));
        feed.networks.add(new HomeFeed.NetworkBadge("Series", "/?type=series", 0xFFA855F7));
        feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/?tag=netflix", 0xFFD9232E));
        feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/?tag=prime-video", 0xFF00A8E1));
        feed.networks.add(new HomeFeed.NetworkBadge("JioHotstar", "/?tag=jiohotstar", 0xFF1D4ED8));
        feed.networks.add(new HomeFeed.NetworkBadge("Bollywood", "/?industry=bollywood", 0xFFF59E0B));
        feed.networks.add(new HomeFeed.NetworkBadge("Hollywood", "/?industry=hollywood", 0xFF22C55E));

        if (!latest.isEmpty()) {
            HomeFeed.Shelf sLatest = new HomeFeed.Shelf("NEW ON HDPLAY4U", "Latest Releases", "/");
            for (int i = 0; i < Math.min(20, latest.size()); i++) {
                sLatest.items.add(latest.get(i));
            }
            feed.shelves.add(sLatest);
        }

        appendShelfFuture(feed, "HD MOVIES", "Movies", "/?type=movie", moviesFut);
        appendShelfFuture(feed, "BINGE SERIES", "Web Series", "/?type=series", seriesFut);
        appendShelfFuture(feed, "BOLLYWOOD", "Bollywood Releases", "/?industry=bollywood", bollyFut);

        cachedHomeFeed = feed;
        cachedHomeBase = base;
        cachedHomeAtMs = System.currentTimeMillis();
        return feed;
    }

    private Future<List<TitleItem>> fetchShelfAsync(final String path, final String base,
                                                    final Map<String, String> headers) {
        return netPool.submit(new Callable<List<TitleItem>>() {
            @Override
            public List<TitleItem> call() throws Exception {
                String html = http.getExternal(buildPageUrl(base, path, 1), headers);
                List<TitleItem> items = parseCards(html, base);
                rememberCatalog(items);
                return items;
            }
        });
    }

    private void appendShelfFuture(HomeFeed feed, String kicker, String title, String path,
                                   Future<List<TitleItem>> fut) {
        try {
            List<TitleItem> items = fut.get();
            if (items != null && !items.isEmpty()) {
                HomeFeed.Shelf shelf = new HomeFeed.Shelf(kicker, title, path);
                for (int i = 0; i < Math.min(18, items.size()); i++) {
                    shelf.items.add(items.get(i));
                }
                feed.shelves.add(shelf);
            }
        } catch (Exception ignored) {
        }
    }

    public CatalogPage fetchCatalog(String path, int page) throws IOException {
        return fetchCatalog(path, page, false);
    }

    public CatalogPage fetchAdultMovies(int page, String query) throws IOException {
        String term = query.trim().toLowerCase(Locale.ROOT);
        CatalogPage result = new CatalogPage();
        // Bound each search pass even when ratings are sparse or the query is rare.
        for (int i = 0; i < 3; i++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
            CatalogPage batch = fetchCatalog("/?type=movie", page + i, true);
            for (TitleItem item : batch.items) {
                if ((item.title + " " + item.year).toLowerCase(Locale.ROOT).contains(term)) {
                    result.items.add(item);
                }
            }
            result.currentPage = batch.currentPage;
            result.totalPages = batch.totalPages;
            result.hasNext = batch.hasNext;
            if (!result.hasNext || !result.items.isEmpty()) break;
        }
        return result;
    }

    private CatalogPage fetchCatalog(String path, int page, boolean adultOnly) throws IOException {
        String base = getBaseUrl();
        int safePage = Math.max(1, page);
        String url = buildPageUrl(base, path, safePage);
        String html = http.getExternal(url, siteHeadersFor(base));

        CatalogPage out = new CatalogPage();
        out.currentPage = safePage;
        out.items.addAll(parseCards(html, base, adultOnly));
        rememberCatalog(out.items);

        int maxPage = safePage;
        Matcher pm = P_PAGE_NUM.matcher(html.replace("&amp;", "&"));
        while (pm.find()) {
            try {
                int n = Integer.parseInt(pm.group(1));
                if (n > maxPage) {
                    maxPage = n;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        boolean hasNext = html.contains("rel=\"next\"") || html.contains("page=" + (safePage + 1) + "\"");
        out.totalPages = Math.max(safePage, maxPage);
        out.hasNext = (adultOnly || !out.items.isEmpty()) && (safePage < out.totalPages || hasNext);
        return out;
    }

    public List<TitleItem> fetchRecentSuggestions() throws IOException {
        long now = System.currentTimeMillis();
        List<TitleItem> recent = cachedRecent;
        if (recent != null && !recent.isEmpty() && (now - cachedRecentAtMs) < HOME_CACHE_MS) {
            return new ArrayList<TitleItem>(recent);
        }
        String base = getBaseUrl();
        String html = http.getExternal(base + "/", siteHeadersFor(base));
        List<TitleItem> list = parseCards(html, base);
        rememberCatalog(list);
        List<TitleItem> trimmed = list.size() > 24
                ? new ArrayList<TitleItem>(list.subList(0, 24))
                : new ArrayList<TitleItem>(list);
        cachedRecent = trimmed;
        cachedRecentAtMs = System.currentTimeMillis();
        return new ArrayList<TitleItem>(trimmed);
    }

    public List<TitleItem> searchCachedCatalog(String query) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        if (query == null || query.trim().isEmpty()) {
            return out;
        }
        String[] tokens = query.trim().toLowerCase(Locale.US).split("\\s+");
        synchronized (knownCatalog) {
            for (TitleItem item : knownCatalog.values()) {
                String hay = (item.title + " " + item.year + " " + item.quality).toLowerCase(Locale.US);
                boolean ok = true;
                for (String t : tokens) {
                    if (!t.isEmpty() && !hay.contains(t)) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    out.add(copyTitle(item));
                }
            }
        }
        return out;
    }

    public List<TitleItem> search(String query) throws IOException {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) {
            return new ArrayList<TitleItem>();
        }
        String key = q.toLowerCase(Locale.US);
        CachedValue<List<TitleItem>> cached = searchCache.get(key);
        if (cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < SEARCH_CACHE_MS) {
            return new ArrayList<TitleItem>(cached.value);
        }

        String base = getBaseUrl();
        String encoded = URLEncoder.encode(q, "UTF-8");
        String html = http.getExternal(base + "/?q=" + encoded, siteHeadersFor(base));
        List<TitleItem> items = parseCards(html, base);
        if (items.isEmpty()) {
            items = searchCachedCatalog(q);
        }
        rememberCatalog(items);
        if (searchCache.size() > 32) {
            searchCache.clear();
        }
        searchCache.put(key, new CachedValue<List<TitleItem>>(
                new ArrayList<TitleItem>(items), System.currentTimeMillis()));
        return items;
    }

    public TitleItem discoverSurprise() throws IOException {
        List<TitleItem> pool = cachedRecent;
        if (pool == null || pool.isEmpty()) {
            int page = 1 + new Random().nextInt(3);
            pool = fetchCatalog("/", page).items;
        }
        if (pool.isEmpty()) {
            return null;
        }
        return pool.get(new Random().nextInt(pool.size()));
    }

    public TitleDetail fetchDetail(String pathOrUrl, int seasonOverride) throws IOException {
        String base = getBaseUrl();
        String cleanPath = stripEmbedParam(toRelPath(pathOrUrl));
        String targetUrl = base + cleanPath;

        long now = System.currentTimeMillis();
        String html = null;
        CachedValue<String> cachedHtml = detailHtmlCache.get(targetUrl);
        if (cachedHtml != null && (now - cachedHtml.fetchedAtMs) < DETAIL_HTML_CACHE_MS) {
            html = cachedHtml.value;
        } else {
            html = http.getExternal(targetUrl, siteHeadersFor(base));
            if (detailHtmlCache.size() > 24) {
                detailHtmlCache.clear();
            }
            detailHtmlCache.put(targetUrl, new CachedValue<String>(html, now));
        }

        TitleDetail detail = new TitleDetail();
        TitleItem item = new TitleItem();
        item.source = "hdplay4u";
        item.url = cleanPath;
        item.titleId = idFromPath(cleanPath);
        item.type = cleanPath.startsWith("/series/") ? "tv" : "movie";
        detail.item = item;

        Matcher playM = P_PA_PLAY.matcher(html);
        JSONObject playObj = null;
        if (playM.find()) {
            try {
                playObj = new JSONObject(playM.group(1));
            } catch (Exception ignored) {
            }
        }

        Matcher serM = P_PA_SERIES.matcher(html);
        JSONObject seriesObj = null;
        if (serM.find()) {
            try {
                seriesObj = new JSONObject(serM.group(1));
            } catch (Exception ignored) {
            }
        }

        if (playObj != null) {
            JSONObject itemJson = playObj.optJSONObject("item");
            JSONObject movieJson = playObj.optJSONObject("movie");
            JSONObject meta = itemJson != null ? itemJson : movieJson;
            if (meta != null) {
                String showTitle = optText(meta, "show_title");
                String mTitle = optText(meta, "title");
                item.title = !showTitle.isEmpty() ? showTitle : (!mTitle.isEmpty() ? mTitle : "Untitled");
                detail.overview = optText(meta, "overview");
                item.overview = detail.overview;
                String posterRaw = optText(meta, "poster");
                if (posterRaw.isEmpty()) posterRaw = optText(meta, "poster_thumb");
                item.poster = upgradeTmdbPoster(posterRaw, "w500");
                String coverRaw = optText(meta, "cover");
                if (coverRaw.isEmpty()) coverRaw = optText(meta, "landscape");
                if (coverRaw.isEmpty()) coverRaw = optText(meta, "thumbnail");
                item.backdrop = upgradeTmdbPoster(!coverRaw.isEmpty() ? coverRaw : item.poster, "w1280");
                if (item.poster.isEmpty()) {
                    item.poster = item.backdrop;
                }

                String relDate = optText(meta, "release_date");
                Matcher ym = P_YEAR_FOUR.matcher(relDate);
                if (ym.find()) {
                    item.year = ym.group(1);
                }
                int mins = meta.optInt("runtime_minutes", 0);
                if (mins > 0) {
                    detail.runtime = mins >= 60 ? ((mins / 60) + "h " + (mins % 60) + "m") : (mins + "m");
                }
                double vote = meta.optDouble("vote_average", 0);
                if (vote > 0) {
                    item.rating = String.format(Locale.US, "%.1f", vote);
                }
                detail.cert = optText(meta, "age_rating");
                String tKey = optText(meta, "trailer_key");
                if (!tKey.isEmpty()) {
                    detail.trailerUrl = "https://www.youtube.com/watch?v=" + tKey;
                }

                JSONArray cats = meta.optJSONArray("categories");
                if (cats != null && cats.length() > 0) {
                    StringBuilder gsb = new StringBuilder();
                    for (int i = 0; i < cats.length(); i++) {
                        String g = cats.optString(i, "").trim();
                        if (!g.isEmpty()) {
                            if (gsb.length() > 0) gsb.append(", ");
                            gsb.append(g);
                        }
                    }
                    detail.genres = gsb.toString();
                }

                JSONArray castArr = meta.optJSONArray("cast");
                if (castArr != null) {
                    for (int i = 0; i < Math.min(12, castArr.length()); i++) {
                        JSONObject c = castArr.optJSONObject(i);
                        if (c == null) continue;
                        String name = c.optString("name", "");
                        if (!name.isEmpty()) {
                            detail.cast.add(new CastMember(
                                    name,
                                    c.optString("character", ""),
                                    upgradeTmdbPoster(c.optString("profile", ""), "w185"),
                                    ""));
                        }
                    }
                }
            }

            if (!item.isSeries()) {
                JSONArray streams = playObj.optJSONArray("streams");
                String watchUrl = playObj.optString("watch_url", cleanPath);
                if (streams != null && streams.length() > 0) {
                    for (int i = 0; i < streams.length(); i++) {
                        JSONObject st = streams.optJSONObject(i);
                        if (st == null) continue;
                        long sid = st.optLong("id", 0);
                        String lbl = st.optString("label", st.optString("print_name", ""));
                        String langs = joinLanguages(st.optJSONArray("languages"));
                        String qual = highestQuality(st.optJSONArray("qualities"));
                        if (item.quality.isEmpty() && !qual.isEmpty()) {
                            item.quality = qual;
                        }
                        ServerSource srv = new ServerSource();
                        srv.id = "hdp_" + (sid > 0 ? sid : (i + 1));
                        String baseName = !lbl.isEmpty() ? lbl : ("HDPlay4u" + (streams.length() > 1 ? (" #" + (i + 1)) : " HD"));
                        srv.name = !langs.isEmpty() ? (baseName + " (" + langs + ")") : baseName;
                        srv.type = "iframe";
                        srv.url = buildEmbedUrl(base, watchUrl, streams.length() > 1 ? sid : 0L);
                        srv.quality = !qual.isEmpty() ? qual : "HD";
                        detail.servers.add(srv);
                    }
                }
                if (detail.servers.isEmpty()) {
                    ServerSource fallback = new ServerSource();
                    fallback.id = "hdp_main";
                    fallback.name = "HDPlay4u Direct";
                    fallback.type = "iframe";
                    fallback.url = buildEmbedUrl(base, watchUrl, 0L);
                    fallback.quality = "HD";
                    detail.servers.add(fallback);
                }
            }
        }

        if (seriesObj != null) {
            item.type = "tv";
            String sTitle = seriesObj.optString("title", "");
            if (!sTitle.isEmpty()) {
                item.title = sTitle;
            }
            if (detail.overview == null || detail.overview.isEmpty()) {
                detail.overview = optText(seriesObj, "overview");
                item.overview = detail.overview;
            }
            String sPoster = upgradeTmdbPoster(seriesObj.optString("poster", ""), "w500");
            String sBack = upgradeTmdbPoster(seriesObj.optString("backdrop", ""), "w1280");
            if (!sPoster.isEmpty() && item.poster.isEmpty()) item.poster = sPoster;
            if (!sBack.isEmpty() && item.backdrop.isEmpty()) item.backdrop = sBack;

            // The provider's "root" is the shared /series prefix. Keep the title ID
            // from the watch URL when switching episodes or seasons.
            String watchPath = playObj == null ? cleanPath : playObj.optString("watch_url", cleanPath);
            String rootPath = toRelPath(watchPath).split("[?#]", 2)[0]
                    .replaceFirst("/s-[0-9]+/ep-[0-9]+/?$", "");
            int curSeason = seasonOverride > 0 ? seasonOverride : seriesObj.optInt("season", 1);
            int curEp = seriesObj.optInt("episode", 1);

            JSONObject seasonsObj = seriesObj.optJSONObject("seasons");
            if (seasonsObj != null) {
                TreeMap<Integer, JSONObject> sortedSeasons = new TreeMap<Integer, JSONObject>();
                Iterator<String> keys = seasonsObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    try {
                        int sn = Integer.parseInt(k.trim());
                        JSONObject sobj = seasonsObj.optJSONObject(k);
                        if (sobj != null) {
                            sortedSeasons.put(sn, sobj);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }

                for (Map.Entry<Integer, JSONObject> entry : sortedSeasons.entrySet()) {
                    int sn = entry.getKey();
                    String sName = entry.getValue().optString("name", "Season " + sn);
                    detail.seasons.add(new SeasonInfo(sn, sName.isEmpty() ? ("Season " + sn) : sName));
                }

                JSONObject activeSeasonObj = sortedSeasons.get(curSeason);
                if (activeSeasonObj == null && !sortedSeasons.isEmpty()) {
                    curSeason = sortedSeasons.firstKey();
                    activeSeasonObj = sortedSeasons.get(curSeason);
                }
                detail.currentSeason = curSeason;
                detail.currentEpisode = curEp;

                if (activeSeasonObj != null) {
                    String sYear = activeSeasonObj.optString("year", "");
                    if (!sYear.isEmpty() && item.year.isEmpty()) {
                        item.year = sYear;
                    }
                    JSONObject epsObj = activeSeasonObj.optJSONObject("episodes");
                    if (epsObj != null) {
                        TreeMap<Integer, JSONObject> sortedEps = new TreeMap<Integer, JSONObject>();
                        Iterator<String> eKeys = epsObj.keys();
                        while (eKeys.hasNext()) {
                            String ek = eKeys.next();
                            try {
                                int en = Integer.parseInt(ek.trim());
                                JSONObject eo = epsObj.optJSONObject(ek);
                                if (eo != null) {
                                    sortedEps.put(en, eo);
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }

                        for (Map.Entry<Integer, JSONObject> eEntry : sortedEps.entrySet()) {
                            int epNum = eEntry.getKey();
                            JSONObject eo = eEntry.getValue();
                            EpisodeItem ep = new EpisodeItem();
                            ep.season = curSeason;
                            ep.episode = epNum;
                            ep.name = eo.optString("title", "Episode " + epNum);
                            ep.overview = eo.optString("overview", "");
                            ep.stillUrl = upgradeTmdbPoster(eo.optString("still", item.backdrop), "w500");
                            int rt = eo.optInt("runtime", 0);
                            ep.runtime = rt > 0 ? (rt + "m") : "";
                            ep.url = buildEpisodeEmbedUrl(base, rootPath, curSeason, epNum);

                            ServerSource epSrv = new ServerSource();
                            epSrv.id = "hdp_s" + curSeason + "_e" + epNum;
                            String langs = joinLanguages(eo.optJSONArray("languages"));
                            epSrv.name = !langs.isEmpty() ? ("HDPlay4u (" + langs + ")") : "HDPlay4u HD";
                            epSrv.type = "iframe";
                            epSrv.url = ep.url;
                            String qual = highestQuality(eo.optJSONArray("qualities"));
                            epSrv.quality = !qual.isEmpty() ? qual : "HD";
                            ep.episodeServers.add(epSrv);
                            detail.episodes.add(ep);
                        }
                    }
                }
            }

            if (detail.servers.isEmpty() && !detail.episodes.isEmpty()) {
                EpisodeItem firstTarget = detail.episodes.get(0);
                for (EpisodeItem ep : detail.episodes) {
                    if (ep.episode == curEp) {
                        firstTarget = ep;
                        break;
                    }
                }
                detail.servers.addAll(firstTarget.episodeServers);
            }
        }

        // Parse Related cards
        Matcher rm = P_RELATED_CARD.matcher(html);
        while (rm.find() && detail.related.size() < 12) {
            String block = rm.group(1);
            Matcher hm = P_HREF.matcher(block);
            if (!hm.find()) continue;
            String href = hm.group(1).trim();
            String rel = toRelPath(href);
            if (rel.equals(cleanPath)) continue;

            Matcher nm = P_POSTER_NAME.matcher(block);
            String title = nm.find() ? decodeEntities(stripTags(nm.group(1))) : "";
            if (title.isEmpty()) continue;

            TitleItem rec = new TitleItem();
            rec.source = "hdplay4u";
            rec.url = rel;
            rec.titleId = idFromPath(rel);
            rec.title = title;
            rec.type = rel.startsWith("/series/") ? "tv" : "movie";
            Matcher im = P_IMG_SRC.matcher(block);
            if (im.find()) {
                rec.poster = upgradeTmdbPoster(im.group(1), "w342");
                rec.backdrop = rec.poster;
            }
            detail.related.add(rec);
        }

        return detail;
    }

    private List<TitleItem> parseCards(String html, String base) {
        return parseCards(html, base, false);
    }

    private List<TitleItem> parseCards(String html, String base, boolean adultOnly) {
        List<TitleItem> items = new ArrayList<TitleItem>();
        if (html == null || html.isEmpty()) {
            return items;
        }
        Map<String, Boolean> seen = new HashMap<String, Boolean>();
        Matcher m = P_CARD.matcher(html);
        while (m.find()) {
            String attrs = m.group(1);
            String inner = m.group(2);

            Matcher hm = P_HREF.matcher(inner);
            if (!hm.find()) continue;
            String rawHref = hm.group(1).trim();
            String relPath = toRelPath(rawHref);
            if (relPath.isEmpty() || seen.containsKey(relPath)) continue;
            if (!relPath.startsWith("/watch/") && !relPath.startsWith("/series/")) continue;
            if (adultOnly && (!relPath.startsWith("/watch/") || !inner.contains("badge-age--adult"))) continue;
            seen.put(relPath, true);

            String title = "";
            Matcher dtm = P_ATTR_TITLE.matcher(attrs);
            if (dtm.find()) {
                title = decodeEntities(dtm.group(1));
            }
            if (title.isEmpty()) {
                Matcher nm = P_POSTER_NAME.matcher(inner);
                if (nm.find()) {
                    title = decodeEntities(stripTags(nm.group(1)));
                }
            }
            if (title.isEmpty()) continue;

            TitleItem item = new TitleItem();
            item.source = "hdplay4u";
            item.url = relPath;
            item.titleId = idFromPath(relPath);
            item.title = title;
            item.type = relPath.startsWith("/series/") ? "tv" : "movie";

            Matcher ym = P_ATTR_YEAR.matcher(attrs);
            if (ym.find()) {
                item.year = ym.group(1).trim();
            }
            if (item.year.isEmpty()) {
                Matcher sm = P_POSTER_SUB.matcher(inner);
                if (sm.find()) {
                    Matcher y2 = P_YEAR_FOUR.matcher(stripTags(sm.group(1)));
                    if (y2.find()) item.year = y2.group(1);
                }
            }

            Matcher qm = P_ATTR_QUALITY.matcher(attrs);
            if (qm.find()) {
                item.quality = qm.group(1).trim();
            }

            Matcher im = P_IMG_SRC.matcher(inner);
            if (im.find()) {
                item.poster = upgradeTmdbPoster(resolveAssetUrl(base, im.group(1)), "w500");
                item.backdrop = item.poster;
            }
            items.add(item);
        }
        return items;
    }

    private void rememberCatalog(List<TitleItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        synchronized (knownCatalog) {
            for (TitleItem item : items) {
                if (item != null && item.url != null && !item.url.isEmpty()) {
                    knownCatalog.put(item.url, item);
                    if (knownCatalog.size() > 260) {
                        String firstKey = knownCatalog.keySet().iterator().next();
                        knownCatalog.remove(firstKey);
                    }
                }
            }
        }
    }

    private static long idFromPath(String relPath) {
        return HDPLAY4U_ID_OFFSET + Math.abs((long) (relPath != null ? relPath.hashCode() : 0));
    }

    private static String buildPageUrl(String base, String path, int page) {
        String p = (path == null || path.trim().isEmpty()) ? "/" : path.trim();
        if (p.startsWith("http://") || p.startsWith("https://")) {
            if (page <= 1) return p;
            return p + (p.contains("?") ? "&" : "?") + "page=" + page;
        }
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        if (page <= 1) {
            return base + p;
        }
        return base + p + (p.contains("?") ? "&" : "?") + "page=" + page;
    }

    private static String buildEmbedUrl(String base, String watchPath, long streamId) {
        String rel = stripEmbedParam(toRelPath(watchPath));
        String url = base + rel + "?embed=1";
        if (streamId > 0) {
            url = url + "&stream=" + streamId;
        }
        return url;
    }

    private static String buildEpisodeEmbedUrl(String base, String rootPath, int season, int ep) {
        String root = toRelPath(rootPath);
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        return base + root + String.format(Locale.US, "/s-%02d/ep-%02d?embed=1", season, ep);
    }

    private static String stripEmbedParam(String url) {
        if (url == null) return "/";
        return url.replaceAll("([?&])embed=1(&|$)", "$1").replaceAll("[?&]$", "");
    }

    private static String toRelPath(String raw) {
        if (raw == null || raw.isEmpty()) return "/";
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            int scheme = raw.indexOf("://");
            int slash = raw.indexOf('/', scheme + 3);
            return slash != -1 ? raw.substring(slash) : "/";
        }
        return raw.startsWith("/") ? raw : "/" + raw;
    }

    private static String resolveAssetUrl(String base, String src) {
        if (src == null) return "";
        String s = src.trim();
        if (s.isEmpty() || s.startsWith("data:")) return "";
        if (s.startsWith("http://") || s.startsWith("https://")) return s;
        if (s.startsWith("//")) return "https:" + s;
        return base + (s.startsWith("/") ? s : "/" + s);
    }

    private static String upgradeTmdbPoster(String url, String targetSize) {
        if (url == null || url.isEmpty()) return "";
        if (url.contains("image.tmdb.org/t/p/w185/") || url.contains("image.tmdb.org/t/p/w342/")) {
            return url.replace("/t/p/w185/", "/t/p/" + targetSize + "/")
                    .replace("/t/p/w342/", "/t/p/" + targetSize + "/");
        }
        if ("w500".equals(targetSize) && url.contains("image.tmdb.org/t/p/original/")) {
            return url.replace("/t/p/original/", "/t/p/w500/");
        }
        return url;
    }

    private static String joinLanguages(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(3, arr.length()); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            String code = obj.optString("code", obj.optString("name", "")).toUpperCase(Locale.US);
            if (!code.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(code);
            }
        }
        return sb.toString();
    }

    private static String highestQuality(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        String best = "";
        int bestH = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            int h = obj.optInt("height", 0);
            String lbl = obj.optString("label", obj.optString("slug", ""));
            if (h >= bestH && !lbl.isEmpty()) {
                bestH = h;
                best = lbl;
            }
        }
        return best;
    }

    private static TitleItem copyTitle(TitleItem src) {
        TitleItem copy = new TitleItem();
        copy.titleId = src.titleId;
        copy.title = src.title;
        copy.slug = src.slug;
        copy.url = src.url;
        copy.type = src.type;
        copy.year = src.year;
        copy.rating = src.rating;
        copy.quality = src.quality;
        copy.poster = src.poster;
        copy.backdrop = src.backdrop;
        copy.overview = src.overview;
        copy.label = src.label;
        copy.source = src.source;
        return copy;
    }

    private static String optText(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) return "";
        String v = obj.optString(key, "");
        return "null".equals(v) ? "" : v;
    }

    private static String stripTags(String html) {
        if (html == null) return "";
        return html.replaceAll("<[^>]+>", " ").replaceAll("[ \\t\\r\\n]+", " ").trim();
    }

    private static String decodeEntities(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#039;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
