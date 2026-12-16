package com.sakib.mymoviehouse.ui.browser

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

enum class BrowserMediaKind(val label: String) {
    HLS("HLS"),
    VIDEO("VIDEO"),
    AUDIO("AUDIO"),
    ADDON("ADDON"),
    PLAYLIST("M3U"),
    FILE("FILE"),
}

data class BrowserMediaItem(
    val id: String,
    val url: String,
    val title: String,
    val kind: BrowserMediaKind,
    val mimeType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val detectedAt: Long = System.currentTimeMillis(),
)

object BrowserAdBlocker {
    private val blockedHosts = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagservices.com",
        "adservice.google.com",
        "adnxs.com",
        "taboola.com",
        "outbrain.com",
        "propellerads.com",
        "propellerclick.com",
        "popads.net",
        "popcash.net",
        "exoclick.com",
        "exosrv.com",
        "juicyads.com",
        "trafficjunky.net",
        "trafficfactory.biz",
        "hilltopads.net",
        "adsterra.com",
        "adsterratools.com",
        "mgid.com",
        "revcontent.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "smartadserver.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "clarity.ms",
        "histats.com",
        "mc.yandex.ru",
        "moatads.com",
        "doubleverify.com",
        "adsafeprotected.com",
        "advertising.com",
        "adroll.com",
        "clickadu.com",
        "a-ads.com",
        "coinzilla.com",
        "admaven.com",
        "monetag.com",
        "onclickalgo.com",
        "onclickmax.com",
        "poperblocker.com",
        "adsco.re",
        "amazon-adsystem.com",
        "media.net",
        "zedo.com",
        "yieldmo.com",
        "sharethrough.com",
        "casalemedia.com",
        "bidswitch.net",
        "lijit.com",
        "3lift.com",
        "indexww.com",
        "teads.tv",
        "kargo.com",
        "spotxchange.com",
        "springserve.com",
        "adsrvr.org",
        "demdex.net",
        "krxd.net",
        "bluekai.com",
        "turn.com",
        "rlcdn.com",
        "tapad.com",
        "appsflyer.com",
        "adjust.com",
        "branch.io",
        "chartbeat.com",
        "newrelic.com",
        "bam.nr-data.net",
        "statcounter.com",
        "whos.amung.us",
        "tsyndicate.com",
        "realsrv.com",
        "syndication.realsrv.com",
        "betterbanners.org",
        "acint.net",
        "onclkds.com",
        "usrpubtrk.com",
        "pushance.com",
        "pushwhy.com",
        "highperformanceformat.com",
        "effectivegatecpm.com",
        "profitablegatecpm.com",
        "topcreativeformat.com",
        "magsrv.com",
        "adskeeper.com",
        "adskeeper.co.uk",
        "vdo.ai",
        "aniview.com",
        "connatix.com",
        "primis.tech",
        "2mdn.net",
        "google-analytics.com",
        "googletagmanager.com",
        "connect.facebook.net",
        "acscdn.com",
        "dtscout.com",
        "bnmla.com",
        "bngpt.com",
        "ad-maven.com",
        "adexchangeclear.com",
        "adnium.com",
        "adspyglass.com",
        "juicyads.net",
        "ero-advertising.com",
        "plugrush.com",
        "tsyndicate.com",
        "adtelligent.com",
        "vidazoo.com",
        "serverbid.com",
        "rubiconproject.com",
        "yandex.ru",
        "addthis.com",
        "sharethis.com",
        "disqus.com",
        "histats.com",
    )

    private val blockedPathTokens = listOf(
        "/pagead/",
        "/adserver/",
        "/popunder",
        "popunder.js",
        "adblock_detect",
        "/ads/vast",
        "preroll_ad",
        "/advert",
        "/ad_banner",
        "/pop.js",
        "/popup.js",
        "vast.xml",
    )

    private val essentialThirdPartyHosts = listOf(
        "gstatic.com",
        "googleapis.com",
        "youtube.com",
        "ytimg.com",
        "googlevideo.com",
        "jsdelivr.net",
        "cdnjs.cloudflare.com",
        "unpkg.com",
        "github.githubassets.com",
        "challenges.cloudflare.com",
        "hcaptcha.com",
        "recaptcha.net",
    )

    fun isAdHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (h.isEmpty()) return false
        if (blockedHosts.contains(h)) return true
        return blockedHosts.any { blocked -> h.endsWith(".$blocked") }
    }

    fun shouldBlock(url: String, pageHost: String?, customRules: List<String>): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()

        // Custom whitelist rules (@@domain) take precedence
        for (raw in customRules) {
            val rule = raw.trim()
            if (rule.startsWith("@@")) {
                val target = rule.removePrefix("@@").removePrefix("||").trimEnd('^').lowercase(Locale.ROOT)
                if (target.isNotBlank() && lower.contains(target)) return false
            }
        }

        // Custom block rules
        for (raw in customRules) {
            val rule = raw.trim()
            if (rule.isBlank() || rule.startsWith("!") || rule.startsWith("@@")) continue
            if (rule.startsWith("||")) {
                val domain = rule.removePrefix("||").substringBefore('^').substringBefore('/').lowercase(Locale.ROOT)
                if (domain.isNotBlank() && (host == domain || host.endsWith(".$domain"))) return true
            } else {
                val pattern = rule.trimEnd('^').lowercase(Locale.ROOT)
                if (pattern.isNotBlank() && lower.contains(pattern)) return true
            }
        }

        if (isAdHost(host)) return true
        if (blockedPathTokens.any { lower.contains(it) }) return true

        val isSameOrigin = !pageHost.isNullOrBlank() &&
            (host == pageHost.lowercase(Locale.ROOT) || host.endsWith(".${pageHost.lowercase(Locale.ROOT)}"))

        if (!isSameOrigin) {
            val isEssentialHost = essentialThirdPartyHosts.any { safe ->
                host == safe || host.endsWith(".$safe")
            }
            if (!isEssentialHost) {
                val isScriptOrAd = lower.substringBefore('?').endsWith(".js") ||
                    lower.contains("/ads/") ||
                    lower.contains("/ad/") ||
                    lower.contains("banner") ||
                    lower.contains("tracker") ||
                    lower.contains("analytics") ||
                    lower.contains("popunder") ||
                    lower.contains("telemetry") ||
                    lower.contains("pixel")
                if (isScriptOrAd) return true
            }
        }
        return false
    }

    fun shouldBlockNavigation(url: String, pageHost: String?, customRules: List<String>): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (isAdHost(host)) return true
        if (blockedPathTokens.any { lower.contains(it) }) return true
        for (raw in customRules) {
            val rule = raw.trim()
            if (rule.isBlank() || rule.startsWith("!") || rule.startsWith("@@")) continue
            if (rule.startsWith("||")) {
                val domain = rule.removePrefix("||").substringBefore('^').substringBefore('/').lowercase(Locale.ROOT)
                if (domain.isNotBlank() && (host == domain || host.endsWith(".$domain"))) return true
            }
        }
        val isSameOrigin = !pageHost.isNullOrBlank() &&
            (host == pageHost.lowercase(Locale.ROOT) || host.endsWith(".${pageHost.lowercase(Locale.ROOT)}"))
        return !isSameOrigin && (lower.contains("popunder") || lower.contains("/adserver/"))
    }

    fun emptyWebResourceResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    const val COSMETIC_ADBLOCK_JS = """
        (function(){
          function injectStyle() {
            if (!document.getElementById('__mmh_ad_cosmetic')) {
              var st = document.createElement('style');
              st.id = '__mmh_ad_cosmetic';
              st.textContent = [
                'ins.adsbygoogle',
                '[id^="google_ads"]',
                '[id^="div-gpt-ad"]',
                '[class*="ad-banner"]',
                '[class*="popup-ad"]',
                '[class*="adsbox"]',
                '[class*="ad-overlay"]',
                '[class*="popunder"]',
                '[id*="popunder"]',
                '[id*="ad_overlay"]',
                '.exo-ipp-container',
                '.ad-container',
                '.ads-wrapper',
                'ytd-ad-slot-renderer',
                'ytd-banner-promo-renderer',
                'ytm-promoted-sparkles-web-renderer',
                'iframe[src*="doubleclick"]',
                'iframe[src*="googlesyndication"]',
                'iframe[src*="exoclick"]',
                'iframe[src*="popads"]',
                'iframe[src*="adsterra"]',
                'iframe[src*="magsrv"]',
                'iframe[src*="realsrv"]',
                'a[href*="doubleclick.net"]',
                'a[href*="adsterra"]',
                'a[href*="exoclick"]'
              ].join(',') + '{ display: none !important; visibility: hidden !important; pointer-events: none !important; width: 0 !important; height: 0 !important; }';
              (document.head || document.documentElement).appendChild(st);
            }
          }
          injectStyle();
          if (!window.__mmhAdObserver && document.documentElement && window.MutationObserver) {
            window.__mmhAdObserver = new MutationObserver(function(){ injectStyle(); });
            window.__mmhAdObserver.observe(document.documentElement, { childList: true, subtree: true });
          }
          if (!window.__mmhPopupPatched) {
            window.__mmhPopupPatched = true;
            var origOpen = window.open;
            window.open = function(u) {
              if (!u) return null;
              var s = String(u).toLowerCase();
              if (s.indexOf('pop') !== -1 || s.indexOf('ad') !== -1 || s.indexOf('track') !== -1 || s.indexOf('click') !== -1 || s.indexOf('banner') !== -1) {
                return null;
              }
              return origOpen ? origOpen.apply(window, arguments) : null;
            };
          }
        })();
    """

    fun nightModeScript(enabled: Boolean): String = if (enabled) {
        """
        (function(){
          var st2 = document.getElementById('__mmh_light_mode');
          if (st2 && st2.parentNode) st2.parentNode.removeChild(st2);
          var st = document.getElementById('__mmh_night_mode');
          if (!st) {
            st = document.createElement('style');
            st.id = '__mmh_night_mode';
            st.textContent = 'html{color-scheme:dark !important;filter:invert(0.92) hue-rotate(180deg) !important;background:#111 !important;}' +
              'img,video,canvas,svg,picture,iframe,[style*="background-image"]{filter:invert(1) hue-rotate(180deg) !important;}';
            (document.head || document.documentElement).appendChild(st);
          }
        })();
        """.trimIndent()
    } else {
        """
        (function(){
          var st = document.getElementById('__mmh_night_mode');
          if (st && st.parentNode) st.parentNode.removeChild(st);
          var st2 = document.getElementById('__mmh_light_mode');
          if (!st2) {
            st2 = document.createElement('style');
            st2.id = '__mmh_light_mode';
            st2.textContent = 'html{color-scheme:light !important;filter:none !important;background-color:#ffffff !important;}' +
              'body{background-color:#ffffff;color:#111111;}';
            (document.head || document.documentElement).appendChild(st2);
          }
        })();
        """.trimIndent()
    }
}

