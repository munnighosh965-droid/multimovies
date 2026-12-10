package com.multimovies.app.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.CatalogPage;
import com.multimovies.app.model.HomeFeed;
import com.multimovies.app.model.TitleItem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Fullscreen 3D Rotunda Round Poster Explore experience spanning both MultiMovies and MovieNation
 * with multi-page loading and tap-to-open posters.
 */
public class ExploreTabView extends FrameLayout
        implements LibraryStore.OnSourceChangedListener {

    private static final int SCOPE_ALL = 0;
    private static final int SCOPE_MULTIMOVIES = 1;
    private static final int SCOPE_MOVIENATION = 2;

    private static final class CategorySpec {
        final String label;
        final String mmPath;
        final String mnPath;

        CategorySpec(String label, String mmPath, String mnPath) {
            this.label = label;
            this.mmPath = mmPath;
            this.mnPath = mnPath;
        }
    }

    private static final CategorySpec[] CATEGORIES = {
            new CategorySpec("All Movies", "/catalog", "/"),
            new CategorySpec("Movies", "/movies", "/hindi-dubbed-movies/"),
            new CategorySpec("Web Series", "/series", "/web-series/"),
            new CategorySpec("Bollywood", "/genre/bollywood-movies", "/bollywood-movies/"),
            new CategorySpec("Hollywood", "/genre/hollywood", "/hollywood-hindi-movies/"),
            new CategorySpec("South Hindi", null, "/south-hindi-dubbed/"),
            new CategorySpec("Action", "/genre/action", "/action/"),
            new CategorySpec("Comedy", "/genre/comedy", "/comedy/"),
            new CategorySpec("Horror", "/genre/horror", "/horror/"),
            new CategorySpec("Thriller", "/genre/thriller", "/thriller/"),
            new CategorySpec("Sci-Fi", "/genre/science-fiction", "/sci-fi/"),
            new CategorySpec("Animation", "/genre/animation", "/animation-movies/"),
            new CategorySpec("Anime", "/genre/anime", null),
            new CategorySpec("K-Drama", "/provider/k-drama", null),
            new CategorySpec("Episodes", "/episodes", null),
            new CategorySpec("Netflix", null, "/netflix/"),
            new CategorySpec("Prime Video", null, "/amazon-prime-video/"),
            new CategorySpec("Disney+", null, "/disney-hotstar/"),
            new CategorySpec("Collections", "/collections", null)
    };

    private static final String[] SORT_LABELS = {
            "Latest", "TMDB Rating", "Most Viewed", "Title A–Z"
    };
    private static final String[] SORT_KEYS = {
            "latest", "rating", "views", "title"
    };

    private final LibraryStore store;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int exploreScope = SCOPE_ALL;
    private String activeMmPath = "/catalog";
    private String activeMnPath = "/";
    private String currentPath = "/catalog";
    private String currentLabel = "All Movies";
    private int sortIndex = 0;

    private int mmNextPage = 1;
    private int mnNextPage = 1;
    private int mmTotalPages = 1;
    private int mnTotalPages = 1;
    private boolean mmHasNext = true;
    private boolean mnHasNext = true;
    private boolean isLoading = false;
    private int loadToken = 0;

    private final List<TitleItem> loadedItems = new ArrayList<TitleItem>();
    private final Set<String> seenKeys = new HashSet<String>();

    private RoundPosterWellView rotundaView;
    private LinearLayout chipsRow;
    private TextView headingTv;
    private TextView pillAll;
    private TextView pillMm;
    private TextView pillMn;
    private TextView sortBtn;

    private TextView rotundaCountTv;
    private TextView prevRingBtn;
    private TextView nextRingBtn;
    private TextView loadMoreBtn;
    private ScrollView collectionsScroll;
    private LinearLayout collectionsContainer;
    private ProgressBar progressBar;

    public ExploreTabView(Context context, LibraryStore store) {
        super(context);
        this.store = store;
        buildUi();
        store.addSourceListener(this);
        loadCategory(CATEGORIES[0], true);
    }

    private void buildUi() {
        final Context ctx = getContext();
        setBackgroundColor(0xFF05070C);

        // Fullscreen edge-to-edge 3D Round Poster Well
        rotundaView = new RoundPosterWellView(ctx);
        int topInset = GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 166);
        int bottomInset = GlassStyle.dp(ctx, 88);
        rotundaView.setSafeInsets(topInset, bottomInset);
        rotundaView.setOnPosterListener(new RoundPosterWellView.OnPosterListener() {
            @Override
            public void onPosterSelected(TitleItem item) {
                CardViews.openDetail(ctx, item);
            }

            @Override
            public void onFocusedChanged(TitleItem item, int indexInCatalog, int ringPage, int totalRingPages) {
                updateHudCounts(ringPage, totalRingPages);
            }
        });
        addView(rotundaView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Collections overlay (used only when Collections chip is tapped)
        collectionsScroll = new ScrollView(ctx);
        collectionsScroll.setVerticalScrollBarEnabled(false);
        collectionsScroll.setBackgroundColor(0xEB05070C);
        collectionsScroll.setVisibility(View.GONE);
        collectionsContainer = new LinearLayout(ctx);
        collectionsContainer.setOrientation(LinearLayout.VERTICAL);
        collectionsContainer.setPadding(GlassStyle.dp(ctx, 16), topInset + GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 110));
        collectionsScroll.addView(collectionsContainer);
        addView(collectionsScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating translucent top controls overlay over the fullscreen Round Poster Well
        LinearLayout topOverlay = new LinearLayout(ctx);
        topOverlay.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable topScrim = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xEE05070C, 0xCC05070C, 0x8005070C, 0x0005070C});
        topOverlay.setBackground(topScrim);
        topOverlay.setPadding(0, GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 8), 0, GlassStyle.dp(ctx, 14));

        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 2),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 8));

        headingTv = new TextView(ctx);
        headingTv.setText("All Movies");
        headingTv.setTextColor(Color.WHITE);
        headingTv.setTextSize(23);
        headingTv.setMaxLines(1);
        headingTv.setEllipsize(TextUtils.TruncateAt.END);
        headingTv.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        titleRow.addView(headingTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        loadMoreBtn = new TextView(ctx);
        loadMoreBtn.setText("+ More");
        loadMoreBtn.setTextColor(Color.WHITE);
        loadMoreBtn.setTextSize(11.5f);
        loadMoreBtn.setTypeface(Typeface.DEFAULT_BOLD);
        loadMoreBtn.setPadding(GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6));
        loadMoreBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x30FFFFFF, 0x44FFFFFF));
        loadMoreBtn.setVisibility(View.GONE);
        loadMoreBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!isLoading && hasMorePages()) {
                    fetchNextBatch(false, 2);
                }
            }
        });
        LinearLayout.LayoutParams lmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lmLp.rightMargin = GlassStyle.dp(ctx, 8);
        titleRow.addView(loadMoreBtn, lmLp);

        sortBtn = new TextView(ctx);
        sortBtn.setText("Sort: Latest ▾");
        sortBtn.setTextColor(Color.WHITE);
        sortBtn.setTextSize(11.5f);
        sortBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sortBtn.setPadding(GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6));
        sortBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x26FFFFFF, 0x3CFFFFFF));
        sortBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                pickSort();
            }
        });
        titleRow.addView(sortBtn);
        topOverlay.addView(titleRow);

        // Source Scope Pills
        LinearLayout scopeRow = new LinearLayout(ctx);
        scopeRow.setOrientation(LinearLayout.HORIZONTAL);
        scopeRow.setGravity(Gravity.CENTER_VERTICAL);
        scopeRow.setPadding(GlassStyle.dp(ctx, 16), 0, GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 8));

        pillAll = makeScopePill(ctx, "All Sources", SCOPE_ALL);
        pillMm = makeScopePill(ctx, "MultiMovies", SCOPE_MULTIMOVIES);
        pillMn = makeScopePill(ctx, "MovieNation", SCOPE_MOVIENATION);

        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.rightMargin = GlassStyle.dp(ctx, 8);
        scopeRow.addView(pillAll, scLp);
        scopeRow.addView(pillMm, new LinearLayout.LayoutParams(scLp));
        scopeRow.addView(pillMn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        topOverlay.addView(scopeRow);
        refreshScopePills();

        // Category Chips Row
        HorizontalScrollView chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(ctx);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setPadding(GlassStyle.dp(ctx, 16), 0, GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 8));
        chipScroll.addView(chipsRow);
        topOverlay.addView(chipScroll);

        // Ring HUD Row
        LinearLayout hudRow = new LinearLayout(ctx);
        hudRow.setOrientation(LinearLayout.HORIZONTAL);
        hudRow.setGravity(Gravity.CENTER_VERTICAL);
        hudRow.setPadding(GlassStyle.dp(ctx, 16), 0, GlassStyle.dp(ctx, 16), 0);

        rotundaCountTv = new TextView(ctx);
        rotundaCountTv.setText("ROUND WALL · LOADING…");
        rotundaCountTv.setTextColor(Color.WHITE);
        rotundaCountTv.setTextSize(10.5f);
        rotundaCountTv.setTypeface(Typeface.DEFAULT_BOLD);
        rotundaCountTv.setLetterSpacing(0.08f);
        rotundaCountTv.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5));
        rotundaCountTv.setBackground(GlassStyle.glassPanel(ctx, 12, 0xAA0C101A, 0x38FFFFFF));
        hudRow.addView(rotundaCountTv);

        View hudSpacer = new View(ctx);
        hudRow.addView(hudSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        prevRingBtn = new TextView(ctx);
        prevRingBtn.setText("‹ Ring");
        prevRingBtn.setTextColor(Color.WHITE);
        prevRingBtn.setTextSize(11);
        prevRingBtn.setTypeface(Typeface.DEFAULT_BOLD);
        prevRingBtn.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5));
        prevRingBtn.setBackground(GlassStyle.glassPanel(ctx, 12, 0xAA0C101A, 0x38FFFFFF));
        prevRingBtn.setVisibility(View.GONE);
        prevRingBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                rotundaView.prevRingPage();
            }
        });
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.rightMargin = GlassStyle.dp(ctx, 6);
        hudRow.addView(prevRingBtn, prLp);

        nextRingBtn = new TextView(ctx);
        nextRingBtn.setText("Ring ›");
        nextRingBtn.setTextColor(Color.WHITE);
        nextRingBtn.setTextSize(11);
        nextRingBtn.setTypeface(Typeface.DEFAULT_BOLD);
        nextRingBtn.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5));
        nextRingBtn.setBackground(GlassStyle.glassPanel(ctx, 12, 0xAA0C101A, 0x38FFFFFF));
        nextRingBtn.setVisibility(View.GONE);
        nextRingBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                rotundaView.nextRingPage();
                if (!isLoading && hasMorePages() && rotundaView.getRingPage() >= rotundaView.getTotalRingPages() - 1) {
                    fetchNextBatch(false, 2);
                }
            }
        });
        hudRow.addView(nextRingBtn);
        topOverlay.addView(hudRow);

        addView(topOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        progressBar = new ProgressBar(ctx);
        progressBar.setVisibility(View.GONE);
        addView(progressBar, new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36), Gravity.CENTER));

        renderCategoryChips();
    }

    private void updateHudCounts(int ringPage, int totalRingPages) {
        int total = loadedItems.size();
        if (rotundaCountTv != null) {
            if (total == 0) {
                rotundaCountTv.setText(isLoading ? "ROUND WALL · LOADING…" : "ROUND WALL · EMPTY");
            } else if (totalRingPages > 1) {
                rotundaCountTv.setText("RING " + (ringPage + 1) + "/" + totalRingPages + " · " + total + " TITLES");
            } else {
                rotundaCountTv.setText("ROUND WALL · " + total + " TITLES");
            }
        }
        boolean multiRing = totalRingPages > 1;
        if (prevRingBtn != null) prevRingBtn.setVisibility(multiRing ? View.VISIBLE : View.GONE);
        if (nextRingBtn != null) nextRingBtn.setVisibility(multiRing ? View.VISIBLE : View.GONE);
    }

    private TextView makeScopePill(Context ctx, String label, final int scope) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(GlassStyle.dp(ctx, 13), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 13), GlassStyle.dp(ctx, 6));
        tv.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (exploreScope == scope) {
                    return;
                }
                exploreScope = scope;
                refreshScopePills();
                CategorySpec spec = findCurrentCategorySpec();
                if (!specMatchesScope(spec, scope)) {
                    spec = CATEGORIES[0];
                }
                loadCategory(spec, true);
            }
        });
        return tv;
    }

    private void refreshScopePills() {
        Context ctx = getContext();
        applyPillStyle(ctx, pillAll, exploreScope == SCOPE_ALL);
        applyPillStyle(ctx, pillMm, exploreScope == SCOPE_MULTIMOVIES);
        applyPillStyle(ctx, pillMn, exploreScope == SCOPE_MOVIENATION);
    }

    private static void applyPillStyle(Context ctx, TextView tv, boolean active) {
        if (tv == null) return;
        tv.setBackground(active
                ? GlassStyle.tintedAccentButton(ctx, 15)
                : GlassStyle.glassPanel(ctx, 15, 0x26FFFFFF, 0x3AFFFFFF));
        tv.setTextColor(active ? Color.WHITE : GlassStyle.COLOR_TEXT_SECONDARY);
    }

    private CategorySpec findCurrentCategorySpec() {
        for (CategorySpec spec : CATEGORIES) {
            if ((activeMmPath != null && activeMmPath.equals(spec.mmPath))
                    || (activeMnPath != null && activeMnPath.equals(spec.mnPath))) {
                return spec;
            }
        }
        return CATEGORIES[0];
    }

    private static boolean specMatchesScope(CategorySpec spec, int scope) {
        if (spec == null) return false;
        if (scope == SCOPE_MULTIMOVIES) return spec.mmPath != null;
        if (scope == SCOPE_MOVIENATION) return spec.mnPath != null;
        return spec.mmPath != null || spec.mnPath != null;
    }

    /** External navigation entrypoint used when HomeTabView network/shelf cards open Explore. */
    public void loadPath(String path, String label, final boolean reset) {
        String p = path != null && !path.isEmpty() ? path : "/";
        for (CategorySpec spec : CATEGORIES) {
            if (p.equals(spec.mmPath) || p.equals(spec.mnPath)) {
                loadCategory(spec, reset);
                return;
            }
        }
        if (p.startsWith("/")) {
            boolean isMnHint = store.isMovieNationActive() || p.endsWith("/");
            activeMmPath = isMnHint ? null : p;
            activeMnPath = isMnHint ? p : null;
            currentPath = p;
            currentLabel = label != null && !label.isEmpty() ? label : "Explore";
            loadActiveCategory(reset);
        }
    }

    private void loadCategory(CategorySpec spec, boolean reset) {
        activeMmPath = spec.mmPath;
        activeMnPath = spec.mnPath;
        currentLabel = spec.label;
        currentPath = activeMmPath != null ? activeMmPath : (activeMnPath != null ? activeMnPath : "/");
        loadActiveCategory(reset);
    }

    private void loadActiveCategory(final boolean reset) {
        if (reset) {
            loadToken++;
            mmNextPage = 1;
            mnNextPage = 1;
            mmTotalPages = 1;
            mnTotalPages = 1;
            mmHasNext = exploreScope != SCOPE_MOVIENATION && activeMmPath != null;
            mnHasNext = exploreScope != SCOPE_MULTIMOVIES && activeMnPath != null;
            loadedItems.clear();
            seenKeys.clear();
            rotundaView.setItems(loadedItems, true);
        }

        headingTv.setText(currentLabel);
        renderCategoryChips();

        boolean isCollections = exploreScope != SCOPE_MOVIENATION && "/collections".equals(activeMmPath);
        collectionsScroll.setVisibility(isCollections ? View.VISIBLE : View.GONE);
        rotundaView.setVisibility(isCollections ? View.GONE : View.VISIBLE);

        if (isCollections) {
            sortBtn.setVisibility(View.GONE);
            loadMoreBtn.setVisibility(View.GONE);
            rotundaCountTv.setText("COLLECTIONS");
            prevRingBtn.setVisibility(View.GONE);
            nextRingBtn.setVisibility(View.GONE);
            isLoading = true;
            progressBar.setVisibility(View.VISIBLE);
            loadCollections();
            return;
        }

        boolean supportsSort = exploreScope != SCOPE_MOVIENATION
                && activeMmPath != null
                && !activeMmPath.contains("/episodes");
        sortBtn.setVisibility(supportsSort ? View.VISIBLE : View.GONE);

        updateHudCounts(0, 1);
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
        loadMoreBtn.setText("Loading…");
        loadMoreBtn.setVisibility(View.VISIBLE);

        final boolean fetchMm = mmHasNext && exploreScope != SCOPE_MOVIENATION && activeMmPath != null;
        final boolean fetchMn = mnHasNext && exploreScope != SCOPE_MULTIMOVIES && activeMnPath != null;
        final int mmStart = mmNextPage;
        final int mnStart = mnNextPage;

        String mmReqBase = activeMmPath;
        if (mmReqBase != null && sortIndex > 0 && !mmReqBase.contains("/episodes")) {
            String sep = mmReqBase.contains("?") ? "&" : "?";
            mmReqBase = mmReqBase + sep + "sort=" + SORT_KEYS[sortIndex];
        }
        final String mmPathFinal = mmReqBase;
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
                int mmMaxSeenPage = mmStart - 1;
                int mmMaxTotal = mmTotalPages;
                boolean mmMore = false;
                for (Future<CatalogPage> f : mmFutures) {
                    try {
                        CatalogPage cp = f.get();
                        if (cp != null && !cp.items.isEmpty()) {
                            mmBatch.addAll(cp.items);
                            mmMaxSeenPage = Math.max(mmMaxSeenPage, cp.currentPage);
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
                int mnMaxSeenPage = mnStart - 1;
                int mnMaxTotal = mnTotalPages;
                boolean mnMore = false;
                for (Future<CatalogPage> f : mnFutures) {
                    try {
                        CatalogPage cp = f.get();
                        if (cp != null && !cp.items.isEmpty()) {
                            mnBatch.addAll(cp.items);
                            mnMaxSeenPage = Math.max(mnMaxSeenPage, cp.currentPage);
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
                final int finalMmNext = Math.max(mmStart + 1, mmMaxSeenPage + 1);
                final int finalMnNext = Math.max(mnStart + 1, mnMaxSeenPage + 1);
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

                        appendInterleavedUnique(mmBatch, mnBatch);
                        rotundaView.setItems(loadedItems, false);
                        updateHudCounts(rotundaView.getRingPage(), rotundaView.getTotalRingPages());
                        refreshLoadMoreButton();
                    }
                });
            }
        });
    }

    private void appendInterleavedUnique(List<TitleItem> mmBatch, List<TitleItem> mnBatch) {
        int ia = 0;
        int ib = 0;
        while (ia < mmBatch.size() || ib < mnBatch.size()) {
            if (ia < mmBatch.size()) {
                addIfUnique(mmBatch.get(ia++));
            }
            if (ib < mnBatch.size()) {
                addIfUnique(mnBatch.get(ib++));
            }
        }
    }

    private void addIfUnique(TitleItem item) {
        if (item == null || item.url == null || item.url.isEmpty()) {
            return;
        }
        String src = item.source != null ? item.source : "mm";
        String key = src + ":" + item.url;
        if (seenKeys.add(key)) {
            loadedItems.add(item);
        }
    }

    private void refreshLoadMoreButton() {
        if (hasMorePages()) {
            loadMoreBtn.setVisibility(View.VISIBLE);
            loadMoreBtn.setText("+ Load More");
        } else {
            loadMoreBtn.setVisibility(View.GONE);
        }
    }

    private void loadCollections() {
        final int token = loadToken;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<HomeFeed.NetworkBadge> cols = store.getApi().fetchCollections();
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token != loadToken) return;
                            isLoading = false;
                            progressBar.setVisibility(View.GONE);
                            mmHasNext = false;
                            mnHasNext = false;
                            renderCollectionCards(cols);
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token != loadToken) return;
                            isLoading = false;
                            progressBar.setVisibility(View.GONE);
                        }
                    });
                }
            }
        });
    }

    private void renderCategoryChips() {
        chipsRow.removeAllViews();
        Context ctx = getContext();
        for (final CategorySpec c : CATEGORIES) {
            if (!specMatchesScope(c, exploreScope)) {
                continue;
            }
            boolean active = c.label.equals(currentLabel);
            TextView tv = new TextView(ctx);
            tv.setText(c.label);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(12);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(GlassStyle.dp(ctx, 13), GlassStyle.dp(ctx, 6),
                    GlassStyle.dp(ctx, 13), GlassStyle.dp(ctx, 6));
            tv.setBackground(active
                    ? GlassStyle.tintedAccentButton(ctx, 15)
                    : GlassStyle.glassPanel(ctx, 15, 0x24FFFFFF, 0x38FFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = GlassStyle.dp(ctx, 8);
            tv.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadCategory(c, true);
                }
            });
            chipsRow.addView(tv, lp);
        }
    }

    private void renderCollectionCards(List<HomeFeed.NetworkBadge> cols) {
        collectionsContainer.removeAllViews();
        Context ctx = getContext();
        for (final HomeFeed.NetworkBadge col : cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 15),
                    GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 15));
            row.setBackground(GlassStyle.glassPanel(ctx, 16, 0xCC121722, 0x33FFFFFF));

            TextView title = new TextView(ctx);
            title.setText(col.name);
            title.setTextColor(Color.WHITE);
            title.setTextSize(15);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(title, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView arrow = new TextView(ctx);
            arrow.setText("Browse ›");
            arrow.setTextColor(GlassStyle.COLOR_ACCENT);
            arrow.setTextSize(13);
            arrow.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(arrow);

            row.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadPath(col.path, col.name.replaceAll("\\s*\\(.*\\)$", ""), true);
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = GlassStyle.dp(ctx, 10);
            collectionsContainer.addView(row, lp);
        }
    }

    private void pickSort() {
        new AlertDialog.Builder(getContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sort By")
                .setSingleChoiceItems(SORT_LABELS, sortIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which != sortIndex) {
                            sortIndex = which;
                            sortBtn.setText("Sort: " + SORT_LABELS[sortIndex] + " ▾");
                            loadActiveCategory(true);
                        }
                    }
                })
                .show();
    }

    @Override
    public void onSourceChanged(String activeSource) {
        if (exploreScope != SCOPE_ALL) {
            exploreScope = store.isMovieNationActive() ? SCOPE_MOVIENATION : SCOPE_MULTIMOVIES;
            refreshScopePills();
            loadCategory(CATEGORIES[0], true);
        }
    }

    public void destroy() {
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }
}
