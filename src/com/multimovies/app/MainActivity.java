package com.multimovies.app;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.ui.ExploreTabView;
import com.multimovies.app.ui.GlassBackdropHost;
import com.multimovies.app.ui.GlassStyle;
import com.multimovies.app.ui.HomeTabView;
import com.multimovies.app.ui.LibraryTabView;
import com.multimovies.app.ui.LiquidGlassNavigator;
import com.multimovies.app.ui.SearchTabView;
import com.multimovies.app.ui.SwipeTabPager;
import com.multimovies.app.ui.UpdateDialog;
import com.multimovies.app.update.UpdateManager;

/**
 * Native MultiMovies application host with horizontal swipeable tabs, real-time
 * RenderNode backdrop sampling, and a Liquid Glass floating bottom navigator.
 */
public class MainActivity extends Activity {

    private static final int TAB_HOME = 0;
    private static final int TAB_EXPLORE = 1;
    private static final int TAB_SEARCH = 2;
    private static final int TAB_LIBRARY = 3;

    private LibraryStore store;
    private UpdateManager updateManager;
    private GlassBackdropHost backdropHost;
    private SwipeTabPager pager;
    private LiquidGlassNavigator navigator;

    private HomeTabView homeView;
    private ExploreTabView exploreView;
    private SearchTabView searchView;
    private LibraryTabView libraryView;

    private int currentTab = TAB_HOME;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        if (savedInstanceState != null) {
            currentTab = Math.max(TAB_HOME, Math.min(TAB_LIBRARY, savedInstanceState.getInt("currentTab", TAB_HOME)));
        }

        store = LibraryStore.get(this);
        updateManager = new UpdateManager(this);
        buildRootUi();
        if (currentTab != TAB_HOME) {
            pager.setPageFraction(currentTab);
            navigator.setPageFraction(currentTab, true);
            navigator.setSelectedIndex(currentTab);
            if (currentTab == TAB_EXPLORE) exploreView.prepare();
            else if (currentTab == TAB_SEARCH) searchView.prepare();
            else if (currentTab == TAB_LIBRARY) libraryView.prepare();
        }
        checkStartupUpdate();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("currentTab", currentTab);
    }

    private void checkStartupUpdate() {
        if (UpdateManager.wasStartupPromptShown()) {
            return;
        }
        updateManager.checkForUpdate(new UpdateManager.CheckCallback() {
            @Override
            public void onResult(UpdateManager.ReleaseInfo info) {
                if (info != null && info.isNewer && !isFinishing() && !UpdateManager.wasStartupPromptShown()) {
                    UpdateManager.markStartupPromptShown();
                    UpdateDialog.show(MainActivity.this, updateManager, info);
                }
            }

            @Override
            public void onError(String message) {
            }
        });
    }

    private void buildRootUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(GlassStyle.COLOR_BG);
        root.setClipChildren(false);

        backdropHost = new GlassBackdropHost(this);
        pager = new SwipeTabPager(this);

        homeView = new HomeTabView(this, store, new HomeTabView.OnNavigateExploreListener() {
            @Override
            public void onOpenExplorePath(String path, String label) {
                switchTab(TAB_EXPLORE);
                exploreView.loadPath(path, label, true);
            }
        });
        exploreView = new ExploreTabView(this, store);
        searchView = new SearchTabView(this, store);
        libraryView = new LibraryTabView(this, store);

        pager.addView(homeView);
        pager.addView(exploreView);
        pager.addView(searchView);
        pager.addView(libraryView);

        backdropHost.addView(pager, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(backdropHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        String[] labels = {"HOME", "EXPLORE", "SEARCH", "LIBRARY"};
        int[] icons = {
                R.drawable.ic_home,
                R.drawable.ic_explore,
                R.drawable.ic_search,
                R.drawable.ic_library
        };

        navigator = new LiquidGlassNavigator(this, backdropHost, labels, icons);

        pager.setOnPageListener(new SwipeTabPager.OnPageListener() {
            @Override
            public void onPageOffset(float offset) {
                if (currentTab==TAB_HOME && offset > 0 && offset < 1) exploreView.prepare();
                if (currentTab==TAB_EXPLORE && offset > 1 && offset < 2) searchView.prepare();
                if (currentTab==TAB_SEARCH && offset > 2) libraryView.prepare();
                navigator.setPageFraction(offset, true);
            }

            @Override
            public void onPageSelected(int index) {
                currentTab = index;
                if (index==TAB_SEARCH) searchView.prepare();
                if (index==TAB_LIBRARY) libraryView.prepare();
                homeView.setActive(resumed && index == TAB_HOME);
                exploreView.setGalleryActive(resumed && index == TAB_EXPLORE);
                navigator.setSelectedIndex(index);
            }
        });

        navigator.setOnTabListener(new LiquidGlassNavigator.OnTabListener() {
            @Override
            public void onTabSelected(int index) {
                if (index == TAB_HOME) homeView.returnToTop();
                switchTab(index);
            }

            @Override
            public void onTabScrub(float fraction) {
                pager.setPageFraction(fraction);
            }

            @Override
            public void onTabScrubEnd(int targetIndex) {
                switchTab(targetIndex);
            }
        });

        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(this, 66), Gravity.BOTTOM);
        navLp.setMargins(GlassStyle.dp(this, 16), 0, GlassStyle.dp(this, 16), GlassStyle.dp(this, 14));
        root.addView(navigator, navLp);

        setContentView(root);
    }

    private void switchTab(int index) {
        if (currentTab == TAB_SEARCH && index != TAB_SEARCH) {
            View focused = getCurrentFocus();
            if (focused != null) {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
                }
                focused.clearFocus();
            }
        }
        currentTab = index;
        homeView.setActive(resumed && index == TAB_HOME);
        exploreView.setGalleryActive(resumed && index == TAB_EXPLORE);
        pager.animateToPage(index);
        navigator.setSelectedIndex(index);
    }

    @Override
    public void onBackPressed() {
        if (currentTab != TAB_HOME) {
            switchTab(TAB_HOME);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed=true;
        if(homeView!=null) homeView.setActive(currentTab==TAB_HOME);
        if(exploreView!=null) exploreView.setGalleryActive(currentTab==TAB_EXPLORE);
    }

    private boolean resumed;
    @Override protected void onPause() {
        resumed=false;
        if(homeView!=null) homeView.setActive(false);
        if(exploreView!=null) exploreView.setGalleryActive(false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (updateManager != null) updateManager.destroy();
        if (navigator != null) navigator.destroy();
        if (homeView != null) homeView.destroy();
        if (exploreView != null) exploreView.destroy();
        if (searchView != null) searchView.destroy();
        if (libraryView != null) libraryView.destroy();
        super.onDestroy();
    }
}
