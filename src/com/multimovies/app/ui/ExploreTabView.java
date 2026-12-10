package com.multimovies.app.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;

import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.CatalogPage;
import com.multimovies.app.model.TitleItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Pure fullscreen edge-to-edge Round Poster Explore screen merging both MultiMovies
 * and MovieNation posters 1:1, with zero text overlay and auto-streaming on swipe/slide.
 */
public class ExploreTabView extends FrameLayout implements LibraryStore.OnSourceChangedListener {

    private static final String[][] DUAL_PATHS = {
            {"/catalog", "/"},
            {"/movies", "/hindi-dubbed-movies/"},
            {"/series", "/web-series/"},
            {"/genre/bollywood-movies", "/bollywood-movies/"},
            {"/genre/hollywood", "/hollywood-hindi-movies/"},
            {"/genre/action", "/action/"},
            {"/genre/comedy", "/comedy/"},
            {"/genre/horror", "/horror/"},
            {"/genre/thriller", "/thriller/"},
            {"/genre/science-fiction", "/sci-fi/"},
            {"/genre/animation", "/animation-movies/"}
    };

    private final LibraryStore store;
    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String activeMmPath = "/catalog";
    private String activeMnPath = "/";

    private int mmNextPage = 1;
    private int mnNextPage = 1;
    private int mmTotalPages = 1;
    private int mnTotalPages = 1;
    private boolean mmHasNext = true;
    private boolean mnHasNext = true;
    private boolean isLoading = false;
    private int loadToken = 0;

    private final Set<String> seenKeys = new HashSet<String>();
    private final Set<String> seenTitles = new HashSet<String>();
    private RoundPosterWellView rotundaView;
    private ProgressBar progressBar;

    public ExploreTabView(Context context, LibraryStore store) {
        super(context);
        this.store = store;
        buildUi();
        store.addSourceListener(this);
        loadCategory("/catalog", "/", true);
    }

