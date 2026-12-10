package com.multimovies.app.ui;

import android.content.Context;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.multimovies.app.R;
import com.multimovies.app.data.BootstrapCache;
import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.HomeFeed;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.ImageLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native Home tab: featured hero carousel, networks, continue watching, shelves, episodes, top 10. */
public class HomeTabView extends FrameLayout
        implements LibraryStore.OnLibraryChangedListener, LibraryStore.OnSourceChangedListener {

    public interface OnNavigateExploreListener {
        void onOpenExplorePath(String path, String label);
    }

    private final LibraryStore store;
    private final OnNavigateExploreListener navListener;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ScrollView scrollView;
    private LinearLayout rootList;
    private ProgressBar loadingSpinner;
    private LinearLayout errorBox;
    private LinearLayout continueSection;
    private LinearLayout continueRail;

    private HomeFeed feed;
    private List<TitleItem> heroSlides = java.util.Collections.emptyList();
    private int heroIndex = 0;
    private boolean topShowMovies = true;

    private ImageView heroBackdrop;
    private TextView heroKicker;
    private TextView heroTitle;
    private TextView heroMeta;
    private TextView heroOverview;
    private TextView heroPageBadge;
    private ImageView heroSaveBtn;
    private LinearLayout heroDotsRow;
    private LinearLayout topListRows;
    private TextView topMoviesTab;
    private TextView topSeriesTab;

    private final Runnable heroAutoTask = new Runnable() {
        @Override
        public void run() {
            if (feed != null && heroSlides.size() > 1) {
                showHeroSlide((heroIndex + 1) % heroSlides.size());
                handler.postDelayed(this, 5500L);
            }
        }
    };

    public HomeTabView(Context context, LibraryStore store, OnNavigateExploreListener navListener) {
        super(context);
        this.store = store;
        this.navListener = navListener;
        buildLayout();
        store.addListener(this);
        store.addSourceListener(this);
        loadFeed();
    }

    private void buildLayout() {
        setBackgroundColor(GlassStyle.COLOR_BG);

        scrollView = new ScrollView(getContext());
        scrollView.setVerticalScrollBarEnabled(false);

        rootList = new LinearLayout(getContext());
        rootList.setOrientation(LinearLayout.VERTICAL);
        rootList.setPadding(0, 0, 0, GlassStyle.dp(getContext(), 108));
        scrollView.addView(rootList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loadingSpinner = new ProgressBar(getContext());
        addView(loadingSpinner, new FrameLayout.LayoutParams(
                GlassStyle.dp(getContext(), 42), GlassStyle.dp(getContext(), 42), Gravity.CENTER));

        errorBox = new LinearLayout(getContext());
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER);
        errorBox.setPadding(GlassStyle.dp(getContext(), 32), GlassStyle.dp(getContext(), 32),
                GlassStyle.dp(getContext(), 32), GlassStyle.dp(getContext(), 32));
        errorBox.setVisibility(View.GONE);

        TextView errTitle = new TextView(getContext());
        errTitle.setText("Could not reach MultiMovies");
        errTitle.setTextColor(Color.WHITE);
        errTitle.setTextSize(17);
        errTitle.setTypeface(Typeface.DEFAULT_BOLD);
        errorBox.addView(errTitle);

        TextView errSub = new TextView(getContext());
        errSub.setText("Check your connection and try again.");
        errSub.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        errSub.setTextSize(13);
        errSub.setPadding(0, GlassStyle.dp(getContext(), 6), 0, GlassStyle.dp(getContext(), 16));
        errorBox.addView(errSub);

        TextView retry = new TextView(getContext());
        retry.setText("Try Again");
        retry.setTextColor(Color.WHITE);
        retry.setTypeface(Typeface.DEFAULT_BOLD);
        retry.setPadding(GlassStyle.dp(getContext(), 22), GlassStyle.dp(getContext(), 10),
                GlassStyle.dp(getContext(), 22), GlassStyle.dp(getContext(), 10));
        retry.setBackground(GlassStyle.tintedAccentButton(getContext(), 20));
        retry.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                loadFeed();
            }
        });
        errorBox.addView(retry);
        addView(errorBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private int feedRequest;

    public void loadFeed() {
        errorBox.setVisibility(View.GONE);
        final List<TitleItem> history = store.getHistory();
        final String activeSrc = store.getActiveSource();
        final int request = ++feedRequest;
        final HomeFeed[] feeds = new HomeFeed[3];
        if (feed == null) {
            HomeFeed[] boot = BootstrapCache.loadHomeFeeds(getContext());
            boolean hasBoot = false;
            for (int i = 0; i < feeds.length; i++) {
                if (boot[i] != null) {
                    feeds[i] = boot[i];
                    hasBoot = true;
                }
            }
            if (hasBoot) {
                feed = mergedHome(feeds, activeSrc);
                heroSlides = feed.heroSlides;
                preloadHomeArtwork(feed);
                loadingSpinner.setVisibility(View.GONE);
                renderFeed();
            }
        }
        loadingSpinner.setVisibility(feed == null ? View.VISIBLE : View.GONE);
        final int[] finished = {0};
        for (int i = 0; i < feeds.length; i++) {
            final int index = i;
            executor.execute(() -> {
                HomeFeed result = null;
                try {
                    if (index == 0) result = store.getHdPlay4uApi().fetchHome();
                    else if (index == 1) result = store.getApi().fetchHome(history);
                    else result = store.getMovieNationApi().fetchHome();
                } catch (Exception unavailable) {
                    // Other providers can still populate Home.
                }
                final HomeFeed response = result;
                if (response != null) {
                    preloadHomeArtwork(response);
                }
                handler.post(() -> {
                    if (request != feedRequest) return;
                    finished[0]++;
                    feeds[index] = response;
                    if (response != null) {
                        feed = mergedHome(feeds, activeSrc);
                        heroSlides = feed.heroSlides;
                        loadingSpinner.setVisibility(View.GONE);
                        renderFeed();
                    } else if (finished[0] == feeds.length && feed == null) {
                        loadingSpinner.setVisibility(View.GONE);
                        errorBox.setVisibility(View.VISIBLE);
                    }
                });
            });
        }
    }

    private HomeFeed mergedHome(HomeFeed[] feeds, String activeSource) {
        HomeFeed combined = new HomeFeed();
        List<List<TitleItem>> catalogs = new java.util.ArrayList<>();
        for (HomeFeed provider : feeds) {
            if (provider == null) continue;
            List<TitleItem> titles = new java.util.ArrayList<>(provider.heroSlides);
            for (HomeFeed.Shelf shelf : provider.shelves) titles.addAll(shelf.items);
            titles.addAll(provider.topMovies);
            titles.addAll(provider.topSeries);
            catalogs.add(titles);
        }
        HomeFeed.Shelf movies = new HomeFeed.Shelf("Multimovie", "Movies", "/movies");
        HomeFeed.Shelf series = new HomeFeed.Shelf("Multimovie", "Shows", "/series");
        for (TitleItem item : com.multimovies.app.model.SourceCatalog.merge(catalogs)) {
            if (combined.heroSlides.size() < 12) combined.heroSlides.add(item);
            HomeFeed.Shelf shelf = item.isSeries() ? series : movies;
            if (shelf.items.size() < 36) shelf.items.add(item);
        }
        if (!movies.items.isEmpty()) combined.shelves.add(movies);
        if (!series.items.isEmpty()) combined.shelves.add(series);
        int selected = LibraryStore.SOURCE_HDPLAY4U.equals(activeSource) ? 0
                : LibraryStore.SOURCE_MOVIENATION.equals(activeSource) ? 2 : 1;
        if (feeds[selected] != null) {
            combined.networks.addAll(feeds[selected].networks);
            combined.latestEpisodes.addAll(feeds[selected].latestEpisodes);
            combined.topMovies.addAll(feeds[selected].topMovies);
            combined.topSeries.addAll(feeds[selected].topSeries);
        }
        return combined;
    }

    private void renderFeed() {
        handler.removeCallbacks(heroAutoTask);
        rootList.removeAllViews();
        if (feed == null) {
            return;
        }

        if (!heroSlides.isEmpty()) {
            rootList.addView(buildHeroSection());
            int keepIdx = (heroIndex >= 0 && heroIndex < heroSlides.size()) ? heroIndex : 0;
            showHeroSlide(keepIdx);
            if (heroSlides.size() > 1) {
                handler.postDelayed(heroAutoTask, 5500L);
            }
        }

        // Networks Rail
        if (!feed.networks.isEmpty()) {
            rootList.addView(buildNetworksSection());
        }

        // Continue Watching (Local History)
        continueSection = buildContinueWatchingSection();
        rootList.addView(continueSection);
        refreshContinueWatching();

        // Shelves
        for (HomeFeed.Shelf shelf : feed.shelves) {
            rootList.addView(buildPosterShelf(shelf));
        }

        // Latest Episodes
        if (!feed.latestEpisodes.isEmpty()) {
            rootList.addView(buildLatestEpisodesSection());
        }

        // Top Rated Ranked List
        if (!feed.topMovies.isEmpty() || !feed.topSeries.isEmpty()) {
            rootList.addView(buildTopRatedSection());
        }
    }

    private FrameLayout buildHeroSection() {
        final Context ctx = getContext();
        FrameLayout hero = new FrameLayout(ctx);
        hero.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 456)));

        heroBackdrop = new ImageView(ctx);
        heroBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroBackdrop.setBackgroundColor(0xFF10141C);
        hero.addView(heroBackdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View topScrim = new View(ctx);
        topScrim.setBackground(GlassStyle.heroScrimTop());
        hero.addView(topScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 120), Gravity.TOP));

        View botScrim = new View(ctx);
        botScrim.setBackground(GlassStyle.heroScrimBottom());
        hero.addView(botScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 280), Gravity.BOTTOM));

        // Text-only brand wordmark floating over hero (no bar/box background)
        TextView brandTitle = new TextView(ctx);
        brandTitle.setText("Multimovie");
        brandTitle.setTextColor(Color.WHITE);
        brandTitle.setTextSize(25);
        brandTitle.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        brandTitle.setShadowLayer(12f, 0f, 3f, 0xCC000000);
        FrameLayout.LayoutParams btLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        btLp.setMargins(GlassStyle.dp(ctx, 18),
                GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 10), 0, 0);
        hero.addView(brandTitle, btLp);



        LinearLayout copy = new LinearLayout(ctx);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(GlassStyle.dp(ctx, 18), 0, GlassStyle.dp(ctx, 18), GlassStyle.dp(ctx, 18));

        LinearLayout kickerRow = new LinearLayout(ctx);
        kickerRow.setOrientation(LinearLayout.HORIZONTAL);
        kickerRow.setGravity(Gravity.CENTER_VERTICAL);

        heroKicker = new TextView(ctx);
        heroKicker.setTextColor(Color.WHITE);
        heroKicker.setTextSize(10.5f);
        heroKicker.setTypeface(Typeface.DEFAULT_BOLD);
        heroKicker.setLetterSpacing(0.1f);
        heroKicker.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4));
        heroKicker.setBackground(GlassStyle.glassPanel(ctx, 12, 0x99121722, 0x44FFFFFF));
        kickerRow.addView(heroKicker);

        View spacer = new View(ctx);
        kickerRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        heroPageBadge = new TextView(ctx);
        heroPageBadge.setTextColor(Color.WHITE);
        heroPageBadge.setTextSize(10.5f);
        heroPageBadge.setTypeface(Typeface.DEFAULT_BOLD);
        heroPageBadge.setPadding(GlassStyle.dp(ctx, 9), GlassStyle.dp(ctx, 3),
                GlassStyle.dp(ctx, 9), GlassStyle.dp(ctx, 3));
        heroPageBadge.setBackground(GlassStyle.glassPanel(ctx, 12, 0x8810141E, 0x38FFFFFF));
        kickerRow.addView(heroPageBadge);
        copy.addView(kickerRow);

        heroTitle = new TextView(ctx);
        heroTitle.setTextColor(Color.WHITE);
        heroTitle.setTextSize(26);
        heroTitle.setTypeface(Typeface.DEFAULT_BOLD);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroTitle.setPadding(0, GlassStyle.dp(ctx, 8), 0, 0);
        copy.addView(heroTitle);

        heroMeta = new TextView(ctx);
        heroMeta.setTextColor(GlassStyle.COLOR_GOLD);
        heroMeta.setTextSize(12.5f);
        heroMeta.setTypeface(Typeface.DEFAULT_BOLD);
        heroMeta.setPadding(0, GlassStyle.dp(ctx, 4), 0, 0);
        copy.addView(heroMeta);

        heroOverview = new TextView(ctx);
        heroOverview.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        heroOverview.setTextSize(12.5f);
        heroOverview.setMaxLines(2);
        heroOverview.setEllipsize(TextUtils.TruncateAt.END);
        heroOverview.setPadding(0, GlassStyle.dp(ctx, 6), 0, 0);
        copy.addView(heroOverview);

        LinearLayout ctaRow = new LinearLayout(ctx);
        ctaRow.setOrientation(LinearLayout.HORIZONTAL);
        ctaRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ctaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctaLp.topMargin = GlassStyle.dp(ctx, 12);

        TextView watchBtn = new TextView(ctx);
        watchBtn.setText("▶  Watch Now");
        watchBtn.setTextColor(Color.WHITE);
        watchBtn.setTextSize(13.5f);
        watchBtn.setTypeface(Typeface.DEFAULT_BOLD);
        watchBtn.setPadding(GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 10));
        watchBtn.setBackground(GlassStyle.tintedAccentButton(ctx, 20));
        watchBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (feed != null && !heroSlides.isEmpty()) {
                    CardViews.openDetail(ctx, heroSlides.get(heroIndex));
                }
            }
        });
        ctaRow.addView(watchBtn);

        heroSaveBtn = new ImageView(ctx);
        heroSaveBtn.setImageResource(R.drawable.ic_add);
        int sPad = GlassStyle.dp(ctx, 10);
        heroSaveBtn.setPadding(sPad, sPad, sPad, sPad);
        heroSaveBtn.setBackground(GlassStyle.glassCircle(ctx, 0x33FFFFFF, 0x48FFFFFF));
        LinearLayout.LayoutParams hsLp = new LinearLayout.LayoutParams(
                GlassStyle.dp(ctx, 40), GlassStyle.dp(ctx, 40));
        hsLp.leftMargin = GlassStyle.dp(ctx, 10);
        heroSaveBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (feed != null && !heroSlides.isEmpty()) {
                    TitleItem cur = heroSlides.get(heroIndex);
                    store.toggleWatchlist(cur);
                    refreshHeroSaveIcon(cur);
                }
            }
        });
        ctaRow.addView(heroSaveBtn, hsLp);

        View sp2 = new View(ctx);
        ctaRow.addView(sp2, new LinearLayout.LayoutParams(0, 1, 1f));

        // Hero Prev / Next Glass Arrows
        ImageView prevBtn = new ImageView(ctx);
        prevBtn.setImageResource(R.drawable.ic_skip_prev);
        prevBtn.setPadding(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 8),
                GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 8));
        prevBtn.setBackground(GlassStyle.glassCircle(ctx, 0x26FFFFFF, 0x36FFFFFF));
        prevBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (feed != null && heroSlides.size() > 1) {
                    showHeroSlide((heroIndex - 1 + heroSlides.size()) % heroSlides.size());
                }
            }
        });
        ctaRow.addView(prevBtn, new LinearLayout.LayoutParams(GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36)));

        ImageView nextBtn = new ImageView(ctx);
        nextBtn.setImageResource(R.drawable.ic_skip_next);
        nextBtn.setPadding(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 8),
                GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 8));
        nextBtn.setBackground(GlassStyle.glassCircle(ctx, 0x26FFFFFF, 0x36FFFFFF));
        LinearLayout.LayoutParams nxLp = new LinearLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36));
        nxLp.leftMargin = GlassStyle.dp(ctx, 8);
        nextBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (feed != null && heroSlides.size() > 1) {
                    showHeroSlide((heroIndex + 1) % heroSlides.size());
                }
            }
        });
        ctaRow.addView(nextBtn, nxLp);

        copy.addView(ctaRow, ctaLp);

        heroDotsRow = new LinearLayout(ctx);
        heroDotsRow.setOrientation(LinearLayout.HORIZONTAL);
        heroDotsRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drLp.topMargin = GlassStyle.dp(ctx, 12);
        copy.addView(heroDotsRow, drLp);

        hero.addView(copy, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        hero.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (feed != null && !heroSlides.isEmpty()) {
                    CardViews.openDetail(ctx, heroSlides.get(heroIndex));
                }
            }
        });
        return hero;
    }

    private void showHeroSlide(int index) {
        if (feed == null || heroSlides.isEmpty()) {
            return;
        }
        heroIndex = index;
        TitleItem item = heroSlides.get(index);
        ImageLoader loader = ImageLoader.get(getContext());
        loader.load(item.backdrop == null || item.backdrop.isEmpty() ? item.poster : item.backdrop, heroBackdrop, 960);
        if (heroSlides.size() > 1) {
            List<String> nextHeroUrls = new ArrayList<String>(2);
            for (int step = 1; step <= 2 && step < heroSlides.size(); step++) {
                TitleItem nextItem = heroSlides.get((index + step) % heroSlides.size());
                String u = (nextItem.backdrop != null && !nextItem.backdrop.isEmpty())
                        ? nextItem.backdrop : nextItem.poster;
                if (u != null && !u.isEmpty()) nextHeroUrls.add(u);
            }
            loader.preload(nextHeroUrls, 960, ImageLoader.PRIORITY_PRELOAD);
        }
        heroKicker.setText(item.catalogSourceLabel());
        heroTitle.setText(item.title);

        StringBuilder meta = new StringBuilder();
        if (!item.rating.isEmpty()) meta.append("★ ").append(item.rating);
        if (!item.year.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(item.year);
        meta.append(meta.length() > 0 ? "  ·  " : "").append(item.isSeries() ? "Series" : "Movie");
        if (!item.quality.isEmpty()) meta.append("  ·  ").append(item.quality);
        heroMeta.setText(meta.toString());

        heroOverview.setText(item.overview);
        heroPageBadge.setText((index + 1) + " / " + heroSlides.size());
        refreshHeroSaveIcon(item);

        heroDotsRow.removeAllViews();
        for (int i = 0; i < heroSlides.size(); i++) {
            View dot = new View(getContext());
            boolean active = i == index;
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(GlassStyle.dp(getContext(), 4));
            gd.setColor(active ? GlassStyle.COLOR_ACCENT : 0x55FFFFFF);
            dot.setBackground(gd);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    GlassStyle.dp(getContext(), active ? 18 : 6), GlassStyle.dp(getContext(), 4));
            lp.leftMargin = GlassStyle.dp(getContext(), 3);
            lp.rightMargin = GlassStyle.dp(getContext(), 3);
            heroDotsRow.addView(dot, lp);
        }
    }

    private void preloadHomeArtwork(HomeFeed f) {
        ImageLoader loader = ImageLoader.get(getContext());
        int cardW = GlassStyle.dp(getContext(), 116);
        List<String> heroUrls = new ArrayList<String>(3);
        for (int i = 0; i < f.heroSlides.size() && i < 3; i++) {
            TitleItem h = f.heroSlides.get(i);
            String u = (h.backdrop != null && !h.backdrop.isEmpty()) ? h.backdrop : h.poster;
            if (u != null && !u.isEmpty()) heroUrls.add(u);
        }
        loader.preload(heroUrls, 960, ImageLoader.PRIORITY_VISIBLE);

        List<String> posterUrls = new ArrayList<String>(24);
        for (HomeFeed.Shelf s : f.shelves) {
            for (int i = 0; i < s.items.size() && posterUrls.size() < 24; i++) {
                TitleItem it = s.items.get(i);
                String u = (it.poster != null && !it.poster.isEmpty()) ? it.poster : it.backdrop;
                if (u != null && !u.isEmpty()) posterUrls.add(u);
            }
            if (posterUrls.size() >= 24) break;
        }
        loader.preload(posterUrls, cardW, ImageLoader.PRIORITY_PRELOAD);
    }

    private void refreshHeroSaveIcon(TitleItem item) {
        if (heroSaveBtn == null || item == null) {
            return;
        }
        boolean saved = item.titleId > 0 && store.isInWatchlist(item.titleId);
        heroSaveBtn.setImageResource(saved ? R.drawable.ic_check : R.drawable.ic_add);
        heroSaveBtn.setColorFilter(saved ? GlassStyle.COLOR_ACCENT : Color.WHITE);
    }

    private LinearLayout buildNetworksSection() {
        final Context ctx = getContext();
        LinearLayout sec = new LinearLayout(ctx);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setPadding(0, GlassStyle.dp(ctx, 10), 0, GlassStyle.dp(ctx, 8));

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(GlassStyle.dp(ctx, 16), 0, GlassStyle.dp(ctx, 16), 0);

        for (final HomeFeed.NetworkBadge net : feed.networks) {
            TextView pill = new TextView(ctx);
            pill.setText(net.name);
            pill.setTextColor(Color.WHITE);
            pill.setTextSize(12.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setPadding(GlassStyle.dp(ctx, 15), GlassStyle.dp(ctx, 9),
                    GlassStyle.dp(ctx, 15), GlassStyle.dp(ctx, 9));
            int tint = (0x38 << 24) | (net.accentColor & 0x00FFFFFF);
            pill.setBackground(GlassStyle.glassPanel(ctx, 18, tint, 0x3AFFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = GlassStyle.dp(ctx, 8);
            pill.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (navListener != null) {
                        navListener.onOpenExplorePath(net.path, net.name);
                    }
                }
            });
            row.addView(pill, lp);
        }
        scroll.addView(row);
        sec.addView(scroll);
        return sec;
    }

    private LinearLayout buildContinueWatchingSection() {
        Context ctx = getContext();
        LinearLayout sec = new LinearLayout(ctx);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setPadding(0, GlassStyle.dp(ctx, 14), 0, 0);
        sec.addView(buildSectionHeader("PICK UP YOUR STORY", "Continue watching", null));

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        continueRail = new LinearLayout(ctx);
        continueRail.setOrientation(LinearLayout.HORIZONTAL);
        continueRail.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 8),
                GlassStyle.dp(ctx, 16), 0);
        scroll.addView(continueRail);
        sec.addView(scroll);
        return sec;
    }

    private void refreshContinueWatching() {
        if (continueSection == null || continueRail == null) {
            return;
        }
        List<TitleItem> hist = store.getHistory();
        if (hist.isEmpty()) {
            continueSection.setVisibility(View.GONE);
            return;
        }
        continueSection.setVisibility(View.VISIBLE);
        continueRail.removeAllViews();
        int w = GlassStyle.dp(getContext(), 200);
        int h = GlassStyle.dp(getContext(), 112);
        int limit = Math.min(hist.size(), 12);
        for (int i = 0; i < limit; i++) {
            LinearLayout card = CardViews.createContinueCard(getContext(), hist.get(i), w, h);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
            lp.rightMargin = GlassStyle.dp(getContext(), 12);
            continueRail.addView(card, lp);
        }
    }

    private LinearLayout buildPosterShelf(final HomeFeed.Shelf shelf) {
        Context ctx = getContext();
        LinearLayout sec = new LinearLayout(ctx);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setPadding(0, GlassStyle.dp(ctx, 20), 0, 0);
        sec.addView(buildSectionHeader(shelf.kicker, shelf.title, new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (navListener != null && shelf.actionPath != null) {
                    navListener.onOpenExplorePath(shelf.actionPath, shelf.title);
                }
            }
        }));

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout rail = new LinearLayout(ctx);
        rail.setOrientation(LinearLayout.HORIZONTAL);
        rail.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 16), 0);

        int w = GlassStyle.dp(ctx, 122);
        int h = GlassStyle.dp(ctx, 182);
        for (TitleItem item : shelf.items) {
            LinearLayout card = CardViews.createPosterCard(ctx, item, w, h, store);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
            lp.rightMargin = GlassStyle.dp(ctx, 11);
            rail.addView(card, lp);
        }
        scroll.addView(rail);
        sec.addView(scroll);
        return sec;
    }

    private LinearLayout buildLatestEpisodesSection() {
        Context ctx = getContext();
        LinearLayout sec = new LinearLayout(ctx);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setPadding(0, GlassStyle.dp(ctx, 22), 0, 0);
        sec.addView(buildSectionHeader("THE STORY CONTINUES", "Latest episodes", new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (navListener != null) {
                    navListener.onOpenExplorePath("/episodes", "Episodes");
                }
            }
        }));

        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout rail = new LinearLayout(ctx);
        rail.setOrientation(LinearLayout.HORIZONTAL);
        rail.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 16), 0);

        int w = GlassStyle.dp(ctx, 196);
        int h = GlassStyle.dp(ctx, 110);
        for (HomeFeed.EpisodeCard ep : feed.latestEpisodes) {
            LinearLayout card = CardViews.createEpisodeCard(ctx, ep, w, h);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
            lp.rightMargin = GlassStyle.dp(ctx, 12);
            rail.addView(card, lp);
        }
        scroll.addView(rail);
        sec.addView(scroll);
        return sec;
    }

    private LinearLayout buildTopRatedSection() {
        Context ctx = getContext();
        LinearLayout sec = new LinearLayout(ctx);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 24), GlassStyle.dp(ctx, 16), 0);

        TextView kicker = new TextView(ctx);
        kicker.setText("TOP RATED · CRITICS & FANS");
        kicker.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        kicker.setTextSize(10.5f);
        kicker.setLetterSpacing(0.12f);
        kicker.setTypeface(Typeface.DEFAULT_BOLD);
        sec.addView(kicker);

        LinearLayout tabRow = new LinearLayout(ctx);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        tabRow.setPadding(0, GlassStyle.dp(ctx, 6), 0, GlassStyle.dp(ctx, 10));

        topMoviesTab = makeSegmentButton("Top Movies", true);
        topMoviesTab.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                topShowMovies = true;
                refreshTopList();
            }
        });
        tabRow.addView(topMoviesTab);

        topSeriesTab = makeSegmentButton("Top Shows", false);
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsLp.leftMargin = GlassStyle.dp(ctx, 8);
        topSeriesTab.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                topShowMovies = false;
                refreshTopList();
            }
        });
        tabRow.addView(topSeriesTab, tsLp);
        sec.addView(tabRow);

        topListRows = new LinearLayout(ctx);
        topListRows.setOrientation(LinearLayout.VERTICAL);
        topListRows.setPadding(GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 6));
        topListRows.setBackground(GlassStyle.glassPanel(ctx, 20, 0xCC111622, 0x2EFFFFFF));
        sec.addView(topListRows);

        refreshTopList();
        return sec;
    }

    private TextView makeSegmentButton(String text, boolean active) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(GlassStyle.dp(getContext(), 16), GlassStyle.dp(getContext(), 8),
                GlassStyle.dp(getContext(), 16), GlassStyle.dp(getContext(), 8));
        tv.setBackground(active
                ? GlassStyle.tintedAccentButton(getContext(), 18)
                : GlassStyle.glassPanel(getContext(), 18, 0x1EFFFFFF, 0x30FFFFFF));
        return tv;
    }

    private void refreshTopList() {
        if (feed == null || topListRows == null) {
            return;
        }
        topMoviesTab.setBackground(topShowMovies
                ? GlassStyle.tintedAccentButton(getContext(), 18)
                : GlassStyle.glassPanel(getContext(), 18, 0x1EFFFFFF, 0x30FFFFFF));
        topSeriesTab.setBackground(!topShowMovies
                ? GlassStyle.tintedAccentButton(getContext(), 18)
                : GlassStyle.glassPanel(getContext(), 18, 0x1EFFFFFF, 0x30FFFFFF));

        topListRows.removeAllViews();
        List<TitleItem> list = topShowMovies ? feed.topMovies : feed.topSeries;
        final Context ctx = getContext();
        for (int i = 0; i < list.size(); i++) {
            final TitleItem item = list.get(i);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(GlassStyle.dp(ctx, 4), GlassStyle.dp(ctx, 7),
                    GlassStyle.dp(ctx, 4), GlassStyle.dp(ctx, 7));

            TextView rank = new TextView(ctx);
            rank.setText(String.format(java.util.Locale.US, "%02d", i + 1));
            rank.setTextColor(i < 3 ? GlassStyle.COLOR_ACCENT : GlassStyle.COLOR_TEXT_MUTED);
            rank.setTextSize(15);
            rank.setTypeface(Typeface.DEFAULT_BOLD);
            rank.setWidth(GlassStyle.dp(ctx, 30));
            row.addView(rank);

            ImageView thumb = new ImageView(ctx);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(GlassStyle.COLOR_CARD);
            GlassStyle.clipRounded(thumb, 8);
            ImageLoader.get(ctx).load(item.poster, thumb, GlassStyle.dp(ctx, 46));
            row.addView(thumb, new LinearLayout.LayoutParams(
                    GlassStyle.dp(ctx, 42), GlassStyle.dp(ctx, 62)));

            LinearLayout info = new LinearLayout(ctx);
            info.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            inLp.leftMargin = GlassStyle.dp(ctx, 12);
            inLp.rightMargin = GlassStyle.dp(ctx, 8);

            TextView t = new TextView(ctx);
            t.setText(item.title);
            t.setTextColor(Color.WHITE);
            t.setTextSize(13.5f);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setMaxLines(1);
            t.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(t);

            TextView meta = new TextView(ctx);
            String m = (!item.year.isEmpty() ? item.year + "  ·  " : "")
                    + (!item.rating.isEmpty() ? "★ " + item.rating : "");
            meta.setText(m);
            meta.setTextColor(GlassStyle.COLOR_GOLD);
            meta.setTextSize(11.5f);
            info.addView(meta);
            row.addView(info, inLp);

            ImageView chev = new ImageView(ctx);
            chev.setImageResource(R.drawable.ic_chevron_right);
            chev.setColorFilter(GlassStyle.COLOR_TEXT_MUTED);
            row.addView(chev, new LinearLayout.LayoutParams(
                    GlassStyle.dp(ctx, 18), GlassStyle.dp(ctx, 18)));

            row.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    CardViews.openDetail(ctx, item);
                }
            });
            topListRows.addView(row);
        }
    }

    private LinearLayout buildSectionHeader(String kicker, String title, OnClickListener viewAllClick) {
        Context ctx = getContext();
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.BOTTOM);
        header.setPadding(GlassStyle.dp(ctx, 16), 0, GlassStyle.dp(ctx, 16), 0);

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView k = new TextView(ctx);
        k.setText(kicker);
        k.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        k.setTextSize(10);
        k.setLetterSpacing(0.12f);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(k);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(t);

        header.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (viewAllClick != null) {
            TextView all = new TextView(ctx);
            all.setText("View all ›");
            all.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
            all.setTextSize(12.5f);
            all.setTypeface(Typeface.DEFAULT_BOLD);
            all.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4),
                    GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4));
            all.setBackground(GlassStyle.glassPanel(ctx, 12, 0x1AFFFFFF, 0x26FFFFFF));
            all.setOnClickListener(viewAllClick);
            header.addView(all);
        }
        return header;
    }

    @Override
    public void onLibraryChanged() {
        refreshContinueWatching();
        if (feed != null && !heroSlides.isEmpty()) {
            refreshHeroSaveIcon(heroSlides.get(heroIndex));
        }
    }

    @Override
    public void onSourceChanged(String activeSource) {
        feed = null;
        rootList.removeAllViews();
        scrollView.scrollTo(0, 0);
        loadFeed();
    }

    public void destroy() {
        store.removeListener(this);
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        feedRequest++;
        executor.shutdownNow();
    }
}
