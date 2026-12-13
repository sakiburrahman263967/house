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
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

enum class MediaKind { MP4, MKV, HLS, DASH }
data class ResolvedMedia(val mediaUrl: String, val kind: MediaKind, val headers: Map<String, String>, val qualityHint: String? = null, val ttlMs: Long = 600_000)
sealed class ResolveFailure(val reason: String) {
    data object Timeout : ResolveFailure("Timeout")
    data object CaptchaOrBotCheck : ResolveFailure("Captcha or bot check")
    data object Drm : ResolveFailure("DRM-protected media")
    data object BlobOnly : ResolveFailure("Only a blob URL was detected")
    data object NoMediaFound : ResolveFailure("No media found")
    data object NetworkError : ResolveFailure("Network error")
    data object Blocked : ResolveFailure("Request blocked")
}
sealed interface ResolveResult {
    data class Success(val media: ResolvedMedia) : ResolveResult
    data class Failure(val failure: ResolveFailure) : ResolveResult
}

object EmbedResolver {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
    private val cache = ConcurrentHashMap<String, Pair<Long, ResolvedMedia>>()
    private val semaphore = kotlinx.coroutines.sync.Semaphore(2)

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
        val key = normalize(pageUrl)
        cache[key]?.takeIf { it.first > System.currentTimeMillis() }?.let {
            log(host, "cache", "ok", start); return@withPermit ResolveResult.Success(it.second)
        }
        val requestHeaders = headersFor(pageUrl, referer, headers)
        var via = "direct"
        val result = withContext(Dispatchers.IO) {
            try {
                val direct = kindFor(pageUrl) ?: probe(pageUrl, requestHeaders)
                if (direct != null) return@withContext ResolveResult.Success(ResolvedMedia(pageUrl, direct, requestHeaders))
                via = "html"
                val connection = URL(pageUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 5000; connection.readTimeout = 7000; connection.instanceFollowRedirects = true
                requestHeaders.forEach(connection::setRequestProperty)
                connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
                val html = connection.inputStream.bufferedReader().use { it.readText().take(2_000_000) }
                val doc = Jsoup.parse(html, pageUrl)
                val candidates = (doc.select("video[src],video source[src],audio[src],audio source[src],source[src]").eachAttr("abs:src") +
                    listOfNotNull(doc.selectFirst("meta[property=og:video],meta[property=og:video:url]")?.attr("content")?.let { URL(URL(pageUrl), it).toString() }) +
                    Regex("(?i)[\\\"'](?:file|src)[\\\"']\\s*:\\s*[\\\"']([^\\\"']+\\.(?:m3u8|mp4|mkv|mpd)(?:\\?[^\\\"']*)?)[\\\"']").findAll(html).map { URL(URL(pageUrl), it.groupValues[1]).toString() }.toList())
                    .distinct()
                candidates.firstNotNullOfOrNull { candidate -> kindFor(candidate)?.let { ResolvedMedia(candidate, it, headersFor(candidate, pageUrl, headers)) } }?.let { return@withContext ResolveResult.Success(it) }
                if (captcha(html)) return@withContext ResolveResult.Failure(ResolveFailure.CaptchaOrBotCheck)
                via = "webview"
                hiddenResolve(context.applicationContext, pageUrl, requestHeaders, timeoutMs)
            } catch (_: java.net.UnknownHostException) { ResolveResult.Failure(ResolveFailure.NetworkError) }
            catch (_: java.io.IOException) { ResolveResult.Failure(ResolveFailure.NetworkError) }
            catch (_: Exception) { ResolveResult.Failure(ResolveFailure.NoMediaFound) }
        }
        if (result is ResolveResult.Success) cache[key] = System.currentTimeMillis() + result.media.ttlMs to result.media
        val label = if (result is ResolveResult.Success) "ok" else (result as ResolveResult.Failure).failure.reason
        log(host, via, label, start)
        result
    }

