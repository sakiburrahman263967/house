package com.sakib.mymoviehouse.ui

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.jsoup.Jsoup
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val SNIFFER_JS = """
(function(){
  if (window.__mmhSnifferInstalled) return;
  window.__mmhSnifferInstalled = true;
  window.__mmhSniffed = window.__mmhSniffed || [];
  function absolute(value) { try { return new URL(value, document.baseURI).href; } catch (_) { return ''; } }
  function mediaType(url, contentType) {
    var u = (url || '').toLowerCase().split(/[?#]/)[0], c = (contentType || '').toLowerCase();
    if (['.mp4', '.m3u8', '.webm', '.mkv', '.m4v', '.mov'].some(function(ext){ return u.endsWith(ext); }) || c.indexOf('video/') === 0 || c.indexOf('application/vnd.apple.mpegurl') >= 0 || c.indexOf('application/x-mpegurl') >= 0) return 'video';
    if (['.mp3', '.m4a', '.aac', '.ogg', '.wav'].some(function(ext){ return u.endsWith(ext); }) || c.indexOf('audio/') === 0) return 'audio';
    return '';
  }
  function add(value, contentType, embed) {
    var url = absolute(value); if (!url || !/^https?:/i.test(url)) return;
    var kind = mediaType(url, contentType) || (embed ? 'embed' : ''); if (!kind) return;
    if (!window.__mmhSniffed.some(function(x){ return x.url === url; })) window.__mmhSniffed.push({url:url, kind:kind});
  }
  function scan() {
    document.querySelectorAll('video, audio, source').forEach(function(el){ add(el.currentSrc || el.src, el.type, false); });
    document.querySelectorAll('iframe, embed').forEach(function(el){
      var src = el.src || el.getAttribute('src'); if (src) add(src, '', true);
      try { if (el.contentDocument) el.contentDocument.querySelectorAll('video,audio,source').forEach(function(m){ add(m.currentSrc || m.src, m.type, false); }); } catch (_) {}
    });
  }
  var originalFetch = window.fetch;
  if (originalFetch) window.fetch = function(){
    var input = arguments[0], url = typeof input === 'string' ? input : input && input.url;
    return originalFetch.apply(this, arguments).then(function(response){ add(url, response.headers.get('content-type'), false); return response; });
  };
  var originalOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url){ this.__mmhUrl = url; return originalOpen.apply(this, arguments); };
  var originalSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function(){
    this.addEventListener('load', function(){ try { add(this.responseURL || this.__mmhUrl, this.getResponseHeader('content-type'), false); } catch (_) {} });
    return originalSend.apply(this, arguments);
  };
  scan();
  new MutationObserver(scan).observe(document.documentElement, {childList:true, subtree:true, attributes:true, attributeFilter:['src']});
})();
"""

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnifferBrowserScreen(
    onBack: () -> Unit,
    onPlayMedia: (url: String, title: String, headers: Map<String, String>, isHls: Boolean, isEmbed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sniffedUrls = remember { MutableStateFlow<List<String>>(emptyList()) }
    val urls by sniffedUrls.collectAsState()
    val detectedKinds = remember { ConcurrentHashMap<String, String>() }
    val capturedHeaders = remember { ConcurrentHashMap<String, Map<String, String>>() }
    var address by remember { mutableStateOf("https://") }
    var currentPage by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var showLinks by remember { mutableStateOf(false) }
    var showHowItWorks by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun capture(url: String, kind: String = "") {
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
            sniffedUrls.update { current -> if (url in current) current else current + url }
            if (kind.isNotBlank()) detectedKinds[url] = kind
        }
    }

    fun loadAddress(raw: String) {
        val entered = raw.trim()
        if (entered.isBlank()) return
        val candidate = if ("://" in entered) entered else "https://$entered"
        val uri = runCatching { Uri.parse(candidate) }.getOrNull()
        if (uri?.scheme !in setOf("http", "https") || uri?.host.isNullOrBlank()) {
            errorMessage = "Enter a valid HTTP or HTTPS address."
            return
        }
        errorMessage = null
        address = uri.toString()
        sniffedUrls.value = emptyList()
        detectedKinds.clear()
        capturedHeaders.clear()
        webView?.loadUrl(uri.toString())
    }

    LaunchedEffect(webView) {
        val activeWebView = webView ?: return@LaunchedEffect
        while (true) {
            delay(900)
            activeWebView.evaluateJavascript("window.__mmhSniffed || []") { result ->
                runCatching {
                    val captured = JSONArray(result.orEmpty())
                    for (i in 0 until captured.length()) {
                        val entry = captured.optJSONObject(i) ?: continue
                        capture(entry.optString("url"), entry.optString("kind"))
                    }
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize().background(GlassColors.Background)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = GlassColors.TextPrimary) }
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Web address") },
                shape = RoundedCornerShape(16.dp),
            )
            IconButton(onClick = { loadAddress(address) }) {
                Icon(Icons.Filled.Search, "Go", tint = GlassColors.AccentCyan)
            }
            IconButton(onClick = { showHowItWorks = true }) {
                Icon(Icons.Filled.Info, "How it works", tint = GlassColors.AccentCyan)
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        settings.setSupportMultipleWindows(false)
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?) =
                                super.shouldInterceptRequest(view, request).also {
                                    request?.url?.toString()?.let { requestedUrl ->
                                        val headers = request.requestHeaders.filterKeys {
                                            it.equals("Cookie", true) || it.equals("User-Agent", true) || it.equals("Referer", true) ||
                                                it.equals("Origin", true) || it.equals("Authorization", true)
                                        }
                                        val accept = request.requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty()
                                        if (SnifferMediaTypes.isMediaUrl(requestedUrl) || accept.contains("video/", true) || accept.contains("audio/", true)) {
                                            capturedHeaders[requestedUrl] = headers
                                            capture(requestedUrl, if (accept.contains("audio/", true)) "audio" else "video")
                                        }
                                    }
                                }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                loading = true
                                if (!url.isNullOrBlank()) {
                                    currentPage = url
                                    address = url
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                loading = false
                                if (!url.isNullOrBlank()) {
                                    currentPage = url
                                    address = url
                                }
                                view?.evaluateJavascript(SNIFFER_JS, null)
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val scheme = request?.url?.scheme?.lowercase(Locale.ROOT)
                                return scheme != "http" && scheme != "https"
                            }
                        }
                        webView = this
                    }
                },
                update = { view -> if (webView !== view) webView = view },
                onRelease = { it.stopLoading(); it.destroy(); webView = null },
            )
            if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center), color = GlassColors.AccentCyan)
        }

        Surface(color = GlassColors.Surface, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.VideoLibrary, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(18.dp))
                    Text("${urls.size} media links found", color = GlassColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                }
                AccentPillButton(onClick = {
                    webView?.evaluateJavascript("document.querySelectorAll('iframe,embed,video,audio,source').forEach(function(e){var u=e.currentSrc||e.src;if(u&&window.__mmhSniffed&&!window.__mmhSniffed.some(function(x){return x.url===u}))window.__mmhSniffed.push({url:u,kind:e.tagName==='IFRAME'||e.tagName==='EMBED'?'embed':'media'});});window.__mmhSniffed||[]", null)
                    showLinks = true
                }) {
                    Text("Sniff Media", color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
        }
    }

    if (showLinks) {
        ModalBottomSheet(onDismissRequest = { showLinks = false }, sheetState = sheetState) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text("Sniffed media", color = GlassColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                if (urls.isEmpty()) {
                    Text("No media detected yet. Start playback on the page or open an embedded video.", color = GlassColors.TextSecondary)
                    Spacer(Modifier.height(28.dp))
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(420.dp)) {
                        items(urls, key = { it }) { url ->
                            val detectedKind = detectedKinds[url].orEmpty()
                            val embed = detectedKind == "embed" || (!SnifferMediaTypes.isMediaUrl(url) && detectedKind.isBlank())
                            val type = if (embed) "Embed page" else SnifferMediaTypes.typeLabel(url).let {
                                if (it != "Media link") it else if (detectedKind == "audio") "Audio stream" else "Video stream"
                            }
                            Surface(color = GlassColors.SurfaceVariant, shape = RoundedCornerShape(16.dp)) {
                                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                    Text(type, color = GlassColors.AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(url, color = GlassColors.TextPrimary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = {
                                            val title = mediaTitle(url)
                                            val headers = capturedHeaders[url].orEmpty().toMutableMap().apply {
                                                if (currentPage.isNotBlank() && keys.none { it.equals("Referer", true) }) put("Referer", currentPage)
                                            }
                                            onPlayMedia(url, title, headers, SnifferMediaTypes.isHlsUrl(url), embed)
                                        }) {
                                            Icon(Icons.Filled.PlayArrow, null)
                                            Text("Play")
                                        }
                                        TextButton(onClick = {
                                            scope.launch {
                                                val directUrl = if (embed) extractDirectMedia(url, currentPage) else url
                                                if (directUrl == null) {
                                                    DownloadManager.emitSnackbar("Could not find a direct media file in this embed.")
                                                } else {
                                                    val headers = capturedHeaders[url].orEmpty().toMutableMap().apply {
                                                        if (currentPage.isNotBlank() && keys.none { it.equals("Referer", true) }) put("Referer", currentPage)
                                                        if (keys.none { it.equals("User-Agent", true) }) {
                                                            put("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                                                        }
                                                    }
                                                    val stream = ResolvedStream(
                                                        playableUrl = directUrl,
                                                        rawUrl = directUrl,
                                                        headers = headers,
                                                        isHls = SnifferMediaTypes.isHlsUrl(directUrl),
                                                        isDirect = true,
                                                        serverLabel = "Sniffer Browser",
                                                        addonLabel = "Sniffer Browser",
                                                        qualityBadge = "Unknown",
                                                    )
                                                    val item = DownloadManager.buildDownloadItem(
                                                        context = context,
                                                        stream = stream,
                                                        title = mediaTitle(directUrl),
                                                        type = "movie",
                                                        posterUrl = null,
                                                        originalPageUrl = if (embed) url else currentPage,
                                                    )
                                                    DownloadManager.enqueueDownload(context, item)
                                                    showLinks = false
                                                }
                                            }
                                        }) {
                                            Icon(Icons.Filled.Download, null)
                                            Text("Download")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHowItWorks) {
        ModalBottomSheet(onDismissRequest = { showHowItWorks = false }, sheetState = sheetState) {
            SnifferHowItWorksContent()
        }
    }

    errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            title = { Text("Invalid address") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { errorMessage = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun SnifferHowItWorksContent() {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Text("How the Sniffer Browser works", color = GlassColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "This is a built-in web browser. While you browse, it quietly watches every media file the page loads and collects the direct links for you — so you can play or download them without hunting through the page source.",
            color = GlassColors.TextSecondary,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))

        SnifferStep(
            number = "1",
            title = "Open a page",
            body = "Type any website address in the top bar and tap the search icon. The page loads inside the app's own WebView (JavaScript enabled, file access blocked).",
        )
        SnifferStep(
            number = "2",
            title = "A sniffer script is injected",
            body = "As soon as a page finishes loading, the app injects a small JavaScript sniffer into the page. It scans all <video>, <audio>, <source>, <iframe> and <embed> elements, and also hooks into the page's fetch() and XMLHttpRequest calls so dynamically loaded media is caught too. A MutationObserver keeps re-scanning whenever the page changes.",
        )
        SnifferStep(
            number = "3",
            title = "Network requests are watched too",
            body = "In parallel, the app intercepts every network request the WebView makes. If a request URL ends with a media extension (.mp4, .m3u8, .webm, .mkv, .m4v, .mov, .mp3, .m4a, .aac, .ogg, .wav) — or the request asks for video/audio — the link is captured, along with its Cookie, User-Agent, Referer, Origin and Authorization headers.",
        )
        SnifferStep(
            number = "4",
            title = "Links are collected live",
            body = "Every 900 ms the app reads the sniffer's list from the page and merges it into the counter at the bottom (\"N media links found\"). Duplicate links are ignored, and starting a new address clears the old list.",
        )
        SnifferStep(
            number = "5",
            title = "Tap \"Sniff Media\"",
            body = "The button forces one final scan of the page, then opens the \"Sniffed media\" sheet with every captured link, labelled by type (MP4 video, M3U8 video, MP3 audio, Embed page, …).",
        )
        SnifferStep(
            number = "6",
            title = "Play or Download",
            body = "Play sends the link (with its captured headers and Referer) straight to the app's MPV player. Download queues it in the Download Manager. If the link is an embed page rather than a direct file, the app first fetches the embed's HTML and extracts the real media URL from it.",
        )

        Spacer(Modifier.height(8.dp))
        Text("Tips", color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "• Some sites only reveal the real stream after you press play on the page — start playback, wait a second, then tap \"Sniff Media\".\n" +
                "• If a link is labelled \"Embed page\", it is a player page, not a file; Play opens it in the embed player, and Download digs out the direct file first.\n" +
                "• Captured headers (Cookie/Referer/User-Agent) are passed along automatically, which is what lets protected CDN links play and download correctly.",
            color = GlassColors.TextSecondary,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun SnifferStep(number: String, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(color = GlassColors.AccentCyan, shape = RoundedCornerShape(50)) {
            Text(
                number,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = GlassColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(body, color = GlassColors.TextSecondary, fontSize = 14.sp)
        }
    }
}

private fun mediaTitle(url: String): String =
    Uri.parse(url).lastPathSegment?.substringBeforeLast('.')?.replace(Regex("[-_]+"), " ")?.takeIf { it.isNotBlank() }
        ?: "Sniffed media"

private suspend fun extractDirectMedia(embedUrl: String, referer: String): String? = withContext(Dispatchers.IO) {
    if (!embedUrl.startsWith("http://", true) && !embedUrl.startsWith("https://", true)) return@withContext null
    val html = HttpClients.getString(embedUrl, headers = if (referer.isBlank()) emptyMap() else mapOf("Referer" to referer))
        ?: return@withContext null
    val doc = Jsoup.parse(html, embedUrl)
    val candidates = buildList {
        doc.select("video[src], video source[src], audio[src], audio source[src], source[src]").forEach { element ->
            element.absUrl("src").takeIf { SnifferMediaTypes.isMediaUrl(it) }?.let(::add)
        }
        Regex("(?:https?:)?//[^\\\"'\\s<>]+\\.(?:mp4|m3u8|webm|mkv|mp3|m4a)(?:\\?[^\\\"'\\s<>]*)?", RegexOption.IGNORE_CASE)
            .findAll(html).forEach { match ->
                val raw = match.value
                val absolute = if (raw.startsWith("//")) "https:$raw" else raw
                absolute.takeIf { SnifferMediaTypes.isMediaUrl(it) }?.let(::add)
            }
    }
    candidates.distinct().firstOrNull()
}
