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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses live HTML pages and JSON APIs from m1.multimovies.bar into native models. */
public class MultiMoviesApi {

    private static final Pattern P_HERO_SLIDE = Pattern.compile(
            "<article class=\"cinema-slide[^\"]*\"[^>]*>(.*?)</article>", Pattern.DOTALL);
    private static final Pattern P_BACKDROP_IMG = Pattern.compile(
            "class=\"cinema-backdrop\"[^>]+(?:src|data-tv-src)=\"([^\"]+)\"");
    private static final Pattern P_HERO_LABEL = Pattern.compile(
            "<div class=\"hero-label\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern P_HERO_TITLE = Pattern.compile(
            "<h2 class=\"hero-slide-heading\">(.*?)</h2>", Pattern.DOTALL);
    private static final Pattern P_HERO_RATING = Pattern.compile(
            "<strong class=\"rating\">(.*?)</strong>", Pattern.DOTALL);
    private static final Pattern P_HERO_QUALITY = Pattern.compile(
            "<span class=\"quality-tag\">(.*?)</span>", Pattern.DOTALL);
    private static final Pattern P_HERO_OVERVIEW = Pattern.compile(
            "<p>(.*?)</p>", Pattern.DOTALL);
    private static final Pattern P_HERO_CTA = Pattern.compile(
            "class=\"hero-cta\"[^>]*>\\s*<a[^>]+href=\"(/[^\"]+)\"", Pattern.DOTALL);
    private static final Pattern P_SPAN = Pattern.compile("<span>(.*?)</span>", Pattern.DOTALL);

    private static final Pattern P_POSTER_CARD = Pattern.compile(
            "<article class=\"poster-card\">(.*?)</article>", Pattern.DOTALL);
    private static final Pattern P_SAVE_TITLE = Pattern.compile(
            "data-save-title=\"([^\"]+)\"");
    private static final Pattern P_POSTER_RATING = Pattern.compile(
            "<span class=\"poster-rating\">(.*?)</span>", Pattern.DOTALL);
    private static final Pattern P_HREF = Pattern.compile("href=\"(/[^\"]+)\"");
    private static final Pattern P_IMG_SRC = Pattern.compile("<img[^>]+src=\"([^\"]+)\"");