    fun invalidate(pageUrl: String, status: Int) { if (status == 403 || status == 410) cache.remove(normalize(pageUrl)) }
    fun normalize(url: String): String = runCatching {
        val u = URL(url); val q = u.query.orEmpty().split('&').filterNot { it.substringBefore('=').lowercase() in setOf("token", "expires", "expiry", "exp", "signature") }.sorted().joinToString("&")
        "${u.protocol}://${u.host}${if (u.port == -1) "" else ":${u.port}"}${u.path}" + if (q.isEmpty()) "" else "?$q"
    }.getOrDefault(url)
    fun kindFor(url: String, contentType: String = ""): MediaKind? {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val type = contentType.lowercase()
        return when { path.endsWith(".m3u8") || "mpegurl" in type -> MediaKind.HLS; path.endsWith(".mpd") || "dash+xml" in type -> MediaKind.DASH; path.endsWith(".mkv") -> MediaKind.MKV; path.endsWith(".mp4") || "video/" in type -> MediaKind.MP4; else -> null }
    }
    private fun probe(url: String, headers: Map<String, String>): MediaKind? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection; c.connectTimeout = 3000; c.readTimeout = 3000; c.requestMethod = "HEAD"; headers.forEach(c::setRequestProperty); c.connect()
        kindFor(url, c.contentType.orEmpty()).also { c.disconnect() }
    }.getOrNull()
    private suspend fun hiddenResolve(context: Context, url: String, headers: Map<String, String>, timeoutMs: Long): ResolveResult {
        val found = suspendCancellableCoroutine { cont ->
            Handler(Looper.getMainLooper()).post {
                val view = WebView(context)
                var chosen: String? = null; var blob = false; var drm = false
                fun finish() { if (cont.isActive) cont.resume(Triple(chosen, blob, drm)) }
                view.settings.javaScriptEnabled = true; view.settings.domStorageEnabled = true; view.settings.mediaPlaybackRequiresUserGesture = false
                view.settings.allowFileAccess = false; view.settings.allowContentAccess = false; view.settings.javaScriptCanOpenWindowsAutomatically = false; view.settings.setSupportMultipleWindows(false)
                view.webChromeClient = WebChromeClient()
                view.addJavascriptInterface(object { @JavascriptInterface fun found(value: String) { if (value.length < 4096 && value.startsWith("https://")) { if (kindFor(value) != null && chosen == null) chosen = value } else if (value.startsWith("blob:")) blob = true } }, "MMH")
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView?, r: WebResourceRequest?): android.webkit.WebResourceResponse? {
                        val u = r?.url?.toString().orEmpty(); if (u.contains("license", true) || u.contains("widevine", true) || u.contains("playready", true)) drm = true
                        if (kindFor(u) != null && chosen == null) { chosen = u; Handler(Looper.getMainLooper()).postDelayed({ finish() }, 1500) }
                        return null
                    }
                    override fun onPageFinished(v: WebView?, loaded: String?) {
                        v?.evaluateJavascript("(function(){function s(){document.querySelectorAll('video,audio,source,iframe,embed').forEach(function(e){var u=e.currentSrc||e.src;if(u)MMH.found(String(u).slice(0,4095));});}s();new MutationObserver(s).observe(document.documentElement,{childList:true,subtree:true,attributes:true});document.querySelectorAll('video').forEach(function(v){v.muted=true;v.play().catch(function(){});});window.scrollTo(0,document.body.scrollHeight);})()", null)
                    }
                }
                view.loadUrl(url, headers)
                cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { view.stopLoading(); view.loadUrl("about:blank"); view.removeAllViews(); view.destroy() } }
                Handler(Looper.getMainLooper()).postDelayed({ finish(); view.stopLoading(); view.loadUrl("about:blank"); view.removeAllViews(); view.destroy() }, timeoutMs)
            }
        }
        return when { found.first != null -> ResolveResult.Success(ResolvedMedia(found.first!!, kindFor(found.first!!)!!, headersFor(found.first!!, url, headers))); found.third -> ResolveResult.Failure(ResolveFailure.Drm); found.second -> ResolveResult.Failure(ResolveFailure.BlobOnly); else -> ResolveResult.Failure(ResolveFailure.Timeout) }
    }
    private fun captcha(html: String) = listOf("cf-challenge", "just a moment", "turnstile", "recaptcha", "hcaptcha").any { html.contains(it, true) }
    private fun log(host: String, via: String, result: String, start: Long) = android.util.Log.i("EMBED", "resolve host=$host via=$via result=$result ms=${System.currentTimeMillis() - start}")
    private fun URL.origin() = "$protocol://${host}${if (port == -1) "" else ":$port"}"
}

private suspend inline fun <T> kotlinx.coroutines.sync.Semaphore.withPermit(crossinline action: suspend () -> T): T {
    acquire(); return try { action() } finally { release() }
}
