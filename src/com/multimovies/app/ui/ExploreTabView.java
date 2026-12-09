package com.multimovies.app.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native Explore / Catalog browser with category chips, sort options, collections, and paging. */
public class ExploreTabView extends FrameLayout
        implements LibraryStore.OnLibraryChangedListener, LibraryStore.OnSourceChangedListener {

    private static class CategoryChip {
        final String label;
        final String path;
        CategoryChip(String label, String path) {
            this.label = label;
            this.path = path;
        }
    }

    private static final CategoryChip[] CATEGORIES = {
            new CategoryChip("All", "/catalog"),
            new CategoryChip("Movies", "/movies"),
            new CategoryChip("Series", "/series"),
            new CategoryChip("Episodes", "/episodes"),
            new CategoryChip("Collections", "/collections"),
            new CategoryChip("Anime", "/genre/anime"),
            new CategoryChip("Hollywood", "/genre/hollywood"),
            new CategoryChip("Bollywood", "/genre/bollywood-movies"),
            new CategoryChip("K-Drama", "/provider/k-drama"),
            new CategoryChip("Action", "/genre/action"),
            new CategoryChip("Sci-Fi", "/genre/science-fiction"),
            new CategoryChip("Horror", "/genre/horror"),
            new CategoryChip("Comedy", "/genre/comedy"),
            new CategoryChip("Thriller", "/genre/thriller"),
            new CategoryChip("Animation", "/genre/animation")
    };

    private static final CategoryChip[] HDHUB_CATEGORIES = {
            new CategoryChip("Latest", "/"),
            new CategoryChip("Bollywood", "/category/bollywood-movies/"),
            new CategoryChip("Hollywood", "/category/hollywood-movies/"),
            new CategoryChip("South Hindi", "/category/south-hindi-movies/"),
            new CategoryChip("Web Series", "/category/category/web-series/"),
            new CategoryChip("Netflix", "/category/netflix/"),
            new CategoryChip("Prime Video", "/category/amazon-prime-video/"),
            new CategoryChip("JioHotstar", "/category/jiohotstar/"),
            new CategoryChip("Crunchyroll", "/category/crunchyroll/"),
            new CategoryChip("Action", "/category/action-movies/"),
            new CategoryChip("Comedy", "/category/comedy-movies/"),
            new CategoryChip("Horror", "/category/horror-movies/"),
            new CategoryChip("Thriller", "/category/thriller/"),
            new CategoryChip("Sci-Fi", "/category/sci-fi/"),
            new CategoryChip("Animation", "/category/animated-movies/")
    };

    private static final String[] SORT_LABELS = {
            "Latest", "TMDB Rating", "Most Viewed", "Title A–Z"
    };
    private static final String[] SORT_KEYS = {
            "latest", "rating", "views", "title"
    };

    private final LibraryStore store;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String currentPath = "/catalog";
    private String currentLabel = "All";
    private int sortIndex = 0;
    private int currentPage = 1;
    private boolean hasNext = false;
    private boolean isLoading = false;

    private final List<TitleItem> loadedItems = new ArrayList<TitleItem>();

    private LinearLayout chipsRow;
    private TextView headingTv;
    private TextView sourceToggleBtn;
    private TextView sortBtn;
    private LinearLayout gridContainer;
    private TextView loadMoreBtn;
    private ProgressBar progressBar;
    private ScrollView scrollView;

    public ExploreTabView(Context context, LibraryStore store) {
        super(context);
        this.store = store;
        buildUi();
        store.addListener(this);
        store.addSourceListener(this);
        if (store.isHdHubActive()) {
            loadPath("/", "Latest", true);
        } else {
            loadPath("/catalog", "All", true);
        }
    }

    private void buildUi() {
        Context ctx = getContext();
        setBackgroundColor(GlassStyle.COLOR_BG);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 12), 0, 0);

        HorizontalScrollView chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = new LinearLayout(ctx);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 4),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 8));
        chipScroll.addView(chipsRow);
        outer.addView(chipScroll);

        LinearLayout titleRow = new LinearLayout(ctx);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 10));

        headingTv = new TextView(ctx);
        headingTv.setText("Explore");
        headingTv.setTextColor(Color.WHITE);
        headingTv.setTextSize(24);
        headingTv.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        titleRow.addView(headingTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sourceToggleBtn = new TextView(ctx);
        sourceToggleBtn.setText(store.isHdHubActive() ? "HDHub4u ⇄" : "MultiMovies ⇄");
        sourceToggleBtn.setTextColor(Color.WHITE);
        sourceToggleBtn.setTextSize(11.5f);
        sourceToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sourceToggleBtn.setPadding(GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6));
        sourceToggleBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x28FFFFFF, 0x3CFFFFFF));
        sourceToggleBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setActiveSource(store.isHdHubActive()
                        ? LibraryStore.SOURCE_MULTIMOVIES
                        : LibraryStore.SOURCE_HDHUB4U);
            }
        });
        LinearLayout.LayoutParams srcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srcLp.rightMargin = GlassStyle.dp(ctx, 8);
        titleRow.addView(sourceToggleBtn, srcLp);

        sortBtn = new TextView(ctx);
        sortBtn.setText("Sort: Latest ▾");
        sortBtn.setTextColor(Color.WHITE);
        sortBtn.setTextSize(12);
        sortBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sortBtn.setPadding(GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 6));
        sortBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x22FFFFFF, 0x36FFFFFF));
        sortBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                pickSort();
            }
        });
        titleRow.addView(sortBtn);
        outer.addView(titleRow);

        scrollView = new ScrollView(ctx);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(GlassStyle.dp(ctx, 14), 0, GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 110));

        gridContainer = new LinearLayout(ctx);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        inner.addView(gridContainer);

        loadMoreBtn = new TextView(ctx);
        loadMoreBtn.setText("Load More");
        loadMoreBtn.setTextColor(Color.WHITE);
        loadMoreBtn.setTextSize(13.5f);
        loadMoreBtn.setTypeface(Typeface.DEFAULT_BOLD);
        loadMoreBtn.setGravity(Gravity.CENTER);
        loadMoreBtn.setPadding(GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 11),
                GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 11));
        loadMoreBtn.setBackground(GlassStyle.glassPanel(ctx, 20, 0x28FFFFFF, 0x44FFFFFF));
        loadMoreBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams lmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lmLp.topMargin = GlassStyle.dp(ctx, 14);
        loadMoreBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!isLoading && hasNext) {
                    loadPath(currentPath, currentLabel, false);
                }
            }
        });
        inner.addView(loadMoreBtn, lmLp);

        scrollView.addView(inner);
        outer.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(outer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(ctx);
        progressBar.setVisibility(View.GONE);
        addView(progressBar, new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36), Gravity.CENTER));

        renderCategoryChips();
    }

    public void loadPath(String path, String label, final boolean reset) {
        this.currentPath = path;
        this.currentLabel = label;
        if (reset) {
            currentPage = 1;
            loadedItems.clear();
            gridContainer.removeAllViews();
            scrollView.scrollTo(0, 0);
        } else {
            currentPage++;
        }

        headingTv.setText(label);
        renderCategoryChips();
        isLoading = true;
        progressBar.setVisibility(reset ? View.VISIBLE : View.GONE);
        loadMoreBtn.setText("Loading…");

        if (!store.isHdHubActive() && "/collections".equals(path)) {
            sortBtn.setVisibility(View.GONE);
            loadCollections();
            return;
        }
        boolean supportsSort = !store.isHdHubActive() && !path.contains("/episodes");
        sortBtn.setVisibility(supportsSort ? View.VISIBLE : View.GONE);

        String fullPath = path;
        if (supportsSort && sortIndex > 0) {
            String sep = fullPath.contains("?") ? "&" : "?";
            fullPath = fullPath + sep + "sort=" + SORT_KEYS[sortIndex];
        }

        final String reqPath = fullPath;
        final int page = currentPage;
        final boolean useHdHub = store.isHdHubActive();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final CatalogPage res = useHdHub
                            ? store.getHdHubApi().fetchCatalog(reqPath, page)
                            : store.getApi().fetchCatalog(reqPath, page);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            isLoading = false;
                            progressBar.setVisibility(View.GONE);
                            loadedItems.addAll(res.items);
                            hasNext = res.hasNext;
                            renderPosterGrid();
                            loadMoreBtn.setVisibility(hasNext ? View.VISIBLE : View.GONE);
                            loadMoreBtn.setText("Load More (Page " + res.currentPage + " / " + res.totalPages + ")");
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            isLoading = false;
                            progressBar.setVisibility(View.GONE);
                            loadMoreBtn.setText("Retry");
                        }
                    });
                }
            }
        });
    }

    private void loadCollections() {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<HomeFeed.NetworkBadge> cols = store.getApi().fetchCollections();
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            isLoading = false;
                            progressBar.setVisibility(View.GONE);
                            hasNext = false;
                            loadMoreBtn.setVisibility(View.GONE);
                            renderCollectionCards(cols);
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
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
        CategoryChip[] list = store.isHdHubActive() ? HDHUB_CATEGORIES : CATEGORIES;
        for (final CategoryChip c : list) {
            boolean active = c.path.equals(currentPath);
            TextView tv = new TextView(ctx);
            tv.setText(c.label);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(12.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 7),
                    GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 7));
            tv.setBackground(active
                    ? GlassStyle.tintedAccentButton(ctx, 16)
                    : GlassStyle.glassPanel(ctx, 16, 0x20FFFFFF, 0x30FFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = GlassStyle.dp(ctx, 8);
            tv.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadPath(c.path, c.label, true);
                }
            });
            chipsRow.addView(tv, lp);
        }
    }

    private void renderCollectionCards(List<HomeFeed.NetworkBadge> cols) {
        gridContainer.removeAllViews();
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
            gridContainer.addView(row, lp);
        }
    }

    private void renderPosterGrid() {
        gridContainer.removeAllViews();
        Context ctx = getContext();
        if (loadedItems.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("No titles found in this category.");
            empty.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, GlassStyle.dp(ctx, 40), 0, 0);
            gridContainer.addView(empty);
            return;
        }

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cols = screenW > GlassStyle.dp(ctx, 640) ? 4 : 3;
        int gap = GlassStyle.dp(ctx, 10);
        int sidePad = GlassStyle.dp(ctx, 28);
        int cardW = Math.max(GlassStyle.dp(ctx, 90), (screenW - sidePad - gap * (cols - 1)) / cols);
        int cardH = (int) (cardW * 1.48f);

        for (int i = 0; i < loadedItems.size(); i += cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                if (idx < loadedItems.size()) {
                    LinearLayout card = CardViews.createPosterCard(ctx, loadedItems.get(idx), cardW, cardH, store);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (c < cols - 1) {
                        lp.rightMargin = gap;
                    }
                    row.addView(card, lp);
                } else {
                    View spacer = new View(ctx);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, 1);
                    if (c < cols - 1) {
                        lp.rightMargin = gap;
                    }
                    row.addView(spacer, lp);
                }
            }
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = GlassStyle.dp(ctx, 14);
            gridContainer.addView(row, rowLp);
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
                            loadPath(currentPath, currentLabel, true);
                        }
                    }
                })
                .show();
    }

    @Override
    public void onLibraryChanged() {
        if (!"/collections".equals(currentPath) && !loadedItems.isEmpty()) {
            renderPosterGrid();
        }
    }

    @Override
    public void onSourceChanged(String activeSource) {
        if (sourceToggleBtn != null) {
            sourceToggleBtn.setText(store.isHdHubActive() ? "HDHub4u ⇄" : "MultiMovies ⇄");
        }
        if (store.isHdHubActive()) {
            loadPath("/", "Latest", true);
        } else {
            loadPath("/catalog", "All", true);
        }
    }

    public void destroy() {
        store.removeListener(this);
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }
}
