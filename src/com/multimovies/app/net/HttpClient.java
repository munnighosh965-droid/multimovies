package com.multimovies.app.net;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** Lightweight HTTPS client with persistent cookies, redirect mirror caching, gzip, and CSRF headers. */
public class HttpClient {

    public static final String BASE_URL = "https://m1.multimovies.bar";
    public static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 14000;
    private static final int PROBE_CONNECT_TIMEOUT_MS = 4000;
    private static final int PROBE_READ_TIMEOUT_MS = 5000;
    private static final int MAX_REDIRECTS = 5;
    private static final long PERM_REDIRECT_TTL_MS = 30 * 60 * 1000L;
    private static final long TEMP_REDIRECT_TTL_MS = 5 * 60 * 1000L;
    private static final long UNREACHABLE_TTL_MS = 30 * 1000L;

    private static final class OriginMapping {
        final String targetOrigin;
        final long expiresAtMs;

        OriginMapping(String targetOrigin, long expiresAtMs) {
            this.targetOrigin = targetOrigin;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final ConcurrentHashMap<String, OriginMapping> ORIGIN_CACHE =
            new ConcurrentHashMap<String, OriginMapping>();
    private static final ConcurrentHashMap<String, Long> UNREACHABLE_CACHE =
            new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, Object> ORIGIN_LOCKS =
            new ConcurrentHashMap<String, Object>();

    static {
        System.setProperty("http.keepAlive", "true");
        System.setProperty("http.maxConnections", "48");
    }

    private final AppCookieStore cookieStore;
    private volatile String cachedCsrf = "";

    public HttpClient(Context context) {
        this.cookieStore = new AppCookieStore(context);
    }

    public AppCookieStore getCookieStore() {
        return cookieStore;
    }

    public String get(String pathOrUrl) throws IOException {
        return request("GET", resolveUrl(pathOrUrl), null, null, false, null);
    }

    public String getExternal(String fullUrl, Map<String, String> extraHeaders) throws IOException {
        return request("GET", fullUrl, null, null, false, extraHeaders);
    }

    public String postFormExternal(String fullUrl, String formBody, Map<String, String> extraHeaders)
            throws IOException {
        return request("POST", fullUrl, formBody != null ? formBody : "",
                "application/x-www-form-urlencoded; charset=UTF-8", false, extraHeaders);
    }

    public JSONObject getJsonExternal(String fullUrl, Map<String, String> extraHeaders) throws IOException {
        String body = request("GET", fullUrl, null, null, true, extraHeaders);
        try {
            return new JSONObject(body);
        } catch (Exception e) {
            throw new IOException("Invalid JSON response", e);
        }
    }

    public JSONObject getJson(String pathOrUrl) throws IOException {
        String body = request("GET", resolveUrl(pathOrUrl), null, null, true, null);
        try {
            return new JSONObject(body);
        } catch (Exception e) {
            throw new IOException("Invalid JSON response", e);
        }
    }

    public JSONObject postJson(String pathOrUrl, JSONObject payload) throws IOException {
        String body = request("POST", resolveUrl(pathOrUrl),
                payload != null ? payload.toString() : "{}",
                "application/json; charset=UTF-8", true, null);
        try {
            JSONObject res = new JSONObject(body);
            String csrf = res.optString("csrf", "");
            if (!csrf.isEmpty()) {
                cachedCsrf = csrf;
            }
            return res;
        } catch (Exception e) {
            throw new IOException("Invalid JSON response", e);
        }
    }

    public void setCachedCsrf(String csrf) {
        if (csrf != null && !csrf.isEmpty()) {
            this.cachedCsrf = csrf;
        }
    }

    public static String resolveUrl(String pathOrUrl) {
        if (pathOrUrl == null || pathOrUrl.isEmpty()) {
            return BASE_URL + "/";
        }
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            return pathOrUrl;
        }
        if (pathOrUrl.startsWith("/")) {
            return BASE_URL + pathOrUrl;
        }
        return BASE_URL + "/" + pathOrUrl;
    }

