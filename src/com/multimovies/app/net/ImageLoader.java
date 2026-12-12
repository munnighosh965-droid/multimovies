package com.multimovies.app.net;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * High-speed 3-tier prioritized image loader:
 * L1 large RGB_565 RAM LruCache + L2 bounded async disk cache + L3 18-worker keep-alive priority pool.
 */
public class ImageLoader {

    public interface BitmapCallback {
        void onBitmap(String url, Bitmap bitmap);
    }

    public static final int PRIORITY_VISIBLE = 0;
    public static final int PRIORITY_PRELOAD = 10;
    public static final int PRIORITY_PREFETCH = 20;

    private static final int WORKER_THREADS = 18;
    private static final int DISK_MAX_FILES = 1500;
    private static final long DISK_MAX_BYTES = 48L * 1024L * 1024L;
    private static final int MAX_PENDING_DISK_WRITES = 96;

    static {
        System.setProperty("http.keepAlive", "true");
        System.setProperty("http.maxConnections", "48");
    }

    private static volatile ImageLoader instance;

    private static final class InFlightEntry {
        final List<BitmapCallback> callbacks = new ArrayList<BitmapCallback>(2);
        final AtomicInteger priority;

        InFlightEntry(int priority) {
            this.priority = new AtomicInteger(priority);
        }
    }

    private static final class PriorityTask implements Runnable, Comparable<PriorityTask> {
        final int priority;
        final long seq;
        final Runnable body;

        PriorityTask(int priority, long seq, Runnable body) {
            this.priority = priority;
            this.seq = seq;
            this.body = body;
        }

        @Override
        public void run() {
            body.run();
        }

        @Override
        public int compareTo(PriorityTask other) {
            int cmp = Integer.compare(this.priority, other.priority);
            return cmp != 0 ? cmp : Long.compare(this.seq, other.seq);
        }
    }

    private final LruCache<String, Bitmap> memoryCache;
    private final LruCache<String, String> sizedUrls = new LruCache<String, String>(512);
    private final Map<String, InFlightEntry> inFlight = new HashMap<String, InFlightEntry>();
    private final Object inFlightLock = new Object();

    private final PriorityBlockingQueue<Runnable> workQueue = new PriorityBlockingQueue<Runnable>();
    private final ThreadPoolExecutor loadExecutor = new ThreadPoolExecutor(
            WORKER_THREADS, WORKER_THREADS, 0L, TimeUnit.MILLISECONDS, workQueue);
    // Local thumbnails must remain available even when every network worker is busy.
    private final ThreadPoolExecutor localExecutor = new ThreadPoolExecutor(
            3, 3, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<Runnable>());
    private final ExecutorService diskWriter = Executors.newSingleThreadExecutor();
    private final AtomicInteger pendingDiskWrites = new AtomicInteger(0);
    private final AtomicLong seqGen = new AtomicLong(0L);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AssetManager assetManager;
    private final File diskDir;

