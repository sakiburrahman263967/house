package com.sakib.mymoviehouse.ui.components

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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.viewmodel.detectLiveCategory
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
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

    var reloadNonce by remember { mutableIntStateOf(0) }
    var isBuffering by remember(channel.url, reloadNonce) { mutableStateOf(true) }
    var isPlaying by remember(channel.url, reloadNonce) { mutableStateOf(true) }
    var streamError by remember(channel.url, reloadNonce) { mutableStateOf<String?>(null) }

    // Unified LibVLC engine (single player for PiP + expanded inline).
    // Guarded: a blank/unsupported URL (e.g. from a stale cached channel) or a
    // failed native init must never crash the app — the overlay shows its
    // error state instead.
    val vlcSession = remember(context, channel.url, channel.headers, reloadNonce) {
        val safeUrl = runCatching { channel.url }.getOrNull().orEmpty().trim()
        val safeHeaders = runCatching { channel.headers }.getOrNull() ?: emptyMap()
        val lowerUrl = safeUrl.lowercase()
        val hasSupportedScheme = lowerUrl.startsWith("http://") ||
            lowerUrl.startsWith("https://") ||
            lowerUrl.startsWith("rtmp://") ||
            lowerUrl.startsWith("rtsp://")
        if (safeUrl.isBlank() || !hasSupportedScheme) {
            null
        } else {
            runCatching {
                val options = arrayListOf(
                    "--aout=opensles",
                    "--http-reconnect",
                    "--network-caching=2500",
                    "--no-drop-late-frames",
                    "--no-skip-frames",
                )
                val libVlc = LibVLC(context, options)
                val player = MediaPlayer(libVlc)
                val media = Media(libVlc, android.net.Uri.parse(safeUrl)).apply {
                    setHWDecoderEnabled(true, false)
                    addOption(":network-caching=2500")
                    (safeHeaders["User-Agent"] ?: safeHeaders["user-agent"]
                        ?: "MyMovieHouse-LiveTV/2.0 (LibVLC)").let { addOption(":http-user-agent=$it") }
                    (safeHeaders["Referer"] ?: safeHeaders["referer"])?.let {
                        addOption(":http-referrer=$it")
                    }
                    safeHeaders.forEach { (k, v) ->
                        if (!k.equals("User-Agent", true) && !k.equals("Referer", true)) {
                            addOption(":http-header=$k: $v")
                        }
                    }
                }
                player.media = media
                media.release()
                libVlc to player
            }.getOrNull()
        }
    }
    val vlcPlayer = vlcSession?.second
    val effectiveStreamError = streamError
        ?: if (vlcSession == null) "Invalid or unsupported stream URL" else null

    LaunchedEffect(channel.url, channel.headers, reloadNonce) {
        isBuffering = true
        streamError = null
    }

    LaunchedEffect(session.isMuted, vlcPlayer) {
        runCatching { vlcPlayer?.setVolume(if (session.isMuted) 0 else 100) }
    }

    DisposableEffect(vlcSession) {
        val (libVlc, mp) = vlcSession ?: return@DisposableEffect onDispose { }
        mp.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Opening -> {
                    isBuffering = true
                }
                MediaPlayer.Event.Buffering -> {
                    isBuffering = event.buffering < 99f
                }
                MediaPlayer.Event.Playing -> {
                    isBuffering = false
                    isPlaying = true
                    streamError = null
                    runCatching { mp.setVolume(if (session.isMuted) 0 else 100) }
                }
                MediaPlayer.Event.Paused -> {
                    isPlaying = false
                }
                MediaPlayer.Event.EndReached -> {
                    isPlaying = false
                    isBuffering = false
                }
                MediaPlayer.Event.EncounteredError -> {
                    isBuffering = false
                    isPlaying = false
                    streamError = "Live stream format error"
                }
            }
        }
        mp.play()
        onDispose {
            mp.setEventListener(null)
            runCatching { mp.stop() }
            runCatching { mp.detachViews() }
            runCatching { mp.release() }
            runCatching { libVlc.release() }
        }
    }

    val togglePlayPause: () -> Unit = {
        val player = vlcPlayer
        if (player == null) {
            reloadNonce++
        } else if (runCatching { player.isPlaying }.getOrDefault(false)) {
            runCatching { player.pause() }
        } else {
            if (streamError != null) {
                reloadNonce++
            } else {
                runCatching { player.play() }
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
            vlcPlayer = vlcPlayer,
            isBuffering = isBuffering && effectiveStreamError == null,
            isPlaying = isPlaying,
            streamError = effectiveStreamError,
            onTogglePlayPause = togglePlayPause,
            onRetry = { reloadNonce++ },
            onPrevChannel = onPrevChannel,
            onNextChannel = onNextChannel,
            onSelectChannel = onSelectChannel,
            onShrinkToPip = { onToggleExpand(false) },
            onToggleMute = onToggleMute,
            onOpenFullscreenLandscape = { onOpenFullscreenLandscape(channel) },
            onClose = onClose,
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
                    .background(Color(0xFF0E1424))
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
                    if (vlcPlayer != null) {
                        AndroidView(
                            factory = { ctx ->
                                VLCVideoLayout(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    runCatching { vlcPlayer.attachViews(this, null, true, true) }
                                }
                            },
                            update = { layout ->
                                runCatching { vlcPlayer.attachViews(layout, null, true, true) }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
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
                                        .clickable { onOpenFullscreenLandscape(channel) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text("Open VLC Full", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
                                    .clickable { onOpenFullscreenLandscape(channel) },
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
    vlcPlayer: MediaPlayer?,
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
            .background(Color(0xFF060810))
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
                .background(Color(0xFF0E1424))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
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
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOfNotNull("LIVE", currentCategory, channel.playlistName).joinToString(" • "),
                        color = GlassColors.AccentCyan,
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
                        Icon(Icons.Filled.PictureInPictureAlt, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(14.dp))
                        Text("Mini PiP", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                GlassPillButton(
                    onClick = onClose,
                    containerColor = GlassColors.Rose.copy(alpha = 0.25f),
                    borderColor = GlassColors.Rose.copy(alpha = 0.55f),
                ) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.padding(7.dp).size(16.dp))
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
            if (vlcPlayer != null) {
                AndroidView(
                    factory = { ctx ->
                        VLCVideoLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            runCatching { vlcPlayer.attachViews(this, null, true, true) }
                        }
                    },
                    update = { layout -> runCatching { vlcPlayer.attachViews(layout, null, true, true) } },
                    modifier = Modifier.fillMaxSize(),
                )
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
                        GlassPillButton(onClick = onRetry) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.Refresh, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Text("Retry", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        AccentPillButton(onClick = onOpenFullscreenLandscape) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.Fullscreen, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                Text("Open Fullscreen VLC", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                        Icon(Icons.Filled.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("Prev", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                GlassPillButton(onClick = onTogglePlayPause) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = "Play or Pause",
                        tint = Color.White,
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
                        Text("Next", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Icon(Icons.Filled.SkipNext, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPillButton(onClick = onToggleMute) {
                    Icon(
                        imageVector = if (session.isMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = "Mute",
                        tint = Color.White,
                        modifier = Modifier.padding(8.dp).size(18.dp),
                    )
                }
                AccentPillButton(onClick = onOpenFullscreenLandscape) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Filled.Fullscreen, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("Fullscreen Landscape", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Related Channels Tray (matches LiveTv.jsx bottom tray)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0E1424))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                .padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Related Channels (${relatedItems.size}) — Tap to zap",
                color = Color.White,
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
                                .background(Color.Black.copy(alpha = 0.55f)),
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
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = detectLiveCategory(ch),
                                color = if (isCurrent) Color.White else GlassColors.TextTertiary,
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