    public static String extractOrigin(String urlString) {
        if (urlString == null || urlString.isEmpty()) {
            return "";
        }
        int scheme = urlString.indexOf("://");
        if (scheme <= 0) {
            return "";
        }
        int slash = urlString.indexOf('/', scheme + 3);
        return slash > 0 ? urlString.substring(0, slash) : urlString;
    }

    private static String extractPath(String urlString) {
        int scheme = urlString.indexOf("://");
        if (scheme <= 0) {
            return "/";
        }
        int slash = urlString.indexOf('/', scheme + 3);
        return slash >= 0 ? urlString.substring(slash) : "/";
    }

    public static String rewriteKnownOrigin(String urlString) {
        if (urlString == null || urlString.isEmpty()) {
            return urlString;
        }
        String origin = extractOrigin(urlString);
        if (origin.isEmpty()) {
            return urlString;
        }
        OriginMapping m = ORIGIN_CACHE.get(origin);
        if (m == null) {
            return urlString;
        }
        if (System.currentTimeMillis() > m.expiresAtMs) {
            ORIGIN_CACHE.remove(origin, m);
            return urlString;
        }
        return m.targetOrigin + urlString.substring(origin.length());
    }

    public static void seedOriginMapping(String sourceOrigin, String targetOrigin, long ttlMs) {
        if (sourceOrigin == null || targetOrigin == null
                || sourceOrigin.isEmpty() || targetOrigin.isEmpty()
                || sourceOrigin.equals(targetOrigin)) {
            return;
        }
        ORIGIN_CACHE.put(sourceOrigin, new OriginMapping(targetOrigin,
                System.currentTimeMillis() + Math.max(10_000L, ttlMs)));
    }

    public static void recordRedirectOrigin(String fromUrl, String toUrl, int httpCode) {
        String fromOrigin = extractOrigin(fromUrl);
        String toOrigin = extractOrigin(toUrl);
        if (!fromOrigin.isEmpty() && !toOrigin.isEmpty() && !fromOrigin.equals(toOrigin)) {
            long ttl = (httpCode == 301 || httpCode == 308) ? PERM_REDIRECT_TTL_MS : TEMP_REDIRECT_TTL_MS;
            ORIGIN_CACHE.put(fromOrigin, new OriginMapping(toOrigin, System.currentTimeMillis() + ttl));
        }
    }

    public static void invalidateOriginMapping(String baseUrl) {
        String origin = extractOrigin(baseUrl);
        if (!origin.isEmpty()) {
            ORIGIN_CACHE.remove(origin);
            UNREACHABLE_CACHE.remove(origin);
        }
    }

    private static Object getOriginLock(String origin) {
        Object lock = ORIGIN_LOCKS.get(origin);
        if (lock != null) {
            return lock;
        }
        Object fresh = new Object();
        Object existing = ORIGIN_LOCKS.putIfAbsent(origin, fresh);
        return existing != null ? existing : fresh;
    }

    private static boolean isTemporarilyUnreachable(String origin) {
        Long until = UNREACHABLE_CACHE.get(origin);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() > until) {
            UNREACHABLE_CACHE.remove(origin, until);
            return false;
        }
        return true;
    }

    /** Resolves permanent/mirror redirects once (HEAD then fallback GET) and caches the target origin. */
    public String resolveCanonicalBase(String configuredBase, Map<String, String> extraHeaders) {
        String origin = extractOrigin(configuredBase);
        if (origin.isEmpty()) {
            return configuredBase;
        }
        long now = System.currentTimeMillis();
        OriginMapping cached = ORIGIN_CACHE.get(origin);
        if (cached != null && now <= cached.expiresAtMs) {
            return cached.targetOrigin;
        }
        if (isTemporarilyUnreachable(origin)) {
            return origin;
        }
        synchronized (getOriginLock(origin)) {
            OriginMapping recheck = ORIGIN_CACHE.get(origin);
            if (recheck != null && System.currentTimeMillis() <= recheck.expiresAtMs) {
                return recheck.targetOrigin;
            }
            if (isTemporarilyUnreachable(origin)) {
                return origin;
            }
            boolean[] unreachable = {false};
            String candidate = probeFinalOrigin(origin + "/", "HEAD", extraHeaders, unreachable);
            if ((candidate == null || candidate.isEmpty()) && !unreachable[0]) {
                candidate = probeFinalOrigin(origin + "/", "GET", extraHeaders, unreachable);
            }
            if (candidate != null && !candidate.isEmpty()) {
                UNREACHABLE_CACHE.remove(origin);
                if (candidate.equals(origin)) {
                    OriginMapping prev = ORIGIN_CACHE.get(origin);
                    if (prev == null || System.currentTimeMillis() > prev.expiresAtMs) {
                        ORIGIN_CACHE.put(origin, new OriginMapping(
                                origin, System.currentTimeMillis() + TEMP_REDIRECT_TTL_MS));
                    }
                }
                return candidate;
            }
            if (unreachable[0]) {
                UNREACHABLE_CACHE.put(origin, System.currentTimeMillis() + UNREACHABLE_TTL_MS);
            }
            return origin;
        }
    }

