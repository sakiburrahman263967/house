package com.sakib.mymoviehouse.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon as AndroidIcon
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Rational
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Lifecycle
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.core.content.FileProvider
import androidx.core.window.WindowCompat
import androidx.core.window.WindowInsetsCompat
import com.sakib.mymoviehouse.data.model.ResolvedStream
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.SubtitleCue
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.player.mpv.MpvPlayerWrapper
import com.sakib.mymoviehouse.player.mpv.MpvEvent
import com.sakib.mymoviehouse.player.mpv.buildContentUri
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.NetworkUtils
import com.sakib.mymoviehouse.util.SizeRangeReducer
import com.sakib.mymoviehouse.util.PlaybackMode
import com.sakib.mymoviehouse.util.FastStartPicker
import com.sakib.mymoviehouse.util.HostLatencyTracker
import com.sakib.mymoviehouse.util.MediaFileInspector
import com.sakib.mymoviehouse.util.DownloadEngine
import com.sakib.mymoviehouse.util.HttpClients
import com.sakib.mymoviehouse.ui.player.AudioEffectsHelper
import com.sakib.mymoviehouse.ui.player.VideoColorEffectApplier
import com.sakib.mymoviehouse.ui.VideoEqState
import com.sakib.mymoviehouse.ui.EqPreset
import com.sakib.mymoviehouse.ui.player.PlayerSettingsTab
import com.sakib.mymoviehouse.ui.player.PlayerOverlayPopup
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.google.gson.Gson
import androidx.compose.foundation.lazy.LazyListScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

const val DUMMY_VIDEO_URL = "dummy://no-url"

