package com.multimovies.app.player;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.multimovies.app.R;
import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.EpisodeItem;
import com.multimovies.app.model.ServerSource;
import com.multimovies.app.model.TitleDetail;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.HttpClient;
import com.multimovies.app.ui.GlassStyle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fullscreen ad-blocked player container with auto-hiding Liquid Glass server/episode bar,
 * top-edge swipe reveal, and HTML5 fullscreen custom-view support.
 */
public class PlayerActivity extends Activity {

    // Let the provider initialize HLS first. Retry a stalled play gesture on the video itself.
    private static final String HDPLAY_PLAY_FALLBACK =
            "(function(){if(window.__mmPlayFallback)return;window.__mmPlayFallback=true;"
            + "document.addEventListener('click',function(e){"
            + "if(!e.target.closest||!e.target.closest('#bigPlay,#btnPlay'))return;"
            + "var v=document.querySelector('video#video');if(!v||!v.paused)return;"
            + "setTimeout(function(){if(v.isConnected&&v.paused&&!v.ended){"
            + "var p=v.play();if(p)p.catch(function(){});}},0);},true);})();";

    public static final String EXTRA_ITEM = "item";
    public static final String EXTRA_SERVERS = "servers";
    public static final String EXTRA_SERVER_INDEX = "server_index";
    public static final String EXTRA_EPISODES = "episodes";
    public static final String EXTRA_EPISODE_INDEX = "episode_index";

    public static final String EXTRA_SOURCE_OPTIONS = "source_options";
    private ArrayList<TitleItem> sourceOptions;
    private TextView sourceButton;
    private int playbackRequest;
    private TitleItem item;
    private ArrayList<ServerSource> servers = new ArrayList<ServerSource>();
    private ArrayList<EpisodeItem> episodes = new ArrayList<EpisodeItem>();
    private int currentServerIndex = 0;
    private int currentEpisodeIndex = -1;

    private LibraryStore store;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private WebView embedWebView;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    private LinearLayout topBar;
    private ProgressBar loadingSpinner;
    private TextView titleView;
    private TextView serverButton;
    private View prevEpBtn;
    private View nextEpBtn;

    private boolean isHudVisible = true;
    private float edgeDownY = -1f;

    private final Runnable hideHudTask = new Runnable() {
        @Override
        public void run() {
            setHudVisible(false);
        }
    };

    @Override
    @SuppressWarnings("unchecked")
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        applyImmersive();

        store = LibraryStore.get(this);
        Intent i = getIntent();
        item = (TitleItem) i.getSerializableExtra(EXTRA_ITEM);
        ArrayList<ServerSource> srvExtra = (ArrayList<ServerSource>) i.getSerializableExtra(EXTRA_SERVERS);
        if (srvExtra != null) {
            servers = srvExtra;
        }
        currentServerIndex = Math.max(0, i.getIntExtra(EXTRA_SERVER_INDEX, 0));
        ArrayList<EpisodeItem> epExtra = (ArrayList<EpisodeItem>) i.getSerializableExtra(EXTRA_EPISODES);
        if (epExtra != null) {
            episodes = epExtra;
        }
        currentEpisodeIndex = i.getIntExtra(EXTRA_EPISODE_INDEX, -1);

        if (item == null) {
            finish();
            return;
        }