    private ImageLoader(Context context) {
        Context appCtx = context.getApplicationContext();
        this.assetManager = appCtx.getAssets();
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.max(8192, Math.min(48 * 1024, maxKb / 5));
        this.memoryCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, (value.getAllocationByteCount() + 1023) / 1024);
            }
        };

        this.diskDir = new File(appCtx.getCacheDir(), "mm_posters_v2");
        if (!diskDir.exists()) {
            diskDir.mkdirs();
        }
        final File legacyDir = new File(appCtx.getCacheDir(), "mm_img_cache");
        diskWriter.execute(new Runnable() {
            @Override
            public void run() {
                deleteDirRecursive(legacyDir);
                pruneDiskCache();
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

    static int sizeBucket(int width) {
        if (width <= 0) return 0;
        if (width <= 100) return 92;
        if (width <= 200) return 185;
        if (width <= 440) return 342;
        if (width <= 600) return 500;
        if (width <= 1000) return 780;
        return 1280;
    }

    private String sizedUrl(String url, int width) {
        if (url == null || url.isEmpty()) return "";
        String normalized = url.startsWith("http://image.tmdb.org/t/p/")
                ? "https://" + url.substring(7)
                : url;
        String prefix = "https://image.tmdb.org/t/p/";
        if (!normalized.startsWith(prefix) || width == 0) return normalized;
        String key = normalized + "#" + width;
        String saved = sizedUrls.get(key);
        if (saved != null) return saved;
        int slash = normalized.indexOf('/', prefix.length());
        if (slash < 0) return normalized;
        String result = prefix + "w" + width + normalized.substring(slash);
        sizedUrls.put(key, result);
        return result;
    }

    public Bitmap getCachedBitmap(String url, int width) {
        if (url == null || url.isEmpty()) return null;
        int bucket = sizeBucket(width);
        Bitmap bmp = memoryCache.get(sizedUrl(url, bucket) + "#" + bucket);
        return (bmp != null && !bmp.isRecycled()) ? bmp : null;
    }

    public void load(String url, ImageView target, int maxWidthPx) {
        if (target == null) return;
        if (url == null || url.isEmpty()) {
            target.setTag(null);
            target.setImageDrawable(null);
            return;
        }
        Bitmap cached = getCachedBitmap(url, maxWidthPx);
        if (cached != null) {
            target.setTag(null);
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);
        final Object reqTag = new Object();
        target.setTag(reqTag);
        final WeakReference<ImageView> targetRef = new WeakReference<ImageView>(target);
        int priority = (maxWidthPx >= 500 || target.isShown())
                ? PRIORITY_VISIBLE
                : PRIORITY_PRELOAD;
        request(url, maxWidthPx, priority, new BitmapCallback() {
            @Override
            public void onBitmap(String loadedUrl, Bitmap bitmap) {
                ImageView current = targetRef.get();
                if (current != null && current.getTag() == reqTag && bitmap != null && !bitmap.isRecycled()) {
                    current.setImageBitmap(bitmap);
                }
            }
        });
    }

    // Keep the offline preview on screen until a sharper source is actually ready.
    public void loadPoster(String url, ImageView view, int displayWidth) {
        int width = displayWidth > 500 ? 780 : displayWidth > 200 ? 500 : 342;
        if (url == null || url.isEmpty() || width == 342) {
            load(url, view, 342);
            return;
        }
        Bitmap full = getCachedBitmap(url, width);
        if (full != null) {
            view.setTag(null);
            view.setImageBitmap(full);
            return;
        }
        Object token = new Object();
        view.setTag(token);
        view.setImageBitmap(getCachedBitmap(url, 342));
        WeakReference<ImageView> ref = new WeakReference<>(view);
        BitmapCallback show = (ignored, bmp) -> {
            ImageView target = ref.get();
            if (target != null && target.getTag() == token && bmp != null && !bmp.isRecycled()) {
                target.setImageBitmap(bmp);
            }
        };
        if (view.getDrawable() == null) request(url,342,PRIORITY_VISIBLE,show);
        BitmapCallback upgrade = (ignored, bmp) -> {
            ImageView current = ref.get();
            if (current == null || current.getTag() != token || bmp == null || bmp.isRecycled()) return;
            if (current.getDrawable() == null || bmp.getWidth() >= current.getDrawable().getIntrinsicWidth()) {
                current.setTag(null);
                current.setImageBitmap(bmp);
            }
        };
        // Cards are created ahead of the viewport. Defer the larger request until visible.
        class Upgrade implements Runnable, android.view.ViewTreeObserver.OnScrollChangedListener,
                android.view.View.OnAttachStateChangeListener {
            private final android.graphics.Rect bounds = new android.graphics.Rect();
            @Override public void onViewAttachedToWindow(android.view.View v) {
                v.getViewTreeObserver().addOnScrollChangedListener(this);
                onScrollChanged();
            }
            @Override public void onViewDetachedFromWindow(android.view.View v) {
                v.removeCallbacks(this);
                if (v.getViewTreeObserver().isAlive())
                    v.getViewTreeObserver().removeOnScrollChangedListener(this);
            }
            @Override public void onScrollChanged() {
                view.removeCallbacks(this);
                view.postDelayed(this, 180);
            }
            @Override public void run() {
                if (view.getTag() == token && (!view.isShown() || !view.getGlobalVisibleRect(bounds))) return;
                onViewDetachedFromWindow(view);
                view.removeOnAttachStateChangeListener(this);
                if (view.getTag() != token) return;
                request(url,width,PRIORITY_PRELOAD,upgrade);
            }
        }
        Upgrade task = new Upgrade();
        view.addOnAttachStateChangeListener(task);
        if (view.isAttachedToWindow()) task.onViewAttachedToWindow(view);
    }

    public void loadBitmap(String url, int width, BitmapCallback callback) {
        loadBitmapPrioritized(url, width, PRIORITY_VISIBLE, callback);
    }

    public void loadBitmapPrioritized(String url, int width, int priority, BitmapCallback callback) {
        if (url != null && !url.isEmpty() && callback != null) {
            request(url, width, priority, callback);
        }
    }

    public void preload(List<String> urls, int width, int priority) {
        if (urls == null || urls.isEmpty()) return;
        for (int i = 0; i < urls.size(); i++) {
            String u = urls.get(i);
            if (u != null && !u.isEmpty()) {
                request(u, width, priority, null);
            }
        }
    }

    private void request(final String url, int width, int priority, final BitmapCallback callback) {
        final int bucket = sizeBucket(width);
        final String remote = sizedUrl(url, bucket);
        final String key = remote + "#" + bucket;

        Bitmap cached = memoryCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            if (callback != null) {
                dispatchCallback(callback, url, cached);
            }
            return;
        }

        final InFlightEntry entryToRun;
        final InFlightEntry entryCreated;
        synchronized (inFlightLock) {
            Bitmap raceHit = memoryCache.get(key);
            if (raceHit != null && !raceHit.isRecycled()) {
                if (callback != null) {
                    dispatchCallback(callback, url, raceHit);
                }
                return;
            }
            InFlightEntry existing = inFlight.get(key);
            if (existing != null) {
                if (callback != null) {
                    existing.callbacks.add(new BitmapCallback() {
                        @Override
                        public void onBitmap(String ignored, Bitmap bitmap) {
                            callback.onBitmap(url, bitmap);
                        }
                    });
                }
                if (priority < existing.priority.get()) {
                    existing.priority.set(priority);
                }
                return;
            }
            entryCreated = new InFlightEntry(priority);
            if (callback != null) {
                entryCreated.callbacks.add(new BitmapCallback() {
                    @Override
                    public void onBitmap(String ignored, Bitmap bitmap) {
                        callback.onBitmap(url, bitmap);
                    }
                });
            }
            inFlight.put(key, entryCreated);
            entryToRun = entryCreated;
        }

        localExecutor.execute(new PriorityTask(priority, seqGen.incrementAndGet(), () -> {
            boolean compact = bucket > 0 && bucket < 342;
            Bitmap local = loadLocal(key, remote, url, bucket, compact);
            if (local != null) {
                finish(key, entryToRun, url, local);
                return;
            }
            loadExecutor.execute(new PriorityTask(entryToRun.priority.get(), seqGen.incrementAndGet(), () -> {
                Bitmap downloaded = download(key, remote, url, bucket, compact);
                finish(key, entryToRun, url, downloaded);
            }));
        }));
    }

    private void finish(String key, InFlightEntry entry, String url, Bitmap bitmap) {
        synchronized (inFlightLock) {
            if (bitmap != null && !bitmap.isRecycled()) memoryCache.put(key, bitmap);
            inFlight.remove(key);
        }
        if (!entry.callbacks.isEmpty()) mainHandler.post(() -> {
            for (BitmapCallback callback : entry.callbacks) callback.onBitmap(url, bitmap);
        });
    }

    private void dispatchCallback(final BitmapCallback callback, final String url, final Bitmap bmp) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            callback.onBitmap(url, bmp);
        } else {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    callback.onBitmap(url, bmp);
                }
            });
        }
    }

    private Bitmap loadLocal(String key, String remote, String fallbackUrl,
                                         int maxWidthPx, boolean preferRgb565) {
        String fileHash = hashKey(key);
        File diskFile = new File(diskDir, fileHash);
        byte[] diskBytes = readDiskBytes(diskFile);
        if (diskBytes != null) {
            Bitmap decoded = decodeSampledBytes(diskBytes, maxWidthPx, preferRgb565);
            if (decoded != null) {
                return decoded;
            }
        }

        byte[] assetBytes = readAssetBytes("posters/" + fileHash);
        if (assetBytes == null && fallbackUrl != null && !fallbackUrl.equals(remote)) {
            assetBytes = readAssetBytes("posters/" + hashKey(fallbackUrl + "#" + maxWidthPx));
        }
        if (assetBytes != null) {
            Bitmap decoded = decodeSampledBytes(assetBytes, maxWidthPx, preferRgb565);
            if (decoded != null) {
                return decoded;
            }
        }

        return null;
    }

    private Bitmap download(String key, String remote, String fallbackUrl, int maxWidthPx, boolean preferRgb565) {
        File diskFile = new File(diskDir, hashKey(key));
        byte[] netBytes = fetchBytes(remote);
        if (netBytes == null && !remote.equals(fallbackUrl)) {
            netBytes = fetchBytes(fallbackUrl);
        }
        if (netBytes == null || netBytes.length == 0) {
            return null;
        }

        Bitmap decoded = decodeSampledBytes(netBytes, maxWidthPx, preferRgb565);
        if (decoded != null) {
            enqueueDiskWrite(diskFile, netBytes);
        }
        return decoded;
    }

    // Called only by the local gallery resource interceptor, on a worker thread.
    public byte[] galleryArtwork(String url, int width) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return null;
        String remote = sizedUrl(url, width);
        String hash = hashKey(remote + "#" + width);
        byte[] bytes = readAssetBytes("posters/" + hash);
        if (bytes == null && !remote.equals(url)) bytes = readAssetBytes("posters/" + hashKey(url + "#" + width));
        File file = new File(diskDir, hash);
        if (bytes == null) bytes = readDiskBytes(file);
        if (bytes != null) return bytes;
        // Supply the original encoded bytes to WebGL without a second JPEG compression.
        bytes = fetchBytes(remote);
        if (bytes == null && width == 342 && !remote.equals(url)) bytes = fetchBytes(url);
        if (bytes == null) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 4096 || bounds.outHeight > 4096) return null;
        enqueueDiskWrite(file, bytes);
        return bytes;
    }

    private byte[] readAssetBytes(String assetPath) {
        try (InputStream is = assetManager.open(assetPath)) {
            return readStreamBytes(is, 32768);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] readStreamBytes(InputStream is, int initialCapacity) throws java.io.IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(
                initialCapacity > 0 ? initialCapacity : 24576);
        byte[] buf = new byte[16384];
        int n;
        while ((n = is.read(buf)) != -1) {
            if (baos.size() + n > 12 * 1024 * 1024) {
                return null;
            }
            baos.write(buf, 0, n);
        }
        byte[] raw = baos.toByteArray();
        return raw.length == 0 ? null : raw;
    }

    private byte[] fetchBytes(String urlString) {
        String currentUrl = HttpClient.rewriteKnownOrigin(urlString);
        for (int hop = 0; hop <= 5; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(currentUrl);
                String origin = HttpClient.extractOrigin(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("User-Agent", HttpClient.USER_AGENT);
                conn.setRequestProperty("Accept", "image/webp,image/apng,image/jpeg,image/*,*/*;q=0.8");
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
                int expectedLen = conn.getContentLength();
                if (expectedLen > 12 * 1024 * 1024) {
                    return null;
                }
                try (InputStream is = conn.getInputStream()) {
                    return readStreamBytes(is, expectedLen);
                }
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

    private static Bitmap decodeSampledBytes(byte[] data, int maxWidthPx, boolean preferRgb565) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                return null;
            }
            opts.inSampleSize = computeSampleSize(opts.outWidth, maxWidthPx);
            opts.inJustDecodeBounds = false;
            if (preferRgb565) {
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
            }
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int computeSampleSize(int width, int maxWidthPx) {
        int sample = 1;
        if (maxWidthPx > 0 && width > maxWidthPx) {
            while (width / (sample * 2) >= maxWidthPx) {
                sample *= 2;
            }
        }
        return Math.max(1, sample);
    }

    private static byte[] readDiskBytes(File file) {
        if (file == null || !file.exists()) return null;
        long len = file.length();
        if (len <= 0 || len > 12 * 1024 * 1024) return null;
        try (FileInputStream fis = new FileInputStream(file)) {
            int size = (int) len;
            byte[] buf = new byte[size];
            int off = 0;
            while (off < size) {
                int r = fis.read(buf, off, size - off);
                if (r < 0) break;
                off += r;
            }
            if (off != size) return null;
            long now = System.currentTimeMillis();
            if (now - file.lastModified() > 3600_000L) {
                file.setLastModified(now);
            }
            return buf;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void enqueueDiskWrite(final File target, final byte[] bytes) {
        if (pendingDiskWrites.get() >= MAX_PENDING_DISK_WRITES) {
            return;
        }
        pendingDiskWrites.incrementAndGet();
        diskWriter.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!diskDir.exists()) {
                        diskDir.mkdirs();
                    }
                    if (target.exists() && target.length() == bytes.length) {
                        return;
                    }
                    File tmp = new File(diskDir, target.getName() + ".tmp");
                    try (FileOutputStream fos = new FileOutputStream(tmp)) {
                        fos.write(bytes);
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.delete();
                    }
                } catch (Exception ignored) {
                } finally {
                    pendingDiskWrites.decrementAndGet();
                }
            }
        });
    }

    private void pruneDiskCache() {
        try {
            File[] files = diskDir.listFiles();
            if (files == null || files.length == 0) return;
            List<File> valid = new ArrayList<File>(files.length);
            long totalBytes = 0L;
            for (File f : files) {
                if (!f.isFile()) continue;
                if (f.getName().endsWith(".tmp")) {
                    f.delete();
                    continue;
                }
                valid.add(f);
                totalBytes += f.length();
            }
            if (valid.size() <= DISK_MAX_FILES && totalBytes <= DISK_MAX_BYTES) {
                return;
            }
            File[] sorted = valid.toArray(new File[0]);
            Arrays.sort(sorted, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(a.lastModified(), b.lastModified());
                }
            });
            int remaining = sorted.length;
            int targetCount = (int) (DISK_MAX_FILES * 0.78f);
            long targetBytes = (long) (DISK_MAX_BYTES * 0.78f);
            for (File f : sorted) {
                if (remaining <= targetCount && totalBytes <= targetBytes) break;
                long len = f.length();
                if (f.delete()) {
                    remaining--;
                    totalBytes -= len;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void deleteDirRecursive(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) deleteDirRecursive(f);
                else f.delete();
            }
        }
        dir.delete();
    }

    private static String hashKey(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                int v = b & 0xff;
                if (v < 16) hex.append('0');
                hex.append(Integer.toHexString(v));
            }
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
