package com.multimovies.app.ui;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.widget.Toast;

import com.multimovies.app.R;
import com.multimovies.app.model.ServerSource;
import com.multimovies.app.model.TitleItem;

import java.io.File;

/**
 * Handles direct file downloads to device storage via Android DownloadManager.
 */
public class MovieDownloadManager {

    public static final String DOWNLOAD_DIR = "MultiMovies";

    public static void downloadFromServer(final Activity activity, TitleItem item, ServerSource server) {
        if (activity == null || item == null || server == null || server.url == null) return;

        String url = server.url.trim();
        if (url.isEmpty()) {
            Toast.makeText(activity, "No download URL available for this server", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            String filename = sanitizeFilename(item.title != null ? item.title : "movie");
            String ext = guessExtension(url, server.type);
            if (!ext.isEmpty()) filename = filename + "." + ext;

            DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                fallbackBrowserDownload(activity, url);
                return;
            }

            Uri uri = Uri.parse(url);
            DownloadManager.Request req = new DownloadManager.Request(uri);

            req.setTitle(item.title);
            req.setDescription("Downloading from " + (server.name != null ? server.name : "server"));
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI
                    | DownloadManager.Request.NETWORK_MOBILE);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(false);

            File moviesDir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    DOWNLOAD_DIR);
            if (!moviesDir.exists()) moviesDir.mkdirs();
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES,
                    DOWNLOAD_DIR + "/" + filename);

            if (uri.getHost() != null) {
                req.addRequestHeader("Referer", "https://" + uri.getHost() + "/");
            }
            req.addRequestHeader("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");

            long id = dm.enqueue(req);
            Toast.makeText(activity, "Downloading \u2014 check notifications", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(activity, "Download failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static void fallbackBrowserDownload(Activity activity, String url) {
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(url));
            activity.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(activity, "Cannot download — no download manager available", Toast.LENGTH_SHORT).show();
        }
    }

    private static String sanitizeFilename(String name) {
        return name.replaceAll("[^a-zA-Z0-9 _\\-.]", "_").replaceAll("_+", "_").trim();
    }

    private static String guessExtension(String url, String type) {
        if (type != null) {
            if ("mp4".equalsIgnoreCase(type)) return "mp4";
            if ("hls".equalsIgnoreCase(type) || "m3u8".equalsIgnoreCase(type)) return "mp4";
        }
        String lower = url.toLowerCase(java.util.Locale.US);
        if (lower.contains(".mp4")) return "mp4";
        if (lower.contains(".mkv")) return "mkv";
        if (lower.contains(".m3u8")) return "mp4";
        if (lower.contains(".avi")) return "avi";
        return "mp4";
    }
}
