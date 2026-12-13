package com.sakib.mymoviehouse.ui.components

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sakib.mymoviehouse.embed.INTERACTION_JS
import com.sakib.mymoviehouse.embed.MediaKind
import com.sakib.mymoviehouse.embed.SNIFFER_JS
import com.sakib.mymoviehouse.embed.classifyMedia
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.util.AppLogger
import java.net.URL

/**
 * Manual fallback dialog (Stage 15 §6) — NOT a separate section.
 *
 * Shown when automatic resolution ends in Timeout/CaptchaOrBotCheck. Opens
 * the embed page full-screen with the same sniffing capture as the hidden
 * resolver (`SNIFFER_JS` + `INTERACTION_JS`, request interception, header
 * capture). The user completes any captcha and presses play; as soon as a
 * real media URL is captured the dialog closes itself and playback/download
 * continues via [onMediaCaptured]. A Close button is always visible.
 *
 * `blob:` URLs are never returned. DRM/captcha signals are reported through
 * [onSignal] so the caller can show the real reason instead of failing
 * silently.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ManualResolveDialog(
    pageUrl: String,
    headers: Map<String, String> = emptyMap(),
    title: String = "Open and press play",
    onMediaCaptured: (mediaUrl: String, kind: MediaKind, capturedHeaders: Map<String, String>) -> Unit,
    onSignal: (signal: String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var isLoading by remember(pageUrl) { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { view ->
                runCatching {
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.removeAllViews()
                    view.destroy()
                }
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(GlassColors.Black)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GlassColors.Charcoal)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = GlassColors.Pearl)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = GlassColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        text = "Complete any check, then press play. This closes automatically when the stream is found.",
                        color = GlassColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 2,
                    )
                }
                if (isLoading) {
                    CircularProgressIndicator(
                        color = GlassColors.Silver,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.setAllowFileAccess(false)
                            settings.setAllowContentAccess(false)
                            settings.setAllowFileAccessFromFileURLs(false)
                            settings.setAllowUniversalAccessFromFileURLs(false)
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            @Suppress("DEPRECATION")
                            settings.setSavePassword(false)
                            settings.userAgentString = headers["User-Agent"]
                                ?: headers["user-agent"]
                                ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"

                            addJavascriptInterface(object {
                                @JavascriptInterface
                                fun capture(value: String) {
                                    if (value.length > 4096) return
                                    if (value.startsWith("blob:")) {
                                        onSignal("blob")
                                        return
                                    }
                                    val kind = classifyMedia(value) ?: return
                                    val captured = buildMap {
                                        putAll(headers)
                                        runCatching { CookieManager.getInstance().getCookie(value) }
                                            .getOrNull()
                                            ?.takeIf(String::isNotBlank)
                                            ?.let { put("Cookie", it) }
                                        runCatching { URL(pageUrl).host }
                                            .getOrNull()
                                            ?.let { put("Referer", pageUrl) }
                                    }
                                    AppLogger.streams(
                                        "manual-resolve captured host=${runCatching { URL(value).host }.getOrDefault("invalid")} kind=$kind",
                                    )
                                    onMediaCaptured(value, kind, captured)
                                }

                                @JavascriptInterface
                                fun signal(value: String) {
                                    if (value.length > 80) return
                                    onSignal(value)
                                }
                            }, "MMH")

                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val requested = request?.url?.toString().orEmpty()
                                    val lower = requested.lowercase()
                                    if (listOf("license", "widevine", "playready").any(lower::contains)) {
                                        onSignal("drm")
                                    }
                                    val kind = classifyMedia(requested)
                                    if (kind != null) {
                                        val captured = buildMap {
                                            putAll(headers)
                                            request?.requestHeaders?.forEach { (k, v) -> put(k, v) }
                                        }
                                        onMediaCaptured(requested, kind, captured)
                                    }
                                    return null
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean =
                                    request?.url?.scheme?.lowercase() !in setOf("http", "https")

                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    isLoading = false
                                    view?.evaluateJavascript(SNIFFER_JS + INTERACTION_JS, null)
                                }
                            }

                            loadUrl(pageUrl, headers)
                        }
                    },
                )
            }
        }
    }
}
