package com.sakib.mymoviehouse.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Message
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.sakib.mymoviehouse.data.remote.AdBlockHostList
import com.sakib.mymoviehouse.data.remote.Film1kExtractor
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import com.sakib.mymoviehouse.util.AppLogger
import java.io.ByteArrayInputStream

/**
 * Hardened WebView fallback for third-party embeds:
 * - Blocks multiple windows / popups (setSupportMultipleWindows=false + onCreateWindow=false)
 * - Blocks ad/tracker requests using [AdBlockHostList]
 * - Blocks off-host navigation redirects unless user explicitly taps a non-ad link
 * - Injects CSS/JS to hide fixed/fullscreen ad overlays, mute autoplay ads, and auto-tap play once
 * - Always keeps "Open in browser" and "Try next source" accessible so screen is never blank or ad-locked
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CleanEmbedWebView(
    url: String,
    headers: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier,
    onTryNextSource: (() -> Unit)? = null,
    onProgressChanged: ((Int) -> Unit)? = null,
    onLoadingStateChanged: ((Boolean) -> Unit)? = null,
    onDirectMediaCaptured: ((mediaUrl: String, mediaHeaders: Map<String, String>) -> Unit)? = null,
    lightTheme: Boolean = false,
) {
    val palette = PlayerDesignTokens.palette(lightTheme)
    val context = LocalContext.current
    var loadProgress by remember(url) { mutableIntStateOf(0) }
    var pageError by remember(url) { mutableStateOf<String?>(null) }
    var lastLoadedKey by remember { mutableStateOf("") }
    val reportedMediaUrls = remember(url) { hashSetOf<String>() }

    val openInBrowser: () -> Unit = {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.setSupportMultipleWindows(false)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.userAgentString = headers["User-Agent"]
                        ?: headers["user-agent"]
                        ?: Film1kExtractor.CHROME_UA

                    webChromeClient = object : WebChromeClient() {
                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?,
                        ): Boolean {
                            AppLogger.streams("CleanEmbedWebView blocked popup window host=${AppLogger.maskUrl(url)}")
                            return false
                        }

                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                            onProgressChanged?.invoke(newProgress)
                            if (newProgress >= 100) {
                                onLoadingStateChanged?.invoke(false)
                            }
                        }
                    }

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
                            if (onDirectMediaCaptured != null &&
                                (reqUrl.startsWith("http://", true) || reqUrl.startsWith("https://", true))
                            ) {
                                val lower = reqUrl.lowercase()
                                val isDirectMedia = Regex("\\.(m3u8|mp4|mpd|mkv|webm)(\\?.*|#.*)?$").containsMatchIn(lower) ||
                                    lower.contains("/master.m3u8") ||
                                    lower.contains("/index.m3u8") ||
                                    lower.contains("/playlist.m3u8")
                                if (isDirectMedia && synchronized(reportedMediaUrls) { reportedMediaUrls.add(reqUrl) }) {
                                    val reqHeaders = buildMap {
                                        putAll(headers)
                                        request?.requestHeaders?.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) put(k, v) }
                                        if (!containsKey("Referer")) put("Referer", url)
                                    }
                                    view?.post { onDirectMediaCaptured(reqUrl, reqHeaders) }
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            if (!(target.startsWith("http://", true) || target.startsWith("https://", true))) {
                                return true
                            }
                            if (AdBlockHostList.isAdOrTrackerUrl(target)) {
                                return true
                            }
                            val currentEmbedUrl = url
                            if (!AdBlockHostList.isSameOrSubdomain(target, currentEmbedUrl)) {
                                val userTapped = request?.hasGesture() == true
                                if (!userTapped) {
                                    AppLogger.streams(
                                        "CleanEmbedWebView blocked off-host redirect from=${AppLogger.maskUrl(currentEmbedUrl)} to=${AppLogger.maskUrl(target)}"
                                    )
                                    return true
                                }
                            }
                            return false
                        }

                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            super.onPageFinished(view, finishedUrl)
                            onLoadingStateChanged?.invoke(false)
                            view?.evaluateJavascript(AD_CLEANUP_JS, null)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                pageError = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                    ?: "Embed page failed to load"
                                onLoadingStateChanged?.invoke(false)
                            }
                        }
                    }

                    lastLoadedKey = "$url|${headers["Referer"].orEmpty()}"
                    if (headers.isNotEmpty()) {
                        loadUrl(url, headers)
                    } else {
                        loadUrl(url)
                    }
                }
            },
            update = { webView ->
                val targetKey = "$url|${headers["Referer"].orEmpty()}"
                if (targetKey != lastLoadedKey && url.startsWith("http", ignoreCase = true)) {
                    lastLoadedKey = targetKey
                    pageError = null
                    loadProgress = 0
                    onLoadingStateChanged?.invoke(true)
                    if (headers.isNotEmpty()) {
                        webView.loadUrl(url, headers)
                    } else {
                        webView.loadUrl(url)
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                color = palette.Amber,
                trackColor = palette.TrackInactive,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            )
        }

        if (loadProgress < 25 && pageError == null) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(palette.Surface.copy(alpha = 0.94f), RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    color = palette.Amber,
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.5.dp,
                )
                Text(
                    text = "Loading clean embed player...",
                    color = palette.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (pageError != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                color = palette.Surface,
                border = BorderStroke(1.dp, palette.Danger.copy(alpha = 0.65f)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Filled.ErrorOutline, null, tint = palette.Danger, modifier = Modifier.size(28.dp))
                    Text(
                        text = pageError ?: "No playable video loaded on embed page",
                        color = palette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Try the next source or open this page in your browser.",
                        color = palette.TextSecondary,
                        fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (onTryNextSource != null) {
                            Surface(
                                onClick = onTryNextSource,
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                color = palette.Amber,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.SkipNext, null, tint = palette.OnAmber, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Try next source", color = palette.OnAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Surface(
                            onClick = openInBrowser,
                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                            color = palette.SurfaceElevated,
                            border = BorderStroke(1.dp, palette.Border),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.OpenInBrowser, null, tint = palette.TextPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Open in browser", color = palette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Always-accessible floating action bar at bottom for embed fallback
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onTryNextSource != null) {
                Surface(
                    onClick = onTryNextSource,
                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                    color = palette.Amber,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Filled.SkipNext, null, tint = palette.OnAmber, modifier = Modifier.size(15.dp))
                        Text(
                            text = "Try next source",
                            color = palette.OnAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Surface(
                onClick = openInBrowser,
                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                color = palette.Surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, palette.Border),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Filled.OpenInBrowser, null, tint = palette.TextPrimary, modifier = Modifier.size(15.dp))
                    Text(
                        text = "Open in browser",
                        color = palette.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val AD_CLEANUP_JS = """
(function() {
  try {
    var styleId = 'mmh-clean-embed-style';
    if (!document.getElementById(styleId)) {
      var st = document.createElement('style');
      st.id = styleId;
      st.innerHTML = [
        'iframe[src*="ads"], iframe[src*="doubleclick"], iframe[src*="exoclick"], iframe[src*="juicyads"],',
        'iframe[src*="pop"], iframe[id*="ad"], iframe[class*="ad"],',
        '.ad-overlay, .ads-overlay, .video-ads, .ima-ad-container, .vast-blocker,',
        '[id*="popunder"], [class*="popunder"], [class*="ad-banner"], [id*="ad_banner"]',
        '{ display: none !important; visibility: hidden !important; pointer-events: none !important; }'
      ].join(' ');
      (document.head || document.documentElement).appendChild(st);
    }

    function hideAdOverlays() {
      var vw = window.innerWidth || 0;
      var vh = window.innerHeight || 0;
      var nodes = document.querySelectorAll('div, a, section, aside, iframe');
      for (var i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        if (!el || el.querySelector('video')) continue;
        var tag = (el.tagName || '').toLowerCase();
        var cs = window.getComputedStyle(el);
        if (!cs) continue;
        if (tag === 'iframe') {
          var src = (el.getAttribute('src') || '').toLowerCase();
          if (cs.position === 'fixed' || src.indexOf('ads') !== -1 || src.indexOf('doubleclick') !== -1 || src.indexOf('pop') !== -1) {
            el.style.setProperty('display', 'none', 'important');
          }
          continue;
        }
        var z = parseInt(cs.zIndex || '0', 10) || 0;
        var rect = el.getBoundingClientRect();
        var coversMost = vw > 0 && vh > 0 && rect.width >= vw * 0.7 && rect.height >= vh * 0.5;
        if ((cs.position === 'fixed' || cs.position === 'absolute') && z >= 99 && coversMost) {
          var isPlayerUi = (el.className || '').toString().toLowerCase().match(/vjs|plyr|jw-|player|control/);
          if (!isPlayerUi) {
            el.style.setProperty('display', 'none', 'important');
            el.style.setProperty('pointer-events', 'none', 'important');
          }
        }
      }
    }

    function muteAutoplayAds() {
      var vids = document.querySelectorAll('video');
      for (var i = 0; i < vids.length; i++) {
        var v = vids[i];
        var cls = ((v.className || '') + ' ' + (v.id || '')).toLowerCase();
        var isAdVid = cls.indexOf('ad') !== -1 || cls.indexOf('vast') !== -1 || (v.duration > 0 && v.duration < 45);
        if (v.autoplay || isAdVid) {
          v.muted = true;
          v.volume = 0;
        }
      }
    }

    hideAdOverlays();
    muteAutoplayAds();

    if (!window.__mmhAutoTapped) {
      window.__mmhAutoTapped = true;
      var playBtn = document.querySelector('.jw-icon-display, .vjs-big-play-button, .plyr__control--overlaid, button[aria-label*="Play" i], .play-button, #play-btn');
      if (playBtn && typeof playBtn.click === 'function') {
        playBtn.click();
      }
    }

    setTimeout(function() { hideAdOverlays(); muteAutoplayAds(); }, 1200);
    setTimeout(function() { hideAdOverlays(); muteAutoplayAds(); }, 3000);
  } catch (e) {}
})();
""".trimIndent()
