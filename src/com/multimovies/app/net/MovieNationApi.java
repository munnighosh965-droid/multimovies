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

/** Scraper & direct stream resolver for MovieNation (https://movienation.bond). */
public class MovieNationApi {

    public interface BaseUrlProvider {
        String getBaseUrl();
    }

    public interface MirrorListener {
        void onMirrorResolved(String configuredBase, String canonicalBase);
    }

    public static final String DEFAULT_BASE_URL = "https://movienation.bond";
    private static final String DEFAULT_BOLLYDRIVE = "https://bollydrive.bond";
    private static final String DEFAULT_IMDB_PLAY = "https://salov447hev.com/play/";
    private static final long MOVIENATION_ID_OFFSET = 2_000_000_000L;
    private static final long HEALTH_CACHE_MS = 10 * 60 * 1000L;
    private static final long HOME_CACHE_MS = 90 * 1000L;
    private static final long SEARCH_CACHE_MS = 120 * 1000L;
    private static final long HUB_CACHE_MS = 120 * 1000L;
    private static final long CHECK_CACHE_MS = 5 * 60 * 1000L;

    private static final Pattern P_CARD = Pattern.compile(
            "<a([^>]*class=[\"'][^\"']*wp-dle-generated-card[^\"']*[\"'][^>]*)>([\\s\\S]*?)</a>",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern P_HREF = Pattern.compile("href=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_DATA_TITLE = Pattern.compile("data-title=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_POSTER_TITLE = Pattern.compile("<p[^>]*class=[\"'][^\"']*poster-title[^\"']*[\"'][^>]*>([\\s\\S]*?)</p>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_IMG_SRC = Pattern.compile("<img[^>]+(?:data-src|src)=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_POST_ID = Pattern.compile("/(\\d+)-");
    private static final Pattern P_YEAR = Pattern.compile("\\((19\\d{2}|20\\d{2})\\)");
    private static final Pattern P_SEASON_NUM = Pattern.compile("(?:Season|S)[\\s\\-_]*0*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_H1 = Pattern.compile("<h1[^>]*>([\\s\\S]*?)</h1>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_OG_IMAGE = Pattern.compile("<meta[^>]+(?:property|name)=[\"'](?:og:image|twitter:image)[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_IMDB_VAR = Pattern.compile("DLE_IMDB_ID\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern P_POST_CAT = Pattern.compile("<div[^>]*class=[\"'][^\"']*post-categories[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_LINK_TAG = Pattern.compile("<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_PAGE_NUMBERS = Pattern.compile("<div[^>]*class=[\"'][^\"']*page-numbers[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_PAGE_A_NUM = Pattern.compile(">(\\d+)</a>");
    private static final Pattern P_FILE_ID = Pattern.compile("/files?/([A-Za-z0-9]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_EPISODE_HUB = Pattern.compile("/episodes/([A-Za-z0-9]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_EP_NUM = Pattern.compile("(?:Episode|Ep\\.?)[\\s\\-_]*0*(\\d+)|S\\d+E0*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_IMDB_RATING = Pattern.compile("IMDb\\s*Rating\\s*:\\s*([0-9.]+)\\s*/\\s*10", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_GENRE_LINE = Pattern.compile("Genre\\s*:\\s*([^\\n<]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_CAST_LINE = Pattern.compile("Star\\s*Cast\\s*:\\s*([^\\n<]+)", Pattern.CASE_INSENSITIVE);

    private static final class StreamConfig {
        boolean imdbEnabled = true;
        boolean r2Enabled = true;
        boolean photosEnabled = false;
        boolean r2DleUpload = true;
        String imdbCheckUrl = DEFAULT_IMDB_PLAY;
        String imdbPlayUrl = DEFAULT_IMDB_PLAY;
        String r2PlayUrl = DEFAULT_BOLLYDRIVE + "/embed/r2-play.php";
        String r2ApiUrl = DEFAULT_BOLLYDRIVE + "/r2-stream-api.php";
        String photosPlayUrl = DEFAULT_BOLLYDRIVE + "/embed/photos-play.php";
        String photosApiUrl = DEFAULT_BOLLYDRIVE + "/photos-stream-api.php";
        long fetchedAtMs = 0L;
    }

    private static final class CachedSearch {
        final List<TitleItem> items;
        final long fetchedAtMs;

        CachedSearch(List<TitleItem> items, long fetchedAtMs) {
            this.items = items;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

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
    private volatile MirrorListener mirrorListener;
    private volatile StreamConfig cachedConfig;
    private volatile HomeFeed cachedHomeFeed;
    private volatile String cachedHomeBase = "";
    private volatile long cachedHomeAtMs = 0L;
    private volatile List<TitleItem> cachedRecent = new ArrayList<TitleItem>();
    private volatile long cachedRecentAtMs = 0L;
    private final ConcurrentHashMap<String, CachedSearch> searchCache = new ConcurrentHashMap<String, CachedSearch>();
    private final ConcurrentHashMap<String, CachedValue<Boolean>> imdbPlayableCache = new ConcurrentHashMap<String, CachedValue<Boolean>>();
    private final ConcurrentHashMap<String, CachedValue<Boolean>> r2ReadyCache = new ConcurrentHashMap<String, CachedValue<Boolean>>();
    private final ConcurrentHashMap<String, CachedValue<String>> hubHtmlCache = new ConcurrentHashMap<String, CachedValue<String>>();
    private final Map<String, TitleItem> knownCatalog = new LinkedHashMap<String, TitleItem>();

    public MovieNationApi(HttpClient http, BaseUrlProvider baseUrlProvider) {
        this.http = http;
        this.baseUrlProvider = baseUrlProvider;
    }

    public void setMirrorListener(MirrorListener listener) {
        this.mirrorListener = listener;
    }

    /** Pre-resolves redirect mirror and warms stream config asynchronously so UI taps stay fast. */
    public void warmupAsync() {
        netPool.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    getBaseUrl();
                    getStreamConfig();
                } catch (Exception ignored) {
                }
            }
        });
    }

    public void invalidateCaches() {
        cachedHomeFeed = null;
        cachedHomeAtMs = 0L;
        cachedHomeBase = "";
        cachedRecent = new ArrayList<TitleItem>();
        cachedRecentAtMs = 0L;
        searchCache.clear();
        synchronized (knownCatalog) {
            knownCatalog.clear();
        }
    }

    public String getConfiguredBaseUrl() {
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
        return trimmed;
    }

    public String getBaseUrl() {
        String configured = getConfiguredBaseUrl();
        String resolved = http.resolveCanonicalBase(configured, siteHeadersFor(configured));
        if (resolved == null || resolved.isEmpty()) {
            return configured;
        }
        MirrorListener listener = mirrorListener;
        if (listener != null && !resolved.equals(configured)) {
            listener.onMirrorResolved(configured, resolved);
        }
        return resolved;
    }

    private Map<String, String> siteHeaders() {
        return siteHeadersFor(getBaseUrl());
    }

    private Map<String, String> siteHeadersFor(String base) {
        Map<String, String> h = new HashMap<String, String>();
        h.put("Origin", base);
        h.put("Referer", base + "/");
        return h;
    }

    private StreamConfig getStreamConfig() {
        StreamConfig cfg = cachedConfig;
        long now = System.currentTimeMillis();
        if (cfg != null && (now - cfg.fetchedAtMs) < HEALTH_CACHE_MS) {
            return cfg;
        }
        StreamConfig fresh = new StreamConfig();
        try {
            String url = DEFAULT_BOLLYDRIVE + "/photos-stream-api.php?action=health&_t=" + now;
            JSONObject h = http.getJsonExternal(url, siteHeaders());
            fresh.imdbEnabled = h.optInt("imdb_enabled", 1) != 0;
            fresh.r2Enabled = h.optInt("r2_enabled", 1) != 0;
            fresh.photosEnabled = h.optInt("photos_enabled", h.optInt("enabled", 0)) != 0;
            fresh.r2DleUpload = h.optInt("r2_dle_upload", 1) != 0;

            String bdBase = normalizeBase(h.optString("site_base_url", DEFAULT_BOLLYDRIVE), DEFAULT_BOLLYDRIVE);
            String imdbCheck = normPlayBase(h.optString("imdb_check_url", DEFAULT_IMDB_PLAY), DEFAULT_IMDB_PLAY);
            String imdbPlay = normPlayBase(h.optString("imdb_play_url", DEFAULT_IMDB_PLAY), DEFAULT_IMDB_PLAY);
            fresh.imdbCheckUrl = imdbCheck;
            fresh.imdbPlayUrl = imdbPlay;
            fresh.r2PlayUrl = h.optString("r2_play", bdBase + "/embed/r2-play.php");
            if (fresh.r2PlayUrl.isEmpty()) {
                fresh.r2PlayUrl = bdBase + "/embed/r2-play.php";
            }
            fresh.r2ApiUrl = bdBase + "/r2-stream-api.php";
            fresh.photosPlayUrl = bdBase + "/embed/photos-play.php";
            fresh.photosApiUrl = bdBase + "/photos-stream-api.php";
        } catch (Exception ignored) {
        }
        fresh.fetchedAtMs = now;
        cachedConfig = fresh;
        return fresh;
    }

    public HomeFeed fetchHome() throws IOException {
        final String base = getBaseUrl();
        long now = System.currentTimeMillis();
        HomeFeed cached = cachedHomeFeed;
        if (cached != null && base.equals(cachedHomeBase) && (now - cachedHomeAtMs) < HOME_CACHE_MS) {
            return cached;
        }

        final Map<String, String> headers = siteHeadersFor(base);
        Future<List<TitleItem>> homeFut = netPool.submit(new Callable<List<TitleItem>>() {
            @Override
            public List<TitleItem> call() throws Exception {
                String homeHtml = http.getExternal(base + "/", headers);
                return parseCards(homeHtml, base);
            }
        });
        Future<List<TitleItem>> hollywoodFut = fetchShelfAsync("/hollywood-hindi-movies/", base, headers);
        Future<List<TitleItem>> seriesFut = fetchShelfAsync("/web-series/", base, headers);
        Future<List<TitleItem>> bollywoodFut = fetchShelfAsync("/bollywood-movies/", base, headers);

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

        rememberCatalog(latest);
        cachedRecent = latest.size() > 24
                ? new ArrayList<TitleItem>(latest.subList(0, 24))
                : new ArrayList<TitleItem>(latest);
        cachedRecentAtMs = System.currentTimeMillis();

        HomeFeed feed = new HomeFeed();
        int heroLimit = Math.min(8, latest.size());
        for (int i = 0; i < heroLimit; i++) {
            TitleItem hero = copyTitle(latest.get(i));
            hero.label = "MOVIENATION";
            hero.source = "movienation";
            feed.heroSlides.add(hero);
        }

        feed.networks.add(new HomeFeed.NetworkBadge("Bollywood", "/bollywood-movies/", 0xFFE50914));
        feed.networks.add(new HomeFeed.NetworkBadge("Hollywood Hindi", "/hollywood-hindi-movies/", 0xFF38BDF8));
        feed.networks.add(new HomeFeed.NetworkBadge("South Hindi", "/south-hindi-dubbed/", 0xFFF59E0B));
        feed.networks.add(new HomeFeed.NetworkBadge("Web Series", "/web-series/", 0xFFA855F7));
        feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/netflix/", 0xFFD9232E));
        feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/amazon-prime-video/", 0xFF00A8E1));
        feed.networks.add(new HomeFeed.NetworkBadge("Disney+", "/disney-hotstar/", 0xFF1D4ED8));
        feed.networks.add(new HomeFeed.NetworkBadge("Animation", "/animation-movies/", 0xFF22C55E));

        if (!latest.isEmpty()) {
            HomeFeed.Shelf sLatest = new HomeFeed.Shelf("NEW ON MOVIENATION", "Latest Releases", "/");
            for (int i = 0; i < Math.min(20, latest.size()); i++) {
                sLatest.items.add(latest.get(i));
            }
            feed.shelves.add(sLatest);
        }

        appendShelfFuture(feed, "HOLLYWOOD HINDI", "Hollywood Hindi Dubbed", "/hollywood-hindi-movies/", hollywoodFut);
        appendShelfFuture(feed, "BINGE SERIES", "Web Series & Originals", "/web-series/", seriesFut);
        appendShelfFuture(feed, "INDIAN CINEMA", "Bollywood Releases", "/bollywood-movies/", bollywoodFut);

        cachedHomeFeed = feed;
        cachedHomeBase = base;
        cachedHomeAtMs = System.currentTimeMillis();
        return feed;
    }

    private Future<List<TitleItem>> fetchShelfAsync(final String path, final String base,
                                                    final Map<String, String> headers) {
        return netPool.submit(new Callable<List<TitleItem>>() {
            @Override
            public List<TitleItem> call() {
                try {
                    String html = http.getExternal(buildPageUrl(base, path, 1), headers);
                    List<TitleItem> items = parseCards(html, base);
                    rememberCatalog(items);
                    return items;
                } catch (Exception ignored) {
                    return new ArrayList<TitleItem>();
                }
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

    public CatalogPage fetchSouthHindiMovies(int page, String query) throws IOException {
        String term = query.trim().toLowerCase(java.util.Locale.ROOT);
        for (int offset = 0; ; offset++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
            CatalogPage batch = fetchCatalog("/south-hindi-dubbed/", page + offset);
            if (term.isEmpty()) return batch;
            for (int i = batch.items.size() - 1; i >= 0; i--) {
                TitleItem item = batch.items.get(i);
                if (!(item.title + " " + item.year).toLowerCase(java.util.Locale.ROOT).contains(term)) {
                    batch.items.remove(i);
                }
            }
            if (!batch.hasNext || !batch.items.isEmpty() || offset == 2) return batch;
        }
    }

    public CatalogPage fetchCatalog(String path, int page) throws IOException {
        String base = getBaseUrl();
        int safePage = Math.max(1, page);
        String url = buildPageUrl(base, path, safePage);
        String html = http.getExternal(url, siteHeadersFor(base));

        CatalogPage out = new CatalogPage();
        out.currentPage = safePage;
        out.items.addAll(parseCards(html, base));
        rememberCatalog(out.items);

        int maxPage = safePage;
        Matcher pn = P_PAGE_NUMBERS.matcher(html);
        if (pn.find()) {
            String nav = pn.group(1);
            Matcher pm = P_PAGE_A_NUM.matcher(nav);
            while (pm.find()) {
                try {
                    int n = Integer.parseInt(pm.group(1));
                    if (n > maxPage) {
                        maxPage = n;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        boolean hasNextLink = html.contains("aria-label=\"Next\"") || html.contains("/page/" + (safePage + 1) + "/");
        if (hasNextLink && maxPage <= safePage) {
            maxPage = safePage + 1;
        }
        out.totalPages = Math.max(safePage, maxPage);
        out.hasNext = !out.items.isEmpty() && (safePage < out.totalPages || hasNextLink);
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

    public List<TitleItem> search(String query) throws IOException {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) {
            return new ArrayList<TitleItem>();
        }
        String cacheKey = q.toLowerCase(Locale.US);
        CachedSearch cached = searchCache.get(cacheKey);
        if (cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < SEARCH_CACHE_MS) {
            return new ArrayList<TitleItem>(cached.items);
        }

        String base = getBaseUrl();
        Map<String, String> headers = siteHeadersFor(base);
        String encoded = URLEncoder.encode(q, "UTF-8");
        String searchUrl = base + "/index.php?do=search&subaction=search&full_search=0&search_start=0&result_from=1&story=" + encoded;
        String html = http.getExternal(searchUrl, headers);
        List<TitleItem> items = parseCards(html, base);

        // Fallback to POST if GET did not return search cards and did not state zero matches.
        if (items.isEmpty() && !html.toLowerCase(Locale.US).contains("did not yield any results")) {
            String form = "do=search&subaction=search&full_search=0&search_start=0&result_from=1&story=" + encoded;
            try {
                String postHtml = http.postFormExternal(base + "/", form, headers);
                List<TitleItem> postItems = parseCards(postHtml, base);
                if (!postItems.isEmpty()) {
                    items = postItems;
                }
            } catch (Exception ignored) {
            }
        }

        rememberCatalog(items);
        if (searchCache.size() > 32) {
            searchCache.clear();
        }
        searchCache.put(cacheKey, new CachedSearch(new ArrayList<TitleItem>(items), System.currentTimeMillis()));
        return items;
    }

    public TitleItem discoverSurprise() throws IOException {
        List<TitleItem> pool = cachedRecent;
        if (pool == null || pool.isEmpty()) {
            int page = 1 + new Random().nextInt(3);
            CatalogPage cat = fetchCatalog("/", page);
            pool = cat.items;
        }
        if (pool.isEmpty()) {
            return null;
        }
        return pool.get(new Random().nextInt(pool.size()));
    }

    public interface MetadataListener { void onMetadata(TitleDetail preview); }

    public TitleDetail fetchDetail(String pathOrUrl) throws IOException {
        return fetchDetail(pathOrUrl, null);
    }

    public TitleDetail fetchDetail(String pathOrUrl, MetadataListener listener) throws IOException {
        final String base = getBaseUrl();
        final Map<String, String> headers = siteHeadersFor(base);
        String targetUrl = resolveSiteUrl(base, pathOrUrl);

        Future<StreamConfig> cfgFuture = netPool.submit(new Callable<StreamConfig>() {
            @Override
            public StreamConfig call() {
                return getStreamConfig();
            }
        });
        String html = http.getExternal(targetUrl, headers);
        TitleDetail detail = new TitleDetail();
        detail.genres = "";
        detail.runtime = "";
        detail.cert = "";
        detail.overview = "";
        detail.trailerUrl = "";
        Matcher h1m = P_H1.matcher(html);
        String rawH1 = h1m.find() ? decodeEntities(stripTags(h1m.group(1))) : "Untitled";

        String poster = "";
        Matcher ogM = P_OG_IMAGE.matcher(html);
        if (ogM.find()) {
            poster = resolveAssetUrl(base, ogM.group(1));
        }

        TitleItem item = buildTitleItem(rawH1, toRelPath(targetUrl), poster, base);
        String plainHtml = stripTags(html);
        Matcher rateM = P_IMDB_RATING.matcher(plainHtml);
        if (rateM.find()) {
            item.rating = rateM.group(1);
        }
        detail.item = item;

        // Genres
        List<String> genreList = new ArrayList<String>();
        Matcher catM = P_POST_CAT.matcher(html);
        if (catM.find()) {
            Matcher lm = P_LINK_TAG.matcher(catM.group(1));
            while (lm.find()) {
                String g = decodeEntities(stripTags(lm.group(2))).trim();
                if (!g.isEmpty()
                        && !g.matches("\\d{4}")
                        && !g.matches("(?i)(480p|720p|1080p|2160p|4k|60fps)")
                        && genreList.size() < 4
                        && !genreList.contains(g)) {
                    genreList.add(g);
                }
            }
        }
        if (genreList.isEmpty()) {
            String plain = stripTags(html);
            Matcher gm = P_GENRE_LINE.matcher(plain);
            if (gm.find()) {
                detail.genres = gm.group(1).trim();
            }
        } else {
            StringBuilder gsb = new StringBuilder();
            for (int i = 0; i < genreList.size(); i++) {
                if (i > 0) gsb.append(", ");
                gsb.append(genreList.get(i));
            }
            detail.genres = gsb.toString();
        }

        // Synopsis / Overview
        detail.overview = extractSynopsis(html, rawH1);
        item.overview = detail.overview;

        // Cast
        Matcher castM = P_CAST_LINE.matcher(plainHtml);
        if (castM.find()) {
            String[] names = castM.group(1).split(",");
            for (String n : names) {
                String cleanName = n.trim();
                if (!cleanName.isEmpty() && cleanName.length() < 60 && detail.cast.size() < 10) {
                    detail.cast.add(new CastMember(cleanName, "Cast", "", ""));
                }
            }
        }

        if (listener != null) listener.onMetadata(detail.snapshot());

        // Scan IMDb ID first, then scan BollyDrive /episodes/<hash> hubs & single /file/<id> links
        // so all remote checks can run concurrently.
        String imdbId = "";
        Matcher imdbM = P_IMDB_VAR.matcher(html);
        if (imdbM.find()) {
            String candidate = imdbM.group(1).trim();
            if (candidate.startsWith("tt") && candidate.length() >= 6) {
                imdbId = candidate;
            }
        }
        final String finalImdbId = imdbId;
        Map<String, String> hubLinks = new LinkedHashMap<String, String>(); // quality -> hubUrl
        Map<String, String> normalFileIds = new LinkedHashMap<String, String>();
        Map<String, String> hevcFileIds = new LinkedHashMap<String, String>();
        boolean hasSeasonZip = false;

        Matcher linkM = P_LINK_TAG.matcher(html);
        while (linkM.find()) {
            String href = linkM.group(1);
            String label = decodeEntities(stripTags(linkM.group(2))).toLowerCase(Locale.US);
            if (!isBollyDriveOrFileHost(href)) {
                continue;
            }
            Matcher em = P_EPISODE_HUB.matcher(href);
            if (em.find()) {
                String qKey = detectQualityKey(label + " " + href);
                if (qKey.isEmpty()) qKey = "720";
                if (!hubLinks.containsKey(qKey)) {
                    hubLinks.put(qKey, normalizeBollyDriveUrl(href));
                }
                continue;
            }
            Matcher fm = P_FILE_ID.matcher(href);
            if (fm.find()) {
                if (label.contains("complete zip") || label.contains("zip pack") || label.contains("zip [")) {
                    hasSeasonZip = true;
                    continue;
                }
                String fileId = fm.group(1);
                String qKey = detectQualityKey(label + " " + href);
                if (qKey.isEmpty()) qKey = "720";
                if (label.contains("hevc") || label.contains("x265") || label.contains("h.265")) {
                    if (!hevcFileIds.containsKey(qKey)) hevcFileIds.put(qKey, fileId);
                } else {
                    if (!normalFileIds.containsKey(qKey)) normalFileIds.put(qKey, fileId);
                }
            }
        }

        // Fetch all episode hubs concurrently instead of sequentially.
        java.util.concurrent.CompletionService<Map.Entry<String,String>> hubs =
                new java.util.concurrent.ExecutorCompletionService<>(netPool);
        for (Map.Entry<String, String> entry : hubLinks.entrySet()) {
            final String quality = entry.getKey(), hubUrl = entry.getValue();
            hubs.submit(() -> new java.util.AbstractMap.SimpleImmutableEntry<>(
                    quality, fetchHubHtml(hubUrl, headers)));
        }

        StreamConfig cfg;
        try {
            cfg = cfgFuture.get();
        } catch (Exception e) {
            cfg = getStreamConfig();
        }

        final StreamConfig finalCfg = cfg;
        Future<Boolean> imdbPlayableFut = null;
        if (finalCfg.imdbEnabled && !finalImdbId.isEmpty()) {
            imdbPlayableFut = netPool.submit(new Callable<Boolean>() {
                @Override
                public Boolean call() {
                    return checkImdbPlayable(finalCfg.imdbCheckUrl, finalImdbId, base);
                }
            });
        }

        boolean isSeasonPack = item.isSeries() || !hubLinks.isEmpty() || hasSeasonZip;

        if (!hubLinks.isEmpty()) {
            int seasonNum = parseSeasonFromTitle(rawH1);
            detail.currentSeason = seasonNum;
            detail.currentEpisode = 1;
            detail.seasons.add(new SeasonInfo(seasonNum, "Season " + seasonNum));

            TreeMap<Integer, Map<String, String>> epQualityMap = new TreeMap<Integer, Map<String, String>>();
            // Publish a usable episode list as soon as a quality containing E1 arrives.
            // Slower variants continue loading and replace it with the full server set.
            boolean early = false;
            for (int i=0; i<hubLinks.size(); i++) {
                try {
                    Map.Entry<String,String> page = hubs.take().get();
                    parseEpisodeHubHtml(page.getValue(), page.getKey(), epQualityMap);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Episode request interrupted", interrupted);
                } catch (java.util.concurrent.ExecutionException unavailable) {
                    continue;
                }
                if (!early && listener!=null && cfg.r2Enabled && epQualityMap.containsKey(1)) {
                    TitleDetail preview = detail.snapshot();
                    populateEpisodes(preview, epQualityMap, seasonNum, targetUrl, cfg, null, false);
                    if (!preview.episodes.isEmpty() && preview.episodes.get(0).episode==1) {
                        listener.onMetadata(preview);
                        early=true;
                    }
                }
            }

            // Only the label and preference depend on the first episode readiness probe.
            // Do not hold back the series while a secondary host checks readiness.
            String firstQuery = epQualityMap.isEmpty() ? "" : buildIdsQuery(epQualityMap.firstEntry().getValue());
            Future<Boolean> firstProbe = cfg.r2Enabled && !firstQuery.isEmpty()
                    ? netPool.submit(() -> checkR2Ready(finalCfg.r2ApiUrl, firstQuery, headers)) : null;
            ServerSource imdbServer = buildImdbServerIfReady(imdbPlayableFut, cfg, imdbId);
            boolean firstEpR2Ready = false;
            if (firstProbe != null) {
                try {
                    firstEpR2Ready = Boolean.TRUE.equals(firstProbe.get());
                } catch (Exception ignored) {
                    // Retain the normal player URL if the optional probe fails.
                }
            }
            populateEpisodes(detail, epQualityMap, seasonNum, targetUrl, cfg, imdbServer, firstEpR2Ready);
        } else {
            // 2) Movie or Single-File Post: run R2 check in parallel with IMDb check.
            Map<String, String> mergedIds = new LinkedHashMap<String, String>();
            for (String q : new String[]{"480", "720", "1080"}) {
                String id = normalFileIds.containsKey(q) ? normalFileIds.get(q) : hevcFileIds.get(q);
                if (id != null && !id.isEmpty()) {
                    mergedIds.put(q, id);
                }
            }

            final String qStr = (!isSeasonPack && cfg.r2Enabled && !mergedIds.isEmpty())
                    ? buildIdsQuery(mergedIds) : "";
            Future<Boolean> r2ReadyFut = null;
            if (!qStr.isEmpty()) {
                r2ReadyFut = netPool.submit(new Callable<Boolean>() {
                    @Override
                    public Boolean call() {
                        return checkR2Ready(finalCfg.r2ApiUrl, qStr, headers);
                    }
                });
            }

            boolean r2Ready = false;
            if (r2ReadyFut != null) {
                try {
                    r2Ready = Boolean.TRUE.equals(r2ReadyFut.get());
                } catch (Exception ignored) {
                }
            }
            ServerSource r2Server = null;
            if (!qStr.isEmpty() && (r2Ready || cfg.r2DleUpload)) {
                r2Server = new ServerSource();
                r2Server.id = "bd_r2";
                r2Server.name = r2Ready ? "BollyDrive R2 HD" : "BollyDrive R2 (Prepare & Play)";
                r2Server.type = "iframe";
                r2Server.url = cfg.r2PlayUrl + "?" + qStr + "&q=auto";
                r2Server.quality = bestQualityLabel(mergedIds);
            }

            ServerSource photosServer = null;
            if (cfg.photosEnabled && !mergedIds.isEmpty() && !isSeasonPack) {
                String bestId = mergedIds.containsKey("1080") ? mergedIds.get("1080")
                        : (mergedIds.containsKey("720") ? mergedIds.get("720") : mergedIds.get("480"));
                if (bestId != null && !bestId.isEmpty()) {
                    photosServer = new ServerSource();
                    photosServer.id = "bd_photos";
                    photosServer.name = "BollyDrive Photos HD";
                    photosServer.type = "iframe";
                    photosServer.url = cfg.photosPlayUrl + "?id=" + URLEncoder.encode(bestId, "UTF-8") + "&q=auto";
                    photosServer.quality = "HD";
                }
            }

            ServerSource imdbServer = buildImdbServerIfReady(imdbPlayableFut, cfg, imdbId);

            if (r2Ready) {
                if (r2Server != null) detail.servers.add(r2Server);
                if (imdbServer != null) detail.servers.add(imdbServer);
                if (photosServer != null) detail.servers.add(photosServer);
            } else {
                if (imdbServer != null) detail.servers.add(imdbServer);
                if (r2Server != null) detail.servers.add(r2Server);
                if (photosServer != null) detail.servers.add(photosServer);
            }
        }

        // Parse related posts if embedded on page
        List<TitleItem> relatedCards = parseCards(html, base);
        for (TitleItem r : relatedCards) {
            if (!r.url.equals(item.url) && detail.related.size() < 12) {
                detail.related.add(r);
            }
        }

        return detail;
    }

    private void populateEpisodes(TitleDetail detail, TreeMap<Integer, Map<String,String>> epQualityMap,
            int seasonNum, String targetUrl, StreamConfig cfg, ServerSource imdbServer, boolean firstEpR2Ready) {
        for (Map.Entry<Integer, Map<String, String>> entry : epQualityMap.entrySet()) {
            int epNum = entry.getKey();
            Map<String, String> qIds = entry.getValue();
            EpisodeItem ep = new EpisodeItem();
            ep.season = seasonNum;
            ep.episode = epNum;
            ep.name = "Episode " + epNum;
            ep.url = targetUrl + "#s" + seasonNum + "e" + epNum;

            String query = buildIdsQuery(qIds);
            ServerSource epR2 = null;
            if (cfg.r2Enabled && !query.isEmpty()) {
                boolean ready = epNum == 1 && firstEpR2Ready;
                epR2 = new ServerSource();
                epR2.id = "bd_r2_ep" + epNum;
                epR2.name = ready ? "BollyDrive R2 HD" : "BollyDrive R2 Player";
                epR2.type = "iframe";
                epR2.url = cfg.r2PlayUrl + "?" + query + "&q=auto";
                epR2.quality = bestQualityLabel(qIds);
            }

            if (epNum == 1 && firstEpR2Ready) {
                if (epR2 != null) ep.episodeServers.add(epR2);
                if (imdbServer != null) ep.episodeServers.add(imdbServer);
            } else {
                if (imdbServer != null) ep.episodeServers.add(imdbServer);
                if (epR2 != null) ep.episodeServers.add(epR2);
            }
            if (!ep.episodeServers.isEmpty()) {
                detail.episodes.add(ep);
            }
        }
        if (!detail.episodes.isEmpty()) {
            detail.servers.addAll(detail.episodes.get(0).episodeServers);
        } else if (imdbServer != null) {
            detail.servers.add(imdbServer);
        }
    }

    private ServerSource buildImdbServerIfReady(Future<Boolean> fut, StreamConfig cfg, String imdbId) {
        if (fut == null || imdbId == null || imdbId.isEmpty()) {
            return null;
        }
        try {
            if (Boolean.TRUE.equals(fut.get())) {
                ServerSource imdbServer = new ServerSource();
                imdbServer.id = "mn_imdb";
                imdbServer.name = "Instant HD Stream";
                imdbServer.type = "iframe";
                imdbServer.url = cfg.imdbPlayUrl + imdbId;
                imdbServer.quality = "HD";
                return imdbServer;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String safeGetStr(Future<String> f) {
        try {
            String s = f.get();
            return s != null ? s : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private String fetchHubHtml(String hubUrl, Map<String, String> headers) {
        CachedValue<String> cached = hubHtmlCache.get(hubUrl);
        long now = System.currentTimeMillis();
        if (cached != null && (now - cached.fetchedAtMs) < HUB_CACHE_MS) {
            return cached.value;
        }
        try {
            String html = http.getExternal(hubUrl, headers);
            if (hubHtmlCache.size() > 24) {
                hubHtmlCache.clear();
            }
            hubHtmlCache.put(hubUrl, new CachedValue<String>(html, now));
            return html;
        } catch (Exception ignored) {
            return "";
        }
    }

    private void parseEpisodeHubHtml(String hubHtml, String qualityKey, TreeMap<Integer, Map<String, String>> epMap) {
        if (hubHtml == null || hubHtml.isEmpty()) {
            return;
        }
        try {
            Matcher m = P_LINK_TAG.matcher(hubHtml);
            int seq = 0;
            while (m.find()) {
                String href = m.group(1);
                Matcher fm = P_FILE_ID.matcher(href);
                if (!fm.find()) continue;
                String fileId = fm.group(1);
                String txt = decodeEntities(stripTags(m.group(2)));
                int epNum = 0;
                Matcher em = P_EP_NUM.matcher(txt);
                if (em.find()) {
                    String g = em.group(1) != null ? em.group(1) : em.group(2);
                    if (g != null) {
                        epNum = Integer.parseInt(g);
                    }
                }
                if (epNum <= 0) {
                    seq++;
                    epNum = seq;
                }
                Map<String, String> qMap = epMap.get(epNum);
                if (qMap == null) {
                    qMap = new LinkedHashMap<String, String>();
                    epMap.put(epNum, qMap);
                }
                if (!qMap.containsKey(qualityKey)) {
                    qMap.put(qualityKey, fileId);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private boolean checkR2Ready(String r2ApiUrl, String idsQuery, Map<String, String> headers) {
        String key = r2ApiUrl + "?" + idsQuery;
        long now = System.currentTimeMillis();
        CachedValue<Boolean> cached = r2ReadyCache.get(key);
        if (cached != null && (now - cached.fetchedAtMs) < HUB_CACHE_MS) {
            return Boolean.TRUE.equals(cached.value);
        }
        try {
            String url = r2ApiUrl + "?action=prefetch&" + idsQuery + "&_t=" + now;
            JSONObject obj = http.getJsonExternal(url, headers);
            String status = obj.optString("status", "");
            JSONArray sources = obj.optJSONArray("sources");
            boolean ready = "ready".equalsIgnoreCase(status) && sources != null && sources.length() > 0;
            if (r2ReadyCache.size() > 40) {
                r2ReadyCache.clear();
            }
            r2ReadyCache.put(key, new CachedValue<Boolean>(ready, now));
            return ready;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean checkImdbPlayable(String imdbCheckBase, String imdbId, String base) {
        String key = imdbCheckBase + imdbId;
        long now = System.currentTimeMillis();
        CachedValue<Boolean> cached = imdbPlayableCache.get(key);
        if (cached != null && (now - cached.fetchedAtMs) < CHECK_CACHE_MS) {
            return Boolean.TRUE.equals(cached.value);
        }
        try {
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("Referer", base + "/");
            String body = http.getExternal(key, headers);
            boolean ok = body != null && (body.contains("HDVBPlayer") || body.contains("player-") || body.contains("playerjs"));
            if (imdbPlayableCache.size() > 60) {
                imdbPlayableCache.clear();
            }
            imdbPlayableCache.put(key, new CachedValue<Boolean>(ok, now));
            return ok;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String buildIdsQuery(Map<String, String> qIds) {
        StringBuilder sb = new StringBuilder();
        for (String q : new String[]{"480", "720", "1080"}) {
            String id = qIds.get(q);
            if (id != null && !id.isEmpty()) {
                if (sb.length() > 0) sb.append("&");
                sb.append("q").append(q).append("=").append(id);
            }
        }
        return sb.toString();
    }

    private static String bestQualityLabel(Map<String, String> qIds) {
        if (qIds.containsKey("1080")) return "1080p";
        if (qIds.containsKey("720")) return "720p";
        if (qIds.containsKey("480")) return "480p";
        return "HD";
    }

    private static List<TitleItem> parseCards(String html, String base) {
        List<TitleItem> items = new ArrayList<TitleItem>();
        if (html == null || html.isEmpty()) {
            return items;
        }
        Map<String, Boolean> seen = new HashMap<String, Boolean>();
        Matcher m = P_CARD.matcher(html);
        while (m.find()) {
            String attrs = m.group(1);
            String inner = m.group(2);

            Matcher hm = P_HREF.matcher(attrs);
            if (!hm.find()) continue;
            String rawHref = hm.group(1).trim();
            if (rawHref.isEmpty() || !rawHref.endsWith(".html")) continue;

            String relPath = toRelPath(rawHref);
            if (seen.containsKey(relPath)) continue;
            seen.put(relPath, true);

            String rawTitle = "";
            Matcher dtm = P_DATA_TITLE.matcher(attrs);
            if (dtm.find()) {
                rawTitle = decodeEntities(dtm.group(1));
            }
            if (rawTitle.isEmpty()) {
                Matcher ptm = P_POSTER_TITLE.matcher(inner);
                if (ptm.find()) {
                    rawTitle = decodeEntities(stripTags(ptm.group(1)));
                }
            }
            if (rawTitle.isEmpty()) continue;

            String poster = "";
            Matcher im = P_IMG_SRC.matcher(inner);
            if (im.find()) {
                poster = resolveAssetUrl(base, im.group(1));
            }

            items.add(buildTitleItem(rawTitle, relPath, poster, base));
        }
        return items;
    }

    private static TitleItem buildTitleItem(String rawTitle, String relPath, String poster, String base) {
        TitleItem item = new TitleItem();
        item.source = "movienation";
        item.url = relPath.startsWith("http") ? relPath : (relPath.startsWith("/") ? relPath : "/" + relPath);
        item.poster = poster != null ? poster : "";
        item.backdrop = item.poster;

        Matcher pm = P_POST_ID.matcher(item.url);
        if (pm.find()) {
            try {
                item.titleId = MOVIENATION_ID_OFFSET + Long.parseLong(pm.group(1));
            } catch (Exception ignored) {
                item.titleId = MOVIENATION_ID_OFFSET + Math.abs((long) item.url.hashCode());
            }
        } else {
            item.titleId = MOVIENATION_ID_OFFSET + Math.abs((long) item.url.hashCode());
        }

        String lower = rawTitle.toLowerCase(Locale.US);
        boolean isSeries = lower.contains("season")
                || lower.contains("web series")
                || lower.contains("episodes")
                || lower.matches(".*\\bs0?\\d{1,2}\\b.*");
        item.type = isSeries ? "tv" : "movie";

        Matcher ym = P_YEAR.matcher(rawTitle);
        if (ym.find()) {
            item.year = ym.group(1);
        }

        item.quality = extractQualitySummary(rawTitle);
        item.title = cleanDisplayTitle(rawTitle, isSeries);
        return item;
    }

    private static String extractQualitySummary(String raw) {
        String l = raw.toLowerCase(Locale.US);
        String res = "";
        if (l.contains("2160p") || l.contains("4k")) res = "4K";
        else if (l.contains("1080p")) res = "1080p";
        else if (l.contains("720p")) res = "720p";
        else if (l.contains("480p")) res = "480p";

        String tag = "";
        if (l.contains("web-dl") || l.contains("webdl")) tag = "WEB-DL";
        else if (l.contains("bluray")) tag = "BluRay";
        else if (l.contains("predvd")) tag = "PreDvD";
        else if (l.contains("hqcam") || l.contains("hdcam") || l.contains("camrip")) tag = "HQCam";

        if (!tag.isEmpty() && !res.isEmpty()) return tag + " · " + res;
        return !res.isEmpty() ? res : tag;
    }

    private static String cleanDisplayTitle(String raw, boolean isSeries) {
        String s = raw == null ? "" : raw.trim();
        s = s.replaceFirst("(?i)^Download\\s+", "").trim();

        int yearIdx = -1;
        Matcher ym = P_YEAR.matcher(s);
        if (ym.find()) {
            yearIdx = ym.start();
        }
        String baseName = yearIdx > 0 ? s.substring(0, yearIdx).trim() : s;
        if (baseName.isEmpty()) {
            baseName = s;
        }
        // Strip stray pipe/dash suffixes
        baseName = baseName.replaceAll("[|\\-–]+$", "").trim();

        if (isSeries) {
            Matcher sm = P_SEASON_NUM.matcher(s);
            if (sm.find() && !baseName.toLowerCase(Locale.US).contains("season")) {
                baseName = baseName + " · Season " + sm.group(1);
            }
        }
        if (baseName.length() > 64) {
            baseName = baseName.substring(0, 61).trim() + "…";
        }
        return baseName;
    }

    private static int parseSeasonFromTitle(String raw) {
        Matcher sm = P_SEASON_NUM.matcher(raw);
        if (sm.find()) {
            try {
                return Integer.parseInt(sm.group(1));
            } catch (Exception ignored) {
            }
        }
        return 1;
    }

    private static String extractSynopsis(String html, String fallbackTitle) {
        if (html == null) return "";
        String lower = html.toLowerCase(Locale.US);
        int idx = lower.indexOf("synopsis / plot story");
        if (idx == -1) idx = lower.indexOf("plot story");
        if (idx != -1) {
            int end = Math.min(html.length(), idx + 1500);
            String chunk = html.substring(idx, end);
            String plain = decodeEntities(stripTags(chunk));
            plain = plain.replaceFirst("(?i)^.*?synopsis\\s*/?\\s*(?:plot\\s*story)?\\s*:?\\s*", "").trim();
            int stop = plain.indexOf("Why Download From");
            if (stop > 0) plain = plain.substring(0, stop).trim();
            int stop2 = plain.indexOf("Screenshots:");
            if (stop2 > 0) plain = plain.substring(0, stop2).trim();
            if (plain.length() > 15) {
                return plain;
            }
        }
        return cleanDisplayTitle(fallbackTitle, false);
    }

    private static boolean isBollyDriveOrFileHost(String href) {
        if (href == null) return false;
        String l = href.toLowerCase(Locale.US);
        return l.contains("/file/") || l.contains("/files/") || l.contains("/episodes/");
    }

    private static String normalizeBollyDriveUrl(String href) {
        if (href.startsWith("http://") || href.startsWith("https://")) {
            return href;
        }
        if (href.startsWith("/")) {
            return DEFAULT_BOLLYDRIVE + href;
        }
        return DEFAULT_BOLLYDRIVE + "/" + href;
    }

    private static String detectQualityKey(String text) {
        if (text == null) return "";
        String l = text.toLowerCase(Locale.US);
        if (l.contains("1080")) return "1080";
        if (l.contains("720")) return "720";
        if (l.contains("480")) return "480";
        return "";
    }

    private static String buildPageUrl(String base, String path, int page) {
        String p = (path == null || path.trim().isEmpty()) ? "/" : path.trim();
        if (p.startsWith("http://") || p.startsWith("https://")) {
            return p;
        }
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        if (page <= 1) {
            return base + p;
        }
        String clean = p.equals("/") ? "" : (p.endsWith("/") ? p.substring(0, p.length() - 1) : p);
        return base + clean + "/page/" + page + "/";
    }

    private static String resolveSiteUrl(String base, String pathOrUrl) {
        if (pathOrUrl == null || pathOrUrl.isEmpty()) return base + "/";
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            // Rewrite host if mirror domain changed
            String rel = toRelPath(pathOrUrl);
            if (rel.startsWith("/") && pathOrUrl.toLowerCase(Locale.US).contains("movienation")) {
                return base + rel;
            }
            return pathOrUrl;
        }
        return base + (pathOrUrl.startsWith("/") ? pathOrUrl : "/" + pathOrUrl);
    }

    private static String toRelPath(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return "/";
        if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            int schemeEnd = rawUrl.indexOf("://");
            int slash = rawUrl.indexOf('/', schemeEnd + 3);
            return slash != -1 ? rawUrl.substring(slash) : "/";
        }
        return rawUrl.startsWith("/") ? rawUrl : "/" + rawUrl;
    }

    private static String resolveAssetUrl(String base, String src) {
        if (src == null) return "";
        String s = src.trim();
        if (s.isEmpty() || s.startsWith("data:")) return "";
        if (s.startsWith("http://") || s.startsWith("https://")) return s;
        if (s.startsWith("//")) return "https:" + s;
        return base + (s.startsWith("/") ? s : "/" + s);
    }

    private static String normalizeBase(String u, String fallback) {
        String s = u != null ? u.trim() : "";
        if (s.isEmpty() || !s.startsWith("http")) return fallback;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String normPlayBase(String u, String fallback) {
        String s = u != null ? u.trim() : "";
        if (s.isEmpty()) return fallback;
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s.replaceFirst("^/+", "");
        }
        int q = s.indexOf('?');
        if (q != -1) s = s.substring(0, q);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.toLowerCase(Locale.US).endsWith("/play")) s = s + "/play";
        return s + "/";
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

    private static String stripTags(String html) {
        if (html == null) return "";
        return html.replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("[ \\t\\r]+", " ")
                .trim();
    }

    private static String decodeEntities(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#039;", "'")
                .replace("&apos;", "'")
                .replace("&#8217;", "'")
                .replace("&#8211;", "-")
                .replace("&#8212;", "-")
                .replace("&#123;", "{")
                .replace("&#125;", "}")
                .replace("&ndash;", "-")
                .replace("&mdash;", "-")
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
