package com.multimovies.app.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.multimovies.app.R;
import com.multimovies.app.data.LibraryStore;
import com.multimovies.app.model.HomeFeed;
import com.multimovies.app.model.TitleItem;
import com.multimovies.app.net.ImageLoader;

/** Reusable native Liquid Glass poster, continue-watching, and episode cards. */
public final class CardViews {

    private CardViews() {
    }

    public static void openDetail(Context ctx, TitleItem item) {
        openDetail(ctx,item,false);
    }
    static void openDetail(Context ctx,TitleItem item,boolean play) {
        launchDetail(ctx,item,play,null,false,0);
    }

    static void openArtwork(ImageView art, TitleItem item, boolean wide) {
        openArtwork(art,item,wide,wide ? 0 : 14);
    }

    static void openArtwork(ImageView art, TitleItem item, boolean wide, int cornerDp) {
        launchDetail(art.getContext(),item,false,art,wide,cornerDp);
    }

    private static void launchDetail(Context ctx, TitleItem item, boolean play, ImageView art, boolean wide, int cornerDp) {
        if (item == null || item.url == null || item.url.isEmpty()) {
            return;
        }
        com.multimovies.app.data.DetailLoader.begin(LibraryStore.get(ctx),item);
        Intent intent = new Intent(ctx, DetailActivity.class);
        intent.putExtra(DetailActivity.EXTRA_URL, item.url);
        intent.putExtra(DetailActivity.EXTRA_SOURCE, item.source != null ? item.source : "mm");
        intent.putExtra(DetailActivity.EXTRA_ITEM, item);
        intent.putExtra("quickPlay",play);
        if (ctx instanceof android.app.Activity && SpatialMotion.enabled(ctx)) {
            android.app.Activity from = (android.app.Activity) ctx;
            long transitionId = DetailTransition.capture(art, wide, cornerDp);
            if (transitionId > 0L) {
                intent.putExtra(DetailActivity.EXTRA_TRANSITION_ID, transitionId);
            }
            from.startActivity(intent);
            from.overridePendingTransition(0, 0);
            return;
        }
        ctx.startActivity(intent);
        if (ctx instanceof android.app.Activity) ((android.app.Activity)ctx).overridePendingTransition(0,0);
    }

    public static void openUrl(Context ctx, String url, String title, String poster) {
        TitleItem item = new TitleItem();
        item.url = url;
        item.title = title != null ? title : "";
        item.poster = poster != null ? poster : "";
        item.type = url != null && url.contains("/series/") ? "tv" : "movie";
        openDetail(ctx, item);
    }

    public static LinearLayout createPosterCard(final Context ctx, final TitleItem item,
                                                int widthPx, int heightPx,
                                                final LibraryStore store) {
        return createPosterCard(ctx, item, widthPx, heightPx, store, false);
    }

    public static LinearLayout createPosterCard(final Context ctx, final TitleItem item,
                                                int widthPx, int heightPx,
                                                final LibraryStore store,
                                                boolean showSourceBadge) {
        return createPosterCard(ctx, item, widthPx, heightPx, store, showSourceBadge, widthPx);
    }

    static LinearLayout createPosterCard(final Context ctx, final TitleItem item, int widthPx, int heightPx,
                                         final LibraryStore store, boolean showSourceBadge, int imageWidth) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                widthPx, ViewGroup.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(cardLp);

        FrameLayout artBox = new FrameLayout(ctx);
        artBox.setBackgroundColor(GlassStyle.COLOR_CARD);
        GlassStyle.clipRounded(artBox, 14);

