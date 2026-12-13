package com.sakib.mymoviehouse.embed

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

object EmbedResolver {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
    private val cache = ResolverCache()
    private val semaphore = Semaphore(2)

    fun headersFor(url: String, referer: String?, supplied: Map<String, String>?): Map<String, String> {
        val result = linkedMapOf("User-Agent" to (supplied?.entries?.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: UA))
        supplied?.forEach { (key, value) -> if (key.equals("Referer", true) || key.equals("Origin", true) || key.equals("Cookie", true)) result[key] = value }
        if (referer != null && result.keys.none { it.equals("Referer", true) }) result["Referer"] = referer
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.takeIf(String::isNotBlank)?.let { result["Cookie"] = it }
        runCatching { URL(url).origin() }.getOrNull()?.let { if (result.keys.none { k -> k.equals("Origin", true) }) result["Origin"] = it }
        return result
    }

    suspend fun resolve(context: Context, pageUrl: String, referer: String? = null, headers: Map<String, String>? = null, timeoutMs: Long = 12_000): ResolveResult = semaphore.withPermit {
        val start = System.currentTimeMillis()
        val host = runCatching { URL(pageUrl).host }.getOrDefault("invalid")
        cache.get(pageUrl)?.let { log(host, "cache", "ok", start); return@withPermit ResolveResult.Success(it) }
        val requestHeaders = headersFor(pageUrl, referer, headers)
        var via = "direct"
        var stageFailure: ResolveFailure? = null
        val result = try {
            resolveStages(
                direct = { withContext(Dispatchers.IO) { (kindFor(pageUrl) ?: probe(pageUrl, requestHeaders))?.let { ResolvedMedia(pageUrl, it, requestHeaders) } } },
                html = { via = "html"; withContext(Dispatchers.IO) { extractHtml(pageUrl, requestHeaders, headers) } },
                webview = {
                    via = "webview"
                    when (val captured = hiddenResolve(context.applicationContext, pageUrl, requestHeaders, timeoutMs)) {
                        is ResolveResult.Success -> captured.media
                        is ResolveResult.Failure -> { stageFailure = captured.failure; null }
                    }
                },
            )?.let { ResolveResult.Success(it) } ?: ResolveResult.Failure(stageFailure ?: ResolveFailure.NoMediaFound)
        } catch (signal: ResolveSignalException) { ResolveResult.Failure(signal.failure) }
        catch (_: kotlinx.coroutines.TimeoutCancellationException) { ResolveResult.Failure(ResolveFailure.Timeout) }
        catch (_: java.net.UnknownHostException) { ResolveResult.Failure(ResolveFailure.NetworkError) }
        catch (_: java.io.IOException) { ResolveResult.Failure(ResolveFailure.NetworkError) }
        catch (_: Exception) { ResolveResult.Failure(ResolveFailure.NetworkError) }
        if (result is ResolveResult.Success) cache.put(pageUrl, result.media)
        log(host, via, if (result is ResolveResult.Success) "ok" else (result as ResolveResult.Failure).failure.reason, start)
        result
    }

    fun invalidate(pageUrl: String, status: Int) = cache.invalidate(pageUrl, status)
    fun normalize(url: String): String = normalizedCacheKey(url)
    fun kindFor(url: String, contentType: String = ""): MediaKind? = classifyMedia(url, contentType)

    private fun extractHtml(pageUrl: String, headers: Map<String, String>, supplied: Map<String, String>?): ResolvedMedia? {
        val connection = URL(pageUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 5000; connection.readTimeout = 7000; connection.instanceFollowRedirects = true
        headers.forEach(connection::setRequestProperty)
        connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
        val html = connection.inputStream.bufferedReader().use { it.readText().take(2_000_000) }
        val doc = Jsoup.parse(html, pageUrl)
        val candidates = (doc.select("video[src],video source[src],audio[src],audio source[src],source[src]").eachAttr("abs:src") +
            listOfNotNull(doc.selectFirst("meta[property=og:video],meta[property=og:video:url]")?.attr("content")?.let { URL(URL(pageUrl), it).toString() }) +
            Regex("(?i)[\\\"'](?:file|src)[\\\"']\\s*:\\s*[\\\"']([^\\\"']+\\.(?:m3u8|mp4|mkv|mpd)(?:\\?[^\\\"']*)?)[\\\"']").findAll(html).map { URL(URL(pageUrl), it.groupValues[1]).toString() }.toList()).distinct()
        if (botMarker(html)) throw ResolveSignalException(ResolveFailure.CaptchaOrBotCheck)
        return candidates.firstNotNullOfOrNull { candidate -> kindFor(candidate)?.let { ResolvedMedia(candidate, it, headersFor(candidate, pageUrl, supplied)) } }
    }

    private fun probe(url: String, headers: Map<String, String>): MediaKind? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000; c.requestMethod = "HEAD"
        headers.forEach(c::setRequestProperty); c.connect()
        kindFor(url, c.contentType.orEmpty()).also { c.disconnect() }
    }.getOrNull()