/**
 * VideoPlayerScreen — MPV-infinity based unified video player.
 * UI matches the reference design: top bar with title/controls, center play/pause,
 * bottom control row, and progress bar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoPlayerScreen(
    modifier: Modifier = Modifier,
    streamUrl: String = DUMMY_VIDEO_URL,
    rawUrl: String = streamUrl,
    headersJson: String = "",
    subtitlesJson: String = "",
    allStreams: List<ResolvedStream> = emptyList(),
    title: String = "MyMovieHouse",
    preferLibVlcInitially: Boolean = false,
    isEmbedStream: Boolean = false,
    isLiveTv: Boolean = false,
    mediaId: String? = null,
    mediaType: String = "movie",
    posterUrl: String? = null,
    backdropUrl: String? = null,
    episodeLabel: String? = null,
    resumePositionMs: Long = 0L,
    liveChannels: List<IptvChannel> = emptyList(),
    onSelectLiveChannel: ((Int) -> Unit)? = null,
    onPrevChannel: (() -> Unit)? = null,
    onNextChannel: (() -> Unit)? = null,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    val homeRepository = remember { HomeRepository() }
    val baseSeriesId = remember(mediaId) { extractBaseSeriesId(mediaId) }
    val initialTargetId = remember(mediaId, mediaType, episodeLabel) {
        computeEpisodeTargetId(mediaId, mediaType, episodeLabel)
    }

    var currentStreamTargetId by remember(initialTargetId) { mutableStateOf(initialTargetId) }
    var currentTitle by remember(title) { mutableStateOf(title) }
    var currentEpisodeLabel by remember(episodeLabel) { mutableStateOf(episodeLabel) }

    var liveRawStreams by remember(allStreams, mediaId) { mutableStateOf(allStreams) }
    var activeStreamUrl by remember(streamUrl) { mutableStateOf(streamUrl) }
    var activeRawUrl by remember(rawUrl, streamUrl) { mutableStateOf(rawUrl) }
    var activeHeaders by remember(headersJson) { mutableStateOf(parseHeadersJson(headersJson)) }

    val sortedStreams = remember(liveRawStreams, activeStreamUrl) {
        StreamUrlResolver.sortStreamsForResourceBox(
            liveRawStreams,
            activeStreamUrl.takeIf { it != DUMMY_VIDEO_URL },
        )
    }
    val initialStreamObj = remember(streamUrl, allStreams) {
        allStreams.firstOrNull { it.playableUrl == streamUrl }
    }
    var activeIsEmbed by remember(streamUrl, isEmbedStream, initialStreamObj) {
        mutableStateOf(isEmbedStream || initialStreamObj?.isEmbed == true)
    }
    var embedLoadProgress by remember(activeStreamUrl, activeIsEmbed) { mutableIntStateOf(0) }

    var playerAddonStatuses by remember(mediaId) { mutableStateOf<List<AddonScanStatus>>(emptyList()) }
    var isScanningResources by remember(mediaId) { mutableStateOf(false) }
    var hasManualChoice by remember(mediaId, streamUrl) {
        mutableStateOf(streamUrl != DUMMY_VIDEO_URL && streamUrl.isNotBlank())
    }
    var manualPanelTouched by remember(mediaId) { mutableStateOf(false) }
    var resourceReloadNonce by remember { mutableIntStateOf(0) }

    val isOfflineLocal = remember(activeStreamUrl) {
        activeStreamUrl.startsWith("content://", ignoreCase = true) ||
            activeStreamUrl.startsWith("file://", ignoreCase = true) ||
            activeStreamUrl.startsWith("/")
    }
    var activeServerLabel by remember(initialStreamObj, isLiveTv, activeIsEmbed, streamUrl) {
        mutableStateOf(
            initialStreamObj?.serverLabel ?: when {
                isLiveTv -> "Live TV"
                activeIsEmbed -> "Web Embed"
                streamUrl == DUMMY_VIDEO_URL || streamUrl.isBlank() -> {
                    if (isScanningResources) "Scanning sources..." else "No playable source"
                }
                streamUrl.startsWith("content://", ignoreCase = true) ||
                    streamUrl.startsWith("file://", ignoreCase = true) ||
                    streamUrl.startsWith("/") -> "Offline File"
                else -> "Direct Stream"
            }
        )
    }
    var activeQualityBadge by remember(initialStreamObj, streamUrl) {
        mutableStateOf(
            initialStreamObj?.qualityBadge ?: if (streamUrl == DUMMY_VIDEO_URL || streamUrl.isBlank()) "" else "HD"
        )
    }
    var activeSizeBadge by remember(initialStreamObj) { mutableStateOf(initialStreamObj?.sizeBadge) }
    val failedUrls = remember(mediaId, title) { mutableStateListOf<String>() }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var hwDecoderEnabled by remember(activeStreamUrl, reloadNonce) { mutableStateOf(true) }
    var videoFrameRendered by remember(activeStreamUrl, reloadNonce) { mutableStateOf(false) }
    var voutRenderCount by remember(activeStreamUrl, reloadNonce) { mutableIntStateOf(0) }
    var resumeAnchorMs by remember(streamUrl) { mutableLongStateOf(resumePositionMs) }
    var initialStartCompleted by remember(currentStreamTargetId, isOfflineLocal) { mutableStateOf(false) }
    var watchdogSwitchesUsed by remember(currentStreamTargetId) { mutableIntStateOf(0) }
    var autoEngineFallbackTriedForUrl by remember(activeStreamUrl) { mutableStateOf(false) }
    var streamAttemptStartMs by remember(activeStreamUrl, reloadNonce) {
        mutableLongStateOf(System.currentTimeMillis())
    }

    var externalSubtitles by remember(subtitlesJson) { mutableStateOf(parseSubtitlesJson(subtitlesJson)) }

    // MPV player instance (replaces LibVLC)
    var mpvPlayer by remember { mutableStateOf<MpvPlayerWrapper?>(null) }

    var isFullscreen by remember(streamUrl) { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(!activeIsEmbed) }
    var playbackError by remember(activeStreamUrl, activeIsEmbed, reloadNonce) { mutableStateOf<String?>(null) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(resumePositionMs) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var showRemaining by remember { mutableStateOf(false) }

    // Series metadata
    var seriesMeta by remember(baseSeriesId) { mutableStateOf<Meta?>(null) }
    var seriesSeasons by remember(baseSeriesId, episodeLabel) {
        mutableIntStateOf(parseSeasonFromLabel(episodeLabel) ?: parseSeasonFromId(mediaId) ?: 1)
    }
    var selectedPlayerSeason by remember(baseSeriesId, episodeLabel) {
        mutableIntStateOf(parseSeasonFromLabel(episodeLabel) ?: parseSeasonFromId(mediaId) ?: 1)
    }
    var seriesEpisodes by remember(baseSeriesId) { mutableStateOf<List<Episode>>(emptyList()) }
    var isLoadingEpisodes by remember(baseSeriesId) { mutableStateOf(false) }
    val isSeries = !isLiveTv && (
        mediaType.equals("series", ignoreCase = true) ||
            mediaType.equals("tv", ignoreCase = true) ||
            !currentEpisodeLabel.isNullOrBlank() ||
            seriesSeasons.isNotEmpty() ||
            seriesEpisodes.isNotEmpty()
    )

    // UI state
    var showSettingsPanel by remember { mutableStateOf(false) }
    var settingsTab by remember { mutableStateOf(PlayerSettingsTab.VIDEO_EQ) }
    var volumePopupOpen by remember { mutableStateOf(false) }
    var volumeChipCenterX by remember { mutableFloatStateOf(-1f) }
    var bottomDeckTopPx by remember { mutableFloatStateOf(0f) }
    var overlayOriginX by remember { mutableFloatStateOf(0f) }
    var overlayOriginY by remember { mutableFloatStateOf(0f) }
    var overlayPopup by remember { mutableStateOf(PlayerOverlayPopup.NONE) }

    var controlsLocked by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var clockTickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var bufferedPositionMs by remember { mutableLongStateOf(0L) }
    var videoSurfaceView by remember { mutableStateOf<android.view.View?>(null) }

    var osdMessage by remember { mutableStateOf<String?>(null) }
    var osdNonce by remember { mutableIntStateOf(0) }
    val showOsd: (String) -> Unit = { msg ->
        osdMessage = msg
        osdNonce++
    }
    var seekPulseText by remember { mutableStateOf<String?>(null) }
    var seekPulseNonce by remember { mutableIntStateOf(0) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var gestureHudIsVolume by remember { mutableStateOf(true) }
    var gestureHudRatio by remember { mutableFloatStateOf(0.5f) }
    var gestureHudNonce by remember { mutableIntStateOf(0) }

    var volumePct by remember { mutableIntStateOf(100) }
    var isMuted by remember { mutableStateOf(false) }
    var audioMode by remember { mutableStateOf(PrefsStore.getAudioMode()) }

    var eqState by remember {
        mutableStateOf(
            VideoEqState(
                presetId = PrefsStore.getEqPreset(),
                intensityPct = PrefsStore.getEqIntensity(),
                brightnessPct = PrefsStore.getEqBrightness(),
                contrastPct = PrefsStore.getEqContrast(),
                saturationPct = PrefsStore.getEqSaturation(),
                gammaPct = PrefsStore.getEqGamma(),
                hueDeg = PrefsStore.getEqHue(),
                sharpnessPct = PrefsStore.getEqSharpness(),
            )
        )
    }
    var isComparing by remember { mutableStateOf(false) }
    val displayedEqState = if (isComparing) VideoEqState.neutral() else eqState
    var screenBrightness by remember { mutableFloatStateOf(-1f) }

    val vpSectionExpanded = remember {
        mutableStateMapOf(
            "vp_eq_presets" to PrefsStore.isSectionExpanded("vp_eq_presets", true),
            "vp_eq_picture" to PrefsStore.isSectionExpanded("vp_eq_picture", false),
            "vp_fit_speed" to PrefsStore.isSectionExpanded("vp_fit_speed", false),
            "vp_ab_loop" to PrefsStore.isSectionExpanded("vp_ab_loop", false),
            "vp_audio_boost" to PrefsStore.isSectionExpanded("vp_audio_boost", true),
            "vp_audio_modes" to PrefsStore.isSectionExpanded("vp_audio_modes", false),
            "vp_audio_tracks" to PrefsStore.isSectionExpanded("vp_audio_tracks", false),
            "vp_sub_cc" to PrefsStore.isSectionExpanded("vp_sub_cc", true),
            "vp_sub_style_sync" to PrefsStore.isSectionExpanded("vp_sub_style_sync", false),
            "vp_sub_tracks" to PrefsStore.isSectionExpanded("vp_sub_tracks", false),
            "vp_ep_list" to PrefsStore.isSectionExpanded("vp_ep_list", true),
            "vp_server_list" to PrefsStore.isSectionExpanded("vp_server_list", true),
            "vp_engine_switch" to PrefsStore.isSectionExpanded("vp_engine_switch", false),
        )
    }
    val toggleVpSection: (String) -> Unit = { secId ->
        val next = !(vpSectionExpanded[secId] ?: false)
        vpSectionExpanded[secId] = next
        PrefsStore.setSectionExpanded(secId, next)
    }

    var selectedExternalSubUrl by remember { mutableStateOf<String?>(null) }
    var customCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var customSubLabel by remember { mutableStateOf<String?>(null) }
    var subtitleEnabled by remember { mutableStateOf(true) }
    var subtitleOffsetSec by remember { mutableFloatStateOf(0f) }
    var subtitleSize by remember { mutableStateOf(PrefsStore.getSubtitleSize()) }

    var aspectIndex by remember { mutableIntStateOf(1) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var loopStartMs by remember { mutableStateOf<Long?>(null) }
    var loopEndMs by remember { mutableStateOf<Long?>(null) }
    var selectedVideoHeight by remember { mutableIntStateOf(-1) }

    val srtPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (text.isNotBlank()) {
                    val cues = parseSrtOrVtt(text)
                    customCues = cues
                    customSubLabel = uri.lastPathSegment?.substringAfterLast('/') ?: "Custom Subtitle"
                    selectedExternalSubUrl = "custom-local"
                    subtitleEnabled = true
                    showOsd("Loaded ${cues.size} subtitle cues")
                } else {
                    showOsd("Could not read subtitle file")
                }
            }
        }
    }

    val vlcPlayableUrl = remember(activeStreamUrl, activeHeaders) {
        val referer = activeHeaders["Referer"] ?: activeHeaders["referer"]
        val embyToken = activeHeaders["X-Emby-Token"] ?: activeHeaders["x-emby-token"]
        val ua = activeHeaders["User-Agent"] ?: activeHeaders["user-agent"]
        if (!referer.isNullOrBlank() || (!embyToken.isNullOrBlank() && !activeStreamUrl.contains("api_key=", true))) {
            com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy.buildLocalStreamProxyUrl(
                targetUrl = activeStreamUrl,
                referer = referer,
                userAgent = ua,
                embyToken = embyToken,
            )
        } else {
            activeStreamUrl
        }
    }

    // Initialize MPV player when URL changes
    LaunchedEffect(activeStreamUrl, reloadNonce, activeIsEmbed) {
        if (activeIsEmbed || activeStreamUrl == DUMMY_VIDEO_URL || activeStreamUrl.isBlank()) {
            mpvPlayer?.release()
            mpvPlayer = null
            return@LaunchedEffect
        }

        // Release previous player
        mpvPlayer?.release()
        mpvPlayer = null

        val options = arrayListOf(
            "--aout=opensles",
            "--http-reconnect",
            "--network-caching=2500",
            "--no-drop-late-frames",
            "--no-skip-frames",
        )

        val newPlayer = MpvPlayerWrapper.create(context, options.toList()) ?: run {
            playbackError = "MPV player could not be initialized"
            isBuffering = false
            isPlaying = false
            return@LaunchedEffect
        }

        newPlayer.onEvent = { event ->
            when (event.type) {
                "Opening" -> {
                    isBuffering = true
                    playbackError = null
                }
                "Buffering" -> {
                    isBuffering = event.value as? Float ?: 0f < 99f
                }
                "Playing" -> {
                    isBuffering = false
                    isPlaying = true
                    playbackError = null
                    recordFirstStartIfNeeded("mpv")
                    val len = newPlayer.durationMs
                    if (len > 0) durationMs = len
                    videoFrameRendered = true
                    runCatching { newPlayer.volume = if (isMuted) 0 else volumePct.coerceIn(0, 200) }
                    AudioEffectsHelper.applyMpvAudioMode(newPlayer, AudioEffectsHelper.effectiveMode(audioMode))
                    if (!initialStartCompleted && resumeAnchorMs > 0L && !isLiveTv) {
                        initialStartCompleted = true
                        newPlayer.seekToMs(resumeAnchorMs)
                    }
                    applyVideoEffectsNow()
                }
                "Paused" -> {
                    isPlaying = false
                    applyVideoEffectsNow()
                }
                "EndReached" -> {
                    isPlaying = false
                    isBuffering = false
                }
                "Error" -> {
                    isBuffering = false
                    isPlaying = false
                    handleEngineFailure(event.value?.toString() ?: "MPV error")
                }
            }
        }

        mpvPlayer = newPlayer

        // Set media
        val effectiveUri: Uri = if (vlcPlayableUrl.startsWith("/") || vlcPlayableUrl.startsWith("file://", ignoreCase = true)) {
            val file = if (vlcPlayableUrl.startsWith("file://", ignoreCase = true)) {
                File(Uri.parse(vlcPlayableUrl).path ?: vlcPlayableUrl.removePrefix("file://"))
            } else {
                File(vlcPlayableUrl)
            }
            Uri.parse(buildContentUri(context, file.absolutePath))
        } else {
            Uri.parse(vlcPlayableUrl)
        }

        val media = try {
            if (effectiveUri.scheme?.equals("content", ignoreCase: true) == true) {
                val openedPfd = runCatching { context.contentResolver.openFileDescriptor(effectiveUri, "r") }.getOrNull()
                if (openedPfd != null) {
                    MpvPlayerWrapper.createMediaFromFd(newPlayer, openedPfd)
                } else {
                    MpvPlayerWrapper.createMedia(newPlayer, effectiveUri)
                }
            } else {
                MpvPlayerWrapper.createMedia(newPlayer, effectiveUri)
            }
        } catch (e: Exception) {
            null
        }

        if (media != null) {
            try {
                newPlayer.javaClass.getMethod("setMedia", Any::class.java).invoke(newPlayer, media)
                newPlayer.javaClass.getMethod("setHWDecoderEnabled", Boolean::class.java)
                    .invoke(newPlayer, hwDecoderEnabled)
                (activeHeaders["User-Agent"] ?: activeHeaders["user-agent"])?.let {
                    newPlayer.javaClass.getMethod("addOption", String::class.java)
                        .invoke(newPlayer, ":http-user-agent=$it")
                }
                (activeHeaders["Referer"] ?: activeHeaders["referer"])?.let {
                    newPlayer.javaClass.getMethod("addOption", String::class.java)
                        .invoke(newPlayer, ":http-referrer=$it")
                }
                newPlayer.play()
            } catch (e: Exception) {
                playbackError = "Failed to set media: ${e.message}"
                isBuffering = false
                isPlaying = false
            }
        } else {
            playbackError = "Could not create media"
            isBuffering = false
            isPlaying = false
        }
    }

    // Apply volume & audio mode
    LaunchedEffect(volumePct, isMuted, audioMode, mpvPlayer) {
        mpvPlayer?.let { mp ->
            runCatching { mp.volume = if (isMuted) 0 else volumePct.coerceIn(0, 200) }
            AudioEffectsHelper.applyMpvAudioMode(mp, AudioEffectsHelper.effectiveMode(audioMode))
        }
    }

    // Apply video effects
    val applyVideoEffectsNow: () -> Unit = {
        mpvPlayer?.let { mp ->
            applyMpvAdjustments(mp, displayedEqState)
        }
        VideoColorEffectApplier.applyToContainer(videoSurfaceView, displayedEqState)
    }
    SideEffect {
        applyVideoEffectsNow()
    }
    LaunchedEffect(displayedEqState, videoSurfaceView, isPlaying, playbackError, activeStreamUrl, mpvPlayer) {
        applyVideoEffectsNow()
    }

    // Subtitle delay
    LaunchedEffect(subtitleOffsetSec, mpvPlayer) {
        mpvPlayer?.let { mp ->
            runCatching {
                mp.javaClass.getMethod("setSpuDelay", Long::class.java)
                    .invoke(mp, (subtitleOffsetSec * 1_000_000f).toLong())
            }
        }
    }

    // Aspect ratio
    LaunchedEffect(aspectIndex, mpvPlayer) {
        mpvPlayer?.let { mp ->
            val mode = ASPECT_MODES[aspectIndex]
            if (mode == "21:9") {
                runCatching { mp.javaClass.getMethod("setAspectRatio", String::class.java).invoke(mp, "235:100") }
                runCatching { mp.javaClass.getMethod("setVideoScale", Int::class.java).invoke(mp, 1) } // SURFACE_BEST_FIT
            } else {
                runCasting { mp.javaClass.getMethod("setAspectRatio", String::class.java).invoke(mp, null) }
                runCasting {
                    mp.javaClass.getMethod("setVideoScale", Int::class.java).invoke(mp,
                        when (mode) {
                            "Fill" -> 0 // SURFACE_FILL
                            "16:9" -> 1 // SURFACE_16_9
                            "4:3" -> 2 // SURFACE_4_3
                            else -> 3 // SURFACE_FIT_SCREEN
                        })
                }
            }
        }
    }

    // Playback speed
    LaunchedEffect(playbackSpeed, mpvPlayer) {
        mpvPlayer?.playbackRate = playbackSpeed
    }

    // Auto-dismiss OSD
    LaunchedEffect(osdNonce) {
        if (osdMessage != null) {
            delay(1800)
            osdMessage = null
        }
    }
    LaunchedEffect(seekPulseNonce) {
        if (seekPulseText != null) {
            delay(750)
            seekPulseText = null
        }
    }
    LaunchedEffect(gestureHudNonce) {
        if (gestureHudText != null) {
            delay(900)
            gestureHudText = null
        }
    }

    // Engine action helpers
    val captureCurrentPositionMs: () -> Long = {
        mpvPlayer?.currentPositionMs.takeIf { it > 0 } ?: positionMs
    }

    val seekToMs: (Long) -> Unit = { target ->
        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val safeTarget = target.coerceIn(0L, maxDur)
        mpvPlayer?.seekToMs(safeTarget)
        positionMs = safeTarget
        applyVideoEffectsNow()
    }

    val togglePlayPause: () -> Unit = {
        mpvPlayer?.let { mp ->
            if (mp.isPlaying) {
                mp.pause()
                isPlaying = false
            } else {
                mp.play()
                isPlaying = true
            }
        }
    }

    val stopPlayback: () -> Unit = {
        mpvPlayer?.let { mp ->
            mp.pause()
            mp.seekToMs(0L)
        }
        isPlaying = false
        positionMs = 0L
        showOsd("Stopped")
    }

    val stepFrame: (Int) -> Unit = { dir ->
        val stepMs = 42L * dir
        mpvPlayer?.let { mp ->
            if (mp.isPlaying) mp.pause()
            isPlaying = false
        }
        seekToMs(positionMs + stepMs)
        showOsd(if (dir > 0) "Frame +1" else "Frame -1")
    }

    val applySelectedStream: (ResolvedStream, Boolean) -> Unit = { target, manual ->
        if (manual) hasManualChoice = true
        if (target.playableUrl != activeStreamUrl) {
            resumeAnchorMs = 0L
            positionMs = 0L
        }
        streamAttemptStartMs = System.currentTimeMillis()
        autoEngineFallbackTriedForUrl = false
        activeStreamUrl = target.playableUrl
        activeRawUrl = target.rawUrl
        activeHeaders = target.headers
        activeServerLabel = when {
            target.playableUrl == DUMMY_VIDEO_URL || target.playableUrl.isBlank() -> "No playable source"
            else -> target.serverLabel
        }
        activeQualityBadge = if (target.playableUrl == DUMMY_VIDEO_URL) "" else target.qualityBadge
        activeSizeBadge = target.sizeBadge
        activeIsEmbed = target.isEmbed
        playbackError = null
        isBuffering = !target.isEmbed && target.playableUrl != DUMMY_VIDEO_URL
        reloadNonce++
        if (!manualPanelTouched && showSettingsPanel && settingsTab == PlayerSettingsTab.SERVERS) {
            showSettingsPanel = false
        }
        showOsd(
            if (target.isEmbed) "Web Embed: ${target.serverLabel}"
            else "Server: ${target.serverLabel} (${target.qualityBadge})"
        )
    }

    val switchToStream: (ResolvedStream) -> Unit = { target ->
        applySelectedStream(target, true)
    }

    // 8s first-frame startup watchdog
    LaunchedEffect(activeStreamUrl, reloadNonce, activeIsEmbed, isLiveTv, isOfflineLocal) {
        if (!isLiveTv &&
            !activeIsEmbed &&
            !isOfflineLocal &&
            !initialStartCompleted &&
            activeStreamUrl != DUMMY_VIDEO_URL &&
            activeStreamUrl.isNotBlank()
        ) {
            delay(8_000L)
            if (!initialStartCompleted && !isPlaying && playbackError == null && watchdogSwitchesUsed < 3) {
                if (!failedUrls.contains(activeStreamUrl)) failedUrls.add(activeStreamUrl)
                val candidates = liveRawStreams.filter {
                    it.isPlayable && !it.isEmbed && it.playableUrl != activeStreamUrl && !failedUrls.contains(it.playableUrl)
                }
                val prefQ = PrefsStore.preferredQuality.value
                    .takeIf { !it.equals("auto", true) && it.isNotBlank() }
                    ?: PrefsStore.downloadQuality.value
                val canonQ = SizeRangeReducer.canonicalQualityKey(prefQ)
                val prefLang = PrefsStore.preferredAudio.value
                    .takeIf { !it.equals("auto", true) && it.isNotBlank() }
                    ?: "Both"
                val nextPick = DownloadEngine.pickFastestStreamingSource(
                    streams = candidates,
                    mode = PlaybackMode.fromPref(PrefsStore.playbackMode.value),
                    preferredQuality = canonQ,
                    preferredLanguage = prefLang,
                    isSeries = isSeries,
                    failedUrls = failedUrls.toSet(),
                )
                if (nextPick != null) {
                    watchdogSwitchesUsed++
                    val switchHost = nextPick.host.ifBlank { nextPick.stream.serverLabel }
                    AppLogger.streams(
                        "player watchdog switch #$watchdogSwitchesUsed timeoutMs=8000 fromHost=${AppLogger.maskUrl(activeStreamUrl)} toHost=${AppLogger.maskUrl(nextPick.stream.playableUrl)}"
                    )
                    applySelectedStream(nextPick.stream, false)
                    showOsd("Switched to $switchHost")
                }
            }
        }
    }

    // Pre-open inspection for offline local files
    LaunchedEffect(activeStreamUrl, reloadNonce, isOfflineLocal) {
        if (isOfflineLocal && activeStreamUrl.isNotBlank()) {
            val check = withContext(Dispatchers.IO) {
                MediaFileInspector.inspectPreOpenUriOrPath(context, activeStreamUrl)
            }
            if (!check.valid) {
                val reason = check.failureReason ?: "Offline file is not a valid video"
                playbackError = "$reason (Detected: ${check.container.formatLabel})"
                isBuffering = false
                isPlaying = false
            }
        }
    }

    // Open Servers drawer on entry when no playable stream
    LaunchedEffect(mediaId, isLiveTv) {
        if (!isLiveTv && activeStreamUrl == DUMMY_VIDEO_URL && !activeIsEmbed) {
            settingsTab = PlayerSettingsTab.SERVERS
            showSettingsPanel = true
        }
    }

    // Load Series Metadata & Seasons
    LaunchedEffect(baseSeriesId, isLiveTv, mediaType, episodeLabel) {
        val wantSeries = !isLiveTv && !baseSeriesId.isNullOrBlank() && (
            mediaType.equals("series", ignoreCase = true) ||
                mediaType.equals("tv", ignoreCase = true) ||
                !episodeLabel.isNullOrBlank()
        )
        if (wantSeries && baseSeriesId != null) {
            val loaded = runCatching { homeRepository.fetchMeta("series", baseSeriesId) }.getOrNull()
            if (loaded != null) {
                seriesMeta = loaded
                val explicitSeasons = loaded.safeSeasons
                    .filter { it.seasonNumber > 0 }
                    .distinctBy { it.seasonNumber }
                    .sortedBy { it.seasonNumber }
                val derivedSeasons = if (explicitSeasons.isNotEmpty()) explicitSeasons else {
                    loaded.safeVideos
                        .mapNotNull { it.season }
                        .filter { it > 0 }
                        .distinct()
                        .sorted()
                        .map { s -> Season(seasonNumber = s, name = "Season $s") }
                }
                seriesSeasons = derivedSeasons
                val parsedCurSeason = parseSeasonFromLabel(currentEpisodeLabel)
                    ?: parseSeasonFromId(currentStreamTargetId)
                if (parsedCurSeason != null && (derivedSeasons.isEmpty() || derivedSeasons.any { it.seasonNumber == parsedCurSeason })) {
                    selectedPlayerSeason = parsedCurSeason
                } else if (derivedSeasons.isNotEmpty() && derivedSeasons.none { it.seasonNumber == selectedPlayerSeason }) {
                    selectedPlayerSeason = derivedSeasons.first().seasonNumber
                }
            }
        }
    }

    // Load Episodes
    LaunchedEffect(baseSeriesId, selectedPlayerSeason, seriesMeta, isSeries) {
        if (isSeries && !baseSeriesId.isNullOrBlank()) {
            val metaSnapshot = seriesMeta
            val localEps = metaSnapshot?.safeVideos
                ?.filter { (it.season ?: 1) == selectedPlayerSeason }
                ?.mapIndexed { idx, v ->
                    val epNum = v.episode ?: v.number ?: (idx + 1)
                    val sBase = metaSnapshot.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
                        ?: metaSnapshot.id.ifBlank { baseSeriesId }
                    Episode(
                        id = v.id?.takeIf { it.isNotBlank() } ?: "$sBase:$selectedPlayerSeason:$epNum",
                        episodeNumber = epNum,
                        seasonNumber = v.season ?: selectedPlayerSeason,
                        name = v.title?.takeIf { it.isNotBlank() }
                            ?: v.name?.takeIf { it.isNotBlank() }
                            ?: "Episode $epNum",
                        overview = v.overview ?: "",
                        stillPath = v.thumbnail ?: metaSnapshot.poster,
                        airDate = v.released?.take(10) ?: "",
                    )
                }
                ?.distinctBy { it.episodeNumber }
                ?.sortedBy { it.episodeNumber }
                .orEmpty()

            if (localEps.isNotEmpty()) {
                seriesEpisodes = localEps
                isLoadingEpisodes = false
            } else {
                isLoadingEpisodes = true
                val fetched = runCatching {
                    homeRepository.fetchSeasonEpisodes(
                        id = baseSeriesId,
                        seasonNumber = selectedPlayerSeason,
                        imdbId = metaSnapshot?.imdbId,
                    )
                }.getOrDefault(emptyList())
                seriesEpisodes = fetched
                isLoadingEpisodes = false
            }
        }
    }

    val nextEpisode = remember(seriesEpisodes, currentEpisodeLabel, currentStreamTargetId) {
        if (seriesEpisodes.isEmpty()) null
        else {
            val lbl = currentEpisodeLabel
            val curEpNum = parseEpisodeFromId(currentStreamTargetId)
            val idx = seriesEpisodes.indexOfFirst { ep ->
                val prefix = "S${ep.seasonNumber}E${ep.episodeNumber}"
                (lbl != null && (lbl == prefix || lbl.startsWith("$prefix ") || lbl.startsWith("$prefix •"))) ||
                    (lbl == null && curEpNum != null && ep.episodeNumber == curEpNum && ep.seasonNumber == selectedPlayerSeason)
            }
            when {
                idx >= 0 && idx + 1 < seriesEpisodes.size -> seriesEpisodes[idx + 1]
                idx < 0 && lbl == null && seriesEpisodes.size > 1 -> seriesEpisodes[1]
                else -> null
            }
        }
    }

    val switchToEpisode: (Episode) -> Unit = { ep ->
        val baseId = baseSeriesId ?: currentStreamTargetId.orEmpty()
        if (baseId.isNotBlank()) {
            saveVodProgressIfEligible(
                isLiveTv = isLiveTv,
                mediaId = baseId,
                mediaType = mediaType,
                title = currentTitle,
                posterUrl = posterUrl,
                backdropUrl = backdropUrl,
                streamUrl = activeStreamUrl,
                rawUrl = activeRawUrl,
                preferLibVlc = true,
                headersJson = if (activeHeaders.isEmpty()) "" else Gson().toJson(activeHeaders),
                episodeLabel = currentEpisodeLabel,
                positionMs = positionMs,
                durationMs = durationMs,
            )
            val streamBase = seriesMeta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
                ?: seriesMeta?.id?.ifBlank { baseId }
                ?: baseId
            val nextTargetId = "$streamBase:${ep.seasonNumber}:${ep.episodeNumber}"
            val epLabelText = "S${ep.seasonNumber}E${ep.episodeNumber} • ${ep.name.ifBlank { "Episode ${ep.episodeNumber}" }}"
            val seriesName = seriesMeta?.displayTitle?.takeIf { it != "Untitled" }
                ?: currentTitle.substringBefore(" • ").ifBlank { currentTitle }

            currentTitle = "$seriesName • $epLabelText"
            currentEpisodeLabel = epLabelText
            selectedPlayerSeason = ep.seasonNumber
            liveRawStreams = emptyList()
            playerAddonStatuses = emptyList()
            hasManualChoice = false
            activeIsEmbed = false
            activeStreamUrl = DUMMY_VIDEO_URL
            activeRawUrl = DUMMY_VIDEO_URL
            activeHeaders = emptyMap()
            activeServerLabel = "Loading S${ep.seasonNumber}E${ep.episodeNumber}..."
            playbackError = null
            isBuffering = true
            positionMs = 0L
            durationMs = 0L
            resumeAnchorMs = 0L
            selectedExternalSubUrl = null
            customCues = emptyList()
            customSubLabel = null
            manualPanelTouched = false
            currentStreamTargetId = nextTargetId
            resourceReloadNonce++
            showOsd("Loading S${ep.seasonNumber}E${ep.episodeNumber}...")

            coroutineScope.launch {
                val subs = runCatching {
                    homeRepository.fetchSubtitles("series", nextTargetId, seriesMeta)
                }.getOrDefault(emptyList())
                if (subs.isNotEmpty()) {
                    externalSubtitles = subs
                }
            }
        }
    }

    // Parallel live resources scan
    LaunchedEffect(currentStreamTargetId, mediaType, isLiveTv, resourceReloadNonce) {
        val targetId = currentStreamTargetId
        if (!isLiveTv && !targetId.isNullOrBlank() && (allStreams.isEmpty() || targetId != initialTargetId || resourceReloadNonce > 0)) {
            isScanningResources = true
            val batchMutex = Mutex()
            val accumulated = liveRawStreams.toMutableList()
            val statuses = mutableListOf<AddonScanStatus>()
            runCatching {
                homeRepository.fetchStreamsStreaming(
                    type = mediaType,
                    id = targetId,
                    meta = seriesMeta,
                    onStreamsBatch = { batch ->
                        val resolvedBatch = batch.mapNotNull { StreamUrlResolver.resolve(it) }
                        if (resolvedBatch.isNotEmpty()) {
                            var eligibleSnapshot: List<ResolvedStream> = emptyList()
                            batchMutex.withLock {
                                val existingUrls = accumulated.map { it.playableUrl }.toHashSet()
                                val fresh = resolvedBatch.filter { existingUrls.add(it.playableUrl) }
                                if (fresh.isNotEmpty()) {
                                    accumulated.addAll(fresh)
                                    liveRawStreams = accumulated.toList()
                                    if (!hasManualChoice && activeStreamUrl == DUMMY_VIDEO_URL) {
                                        eligibleSnapshot = accumulated.filter {
                                            it.isPlayable && !failedUrls.contains(it.playableUrl)
                                        }
                                    }
                                }
                            }
                            if (eligibleSnapshot.isNotEmpty() && !hasManualChoice && activeStreamUrl == DUMMY_VIDEO_URL) {
                                val prefQ = PrefsStore.preferredQuality.value
                                    .takeIf { !it.equals("auto", true) && it.isNotBlank() }
                                    ?: PrefsStore.downloadQuality.value
                                val canonQ = SizeRangeReducer.canonicalQualityKey(prefQ)
                                val prefLang = PrefsStore.preferredAudio.value
                                    .takeIf { !it.equals("auto", true) && it.isNotBlank() }
                                    ?: "Both"
                                val activeMode = PlaybackMode.fromPref(PrefsStore.playbackMode.value)
                                val probeResults = FastStartPicker.probeTopCandidates(
                                    streams = eligibleSnapshot,
                                    maxCandidates = 6,
                                    failedUrls = failedUrls.toSet(),
                                ) { cand ->
                                    HttpClients.probeStreamLatency(cand.playableUrl, cand.headers)
                                }
                                val bestPick = DownloadEngine.pickFastestStreamingSource(
                                    streams = eligibleSnapshot,
                                    mode = activeMode,
                                    preferredQuality = canonQ,
                                    preferredLanguage = prefLang,
                                    isSeries = isSeries,
                                    probeResults = probeResults,
                                    failedUrls = failedUrls.toSet(),
                                )
                                val chosen = bestPick?.stream ?: StreamUrlResolver.sortStreamsForResourceBox(eligibleSnapshot).firstOrNull()
                                if (chosen != null) {
                                    AppLogger.streams(
                                        "player autoPick mode=${activeMode.prefValue} host=${AppLogger.maskUrl(chosen.playableUrl)} tier=${bestPick?.tier?.label} latMs=${bestPick?.effectiveLatencyMs} reason=${bestPick?.reason}"
                                    )
                                    val healthy = if (chosen.fromStaleCache && !chosen.isEmbed) {
                                        HttpClients.checkStreamUrlHealthy(chosen.playableUrl, chosen.headers)
                                    } else true
                                    if (healthy) {
                                        applySelectedStream(chosen, false)
                                    } else {
                                        if (!failedUrls.contains(chosen.playableUrl)) failedUrls.add(chosen.playableUrl)
                                        val fallbackPick = DownloadEngine.pickFastestStreamingSource(
                                            streams = eligibleSnapshot.filter { it.playableUrl != chosen.playableUrl },
                                            mode = activeMode,
                                            preferredQuality = canonQ,
                                            preferredLanguage = prefLang,
                                            isSeries = isSeries,
                                            probeResults = probeResults,
                                            failedUrls = failedUrls.toSet(),
                                        )?.stream
                                        if (fallbackPick != null) {
                                            applySelectedStream(fallbackPick, false)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onAddonStatus = { status ->
                        batchMutex.withLock {
                            val idx = statuses.indexOfFirst { it.id == status.id }
                            if (idx >= 0) statuses[idx] = status else statuses.add(status)
                            playerAddonStatuses = statuses.toList()
                        }
                    },
                )
            }
            isScanningResources = false
            if (activeStreamUrl == DUMMY_VIDEO_URL && !activeIsEmbed) {
                isBuffering = false
                activeServerLabel = "No playable source"
                activeQualityBadge = ""
                settingsTab = PlayerSettingsTab.SERVERS
                showSettingsPanel = true
            }
        }
    }

    // Prefetch next episode
    val prefetchedNextEpIds = remember(baseSeriesId) { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(isPlaying, isBuffering, nextEpisode?.id, currentStreamTargetId, isSeries) {
        val ep = nextEpisode
        val baseId = baseSeriesId ?: currentStreamTargetId
        if (isSeries && !isLiveTv && isPlaying && !isBuffering && ep != null && !baseId.isNullOrBlank()) {
            if (!NetworkUtils.isPrefetchAllowed()) return@LaunchedEffect
            delay(3_000L)
            val streamBase = seriesMeta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
                ?: seriesMeta?.id?.ifBlank { baseId }
                ?: baseId
            val nextTargetId = "$streamBase:${ep.seasonNumber}:${ep.episodeNumber}"
            if (prefetchedNextEpIds.putIfAbsent(nextTargetId, true) == null) {
                homeRepository.prefetchStreams("series", nextTargetId, seriesMeta)
            }
        }
    }

    val retryFailedPlayerSource: (String) -> Unit = { sourceId ->
        val id = currentStreamTargetId ?: mediaId
        if (!isLiveTv && !id.isNullOrBlank()) {
            coroutineScope.launch {
                val mutex = Mutex()
                val currentStatuses = playerAddonStatuses.toMutableList()
                val accumulated = liveRawStreams.toMutableList()
                runCatching {
                    homeRepository.retrySingleStreamSource(
                        sourceId = sourceId,
                        type = mediaType,
                        id = id,
                        meta = seriesMeta,
                        onStreamsBatch = { batch ->
                            val resolved = batch.mapNotNull { StreamUrlResolver.resolve(it) }
                            if (resolved.isNotEmpty()) {
                                mutex.withLock {
                                    val urls = accumulated.map { it.playableUrl }.toHashSet()
                                    val fresh = resolved.filter { urls.add(it.playableUrl) }
                                    if (fresh.isNotEmpty()) {
                                        accumulated.addAll(fresh)
                                        liveRawStreams = accumulated.toList()
                                    }
                                }
                            }
                        },
                        onAddonStatus = { status ->
                            mutex.withLock {
                                val idx = currentStatuses.indexOfFirst { it.id == status.id }
                                if (idx >= 0) currentStatuses[idx] = status else currentStatuses.add(status)
                                playerAddonStatuses = currentStatuses.toList()
                            }
                        },
                    )
                }
            }
        }
    }

    val launchExternalPlayer: () -> Unit = {
        val rawTarget = activeRawUrl.ifBlank { activeStreamUrl }
        val sharePair = if (isOfflineLocal) {
            MediaFileInspector.buildShareableContentUriAndMime(context, rawTarget)
        } else {
            runCatching { Uri.parse(rawTarget) to "video/*" }.getOrNull()
        }
        if (sharePair == null) {
            showOsd("Offline file unavailable for external app")
        } else {
            val (targetUri, mimeType) = sharePair
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(targetUri, mimeType)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val launched = runCatching {
                context.startActivity(Intent.createChooser(intent, "Open in VLC / MX / External Player"))
            }.isSuccess
            showOsd(if (launched) "Opening External Player..." else "No external player found")
        }
    }

    val captureScreenshot: () -> Unit = {
        val view: android.view.View? = videoSurfaceView
        if (view == null || view.width <= 0 || view.height <= 0) {
            showOsd("Screenshot unavailable")
        } else {
            val bmp: Bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            runCatching {
                val canvas = android.graphics.Canvas(bmp)
                view.draw(canvas)
                saveScreenshotBitmap(context, bmp)
                showOsd("Screenshot saved")
            }.onFailure { showOsd("Screenshot failed") }
        }
    }

    val persistEq: (VideoEqState) -> Unit = { st ->
        eqState = st
        mpvPlayer?.let { mp -> applyMpvAdjustments(mp, st) }
        VideoColorEffectApplier.applyToContainer(videoSurfaceView, st)
        PrefsStore.saveEqSettings(
            preset = st.presetId,
            intensity = st.intensityPct,
            brightness = st.brightnessPct,
            contrast = st.contrastPct,
            saturation = st.saturationPct,
            sharpness = st.sharpnessPct,
            gamma = st.gammaPct,
            hue = st.hueDeg,
        )
    }

    val applyPreset: (EqPreset, Int) -> Unit = { preset, intensity ->
        val next = scalePresetToEqState(preset, intensity)
        persistEq(next)
        showOsd("Preset: ${preset.name} (${next.intensityPct}%)")
    }

    val updateManualEq: (String, Int) -> Unit = { kind, value ->
        val next = when (kind) {
            "b" -> eqState.copy(presetId = "custom", brightnessPct = value.coerceIn(0, 200))
            "c" -> eqState.copy(presetId = "custom", contrastPct = value.coerceIn(0, 200))
            "s" -> eqState.copy(presetId = "custom", saturationPct = value.coerceIn(0, 300))
            "g" -> eqState.copy(presetId = "custom", gammaPct = value.coerceIn(1, 1000))
            "h" -> eqState.copy(presetId = "custom", hueDeg = value.coerceIn(-180, 180))
            "sh" -> eqState.copy(presetId = "custom", sharpnessPct = value.coerceIn(0, 100))
            else -> eqState
        }
        persistEq(next)
    }

    val resetEq: () -> Unit = {
        persistEq(VideoEqState.neutral())
        showOsd("Video EQ Reset (Normal)")
    }

    val recordFirstStartIfNeeded: (String) -> Unit = { engineName ->
        if (!initialStartCompleted) {
            initialStartCompleted = true
            val elapsed = (System.currentTimeMillis() - streamAttemptStartMs).coerceAtLeast(1L)
            val host = FastStartPicker.extractHost(activeStreamUrl)
            if (!isOfflineLocal && host.isNotBlank()) {
                HostLatencyTracker.recordTtff(host, elapsed)
                AppLogger.streams("ttff host=$host ttffMs=$elapsed engine=$engineName")
            } else if (isOfflineLocal) {
                AppLogger.player("offline_start engine=$engineName ttffMs=$elapsed")
            }
        }
    }

    val handleEngineFailure: (String) -> Unit = { rawErr ->
        val failingUrl = activeStreamUrl
        val targetTag = if (isOfflineLocal) "offline" else AppLogger.maskUrl(failingUrl)
        if (!activeIsEmbed &&
            !isLiveTv &&
            !autoEngineFallbackTriedForUrl &&
            failingUrl != DUMMY_VIDEO_URL &&
            failingUrl.isNotBlank()
        ) {
            autoEngineFallbackTriedForUrl = true
            AppLogger.player("engine_failed engine=mpv target=$targetTag reason=$rawErr action=retry_fresh_session")
            coroutineScope.launch(Dispatchers.Main.immediate) {
                if (!isLiveTv) {
                    resumeAnchorMs = captureCurrentPositionMs()
                }
                playbackError = null
                isBuffering = true
                reloadNonce++
                showOsd("Retrying...")
            }
        } else {
            coroutineScope.launch {
                if (!failedUrls.contains(failingUrl)) failedUrls.add(failingUrl)
                val diagnostic = if (isOfflineLocal) {
                    withContext(Dispatchers.IO) {
                        MediaFileInspector.userFacingPlaybackDiagnostic(context, failingUrl, rawErr)
                    }
                } else {
                    rawErr
                }
                AppLogger.playerError("playback_failed engine=mpv target=$targetTag diagnostic=$diagnostic")
                withContext(Dispatchers.Main.immediate) {
                    isBuffering = false
                    isPlaying = false
                    playbackError = diagnostic
                }
            }
        }
    }

    // MPV lifecycle & events
    DisposableEffect(mpvPlayer) {
        val player = mpvPlayer
        if (player != null) {
            var seekedInitial = false
            // Events are handled via onEvent callback set above
            onDispose {
                val curPos = player.currentPositionMs.coerceAtLeast(positionMs)
                val curDur = player.durationMs.coerceAtLeast(durationMs)
                saveVodProgressIfEligible(
                    isLiveTv = isLiveTv,
                    mediaId = baseSeriesId ?: mediaId,
                    mediaType = mediaType,
                    title = currentTitle,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    streamUrl = activeStreamUrl,
                    rawUrl = activeRawUrl,
                    preferLibVlc = true,
                    headersJson = if (activeHeaders.isEmpty()) "" else Gson().toJson(activeHeaders),
                    episodeLabel = currentEpisodeLabel,
                    positionMs = curPos,
                    durationMs = curDur,
                )
                player.detachViews()
                player.release()
            }
        } else {
            onDispose { }
        }
    }

    // HW decoder watchdog (fixes black screen by falling back to software decoding)
    LaunchedEffect(mpvPlayer, hwDecoderEnabled) {
        if (mpvPlayer != null && hwDecoderEnabled) {
            val mp = mpvPlayer!!
            delay(3000L)
            val videoWidth = try {
                mp.javaClass.getMethod("getVideoWidth").invoke(mp) as Int
            } catch (e: Exception) {
                0
            }
            val isZeroSizeOrNoFrame = (videoWidth <= 0 || !videoFrameRendered || voutRenderCount <= 0)
            if (isZeroSizeOrNoFrame && (mp.isPlaying || isBuffering)) {
                AppLogger.player("HW decoder fallback triggered (size=$videoWidth, frameRendered=$videoFrameRendered, vout=$voutRenderCount). Falling back to software decoding.")
                showOsd("Switching to Software Decoding...")
                val currentPos = mp.currentPositionMs
                if (currentPos > 0L) {
                    resumeAnchorMs = currentPos
                }
                hwDecoderEnabled = false
                runCasting {
                    mp.javaClass.getMethod("setHWDecoderEnabled", Boolean::class.java).invoke(mp, false)
                }
                reloadNonce++
            }
        }
    }

    // Periodic VOD progress poll
    LaunchedEffect(mpvPlayer, isScrubbing, loopStartMs, loopEndMs) {
        var tick = 0
        while (true) {
            if (!isScrubbing) {
                val currentPos = mpvPlayer?.let { mp ->
                    val t = mp.currentPositionMs
                    if (t >= 0) positionMs = t
                    val d = mp.durationMs
                    if (d > 0) durationMs = d
                    t
                } ?: positionMs

                val lStart = loopStartMs
                val lEnd = loopEndMs
                if (!isLiveTv && lStart != null && lEnd != null && lEnd > lStart && currentPos >= lEnd) {
                    seekToMs(lStart)
                }
            }
            tick++
            if (tick % 12 == 0) {
                saveVodProgressIfEligible(
                    isLiveTv = isLiveTv,
                    mediaId = baseSeriesId ?: mediaId,
                    mediaType = mediaType,
                    title = currentTitle,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    streamUrl = activeStreamUrl,
                    rawUrl = activeRawUrl,
                    preferLibVlc = true,
                    headersJson = if (activeHeaders.isEmpty()) "" else Gson().toJson(activeHeaders),
                    episodeLabel = currentEpisodeLabel,
                    positionMs = positionMs,
                    durationMs = durationMs,
                )
            }
            delay(300)
        }
    }

    // Clock pill ticker
    LaunchedEffect(Unit) {
        while (true) {
            clockTickMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    // Buffered position poll
    LaunchedEffect(mpvPlayer) {
        while (true) {
            val mp = mpvPlayer
            bufferedPositionMs = if (mp != null && mp.isPlaying) {
                val t: Long = mp.currentPositionMs
                if (t > 0L) t else positionMs
            } else {
                positionMs
            }
            delay(1_000L)
        }
    }

    // Auto-hide controls
    LaunchedEffect(
        controlsVisible,
        isPlaying,
        isScrubbing,
        showSettingsPanel,
        volumePopupOpen,
        isComparing,
        overlayPopup,
        showMoreMenu,
        controlsLocked,
    ) {
        if (controlsVisible &&
            isPlaying &&
            !isScrubbing &&
            !showSettingsPanel &&
            !volumePopupOpen &&
            !isComparing &&
            overlayPopup == PlayerOverlayPopup.NONE &&
            !showMoreMenu &&
            !controlsLocked
        ) {
            delay(3600)
            controlsVisible = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    val applyFullscreenWindowState: (Boolean) -> Unit = { full ->
        activity?.let { act ->
            val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            WindowCompat.setDecorFitsSystemWindows(act.window, false)
            if (full) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = act.window.attributes
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    act.window.attributes = lp
                }
                if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val lp = act.window.attributes
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                    act.window.attributes = lp
                }
                if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                    act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(isFullscreen) {
        applyFullscreenWindowState(isFullscreen)
    }

    val isCurrentlyInPip = activity?.isInPictureInPictureMode == true
    LaunchedEffect(isFullscreen, controlsVisible, showSettingsPanel, isCurrentlyInPip) {
        if (isFullscreen && !isCurrentlyInPip) {
            delay(180)
            activity?.let { act ->
                val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(lifecycleOwner, isFullscreen) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && isFullscreen) {
                applyFullscreenWindowState(true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.let { act ->
                act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val lp = act.window.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
                act.window.attributes = lp
                WindowCompat.getInsetsController(act.window, act.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(context, isLiveTv, onPrevChannel, onNextChannel) {
        if (!isLiveTv || (onPrevChannel == null && onNextChannel == null)) {
            onDispose { }
        } else {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        "com.sakib.mymoviehouse.PIP_PREV_CH" -> onPrevChannel?.invoke()
                        "com.sakib.mymoviehouse.PIP_NEXT_CH" -> onNextChannel?.invoke()
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction("com.sakib.mymoviehouse.PIP_PREV_CH")
                addAction("com.sakib.mymoviehouse.PIP_NEXT_CH")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
            onDispose {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }

    val activeCueText = remember(positionMs, subtitleOffsetSec, customCues, subtitleEnabled) {
        if (!subtitleEnabled || customCues.isEmpty()) null
        else {
            val tSec = (positionMs / 1000.0) - subtitleOffsetSec.toDouble()
            customCues.firstOrNull { tSec >= it.startSec && tSec <= it.endSec }?.text
        }
    }

    val isInPip = activity?.isInPictureInPictureMode == true

    val openSettingsAt: (PlayerSettingsTab) -> Unit = { targetTab ->
        manualPanelTouched = true
        settingsTab = targetTab
        volumePopupOpen = false
        showSettingsPanel = true
        controlsVisible = true
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val totalWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val totalHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLiveTv, activeIsEmbed, durationMs, mpvPlayer, volumePopupOpen, showSettingsPanel) {
                    detectTapGestures(
                        onTap = {
                            when {
                                volumePopupOpen -> volumePopupOpen = false
                                showSettingsPanel -> showSettingsPanel = false
                                else -> controlsVisible = !controlsVisible
                            }
                        },
                        onDoubleTap = { offset ->
                            if (!activeIsEmbed) {
                                if (isLiveTv) {
                                    togglePlayPause()
                                } else {
                                    val relX = offset.x / totalWidthPx
                                    when {
                                        relX < 0.36f -> {
                                            seekToMs((positionMs - 10_000L).coerceAtLeast(0L))
                                            seekPulseText = "-10s"
                                            seekPulseNonce++
                                        }
                                        relX > 0.64f -> {
                                            val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                            seekToMs((positionMs + 10_000L).coerceAtMost(maxDur))
                                            seekPulseText = "+10s"
                                            seekPulseNonce++
                                        }
                                        else -> {
                                            togglePlayPause()
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
                .pointerInput(isLiveTv, activeIsEmbed, durationMs, positionMs, mpvPlayer) {
                    if (!isLiveTv && !activeIsEmbed) {
                        var totalDragX = 0f
                        var dragStartPosMs = 0L
                        var dragActivated = false
                        detectHorizontalDragGestures(
                            onDragStart = {
                                totalDragX = 0f
                                dragStartPosMs = positionMs
                                dragActivated = false
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                totalDragX += dragAmount
                                if (!dragActivated && abs(totalDragX) > 14f) {
                                    dragActivated = true
                                    isScrubbing = true
                                }
                                if (dragActivated) {
                                    val maxSweepMs = if (durationMs > 0L) {
                                        durationMs.coerceAtMost(180_000L).coerceAtLeast(60_000L)
                                    } else 90_000L
                                    val deltaMs = ((totalDragX / totalWidthPx) * maxSweepMs).toLong()
                                    val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                    scrubPositionMs = (dragStartPosMs + deltaMs).coerceIn(0L, maxDur)
                                    val deltaSec = deltaMs / 1000L
                                    val sign = if (deltaSec >= 0L) "+" else ""
                                    seekPulseText = "$sign${deltaSec}s (${formatDuration(scrubPositionMs)})"
                                    seekPulseNonce++
                                }
                            },
                            onDragEnd = {
                                if (dragActivated) {
                                    seekToMs(scrubPositionMs)
                                }
                                isScrubbing = false
                                dragActivated = false
                            },
                            onDragCancel = {
                                isScrubbing = false
                                dragActivated = false
                            },
                        )
                    }
                }
                .pointerInput(activity, activeIsEmbed) {
                    var dragOnLeft = true
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            dragOnLeft = startOffset.x < totalWidthPx * 0.45f
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val deltaRatio = (-dragAmount / (totalHeightPx * 0.65f))
                            if (dragOnLeft) {
                                val current = if (screenBrightness < 0f) 0.55f else screenBrightness
                                val updated = (current + deltaRatio).coerceIn(0.05f, 1.0f)
                                screenBrightness = updated
                                activity?.let { act ->
                                    val lp = act.window.attributes
                                    lp.screenBrightness = updated
                                    act.window.attributes = lp
                                }
                                gestureHudIsVolume = false
                                gestureHudRatio = updated
                                gestureHudText = "${(updated * 100).roundToInt()}%"
                                gestureHudNonce++
                            } else {
                                val nextVol = (volumePct + (deltaRatio * 200f).roundToInt()).coerceIn(0, 200)
                                volumePct = nextVol
                                if (isMuted && nextVol > 0) isMuted = false
                                gestureHudIsVolume = true
                                gestureHudRatio = nextVol / 200f
                                gestureHudText = "$nextVol%"
                                gestureHudNonce++
                            }
                        },
                    )
                }
        ) {
            // Video surface
            if (activeIsEmbed) {
                val nextEmbedFallback = sortedStreams.firstOrNull {
                    it.isPlayable && it.playableUrl != activeStreamUrl && !failedUrls.contains(it.playableUrl)
                }
                CleanEmbedWebView(
                    url = activeStreamUrl,
                    headers = activeHeaders,
                    modifier = Modifier.fillMaxSize(),
                    onTryNextSource = if (nextEmbedFallback != null || sortedStreams.size > 1) {
                        {
                            failedUrls.add(activeStreamUrl)
                            if (nextEmbedFallback != null) {
                                switchToStream(nextEmbedFallback)
                            } else {
                                openSettingsAt(PlayerSettingsTab.SERVERS)
                            }
                        }
                    } else null,
                    onProgressChanged = { embedLoadProgress = it },
                    onLoadingStateChanged = { loading -> isBuffering = loading },
                )
            } else {
                // MPV video surface
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    if (mpvPlayer != null) {
                        AndroidView(
                            factory = { ctx ->
                                val surface = android.view.SurfaceView(ctx)
                                surface.layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                videoSurfaceView = surface
                                mpvPlayer.setVideoSurface(surface as ViewGroup)
                                VideoColorEffectApplier.applyToContainer(surface, displayedEqState)
                                surface
                            },
                            update = { layout ->
                                videoSurfaceView = layout
                                VideoColorEffectApplier.applyToContainer(layout, displayedEqState)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                color = PlayerDesignTokens.Amber,
                                strokeWidth = 4.dp,
                            )
                        }
                    }
                }
            }

            // Subtitle overlay
            if (!activeCueText.isNullOrBlank() && !isInPip) {
                val fontSizeSp = when (subtitleSize) {
                    "small" -> 13.sp
                    "large" -> 21.sp
                    "xl" -> 26.sp
                    else -> 17.sp
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (controlsVisible) 168.dp else 32.dp, start = 24.dp, end = 24.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.80f))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = activeCueText,
                        color = PlayerDesignTokens.Amber,
                        fontSize = fontSizeSp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        lineHeight = (fontSizeSp.value + 5f).sp,
                        textAlign = androidx.compose.ui.text.TextAlign.Center,
                    )
                }
            }
        }

        // Top control bar (matches reference UI)
        if (controlsVisible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, horizontal = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left: Back + Title
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            onClick = onBack,
                            modifier = Modifier.size(40.dp)
                        ) {
                            androidx.compose.material.Icon(
                                imageVector = Icons.Default.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.White
                            )
                        }
                        Text(
                            text = currentTitle,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Center: Time + Chapter
                    Text(
                        text = "${formatDuration(positionMs)} • ${currentEpisodeLabel.ifBlank { "Chapter" }}",
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )

                    // Right: Controls
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PlayerIconButton(Icons.Default.Wifi, "Cast") { }
                        PlayerIconButton(Icons.Default.Videocam, "Native") { }
                        PlayerIconButton(Icons.Default.Audiotrack, "Audio") { }
                        PlayerIconButton(Icons.Default.ClosedCaption, "Sub") { }
                        PlayerIconButton(Icons.Default.MoreVert, "More") {
                            showMoreMenu = true
                        }
                    }
                }
            }
        }

        // Center play/pause button
        AnimatedVisibility(
            visible = !controlsVisible || !isPlaying,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.material.Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        // Bottom control row (matches reference UI)
        if (controlsVisible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, bottom = 8.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayerControlButton(Icons.Default.Headphones, "Vol") {
                        volumePopupOpen = true
                    }
                    PlayerControlButton(if (controlsLocked) Icons.Default.LockOpen else Icons.Default.Lock, "Lock") {
                        controlsLocked = !controlsLocked
                    }
                    PlayerControlButton(Icons.Default.ScreenRotation, "Rotate") {
                        isFullscreen = !isFullscreen
                    }
                    PlayerControlButton(Icons.Default.Speed, "Speed") {
                        // speed selector
                    }
                    PlayerControlButton(Icons.Default.Repeat, "A-B") {
                        // A-B loop
                    }
                    PlayerControlButton(Icons.Default.CameraAlt, "Shot") {
                        captureScreenshot()
                    }
                    PlayerControlButton(Icons.Default.Crop, "Crop") {
                        // crop
                    }
                    PlayerControlButton(Icons.Default.ZoomIn, "Zoom") {
                        // zoom
                    }
                    PlayerControlButton(Icons.Default.AspectRatio, "Fit") {
                        aspectIndex = (aspectIndex + 1) % ASPECT_MODES.size
                    }
                    PlayerControlButton(Icons.Default.PictureInPictureAlt, "PiP") {
                        // PiP
                    }
                    PlayerControlButton(Icons.Default.ColorLens, "EQ") {
                        openSettingsAt(PlayerSettingsTab.VIDEO_EQ)
                    }
                    PlayerControlButton(Icons.Default.Star, "120fps") {
                        // fps
                    }
                }
            }
        }

        // Progress bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, bottom = 4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDuration(positionMs),
                    color = Color.White,
                    fontSize = 12.sp,
                )
                Text(
                    text = formatDuration(durationMs),
                    color = Color.White,
                    fontSize = 12.sp,
                )
            }
            androidx.compose.foundation.layout.Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(Color.Gray.copy(alpha = 0.3f))
                    .clip(RoundedCornerShape(2.dp))
            ) {
                Box(
                    modifier = Modifier
                        .weight(if (durationMs > 0L) positionMs.toFloat() / durationMs.toFloat() else 0f)
                        .fillMaxHeight()
                        .background(PlayerDesignTokens.Amber)
                )
            }
        }

        // OSD pill
        AnimatedVisibility(
            visible = osdMessage != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = 74.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(PlayerDesignTokens.Surface.copy(alpha = 0.92f))
                    .border(1.dp, PlayerDesignTokens.Amber.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(PlayerDesignTokens.Amber))
                Text(
                    text = osdMessage.orEmpty(),
                    color = PlayerDesignTokens.Amber,
                    fontSize = 12.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                )
            }
        }

        // Double-tap ±10s pulse
        AnimatedVisibility(
            visible = seekPulseText != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(PlayerDesignTokens.Surface.copy(alpha = 0.90f))
                    .border(1.dp, PlayerDesignTokens.Amber, RoundedCornerShape(8.dp))
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Text(seekPulseText.orEmpty(), color = PlayerDesignTokens.Amber, fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
        }

        // Gesture HUD
        AnimatedVisibility(
            visible = gestureHudText != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (gestureHudIsVolume) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(PlayerDesignTokens.Surface.copy(alpha = 0.90f))
                    .border(1.dp, PlayerDesignTokens.Border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.material.Icon(
                    imageVector = if (gestureHudIsVolume) Icons.Default.VolumeUp else Icons.Default.Brightness6,
                    contentDescription = null,
                    tint = PlayerDesignTokens.Amber,
                    modifier = Modifier.size(20.dp),
                )
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(84.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(PlayerDesignTokens.Amber)
                )
                Text(
                    text = gestureHudText.orEmpty(),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                )
            }
        }
    }
}

// ===== Helper Composables =====

@Composable
private fun PlayerIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp)
    ) {
        androidx.compose.material.Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White
        )
    }
}

@Composable
private fun PlayerControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.size(48.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.3f)),
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.material.Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
        Text(
            text = label,
            color = Color.White,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

// ===== Constants & Helpers =====

private val ASPECT_MODES = listOf("Fill", "16:9", "4:3", "Fit Screen", "21:9")

private fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "$hours:${String.format("%02d", minutes)}:${String.format("%02d", seconds)}"
    else "$minutes:${String.format("%02d", seconds)}"
}

private fun runCasting(block: () -> Unit) {
    try { block() } catch (e: Exception) { /* ignore */ }
}

