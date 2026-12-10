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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** Host, path, HTML-sanitizer, VAST stripper, and JS popup/ad blocker across all embeds. */
public final class AdBlocker {

    private static final String[] BLOCKED_HOSTS = {
            "adsboosters.xyz",
            "big-bathroom.com",
            "stokedroster.cfd",
            "remrevote.com",
            "mysmartprice.com",
            "4rabet.com",
            "4rabet.in",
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
            "jwpltx.com",
            "theajack.github.io"
    };

    private static final String[] BLOCKED_HOST_TOKENS = {
            "4rabet",
            "1win",
            "1xbet",
            "mostbet",
            "melbet",
            "parimatch",
            "adsboosters",
            "big-bathroom",
            "stokedroster",
            "remrevote",
            "mysmartprice",
            "popunder",
            "adsterra",
            "monetag",
            "propeller",
            "exoclick"
    };

    private static final Pattern P_DISABLE_DEVTOOL_INLINE = Pattern.compile(
            "(?is)<script[^>]*>(?:(?!</script>).)*?DisableDevtool(?:(?!</script>).)*?</script>");
    private static final Pattern P_GTAG_INLINE = Pattern.compile(
            "(?is)<script[^>]*>(?:(?!</script>).)*?(?:googletagmanager\\.com|gtag\\s*\\()(?:(?!</script>).)*?</script>");
    private static final Pattern P_HTML_SCRIPT = Pattern.compile(
            "(?is)<script[^>]+src=[\"'][^\"']*(?:agl002|manivaemeus|seenproof|statsfilm|goodpics|"
                    + "stokedroster|remrevote|adsboosters|big-bathroom|mc\\.yandex|disable-devtool|"
                    + "googletagmanager|cloudflareinsights|adsterra|popads|popcash|monetag|"
                    + "admaven|effectivegatecpm|highperformanceformat)[^\"']*[\"'][^>]*>.*?</script>");

    private static final Pattern P_AD_POP_VAR = Pattern.compile(
            "(?i)(?:window\\.)?_adPopunderUrl\\s*=\\s*[\"'][^\"']*[\"']\\s*;?");
    private static final Pattern P_VH_VAST_VAR = Pattern.compile(
            "(?i)(var\\s+)?(VH_VAST_URL|VH_DIRECT_VIDEO|VH_DIRECT_AD)\\s*=\\s*[\"'][^\"']*[\"']\\s*;?");
    private static final Pattern P_VH_AD_ENABLED = Pattern.compile(
            "(?i)(var\\s+)?VH_AD_ENABLED\\s*=\\s*[\"']1[\"']\\s*;?");

    private static final String EARLY_AD_CSS =
            "<style id=\"mm-adblock-css\">"
                    + "#adPreroll,#adClickMask,#adVideo,.ad-badge,.ad-overlay,.pop-overlay,#bdAdHud,"
                    + ".mm-ad-slot,[data-ad-slot],ins.adsbygoogle,.jw-flag-ads .jw-skip,"
                    + "a[target=\"_blank\"][style*=\"position:fixed\"],a[target=\"_blank\"][style*=\"position: fixed\"]"
                    + "{display:none!important;visibility:hidden!important;pointer-events:none!important;"
                    + "width:0!important;height:0!important;opacity:0!important;z-index:-9999!important;}"
                    + "</style>";

