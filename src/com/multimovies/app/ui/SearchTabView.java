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
import android.widget.EditText;
import android.widget.FrameLayout;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native Search tab with debounced live search, smart suggestions, and Surprise Me picker. */
public class SearchTabView extends FrameLayout
        implements LibraryStore.OnLibraryChangedListener, LibraryStore.OnSourceChangedListener {

    private final LibraryStore store;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private EditText searchInput;
    private ImageView clearBtn;
    private TextView sourceToggleBtn;
    private TextView sectionHeading;
    private LinearLayout gridContainer;
    private ProgressBar progressBar;
    private TextView emptyText;
    private final List<TitleItem> currentItems = new ArrayList<TitleItem>();
    private String currentEmptyMsg = "";
    private Runnable pendingSearch;
    private int searchToken = 0;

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
        sourceToggleBtn.setText(store.isMovieNationActive() ? "MovieNation ⇄" : "MultiMovies ⇄");
        sourceToggleBtn.setTextColor(Color.WHITE);
        sourceToggleBtn.setTextSize(11.5f);
        sourceToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sourceToggleBtn.setPadding(GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6),
                GlassStyle.dp(ctx, 11), GlassStyle.dp(ctx, 6));
        sourceToggleBtn.setBackground(GlassStyle.glassPanel(ctx, 14, 0x28FFFFFF, 0x3CFFFFFF));
        sourceToggleBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                store.setActiveSource(store.isMovieNationActive()
                        ? LibraryStore.SOURCE_MULTIMOVIES
                        : LibraryStore.SOURCE_MOVIENATION);
            }
        });
        headerRow.addView(sourceToggleBtn);
        outer.addView(headerRow);

        // Glass Search Box
        LinearLayout searchBar = new LinearLayout(ctx);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(GlassStyle.dp(ctx, 14), GlassStyle.dp(ctx, 4),
                GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 4));
        searchBar.setBackground(GlassStyle.glassPanel(ctx, 22, 0xCC121722, 0x40FFFFFF));

        ImageView icon = new ImageView(ctx);
        icon.setImageResource(R.drawable.ic_search);
        icon.setColorFilter(GlassStyle.COLOR_TEXT_SECONDARY);
        searchBar.addView(icon, new LinearLayout.LayoutParams(
                GlassStyle.dp(ctx, 20), GlassStyle.dp(ctx, 20)));

        searchInput = new EditText(ctx);
        searchInput.setHint("Search movies, series, anime…");
        searchInput.setHintTextColor(GlassStyle.COLOR_TEXT_MUTED);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(14.5f);
        searchInput.setBackgroundColor(Color.TRANSPARENT);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(GlassStyle.dp(ctx, 10), GlassStyle.dp(ctx, 10),
                GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 10));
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
        outer.addView(searchBar);

        // Header + Surprise Me Row
        LinearLayout subRow = new LinearLayout(ctx);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = GlassStyle.dp(ctx, 14);
        srLp.bottomMargin = GlassStyle.dp(ctx, 10);

        sectionHeading = new TextView(ctx);
        sectionHeading.setText("Smart Suggestions");
        sectionHeading.setTextColor(Color.WHITE);
        sectionHeading.setTextSize(16.5f);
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
                final boolean useMovieNation = store.isMovieNationActive();
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final TitleItem pick = useMovieNation
                                    ? store.getMovieNationApi().discoverSurprise()
                                    : store.getApi().discoverSurprise(hist);
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    surpriseBtn.setEnabled(true);
                                    surpriseBtn.setText("✦ Surprise Me");
                                    if (pick != null) {
                                        CardViews.openDetail(ctx, pick);
                                    } else {
                                        Toast.makeText(ctx, "No pick available right now", Toast.LENGTH_SHORT).show();
                                    }
                                }
                            });
                        } catch (Exception e) {
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    surpriseBtn.setEnabled(true);
                                    surpriseBtn.setText("✦ Surprise Me");
                                }
                            });
                        }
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
                }
                if (q.length() < 2) {
                    if (q.isEmpty()) {
                        loadSuggestions();
                    }
                    return;
                }
                pendingSearch = new Runnable() {
                    @Override
                    public void run() {
                        runSearch(q);
                    }
                };
                handler.postDelayed(pendingSearch, 280L);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                String q = v.getText().toString().trim();
                if (q.length() >= 2) {
                    runSearch(q);
                }
                return true;
            }
        });
    }

    public void focusSearch() {
        if (searchInput != null) {
            searchInput.requestFocus();
        }
    }

    private void loadSuggestions() {
        final int token = ++searchToken;
        sectionHeading.setText("Smart Suggestions");
        emptyText.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        final List<TitleItem> hist = store.getHistory();
        final boolean useMovieNation = store.isMovieNationActive();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<TitleItem> items = useMovieNation
                            ? store.getMovieNationApi().fetchRecentSuggestions()
                            : store.getApi().discoverSuggestions(hist);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token != searchToken) {
                                return;
                            }
                            progressBar.setVisibility(View.GONE);
                            renderGrid(items, "Start typing to search movies and series.");
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token == searchToken) {
                                progressBar.setVisibility(View.GONE);
                            }
                        }
                    });
                }
            }
        });
    }

    private void runSearch(final String query) {
        final int token = ++searchToken;
        sectionHeading.setText("Results for \"" + query + "\"");
        emptyText.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        final boolean useMovieNation = store.isMovieNationActive();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<TitleItem> items = useMovieNation
                            ? store.getMovieNationApi().search(query)
                            : store.getApi().search(query);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token != searchToken) {
                                return;
                            }
                            progressBar.setVisibility(View.GONE);
                            renderGrid(items, "No titles matched \"" + query + "\".");
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token == searchToken) {
                                progressBar.setVisibility(View.GONE);
                                renderGrid(new ArrayList<TitleItem>(), "Search failed. Check your connection.");
                            }
                        }
                    });
                }
            }
        });
    }

    private void renderGrid(List<TitleItem> items, String emptyMsg) {
        currentItems.clear();
        if (items != null) {
            currentItems.addAll(items);
        }
        currentEmptyMsg = emptyMsg;
        gridContainer.removeAllViews();
        Context ctx = getContext();
        if (items == null || items.isEmpty()) {
            emptyText.setText(emptyMsg);
            emptyText.setVisibility(View.VISIBLE);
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
            gridContainer.addView(row, rowLp);
        }
    }

    @Override
    public void onLibraryChanged() {
        if (!currentItems.isEmpty()) {
            renderGrid(new ArrayList<TitleItem>(currentItems), currentEmptyMsg);
        }
    }

    @Override
    public void onSourceChanged(String activeSource) {
        if (sourceToggleBtn != null) {
            sourceToggleBtn.setText(store.isMovieNationActive() ? "MovieNation ⇄" : "MultiMovies ⇄");
        }
        String q = searchInput != null ? searchInput.getText().toString().trim() : "";
        if (q.length() >= 2) {
            runSearch(q);
        } else {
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
