package com.multimovies.app.update;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import com.multimovies.app.net.HttpClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Checks GitHub Releases for pushed MultiMovies APK updates, downloads, and launches installer. */
public final class UpdateManager {

    public static final String GITHUB_REPO = "munnighosh965-droid/multimovies";
    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";

    public static final class ReleaseInfo {
        public String tagName;
        public String versionName;
        public String title;
        public String changelog;
        public String apkUrl;
        public String apiAssetUrl;
        public long apkSizeBytes;
        public String publishedAt;
        public boolean isNewer;
    }

    public interface CheckCallback {
        void onResult(ReleaseInfo info);
        void onError(String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onReady(File apkFile);
        void onError(String message);
    }

    private static volatile boolean startupPromptShown = false;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Context appContext;
    private final HttpClient http;

    public UpdateManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.http = new HttpClient(this.appContext);
    }

    public static boolean wasStartupPromptShown() {
        return startupPromptShown;
    }

    public static void markStartupPromptShown() {
        startupPromptShown = true;
    }

    public String getInstalledVersionName() {
        try {
            PackageInfo pi = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0";
        } catch (Exception e) {
            return "1.0";
        }
    }

    @SuppressWarnings("deprecation")
    public long getInstalledVersionCode() {
        try {
            PackageInfo pi = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 1L;
        }
    }

