package com.multimovies.app.net;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;


import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Memory-only remote bitmap loader with downsampling and view-tag safety. */
public class ImageLoader {

    public interface BitmapCallback {
        void onBitmap(String url, Bitmap bitmap);
    }

    private static volatile ImageLoader instance;

    private final LruCache<String, Bitmap> memoryCache;
    private final ExecutorService wallExecutor = Executors.newFixedThreadPool(4);
    private final ExecutorService executor = Executors.newFixedThreadPool(6);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ImageLoader(Context context) {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.max(2048, Math.min(8192, maxKb / 12));
        this.memoryCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, (value.getAllocationByteCount() + 1023) / 1024);
            }
        };
        final File legacy = new File(context.getApplicationContext().getCacheDir(), "mm_img_cache");
        executor.execute(() -> {
            File[] files = legacy.listFiles();
            if (files != null) {
                for (File file : files) if (file.isFile()) file.delete();
                legacy.delete();
            }
        });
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

    // Requests and their subscribers are registered and completed on the UI thread.
    private final Map<String, List<BitmapCallback>> inFlight = new HashMap<>();
    private final LruCache<String, String> sizedUrls = new LruCache<>(512);

    static int sizeBucket(int width) {
        if (width <= 0) return 0;
        if (width <= 100) return 92;
        if (width <= 200) return 185;
        if (width <= 360) return 342;
        if (width <= 540) return 500;
        if (width <= 1000) return 780;
        return 1280;
    }

    private String sizedUrl(String url, int width) {
        String prefix = "https://image.tmdb.org/t/p/";
        if (!url.startsWith(prefix) || width == 0) return url;
        String key = url + "#" + width;
        String saved = sizedUrls.get(key);
        if (saved != null) return saved;
        int slash = url.indexOf('/', prefix.length());
        if (slash < 0) return url;
        String result = prefix + "w" + width + url.substring(slash);
        sizedUrls.put(key, result);
        return result;
    }

    public void load(String url, ImageView target, int maxWidthPx) {
        if (target == null) return;
        Object old = target.getTag();
        if (old instanceof VisibleRequest) ((VisibleRequest) old).cancel();
        target.setTag(null);
        if (url == null || url.isEmpty()) {
            target.setImageDrawable(null);
            return;
        }
        Bitmap cached = getCachedBitmap(url, maxWidthPx);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        VisibleRequest request = new VisibleRequest(target, url, maxWidthPx);
        target.setTag(request);
        request.watch();
    }

    private final class VisibleRequest implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener {
        final WeakReference<ImageView> view;
        final String url;
        final int width;
        final Rect visible = new Rect();
        ViewTreeObserver observer;

        VisibleRequest(ImageView target, String url, int width) {
            view = new WeakReference<>(target);
            this.url = url;
            this.width = width;
        }

        void watch() {
            ImageView target = view.get();
            target.addOnAttachStateChangeListener(this);
            if (target.isAttachedToWindow()) onViewAttachedToWindow(target);
        }

        public void onViewAttachedToWindow(View target) {
            observer = target.getViewTreeObserver();
            observer.addOnPreDrawListener(this);
        }

        public void onViewDetachedFromWindow(View target) {
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
            observer = null;
        }

        void cancel() {
            ImageView target = view.get();
            if (target != null) target.removeOnAttachStateChangeListener(this);
            onViewDetachedFromWindow(target);
        }

        public boolean onPreDraw() {
            ImageView target = view.get();
            if (target == null || target.getTag() != this) {
                cancel();
            } else if (target.isShown() && target.getGlobalVisibleRect(visible)) {
                cancel();
                request(url, width, false, (ignored, bitmap) -> {
                    ImageView current = view.get();
                    if (current != null && current.getTag() == this && bitmap != null) {
                        current.setImageBitmap(bitmap);
                    }
                });
            }
            return true;
        }
    }

    public Bitmap getCachedBitmap(String url, int width) {
        if (url == null || url.isEmpty()) return null;
        int bucket = sizeBucket(width);
        return memoryCache.get(sizedUrl(url, bucket) + "#" + bucket);
    }

    public void loadBitmap(String url, int width, BitmapCallback callback) {
        if (url != null && !url.isEmpty() && callback != null) request(url, width, true, callback);
    }

    private void request(String url, int width, boolean wall, BitmapCallback callback) {
        int bucket = sizeBucket(width);
        String remote = sizedUrl(url, bucket);
        String key = remote + "#" + bucket;
        Bitmap cached = memoryCache.get(key);
        if (cached != null) {
            callback.onBitmap(url, cached);
            return;
        }
        BitmapCallback subscriber = (ignored, bitmap) -> callback.onBitmap(url, bitmap);
        List<BitmapCallback> waiting = inFlight.get(key);
        if (waiting != null) {
            waiting.add(subscriber);
            return;
        }
        List<BitmapCallback> subscribers = new ArrayList<>();
        subscribers.add(subscriber);
        inFlight.put(key, subscribers);
        (wall ? wallExecutor : executor).execute(() -> {
            Bitmap result = fetchBitmap(remote, bucket, bucket > 0 && bucket <= 342);
            if (result == null && !remote.equals(url)) result = fetchBitmap(url, bucket, bucket <= 342);
            final Bitmap bitmap = result;
            mainHandler.post(() -> {
                inFlight.remove(key);
                if (bitmap != null) memoryCache.put(key, bitmap);
                for (BitmapCallback listener : subscribers) listener.onBitmap(url, bitmap);
            });
        });
    }

    private Bitmap fetchBitmap(String urlString, int maxWidthPx, boolean thumbnail) {
        String currentUrl = HttpClient.rewriteKnownOrigin(urlString);
        for (int hop = 0; hop <= 5; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(currentUrl);
                String origin = HttpClient.extractOrigin(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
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
                        if (baos.size() + n > 12 * 1024 * 1024) return null;
                        baos.write(buf, 0, n);
                    }
                }
                byte[] raw = baos.toByteArray();
                if (raw.length == 0) {
                    return null;
                }
                return decodeSampledBytes(raw, maxWidthPx, thumbnail);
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

    private static Bitmap decodeSampledBytes(byte[] data, int maxWidthPx, boolean thumbnail) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            opts.inSampleSize = computeSampleSize(opts.outWidth, maxWidthPx);
            opts.inJustDecodeBounds = false;
            if (thumbnail) opts.inPreferredConfig = Bitmap.Config.RGB_565;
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

}