        ImageView poster = new ImageView(ctx);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GlassStyle.clipRounded(poster, 14);
        artBox.addView(poster, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.get(ctx).loadPoster(
                (item.poster != null && !item.poster.isEmpty()) ? item.poster : item.backdrop, poster, widthPx);

        View fade = new View(ctx);
        fade.setBackground(GlassStyle.cardBottomFade(GlassStyle.dp(ctx, 14)));
        artBox.addView(fade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 56), Gravity.BOTTOM));

        if (showSourceBadge || item.sourceOptions != null) {
            TextView srcBadge = new TextView(ctx);
            boolean isMn = item.isMovieNation();
            boolean isHdp = item.isHdPlay4u();
            srcBadge.setText(item.catalogSourceLabel());
            srcBadge.setTextColor(Color.WHITE);
            srcBadge.setTextSize(9.5f);
            srcBadge.setTypeface(Typeface.DEFAULT_BOLD);
            srcBadge.setPadding(GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 3),
                    GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 3));
            srcBadge.setBackground(GlassStyle.glassPanel(ctx, 9,
                    isMn ? 0xCC2C1119 : (isHdp ? 0xCC1E1438 : 0xCC0E1C2F),
                    isMn ? 0x77FB7185 : (isHdp ? 0x77A78BFA : 0x7738BDF8)));
            FrameLayout.LayoutParams sbLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            sbLp.setMargins(GlassStyle.dp(ctx, 7), 0, 0, GlassStyle.dp(ctx, 7));
            artBox.addView(srcBadge, sbLp);
        }

        if (item.rating != null && !item.rating.isEmpty()) {
            TextView rating = new TextView(ctx);
            rating.setText("★ " + item.rating);
            rating.setTextColor(GlassStyle.COLOR_GOLD);
            rating.setTextSize(10.5f);
            rating.setTypeface(Typeface.DEFAULT_BOLD);
            rating.setPadding(GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 3),
                    GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 3));
            rating.setBackground(GlassStyle.glassPanel(ctx, 10, 0xAA0C1018, 0x33FFFFFF));
            FrameLayout.LayoutParams rLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            rLp.setMargins(GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 7), 0, 0);
            artBox.addView(rating, rLp);
        }

        if (item.titleId > 0) {
            final ImageView saveBtn = new ImageView(ctx);
            final boolean saved = store.isInWatchlist(item.titleId);
            saveBtn.setImageResource(saved ? R.drawable.ic_check : R.drawable.ic_add);
            saveBtn.setColorFilter(saved ? GlassStyle.COLOR_ACCENT : Color.WHITE);
            int pad = GlassStyle.dp(ctx, 6);
            saveBtn.setPadding(pad, pad, pad, pad);
            saveBtn.setBackground(GlassStyle.glassCircle(ctx, 0xAA0E131D, 0x44FFFFFF));
            FrameLayout.LayoutParams sLp = new FrameLayout.LayoutParams(
                    GlassStyle.dp(ctx, 28), GlassStyle.dp(ctx, 28),
                    Gravity.TOP | Gravity.END);
            sLp.setMargins(0, GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 7), 0);
            saveBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean nowSaved = store.toggleWatchlist(item);
                    if(nowSaved) SpatialMotion.save(v,item);
                    saveBtn.setImageResource(nowSaved ? R.drawable.ic_check : R.drawable.ic_add);
                    saveBtn.setColorFilter(nowSaved ? GlassStyle.COLOR_ACCENT : Color.WHITE);
                }
            });
            artBox.addView(saveBtn, sLp);
        }

        card.addView(artBox, new LinearLayout.LayoutParams(widthPx, heightPx));

        TextView title = new TextView(ctx);
        title.setText(item.title);
        title.setTextColor(GlassStyle.COLOR_TEXT_PRIMARY);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = GlassStyle.dp(ctx, 7);
        card.addView(title, tLp);

        TextView sub = new TextView(ctx);
        sub.setText(item.displaySubtitle());
        sub.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        sub.setTextSize(11);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = GlassStyle.dp(ctx, 2);
        card.addView(sub, subLp);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openArtwork(poster, item, false, 14);
            }
        });
        return card;
    }

    public static LinearLayout createContinueCard(final Context ctx, final TitleItem item,
                                                  int widthPx, int heightPx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutParams(new LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout box = new FrameLayout(ctx);
        box.setBackgroundColor(GlassStyle.COLOR_CARD);
        GlassStyle.clipRounded(box, 14);

        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.get(ctx).load(
                (item.backdrop != null && !item.backdrop.isEmpty()) ? item.backdrop : item.poster, img, widthPx);

        View fade = new View(ctx);
        fade.setBackground(GlassStyle.cardBottomFade(GlassStyle.dp(ctx, 14)));
        box.addView(fade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 48), Gravity.BOTTOM));

        ImageView playBadge = new ImageView(ctx);
        playBadge.setImageResource(R.drawable.ic_play);
        int pPad = GlassStyle.dp(ctx, 8);
        playBadge.setPadding(pPad, pPad, pPad, pPad);
        playBadge.setBackground(GlassStyle.glassCircle(ctx, 0xCC111622, 0x55FFFFFF));
        box.addView(playBadge, new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 36), GlassStyle.dp(ctx, 36), Gravity.CENTER));

        ImageView menuDots = new ImageView(ctx);
        menuDots.setImageResource(R.drawable.ic_more_vert);
        int mPad = GlassStyle.dp(ctx, 6);
        menuDots.setPadding(mPad, mPad, mPad, mPad);
        menuDots.setBackground(GlassStyle.glassCircle(ctx, 0xAA0E131D, 0x44FFFFFF));
        FrameLayout.LayoutParams mdLp = new FrameLayout.LayoutParams(
                GlassStyle.dp(ctx, 28), GlassStyle.dp(ctx, 28), Gravity.TOP | Gravity.END);
        mdLp.setMargins(0, GlassStyle.dp(ctx, 7), GlassStyle.dp(ctx, 7), 0);
        menuDots.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showContinueCardMenu(ctx, item, v);
            }
        });
        box.addView(menuDots, mdLp);

        if (item.progressKnown && item.durationSec > 0) {
            FrameLayout track = new FrameLayout(ctx);
            track.setBackgroundColor(0x55FFFFFF);
            View fill = new View(ctx);
            GradientDrawable fg = new GradientDrawable();
            fg.setColor(GlassStyle.COLOR_ACCENT);
            fill.setBackground(fg);
            double pct = Math.min(1.0, Math.max(0.03, item.timeSec / item.durationSec));
            track.addView(fill, new FrameLayout.LayoutParams(
                    Math.max(GlassStyle.dp(ctx, 8), (int) (widthPx * pct)),
                    ViewGroup.LayoutParams.MATCH_PARENT));
            box.addView(track, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, GlassStyle.dp(ctx, 3), Gravity.BOTTOM));
        }

        card.addView(box, new LinearLayout.LayoutParams(widthPx, heightPx));

        TextView title = new TextView(ctx);
        title.setText(item.title);
        title.setTextColor(GlassStyle.COLOR_TEXT_PRIMARY);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = GlassStyle.dp(ctx, 6);
        card.addView(title, tLp);

        TextView sub = new TextView(ctx);
        sub.setText(item.displaySubtitle());
        sub.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        sub.setTextSize(11);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(sub);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openArtwork(img, item, true, 14);
            }
        });
        return card;
    }

    public static LinearLayout createEpisodeCard(final Context ctx, final HomeFeed.EpisodeCard ep,
                                                 int widthPx, int heightPx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutParams(new LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout box = new FrameLayout(ctx);
        box.setBackgroundColor(GlassStyle.COLOR_CARD);
        GlassStyle.clipRounded(box, 14);

        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageLoader.get(ctx).load(ep.stillUrl, img, widthPx);

        if (ep.badge != null && !ep.badge.isEmpty()) {
            TextView pill = new TextView(ctx);
            pill.setText(ep.badge);
            pill.setTextColor(Color.WHITE);
            pill.setTextSize(10.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setPadding(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 3),
                    GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 3));
            pill.setBackground(GlassStyle.glassPanel(ctx, 10, 0xB80E121B, 0x38FFFFFF));
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            bLp.setMargins(GlassStyle.dp(ctx, 8), GlassStyle.dp(ctx, 8), 0, 0);
            box.addView(pill, bLp);
        }

        card.addView(box, new LinearLayout.LayoutParams(widthPx, heightPx));

        TextView title = new TextView(ctx);
        title.setText(ep.seriesTitle);
        title.setTextColor(GlassStyle.COLOR_TEXT_PRIMARY);
        title.setTextSize(13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = GlassStyle.dp(ctx, 6);
        card.addView(title, tLp);

        TextView sub = new TextView(ctx);
        sub.setText(ep.episodeTitle);
        sub.setTextColor(GlassStyle.COLOR_TEXT_MUTED);
        sub.setTextSize(11);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(sub);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openUrl(ctx, ep.url, ep.seriesTitle, ep.stillUrl);
            }
        });
        return card;
    }

    static void showContinueCardMenu(final Context ctx, final TitleItem item, final View anchor) {
        final LibraryStore store = LibraryStore.get(ctx);
        android.app.AlertDialog.Builder builder =
                new android.app.AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        CharSequence[] opts;
        int watched = store.isWatched(item.titleId, item.season, item.episode) ? 1 : 0;
        opts = new CharSequence[]{
                watched == 0 ? "Mark as watched" : "Mark as unwatched",
                "Remove from Continue Watching"
        };
        builder.setTitle(item.title);
        builder.setItems(opts, new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface dialog, int which) {
                if (which == 0) {
                    store.toggleWatched(item.titleId, item.season, item.episode);
                } else if (which == 1) {
                    store.removeHistoryItem(item.titleId);
                    if (ctx instanceof android.app.Activity) {
                        android.widget.Toast.makeText(ctx,
                                "Removed from Continue Watching", android.widget.Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });

        // Add "Clear All" option as an extra button when there are multiple items
        if (store.getHistory().size() > 1) {
            builder.setPositiveButton("Clear All", new android.content.DialogInterface.OnClickListener() {
                @Override
                public void onClick(android.content.DialogInterface dialog, int which) {
                    store.clearHistory();
                    if (ctx instanceof android.app.Activity) {
                        android.widget.Toast.makeText(ctx,
                                "Continue Watching cleared", android.widget.Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        builder.show();
    }
}
