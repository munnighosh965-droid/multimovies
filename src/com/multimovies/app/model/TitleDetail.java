package com.multimovies.app.model;

import java.util.ArrayList;
import java.util.List;

/** Parsed detail view data for a movie or TV series episode. */
public class TitleDetail {
    public TitleItem item;
    public String genres;
    public String runtime;
    public String cert;
    public String overview;
    public String trailerUrl;
    public int currentSeason = 1;
    public int currentEpisode = 1;
    public final List<SeasonInfo> seasons = new ArrayList<SeasonInfo>();
    public final List<EpisodeItem> episodes = new ArrayList<EpisodeItem>();
    public final List<ServerSource> servers = new ArrayList<ServerSource>();
    public final List<CastMember> cast = new ArrayList<CastMember>();
    public final List<TitleItem> related = new ArrayList<TitleItem>();
}