    private static final Pattern P_EPISODE_PREVIEW = Pattern.compile(
            "<a class=\"episode-preview\" href=\"([^\"]+)\">(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_H3 = Pattern.compile("<h3>(.*?)</h3>", Pattern.DOTALL);
    private static final Pattern P_TOP_LI = Pattern.compile("<li>(.*?)</li>", Pattern.DOTALL);
    private static final Pattern P_TOP_RATING = Pattern.compile("<b>(.*?)</b>", Pattern.DOTALL);

    private static final Pattern P_WATCH_ITEM = Pattern.compile(
            "const\\s+watchItem\\s*=\\s*(\\{.*?\\});");
    private static final Pattern P_WATCH_CONFIG = Pattern.compile(
            "const\\s+watchConfig\\s*=\\s*(\\{.*?\\});");
    private static final Pattern P_DETAIL_TITLE = Pattern.compile(
            "<h1 class=\"cinejoy-detail-title\">(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern P_DETAIL_GENRES = Pattern.compile(
            "<div class=\"cinejoy-detail-genres\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern P_DETAIL_META = Pattern.compile(
            "<div class=\"cinejoy-detail-meta\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern P_META_PILL = Pattern.compile(
            "<span class=\"cinejoy-meta-pill([^\"]*)\"[^>]*>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern P_DETAIL_OVERVIEW = Pattern.compile(
            "id=\"cinejoyOverview\">(.*?)</p>", Pattern.DOTALL);
    private static final Pattern P_TRAILER_LINK = Pattern.compile(
            "class=\"trailer-preview-card\"[^>]+href=\"([^\"]+)\"");
    private static final Pattern P_TRAILER_IFRAME = Pattern.compile(
            "data-trailer-src=\"([^\"]+)\"");
    private static final Pattern P_SEASON_SELECT = Pattern.compile(
            "<select class=\"cinejoy-season-select\"[^>]*>(.*?)</select>", Pattern.DOTALL);
    private static final Pattern P_OPTION = Pattern.compile(
            "<option value=\"(\\d+)\"[^>]*>(.*?)</option>", Pattern.DOTALL);
    private static final Pattern P_CAST_CARD = Pattern.compile(
            "<a href=\"([^\"]+)\" class=\"cinejoy-cast-card\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_CAST_NAME = Pattern.compile(
            "class=\"cinejoy-cast-name\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern P_CAST_ROLE = Pattern.compile(
            "class=\"cinejoy-cast-role\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern P_REC_CARD = Pattern.compile(
            "<a href=\"(/[^\"]+)\" class=\"cinejoy-rec-card\"[^>]*title=\"([^\"]*)\"[^>]*>.*?src=\"([^\"]+)\"",
            Pattern.DOTALL);

    private static final Pattern P_EP_NAME = Pattern.compile(
            "class=\"cinejoy-ep-name\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_EP_DESC = Pattern.compile(
            "class=\"cinejoy-ep-desc\">(.*?)</p>", Pattern.DOTALL);
    private static final Pattern P_EP_TIME = Pattern.compile(
            "class=\"cinejoy-ep-badge-time\">(.*?)</span>", Pattern.DOTALL);

    private static final Pattern P_PAGE_OF = Pattern.compile("Page\\s+(\\d+)\\s+of\\s+(\\d+)");
    private static final Pattern P_COLLECTION_CARD = Pattern.compile(
            "<a class=\"collection-card\" href=\"([^\"]+)\">(.*?)</a>", Pattern.DOTALL);
    private static final Pattern P_H2 = Pattern.compile("<h2>(.*?)</h2>", Pattern.DOTALL);
    private static final Pattern P_AMBIENT_IMG = Pattern.compile(
            "id=\"watchAmbientImage\"[^>]+src=\"([^\"]+)\"");

    private static final long SEARCH_CACHE_MS = 90 * 1000L;

    private static final class CachedSearch {
        final List<TitleItem> items;
        final long fetchedAtMs;

        CachedSearch(List<TitleItem> items, long fetchedAtMs) {
            this.items = items;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private final HttpClient http;
    private final ConcurrentHashMap<String, CachedSearch> searchCache = new ConcurrentHashMap<String, CachedSearch>();
    private final Map<String, TitleItem> knownCatalog = new LinkedHashMap<String, TitleItem>();

    public MultiMoviesApi(HttpClient http) {
        this.http = http;
    }

    public HttpClient getHttp() {
        return http;
    }

    public HomeFeed fetchHome(List<TitleItem> localHistory) throws IOException {
        String html = http.get("/");
        HomeFeed feed = new HomeFeed();

        Matcher heroM = P_HERO_SLIDE.matcher(html);
        while (heroM.find()) {
            String block = heroM.group(1);
            TitleItem item = new TitleItem();
            item.backdrop = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_BACKDROP_IMG, block, 1), "w1280");
            item.label = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_LABEL, block, 1));
            item.title = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_TITLE, block, 1));
            String rat = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_RATING, block, 1))
                    .replace("★", "").trim();
            item.rating = rat;
            item.quality = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_QUALITY, block, 1));
            item.overview = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_OVERVIEW, block, 1));
            item.url = HtmlUtils.firstMatch(P_HERO_CTA, block, 1);
            item.type = item.url.contains("/series/") ? "tv" : "movie";
            item.titleId = extractTrailingId(item.url);

            Matcher spanM = P_SPAN.matcher(block);
            while (spanM.find()) {
                String txt = HtmlUtils.text(spanM.group(1));
                if (txt.matches("^\\d{4}.*") && item.year.isEmpty()) {
                    item.year = txt;
                } else if ("Series".equalsIgnoreCase(txt)) {
                    item.type = "tv";
                } else if ("Movie".equalsIgnoreCase(txt)) {
                    item.type = "movie";
                }
            }
            if (!item.title.isEmpty() && !item.url.isEmpty()) {
                feed.heroSlides.add(item);
            }
        }

        feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/provider/netflix", 0xFFE50914));
        feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/provider/amazon-prime", 0xFF00A8E1));
        feed.networks.add(new HomeFeed.NetworkBadge("Jio Hotstar", "/provider/disney-hotstar", 0xFF1F80E0));
        feed.networks.add(new HomeFeed.NetworkBadge("Anime", "/genre/anime", 0xFFFF6B35));
        feed.networks.add(new HomeFeed.NetworkBadge("K-Drama", "/provider/k-drama", 0xFFE94B8B));
        feed.networks.add(new HomeFeed.NetworkBadge("Sony Liv", "/provider/sony-liv", 0xFF8B5CF6));
        feed.networks.add(new HomeFeed.NetworkBadge("MX Player", "/provider/mx-player", 0xFF2563EB));
        feed.networks.add(new HomeFeed.NetworkBadge("Zee 5", "/provider/zee-5", 0xFFA855F7));

        addHomeShelf(feed, html, "data-home-module=\"trending_shelf\"", "YOUR NEXT DISCOVERY",
                "Featured selections", "/catalog?featured=1");
        addHomeShelf(feed, html, "data-home-module=\"latest_movies\"", "NEW RELEASES",
                "Recently updated movies", "/movies");
        addHomeShelf(feed, html, "data-home-module=\"tv_series\"", "BINGE WORTHY",
                "Recently updated series", "/series");

        String epBlock = sliceHomeModule(html, "data-home-module=\"latest_episodes\"");
        Matcher epM = P_EPISODE_PREVIEW.matcher(epBlock);
        while (epM.find()) {
            String url = epM.group(1);
            String body = epM.group(2);
            String img = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_IMG_SRC, body, 1), "w780");
            String badge = HtmlUtils.text(HtmlUtils.firstMatch(P_SPAN, body, 1));
            String seriesTitle = HtmlUtils.text(HtmlUtils.firstMatch(P_H3, body, 1));
            String epTitle = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_OVERVIEW, body, 1));
            if (!url.isEmpty() && !seriesTitle.isEmpty()) {
                feed.latestEpisodes.add(new HomeFeed.EpisodeCard(seriesTitle, epTitle, badge, img, url));
            }
        }

        String topBlock = sliceHomeModule(html, "data-home-module=\"top_rated\"");
        String topMoviesHtml = HtmlUtils.sliceSection(topBlock, "top-list-movies", "top-list-tv");
        String topTvHtml = HtmlUtils.sliceSection(topBlock, "top-list-tv", null);
        extractTopList(topMoviesHtml, feed.topMovies);
        extractTopList(topTvHtml, feed.topSeries);

        if (localHistory != null && !localHistory.isEmpty()) {
            try {
                JSONObject discover = discover("feed", localHistory);
                if (discover.optBoolean("personalized", false)) {
                    String reason = discover.optString("reason", "Picked for you");
                    List<TitleItem> recItems = parseDiscoverArray(discover.optJSONArray("items"));
                    if (!recItems.isEmpty()) {
                        HomeFeed.Shelf recShelf = new HomeFeed.Shelf("BECAUSE YOU WATCHED", reason, "/catalog");
                        recShelf.items.addAll(recItems);
                        feed.shelves.add(0, recShelf);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        return feed;
    }

    private void addHomeShelf(HomeFeed feed, String html, String marker, String kicker,
                              String title, String actionPath) {
        String section = sliceHomeModule(html, marker);
        if (section.isEmpty()) {
            return;
        }
        HomeFeed.Shelf shelf = new HomeFeed.Shelf(kicker, title, actionPath);
        shelf.items.addAll(extractPosterCards(section));
        if (!shelf.items.isEmpty()) {
            feed.shelves.add(shelf);
        }
    }

    private static String sliceHomeModule(String html, String marker) {
        int start = html.indexOf(marker);
        if (start < 0) {
            return "";
        }
        int next = html.indexOf("data-home-module=", start + marker.length());
        return next > start ? html.substring(start, next) : html.substring(start);
    }

    private void extractTopList(String block, List<TitleItem> out) {
        if (block.isEmpty()) {
            return;
        }
        Matcher liM = P_TOP_LI.matcher(block);
        while (liM.find() && out.size() < 10) {
            String li = liM.group(1);
            TitleItem item = parseSaveTitleAttr(li);
            if (item == null) {
                continue;
            }
            String rat = HtmlUtils.text(HtmlUtils.firstMatch(P_TOP_RATING, li, 1))
                    .replace("★", "").trim();
            if (!rat.isEmpty()) {
                item.rating = rat;
            }
            out.add(item);
        }
    }

    public CatalogPage fetchCatalog(String basePath, int page) throws IOException {
        String sep = basePath.contains("?") ? "&" : "?";
        String url = page > 1 ? (basePath + sep + "page=" + page) : basePath;
        String html = http.get(url);

        CatalogPage result = new CatalogPage();
        result.currentPage = page;
        result.items.addAll(extractPosterCards(html));

        if (result.items.isEmpty() && html.contains("episode-preview")) {
            Matcher epM = P_EPISODE_PREVIEW.matcher(html);
            while (epM.find()) {
                String epUrl = epM.group(1);
                String body = epM.group(2);
                TitleItem item = new TitleItem();
                item.url = epUrl;
                item.type = "tv";
                item.poster = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_IMG_SRC, body, 1), "w500");
                item.backdrop = item.poster;
                item.title = HtmlUtils.text(HtmlUtils.firstMatch(P_H3, body, 1));
                item.episodeTitle = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_OVERVIEW, body, 1));
                String badge = HtmlUtils.text(HtmlUtils.firstMatch(P_SPAN, body, 1));
                parseEpisodeBadge(badge, item);
                if (!item.title.isEmpty()) {
                    result.items.add(item);
                }
            }
        }

        Matcher pageM = P_PAGE_OF.matcher(html);
        if (pageM.find()) {
            try {
                result.currentPage = Integer.parseInt(pageM.group(1));
                result.totalPages = Integer.parseInt(pageM.group(2));
            } catch (NumberFormatException ignored) {
            }
        }
        result.hasNext = html.contains("rel=\"next\"") || result.currentPage < result.totalPages;
        return result;
    }

    public List<HomeFeed.NetworkBadge> fetchCollections() throws IOException {
        String html = http.get("/collections");
        List<HomeFeed.NetworkBadge> list = new ArrayList<HomeFeed.NetworkBadge>();
        Matcher m = P_COLLECTION_CARD.matcher(html);
        while (m.find()) {
            String href = m.group(1);
            String body = m.group(2);
            String name = HtmlUtils.text(HtmlUtils.firstMatch(P_H2, body, 1));
            String count = HtmlUtils.text(HtmlUtils.firstMatch(P_HERO_OVERVIEW, body, 1))
                    .replace("→", "").trim();
            if (!name.isEmpty()) {
                String label = count.isEmpty() ? name : (name + " (" + count + ")");
                list.add(new HomeFeed.NetworkBadge(label, href, 0xFF283044));
            }
        }
        return list;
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

        List<TitleItem> out = new ArrayList<TitleItem>();
        if (q.length() >= 2) {
            String encoded = URLEncoder.encode(q, "UTF-8");
            JSONObject res = http.getJson("/api/search?q=" + encoded + "&limit=30");
            Set<Long> seen = new LinkedHashSet<Long>();
            appendSearchArray(res.optJSONArray("results"), out, seen);
            appendSearchArray(res.optJSONArray("movies"), out, seen);
            appendSearchArray(res.optJSONArray("tv_shows"), out, seen);
            appendSearchArray(res.optJSONArray("series"), out, seen);
        }
        if (out.isEmpty()) {
            out.addAll(searchCachedCatalog(q));
        }

        rememberCatalog(out);
        if (searchCache.size() > 32) {
            searchCache.clear();
        }
        searchCache.put(cacheKey, new CachedSearch(new ArrayList<TitleItem>(out), System.currentTimeMillis()));
        return out;
    }

    private void appendSearchArray(JSONArray arr, List<TitleItem> out, Set<Long> seen) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            TitleItem item = TitleItem.fromJson(arr.optJSONObject(i));
            if (item != null && (item.titleId <= 0 || seen.add(item.titleId))) {
                item.source = "mm";
                if (item.poster != null && item.poster.contains("/t/p/w185/")) {
                    item.poster = item.poster.replace("/t/p/w185/", "/t/p/w342/");
                }
                out.add(item);
            }
        }
    }

    private List<TitleItem> searchCachedCatalog(String query) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        String lq = query.toLowerCase(Locale.US);
        synchronized (knownCatalog) {
            for (TitleItem item : knownCatalog.values()) {
                if (item.title != null && item.title.toLowerCase(Locale.US).contains(lq)) {
                    out.add(item);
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
                    if (knownCatalog.size() > 240) {
                        String firstKey = knownCatalog.keySet().iterator().next();
                        knownCatalog.remove(firstKey);
                    }
                }
            }
        }
    }

    public List<TitleItem> discoverSuggestions(List<TitleItem> history) throws IOException {
        JSONObject res = discover("suggestions", history);
        return parseDiscoverArray(res.optJSONArray("items"));
    }

    public TitleItem discoverSurprise(List<TitleItem> history) throws IOException {
        JSONObject res = discover("surprise", history);
        return TitleItem.fromJson(res.optJSONObject("item"));
    }

    public JSONObject discover(String mode, List<TitleItem> history) throws IOException {
        JSONObject payload = new JSONObject();
        try {
            payload.put("mode", mode);
            JSONArray hist = new JSONArray();
            if (history != null) {
                int limit = Math.min(history.size(), 24);
                for (int i = 0; i < limit; i++) {
                    TitleItem h = history.get(i);
                    JSONObject entry = new JSONObject();
                    entry.put("titleId", h.titleId);
                    entry.put("type", h.isSeries() ? "tv" : "movie");
                    entry.put("updatedAt", h.updatedAt);
                    entry.put("time", h.timeSec);
                    entry.put("duration", h.durationSec);
                    entry.put("progressKnown", h.progressKnown);
                    hist.put(entry);
                }
            }
            payload.put("history", hist);
        } catch (Exception ignored) {
        }
        return http.postJson("/api/discover", payload);
    }

    public TitleDetail fetchDetail(String pathOrUrl, int seasonOverride) throws IOException {
        String url = pathOrUrl;
        if (seasonOverride > 0 && !url.contains("/episode/")) {
            int q = url.indexOf('?');
            String base = q > 0 ? url.substring(0, q) : url;
            url = base + "?season=" + seasonOverride;
        }
        String html = http.get(url);
        TitleDetail detail = new TitleDetail();

        TitleItem item = null;
        String watchItemJson = HtmlUtils.firstMatch(P_WATCH_ITEM, html, 1);
        if (!watchItemJson.isEmpty()) {
            try {
                item = TitleItem.fromJson(new JSONObject(watchItemJson));
            } catch (Exception ignored) {
            }
        }
        if (item == null) {
            item = new TitleItem();
            item.url = pathOrUrl;
        }
        String h1 = HtmlUtils.text(HtmlUtils.firstMatch(P_DETAIL_TITLE, html, 1));
        if (!h1.isEmpty()) {
            item.title = h1;
        }
        if (item.backdrop.isEmpty()) {
            String amb = HtmlUtils.firstMatch(P_AMBIENT_IMG, html, 1);
            item.backdrop = TitleItem.fixImageUrl(amb, "w1280");
        }
        detail.item = item;

        detail.genres = HtmlUtils.text(HtmlUtils.firstMatch(P_DETAIL_GENRES, html, 1));
        detail.overview = HtmlUtils.text(HtmlUtils.firstMatch(P_DETAIL_OVERVIEW, html, 1));
        item.overview = detail.overview;

        String metaHtml = HtmlUtils.firstMatch(P_DETAIL_META, html, 1);
        Matcher pillM = P_META_PILL.matcher(metaHtml);
        while (pillM.find()) {
            String cls = pillM.group(1);
            String val = HtmlUtils.text(pillM.group(2));
            if (cls.contains("cinejoy-badge-hd")) {
                item.quality = val;
            } else if (cls.contains("cinejoy-badge-cert")) {
                detail.cert = val;
            } else if (cls.contains("cinejoy-score-pill")) {
                item.rating = val.replace("★", "").replace("TMDb", "").trim();
            } else if (val.matches("^\\d{4}.*")) {
                item.year = val;
            } else if (val.matches(".*\\d+\\s*[hm].*")) {
                detail.runtime = val;
            }
        }

        String trailer = HtmlUtils.firstMatch(P_TRAILER_LINK, html, 1);
        if (trailer.isEmpty()) {
            trailer = HtmlUtils.firstMatch(P_TRAILER_IFRAME, html, 1);
        }
        detail.trailerUrl = trailer;

        String watchConfigJson = HtmlUtils.firstMatch(P_WATCH_CONFIG, html, 1);
        if (!watchConfigJson.isEmpty()) {
            try {
                JSONObject cfg = new JSONObject(watchConfigJson);
                if (item.titleId <= 0) {
                    item.titleId = cfg.optLong("titleId", 0);
                }
                detail.currentSeason = cfg.optInt("season", 1);
                detail.currentEpisode = cfg.optInt("episode", 1);
                JSONArray srvArr = cfg.optJSONArray("initialServers");
                if (srvArr != null) {
                    for (int i = 0; i < srvArr.length(); i++) {
                        ServerSource src = ServerSource.fromJson(srvArr.optJSONObject(i));
                        if (src != null) {
                            detail.servers.add(src);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }

        String seasonSel = HtmlUtils.firstMatch(P_SEASON_SELECT, html, 1);
        if (!seasonSel.isEmpty()) {
            Matcher optM = P_OPTION.matcher(seasonSel);
            while (optM.find()) {
                try {
                    int num = Integer.parseInt(optM.group(1));
                    String label = HtmlUtils.text(optM.group(2));
                    detail.seasons.add(new SeasonInfo(num, label));
                } catch (NumberFormatException ignored) {
                }
            }
        }

        parseEpisodes(html, detail);

        Matcher castM = P_CAST_CARD.matcher(html);
        while (castM.find()) {
            String href = castM.group(1);
            String body = castM.group(2);
            String img = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_IMG_SRC, body, 1), "w185");
            String name = HtmlUtils.text(HtmlUtils.firstMatch(P_CAST_NAME, body, 1));
            String role = HtmlUtils.text(HtmlUtils.firstMatch(P_CAST_ROLE, body, 1));
            if (!name.isEmpty()) {
                detail.cast.add(new CastMember(name, role, img, href));
            }
        }

        Matcher recM = P_REC_CARD.matcher(html);
        while (recM.find()) {
            TitleItem rec = new TitleItem();
            rec.url = recM.group(1);
            rec.title = HtmlUtils.unescape(recM.group(2));
            rec.poster = TitleItem.fixImageUrl(recM.group(3), "w342");
            rec.type = rec.url.contains("/series/") ? "tv" : "movie";
            rec.titleId = extractTrailingId(rec.url);
            if (!rec.title.isEmpty()) {
                detail.related.add(rec);
            }
        }

        return detail;
    }

    private void parseEpisodes(String html, TitleDetail detail) {
        String marker = "id=\"ep-item-";
        int idx = html.indexOf(marker);
        while (idx >= 0) {
            int next = html.indexOf(marker, idx + marker.length());
            String chunk = next > idx
                    ? html.substring(idx, next)
                    : html.substring(idx, Math.min(html.length(), idx + 3200));
            int endQuote = chunk.indexOf('"', marker.length());
            if (endQuote > marker.length()) {
                String se = chunk.substring(marker.length(), endQuote);
                String[] parts = se.split("-");
                if (parts.length == 2) {
                    try {
                        EpisodeItem ep = new EpisodeItem();
                        ep.season = Integer.parseInt(parts[0]);
                        ep.episode = Integer.parseInt(parts[1]);
                        ep.url = HtmlUtils.firstMatch(P_HREF, chunk, 1);
                        ep.stillUrl = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_IMG_SRC, chunk, 1), "w500");
                        ep.runtime = HtmlUtils.text(HtmlUtils.firstMatch(P_EP_TIME, chunk, 1));
                        ep.name = HtmlUtils.text(HtmlUtils.firstMatch(P_EP_NAME, chunk, 1));
                        ep.overview = HtmlUtils.text(HtmlUtils.firstMatch(P_EP_DESC, chunk, 1));
                        if (!ep.url.isEmpty()) {
                            detail.episodes.add(ep);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            idx = next;
        }
    }

    public List<TitleItem> extractPosterCards(String html) {
        List<TitleItem> list = new ArrayList<TitleItem>();
        Matcher m = P_POSTER_CARD.matcher(html);
        while (m.find()) {
            String card = m.group(1);
            TitleItem item = parseSaveTitleAttr(card);
            if (item == null) {
                item = new TitleItem();
                item.url = HtmlUtils.firstMatch(P_HREF, card, 1);
                item.poster = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_IMG_SRC, card, 1), "w500");
                item.type = item.url.contains("/series/") ? "tv" : "movie";
                item.titleId = extractTrailingId(item.url);
                int capIdx = card.indexOf("poster-caption");
                if (capIdx > 0) {
                    item.title = HtmlUtils.text(card.substring(capIdx, Math.min(card.length(), capIdx + 350)));
                }
            }
            String rat = HtmlUtils.text(HtmlUtils.firstMatch(P_POSTER_RATING, card, 1))
                    .replace("★", "").trim();
            if (!rat.isEmpty()) {
                item.rating = rat;
            }
            if (!item.title.isEmpty() && !item.url.isEmpty()) {
                item.source = "mm";
                list.add(item);
            }
        }
        rememberCatalog(list);
        return list;
    }

    private TitleItem parseSaveTitleAttr(String html) {
        String raw = HtmlUtils.firstMatch(P_SAVE_TITLE, html, 1);
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return TitleItem.fromJson(new JSONObject(HtmlUtils.unescape(raw)));
        } catch (Exception e) {
            return null;
        }
    }

    private List<TitleItem> parseDiscoverArray(JSONArray arr) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            TitleItem item = TitleItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }

    private static void parseEpisodeBadge(String badge, TitleItem item) {
        Matcher m = Pattern.compile("S(\\d+)\\s*·\\s*E(\\d+)").matcher(badge);
        if (m.find()) {
            try {
                item.season = Integer.parseInt(m.group(1));
                item.episode = Integer.parseInt(m.group(2));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static long extractTrailingId(String url) {
        if (url == null) {
            return 0;
        }
        Matcher m = Pattern.compile("-(\\d+)(?:[/?#]|$)").matcher(url);
        if (m.find()) {
            try {
                return Long.parseLong(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    // --- User Cloud Account & Sync Endpoints ---

    public void ensureCsrf() throws IOException {
        if (http.getCookieStore().getCookie("mm_user_csrf").isEmpty()) {
            http.get("/login");
        }
    }

    public JSONObject login(String identifier, String password, JSONObject localPayload) throws IOException {
        ensureCsrf();
        JSONObject payload = new JSONObject();
        try {
            payload.put("identifier", identifier);
            payload.put("password", password);
            if (localPayload != null) {
                payload.put("local_data", localPayload);
            }
        } catch (Exception ignored) {
        }
        return http.postJson("/api/user/login", payload);
    }

    public JSONObject pairClaim(String code, JSONObject localPayload) throws IOException {
        ensureCsrf();
        JSONObject payload = new JSONObject();
        try {
            payload.put("code", code);
            if (localPayload != null) {
                payload.put("local_data", localPayload);
            }
        } catch (Exception ignored) {
        }
        return http.postJson("/api/user/pair_claim", payload);
    }

    public JSONObject fetchMe() throws IOException {
        return http.getJson("/api/user/me");
    }

    public void logout() {
        try {
            http.postJson("/api/user/logout", new JSONObject());
        } catch (Exception ignored) {
        }
        http.getCookieStore().clearSession();
    }

    public void toggleWatchlistRemote(long titleId, boolean state) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("title_id", titleId);
            payload.put("state", state);
            http.postJson("/api/user/watchlist_toggle", payload);
        } catch (Exception ignored) {
        }
    }

    public void toggleFavoriteRemote(long titleId, boolean state) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("title_id", titleId);
            payload.put("state", state);
            http.postJson("/api/user/favorite_toggle", payload);
        } catch (Exception ignored) {
        }
    }

    public void syncHistoryRemote(long titleId, int season, int episode, int timeSec, int durationSec) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("title_id", titleId);
            payload.put("season", season);
            payload.put("episode", episode);
            payload.put("time", timeSec);
            payload.put("duration", durationSec);
            http.postJson("/api/user/history_sync", payload);
        } catch (Exception ignored) {
        }
    }

    public void syncWatchedRemote(long titleId, String key, boolean watched) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("title_id", titleId);
            JSONObject updates = new JSONObject();
            updates.put(key, watched);
            payload.put("watched_updates", updates);
            http.postJson("/api/user/history_sync", payload);
        } catch (Exception ignored) {
        }
    }

    public void removeHistoryRemote(long titleId, boolean clearAll) {
        JSONObject payload = new JSONObject();
        try {
            if (clearAll) {
                payload.put("clear_all", true);
            } else {
                payload.put("title_id", titleId);
            }
            http.postJson("/api/user/history_remove", payload);
        } catch (Exception ignored) {
        }
    }

    public JSONObject togglePlaylistItemRemote(long playlistId, long titleId) throws IOException {
        JSONObject payload = new JSONObject();
        try {
            payload.put("playlist_id", playlistId);
            payload.put("title_id", titleId);
            payload.put("mode", "toggle");
        } catch (Exception ignored) {
        }
        return http.postJson("/api/user/playlist_item", payload);
    }

    public JSONObject createPlaylistRemote(String name, long initialTitleId) throws IOException {
        JSONObject payload = new JSONObject();
        try {
            payload.put("name", name);
            if (initialTitleId > 0) {
                payload.put("initial_title_id", initialTitleId);
            }
        } catch (Exception ignored) {
        }
        return http.postJson("/api/user/playlist_create", payload);
    }
}
