package com.multimovies.app.player;

import android.net.Uri;
import android.webkit.CookieManager;
import android.webkit.WebResourceResponse;

import com.multimovies.app.net.HttpClient;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Host, path, HTML-sanitizer, and JS popup/ad blocker for embed playback. */
public final class AdBlocker {

    private static final String[] BLOCKED_HOSTS = {
            "adsboosters.xyz",
            "big-bathroom.com",
            "googletagmanager.com",
            "google-analytics.com",
            "analytics.google.com",
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "adservice.google.com",
            "imasdk.googleapis.com",
            "popads.net",
            "popcash.net",
            "propellerads.com",
            "propellerclick.com",
            "onclickads.net",
            "onclickalerts.com",
            "adsterra.com",
            "adsterranet.com",
            "hilltopads.net",
            "exoclick.com",
            "exosrv.com",
            "juicyads.com",
            "trafficjunky.net",
            "trafficstars.com",
            "realsrv.com",
            "tsyndicate.com",
            "mgid.com",
            "revcontent.com",
            "taboola.com",
            "outbrain.com",
            "zedo.com",
            "adnxs.com",
            "criteo.com",
            "casalemedia.com",
            "pubmatic.com",
            "rubiconproject.com",
            "openx.net",
            "smartadserver.com",
            "serving-sys.com",
            "adcolony.com",
            "applovin.com",
            "ironsrc.com",
            "vungle.com",
            "chartboost.com",
            "inmobi.com",
            "startapp.com",
            "mopub.com",
            "amazon-adsystem.com",
            "unityads.unity3d.com",
            "histats.com",
            "mc.yandex.ru",
            "yandex.ru",
            "yandex.net",
            "acscdn.com",
            "highperformanceformat.com",
            "effectivegatecpm.com",
            "admaven.com",
            "monetag.com",
            "whos.amung.us",
            "agl002.online",
            "seenproof.com",
            "statsfilm.com",
            "manivaemeus.com",
            "goodpics.net",
            "cloudflareinsights.com",
            "jwpltx.com"
    };

    private static final String EARLY_HEAD_GUARD_JS =
            "<script>(function(){" +
            "try{" +
            "window._adPopunderUrl='';" +
            "window._clickEventUrlFo={};" +
            "var noop=function(){return null;};" +
            "try{Object.defineProperty(window,'open',{value:noop,writable:false,configurable:true});}catch(e){window.open=noop;}" +
            "window.alert=function(){};" +
            "window.confirm=function(){return false;};" +
            "window.prompt=function(){return null;};" +
            "try{" +
            "var origClick=HTMLAnchorElement.prototype.click;" +
            "HTMLAnchorElement.prototype.click=function(){" +
            "var t=(this.getAttribute('target')||'').toLowerCase();" +
            "var h=(this.getAttribute('href')||'').toLowerCase();" +
            "if(t==='_blank'||h.indexOf('agl002')!==-1||h.indexOf('seenproof')!==-1||h.indexOf('goodpics')!==-1){return;}" +
            "return origClick.apply(this,arguments);" +
            "};" +
            "}catch(eA){}" +
            "function isAdUrl(u){" +
            "if(!u)return false;var s=String(u).toLowerCase();" +
            "return s.indexOf('agl002')!==-1||s.indexOf('seenproof')!==-1||s.indexOf('statsfilm')!==-1||" +
            "s.indexOf('manivaemeus')!==-1||s.indexOf('goodpics')!==-1||s.indexOf('doubleclick')!==-1||" +
            "s.indexOf('imasdk.googleapis')!==-1||s.indexOf('popunder')!==-1||s.indexOf('sp_event=impression')!==-1;" +
            "}" +
            "if(window.fetch){var rf=window.fetch;window.fetch=function(res){if(isAdUrl(res&&res.url?res.url:res)){return Promise.resolve(new Response('',{status:204}));}return rf.apply(this,arguments);};}" +
            "if(window.XMLHttpRequest){var ro=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){if(isAdUrl(u)){this.__mmBlocked=true;}return ro.apply(this,arguments);};var rs=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(){if(this.__mmBlocked){return;}return rs.apply(this,arguments);};}" +
            "}catch(e){}" +
            "})();</script>";

    public static final String EMBED_CLEAN_JS =
            "(function(){" +
            "try{" +
            "window._adPopunderUrl='';" +
            "window._clickEventUrlFo={};" +
            "window.open=function(){return null;};" +
            "window.alert=function(){};" +
            "window.confirm=function(){return false;};" +
            "window.prompt=function(){return null;};" +
            "function cleanAds(){" +
            "var sels=['.mm-ad-slot','[data-ad-slot]','ins.adsbygoogle','.ad-overlay','.pop-overlay'," +
            "'#bdAdHud','.jw-flag-ads .jw-skip','.jw-flag-ads .jw-icon-skip'," +
            "'a[target=\"_blank\"][href*=\"doubleclick\"]','a[href*=\"seenproof\"]','a[href*=\"agl002\"]'," +
            "'a[href*=\"goodpics\"]','a[href*=\"4rabet\"]','iframe[src*=\"agl002\"]','iframe[src*=\"ads\"]'];" +
            "for(var i=0;i<sels.length;i++){var els=document.querySelectorAll(sels[i]);" +
            "for(var j=els.length-1;j>=0;j--){if(els[j].parentNode)els[j].parentNode.removeChild(els[j]);}}" +
            "}cleanAds();" +
            "setInterval(cleanAds,1200);" +
            "}catch(e){}" +
            "})();";

