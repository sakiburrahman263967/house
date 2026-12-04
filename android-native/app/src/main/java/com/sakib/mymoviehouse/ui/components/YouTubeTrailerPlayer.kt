package com.sakib.mymoviehouse.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sakib.mymoviehouse.util.AppLogger

/**
 * Inline hero backdrop trailer player:
 * - Plays direct video URL with ExoPlayer if provided
 * - Otherwise embeds the resolved YouTube videoId via IFrame Player API (no controls, no loop)
 * - Supports dynamic mute/unmute toggle without recreating the player
 * - Notifies onEnded (show backdrop again, no loop) & onFailed (silent fallback to backdrop)
 */
@OptIn(UnstableApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeTrailerBackdrop(
    ytId: String?,
    directUrl: String?,
    isMuted: Boolean,
    isActive: Boolean,
    onEnded: () -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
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

    if (!directUrl.isNullOrBlank()) {
        val exoPlayer = remember(directUrl) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(directUrl))
                prepare()
                playWhenReady = isActive
                repeatMode = Player.REPEAT_MODE_OFF
            }
        }

        LaunchedEffect(exoPlayer, isMuted, isActive) {
            AppLogger.trailer("Direct trailer state update muted=$isMuted active=$isActive host=${AppLogger.maskUrl(directUrl)}")
            exoPlayer.volume = if (isMuted) 0f else 1f
            exoPlayer.playWhenReady = isActive
            if (exoPlayer.playbackState == Player.STATE_READY) {
                currentOnStatusUpdate?.invoke(
                    when {
                        !isActive -> "paused"
                        isMuted -> "playing/muted"
                        else -> "playing/unmuted"
                    }
                )
            }
        }

        DisposableEffect(exoPlayer) {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        AppLogger.trailer("Direct trailer READY muted=$isMuted")
                        currentOnStatusUpdate?.invoke(if (isMuted) "playing/muted" else "playing/unmuted")
                    } else if (playbackState == Player.STATE_ENDED) {
                        AppLogger.trailer("Direct trailer ENDED")
                        currentOnStatusUpdate?.invoke("ended")
                        currentOnEnded()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    AppLogger.trailerError("Direct trailer ExoPlayer error: ${error.errorCodeName}", error)
                    currentOnErrorCode?.invoke(error.errorCode, error.errorCodeName)
                    currentOnFailed()
                }
            }
            exoPlayer.addListener(listener)
            onDispose {
                exoPlayer.removeListener(listener)
                exoPlayer.release()
            }
        }

        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
            },
            modifier = modifier,
        )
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

                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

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

                    loadDataWithBaseURL("https://www.youtube-nocookie.com/", html, "text/html", "UTF-8", null)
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
          <style>
            * { margin: 0; padding: 0; box-sizing: border-box; }
            html, body { width: 100%; height: 100%; overflow: hidden; background: transparent; }
            #player, #fallbackFrame { position: absolute; top: 50%; left: 50%; width: 130%; height: 130%; transform: translate(-50%, -50%); pointer-events: none; border: 0; background: transparent; }
          </style>
        </head>
        <body>
          <div id="player"></div>
          <script src="https://www.youtube-nocookie.com/iframe_api"></script>
          <script>
            var ytPlayer = null;
            var fallbackIframe = null;
            var isPlayerReady = false;
            var hasStartedPlaying = false;
            var cuedPlayTriggered = false;
            var fallbackUsed = false;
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
              iframe.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
              iframe.src = 'https://www.youtube.com/embed/$safeId?autoplay=1&mute=' + mFlag + '&controls=0&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3&enablejsapi=1';
              var fallbackTimer = setTimeout(function() {
                if (!hasStartedPlaying) { triggerTrailerFailure('fallbackTimeout', lastErrorCode); }
              }, 4500);
              var onMsg = function(ev) {
                try {
                  if (typeof ev.data !== 'string') return;
                  var payload = JSON.parse(ev.data);
                  if (payload && payload.info && typeof payload.info.playerState === 'number') {
                    var st = payload.info.playerState;
                    if (st === 1 || st === 3) {
                      hasStartedPlaying = true;
                      clearTimeout(fallbackTimer);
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
                try {
                  iframe.contentWindow.postMessage(JSON.stringify({ event: 'listening' }), '*');
                } catch (err) {}
              };
              iframe.onerror = function() {
                clearTimeout(fallbackTimer);
                triggerTrailerFailure('fallbackIframeError', lastErrorCode);
              };
              fallbackIframe = iframe;
              document.body.appendChild(iframe);
            }

            var readyTimer = setTimeout(function() {
              if (!isPlayerReady && !fallbackUsed) {
                launchFallbackEmbed('readyTimeout', null);
              }
            }, 4500);

            var playbackWatchdog = setTimeout(function() {
              if (!hasStartedPlaying) {
                triggerTrailerFailure('playbackWatchdog', lastErrorCode);
              }
            }, 6500);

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
                  origin: 'https://www.youtube-nocookie.com',
                  widget_referrer: 'https://www.youtube-nocookie.com'
                },
                events: {
                  onReady: function(e) {
                    isPlayerReady = true;
                    if (readyTimer) { clearTimeout(readyTimer); readyTimer = null; }
                    if (window.TrailerBridge) { window.TrailerBridge.onTrailerEvent('onReady'); }
                    try {
                      if (window.desiredMuted) { e.target.mute(); } else { e.target.unMute(); }
                      if (window.desiredActive) { e.target.playVideo(); } else { e.target.pauseVideo(); }
                    } catch (err) {}
                  },
                  onStateChange: function(e) {
                    if (window.TrailerBridge) { window.TrailerBridge.onTrailerEvent('state=' + e.data); }
                    if (e.data === 1) {
                      hasStartedPlaying = true;
                      if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
                      reportPlayState();
                    } else if (e.data === 3) {
                      hasStartedPlaying = true;
                      if (playbackWatchdog) { clearTimeout(playbackWatchdog); playbackWatchdog = null; }
                      if (window.TrailerBridge) { window.TrailerBridge.onTrailerState('buffering'); }
                    } else if (e.data === 2) {
                      if (window.TrailerBridge) { window.TrailerBridge.onTrailerState('paused'); }
                    }
                    if (e.data === 5 && !cuedPlayTriggered && window.desiredActive) {
                      cuedPlayTriggered = true;
                      try { e.target.playVideo(); } catch (err) {}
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
                    // 100=not found/private, 101/150/152=embed blocked, 153=config/referrer restricted, 2=invalid param, 5=HTML5
                    if (code === 100 || code === 101 || code === 150) {
                      triggerTrailerFailure('embedBlocked_' + code, code);
                    } else if (code === 152 || code === 153 || code === 5 || code === 2) {
                      launchFallbackEmbed('ytErr_' + code, code);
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
