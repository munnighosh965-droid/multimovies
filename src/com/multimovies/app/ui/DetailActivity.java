package com.multimovies.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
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
import com.multimovies.app.data.DetailLoader;
import com.multimovies.app.model.CastMember;
import com.multimovies.app.model.EpisodeItem;
import com.multimovies.app.model.PlaylistItem;
import com.multimovies.app.model.SeasonInfo;
import com.multimovies.app.model.ServerSource;
import com.multimovies.app.model.TitleDetail;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.HttpClient;
import com.multimovies.app.net.ImageLoader;
import com.multimovies.app.player.PlayerActivity;
import com.multimovies.app.ui.MovieDownloadManager;

import org.json.JSONObject;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native detail screen for movies and series: metadata, trailers, servers, seasons & episodes. */
public class DetailActivity extends Activity implements LibraryStore.OnLibraryChangedListener {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_SOURCE = "source";
    public static final String EXTRA_ITEM = "item";
    public static final String EXTRA_TRANSITION_ID = "transitionId";

    private String targetUrl;
    private String source = LibraryStore.SOURCE_MULTIMOVIES;
    private TitleItem previewItem;
    private TitleDetail detail;
    private int selectedServerIndex = 0;

    private LibraryStore store;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private View bgView;
    private FrameLayout foregroundLayer;
    private ScrollView scroll;
    private LinearLayout content;
    private ImageView ambientBlurImg;
    private ImageView backdropImg;
    private ImageView posterImg;
    private DetailTransition.Handoff transitionHandoff;
    private DetailTransition.Controller transitionController;
    private boolean closing = false;
    private boolean recreated = false;
    private TextView titleTv;
    private TextView genresTv;
    private LinearLayout metaRow;
    private TextView overviewTv;
    private TextView readMoreTv;
    private TextView playBtn;
    private ImageView watchlistBtn;
    private ImageView favBtn;
    private ImageView watchedBtn;
    private ImageView playlistBtn;
    private ImageView downloadBtn;
    private TextView trailerBtn;
    private LinearLayout serversContainer;
    private LinearLayout serversRow;
    private LinearLayout episodesSection;
    private LinearLayout seasonsRow;
    private LinearLayout episodesList;
    private LinearLayout castSection;
    private LinearLayout castRow;
    private LinearLayout relatedSection;
    private LinearLayout relatedRow;
    private ProgressBar loadingBar;
    private TextView loadingTextTv;
    private LinearLayout errorBox;
    private TextView errorTitleTv;
    private TextView errorMessageTv;
    private TextView errorAltBtn;
    private boolean searchingAltSource = false;

    private boolean overviewExpanded = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        recreated = savedInstanceState != null;
        long tid = getIntent().getLongExtra(EXTRA_TRANSITION_ID, -1L);
        if (recreated) {
            DetailTransition.discard(tid);
        } else {
            transitionHandoff = DetailTransition.take(tid);
        }

        store = LibraryStore.get(this);
        store.addListener(this);

        targetUrl = getIntent().getStringExtra(EXTRA_URL);
        previewItem = (TitleItem) getIntent().getSerializableExtra(EXTRA_ITEM);
        String srcExtra = getIntent().getStringExtra(EXTRA_SOURCE);
        if (srcExtra != null && !srcExtra.isEmpty()) {
            source = srcExtra;
        } else if (previewItem != null && previewItem.isMovieNation()) {
            source = LibraryStore.SOURCE_MOVIENATION;
        } else if (previewItem != null && previewItem.isHdPlay4u()) {
            source = LibraryStore.SOURCE_HDPLAY4U;
        } else if (targetUrl != null && targetUrl.contains("movienation")) {
            source = LibraryStore.SOURCE_MOVIENATION;
        } else if (targetUrl != null && targetUrl.contains("hdplay4u")) {
            source = LibraryStore.SOURCE_HDPLAY4U;
        } else {
            source = store.getActiveSource();
        }
        if (targetUrl == null && previewItem != null) {
            targetUrl = previewItem.url;
        }
        if (targetUrl == null || targetUrl.isEmpty()) {
            finish();
            overridePendingTransition(0, 0);
            return;
        }

