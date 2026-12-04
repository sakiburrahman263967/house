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

data class WebViewExtractedLink(
    val url: String,
    val referer: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Local headless WebView-based stream extractor for CloudStream embeds / JS-protected pages.
 * Captures .m3u8, .mpd, .mp4, .mkv, .ts media requests intercepted during page load.
 */
object CloudstreamWebViewExtractor {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private val videoRegex = Regex(
        "\\.(m3u8|mpd|mp4|mkv|webm|ts)(\\?.*)?$",
        RegexOption.IGNORE_CASE,
    )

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

                val webView = WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (videoRegex.containsMatchIn(reqUrl) ||
                                reqUrl.contains("/master.m3u8", true) ||
                                reqUrl.contains("/index.m3u8", true)
                            ) {
                                val headers = buildMap {
                                    putAll(request?.requestHeaders.orEmpty())
                                    if (!referer.isNullOrBlank()) put("Referer", referer)
                                }
                                synchronized(found) {
                                    found.putIfAbsent(
                                        reqUrl,
                                        WebViewExtractedLink(
                                            url = reqUrl,
                                            referer = referer ?: pageUrl,
                                            headers = headers,
                                        )
                                    )
                                }
                                if (!result.isCompleted && (reqUrl.contains(".m3u8", true) || reqUrl.contains(".mp4", true))) {
                                    result.complete(synchronized(found) { found.values.toList() })
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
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