    private suspend fun hiddenResolve(context: Context, url: String, headers: Map<String, String>, timeoutMs: Long): ResolveResult {
        val handler = Handler(Looper.getMainLooper())
        var webView: WebView? = null
        val destroyed = AtomicBoolean(false)
        var result: ResolveResult = ResolveResult.Failure(ResolveFailure.Timeout)
        suspend fun capture(): ResolveResult = suspendCancellableCoroutine { continuation ->
            val view = WebView(context)
            webView = view
            val lock = Any()
            var best: String? = null
            var blob = false
            var drm = false
            var captcha = false
            var network = false
            var pageLoaded = false
            var settled = false
            lateinit var settle: () -> Unit
            fun finishResult() {
                val outcome = synchronized(lock) {
                    when {
                        drm -> ResolveResult.Failure(ResolveFailure.Drm)
                        captcha -> ResolveResult.Failure(ResolveFailure.CaptchaOrBotCheck)
                        best != null -> ResolveResult.Success(ResolvedMedia(best!!, kindFor(best!!)!!, headersFor(best!!, url, headers)))
                        blob -> ResolveResult.Failure(ResolveFailure.BlobOnly)
                        network -> ResolveResult.Failure(ResolveFailure.NetworkError)
                        pageLoaded -> ResolveResult.Failure(ResolveFailure.NoMediaFound)
                        else -> ResolveResult.Failure(ResolveFailure.Timeout)
                    }
                }
                if (continuation.isActive) continuation.resume(outcome)
            }
            fun markMedia(candidate: String) {
                if (candidate.length > 4096 || !(candidate.startsWith("https://") || candidate.startsWith("http://"))) return
                val kind = kindFor(candidate) ?: return
                synchronized(lock) {
                    if (best == null || (kind == MediaKind.HLS && !best!!.substringBefore('?').endsWith(".m3u8", true))) best = candidate
                    if (!settled) { settled = true; handler.postDelayed({ settle() }, 1500) }
                }
            }
            settle = { finishResult() }
            view.settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false
                setAllowFileAccess(false); setAllowContentAccess(false)
                setAllowFileAccessFromFileURLs(false); setAllowUniversalAccessFromFileURLs(false)
                javaScriptCanOpenWindowsAutomatically = false; setSupportMultipleWindows(false)
                userAgentString = UA
                @Suppress("DEPRECATION")
                setSavePassword(false)
            }
            view.webChromeClient = WebChromeClient()
            view.addJavascriptInterface(object {
                @JavascriptInterface fun capture(value: String) {
                    if (value.length > 4096) return
                    if (value.startsWith("blob:")) synchronized(lock) { blob = true } else markMedia(value)
                }
                @JavascriptInterface fun signal(value: String) {
                    if (value.length > 80) return
                    synchronized(lock) { when (value) { "blob" -> blob = true; "drm" -> drm = true; "captcha" -> captcha = true; "network" -> network = true } }
                }
            }, "MMH")
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    val requested = request?.url?.toString().orEmpty()
                    val lower = requested.lowercase()
                    if (listOf("license", "widevine", "playready").any(lower::contains)) synchronized(lock) { drm = true }
                    if (kindFor(requested) != null) markMedia(requested)
                    return null
                }
                override fun onReceivedError(v: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                    if (request?.isForMainFrame == true) synchronized(lock) { network = true }
                }
                override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean = request?.url?.scheme?.lowercase() !in setOf("http", "https")
                override fun onPageFinished(v: WebView?, loaded: String?) {
                    synchronized(lock) { pageLoaded = true }
                    v?.evaluateJavascript(SNIFFER_JS + INTERACTION_JS, null)
                }
            }
            view.loadUrl(url, headers)
            handler.postDelayed({ finishResult() }, timeoutMs)
        }
        try {
            result = withContext(Dispatchers.Main.immediate) { capture() }
            return result
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (destroyed.compareAndSet(false, true)) {
                    webView?.let { it.stopLoading(); it.loadUrl("about:blank"); it.removeAllViews(); it.destroy() }
                    webView = null
                }
            }
        }
    }

    private fun botMarker(text: String) = listOf("cf-challenge", "just a moment", "turnstile", "recaptcha", "hcaptcha").any { text.contains(it, true) }
    private fun log(host: String, via: String, result: String, start: Long) = android.util.Log.i("EMBED", "resolve host=$host via=$via result=$result ms=${System.currentTimeMillis() - start}")
    private fun URL.origin() = "$protocol://${host}${if (port == -1) "" else ":$port"}"
}

private class ResolveSignalException(val failure: ResolveFailure) : Exception()
private const val INTERACTION_JS = """
(function(){
  var selectors=['button[aria-label*=play i]','button[class*=play i]','[role=button][class*=play i]','.play-button','.vjs-big-play-button','.jw-display-icon-container','.plyr__control--overlaid','#play','.play-overlay','[data-action=play]'];
  selectors.forEach(function(s){document.querySelectorAll(s).forEach(function(e){try{e.click()}catch(_){}})});
  ['button[aria-label*=accept i]','button[id*=accept i]','button[class*=cookie i]','.cookie-accept','.consent-accept','.age-gate button','[class*=age] button','[id*=cookie] button'].forEach(function(s){document.querySelectorAll(s).forEach(function(e){try{e.click()}catch(_){}})});
  document.querySelectorAll('video').forEach(function(v){v.muted=true;v.play().catch(function(){})});
  window.scrollTo(0,document.body.scrollHeight);
  setTimeout(function(){
    try { if(/cf-challenge|just a moment|turnstile|recaptcha|hcaptcha/i.test(document.title+' '+document.documentElement.innerText)) MMH.signal('captcha'); } catch(_){}
    try { document.querySelectorAll('video,audio,source,iframe,embed').forEach(function(e){var u=e.currentSrc||e.src;if(u)MMH.capture(String(u).slice(0,4096))}); } catch(_){}
    try { var a=window.__mmhSniffed||[];a.forEach(function(x){if(x.url)MMH.capture(String(x.url).slice(0,4096))}) } catch(_){}
  },1000);
  var f=window.fetch;if(f)window.fetch=function(){return f.apply(this,arguments).then(function(r){try{r.clone().text().then(function(t){if(/EXT-X-KEY[^\\n]*(SAMPLE-AES|keyformat)/i.test(t))MMH.signal('drm')})}catch(_){}return r},function(e){MMH.signal('network');throw e})};
})();
"""
