package com.multimovies.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.PlaylistItem;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.model.UserAccount;
import com.multimovies.app.update.UpdateManager;

import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native Library & Account Cloud Sync tab: My List, Favorites, Watch History, Playlists. */
public class LibraryTabView extends FrameLayout
        implements LibraryStore.OnLibraryChangedListener, LibraryStore.OnSourceChangedListener {

    private static final int TAB_WATCHLIST = 0;
    private static final int TAB_FAVORITES = 1;
    private static final int TAB_HISTORY = 2;
    private static final int TAB_PLAYLISTS = 3;
    private static final int TAB_UPDATES = 4;

    private final LibraryStore store;
    private final UpdateManager updateManager;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int activeSubTab = TAB_WATCHLIST;
    private UpdateManager.ReleaseInfo cachedRelease;
    private String lastUpdateError = "";
    private boolean isCheckingUpdate = false;
    private LinearLayout sourceCard;
    private LinearLayout accountCard;
    private LinearLayout subTabsRow;
    private TextView clearHistoryBtn;
    private LinearLayout contentContainer;

    public LibraryTabView(Context context, LibraryStore store) {
        super(context);
        this.store = store;
        this.updateManager = new UpdateManager(context);
        buildUi();
        store.addListener(this);
        store.addSourceListener(this);
        refreshAccountSession();
    }

    private void buildUi() {
        Context ctx = getContext();
        setBackgroundColor(GlassStyle.COLOR_BG);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 14),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 110));

        TextView pageTitle = new TextView(ctx);
        pageTitle.setText("Library");
        pageTitle.setTextColor(Color.WHITE);
        pageTitle.setTextSize(26);
        pageTitle.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        pageTitle.setPadding(GlassStyle.dp(ctx, 2), 0, 0, GlassStyle.dp(ctx, 12));
        outer.addView(pageTitle);

        sourceCard = new LinearLayout(ctx);
        sourceCard.setOrientation(LinearLayout.VERTICAL);
        sourceCard.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 14),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 14));
        sourceCard.setBackground(GlassStyle.glassPanel(ctx, 20, 0xCC131826, 0x38FFFFFF));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = GlassStyle.dp(ctx, 12);
        outer.addView(sourceCard, scLp);

        accountCard = new LinearLayout(ctx);
        accountCard.setOrientation(LinearLayout.VERTICAL);
        accountCard.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 14),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 14));
        accountCard.setBackground(GlassStyle.glassPanel(ctx, 20, 0xCC131826, 0x38FFFFFF));
        outer.addView(accountCard);

        HorizontalScrollView tabsScroll = new HorizontalScrollView(ctx);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        subTabsRow = new LinearLayout(ctx);
        subTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsScroll.addView(subTabsRow);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = GlassStyle.dp(ctx, 16);
        stLp.bottomMargin = GlassStyle.dp(ctx, 12);
        outer.addView(tabsScroll, stLp);

        clearHistoryBtn = new TextView(ctx);
        clearHistoryBtn.setText("Clear Watch History");
        clearHistoryBtn.setTextColor(GlassStyle.COLOR_ACCENT);
        clearHistoryBtn.setTextSize(12.5f);
        clearHistoryBtn.setTypeface(Typeface.DEFAULT_BOLD);
        clearHistoryBtn.setPadding(0, 0, 0, GlassStyle.dp(ctx, 10));
        clearHistoryBtn.setVisibility(View.GONE);
        clearHistoryBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.clearHistory();
                Toast.makeText(getContext(), "Watch history cleared", Toast.LENGTH_SHORT).show();
            }
        });
        outer.addView(clearHistoryBtn);

        contentContainer = new LinearLayout(ctx);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        outer.addView(contentContainer);

        scroll.addView(outer);
        addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        renderAll();
    }

    public void refreshAccountSession() {
        if (!store.getApi().getHttp().getCookieStore().hasSessionCookie()) {
            return;
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject me = store.getApi().fetchMe();
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            store.applyCloudSnapshot(me);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void renderAll() {
        renderSourceCard();
        renderAccountCard();
        renderSubTabs();
        renderTabContent();
    }

    private void renderSourceCard() {
        if (sourceCard == null) {
            return;
        }
        sourceCard.removeAllViews();
        final Context ctx = getContext();

        TextView title = new TextView(ctx);
        title.setText("Content Source");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        sourceCard.addView(title);

        LinearLayout chipRow = new LinearLayout(ctx);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = GlassStyle.dp(ctx, 10);

        String activeSrc = store.getActiveSource();
        boolean isMm = LibraryStore.SOURCE_MULTIMOVIES.equals(activeSrc);
        boolean isMn = LibraryStore.SOURCE_MOVIENATION.equals(activeSrc);
        boolean isHdp = LibraryStore.SOURCE_HDPLAY4U.equals(activeSrc);

        TextView mmChip = new TextView(ctx);
        mmChip.setText("MultiMovies");
        mmChip.setTextColor(Color.WHITE);
        mmChip.setTextSize(12);
        mmChip.setTypeface(Typeface.DEFAULT_BOLD);
        mmChip.setGravity(Gravity.CENTER);
        mmChip.setPadding(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 9),
                GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 9));
        mmChip.setBackground(isMm
                ? GlassStyle.tintedAccentButton(ctx, 16)
                : GlassStyle.glassPanel(ctx, 16, 0x22FFFFFF, 0x34FFFFFF));
        mmChip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setActiveSource(LibraryStore.SOURCE_MULTIMOVIES);
            }
        });
        chipRow.addView(mmChip, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView mnChip = new TextView(ctx);
        mnChip.setText("MovieNation");
        mnChip.setTextColor(Color.WHITE);
        mnChip.setTextSize(12);
        mnChip.setTypeface(Typeface.DEFAULT_BOLD);
        mnChip.setGravity(Gravity.CENTER);
        mnChip.setPadding(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 9),
                GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 9));
        mnChip.setBackground(isMn
                ? GlassStyle.tintedAccentButton(ctx, 16)
                : GlassStyle.glassPanel(ctx, 16, 0x22FFFFFF, 0x34FFFFFF));
        mnChip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setActiveSource(LibraryStore.SOURCE_MOVIENATION);
            }
        });
        LinearLayout.LayoutParams mnLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mnLp.leftMargin = GlassStyle.dp(ctx, 8);
        chipRow.addView(mnChip, mnLp);

        TextView hdpChip = new TextView(ctx);
        hdpChip.setText("HDPlay4u");
        hdpChip.setTextColor(Color.WHITE);
        hdpChip.setTextSize(12);
        hdpChip.setTypeface(Typeface.DEFAULT_BOLD);
        hdpChip.setGravity(Gravity.CENTER);
        hdpChip.setPadding(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 9),
                GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 9));
        hdpChip.setBackground(isHdp
                ? GlassStyle.tintedAccentButton(ctx, 16)
                : GlassStyle.glassPanel(ctx, 16, 0x22FFFFFF, 0x34FFFFFF));
        hdpChip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setActiveSource(LibraryStore.SOURCE_HDPLAY4U);
            }
        });
        LinearLayout.LayoutParams hdpLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hdpLp.leftMargin = GlassStyle.dp(ctx, 8);
        chipRow.addView(hdpChip, hdpLp);
        sourceCard.addView(chipRow, crLp);

        LinearLayout mirrorRow = new LinearLayout(ctx);
        mirrorRow.setOrientation(LinearLayout.HORIZONTAL);
        mirrorRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = GlassStyle.dp(ctx, 10);

        TextView mirrorTv = new TextView(ctx);
        mirrorTv.setText(isHdp
                ? ("HDPlay4u domain: " + store.getHdPlay4uBaseUrl())
                : ("MovieNation domain: " + store.getMovieNationBaseUrl()));
        mirrorTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        mirrorTv.setTextSize(11.5f);
        mirrorRow.addView(mirrorTv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView editMirror = new TextView(ctx);
        editMirror.setText("Edit URL");
        editMirror.setTextColor(Color.WHITE);
        editMirror.setTextSize(11.5f);
        editMirror.setTypeface(Typeface.DEFAULT_BOLD);
        editMirror.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 5));
        editMirror.setBackground(GlassStyle.glassPanel(ctx, 12, 0x22FFFFFF, 0x34FFFFFF));
        editMirror.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (store.isHdPlay4uActive()) {
                    showEditHdPlay4uDialog();
                } else {
                    showEditMovieNationDialog();
                }
            }
        });
        mirrorRow.addView(editMirror);
        sourceCard.addView(mirrorRow, mrLp);
    }

    private void showEditHdPlay4uDialog() {
        final Context ctx = getContext();
        final EditText urlEt = new EditText(ctx);
        urlEt.setText(store.getHdPlay4uBaseUrl());
        urlEt.setTextColor(Color.WHITE);
        urlEt.setSingleLine(true);
        new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("HDPlay4u Domain URL")
                .setView(urlEt)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        store.setHdPlay4uBaseUrl(urlEt.getText().toString());
                        renderSourceCard();
                        Toast.makeText(ctx, "HDPlay4u URL updated", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Reset Default", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        store.setHdPlay4uBaseUrl(LibraryStore.DEFAULT_HDPLAY4U_URL);
                        renderSourceCard();
                    }
                })
                .show();
    }

    private void showEditMovieNationDialog() {
        final Context ctx = getContext();
        final EditText urlEt = new EditText(ctx);
        urlEt.setText(store.getMovieNationBaseUrl());
        urlEt.setTextColor(Color.WHITE);
        urlEt.setSingleLine(true);
        new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("MovieNation Domain URL")
                .setView(urlEt)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        store.setMovieNationBaseUrl(urlEt.getText().toString());
                        renderSourceCard();
                        Toast.makeText(ctx, "MovieNation URL updated", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Reset Default", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        store.setMovieNationBaseUrl(LibraryStore.DEFAULT_MOVIENATION_URL);
                        renderSourceCard();
                    }
                })
                .show();
    }

    private void renderAccountCard() {
        accountCard.removeAllViews();
        final Context ctx = getContext();
        UserAccount user = store.getUser();

        if (user == null) {
            TextView title = new TextView(ctx);
            title.setText("MultiMovies Cloud Sync");
            title.setTextColor(Color.WHITE);
            title.setTextSize(16);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            accountCard.addView(title);

            TextView sub = new TextView(ctx);
            sub.setText("Sign in to sync your Watchlist, Favorites, History, and Custom Playlists across devices.");
            sub.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
            sub.setTextSize(12.5f);
            sub.setPadding(0, GlassStyle.dp(ctx, 4), 0, GlassStyle.dp(ctx, 12));
            accountCard.addView(sub);

            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);

            TextView loginBtn = new TextView(ctx);
            loginBtn.setText("Sign In");
            loginBtn.setTextColor(Color.WHITE);
            loginBtn.setTextSize(13);
            loginBtn.setTypeface(Typeface.DEFAULT_BOLD);
            loginBtn.setGravity(Gravity.CENTER);
            loginBtn.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 9),
                    GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 9));
            loginBtn.setBackground(GlassStyle.tintedAccentButton(ctx, 16));
            loginBtn.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    showLoginDialog();
                }
            });
            btnRow.addView(loginBtn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView pairBtn = new TextView(ctx);
            pairBtn.setText("6-Digit Code");
            pairBtn.setTextColor(Color.WHITE);
            pairBtn.setTextSize(13);
            pairBtn.setTypeface(Typeface.DEFAULT_BOLD);
            pairBtn.setGravity(Gravity.CENTER);
            pairBtn.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 9),
                    GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 9));
            pairBtn.setBackground(GlassStyle.glassPanel(ctx, 16, 0x26FFFFFF, 0x3CFFFFFF));
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            pLp.leftMargin = GlassStyle.dp(ctx, 10);
            pairBtn.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPairCodeDialog();
                }
            });
            btnRow.addView(pairBtn, pLp);

            accountCard.addView(btnRow);
            return;
        }

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        int avatarColor = 0xFFE50922;
        try {
            avatarColor = Color.parseColor(user.avatarColor);
        } catch (Exception ignored) {
        }

        TextView avatar = new TextView(ctx);
        String initial = user.displayName != null && !user.displayName.isEmpty()
                ? user.displayName.substring(0, 1).toUpperCase() : "M";
        avatar.setText(initial);
        avatar.setTextColor(Color.WHITE);
        avatar.setTextSize(18);
        avatar.setTypeface(Typeface.DEFAULT_BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(GlassStyle.glassCircle(ctx, avatarColor, 0x60FFFFFF));
        top.addView(avatar, new LinearLayout.LayoutParams(
                GlassStyle.dp(ctx, 44), GlassStyle.dp(ctx, 44)));

        LinearLayout info = new LinearLayout(ctx);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inLp.leftMargin = GlassStyle.dp(ctx, 12);

        TextView name = new TextView(ctx);
        name.setText(user.displayName);
        name.setTextColor(Color.WHITE);
        name.setTextSize(15.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(name);

        TextView handle = new TextView(ctx);
        handle.setText("@" + user.username + (user.syncCode.isEmpty() ? "" : (" · " + user.syncCode)));
        handle.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        handle.setTextSize(12);
        info.addView(handle);
        top.addView(info, inLp);

        TextView syncBtn = new TextView(ctx);
        syncBtn.setText("Sync");
        syncBtn.setTextColor(Color.WHITE);
        syncBtn.setTextSize(12);
        syncBtn.setTypeface(Typeface.DEFAULT_BOLD);
        syncBtn.setPadding(GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 6));
        syncBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x28FFFFFF, 0x3CFFFFFF));
        syncBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshAccountSession();
                Toast.makeText(ctx, "Syncing library…", Toast.LENGTH_SHORT).show();
            }
        });
        top.addView(syncBtn);

        TextView outBtn = new TextView(ctx);
        outBtn.setText("Sign Out");
        outBtn.setTextColor(0xFFFF7A85);
        outBtn.setTextSize(12);
        outBtn.setTypeface(Typeface.DEFAULT_BOLD);
        outBtn.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 6), GlassStyle.dp(ctx, 6));
        outBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        store.getApi().logout();
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                store.clearSignedInUser();
                                Toast.makeText(ctx, "Signed out", Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
            }
        });
        top.addView(outBtn);

        accountCard.addView(top);
    }

    private void renderSubTabs() {
        subTabsRow.removeAllViews();
        String[] labels = {"My List", "Favorites", "History", "Playlists", "Updates"};
        Context ctx = getContext();
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean active = i == activeSubTab;
            TextView tv = new TextView(ctx);
            tv.setText(labels[i]);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(12.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 8),
                    GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 8));
            tv.setBackground(active
                    ? GlassStyle.tintedAccentButton(ctx, 16)
                    : GlassStyle.glassPanel(ctx, 16, 0x20FFFFFF, 0x30FFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < labels.length - 1) {
                lp.rightMargin = GlassStyle.dp(ctx, 8);
            }
            tv.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeSubTab = idx;
                    renderSubTabs();
                    renderTabContent();
                    if (idx == TAB_UPDATES && cachedRelease == null && !isCheckingUpdate) {
                        checkPushedUpdate();
                    }
                }
            });
            subTabsRow.addView(tv, lp);
        }
    }

    private void renderTabContent() {
        contentContainer.removeAllViews();
        clearHistoryBtn.setVisibility(View.GONE);

        if (activeSubTab == TAB_WATCHLIST) {
            renderPosterGrid(store.getWatchlist(), "Titles you add with + appear here.");
        } else if (activeSubTab == TAB_FAVORITES) {
            renderPosterGrid(store.getFavorites(), "Heart any movie or series to save it to Favorites.");
        } else if (activeSubTab == TAB_HISTORY) {
            List<TitleItem> history = store.getHistory();
            clearHistoryBtn.setVisibility(history.isEmpty() ? View.GONE : View.VISIBLE);
            renderHistoryList(history);
        } else if (activeSubTab == TAB_PLAYLISTS) {
            renderPlaylists();
        } else {
            renderUpdatesTab();
        }
    }

    private void checkPushedUpdate() {
        isCheckingUpdate = true;
        lastUpdateError = "";
        if (activeSubTab == TAB_UPDATES) {
            renderTabContent();
        }
        updateManager.checkForUpdate(new UpdateManager.CheckCallback() {
            @Override
            public void onResult(UpdateManager.ReleaseInfo info) {
                isCheckingUpdate = false;
                cachedRelease = info;
                if (activeSubTab == TAB_UPDATES) {
                    renderTabContent();
                }
            }

            @Override
            public void onError(String message) {
                isCheckingUpdate = false;
                lastUpdateError = message;
                if (activeSubTab == TAB_UPDATES) {
                    renderTabContent();
                }
            }
        });
    }

    private void renderUpdatesTab() {
        final Context ctx = getContext();
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 16),
                GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 16));
        card.setBackground(GlassStyle.glassPanel(ctx, 20, 0xCC131826, 0x38FFFFFF));

        TextView head = new TextView(ctx);
        head.setText("Pushed App Updates");
        head.setTextColor(Color.WHITE);
        head.setTextSize(16.5f);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(head);

        TextView cur = new TextView(ctx);
        cur.setText("Installed: v" + updateManager.getInstalledVersionName()
                + " (Build " + updateManager.getInstalledVersionCode() + ")\n"
                + "Channel: github.com/" + UpdateManager.GITHUB_REPO);
        cur.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        cur.setTextSize(12.5f);
        cur.setPadding(0, GlassStyle.dp(ctx, 6), 0, GlassStyle.dp(ctx, 12));
        card.addView(cur);

        final TextView statusTv = new TextView(ctx);
        statusTv.setTextSize(13);
        statusTv.setPadding(0, 0, 0, GlassStyle.dp(ctx, 10));

        if (isCheckingUpdate) {
            statusTv.setText("Checking GitHub Releases…");
            statusTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        } else if (!lastUpdateError.isEmpty()) {
            statusTv.setText("Check failed: " + lastUpdateError);
            statusTv.setTextColor(0xFFFF7A85);
        } else if (cachedRelease != null && cachedRelease.isNewer) {
            String sizeTxt = cachedRelease.apkSizeBytes > 0
                    ? String.format(Locale.US, " (%.1f MB)", cachedRelease.apkSizeBytes / (1024.0 * 1024.0))
                    : "";
            statusTv.setText("New update ready: v" + cachedRelease.versionName + sizeTxt);
            statusTv.setTextColor(0xFF4ADE80);
            statusTv.setTypeface(Typeface.DEFAULT_BOLD);
        } else if (cachedRelease != null) {
            statusTv.setText("You are on the latest version (v" + cachedRelease.versionName + ").");
            statusTv.setTextColor(0xFF4ADE80);
        } else {
            statusTv.setText("Tap Check for Updates to fetch the latest pushed APK.");
            statusTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        }
        card.addView(statusTv);

        if (cachedRelease != null && cachedRelease.changelog != null && !cachedRelease.changelog.trim().isEmpty()) {
            TextView notes = new TextView(ctx);
            notes.setText(cachedRelease.changelog.trim());
            notes.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
            notes.setTextSize(12.5f);
            notes.setPadding(GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 10),
                    GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 10));
            notes.setBackground(GlassStyle.glassPanel(ctx, 14, 0x1AFFFFFF, 0x24FFFFFF));
            LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nLp.bottomMargin = GlassStyle.dp(ctx, 12);
            card.addView(notes, nLp);
        }

        final ProgressBar progress = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 6));
        prLp.bottomMargin = GlassStyle.dp(ctx, 10);
        card.addView(progress, prLp);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView checkBtn = new TextView(ctx);
        checkBtn.setText(isCheckingUpdate ? "Checking…" : "Check Now");
        checkBtn.setTextColor(Color.WHITE);
        checkBtn.setTextSize(13);
        checkBtn.setTypeface(Typeface.DEFAULT_BOLD);
        checkBtn.setGravity(Gravity.CENTER);
        checkBtn.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 10));
        checkBtn.setBackground(GlassStyle.glassPanel(ctx, 16, 0x26FFFFFF, 0x3CFFFFFF));
        checkBtn.setEnabled(!isCheckingUpdate);
        checkBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                checkPushedUpdate();
            }
        });
        btnRow.addView(checkBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (cachedRelease != null && cachedRelease.isNewer) {
            final TextView installBtn = new TextView(ctx);
            installBtn.setText("Download & Install");
            installBtn.setTextColor(Color.WHITE);
            installBtn.setTextSize(13);
            installBtn.setTypeface(Typeface.DEFAULT_BOLD);
            installBtn.setGravity(Gravity.CENTER);
            installBtn.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 10),
                    GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 10));
            installBtn.setBackground(GlassStyle.tintedAccentButton(ctx, 16));
            LinearLayout.LayoutParams ibLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f);
            ibLp.leftMargin = GlassStyle.dp(ctx, 10);

            installBtn.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    installBtn.setEnabled(false);
                    installBtn.setText("Downloading…");
                    progress.setVisibility(View.VISIBLE);
                    updateManager.downloadApk(cachedRelease.apkUrl, new UpdateManager.DownloadCallback() {
                        @Override
                        public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                            if (percent >= 0) {
                                progress.setIndeterminate(false);
                                progress.setProgress(percent);
                                statusTv.setText(String.format(Locale.US,
                                        "Downloading update… %d%%", percent));
                            } else {
                                progress.setIndeterminate(true);
                                statusTv.setText(String.format(Locale.US,
                                        "Downloading… %.1f MB", downloadedBytes / (1024.0 * 1024.0)));
                            }
                        }

                        @Override
                        public void onReady(final File apkFile) {
                            progress.setProgress(100);
                            statusTv.setText("Ready to install v" + cachedRelease.versionName);
                            installBtn.setEnabled(true);
                            installBtn.setText("Install v" + cachedRelease.versionName);
                            if (ctx instanceof Activity) {
                                installBtn.setOnClickListener(new OnClickListener() {
                                    @Override
                                    public void onClick(View v2) {
                                        UpdateManager.installApk((Activity) ctx, apkFile);
                                    }
                                });
                                UpdateManager.installApk((Activity) ctx, apkFile);
                            }
                        }

                        @Override
                        public void onError(String message) {
                            installBtn.setEnabled(true);
                            installBtn.setText("Retry Download");
                            progress.setVisibility(View.GONE);
                            statusTv.setText("Download failed: " + message);
                        }
                    });
                }
            });
            btnRow.addView(installBtn, ibLp);
        }

        card.addView(btnRow);
        contentContainer.addView(card);
    }

    private void renderPosterGrid(List<TitleItem> items, String emptyMsg) {
        Context ctx = getContext();
        if (items.isEmpty()) {
            addEmptyState(emptyMsg);
            return;
        }
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cols = screenW > GlassStyle.dp(ctx, 640) ? 4 : 3;
        int gap = GlassStyle.dp(ctx, 10);
        int sidePad = GlassStyle.dp(ctx, 32);
        int cardW = Math.max(GlassStyle.dp(ctx, 88), (screenW - sidePad - gap * (cols - 1)) / cols);
        int cardH = (int) (cardW * 1.48f);

        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                if (idx < items.size()) {
                    LinearLayout card = CardViews.createPosterCard(ctx, items.get(idx), cardW, cardH, store);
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
            contentContainer.addView(row, rowLp);
        }
    }

    private void renderHistoryList(List<TitleItem> items) {
        final Context ctx = getContext();
        if (items.isEmpty()) {
            addEmptyState("Movies and episodes you watch will appear here.");
            return;
        }
        for (final TitleItem item : items) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 10),
                    GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 10));
            row.setBackground(GlassStyle.glassPanel(ctx, 16, 0x1AFFFFFF, 0x26FFFFFF));

            LinearLayout card = CardViews.createContinueCard(ctx, item,
                    GlassStyle.dp(ctx, 132), GlassStyle.dp(ctx, 74));
            row.addView(card);

            View sp = new View(ctx);
            row.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

            TextView removeBtn = new TextView(ctx);
            removeBtn.setText("Remove");
            removeBtn.setTextColor(0xFFFF7A85);
            removeBtn.setTextSize(12);
            removeBtn.setTypeface(Typeface.DEFAULT_BOLD);
            removeBtn.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 6),
                    GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 6));
            removeBtn.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    store.removeHistoryItem(item.titleId);
                }
            });
            row.addView(removeBtn);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = GlassStyle.dp(ctx, 10);
            contentContainer.addView(row, lp);
        }
    }

    private void renderPlaylists() {
        final Context ctx = getContext();
        if (store.getUser() == null) {
            addEmptyState("Sign in above to view and create synced playlists.");
            return;
        }
        List<PlaylistItem> pls = store.getPlaylists();
        if (pls.isEmpty()) {
            addEmptyState("No playlists yet. Open any movie or series and tap the playlist icon to create one.");
            return;
        }
        for (PlaylistItem pl : pls) {
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 14),
                    GlassStyle.dp(ctx, 16), GlassStyle.dp(ctx, 14));
            card.setBackground(GlassStyle.glassPanel(ctx, 16, 0x1EFFFFFF, 0x2CFFFFFF));

            TextView name = new TextView(ctx);
            name.setText(pl.name);
            name.setTextColor(Color.WHITE);
            name.setTextSize(15);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(name);

            TextView meta = new TextView(ctx);
            meta.setText(pl.itemCount + " titles" + (pl.isPublic ? " · Public" : " · Private"));
            meta.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
            meta.setTextSize(12);
            meta.setPadding(0, GlassStyle.dp(ctx, 3), 0, 0);
            card.addView(meta);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = GlassStyle.dp(ctx, 10);
            contentContainer.addView(card, lp);
        }
    }

    private void addEmptyState(String msg) {
        TextView tv = new TextView(getContext());
        tv.setText(msg);
        tv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        tv.setTextSize(13.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(GlassStyle.dp(getContext(), 20), GlassStyle.dp(getContext(), 44),
                GlassStyle.dp(getContext(), 20), GlassStyle.dp(getContext(), 44));
        contentContainer.addView(tv);
    }

    private void showLoginDialog() {
        final Context ctx = getContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 4));

        final EditText identEt = new EditText(ctx);
        identEt.setHint("Username, Sync ID (MM-…), or Email");
        identEt.setTextColor(Color.WHITE);
        identEt.setSingleLine(true);
        box.addView(identEt);

        final EditText passEt = new EditText(ctx);
        passEt.setHint("Password");
        passEt.setTextColor(Color.WHITE);
        passEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passEt.setSingleLine(true);
        box.addView(passEt);

        new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sign In to MultiMovies")
                .setView(box)
                .setPositiveButton("Sign In", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String id = identEt.getText().toString().trim();
                        final String pw = passEt.getText().toString();
                        if (id.isEmpty() || pw.isEmpty()) {
                            return;
                        }
                        executor.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    final JSONObject res = store.getApi().login(
                                            id, pw, store.collectLocalPayload());
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            try {
                                                res.put("authenticated", true);
                                            } catch (Exception ignored) {
                                            }
                                            store.applyCloudSnapshot(res);
                                            Toast.makeText(ctx, "Signed in & synced!", Toast.LENGTH_SHORT).show();
                                        }
                                    });
                                } catch (final Exception e) {
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(ctx, e.getMessage(), Toast.LENGTH_LONG).show();
                                        }
                                    });
                                }
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPairCodeDialog() {
        final Context ctx = getContext();
        final EditText codeEt = new EditText(ctx);
        codeEt.setHint("6-digit TV / Device code");
        codeEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeEt.setTextColor(Color.WHITE);
        new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sign In with Pairing Code")
                .setView(codeEt)
                .setPositiveButton("Link", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String code = codeEt.getText().toString().trim();
                        if (code.isEmpty()) {
                            return;
                        }
                        executor.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    final JSONObject res = store.getApi().pairClaim(
                                            code, store.collectLocalPayload());
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            try {
                                                res.put("authenticated", true);
                                            } catch (Exception ignored) {
                                            }
                                            store.applyCloudSnapshot(res);
                                            Toast.makeText(ctx, "Device linked & synced!", Toast.LENGTH_SHORT).show();
                                        }
                                    });
                                } catch (final Exception e) {
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(ctx, e.getMessage(), Toast.LENGTH_LONG).show();
                                        }
                                    });
                                }
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onLibraryChanged() {
        renderAll();
    }

    @Override
    public void onSourceChanged(String activeSource) {
        renderSourceCard();
    }

    public void destroy() {
        updateManager.destroy();
        store.removeListener(this);
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }
}