        sourceOptions = (ArrayList<TitleItem>) i.getSerializableExtra(EXTRA_SOURCE_OPTIONS);
        if (sourceOptions == null || sourceOptions.isEmpty()) {
            sourceOptions = new ArrayList<>();
            sourceOptions.add(item);
        }
        buildUi();
        startCurrentServer();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersive();
        }
    }

    @SuppressWarnings("deprecation")
    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        loadingSpinner = new ProgressBar(this);
        root.addView(loadingSpinner, new FrameLayout.LayoutParams(
                GlassStyle.dp(this, 42), GlassStyle.dp(this, 42), Gravity.CENTER));

        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(GlassStyle.dp(this, 14), GlassStyle.dp(this, 10),
                GlassStyle.dp(this, 14), GlassStyle.dp(this, 10));
        topBar.setBackground(GlassStyle.glassPanel(this, 18, 0xCC10141D, 0x3AFFFFFF));

        ImageView backBtn = makeIconButton(R.drawable.ic_back, 36);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topBar.addView(backBtn);

        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(15);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setMaxLines(1);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = GlassStyle.dp(this, 12);
        titleLp.rightMargin = GlassStyle.dp(this, 10);
        topBar.addView(titleView, titleLp);

        prevEpBtn = makeIconButton(R.drawable.ic_skip_prev, 34);
        prevEpBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchEpisode(-1);
            }
        });
        topBar.addView(prevEpBtn);

        nextEpBtn = makeIconButton(R.drawable.ic_skip_next, 34);
        LinearLayout.LayoutParams neLp = new LinearLayout.LayoutParams(
                GlassStyle.dp(this, 34), GlassStyle.dp(this, 34));
        neLp.leftMargin = GlassStyle.dp(this, 8);
        nextEpBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchEpisode(1);
            }
        });
        topBar.addView(nextEpBtn, neLp);

        serverButton = new TextView(this);
        serverButton.setText("Server");
        serverButton.setTextColor(Color.WHITE);
        serverButton.setTextSize(12);
        serverButton.setTypeface(Typeface.DEFAULT_BOLD);
        serverButton.setPadding(GlassStyle.dp(this, 12), GlassStyle.dp(this, 7),
                GlassStyle.dp(this, 12), GlassStyle.dp(this, 7));
        serverButton.setBackground(GlassStyle.glassPanel(this, 14, 0x26FFFFFF, 0x44FFFFFF));
        LinearLayout.LayoutParams srvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srvLp.leftMargin = GlassStyle.dp(this, 8);
        serverButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showServerPicker();
            }
        });
        sourceButton = new TextView(this);
        sourceButton.setTextColor(Color.WHITE);
        sourceButton.setTextSize(12);
        sourceButton.setTypeface(Typeface.DEFAULT_BOLD);
        sourceButton.setPadding(serverButton.getPaddingLeft(), serverButton.getPaddingTop(),
                serverButton.getPaddingRight(), serverButton.getPaddingBottom());
        sourceButton.setBackground(GlassStyle.glassPanel(this, 14, 0x26FFFFFF, 0x44FFFFFF));
        sourceButton.setOnClickListener(v -> showSourcePicker());
        topBar.addView(sourceButton, new LinearLayout.LayoutParams(srvLp));
        serverButton.setSingleLine();
        serverButton.setEllipsize(TextUtils.TruncateAt.END);
        serverButton.setMaxWidth(GlassStyle.dp(this, 124));
        topBar.addView(serverButton, srvLp);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        topLp.setMargins(GlassStyle.dp(this, 16), GlassStyle.dp(this, 12),
                GlassStyle.dp(this, 16), 0);
        root.addView(topBar, topLp);

        setContentView(root);
        refreshHeaderLabels();
    }

    private ImageView makeIconButton(int drawableRes, int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(drawableRes);
        int pad = GlassStyle.dp(this, sizeDp / 4);
        iv.setPadding(pad, pad, pad, pad);
        iv.setBackground(GlassStyle.glassCircle(this, 0x30FFFFFF, 0x40FFFFFF));
        iv.setLayoutParams(new LinearLayout.LayoutParams(
                GlassStyle.dp(this, sizeDp), GlassStyle.dp(this, sizeDp)));
        return iv;
    }

    private void refreshHeaderLabels() {
        sourceButton.setText(item.sourceName() + " ▾");
        sourceButton.setContentDescription("Select source, currently " + item.sourceName());
        StringBuilder sb = new StringBuilder(item.title != null ? item.title : "Playing");
        if (item.isSeries() && item.season > 0 && item.episode > 0) {
            sb.append(" · S").append(item.season).append(" E").append(item.episode);
            if (item.episodeTitle != null && !item.episodeTitle.isEmpty()) {
                sb.append(" · ").append(item.episodeTitle);
            }
        }
        titleView.setText(sb.toString());

        if (currentServerIndex >= 0 && currentServerIndex < servers.size()) {
            ServerSource srv = servers.get(currentServerIndex);
            serverButton.setText("#" + (currentServerIndex + 1) + " " + srv.name);
        }

        boolean hasPrev = episodes != null && currentEpisodeIndex > 0;
        boolean hasNext = episodes != null && currentEpisodeIndex >= 0 && currentEpisodeIndex < episodes.size() - 1;
        prevEpBtn.setVisibility(hasPrev ? View.VISIBLE : View.GONE);
        nextEpBtn.setVisibility(hasNext ? View.VISIBLE : View.GONE);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void startCurrentServer() {
        refreshHeaderLabels();
        if (servers.isEmpty()) {
            loadingSpinner.setVisibility(View.GONE);
            Toast.makeText(this, "No streaming servers available", Toast.LENGTH_LONG).show();
            return;
        }
        if (currentServerIndex < 0 || currentServerIndex >= servers.size()) {
            currentServerIndex = 0;
        }
        ServerSource server = servers.get(currentServerIndex);
        store.savePreferredServer(server);

        tearDownWebView();
        loadingSpinner.setVisibility(View.VISIBLE);

        embedWebView = new WebView(this);
        embedWebView.setBackgroundColor(Color.BLACK);
        WebSettings s = embedWebView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Keep multiple windows enabled so target="_blank" / window.open() always route to onCreateWindow and get killed.
        s.setSupportMultipleWindows(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        final boolean hdPlay = item != null && item.isHdPlay4u();
        if (!hdPlay) s.setUserAgentString(HttpClient.USER_AGENT);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(embedWebView, true);

        embedWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message msg) {
                return false;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                view.setBackgroundColor(Color.BLACK);
                setHudVisible(false);
                if (embedWebView != null) {
                    embedWebView.setVisibility(View.GONE);
                }
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                applyImmersive();
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreen();
            }
        });

        final String ref;
        if (item != null && item.isMovieNation()) {
            ref = store.getMovieNationBaseUrl() + "/";
        } else if (item != null && item.isHdPlay4u()) {
            ref = store.getHdPlay4uBaseUrl() + "/";
        } else {
            ref = HttpClient.BASE_URL + "/";
        }
        Uri serverUri = server.url != null ? Uri.parse(server.url) : null;
        final String serverHost = serverUri != null && serverUri.getHost() != null
                ? serverUri.getHost().toLowerCase(Locale.US) : "";

        embedWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                view.evaluateJavascript(AdBlocker.EMBED_CLEAN_JS, null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (AdBlocker.isBlocked(uri)) {
                    return true;
                }
                String scheme = uri != null && uri.getScheme() != null
                        ? uri.getScheme().toLowerCase(Locale.US) : "";
                if (!"http".equals(scheme) && !"https".equals(scheme)) {
                    return true;
                }
                // Block top-level popup/hijack redirects away from the active player host across ALL sources.
                if (request.isForMainFrame() && !isAllowedPlayerNav(uri, serverHost)) {
                    return true;
                }
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (AdBlocker.isBlocked(uri)) {
                    return AdBlocker.emptyResponse();
                }
                // Keep the provider player document and its media session in Chromium.
                if (!(hdPlay && request.isForMainFrame())
                        && "GET".equalsIgnoreCase(request.getMethod())
                        && AdBlocker.shouldInterceptDocument(uri, request.getRequestHeaders(), request.isForMainFrame())) {
                    WebResourceResponse sanitized = AdBlocker.interceptAndSanitizeHtml(
                            uri.toString(), request.getRequestHeaders(), ref);
                    if (sanitized != null) {
                        return sanitized;
                    }
                }
                return null;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                loadingSpinner.setVisibility(View.GONE);
                view.evaluateJavascript(AdBlocker.EMBED_CLEAN_JS, null);
                if (hdPlay && url != null && serverHost.equalsIgnoreCase(Uri.parse(url).getHost())) {
                    view.evaluateJavascript(HDPLAY_PLAY_FALLBACK, null);
                }
            }
        });

        root.addView(embedWebView, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Referer", ref);
        embedWebView.loadUrl(server.url, headers);

        item.progressKnown = false;
        store.rememberHistory(item, false);
        setHudVisible(true);
    }

    private static boolean isAllowedPlayerNav(Uri uri, String serverHost) {
        if (uri == null || uri.getHost() == null) {
            return false;
        }
        if (AdBlocker.isBlocked(uri)) {
            return false;
        }
        String h = uri.getHost().toLowerCase(Locale.US);
        if (!serverHost.isEmpty()) {
            if (h.equals(serverHost) || h.endsWith("." + serverHost)) {
                return true;
            }
            String rootServer = rootDomain(serverHost);
            if (!rootServer.isEmpty() && rootDomain(h).equals(rootServer)) {
                return true;
            }
        }
        return h.contains("bollydrive.")
                || h.contains("movienation.")
                || h.contains("salov447hev.")
                || h.contains("cloudflarestorage.com")
                || h.contains("multimovies.")
                || h.contains("modiplay.xyz")
                || h.contains("theneozen.com")
                || h.contains("hdplay4u.tv")
                || h.contains("vidrift.net")
                || h.contains("moviesnexus.fun")
                || h.contains("vidout.pages.dev")
                || h.contains("vidbolt.xyz")
                || h.contains("vsembed.")
                || h.contains("vidara.to")
                || h.contains("filesunny-play.com")
                || h.contains("todayfiles-play.com")
                || h.contains("bysetayico.com")
                || h.contains("minochinos.com");
    }

    private static String rootDomain(String host) {
        if (host == null || host.isEmpty()) {
            return "";
        }
        String[] parts = host.split("\\.");
        if (parts.length < 2) {
            return host;
        }
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    private void showSourcePicker() {
        String[] names = new String[sourceOptions.size()];
        int selected = -1;
        for (int i = 0; i < names.length; i++) {
            TitleItem option = sourceOptions.get(i);
            names[i] = option.sourceName() + (option.quality.isEmpty() ? "" : " · " + option.quality);
            if (option.source.equals(item.source)) selected = i;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Playback source")
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    dialog.dismiss();
                    TitleItem option = sourceOptions.get(which);
                    if (!option.source.equals(item.source)) switchSource(option);

                }).show();
    }

    private TitleDetail resolve(TitleItem option, String url, int season) throws Exception {
        if (option.isMovieNation()) return store.getMovieNationApi().fetchDetail(url);
        if (option.isHdPlay4u()) return store.getHdPlay4uApi().fetchDetail(url, season);
        return store.getApi().fetchDetail(url, season);
    }

    private void switchSource(TitleItem option) {
        final int request = ++playbackRequest;
        final int season = item.season;
        final int episode = item.episode;
        Toast.makeText(this, "Loading " + option.sourceName(), Toast.LENGTH_SHORT).show();
        bgExecutor.execute(() -> {
            try {
                TitleDetail detail = resolve(option, option.url, season);
                ArrayList<ServerSource> streams = new ArrayList<>(detail.servers);
                int match = -1;
                if (episode > 0 && season > 0) {
                    for (int i = 0; i < detail.episodes.size(); i++) {
                        EpisodeItem ep = detail.episodes.get(i);
                        if (ep.season != season || ep.episode != episode) continue;
                        match = i;
                        if (!ep.episodeServers.isEmpty()) streams = new ArrayList<>(ep.episodeServers);
                        else if (streams.isEmpty() || detail.currentSeason != season || detail.currentEpisode != episode)
                            streams = new ArrayList<>(resolve(option, ep.url, season).servers);
                        break;
                    }
                    if (match < 0) throw new IllegalStateException();
                }
                if (streams.isEmpty() || detail.item == null) throw new IllegalStateException();
                final int index = match;
                final ArrayList<ServerSource> available = streams;
                handler.post(() -> {
                    if (request != playbackRequest || isDestroyed()) return;
                    item = detail.item;
                    item.source = option.source;
                    episodes = new ArrayList<>(detail.episodes);
                    currentEpisodeIndex = index;
                    if (index >= 0) {
                        EpisodeItem ep = episodes.get(index);
                        item.season = ep.season;
                        item.episode = ep.episode;
                        item.episodeTitle = ep.name;
                        item.url = ep.url;
                    }
                    servers = available;
                    currentServerIndex = Math.max(0, servers.indexOf(store.pickPreferredServer(servers)));
                    refreshHeaderLabels();
                    startCurrentServer();
                });
            } catch (Exception unavailable) {
                handler.post(() -> {
                    if (request == playbackRequest && !isDestroyed())
                        Toast.makeText(this, option.sourceName() + " is unavailable for this title or episode",
                                Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showServerPicker() {
        if (servers.isEmpty()) {
            return;
        }
        String[] labels = new String[servers.size()];
        for (int i = 0; i < servers.size(); i++) {
            ServerSource s = servers.get(i);
            labels[i] = "#" + (i + 1) + "  " + s.name + "  (" + s.quality + ")";
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Select Server")
                .setSingleChoiceItems(labels, currentServerIndex, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        if (which != currentServerIndex) {
                            playbackRequest++;
                            currentServerIndex = which;
                            startCurrentServer();
                        }
                    }
                })
                .show();
    }

    private void switchEpisode(int delta) {
        if (episodes == null || currentEpisodeIndex < 0) {
            return;
        }
        int nextIdx = currentEpisodeIndex + delta;
        if (nextIdx < 0 || nextIdx >= episodes.size()) {
            return;
        }
        final int request = ++playbackRequest;
        final EpisodeItem ep = episodes.get(nextIdx);
        currentEpisodeIndex = nextIdx;
        item.season = ep.season;
        item.episode = ep.episode;
        item.episodeTitle = ep.name;
        item.url = ep.url;
        item.timeSec = 0;
        item.progressKnown = false;

        if (!ep.episodeServers.isEmpty()) {
            servers = new ArrayList<ServerSource>(ep.episodeServers);
            ServerSource pref = store.pickPreferredServer(servers);
            currentServerIndex = Math.max(0, servers.indexOf(pref));
            startCurrentServer();
            return;
        }

        tearDownWebView();
        loadingSpinner.setVisibility(View.VISIBLE);
        refreshHeaderLabels();

        bgExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final TitleDetail detail;
                    if (item != null && item.isMovieNation()) {
                        detail = store.getMovieNationApi().fetchDetail(ep.url);
                    } else if (item != null && item.isHdPlay4u()) {
                        detail = store.getHdPlay4uApi().fetchDetail(ep.url, ep.season);
                    } else {
                        detail = store.getApi().fetchDetail(ep.url, 0);
                    }
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (request != playbackRequest || isDestroyed()) return;
                            if (detail != null && !detail.servers.isEmpty()) {
                                servers = new ArrayList<ServerSource>(detail.servers);
                                ServerSource pref = store.pickPreferredServer(servers);
                                currentServerIndex = Math.max(0, servers.indexOf(pref));
                            }
                            startCurrentServer();
                        }
                    });
                } catch (Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (request != playbackRequest || isDestroyed()) return;
                            loadingSpinner.setVisibility(View.GONE);
                            Toast.makeText(PlayerActivity.this,
                                    "Could not load episode servers", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        });
    }

    private void setHudVisible(boolean visible) {
        isHudVisible = visible;
        if (visible) topBar.bringToFront();
        topBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(hideHudTask);
        if (visible) {
            handler.postDelayed(hideHudTask, 2200L);
        }
    }

    private void exitCustomFullscreen() {
        if (customView == null) {
            return;
        }
        root.removeView(customView);
        customView = null;
        if (embedWebView != null) {
            embedWebView.setVisibility(View.VISIBLE);
        }
        applyImmersive();
        WebChromeClient.CustomViewCallback cb = customViewCallback;
        customViewCallback = null;
        if (cb != null) {
            cb.onCustomViewHidden();
        }
    }

    private void tearDownWebView() {
        exitCustomFullscreen();
        if (embedWebView != null) {
            ViewGroup p = (ViewGroup) embedWebView.getParent();
            if (p != null) {
                p.removeView(embedWebView);
            }
            embedWebView.stopLoading();
            embedWebView.destroy();
            embedWebView = null;
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!isHudVisible) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    edgeDownY = ev.getY() <= GlassStyle.dp(this, 36) ? ev.getY() : -1f;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (edgeDownY >= 0f && (ev.getY() - edgeDownY) > GlassStyle.dp(this, 24)) {
                        edgeDownY = -1f;
                        setHudVisible(true);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    edgeDownY = -1f;
                    break;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            exitCustomFullscreen();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        if (embedWebView != null) {
            embedWebView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (embedWebView != null) {
            embedWebView.onResume();
        }
    }

    @Override
    protected void onDestroy() {
        playbackRequest++;
        handler.removeCallbacksAndMessages(null);
        tearDownWebView();
        bgExecutor.shutdownNow();
        super.onDestroy();
    }
}
