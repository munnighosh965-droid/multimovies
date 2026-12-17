package com.multimovies.app.model;

import java.util.ArrayList;
import java.util.List;

/** Parsed detail view data for a movie or TV series episode. */
public class TitleDetail {
    public TitleItem item;
    public String genres = "";
    public String runtime = "";
    public String cert = "";
    public String overview = "";
    public String trailerUrl = "";
    public int currentSeason = 1;
    public int currentEpisode = 1;
    public final List<SeasonInfo> seasons = new ArrayList<SeasonInfo>();
    public final List<EpisodeItem> episodes = new ArrayList<EpisodeItem>();
    public final List<ServerSource> servers = new ArrayList<ServerSource>();
    public final List<CastMember> cast = new ArrayList<CastMember>();
    public final List<TitleItem> related = new ArrayList<TitleItem>();

    /** Playback changes item progress and route, so each screen owns its copy. */
    public TitleDetail snapshot() {
        TitleDetail d = new TitleDetail();
        d.item = item == null ? null : item.copyForCatalog();
        d.genres = genres != null ? genres : "";
        d.runtime = runtime != null ? runtime : "";
        d.cert = cert != null ? cert : "";
        d.overview = overview != null ? overview : "";
        d.trailerUrl = trailerUrl != null ? trailerUrl : "";
        d.currentSeason = currentSeason;
        d.currentEpisode = currentEpisode;
        d.seasons.addAll(seasons);
        d.episodes.addAll(episodes);
        d.servers.addAll(servers);
        d.cast.addAll(cast);
        d.related.addAll(related);
        return d;
    }
}
