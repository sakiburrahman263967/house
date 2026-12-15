package com.sakib.mymoviehouse.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.sakib.mymoviehouse.player.mpv.MpvPlayerWrapper
import com.sakib.mymoviehouse.util.AppLogger

/**
 * Inline hero backdrop trailer player:
 * - Plays direct MP4 URLs with TextureView + MediaPlayer (respects Compose RoundedCornerShape clip & headers)
 * - Plays direct HLS (.m3u8) URLs with MPV (Z-ordered media overlay + headers + watchdog)
 * - Otherwise embeds the resolved YouTube videoId via IFrame Player API (valid app origin/referrer, no controls, no loop)
 * - Supports dynamic mute/unmute & play/pause toggle without recreating the player
 * - Notifies onEnded (show backdrop again, no loop) & onFailed (cascade to fallback / YouTube WebView)
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun YouTubeTrailerBackdrop(
    ytId: String?,
    directUrl: String?,
    isMuted: Boolean,
    isActive: Boolean,
    onEnded: () -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
    directHeaders: Map<String, String> = emptyMap(),
    onStatusUpdate: ((String) -> Unit)? = null,
    onErrorCode: ((Int?, String) -> Unit)? = null,
) {
    if (ytId.isNullOrBlank() && directUrl.isNullOrBlank()) return

    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentOnFailed by rememberUpdatedState(onFailed)
    val currentOnStatusUpdate by rememberUpdatedState(onStatusUpdate)
    val currentOnErrorCode by rememberUpdatedState(onErrorCode)
    val currentMuted by rememberUpdatedState(isMuted)
    val currentActive by rememberUpdatedState(isActive)

    if (!directUrl.isNullOrBlank()) {
        val isHls = remember(directUrl) {
            directUrl.contains(".m3u8", ignoreCase = true) ||
                directUrl.contains("/hls", ignoreCase = true)
        }

        if (isHls) {
            val mpvPlayer = remember(directUrl) {
                MpvPlayerWrapper.create(context, listOf("--ao=audiotrack", "--network-caching=1500"))
            }
            var mpvStarted by remember(directUrl) { mutableStateOf(false) }

            LaunchedEffect(mpvPlayer, isMuted, isActive) {
                AppLogger.trailer("Direct HLS trailer state muted=$isMuted active=$isActive host=${AppLogger.maskUrl(directUrl)}")
                runCatching { mpvPlayer?.volume = if (isMuted) 0 else 100 }
                if (isActive) {
                    if (mpvPlayer?.isPlaying != true) mpvPlayer?.play()
                } else {
                    mpvPlayer?.pause()
                }
                if (mpvPlayer?.isPlaying == true) {
                    currentOnStatusUpdate?.invoke(
                        when {
                            !isActive -> "paused"
                            isMuted -> "playing/muted"
                            else -> "playing/unmuted"
                        }
                    )
                }
            }

            DisposableEffect(mpvPlayer, directUrl, directHeaders) {
                val mp = mpvPlayer
                if (mp == null) {
                    currentOnErrorCode?.invoke(-1, "mpv_null")
                    currentOnFailed()
                    return@DisposableEffect onDispose {}
                }
                var disposed = false
                val watchdog = Runnable {
                    if (!disposed && !mpvStarted) {
                        AppLogger.trailerError("Direct HLS trailer timeout (>8.5s)", null)
                        currentOnErrorCode?.invoke(-1, "mpv_timeout")
                        currentOnFailed()
                    }
                }
                mainHandler.postDelayed(watchdog, 8_500L)

                mp.onEvent = { event ->
                    when (event.type) {
                        "Playing" -> {
                            mpvStarted = true
                            mainHandler.removeCallbacks(watchdog)
                            AppLogger.trailer("Direct HLS trailer PLAYING muted=$currentMuted")
                            currentOnStatusUpdate?.invoke(if (currentMuted) "playing/muted" else "playing/unmuted")
                        }
                        "EndReached" -> {
                            mainHandler.removeCallbacks(watchdog)
                            AppLogger.trailer("Direct HLS trailer ENDED")
                            currentOnStatusUpdate?.invoke("ended")
                            currentOnEnded()
                        }
                        "Error" -> {
                            mainHandler.removeCallbacks(watchdog)
                            AppLogger.trailerError("Direct HLS trailer MPV error", null)
                            currentOnErrorCode?.invoke(-1, "mpv_error")
                            currentOnFailed()
                        }
                    }
                }
                runCatching {
                    mp.setProperty("keep-open", "no")
                    mp.setProperty("loop-file", "no")
                    mp.volume = if (currentMuted) 0 else 100
                    mp.load(Uri.parse(directUrl), directHeaders)
                }.onFailure {
                    mainHandler.removeCallbacks(watchdog)
                    AppLogger.trailerError("Direct HLS trailer load failed", it)
                    currentOnErrorCode?.invoke(-1, "mpv_load_failed")
                    currentOnFailed()
                }
                if (currentActive) mp.play()

                onDispose {
                    disposed = true
                    mainHandler.removeCallbacks(watchdog)
                    mp.onEvent = null
                    runCatching { mp.stop() }
                    runCatching { mp.detachViews() }
                    runCatching { mp.release() }
                }
            }

            AndroidView(
                factory = { ctx ->
                    android.view.SurfaceView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setZOrderMediaOverlay(true)
                        mpvPlayer?.setVideoSurface(this)
                    }
                },
                update = { surface ->
                    mpvPlayer?.setVideoSurface(surface)
                },
                modifier = modifier,
            )
        } else {
            val mediaPlayer = remember(directUrl) { MediaPlayer() }
            var isPrepared by remember(directUrl) { mutableStateOf(false) }
            var isDisposed by remember(directUrl) { mutableStateOf(false) }
            var activeSurface by remember(directUrl) { mutableStateOf<Surface?>(null) }
            var videoSize by remember(directUrl) { mutableStateOf(0 to 0) }
            var textureViewRef by remember(directUrl) { mutableStateOf<TextureView?>(null) }

            LaunchedEffect(mediaPlayer, isPrepared, isMuted, isActive) {
                if (isDisposed) return@LaunchedEffect
                val vol = if (isMuted) 0f else 1f
                runCatching { mediaPlayer.setVolume(vol, vol) }
                if (isPrepared) {
                    runCatching {
                        if (isActive) {
                            if (!mediaPlayer.isPlaying) mediaPlayer.start()
                            currentOnStatusUpdate?.invoke(if (isMuted) "playing/muted" else "playing/unmuted")
                        } else {
                            if (mediaPlayer.isPlaying) mediaPlayer.pause()
                            currentOnStatusUpdate?.invoke("paused")
                        }
                    }
                }
            }

            DisposableEffect(mediaPlayer, directUrl, directHeaders) {
                isDisposed = false
                isPrepared = false
                var reportedTerminal = false
                val watchdog = Runnable {
                    if (!isDisposed && !isPrepared && !reportedTerminal) {
                        reportedTerminal = true
                        AppLogger.trailerError("Direct MP4 MediaPlayer timeout (>8.5s)", null)
                        currentOnErrorCode?.invoke(-1, "mp_timeout")
                        currentOnFailed()
                    }
                }
                mainHandler.postDelayed(watchdog, 8_500L)

                runCatching {
                    mediaPlayer.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    mediaPlayer.isLooping = false
                    mediaPlayer.setOnVideoSizeChangedListener { _, w, h ->
                        if (w > 0 && h > 0) {
                            videoSize = w to h
                            textureViewRef?.let { tv -> applyCenterCropMatrix(tv, w, h) }
                        }
                    }
                    mediaPlayer.setOnPreparedListener { mp ->
                        if (isDisposed || reportedTerminal) return@setOnPreparedListener
                        mainHandler.removeCallbacks(watchdog)
                        isPrepared = true
                        val vol = if (currentMuted) 0f else 1f
                        runCatching { mp.setVolume(vol, vol) }
                        activeSurface?.let { s ->
                            if (s.isValid) runCatching { mp.setSurface(s) }
                        }
                        if (currentActive) {
                            runCatching { mp.start() }
                            AppLogger.trailer("Direct MP4 MediaPlayer PLAYING muted=$currentMuted")
                            currentOnStatusUpdate?.invoke(if (currentMuted) "playing/muted" else "playing/unmuted")
                        } else {
                            currentOnStatusUpdate?.invoke("paused")
                        }
                    }
                    mediaPlayer.setOnCompletionListener {
                        if (isDisposed || reportedTerminal) return@setOnCompletionListener
                        reportedTerminal = true
                        mainHandler.removeCallbacks(watchdog)
                        AppLogger.trailer("Direct MP4 MediaPlayer ENDED")
                        currentOnStatusUpdate?.invoke("ended")
                        currentOnEnded()
                    }
                    mediaPlayer.setOnErrorListener { _, what, extra ->
                        mainHandler.removeCallbacks(watchdog)
                        if (!isDisposed && !reportedTerminal) {
                            reportedTerminal = true
                            AppLogger.trailer("Direct MP4 MediaPlayer error what=$what extra=$extra")
                            currentOnErrorCode?.invoke(extra, "mp_err_${what}_$extra")
                            currentOnFailed()
                        }
                        true
                    }
                    mediaPlayer.setDataSource(context, Uri.parse(directUrl), directHeaders)
                    activeSurface?.let { s ->
                        if (s.isValid) mediaPlayer.setSurface(s)
                    }
                    mediaPlayer.prepareAsync()
                }.onFailure { err ->
                    mainHandler.removeCallbacks(watchdog)
                    if (!isDisposed && !reportedTerminal) {
                        reportedTerminal = true
                        AppLogger.trailerError("Direct MP4 MediaPlayer setup failed", err)
                        currentOnErrorCode?.invoke(-1, "mp_setup_failed")
                        currentOnFailed()
                    }
                }

                onDispose {
                    isDisposed = true
                    mainHandler.removeCallbacks(watchdog)
                    runCatching { mediaPlayer.setSurface(null) }
                    runCatching {
                        if (mediaPlayer.isPlaying) mediaPlayer.stop()
                    }
                    runCatching { mediaPlayer.reset() }
                    runCatching { mediaPlayer.release() }
                    runCatching { activeSurface?.release() }
                    activeSurface = null
                    textureViewRef = null
                }
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        textureViewRef = this
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        isOpaque = false
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                if (isDisposed) return
                                runCatching { activeSurface?.release() }
                                val surf = Surface(st)
                                activeSurface = surf
                                runCatching { mediaPlayer.setSurface(surf) }
                                val (vw, vh) = videoSize
                                if (vw > 0 && vh > 0) applyCenterCropMatrix(this@apply, vw, vh)
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                                val (vw, vh) = videoSize
                                if (vw > 0 && vh > 0) applyCenterCropMatrix(this@apply, vw, vh)
                            }

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                runCatching { mediaPlayer.setSurface(null) }
                                runCatching { activeSurface?.release() }
                                activeSurface = null
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        }
                        if (isAvailable && surfaceTexture != null && activeSurface == null) {
                            val surf = Surface(surfaceTexture)
                            activeSurface = surf
                            runCatching { mediaPlayer.setSurface(surf) }
                        }
                    }
                },
                update = { tv ->
                    textureViewRef = tv
                    val (vw, vh) = videoSize
                    if (vw > 0 && vh > 0) applyCenterCropMatrix(tv, vw, vh)
                },
                modifier = modifier,
            )
        }
    } else if (!ytId.isNullOrBlank()) {
        val html = remember(ytId) { buildYouTubeEmbedHtml(videoId = ytId, startMuted = isMuted) }
        val webViewHolder = remember(ytId) { arrayOfNulls<WebView>(1) }

        DisposableEffect(ytId) {
            onDispose {
                webViewHolder[0]?.let { wv ->
                    runCatching {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.destroy()
                    }
                    webViewHolder[0] = null
                }
            }
        }

        AndroidView(
            factory = { ctx ->
                AppLogger.trailer("WebView init ytId=$ytId initialMuted=$isMuted initialActive=$isActive")
                WebView(ctx).apply {
                    webViewHolder[0] = this
                    tag = isMuted to isActive
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    setOnTouchListener { _, _ -> true } // backdrop-only non-interactive touch

                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                    }

                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    runCatching {
                        settings.userAgentString = WebSettings.getDefaultUserAgent(ctx)
                    }

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onTrailerEvent(event: String) {
                                AppLogger.trailer("YT JS $event ytId=$ytId")
                            }

                            @JavascriptInterface
                            fun onTrailerState(state: String) {
                                AppLogger.trailer("YT state=$state ytId=$ytId")
                                mainHandler.post { currentOnStatusUpdate?.invoke(state) }
                            }

                            @JavascriptInterface
                            fun onTrailerErrorCode(code: Int, reason: String) {
                                val desc = describeYouTubeError(code)
                                AppLogger.trailer("YT errCode=$code ($desc) reason=$reason ytId=$ytId")
                                mainHandler.post { currentOnErrorCode?.invoke(code, reason) }
                            }

                            @JavascriptInterface
                            fun onTrailerEnded() {
                                AppLogger.trailer("YT JS onTrailerEnded ytId=$ytId")
                                mainHandler.post {
                                    currentOnStatusUpdate?.invoke("ended")
                                    currentOnEnded()
                                }
                            }

                            @JavascriptInterface
                            fun onTrailerError() {
                                AppLogger.trailer("YT JS onTrailerError ytId=$ytId")
                                mainHandler.post { currentOnFailed() }
                            }
                        },
                        "TrailerBridge",
                    )

                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val host = request?.url?.host?.lowercase().orEmpty()
                            val allowed = host.endsWith("youtube.com") ||
                                host.endsWith("youtube-nocookie.com") ||
                                host.endsWith("youtu.be") ||
                                host.endsWith("googlevideo.com") ||
                                host.endsWith("ytimg.com") ||
                                host.endsWith("google.com") ||
                                host.endsWith("gstatic.com") ||
                                host == "com.sakib.mymoviehouse"
                            return !allowed
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                val code = error?.errorCode ?: -1
                                val desc = error?.description?.toString().orEmpty()
                                AppLogger.trailer("YT WebView main frame error code=$code desc=$desc")
                                mainHandler.post {
                                    currentOnErrorCode?.invoke(code, desc)
                                    currentOnFailed()
                                }
                            }
                        }
                    }

                    loadDataWithBaseURL(
                        "https://com.sakib.mymoviehouse/",
                        html,
                        "text/html",
                        "UTF-8",
                        null,
                    )
                }
            },
            update = { wv ->
                val prev = wv.tag as? Pair<*, *>
                val prevMuted = prev?.first as? Boolean
                val prevActive = prev?.second as? Boolean
                if (prevMuted == isMuted && prevActive == isActive) return@AndroidView

                val scripts = mutableListOf<String>()
                if (prevMuted != isMuted) {
                    AppLogger.trailer("YT update muteOnly ytId=$ytId muted=$isMuted")
                    scripts += if (isMuted) {
                        "window.desiredMuted=true;if(window.applyTrailerMute){window.applyTrailerMute(true);}"
                    } else {
                        "window.desiredMuted=false;if(window.applyTrailerMute){window.applyTrailerMute(false);}"
                    }
                }
                if (prevActive != isActive) {
                    AppLogger.trailer("YT update activeState ytId=$ytId active=$isActive")
                    scripts += if (isActive) {
                        "window.desiredActive=true;if(window.applyTrailerActive){window.applyTrailerActive(true);}"
                    } else {
                        "window.desiredActive=false;if(window.applyTrailerActive){window.applyTrailerActive(false);}"
                    }
                }
                wv.tag = isMuted to isActive
                if (scripts.isNotEmpty()) {
                    wv.evaluateJavascript(scripts.joinToString(" "), null)
                }
            },
            modifier = modifier,
        )
    }
}

private fun applyCenterCropMatrix(textureView: TextureView, videoWidth: Int, videoHeight: Int) {
    val viewWidth = textureView.width.toFloat()
    val viewHeight = textureView.height.toFloat()
    if (viewWidth <= 0f || viewHeight <= 0f || videoWidth <= 0 || videoHeight <= 0) return

    val viewRatio = viewWidth / viewHeight
    val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()

    var scaleX = 1f
    var scaleY = 1f
    if (videoRatio > viewRatio) {
        scaleX = videoRatio / viewRatio
    } else {
        scaleY = viewRatio / videoRatio
    }

    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    textureView.setTransform(matrix)
}

internal fun isFatalYouTubeEmbedError(code: Int): Boolean =
    code in setOf(100, 101, 150, 152, 153)

internal fun describeYouTubeError(code: Int): String = when (code) {
    2 -> "invalid_param(2)"
    5 -> "html5_error(5)"
    100 -> "not_found_private(100)"
    101 -> "embed_blocked(101)"
    150 -> "embed_blocked(150)"
    152 -> "embed_restricted(152)"
    153 -> "player_config_error(153)"
    else -> "error($code)"
}

internal fun buildYouTubeEmbedHtml(videoId: String, startMuted: Boolean): String {
    val muteFlag = if (startMuted) 1 else 0
    val safeId = videoId.replace(Regex("[^a-zA-Z0-9_-]"), "")
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no"/>
          <meta name="referrer" content="origin"/>
          <style>
            * { margin: 0; padding: 0; box-sizing: border-box; }
            html, body { width: 100%; height: 100%; overflow: hidden; background: transparent; }
            #player, #fallbackFrame { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; border: 0; background: transparent; }
          </style>
        </head>
        <body>
          <div id="player"></div>
          <script src="https://www.youtube.com/iframe_api"></script>
          <script>
            var ytPlayer = null;
            var fallbackIframe = null;
            var isPlayerReady = false;
            var hasStartedPlaying = false;
            var cuedPlayTriggered = false;
            var fallbackUsed = false;
            var failureReported = false;
            var lastErrorCode = null;
            var startMuted = $muteFlag;
            window.desiredMuted = startMuted === 1;
            window.desiredActive = true;

            function reportPlayState() {
              if (!window.TrailerBridge) return;
              if (!window.desiredActive) {
                window.TrailerBridge.onTrailerState('paused');
              } else if (hasStartedPlaying) {
                window.TrailerBridge.onTrailerState(window.desiredMuted ? 'playing/muted' : 'playing/unmuted');
              }
            }

            window.applyTrailerMute = function(muted) {
              try {
                if (ytPlayer && typeof ytPlayer.mute === 'function') {
                  if (muted) ytPlayer.mute(); else ytPlayer.unMute();
                }
                if (fallbackIframe && fallbackIframe.contentWindow) {
                  fallbackIframe.contentWindow.postMessage(JSON.stringify({
                    event: 'command',
                    func: muted ? 'mute' : 'unMute',
                    args: []
                  }), '*');
                }
                reportPlayState();
              } catch (err) {}
            };

            window.applyTrailerActive = function(active) {
              try {
                if (ytPlayer && typeof ytPlayer.playVideo === 'function') {
                  if (active) ytPlayer.playVideo(); else ytPlayer.pauseVideo();
                }
                if (fallbackIframe && fallbackIframe.contentWindow) {
                  fallbackIframe.contentWindow.postMessage(JSON.stringify({
                    event: 'command',
                    func: active ? 'playVideo' : 'pauseVideo',
                    args: []
                  }), '*');
                }
                reportPlayState();
              } catch (err) {}
            };

            function triggerTrailerFailure(reason, code) {
              if (failureReported) return;
              failureReported = true;
              if (window.TrailerBridge) {
                if (typeof code === 'number') {
                  window.TrailerBridge.onTrailerErrorCode(code, reason);
                }
                window.TrailerBridge.onTrailerEvent('trailerFailed:' + reason);
                window.TrailerBridge.onTrailerError();
              }
            }

            function launchFallbackEmbed(reason, code) {
              if (fallbackUsed) {
                triggerTrailerFailure(reason, code);
                return;
              }
              fallbackUsed = true;
              if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
              if (window.TrailerBridge) {
                if (typeof code === 'number') {
                  window.TrailerBridge.onTrailerErrorCode(code, reason);
                }
                window.TrailerBridge.onTrailerEvent('launchFallback:' + reason);
              }
              try {
                if (ytPlayer && typeof ytPlayer.destroy === 'function') { ytPlayer.destroy(); }
              } catch (err) {}
              ytPlayer = null;
              var container = document.getElementById('player');
              if (container) { container.style.display = 'none'; }
              var mFlag = window.desiredMuted ? 1 : 0;
              var iframe = document.createElement('iframe');
              iframe.id = 'fallbackFrame';
              iframe.setAttribute('allow', 'autoplay; encrypted-media; picture-in-picture');
              iframe.setAttribute('referrerpolicy', 'origin');
              iframe.src = 'https://www.youtube-nocookie.com/embed/$safeId?autoplay=1&mute=' + mFlag + '&controls=0&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3&enablejsapi=1&origin=https%3A%2F%2Fcom.sakib.mymoviehouse';
              var fallbackTimer = setTimeout(function() {
                if (!hasStartedPlaying) { triggerTrailerFailure('fallbackTimeout', lastErrorCode); }
              }, 8500);
              var pingInterval = null;
              var pingCount = 0;
              var onMsg = function(ev) {
                try {
                  if (typeof ev.data !== 'string') return;
                  var payload = JSON.parse(ev.data);
                  if (payload && payload.event === 'onError') {
                    var errCode = (typeof payload.info === 'number') ? payload.info : lastErrorCode;
                    clearTimeout(fallbackTimer);
                    if (pingInterval) { clearInterval(pingInterval); pingInterval = null; }
                    triggerTrailerFailure('fallbackErr_' + errCode, errCode);
                    return;
                  }
                  if (payload && payload.info && typeof payload.info.playerState === 'number') {
                    var st = payload.info.playerState;
                    if (st === 1 || st === 3) {
                      hasStartedPlaying = true;
                      clearTimeout(fallbackTimer);
                      if (pingInterval) { clearInterval(pingInterval); pingInterval = null; }
                      if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
                      reportPlayState();
                    } else if (st === 0 && window.TrailerBridge) {
                      window.TrailerBridge.onTrailerEnded();
                    }
                  }
                } catch (err) {}
              };
              window.addEventListener('message', onMsg);
              iframe.onload = function() {
                if (window.TrailerBridge) { window.TrailerBridge.onTrailerEvent('fallbackLoaded'); }
                var sendListen = function() {
                  try {
                    if (iframe.contentWindow) {
                      iframe.contentWindow.postMessage(JSON.stringify({ event: 'listening' }), '*');
                    }
                  } catch (err) {}
                };
                sendListen();
                pingInterval = setInterval(function() {
                  pingCount++;
                  if (hasStartedPlaying || pingCount >= 8) {
                    clearInterval(pingInterval);
                    pingInterval = null;
                    return;
                  }
                  sendListen();
                }, 400);
              };
              iframe.onerror = function() {
                clearTimeout(fallbackTimer);
                if (pingInterval) { clearInterval(pingInterval); pingInterval = null; }
                triggerTrailerFailure('fallbackIframeError', lastErrorCode);
              };
              fallbackIframe = iframe;
              document.body.appendChild(iframe);
            }

            var readyTimer = setTimeout(function() {
              if (!isPlayerReady && !fallbackUsed) {
                launchFallbackEmbed('readyTimeout', null);
              }
            }, 6500);

            var playbackWatchdog = setTimeout(function() {
              if (!hasStartedPlaying) {
                if (!fallbackUsed) {
                  launchFallbackEmbed('playbackWatchdog', lastErrorCode);
                } else {
                  triggerTrailerFailure('playbackWatchdog', lastErrorCode);
                }
              }
            }, 11500);

            function onYouTubeIframeAPIReady() {
              if (window.TrailerBridge) { window.TrailerBridge.onTrailerEvent('apiReady'); }
              ytPlayer = new YT.Player('player', {
                videoId: '$safeId',
                playerVars: {
                  autoplay: 1,
                  controls: 0,
                  disablekb: 1,
                  fs: 0,
                  iv_load_policy: 3,
                  loop: 0,
                  modestbranding: 1,
                  playsinline: 1,
                  rel: 0,
                  mute: startMuted,
                  origin: 'https://com.sakib.mymoviehouse',
                  widget_referrer: 'https://com.sakib.mymoviehouse'
                },
                events: {
                  onReady: function(e) {
                    isPlayerReady = true;
                    if (readyTimer) { clearTimeout(readyTimer); readyTimer = null; }
                    if (window.TrailerBridge) { window.TrailerBridge.onTrailerEvent('onReady'); }
                    try {
                      if (window.desiredMuted) { e.target.mute(); } else { e.target.unMute(); }
                      if (window.desiredActive) { e.target.playVideo(); } else { e.target.pauseVideo(); }
                      if (window.desiredActive && !window.desiredMuted) {
                        setTimeout(function() {
                          try {
                            if (!hasStartedPlaying && ytPlayer && typeof ytPlayer.mute === 'function') {
                              ytPlayer.mute();
                              ytPlayer.playVideo();
                            }
                          } catch (err2) {}
                        }, 1200);
                      }
                    } catch (err) {}
                  },
                  onStateChange: function(e) {
                    if (window.TrailerBridge) { window.TrailerBridge.onTrailerEvent('state=' + e.data); }
                    if (e.data === 1) {
                      hasStartedPlaying = true;
                      if (readyTimer) { clearTimeout(readyTimer); readyTimer = null; }
                      if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
                      reportPlayState();
                    } else if (e.data === 3) {
                      hasStartedPlaying = true;
                      if (readyTimer) { clearTimeout(readyTimer); readyTimer = null; }
                      if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
                      if (window.TrailerBridge) { window.TrailerBridge.onTrailerState('buffering'); }
                    } else if (e.data === 2) {
                      if (window.TrailerBridge) { window.TrailerBridge.onTrailerState('paused'); }
                    }
                    if (e.data === 5 && !cuedPlayTriggered && window.desiredActive) {
                      cuedPlayTriggered = true;
                      try {
                        e.target.playVideo();
                      } catch (err) {}
                    }
                    if (e.data === 0 && window.TrailerBridge) {
                      window.TrailerBridge.onTrailerEnded();
                    }
                  },
                  onError: function(e) {
                    if (readyTimer) { clearTimeout(readyTimer); readyTimer = null; }
                    if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
                    var code = (e && typeof e.data === 'number') ? e.data : -1;
                    lastErrorCode = code;
                    if (window.TrailerBridge) {
                      window.TrailerBridge.onTrailerEvent('error=' + code);
                      window.TrailerBridge.onTrailerErrorCode(code, 'yt_onError');
                    }
                    if (code === 100) {
                      triggerTrailerFailure('notFound_' + code, code);
                    } else {
                      launchFallbackEmbed('ytErr_' + code, code);
                    }
                  }
                }
              });
            }
          </script>
        </body>
        </html>
    """.trimIndent()
}