    private static final String EARLY_HEAD_GUARD_JS =
            EARLY_AD_CSS
                    + "<script>(function(){"
                    + "try{"
                    + "var lockConst=function(k,v){try{Object.defineProperty(window,k,{get:function(){return v;},set:function(){},configurable:true});}catch(e){window[k]=v;}};"
                    + "lockConst('_adPopunderUrl','');"
                    + "lockConst('_clickEventUrlFo',{});"
                    + "lockConst('VH_AD_ENABLED','0');"
                    + "lockConst('VH_VAST_URL','');"
                    + "lockConst('VH_DIRECT_VIDEO','');"
                    + "lockConst('VH_DIRECT_AD','');"
                    + "var noopFalse=function(){return false;};"
                    + "var noopNull=function(){return null;};"
                    + "lockConst('cvTriggerDirectAd',noopFalse);"
                    + "lockConst('cvFireDirectAd',noopFalse);"
                    + "lockConst('triggerAdPop',noopFalse);"
                    + "try{Object.defineProperty(window,'open',{value:noopNull,writable:false,configurable:true});}catch(e){window.open=noopNull;}"
                    + "window.alert=function(){};"
                    + "window.confirm=noopFalse;"
                    + "window.prompt=noopNull;"
                    + "function isAdUrl(u){"
                    + "if(!u)return false;var s=String(u).toLowerCase();"
                    + "return s.indexOf('agl002')!==-1||s.indexOf('seenproof')!==-1||s.indexOf('statsfilm')!==-1||"
                    + "s.indexOf('manivaemeus')!==-1||s.indexOf('goodpics')!==-1||s.indexOf('doubleclick')!==-1||"
                    + "s.indexOf('imasdk.googleapis')!==-1||s.indexOf('popunder')!==-1||s.indexOf('sp_event=impression')!==-1||"
                    + "s.indexOf('stokedroster')!==-1||s.indexOf('remrevote')!==-1||s.indexOf('big-bathroom')!==-1||"
                    + "s.indexOf('adsboosters')!==-1||s.indexOf('mysmartprice')!==-1||s.indexOf('4rabet')!==-1;"
                    + "}"
                    + "try{"
                    + "var origClick=HTMLAnchorElement.prototype.click;"
                    + "HTMLAnchorElement.prototype.click=function(){"
                    + "var t=(this.getAttribute('target')||'').toLowerCase();"
                    + "var h=(this.getAttribute('href')||'').toLowerCase();"
                    + "var sameOrigin=true;"
                    + "try{if(h&&h.indexOf('http')===0){sameOrigin=new URL(h,location.href).host===location.host;}}catch(eU){}"
                    + "if(t==='_blank'||!sameOrigin||isAdUrl(h)){return;}"
                    + "return origClick.apply(this,arguments);"
                    + "};"
                    + "}catch(eA){}"
                    + "window.addEventListener('click',function(ev){"
                    + "try{var t=ev.target;if(!t)return;"
                    + "if(t.id==='adClickMask'||t.id==='adPreroll'||t.id==='adVideo'){ev.preventDefault();ev.stopImmediatePropagation();return false;}"
                    + "var a=t.closest?t.closest('a'):null;"
                    + "if(a){var tg=(a.getAttribute('target')||'').toLowerCase();var hr=a.getAttribute('href')||'';"
                    + "if(tg==='_blank'||isAdUrl(hr)){ev.preventDefault();ev.stopImmediatePropagation();return false;}}"
                    + "}catch(ec){}"
                    + "},true);"
                    + "window.addEventListener('message',function(ev){"
                    + "if(ev&&ev.data&&(ev.data.type==='vh_popunder'||ev.data==='vh_popunder')){"
                    + "try{ev.stopImmediatePropagation();}catch(em){}"
                    + "}"
                    + "},true);"
                    + "if(window.fetch){var rf=window.fetch;window.fetch=function(res){if(isAdUrl(res&&res.url?res.url:res)){return Promise.resolve(new Response('',{status:204}));}return rf.apply(this,arguments);};}"
                    + "if(window.XMLHttpRequest){var ro=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){if(isAdUrl(u)){this.__mmBlocked=true;}return ro.apply(this,arguments);};var rs=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(){if(this.__mmBlocked){return;}return rs.apply(this,arguments);};}"
                    + "}catch(e){}"
                    + "})();</script>";

