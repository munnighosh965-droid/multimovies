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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Scraper & direct stream resolver for MovieNation (https://movienation.bond). */
public class MovieNationApi {

    public interface BaseUrlProvider {
        String getBaseUrl();
    }

    public static final String DEFAULT_BASE_URL = "https://movienation.bond";
    private static final String DEFAULT_BOLLYDRIVE = "https://bollydrive.bond";
    private static final String DEFAULT_IMDB_PLAY = "https://salov447hev.com/play/";
    private static final long MOVIENATION_ID_OFFSET = 2_000_000_000L;
    private static final long HEALTH_CACHE_MS = 10 * 60 * 1000L;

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

    private final HttpClient http;
    private final BaseUrlProvider baseUrlProvider;
    private volatile StreamConfig cachedConfig;

    public MovieNationApi(HttpClient http, BaseUrlProvider baseUrlProvider) {
        this.http = http;
        this.baseUrlProvider = baseUrlProvider;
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
        return trimmed;
    }

    private Map<String, String> siteHeaders() {
        Map<String, String> h = new HashMap<String, String>();
        String base = getBaseUrl();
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
        String base = getBaseUrl();
        String homeHtml = http.getExternal(base + "/", siteHeaders());
        List<TitleItem> latest = parseCards(homeHtml, base);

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

        addCategoryShelf(feed, "HOLLYWOOD HINDI", "Hollywood Hindi Dubbed", "/hollywood-hindi-movies/", base);
        addCategoryShelf(feed, "BINGE SERIES", "Web Series & Originals", "/web-series/", base);
        addCategoryShelf(feed, "INDIAN CINEMA", "Bollywood Releases", "/bollywood-movies/", base);
        return feed;
    }

    private void addCategoryShelf(HomeFeed feed, String kicker, String title, String path, String base) {
        try {
            String html = http.getExternal(buildPageUrl(base, path, 1), siteHeaders());
            List<TitleItem> items = parseCards(html, base);
            if (!items.isEmpty()) {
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
        String base = getBaseUrl();
        int safePage = Math.max(1, page);
        String url = buildPageUrl(base, path, safePage);
        String html = http.getExternal(url, siteHeaders());

        CatalogPage out = new CatalogPage();
        out.currentPage = safePage;
        out.items.addAll(parseCards(html, base));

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
        String base = getBaseUrl();
        String html = http.getExternal(base + "/", siteHeaders());
        List<TitleItem> list = parseCards(html, base);
        return list.size() > 24 ? new ArrayList<TitleItem>(list.subList(0, 24)) : list;
    }

    public List<TitleItem> search(String query) throws IOException {
        if (query == null || query.trim().isEmpty()) {
            return new ArrayList<TitleItem>();
        }
        String base = getBaseUrl();
        String encoded = URLEncoder.encode(query.trim(), "UTF-8");
        String form = "do=search&subaction=search&full_search=0&search_start=0&result_from=1&story=" + encoded;
        String html = http.postFormExternal(base + "/", form, siteHeaders());
        return parseCards(html, base);
    }

    public TitleItem discoverSurprise() throws IOException {
        int page = 1 + new Random().nextInt(3);
        CatalogPage cat = fetchCatalog("/", page);
        if (cat.items.isEmpty()) {
            return null;
        }
        return cat.items.get(new Random().nextInt(cat.items.size()));
    }

    public TitleDetail fetchDetail(String pathOrUrl) throws IOException {
        String base = getBaseUrl();
        String targetUrl = resolveSiteUrl(base, pathOrUrl);
        String html = http.getExternal(targetUrl, siteHeaders());
        StreamConfig cfg = getStreamConfig();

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
        Matcher rateM = P_IMDB_RATING.matcher(stripTags(html));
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
        String plainHtml = stripTags(html);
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

        // IMDb ID from DLE_IMDB_ID
        String imdbId = "";
        Matcher imdbM = P_IMDB_VAR.matcher(html);
        if (imdbM.find()) {
            String candidate = imdbM.group(1).trim();
            if (candidate.startsWith("tt") && candidate.length() >= 6) {
                imdbId = candidate;
            }
        }

        // Check IMDb Instant Stream server (works for movies and season packs)
        ServerSource imdbServer = null;
        if (cfg.imdbEnabled && !imdbId.isEmpty()) {
            if (checkImdbPlayable(cfg.imdbCheckUrl, imdbId, base)) {
                imdbServer = new ServerSource();
                imdbServer.id = "mn_imdb";
                imdbServer.name = "Instant HD Stream";
                imdbServer.type = "iframe";
                imdbServer.url = cfg.imdbPlayUrl + imdbId;
                imdbServer.quality = "HD";
            }
        }

        // Scan BollyDrive /episodes/<hash> hubs & single /file/<id> links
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

        boolean isSeasonPack = item.isSeries() || !hubLinks.isEmpty() || hasSeasonZip;

        // 1) Web Series with individual episode hubs on BollyDrive
        if (!hubLinks.isEmpty()) {
            int seasonNum = parseSeasonFromTitle(rawH1);
            detail.currentSeason = seasonNum;
            detail.currentEpisode = 1;
            detail.seasons.add(new SeasonInfo(seasonNum, "Season " + seasonNum));

            TreeMap<Integer, Map<String, String>> epQualityMap = new TreeMap<Integer, Map<String, String>>();
            String[] qPriority = {"720", "1080", "480"};
            for (String q : qPriority) {
                String hubUrl = hubLinks.get(q);
                if (hubUrl == null) continue;
                parseEpisodeHub(hubUrl, q, epQualityMap);
            }
            // Fallback for any other quality label keys
            for (Map.Entry<String, String> entry : hubLinks.entrySet()) {
                String q = entry.getKey();
                if (!"720".equals(q) && !"1080".equals(q) && !"480".equals(q)) {
                    parseEpisodeHub(entry.getValue(), q, epQualityMap);
                }
            }

            boolean checkedFirstEpR2 = false;
            boolean firstEpR2Ready = false;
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
                    boolean ready = false;
                    if (!checkedFirstEpR2) {
                        checkedFirstEpR2 = true;
                        ready = checkR2Ready(cfg.r2ApiUrl, query);
                        firstEpR2Ready = ready;
                    }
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
        } else {
            // 2) Movie or Single-File Post
            Map<String, String> mergedIds = new LinkedHashMap<String, String>();
            for (String q : new String[]{"480", "720", "1080"}) {
                String id = normalFileIds.containsKey(q) ? normalFileIds.get(q) : hevcFileIds.get(q);
                if (id != null && !id.isEmpty()) {
                    mergedIds.put(q, id);
                }
            }

            ServerSource r2Server = null;
            boolean r2Ready = false;
            if (cfg.r2Enabled && !mergedIds.isEmpty() && !isSeasonPack) {
                String qStr = buildIdsQuery(mergedIds);
                if (!qStr.isEmpty()) {
                    r2Ready = checkR2Ready(cfg.r2ApiUrl, qStr);
                    if (r2Ready || cfg.r2DleUpload) {
                        r2Server = new ServerSource();
                        r2Server.id = "bd_r2";
                        r2Server.name = r2Ready ? "BollyDrive R2 HD" : "BollyDrive R2 (Prepare & Play)";
                        r2Server.type = "iframe";
                        r2Server.url = cfg.r2PlayUrl + "?" + qStr + "&q=auto";
                        r2Server.quality = bestQualityLabel(mergedIds);
                    }
                }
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

    private void parseEpisodeHub(String hubUrl, String qualityKey, TreeMap<Integer, Map<String, String>> epMap) {
        try {
            String hubHtml = http.getExternal(hubUrl, siteHeaders());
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

    private boolean checkR2Ready(String r2ApiUrl, String idsQuery) {
        try {
            String url = r2ApiUrl + "?action=prefetch&" + idsQuery + "&_t=" + System.currentTimeMillis();
            JSONObject obj = http.getJsonExternal(url, siteHeaders());
            String status = obj.optString("status", "");
            JSONArray sources = obj.optJSONArray("sources");
            return "ready".equalsIgnoreCase(status) && sources != null && sources.length() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean checkImdbPlayable(String imdbCheckBase, String imdbId, String base) {
        try {
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("Referer", base + "/");
            String body = http.getExternal(imdbCheckBase + imdbId, headers);
            return body != null && (body.contains("HDVBPlayer") || body.contains("player-") || body.contains("playerjs"));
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
