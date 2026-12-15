package com.sakib.mymoviehouse.ui.browser

import androidx.compose.animation.core.animateFloat
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.embed.SNIFFER_JS
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private data class BrowserTabState(
    val id: String = "tab_${UUID.randomUUID().toString().take(8)}",
    val title: String = "Home",
    val url: String = ABOUT_HOME,
    val isIncognito: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val blockedAdsCount: Int = 0,
    val sniffedMedia: List<BrowserMediaItem> = emptyList(),
    val consoleLogs: List<String> = emptyList(),
)

private data class PendingBrowserDownload(
    val url: String,
    val suggestedTitle: String,
    val mimeType: String,
    val pageUrl: String,
    val headers: Map<String, String>,
)

private enum class BrowserModalSheet {
    NONE,
    TABS,
    MENU,
    MEDIA,
    BOOKMARKS,
    HISTORY,
    USERSCRIPTS,
    SETTINGS,
    DEVTOOLS,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InAppBrowserScreen(
    initialUrl: String? = null,
    onBack: () -> Unit,
    onPlayMedia: (url: String, title: String, headers: Map<String, String>, preferMpv: Boolean) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenAddons: () -> Unit,
    onOpenAppHome: () -> Unit = onBack,
) {
    val context = LocalContext.current
    remember(context) {
        BrowserStore.init(context)
        true
    }

    val settings by BrowserStore.settings.collectAsStateWithLifecycle()
    val bookmarks by BrowserStore.bookmarks.collectAsStateWithLifecycle()
    val history by BrowserStore.history.collectAsStateWithLifecycle()
    val userscripts by BrowserStore.userscripts.collectAsStateWithLifecycle()
    val latestSettings by rememberUpdatedState(settings)

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val defaultWebViewUa = remember(context) {
        runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
    }

    val startUrl = remember(initialUrl) {
        val raw = initialUrl?.trim().orEmpty()
        if (raw.isBlank()) ABOUT_HOME else BrowserStore.resolveSearchOrUrl(raw, settings.searchEngineId)
    }

    val tabs = remember {
        mutableStateListOf(
            BrowserTabState(
                title = if (startUrl == ABOUT_HOME) "Home" else startUrl,
                url = startUrl,
            ),
        )
    }
    val activeTabIndexState = remember { mutableIntStateOf(0) }
    var activeTabIndex by activeTabIndexState
    val activeTab = tabs.getOrElse(activeTabIndex) { tabs.first() }
    val webViews = remember { mutableMapOf<String, WebView>() }
    val tabUrlMap = remember { ConcurrentHashMap<String, String>() }
    val tabDesktopMap = remember { ConcurrentHashMap<String, Boolean>() }
    val settingsSnapshotRef = remember { java.util.concurrent.atomic.AtomicReference(settings) }
    settingsSnapshotRef.set(settings)
    tabs.forEach { t ->
        tabUrlMap[t.id] = t.url
        tabDesktopMap[t.id] = t.isDesktopMode
    }

    var activeModal by remember { mutableStateOf(BrowserModalSheet.NONE) }
    var isAddressEditing by remember { mutableStateOf(false) }
    var addressInput by remember(activeTab.id, activeTab.url) {
        mutableStateOf(if (activeTab.url == ABOUT_HOME) "" else activeTab.url)
    }

    // Find in page
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findMatchSummary by remember { mutableStateOf("0/0") }

    // Pending download confirmation
    var pendingDownload by remember { mutableStateOf<PendingBrowserDownload?>(null) }
    var pendingExternalPromptUrl by remember { mutableStateOf<String?>(null) }

    // Fullscreen HTML5 video state
    var fullscreenCustomView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    // DevTools / View source
    var devPageSource by remember { mutableStateOf("") }

    // File chooser for <input type="file">
    var fileUploadCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        fileUploadCallback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        fileUploadCallback = null
    }

    // Read aloud TextToSpeech
    var isTtsSpeaking by remember { mutableStateOf(false) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }

