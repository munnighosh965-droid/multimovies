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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Scraper & Pingora search client for HDHub4u (e.g. https://new17.hdhub4u.cl). */
public class HdHub4uApi {

    public interface BaseUrlProvider {
        String getBaseUrl();
    }

    private static final long HDHUB_ID_OFFSET = 1_000_000_000L;
    private static final String PINGORA_SEARCH_URL =
            "https://search.pingora.fyi/collections/post/documents/search";

    private static final Pattern P_THUMB_LI = Pattern.compile(
            "<li class=\"thumb[^\"]*\">(.*?)</li>", Pattern.DOTALL);
    private static final Pattern P_HREF = Pattern.compile("href=\"([^\"]+)\"");
    private static final Pattern P_IMG_SRC = Pattern.compile("<img[^>]+src=\"([^\"]+)\"");
    private static final Pattern P_POST_ID = Pattern.compile("post-id=\"(\\d+)\"");
    private static final Pattern P_ALT = Pattern.compile("alt=\"([^\"]+)\"");
    private static final Pattern P_ARIA = Pattern.compile("aria-label=\"([^\"]+)\"");

    private static final Pattern P_YEAR = Pattern.compile("\\((19\\d{2}|20\\d{2})\\)");
    private static final Pattern P_SEASON_NUM = Pattern.compile("Season\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern P_H1 = Pattern.compile("<h1[^>]*>(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern P_PAGE_NUM = Pattern.compile(">(\\d+)</a>");

    private static final Pattern P_PAGE_META_GENRE = Pattern.compile(
            "<a[^>]+href=\"/category/[^\"]+\"[^>]*>.*?<em[^>]*>(.*?)</em>", Pattern.DOTALL);
    private static final Pattern P_HDPLAY = Pattern.compile(
            "href=\"(https?://(?:www\\.)?hdplay4u\\.tv/[^\"]+)\"");
    private static final Pattern P_HDSTREAM = Pattern.compile(
            "href=\"(https?://(?:www\\.)?hdstream4u\\.com/[^\"]+)\"");
    private static final Pattern P_EP_BLOCK = Pattern.compile(
            "EPiSODE\\s*(\\d+)(.*?)(?=EPiSODE\\s*\\d+|<h2|<h3[^>]*>\\s*<span[^>]*>\\s*[:\\[]|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern P_EP_FROM_URL = Pattern.compile("/s-(\\d+)/ep-(\\d+)");

    private final HttpClient http;
    private final BaseUrlProvider baseUrlProvider;

    public HdHub4uApi(HttpClient http, BaseUrlProvider baseUrlProvider) {
        this.http = http;
        this.baseUrlProvider = baseUrlProvider;
    }

    public String getBaseUrl() {
        String raw = baseUrlProvider != null ? baseUrlProvider.getBaseUrl() : "https://new17.hdhub4u.cl";
        if (raw == null || raw.trim().isEmpty()) {
            return "https://new17.hdhub4u.cl";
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

    private Map<String, String> siteHeaders() {
        Map<String, String> h = new HashMap<String, String>();
        String base = getBaseUrl();
        h.put("Origin", base);
        h.put("Referer", base + "/");
        return h;
    }

    public HomeFeed fetchHome() throws IOException {
        String base = getBaseUrl();
        String homeHtml = http.getExternal(base + "/", siteHeaders());
        List<TitleItem> latest = parseThumbCards(homeHtml);

        HomeFeed feed = new HomeFeed();
        int heroLimit = Math.min(8, latest.size());
        for (int i = 0; i < heroLimit; i++) {
            TitleItem src = latest.get(i);
            TitleItem hero = new TitleItem();
            hero.titleId = src.titleId;
            hero.title = src.title;
            hero.url = src.url;
            hero.type = src.type;
            hero.year = src.year;
            hero.quality = src.quality;
            hero.poster = src.poster;
            hero.backdrop = src.poster;
            hero.overview = src.overview;
            hero.label = "HDHUB4U LATEST";
            hero.source = "hdhub4u";
            feed.heroSlides.add(hero);
        }

        feed.networks.add(new HomeFeed.NetworkBadge("Netflix", "/category/netflix/", 0xFFE50914));
        feed.networks.add(new HomeFeed.NetworkBadge("Prime Video", "/category/amazon-prime-video/", 0xFF00A8E1));
        feed.networks.add(new HomeFeed.NetworkBadge("JioHotstar", "/category/jiohotstar/", 0xFF1F80E0));
        feed.networks.add(new HomeFeed.NetworkBadge("Crunchyroll", "/category/crunchyroll/", 0xFFF47521));
        feed.networks.add(new HomeFeed.NetworkBadge("Bollywood", "/category/bollywood-movies/", 0xFFE94B8B));
        feed.networks.add(new HomeFeed.NetworkBadge("Hollywood", "/category/hollywood-movies/", 0xFF2563EB));
        feed.networks.add(new HomeFeed.NetworkBadge("South Hindi", "/category/south-hindi-movies/", 0xFF10B981));
        feed.networks.add(new HomeFeed.NetworkBadge("Web Series", "/category/category/web-series/", 0xFF8B5CF6));

        if (!latest.isEmpty()) {
            HomeFeed.Shelf sLatest = new HomeFeed.Shelf("NEW ON HDHUB4U", "Latest Releases", "/");
            sLatest.items.addAll(latest.subList(0, Math.min(20, latest.size())));
            feed.shelves.add(sLatest);
        }

        addCategoryShelf(feed, "BOLLYWOOD", "Bollywood Movies", "/category/bollywood-movies/");
        addCategoryShelf(feed, "HOLLYWOOD & DUAL AUDIO", "Hollywood Movies", "/category/hollywood-movies/");
        addCategoryShelf(feed, "BINGE SERIES", "Web Series", "/category/category/web-series/");

        return feed;
    }

    private void addCategoryShelf(HomeFeed feed, String kicker, String title, String path) {
        try {
            String html = http.getExternal(getBaseUrl() + path, siteHeaders());
            List<TitleItem> items = parseThumbCards(html);
            if (!items.isEmpty()) {
                HomeFeed.Shelf shelf = new HomeFeed.Shelf(kicker, title, path);
                shelf.items.addAll(items.subList(0, Math.min(15, items.size())));
                feed.shelves.add(shelf);
            }
        } catch (Exception ignored) {
        }
    }

    public CatalogPage fetchCatalog(String path, int page) throws IOException {
        String clean = (path == null || path.isEmpty()) ? "/" : path;
        if (!clean.startsWith("/")) {
            clean = "/" + clean;
        }
        String url;
        if (page <= 1) {
            url = getBaseUrl() + clean;
        } else {
            String basePath = clean.endsWith("/") ? clean : (clean + "/");
            url = getBaseUrl() + basePath + "page/" + page + "/";
        }

        String html = http.getExternal(url, siteHeaders());
        CatalogPage result = new CatalogPage();
        result.currentPage = page;
        result.items.addAll(parseThumbCards(html));

        int maxPage = page;
        int pIdx = html.indexOf("<ul class=\"pagination");
        if (pIdx >= 0) {
            String pag = html.substring(pIdx, Math.min(html.length(), pIdx + 1200));
            Matcher pm = P_PAGE_NUM.matcher(pag);
            while (pm.find()) {
                try {
                    int n = Integer.parseInt(pm.group(1));
                    if (n > maxPage) {
                        maxPage = n;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            result.hasNext = pag.contains("next page-numbers") || page < maxPage;
        }
        result.totalPages = Math.max(page, maxPage);
        return result;
    }

    public List<TitleItem> search(String query) throws IOException {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) {
            return fetchRecentSuggestions();
        }
        String url = PINGORA_SEARCH_URL
                + "?q=" + URLEncoder.encode(q, "UTF-8")
                + "&query_by=post_title,category,stars,director,imdb_id"
                + "&query_by_weights=4,2,2,2,4"
                + "&sort_by=sort_by_date:desc"
                + "&limit=24&highlight_fields=none&use_cache=true&page=1";
        JSONObject res = http.getJsonExternal(url, siteHeaders());
        JSONArray hits = res.optJSONArray("hits");
        List<TitleItem> out = new ArrayList<TitleItem>();
        if (hits != null) {
            for (int i = 0; i < hits.length(); i++) {
                JSONObject doc = hits.optJSONObject(i) != null
                        ? hits.optJSONObject(i).optJSONObject("document") : null;
                if (doc == null) {
                    continue;
                }
                String rawTitle = HtmlUtils.unescape(doc.optString("post_title", ""));
                String link = doc.optString("permalink", "");
                String thumb = doc.optString("post_thumbnail", "");
                long rawId = parseLongSafe(doc.optString("id", "0"));
                TitleItem item = buildItem(rawId, rawTitle, link, thumb);
                if (item != null) {
                    out.add(item);
                }
            }
        }
        return out;
    }

    public List<TitleItem> fetchRecentSuggestions() throws IOException {
        String html = http.getExternal(getBaseUrl() + "/", siteHeaders());
        List<TitleItem> items = parseThumbCards(html);
        return items.size() > 18 ? new ArrayList<TitleItem>(items.subList(0, 18)) : items;
    }

    public TitleItem discoverSurprise() throws IOException {
        List<TitleItem> items = fetchRecentSuggestions();
        if (items.isEmpty()) {
            return null;
        }
        return items.get(new Random().nextInt(items.size()));
    }

    public TitleDetail fetchDetail(String pathOrUrl) throws IOException {
        String reqUrl = pathOrUrl;
        if (reqUrl == null || reqUrl.isEmpty()) {
            throw new IOException("Empty URL");
        }
        if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) {
            reqUrl = getBaseUrl() + (reqUrl.startsWith("/") ? reqUrl : ("/" + reqUrl));
        }

        String html = http.getExternal(reqUrl, siteHeaders());
        TitleDetail detail = new TitleDetail();

        String rawHeading = HtmlUtils.text(HtmlUtils.firstMatch(P_H1, html, 1));
        long postId = parseLongSafe(HtmlUtils.firstMatch(P_POST_ID, html, 1));
        String poster = "";
        int pbStart = html.indexOf("class=\"page-body\"");
        int dlStart = html.indexOf(": DOWNLOAD LINKS :");
        String infoChunk = pbStart >= 0
                ? html.substring(pbStart, dlStart > pbStart ? dlStart : Math.min(html.length(), pbStart + 4500))
                : "";
        if (!infoChunk.isEmpty()) {
            poster = HtmlUtils.firstMatch(P_IMG_SRC, infoChunk, 1);
        }
        if (poster.isEmpty()) {
            poster = HtmlUtils.firstMatch(P_IMG_SRC, html, 1);
        }

        String relPath = toRelativePath(reqUrl);
        TitleItem item = buildItem(postId, rawHeading, relPath, poster);
        if (item == null) {
            item = new TitleItem();
            item.title = rawHeading;
            item.url = relPath;
            item.poster = poster;
            item.backdrop = poster;
            item.source = "hdhub4u";
        }
        detail.item = item;

        // Genres from page-meta
        int metaIdx = html.indexOf("class=\"page-meta\"");
        if (metaIdx >= 0) {
            String metaChunk = html.substring(metaIdx, Math.min(html.length(), metaIdx + 1800));
            Matcher gm = P_PAGE_META_GENRE.matcher(metaChunk);
            List<String> gs = new ArrayList<String>();
            while (gm.find()) {
                String g = HtmlUtils.text(gm.group(1));
                if (!g.isEmpty()) {
                    gs.add(g);
                }
            }
            StringBuilder gsb = new StringBuilder();
            for (int i = 0; i < gs.size(); i++) {
                if (i > 0) gsb.append(" • ");
                gsb.append(gs.get(i));
            }
            detail.genres = gsb.toString();
        } else {
            detail.genres = "";
        }

        // Structured metadata in page-body
        String plainInfo = HtmlUtils.text(infoChunk);
        String imdbRat = extractLabelValue(plainInfo, "iMDB Rating:", "Genre:");
        if (imdbRat.isEmpty()) {
            imdbRat = HtmlUtils.firstMatch(Pattern.compile("iMDB Rating:\\s*([0-9.]+)", Pattern.CASE_INSENSITIVE), plainInfo, 1);
        }
        if (!imdbRat.isEmpty()) {
            item.rating = imdbRat.replace("/10", "").trim();
        }

        String starsRaw = extractLabelValue(plainInfo, "Stars:", "Director:");
        if (starsRaw.isEmpty()) {
            starsRaw = extractLabelValue(plainInfo, "Stars:", "Language:");
        }
        if (!starsRaw.isEmpty()) {
            for (String s : starsRaw.split(",")) {
                String name = s.trim();
                if (!name.isEmpty()) {
                    detail.cast.add(new CastMember(name, "Cast", "", ""));
                }
            }
        }

        String director = extractLabelValue(plainInfo, "Director:", "Language:");
        String lang = extractLabelValue(plainInfo, "Language:", "Quality:");
        StringBuilder ov = new StringBuilder(rawHeading);
        if (!lang.isEmpty()) ov.append("\n\nAudio: ").append(lang);
        if (!director.isEmpty()) ov.append("\nDirector: ").append(director);
        detail.overview = ov.toString().trim();
        item.overview = detail.overview;

        // Extract Episodes or Movie Watch Servers
        String linksZone = dlStart >= 0
                ? html.substring(dlStart, Math.min(html.length(), dlStart + 35000))
                : (pbStart >= 0 ? html.substring(pbStart) : html);

        parseEpisodesOrMovieServers(linksZone, detail, item);

        if (!detail.episodes.isEmpty()) {
            item.type = "tv";
            int seasonNum = detail.episodes.get(0).season;
            detail.currentSeason = seasonNum;
            detail.currentEpisode = detail.episodes.get(0).episode;
            detail.seasons.add(new SeasonInfo(seasonNum, "Season " + seasonNum + " · " + detail.episodes.size() + " episodes"));
        }

        return detail;
    }

    private void parseEpisodesOrMovieServers(String zone, TitleDetail detail, TitleItem item) {
        // First check series episodes: "EPiSODE 1 ... hdplay4u.tv/... ... hdstream4u.com/..."
        Map<Integer, EpisodeItem> epMap = new LinkedHashMap<Integer, EpisodeItem>();

        Matcher epBlockM = P_EP_BLOCK.matcher(zone);
        while (epBlockM.find()) {
            int epNum = (int) parseLongSafe(epBlockM.group(1));
            if (epNum <= 0) {
                continue;
            }
            String chunk = epBlockM.group(2);
            EpisodeItem ep = epMap.get(epNum);
            if (ep == null) {
                ep = new EpisodeItem();
                ep.season = Math.max(1, parseSeasonFromTitle(item.title));
                ep.episode = epNum;
                ep.name = "Episode " + epNum;
                ep.stillUrl = item.poster;
                ep.url = item.url;
                epMap.put(epNum, ep);
            }
            addServersFromChunk(chunk, ep.episodeServers, ep);
        }

        if (!epMap.isEmpty()) {
            for (EpisodeItem ep : epMap.values()) {
                if (!ep.episodeServers.isEmpty()) {
                    detail.episodes.add(ep);
                }
            }
            if (!detail.episodes.isEmpty()) {
                detail.servers.addAll(detail.episodes.get(0).episodeServers);
                return;
            }
        }

        // Fallback: check direct series episode URLs anywhere in zone
        Matcher hdPlayM = P_HDPLAY.matcher(zone);
        while (hdPlayM.find()) {
            String u = hdPlayM.group(1);
            Matcher sem = P_EP_FROM_URL.matcher(u);
            if (sem.find()) {
                int sNum = (int) parseLongSafe(sem.group(1));
                int eNum = (int) parseLongSafe(sem.group(2));
                EpisodeItem ep = epMap.get(eNum);
                if (ep == null) {
                    ep = new EpisodeItem();
                    ep.season = Math.max(1, sNum);
                    ep.episode = eNum;
                    ep.name = "Episode " + eNum;
                    ep.stillUrl = item.poster;
                    ep.url = item.url;
                    epMap.put(eNum, ep);
                }
                addUniqueServer(ep.episodeServers, "hdplay4u", "HDPlay4u", u);
            } else {
                addUniqueServer(detail.servers, "hdplay4u", "HDPlay4u", u);
            }
        }

        Matcher hdStreamM = P_HDSTREAM.matcher(zone);
        while (hdStreamM.find()) {
            addUniqueServer(detail.servers, "hdstream4u", "HDStream4u", hdStreamM.group(1));
        }

        if (!epMap.isEmpty() && detail.episodes.isEmpty()) {
            detail.episodes.addAll(epMap.values());
            if (!detail.episodes.isEmpty() && detail.servers.isEmpty()) {
                detail.servers.addAll(detail.episodes.get(0).episodeServers);
            }
        }
    }

    private void addServersFromChunk(String chunk, List<ServerSource> out, EpisodeItem ep) {
        Matcher m1 = P_HDPLAY.matcher(chunk);
        if (m1.find()) {
            String u = m1.group(1);
            Matcher sem = P_EP_FROM_URL.matcher(u);
            if (sem.find()) {
                ep.season = Math.max(1, (int) parseLongSafe(sem.group(1)));
            }
            addUniqueServer(out, "hdplay4u", "HDPlay4u", u);
        }
        Matcher m2 = P_HDSTREAM.matcher(chunk);
        if (m2.find()) {
            addUniqueServer(out, "hdstream4u", "HDStream4u", m2.group(1));
        }
    }

    private static void addUniqueServer(List<ServerSource> list, String id, String name, String url) {
        if (url == null || url.isEmpty()) {
            return;
        }
        for (ServerSource s : list) {
            if (url.equals(s.url)) {
                return;
            }
        }
        ServerSource src = new ServerSource();
        src.id = id;
        src.name = name;
        src.type = "iframe";
        src.url = url;
        src.quality = "HD";
        list.add(src);
    }

    public List<TitleItem> parseThumbCards(String html) {
        List<TitleItem> list = new ArrayList<TitleItem>();
        Matcher m = P_THUMB_LI.matcher(html);
        while (m.find()) {
            String block = m.group(1);
            String href = HtmlUtils.firstMatch(P_HREF, block, 1);
            String img = HtmlUtils.firstMatch(P_IMG_SRC, block, 1);
            long postId = parseLongSafe(HtmlUtils.firstMatch(P_POST_ID, block, 1));
            String rawTitle = HtmlUtils.unescape(HtmlUtils.firstMatch(P_ALT, block, 1));
            if (rawTitle.isEmpty()) {
                rawTitle = HtmlUtils.unescape(HtmlUtils.firstMatch(P_ARIA, block, 1));
            }
            if (rawTitle.isEmpty()) {
                rawTitle = HtmlUtils.text(block);
            }
            TitleItem item = buildItem(postId, rawTitle, toRelativePath(href), img);
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    private TitleItem buildItem(long postId, String rawTitle, String relPath, String posterUrl) {
        if (rawTitle == null || rawTitle.isEmpty() || relPath == null || relPath.isEmpty()) {
            return null;
        }
        TitleItem item = new TitleItem();
        item.source = "hdhub4u";
        item.url = relPath;
        item.titleId = postId > 0
                ? (HDHUB_ID_OFFSET + postId)
                : (HDHUB_ID_OFFSET + Math.abs((long) relPath.hashCode()));
        item.poster = posterUrl != null ? posterUrl : "";
        item.backdrop = item.poster;
        item.overview = rawTitle;

        String yr = HtmlUtils.firstMatch(P_YEAR, rawTitle, 1);
        item.year = yr;

        String lower = rawTitle.toLowerCase(Locale.US);
        if (lower.contains("season") || lower.contains("episode") || lower.contains("series") || lower.contains("s01")) {
            item.type = "tv";
        } else {
            item.type = "movie";
        }

        if (lower.contains("4k") || lower.contains("2160p")) {
            item.quality = "4K";
        } else if (lower.contains("1080p")) {
            item.quality = "1080p";
        } else if (lower.contains("720p")) {
            item.quality = "720p";
        }

        item.title = cleanTitle(rawTitle);
        return item;
    }

    private static String cleanTitle(String raw) {
        String s = raw.trim();
        int bracket = s.indexOf('[');
        if (bracket > 2) {
            s = s.substring(0, bracket).trim();
        }
        s = s.replaceAll("\\s+(?:DS4K|WEB-DL|WEBRip|BluRay|HDRip|HDTS|PreDVD|HDCAM|DVDScr).*$", "");
        s = s.replaceAll("\\s*\\|\\s*(?:Full Movie|All Episodes|NF Series).*$", "");
        s = s.replaceAll("\\s*\\((19\\d{2}|20\\d{2})\\)\\s*$", "");
        return s.trim();
    }

    private static int parseSeasonFromTitle(String title) {
        String n = HtmlUtils.firstMatch(P_SEASON_NUM, title != null ? title : "", 1);
        int val = (int) parseLongSafe(n);
        return val > 0 ? val : 1;
    }

    private String toRelativePath(String href) {
        if (href == null || href.isEmpty()) {
            return "";
        }
        String base = getBaseUrl();
        if (href.startsWith(base)) {
            return href.substring(base.length());
        }
        if (href.startsWith("http://") || href.startsWith("https://")) {
            int idx = href.indexOf('/', 8);
            return idx > 0 ? href.substring(idx) : "/";
        }
        return href.startsWith("/") ? href : ("/" + href);
    }

    private static String extractLabelValue(String text, String startLabel, String nextLabel) {
        int i = text.indexOf(startLabel);
        if (i < 0) {
            return "";
        }
        int s = i + startLabel.length();
        int end = nextLabel != null ? text.indexOf(nextLabel, s) : -1;
        if (end < 0) {
            end = Math.min(text.length(), s + 160);
        }
        return text.substring(s, end).trim();
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0L;
        }
    }
}
