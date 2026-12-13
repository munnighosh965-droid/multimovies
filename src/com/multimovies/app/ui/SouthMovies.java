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

final class SouthMovies {
    static final String MM = "/catalog?type=movie&genre=south-indian";
    static final String MN = "/south-hindi-dubbed/";
    static final String HD = "/?tag=south&type=movie&lang=hi";

    static CatalogPage search(LibraryStore store, ExecutorService pool, int start, String query)
            throws InterruptedException, IOException {
        String term = query.trim().toLowerCase(Locale.ROOT);
        CatalogPage result = new CatalogPage();
        // Limit sparse searches to three rounds per tap.
        for (int offset = 0; offset < 3; offset++) {
            final int page = start + offset;
            List<Callable<CatalogPage>> calls = Arrays.asList(
                    () -> store.getApi().fetchCatalog(MM, page),
                    () -> store.getMovieNationApi().fetchCatalog(MN, page),
                    () -> store.getHdPlay4uApi().fetchCatalog(HD, page));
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
                        if (!item.isSeries() && (item.title + " " + item.year)
                                .toLowerCase(Locale.ROOT).contains(term)) matches.add(item);
                    }
                    batches.add(matches);
                } catch (ExecutionException | CancellationException unavailable) {
                    // A blocked or slow provider must not discard the other catalogs.
                }
            }
            if (batches.isEmpty()) throw new IOException("No South movie sources available");
            result.items.addAll(SourceCatalog.merge(batches));
            if (!result.hasNext || !result.items.isEmpty()) break;
        }
        return result;
    }
}
