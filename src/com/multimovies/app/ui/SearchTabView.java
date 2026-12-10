package com.multimovies.app.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.multimovies.app.R;
import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.TitleItem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native Search tab querying MultiMovies, MovieNation & HDPlay4u in parallel with instant filtering. */
public class SearchTabView extends FrameLayout
        implements LibraryStore.OnLibraryChangedListener, LibraryStore.OnSourceChangedListener {

    private interface SearchTask {
        List<TitleItem> execute() throws Exception;
    }

    private interface SearchCallback {
        void onComplete(List<TitleItem> results, String error);
    }

    private static final int SCOPE_ALL = 0;
    private static final int SCOPE_MULTIMOVIES = 1;
    private static final int SCOPE_MOVIENATION = 2;
    private static final int SCOPE_HDPLAY4U = 3;

    private final LibraryStore store;
    private final ExecutorService executor = Executors.newFixedThreadPool(6);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private EditText searchInput;
    private ImageView clearBtn;
    private TextView searchGoBtn;
    private TextView sourceToggleBtn;
    private TextView pillAll;
    private TextView pillMm;
    private TextView pillMn;
    private TextView pillHdp;
    private TextView sectionHeading;
    private LinearLayout gridContainer;
    private ProgressBar progressBar;
    private TextView emptyText;

    private final List<TitleItem> currentItems = new ArrayList<TitleItem>();
    private String currentEmptyMsg = "";
    private Runnable pendingSearch;
    private int searchToken = 0;
    private int searchScope = SCOPE_ALL;

    private String activeQuery = "";
    private List<TitleItem> lastMmResults = new ArrayList<TitleItem>();
    private List<TitleItem> lastMnResults = new ArrayList<TitleItem>();
    private List<TitleItem> lastHdpResults = new ArrayList<TitleItem>();
    private boolean mmDone = false;
    private boolean mnDone = false;
    private boolean hdpDone = false;
    private String mmError = null;
    private String mnError = null;
    private String hdpError = null;

    public SearchTabView(Context context, LibraryStore store) {
        super(context);
        this.store = store;
        buildUi();
        store.addListener(this);
        store.addSourceListener(this);
        loadSuggestions();
    }

    private void buildUi() {
        final Context ctx = getContext();
        setBackgroundColor(GlassStyle.COLOR_BG);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(GlassStyle.dp(ctx, 16), GlassStyle.statusBarHeight(ctx) + GlassStyle.dp(ctx, 14),
                GlassStyle.dp(ctx, 16), 0);

        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(GlassStyle.dp(ctx, 2), 0, 0, GlassStyle.dp(ctx, 12));

        TextView pageTitle = new TextView(ctx);
        pageTitle.setText("Search");
        pageTitle.setTextColor(Color.WHITE);
        pageTitle.setTextSize(26);
        pageTitle.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC));
        headerRow.addView(pageTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sourceToggleBtn = new TextView(ctx);
        sourceToggleBtn.setText(store.getActiveSourceLabel() + " ⇄");
        sourceToggleBtn.setTextColor(Color.WHITE);
        sourceToggleBtn.setTextSize(11.5f);
        sourceToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sourceToggleBtn.setPadding(GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6));
        sourceToggleBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x28FFFFFF, 0x3CFFFFFF));
        sourceToggleBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.cycleActiveSource();
            }
        });
        headerRow.addView(sourceToggleBtn);
        outer.addView(headerRow);

        // Glass Search Box with explicit Search button
        LinearLayout searchBar = new LinearLayout(ctx);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 4),
                GlassStyle.dp(ctx, 6), GlassStyle.dp(ctx, 4));
        searchBar.setBackground(GlassStyle.glassPanel(ctx, 22, 0xCC121722, 0x40FFFFFF));

        ImageView icon = new ImageView(ctx);
        icon.setImageResource(R.drawable.ic_search);
        icon.setColorFilter(GlassStyle.COLOR_TEXT_SECONDARY);
        searchBar.addView(icon, new LinearLayout.LayoutParams(
                GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 20)));

        searchInput = new EditText(ctx);
        searchInput.setHint("Search all 3 sources…");
        searchInput.setHintTextColor(GlassStyle.COLOR_TEXT_MUTED);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(14.5f);
        searchInput.setBackgroundColor(Color.TRANSPARENT);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 6), GlassStyle.dp(ctx, 10));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        searchBar.addView(searchInput, inLp);

        clearBtn = new ImageView(ctx);
        clearBtn.setImageResource(R.drawable.ic_close);
        clearBtn.setColorFilter(GlassStyle.COLOR_TEXT_SECONDARY);
        clearBtn.setPadding(GlassStyle.dp(ctx, 6), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 6), GlassStyle.dp(ctx, 6));
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                searchInput.setText("");
            }
        });
        searchBar.addView(clearBtn, new LinearLayout.LayoutParams(
                GlassStyle.dp(ctx, 30), GlassStyle.dp(ctx, 30)));

        searchGoBtn = new TextView(ctx);
        searchGoBtn.setText("Search");
        searchGoBtn.setTextColor(Color.WHITE);
        searchGoBtn.setTextSize(12);
        searchGoBtn.setTypeface(Typeface.DEFAULT_BOLD);
        searchGoBtn.setPadding(GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 7),
                GlassStyle.dp(ctx, 12), GlassStyle.dp(ctx, 7));
        searchGoBtn.setBackground(GlassStyle.tintedAccentButton(ctx, 16));
        searchGoBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                submitExplicitSearch();
            }
        });
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.leftMargin = GlassStyle.dp(ctx, 4);
        searchBar.addView(searchGoBtn, goLp);
        outer.addView(searchBar);

        // Source Scope Filter Pills
        HorizontalScrollView scopeScroll = new HorizontalScrollView(ctx);
        scopeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout scopeRow = new LinearLayout(ctx);
        scopeRow.setOrientation(LinearLayout.HORIZONTAL);
        scopeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = GlassStyle.dp(ctx, 10);

        pillAll = makeScopePill(ctx, "All Sources", SCOPE_ALL);
        pillMm = makeScopePill(ctx, "MultiMovies", SCOPE_MULTIMOVIES);
        pillMn = makeScopePill(ctx, "MovieNation", SCOPE_MOVIENATION);
        pillHdp = makeScopePill(ctx, "HDPlay4u", SCOPE_HDPLAY4U);

        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.rightMargin = GlassStyle.dp(ctx, 8);
        scopeRow.addView(pillAll, new LinearLayout.LayoutParams(pLp));
        scopeRow.addView(pillMm, new LinearLayout.LayoutParams(pLp));
        scopeRow.addView(pillMn, new LinearLayout.LayoutParams(pLp));
        scopeRow.addView(pillHdp, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scopeScroll.addView(scopeRow);
        outer.addView(scopeScroll, scLp);
        refreshScopePills();

        // Header + Surprise Me Row
        LinearLayout subRow = new LinearLayout(ctx);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = GlassStyle.dp(ctx, 12);
        srLp.bottomMargin = GlassStyle.dp(ctx, 10);

        sectionHeading = new TextView(ctx);
        sectionHeading.setText("Smart Suggestions");
        sectionHeading.setTextColor(Color.WHITE);
        sectionHeading.setTextSize(15.5f);
        sectionHeading.setTypeface(Typeface.DEFAULT_BOLD);
        subRow.addView(sectionHeading, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView surpriseBtn = new TextView(ctx);
        surpriseBtn.setText("✦ Surprise Me");
        surpriseBtn.setTextColor(Color.WHITE);
        surpriseBtn.setTextSize(12);
        surpriseBtn.setTypeface(Typeface.DEFAULT_BOLD);
        surpriseBtn.setPadding(GlassStyle.dp(ctx, 13), GlassStyle.dp(ctx, 7),
                GlassStyle.dp(ctx, 13), GlassStyle.dp(ctx, 7));
        surpriseBtn.setBackground(GlassStyle.tintedAccentButton(ctx, 16));
        surpriseBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                surpriseBtn.setEnabled(false);
                surpriseBtn.setText("Picking…");
                final List<TitleItem> hist = store.getHistory();
                final int scopeSnapshot = searchScope;
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        TitleItem pick = pickSurprise(scopeSnapshot, hist);
                        final TitleItem finalPick = pick;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                surpriseBtn.setEnabled(true);
                                surpriseBtn.setText("✦ Surprise Me");
                                if (finalPick != null) {
                                    CardViews.openDetail(ctx, finalPick);
                                } else {
                                    Toast.makeText(ctx, "No pick available right now", Toast.LENGTH_SHORT).show();
                                }
                            }
                        });
                    }
                });
            }
        });
        subRow.addView(surpriseBtn);
        outer.addView(subRow, srLp);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(0, 0, 0, GlassStyle.dp(ctx, 110));

        gridContainer = new LinearLayout(ctx);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        inner.addView(gridContainer);

        emptyText = new TextView(ctx);
        emptyText.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        emptyText.setTextSize(14);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setPadding(0, GlassStyle.dp(ctx, 40), 0, 0);
        emptyText.setVisibility(View.GONE);
        inner.addView(emptyText);

        scroll.addView(inner);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(outer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(ctx);
        progressBar.setVisibility(View.GONE);
        addView(progressBar, new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36), Gravity.CENTER));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                final String q = s.toString().trim();
                clearBtn.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                if (pendingSearch != null) {
                    handler.removeCallbacks(pendingSearch);
                    pendingSearch = null;
                }
                if (q.length() < 2) {
                    if (q.isEmpty()) {
                        activeQuery = "";
                        loadSuggestions();
                    }
                    return;
                }
                pendingSearch = new Runnable() {
                    @Override
                    public void run() {
                        pendingSearch = null;
                        runSearch(q);
                    }
                };
                handler.postDelayed(pendingSearch, 260L);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                boolean isImeSubmit = actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_GO
                        || actionId == EditorInfo.IME_ACTION_SEND;
                boolean isEnterDown = event != null
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN;
                if (isImeSubmit || isEnterDown) {
                    submitExplicitSearch();
                    return true;
                }
                return event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            }
        });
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
                if (searchScope == scope) {
                    return;
                }
                searchScope = scope;
                refreshScopePills();
                String q = searchInput != null ? searchInput.getText().toString().trim() : "";
                if (!q.isEmpty()) {
                    if (q.equals(activeQuery)) {
                        boolean needMissing = (scope == SCOPE_MULTIMOVIES && !mmDone)
                                || (scope == SCOPE_MOVIENATION && !mnDone)
                                || (scope == SCOPE_HDPLAY4U && !hdpDone)
                                || (scope == SCOPE_ALL && (!mmDone || !mnDone || !hdpDone));
                        if (!needMissing) {
                            renderActiveSearchState();
                            return;
                        }
                    }
                    runSearch(q);
                } else {
                    loadSuggestions();
                }
            }
        });
        return tv;
    }

    private void refreshScopePills() {
        Context ctx = getContext();
        applyPillStyle(ctx, pillAll, searchScope == SCOPE_ALL);
        applyPillStyle(ctx, pillMm, searchScope == SCOPE_MULTIMOVIES);
        applyPillStyle(ctx, pillMn, searchScope == SCOPE_MOVIENATION);
        applyPillStyle(ctx, pillHdp, searchScope == SCOPE_HDPLAY4U);
    }

    private static void applyPillStyle(Context ctx, TextView tv, boolean active) {
        if (tv == null) {
            return;
        }
        tv.setBackground(active
                ? GlassStyle.tintedAccentButton(ctx, 15)
                : GlassStyle.glassPanel(ctx, 15, 0x22FFFFFF, 0x33FFFFFF));
        tv.setTextColor(active ? Color.WHITE : GlassStyle.COLOR_TEXT_SECONDARY);
    }

    private void submitExplicitSearch() {
        if (pendingSearch != null) {
            handler.removeCallbacks(pendingSearch);
            pendingSearch = null;
        }
        hideKeyboard();
        String q = searchInput != null ? searchInput.getText().toString().trim() : "";
        if (q.isEmpty()) {
            loadSuggestions();
        } else {
            runSearch(q);
        }
    }

    private void hideKeyboard() {
        if (searchInput != null) {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
            }
        }
    }

    public void focusSearch() {
        if (searchInput != null) {
            searchInput.requestFocus();
        }
    }

    private TitleItem pickSurprise(int scope, List<TitleItem> hist) {
        int[] order;
        if (scope == SCOPE_MULTIMOVIES) {
            order = new int[]{SCOPE_MULTIMOVIES};
        } else if (scope == SCOPE_MOVIENATION) {
            order = new int[]{SCOPE_MOVIENATION};
        } else if (scope == SCOPE_HDPLAY4U) {
            order = new int[]{SCOPE_HDPLAY4U};
        } else {
            int start = new Random().nextInt(3);
            order = new int[]{start + 1, ((start + 1) % 3) + 1, ((start + 2) % 3) + 1};
        }
        for (int src : order) {
            try {
                TitleItem pick;
                if (src == SCOPE_MOVIENATION) {
                    pick = store.getMovieNationApi().discoverSurprise();
                } else if (src == SCOPE_HDPLAY4U) {
                    pick = store.getHdPlay4uApi().discoverSurprise();
                } else {
                    pick = store.getApi().discoverSurprise(hist);
                }
                if (pick != null) {
                    return pick;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private void loadSuggestions() {
        final int token = ++searchToken;
        final int scopeSnapshot = searchScope;
        sectionHeading.setText("Smart Suggestions");
        emptyText.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        final List<TitleItem> hist = store.getHistory();

        if (scopeSnapshot != SCOPE_ALL) {
            runSourceSearch(token, new SearchTask() {
                @Override
                public List<TitleItem> execute() throws Exception {
                    if (scopeSnapshot == SCOPE_MOVIENATION) {
                        return store.getMovieNationApi().fetchRecentSuggestions();
                    }
                    if (scopeSnapshot == SCOPE_HDPLAY4U) {
                        return store.getHdPlay4uApi().fetchRecentSuggestions();
                    }
                    return store.getApi().discoverSuggestions(hist);
                }
            }, new SearchCallback() {
                @Override
                public void onComplete(List<TitleItem> results, String error) {
                    progressBar.setVisibility(View.GONE);
                    renderGrid(results != null ? results : new ArrayList<TitleItem>(),
                            "Start typing to search all 3 sources.", false);
                }
            });
            return;
        }

        // Load all three sources in parallel and stream into Suggestions immediately.
        final List<List<TitleItem>> holders = new ArrayList<List<TitleItem>>(3);
        holders.add(null);
        holders.add(null);
        holders.add(null);
        final boolean[] done = new boolean[]{false, false, false};

        SearchTask[] tasks = new SearchTask[]{
                new SearchTask() {
                    @Override
                    public List<TitleItem> execute() throws Exception {
                        return store.getApi().discoverSuggestions(hist);
                    }
                },
                new SearchTask() {
                    @Override
                    public List<TitleItem> execute() throws Exception {
                        return store.getMovieNationApi().fetchRecentSuggestions();
                    }
                },
                new SearchTask() {
                    @Override
                    public List<TitleItem> execute() throws Exception {
                        return store.getHdPlay4uApi().fetchRecentSuggestions();
                    }
                }
        };
        for (int i = 0; i < tasks.length; i++) {
            final int slot = i;
            runSourceSearch(token, tasks[i], new SearchCallback() {
                @Override
                public void onComplete(List<TitleItem> results, String error) {
                    done[slot] = true;
                    holders.set(slot, results);
                    renderMergedSuggestions(holders, done[0] && done[1] && done[2]);
                }
            });
        }
    }

    private void renderMergedSuggestions(List<List<TitleItem>> lists, boolean allFinished) {
        List<TitleItem> combined = interleaveLists(lists, 36);
        if (!combined.isEmpty() || allFinished) {
            progressBar.setVisibility(View.GONE);
            renderGrid(combined, "Start typing to search MultiMovies, MovieNation & HDPlay4u.", true);
        }
    }

    private void runSourceSearch(final int token, final SearchTask task, final SearchCallback cb) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                List<TitleItem> res = null;
                String err = null;
                try {
                    res = task.execute();
                } catch (Exception e) {
                    err = e.getMessage() != null ? e.getMessage() : "Error";
                }
                final List<TitleItem> finalRes = res;
                final String finalErr = err;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != searchToken) {
                            return;
                        }
                        cb.onComplete(finalRes, finalErr);
                    }
                });
            }
        });
    }

    private void runSearch(final String query) {
        final String cleanQuery = query != null ? query.trim() : "";
        if (cleanQuery.isEmpty()) {
            loadSuggestions();
            return;
        }
        final int token = ++searchToken;
        activeQuery = cleanQuery;
        lastMmResults = new ArrayList<TitleItem>();
        lastMnResults = new ArrayList<TitleItem>();
        lastHdpResults = new ArrayList<TitleItem>();
        final boolean wantMm = searchScope == SCOPE_ALL || searchScope == SCOPE_MULTIMOVIES;
        final boolean wantMn = searchScope == SCOPE_ALL || searchScope == SCOPE_MOVIENATION;
        final boolean wantHdp = searchScope == SCOPE_ALL || searchScope == SCOPE_HDPLAY4U;
        mmDone = !wantMm;
        mnDone = !wantMn;
        hdpDone = !wantHdp;
        mmError = null;
        mnError = null;
        hdpError = null;

        emptyText.setVisibility(View.GONE);

        // Provide instant optimistic matches from cached home/catalog while live search runs.
        List<TitleItem> cachedMn = wantMn
                ? store.getMovieNationApi().searchCachedCatalog(cleanQuery)
                : new ArrayList<TitleItem>();
        List<TitleItem> cachedHdp = wantHdp
                ? store.getHdPlay4uApi().searchCachedCatalog(cleanQuery)
                : new ArrayList<TitleItem>();
        if (!cachedMn.isEmpty() || !cachedHdp.isEmpty()) {
            lastMnResults = cachedMn;
            lastHdpResults = cachedHdp;
            List<TitleItem> warm = interleaveLists(Arrays.asList(cachedMn, cachedHdp), 50);
            sectionHeading.setText("Searching \"" + cleanQuery + "\"…");
            progressBar.setVisibility(View.GONE);
            renderGrid(rankItems(cleanQuery, warm), "", searchScope == SCOPE_ALL);
        } else {
            sectionHeading.setText("Searching \"" + cleanQuery + "\"…");
            progressBar.setVisibility(View.VISIBLE);
        }

        if (wantMm) {
            runSourceSearch(token, new SearchTask() {
                @Override
                public List<TitleItem> execute() throws Exception {
                    return store.getApi().search(cleanQuery);
                }
            }, new SearchCallback() {
                @Override
                public void onComplete(List<TitleItem> results, String error) {
                    mmDone = true;
                    mmError = error;
                    lastMmResults = results != null ? results : new ArrayList<TitleItem>();
                    renderActiveSearchState();
                }
            });
        }

        if (wantMn) {
            runSourceSearch(token, new SearchTask() {
                @Override
                public List<TitleItem> execute() throws Exception {
                    return store.getMovieNationApi().search(cleanQuery);
                }
            }, new SearchCallback() {
                @Override
                public void onComplete(List<TitleItem> results, String error) {
                    mnDone = true;
                    mnError = error;
                    if (results != null) {
                        lastMnResults = results;
                    }
                    renderActiveSearchState();
                }
            });
        }

        if (wantHdp) {
            runSourceSearch(token, new SearchTask() {
                @Override
                public List<TitleItem> execute() throws Exception {
                    return store.getHdPlay4uApi().search(cleanQuery);
                }
            }, new SearchCallback() {
                @Override
                public void onComplete(List<TitleItem> results, String error) {
                    hdpDone = true;
                    hdpError = error;
                    if (results != null) {
                        lastHdpResults = results;
                    }
                    renderActiveSearchState();
                }
            });
        }
    }

    private void renderActiveSearchState() {
        List<TitleItem> display;
        boolean showBadges;
        if (searchScope == SCOPE_MULTIMOVIES) {
            display = rankItems(activeQuery, lastMmResults);
            showBadges = false;
        } else if (searchScope == SCOPE_MOVIENATION) {
            display = rankItems(activeQuery, lastMnResults);
            showBadges = false;
        } else if (searchScope == SCOPE_HDPLAY4U) {
            display = rankItems(activeQuery, lastHdpResults);
            showBadges = false;
        } else {
            display = mergeAndRankAll(activeQuery, lastMmResults, lastMnResults, lastHdpResults);
            showBadges = true;
        }

        boolean finished = mmDone && mnDone && hdpDone;
        if (!finished) {
            if (!display.isEmpty()) {
                progressBar.setVisibility(View.GONE);
            }
            List<String> pending = new ArrayList<String>(3);
            if (!mmDone) pending.add("MM");
            if (!mnDone) pending.add("MN");
            if (!hdpDone) pending.add("HDP");
            sectionHeading.setText("Results for \"" + activeQuery + "\" · updating "
                    + joinLabels(pending) + "…");
            renderGrid(display, "", showBadges);
            return;
        }

        progressBar.setVisibility(View.GONE);

        boolean relevantErr = (searchScope == SCOPE_MULTIMOVIES && mmError != null)
                || (searchScope == SCOPE_MOVIENATION && mnError != null)
                || (searchScope == SCOPE_HDPLAY4U && hdpError != null)
                || (searchScope == SCOPE_ALL && mmError != null && mnError != null && hdpError != null);

        if (display.isEmpty()) {
            sectionHeading.setText("Results for \"" + activeQuery + "\"");
            String msg = relevantErr
                    ? "Search failed. Check your connection."
                    : "No titles matched \"" + activeQuery + "\".";
            renderGrid(display, msg, showBadges);
            return;
        }

        if (searchScope == SCOPE_ALL) {
            StringBuilder sb = new StringBuilder();
            sb.append(display.size()).append(" results (MM ").append(lastMmResults.size())
                    .append(" · MN ").append(lastMnResults.size())
                    .append(" · HDP ").append(lastHdpResults.size()).append(")");
            if (mmError != null) sb.append(" · MM offline");
            if (mnError != null) sb.append(" · MN offline");
            if (hdpError != null) sb.append(" · HDP offline");
            sectionHeading.setText(sb.toString());
        } else {
            sectionHeading.setText("Results for \"" + activeQuery + "\" (" + display.size() + ")");
        }
        renderGrid(display, "No titles matched \"" + activeQuery + "\".", showBadges);
    }

    private static String joinLabels(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static List<TitleItem> interleaveLists(List<List<TitleItem>> lists, int cap) {
        List<TitleItem> out = new ArrayList<TitleItem>();
        int idx = 0;
        while (out.size() < cap) {
            boolean progressed = false;
            for (List<TitleItem> list : lists) {
                if (list != null && idx < list.size()) {
                    out.add(list.get(idx));
                    progressed = true;
                    if (out.size() >= cap) {
                        break;
                    }
                }
            }
            if (!progressed) {
                break;
            }
            idx++;
        }
        return out;
    }

    private static List<TitleItem> rankItems(final String query, List<TitleItem> src) {
        if (src == null || src.isEmpty()) {
            return new ArrayList<TitleItem>();
        }
        final String lq = query.toLowerCase(Locale.US).trim();
        final String[] tokens = lq.split("\\s+");
        List<TitleItem> copy = new ArrayList<TitleItem>(src);
        final Map<TitleItem, Integer> idxMap = new LinkedHashMap<TitleItem, Integer>();
        for (int i = 0; i < copy.size(); i++) {
            idxMap.put(copy.get(i), i);
        }
        Collections.sort(copy, new Comparator<TitleItem>() {
            @Override
            public int compare(TitleItem a, TitleItem b) {
                int sa = relevanceScore(a, lq, tokens, idxMap.get(a));
                int sb = relevanceScore(b, lq, tokens, idxMap.get(b));
                return Integer.compare(sb, sa);
            }
        });
        return copy;
    }

    private static List<TitleItem> mergeAndRankAll(
            final String query, List<TitleItem> mm, List<TitleItem> mn, List<TitleItem> hdp) {
        List<TitleItem> interleaved = interleaveLists(Arrays.asList(mm, mn, hdp), 90);
        return rankItems(query, interleaved);
    }

    private static int relevanceScore(TitleItem item, String lq, String[] tokens, int originalIdx) {
        String title = item != null && item.title != null
                ? item.title.toLowerCase(Locale.US).replaceAll("\\s*·\\s*season\\s+\\d+", "").trim()
                : "";
        int score = 0;
        if (title.equals(lq)) {
            score += 2000;
        } else if (title.startsWith(lq)) {
            score += 1200;
        } else if (containsWord(title, lq)) {
            score += 700;
        } else if (title.contains(lq)) {
            score += 350;
        }
        int tokenHits = 0;
        for (String tok : tokens) {
            if (!tok.isEmpty() && title.contains(tok)) {
                tokenHits++;
            }
        }
        score += tokenHits * 80;
        score -= originalIdx * 3;
        return score;
    }

    private static boolean containsWord(String text, String word) {
        int idx = text.indexOf(word);
        while (idx >= 0) {
            boolean startOk = idx == 0 || !Character.isLetterOrDigit(text.charAt(idx - 1));
            int end = idx + word.length();
            boolean endOk = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (startOk && endOk) {
                return true;
            }
            idx = text.indexOf(word, idx + 1);
        }
        return false;
    }

    private void renderGrid(List<TitleItem> items, String emptyMsg, boolean showSourceBadge) {
        currentItems.clear();
        if (items != null) {
            currentItems.addAll(items);
        }
        currentEmptyMsg = emptyMsg;
        gridContainer.removeAllViews();
        Context ctx = getContext();
        if (items == null || items.isEmpty()) {
            if (emptyMsg != null && !emptyMsg.isEmpty()) {
                emptyText.setText(emptyMsg);
                emptyText.setVisibility(View.VISIBLE);
            } else {
                emptyText.setVisibility(View.GONE);
            }
            return;
        }
        emptyText.setVisibility(View.GONE);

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
                    LinearLayout card = CardViews.createPosterCard(
                            ctx, items.get(idx), cardW, cardH, store, showSourceBadge);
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

    @Override
    public void onLibraryChanged() {
        if (!currentItems.isEmpty()) {
            renderGrid(new ArrayList<TitleItem>(currentItems), currentEmptyMsg, searchScope == SCOPE_ALL);
        }
    }

    @Override
    public void onSourceChanged(String activeSource) {
        if (sourceToggleBtn != null) {
            sourceToggleBtn.setText(store.getActiveSourceLabel() + " ⇄");
        }
        String q = searchInput != null ? searchInput.getText().toString().trim() : "";
        if (q.isEmpty()) {
            loadSuggestions();
        }
    }

    public void destroy() {
        store.removeListener(this);
        store.removeSourceListener(this);
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }
}
