package com.sakib.mymoviehouse.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sakib.mymoviehouse.ui.browser.BrowserAdBlocker
import com.sakib.mymoviehouse.ui.browser.BrowserUserAgentPreset
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape

private const val YOUTUBE_HOME_URL = "https://m.youtube.com"
private const val YOUTUBE_ACCOUNT_SYNC_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com"

private val GOOGLE_AUTH_COOKIE_REGEX =
    Regex("(?:^|;\\s*)(?:SID|SAPISID|APISID|__Secure-1PSID|__Secure-3PSID)=[^;]+")

fun isYouTubeGoogleAccountSynced(): Boolean = runCatching {
    val cm = CookieManager.getInstance()
    val combined = listOf(
        cm.getCookie("https://m.youtube.com").orEmpty(),
        cm.getCookie("https://www.youtube.com").orEmpty(),
        cm.getCookie("https://accounts.google.com").orEmpty(),
    ).joinToString("; ")
    GOOGLE_AUTH_COOKIE_REGEX.containsMatchIn(combined)
}.getOrDefault(false)

private val YOUTUBE_ADSKIP_JS = """
    (function(){
      if (window.__mmhYtSkipTimer) return;
      window.__mmhYtSkipTimer = setInterval(function(){
        try {
          var skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern');
          if (skipBtn) skipBtn.click();
          var closeBtn = document.querySelector('.ytp-ad-overlay-close-button');
          if (closeBtn) closeBtn.click();
          document.querySelectorAll('ytd-ad-slot-renderer, ytd-banner-promo-renderer, ytm-promoted-sparkles-web-renderer, .ytd-in-feed-ad-layout-renderer').forEach(function(el){
            el.style.display = 'none';
          });
        } catch(_) {}
      }, 800);
    })();
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubePremiumModal(
    initialQuery: String = "",
    initialUrl: String = YOUTUBE_HOME_URL,
    onSyncStateChanged: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resolvedStartUrl = remember(initialQuery, initialUrl) {
        val q = initialQuery.trim()
        if (q.isNotBlank()) {
            "$YOUTUBE_HOME_URL/results?search_query=${Uri.encode(q)}"
        } else {
            initialUrl.ifBlank { YOUTUBE_HOME_URL }
        }
    }

    var searchQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var currentUrl by remember(resolvedStartUrl) { mutableStateOf(resolvedStartUrl) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var isAccountSynced by remember { mutableStateOf(isYouTubeGoogleAccountSynced()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var fullscreenCustomView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    val navigateTo: (String) -> Unit = { url ->
        currentUrl = url
        webViewRef?.loadUrl(url)
    }

    val submitSearch: () -> Unit = {
        val q = searchQuery.trim()
        if (q.isNotBlank()) {
            navigateTo("$YOUTUBE_HOME_URL/results?search_query=${Uri.encode(q)}")
        } else {
            navigateTo(YOUTUBE_HOME_URL)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler {
            val fsView = fullscreenCustomView
            val wv = webViewRef
            when {
                fsView != null -> {
                    fullscreenCallback?.onCustomViewHidden()
                    fullscreenCustomView = null
                    fullscreenCallback = null
                }
                wv != null && wv.canGoBack() -> wv.goBack()
                else -> onDismiss()
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                runCatching { CookieManager.getInstance().flush() }
                webViewRef?.let { wv ->
                    runCatching {
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        wv.stopLoading()
                        wv.destroy()
                    }
                }
                webViewRef = null
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = GlassColors.Background,
            contentColor = GlassColors.TextPrimary,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header Bar - Cleaned up UI matching app design tokens
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GlassColors.Surface)
                            .border(1.dp, GlassColors.GlassBorder)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0xFFFF0000).copy(alpha = 0.15f),
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Filled.PlayCircle,
                                            contentDescription = null,
                                            tint = Color(0xFFFF0000),
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "YouTube Premium",
                                        color = GlassColors.TextPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        val badgeColor = if (isAccountSynced) GlassColors.Emerald else GlassColors.Gold
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(badgeColor),
                                        )
                                        Text(
                                            text = if (isAccountSynced) "Google Account Synced" else "Guest Mode (Tap Sync Account)",
                                            color = badgeColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GlassPillButton(
                                    onClick = {
                                        val wv = webViewRef
                                        if (wv != null && wv.canGoBack()) wv.goBack() else onDismiss()
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = GlassColors.TextPrimary,
                                        modifier = Modifier.padding(7.dp).size(16.dp),
                                    )
                                }
                                GlassPillButton(
                                    onClick = { webViewRef?.reload() },
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Reload",
                                        tint = GlassColors.TextPrimary,
                                        modifier = Modifier.padding(7.dp).size(16.dp),
                                    )
                                }
                                GlassPillButton(
                                    onClick = { navigateTo(YOUTUBE_ACCOUNT_SYNC_URL) },
                                    borderColor = GlassColors.AccentCyan.copy(alpha = 0.6f),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(Icons.Filled.AccountCircle, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(15.dp))
                                        Text(
                                            text = if (isAccountSynced) "Account" else "Sync Account",
                                            color = GlassColors.TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                GlassPillButton(onClick = onDismiss) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Close",
                                        tint = GlassColors.TextPrimary,
                                        modifier = Modifier.padding(7.dp).size(16.dp),
                                    )
                                }
                            }
                        }

                        // YouTube Search Bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(PillShape)
                                .background(GlassColors.GlassFillStrong)
                                .border(1.dp, GlassColors.GlassBorder, PillShape)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Search, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(18.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = GlassColors.TextPrimary, fontSize = 13.sp),
                                cursorBrush = SolidColor(GlassColors.Accent),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search YouTube videos, channels...",
                                            color = GlassColors.TextTertiary,
                                            fontSize = 13.sp,
                                        )
                                    }
                                    inner()
                                },
                            )
                            if (searchQuery.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear",
                                    tint = GlassColors.TextSecondary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { searchQuery = "" },
                                )
                            }
                            AccentPillButton(onClick = submitSearch) {
                                Text(
                                    text = "Search",
                                    color = GlassColors.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }

                        // Quick Navigation Chips
                        val chips = remember {
                            listOf(
                                "Home" to YOUTUBE_HOME_URL,
                                "Shorts" to "$YOUTUBE_HOME_URL/shorts",
                                "Subscriptions" to "$YOUTUBE_HOME_URL/feed/subscriptions",
                                "Library" to "$YOUTUBE_HOME_URL/feed/library",
                                "Trending" to "$YOUTUBE_HOME_URL/feed/trending",
                            )
                        }
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            items(chips, key = { it.first }) { (label, target) ->
                                val active = currentUrl.startsWith(target, ignoreCase = true)
                                Surface(
                                    onClick = { navigateTo(target) },
                                    shape = PillShape,
                                    color = if (active) Color(0xFFFF0000).copy(alpha = 0.16f) else GlassColors.GlassFill,
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) Color(0xFFFF0000).copy(alpha = 0.65f) else GlassColors.GlassBorder,
                                    ),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) Color(0xFFFF0000) else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (isLoading && loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            color = Color(0xFFFF0000),
                            trackColor = GlassColors.GlassBorder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp),
                        )
                    }

                    // Synced Full YouTube WebView (shares CookieManager session with Mr Naughty Browser)
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    loadWithOverviewMode = true
                                    useWideViewPort = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    mediaPlaybackRequiresUserGesture = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    userAgentString = BrowserUserAgentPreset.MOBILE_CHROME.uaString
                                }
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): WebResourceResponse? {
                                        val reqUrl = request?.url?.toString() ?: return null
                                        if (!request.isForMainFrame &&
                                            BrowserAdBlocker.shouldBlock(reqUrl, "youtube.com", emptyList())
                                        ) {
                                            return BrowserAdBlocker.emptyWebResourceResponse()
                                        }
                                        return null
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        url?.let { currentUrl = it }
                                        isLoading = true
                                        view?.evaluateJavascript(BrowserAdBlocker.COSMETIC_ADBLOCK_JS, null)
                                        view?.evaluateJavascript(YOUTUBE_ADSKIP_JS, null)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        url?.let { currentUrl = it }
                                        isLoading = false
                                        loadProgress = 100
                                        view?.evaluateJavascript(BrowserAdBlocker.COSMETIC_ADBLOCK_JS, null)
                                        view?.evaluateJavascript(YOUTUBE_ADSKIP_JS, null)
                                        runCatching { CookieManager.getInstance().flush() }
                                        val syncedNow = isYouTubeGoogleAccountSynced()
                                        if (syncedNow != isAccountSynced) {
                                            isAccountSynced = syncedNow
                                        }
                                        onSyncStateChanged(syncedNow)
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                        isLoading = newProgress < 100
                                    }

                                    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                        fullscreenCallback?.onCustomViewHidden()
                                        fullscreenCustomView = view
                                        fullscreenCallback = callback
                                    }

                                    override fun onHideCustomView() {
                                        fullscreenCustomView = null
                                        fullscreenCallback?.onCustomViewHidden()
                                        fullscreenCallback = null
                                    }
                                }

                                webViewRef = this
                                loadUrl(resolvedStartUrl)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }

                // Fullscreen YouTube HTML5 Video Overlay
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
        }
    }
}