    fun speakTextAloud(text: String) {
        val clean = text.trim().take(12000)
        if (clean.isBlank()) {
            DownloadManager.emitSnackbar("No readable text found on this page")
            return
        }
        val existing = ttsEngine
        if (existing != null) {
            existing.stop()
            isTtsSpeaking = true
            existing.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "mmh_browser_tts")
            return
        }
        var created: TextToSpeech? = null
        created = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                created?.language = Locale.getDefault()
                created?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post { isTtsSpeaking = true }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { isTtsSpeaking = false }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { isTtsSpeaking = false }
                    }
                })
                mainHandler.post {
                    isTtsSpeaking = true
                    created?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "mmh_browser_tts")
                }
            } else {
                mainHandler.post {
                    isTtsSpeaking = false
                    DownloadManager.emitSnackbar("Text-to-Speech unavailable on this device")
                }
            }
        }
        ttsEngine = created
    }

    fun stopTts() {
        runCatching { ttsEngine?.stop() }
        isTtsSpeaking = false
    }

    fun updateTab(tabId: String, transform: (BrowserTabState) -> BrowserTabState) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx >= 0) {
            tabs[idx] = transform(tabs[idx])
        }
    }

    fun applyWebSettingsTo(wv: WebView, tab: BrowserTabState, s: BrowserSettingsState) {
        runCatching {
            val ws = wv.settings
            ws.javaScriptEnabled = s.javaScriptEnabled
            ws.domStorageEnabled = true
            ws.databaseEnabled = !tab.isIncognito
            @Suppress("DEPRECATION")
            ws.saveFormData = false
            ws.loadWithOverviewMode = true
            ws.useWideViewPort = true
            ws.builtInZoomControls = true
            ws.displayZoomControls = false
            ws.mediaPlaybackRequiresUserGesture = false
            ws.allowFileAccess = false
            ws.allowContentAccess = true
            ws.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            ws.setSupportMultipleWindows(true)
            ws.javaScriptCanOpenWindowsAutomatically = !s.popupGuardEnabled
            ws.userAgentString = BrowserStore.resolveUserAgent(s, tab.isDesktopMode, defaultWebViewUa)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ws.isAlgorithmicDarkeningAllowed = s.forceDarkMode
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                ws.forceDark = if (s.forceDarkMode) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
            }
            wv.setBackgroundColor(if (s.forceDarkMode) android.graphics.Color.BLACK else android.graphics.Color.WHITE)

            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
        }
    }

    fun injectPageEnhancements(wv: WebView, tabId: String, pageUrl: String) {
        val s = latestSettings
        if (!s.javaScriptEnabled) return

        // 1. Sniffer + bridge forwarder
        wv.evaluateJavascript(SNIFFER_JS, null)
        wv.evaluateJavascript(
            """
            (function(){
              if (window.__mmhBridgeTimer) return;
              window.__mmhLastPushedCount = 0;
              window.__mmhBridgeTimer = setInterval(function(){
                try {
                  var list = window.__mmhSniffed || [];
                  if (list.length > window.__mmhLastPushedCount && window.MMHBrowser) {
                    for (var i = window.__mmhLastPushedCount; i < list.length; i++) {
                      var item = list[i];
                      if (item && item.url) window.MMHBrowser.onSniffed(item.url, item.kind || 'video');
                    }
                    window.__mmhLastPushedCount = list.length;
                  }
                } catch(_) {}
              }, 900);
            })();
            """.trimIndent(),
            null,
        )

        // 2. Cosmetic ad-blocker CSS
        if (s.adBlockEnabled) {
            wv.evaluateJavascript(BrowserAdBlocker.COSMETIC_ADBLOCK_JS, null)
        }

        // 3. Night / Dark mode CSS
        wv.evaluateJavascript(BrowserAdBlocker.nightModeScript(s.forceDarkMode), null)

        // 4. Matching userscripts
        BrowserStore.matchingUserscriptsFor(pageUrl).forEach { script ->
            wv.evaluateJavascript(script.code, null)
        }

        // Keep unused param silent if needed
        if (tabId.isEmpty()) Unit
    }

    fun recordSniffedMedia(
        tabId: String,
        url: String,
        kindOverride: BrowserMediaKind? = null,
        mimeType: String = "",
        headers: Map<String, String>? = null,
    ) {
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        val kind = kindOverride ?: BrowserMediaSniffer.classifyUrl(url, mimeType) ?: return
        if (tab.sniffedMedia.any { it.url == url }) return
        val effectiveHeaders = headers ?: BrowserMediaSniffer.captureHeaders(
            url = url,
            pageUrl = tab.url.takeIf { it != ABOUT_HOME },
            userAgent = BrowserStore.resolveUserAgent(latestSettings, tab.isDesktopMode, defaultWebViewUa),
        )
        val item = BrowserMediaItem(
            id = "m_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
            url = url,
            title = BrowserMediaSniffer.guessTitle(url, tab.title, mimeType = mimeType),
            kind = kind,
            mimeType = mimeType,
            headers = effectiveHeaders,
        )
        updateTab(tabId) { current ->
            if (current.sniffedMedia.any { it.url == url }) current
            else current.copy(sniffedMedia = (listOf(item) + current.sniffedMedia).take(40))
        }
    }

    lateinit var openNewTabFn: (String, Boolean, Boolean) -> Unit

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun getOrCreateWebView(tab: BrowserTabState): WebView {
        webViews[tab.id]?.let { existing ->
            applyWebSettingsTo(existing, tab, latestSettings)
            return existing
        }

        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(if (latestSettings.forceDarkMode) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
        applyWebSettingsTo(wv, tab, latestSettings)

        wv.addJavascriptInterface(
            object {
                @JavascriptInterface
                fun onSniffed(url: String, kind: String) {
                    mainHandler.post {
                        val mappedKind = when {
                            url.contains(".m3u8", ignoreCase = true) -> BrowserMediaKind.HLS
                            url.contains("manifest.json", ignoreCase = true) -> BrowserMediaKind.ADDON
                            kind.equals("audio", ignoreCase = true) -> BrowserMediaKind.AUDIO
                            kind.equals("video", ignoreCase = true) -> BrowserMediaKind.VIDEO
                            else -> BrowserMediaSniffer.classifyUrl(url)
                        }
                        if (mappedKind != null) {
                            recordSniffedMedia(tab.id, url, mappedKind)
                        }
                    }
                }

                @JavascriptInterface
                fun onReadAloudText(text: String) {
                    mainHandler.post { speakTextAloud(text) }
                }

                @JavascriptInterface
                fun onPageSource(html: String) {
                    mainHandler.post { devPageSource = html.take(150_000) }
                }

                @JavascriptInterface
                fun onJsEvalResult(res: String) {
                    mainHandler.post {
                        updateTab(tab.id) { t ->
                            t.copy(consoleLogs = (listOf("> $res") + t.consoleLogs).take(120))
                        }
                    }
                }

                @JavascriptInterface
                fun onBlobDownloaded(dataUrl: String, suggestedName: String, mimeType: String) {
                    mainHandler.post {
                        DownloadManager.saveDataUrlDownload(
                            context = context,
                            dataUrl = dataUrl,
                            title = suggestedName,
                            mimeType = mimeType,
                            pageUrl = tabUrlMap[tab.id]?.takeIf { it != ABOUT_HOME },
                        )
                    }
                }
            },
            "MMHBrowser",
        )

        wv.setFindListener { activeMatchOrdinal, numberOfMatches, isDoneCounting ->
            if (isDoneCounting) {
                val cur = if (numberOfMatches == 0) 0 else activeMatchOrdinal + 1
                findMatchSummary = "$cur/$numberOfMatches"
            }
        }

        wv.setDownloadListener { dlUrl, userAgent, contentDisposition, mimetype, _ ->
            runCatching { CookieManager.getInstance().flush() }
            val currentTab = tabs.firstOrNull { it.id == tab.id } ?: tab
            val pageUrl = wv.url ?: currentTab.url
            val guessed = BrowserMediaSniffer.guessTitle(
                url = dlUrl,
                pageTitle = currentTab.title,
                contentDisposition = contentDisposition,
                mimeType = mimetype,
            )
            when {
                dlUrl.startsWith("blob:", ignoreCase = true) -> {
                    Toast.makeText(context, "Saving browser file: $guessed...", Toast.LENGTH_SHORT).show()
                    val safeUrlJs = org.json.JSONObject.quote(dlUrl)
                    val safeNameJs = org.json.JSONObject.quote(guessed)
                    val safeMimeJs = org.json.JSONObject.quote(mimetype.orEmpty())
                    wv.evaluateJavascript(
                        """
                        (function(){
                          fetch($safeUrlJs).then(function(r){ return r.blob(); }).then(function(b){
                            var rd = new FileReader();
                            rd.onloadend = function(){
                              if (window.MMHBrowser && rd.result) {
                                window.MMHBrowser.onBlobDownloaded(rd.result, $safeNameJs, b.type || $safeMimeJs);
                              }
                            };
                            rd.readAsDataURL(b);
                          }).catch(function(){});
                        })();
                        """.trimIndent(),
                        null,
                    )
                }
                dlUrl.startsWith("data:", ignoreCase = true) -> {
                    Toast.makeText(context, "Saving browser file: $guessed...", Toast.LENGTH_SHORT).show()
                    DownloadManager.saveDataUrlDownload(
                        context = context,
                        dataUrl = dlUrl,
                        title = guessed,
                        mimeType = mimetype.orEmpty(),
                        pageUrl = pageUrl,
                    )
                }
                else -> {
                    val headers = BrowserMediaSniffer.captureHeaders(dlUrl, pageUrl, userAgent)
                    Toast.makeText(context, "Download ready: $guessed", Toast.LENGTH_SHORT).show()
                    pendingDownload = PendingBrowserDownload(
                        url = dlUrl,
                        suggestedTitle = guessed,
                        mimeType = mimetype.orEmpty(),
                        pageUrl = pageUrl,
                        headers = headers,
                    )
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val reqUrl = request?.url?.toString() ?: return false
                val uri = request.url
                val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()

                if (scheme == "http" || scheme == "https") {
                    val pageHost = tabUrlMap[tab.id]?.takeIf { it != ABOUT_HOME }
                        ?.let { runCatching { Uri.parse(it).host }.getOrNull() }
                    if ((latestSettings.popupGuardEnabled || latestSettings.adBlockEnabled) &&
                        BrowserAdBlocker.shouldBlockNavigation(reqUrl, pageHost, latestSettings.customAdBlockRules)
                    ) {
                        updateTab(tab.id) { it.copy(blockedAdsCount = it.blockedAdsCount + 1) }
                        return true
                    }
                    // If direct manifest.json clicked, detect addon too
                    BrowserMediaSniffer.classifyUrl(reqUrl)?.let { kind ->
                        recordSniffedMedia(tab.id, reqUrl, kind)
                    }
                    return false
                }

                // Guard against popunder/ad custom scheme redirects
                if (latestSettings.popupGuardEnabled &&
                    (scheme == "intent" || scheme == "market" || scheme == "about")
                ) {
                    updateTab(tab.id) { it.copy(blockedAdsCount = it.blockedAdsCount + 1) }
                    return true
                }

                if (scheme == "stremio" || scheme == "magnet" || scheme == "mailto" || scheme == "tel") {
                    pendingExternalPromptUrl = reqUrl
                }
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val reqUrl = request?.url?.toString() ?: return null
                val s = settingsSnapshotRef.get()
                val pageUrl = tabUrlMap[tab.id]?.takeIf { it != ABOUT_HOME }
                val pageHost = pageUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() }
                val desktopMode = tabDesktopMap[tab.id] == true

                if (s.adBlockEnabled &&
                    !request.isForMainFrame &&
                    BrowserAdBlocker.shouldBlock(reqUrl, pageHost, s.customAdBlockRules)
                ) {
                    mainHandler.post {
                        updateTab(tab.id) { it.copy(blockedAdsCount = it.blockedAdsCount + 1) }
                    }
                    return BrowserAdBlocker.emptyWebResourceResponse()
                }

                val accept = request.requestHeaders["Accept"].orEmpty()
                if (!BrowserMediaSniffer.shouldIgnoreSegmentOrStatic(reqUrl)) {
                    val detectedKind = BrowserMediaSniffer.classifyUrl(reqUrl, accept)
                    if (detectedKind != null) {
                        val ua = request.requestHeaders["User-Agent"]
                            ?: BrowserStore.resolveUserAgent(s, desktopMode, defaultWebViewUa)
                        val headers = BrowserMediaSniffer.captureHeaders(reqUrl, pageUrl, ua)
                        mainHandler.post {
                            recordSniffedMedia(
                                tabId = tab.id,
                                url = reqUrl,
                                kindOverride = detectedKind,
                                mimeType = accept,
                                headers = headers,
                            )
                        }
                    }
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val targetUrl = url ?: return
                tabUrlMap[tab.id] = targetUrl
                updateTab(tab.id) {
                    it.copy(
                        url = targetUrl,
                        isLoading = true,
                        progress = 12,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true,
                    )
                }
                if (view != null && latestSettings.javaScriptEnabled) {
                    if (latestSettings.adBlockEnabled) {
                        view.evaluateJavascript(BrowserAdBlocker.COSMETIC_ADBLOCK_JS, null)
                    }
                    view.evaluateJavascript(BrowserAdBlocker.nightModeScript(latestSettings.forceDarkMode), null)
                }
                BrowserMediaSniffer.classifyUrl(targetUrl)?.let { kind ->
                    recordSniffedMedia(tab.id, targetUrl, kind)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val targetUrl = url ?: return
                val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: targetUrl
                updateTab(tab.id) {
                    it.copy(
                        url = targetUrl,
                        title = pageTitle,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true,
                    )
                }
                val tabState = tabs.firstOrNull { it.id == tab.id }
                if (tabState != null && !tabState.isIncognito) {
                    BrowserStore.recordHistory(pageTitle, targetUrl)
                }
                if (view != null) {
                    injectPageEnhancements(view, tab.id, targetUrl)
                }
                runCatching { CookieManager.getInstance().flush() }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                updateTab(tab.id) {
                    it.copy(
                        progress = newProgress,
                        isLoading = newProgress < 100,
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true,
                    )
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val clean = title?.trim()?.takeIf { it.isNotBlank() } ?: return
                updateTab(tab.id) { it.copy(title = clean) }
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                val msg = consoleMessage ?: return false
                val line = "[${msg.messageLevel().name}] ${msg.message()} (${msg.lineNumber()})"
                updateTab(tab.id) { t ->
                    t.copy(consoleLogs = (listOf(line) + t.consoleLogs).take(120))
                }
                return true
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?,
            ): Boolean {
                if (!isUserGesture && latestSettings.popupGuardEnabled) {
                    updateTab(tab.id) { it.copy(blockedAdsCount = it.blockedAdsCount + 1) }
                    return false
                }
                val href = view?.hitTestResult?.extra
                if (!href.isNullOrBlank() &&
                    (href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true))
                ) {
                    if (latestSettings.popupGuardEnabled &&
                        BrowserAdBlocker.isAdHost(Uri.parse(href).host)
                    ) {
                        updateTab(tab.id) { it.copy(blockedAdsCount = it.blockedAdsCount + 1) }
                        return false
                    }
                    val currentIncognito = tabs.firstOrNull { it.id == tab.id }?.isIncognito == true
                    openNewTabFn(href, currentIncognito, true)
                }
                return false
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                val mimeTypes = fileChooserParams?.acceptTypes
                    ?.filter { it.isNotBlank() }
                    ?.toTypedArray()
                    ?.takeIf { it.isNotEmpty() }
                    ?: arrayOf("*/*")
                fileChooserLauncher.launch(mimeTypes)
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                fullscreenCustomView?.let {
                    fullscreenCallback?.onCustomViewHidden()
                }
                fullscreenCustomView = view
                fullscreenCallback = callback
            }

            override fun onHideCustomView() {
                fullscreenCustomView = null
                fullscreenCallback?.onCustomViewHidden()
                fullscreenCallback = null
            }
        }

        if (tab.url != ABOUT_HOME) {
            wv.loadUrl(tab.url)
        }
        webViews[tab.id] = wv
        return wv
    }

    fun navigateTab(tabId: String, rawInput: String) {
        val resolved = BrowserStore.resolveSearchOrUrl(rawInput, latestSettings.searchEngineId)
        isAddressEditing = false
        showFindBar = false
        if (resolved == ABOUT_HOME) {
            updateTab(tabId) {
                it.copy(url = ABOUT_HOME, title = "Home", isLoading = false, progress = 0)
            }
            return
        }
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        tabUrlMap[tabId] = resolved
        updateTab(tabId) { it.copy(url = resolved, title = resolved, isLoading = true, progress = 10) }
        val wv = getOrCreateWebView(tab.copy(url = resolved))
        wv.loadUrl(resolved)
    }

    openNewTabFn = { targetUrl: String, incognito: Boolean, select: Boolean ->
        val created = BrowserTabState(
            title = if (targetUrl == ABOUT_HOME) {
                if (incognito) "Incognito" else "Home"
            } else targetUrl,
            url = targetUrl,
            isIncognito = incognito,
        )
        tabs.add(created)
        if (select) {
            activeTabIndex = tabs.lastIndex
        }
    }

    fun closeTab(tabId: String) {
        webViews.remove(tabId)?.let { wv ->
            runCatching {
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
        }
        if (tabs.size <= 1) {
            tabs[0] = BrowserTabState()
            activeTabIndex = 0
            return
        }
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx >= 0) {
            tabs.removeAt(idx)
            activeTabIndex = activeTabIndex.coerceIn(0, tabs.lastIndex)
        }
    }

    // Apply settings reactively to all live WebViews (Dark mode, JS, UA)
    LaunchedEffect(
        settings.forceDarkMode,
        settings.javaScriptEnabled,
        settings.userAgentPresetId,
        settings.customUserAgent,
        settings.popupGuardEnabled,
    ) {
        tabs.forEach { tab ->
            val wv = webViews[tab.id] ?: return@forEach
            applyWebSettingsTo(wv, tab, settings)
            if (tab.url != ABOUT_HOME && settings.javaScriptEnabled) {
                wv.evaluateJavascript(BrowserAdBlocker.nightModeScript(settings.forceDarkMode), null)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopTts()
            runCatching { ttsEngine?.shutdown() }
            webViews.values.forEach { wv ->
                runCatching {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.stopLoading()
                    wv.destroy()
                }
            }
            webViews.clear()
        }
    }

    // Hardware Back handling
    BackHandler {
        when {
            fullscreenCustomView != null -> {
                fullscreenCallback?.onCustomViewHidden()
                fullscreenCustomView = null
                fullscreenCallback = null
            }
            activeModal != BrowserModalSheet.NONE -> activeModal = BrowserModalSheet.NONE
            isAddressEditing -> isAddressEditing = false
            showFindBar -> {
                showFindBar = false
                webViews[activeTab.id]?.clearMatches()
            }
            activeTab.url != ABOUT_HOME && webViews[activeTab.id]?.canGoBack() == true -> {
                webViews[activeTab.id]?.goBack()
            }
            activeTab.url != ABOUT_HOME -> {
                updateTab(activeTab.id) { it.copy(url = ABOUT_HOME, title = if (it.isIncognito) "Incognito" else "Home", isLoading = false) }
            }
            else -> onBack()
        }
    }

    val isCurrentBookmarked = remember(activeTab.url, bookmarks) {
        BrowserStore.isBookmarked(activeTab.url)
    }

    val currentAddonManifestUrl = remember(activeTab.url, activeTab.sniffedMedia) {
        when {
            BrowserMediaSniffer.classifyUrl(activeTab.url) == BrowserMediaKind.ADDON -> activeTab.url
            else -> activeTab.sniffedMedia.firstOrNull { it.kind == BrowserMediaKind.ADDON }?.url
        }
    }

    val barContent: @Composable () -> Unit = {
        BrowserToolbarBar(
            tab = activeTab,
            tabCount = tabs.size,
            isBookmarked = isCurrentBookmarked,
            isEditing = isAddressEditing,
            addressInput = addressInput,
            onAddressInputChange = { addressInput = it },
            onStartEdit = {
                addressInput = if (activeTab.url == ABOUT_HOME) "" else activeTab.url
                isAddressEditing = true
            },
            onCancelEdit = { isAddressEditing = false },
            onSubmitUrl = { query -> navigateTab(activeTab.id, query) },
            onPasteAndGo = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                if (clip.isNotBlank()) {
                    navigateTab(activeTab.id, clip)
                } else {
                    DownloadManager.emitSnackbar("Clipboard is empty")
                }
            },
            onReloadOrStop = {
                if (activeTab.url != ABOUT_HOME) {
                    val wv = webViews[activeTab.id]
                    if (activeTab.isLoading) wv?.stopLoading() else wv?.reload()
                }
            },
            onToggleBookmark = {
                if (activeTab.url != ABOUT_HOME) {
                    val added = BrowserStore.toggleBookmark(activeTab.title, activeTab.url)
                    DownloadManager.emitSnackbar(if (added) "Bookmark saved" else "Bookmark removed")
                }
            },
            onGoBack = {
                val wv = webViews[activeTab.id]
                if (activeTab.url != ABOUT_HOME && wv?.canGoBack() == true) {
                    wv.goBack()
                } else if (activeTab.url != ABOUT_HOME) {
                    updateTab(activeTab.id) { it.copy(url = ABOUT_HOME, title = if (it.isIncognito) "Incognito" else "Home", isLoading = false) }
                } else {
                    onBack()
                }
            },
            onGoForward = {
                webViews[activeTab.id]?.takeIf { it.canGoForward() }?.goForward()
            },
            onGoHome = {
                updateTab(activeTab.id) {
                    it.copy(url = ABOUT_HOME, title = if (it.isIncognito) "Incognito" else "Home", isLoading = false, progress = 0)
                }
            },
            onOpenAppHome = onOpenAppHome,
            onOpenMediaSheet = { activeModal = BrowserModalSheet.MEDIA },
            onOpenTabsSheet = { activeModal = BrowserModalSheet.TABS },
            onOpenMenuSheet = { activeModal = BrowserModalSheet.MENU },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GlassColors.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Optional Top Toolbar mode
            if (!settings.bottomToolbar) {
                barContent()
            }

            // Active Find-in-Page bar
            if (showFindBar && activeTab.url != ABOUT_HOME) {
                FindInPageBar(
                    query = findQuery,
                    summary = findMatchSummary,
                    onQueryChange = { q ->
                        findQuery = q
                        val wv = webViews[activeTab.id]
                        if (q.isBlank()) {
                            wv?.clearMatches()
                            findMatchSummary = "0/0"
                        } else {
                            wv?.findAllAsync(q)
                        }
                    },
                    onPrev = { webViews[activeTab.id]?.findNext(false) },
                    onNext = { webViews[activeTab.id]?.findNext(true) },
                    onClose = {
                        showFindBar = false
                        findQuery = ""
                        webViews[activeTab.id]?.clearMatches()
                    },
                )
            }

            // TTS Floating Read Aloud controller
            if (isTtsSpeaking) {
                Surface(
                    color = GlassColors.Charcoal,
                    border = BorderStroke(1.dp, GlassColors.GlassBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Filled.VolumeUp, null, tint = GlassColors.Emerald, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Reading page aloud...",
                            color = GlassColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        GlassPillButton(onClick = { stopTts() }) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Filled.Stop, null, tint = GlassColors.Error, modifier = Modifier.size(14.dp))
                                Text("Stop", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Detected Stremio Addon Quick-Install Banner
            if (currentAddonManifestUrl != null) {
                Surface(
                    color = GlassColors.Graphite,
                    border = BorderStroke(1.dp, GlassColors.Emerald.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Extension, null, tint = GlassColors.Emerald, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Stremio Addon detected",
                            color = GlassColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        AccentPillButton(
                            onClick = {
                                val addonName = activeTab.title
                                    .takeIf { it.isNotBlank() && !it.startsWith("http") }
                                    ?: Uri.parse(currentAddonManifestUrl).host
                                    ?: "Browser Addon"
                                LocalSourcesStore.addAddon(addonName, currentAddonManifestUrl)
                                DownloadManager.emitSnackbar("Addon installed: $addonName")
                            },
                        ) {
                            Text(
                                text = "Install Addon",
                                color = GlassColors.Black,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            // Main Viewport: Native Speed Dial Home OR Live Tab WebView
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (activeTab.url == ABOUT_HOME) {
                    BrowserSpeedDialHome(
                        tab = activeTab,
                        bookmarks = bookmarks,
                        searchEngine = BrowserSearchEngine.fromId(settings.searchEngineId),
                        adBlockEnabled = settings.adBlockEnabled,
                        onSearchSubmit = { q -> navigateTab(activeTab.id, q) },
                        onOpenBookmark = { bm -> navigateTab(activeTab.id, bm.url) },
                        onRemoveBookmark = { id -> BrowserStore.removeBookmark(id) },
                        onAddBookmark = { title, url -> BrowserStore.addBookmark(title, url) },
                        onNewIncognitoTab = { openNewTabFn(ABOUT_HOME, true, true) },
                        onOpenDownloads = onOpenDownloads,
                        onOpenAddons = onOpenAddons,
                        onOpenHistory = { activeModal = BrowserModalSheet.HISTORY },
                        onOpenBookmarks = { activeModal = BrowserModalSheet.BOOKMARKS },
                        onCloseBrowser = onBack,
                    )
                } else {
                    androidx.compose.runtime.key(activeTab.id) {
                        val tabWebView = remember(activeTab.id) { getOrCreateWebView(activeTab) }
                        AndroidView(
                            factory = { ctx ->
                                (tabWebView.parent as? ViewGroup)?.removeView(tabWebView)
                                FrameLayout(ctx).apply {
                                    setBackgroundColor(if (settings.forceDarkMode) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                                    addView(
                                        tabWebView,
                                        FrameLayout.LayoutParams(
                                            FrameLayout.LayoutParams.MATCH_PARENT,
                                            FrameLayout.LayoutParams.MATCH_PARENT,
                                        ),
                                    )
                                }
                            },
                            update = { container ->
                                if (tabWebView.parent !== container) {
                                    (tabWebView.parent as? ViewGroup)?.removeView(tabWebView)
                                    container.removeAllViews()
                                    container.addView(
                                        tabWebView,
                                        FrameLayout.LayoutParams(
                                            FrameLayout.LayoutParams.MATCH_PARENT,
                                            FrameLayout.LayoutParams.MATCH_PARENT,
                                        ),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // Default Mr Naughty Browser Bottom Toolbar mode
            if (settings.bottomToolbar) {
                barContent()
            }
        }

        // Fullscreen HTML5 video overlay
        val fsView = fullscreenCustomView
        if (fsView != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                AndroidView(
                    factory = { ctx ->
                        (fsView.parent as? ViewGroup)?.removeView(fsView)
                        FrameLayout(ctx).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            addView(
                                fsView,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    // ---- Download Confirmation Bottom Sheet ----
    val dlReq = pendingDownload
    if (dlReq != null) {
        var customFilename by remember(dlReq) { mutableStateOf(dlReq.suggestedTitle) }
        ModalBottomSheet(
            onDismissRequest = { pendingDownload = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = GlassColors.Charcoal,
            contentColor = GlassColors.TextPrimary,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Download, null, tint = GlassColors.Emerald, modifier = Modifier.size(20.dp))
                    Text("Download with MMH Engine", color = GlassColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }

                OutlinedTextField(
                    value = customFilename,
                    onValueChange = { customFilename = it },
                    label = { Text("File title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GlassColors.White,
                        unfocusedBorderColor = GlassColors.GlassBorder,
                        focusedTextColor = GlassColors.TextPrimary,
                        unfocusedTextColor = GlassColors.TextPrimary,
                    ),
                )

                Text(
                    text = dlReq.url,
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (dlReq.headers.isNotEmpty()) {
                    Text(
                        text = "Captured session headers: ${dlReq.headers.keys.joinToString(", ")}",
                        color = GlassColors.Emerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                val kind = BrowserMediaSniffer.classifyUrl(dlReq.url, dlReq.mimeType)
                val isPlayable = kind == BrowserMediaKind.VIDEO ||
                    kind == BrowserMediaKind.HLS ||
                    kind == BrowserMediaKind.AUDIO

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isPlayable) {
                        GlassPillButton(
                            onClick = {
                                val cleanTitle = customFilename.trim().ifBlank { dlReq.suggestedTitle }
                                pendingDownload = null
                                onPlayMedia(
                                    dlReq.url,
                                    cleanTitle,
                                    dlReq.headers,
                                    kind == BrowserMediaKind.HLS || dlReq.url.contains(".mkv", ignoreCase = true),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 11.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Play in App", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    AccentPillButton(
                        onClick = {
                            runCatching { CookieManager.getInstance().flush() }
                            val cleanTitle = customFilename.trim().ifBlank { dlReq.suggestedTitle }
                            val isHls = kind == BrowserMediaKind.HLS || dlReq.url.contains(".m3u8", ignoreCase = true)
                            val freshHeaders = BrowserMediaSniffer.captureHeaders(
                                url = dlReq.url,
                                pageUrl = dlReq.pageUrl.takeIf { it != ABOUT_HOME },
                                userAgent = dlReq.headers["User-Agent"]
                                    ?: BrowserStore.resolveUserAgent(latestSettings, activeTab.isDesktopMode, defaultWebViewUa),
                            )
                            val mergedHeaders = freshHeaders + dlReq.headers
                            val res = DownloadManager.startManualStreamDownload(
                                context = context,
                                rawUrl = dlReq.url,
                                title = cleanTitle,
                                referer = dlReq.pageUrl.takeIf { it != ABOUT_HOME },
                                isHls = isHls,
                                extraHeaders = mergedHeaders,
                            )
                            pendingDownload = null
                            if (res.isSuccess) {
                                Toast.makeText(context, "Download started: $cleanTitle", Toast.LENGTH_SHORT).show()
                                DownloadManager.emitSnackbar("Download queued: $cleanTitle")
                            } else {
                                val err = res.exceptionOrNull()?.message ?: "Download failed"
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                DownloadManager.emitSnackbar(err)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 11.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Download, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Download", color = GlassColors.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    // ---- External Scheme Prompt (stremio://, magnet:, mailto:, etc.) ----
    val extUrl = pendingExternalPromptUrl
    if (extUrl != null) {
        ModalBottomSheet(
            onDismissRequest = { pendingExternalPromptUrl = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = GlassColors.Charcoal,
            contentColor = GlassColors.TextPrimary,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("External Link Guard", color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(extUrl, color = GlassColors.TextSecondary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassPillButton(
                        onClick = { pendingExternalPromptUrl = null },
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text("Block", color = GlassColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    AccentPillButton(
                        onClick = {
                            val target = extUrl
                            pendingExternalPromptUrl = null
                            if (target.startsWith("stremio://", ignoreCase = true) && target.contains("manifest.json", ignoreCase = true)) {
                                val httpsUrl = "https://" + target.removePrefix("stremio://")
                                LocalSourcesStore.addAddon("Stremio Addon", httpsUrl)
                                DownloadManager.emitSnackbar("Addon installed into MyMovieHouse")
                            } else {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }.onFailure {
                                    DownloadManager.emitSnackbar("No app found to handle link")
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (extUrl.startsWith("stremio://", true)) "Install Addon" else "Open App",
                                color = GlassColors.Black,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- Modal Sheets: Tabs, Menu, Sniffed Media, Bookmarks, History, Userscripts, Settings, DevTools ----
    when (activeModal) {
        BrowserModalSheet.NONE -> Unit

        BrowserModalSheet.TABS -> {
            BrowserTabsSheet(
                tabs = tabs,
                activeIndex = activeTabIndex,
                onSelectTab = { idx ->
                    activeTabIndex = idx
                    activeModal = BrowserModalSheet.NONE
                },
                onCloseTab = { id -> closeTab(id) },
                onNewNormalTab = {
                    openNewTabFn(ABOUT_HOME, false, true)
                    activeModal = BrowserModalSheet.NONE
                },
                onNewIncognitoTab = {
                    openNewTabFn(ABOUT_HOME, true, true)
                    activeModal = BrowserModalSheet.NONE
                },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.MEDIA -> {
            BrowserMediaSheet(
                mediaItems = activeTab.sniffedMedia,
                pageUrl = activeTab.url,
                pageTitle = activeTab.title,
                onPlay = { item ->
                    activeModal = BrowserModalSheet.NONE
                    onPlayMedia(
                        item.url,
                        item.title,
                        item.headers,
                        item.kind == BrowserMediaKind.HLS || item.url.contains(".mkv", ignoreCase = true),
                    )
                },
                onDownload = { item ->
                    runCatching { CookieManager.getInstance().flush() }
                    val isHls = item.kind == BrowserMediaKind.HLS || item.url.contains(".m3u8", ignoreCase = true)
                    val freshHeaders = BrowserMediaSniffer.captureHeaders(
                        url = item.url,
                        pageUrl = activeTab.url.takeIf { it != ABOUT_HOME },
                        userAgent = item.headers["User-Agent"]
                            ?: BrowserStore.resolveUserAgent(latestSettings, activeTab.isDesktopMode, defaultWebViewUa),
                    )
                    val res = DownloadManager.startManualStreamDownload(
                        context = context,
                        rawUrl = item.url,
                        title = item.title,
                        referer = activeTab.url.takeIf { it != ABOUT_HOME },
                        isHls = isHls,
                        extraHeaders = freshHeaders + item.headers,
                    )
                    if (res.isSuccess) {
                        activeModal = BrowserModalSheet.NONE
                        Toast.makeText(context, "Download started: ${item.title}", Toast.LENGTH_SHORT).show()
                        DownloadManager.emitSnackbar("Downloading: ${item.title}")
                    } else {
                        val err = res.exceptionOrNull()?.message ?: "Download failed"
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                        DownloadManager.emitSnackbar(err)
                    }
                },
                onInstallAddon = { item ->
                    LocalSourcesStore.addAddon(item.title, item.url)
                    DownloadManager.emitSnackbar("Addon installed: ${item.title}")
                },
                onCopyUrl = { url ->
                    copyToClipboard(context, url)
                    DownloadManager.emitSnackbar("Copied URL")
                },
                onClearList = { updateTab(activeTab.id) { it.copy(sniffedMedia = emptyList()) } },
                onOpenDownloads = {
                    activeModal = BrowserModalSheet.NONE
                    onOpenDownloads()
                },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.MENU -> {
            BrowserToolboxMenuSheet(
                tab = activeTab,
                settings = settings,
                userscriptCount = userscripts.count { it.enabled },
                onToggleDesktopMode = {
                    val nextDesktop = !activeTab.isDesktopMode
                    updateTab(activeTab.id) { it.copy(isDesktopMode = nextDesktop) }
                    webViews[activeTab.id]?.let { wv ->
                        applyWebSettingsTo(wv, activeTab.copy(isDesktopMode = nextDesktop), settings)
                        if (activeTab.url != ABOUT_HOME) wv.reload()
                    }
                },
                onToggleDarkMode = {
                    BrowserStore.updateSettings { it.copy(forceDarkMode = !it.forceDarkMode) }
                },
                onToggleAdBlock = {
                    BrowserStore.updateSettings { it.copy(adBlockEnabled = !it.adBlockEnabled) }
                },
                onTogglePopupGuard = {
                    BrowserStore.updateSettings { it.copy(popupGuardEnabled = !it.popupGuardEnabled) }
                },
                onToggleJavaScript = {
                    BrowserStore.updateSettings { it.copy(javaScriptEnabled = !it.javaScriptEnabled) }
                },
                onToggleBottomToolbar = {
                    BrowserStore.updateSettings { it.copy(bottomToolbar = !it.bottomToolbar) }
                },
                onFindInPage = {
                    activeModal = BrowserModalSheet.NONE
                    if (activeTab.url != ABOUT_HOME) showFindBar = true
                    else DownloadManager.emitSnackbar("Open a webpage first")
                },
                onReadAloud = {
                    activeModal = BrowserModalSheet.NONE
                    if (isTtsSpeaking) {
                        stopTts()
                    } else {
                        val wv = webViews[activeTab.id]
                        if (wv == null || activeTab.url == ABOUT_HOME) {
                            DownloadManager.emitSnackbar("Open a webpage to read aloud")
                        } else {
                            wv.evaluateJavascript(
                                "(function(){ if(window.MMHBrowser) window.MMHBrowser.onReadAloudText((document.body && document.body.innerText) || ''); })();",
                                null,
                            )
                        }
                    }
                },
                onOpenMedia = { activeModal = BrowserModalSheet.MEDIA },
                onOpenBookmarks = { activeModal = BrowserModalSheet.BOOKMARKS },
                onOpenHistory = { activeModal = BrowserModalSheet.HISTORY },
                onOpenUserscripts = { activeModal = BrowserModalSheet.USERSCRIPTS },
                onOpenDevTools = {
                    devPageSource = ""
                    webViews[activeTab.id]?.evaluateJavascript(
                        "(function(){ if(window.MMHBrowser && document.documentElement) window.MMHBrowser.onPageSource(document.documentElement.outerHTML); })();",
                        null,
                    )
                    activeModal = BrowserModalSheet.DEVTOOLS
                },
                onOpenSettings = { activeModal = BrowserModalSheet.SETTINGS },
                onSharePage = {
                    if (activeTab.url != ABOUT_HOME) {
                        runCatching {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, activeTab.title)
                                putExtra(Intent.EXTRA_TEXT, activeTab.url)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share Link"))
                        }
                    }
                    activeModal = BrowserModalSheet.NONE
                },
                onCopyUrl = {
                    if (activeTab.url != ABOUT_HOME) {
                        copyToClipboard(context, activeTab.url)
                        DownloadManager.emitSnackbar("Page URL copied")
                    }
                    activeModal = BrowserModalSheet.NONE
                },
                onClearData = {
                    webViews.values.forEach { wv ->
                        runCatching { wv.clearCache(true); wv.clearHistory(); wv.clearFormData() }
                    }
                    runCatching {
                        CookieManager.getInstance().removeAllCookies(null)
                        CookieManager.getInstance().flush()
                        WebStorage.getInstance().deleteAllData()
                    }
                    BrowserStore.clearHistory()
                    DownloadManager.emitSnackbar("Cookies, cache & history cleared")
                    activeModal = BrowserModalSheet.NONE
                },
                onOpenDownloads = {
                    activeModal = BrowserModalSheet.NONE
                    onOpenDownloads()
                },
                onOpenAddons = {
                    activeModal = BrowserModalSheet.NONE
                    onOpenAddons()
                },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.BOOKMARKS -> {
            BrowserBookmarksSheet(
                bookmarks = bookmarks,
                onOpen = { bm ->
                    navigateTab(activeTab.id, bm.url)
                    activeModal = BrowserModalSheet.NONE
                },
                onAdd = { title, url -> BrowserStore.addBookmark(title, url) },
                onDelete = { id -> BrowserStore.removeBookmark(id) },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.HISTORY -> {
            BrowserHistorySheet(
                history = history,
                onOpen = { item ->
                    navigateTab(activeTab.id, item.url)
                    activeModal = BrowserModalSheet.NONE
                },
                onDelete = { id -> BrowserStore.removeHistoryEntry(id) },
                onClearAll = { BrowserStore.clearHistory() },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.USERSCRIPTS -> {
            BrowserUserscriptsSheet(
                scripts = userscripts,
                onToggle = { id -> BrowserStore.toggleUserscript(id) },
                onAdd = { name, match, code -> BrowserStore.addUserscript(name, match, code) },
                onUpdate = { updated -> BrowserStore.updateUserscript(updated) },
                onDelete = { id -> BrowserStore.removeUserscript(id) },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.SETTINGS -> {
            BrowserSettingsSheet(
                settings = settings,
                onSelectSearchEngine = { id ->
                    BrowserStore.updateSettings { it.copy(searchEngineId = id) }
                },
                onSelectUaPreset = { id ->
                    BrowserStore.updateSettings { it.copy(userAgentPresetId = id) }
                },
                onUpdateCustomUa = { ua ->
                    BrowserStore.updateSettings { it.copy(customUserAgent = ua) }
                },
                onAddAdRule = { rule -> BrowserStore.addCustomAdRule(rule) },
                onRemoveAdRule = { rule -> BrowserStore.removeCustomAdRule(rule) },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }

        BrowserModalSheet.DEVTOOLS -> {
            BrowserDevToolsSheet(
                pageUrl = activeTab.url,
                consoleLogs = activeTab.consoleLogs,
                pageSource = devPageSource,
                onRunJs = { js ->
                    val wv = webViews[activeTab.id]
                    if (wv != null && activeTab.url != ABOUT_HOME) {
                        val safeCall = """
                            (function(){
                              try {
                                var r = (function(){ return eval(${org.json.JSONObject.quote(js)}); })();
                                if (window.MMHBrowser) window.MMHBrowser.onJsEvalResult(String(r));
                              } catch(e) {
                                if (window.MMHBrowser) window.MMHBrowser.onJsEvalResult('ERR: ' + e);
                              }
                            })();
                        """.trimIndent()
                        wv.evaluateJavascript(safeCall, null)
                    }
                },
                onCopySource = {
                    copyToClipboard(context, devPageSource)
                    DownloadManager.emitSnackbar("Page source copied")
                },
                onClearConsole = {
                    updateTab(activeTab.id) { it.copy(consoleLogs = emptyList()) }
                },
                onDismiss = { activeModal = BrowserModalSheet.NONE },
            )
        }
    }
}

@Composable
private fun BrowserToolbarBar(
    tab: BrowserTabState,
    tabCount: Int,
    isBookmarked: Boolean,
    isEditing: Boolean,
    addressInput: String,
    onAddressInputChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSubmitUrl: (String) -> Unit,
    onPasteAndGo: () -> Unit,
    onReloadOrStop: () -> Unit,
    onToggleBookmark: () -> Unit,
    onGoBack: () -> Unit,
    onGoForward: () -> Unit,
    onGoHome: () -> Unit,
    onOpenAppHome: () -> Unit,
    onOpenMediaSheet: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenMenuSheet: () -> Unit,
) {
    Surface(
        color = GlassColors.Charcoal,
        border = BorderStroke(1.dp, GlassColors.GlassBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (tab.isLoading && tab.progress in 1..99) {
                LinearProgressIndicator(
                    progress = { tab.progress / 100f },
                    color = GlassColors.White,
                    trackColor = GlassColors.Graphite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }

            // Address / Omnibox row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isEditing) {
                    Surface(
                        color = GlassColors.Graphite,
                        shape = PillShape,
                        border = BorderStroke(1.dp, GlassColors.White.copy(alpha = 0.55f)),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Search, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(16.dp))
                            BasicTextField(
                                value = addressInput,
                                onValueChange = onAddressInputChange,
                                singleLine = true,
                                textStyle = TextStyle(color = GlassColors.TextPrimary, fontSize = 13.sp),
                                cursorBrush = SolidColor(GlassColors.White),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { onSubmitUrl(addressInput) }),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    if (addressInput.isEmpty()) {
                                        Text("Search or enter URL...", color = GlassColors.TextTertiary, fontSize = 13.sp)
                                    }
                                    inner()
                                },
                            )
                            if (addressInput.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear",
                                    tint = GlassColors.TextSecondary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onAddressInputChange("") },
                                )
                            }
                        }
                    }

                    GlassPillButton(onClick = onPasteAndGo) {
                        Text("Paste", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
                    }
                    AccentPillButton(onClick = { onSubmitUrl(addressInput) }) {
                        Text("Go", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                    GlassPillButton(onClick = onCancelEdit) {
                        Icon(Icons.Filled.Close, null, tint = GlassColors.TextSecondary, modifier = Modifier.padding(7.dp).size(16.dp))
                    }
                } else {
                    Surface(
                        onClick = onStartEdit,
                        color = GlassColors.Graphite,
                        shape = PillShape,
                        border = BorderStroke(1.dp, GlassColors.GlassBorder),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = when {
                                    tab.isIncognito -> Icons.Filled.VisibilityOff
                                    tab.url.startsWith("https://", true) -> Icons.Filled.Lock
                                    else -> Icons.Filled.Public
                                },
                                contentDescription = null,
                                tint = when {
                                    tab.isIncognito -> GlassColors.White
                                    tab.url.startsWith("https://", true) -> GlassColors.Emerald
                                    else -> GlassColors.TextSecondary
                                },
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = when {
                                    tab.url == ABOUT_HOME -> if (tab.isIncognito) "Incognito • Search or enter URL" else "Search or enter URL..."
                                    else -> tab.title.ifBlank { tab.url }
                                },
                                color = if (tab.url == ABOUT_HOME) GlassColors.TextTertiary else GlassColors.TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (tab.isDesktopMode) {
                                Text(
                                    text = "PC",
                                    color = GlassColors.Black,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(GlassColors.White)
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                            if (tab.blockedAdsCount > 0) {
                                Text(
                                    text = "-${tab.blockedAdsCount} ads",
                                    color = GlassColors.Emerald,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    if (tab.url != ABOUT_HOME) {
                        GlassPillButton(onClick = onToggleBookmark) {
                            Icon(
                                imageVector = if (isBookmarked) Icons.Filled.Star else Icons.Filled.StarBorder,
                                contentDescription = "Bookmark",
                                tint = if (isBookmarked) GlassColors.White else GlassColors.TextSecondary,
                                modifier = Modifier.padding(8.dp).size(16.dp),
                            )
                        }
                        GlassPillButton(onClick = onReloadOrStop) {
                            Icon(
                                imageVector = if (tab.isLoading) Icons.Filled.Close else Icons.Filled.Refresh,
                                contentDescription = "Reload",
                                tint = GlassColors.TextPrimary,
                                modifier = Modifier.padding(8.dp).size(16.dp),
                            )
                        }
                    }
                }
            }

            // Navigation & Quick Mr Naughty Browser Action Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavIconButton(
                    icon = Icons.Filled.ArrowBack,
                    contentDesc = "Back",
                    enabled = true,
                    onClick = onGoBack,
                )
                NavIconButton(
                    icon = Icons.Filled.ArrowForward,
                    contentDesc = "Forward",
                    enabled = tab.canGoForward && tab.url != ABOUT_HOME,
                    onClick = onGoForward,
                )
                NavIconButton(
                    icon = Icons.Filled.Home,
                    contentDesc = "Browser Home",
                    enabled = true,
                    onClick = onGoHome,
                )
                GlassPillButton(onClick = onOpenAppHome) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Filled.Home, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(13.dp))
                        Text("App Home", color = GlassColors.TextPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Sniffed Media pill button
                val mediaCount = tab.sniffedMedia.size
                if (mediaCount > 0) {
                    AccentPillButton(onClick = onOpenMediaSheet) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.Movie, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                            Text("Media ($mediaCount)", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    NavIconButton(
                        icon = Icons.Filled.Movie,
                        contentDesc = "Media Sniffer",
                        enabled = true,
                        onClick = onOpenMediaSheet,
                    )
                }

                // Tabs Counter Pill
                Surface(
                    onClick = onOpenTabsSheet,
                    color = GlassColors.Graphite,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (tab.isIncognito) GlassColors.White else GlassColors.GlassBorder),
                ) {
                    Text(
                        text = "$tabCount",
                        color = GlassColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }

                NavIconButton(
                    icon = Icons.Filled.MoreVert,
                    contentDesc = "Menu",
                    enabled = true,
                    onClick = onOpenMenuSheet,
                )
            }
        }
    }
}

@Composable
private fun NavIconButton(
    icon: ImageVector,
    contentDesc: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = if (enabled) GlassColors.TextPrimary else GlassColors.TextTertiary.copy(alpha = 0.35f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun FindInPageBar(
    query: String,
    summary: String,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = GlassColors.Charcoal,
        border = BorderStroke(1.dp, GlassColors.GlassBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.FindInPage, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(16.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = GlassColors.TextPrimary, fontSize = 13.sp),
                cursorBrush = SolidColor(GlassColors.White),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text("Find in page...", color = GlassColors.TextTertiary, fontSize = 13.sp)
                    }
                    inner()
                },
            )
            Text(summary, color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            GlassPillButton(onClick = onPrev) {
                Icon(Icons.Filled.ArrowBack, null, tint = GlassColors.TextPrimary, modifier = Modifier.padding(6.dp).size(14.dp))
            }
            GlassPillButton(onClick = onNext) {
                Icon(Icons.Filled.ArrowForward, null, tint = GlassColors.TextPrimary, modifier = Modifier.padding(6.dp).size(14.dp))
            }
            GlassPillButton(onClick = onClose) {
                Icon(Icons.Filled.Close, null, tint = GlassColors.TextSecondary, modifier = Modifier.padding(6.dp).size(14.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserSpeedDialHome(
    tab: BrowserTabState,
    bookmarks: List<BrowserBookmark>,
    searchEngine: BrowserSearchEngine,
    adBlockEnabled: Boolean,
    onSearchSubmit: (String) -> Unit,
    onOpenBookmark: (BrowserBookmark) -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onAddBookmark: (String, String) -> Unit,
    onNewIncognitoTab: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenAddons: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onCloseBrowser: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var showAddPin by remember { mutableStateOf(false) }
    var pinTitle by remember { mutableStateOf("") }
    var pinUrl by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val gifMotion = rememberInfiniteTransition(label = "naughty_gif_emblem")
                    val spinDeg by gifMotion.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(2400, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "spin",
                    )
                    val bounceScale by gifMotion.animateFloat(
                        initialValue = 0.88f,
                        targetValue = 1.14f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(650, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "bounce",
                    )
                    val bar1 by gifMotion.animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "b1",
                    )
                    val bar2 by gifMotion.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.35f,
                        animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "b2",
                    )
                    Text(
                        text = if (tab.isIncognito) "Mr Naughty Browser • Incognito" else "Mr Naughty Browser",
                        color = GlassColors.TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // Animated GIF-style motion emblem
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .graphicsLayer {
                                scaleX = bounceScale
                                scaleY = bounceScale
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { rotationZ = spinDeg }
                                .clip(CircleShape)
                                .background(
                                    Brush.sweepGradient(
                                        listOf(
                                            Color(0xFFFF2A6D),
                                            Color(0xFFFFB703),
                                            GlassColors.Emerald,
                                            Color(0xFF00D2FF),
                                            Color(0xFFFF2A6D),
                                        )
                                    )
                                )
                        )
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(GlassColors.Charcoal),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.width(2.dp).height((10f * bar1).dp).clip(CircleShape).background(Color(0xFFFF2A6D)))
                                Box(Modifier.width(2.dp).height((12f * bar2).dp).clip(CircleShape).background(Color(0xFFFFB703)))
                                Box(Modifier.width(2.dp).height((10f * bar1).dp).clip(CircleShape).background(GlassColors.Emerald))
                            }
                        }
                    }
                    if (adBlockEnabled) {
                        Text(
                            text = "ADBLOCK",
                            color = GlassColors.Emerald,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(PillShape)
                                .background(GlassColors.Emerald.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = "Engine: ${searchEngine.label} • Connected to MMH Player & Downloader",
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                )
            }

            GlassPillButton(onClick = onCloseBrowser) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Close, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(14.dp))
                    Text("Exit", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Big Search Pill
        GlassCard(shape = PillShape, contentPadding = 12.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.Search, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(18.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = GlassColors.TextPrimary, fontSize = 14.sp),
                    cursorBrush = SolidColor(GlassColors.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (query.isNotBlank()) onSearchSubmit(query)
                        },
                    ),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (query.isEmpty()) {
                            Text("Search ${searchEngine.label} or enter URL...", color = GlassColors.TextTertiary, fontSize = 14.sp)
                        }
                        inner()
                    },
                )
                if (query.isNotBlank()) {
                    AccentPillButton(onClick = { onSearchSubmit(query) }) {
                        Text("Go", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
        }

        // App Integration Strip
        GlassCard(contentPadding = 14.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("App Quick Connect", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassPillButton(onClick = onOpenDownloads) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.Download, null, tint = GlassColors.Emerald, modifier = Modifier.size(14.dp))
                            Text("Downloads", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    GlassPillButton(onClick = onOpenAddons) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.Extension, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                            Text("Addons", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    GlassPillButton(onClick = onNewIncognitoTab) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.VisibilityOff, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                            Text("Incognito Tab", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    GlassPillButton(onClick = onOpenBookmarks) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.Bookmark, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                            Text("Bookmarks", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    GlassPillButton(onClick = onOpenHistory) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.History, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                            Text("History", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Speed Dial Bookmarks Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Speed Dial", color = GlassColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            GlassPillButton(onClick = { showAddPin = !showAddPin }) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Add, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                    Text("Pin Site", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (showAddPin) {
            GlassCard(contentPadding = 12.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pinTitle,
                        onValueChange = { pinTitle = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GlassColors.White,
                            unfocusedBorderColor = GlassColors.GlassBorder,
                            focusedTextColor = GlassColors.TextPrimary,
                            unfocusedTextColor = GlassColors.TextPrimary,
                        ),
                    )
                    OutlinedTextField(
                        value = pinUrl,
                        onValueChange = { pinUrl = it },
                        label = { Text("URL (e.g. https://...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GlassColors.White,
                            unfocusedBorderColor = GlassColors.GlassBorder,
                            focusedTextColor = GlassColors.TextPrimary,
                            unfocusedTextColor = GlassColors.TextPrimary,
                        ),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPillButton(onClick = { showAddPin = false }) {
                            Text("Cancel", color = GlassColors.TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                        AccentPillButton(
                            onClick = {
                                if (pinUrl.isNotBlank()) {
                                    onAddBookmark(pinTitle, pinUrl)
                                    pinTitle = ""
                                    pinUrl = ""
                                    showAddPin = false
                                }
                            },
                        ) {
                            Text("Save Pin", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        }
                    }
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            bookmarks.forEach { bm ->
                val badgeLetter = bm.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "W"
                Surface(
                    onClick = { onOpenBookmark(bm) },
                    color = GlassColors.Graphite,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, GlassColors.GlassBorder),
                    modifier = Modifier.width(102.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(GlassColors.Slate),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(badgeLetter, color = GlassColors.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Remove pin",
                                tint = GlassColors.TextTertiary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(14.dp)
                                    .clickable { onRemoveBookmark(bm.id) },
                            )
                        }
                        Text(
                            text = bm.title,
                            color = GlassColors.TextPrimary,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTabsSheet(
    tabs: List<BrowserTabState>,
    activeIndex: Int,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewNormalTab: () -> Unit,
    onNewIncognitoTab: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Tabs (${tabs.size})", color = GlassColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(onClick = onNewIncognitoTab) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.VisibilityOff, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                            Text("Incognito", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    AccentPillButton(onClick = onNewNormalTab) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.Add, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                            Text("New Tab", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tabs.indices.toList(), key = { idx -> tabs[idx].id }) { idx ->
                    val t = tabs[idx]
                    val isActive = idx == activeIndex
                    GlassCard(
                        borderColor = if (isActive) GlassColors.White else GlassColors.GlassBorder,
                        contentPadding = 12.dp,
                        onClick = { onSelectTab(idx) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (t.isIncognito) Icons.Filled.VisibilityOff else Icons.Filled.Tab,
                                contentDescription = null,
                                tint = if (isActive) GlassColors.White else GlassColors.TextSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = t.title.ifBlank { "New Tab" },
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (t.url == ABOUT_HOME) "Speed Dial Home" else t.url,
                                    color = GlassColors.TextTertiary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Close tab",
                                tint = GlassColors.TextSecondary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { onCloseTab(t.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserMediaSheet(
    mediaItems: List<BrowserMediaItem>,
    pageUrl: String,
    pageTitle: String,
    onPlay: (BrowserMediaItem) -> Unit,
    onDownload: (BrowserMediaItem) -> Unit,
    onInstallAddon: (BrowserMediaItem) -> Unit,
    onCopyUrl: (String) -> Unit,
    onClearList: () -> Unit,
    onOpenDownloads: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sniffed Media & Resources (${mediaItems.size})", color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Captured with live Cookies & Referer headers", color = GlassColors.TextTertiary, fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassPillButton(onClick = onOpenDownloads) {
                        Text("Downloads", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    if (mediaItems.isNotEmpty()) {
                        GlassPillButton(onClick = onClearList) {
                            Icon(Icons.Filled.DeleteSweep, null, tint = GlassColors.TextSecondary, modifier = Modifier.padding(6.dp).size(16.dp))
                        }
                    }
                }
            }

            if (mediaItems.isEmpty()) {
                GlassCard(contentPadding = 16.dp) {
                    Text(
                        text = if (pageUrl == ABOUT_HOME) "Open any video or streaming page to auto-detect MP4, MKV, M3U8, audio, or Stremio manifest links."
                        else "No streams captured yet on \"$pageTitle\". Start playing the video on the page so the sniffer intercepts it.",
                        color = GlassColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(mediaItems, key = { it.id }) { item ->
                        GlassCard(contentPadding = 12.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = item.kind.label,
                                        color = GlassColors.Black,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(GlassColors.White)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                    Text(
                                        text = item.title,
                                        color = GlassColors.TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copy",
                                        tint = GlassColors.TextSecondary,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onCopyUrl(item.url) },
                                    )
                                }
                                Text(
                                    text = item.url,
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    when (item.kind) {
                                        BrowserMediaKind.ADDON -> {
                                            AccentPillButton(onClick = { onInstallAddon(item) }) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(Icons.Filled.Extension, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                                                    Text("Install Addon", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                        BrowserMediaKind.HLS, BrowserMediaKind.VIDEO, BrowserMediaKind.AUDIO -> {
                                            AccentPillButton(onClick = { onPlay(item) }) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                                                    Text("Play in App", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                            GlassPillButton(onClick = { onDownload(item) }) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(Icons.Filled.Download, null, tint = GlassColors.Emerald, modifier = Modifier.size(14.dp))
                                                    Text("Download", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                        else -> {
                                            AccentPillButton(onClick = { onDownload(item) }) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(Icons.Filled.Download, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                                                    Text("Download", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BrowserToolboxMenuSheet(
    tab: BrowserTabState,
    settings: BrowserSettingsState,
    userscriptCount: Int,
    onToggleDesktopMode: () -> Unit,
    onToggleDarkMode: () -> Unit,
    onToggleAdBlock: () -> Unit,
    onTogglePopupGuard: () -> Unit,
    onToggleJavaScript: () -> Unit,
    onToggleBottomToolbar: () -> Unit,
    onFindInPage: () -> Unit,
    onReadAloud: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenUserscripts: () -> Unit,
    onOpenDevTools: () -> Unit,
    onOpenSettings: () -> Unit,
    onSharePage: () -> Unit,
    onCopyUrl: () -> Unit,
    onClearData: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenAddons: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Mr Naughty Browser Toolbox", color = GlassColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)

            // Quick Toggles Grid
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MenuToggleChip("Desktop Site", Icons.Filled.Computer, tab.isDesktopMode, onToggleDesktopMode)
                MenuToggleChip("Night Mode", Icons.Filled.Brightness4, settings.forceDarkMode, onToggleDarkMode)
                MenuToggleChip("AdBlock (${tab.blockedAdsCount})", Icons.Filled.Security, settings.adBlockEnabled, onToggleAdBlock)
                MenuToggleChip("Popup Guard", Icons.Filled.Lock, settings.popupGuardEnabled, onTogglePopupGuard)
                MenuToggleChip("JavaScript", Icons.Filled.Code, settings.javaScriptEnabled, onToggleJavaScript)
                MenuToggleChip(
                    label = if (settings.bottomToolbar) "Bottom Bar" else "Top Bar",
                    icon = Icons.Filled.Tab,
                    active = settings.bottomToolbar,
                    onClick = onToggleBottomToolbar,
                )
            }

            HorizontalDivider(color = GlassColors.Divider)

            // Browser Tools
            MenuRowAction("Sniffed Media & Resources (${tab.sniffedMedia.size})", Icons.Filled.Movie, onOpenMedia)
            MenuRowAction("Find in Page", Icons.Filled.FindInPage, onFindInPage)
            MenuRowAction("Read Page Aloud (TTS)", Icons.Filled.VolumeUp, onReadAloud)
            MenuRowAction("Userscripts ($userscriptCount active)", Icons.Filled.Extension, onOpenUserscripts)
            MenuRowAction("Bookmarks", Icons.Filled.Bookmark, onOpenBookmarks)
            MenuRowAction("History", Icons.Filled.History, onOpenHistory)
            MenuRowAction("DevTools • Console & View Source", Icons.Filled.Code, onOpenDevTools)
            MenuRowAction("Browser Settings & Custom Ad Rules", Icons.Filled.Settings, onOpenSettings)

            HorizontalDivider(color = GlassColors.Divider)

            // Share / App Connect / Clear
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassPillButton(onClick = onOpenDownloads) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.Download, null, tint = GlassColors.Emerald, modifier = Modifier.size(14.dp))
                        Text("MMH Downloads", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassPillButton(onClick = onOpenAddons) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.FolderOpen, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                        Text("MMH Addons", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassPillButton(onClick = onCopyUrl) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.ContentCopy, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                        Text("Copy URL", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassPillButton(onClick = onSharePage) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.Share, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                        Text("Share", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassPillButton(onClick = onClearData, borderColor = GlassColors.Error.copy(alpha = 0.5f)) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.Delete, null, tint = GlassColors.Error, modifier = Modifier.size(14.dp))
                        Text("Clear Data", color = GlassColors.Error, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuToggleChip(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = PillShape,
        color = if (active) GlassColors.White else GlassColors.Graphite,
        border = BorderStroke(1.dp, if (active) GlassColors.White else GlassColors.GlassBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) GlassColors.Black else GlassColors.TextSecondary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                color = if (active) GlassColors.Black else GlassColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun MenuRowAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = GlassColors.Graphite,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, GlassColors.GlassBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(18.dp))
            Text(label, color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowForward, null, tint = GlassColors.TextTertiary, modifier = Modifier.size(15.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserBookmarksSheet(
    bookmarks: List<BrowserBookmark>,
    onOpen: (BrowserBookmark) -> Unit,
    onAdd: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }

    val filtered = remember(bookmarks, search) {
        if (search.isBlank()) bookmarks
        else bookmarks.filter {
            it.title.contains(search, true) || it.url.contains(search, true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Bookmarks (${bookmarks.size})", color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                AccentPillButton(onClick = { showAdd = !showAdd }) {
                    Text(if (showAdd) "Close" else "+ Add", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }

            if (showAdd) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GlassColors.White,
                        unfocusedBorderColor = GlassColors.GlassBorder,
                        focusedTextColor = GlassColors.TextPrimary,
                        unfocusedTextColor = GlassColors.TextPrimary,
                    ),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GlassColors.White,
                        unfocusedBorderColor = GlassColors.GlassBorder,
                        focusedTextColor = GlassColors.TextPrimary,
                        unfocusedTextColor = GlassColors.TextPrimary,
                    ),
                )
                AccentPillButton(onClick = {
                    if (url.isNotBlank()) {
                        onAdd(title, url)
                        title = ""
                        url = ""
                        showAdd = false
                    }
                }) {
                    Text("Save Bookmark", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Filter bookmarks...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GlassColors.White,
                    unfocusedBorderColor = GlassColors.GlassBorder,
                    focusedTextColor = GlassColors.TextPrimary,
                    unfocusedTextColor = GlassColors.TextPrimary,
                ),
            )

            LazyColumn(
                modifier = Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.id }) { bm ->
                    GlassCard(contentPadding = 12.dp, onClick = { onOpen(bm) }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.Star, null, tint = GlassColors.White, modifier = Modifier.size(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(bm.title, color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(bm.url, color = GlassColors.TextTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Filled.Delete, null, tint = GlassColors.Error, modifier = Modifier.size(18.dp).clickable { onDelete(bm.id) })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserHistorySheet(
    history: List<BrowserHistoryEntry>,
    onOpen: (BrowserHistoryEntry) -> Unit,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    val filtered = remember(history, search) {
        if (search.isBlank()) history
        else history.filter { it.title.contains(search, true) || it.url.contains(search, true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("History (${history.size})", color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (history.isNotEmpty()) {
                    GlassPillButton(onClick = onClearAll, borderColor = GlassColors.Error.copy(alpha = 0.5f)) {
                        Text("Clear All", color = GlassColors.Error, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search history...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GlassColors.White,
                    unfocusedBorderColor = GlassColors.GlassBorder,
                    focusedTextColor = GlassColors.TextPrimary,
                    unfocusedTextColor = GlassColors.TextPrimary,
                ),
            )
            LazyColumn(
                modifier = Modifier.heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.id }) { item ->
                    GlassCard(contentPadding = 12.dp, onClick = { onOpen(item) }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.History, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${fmt.format(Date(item.visitedAt))} • ${item.url}", color = GlassColors.TextTertiary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Filled.Close, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(16.dp).clickable { onDelete(item.id) })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserUserscriptsSheet(
    scripts: List<BrowserUserscript>,
    onToggle: (String) -> Unit,
    onAdd: (String, String, String) -> Unit,
    onUpdate: (BrowserUserscript) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf<BrowserUserscript?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var match by remember { mutableStateOf("*") }
    var code by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Userscripts (${scripts.size})", color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                AccentPillButton(onClick = {
                    editing = null
                    name = ""
                    match = "*"
                    code = ""
                    isCreating = !isCreating
                }) {
                    Text(if (isCreating) "Cancel" else "+ New Script", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }

            if (isCreating || editing != null) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Script Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GlassColors.White, unfocusedBorderColor = GlassColors.GlassBorder, focusedTextColor = GlassColors.TextPrimary, unfocusedTextColor = GlassColors.TextPrimary),
                )
                OutlinedTextField(
                    value = match,
                    onValueChange = { match = it },
                    label = { Text("URL Match Pattern (* wildcard)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GlassColors.White, unfocusedBorderColor = GlassColors.GlassBorder, focusedTextColor = GlassColors.TextPrimary, unfocusedTextColor = GlassColors.TextPrimary),
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("JavaScript Code") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GlassColors.White, unfocusedBorderColor = GlassColors.GlassBorder, focusedTextColor = GlassColors.TextPrimary, unfocusedTextColor = GlassColors.TextPrimary),
                )
                AccentPillButton(onClick = {
                    val target = editing
                    if (target != null) {
                        onUpdate(target.copy(name = name, matchPattern = match, code = code))
                        editing = null
                    } else if (code.isNotBlank()) {
                        onAdd(name, match, code)
                        isCreating = false
                    }
                }) {
                    Text("Save Script", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }

            scripts.forEach { s ->
                GlassCard(contentPadding = 12.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Match: ${s.matchPattern}", color = GlassColors.TextTertiary, fontSize = 11.sp)
                        }
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Edit",
                            tint = GlassColors.TextSecondary,
                            modifier = Modifier.size(18.dp).clickable {
                                isCreating = false
                                editing = s
                                name = s.name
                                match = s.matchPattern
                                code = s.code
                            },
                        )
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Delete",
                            tint = GlassColors.Error,
                            modifier = Modifier.size(18.dp).clickable { onDelete(s.id) },
                        )
                        Switch(
                            checked = s.enabled,
                            onCheckedChange = { onToggle(s.id) },
                            colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.White),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BrowserSettingsSheet(
    settings: BrowserSettingsState,
    onSelectSearchEngine: (String) -> Unit,
    onSelectUaPreset: (String) -> Unit,
    onUpdateCustomUa: (String) -> Unit,
    onAddAdRule: (String) -> Unit,
    onRemoveAdRule: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var ruleInput by remember { mutableStateOf("") }
    var customUaDraft by remember(settings.customUserAgent) { mutableStateOf(settings.customUserAgent) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Browser Settings & Ad Rules", color = GlassColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)

            Text("Default Search Engine", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BrowserSearchEngine.entries.forEach { eng ->
                    val selected = settings.searchEngineId == eng.id
                    Surface(
                        onClick = { onSelectSearchEngine(eng.id) },
                        shape = PillShape,
                        color = if (selected) GlassColors.White else GlassColors.Graphite,
                        border = BorderStroke(1.dp, if (selected) GlassColors.White else GlassColors.GlassBorder),
                    ) {
                        Text(
                            text = eng.label,
                            color = if (selected) GlassColors.Black else GlassColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = GlassColors.Divider)

            Text("User-Agent Preset", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BrowserUserAgentPreset.entries.forEach { ua ->
                    val selected = settings.userAgentPresetId == ua.id
                    Surface(
                        onClick = { onSelectUaPreset(ua.id) },
                        shape = PillShape,
                        color = if (selected) GlassColors.White else GlassColors.Graphite,
                        border = BorderStroke(1.dp, if (selected) GlassColors.White else GlassColors.GlassBorder),
                    ) {
                        Text(
                            text = ua.label,
                            color = if (selected) GlassColors.Black else GlassColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            if (settings.userAgentPresetId == BrowserUserAgentPreset.CUSTOM.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customUaDraft,
                        onValueChange = { customUaDraft = it },
                        label = { Text("Custom User-Agent String") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GlassColors.White, unfocusedBorderColor = GlassColors.GlassBorder, focusedTextColor = GlassColors.TextPrimary, unfocusedTextColor = GlassColors.TextPrimary),
                    )
                    AccentPillButton(onClick = { onUpdateCustomUa(customUaDraft) }) {
                        Icon(Icons.Filled.Check, null, tint = GlassColors.Black, modifier = Modifier.padding(10.dp).size(16.dp))
                    }
                }
            }

            HorizontalDivider(color = GlassColors.Divider)

            Text("Custom AdBlock Filter Rules (||domain^ or @@whitelist)", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ruleInput,
                    onValueChange = { ruleInput = it },
                    placeholder = { Text("||ads.example.com^") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GlassColors.White, unfocusedBorderColor = GlassColors.GlassBorder, focusedTextColor = GlassColors.TextPrimary, unfocusedTextColor = GlassColors.TextPrimary),
                )
                AccentPillButton(onClick = {
                    if (ruleInput.isNotBlank()) {
                        onAddAdRule(ruleInput)
                        ruleInput = ""
                    }
                }) {
                    Text("Add", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                }
            }

            settings.customAdBlockRules.forEach { rule ->
                GlassCard(contentPadding = 10.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(rule, color = GlassColors.TextPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.Close, null, tint = GlassColors.Error, modifier = Modifier.size(16.dp).clickable { onRemoveAdRule(rule) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserDevToolsSheet(
    pageUrl: String,
    consoleLogs: List<String>,
    pageSource: String,
    onRunJs: (String) -> Unit,
    onCopySource: () -> Unit,
    onClearConsole: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var jsCommand by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Charcoal,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Web Inspector • $pageUrl", color = GlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Console (${consoleLogs.size})", "View Source").forEachIndexed { idx, label ->
                    val active = selectedTab == idx
                    Surface(
                        onClick = { selectedTab = idx },
                        shape = PillShape,
                        color = if (active) GlassColors.White else GlassColors.Graphite,
                        border = BorderStroke(1.dp, if (active) GlassColors.White else GlassColors.GlassBorder),
                    ) {
                        Text(label, color = if (active) GlassColors.Black else GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }

            if (selectedTab == 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = jsCommand,
                        onValueChange = { jsCommand = it },
                        placeholder = { Text("Run JS in page (e.g. document.title)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = GlassColors.White, unfocusedBorderColor = GlassColors.GlassBorder, focusedTextColor = GlassColors.TextPrimary, unfocusedTextColor = GlassColors.TextPrimary),
                    )
                    AccentPillButton(onClick = {
                        if (jsCommand.isNotBlank()) {
                            onRunJs(jsCommand)
                            jsCommand = ""
                        }
                    }) {
                        Text("Run", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                    }
                    if (consoleLogs.isNotEmpty()) {
                        GlassPillButton(onClick = onClearConsole) {
                            Icon(Icons.Filled.DeleteSweep, null, tint = GlassColors.TextSecondary, modifier = Modifier.padding(9.dp).size(16.dp))
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 300.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassColors.Black)
                        .border(1.dp, GlassColors.GlassBorder, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (consoleLogs.isEmpty()) {
                        item {
                            Text("Console empty", color = GlassColors.TextTertiary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    } else {
                        items(consoleLogs) { line ->
                            Text(line, color = GlassColors.Silver, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    GlassPillButton(onClick = onCopySource) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.ContentCopy, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                            Text("Copy HTML", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 320.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassColors.Black)
                        .border(1.dp, GlassColors.GlassBorder, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        text = pageSource.ifBlank { "Open a webpage to inspect HTML source." },
                        color = GlassColors.Silver,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("url", text))
}
