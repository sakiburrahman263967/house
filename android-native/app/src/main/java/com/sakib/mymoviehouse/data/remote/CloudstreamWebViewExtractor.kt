package com.sakib.mymoviehouse.data.remote

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream

data class WebViewExtractedLink(
    val url: String,
    val referer: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Local headless WebView-based stream extractor for CloudStream embeds / JS-protected pages.
 * Captures .m3u8, .mpd, .mp4, .mkv, .webm media requests intercepted during page load
 * while blocking known ad/tracker URLs via [AdBlockHostList].
 */
object CloudstreamWebViewExtractor {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isInitialized(): Boolean = appContext != null

    private val videoRegex = Regex(
        "\\.(m3u8|mpd|mp4|mkv|webm)(\\?.*|#.*)?$",
        RegexOption.IGNORE_CASE,
    )

    private fun isCandidateMediaUrl(url: String): Boolean {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        if (AdBlockHostList.isAdOrTrackerUrl(url)) return false
        val lower = url.lowercase()
        if (lower.endsWith(".jpg") || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".js") || lower.endsWith(".css")) {
            return false
        }
        return videoRegex.containsMatchIn(url) ||
            lower.contains("/master.m3u8") ||
            lower.contains("/index.m3u8") ||
            lower.contains("/playlist.m3u8") ||
            lower.contains("mime=application/x-mpegurl") ||
            lower.contains("mime=video/mp4")
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun extractVideoLinks(
        pageUrl: String,
        referer: String? = null,
        timeoutMs: Long = 10_000L,
    ): List<WebViewExtractedLink> {
        val ctx = appContext ?: return emptyList()
        if (pageUrl.isBlank()) return emptyList()

        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                val result = CompletableDeferred<List<WebViewExtractedLink>>()
                val found = LinkedHashMap<String, WebViewExtractedLink>()

                fun recordCandidate(url: String, headers: Map<String, String>) {
                    if (!isCandidateMediaUrl(url)) return
                    val mergedHeaders = buildMap {
                        putAll(headers)
                        if (!referer.isNullOrBlank()) put("Referer", referer)
                    }
                    synchronized(found) {
                        found.putIfAbsent(
                            url,
                            WebViewExtractedLink(
                                url = url,
                                referer = referer ?: pageUrl,
                                headers = mergedHeaders,
                            )
                        )
                    }
                    if (!result.isCompleted && (url.contains(".m3u8", true) || url.contains(".mp4", true))) {
                        result.complete(synchronized(found) { found.values.toList() })
                    }
                }

                val webView = WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.setSupportMultipleWindows(false)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.userAgentString = Film1kExtractor.CHROME_UA

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (AdBlockHostList.isAdOrTrackerUrl(reqUrl)) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            recordCandidate(reqUrl, request?.requestHeaders.orEmpty())
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.evaluateJavascript(
                                """
                                (function() {
                                  var urls = [];
                                  document.querySelectorAll('video, video source, source').forEach(function(el) {
                                    var s = el.currentSrc || el.src || el.getAttribute('data-src') || '';
                                    if (s && s.indexOf('http') === 0) urls.push(s);
                                  });
                                  return urls.join('|');
                                })();
                                """.trimIndent()
                            ) { raw ->
                                val cleaned = raw?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                                cleaned.split('|').forEach { domUrl ->
                                    recordCandidate(domUrl.trim(), emptyMap())
                                }
                            }
                            view?.postDelayed({
                                if (!result.isCompleted) {
                                    result.complete(synchronized(found) { found.values.toList() })
                                }
                            }, 2_200L)
                        }
                    }

                    val loadHeaders = buildMap {
                        if (!referer.isNullOrBlank()) put("Referer", referer)
                    }
                    loadUrl(pageUrl, loadHeaders)
                }

                try {
                    result.await()
                } finally {
                    runCatching {
                        webView.stopLoading()
                        webView.destroy()
                    }
                }
            }
        } ?: emptyList()
    }
}
