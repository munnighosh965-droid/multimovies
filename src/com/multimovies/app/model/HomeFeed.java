package com.multimovies.app.model;

import java.util.ArrayList;
import java.util.List;

/** Structured native home screen feed parsed from m1.multimovies.bar. */
public class HomeFeed {

    public static class NetworkBadge {
        public final String name;
        public final String path;
        public final int accentColor;

        public NetworkBadge(String name, String path, int accentColor) {
            this.name = name != null ? name : "";
            this.path = path != null ? path : "";
            this.accentColor = accentColor;
        }
    }

    public static class Shelf {
        public final String kicker;
        public final String title;
        public final String actionPath;
        public final List<TitleItem> items = new ArrayList<TitleItem>();

        public Shelf(String kicker, String title, String actionPath) {
            this.kicker = kicker != null ? kicker : "";
            this.title = title != null ? title : "";
            this.actionPath = actionPath;
        }
    }

    public static class EpisodeCard {
        public final String seriesTitle;
        public final String episodeTitle;
        public final String badge;
        public final String stillUrl;
        public final String url;

        public EpisodeCard(String seriesTitle, String episodeTitle, String badge, String stillUrl, String url) {
            this.seriesTitle = seriesTitle != null ? seriesTitle : "";
            this.episodeTitle = episodeTitle != null ? episodeTitle : "";
            this.badge = badge != null ? badge : "";
            this.stillUrl = stillUrl != null ? stillUrl : "";
            this.url = url != null ? url : "";
        }
    }

    public final List<TitleItem> heroSlides = new ArrayList<TitleItem>();
    public final List<NetworkBadge> networks = new ArrayList<NetworkBadge>();
    public final List<Shelf> shelves = new ArrayList<Shelf>();
    public final List<EpisodeCard> latestEpisodes = new ArrayList<EpisodeCard>();
    public final List<TitleItem> topMovies = new ArrayList<TitleItem>();
    public final List<TitleItem> topSeries = new ArrayList<TitleItem>();
}
