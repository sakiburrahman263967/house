package com.sakib.mymoviehouse.ui.components

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.remote.IptvClient
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.HeroOverlayColors
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.viewmodel.detectLiveCategory
import com.sakib.mymoviehouse.player.mpv.MpvPlayerWrapper
import kotlin.math.roundToInt

data class LivePipSession(
    val channels: List<IptvChannel>,
    val currentIndex: Int,
    val isExpanded: Boolean = false,
    val isMuted: Boolean = false,
) {
    val currentChannel: IptvChannel?
        get() = channels.getOrNull(currentIndex)
}

@Composable
fun LiveTvPipOverlay(
    session: LivePipSession,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onSelectChannel: (Int) -> Unit,
    onToggleExpand: (Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onOpenFullscreenLandscape: (IptvChannel) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val channel = session.currentChannel ?: return
    val context = LocalContext.current
    val density = LocalDensity.current
    val latestMuted by rememberUpdatedState(session.isMuted)

    val (cleanUrl, normalizedHeaders) = remember(channel.url, channel.headers) {
        val rawUrl = try { channel.url } catch (_: Throwable) { "" }
        val rawHeaders: Map<String, String> = try {
            channel.headers.orEmpty()
        } catch (_: Throwable) {
            emptyMap()
        }
        val (urlPart, parsedHeaders) = IptvClient.splitUrlAndPipeHeaders(rawUrl, rawHeaders)
        val withUa = LinkedHashMap(parsedHeaders)
        if (withUa.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            withUa["User-Agent"] = IptvClient.DEFAULT_LIVE_USER_AGENT
        }
        urlPart to withUa.toMap()
    }

    var reloadNonce by remember { mutableIntStateOf(0) }
    var retryAttempt by remember(cleanUrl, normalizedHeaders, reloadNonce) { mutableIntStateOf(0) }
    var isBuffering by remember(cleanUrl, reloadNonce) { mutableStateOf(true) }
    var isPlaying by remember(cleanUrl, reloadNonce) { mutableStateOf(false) }
    var streamError by remember(cleanUrl, reloadNonce) { mutableStateOf<String?>(null) }
    var mpvPlayer by remember { mutableStateOf<MpvPlayerWrapper?>(null) }
    val activePlayerHolder = remember { arrayOfNulls<MpvPlayerWrapper>(1) }

    val releaseActivePlayer: () -> Unit = remember {
        {
            val old = activePlayerHolder[0]
            activePlayerHolder[0] = null
            mpvPlayer = null
            if (old != null) {
                old.onEvent = null
                try { old.stop() } catch (_: Throwable) {}
                try { old.detachViews() } catch (_: Throwable) {}
                try { old.release() } catch (_: Throwable) {}
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            releaseActivePlayer()
        }
    }

    // Create and load the MPV wrapper strictly inside LaunchedEffect:
    // 1. Release the previous wrapper BEFORE creating the next so the singleton
    //    MPVLib core never emits a stale END_FILE error into the new observer.
    // 2. Call newPlayer.load() BEFORE exposing `mpvPlayer` to Compose so
    //    `surfaceView` is still null and MpvPlayerWrapper queues the load until
    //    SurfaceHolder.Callback.surfaceCreated attaches a valid ANativeWindow.
    LaunchedEffect(context, cleanUrl, normalizedHeaders, reloadNonce, retryAttempt) {
        releaseActivePlayer()
        isBuffering = true
        isPlaying = false
        streamError = null

        val lowerUrl = cleanUrl.lowercase()
        val hasSupportedScheme = lowerUrl.startsWith("http://") ||
            lowerUrl.startsWith("https://") ||
            lowerUrl.startsWith("rtmp://") ||
            lowerUrl.startsWith("rtsp://")
        if (cleanUrl.isBlank() || !hasSupportedScheme) {
            isBuffering = false
            streamError = "Invalid or unsupported stream URL"
            return@LaunchedEffect
        }

        val canUpgradeHttps = lowerUrl.startsWith("http://")
        val useSoftwareDecode = retryAttempt >= 1
        val attemptUrl = if (retryAttempt >= 2 && canUpgradeHttps) {
            "https://" + cleanUrl.substring("http://".length)
        } else {
            cleanUrl
        }
        val maxAttempt = if (canUpgradeHttps) 2 else 1

        val options = listOf(
            "--ao=audiotrack",
            if (useSoftwareDecode) "--hwdec=no" else "--hwdec=mediacodec-copy",
            "--hwdec-codecs=all",
            "--cache=yes",
            "--cache-secs=15",
            "--demuxer-readahead-secs=10",
            "--demuxer-max-bytes=48MiB",
            "--stream-lavf-o=reconnect=1,reconnect_streamed=1,reconnect_delay_max=5",
            "--force-seekable=no",
            "--keep-open=no",
            "--ytdl=no",
            "--tls-verify=no",
        )

        val newPlayer = try {
            MpvPlayerWrapper.create(context, options)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
        if (newPlayer == null) {
            isBuffering = false
            streamError = "Player could not be initialized"
            return@LaunchedEffect
        }

        activePlayerHolder[0] = newPlayer
        newPlayer.onEvent = { event ->
            if (activePlayerHolder[0] === newPlayer) {
                when (event.type) {
                    "Opening" -> {
                        isBuffering = true
                        streamError = null
                    }
                    "Buffering" -> {
                        isBuffering = (event.value as? Float ?: 0f) < 1.5f && !isPlaying
                    }
                    "Playing" -> {
                        isBuffering = false
                        isPlaying = true
                        streamError = null
                        try { newPlayer.volume = if (latestMuted) 0 else 100 } catch (_: Throwable) {}
                    }
                    "Paused" -> {
                        isPlaying = false
                    }
                    "EndReached" -> {
                        isPlaying = false
                        isBuffering = false
                        if (retryAttempt < maxAttempt) {
                            retryAttempt += 1
                        } else {
                            streamError = "Live stream disconnected"
                        }
                    }
                    "Error" -> {
                        val reason = (event.value as? String)?.takeIf { it.isNotBlank() }
                        AppLogger.liveTvWarn(
                            "live stream error attempt=$retryAttempt/$maxAttempt sw=$useSoftwareDecode host=${AppLogger.maskUrl(attemptUrl)} reason=$reason"
                        )
                        if (retryAttempt < maxAttempt) {
                            retryAttempt += 1
                        } else {
                            isBuffering = false
                            isPlaying = false
                            streamError = reason ?: "Could not play this live stream"
                        }
                    }
                }
            }
        }

        try {
            if (normalizedHeaders.keys.none { it.equals("Referer", ignoreCase = true) || it.equals("Referrer", ignoreCase = true) }) {
                newPlayer.setProperty("referrer", "")
            }
            newPlayer.hwDecoderEnabled = !useSoftwareDecode
            newPlayer.volume = if (latestMuted) 0 else 100
            newPlayer.load(Uri.parse(attemptUrl), normalizedHeaders)
            newPlayer.play()
            mpvPlayer = newPlayer
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.liveTvError("live stream load threw host=${AppLogger.maskUrl(attemptUrl)}", e)
            isBuffering = false
            isPlaying = false
            streamError = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Could not play this live stream"
        }
    }

    LaunchedEffect(session.isMuted, mpvPlayer) {
        try { mpvPlayer?.volume = if (session.isMuted) 0 else 100 } catch (_: Throwable) {}
    }

    val effectiveStreamError = streamError
    val triggerRetry: () -> Unit = { reloadNonce++ }
    val openFullscreenSafe: () -> Unit = {
        releaseActivePlayer()
        onOpenFullscreenLandscape(channel.copy(url = cleanUrl, headers = normalizedHeaders))
    }

    val togglePlayPause: () -> Unit = {
        val player = mpvPlayer
        if (player == null) {
            triggerRetry()
        } else if (try { player.isPlaying } catch (_: Throwable) { false }) {
            try { player.pause() } catch (_: Throwable) {}
        } else {
            if (streamError != null) {
                triggerRetry()
            } else {
                try { player.play() } catch (_: Throwable) {}
            }
        }
    }

    if (session.isExpanded) {
        BackHandler {
            onToggleExpand(false)
        }
        ExpandedLiveInlineOverlay(
            session = session,
            channel = channel,
            mpvPlayer = mpvPlayer,
            isBuffering = isBuffering && effectiveStreamError == null,
            isPlaying = isPlaying,
            streamError = effectiveStreamError,
            onTogglePlayPause = togglePlayPause,
            onRetry = triggerRetry,
            onPrevChannel = onPrevChannel,
            onNextChannel = onNextChannel,
            onSelectChannel = onSelectChannel,
            onShrinkToPip = { onToggleExpand(false) },
            onToggleMute = onToggleMute,
            onOpenFullscreenLandscape = openFullscreenSafe,
            onClose = {
                releaseActivePlayer()
                onClose()
            },
            modifier = modifier,
        )
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }
            val pipWidthDp = 248.dp
            val pipWidthPx = with(density) { pipWidthDp.toPx() }
            val pipApproxHeightPx = with(density) { 186.dp.toPx() }
            val marginPx = with(density) { 14.dp.toPx() }
            val bottomClearancePx = with(density) { 96.dp.toPx() }
            val topClearancePx = with(density) { 42.dp.toPx() }

            val maxX = (widthPx - pipWidthPx - marginPx).coerceAtLeast(marginPx)
            val maxY = (heightPx - pipApproxHeightPx - bottomClearancePx).coerceAtLeast(topClearancePx)

            var offsetX by remember(maxWidth) { mutableFloatStateOf(maxX) }
            var offsetY by remember(maxHeight) { mutableFloatStateOf(maxY) }

            LaunchedEffect(maxX, maxY) {
                offsetX = offsetX.coerceIn(marginPx, maxX)
                offsetY = offsetY.coerceIn(topClearancePx, maxY)
            }

            Column(
                modifier = Modifier
                    .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                    .width(pipWidthDp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF101012))
                    .border(1.2.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
                    .pointerInput(maxX, maxY) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            offsetX = (offsetX + dragAmount.x).coerceIn(marginPx, maxX)
                            offsetY = (offsetY + dragAmount.y).coerceIn(topClearancePx, maxY)
                        }
                    },
            ) {
                // Draggable PiP Header Bar (matches LiveTv.jsx LivePipWidget)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DragIndicator,
                            contentDescription = "Drag",
                            tint = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier.size(14.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(GlassColors.Rose)
                        )
                        Text(
                            text = channel.name,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        PipMiniIconBtn(
                            onClick = onPrevChannel,
                            enabled = session.channels.size > 1,
                            containerColor = Color.White.copy(alpha = 0.12f),
                        ) {
                            Icon(Icons.Filled.SkipPrevious, "Previous Channel", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        PipMiniIconBtn(
                            onClick = onNextChannel,
                            enabled = session.channels.size > 1,
                            containerColor = Color.White.copy(alpha = 0.12f),
                        ) {
                            Icon(Icons.Filled.SkipNext, "Next Channel", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        PipMiniIconBtn(
                            onClick = { onToggleExpand(true) },
                            containerColor = GlassColors.Accent.copy(alpha = 0.85f),
                        ) {
                            Icon(Icons.Filled.OpenInFull, "Expand Player", tint = Color.White, modifier = Modifier.size(12.dp))
                        }
                        PipMiniIconBtn(
                            onClick = onClose,
                            containerColor = GlassColors.Rose.copy(alpha = 0.75f),
                        ) {
                            Icon(Icons.Filled.Close, "Close PiP", tint = Color.White, modifier = Modifier.size(12.dp))
                        }
                    }
                }

                // 16:9 Live Video Viewport
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black),
                ) {
                    val activeMp = mpvPlayer
                    if (activeMp != null) {
                        key(activeMp) {
                            AndroidView(
                                factory = { ctx ->
                                    val surface = android.view.SurfaceView(ctx)
                                    surface.layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    activeMp.setVideoSurface(surface)
                                    surface
                                },
                                update = { layout ->
                                    activeMp.setVideoSurface(layout)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    if (isBuffering && effectiveStreamError == null) {
                        CircularProgressIndicator(
                            color = GlassColors.Rose,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(24.dp),
                            strokeWidth = 2.5.dp,
                        )
                    }

                    if (effectiveStreamError != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.82f))
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = "Stream failed in mini player",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                modifier = Modifier.padding(top = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(PillShape)
                                        .background(Color.White.copy(alpha = 0.16f))
                                        .clickable { reloadNonce++ }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text("Retry", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(PillShape)
                                        .background(GlassColors.Accent)
                                        .clickable { openFullscreenSafe() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text("Open MPV Full", color = GlassColors.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Bottom Mini Controls Bar (Sound / PlayPause / Fullscreen / LIVE)
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 5.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.68f))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onToggleMute() }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = if (session.isMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                    contentDescription = "Mute",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = if (session.isMuted) "Muted" else "Sound",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }

                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = "Play or Pause",
                                tint = Color.White,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { togglePlayPause() },
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "● LIVE",
                                color = GlassColors.Rose,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                            )
                            Icon(
                                imageVector = Icons.Filled.Fullscreen,
                                contentDescription = "Fullscreen Landscape",
                                tint = GlassColors.AccentCyan,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { openFullscreenSafe() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpandedLiveInlineOverlay(
    session: LivePipSession,
    channel: IptvChannel,
    mpvPlayer: MpvPlayerWrapper?,
    isBuffering: Boolean,
    isPlaying: Boolean,
    streamError: String?,
    onTogglePlayPause: () -> Unit,
    onRetry: () -> Unit,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onSelectChannel: (Int) -> Unit,
    onShrinkToPip: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenFullscreenLandscape: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentCategory = remember(channel) { detectLiveCategory(channel) }
    val relatedItems = remember(session.channels, session.currentIndex, currentCategory) {
        val indexed = session.channels.mapIndexed { idx, ch -> idx to ch }
        val sameCategory = indexed.filter { (_, ch) -> detectLiveCategory(ch).equals(currentCategory, true) }
        val pool = if (sameCategory.size >= 4) sameCategory else indexed
        pool.take(40)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(GlassColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Top Quick Remote Deck (matches LiveTv.jsx Expanded Player Deck)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(GlassColors.Surface)
                .border(1.dp, GlassColors.GlassBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(GlassColors.Rose)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channel.name,
                        color = GlassColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull("LIVE", currentCategory, channel.playlistName).joinToString(" • "),
                        color = GlassColors.TextSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassPillButton(onClick = onShrinkToPip) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.PictureInPictureAlt, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(14.dp))
                        Text("Mini PiP", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                GlassPillButton(
                    onClick = onClose,
                    containerColor = GlassColors.Rose.copy(alpha = 0.18f),
                    borderColor = GlassColors.Rose.copy(alpha = 0.55f),
                ) {
                    Icon(Icons.Filled.Close, "Close", tint = GlassColors.Rose, modifier = Modifier.padding(7.dp).size(16.dp))
                }
            }
        }

        // Video Stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp)),
        ) {
            if (mpvPlayer != null) {
                key(mpvPlayer) {
                    AndroidView(
                        factory = { ctx ->
                            val surface = android.view.SurfaceView(ctx)
                            surface.layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            mpvPlayer.setVideoSurface(surface)
                            surface
                        },
                        update = { layout ->
                            mpvPlayer.setVideoSurface(layout)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            if (isBuffering && streamError == null) {
                CircularProgressIndicator(
                    color = GlassColors.Rose,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            if (streamError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.85f))
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = streamError,
                        color = GlassColors.Rose,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassPillButton(
                            onClick = onRetry,
                            containerColor = HeroOverlayColors.PillContainer,
                            borderColor = HeroOverlayColors.PillBorder,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.Refresh, null, tint = HeroOverlayColors.TextPrimary, modifier = Modifier.size(15.dp))
                                Text("Retry", color = HeroOverlayColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        AccentPillButton(onClick = onOpenFullscreenLandscape) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.Fullscreen, null, tint = GlassColors.Black, modifier = Modifier.size(15.dp))
                                Text("Open Fullscreen MPV", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Channel Zapping + Playback Action Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPillButton(
                    onClick = onPrevChannel,
                    enabled = session.channels.size > 1,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.SkipPrevious, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(16.dp))
                        Text("Prev", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                GlassPillButton(onClick = onTogglePlayPause) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = "Play or Pause",
                        tint = GlassColors.TextPrimary,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
                GlassPillButton(
                    onClick = onNextChannel,
                    enabled = session.channels.size > 1,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Next", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Icon(Icons.Filled.SkipNext, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPillButton(onClick = onToggleMute) {
                    Icon(
                        imageVector = if (session.isMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = "Mute",
                        tint = GlassColors.TextPrimary,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
                AccentPillButton(onClick = onOpenFullscreenLandscape) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Filled.Fullscreen, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                        Text("Fullscreen Landscape", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Related Channels Tray (matches LiveTv.jsx bottom tray)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(GlassColors.Surface)
                .border(1.dp, GlassColors.GlassBorder, RoundedCornerShape(18.dp))
                .padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Related Channels (${relatedItems.size}) — Tap to zap",
                color = GlassColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = relatedItems,
                    key = { idx, pair -> "rel_${idx}_${pair.second.id}" },
                    contentType = { _, _ -> "pip_related_channel" },
                ) { _, (origIdx, ch) ->
                    val isCurrent = origIdx == session.currentIndex
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isCurrent) GlassColors.Rose.copy(alpha = 0.28f)
                                else GlassColors.SurfaceVariant
                            )
                            .clickable { onSelectChannel(origIdx) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(GlassColors.GlassFillStrong),
                            contentAlignment = Alignment.Center,
                        ) {
                            val logoUrl = ch.logo
                            if (!logoUrl.isNullOrBlank()) {
                                val logoReq = remember(context, logoUrl) {
                                    ImageRequest.Builder(context)
                                        .data(logoUrl)
                                        .size(96, 96)
                                        .precision(Precision.INEXACT)
                                        .allowRgb565(true)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = logoReq,
                                    contentDescription = ch.name,
                                    modifier = Modifier.fillMaxSize().padding(3.dp),
                                    contentScale = ContentScale.Fit,
                                )
                            } else {
                                Icon(Icons.Filled.LiveTv, null, tint = GlassColors.TextTertiary, modifier = Modifier.size(16.dp))
                            }
                        }
                        Column(modifier = Modifier.width(112.dp)) {
                            Text(
                                text = ch.name,
                                color = GlassColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = detectLiveCategory(ch),
                                color = if (isCurrent) GlassColors.TextPrimary else GlassColors.TextTertiary,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PipMiniIconBtn(
    onClick: () -> Unit,
    enabled: Boolean = true,
    containerColor: Color,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (enabled) containerColor else containerColor.copy(alpha = 0.35f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