    private String probeFinalOrigin(String startUrl, String method, Map<String, String> extraHeaders,
                                    boolean[] unreachable) {
        String current = startUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(PROBE_CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(PROBE_READ_TIMEOUT_MS);
                conn.setRequestMethod(method);
                conn.setRequestProperty("User-Agent", USER_AGENT);
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
                if ("GET".equals(method)) {
                    conn.setRequestProperty("Range", "bytes=0-0");
                }
                String curOrigin = extractOrigin(current);
                if (!curOrigin.isEmpty()) {
                    conn.setRequestProperty("Referer", curOrigin + "/");
                }
                if (extraHeaders != null) {
                    for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                        String k = e.getKey();
                        if (!"Referer".equalsIgnoreCase(k) && !"Origin".equalsIgnoreCase(k)) {
                            conn.setRequestProperty(k, e.getValue());
                        }
                    }
                }
                int code = conn.getResponseCode();
                if (isRedirectCode(code)) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) {
                        return extractOrigin(current);
                    }
                    String next = new URL(new URL(current), loc.trim()).toExternalForm();
                    recordRedirectOrigin(current, next, code);
                    recordRedirectOrigin(startUrl, next, code);
                    current = next;
                    continue;
                }
                if ("HEAD".equals(method) && (code == 405 || code == 403 || code == 501)) {
                    String moved = extractOrigin(current);
                    if (!moved.isEmpty() && !moved.equals(extractOrigin(startUrl))) {
                        seedOriginMapping(extractOrigin(startUrl), moved, PERM_REDIRECT_TTL_MS);
                        return moved;
                    }
                    return null;
                }
                String resolved = extractOrigin(current);
                if (!resolved.isEmpty() && !resolved.equals(extractOrigin(startUrl))) {
                    seedOriginMapping(extractOrigin(startUrl), resolved, PERM_REDIRECT_TTL_MS);
                }
                return resolved;
            } catch (Exception e) {
                if (hop == 0 && unreachable != null && isUnreachableException(e)) {
                    unreachable[0] = true;
                }
                return null;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return extractOrigin(current);
    }

    private static boolean isUnreachableException(Exception e) {
        return e instanceof SocketTimeoutException
                || e instanceof ConnectException
                || e instanceof UnknownHostException
                || e instanceof NoRouteToHostException;
    }

    private static boolean isRedirectCode(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private String request(String method, String urlString, String bodyData, String contentType,
                           boolean apiCall, Map<String, String> extraHeaders) throws IOException {
        String originalOrigin = extractOrigin(urlString);
        String currentUrl = rewriteKnownOrigin(urlString);
        boolean usedCachedRewrite = !currentUrl.equals(urlString);
        String currentMethod = method;
        String currentBody = bodyData;

        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(currentUrl);
                String curOrigin = extractOrigin(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestMethod(currentMethod);
                conn.setRequestProperty("User-Agent", USER_AGENT);
                conn.setRequestProperty("Accept-Encoding", "gzip, deflate");
                conn.setRequestProperty("Connection", "keep-alive");
                conn.setRequestProperty("Accept", apiCall
                        ? "application/json, text/plain, */*"
                        : "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
                conn.setRequestProperty("Referer",
                        currentUrl.startsWith(BASE_URL) ? (BASE_URL + "/") : (curOrigin + "/"));

                if (currentUrl.startsWith(BASE_URL)) {
                    String cookies = cookieStore.buildCookieHeader();
                    if (!cookies.isEmpty()) {
                        conn.setRequestProperty("Cookie", cookies);
                    }
                    if (apiCall) {
                        conn.setRequestProperty("X-MM-Request", "MultiMovies");
                        String csrf = !cachedCsrf.isEmpty() ? cachedCsrf : cookieStore.getCookie("mm_user_csrf");
                        if (!csrf.isEmpty()) {
                            conn.setRequestProperty("X-CSRF-Token", csrf);
                        }
                    }
                }
                if (extraHeaders != null) {
                    for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                        String key = e.getKey();
                        String val = e.getValue();
                        // Keep Referer/Origin aligned when redirected to a mirror domain.
                        if (!curOrigin.equals(originalOrigin)
                                && ("Referer".equalsIgnoreCase(key) || "Origin".equalsIgnoreCase(key))
                                && val != null && val.startsWith(originalOrigin)) {
                            val = curOrigin + val.substring(originalOrigin.length());
                        }
                        conn.setRequestProperty(key, val);
                    }
                }

                if (currentBody != null) {
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type",
                            contentType != null ? contentType : "application/json; charset=UTF-8");
                    byte[] bytes = currentBody.getBytes(StandardCharsets.UTF_8);
                    conn.setFixedLengthStreamingMode(bytes.length);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(bytes);
                    }
                }

                int code = conn.getResponseCode();
                if (currentUrl.startsWith(BASE_URL)) {
                    cookieStore.saveFromResponse(conn);
                }

                if (isRedirectCode(code)) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) {
                        throw new IOException("HTTP " + code + " redirect missing Location");
                    }
                    String nextUrl = new URL(url, loc.trim()).toExternalForm();
                    recordRedirectOrigin(currentUrl, nextUrl, code);
                    if (!originalOrigin.isEmpty()) {
                        recordRedirectOrigin(originalOrigin, nextUrl, code);
                    }
                    if ("POST".equals(currentMethod) && code != 307 && code != 308) {
                        // Preserve POST when mirror domain redirects same endpoint path (e.g. .bond/ -> .lat/).
                        boolean sameEndpointMirror = !extractOrigin(nextUrl).equals(curOrigin)
                                && extractPath(nextUrl).equals(extractPath(currentUrl));
                        if (!sameEndpointMirror) {
                            currentMethod = "GET";
                            currentBody = null;
                        }
                    }
                    currentUrl = nextUrl;
                    continue;
                }

                InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String body = readStream(stream, conn.getContentEncoding());
                if (code >= 400) {
                    if (usedCachedRewrite) {
                        ORIGIN_CACHE.remove(originalOrigin);
                        usedCachedRewrite = false;
                        currentUrl = urlString;
                        currentMethod = method;
                        currentBody = bodyData;
                        continue;
                    }
                    String msg = "HTTP " + code;
                    if (apiCall && body.startsWith("{")) {
                        try {
                            JSONObject err = new JSONObject(body);
                            String serverMsg = err.optString("message", err.optString("error", ""));
                            if (!serverMsg.isEmpty()) {
                                msg = serverMsg;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    throw new IOException(msg);
                }
                return body;
            } catch (IOException e) {
                if (usedCachedRewrite) {
                    ORIGIN_CACHE.remove(originalOrigin);
                    usedCachedRewrite = false;
                    currentUrl = urlString;
                    currentMethod = method;
                    currentBody = bodyData;
                    continue;
                }
                throw e;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        throw new IOException("Too many redirects");
    }

    private static String readStream(InputStream raw, String encoding) throws IOException {
        if (raw == null) {
            return "";
        }
        InputStream in;
        if ("gzip".equalsIgnoreCase(encoding)) {
            in = new GZIPInputStream(raw);
        } else if ("deflate".equalsIgnoreCase(encoding)) {
            in = new InflaterInputStream(raw);
        } else {
            in = raw;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder(16384);
            char[] buf = new char[8192];
            int n;
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            return sb.toString();
        }
    }
}