fun android.content.Context.findActivity(): Activity? {
    var ctx: android.content.Context? = this
    while (ctx is android.content.ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

// Placeholder types referenced from other util files
typealias AddonScanStatus = com.sakib.mymoviehouse.util.AddonScanStatus

fun extractBaseSeriesId(mediaId: String?): String? = mediaId
fun computeEpisodeTargetId(mediaId: String?, mediaType: String, episodeLabel: String?): String = mediaId ?: ""
fun parseSeasonFromLabel(label: String?): Int? = null
fun parseSeasonFromId(id: String?): Int? = null
fun parseEpisodeFromId(id: String?): Int? = null
fun parseHeadersJson(json: String): Map<String, String> = emptyMap()
fun parseSubtitlesJson(json: String): List<com.sakib.mymoviehouse.data.model.SubtitleCue> = emptyList()
fun parseSrtOrVtt(text: String): List<com.sakib.mymoviehouse.data.model.SubtitleCue> = emptyList()
fun saveVodProgressIfEligible(
    isLiveTv: Boolean, mediaId: String, mediaType: String, title: String,
    posterUrl: String?, backdropUrl: String?, streamUrl: String, rawUrl: String,
    preferLibVlc: Boolean, headersJson: String, episodeLabel: String?,
    positionMs: Long, durationMs: Long
) { }
fun saveScreenshotBitmap(context: android.content.Context, bmp: android.graphics.Bitmap) { }

@Composable
fun CleanEmbedWebView(
    url: String,
    headers: Map<String, String>,
    modifier: Modifier = Modifier,
    onTryNextSource: (() -> Unit)? = null,
    onProgressChanged: ((Int) -> Unit)? = null,
    onLoadingStateChanged: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageStarted(view: android.webkit.WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        onLoadingStateChanged?.invoke(true)
                    }
                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        onLoadingStateChanged?.invoke(false)
                    }
                    override fun onReceivedError(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) {
                        super.onReceivedError(view, request, error)
                        onLoadingStateChanged?.invoke(false)
                    }
                }
                webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onProgressChanged(view: android.webkit.WebView?, newProgress: Int) {
                        super.onProgressChanged(view, newProgress)
                        onProgressChanged?.invoke(newProgress)
                    }
                }
                loadUrl(url, headers)
            }
        },
        modifier = modifier,
    )
}

