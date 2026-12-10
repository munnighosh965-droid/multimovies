package com.multimovies.app.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Combines equivalent catalog listings while retaining the provider-specific playback routes. */
public final class SourceCatalog {
    private final Map<String, Map<String, TitleItem>> titles = new LinkedHashMap<>();
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])");

    public void add(TitleItem item) {
        if (item == null || item.url == null || item.url.isEmpty()) return;
        String name = item.title == null ? "" : item.title.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
        java.util.regex.Matcher year = YEAR.matcher(item.year == null ? "" : item.year);
        String key = !name.isEmpty() && year.find()
                ? item.isSeries() + "|" + name + "|" + year.group()
                : item.source + "|" + item.url;
        Map<String, TitleItem> offers = titles.get(key);
        if (offers == null) {
            offers = new LinkedHashMap<>();
            titles.put(key, offers);
        }
        TitleItem old = offers.get(item.source);
        if (old == null || resolution(item) > resolution(old)) offers.put(item.source, item);
    }

    private static int resolution(TitleItem item) {
        String q = item.quality == null ? "" : item.quality.toLowerCase(Locale.ROOT);
        if (q.contains("2160") || q.contains("4k")) return 2160;
        for (int p : new int[]{1440,1080,720,576,480,360,240}) {
            if (q.contains(String.valueOf(p))) return p;
        }
        return 0;
    }

    public List<TitleItem> results() {
        List<TitleItem> out = new ArrayList<>();
        for (Map<String, TitleItem> offers : titles.values()) {
            ArrayList<TitleItem> options = new ArrayList<>(offers.values());
            Collections.sort(options, (a,b) -> {
                int quality = Integer.compare(resolution(b), resolution(a));
                if (quality != 0) return quality;
                if (a.isHdPlay4u() != b.isHdPlay4u()) return a.isHdPlay4u() ? -1 : 1;
                return a.source.compareTo(b.source);
            });
            TitleItem pick = options.get(0).copyForCatalog();
            pick.sourceOptions = options;
            out.add(pick);
        }
        return out;
    }

    public static List<TitleItem> merge(List<List<TitleItem>> lists) {
        SourceCatalog catalog = new SourceCatalog();
        int length = 0;
        for (List<TitleItem> list : lists) if (list != null) length = Math.max(length, list.size());
        for (int i = 0; i < length; i++) {
            for (List<TitleItem> list : lists) if (list != null && i < list.size()) catalog.add(list.get(i));
        }
        return catalog.results();
    }
}
