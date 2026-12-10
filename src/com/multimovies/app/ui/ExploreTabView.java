package com.multimovies.app.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.LinearLayout;
import android.widget.TextView;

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

    private interface SourceFetcher {
        CatalogPage fetch(int page) throws Exception;
    }

    private static final class SourceBatch {
        final List<TitleItem> items = new ArrayList<TitleItem>();
        boolean hasNext;
        int nextPage;
        int totalPages;
    }

    private static final String[][] TRIPLE_PATHS = {
            {"/catalog", "/", "/"},
            {"/movies", "/hindi-dubbed-movies/", "/?type=movie"},
            {"/series", "/web-series/", "/?type=series"},
            {"/genre/bollywood-movies", "/bollywood-movies/", "/?industry=bollywood"},
            {"/genre/hollywood", "/hollywood-hindi-movies/", "/?industry=hollywood"},
            {"/genre/action", "/action/", "/?type=movie"},
            {"/genre/comedy", "/comedy/", "/?type=movie"},
            {"/genre/horror", "/horror/", "/?type=movie"},
            {"/genre/thriller", "/thriller/", "/?type=movie"},
            {"/genre/science-fiction", "/sci-fi/", "/?type=movie"},
            {"/genre/animation", "/animation-movies/", "/?type=movie"},
            {"/genre/netflix", "/netflix/", "/?tag=netflix"},
            {"/genre/amazon-prime", "/prime-video/", "/?tag=prime-video"},
            {"/genre/disney-hotstar", "/jiohotstar/", "/?tag=jiohotstar"}
    };

    private final LibraryStore store;
    private final ExecutorService executor = Executors.newFixedThreadPool(12);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String activeMmPath = "/catalog";
    private String activeMnPath = "/";
    private String activeHdpPath = "/";

    private int mmNextPage = 1;
    private int mnNextPage = 1;
    private int hdpNextPage = 1;
    private int mmTotalPages = 1;
    private int mnTotalPages = 1;
    private int hdpTotalPages = 1;
    private boolean mmHasNext = true;
    private boolean mnHasNext = true;
    private boolean hdpHasNext = true;
    private boolean isLoading = false;
    private int loadToken = 0;

    private final Set<String> seenKeys = new HashSet<String>();
    private com.multimovies.app.model.SourceCatalog catalog = new com.multimovies.app.model.SourceCatalog();
    private RoundPosterWellView rotundaView;
    private ProgressBar progressBar;

    public ExploreTabView(Context context, LibraryStore store) {
        super(context);
        this.store = store;
        buildUi();
        store.addSourceListener(this);
        loadCategory("/catalog", "/", "/", true);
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

        LinearLayout zoomControls = new LinearLayout(ctx);
        zoomControls.setBackground(GlassStyle.glassPanel(ctx, 24, 0xDA151923, 0x66FFFFFF));
        addZoomButton(zoomControls, "−", "Zoom out", 0.8f);
        addZoomButton(zoomControls, "+", "Zoom in", 1.25f);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        position.topMargin = GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 8);
        position.rightMargin = GlassStyle.dp(ctx, 12);
        addView(zoomControls, position);

        progressBar = new ProgressBar(ctx);
        progressBar.setVisibility(View.GONE);
        addView(progressBar, new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36), Gravity.CENTER));
    }

    private void addZoomButton(LinearLayout controls, String symbol, String label, float factor) {
        TextView button = new TextView(getContext());
        button.setText(symbol);
        button.setTextSize(23);
        button.setTextColor(android.graphics.Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(label);
        button.setFocusable(true);
        button.setOnClickListener(v -> rotundaView.zoomBy(factor));
        int size = GlassStyle.dp(getContext(), 48);
        controls.addView(button, new LinearLayout.LayoutParams(size, size));
    }

    /** External navigation entrypoint when HomeTabView network/shelf cards open Explore (keeps all three sources merged). */
    public void loadPath(String path, String label, final boolean reset) {
        String p = (path != null && !path.isEmpty() && !"/collections".equals(path)) ? path : "/";
        for (String[] triple : TRIPLE_PATHS) {
            if (p.equals(triple[0]) || p.equals(triple[1]) || p.equals(triple[2])) {
                loadCategory(triple[0], triple[1], triple[2], reset);
                return;
            }
        }
        if (store.isHdPlay4uActive() || p.startsWith("/?")) {
            loadCategory("/catalog", "/", p, reset);
        } else if (store.isMovieNationActive() || p.endsWith("/")) {
            loadCategory("/catalog", p, "/", reset);
        } else {
            loadCategory(p, "/", "/", reset);
        }
    }

    private void loadCategory(String mmPath, String mnPath, String hdpPath, final boolean reset) {
        this.activeMmPath = mmPath;
        this.activeMnPath = mnPath;
        this.activeHdpPath = hdpPath;
        if (reset) {
            loadToken++;
            mmNextPage = 1;
            mnNextPage = 1;
            hdpNextPage = 1;
            mmTotalPages = 1;
            mnTotalPages = 1;
            hdpTotalPages = 1;
            mmHasNext = activeMmPath != null;
            mnHasNext = activeMnPath != null;
            hdpHasNext = activeHdpPath != null;
            seenKeys.clear();
            catalog = new com.multimovies.app.model.SourceCatalog();
            rotundaView.clearAll();
        }
        fetchNextBatch(reset, 3);
    }

    private boolean hasMorePages() {
        return mmHasNext || mnHasNext || hdpHasNext;
    }

    private List<Future<CatalogPage>> submitPageFutures(
            boolean enabled, int startPage, int totalPages, int pagesPerBatch, final SourceFetcher fetcher) {
        List<Future<CatalogPage>> futures = new ArrayList<Future<CatalogPage>>();
        if (!enabled) {
            return futures;
        }
        for (int p = 0; p < pagesPerBatch; p++) {
            final int pageNum = startPage + p;
            if (pageNum > 1 && totalPages > 1 && pageNum > totalPages) {
                break;
            }
            futures.add(executor.submit(new Callable<CatalogPage>() {
                @Override
                public CatalogPage call() throws Exception {
                    return fetcher.fetch(pageNum);
                }
            }));
        }
        return futures;
    }

    private static SourceBatch collectPageFutures(
            boolean enabled, List<Future<CatalogPage>> futures, int startPage, int curTotalPages) {
        SourceBatch batch = new SourceBatch();
        batch.totalPages = curTotalPages;
        batch.nextPage = startPage + 1;
        batch.hasNext = false;
        if (!enabled) {
            return batch;
        }
        int maxSeen = startPage - 1;
        for (Future<CatalogPage> f : futures) {
            try {
                CatalogPage cp = f.get();
                if (cp != null && !cp.items.isEmpty()) {
                    batch.items.addAll(cp.items);
                    maxSeen = Math.max(maxSeen, cp.currentPage);
                    batch.totalPages = Math.max(batch.totalPages, cp.totalPages);
                    batch.hasNext = cp.hasNext;
                } else {
                    batch.hasNext = false;
                    break;
                }
            } catch (Exception ignored) {
                batch.hasNext = false;
            }
        }
        batch.nextPage = Math.max(startPage + 1, maxSeen + 1);
        return batch;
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
        final boolean fetchHdp = hdpHasNext && activeHdpPath != null;
        final int mmStart = mmNextPage;
        final int mnStart = mnNextPage;
        final int hdpStart = hdpNextPage;
        final int mmKnownTotal = mmTotalPages;
        final int mnKnownTotal = mnTotalPages;
        final int hdpKnownTotal = hdpTotalPages;
        final String mmPathFinal = activeMmPath;
        final String mnPathFinal = activeMnPath;
        final String hdpPathFinal = activeHdpPath;

        executor.execute(new Runnable() {
            @Override
            public void run() {
                List<Future<CatalogPage>> mmFutures = submitPageFutures(
                        fetchMm, mmStart, mmKnownTotal, pagesPerBatch, new SourceFetcher() {
                            @Override
                            public CatalogPage fetch(int page) throws Exception {
                                return store.getApi().fetchCatalog(mmPathFinal, page);
                            }
                        });
                List<Future<CatalogPage>> mnFutures = submitPageFutures(
                        fetchMn, mnStart, mnKnownTotal, pagesPerBatch, new SourceFetcher() {
                            @Override
                            public CatalogPage fetch(int page) throws Exception {
                                return store.getMovieNationApi().fetchCatalog(mnPathFinal, page);
                            }
                        });
                List<Future<CatalogPage>> hdpFutures = submitPageFutures(
                        fetchHdp, hdpStart, hdpKnownTotal, pagesPerBatch, new SourceFetcher() {
                            @Override
                            public CatalogPage fetch(int page) throws Exception {
                                return store.getHdPlay4uApi().fetchCatalog(hdpPathFinal, page);
                            }
                        });

                final SourceBatch mmBatch = collectPageFutures(fetchMm, mmFutures, mmStart, mmKnownTotal);
                final SourceBatch mnBatch = collectPageFutures(fetchMn, mnFutures, mnStart, mnKnownTotal);
                final SourceBatch hdpBatch = collectPageFutures(fetchHdp, hdpFutures, hdpStart, hdpKnownTotal);

                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != loadToken) {
                            return;
                        }
                        isLoading = false;
                        progressBar.setVisibility(View.GONE);

                        if (fetchMm) {
                            mmHasNext = mmBatch.hasNext;
                            mmNextPage = mmBatch.nextPage;
                            mmTotalPages = mmBatch.totalPages;
                        }
                        if (fetchMn) {
                            mnHasNext = mnBatch.hasNext;
                            mnNextPage = mnBatch.nextPage;
                            mnTotalPages = mnBatch.totalPages;
                        }
                        if (fetchHdp) {
                            hdpHasNext = hdpBatch.hasNext;
                            hdpNextPage = hdpBatch.nextPage;
                            hdpTotalPages = hdpBatch.totalPages;
                        }

                        List<TitleItem> added = collectInterleavedUnique(mmBatch.items, mnBatch.items, hdpBatch.items);
                        for (TitleItem listing : added) catalog.add(listing);
                        rotundaView.setCatalog(catalog.results());
                    }
                });
            }
        });
    }

    private List<TitleItem> collectInterleavedUnique(
            List<TitleItem> mmBatch, List<TitleItem> mnBatch, List<TitleItem> hdpBatch) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        int ia = 0;
        int ib = 0;
        int ic = 0;
        while (ia < mmBatch.size() || ib < mnBatch.size() || ic < hdpBatch.size()) {
            if (ia < mmBatch.size()) {
                TitleItem a = mmBatch.get(ia++);
                if (isUniqueAndValid(a)) out.add(a);
            }
            if (ib < mnBatch.size()) {
                TitleItem b = mnBatch.get(ib++);
                if (isUniqueAndValid(b)) out.add(b);
            }
            if (ic < hdpBatch.size()) {
                TitleItem c = hdpBatch.get(ic++);
                if (isUniqueAndValid(c)) out.add(c);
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
        return true;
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