fun applyMpvAdjustments(player: MpvPlayerWrapper, eqState: VideoEqState) {
    // MPV-infinity may not expose native EQ; apply via reflection if available.
    runCatching {
        player.javaClass.getMethod("setVideoEq", VideoEqState::class.java)
            .invoke(player, eqState)
    }
}

fun scalePresetToEqState(preset: EqPreset, intensity: Int): VideoEqState {
    val base = preset.toVideoEqState()
    val factor = intensity.coerceIn(0, 200) / 100f
    return base.copy(
        brightnessPct = (100 + (base.brightnessPct - 100) * factor).toInt().coerceIn(0, 200),
        contrastPct = (100 + (base.contrastPct - 100) * factor).toInt().coerceIn(0, 200),
        saturationPct = (100 + (base.saturationPct - 100) * factor).toInt().coerceIn(0, 300),
        gammaPct = (100 + (base.gammaPct - 100) * factor).toInt().coerceIn(1, 1000),
        hueDeg = ((base.hueDeg * factor).toInt()).coerceIn(-180, 180),
        sharpnessPct = (base.sharpnessPct * factor).toInt().coerceIn(0, 100),
        intensityPct = intensity,
        presetId = preset.id,
    )
}

fun EqPreset.toVideoEqState(): VideoEqState {
    return VideoEqState(
        presetId = this.id,
        intensityPct = 100,
        brightnessPct = this.b,
        contrastPct = this.c,
        saturationPct = this.s,
        gammaPct = this.g,
        hueDeg = this.hue,
        sharpnessPct = this.sh,
    )
}