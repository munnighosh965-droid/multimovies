package com.multimovies.app.net;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Lightweight HTTPS client with persistent cookies, gzip support, and CSRF headers. */
public class HttpClient {

    public static final String BASE_URL = "https://m1.multimovies.bar";
    public static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 15000;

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

    private String request(String method, String urlString, String bodyData, String contentType,
                           boolean apiCall, Map<String, String> extraHeaders) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("Accept", apiCall
                    ? "application/json, text/plain, */*"
                    : "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Referer", BASE_URL + "/");

            if (urlString.startsWith(BASE_URL)) {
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
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }

            if (bodyData != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        contentType != null ? contentType : "application/json; charset=UTF-8");
                byte[] bytes = bodyData.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }

            int code = conn.getResponseCode();
            if (urlString.startsWith(BASE_URL)) {
                cookieStore.saveFromResponse(conn);
            }

            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = readStream(stream, conn.getContentEncoding());
            if (code >= 400) {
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
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readStream(InputStream raw, String encoding) throws IOException {
        if (raw == null) {
            return "";
        }
        InputStream in = "gzip".equalsIgnoreCase(encoding) ? new GZIPInputStream(raw) : raw;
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
