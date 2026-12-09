package com.multimovies.app.net;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Persistent cookie and CSRF store for m1.multimovies.bar API sessions. */
public class AppCookieStore {

    private static final String PREFS = "mm_cookies_v2";
    private static final String KEY_MAP = "cookies_json";

    private final SharedPreferences prefs;

    public AppCookieStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public synchronized void saveFromResponse(HttpURLConnection conn) {
        Map<String, List<String>> headers = conn.getHeaderFields();
        if (headers == null) {
            return;
        }
        JSONObject map = loadMap();
        boolean changed = false;
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() == null || !"set-cookie".equalsIgnoreCase(entry.getKey())) {
                continue;
            }
            for (String raw : entry.getValue()) {
                if (raw == null || raw.isEmpty()) {
                    continue;
                }
                int semi = raw.indexOf(';');
                String pair = semi > 0 ? raw.substring(0, semi).trim() : raw.trim();
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String name = pair.substring(0, eq).trim();
                String value = pair.substring(eq + 1).trim();
                if ("deleted".equalsIgnoreCase(value) || value.isEmpty()) {
                    map.remove(name);
                } else {
                    try {
                        map.put(name, value);
                    } catch (Exception ignored) {
                    }
                }
                changed = true;
            }
        }
        if (changed) {
            prefs.edit().putString(KEY_MAP, map.toString()).apply();
        }
    }

    public synchronized String buildCookieHeader() {
        JSONObject map = loadMap();
        if (map.length() == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            String v = map.optString(k, "");
            if (!v.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append(k).append('=').append(v);
            }
        }
        return sb.toString();
    }

    public synchronized String getCookie(String name) {
        return loadMap().optString(name, "");
    }

    public synchronized boolean hasSessionCookie() {
        return "1".equals(getCookie("mm_has_session"));
    }

    public synchronized void clearSession() {
        JSONObject map = loadMap();
        map.remove("mm_has_session");
        map.remove("mm_user_session");
        map.remove("PHPSESSID");
        prefs.edit().putString(KEY_MAP, map.toString()).apply();
    }

    private JSONObject loadMap() {
        String raw = prefs.getString(KEY_MAP, "{}");
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