    public void checkForUpdate(final CheckCallback callback) {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    java.util.HashMap<String, String> headers = new java.util.HashMap<String, String>();
                    headers.put("Accept", "application/vnd.github+json");
                    JSONObject json = http.getJsonExternal(LATEST_RELEASE_API, headers);

                    final ReleaseInfo info = new ReleaseInfo();
                    info.tagName = json.optString("tag_name", "");
                    info.versionName = stripLeadingV(info.tagName);
                    info.title = json.optString("name", info.tagName);
                    info.changelog = json.optString("body", "");
                    info.publishedAt = json.optString("published_at", "");

                    JSONArray assets = json.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject asset = assets.optJSONObject(i);
                            if (asset == null) continue;
                            String name = asset.optString("name", "");
                            if (name.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
                                info.apkUrl = asset.optString("browser_download_url", "");
                                info.apiAssetUrl = asset.optString("url", "");
                                info.apkSizeBytes = asset.optLong("size", 0L);
                                break;
                            }
                        }
                    }

                    String currentVer = getInstalledVersionName();
                    info.isNewer = info.apkUrl != null && !info.apkUrl.isEmpty()
                            && compareVersions(info.versionName, currentVer) > 0;

                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (callback != null) {
                                callback.onResult(info);
                            }
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (callback != null) {
                                callback.onError(e.getMessage() != null
                                        ? e.getMessage() : "Could not check updates");
                            }
                        }
                    });
                }
            }
        });
    }

    public void downloadApk(final String urlString, final DownloadCallback callback) {
        ReleaseInfo single = new ReleaseInfo();
        single.apkUrl = urlString;
        downloadApk(single, callback);
    }

    public void downloadApk(final ReleaseInfo info, final DownloadCallback callback) {
        final String primaryUrl = info != null && info.apkUrl != null ? info.apkUrl : "";
        final String apiUrl = info != null && info.apiAssetUrl != null ? info.apiAssetUrl : "";
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    File outFile = ApkFileProvider.getUpdateApkFile(appContext);
                    File tmpFile = new File(outFile.getParentFile(), "MultiMovies-update.tmp");

                    java.util.List<String> urls = new java.util.ArrayList<String>(2);
                    java.util.List<Boolean> octetFlags = new java.util.ArrayList<Boolean>(2);
                    if (!primaryUrl.isEmpty()) {
                        urls.add(primaryUrl);
                        octetFlags.add(Boolean.FALSE);
                    }
                    if (!apiUrl.isEmpty() && !apiUrl.equals(primaryUrl)) {
                        urls.add(apiUrl);
                        octetFlags.add(Boolean.TRUE);
                    }
                    if (urls.isEmpty()) {
                        throw new IOException("No APK download URL found");
                    }

                    Exception lastError = null;
                    boolean succeeded = false;
                    outer:
                    for (int u = 0; u < urls.size(); u++) {
                        String candidateUrl = urls.get(u);
                        boolean useOctet = octetFlags.get(u);
                        int maxAttempts = (u == 0) ? 3 : 2;
                        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                            if (tmpFile.exists()) {
                                tmpFile.delete();
                            }
                            try {
                                fetchApkFile(candidateUrl, useOctet, tmpFile, callback);
                                succeeded = true;
                                break outer;
                            } catch (Exception e) {
                                lastError = e;
                                if (tmpFile.exists()) {
                                    tmpFile.delete();
                                }
                                if (attempt < maxAttempts) {
                                    android.os.SystemClock.sleep(attempt * 500L);
                                }
                            }
                        }
                    }

                    if (!succeeded) {
                        throw lastError != null ? lastError : new IOException("Download failed");
                    }

                    if (outFile.exists()) {
                        outFile.delete();
                    }
                    if (!tmpFile.renameTo(outFile)) {
                        throw new IOException("Failed to prepare downloaded APK");
                    }

                    final File ready = outFile;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (callback != null) {
                                callback.onReady(ready);
                            }
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (callback != null) {
                                callback.onError(e.getMessage() != null
                                        ? e.getMessage() : "Download failed");
                            }
                        }
                    });
                }
            }
        });
    }

    private void fetchApkFile(String startUrl, boolean apiOctetAccept, File tmpFile,
                              final DownloadCallback callback) throws IOException {
        String currentUrl = startUrl;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 8; hop++) {
                URL url = new URL(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "MultiMovies-Updater/1.0");
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (apiOctetAccept && currentUrl.contains("api.github.com/")) {
                    conn.setRequestProperty("Accept", "application/octet-stream");
                }

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) {
                        throw new IOException("Download redirect missing target");
                    }
                    currentUrl = new URL(url, loc.trim()).toExternalForm();
                    continue;
                }
                if (code >= 400) {
                    throw new IOException("Download failed (HTTP " + code + ")");
                }

                final long total = conn.getContentLength();
                long downloaded = 0L;
                int lastPercent = -1;
                byte[] magic = new byte[2];
                int magicLen = 0;

                try (InputStream is = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(tmpFile)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        for (int i = 0; i < n && magicLen < 2; i++) {
                            magic[magicLen++] = buf[i];
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        int pct = total > 0 ? (int) Math.min(100L, downloaded * 100L / total) : -1;
                        if (pct != lastPercent || total <= 0) {
                            lastPercent = pct;
                            final int pSend = pct;
                            final long dlSend = downloaded;
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (callback != null) {
                                        callback.onProgress(pSend, dlSend, total);
                                    }
                                }
                            });
                        }
                    }
                }
                if (downloaded < 50_000L || magicLen < 2 || magic[0] != 'P' || magic[1] != 'K') {
                    throw new IOException("Incomplete or invalid APK package received");
                }
                return;
            }
            throw new IOException("Too many download redirects");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static void installApk(Activity activity, File apkFile) {
        if (activity == null || apkFile == null || !apkFile.exists()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity,
                    "Allow MultiMovies to install updates, then tap Install again.",
                    Toast.LENGTH_LONG).show();
            try {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(perm);
            } catch (Exception ignored) {
            }
            return;
        }

        Uri apkUri = Build.VERSION.SDK_INT >= 24
                ? ApkFileProvider.getUpdateApkUri()
                : Uri.fromFile(apkFile);

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "Could not open package installer", Toast.LENGTH_SHORT).show();
        }
    }

    public static String stripLeadingV(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.startsWith("v") || t.startsWith("V")) {
            t = t.substring(1);
        }
        return t;
    }

    public static int compareVersions(String a, String b) {
        int[] pa = parseParts(a);
        int[] pb = parseParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }

    private static int[] parseParts(String v) {
        String clean = stripLeadingV(v).replaceAll("[^0-9.]", "");
        if (clean.isEmpty()) {
            return new int[]{0};
        }
        String[] parts = clean.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = parts[i].isEmpty() ? 0 : Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    public void destroy() {
        executor.shutdownNow();
    }
}
