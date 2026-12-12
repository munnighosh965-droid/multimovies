package com.multimovies.app.net;

import android.content.res.AssetManager;
import com.multimovies.app.model.CatalogPage;
import com.multimovies.app.model.TitleItem;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.IOException;
import java.io.InputStreamReader;

/** Read a single grid page off the UI thread. Missing pages fall back to the live catalog. */
public final class BundledMovies {
    private BundledMovies() {}

    public static CatalogPage read(AssetManager assets, int page) {
        try (InputStreamReader input = new InputStreamReader(
                assets.open("bootstrap/movies/" + page + ".json"), "UTF-8")) {
            StringBuilder json = new StringBuilder(12288);
            char[] buffer = new char[4096];
            int count;
            while ((count = input.read(buffer)) != -1) json.append(buffer, 0, count);
            JSONObject root = new JSONObject(json.toString());
            CatalogPage result = new CatalogPage();
            result.currentPage = root.getInt("page");
            result.totalPages = root.getInt("total");
            if (result.currentPage != page || page > result.totalPages) return null;
            result.hasNext = page < result.totalPages;
            JSONArray items = root.getJSONArray("items");
            for (int i = 0; i < items.length(); i++) {
                TitleItem item = TitleItem.fromJson(items.getJSONObject(i));
                if (item == null || item.url.isEmpty() || item.title.isEmpty()) return null;
                result.items.add(item);
            }
            return result.items.isEmpty() ? null : result;
        } catch (IOException | JSONException invalid) {
            return null;
        }
    }
}