        buildUi();
        if (previewItem != null) {
            bindPreview(previewItem);
            if (hasText(previewItem.year)) addMetaPill(previewItem.year,false);
            if (hasText(previewItem.quality)) addMetaPill(previewItem.quality,true);
            if (hasText(previewItem.rating)) addMetaPill("★ " + previewItem.rating,true);
            overviewTv.setText(safe(previewItem.overview));
        }
        loadDetail(0);
        if (transitionController != null) {
            transitionController.startEnter(!recreated && SpatialMotion.enabled(this));
        }
    }

    private void buildUi() {
        root = new FrameLayout(this);

        bgView = new View(this);
        bgView.setBackgroundColor(GlassStyle.COLOR_BG);
        root.addView(bgView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ambientBlurImg = new ImageView(this);
        ambientBlurImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ambientBlurImg.setAlpha(0.28f);
        GlassStyle.applyAmbientBlur(ambientBlurImg, 48f);
        root.addView(ambientBlurImg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(this, 420)));

        foregroundLayer = new FrameLayout(this);
        root.addView(foregroundLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, GlassStyle.dp(this, 40));

        // Backdrop Header
        FrameLayout heroFrame = new FrameLayout(this);
        backdropImg = new ImageView(this);
        backdropImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropImg.setBackgroundColor(0xFF10141C);
        heroFrame.addView(backdropImg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View topScrim = new View(this);
        topScrim.setBackground(GlassStyle.heroScrimTop());
        heroFrame.addView(topScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(this, 100), Gravity.TOP));

        View botScrim = new View(this);
        botScrim.setBackground(GlassStyle.heroScrimBottom());
        heroFrame.addView(botScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(this, 180), Gravity.BOTTOM));

        // Poster + Title overlay at bottom of hero
        LinearLayout heroBottom = new LinearLayout(this);
        heroBottom.setOrientation(LinearLayout.HORIZONTAL);
        heroBottom.setGravity(Gravity.BOTTOM);
        heroBottom.setPadding(GlassStyle.dp(this, 16), 0, GlassStyle.dp(this, 16), GlassStyle.dp(this, 8));

        posterImg = new ImageView(this);
        posterImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        posterImg.setBackgroundColor(GlassStyle.COLOR_CARD);
        GlassStyle.clipRounded(posterImg, 12);
        heroBottom.addView(posterImg, new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 102), GlassStyle.dp(this, 152)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tcLp.leftMargin = GlassStyle.dp(this, 14);
        tcLp.bottomMargin = GlassStyle.dp(this, 4);

        titleTv = new TextView(this);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(22);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setMaxLines(3);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleTv);

        genresTv = new TextView(this);
        genresTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        genresTv.setTextSize(12.5f);
        genresTv.setPadding(0, GlassStyle.dp(this, 4), 0, 0);
        titleCol.addView(genresTv);

        heroBottom.addView(titleCol, tcLp);
        heroFrame.addView(heroBottom, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        content.addView(heroFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(this, 310)));

        // Main padded body
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(GlassStyle.dp(this, 16), GlassStyle.dp(this, 8), GlassStyle.dp(this, 16), 0);

        metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(metaRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (previewItem != null) {
            TextView sources = new TextView(this);
            StringBuilder summary = new StringBuilder();
            if (previewItem.sourceOptions != null && previewItem.sourceOptions.size() > 1) {
                summary.append("Recommended · ").append(previewItem.sourceName())
                        .append("\nHighest listed resolution; HDPlay4u wins ties.");
                for (TitleItem option : previewItem.sourceOptions) {
                    TextView choice = new TextView(this);
                    choice.setText(option.sourceName() + " · " + (!hasText(option.quality)
                            ? "Quality unlisted" : option.quality));
                    choice.setTextColor(Color.WHITE);
                    choice.setPadding(0, GlassStyle.dp(this, 8), 0, GlassStyle.dp(this, 8));
                    if (!safe(option.source).equals(previewItem.source)) {
                        choice.setOnClickListener(v -> {
                            Intent alternate = new Intent(this, DetailActivity.class);
                            alternate.putExtra(EXTRA_ITEM, option);
                            alternate.putExtra(EXTRA_URL, option.url);
                            alternate.putExtra(EXTRA_SOURCE, option.source);
                            alternate.putExtra(PlayerActivity.EXTRA_SOURCE_OPTIONS, previewItem.sourceOptions);
                            startActivity(alternate);
                            overridePendingTransition(0, 0);
                        });
                    }
                    body.addView(choice);
                }
            } else {
                summary.append("Source · ").append(previewItem.sourceName());
            }
            sources.setText(summary.toString());
            sources.setTextColor(Color.LTGRAY);
            body.addView(sources, 1);
        }

        // Primary Actions Row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = GlassStyle.dp(this, 14);

        playBtn = new TextView(this);
        playBtn.setText("▶  Watch Now");
        playBtn.setTextColor(Color.WHITE);
        playBtn.setTextSize(14.5f);
        playBtn.setTypeface(Typeface.DEFAULT_BOLD);
        playBtn.setGravity(Gravity.CENTER);
        playBtn.setPadding(GlassStyle.dp(this, 18), GlassStyle.dp(this, 12),
                GlassStyle.dp(this, 18), GlassStyle.dp(this, 12));
        playBtn.setBackground(GlassStyle.tintedAccentButton(this, 22));
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchPlayer(-1);
            }
        });
        actions.addView(playBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        watchlistBtn = makeCircleAction(R.drawable.ic_add);
        watchlistBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TitleItem it = activeItem();
                if (it != null) {
                    boolean added = store.toggleWatchlist(it);
                    if(added) SpatialMotion.save(v,it);
                    toast(added ? "Added to My List" : "Removed from My List");
                }
            }
        });
        actions.addView(watchlistBtn);

        favBtn = makeCircleAction(R.drawable.ic_heart);
        favBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TitleItem it = activeItem();
                if (it != null) {
                    boolean added = store.toggleFavorite(it);
                    if(added) SpatialMotion.save(v,it);
                    toast(added ? "Added to Favorites" : "Removed from Favorites");
                }
            }
        });
        actions.addView(favBtn);

        watchedBtn = makeCircleAction(R.drawable.ic_eye);
        watchedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TitleItem it = activeItem();
                if (it != null && it.titleId > 0) {
                    boolean w = store.toggleWatched(it.titleId, 0, 0);
                    toast(w ? "Marked as watched" : "Marked unwatched");
                }
            }
        });
        actions.addView(watchedBtn);

        playlistBtn = makeCircleAction(R.drawable.ic_playlist);
        playlistBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPlaylistPicker();
            }
        });
        actions.addView(playlistBtn);

        downloadBtn = new ImageView(this);
        downloadBtn.setImageResource(R.drawable.ic_download);
        downloadBtn.setColorFilter(Color.WHITE);
        int dPad = GlassStyle.dp(this, 9);
        downloadBtn.setPadding(dPad, dPad, dPad, dPad);
        downloadBtn.setBackground(GlassStyle.glassCircle(this, 0x26FFFFFF, 0x3CFFFFFF));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 42), GlassStyle.dp(this, 42));
        dLp.leftMargin = GlassStyle.dp(this, 8);
        downloadBtn.setLayoutParams(dLp);
        downloadBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDownloadPicker();
            }
        });
        actions.addView(downloadBtn);

        body.addView(actions, actLp);

        trailerBtn = new TextView(this);
        trailerBtn.setText("Watch Official Trailer on YouTube ↗");
        trailerBtn.setTextColor(GlassStyle.COLOR_TEXT_PRIMARY);
        trailerBtn.setTextSize(12.5f);
        trailerBtn.setTypeface(Typeface.DEFAULT_BOLD);
        trailerBtn.setGravity(Gravity.CENTER);
        trailerBtn.setPadding(GlassStyle.dp(this, 14), GlassStyle.dp(this, 9),
                GlassStyle.dp(this, 14), GlassStyle.dp(this, 9));
        trailerBtn.setBackground(GlassStyle.glassPanel(this, 16, 0x22FFFFFF, 0x38FFFFFF));
        trailerBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = GlassStyle.dp(this, 10);
        body.addView(trailerBtn, trLp);

        // Overview
        overviewTv = new TextView(this);
        overviewTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        overviewTv.setTextSize(13.5f);
        overviewTv.setLineSpacing(0, 1.35f);
        overviewTv.setMaxLines(4);
        overviewTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ovLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ovLp.topMargin = GlassStyle.dp(this, 14);
        body.addView(overviewTv, ovLp);

        readMoreTv = new TextView(this);
        readMoreTv.setText("Read more");
        readMoreTv.setTextColor(GlassStyle.COLOR_ACCENT);
        readMoreTv.setTextSize(12.5f);
        readMoreTv.setTypeface(Typeface.DEFAULT_BOLD);
        readMoreTv.setPadding(0, GlassStyle.dp(this, 4), 0, GlassStyle.dp(this, 4));
        readMoreTv.setVisibility(View.GONE);
        readMoreTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                overviewExpanded = !overviewExpanded;
                overviewTv.setMaxLines(overviewExpanded ? 60 : 4);
                readMoreTv.setText(overviewExpanded ? "Show less" : "Read more");
            }
        });
        body.addView(readMoreTv);

        loadingBar = new ProgressBar(this);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 32), GlassStyle.dp(this, 32));
        lbLp.gravity = Gravity.CENTER_HORIZONTAL;
        lbLp.topMargin = GlassStyle.dp(this, 18);
        body.addView(loadingBar, lbLp);

        loadingTextTv = new TextView(this);
        loadingTextTv.setText("Loading from " + sourceLabel(source) + "…");
        loadingTextTv.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        loadingTextTv.setTextSize(12);
        loadingTextTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams ltLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltLp.topMargin = GlassStyle.dp(this, 8);
        body.addView(loadingTextTv, ltLp);

        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL);
        errorBox.setVisibility(View.GONE);
        errorBox.setPadding(GlassStyle.dp(this, 16), GlassStyle.dp(this, 16),
                GlassStyle.dp(this, 16), GlassStyle.dp(this, 16));
        errorBox.setBackground(GlassStyle.glassPanel(this, 16, 0x1AFFFFFF, 0x33FFFFFF));
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.topMargin = GlassStyle.dp(this, 16);

        errorTitleTv = new TextView(this);
        errorTitleTv.setTextColor(Color.WHITE);
        errorTitleTv.setTextSize(14.5f);
        errorTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        errorTitleTv.setGravity(Gravity.CENTER);
        errorBox.addView(errorTitleTv);

        errorMessageTv = new TextView(this);
        errorMessageTv.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
        errorMessageTv.setTextSize(12.5f);
        errorMessageTv.setGravity(Gravity.CENTER);
        errorMessageTv.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams emLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emLp.topMargin = GlassStyle.dp(this, 6);
        errorBox.addView(errorMessageTv, emLp);

        LinearLayout errActions = new LinearLayout(this);
        errActions.setOrientation(LinearLayout.HORIZONTAL);
        errActions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams eaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eaLp.topMargin = GlassStyle.dp(this, 14);

        TextView retryBtn = new TextView(this);
        retryBtn.setText("Retry");
        retryBtn.setTextColor(Color.WHITE);
        retryBtn.setTextSize(13);
        retryBtn.setTypeface(Typeface.DEFAULT_BOLD);
        retryBtn.setPadding(GlassStyle.dp(this, 20), GlassStyle.dp(this, 9),
                GlassStyle.dp(this, 20), GlassStyle.dp(this, 9));
        retryBtn.setBackground(GlassStyle.tintedAccentButton(this, 16));
        retryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                retryLoadDetail();
            }
        });
        errActions.addView(retryBtn);

        errorAltBtn = new TextView(this);
        errorAltBtn.setTextColor(Color.WHITE);
        errorAltBtn.setTextSize(13);
        errorAltBtn.setTypeface(Typeface.DEFAULT_BOLD);
        errorAltBtn.setPadding(GlassStyle.dp(this, 18), GlassStyle.dp(this, 9),
                GlassStyle.dp(this, 18), GlassStyle.dp(this, 9));
        errorAltBtn.setBackground(GlassStyle.glassPanel(this, 16, 0x26FFFFFF, 0x40FFFFFF));
        errorAltBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams altLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        altLp.leftMargin = GlassStyle.dp(this, 10);
        errActions.addView(errorAltBtn, altLp);
        configureAltSourceButton();

        errorBox.addView(errActions, eaLp);
        body.addView(errorBox, ebLp);

        // Servers
        serversContainer = new LinearLayout(this);
        serversContainer.setOrientation(LinearLayout.VERTICAL);
        serversContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = GlassStyle.dp(this, 18);
        serversContainer.addView(makeSectionHeading("STREAM SERVERS"));

        HorizontalScrollView srvScroll = new HorizontalScrollView(this);
        srvScroll.setHorizontalScrollBarEnabled(false);
        serversRow = new LinearLayout(this);
        serversRow.setOrientation(LinearLayout.HORIZONTAL);
        srvScroll.addView(serversRow);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = GlassStyle.dp(this, 8);
        serversContainer.addView(srvScroll, srLp);
        body.addView(serversContainer, scLp);

        // Seasons & Episodes
        episodesSection = new LinearLayout(this);
        episodesSection.setOrientation(LinearLayout.VERTICAL);
        episodesSection.setVisibility(View.GONE);
        LinearLayout.LayoutParams esLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        esLp.topMargin = GlassStyle.dp(this, 20);
        episodesSection.addView(makeSectionHeading("EPISODES"));

        HorizontalScrollView seaScroll = new HorizontalScrollView(this);
        seaScroll.setHorizontalScrollBarEnabled(false);
        seasonsRow = new LinearLayout(this);
        seasonsRow.setOrientation(LinearLayout.HORIZONTAL);
        seaScroll.addView(seasonsRow);
        LinearLayout.LayoutParams ssLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ssLp.topMargin = GlassStyle.dp(this, 8);
        episodesSection.addView(seaScroll, ssLp);

        episodesList = new LinearLayout(this);
        episodesList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams elLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elLp.topMargin = GlassStyle.dp(this, 10);
        episodesSection.addView(episodesList, elLp);
        body.addView(episodesSection, esLp);

        // Cast
        castSection = new LinearLayout(this);
        castSection.setOrientation(LinearLayout.VERTICAL);
        castSection.setVisibility(View.GONE);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = GlassStyle.dp(this, 22);
        castSection.addView(makeSectionHeading("CAST"));
        HorizontalScrollView castScroll = new HorizontalScrollView(this);
        castScroll.setHorizontalScrollBarEnabled(false);
        castRow = new LinearLayout(this);
        castRow.setOrientation(LinearLayout.HORIZONTAL);
        castScroll.addView(castRow);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = GlassStyle.dp(this, 8);
        castSection.addView(castScroll, crLp);
        body.addView(castSection, csLp);

        // Related
        relatedSection = new LinearLayout(this);
        relatedSection.setOrientation(LinearLayout.VERTICAL);
        relatedSection.setVisibility(View.GONE);
        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rsLp.topMargin = GlassStyle.dp(this, 22);
        relatedSection.addView(makeSectionHeading("MORE LIKE THIS"));
        HorizontalScrollView recScroll = new HorizontalScrollView(this);
        recScroll.setHorizontalScrollBarEnabled(false);
        relatedRow = new LinearLayout(this);
        relatedRow.setOrientation(LinearLayout.HORIZONTAL);
        recScroll.addView(relatedRow);
        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rrLp.topMargin = GlassStyle.dp(this, 8);
        relatedSection.addView(recScroll, rrLp);
        body.addView(relatedSection, rsLp);

        content.addView(body);
        scroll.addView(content);
        foregroundLayer.addView(scroll);

        // Floating Back Button
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        int bPad = GlassStyle.dp(this, 9);
        back.setPadding(bPad, bPad, bPad, bPad);
        back.setBackground(GlassStyle.glassCircle(this, 0xB810141E, 0x44FFFFFF));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDetail();
            }
        });
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(
                GlassStyle.dp(this, 40), GlassStyle.dp(this, 40), Gravity.TOP | Gravity.START);
        backLp.setMargins(GlassStyle.dp(this, 14), getStatusBarHeight() + GlassStyle.dp(this, 10), 0, 0);
        foregroundLayer.addView(back, backLp);

        int flyIndex = (transitionHandoff != null && transitionHandoff.wide) ? 2 : 3;
        transitionController = new DetailTransition.Controller(
                this, transitionHandoff, root, bgView, ambientBlurImg,
                foregroundLayer, scroll, backdropImg, posterImg, flyIndex);
        setContentView(root);
    }

    private void closeDetail() {
        if (closing) {
            return;
        }
        closing = true;
        DetailLoader.detach(episodeRequest);
        DetailLoader.detach(request);
        if (transitionController == null) {
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        transitionController.startClose(SpatialMotion.enabled(this), new Runnable() {
            @Override
            public void run() {
                if (!isFinishing()) {
                    finish();
                    overridePendingTransition(0, 0);
                }
            }
        });
    }

    @Override
    public void onBackPressed() {
        closeDetail();
    }

    @Override
    public void finishAfterTransition() {
        closeDetail();
    }

    private ImageView makeCircleAction(int resId) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(resId);
        int pad = GlassStyle.dp(this, 10);
        iv.setPadding(pad, pad, pad, pad);
        iv.setBackground(GlassStyle.glassCircle(this, 0x26FFFFFF, 0x3CFFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 42), GlassStyle.dp(this, 42));
        lp.leftMargin = GlassStyle.dp(this, 8);
        iv.setLayoutParams(lp);
        return iv;
    }

    private TextView makeSectionHeading(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        tv.setTextSize(11.5f);
        tv.setLetterSpacing(0.12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private String lastPoster, lastBackdrop;
    private DetailLoader.Listener request;
    private boolean playPending, loading;
    private int requestedSeason;

    private static boolean hasText(String s) {
        return s != null && !s.isEmpty();
    }

    private static String safe(String s) {
        return s != null ? s : "";
    }

    private void bindPreview(TitleItem item) {
        titleTv.setText(safe(item.title));
        String bg = hasText(item.backdrop) ? item.backdrop : safe(item.poster);
        String poster = hasText(item.poster) ? item.poster : bg;
        ImageLoader images = ImageLoader.get(this);
        if (!poster.equals(lastPoster)) {
            images.loadPoster(poster,posterImg,500);
            lastPoster=poster;
        }
        if (!bg.equals(lastBackdrop)) {
            images.load(bg,ambientBlurImg,342);
            // Portrait-only artwork already has a locally bundled card-sized version.
            images.loadPoster(bg,backdropImg,780);
            lastBackdrop=bg;
        }
        refreshActionButtons();
    }

    private String sourceLabel(String src) {
        if (LibraryStore.SOURCE_HDPLAY4U.equals(src)) return "HDPlay4u";
        if (LibraryStore.SOURCE_MOVIENATION.equals(src)) return "MovieNation";
        return "MultiMovies";
    }

    private void invalidateCurrentSourceOrigin() {
        if (LibraryStore.SOURCE_HDPLAY4U.equals(source)) {
            HttpClient.invalidateOriginMapping(store.getHdPlay4uBaseUrl());
        } else if (LibraryStore.SOURCE_MOVIENATION.equals(source)) {
            HttpClient.invalidateOriginMapping(store.getMovieNationBaseUrl());
        } else {
            HttpClient.invalidateOriginMapping(HttpClient.BASE_URL);
        }
    }

    private void retryLoadDetail() {
        invalidateCurrentSourceOrigin();
        loadDetail(requestedSeason);
    }

    private static boolean isNetworkUnreachable(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof SocketTimeoutException
                || error instanceof ConnectException
                || error instanceof UnknownHostException
                || error instanceof NoRouteToHostException) {
            return true;
        }
        String msg = safe(error.getMessage()).toLowerCase(Locale.US);
        return msg.contains("timed out") || msg.contains("timeout")
                || msg.contains("unable to resolve") || msg.contains("failed to connect");
    }

    private void showErrorState(Exception failure) {
        errorTitleTv.setText("Couldn't load from " + sourceLabel(source));
        if (isNetworkUnreachable(failure)) {
            errorMessageTv.setText(
                    "The provider didn't respond. It may be offline or blocked on this network/DNS. "
                            + "Tap Retry, switch network/DNS, or try another source.");
        } else {
            errorMessageTv.setText("Could not load details. Tap Retry to try again.");
        }
        configureAltSourceButton();
        errorBox.setVisibility(View.VISIBLE);
    }

    private TitleItem findAlternateSourceOption() {
        if (previewItem == null || previewItem.sourceOptions == null) {
            return null;
        }
        for (TitleItem option : previewItem.sourceOptions) {
            if (option != null && !safe(option.source).equals(source) && hasText(option.url)) {
                return option;
            }
        }
        return null;
    }

    private void configureAltSourceButton() {
        if (errorAltBtn == null) {
            return;
        }
        final TitleItem alt = findAlternateSourceOption();
        if (alt != null) {
            errorAltBtn.setText("Try " + alt.sourceName());
            errorAltBtn.setVisibility(View.VISIBLE);
            errorAltBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAlternateDetail(alt);
                }
            });
            return;
        }
        if (!LibraryStore.SOURCE_MOVIENATION.equals(source)
                && previewItem != null && hasText(previewItem.title)) {
            errorAltBtn.setText(searchingAltSource ? "Searching…" : "Try MovieNation");
            errorAltBtn.setVisibility(View.VISIBLE);
            errorAltBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    searchMovieNationFallback();
                }
            });
            return;
        }
        errorAltBtn.setVisibility(View.GONE);
    }

    private void openAlternateDetail(TitleItem option) {
        if (option == null || !hasText(option.url) || closing || isFinishing()) {
            return;
        }
        Intent alternate = new Intent(this, DetailActivity.class);
        alternate.putExtra(EXTRA_ITEM, option);
        alternate.putExtra(EXTRA_URL, option.url);
        alternate.putExtra(EXTRA_SOURCE, option.source);
        if (previewItem != null && previewItem.sourceOptions != null) {
            alternate.putExtra(PlayerActivity.EXTRA_SOURCE_OPTIONS, previewItem.sourceOptions);
        }
        startActivity(alternate);
        overridePendingTransition(0, 0);
    }

    private void searchMovieNationFallback() {
        if (searchingAltSource || previewItem == null || !hasText(previewItem.title)) {
            return;
        }
        searchingAltSource = true;
        errorAltBtn.setText("Searching…");
        final TitleItem target = previewItem;
        executor.execute(new Runnable() {
            @Override
            public void run() {
                TitleItem match = null;
                try {
                    List<TitleItem> hits = store.getMovieNationApi().search(target.title);
                    match = pickBestFallbackMatch(hits, target);
                } catch (Exception ignored) {
                }
                final TitleItem found = match;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        searchingAltSource = false;
                        if (isFinishing() || isDestroyed() || closing || detail != null) {
                            return;
                        }
                        if (errorAltBtn != null) {
                            errorAltBtn.setText("Try MovieNation");
                        }
                        if (found != null) {
                            openAlternateDetail(found);
                        } else {
                            toast("Not found on MovieNation right now");
                        }
                    }
                });
            }
        });
    }

    private static TitleItem pickBestFallbackMatch(List<TitleItem> hits, TitleItem target) {
        if (hits == null || hits.isEmpty()) {
            return null;
        }
        String needle = safe(target.title).toLowerCase(Locale.US).trim();
        TitleItem best = null;
        int bestScore = Integer.MIN_VALUE;
        for (TitleItem hit : hits) {
            if (hit == null || !hasText(hit.url)) {
                continue;
            }
            String title = safe(hit.title).toLowerCase(Locale.US);
            int score = 0;
            if (title.equals(needle)) {
                score += 6;
            } else if (!needle.isEmpty() && title.contains(needle)) {
                score += 3;
            }
            if (hit.isSeries() == target.isSeries()) {
                score += 3;
            }
            if (hasText(target.year) && target.year.equals(hit.year)) {
                score += 2;
            }
            if (score > bestScore) {
                bestScore = score;
                best = hit;
            }
        }
        return bestScore > 0 ? best : null;
    }

    private void setLoadingVisible(boolean visible) {
        loadingBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (loadingTextTv != null) {
            loadingTextTv.setText("Loading from " + sourceLabel(source) + "…");
            loadingTextTv.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void loadDetail(final int seasonOverride) {
        DetailLoader.detach(episodeRequest);
        DetailLoader.detach(request);
        requestedSeason=seasonOverride;
        loading=true;
        errorBox.setVisibility(View.GONE);
        if (detail == null) {
            playBtn.setText(playPending ? "Preparing…" : "▶  Watch Now");
        }
        setLoadingVisible(true);
        request=(res, complete, failure)->{
            if(isFinishing() || isDestroyed()) return;
            loading=!complete;
            if(complete) setLoadingVisible(false);
            if(failure!=null){
                if(detail==null){
                    playPending=false;
                    playBtn.setText("Retry");
                    showErrorState(failure);
                    toast("Could not load details from " + sourceLabel(source));
                }
                return;
            }
            if(res==null){
                return;
            }
            boolean usable=!res.servers.isEmpty() || !res.episodes.isEmpty();
            if(complete || usable) {
                detail=res;
                errorBox.setVisibility(View.GONE);
                setLoadingVisible(false);
            }
            bindDetail(res);
            if(!complete && !usable) playBtn.setText(playPending ? "Preparing…" : "Watch Now");
            tryPendingPlay();
        };
        DetailLoader.request(store,source,targetUrl,seasonOverride,request);
    }

    private void tryPendingPlay() {
        if(detail==null || closing || !hasWindowFocus() || isFinishing())return;
        if(playPending || getIntent().getBooleanExtra("quickPlay",false)){
            playPending=false;
            getIntent().removeExtra("quickPlay");
            launchPlayer(-1);
        }
    }

    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused) tryPendingPlay();
    }

    private void bindDetail(final TitleDetail d) {
        if (d == null) {
            return;
        }
        if (d.item != null) {
            if (previewItem != null && hasText(previewItem.poster)
                    && (d.item.isMovieNation() || d.item.isHdPlay4u())) {
                if (!hasText(d.item.backdrop)) {
                    d.item.backdrop = d.item.poster;
                }
                if (!hasText(d.item.poster) || d.item.isMovieNation()) {
                    d.item.poster = previewItem.poster;
                }
            }
            bindPreview(d.item);
            if (d.item.isSeries() && d.currentSeason > 0 && d.currentEpisode > 0) {
                playBtn.setText("▶  Play S" + d.currentSeason + " E" + d.currentEpisode);
            } else {
                TitleItem hist = store.findHistoryEntry(d.item.titleId, 0, 0);
                if (hist != null && hist.progressKnown && hist.timeSec > 10) {
                    playBtn.setText("▶  Resume Movie");
                } else {
                    playBtn.setText("▶  Watch Movie");
                }
            }
        }
        String genres = safe(d.genres);
        genresTv.setText(genres);
        genresTv.setVisibility(genres.isEmpty() ? View.GONE : View.VISIBLE);

        metaRow.removeAllViews();
        if (d.item != null && hasText(d.item.year)) addMetaPill(d.item.year, false);
        if (hasText(d.runtime)) addMetaPill(d.runtime, false);
        if (d.item != null && hasText(d.item.quality)) addMetaPill(d.item.quality, true);
        if (hasText(d.cert)) addMetaPill(d.cert, false);
        if (d.item != null && hasText(d.item.rating)) addMetaPill("★ " + d.item.rating, true);

        overviewTv.setText(safe(d.overview));
        overviewTv.post(new Runnable() {
            @Override
            public void run() {
                if (overviewTv.getLineCount() > 4) {
                    readMoreTv.setVisibility(View.VISIBLE);
                }
            }
        });

        if (hasText(d.trailerUrl)) {
            trailerBtn.setVisibility(View.VISIBLE);
            trailerBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(d.trailerUrl)));
                    } catch (ActivityNotFoundException ignored) {
                        toast("No app available to open trailer");
                    }
                }
            });
        }

        // Servers
        if (!d.servers.isEmpty()) {
            serversContainer.setVisibility(View.VISIBLE);
            ServerSource pref = store.pickPreferredServer(d.servers);
            selectedServerIndex = Math.max(0, d.servers.indexOf(pref));
            renderServerChips();
        } else {
            serversContainer.setVisibility(View.GONE);
        }

        // Seasons & Episodes
        if (!d.episodes.isEmpty() || !d.seasons.isEmpty()) {
            episodesSection.setVisibility(View.VISIBLE);
            renderSeasons();
            renderEpisodes();
        } else {
            episodesSection.setVisibility(View.GONE);
        }

        // Cast
        if (!d.cast.isEmpty()) {
            castSection.setVisibility(View.VISIBLE);
            castRow.removeAllViews();
            for (CastMember cm : d.cast) {
                castRow.addView(buildCastCard(cm));
            }
        }

        // Related
        if (!d.related.isEmpty()) {
            relatedSection.setVisibility(View.VISIBLE);
            relatedRow.removeAllViews();
            int cw = GlassStyle.dp(this, 114);
            int ch = GlassStyle.dp(this, 170);
            for (TitleItem r : d.related) {
                LinearLayout card = CardViews.createPosterCard(this, r, cw, ch, store);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
                lp.rightMargin = GlassStyle.dp(this, 10);
                relatedRow.addView(card, lp);
            }
        }

        refreshActionButtons();
    }

    private void addMetaPill(String text, boolean highlight) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(highlight ? GlassStyle.COLOR_GOLD : GlassStyle.COLOR_TEXT_PRIMARY);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(GlassStyle.dp(this, 10), GlassStyle.dp(this, 4),
                GlassStyle.dp(this, 10), GlassStyle.dp(this, 4));
        tv.setBackground(GlassStyle.glassPanel(this, 12,
                highlight ? 0x26F7C948 : 0x1EFFFFFF, 0x33FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = GlassStyle.dp(this, 6);
        metaRow.addView(tv, lp);
    }

    private void renderServerChips() {
        serversRow.removeAllViews();
        if (detail == null) {
            return;
        }
        for (int i = 0; i < detail.servers.size(); i++) {
            final int idx = i;
            final ServerSource s = detail.servers.get(i);
            boolean active = i == selectedServerIndex;
            TextView chip = new TextView(this);
            chip.setText("#" + (i + 1) + " " + s.name);
            chip.setTextColor(Color.WHITE);
            chip.setTextSize(12.5f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(GlassStyle.dp(this, 13), GlassStyle.dp(this, 8),
                    GlassStyle.dp(this, 13), GlassStyle.dp(this, 8));
            chip.setBackground(active
                    ? GlassStyle.tintedAccentButton(this, 16)
                    : GlassStyle.glassPanel(this, 16, 0x22FFFFFF, 0x36FFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = GlassStyle.dp(this, 8);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedServerIndex = idx;
                    store.savePreferredServer(s);
                    renderServerChips();
                }
            });
            serversRow.addView(chip, lp);
        }
    }

    private void renderSeasons() {
        seasonsRow.removeAllViews();
        if (detail == null) {
            return;
        }
        for (final SeasonInfo s : detail.seasons) {
            boolean active = s.seasonNumber == detail.currentSeason;
            TextView chip = new TextView(this);
            chip.setText(s.label);
            chip.setTextColor(Color.WHITE);
            chip.setTextSize(12.5f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(GlassStyle.dp(this, 13), GlassStyle.dp(this, 8),
                    GlassStyle.dp(this, 13), GlassStyle.dp(this, 8));
            chip.setBackground(active
                    ? GlassStyle.tintedAccentButton(this, 16)
                    : GlassStyle.glassPanel(this, 16, 0x22FFFFFF, 0x36FFFFFF));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = GlassStyle.dp(this, 8);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (s.seasonNumber != detail.currentSeason) {
                        loadDetail(s.seasonNumber);
                    }
                }
            });
            seasonsRow.addView(chip, lp);
        }
    }

    private void renderEpisodes() {
        episodesList.removeAllViews();
        if (detail == null) {
            return;
        }
        final long titleId = detail.item != null ? detail.item.titleId : 0;
        for (int i = 0; i < detail.episodes.size(); i++) {
            final int epIdx = i;
            final EpisodeItem ep = detail.episodes.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(GlassStyle.dp(this, 10), GlassStyle.dp(this, 10),
                    GlassStyle.dp(this, 10), GlassStyle.dp(this, 10));
            row.setBackground(GlassStyle.glassPanel(this, 16, 0x1AFFFFFF, 0x26FFFFFF));

            FrameLayout thumbBox = new FrameLayout(this);
            thumbBox.setBackgroundColor(GlassStyle.COLOR_CARD);
            GlassStyle.clipRounded(thumbBox, 10);
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbBox.addView(thumb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            ImageLoader.get(this).load(ep.stillUrl, thumb, GlassStyle.dp(this, 130));

            TextView badge = new TextView(this);
            badge.setText("E" + ep.episode);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10.5f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(GlassStyle.dp(this, 6), GlassStyle.dp(this, 2),
                    GlassStyle.dp(this, 6), GlassStyle.dp(this, 2));
            badge.setBackground(GlassStyle.glassPanel(this, 8, 0xBB0A0D14, 0x33FFFFFF));
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            bLp.setMargins(GlassStyle.dp(this, 5), GlassStyle.dp(this, 5), 0, 0);
            thumbBox.addView(badge, bLp);

            row.addView(thumbBox, new LinearLayout.LayoutParams(
                    GlassStyle.dp(this, 126), GlassStyle.dp(this, 72)));

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tcLp.leftMargin = GlassStyle.dp(this, 12);
            tcLp.rightMargin = GlassStyle.dp(this, 8);

            TextView epTitle = new TextView(this);
            epTitle.setText(!hasText(ep.name) ? ("Episode " + ep.episode) : ep.name);
            epTitle.setTextColor(Color.WHITE);
            epTitle.setTextSize(13.5f);
            epTitle.setTypeface(Typeface.DEFAULT_BOLD);
            epTitle.setMaxLines(1);
            epTitle.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(epTitle);

            if (hasText(ep.runtime)) {
                TextView rt = new TextView(this);
                rt.setText(ep.runtime);
                rt.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
                rt.setTextSize(11);
                textCol.addView(rt);
            }

            if (hasText(ep.overview)) {
                TextView ov = new TextView(this);
                ov.setText(ep.overview);
                ov.setTextColor(GlassStyle.COLOR_TEXT_SECONDARY);
                ov.setTextSize(11.5f);
                ov.setMaxLines(2);
                ov.setEllipsize(TextUtils.TruncateAt.END);
                ov.setPadding(0, GlassStyle.dp(this, 2), 0, 0);
                textCol.addView(ov);
            }
            row.addView(textCol, tcLp);

            final ImageView eye = new ImageView(this);
            boolean watched = titleId > 0 && store.isWatched(titleId, ep.season, ep.episode);
            eye.setImageResource(watched ? R.drawable.ic_check : R.drawable.ic_eye);
            eye.setColorFilter(watched ? GlassStyle.COLOR_ACCENT : 0xFF9AA3B8);
            int pad = GlassStyle.dp(this, 7);
            eye.setPadding(pad, pad, pad, pad);
            eye.setBackground(GlassStyle.glassCircle(this, 0x20FFFFFF, 0x2EFFFFFF));
            eye.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (titleId > 0) {
                        boolean now = store.toggleWatched(titleId, ep.season, ep.episode);
                        eye.setImageResource(now ? R.drawable.ic_check : R.drawable.ic_eye);
                        eye.setColorFilter(now ? GlassStyle.COLOR_ACCENT : 0xFF9AA3B8);
                    }
                }
            });
            row.addView(eye, new LinearLayout.LayoutParams(
                    GlassStyle.dp(this, 32), GlassStyle.dp(this, 32)));

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    launchEpisode(epIdx);
                }
            });

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = GlassStyle.dp(this, 8);
            episodesList.addView(row, rowLp);
        }
    }

    private LinearLayout buildCastCard(CastMember cm) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 84), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = GlassStyle.dp(this, 10);
        box.setLayoutParams(lp);

        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setBackgroundColor(GlassStyle.COLOR_CARD);
        GlassStyle.clipRounded(avatar, 42);
        ImageLoader.get(this).load(cm.photoUrl, avatar, GlassStyle.dp(this, 84));
        box.addView(avatar, new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 70), GlassStyle.dp(this, 70)));

        TextView name = new TextView(this);
        name.setText(safe(cm.name));
        name.setTextColor(Color.WHITE);
        name.setTextSize(11.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, GlassStyle.dp(this, 5), 0, 0);
        box.addView(name);

        if (hasText(cm.role)) {
            TextView role = new TextView(this);
            role.setText(cm.role);
            role.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
            role.setTextSize(10.5f);
            role.setGravity(Gravity.CENTER);
            role.setMaxLines(1);
            role.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(role);
        }
        return box;
    }

    private Intent playerIntent() {
        Intent intent = new Intent(this, PlayerActivity.class);
        if (getIntent().hasExtra(PlayerActivity.EXTRA_SOURCE_OPTIONS)) {
            intent.putExtra(PlayerActivity.EXTRA_SOURCE_OPTIONS,
                    getIntent().getSerializableExtra(PlayerActivity.EXTRA_SOURCE_OPTIONS));
        } else if (previewItem != null && previewItem.sourceOptions != null) {
            intent.putExtra(PlayerActivity.EXTRA_SOURCE_OPTIONS, previewItem.sourceOptions);
        }
        return intent;
    }

    private void launchEpisode(final int epIdx) {
        DetailLoader.detach(episodeRequest);
        if (detail == null || epIdx < 0 || epIdx >= detail.episodes.size()) {
            return;
        }
        final EpisodeItem ep = detail.episodes.get(epIdx);
        if (!ep.episodeServers.isEmpty()) {
            TitleItem playItem = detail.item != null ? detail.item : new TitleItem();
            playItem.season = ep.season;
            playItem.episode = ep.episode;
            playItem.episodeTitle = ep.name;
            playItem.url = ep.url;
            ArrayList<ServerSource> srvs = new ArrayList<ServerSource>(ep.episodeServers);
            ServerSource pref = store.pickPreferredServer(srvs);
            int srvIdx = Math.max(0, srvs.indexOf(pref));

            Intent intent = playerIntent();
            intent.putExtra(PlayerActivity.EXTRA_ITEM, playItem);
            intent.putExtra(PlayerActivity.EXTRA_SERVERS, srvs);
            intent.putExtra(PlayerActivity.EXTRA_SERVER_INDEX, srvIdx);
            intent.putExtra(PlayerActivity.EXTRA_EPISODES, new ArrayList<EpisodeItem>(detail.episodes));
            intent.putExtra(PlayerActivity.EXTRA_EPISODE_INDEX, epIdx);
            openPlayer(intent);
            return;
        }
        final TitleDetail selected = detail;
        int season = LibraryStore.SOURCE_HDPLAY4U.equals(source) ? ep.season : 0;
        episodeRequest = (result, complete, error) -> {
            if (!complete || isFinishing() || isDestroyed()) return;
            setLoadingVisible(false);
            if (error!=null || result==null || result.servers.isEmpty()) {
                toast("Failed to load episode servers");
                return;
            }
            TitleItem playItem = result.item != null ? result.item : selected.snapshot().item;
            if (playItem==null) return;
            playItem.season=ep.season;
            playItem.episode=ep.episode;
            playItem.episodeTitle=ep.name;
            playItem.url=ep.url;
            ArrayList<ServerSource> srvs=new ArrayList<>(result.servers);
            Intent intent=playerIntent();
            intent.putExtra(PlayerActivity.EXTRA_ITEM,playItem);
            intent.putExtra(PlayerActivity.EXTRA_SERVERS,srvs);
            intent.putExtra(PlayerActivity.EXTRA_SERVER_INDEX,Math.max(0,srvs.indexOf(store.pickPreferredServer(srvs))));
            intent.putExtra(PlayerActivity.EXTRA_EPISODES,new ArrayList<>(selected.episodes));
            intent.putExtra(PlayerActivity.EXTRA_EPISODE_INDEX,epIdx);
            openPlayer(intent);
        };
        setLoadingVisible(true);
        DetailLoader.request(store,source,ep.url,season,episodeRequest);
    }

    private DetailLoader.Listener episodeRequest;
    private boolean openingPlayer;
    @Override protected void onResume(){
        super.onResume();
        openingPlayer=false;
    }

    private void openPlayer(Intent intent) {
        if(openingPlayer || closing || isFinishing() || !hasWindowFocus())return;
        DetailLoader.detach(episodeRequest);
        openingPlayer=true;
        startActivity(intent);
        if(SpatialMotion.enabled(this))overridePendingTransition(android.R.anim.fade_in,android.R.anim.fade_out);
    }
    private void launchPlayer(int epIdx) {
        if (detail == null) {
            if (!loading) {retryLoadDetail();return;}
            playPending=true;
            playBtn.setText("Preparing…");
            return;
        }
        if (detail.item != null && detail.item.isSeries() && !detail.episodes.isEmpty()) {
            int matchedIdx = epIdx;
            if (matchedIdx < 0) {
                for (int i = 0; i < detail.episodes.size(); i++) {
                    EpisodeItem ep = detail.episodes.get(i);
                    if (ep.season == detail.currentSeason && ep.episode == detail.currentEpisode) {
                        matchedIdx = i;
                        break;
                    }
                }
                if (matchedIdx < 0) {
                    matchedIdx = 0;
                }
            }
            EpisodeItem targetEp = detail.episodes.get(matchedIdx);
            if (!detail.servers.isEmpty()
                    && targetEp.season == detail.currentSeason
                    && targetEp.episode == detail.currentEpisode) {
                detail.item.season = targetEp.season;
                detail.item.episode = targetEp.episode;
                detail.item.episodeTitle = targetEp.name;
                Intent intent = playerIntent();
                intent.putExtra(PlayerActivity.EXTRA_ITEM, detail.item);
                intent.putExtra(PlayerActivity.EXTRA_SERVERS, new ArrayList<ServerSource>(detail.servers));
                intent.putExtra(PlayerActivity.EXTRA_SERVER_INDEX, selectedServerIndex);
                intent.putExtra(PlayerActivity.EXTRA_EPISODES, new ArrayList<EpisodeItem>(detail.episodes));
                intent.putExtra(PlayerActivity.EXTRA_EPISODE_INDEX, matchedIdx);
                openPlayer(intent);
                return;
            }
            launchEpisode(matchedIdx);
            return;
        }
        if (detail.servers.isEmpty()) {
            toast("No streaming servers available");
            return;
        }
        Intent intent = playerIntent();
        intent.putExtra(PlayerActivity.EXTRA_ITEM, detail.item);
        intent.putExtra(PlayerActivity.EXTRA_SERVERS, new ArrayList<ServerSource>(detail.servers));
        intent.putExtra(PlayerActivity.EXTRA_SERVER_INDEX, selectedServerIndex);
        openPlayer(intent);
    }

    private int getStatusBarHeight() {
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? getResources().getDimensionPixelSize(resId) : GlassStyle.dp(this, 24);
    }

    private void openPlaylistPicker() {
        final TitleItem it = activeItem();
        if (it == null || it.titleId <= 0) {
            return;
        }
        if (store.getUser() == null) {
            toast("Sign in from Library tab to manage custom playlists");
            return;
        }
        final List<PlaylistItem> pls = store.getPlaylists();
        String[] labels = new String[pls.size() + 1];
        for (int i = 0; i < pls.size(); i++) {
            PlaylistItem p = pls.get(i);
            boolean inPl = p.titleIds.contains(it.titleId);
            labels[i] = (inPl ? "✓ " : "+ ") + p.name + " (" + p.itemCount + ")";
        }
        labels[pls.size()] = "+ Create New Playlist…";

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Save to Playlist")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == pls.size()) {
                            promptNewPlaylist(it.titleId);
                        } else {
                            togglePlaylistMembership(pls.get(which).id, it.titleId);
                        }
                    }
                })
                .show();
    }

    private void promptNewPlaylist(final long titleId) {
        final EditText input = new EditText(this);
        input.setHint("Playlist name");
        input.setTextColor(Color.WHITE);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("New Playlist")
                .setView(input)
                .setPositiveButton("Create", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String name = input.getText().toString().trim();
                        if (name.isEmpty()) {
                            return;
                        }
                        executor.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    JSONObject res = store.getApi().createPlaylistRemote(name, titleId);
                                    store.savePlaylists(res.optJSONArray("playlists"));
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            toast("Created \"" + name + "\"");
                                        }
                                    });
                                } catch (Exception e) {
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            toast("Could not create playlist");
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

    private void togglePlaylistMembership(final long playlistId, final long titleId) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject res = store.getApi().togglePlaylistItemRemote(playlistId, titleId);
                    store.savePlaylists(res.optJSONArray("playlists"));
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            boolean inPl = res.optBoolean("in_playlist", false);
                            toast(inPl ? "Added to playlist" : "Removed from playlist");
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("Playlist update failed");
                        }
                    });
                }
            }
        });
    }

    private TitleItem activeItem() {
        return detail != null && detail.item != null ? detail.item : previewItem;
    }

    private void showDownloadPicker() {
        if (detail == null || detail.servers.isEmpty()) {
            Toast.makeText(this, "No servers available to download", Toast.LENGTH_SHORT).show();
            return;
        }
        if (detail.item == null) {
            Toast.makeText(this, "No title loaded", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] opts = new CharSequence[detail.servers.size()];
        for (int i = 0; i < detail.servers.size(); i++) {
            opts[i] = "#" + (i + 1) + " " + detail.servers.get(i).name
                    + " (" + detail.servers.get(i).quality + ")";
        }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Download via server")
                .setSingleChoiceItems(opts, selectedServerIndex,
                        new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which >= 0 && which < detail.servers.size()) {
                            MovieDownloadManager.downloadFromServer(
                                    DetailActivity.this, detail.item, detail.servers.get(which));
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void refreshActionButtons() {
        TitleItem it = activeItem();
        if (it == null || it.titleId <= 0) {
            return;
        }
        boolean inWl = store.isInWatchlist(it.titleId);
        watchlistBtn.setImageResource(inWl ? R.drawable.ic_check : R.drawable.ic_add);
        watchlistBtn.setColorFilter(inWl ? GlassStyle.COLOR_ACCENT : Color.WHITE);

        boolean fav = store.isFavorite(it.titleId);
        favBtn.setImageResource(fav ? R.drawable.ic_heart_filled : R.drawable.ic_heart);
        favBtn.setColorFilter(fav ? GlassStyle.COLOR_ACCENT : Color.WHITE);

        boolean watched = store.isWatched(it.titleId, 0, 0);
        watchedBtn.setColorFilter(watched ? GlassStyle.COLOR_ACCENT : Color.WHITE);
    }

    @Override
    public void onLibraryChanged() {
        refreshActionButtons();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        if (transitionController != null) {
            transitionController.destroy();
        }
        DetailLoader.detach(episodeRequest);
        DetailLoader.detach(request);
        store.removeListener(this);
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        super.onDestroy();
    }
}
