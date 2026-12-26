package com.multimovies.app.net;

import com.multimovies.app.model.HomeFeed;
import com.multimovies.app.model.ServerSource;
import com.multimovies.app.model.TitleDetail;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.model.SeasonInfo;
import com.multimovies.app.model.CastMember;
import com.multimovies.app.model.EpisodeItem;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses live HTML pages from cinehd.stream into native models. */
public class CinehdApi {

    private static final String BASE_URL = "https://cinehd.stream";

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

    private static final Pattern P_H2 = Pattern.compile("<h2>(.*?)</h2>", Pattern.DOTALL);
    private static final Pattern P_AMBIENT_IMG = Pattern.compile(
            "id=\"watchAmbientImage\"[^>]+src=\"([^\"]+)\"");
    private static final Pattern P_PAGE_OF = Pattern.compile("Page\\s+(\\d+)\\s+of\\s+(\\d+)");

    private final HttpClient http;

    public CinehdApi(HttpClient http) {
        this.http = http;
    }

    public HomeFeed fetchHome() throws IOException {
        String html = http.getExternal(BASE_URL + "/", null);
        HomeFeed feed = new HomeFeed();

        Matcher heroM = P_HERO_SLIDE.matcher(html);
        while (heroM.find()) {
            String block = heroM.group(1);
            TitleItem item = new TitleItem();
            item.backdrop = TitleItem.fixImageUrl(
                    HtmlUtils.firstMatch(P_BACKDROP_IMG, block, 1), "w1280");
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
            item.source = "cinehd";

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

        addHomeShelf(feed, html, "data-home-module=\"trending_shelf\"", "TRENDING NOW",
                "Featured selections", "/movies");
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

        // Network badges for CineHD
        feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/provider/netflix", 0xFFE50914));
        feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/provider/amazon-prime", 0xFF00A8E1));
        feed.networks.add(new HomeFeed.NetworkBadge("Jio Hotstar", "/provider/disney-hotstar", 0xFF1F80E0));
        feed.networks.add(new HomeFeed.NetworkBadge("Anime", "/genre/anime", 0xFFFF6B35));
        feed.networks.add(new HomeFeed.NetworkBadge("K-Drama", "/provider/k-drama", 0xFFE94B8B));
        feed.networks.add(new HomeFeed.NetworkBadge("Zee5", "/provider/zee-5", 0xFFA855F7));

        return feed;
    }

    public List<TitleItem> search(String query) throws IOException {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) return new ArrayList<TitleItem>();

        String encoded = URLEncoder.encode(q, "UTF-8");
        String url = BASE_URL + "/api/search?q=" + encoded + "&limit=30";
        JSONObject res = http.getJsonExternal(url, null);

        List<TitleItem> out = new ArrayList<TitleItem>();
        Set<Long> seen = new LinkedHashSet<Long>();
        appendSearchArray(res.optJSONArray("results"), out, seen);
        appendSearchArray(res.optJSONArray("movies"), out, seen);
        appendSearchArray(res.optJSONArray("tv_shows"), out, seen);
        appendSearchArray(res.optJSONArray("series"), out, seen);
        if (out.isEmpty()) {
            String html = http.getExternal(BASE_URL + "/search?q=" + encoded, null);
            out.addAll(extractPosterCards(html));
        }
        for (TitleItem item : out) {
            if (item.source == null || item.source.isEmpty()) item.source = "cinehd";
        }
        return out;
    }

