package com.multimovies.app.model;

import org.json.JSONException;
import org.json.JSONObject;

/** Signed-in MultiMovies account profile. */
public class UserAccount {
    public long id;
    public String username;
    public String displayName;
    public String syncCode;
    public String avatarColor;

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("username", username != null ? username : "");
            obj.put("display_name", displayName != null ? displayName : "");
            obj.put("sync_code", syncCode != null ? syncCode : "");
            obj.put("avatar_color", avatarColor != null ? avatarColor : "#E50922");
        } catch (JSONException ignored) {
        }
        return obj;
    }

    public static UserAccount fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        UserAccount u = new UserAccount();
        u.id = obj.optLong("id", 0);
        u.username = obj.optString("username", "");
        u.displayName = obj.optString("display_name", u.username);
        u.syncCode = obj.optString("sync_code", "");
        u.avatarColor = obj.optString("avatar_color", "#E50922");
        return u.username.isEmpty() && u.id <= 0 ? null : u;
    }
}
