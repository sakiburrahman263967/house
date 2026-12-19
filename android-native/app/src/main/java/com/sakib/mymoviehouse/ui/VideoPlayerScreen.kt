package com.sakib.mymoviehouse.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon as AndroidIcon
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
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
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.MediaFileInspector
import com.sakib.mymoviehouse.download.SizeRangeReducer
import com.sakib.mymoviehouse.playback.FastStartPicker
import com.sakib.mymoviehouse.playback.HostLatencyTracker
import com.sakib.mymoviehouse.playback.PlaybackMode
import com.sakib.mymoviehouse.player.mpv.MpvPlayerWrapper
import com.sakib.mymoviehouse.player.mpv.buildContentUri
import com.sakib.mymoviehouse.ui.components.CleanEmbedWebView
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.player.AudioEffectsHelper
import com.sakib.mymoviehouse.ui.player.PlayerSettingsSidePanel
import com.sakib.mymoviehouse.ui.player.PlayerSettingsTab
import com.sakib.mymoviehouse.ui.player.VideoColorEffectApplier
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.HeroOverlayColors
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

const val DUMMY_VIDEO_URL = "dummy://no-url"

/**
 * VideoPlayerScreen — MPV-based unified video player (single engine for the whole app).
 *
 * UI matches the reference design:
 * - Top bar: back, title, cast, time/chapter, Native, audio, subtitle, more
 * - Center: play/pause
 * - Bottom row of circular controls: headphones/volume, lock, rotation, speed,
 *   A-B loop, screenshot, crop, zoom, aspect ratio, PiP, effects/EQ, 120fps
 * - Progress bar at the very bottom
 *
 * Supports multiple videos: episode/playlist switching, next-episode prefetch,
 * series season/episode loading, and live channel zapping.
 */
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoPlayerScreen(
    modifier: Modifier = Modifier,
    streamUrl: String = DUMMY_VIDEO_URL,
    rawUrl: String = streamUrl,
    headersJson: String = "",
    subtitlesJson: String = "",
    allStreams: List<ResolvedStream> = emptyList(),
    title: String = "MyMovieHouse",
    preferMpvInitially: Boolean = false,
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
    var hwDecoderEnabled by remember(activeStreamUrl) { mutableStateOf(true) }
    var hwToSwTriedForUrl by remember(activeStreamUrl) { mutableStateOf(false) }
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

    // MPV player instance (single engine for the whole app)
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
    var seriesSeasons by remember(baseSeriesId) { mutableStateOf<List<Season>>(emptyList()) }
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
    var repeatFileEnabled by remember { mutableStateOf(false) }
    var fpsBoostEnabled by remember { mutableStateOf(false) }
    var selectedVideoHeight by remember { mutableIntStateOf(-1) }

    val srtPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (!text.isNullOrBlank()) {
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

    // MPV loads the URL directly and forwards headers itself (see
    // MpvPlayerWrapper.doLoad: user-agent / referrer / http-header-fields).
    // Routing through the local NanoHTTPD proxy broke playback: HLS
    // playlists returned by the proxy contain relative segment URLs that
    // resolve against 127.0.0.1 (404), chunked responses break Range/seek,
    // and the proxy's single-threaded serve() serialises segment fetches.
    val mpvPlayableUrl = activeStreamUrl

    // Engine helpers used by the player init effect below (declared before use)
    val applyVideoEffectsNow: (Boolean) -> Unit = { force ->
        mpvPlayer?.let { mp ->
            applyMpvAdjustments(mp, displayedEqState, force = force)
        }
        videoSurfaceView?.let { sv ->
            if (sv !is SurfaceView) {
                runCatching { VideoColorEffectApplier.applyToView(sv, displayedEqState) }
            }
        }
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

    val captureCurrentPositionMs: () -> Long = {
        mpvPlayer?.currentPositionMs?.takeIf { it > 0 } ?: positionMs
    }

    val handleEngineFailure: (String) -> Unit = { rawErr ->
        val failingUrl = activeStreamUrl
        val targetTag = if (isOfflineLocal) "offline" else AppLogger.maskUrl(failingUrl)
        if (!activeIsEmbed &&
            !isLiveTv &&
            hwDecoderEnabled &&
            !hwToSwTriedForUrl &&
            failingUrl != DUMMY_VIDEO_URL &&
            failingUrl.isNotBlank()
        ) {
            hwToSwTriedForUrl = true
            AppLogger.player("engine_failed engine=mpv target=$targetTag reason=$rawErr action=auto_switch_sw")
            coroutineScope.launch(Dispatchers.Main.immediate) {
                if (!isLiveTv) {
                    resumeAnchorMs = captureCurrentPositionMs()
                }
                hwDecoderEnabled = false
                runCatching { mpvPlayer?.hwDecoderEnabled = false }
                playbackError = null
                isBuffering = true
                reloadNonce++
                showOsd("Using built-in SW decoder...")
            }
        } else if (!activeIsEmbed &&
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
                showOsd("Retrying stream...")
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

    // Initialize MPV player when URL changes
    LaunchedEffect(activeStreamUrl, reloadNonce, activeIsEmbed) {
        if (activeIsEmbed || activeStreamUrl == DUMMY_VIDEO_URL || activeStreamUrl.isBlank()) {
            // Null the state first: DisposableEffect(mpvPlayer) onDispose
            // also releases, and a second release() on the singleton core
            // (destroy + re-init race) can crash natively.
            val old = mpvPlayer
            mpvPlayer = null
            old?.release()
            return@LaunchedEffect
        }

        // Release previous player (state nulled first — see above).
        val old = mpvPlayer
        mpvPlayer = null
        old?.release()

        val options = arrayListOf(
            "--ao=audiotrack",
            "--http-reconnect=1",
            "--network-caching=2500",
            "--no-drop-late-frames",
            "--no-skip-frames",
            if (hwDecoderEnabled) "--hwdec=mediacodec-copy" else "--hwdec=no",
        )

        val newPlayer = MpvPlayerWrapper.create(context, options.toList()) ?: run {
            // Native lib missing/mismatched (wrong ABI split) or init failed:
            // show the real reason instead of a black screen / crash.
            playbackError = "MPV player could not be initialized (native library failed to load — check logcat tag MPV)"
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
                    // demuxer-cache-duration is seconds of buffered media
                    // ahead. The old <99s threshold kept the spinner on
                    // forever for most streams (cache rarely reaches 99s).
                    // Only show buffering when the cache is nearly empty
                    // AND playback has not started rendering yet.
                    val cachedSecs = event.value as? Float ?: 0f
                    isBuffering = cachedSecs < 1.5f && !videoFrameRendered
                }
                "Playing" -> {
                    isBuffering = false
                    isPlaying = true
                    playbackError = null
                    recordFirstStartIfNeeded("mpv")
                    val len = newPlayer.durationMs
                    if (len > 0) durationMs = len
                    videoFrameRendered = true
                    voutRenderCount++
                    runCatching { newPlayer.volume = if (isMuted) 0 else volumePct.coerceIn(0, 200) }
                    AudioEffectsHelper.applyMpvAudioMode(newPlayer, AudioEffectsHelper.effectiveMode(audioMode))
                    if (!initialStartCompleted && resumeAnchorMs > 0L && !isLiveTv) {
                        initialStartCompleted = true
                        newPlayer.seekToMs(resumeAnchorMs)
                    }
                    applyVideoEffectsNow(true)
                }
                "Paused" -> {
                    isPlaying = false
                    applyVideoEffectsNow(false)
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
        val effectiveUri: Uri = if (mpvPlayableUrl.startsWith("/") || mpvPlayableUrl.startsWith("file://", ignoreCase = true)) {
            val file = if (mpvPlayableUrl.startsWith("file://", ignoreCase = true)) {
                File(Uri.parse(mpvPlayableUrl).path ?: mpvPlayableUrl.removePrefix("file://"))
            } else {
                File(mpvPlayableUrl)
            }
            Uri.parse(buildContentUri(context, file.absolutePath))
        } else {
            Uri.parse(mpvPlayableUrl)
        }

        try {
            if (effectiveUri.scheme?.equals("content", ignoreCase = true) == true) {
                val openedPfd = runCatching { context.contentResolver.openFileDescriptor(effectiveUri, "r") }.getOrNull()
                if (openedPfd != null) {
                    newPlayer.loadFromFd(openedPfd)
                } else {
                    newPlayer.load(effectiveUri, activeHeaders)
                }
            } else {
                newPlayer.load(effectiveUri, activeHeaders)
            }
            newPlayer.setProperty("keep-open", "yes")
            newPlayer.hwDecoderEnabled = hwDecoderEnabled
            newPlayer.play()
        } catch (e: Exception) {
            playbackError = "Failed to set media: ${e.message}"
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

    // Apply video effects whenever EQ / surface / player changes.
    // NOTE: no SideEffect here — it ran applyVideoEffectsNow() on EVERY
    // recomposition (position updates alone recompose several times a
    // second), resetting mpv's vf filter graph over and over during
    // playback and crashing natively. The LaunchedEffect below already
    // covers every real change.
    LaunchedEffect(displayedEqState, videoSurfaceView, isPlaying, playbackError, activeStreamUrl, mpvPlayer) {
        applyVideoEffectsNow(false)
    }

    // Subtitle delay
    LaunchedEffect(subtitleOffsetSec, mpvPlayer) {
        mpvPlayer?.let { mp ->
            runCatching { mp.setSpuDelay((subtitleOffsetSec * 1_000_000f).toLong()) }
        }
    }

    // Aspect ratio
    LaunchedEffect(aspectIndex, mpvPlayer) {
        mpvPlayer?.let { mp ->
            val mode = ASPECT_MODES[aspectIndex]
            runCatching {
                mp.setPropertyDouble("panscan", if (mode == "Fill") 1.0 else 0.0)
                mp.aspectRatio = when (mode) {
                    "Fill" -> "-1"
                    "16:9" -> "16:9"
                    "4:3" -> "4:3"
                    "21:9" -> "2.35:1"
                    else -> "-1"
                }
            }
        }
    }

    // Playback speed
    LaunchedEffect(playbackSpeed, mpvPlayer) {
        mpvPlayer?.playbackRate = playbackSpeed
    }

    // Loop file
    LaunchedEffect(repeatFileEnabled, mpvPlayer) {
        mpvPlayer?.setProperty("loop-file", if (repeatFileEnabled) "inf" else "no")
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
    val seekToMs: (Long) -> Unit = { target ->
        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val safeTarget = target.coerceIn(0L, maxDur)
        mpvPlayer?.seekToMs(safeTarget)
        positionMs = safeTarget
        applyVideoEffectsNow(false)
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
                preferMpv = true,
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
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(targetUri, mimeType)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val launched = runCatching {
                context.startActivity(Intent.createChooser(intent, "Open in MX / External Player"))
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
        videoSurfaceView?.let { sv ->
            if (sv !is SurfaceView) {
                runCatching { VideoColorEffectApplier.applyToView(sv, st) }
            }
        }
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

    // MPV lifecycle & events
    DisposableEffect(mpvPlayer) {
        val player = mpvPlayer
        if (player != null) {
            onDispose {
                // Read position/duration BEFORE release: after release() the
                // singleton core may be destroyed and property reads are
                // guarded to -1, which would wipe saved progress.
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
                    preferMpv = true,
                    headersJson = if (activeHeaders.isEmpty()) "" else Gson().toJson(activeHeaders),
                    episodeLabel = currentEpisodeLabel,
                    positionMs = curPos,
                    durationMs = curDur,
                )
                // detachViews() must run while the core is still alive;
                // release() destroys the singleton core when this is the
                // last wrapper, after which native calls crash.
                player.detachViews()
                player.release()
            }
        } else {
            onDispose { }
        }
    }

    // HW decoder watchdog (fixes black screen by falling back to software decoding)
    LaunchedEffect(mpvPlayer, hwDecoderEnabled) {
        val mp = mpvPlayer
        if (mp != null && hwDecoderEnabled) {
            delay(3000L)
            // Player may have been released/replaced during the delay.
            if (mp.isReleased || mpvPlayer !== mp) return@LaunchedEffect
            val videoWidth = mp.videoWidth
            val isZeroSizeOrNoFrame = (videoWidth <= 0 || !videoFrameRendered || voutRenderCount <= 0)
            if (isZeroSizeOrNoFrame && (mp.isPlaying || isBuffering)) {
                AppLogger.player("HW decoder fallback triggered (size=$videoWidth, frameRendered=$videoFrameRendered, vout=$voutRenderCount). Falling back to software decoding.")
                showOsd("Switching to Software Decoding...")
                val currentPos = mp.currentPositionMs
                if (currentPos > 0L) {
                    resumeAnchorMs = currentPos
                }
                hwDecoderEnabled = false
                runCatching { mp.hwDecoderEnabled = false }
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
                if (!isLiveTv && lStart != null && lEnd != null && currentPos >= lEnd) {
                    if (lEnd > lStart) seekToMs(lStart)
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
                    preferMpv = true,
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

    val enterPip: () -> Unit = {
        val act = activity
        if (act != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                act.enterPictureInPictureMode(params)
                showOsd("Picture-in-Picture")
            }.onFailure { showOsd("PiP not available") }
        } else {
            showOsd("PiP not available")
        }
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
                                val surface = SurfaceView(ctx)
                                surface.layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                videoSurfaceView = surface
                                mpvPlayer?.setVideoSurface(surface)
                                surface
                            },
                            update = { layout ->
                                videoSurfaceView = layout
                                mpvPlayer?.setVideoSurface(layout)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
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
                        fontWeight = FontWeight.Bold,
                        lineHeight = (fontSizeSp.value + 5f).sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        // Top gradient scrim
        if (controlsVisible && !controlsLocked && !isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                        )
                    )
            )
        }

        // Top control bar (matches reference UI)
        if (controlsVisible && !controlsLocked && !isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PlayerGlassCircleButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tone = PlayerGlassTone.TOP_FROST,
                    ) { onBack() }

                    PlayerGlassPill(
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(min = 90.dp)
                            .height(42.dp),
                        tone = PlayerGlassTone.TOP_DARK_PILL,
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = currentTitle,
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }

                    PlayerGlassCircleButton(
                        icon = Icons.Filled.Cast,
                        contentDescription = "Cast",
                        tone = PlayerGlassTone.TOP_FROST,
                    ) { showOsd("Cast: searching for devices...") }

                    PlayerGlassPill(
                        modifier = Modifier
                            .height(42.dp)
                            .widthIn(max = 185.dp),
                        tone = PlayerGlassTone.TOP_DARK_PILL,
                    ) {
                        Text(
                            text = "${formatDuration(positionMs)} • ${currentEpisodeLabel ?: "Chapter"}",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                    }

                    PlayerGlassPill(
                        modifier = Modifier.height(42.dp),
                        tone = PlayerGlassTone.TOP_FROST,
                        onClick = {
                            val nextHw = !hwDecoderEnabled
                            val pos = captureCurrentPositionMs()
                            if (!isLiveTv && pos > 0L) resumeAnchorMs = pos
                            hwDecoderEnabled = nextHw
                            runCatching { mpvPlayer?.hwDecoderEnabled = nextHw }
                            reloadNonce++
                            showOsd(if (nextHw) "Native HW decoding ON" else "Built-in SW decoding ON")
                        },
                    ) {
                        Text(
                            text = if (hwDecoderEnabled) "Native" else "SW",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 15.dp),
                        )
                    }

                    PlayerGlassCircleButton(
                        icon = Icons.Filled.MusicNote,
                        contentDescription = "Audio",
                        tone = PlayerGlassTone.TOP_FROST,
                    ) { openSettingsAt(PlayerSettingsTab.AUDIO) }

                    PlayerGlassCircleButton(
                        icon = Icons.Filled.Subtitles,
                        contentDescription = "Subtitles",
                        tone = PlayerGlassTone.TOP_FROST,
                    ) { openSettingsAt(PlayerSettingsTab.SUBTITLES) }

                    PlayerGlassCircleButton(
                        icon = Icons.Filled.MoreVert,
                        contentDescription = "More",
                        tone = PlayerGlassTone.TOP_FROST,
                    ) { showMoreMenu = true }
                }
            }
        }

        // Center play/pause button
        AnimatedVisibility(
            visible = (controlsVisible || !isPlaying) &&
                !controlsLocked &&
                !isInPip &&
                playbackError == null &&
                !activeIsEmbed &&
                !isBuffering,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF8AA1AC).copy(alpha = 0.62f),
                                Color(0xFF536975).copy(alpha = 0.70f),
                            )
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                    .clickable { togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        // Right-edge chevron handle to open settings side panel
        AnimatedVisibility(
            visible = controlsVisible && !showSettingsPanel && !controlsLocked && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End))
                .padding(end = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { showSettingsPanel = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.ChevronLeft,
                    contentDescription = "Open player settings",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        // Lock-mode unlock pill
        AnimatedVisibility(
            visible = controlsLocked && controlsVisible && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(start = 18.dp, bottom = 24.dp)
        ) {
            PlayerGlassPill(
                modifier = Modifier.height(42.dp),
                tone = PlayerGlassTone.BOTTOM_FROST,
                active = true,
                onClick = {
                    controlsLocked = false
                    showOsd("Controls unlocked")
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.LockOpen,
                        contentDescription = "Unlock controls",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Unlock",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // Buffering spinner
        if (isBuffering && !activeIsEmbed) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = PlayerDesignTokens.Amber,
                    strokeWidth = 4.dp,
                    modifier = Modifier.size(56.dp)
                )
            }
        }

        // Bottom gradient scrim
        if (controlsVisible && !controlsLocked && !isInPip) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(136.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.80f))
                        )
                    )
            )
        }

        // Bottom control row + segmented seekbar row (matches reference UI)
        if (controlsVisible && !controlsLocked && !isInPip) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                    .onGloballyPositioned { coords ->
                        bottomDeckTopPx = coords.positionInRoot().y
                    }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = maxWidth),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Left 6 icon circles
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.Headphones,
                                    contentDescription = "Volume",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) { volumePopupOpen = true }

                                PlayerGlassCircleButton(
                                    icon = if (controlsLocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
                                    contentDescription = "Lock controls",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) {
                                    controlsLocked = !controlsLocked
                                    showOsd(if (controlsLocked) "Controls locked" else "Controls unlocked")
                                }

                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.ScreenRotation,
                                    contentDescription = "Rotate screen",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) { isFullscreen = !isFullscreen }

                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.Speed,
                                    contentDescription = "Speed",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) { overlayPopup = PlayerOverlayPopup.SPEED }

                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.Repeat,
                                    contentDescription = "Repeat",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                    active = repeatFileEnabled,
                                ) {
                                    val next = !repeatFileEnabled
                                    repeatFileEnabled = next
                                    mpvPlayer?.setProperty("loop-file", if (next) "inf" else "no")
                                    showOsd(if (next) "Repeat: ON" else "Repeat: OFF")
                                }

                                PlayerGlassContentCircleButton(
                                    contentDescription = "A-B Loop",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                    active = loopStartMs != null || loopEndMs != null,
                                    onClick = { overlayPopup = PlayerOverlayPopup.AB_LOOP },
                                ) {
                                    AbLoopVennIcon()
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            // Right icon circles + 120 fps pill
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.PhotoCamera,
                                    contentDescription = "Screenshot",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) { captureScreenshot() }

                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.PictureInPictureAlt,
                                    contentDescription = "Picture in picture",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) { enterPip() }

                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.FitScreen,
                                    contentDescription = "Aspect ratio",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) {
                                    aspectIndex = (aspectIndex + 1) % ASPECT_MODES.size
                                    showOsd("Aspect: ${ASPECT_MODES[aspectIndex]}")
                                }

                                PlayerGlassCircleButton(
                                    icon = Icons.Filled.AutoAwesome,
                                    contentDescription = "Video EQ",
                                    tone = PlayerGlassTone.BOTTOM_FROST,
                                ) { openSettingsAt(PlayerSettingsTab.VIDEO_EQ) }

                                PlayerGlassPill(
                                    modifier = Modifier.height(42.dp),
                                    tone = PlayerGlassTone.BOTTOM_TEAL_PILL,
                                    active = fpsBoostEnabled,
                                    onClick = {
                                        val next = !fpsBoostEnabled
                                        fpsBoostEnabled = next
                                        showOsd(if (next) "Frame interpolation: ON" else "Frame interpolation: OFF")
                                    },
                                ) {
                                    Text(
                                        text = "120 fps",
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Single-row segmented progress bar: [time] [segmented bar] [duration]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (showRemaining && durationMs > 0L) {
                                "-${formatDuration((durationMs - positionMs).coerceAtLeast(0L))}"
                            } else {
                                formatDuration(positionMs)
                            },
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier.clickable { showRemaining = !showRemaining },
                        )
                        PlayerSeekBar(
                            positionMs = if (isScrubbing) scrubPositionMs else positionMs,
                            durationMs = durationMs,
                            bufferedMs = bufferedPositionMs,
                            onScrubStart = { isScrubbing = true },
                            onScrub = { scrubPositionMs = it },
                            onScrubEnd = {
                                seekToMs(scrubPositionMs)
                                isScrubbing = false
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = formatDuration(durationMs),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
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
                    fontWeight = FontWeight.Bold,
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
                Text(seekPulseText.orEmpty(), color = PlayerDesignTokens.Amber, fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
                Icon(
                    imageVector = if (gestureHudIsVolume) Icons.Filled.VolumeUp else Icons.Filled.Brightness6,
                    contentDescription = null,
                    tint = PlayerDesignTokens.Amber,
                    modifier = Modifier.size(20.dp),
                )
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(84.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(PlayerDesignTokens.TrackInactive)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height((84 * gestureHudRatio.coerceIn(0f, 1f)).dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(PlayerDesignTokens.Amber)
                    )
                }
                Text(
                    text = gestureHudText.orEmpty(),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Volume popup (anchored above the headphones chip)
        if (volumePopupOpen) {
            VolumePopup(
                volumePct = volumePct,
                isMuted = isMuted,
                onVolumeChange = { v ->
                    volumePct = v.coerceIn(0, 200)
                    if (v > 0) isMuted = false
                },
                onToggleMute = { isMuted = !isMuted },
                onDismiss = { volumePopupOpen = false },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 150.dp),
            )
        }

        // Overlay popups (Speed / A-B Loop / Crop / Zoom)
        if (overlayPopup != PlayerOverlayPopup.NONE) {
            PlayerOverlayPopupContent(
                popup = overlayPopup,
                playbackSpeed = playbackSpeed,
                onSelectSpeed = { s ->
                    playbackSpeed = s
                    showOsd("Speed ${s}x")
                    overlayPopup = PlayerOverlayPopup.NONE
                },
                loopStartMs = loopStartMs,
                loopEndMs = loopEndMs,
                positionMs = positionMs,
                onMarkA = {
                    loopStartMs = positionMs
                    showOsd("A-B loop start set")
                },
                onMarkB = {
                    loopEndMs = positionMs
                    showOsd("A-B loop end set")
                },
                onClearLoop = {
                    loopStartMs = null
                    loopEndMs = null
                    showOsd("A-B loop cleared")
                },
                onDismiss = { overlayPopup = PlayerOverlayPopup.NONE },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 150.dp),
            )
        }

        // More menu
        if (showMoreMenu) {
            MoreMenuPopup(
                onDismiss = { showMoreMenu = false },
                onOpenSettings = { tab ->
                    showMoreMenu = false
                    openSettingsAt(tab)
                },
                onScreenshot = {
                    showMoreMenu = false
                    captureScreenshot()
                },
                onExternalPlayer = {
                    showMoreMenu = false
                    launchExternalPlayer()
                },
                onStop = {
                    showMoreMenu = false
                    stopPlayback()
                },
                onFrameStepBack = {
                    showMoreMenu = false
                    stepFrame(-1)
                },
                onFrameStepForward = {
                    showMoreMenu = false
                    stepFrame(1)
                },
                onToggleFullscreen = {
                    showMoreMenu = false
                    isFullscreen = !isFullscreen
                },
                onEnterPip = {
                    showMoreMenu = false
                    enterPip()
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 64.dp, end = 12.dp),
            )
        }

        // Error overlay
        if (playbackError != null && !activeIsEmbed) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                GlassCard(
                    modifier = Modifier
                        .padding(24.dp)
                        .widthIn(max = 420.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Playback failed",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = playbackError.orEmpty(),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassPillButton(
                                containerColor = HeroOverlayColors.PillContainer,
                                borderColor = HeroOverlayColors.PillBorder,
                                onClick = {
                                    playbackError = null
                                    isBuffering = true
                                    reloadNonce++
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.Refresh, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Text("Retry", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            GlassPillButton(
                                containerColor = HeroOverlayColors.PillContainer,
                                borderColor = HeroOverlayColors.PillBorder,
                                onClick = { openSettingsAt(PlayerSettingsTab.SERVERS) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.Dns, null, tint = Color.White, modifier = Modifier.size(15.dp))
                                    Text("Servers", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Server wake / scanning card
        if (isScanningResources && activeStreamUrl == DUMMY_VIDEO_URL && !activeIsEmbed) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                ServerWakeLoadingCard(
                    title = "Scanning sources...",
                    modifier = Modifier.padding(24.dp),
                )
            }
        }

        // Right-side settings panel
        AnimatedVisibility(
            visible = showSettingsPanel,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            PlayerSettingsSidePanel(
                activeTab = settingsTab,
                onSelectTab = { settingsTab = it },
                sectionExpandedMap = vpSectionExpanded,
                onToggleSection = toggleVpSection,
                onCollapseOrExpandAll = { ids ->
                    val anyExpanded = ids.any { vpSectionExpanded[it] == true }
                    ids.forEach { id ->
                        vpSectionExpanded[id] = !anyExpanded
                        PrefsStore.setSectionExpanded(id, !anyExpanded)
                    }
                },
                onClose = { showSettingsPanel = false },
                eqState = eqState,
                isComparing = isComparing,
                onCompareHoldChange = { isComparing = it },
                onSelectPreset = { preset -> applyPreset(preset, eqState.intensityPct) },
                onChangeIntensity = { intensity -> applyPreset(EQ_PRESETS.firstOrNull { it.id == eqState.presetId } ?: EQ_PRESETS[0], intensity) },
                onChangeEqParam = updateManualEq,
                onResetEq = resetEq,
                aspectModes = ASPECT_MODES,
                aspectIndex = aspectIndex,
                onSelectAspect = { idx ->
                    aspectIndex = idx
                    showOsd("Aspect: ${ASPECT_MODES[idx]}")
                },
                isLiveTv = isLiveTv,
                speedOptions = SPEED_OPTIONS,
                playbackSpeed = playbackSpeed,
                onSelectSpeed = { s ->
                    playbackSpeed = s
                    showOsd("Speed ${s}x")
                },
                selectedVideoHeight = selectedVideoHeight,
                onSelectVideoQuality = { height, _ ->
                    selectedVideoHeight = height
                    if (height < 0) {
                        mpvPlayer?.setProperty("vid", "auto")
                    } else {
                        mpvPlayer?.selectTrack("video", height)
                    }
                    showOsd("Quality: ${if (height < 0) "Auto" else "Track $height"}")
                },
                positionMs = positionMs,
                loopStartMs = loopStartMs,
                loopEndMs = loopEndMs,
                onMarkLoopA = {
                    loopStartMs = positionMs
                    showOsd("A-B loop start set")
                },
                onMarkLoopB = {
                    loopEndMs = positionMs
                    showOsd("A-B loop end set")
                },
                onClearLoop = {
                    loopStartMs = null
                    loopEndMs = null
                    showOsd("A-B loop cleared")
                },
                formatDurationFn = { formatDuration(it) },
                mpvPlayer = mpvPlayer,
                volumePct = volumePct,
                isMuted = isMuted,
                audioMode = audioMode,
                onChangeVolume = { v ->
                    volumePct = v.coerceIn(0, 200)
                    if (v > 0) isMuted = false
                },
                onToggleMute = { isMuted = !isMuted },
                onSelectAudioMode = { mode ->
                    audioMode = mode
                    PrefsStore.setAudioMode(mode)
                    showOsd("Audio: ${AudioEffectsHelper.modeDisplayName(mode)}")
                },
                onOpenExternalPlayer = launchExternalPlayer,
                externalSubtitles = externalSubtitles,
                selectedExternalSubUrl = selectedExternalSubUrl,
                customSubLabel = customSubLabel,
                customCuesCount = customCues.size,
                subtitleEnabled = subtitleEnabled,
                subtitleOffsetSec = subtitleOffsetSec,
                subtitleSize = subtitleSize,
                onPickSrtFile = { srtPickerLauncher.launch(arrayOf("*/*")) },
                onDisableSubtitles = {
                    subtitleEnabled = false
                    selectedExternalSubUrl = null
                    mpvPlayer?.disableSubtitles()
                    showOsd("Subtitles off")
                },
                onSelectOnlineSub = { track ->
                    selectedExternalSubUrl = track.url
                    subtitleEnabled = true
                    runCatching { mpvPlayer?.addSubtitle(Uri.parse(track.url)) }
                    showOsd("Subtitle: ${track.name}")
                },
                onSelectEmbeddedVlcSub = { trackId, label ->
                    subtitleEnabled = true
                    mpvPlayer?.selectTrack("sub", trackId)
                    showOsd("Subtitle: $label")
                },
                onChangeSubtitleOffset = { subtitleOffsetSec = it },
                onChangeSubtitleSize = { size ->
                    subtitleSize = size
                    PrefsStore.setSubtitleSize(size)
                },
                streams = sortedStreams,
                activeStreamUrl = activeStreamUrl,
                addonStatuses = playerAddonStatuses,
                isScanningResources = isScanningResources,
                onSelectStream = { target -> switchToStream(target) },
                onRetrySource = retryFailedPlayerSource,
                onRefreshAllSources = {
                    resourceReloadNonce++
                    showOsd("Refreshing sources...")
                },
                isEmbedStream = activeIsEmbed,
                isSeries = isSeries,
                seriesSeasons = seriesSeasons,
                selectedSeasonNumber = selectedPlayerSeason,
                seriesEpisodes = seriesEpisodes,
                isLoadingEpisodes = isLoadingEpisodes,
                currentEpisodeLabel = currentEpisodeLabel,
                nextEpisode = nextEpisode,
                onSelectSeason = { seasonNum ->
                    selectedPlayerSeason = seasonNum
                },
                onSelectEpisode = { ep -> switchToEpisode(ep) },
                onNextEpisode = {
                    nextEpisode?.let { switchToEpisode(it) }
                },
            )
        }
    }
}

// ===== Helper Composables =====

private enum class PlayerGlassTone {
    TOP_DARK_PILL,
    TOP_FROST,
    BOTTOM_FROST,
    BOTTOM_TEAL_PILL,
}

private fun playerGlassBrush(tone: PlayerGlassTone): Brush = when (tone) {
    PlayerGlassTone.TOP_DARK_PILL -> Brush.verticalGradient(
        listOf(
            Color(0xFF1A2D49).copy(alpha = 0.60f),
            Color(0xFF0E1B2E).copy(alpha = 0.68f),
        )
    )
    PlayerGlassTone.TOP_FROST -> Brush.verticalGradient(
        listOf(
            Color(0xFF2E496E).copy(alpha = 0.68f),
            Color(0xFF1A2D49).copy(alpha = 0.72f),
        )
    )
    PlayerGlassTone.BOTTOM_FROST -> Brush.verticalGradient(
        listOf(
            Color(0xFF5D8898).copy(alpha = 0.56f),
            Color(0xFF335869).copy(alpha = 0.66f),
        )
    )
    PlayerGlassTone.BOTTOM_TEAL_PILL -> Brush.verticalGradient(
        listOf(
            Color(0xFF508B9A).copy(alpha = 0.70f),
            Color(0xFF2D6071).copy(alpha = 0.78f),
        )
    )
}

private fun playerGlassBorderColor(tone: PlayerGlassTone, active: Boolean): Color = when {
    active -> Color.White.copy(alpha = 0.78f)
    tone == PlayerGlassTone.TOP_DARK_PILL -> Color.White.copy(alpha = 0.26f)
    tone == PlayerGlassTone.TOP_FROST -> Color.White.copy(alpha = 0.20f)
    tone == PlayerGlassTone.BOTTOM_TEAL_PILL -> Color.White.copy(alpha = 0.30f)
    else -> Color.White.copy(alpha = 0.28f)
}

@Composable
private fun PlayerGlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    tone: PlayerGlassTone,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    PlayerGlassContentCircleButton(
        contentDescription = contentDescription,
        tone = tone,
        active = active,
        onClick = onClick,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun PlayerGlassContentCircleButton(
    contentDescription: String,
    tone: PlayerGlassTone,
    active: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val borderWidth = if (active) 1.5.dp else 1.dp
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(playerGlassBrush(tone))
            .border(borderWidth, playerGlassBorderColor(tone, active), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PlayerGlassPill(
    modifier: Modifier = Modifier,
    tone: PlayerGlassTone,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val borderWidth = if (active) 1.5.dp else 1.dp
    val baseModifier = modifier
        .clip(CircleShape)
        .background(playerGlassBrush(tone))
        .border(borderWidth, playerGlassBorderColor(tone, active), CircleShape)
    val finalModifier = if (onClick != null) {
        baseModifier.clickable { onClick() }
    } else {
        baseModifier
    }
    Box(
        modifier = finalModifier,
        contentAlignment = contentAlignment,
        content = content,
    )
}

@Composable
private fun AbLoopVennIcon() {
    Box(
        modifier = Modifier.size(22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension * 0.29f
            val centerY = size.height / 2f
            val leftCenterX = size.width * 0.34f
            val rightCenterX = size.width * 0.66f
            val stroke = Stroke(width = 1.35.dp.toPx())
            drawCircle(
                color = Color.White,
                radius = radius,
                center = Offset(leftCenterX, centerY),
                style = stroke,
            )
            drawCircle(
                color = Color.White,
                radius = radius,
                center = Offset(rightCenterX, centerY),
                style = stroke,
            )
        }
        Text(
            text = "A",
            color = Color.White,
            fontSize = 6.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 4.dp),
        )
        Text(
            text = "B",
            color = Color.White,
            fontSize = 6.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 4.dp),
        )
    }
}

@Composable
private fun PlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    val fraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (durationMs > 0L) (bufferedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = modifier
            .height(26.dp)
            .onGloballyPositioned { widthPx = it.size.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrubStart() },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val f = (change.position.x / widthPx).coerceIn(0f, 1f)
                        if (durationMs > 0L) onScrub((f * durationMs).toLong())
                    },
                    onDragEnd = { onScrubEnd() },
                    onDragCancel = { onScrubEnd() },
                )
            }
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    val f = (offset.x / widthPx).coerceIn(0f, 1f)
                    if (durationMs > 0L) {
                        onScrub((f * durationMs).toLong())
                        onScrubEnd()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val segmentCount = 15
            val gapPx = 3.5.dp.toPx()
            val trackHeight = 13.dp.toPx()
            val trackTop = (size.height - trackHeight) / 2f
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            val totalGap = gapPx * (segmentCount - 1)
            val segWidth = ((size.width - totalGap) / segmentCount).coerceAtLeast(2f)
            val playedX = size.width * fraction
            val bufferedX = size.width * bufferedFraction
            val playedBrush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFF4F6F9).copy(alpha = 0.94f),
                    Color(0xFFC2C9D2).copy(alpha = 0.90f),
                ),
                startY = trackTop,
                endY = trackTop + trackHeight,
            )
            val borderStroke = Stroke(width = 0.9.dp.toPx())

            for (i in 0 until segmentCount) {
                val segLeft = i * (segWidth + gapPx)
                val segRight = segLeft + segWidth
                val topLeft = Offset(segLeft, trackTop)
                val segSize = Size(segWidth, trackHeight)

                // Base translucent glass segment
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = topLeft,
                    size = segSize,
                    cornerRadius = corner,
                )

                // Buffered progress within segment
                if (bufferedX > segLeft) {
                    clipRect(
                        left = segLeft,
                        top = trackTop,
                        right = bufferedX.coerceAtMost(segRight),
                        bottom = trackTop + trackHeight,
                    ) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.24f),
                            topLeft = topLeft,
                            size = segSize,
                            cornerRadius = corner,
                        )
                    }
                }

                // Played frosted silver-white fill within segment
                if (playedX > segLeft) {
                    clipRect(
                        left = segLeft,
                        top = trackTop,
                        right = playedX.coerceAtMost(segRight),
                        bottom = trackTop + trackHeight,
                    ) {
                        drawRoundRect(
                            brush = playedBrush,
                            topLeft = topLeft,
                            size = segSize,
                            cornerRadius = corner,
                        )
                    }
                }

                // Segment glass rim
                drawRoundRect(
                    color = Color.White.copy(alpha = if (playedX > segLeft) 0.50f else 0.28f),
                    topLeft = topLeft,
                    size = segSize,
                    cornerRadius = corner,
                    style = borderStroke,
                )
            }

            // Dark vertical pill scrubber thumb
            val thumbW = 5.5.dp.toPx()
            val thumbH = 17.dp.toPx()
            val thumbX = (playedX - thumbW / 2f).coerceIn(0f, (size.width - thumbW).coerceAtLeast(0f))
            val thumbY = (size.height - thumbH) / 2f
            val thumbCorner = CornerRadius(thumbW / 2f, thumbW / 2f)
            drawRoundRect(
                color = Color(0xFF151C22),
                topLeft = Offset(thumbX, thumbY),
                size = Size(thumbW, thumbH),
                cornerRadius = thumbCorner,
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.48f),
                topLeft = Offset(thumbX, thumbY),
                size = Size(thumbW, thumbH),
                cornerRadius = thumbCorner,
                style = Stroke(width = 0.85.dp.toPx()),
            )
        }
    }
}