    public TitleDetail fetchDetail(String path) throws IOException {
        String url = path.startsWith("http") ? path : BASE_URL + path;
        String html = http.getExternal(url, null);
        TitleDetail detail = new TitleDetail();

        TitleItem item = null;
        String watchItemJson = HtmlUtils.firstMatch(P_WATCH_ITEM, html, 1);
        if (!watchItemJson.isEmpty()) {
            try { item = TitleItem.fromJson(new JSONObject(watchItemJson)); } catch (Exception ignored) {}
        }
        if (item == null) {
            item = new TitleItem();
            item.url = path;
        }
        String h1 = HtmlUtils.text(HtmlUtils.firstMatch(P_DETAIL_TITLE, html, 1));
        if (!h1.isEmpty()) item.title = h1;
        if (item.backdrop.isEmpty()) {
            String amb = HtmlUtils.firstMatch(P_AMBIENT_IMG, html, 1);
            item.backdrop = TitleItem.fixImageUrl(amb, "w1280");
        }
        item.source = "cinehd";
        detail.item = item;

        detail.genres = HtmlUtils.text(HtmlUtils.firstMatch(P_DETAIL_GENRES, html, 1));
        detail.overview = HtmlUtils.text(HtmlUtils.firstMatch(P_DETAIL_OVERVIEW, html, 1));
        item.overview = detail.overview;

        String metaHtml = HtmlUtils.firstMatch(P_DETAIL_META, html, 1);
        if (!metaHtml.isEmpty()) {
            Matcher pillM = P_META_PILL.matcher(metaHtml);
            while (pillM.find()) {
                String cls = pillM.group(1);
                String val = HtmlUtils.text(pillM.group(2));
                if (cls.contains("cinejoy-badge-hd")) item.quality = val;
                else if (cls.contains("cinejoy-badge-cert")) detail.cert = val;
                else if (cls.contains("cinejoy-score-pill"))
                    item.rating = val.replace("★", "").replace("TMDb", "").trim();
                else if (val.matches("^\\d{4}.*")) item.year = val;
                else if (val.matches(".*\\d+\\s*[hm].*")) detail.runtime = val;
            }
        }

        String trailer = HtmlUtils.firstMatch(P_TRAILER_LINK, html, 1);
        if (!trailer.isEmpty()) detail.trailerUrl = trailer;

        String watchConfigJson = HtmlUtils.firstMatch(P_WATCH_CONFIG, html, 1);
        if (!watchConfigJson.isEmpty()) {
            try {
                JSONObject cfg = new JSONObject(watchConfigJson);
                if (item.titleId <= 0) item.titleId = cfg.optLong("titleId", 0);
                detail.currentSeason = cfg.optInt("season", 1);
                detail.currentEpisode = cfg.optInt("episode", 1);
                JSONArray srvArr = cfg.optJSONArray("initialServers");
                if (srvArr != null) {
                    for (int i = 0; i < srvArr.length(); i++) {
                        ServerSource src = ServerSource.fromJson(srvArr.optJSONObject(i));
                        if (src != null) detail.servers.add(src);
                    }
                }
            } catch (Exception ignored) {}
        }

        String seasonSel = HtmlUtils.firstMatch(P_SEASON_SELECT, html, 1);
        if (!seasonSel.isEmpty()) {
            Matcher optM = P_OPTION.matcher(seasonSel);
            while (optM.find()) {
                try {
                    int num = Integer.parseInt(optM.group(1));
                    String label = HtmlUtils.text(optM.group(2));
                    detail.seasons.add(new SeasonInfo(num, label));
                } catch (NumberFormatException ignored) {}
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
            if (!name.isEmpty()) detail.cast.add(new CastMember(name, role, img, href));
        }

        Matcher recM = P_REC_CARD.matcher(html);
        while (recM.find()) {
            TitleItem rec = new TitleItem();
            rec.url = recM.group(1);
            rec.title = HtmlUtils.unescape(recM.group(2));
            rec.poster = TitleItem.fixImageUrl(recM.group(3), "w342");
            rec.type = rec.url.contains("/series/") ? "tv" : "movie";
            rec.titleId = extractTrailingId(rec.url);
            rec.source = "cinehd";
            if (!rec.title.isEmpty()) detail.related.add(rec);
        }
        return detail;
    }

    private void parseEpisodes(String html, TitleDetail detail) {
        String marker = "id=\"ep-item-";
        int idx = html.indexOf(marker);
        while (idx >= 0) {
            int next = html.indexOf(marker, idx + marker.length());
            String chunk = next > idx ? html.substring(idx, next)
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
                        if (!ep.url.isEmpty()) detail.episodes.add(ep);
                    } catch (NumberFormatException ignored) {}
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
                item.source = "cinehd";
                int capIdx = card.indexOf("poster-caption");
                if (capIdx > 0) {
                    item.title = HtmlUtils.text(card.substring(capIdx, Math.min(card.length(), capIdx + 350)));
                }
            }
            String rat = HtmlUtils.text(HtmlUtils.firstMatch(P_POSTER_RATING, card, 1))
                    .replace("★", "").trim();
            if (!rat.isEmpty()) item.rating = rat;
            if (!item.title.isEmpty() && !item.url.isEmpty()) {
                list.add(item);
            }
        }
        return list;
    }

    private void addHomeShelf(HomeFeed feed, String html, String marker, String kicker,
                              String title, String actionPath) {
        String section = sliceHomeModule(html, marker);
        if (section.isEmpty()) return;
        HomeFeed.Shelf shelf = new HomeFeed.Shelf(kicker, title, actionPath);
        shelf.items.addAll(extractPosterCards(section));
        if (!shelf.items.isEmpty()) feed.shelves.add(shelf);
    }

    public List<TitleItem> fetchCatalog(String path, int page) throws IOException {
        String url = BASE_URL + path + (path.contains("?") ? "&" : "?") + "page=" + page;
        String html = http.getExternal(url, null);
        return extractPosterCards(html);
    }

    public List<TitleItem> fetchCatalogByGenre(String genrePath, int page) throws IOException {
        String url = BASE_URL + genrePath + (genrePath.contains("?") ? "&" : "?") + "page=" + page;
        String html = http.getExternal(url, null);
        return extractPosterCards(html);
    }

    // Fetch top 10 trending movies as structured items.
    public List<TitleItem> fetchTop10Movies() throws IOException {
        String html = http.getExternal(BASE_URL + "/", null);
        String topBlock = sliceHomeModule(html, "data-home-module=\"top_rated\"");
        String moviesHtml = HtmlUtils.sliceSection(topBlock, "top-list-movies", "top-list-tv");
        List<TitleItem> out = new ArrayList<TitleItem>();
        extractTopList(moviesHtml, out);
        return out;
    }

    // Fetch top 10 trending TV series as structured items.
    public List<TitleItem> fetchTop10Series() throws IOException {
        String html = http.getExternal(BASE_URL + "/", null);
        String topBlock = sliceHomeModule(html, "data-home-module=\"top_rated\"");
        String tvHtml = HtmlUtils.sliceSection(topBlock, "top-list-tv", null);
        List<TitleItem> out = new ArrayList<TitleItem>();
        extractTopList(tvHtml, out);
        return out;
    }

    // Parse data-save-title attributes that contain JSON without relying on
    // the data-home-module markers, for catalog pages that lack them.
    public List<TitleItem> extractAllCards(String html) {
        List<TitleItem> list = new ArrayList<TitleItem>();
        Matcher m = P_POSTER_CARD.matcher(html);
        while (m.find()) {
            String card = m.group(1);
            TitleItem item = parseSaveTitleAttr(card);
            if (item == null) {
                item = new TitleItem();
                item.url = HtmlUtils.firstMatch(P_HREF, card, 1);
                if (item.url == null || item.url.isEmpty()) continue;
                item.poster = TitleItem.fixImageUrl(HtmlUtils.firstMatch(P_IMG_SRC, card, 1), "w500");
                item.type = item.url.contains("/series/") ? "tv" : "movie";
                item.titleId = extractTrailingId(item.url);
                item.source = "cinehd";
                int capIdx = card.indexOf("poster-caption");
                if (capIdx > 0) {
                    item.title = HtmlUtils.text(card.substring(capIdx, Math.min(card.length(), capIdx + 350)));
                }
            }
            String rat = HtmlUtils.text(HtmlUtils.firstMatch(P_POSTER_RATING, card, 1))
                    .replace("★", "").trim();
            if (!rat.isEmpty()) item.rating = rat;
            if (!item.title.isEmpty() && !item.url.isEmpty()) {
                list.add(item);
            }
        }
        return list;
    }

    private static String sliceHomeModule(String html, String marker) {
        int start = html.indexOf(marker);
        if (start < 0) return "";
        int next = html.indexOf("data-home-module=", start + marker.length());
        return next > start ? html.substring(start, next) : html.substring(start);
    }

    private void extractTopList(String block, List<TitleItem> out) {
        if (block.isEmpty()) return;
        Matcher liM = P_TOP_LI.matcher(block);
        while (liM.find() && out.size() < 10) {
            String li = liM.group(1);
            TitleItem item = parseSaveTitleAttr(li);
            if (item == null) continue;
            String rat = HtmlUtils.text(HtmlUtils.firstMatch(P_TOP_RATING, li, 1))
                    .replace("★", "").trim();
            if (!rat.isEmpty()) item.rating = rat;
            out.add(item);
        }
    }

    private void appendSearchArray(JSONArray arr, List<TitleItem> out, Set<Long> seen) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            TitleItem item = TitleItem.fromJson(arr.optJSONObject(i));
            if (item != null && (item.titleId <= 0 || seen.add(item.titleId))) {
                item.source = "cinehd";
                if (item.poster != null && item.poster.contains("/t/p/w185/")) {
                    item.poster = item.poster.replace("/t/p/w185/", "/t/p/w342/");
                }
                out.add(item);
            }
        }
    }

    private TitleItem parseSaveTitleAttr(String html) {
        String raw = HtmlUtils.firstMatch(P_SAVE_TITLE, html, 1);
        if (raw.isEmpty()) return null;
        try { return TitleItem.fromJson(new JSONObject(HtmlUtils.unescape(raw))); }
        catch (Exception e) { return null; }
    }

    private static long extractTrailingId(String url) {
        if (url == null) return 0;
        Matcher m = Pattern.compile("-(\\d+)(?:[/?#]|$)").matcher(url);
        if (m.find()) {
            try { return Long.parseLong(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return 0;
    }
}
