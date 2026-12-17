package com.multimovies.app.model;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.Serializable;

/** Movie, series, or continue-watching item used across feeds, detail screens, and library sync. */
public class TitleItem implements Serializable, Cloneable {
    public long titleId;
    public String title;
    public String slug;
    public String url;
    public String type; // "movie" or "tv"
    public String year;
    public String rating;
    public String quality;
    public String poster;
    public String backdrop;
    public String overview;
    public String label;
    public String source; // "mm" or "movienation"
    public int season;
    public int episode;
    public String episodeTitle;
    public long updatedAt;
    public double timeSec;
    public double durationSec;
    public boolean progressKnown;

    public TitleItem() {
        this.title = "";
        this.slug = "";
        this.url = "";
        this.type = "movie";
        this.year = "";
        this.rating = "";
        this.quality = "";
        this.poster = "";
        this.backdrop = "";
        this.overview = "";
        this.label = "";
        this.source = "mm";
        this.episodeTitle = "";
    }

    public java.util.ArrayList<TitleItem> sourceOptions;

    TitleItem copyForCatalog() {
        try {
            return (TitleItem) super.clone();
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public String sourceName() {
        return isHdPlay4u() ? "HDPlay4u" : isMovieNation() ? "MovieNation" : "MultiMovies";
    }

    public String catalogSourceLabel() {
        return sourceOptions != null && sourceOptions.size() > 1
                ? "Best · " + sourceName() : sourceName();
    }

    public boolean isSeries() {
        return "tv".equalsIgnoreCase(type) || (url != null && url.contains("/series/"));
    }

    public String displaySubtitle() {
        StringBuilder sb = new StringBuilder();
        if (isSeries() && season > 0 && episode > 0) {
            sb.append("S").append(season).append(" · E").append(episode);
            if (episodeTitle != null && !episodeTitle.isEmpty()) {
                sb.append(" · ").append(episodeTitle);
            }
            return sb.toString();
        }
        if (year != null && !year.isEmpty()) {
            sb.append(year);
        }
        String kind = isSeries() ? "Series" : "Movie";
        if (sb.length() > 0) {
            sb.append(" · ");
        }
        sb.append(kind);
        return sb.toString();
    }

    public boolean isMovieNation() {
        return "movienation".equals(source);
    }

    public boolean isHdPlay4u() {
        return "hdplay4u".equals(source);
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("titleId", titleId);
            obj.put("title", title != null ? title : "");
            obj.put("url", url != null ? url : "");
            obj.put("source", source != null ? source : "mm");
            obj.put("type", isSeries() ? "tv" : "movie");
            obj.put("poster", poster != null ? poster : "");
            obj.put("backdrop", backdrop != null ? backdrop : "");
            if (year != null && !year.isEmpty()) {
                obj.put("year", year);
            }
            if (rating != null && !rating.isEmpty()) {
                obj.put("rating", rating);
            }
            if (quality != null && !quality.isEmpty()) {
                obj.put("quality", quality);
            }
            if (season > 0) {
                obj.put("season", season);
            }
            if (episode > 0) {
                obj.put("episode", episode);
            }
            if (episodeTitle != null && !episodeTitle.isEmpty()) {
                obj.put("episodeTitle", episodeTitle);
            }
            obj.put("updatedAt", updatedAt);
            obj.put("time", timeSec);
            obj.put("duration", durationSec);
            obj.put("progressKnown", progressKnown);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public static TitleItem fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        TitleItem item = new TitleItem();
        item.titleId = obj.optLong("titleId", obj.optLong("id", 0));
        item.title = obj.optString("title", obj.optString("name", ""));
        item.slug = obj.optString("slug", "");
        item.url = obj.optString("url", "");
        item.source = obj.optString("source", "mm");
        String rawType = obj.optString("type", "");
        if (rawType.isEmpty() && item.url.contains("/series/")) {
            rawType = "tv";
        }
        item.type = "tv".equalsIgnoreCase(rawType) || "series".equalsIgnoreCase(rawType) ? "tv" : "movie";
        item.year = obj.optString("year", "");
        if ("0".equals(item.year)) {
            item.year = "";
        }
        double r = obj.optDouble("rating", 0);
        if (r > 0) {
            item.rating = String.format(java.util.Locale.US, "%.1f", r);
        } else {
            String rs = obj.optString("rating", "");
            item.rating = "0".equals(rs) ? "" : rs;
        }
        item.quality = obj.optString("quality", "");
        item.overview = obj.optString("overview", "");
        item.label = obj.optString("label", "");
        item.poster = fixImageUrl(obj.optString("poster", obj.optString("poster_path", "")), "w500");
        item.backdrop = fixImageUrl(obj.optString("backdrop", obj.optString("backdrop_path", "")), "w780");
        item.season = obj.optInt("season", 0);
        item.episode = obj.optInt("episode", 0);
        item.episodeTitle = obj.optString("episodeTitle", "");
        item.updatedAt = obj.optLong("updatedAt", 0);
        item.timeSec = obj.optDouble("time", 0);
        item.durationSec = obj.optDouble("duration", 0);
        item.progressKnown = obj.optBoolean("progressKnown", false);
        if (item.url.isEmpty() && item.titleId > 0) {
            item.url = (item.isSeries() ? "/series/" : "/movie/")
                    + (!item.slug.isEmpty() ? item.slug : String.valueOf(item.titleId));
        }
        return item.title.isEmpty() && item.titleId <= 0 ? null : item;
    }

    public static String fixImageUrl(String raw, String tmdbSize) {
        if (raw == null || raw.isEmpty() || raw.contains("no-poster") || raw.contains("default-col")) {
            return "";
        }
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            return raw;
        }
        if (raw.startsWith("/t/p/")) {
            return "https://image.tmdb.org" + raw;
        }
        if (raw.startsWith("/") && (raw.endsWith(".jpg") || raw.endsWith(".png")) && !raw.startsWith("/assets")) {
            return "https://image.tmdb.org/t/p/" + tmdbSize + raw;
        }
        if (raw.startsWith("/")) {
            return "https://m1.multimovies.bar" + raw;
        }
        return "https://image.tmdb.org/t/p/" + tmdbSize + "/" + raw;
    }
}