@Composable
private fun VolumePopup(
    volumePct: Int,
    isMuted: Boolean,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    val density = LocalDensity.current
    val fraction = (volumePct / 200f).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(PlayerDesignTokens.Surface.copy(alpha = 0.95f))
            .border(1.dp, PlayerDesignTokens.Border, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isMuted || volumePct == 0) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                    contentDescription = "Volume",
                    tint = PlayerDesignTokens.Amber,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (isMuted) "Muted" else "$volumePct%",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Box(
                modifier = Modifier
                    .width(180.dp)
                    .height(24.dp)
                    .onGloballyPositioned { widthPx = it.size.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val f = (change.position.x / widthPx).coerceIn(0f, 1f)
                            onVolumeChange((f * 200f).roundToInt())
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val f = (offset.x / widthPx).coerceIn(0f, 1f)
                            onVolumeChange((f * 200f).roundToInt())
                        }
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(PlayerDesignTokens.TrackInactive)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(PlayerDesignTokens.Amber)
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(
                            start = with(density) {
                                (widthPx * fraction - 8.dp.toPx())
                                    .coerceIn(0f, (widthPx - 16.dp.toPx()).coerceAtLeast(0f))
                                    .toDp()
                            }
                        )
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPillButton(
                    onClick = onToggleMute,
                    containerColor = HeroOverlayColors.PillContainer,
                    borderColor = HeroOverlayColors.PillBorder,
                ) {
                    Text(
                        text = if (isMuted) "Unmute" else "Mute",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                GlassPillButton(
                    onClick = onDismiss,
                    containerColor = HeroOverlayColors.PillContainer,
                    borderColor = HeroOverlayColors.PillBorder,
                ) {
                    Text(
                        text = "Close",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerOverlayPopupContent(
    popup: PlayerOverlayPopup,
    playbackSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    loopStartMs: Long?,
    loopEndMs: Long?,
    positionMs: Long,
    onMarkA: () -> Unit,
    onMarkB: () -> Unit,
    onClearLoop: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(PlayerDesignTokens.Surface.copy(alpha = 0.95f))
            .border(1.dp, PlayerDesignTokens.Border, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = when (popup) {
                        PlayerOverlayPopup.SPEED -> "Playback Speed"
                        PlayerOverlayPopup.AB_LOOP -> "A-B Loop"
                        else -> ""
                    },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Close",
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onDismiss() }
                )
            }

            when (popup) {
                PlayerOverlayPopup.SPEED -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SPEED_OPTIONS.forEach { s ->
                            val selected = playbackSpeed == s
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated)
                                    .clickable { onSelectSpeed(s) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "${s}x",
                                    color = if (selected) PlayerDesignTokens.OnAmber else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
                PlayerOverlayPopup.AB_LOOP -> {
                    Text(
                        text = "A: ${loopStartMs?.let { formatDuration(it) } ?: "—"}   B: ${loopEndMs?.let { formatDuration(it) } ?: "—"}",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPillButton(
                            onClick = onMarkA,
                            containerColor = HeroOverlayColors.PillContainer,
                            borderColor = HeroOverlayColors.PillBorder,
                        ) {
                            Text("Set A (${formatDuration(positionMs)})", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                        GlassPillButton(
                            onClick = onMarkB,
                            containerColor = HeroOverlayColors.PillContainer,
                            borderColor = HeroOverlayColors.PillBorder,
                        ) {
                            Text("Set B", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                        GlassPillButton(
                            onClick = onClearLoop,
                            containerColor = HeroOverlayColors.PillContainer,
                            borderColor = HeroOverlayColors.PillBorder,
                        ) {
                            Text("Clear", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }
                else -> {}
            }
        }
    }
}

@Composable
private fun MoreMenuPopup(
    onDismiss: () -> Unit,
    onOpenSettings: (PlayerSettingsTab) -> Unit,
    onScreenshot: () -> Unit,
    onExternalPlayer: () -> Unit,
    onStop: () -> Unit,
    onFrameStepBack: () -> Unit,
    onFrameStepForward: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onEnterPip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(PlayerDesignTokens.Surface.copy(alpha = 0.96f))
            .border(1.dp, PlayerDesignTokens.Border, RoundedCornerShape(16.dp))
            .padding(8.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MoreMenuItem(Icons.Filled.Settings, "Video EQ") { onOpenSettings(PlayerSettingsTab.VIDEO_EQ) }
            MoreMenuItem(Icons.Filled.Audiotrack, "Audio") { onOpenSettings(PlayerSettingsTab.AUDIO) }
            MoreMenuItem(Icons.Filled.ClosedCaption, "Subtitles") { onOpenSettings(PlayerSettingsTab.SUBTITLES) }
            MoreMenuItem(Icons.Filled.Dns, "Servers") { onOpenSettings(PlayerSettingsTab.SERVERS) }
            MoreMenuItem(Icons.Filled.CameraAlt, "Screenshot") { onScreenshot() }
            MoreMenuItem(Icons.Filled.OpenInNew, "External Player") { onExternalPlayer() }
            MoreMenuItem(Icons.Filled.Replay10, "Frame -1") { onFrameStepBack() }
            MoreMenuItem(Icons.Filled.Forward10, "Frame +1") { onFrameStepForward() }
            MoreMenuItem(Icons.Filled.Fullscreen, "Toggle Fullscreen") { onToggleFullscreen() }
            MoreMenuItem(Icons.Filled.PictureInPictureAlt, "Picture-in-Picture") { onEnterPip() }
            MoreMenuItem(Icons.Filled.Close, "Stop") { onStop() }
            MoreMenuItem(Icons.Filled.Close, "Close Menu") { onDismiss() }
        }
    }
}

@Composable
private fun MoreMenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, tint = PlayerDesignTokens.Amber, modifier = Modifier.size(18.dp))
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ===== Constants & Helpers =====

private val ASPECT_MODES = listOf("Fill", "16:9", "4:3", "Fit Screen", "21:9")
private val SPEED_OPTIONS = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f)

enum class PlayerOverlayPopup {
    NONE, SPEED, AB_LOOP
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "$hours:${String.format("%02d", minutes)}:${String.format("%02d", seconds)}"
    else "$minutes:${String.format("%02d", seconds)}"
}

fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

fun extractBaseSeriesId(mediaId: String?): String? {
    if (mediaId.isNullOrBlank()) return null
    // tt1234567:1:5 -> tt1234567 ; tmdb:123:1:5 -> tmdb:123
    val parts = mediaId.split(":")
    return when {
        parts.size >= 3 && parts[0].startsWith("tt", ignoreCase = true) -> parts[0]
        parts.size >= 4 -> parts.dropLast(2).joinToString(":")
        else -> mediaId
    }
}

fun computeEpisodeTargetId(mediaId: String?, mediaType: String, episodeLabel: String?): String {
    if (mediaId.isNullOrBlank()) return ""
    val isSeries = mediaType.equals("series", ignoreCase = true) || mediaType.equals("tv", ignoreCase = true)
    if (!isSeries) return mediaId
    // Already has season:episode suffix?
    val parts = mediaId.split(":")
    val hasSeEp = parts.size >= 3 && parts[parts.size - 2].toIntOrNull() != null && parts[parts.size - 1].toIntOrNull() != null
    if (hasSeEp) return mediaId
    val season = parseSeasonFromLabel(episodeLabel) ?: 1
    val episode = parseEpisodeFromLabel(episodeLabel) ?: 1
    val base = extractBaseSeriesId(mediaId) ?: mediaId
    return "$base:$season:$episode"
}

fun parseSeasonFromLabel(label: String?): Int? {
    if (label.isNullOrBlank()) return null
    val m = Regex("""[Ss](\d+)""").find(label) ?: return null
    return m.groupValues[1].toIntOrNull()
}

fun parseEpisodeFromLabel(label: String?): Int? {
    if (label.isNullOrBlank()) return null
    val m = Regex("""[Ee](\d+)""").find(label) ?: return null
    return m.groupValues[1].toIntOrNull()
}

fun parseSeasonFromId(id: String?): Int? {
    if (id.isNullOrBlank()) return null
    val parts = id.split(":")
    if (parts.size >= 3) {
        val s = parts[parts.size - 2].toIntOrNull()
        if (s != null && parts[parts.size - 1].toIntOrNull() != null) return s
    }
    return null
}

fun parseEpisodeFromId(id: String?): Int? {
    if (id.isNullOrBlank()) return null
    val parts = id.split(":")
    if (parts.size >= 3) {
        val e = parts[parts.size - 1].toIntOrNull()
        if (e != null && parts[parts.size - 2].toIntOrNull() != null) return e
    }
    return null
}

fun parseHeadersJson(json: String): Map<String, String> {
    if (json.isBlank()) return emptyMap()
    return runCatching {
        val type = object : TypeToken<Map<String, String>>() {}.type
        Gson().fromJson<Map<String, String>>(json, type) ?: emptyMap()
    }.getOrDefault(emptyMap())
}

fun parseSubtitlesJson(json: String): List<SubtitleTrack> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val type = object : TypeToken<List<SubtitleTrack>>() {}.type
        Gson().fromJson<List<SubtitleTrack>>(json, type) ?: emptyList()
    }.getOrDefault(emptyList())
}

fun saveVodProgressIfEligible(
    isLiveTv: Boolean,
    mediaId: String?,
    mediaType: String,
    title: String,
    posterUrl: String?,
    backdropUrl: String?,
    streamUrl: String,
    rawUrl: String,
    preferMpv: Boolean,
    headersJson: String,
    episodeLabel: String?,
    positionMs: Long,
    durationMs: Long,
) {
    if (isLiveTv) return
    if (mediaId.isNullOrBlank()) return
    if (positionMs <= 0L) return
    if (durationMs > 0L && positionMs >= durationMs - 5_000L) return
    PrefsStore.saveWatchProgress(
        com.sakib.mymoviehouse.data.model.WatchProgress(
            id = mediaId,
            type = mediaType,
            title = title,
            poster = posterUrl,
            backdrop = backdropUrl,
            streamUrl = streamUrl,
            rawUrl = rawUrl,
            preferMpv = preferMpv,
            headersJson = headersJson,
            episodeLabel = episodeLabel,
            positionMs = positionMs,
            durationMs = durationMs,
        )
    )
}

fun saveScreenshotBitmap(context: Context, bmp: Bitmap) {
    runCatching {
        val dir = File(context.getExternalFilesDir(null), "Screenshots")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "shot_${System.currentTimeMillis()}.png")
        file.outputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        // Register in MediaStore gallery
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/MyMovieHouse")
        }
        runCatching {
            context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }
    }
}

fun applyMpvAdjustments(player: MpvPlayerWrapper, eqState: VideoEqState, force: Boolean = false) {
    runCatching {
        player.setVideoEq(
            brightness = eqState.brightnessFloat,
            contrast = eqState.contrastFloat,
            saturation = eqState.saturationFloat,
            gamma = eqState.gammaFloat,
            hueDeg = eqState.hueDegFloat,
            sharpness = eqState.sharpnessFloat,
            force = force,
        )
    }
}