    private void buildUi() {
        final Context ctx = getContext();
        setBackgroundColor(0xFF05070C);

        rotundaView = new RoundPosterWellView(ctx);
        rotundaView.setOnPosterListener(new RoundPosterWellView.OnPosterListener() {
            @Override
            public void onPosterSelected(TitleItem item) {
                CardViews.openDetail(ctx, item);
            }

            @Override
            public void onNeedMoreMovies() {
                if (!isLoading && hasMorePages()) {
                    fetchNextBatch(false, 2);
                }
            }
        });
        addView(rotundaView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(ctx);
        progressBar.setVisibility(View.GONE);
        addView(progressBar, new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36), Gravity.CENTER));
    }

    /** External navigation entrypoint when HomeTabView network/shelf cards open Explore (keeps both sources merged). */
    public void loadPath(String path, String label, final boolean reset) {
        String p = (path != null && !path.isEmpty() && !"/collections".equals(path)) ? path : "/";
        for (String[] pair : DUAL_PATHS) {
            if (p.equals(pair[0]) || p.equals(pair[1])) {
                loadCategory(pair[0], pair[1], reset);
                return;
            }
        }
        boolean isMnHint = store.isMovieNationActive() || p.endsWith("/");
        loadCategory(isMnHint ? "/catalog" : p, isMnHint ? p : "/", reset);
    }

    private void loadCategory(String mmPath, String mnPath, final boolean reset) {
        this.activeMmPath = mmPath;
        this.activeMnPath = mnPath;
        if (reset) {
            loadToken++;
            mmNextPage = 1;
            mnNextPage = 1;
            mmTotalPages = 1;
            mnTotalPages = 1;
            mmHasNext = activeMmPath != null;
            mnHasNext = activeMnPath != null;
            seenKeys.clear();
            seenTitles.clear();
            rotundaView.clearAll();
        }
        fetchNextBatch(reset, 3);
    }

    private boolean hasMorePages() {
        return mmHasNext || mnHasNext;
    }

    private void fetchNextBatch(final boolean isInitialReset, final int pagesPerBatch) {
        if (!hasMorePages()) {
            return;
        }
        final int token = loadToken;
        isLoading = true;
        if (isInitialReset) {
            progressBar.setVisibility(View.VISIBLE);
        }

        final boolean fetchMm = mmHasNext && activeMmPath != null;
        final boolean fetchMn = mnHasNext && activeMnPath != null;
        final int mmStart = mmNextPage;
        final int mnStart = mnNextPage;
        final String mmPathFinal = activeMmPath;
        final String mnPathFinal = activeMnPath;

        executor.execute(new Runnable() {
            @Override
            public void run() {
                List<Future<CatalogPage>> mmFutures = new ArrayList<Future<CatalogPage>>();
                List<Future<CatalogPage>> mnFutures = new ArrayList<Future<CatalogPage>>();

                if (fetchMm) {
                    for (int p = 0; p < pagesPerBatch; p++) {
                        final int pageNum = mmStart + p;
                        if (pageNum > 1 && mmTotalPages > 1 && pageNum > mmTotalPages) {
                            break;
                        }
                        mmFutures.add(executor.submit(new Callable<CatalogPage>() {
                            @Override
                            public CatalogPage call() throws Exception {
                                return store.getApi().fetchCatalog(mmPathFinal, pageNum);
                            }
                        }));
                    }
                }
                if (fetchMn) {
                    for (int p = 0; p < pagesPerBatch; p++) {
                        final int pageNum = mnStart + p;
                        if (pageNum > 1 && mnTotalPages > 1 && pageNum > mnTotalPages) {
                            break;
                        }
                        mnFutures.add(executor.submit(new Callable<CatalogPage>() {
                            @Override
                            public CatalogPage call() throws Exception {
                                return store.getMovieNationApi().fetchCatalog(mnPathFinal, pageNum);
                            }
                        }));
                    }
                }

                final List<TitleItem> mmBatch = new ArrayList<TitleItem>();
                int mmMaxSeen = mmStart - 1;
                int mmMaxTotal = mmTotalPages;
                boolean mmMore = false;
                for (Future<CatalogPage> f : mmFutures) {
                    try {
                        CatalogPage cp = f.get();
                        if (cp != null && !cp.items.isEmpty()) {
                            mmBatch.addAll(cp.items);
                            mmMaxSeen = Math.max(mmMaxSeen, cp.currentPage);
                            mmMaxTotal = Math.max(mmMaxTotal, cp.totalPages);
                            mmMore = cp.hasNext;
                        } else {
                            mmMore = false;
                            break;
                        }
                    } catch (Exception ignored) {
                        mmMore = false;
                    }
                }

                final List<TitleItem> mnBatch = new ArrayList<TitleItem>();
                int mnMaxSeen = mnStart - 1;
                int mnMaxTotal = mnTotalPages;
                boolean mnMore = false;
                for (Future<CatalogPage> f : mnFutures) {
                    try {
                        CatalogPage cp = f.get();
                        if (cp != null && !cp.items.isEmpty()) {
                            mnBatch.addAll(cp.items);
                            mnMaxSeen = Math.max(mnMaxSeen, cp.currentPage);
                            mnMaxTotal = Math.max(mnMaxTotal, cp.totalPages);
                            mnMore = cp.hasNext;
                        } else {
                            mnMore = false;
                            break;
                        }
                    } catch (Exception ignored) {
                        mnMore = false;
                    }
                }

                final boolean finalMmMore = fetchMm && mmMore;
                final boolean finalMnMore = fetchMn && mnMore;
                final int finalMmNext = Math.max(mmStart + 1, mmMaxSeen + 1);
                final int finalMnNext = Math.max(mnStart + 1, mnMaxSeen + 1);
                final int finalMmTotal = mmMaxTotal;
                final int finalMnTotal = mnMaxTotal;

                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != loadToken) {
                            return;
                        }
                        isLoading = false;
                        progressBar.setVisibility(View.GONE);

                        if (fetchMm) {
                            mmHasNext = finalMmMore;
                            mmNextPage = finalMmNext;
                            mmTotalPages = finalMmTotal;
                        }
                        if (fetchMn) {
                            mnHasNext = finalMnMore;
                            mnNextPage = finalMnNext;
                            mnTotalPages = finalMnTotal;
                        }

                        List<TitleItem> added = collectInterleavedUnique(mmBatch, mnBatch);
                        rotundaView.appendItems(added);
                    }
                });
            }
        });
    }

    private List<TitleItem> collectInterleavedUnique(List<TitleItem> mmBatch, List<TitleItem> mnBatch) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        int ia = 0;
        int ib = 0;
        while (ia < mmBatch.size() || ib < mnBatch.size()) {
            if (ia < mmBatch.size()) {
                TitleItem a = mmBatch.get(ia++);
                if (isUniqueAndValid(a)) out.add(a);
            }
            if (ib < mnBatch.size()) {
                TitleItem b = mnBatch.get(ib++);
                if (isUniqueAndValid(b)) out.add(b);
            }
        }
        return out;
    }

    private boolean isUniqueAndValid(TitleItem item) {
        if (item == null || item.url == null || item.url.isEmpty()) {
            return false;
        }
        boolean hasArt = (item.poster != null && !item.poster.isEmpty())
                || (item.backdrop != null && !item.backdrop.isEmpty());
        if (!hasArt) {
            return false;
        }
        String src = item.source != null ? item.source : "mm";
        if (!seenKeys.add(src + ":" + item.url)) {
            return false;
        }
        String titleKey = normalizeMergeTitle(item.title);
        if (!titleKey.isEmpty() && !seenTitles.add(titleKey)) {
            return false;
        }
        return true;
    }

    private static String normalizeMergeTitle(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.toLowerCase(Locale.US)
                .replaceAll("\\s*·\\s*season\\s+\\d+", "")
                .replaceAll("[^a-z0-9]+", "")
                .trim();
    }

    @Override
    public void onSourceChanged(String activeSource) {
        // Keep fullscreen Explore showing all available movies from both sources seamlessly.
    }

    public void destroy() {
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }
}
