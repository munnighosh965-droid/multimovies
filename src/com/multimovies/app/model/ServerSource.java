package com.multimovies.app.model;

import org.json.JSONObject;

import java.io.Serializable;

/** Streaming server source extracted from watchConfig.initialServers. */
public class ServerSource implements Serializable {
    public String id;
    public String name;
    public String type; // "iframe", "hls", "mp4", etc.
    public String url;
    public String quality;
    public boolean isCustom;

    public ServerSource() {
        this.id = "";
        this.name = "";
        this.type = "iframe";
        this.url = "";
        this.quality = "HD";
    }

    public static ServerSource fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        ServerSource src = new ServerSource();
        src.id = obj.optString("id", "");
        src.name = obj.optString("name", "Server");
        src.type = obj.optString("type", "iframe");
        src.url = obj.optString("url", "");
        src.quality = obj.optString("quality", "HD");
        src.isCustom = obj.optBoolean("is_custom", false);
        return src.url.isEmpty() ? null : src;
    }
}
