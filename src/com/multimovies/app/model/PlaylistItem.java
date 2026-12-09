package com.multimovies.app.model;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Custom user playlist synced from MultiMovies account. */
public class PlaylistItem {
    public long id;
    public String name;
    public String description;
    public int itemCount;
    public boolean isPublic;
    public final List<Long> titleIds = new ArrayList<Long>();

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("name", name != null ? name : "");
            obj.put("description", description != null ? description : "");
            obj.put("item_count", itemCount);
            obj.put("is_public", isPublic);
            JSONArray ids = new JSONArray();
            for (Long tid : titleIds) {
                ids.put(tid);
            }
            obj.put("titleIds", ids);
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public static PlaylistItem fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        PlaylistItem p = new PlaylistItem();
        p.id = obj.optLong("id", 0);
        p.name = obj.optString("name", "Playlist");
        p.description = obj.optString("description", "");
        p.itemCount = obj.optInt("item_count", 0);
        p.isPublic = obj.optBoolean("is_public", false);
        JSONArray ids = obj.optJSONArray("titleIds");
        if (ids != null) {
            for (int i = 0; i < ids.length(); i++) {
                long tid = ids.optLong(i, 0);
                if (tid > 0) {
                    p.titleIds.add(tid);
                }
            }
        }
        return p.id <= 0 ? null : p;
    }
}