object BrowserMediaSniffer {
    private val hlsExtensions = listOf(".m3u8")
    private val playlistExtensions = listOf(".m3u")
    private val videoExtensions = listOf(".mp4", ".mkv", ".webm", ".m4v", ".mov", ".avi", ".flv", ".mpd")
    private val audioExtensions = listOf(".mp3", ".m4a", ".aac", ".ogg", ".flac", ".wav")
    private val archiveFileExtensions = listOf(".zip", ".rar", ".7z", ".apk", ".pdf", ".torrent", ".srt", ".ass", ".vtt")

    private val ignoredExtensions = listOf(
        ".ts", ".m4s", ".key", ".css", ".js", ".woff", ".woff2", ".ttf", ".otf",
        ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico", ".bmp",
    )

    fun shouldIgnoreSegmentOrStatic(url: String): Boolean {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return ignoredExtensions.any { cleanPath.endsWith(it) }
    }

    fun classifyUrl(url: String, mimeType: String? = null): BrowserMediaKind? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        val cleanPath = trimmed.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()

        if (ignoredExtensions.any { cleanPath.endsWith(it) } &&
            !mime.startsWith("video/") &&
            !mime.startsWith("audio/") &&
            !mime.contains("mpegurl")
        ) {
            return null
        }

        if (cleanPath.endsWith("/manifest.json") || cleanPath.endsWith("manifest.json")) {
            return BrowserMediaKind.ADDON
        }
        if (hlsExtensions.any { cleanPath.endsWith(it) } ||
            mime.contains("application/vnd.apple.mpegurl") ||
            mime.contains("application/x-mpegurl")
        ) {
            return BrowserMediaKind.HLS
        }
        if (playlistExtensions.any { cleanPath.endsWith(it) } || mime.contains("audio/x-mpegurl")) {
            return BrowserMediaKind.PLAYLIST
        }
        if (videoExtensions.any { cleanPath.endsWith(it) } ||
            mime.startsWith("video/") ||
            mime.contains("application/dash+xml")
        ) {
            return BrowserMediaKind.VIDEO
        }
        if (audioExtensions.any { cleanPath.endsWith(it) } || mime.startsWith("audio/")) {
            return BrowserMediaKind.AUDIO
        }
        if (archiveFileExtensions.any { cleanPath.endsWith(it) }) {
            return BrowserMediaKind.FILE
        }
        return null
    }

    fun captureHeaders(url: String, pageUrl: String?, userAgent: String?): Map<String, String> {
        val map = linkedMapOf<String, String>()
        runCatching {
            val cm = CookieManager.getInstance()
            val urlCookie = cm.getCookie(url)
            val pageCookie = if (!pageUrl.isNullOrBlank()) cm.getCookie(pageUrl) else null
            val mergedCookie = listOfNotNull(
                urlCookie?.takeIf { it.isNotBlank() },
                pageCookie?.takeIf { it.isNotBlank() && it != urlCookie },
            ).joinToString("; ").trim()
            if (mergedCookie.isNotBlank()) {
                map["Cookie"] = mergedCookie
            }
        }
        if (!pageUrl.isNullOrBlank() &&
            (pageUrl.startsWith("http://", ignoreCase = true) || pageUrl.startsWith("https://", ignoreCase = true))
        ) {
            map["Referer"] = pageUrl
            runCatching {
                val u = Uri.parse(pageUrl)
                val scheme = u.scheme
                val authority = u.encodedAuthority
                if (!scheme.isNullOrBlank() && !authority.isNullOrBlank()) {
                    map["Origin"] = "$scheme://$authority"
                }
            }
        }
        if (!userAgent.isNullOrBlank()) {
            map["User-Agent"] = userAgent
        }
        return map
    }

    fun guessTitle(
        url: String,
        pageTitle: String? = null,
        contentDisposition: String? = null,
        mimeType: String? = null,
    ): String {
        val guessed = runCatching {
            URLUtil.guessFileName(url, contentDisposition, mimeType)
        }.getOrNull()?.trim().orEmpty()

        val cleanPageTitle = pageTitle?.trim()?.takeIf {
            it.isNotBlank() && !it.equals("Home", ignoreCase = true) && !it.startsWith("http")
        }

        if (guessed.isNotBlank() &&
            !guessed.equals("downloadfile.bin", ignoreCase = true) &&
            !guessed.equals("index.html", ignoreCase = true) &&
            !guessed.equals("master.m3u8", ignoreCase = true) &&
            !guessed.equals("playlist.m3u8", ignoreCase = true) &&
            !guessed.equals("manifest.json", ignoreCase = true)
        ) {
            return guessed.substringBeforeLast('.').ifBlank { guessed }
        }
        return cleanPageTitle ?: guessed.ifBlank {
            Uri.parse(url).host ?: "Browser Media"
        }
    }
}