    public static final String EMBED_CLEAN_JS =
            "(function(){"
                    + "try{"
                    + "window._adPopunderUrl='';window._clickEventUrlFo={};"
                    + "window.VH_AD_ENABLED='0';window.VH_VAST_URL='';window.VH_DIRECT_VIDEO='';window.VH_DIRECT_AD='';"
                    + "window.cvTriggerDirectAd=function(){return false;};"
                    + "window.cvFireDirectAd=function(){return false;};"
                    + "window.triggerAdPop=function(){return false;};"
                    + "window.open=function(){return null;};"
                    + "window.alert=function(){};window.confirm=function(){return false;};window.prompt=function(){return null;};"
                    + "function cleanAds(){"
                    + "try{var av=document.getElementById('adVideo');if(av){av.pause();av.removeAttribute('src');av.load();}}catch(ev){}"
                    + "var sels=['#adPreroll','#adClickMask','.mm-ad-slot','[data-ad-slot]','ins.adsbygoogle','.ad-overlay','.pop-overlay',"
                    + "'#bdAdHud','.jw-flag-ads .jw-skip','.jw-flag-ads .jw-icon-skip',"
                    + "'a[target=\"_blank\"][href*=\"doubleclick\"]','a[href*=\"seenproof\"]','a[href*=\"agl002\"]',"
                    + "'a[href*=\"goodpics\"]','a[href*=\"4rabet\"]','a[href*=\"big-bathroom\"]','a[href*=\"mysmartprice\"]',"
                    + "'iframe[src*=\"agl002\"]','iframe[src*=\"ads\"]','iframe[src*=\"stokedroster\"]','script[src*=\"stokedroster\"]','script[src*=\"remrevote\"]'];"
                    + "for(var i=0;i<sels.length;i++){var els=document.querySelectorAll(sels[i]);"
                    + "for(var j=els.length-1;j>=0;j--){if(els[j].parentNode)els[j].parentNode.removeChild(els[j]);}}"
                    + "}cleanAds();"
                    + "if(!window.__mmCleanTimer){window.__mmCleanTimer=setInterval(cleanAds,1000);}"
                    + "}catch(e){}"
                    + "})();";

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
            for (String token : BLOCKED_HOST_TOKENS) {
                if (h.contains(token)) {
                    return true;
                }
            }
        }
        String full = uri.toString().toLowerCase(Locale.US);
        return full.contains("/popunder")
                || full.contains("adsboosters")
                || full.contains("big-bathroom")
                || full.contains("stokedroster")
                || full.contains("remrevote")
                || full.contains("mysmartprice")
                || full.contains("disable-devtool")
                || full.contains("sp_event=impression")
                || full.contains("sp_campaign_id=")
                || (full.endsWith(".xml") && (full.contains("/v/") || full.contains("vast")));
    }

    public static boolean shouldInterceptDocument(Uri uri, Map<String, String> reqHeaders,
                                                  boolean isMainFrame) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.US) : "";
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return false;
        }
        String path = uri.getPath() != null ? uri.getPath().toLowerCase(Locale.US) : "";
        if (path.endsWith(".m3u8") || path.endsWith(".ts") || path.endsWith(".m4s")
                || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".webm")
                || path.endsWith(".js") || path.endsWith(".css") || path.endsWith(".json")
                || path.endsWith(".vtt") || path.endsWith(".srt") || path.endsWith(".txt")
                || path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg")
                || path.endsWith(".webp") || path.endsWith(".gif") || path.endsWith(".svg")
                || path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ico")) {
            return false;
        }
        String secDest = headerIgnoreCase(reqHeaders, "Sec-Fetch-Dest").toLowerCase(Locale.US);
        if (!secDest.isEmpty()) {
            return "iframe".equals(secDest) || "document".equals(secDest);
        }
        if (isMainFrame) {
            return true;
        }
        String accept = headerIgnoreCase(reqHeaders, "Accept").toLowerCase(Locale.US);
        return accept.contains("text/html");
    }

    /**
     * Fetches GET document requests cleanly and strips ad scripts/VAST/popups when Content-Type is HTML.
     * Non-HTML streams (e.g. HLS manifests if routed here) are passed through without double-fetching.
     */
    public static WebResourceResponse interceptAndSanitizeHtml(String urlString, Map<String, String> reqHeaders,
                                                              String fallbackReferer) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(9000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", HttpClient.USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "gzip, deflate");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            String referer = headerIgnoreCase(reqHeaders, "Referer");
            if (referer.isEmpty()) {
                referer = fallbackReferer;
            }
            if (!referer.isEmpty()) {
                conn.setRequestProperty("Referer", referer);
            }
            String cookie = CookieManager.getInstance().getCookie(urlString);
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }

            int code = conn.getResponseCode();
            for (Map.Entry<String, java.util.List<String>> h : conn.getHeaderFields().entrySet()) {
                if ("set-cookie".equalsIgnoreCase(h.getKey()) && h.getValue() != null) {
                    for (String sc : h.getValue()) {
                        CookieManager.getInstance().setCookie(urlString, sc);
                    }
                }
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc != null && !loc.trim().isEmpty()) {
                    Uri nextUri = Uri.parse(new URL(url, loc.trim()).toExternalForm());
                    if (isBlocked(nextUri)) {
                        return emptyResponse();
                    }
                }
                // Let Chromium follow benign redirects cleanly so document base URL updates properly.
                return null;
            }
            if (code != 200) {
                conn.disconnect();
                return null;
            }

            String ctype = conn.getContentType();
            String mime = "text/html";
            if (ctype != null) {
                int semi = ctype.indexOf(';');
                mime = (semi > 0 ? ctype.substring(0, semi) : ctype).trim().toLowerCase(Locale.US);
            }
            if (!mime.contains("html")) {
                InputStream passRaw = conn.getInputStream();
                String enc = conn.getContentEncoding();
                InputStream passIn = "gzip".equalsIgnoreCase(enc) ? new GZIPInputStream(passRaw)
                        : ("deflate".equalsIgnoreCase(enc) ? new InflaterInputStream(passRaw) : passRaw);
                return new WebResourceResponse(mime.isEmpty() ? "application/octet-stream" : mime,
                        "UTF-8", passIn);
            }

            InputStream raw = conn.getInputStream();
            String enc = conn.getContentEncoding();
            InputStream in = "gzip".equalsIgnoreCase(enc) ? new GZIPInputStream(raw)
                    : ("deflate".equalsIgnoreCase(enc) ? new InflaterInputStream(raw) : raw);
            StringBuilder sb = new StringBuilder(32768);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = br.read(buf)) != -1) {
                    sb.append(buf, 0, n);
                }
            }
            conn.disconnect();

            String html = stripAdsAndPopups(sb.toString());
            return new WebResourceResponse("text/html", "UTF-8",
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) {
            if (conn != null) {
                conn.disconnect();
            }
            return null;
        }
    }

    public static String stripAdsAndPopups(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        String out = html;
        out = P_HTML_SCRIPT.matcher(out).replaceAll("");
        out = P_DISABLE_DEVTOOL_INLINE.matcher(out).replaceAll("");
        out = P_GTAG_INLINE.matcher(out).replaceAll("");
        out = P_AD_POP_VAR.matcher(out).replaceAll("_adPopunderUrl='';");
        out = P_VH_VAST_VAR.matcher(out).replaceAll("var $2=\"\";");
        out = P_VH_AD_ENABLED.matcher(out).replaceAll("var VH_AD_ENABLED=\"0\";");
        out = out.replaceAll("(?is)window\\.onpopstate\\s*=\\s*function\\s*\\([^)]*\\)\\s*\\{[^}]*goodpics[^}]*\\};?",
                "window.onpopstate=null;");
        out = out.replaceAll("var\\s+_clickEventUrlFo\\s*=", "var _disabledClickFo=");
        out = out.replace("new HDVBPlayer(",
                "new (function(O){return function(c){try{window._clickEventUrlFo={};if(c&&typeof c==='object'){delete c.rek;c.vast=0;c.prerolls=0;c.midrolls=0;c.banner=0;}}catch(e){}return new O(c);};}(HDVBPlayer))(");
        out = out.replace("jwplayer('player').setup(setupOpts)",
                "(function(){try{if(typeof ADS==='object'&&ADS){ADS.tag='';ADS.preroll=0;ADS.interval_min=0;}if(typeof setupOpts==='object'&&setupOpts){delete setupOpts.advertising;}}catch(e){}return jwplayer('player').setup(setupOpts);})()");

        Matcher headM = Pattern.compile("(?i)<head[^>]*>").matcher(out);
        if (headM.find()) {
            int pos = headM.end();
            out = out.substring(0, pos) + EARLY_HEAD_GUARD_JS + out.substring(pos);
        } else {
            out = EARLY_HEAD_GUARD_JS + out;
        }
        return out;
    }

    private static String headerIgnoreCase(Map<String, String> headers, String target) {
        if (headers == null || target == null) {
            return "";
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(target) && e.getValue() != null) {
                return e.getValue();
            }
        }
        return "";
    }

    public static WebResourceResponse emptyResponse() {
        WebResourceResponse response = new WebResourceResponse(
                "text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        response.setStatusCodeAndReasonPhrase(204, "No Content");
        return response;
    }
}
