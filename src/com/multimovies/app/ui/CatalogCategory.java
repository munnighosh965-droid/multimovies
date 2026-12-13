package com.multimovies.app.ui;

import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.CatalogPage;
import com.multimovies.app.model.SourceCatalog;
import com.multimovies.app.model.TitleItem;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

enum CatalogCategory {
    ALL("All", "/catalog", "/", "/"),
    ACTION("Action","action"), COMEDY("Comedy","comedy"), HORROR("Horror","horror"),
    ADULT("18+", null, null, null),
    THRILLER("Thriller","thriller"), ROMANCE("Romance","romance"), DRAMA("Drama","drama"),
    SCI_FI("Sci-Fi","/catalog?genre=science-fiction","/sci-fi/","/?genre=science-fiction"),
    ADVENTURE("Adventure","adventure"),
    ANIMATION("Animation","/catalog?genre=animation","/animation-movies/","/?genre=animation"),
    CRIME("Crime","crime"), MYSTERY("Mystery","mystery"), FANTASY("Fantasy","fantasy"),
    FAMILY("Family","family"), DOCUMENTARY("Documentary","documentary"),
    BOLLYWOOD("Bollywood","/catalog?genre=bollywood-movies","/bollywood-movies/","/?industry=bollywood"),
    SOUTH("South Hindi Dub Movies","/catalog?type=movie&genre=south-indian","/south-hindi-dubbed/","/?tag=south&type=movie&lang=hi"),
    HOLLYWOOD("Hollywood","/catalog?genre=hollywood","/hollywood-hindi-movies/","/?industry=hollywood"),
    ANIME("Anime","/catalog?genre=anime","/anime-movies/","/?genre=animation&industry=japanese"),
    MOVIES("Movies","/movies","/hindi-dubbed-movies/","/?type=movie"),
    SERIES("Series","/series","/web-series/","/?type=series"),
    NETFLIX("Netflix","/catalog?provider=netflix","/netflix/","/?tag=netflix"),
    PRIME("Prime Video","/catalog?provider=amazon-prime","/amazon-prime-video/","/?tag=prime-video"),
    HOTSTAR("JioHotstar","/catalog?provider=disney-hotstar","/disney-hotstar/","/?tag=jiohotstar"),
    K_DRAMA("K-Drama","/catalog?provider=k-drama","/k-drama/","/?industry=korean&type=series"),
    SONY("Sony Liv","/catalog?provider=sony-liv","/sony-liv/","/?tag=sonyliv"),
    MX("MX Player","/catalog?provider=mx-player","/mx-player/","/?tag=mx-player"),
    ZEE("Zee 5","/catalog?provider=zee-5","/zee5/","/?tag=zee5"),
    LATEST("Latest","/catalog?sort=latest","/","/?cat=latest");

    final String label, mm, mn, hd;

    CatalogCategory(String label, String slug) {
        this(label, "/catalog?genre="+slug, "/"+slug+"/", "/?genre="+slug);
    }

    CatalogCategory(String label, String mm, String mn, String hd) {
        this.label=label;
        this.mm=mm;
        this.mn=mn;
        this.hd=hd;
    }

    static CatalogCategory forPath(String path) {
        if ("/episodes".equals(path)) return SERIES;
        for (CatalogCategory c : values()) {
            if (path.equals(c.mm) || path.equals(c.mn) || path.equals(c.hd)) return c;
        }
        return null;
    }

    // Only add alternate offers for films already carrying an explicit adult badge.
    private CatalogPage ratedMovies(LibraryStore store, ExecutorService pool, int page, String query)
            throws IOException, InterruptedException {
        CatalogPage rated = store.getHdPlay4uApi().fetchAdultMovies(page, query);
        List<Callable<List<TitleItem>>> lookups = new ArrayList<>();
        for (TitleItem item : rated.items) {
            if (item.title.isEmpty() || item.year.isEmpty()) continue;
            lookups.add(() -> store.getApi().search(item.title));
            lookups.add(() -> store.getMovieNationApi().search(item.title));
        }
        SourceCatalog catalog = new SourceCatalog();
        for (TitleItem item : rated.items) catalog.add(item);
        for (Future<List<TitleItem>> lookup : pool.invokeAll(lookups, 6, TimeUnit.SECONDS)) {
            try {
                for (TitleItem item : lookup.get()) catalog.add(item);
            } catch (ExecutionException | CancellationException ignored) {}
        }
        rated.items.clear();
        for (TitleItem item : catalog.results()) {
            for (TitleItem offer : item.sourceOptions) {
                if (offer.isHdPlay4u()) {
                    rated.items.add(item);
                    break;
                }
            }
        }
        return rated;
    }

    CatalogPage search(LibraryStore store, ExecutorService pool, int start, String query)
            throws InterruptedException, IOException {
        if (this == ADULT) return ratedMovies(store, pool, start, query);
        String term = query.trim().toLowerCase(Locale.ROOT);
        CatalogPage result = new CatalogPage();
        String mmPath = mm;
        if (mm.startsWith("/catalog") && !term.isEmpty() && !term.matches("[0-9]{4}")) {
            mmPath += (mm.contains("?") ? "&" : "?") + "q=" + java.net.URLEncoder.encode(term, "UTF-8");
        }
        final String request = mmPath;
        // Limit sparse searches to three rounds per tap.
        for (int offset = 0; offset < 3; offset++) {
            final int page = start + offset;
            List<Callable<CatalogPage>> calls = Arrays.asList(
                    () -> store.getApi().fetchCatalog(request, page),
                    () -> store.getMovieNationApi().fetchCatalog(mn, page),
                    () -> store.getHdPlay4uApi().fetchCatalog(hd, page));
            List<List<TitleItem>> batches = new ArrayList<>();
            result.currentPage = page;
            result.hasNext = false;
            for (Future<CatalogPage> task : pool.invokeAll(calls, 12, TimeUnit.SECONDS)) {
                try {
                    CatalogPage batch = task.get();
                    if (batch.currentPage != page) continue;
                    result.hasNext |= batch.hasNext;
                    List<TitleItem> matches = new ArrayList<>();
                    for (TitleItem item : batch.items) {
                        if ((this == SOUTH || this == MOVIES) && item.isSeries()) continue;
                        if (this == SERIES && !item.isSeries()) continue;
                        if ((item.title + " " + item.year)
                                .toLowerCase(Locale.ROOT).contains(term)) matches.add(item);
                    }
                    batches.add(matches);
                } catch (ExecutionException | CancellationException unavailable) {
                    // A blocked or slow provider must not discard the other catalogs.
                }
            }
            if (batches.isEmpty()) throw new IOException("No category sources available");
            result.items.addAll(SourceCatalog.merge(batches));
            if (!result.hasNext || !result.items.isEmpty()) break;
        }
        return result;
    }
}
