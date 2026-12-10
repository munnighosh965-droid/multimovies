package com.multimovies.app.player;

import android.net.Uri;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.util.Locale;

/** Host, path, and script ad/popunder blocker shared by stream sniffing and embed fallback. */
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
            "yandex.ru"
    };

    public static final String EMBED_CLEAN_JS =
            "(function(){" +
            "try{" +
            "window._adPopunderUrl='';" +
            "window.open=function(){return null;};" +
            "window.alert=function(){};" +
            "window.confirm=function(){return false;};" +
            "window.prompt=function(){return null;};" +
            "function cleanAds(){" +
            "var sels=['.mm-ad-slot','[data-ad-slot]','ins.adsbygoogle','.ad-overlay','.pop-overlay','a[target=\"_blank\"][href*=\"doubleclick\"]'];" +
            "for(var i=0;i<sels.length;i++){var els=document.querySelectorAll(sels[i]);" +
            "for(var j=els.length-1;j>=0;j--){if(els[j].parentNode)els[j].parentNode.removeChild(els[j]);}}" +
            "}cleanAds();" +
            "setInterval(cleanAds,1500);" +
            "}catch(e){}" +
            "})();";

    private AdBlocker() {
    }

    public static boolean isBlocked(Uri uri) {
        if (uri == null) {
            return false;
        }
        String host = uri.getHost();
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.US);
        for (String domain : BLOCKED_HOSTS) {
            if (h.equals(domain) || h.endsWith("." + domain)) {
                return true;
            }
        }
        String full = uri.toString().toLowerCase(Locale.US);
        return full.contains("/popunder") || full.contains("adsboosters") || full.contains("big-bathroom");
    }

    public static WebResourceResponse emptyResponse() {
        WebResourceResponse response = new WebResourceResponse(
                "text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        response.setStatusCodeAndReasonPhrase(204, "No Content");
        return response;
    }
}
