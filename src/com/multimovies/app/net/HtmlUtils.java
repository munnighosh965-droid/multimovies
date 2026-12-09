package com.multimovies.app.net;

import android.os.Build;
import android.text.Html;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTML text cleanup and lightweight regex extraction helpers. */
public final class HtmlUtils {

    private static final Pattern TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private HtmlUtils() {
    }

    @SuppressWarnings("deprecation")
    public static String unescape(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        if (Build.VERSION.SDK_INT >= 24) {
            return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString();
        }
        return Html.fromHtml(html).toString();
    }

    /** Strips tags, decodes entities, and collapses consecutive whitespace. */
    public static String text(String htmlFragment) {
        if (htmlFragment == null || htmlFragment.isEmpty()) {
            return "";
        }
        String stripped = TAGS.matcher(htmlFragment).replaceAll(" ");
        String decoded = unescape(stripped);
        return WHITESPACE.matcher(decoded).replaceAll(" ").trim();
    }

    public static String firstMatch(Pattern pattern, String input, int group) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        Matcher m = pattern.matcher(input);
        if (m.find() && group <= m.groupCount()) {
            String val = m.group(group);
            return val != null ? val : "";
        }
        return "";
    }

    public static String sliceSection(String html, String startMarker, String endMarker) {
        if (html == null) {
            return "";
        }
        int start = html.indexOf(startMarker);
        if (start < 0) {
            return "";
        }
        int end = endMarker != null ? html.indexOf(endMarker, start + startMarker.length()) : -1;
        return end > start ? html.substring(start, end) : html.substring(start);
    }
}