    private AdBlocker() {
    }

    public static boolean isBlocked(Uri uri) {
        if (uri == null) {
            return false;
        }
        String host = uri.getHost();
        if (host != null) {
            String h = host.toLowerCase(Locale.US);
            for (String domain : BLOCKED_HOSTS) {
                if (h.equals(domain) || h.endsWith("." + domain)) {
                    return true;
                }
            }
        }
        String full = uri.toString().toLowerCase(Locale.US);
        return full.contains("/popunder")
                || full.contains("adsboosters")
                || full.contains("big-bathroom")
                || full.contains("disable-devtool")
                || full.contains("sp_event=impression")
                || full.contains("sp_campaign_id=")
                || (full.endsWith(".xml") && (full.contains("/v/") || full.contains("vast")));
    }

    public static boolean shouldSanitizeMainFrame(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        String l = url.toLowerCase(Locale.US);
        return l.contains("bollydrive.")
                || l.contains("movienation.")
                || l.contains("salov447hev.")
                || l.contains("/play/tt");
    }

    /** Strips ad scripts, VAST configs, pausebanners, endtags, and click-hijack trackers before JS runs. */
    public static WebResourceResponse sanitizeMainFrameHtml(String urlString, Map<String, String> reqHeaders,
                                                            String fallbackReferer) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", HttpClient.USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            String referer = reqHeaders != null ? reqHeaders.get("Referer") : null;
            if (referer == null || referer.isEmpty()) {
                referer = fallbackReferer;
            }
            if (referer != null && !referer.isEmpty()) {
                conn.setRequestProperty("Referer", referer);
            }
            String cookie = CookieManager.getInstance().getCookie(urlString);
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }

            int code = conn.getResponseCode();
            if (code != 200) {
                return null;
            }
            String ctype = conn.getContentType();
            if (ctype != null && !ctype.toLowerCase(Locale.US).contains("text/html")) {
                return null;
            }

            InputStream raw = conn.getInputStream();
            InputStream in = "gzip".equalsIgnoreCase(conn.getContentEncoding()) ? new GZIPInputStream(raw) : raw;
            StringBuilder sb = new StringBuilder(32768);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = br.read(buf)) != -1) {
                    sb.append(buf, 0, n);
                }
            }
            String html = stripAdsAndPopups(sb.toString());
            return new WebResourceResponse("text/html", "UTF-8",
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static String stripAdsAndPopups(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        String out = html;
        // Drop known ad / popunder / anti-devtools external script tags cleanly
        out = out.replaceAll("(?is)<script[^>]+src=[\"'][^\"']*(?:agl002|manivaemeus|seenproof|statsfilm|goodpics|mc\\.yandex|disable-devtool|googletagmanager|cloudflareinsights)[^\"']*[\"'][^>]*>\\s*</script>", "");
        // Strip MovieNation back-button redirect trap (goodpics.net)
        out = out.replaceAll("(?is)window\\.onpopstate\\s*=\\s*function\\s*\\([^)]*\\)\\s*\\{[^}]*goodpics[^}]*\\};?", "window.onpopstate=null;");
        // Strip HDVBPlayer rek ads and click tracking map
        out = out.replaceAll("var\\s+_clickEventUrlFo\\s*=", "var _disabledClickFo=");
        out = out.replace("new HDVBPlayer(",
                "new (function(O){return function(c){try{window._clickEventUrlFo={};if(c&&typeof c==='object'){delete c.rek;c.vast=0;c.prerolls=0;c.midrolls=0;c.banner=0;}}catch(e){}return new O(c);};}(HDVBPlayer))(");
        // Strip BollyDrive R2 JWPlayer VAST/VPAID advertising block while preserving returned jw instance
        out = out.replace("jwplayer('player').setup(setupOpts)",
                "(function(){try{if(typeof ADS==='object'&&ADS){ADS.tag='';ADS.preroll=0;ADS.interval_min=0;}if(typeof setupOpts==='object'&&setupOpts){delete setupOpts.advertising;}}catch(e){}return jwplayer('player').setup(setupOpts);})()");

        // Inject early runtime guard before any script executes
        String lower = out.toLowerCase(Locale.US);
        int headIdx = lower.indexOf("<head>");
        if (headIdx != -1) {
            int pos = headIdx + 6;
            out = out.substring(0, pos) + EARLY_HEAD_GUARD_JS + out.substring(pos);
        } else {
            out = EARLY_HEAD_GUARD_JS + out;
        }
        return out;
    }

    public static WebResourceResponse emptyResponse() {
        WebResourceResponse response = new WebResourceResponse(
                "text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        response.setStatusCodeAndReasonPhrase(204, "No Content");
        return response;
    }
}
