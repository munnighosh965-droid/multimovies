package com.multimovies.app.model;

import java.io.Serializable;

/** Season selector entry for TV series detail pages. */
public class SeasonInfo implements Serializable {
    public int seasonNumber;
    public String label;

    public SeasonInfo(int seasonNumber, String label) {
        this.seasonNumber = seasonNumber;
        this.label = label != null ? label : "";
    }
}
