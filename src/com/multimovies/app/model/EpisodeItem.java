package com.multimovies.app.model;

import java.io.Serializable;
import java.util.ArrayList;

/** Single TV episode entry inside a season grid. */
public class EpisodeItem implements Serializable {
    public int season;
    public int episode;
    public String name;
    public String overview;
    public String stillUrl;
    public String runtime;
    public String url;
    public final ArrayList<ServerSource> episodeServers = new ArrayList<ServerSource>();

    public EpisodeItem() {
        this.name = "";
        this.overview = "";
        this.stillUrl = "";
        this.runtime = "";
        this.url = "";
    }
}
