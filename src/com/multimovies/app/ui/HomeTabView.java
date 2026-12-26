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
    private GenreFeed genres;
    private LinearLayout primarySections;

    private void excludeShelves(){
        if(feed!=null)
            for(HomeFeed.Shelf shelf:feed.shelves) genres.exclude(shelf.items);
    }
    private ProgressBar loadingSpinner;
    private LinearLayout errorBox;
    private LinearLayout continueSection;
    private LinearLayout continueRail;
    private TextView continueClearAll;

    private HomeFeed feed;
    private List<TitleItem> heroSlides = java.util.Collections.emptyList();
    private int heroIndex = 0;
    private FrameLayout heroView;
    private int heroRequest;
    private boolean advancing;
    private boolean topShowMovies = true;
    private boolean isActive = true;
    private boolean pendingRender = false;

    private static final class SessionSnapshot {
        String sourceKey;
        HomeFeed[] feeds;
        HomeFeed merged;
        int heroIndex;
        boolean topShowMovies = true;
        int scrollY;
        boolean allSettled;
        long updatedAtMs;
    }

    private static SessionSnapshot sessionCache;

    private ImageView heroBackdrop;
    private TextView heroTitle;
    private TextView heroMeta;
    private TextView heroOverview;
    private ImageView heroSaveBtn;
    private LinearLayout heroDotsRow;
    private LinearLayout topListRows;
    private TextView topMoviesTab;
    private TextView topSeriesTab;

    private final Runnable heroAutoTask = new Runnable() {
        @Override
        public void run() {
            if (!isActive || heroView == null) {
                handler.removeCallbacks(heroAutoTask);
                return;
            }
            if (feed != null && heroSlides.size() > 1) {
                if (!advancing) advanceHero(1);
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
        if(SpatialMotion.enabled(getContext())) scrollView.getViewTreeObserver().addOnScrollChangedListener(()->{
            if(heroBackdrop!=null)heroBackdrop.setTranslationY(Math.min(scrollView.getScrollY()*.22f,heroBackdrop.getHeight()*.15f));
        });

        genres = new GenreFeed(getContext(),store,true,null);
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

    private String currentSourceKey() {
        return store.getActiveSource() + "\n" + store.getMovieNationBaseUrl()
                + "\n" + store.getHdPlay4uBaseUrl();
    }

    private void snapshotPosition() {
        if (sessionCache != null && currentSourceKey().equals(sessionCache.sourceKey)) {
            sessionCache.heroIndex = heroIndex;
            sessionCache.topShowMovies = topShowMovies;
            if (scrollView != null) {
                sessionCache.scrollY = scrollView.getScrollY();
            }
        }
    }

    public void setActive(boolean active) {
        if (this.isActive == active) {
            return;
        }
        this.isActive = active;
        handler.removeCallbacks(heroAutoTask);
        if (active) {
            if (pendingRender && feed != null) {
                pendingRender = false;
                renderFeed();
            }
            if (feed != null && heroSlides.size() > 1) {
                handler.postDelayed(heroAutoTask, 5500L);
            }
        } else {
            snapshotPosition();
        }
    }

    public void loadFeed() {
        errorBox.setVisibility(View.GONE);
        final List<TitleItem> history = store.getHistory();
        final String activeSrc = store.getActiveSource();
        final String sourceKey = currentSourceKey();
        final int request = ++feedRequest;
        final HomeFeed[] feeds = new HomeFeed[4];

        SessionSnapshot cached = sessionCache;
        if (feed == null && cached != null && sourceKey.equals(cached.sourceKey) && cached.merged != null) {
            if (cached.feeds != null) {
                System.arraycopy(cached.feeds, 0, feeds, 0, Math.min(feeds.length, cached.feeds.length));
            }
            feed = cached.merged;
            heroIndex = Math.max(0, Math.min(cached.heroIndex, Math.max(0, feed.heroSlides.size() - 1)));
            topShowMovies = cached.topShowMovies;
            preloadHomeArtwork(feed);
            loadingSpinner.setVisibility(View.GONE);
            renderFeed();
            final int restoreScrollY = cached.scrollY;
            if (restoreScrollY > 0) {
                scrollView.post(new Runnable() {
                    @Override
                    public void run() {
                        scrollView.scrollTo(0, restoreScrollY);
                    }
                });
            }
            if (cached.allSettled
                    && (android.os.SystemClock.elapsedRealtime() - cached.updatedAtMs) < 300_000L) {
                return;
            }
        }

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
                preloadHomeArtwork(feed);
                loadingSpinner.setVisibility(View.GONE);
                renderFeed();
            }
        }
        loadingSpinner.setVisibility(feed == null ? View.VISIBLE : View.GONE);
        final int[] finished = {0};
        // Combine closely spaced provider responses into one Home layout.
        final Runnable refresh = () -> {
            if (request != feedRequest) return;
            feed = mergedHome(feeds, activeSrc);
            SessionSnapshot snap = new SessionSnapshot();
            snap.sourceKey = sourceKey;
            snap.feeds = new HomeFeed[]{feeds[0], feeds[1], feeds[2], feeds[3]};
            snap.merged = feed;
            snap.heroIndex = heroIndex;
            snap.topShowMovies = topShowMovies;
            snap.scrollY = scrollView != null ? scrollView.getScrollY() : 0;
            snap.allSettled = finished[0] >= feeds.length;
            snap.updatedAtMs = android.os.SystemClock.elapsedRealtime();
            sessionCache = snap;

            preloadHomeArtwork(feed);
            loadingSpinner.setVisibility(View.GONE);
            if (!isActive && heroView != null) {
                pendingRender = true;
            } else {
                pendingRender = false;
                renderFeed();
            }
        };
        for (int i = 0; i < feeds.length; i++) {
            final int index = i;
            executor.execute(() -> {
                HomeFeed result = null;
                try {
                    if (index == 0) result = store.getHdPlay4uApi().fetchHome();
                    else if (index == 1) result = store.getApi().fetchHome(history);
                    else if (index == 2) result = store.getMovieNationApi().fetchHome();
                    else if (index == 3) result = store.getCinehdApi().fetchHome();
                } catch (Exception unavailable) {
                    // Other providers can still populate Home.
                }
                final HomeFeed response = result;
                handler.post(() -> {
                    if (request != feedRequest) return;
                    finished[0]++;
                    if (response != null) {
                        // Keep bundled shelves when another provider fails or is offline.
                        feeds[index] = response;
                        handler.removeCallbacks(refresh);
                        if (feed == null || finished[0] == feeds.length) refresh.run();
                        else handler.postDelayed(refresh, 150);
                    } else if (finished[0] == feeds.length && feed == null) {
                        loadingSpinner.setVisibility(View.GONE);
                        errorBox.setVisibility(View.VISIBLE);
                    } else if (finished[0] == feeds.length && sessionCache != null
                            && sourceKey.equals(sessionCache.sourceKey)) {
                        sessionCache.allSettled = true;
                        sessionCache.updatedAtMs = android.os.SystemClock.elapsedRealtime();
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
                : LibraryStore.SOURCE_MOVIENATION.equals(activeSource) ? 2
                : LibraryStore.SOURCE_CINEHD.equals(activeSource) ? 3 : 1;
        if (feeds[selected] != null) {
            combined.latestEpisodes.addAll(feeds[selected].latestEpisodes);
            combined.topMovies.addAll(feeds[selected].topMovies);
            combined.topSeries.addAll(feeds[selected].topSeries);
        }
        CatalogCategory south = CatalogCategory.SOUTH;
        combined.networks.add(new HomeFeed.NetworkBadge(south.label, south.mm, 0xFFF59E0B));
        int[] colors = {0xFFE50914, 0xFF38BDF8, 0xFFA855F7, 0xFF22C55E};
        for (CatalogCategory category : CatalogCategory.values()) {
            if (category == south || category == CatalogCategory.ALL || category == CatalogCategory.ADULT) continue;
            combined.networks.add(new HomeFeed.NetworkBadge(category.label, category.mm,
                    colors[combined.networks.size() % colors.length]));
        }
        return combined;
    }

    private void renderFeed() {
        if (feed == null) return;
        // Provider refreshes replace the shelves, never the active image or its clock.
        int keep=heroView==null ? 0 : 1;
        if(rootList.getChildCount()>keep) rootList.removeViews(keep,rootList.getChildCount()-keep);
        if (heroView==null && !feed.heroSlides.isEmpty()) {
            heroSlides=feed.heroSlides;
            heroView=buildHeroSection();
            rootList.addView(heroView);
            int startIdx = (heroIndex >= 0 && heroIndex < heroSlides.size()) ? heroIndex : 0;
            showHeroSlide(startIdx,null);
            if (isActive) {
                handler.removeCallbacks(heroAutoTask);
                handler.postDelayed(heroAutoTask,5500L);
            }
        } else if (heroView!=null && !advancing && !feed.heroSlides.isEmpty()) {
            TitleItem current=heroSlides.get(heroIndex);
            List<TitleItem> updated=new ArrayList<>(feed.heroSlides);
            for(int i=updated.size()-1;i>=0;i--) if(sameHero(updated.get(i),current)) updated.remove(i);
            if(updated.size()>=12) updated.remove(updated.size()-1);
            heroIndex=Math.min(heroIndex,updated.size());
            updated.add(heroIndex,current);
            heroSlides=updated;
            drawHeroDots(heroIndex);
        }

        // Networks Rail
        if (!feed.networks.isEmpty()) {
            rootList.addView(buildNetworksSection());
        }

        primarySections=new LinearLayout(getContext());
        primarySections.setOrientation(LinearLayout.VERTICAL);
        rootList.addView(primarySections);
        // Continue Watching (Local History)
        continueSection = buildContinueWatchingSection();
        primarySections.addView(continueSection);
        refreshContinueWatching();

        // Shelves
        for (HomeFeed.Shelf shelf : feed.shelves) {
            primarySections.addView(buildPosterShelf(shelf));
        }

        // Latest Episodes
        if (!feed.latestEpisodes.isEmpty()) {
            primarySections.addView(buildLatestEpisodesSection());
        }

        // Top Rated Ranked List
        if (!feed.topMovies.isEmpty() || !feed.topSeries.isEmpty()) {
            primarySections.addView(buildTopRatedSection());
        }
        excludeShelves();
        rootList.addView(genres);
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
                    CardViews.openArtwork(heroBackdrop, heroSlides.get(heroIndex), true, 0);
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
                    if(store.toggleWatchlist(cur)) SpatialMotion.save(v,cur);
                    refreshHeroSaveIcon(cur);
                }
            }
        });
        ctaRow.addView(heroSaveBtn, hsLp);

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
                    CardViews.openArtwork(heroBackdrop, heroSlides.get(heroIndex), true, 0);
                }
            }
        });
        return hero;
    }

    private static boolean sameHero(TitleItem a, TitleItem b) {
        return (a.source != null && a.source.equals(b.source) && a.url != null && a.url.equals(b.url)) ||
                (a.title != null && b.title != null && a.title.equalsIgnoreCase(b.title)
                        && (a.year != null ? a.year.equals(b.year) : b.year == null)) ||
                (a.poster != null && !a.poster.isEmpty() && a.poster.equals(b.poster));
    }

    // Bug fix: use iterative loop instead of unbounded recursion which can
    // stack-overflow when many adjacent slides share the same hero URL.
    private void advanceHero(int step) {
        int maxStep = heroSlides.size();
        while (step < maxStep) {
            int index = (heroIndex + step) % heroSlides.size();
            TitleItem item = heroSlides.get(index);
            if (sameHero(item, heroSlides.get(heroIndex))) { step++; continue; }
            String art = item.backdrop == null || item.backdrop.isEmpty() ? item.poster : item.backdrop;
            if (art == null || art.isEmpty()) { step++; continue; }
            advancing = true;
            final int currentStep = step;
            final int ticket = ++heroRequest;
            ImageLoader loader = ImageLoader.get(getContext());
            loader.loadBitmap(art, 960, (url, bitmap) -> {
                if (ticket != heroRequest) return;
                if (bitmap == null || bitmap.isRecycled()) {
                    android.graphics.Bitmap fallback = loader.getCachedBitmap(item.poster, 342);
                    if (fallback == null) { advanceHero(currentStep + 1); return; }
                    bitmap = fallback;
                }
                advancing = false;
                showHeroSlide(index, bitmap);
            });
            return;
        }
        advancing = false;
    }

    private void showHeroSlide(int index, android.graphics.Bitmap ready) {
        heroIndex = index;
        TitleItem item = heroSlides.get(index);
        ImageLoader loader = ImageLoader.get(getContext());
        if(ready==null){
            loader.load(item.backdrop==null || item.backdrop.isEmpty()?item.poster:item.backdrop,heroBackdrop,960);
        }else{
            heroBackdrop.setTag(null);
            heroBackdrop.setImageBitmap(ready);
            if(SpatialMotion.enabled(getContext())){
                heroBackdrop.animate().cancel();
                heroBackdrop.setScaleX(1.05f);
                heroBackdrop.setScaleY(1.05f);
                heroBackdrop.animate().scaleX(1.01f).scaleY(1.01f).setDuration(550).start();
            }
        }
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
        heroTitle.setText(item.title);

        StringBuilder meta = new StringBuilder();
        if (item.rating != null && !item.rating.isEmpty()) meta.append("★ ").append(item.rating);
        if (item.year != null && !item.year.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(item.year);
        meta.append(meta.length() > 0 ? "  ·  " : "").append(item.isSeries() ? "Series" : "Movie");
        if (item.quality != null && !item.quality.isEmpty()) meta.append("  ·  ").append(item.quality);
        heroMeta.setText(meta.toString());

        heroOverview.setText(item.overview);
        refreshHeroSaveIcon(item);

        drawHeroDots(index);
        if (sessionCache != null && currentSourceKey().equals(sessionCache.sourceKey)) {
            sessionCache.heroIndex = index;
        }
    }

    private void drawHeroDots(int index) {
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

    private int shelfWindow() {
        int step = GlassStyle.dp(getContext(), 133);
        return (getResources().getDisplayMetrics().widthPixels + step - 1) / step + 2;
    }

    private void preloadHomeArtwork(HomeFeed f) {
        ImageLoader loader = ImageLoader.get(getContext());
        List<String> posters = new ArrayList<>();
        // Interleave the first screen of each shelf, using the bundled 342px cache keys.
        int count = shelfWindow();
        for (int i = 0; i < count; i++) {
            for (HomeFeed.Shelf shelf : f.shelves) {
                if (i >= shelf.items.size()) continue;
                TitleItem item = shelf.items.get(i);
                String art = (item.poster != null && !item.poster.isEmpty()) ? item.poster : item.backdrop;
                if (art != null && !art.isEmpty()) posters.add(art);
            }
        }
        loader.preload(posters, 342, ImageLoader.PRIORITY_VISIBLE);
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

        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView k = new TextView(ctx);
        k.setText("PICK UP YOUR STORY");
        k.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        k.setTextSize(10);
        k.setLetterSpacing(0.12f);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(k);

        TextView t = new TextView(ctx);
        t.setText("Continue watching");
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        left.addView(t);
        headerRow.addView(left, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearAll = continueClearAll = new TextView(ctx);
        clearAll.setText("Clear All");
        clearAll.setTextColor(GlassStyle.COLOR_ACCENT);
        clearAll.setTextSize(11.5f);
        clearAll.setTypeface(Typeface.DEFAULT_BOLD);
        clearAll.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4));
        clearAll.setBackground(GlassStyle.glassPanel(ctx, 12, 0x1AFFFFFF, 0x26FFFFFF));
        clearAll.setVisibility(View.GONE);
        clearAll.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                new android.app.AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Clear Continue Watching?")
                        .setMessage("Remove all titles from Continue Watching?")
                        .setPositiveButton("Clear All", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                store.clearHistory();
                                android.widget.Toast.makeText(ctx,
                                        "Continue Watching cleared", android.widget.Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
        });
        LinearLayout.LayoutParams caLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        caLp.leftMargin = GlassStyle.dp(ctx, 10);
        headerRow.addView(clearAll, caLp);
        sec.addView(headerRow);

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
        // Show/hide the Clear All button
        if (continueClearAll != null) {
            continueClearAll.setVisibility(hist.size() > 1 ? View.VISIBLE : View.GONE);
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

        final int w = GlassStyle.dp(ctx, 122), h = GlassStyle.dp(ctx, 182);
        final int gap = GlassStyle.dp(ctx, 11);
        final LinearLayout rail = new LinearLayout(ctx);
        rail.setOrientation(LinearLayout.HORIZONTAL);
        rail.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 16), 0);
        // Reserve the full scroll range without constructing every card and starting its image load.
        for (int i = 0; i < shelf.items.size(); i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = gap;
            rail.addView(new android.widget.Space(ctx), lp);
        }
        class ShelfScroll extends HorizontalScrollView {
            ShelfScroll(Context context) { super(context); }
            private final Runnable fill = () -> bind(getScrollX());
            void bind(int left) {
                int first = Math.max(0, left / (w + gap) - 2);
                int end = Math.min(rail.getChildCount(), left / (w + gap) + shelfWindow() + (left > 0 ? 1 : 0));
                for (int i = first; i < end; i++) {
                    View slot = rail.getChildAt(i);
                    if (!(slot instanceof android.widget.Space)) continue;
                    LinearLayout card = CardViews.createPosterCard(ctx, shelf.items.get(i), w, h, store, false, 342);
                    ViewGroup.LayoutParams lp = slot.getLayoutParams();
                    rail.removeViewAt(i);
                    rail.addView(card, i, lp);
                }
            }
            @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
                super.onScrollChanged(x, y, oldX, oldY);
                if (x / (w + gap) != oldX / (w + gap) || (oldX == 0 && x > 0)) {
                    removeCallbacks(fill);
                    postOnAnimation(fill);
                }
            }
            @Override protected void onSizeChanged(int width, int height, int oldW, int oldH) {
                super.onSizeChanged(width, height, oldW, oldH);
                if (width > oldW) postOnAnimation(fill);
            }
        }
        ShelfScroll scroll = new ShelfScroll(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.bind(0);
        scroll.addView(rail);
        SpatialMotion.curve(scroll,rail);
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
        SpatialMotion.curve(scroll,rail);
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
        if (sessionCache != null && currentSourceKey().equals(sessionCache.sourceKey)) {
            sessionCache.topShowMovies = topShowMovies;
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
            String m = ((item.year != null && !item.year.isEmpty()) ? item.year + "  ·  " : "")
                    + ((item.rating != null && !item.rating.isEmpty()) ? "★ " + item.rating : "");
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
                    CardViews.openArtwork(thumb, item, false, 8);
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
        sessionCache = null;
        pendingRender = false;
        handler.removeCallbacks(heroAutoTask);
        heroRequest++;
        advancing=false;
        heroView=null;
        heroIndex=0;
        heroSlides=java.util.Collections.emptyList();
        feed = null;
        rootList.removeAllViews();
        scrollView.scrollTo(0, 0);
        loadFeed();
    }

    /** Return to the hero without discarding loaded pages or restarting the carousel. */
    public void returnToTop() {
        if (SpatialMotion.enabled(getContext())) {
            scrollView.smoothScrollTo(0, 0);
        } else {
            scrollView.fling(0);
            scrollView.scrollTo(0, 0);
        }
    }

    public void destroy() {
        snapshotPosition();
        heroRequest++;
        genres.destroy();
        store.removeListener(this);
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        feedRequest++;
        executor.shutdownNow();
    }
}
