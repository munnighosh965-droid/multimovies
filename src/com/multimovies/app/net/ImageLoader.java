package com.multimovies.app.net;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Two-tier memory + disk bitmap loader with downsampling and view-tag safety. */
public class ImageLoader {

    public interface BitmapCallback {
        void onBitmap(String url, Bitmap bitmap);
    }

    private static volatile ImageLoader instance;

    private final LruCache<String, Bitmap> memoryCache;
    private final File diskDir;
    private final ExecutorService executor = Executors.newFixedThreadPool(6);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ImageLoader(Context context) {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.max(4096, maxKb / 7);
        this.memoryCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
        this.diskDir = new File(context.getApplicationContext().getCacheDir(), "mm_img_cache");
        if (!diskDir.exists()) {
            diskDir.mkdirs();
        }
    }

    public static ImageLoader get(Context context) {
        if (instance == null) {
            synchronized (ImageLoader.class) {
                if (instance == null) {
                    instance = new ImageLoader(context);
                }
            }
        }
        return instance;
    }

    public void load(final String url, final ImageView target, final int maxWidthPx) {
        if (target == null) {
            return;
        }
        target.setTag(url);
        if (url == null || url.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        final String key = url + "#" + maxWidthPx;
        Bitmap mem = memoryCache.get(key);
        if (mem != null && !mem.isRecycled()) {
            target.setAlpha(1f);
            target.setImageBitmap(mem);
            return;
        }
        target.setImageDrawable(null);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = fetchOrReadDisk(url, maxWidthPx);
                if (bmp != null) {
                    memoryCache.put(key, bmp);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Object currentTag = target.getTag();
                        if (url.equals(currentTag) && bmp != null && !bmp.isRecycled()) {
                            target.setAlpha(0f);
                            target.setImageBitmap(bmp);
                            target.animate().alpha(1f).setDuration(150).start();
                        }
                    }
                });
            }
        });
    }

    public Bitmap getCachedBitmap(String url, int maxWidthPx) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        Bitmap mem = memoryCache.get(url + "#" + maxWidthPx);
        return (mem != null && !mem.isRecycled()) ? mem : null;
    }

    public void loadBitmap(final String url, final int maxWidthPx, final BitmapCallback callback) {
        if (url == null || url.isEmpty() || callback == null) {
            return;
        }
        final String key = url + "#" + maxWidthPx;
        Bitmap mem = memoryCache.get(key);
        if (mem != null && !mem.isRecycled()) {
            callback.onBitmap(url, mem);
            return;
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = fetchOrReadDisk(url, maxWidthPx);
                if (bmp != null) {
                    memoryCache.put(key, bmp);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (bmp != null && !bmp.isRecycled()) {
                            callback.onBitmap(url, bmp);
                        }
                    }
                });
            }
        });
    }

    private Bitmap fetchOrReadDisk(String urlString, int maxWidthPx) {
        String fetchUrl = HttpClient.rewriteKnownOrigin(urlString);
        File cachedFile = new File(diskDir, hash(fetchUrl));
        if (cachedFile.exists() && cachedFile.length() > 0) {
            Bitmap fromDisk = decodeSampledFile(cachedFile, maxWidthPx);
            if (fromDisk != null) {
                return fromDisk;
            }
        }
        if (!fetchUrl.equals(urlString)) {
            File legacyFile = new File(diskDir, hash(urlString));
            if (legacyFile.exists() && legacyFile.length() > 0) {
                Bitmap fromDisk = decodeSampledFile(legacyFile, maxWidthPx);
                if (fromDisk != null) {
                    return fromDisk;
                }
            }
        }
        String currentUrl = fetchUrl;
        for (int hop = 0; hop <= 5; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(currentUrl);
                String origin = HttpClient.extractOrigin(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("User-Agent", HttpClient.USER_AGENT);
                conn.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
                conn.setRequestProperty("Connection", "keep-alive");
                if (!origin.isEmpty()) {
                    conn.setRequestProperty("Referer", origin + "/");
                }
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) {
                        return null;
                    }
                    String nextUrl = new URL(url, loc.trim()).toExternalForm();
                    HttpClient.recordRedirectOrigin(currentUrl, nextUrl, code);
                    HttpClient.recordRedirectOrigin(urlString, nextUrl, code);
                    currentUrl = nextUrl;
                    continue;
                }
                if (code != 200) {
                    return null;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                try (InputStream is = conn.getInputStream()) {
                    while ((n = is.read(buf)) != -1) {
                        baos.write(buf, 0, n);
                    }
                }
                byte[] raw = baos.toByteArray();
                if (raw.length == 0) {
                    return null;
                }
                File writeTarget = new File(diskDir, hash(currentUrl));
                try (FileOutputStream fos = new FileOutputStream(writeTarget)) {
                    fos.write(raw);
                } catch (Exception ignored) {
                }
                return decodeSampledBytes(raw, maxWidthPx);
            } catch (Exception ignored) {
                return null;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return null;
    }

    private static Bitmap decodeSampledFile(File file, int maxWidthPx) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            opts.inSampleSize = computeSampleSize(opts.outWidth, maxWidthPx);
            opts.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeSampledBytes(byte[] data, int maxWidthPx) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            opts.inSampleSize = computeSampleSize(opts.outWidth, maxWidthPx);
            opts.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int computeSampleSize(int width, int maxWidthPx) {
        int sample = 1;
        if (maxWidthPx > 0 && width > maxWidthPx) {
            while ((width / sample) > maxWidthPx * 1.4f) {
                sample *= 2;
            }
        }
        return Math.max(1, sample);
    }

    private static String hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }
}
