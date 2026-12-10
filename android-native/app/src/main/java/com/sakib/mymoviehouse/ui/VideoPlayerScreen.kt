package com.sakib.mymoviehouse.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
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
import android.os.Environment
import android.provider.MediaStore
import android.view.PixelCopy
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Rational
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.R
import com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.model.WatchProgress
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
import com.sakib.mymoviehouse.ui.components.CleanEmbedWebView
import com.sakib.mymoviehouse.ui.player.AudioEffectsHelper
import com.sakib.mymoviehouse.ui.player.PlayerSettingsSidePanel
import com.sakib.mymoviehouse.ui.player.PlayerSettingsTab
import com.sakib.mymoviehouse.ui.player.PotAmberSlider
import com.sakib.mymoviehouse.ui.player.PotPinkSlider
import com.sakib.mymoviehouse.ui.player.PotExoAudioProcessor
import com.sakib.mymoviehouse.ui.player.VideoColorEffectApplier
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

const val DUMMY_VIDEO_URL = "https://storage.googleapis.com/exoplayer-test-media-0/play.mp3"

private enum class PlayerOverlayPopup {
    NONE,
    CHANNELS,
}

private val ASPECT_MODES = listOf("Fit", "Fill", "16:9", "4:3", "21:9")
private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/**
 * PotPlayer-style Dual-Engine (LibVLC HW + Media3 ExoPlayer) Landscape Video Player:
 * - UI1: Transparent top/bottom gradients over unobstructed fullscreen video, anchored Volume popup, 44dp bottom chip bar
 * - UI2: 39% width right-side Settings Panel with sticky header/tabs/footer and persisted collapsible accordions
 * - UI3: Unified self-scrolling Resources Box with search, filters, skeleton loading, Retry failed & Auto-pick best
 * - Live GPU TextureView shader/ColorMatrix effects (Presets + Brightness/Contrast/Saturation/Gamma/Hue/Sharpness)
 * - Real Audio DSP: 0-200% Boost, +11dB Bass Boost + Limiter, 8D Rotating Stereo Pan, Big Cinema Hall Reverb + Virtualizer
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(UnstableApi::class)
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
    var resumeAnchorMs by remember(streamUrl) { mutableLongStateOf(resumePositionMs) }
    var initialStartCompleted by remember(currentStreamTargetId, isOfflineLocal) { mutableStateOf(false) }
    var watchdogSwitchesUsed by remember(currentStreamTargetId) { mutableIntStateOf(0) }
    var autoEngineFallbackTriedForUrl by remember(activeStreamUrl) { mutableStateOf(false) }
    var streamAttemptStartMs by remember(activeStreamUrl, reloadNonce) {
        mutableLongStateOf(System.currentTimeMillis())
    }

    var externalSubtitles by remember(subtitlesJson) { mutableStateOf(parseSubtitlesJson(subtitlesJson)) }
    val initialPreferVlc = remember(activeStreamUrl, preferLibVlcInitially, initialStreamObj) {
        initialStreamObj?.preferLibVlc ?: (
            preferLibVlcInitially ||
                activeStreamUrl.contains(".mkv", ignoreCase = true) ||
                activeStreamUrl.contains(".avi", ignoreCase = true) ||
                activeStreamUrl.contains(".ts", ignoreCase = true) ||
                activeStreamUrl.contains("/emby/Videos/", ignoreCase = true)
            )
    }

    var useLibVlc by remember(activeStreamUrl, initialPreferVlc) { mutableStateOf(initialPreferVlc) }
    var isFullscreen by remember(streamUrl) { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(!activeIsEmbed) }
    var playbackError by remember(activeStreamUrl, useLibVlc, activeIsEmbed, reloadNonce) { mutableStateOf<String?>(null) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(resumePositionMs) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var showRemaining by remember { mutableStateOf(false) }

    // Series metadata, seasons & episodes for in-player Episodes drawer + Next Episode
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

    // UI2 Right-side Settings Panel & Anchored Volume Popup state
    var showSettingsPanel by remember { mutableStateOf(false) }
    var settingsTab by remember { mutableStateOf(PlayerSettingsTab.VIDEO_EQ) }
    var volumePopupOpen by remember { mutableStateOf(false) }
    var volumeChipCenterX by remember { mutableFloatStateOf(-1f) }
    var bottomDeckTopPx by remember { mutableFloatStateOf(0f) }
    var overlayOriginX by remember { mutableFloatStateOf(0f) }
    var overlayOriginY by remember { mutableFloatStateOf(0f) }
    var overlayPopup by remember { mutableStateOf(PlayerOverlayPopup.NONE) }

    // Reference-UI extras: controls lock, orientation toggle, screenshot, more-menu, clock/speed pill
    var controlsLocked by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var clockTickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var bufferedPositionMs by remember { mutableLongStateOf(0L) }
    var videoSurfaceView by remember { mutableStateOf<android.view.View?>(null) }

    // PotPlayer OSD & Gesture HUD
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

    // Audio Boost (0–200%) & Sound Modes
    var volumePct by remember { mutableIntStateOf(100) }
    var isMuted by remember { mutableStateOf(false) }
    var audioMode by remember { mutableStateOf(PrefsStore.getAudioMode()) } // normal | bass | 8d | hall

    // Single source of truth for Video EQ state + Compare preview state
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

    // Persisted collapsible accordion state for right Settings Panel (first section open by default)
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
    val toggleAllVpSections: (List<String>) -> Unit = { targetIds ->
        val anyOpen = targetIds.any { vpSectionExpanded[it] == true }
        val nextState = !anyOpen
        targetIds.forEach { id ->
            vpSectionExpanded[id] = nextState
            PrefsStore.setSectionExpanded(id, nextState)
        }
    }

    // Subtitles state
    var selectedExternalSubUrl by remember { mutableStateOf<String?>(null) }
    var customCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var customSubLabel by remember { mutableStateOf<String?>(null) }
    var subtitleEnabled by remember { mutableStateOf(true) }
    var subtitleOffsetSec by remember { mutableFloatStateOf(0f) }
    var subtitleSize by remember { mutableStateOf(PrefsStore.getSubtitleSize()) }

    // Playback Speed, Aspect, A-B Loop, Quality
    var aspectIndex by remember { mutableIntStateOf(1) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var loopStartMs by remember { mutableStateOf<Long?>(null) }
    var loopEndMs by remember { mutableStateOf<Long?>(null) }
    var selectedVideoHeight by remember { mutableIntStateOf(-1) }

    // Surface references for GPU video effects
    var exoPlayerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var vlcLayoutRef by remember { mutableStateOf<VLCVideoLayout?>(null) }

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

    val vlcPlayableUrl = remember(activeStreamUrl, activeHeaders) {
        val referer = activeHeaders["Referer"] ?: activeHeaders["referer"]
        val embyToken = activeHeaders["X-Emby-Token"] ?: activeHeaders["x-emby-token"]
        val ua = activeHeaders["User-Agent"] ?: activeHeaders["user-agent"]
        if (!referer.isNullOrBlank() || (!embyToken.isNullOrBlank() && !activeStreamUrl.contains("api_key=", true))) {
            LocalCloudstreamProxy.buildLocalStreamProxyUrl(
                targetUrl = activeStreamUrl,
                referer = referer,
                userAgent = ua,
                embyToken = embyToken,
            )
        } else {
            activeStreamUrl
        }
    }

    // ─── Engine 1: LibVLC (Hardware MKV/AC3/HEVC/DTS/FTP/Emby + SAF content:// via ParcelFileDescriptor) ───
    val vlcSession = remember(vlcPlayableUrl, useLibVlc, activeIsEmbed, reloadNonce) {
        if (activeIsEmbed || !useLibVlc || activeStreamUrl == DUMMY_VIDEO_URL || activeStreamUrl.isBlank()) null
        else {
            val options = arrayListOf(
                "--aout=opensles",
                "--http-reconnect",
                "--network-caching=2500",
                "--no-drop-late-frames",
                "--no-skip-frames",
            )
            val libVlc = LibVLC(context, options)
            val player = MediaPlayer(libVlc)
            var openedPfd: ParcelFileDescriptor? = null
            val parsedUri = if (vlcPlayableUrl.startsWith("/")) {
                Uri.fromFile(File(vlcPlayableUrl))
            } else {
                Uri.parse(vlcPlayableUrl)
            }
            val media = if (vlcPlayableUrl.startsWith("content://", ignoreCase = true)) {
                openedPfd = runCatching { context.contentResolver.openFileDescriptor(parsedUri, "r") }.getOrNull()
                if (openedPfd != null) {
                    Media(libVlc, openedPfd.fileDescriptor)
                } else {
                    Media(libVlc, parsedUri)
                }
            } else {
                Media(libVlc, parsedUri)
            }.apply {
                setHWDecoderEnabled(true, false)
                addOption(":network-caching=2500")
                (activeHeaders["User-Agent"] ?: activeHeaders["user-agent"])?.let {
                    addOption(":http-user-agent=$it")
                }
                (activeHeaders["Referer"] ?: activeHeaders["referer"])?.let {
                    addOption(":http-referrer=$it")
                }
            }
            player.media = media
            media.release()
            Triple(libVlc, player, openedPfd)
        }
    }
    val vlcHolder = remember(vlcSession) { vlcSession?.let { it.first to it.second } }

    // ─── Engine 2: Media3 ExoPlayer w/ Custom AudioProcessor + TextureView ───
    val exoAudioProcessor = remember { PotExoAudioProcessor() }
    val exoAudioFxHolder = remember { AudioEffectsHelper.ExoAudioFxSessionHolder() }

    val exoPlayer = remember(activeStreamUrl, useLibVlc, activeIsEmbed, activeHeaders, externalSubtitles, reloadNonce) {
        if (activeIsEmbed || useLibVlc || activeStreamUrl == DUMMY_VIDEO_URL || activeStreamUrl.isBlank()) null
        else {
            val ua = activeHeaders["User-Agent"] ?: activeHeaders["user-agent"] ?: "MyMovieHouse-Android/2.0 (ExoPlayer)"
            val cleanHeaders = activeHeaders.toMutableMap().apply {
                activeHeaders["X-Emby-Token"]?.let { tok ->
                    put("X-Emby-Authorization", "MediaBrowser Token=\"$tok\"")
                }
            }
            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(20_000)
                .setReadTimeoutMs(30_000)
                .setUserAgent(ua)
            if (cleanHeaders.isNotEmpty()) {
                httpFactory.setDefaultRequestProperties(cleanHeaders)
            }

            val subConfigs = externalSubtitles.mapIndexedNotNull { idx, sub ->
                if (sub.url.isBlank()) null
                else {
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                        .setMimeType(guessSubtitleMime(sub.url))
                        .setLanguage(sub.lang)
                        .setLabel(formatLanguageName(sub.name))
                        .setSelectionFlags(if (idx == 0) C.SELECTION_FLAG_DEFAULT else 0)
                        .build()
                }
            }

            val mediaUri = if (activeStreamUrl.startsWith("/")) {
                Uri.fromFile(File(activeStreamUrl))
            } else {
                Uri.parse(activeStreamUrl)
            }
            val mediaItem = MediaItem.Builder()
                .setUri(mediaUri)
                .setSubtitleConfigurations(subConfigs)
                .build()

            val renderersFactory = object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    ctx: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink {
                    return DefaultAudioSink.Builder(ctx)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(arrayOf(exoAudioProcessor))
                        .build()
                }
            }

            val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)

            ExoPlayer.Builder(context, renderersFactory)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                .build()
                .apply {
                    setMediaItem(mediaItem)
                    prepare()
                    if (resumeAnchorMs > 0L && !isLiveTv) {
                        seekTo(resumeAnchorMs)
                    }
                    playWhenReady = true
                    repeatMode = Player.REPEAT_MODE_OFF
                }
        }
    }

    var exoAudioSessionId by remember(exoPlayer) { mutableIntStateOf(C.AUDIO_SESSION_ID_UNSET) }

    // Keep Exo AudioProcessor synced immediately on audioMode changes
    LaunchedEffect(audioMode, useLibVlc) {
        exoAudioProcessor.audioMode = AudioEffectsHelper.effectiveMode(audioMode, useLibVlc = false)
    }

    // Apply Exo volume immediately without recreating audio effects session
    LaunchedEffect(exoPlayer, volumePct, isMuted) {
        exoPlayer?.volume = if (isMuted) 0f else (volumePct / 100f).coerceIn(0f, 1f)
    }

    // Attach / re-attach Android AudioEffects cleanly whenever session ID or audioMode changes
    DisposableEffect(exoPlayer, exoAudioSessionId, audioMode, useLibVlc) {
        val exo = exoPlayer
        if (exo == null || useLibVlc) {
            onDispose { exoAudioFxHolder.release() }
        } else {
            val sid = if (exoAudioSessionId != C.AUDIO_SESSION_ID_UNSET && exoAudioSessionId != 0) {
                exoAudioSessionId
            } else {
                exo.audioSessionId
            }
            exo.volume = if (isMuted) 0f else (volumePct / 100f).coerceIn(0f, 1f)
            if (sid != C.AUDIO_SESSION_ID_UNSET && sid != 0) {
                exoAudioFxHolder.attach(
                    sessionId = sid,
                    volumePct = volumePct,
                    isMuted = isMuted,
                    audioMode = audioMode,
                )
            }
            onDispose {
                exoAudioFxHolder.release()
            }
        }
    }

    // Apply LibVLC Volume + Equalizer Audio Mode
    LaunchedEffect(volumePct, isMuted, audioMode, useLibVlc, vlcHolder) {
        if (useLibVlc) {
            vlcHolder?.second?.let { mp ->
                runCatching { mp.setVolume(if (isMuted) 0 else volumePct.coerceIn(0, 200)) }
                AudioEffectsHelper.applyLibVlcAudioMode(
                    mediaPlayer = mp,
                    audioMode = AudioEffectsHelper.effectiveMode(audioMode, useLibVlc = true),
                )
            }
        }
    }

    // Apply Video Color/Shader effects immediately on ANY change, whether playing OR paused, Exo OR LibVLC
    val applyVideoEffectsNow: () -> Unit = {
        val container: ViewGroup? = if (useLibVlc) vlcLayoutRef else exoPlayerViewRef
        VideoColorEffectApplier.applyToContainer(container, displayedEqState)
    }
    SideEffect {
        applyVideoEffectsNow()
    }
    LaunchedEffect(displayedEqState, useLibVlc, vlcLayoutRef, exoPlayerViewRef, isPlaying, playbackError, activeStreamUrl) {
        applyVideoEffectsNow()
    }

    // Sync SPU Subtitle Delay, Aspect Ratio & Speed to active engine
    LaunchedEffect(subtitleOffsetSec, useLibVlc, vlcHolder) {
        if (useLibVlc) {
            vlcHolder?.second?.let { mp ->
                runCatching { mp.setSpuDelay((subtitleOffsetSec * 1_000_000f).toLong()) }
            }
        }
    }

    LaunchedEffect(aspectIndex, useLibVlc, vlcHolder) {
        if (useLibVlc) {
            vlcHolder?.second?.let { mp ->
                val mode = ASPECT_MODES[aspectIndex]
                if (mode == "21:9") {
                    mp.setAspectRatio("235:100")
                    mp.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT)
                } else {
                    mp.setAspectRatio(null)
                    mp.setVideoScale(
                        when (mode) {
                            "Fill" -> MediaPlayer.ScaleType.SURFACE_FILL
                            "16:9" -> MediaPlayer.ScaleType.SURFACE_16_9
                            "4:3" -> MediaPlayer.ScaleType.SURFACE_4_3
                            else -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
                        }
                    )
                }
            }
        }
    }

    LaunchedEffect(playbackSpeed, useLibVlc, vlcHolder, exoPlayer) {
        if (useLibVlc) {
            vlcHolder?.second?.setRate(playbackSpeed)
        } else {
            exoPlayer?.setPlaybackSpeed(playbackSpeed)
        }
    }

    // Auto-dismiss OSD & Gesture HUD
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

    // ─── Engine Action Helpers ───
    val captureCurrentPositionMs: () -> Long = {
        val rawPos = if (useLibVlc) {
            vlcHolder?.second?.time?.takeIf { it > 0 } ?: positionMs
        } else {
            exoPlayer?.currentPosition?.takeIf { it > 0 } ?: positionMs
        }
        rawPos.coerceAtLeast(0L)
    }

    val switchEngineKeepingPosition: (Boolean) -> Unit = { targetLibVlc ->
        if (!isLiveTv) {
            resumeAnchorMs = captureCurrentPositionMs()
        }
        playbackError = null
        isBuffering = true
        useLibVlc = targetLibVlc
        showOsd(if (targetLibVlc) "Engine: LibVLC HW" else "Engine: ExoPlayer")
    }

    val seekToMs: (Long) -> Unit = { target ->
        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val safeTarget = target.coerceIn(0L, maxDur)
        if (useLibVlc) {
            vlcHolder?.second?.setTime(safeTarget)
        } else {
            exoPlayer?.seekTo(safeTarget)
        }
        positionMs = safeTarget
        applyVideoEffectsNow()
    }

    val togglePlayPause: () -> Unit = {
        if (useLibVlc) {
            vlcHolder?.second?.let { mp ->
                if (mp.isPlaying) {
                    mp.pause()
                    isPlaying = false
                } else {
                    mp.play()
                    isPlaying = true
                }
            }
        } else {
            exoPlayer?.let { exo ->
                if (exo.isPlaying) exo.pause() else exo.play()
            }
        }
    }

    val stopPlayback: () -> Unit = {
        if (useLibVlc) {
            vlcHolder?.second?.let { mp ->
                mp.pause()
                mp.setTime(0L)
            }
        } else {
            exoPlayer?.let { exo ->
                exo.pause()
                exo.seekTo(0L)
            }
        }
        isPlaying = false
        positionMs = 0L
        showOsd("Stopped")
    }

    val stepFrame: (Int) -> Unit = { dir ->
        val stepMs = 42L * dir
        if (useLibVlc) {
            vlcHolder?.second?.let { mp ->
                if (mp.isPlaying) mp.pause()
                isPlaying = false
            }
        } else {
            exoPlayer?.let { exo ->
                if (exo.isPlaying) exo.pause()
            }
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
        if (!target.isEmbed) {
            useLibVlc = target.preferLibVlc
        }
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

    // 8s first-frame startup watchdog (never cancels user manual picks, live TV, embeds, or offline files; max 3 switches)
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

    // Pre-open inspection for offline local files (verify container & duration before attempting playback)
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

    // Open Servers drawer ONLY on entry when no playable stream was provided yet
    LaunchedEffect(mediaId, isLiveTv) {
        if (!isLiveTv && activeStreamUrl == DUMMY_VIDEO_URL && !activeIsEmbed) {
            settingsTab = PlayerSettingsTab.SERVERS
            showSettingsPanel = true
        }
    }

    // Load Series Metadata & Seasons for in-player Episodes drawer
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

    // Load Episodes for selected season in player drawer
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
                preferLibVlc = useLibVlc,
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

    // Parallel live resources scan when entering player without streams, on Refresh, or on Episode Switch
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

    // Prefetch next episode stream list in background while current episode plays smoothly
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
                context.startActivity(Intent.createChooser(intent, "Open in VLC / MX / External Player"))
            }.isSuccess
            showOsd(if (launched) "Opening External Player..." else "No external player found")
        }
    }

    // Screenshot: capture current video frame (PixelCopy on surface view, fallback draw-to-bitmap)
    val captureScreenshot: () -> Unit = {
        val view = videoSurfaceView
        if (view == null || view.width <= 0 || view.height <= 0) {
            showOsd("Screenshot unavailable")
        } else {
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val fallbackDraw: () -> Unit = {
                runCatching {
                    val canvas = android.graphics.Canvas(bmp)
                    view.draw(canvas)
                    saveScreenshotBitmap(context, bmp)
                    showOsd("Screenshot saved")
                }.onFailure { showOsd("Screenshot failed") }
            }
            val done = runCatching {
                PixelCopy.request(
                    view,
                    android.graphics.Rect(0, 0, view.width, view.height),
                    bmp,
                    { result ->
                        if (result == PixelCopy.SUCCESS) {
                            saveScreenshotBitmap(context, bmp)
                            showOsd("Screenshot saved")
                        } else {
                            fallbackDraw()
                        }
                    },
                    android.os.Handler(android.os.Looper.getMainLooper()),
                )
            }.isSuccess
            if (!done) fallbackDraw()
        }
    }

    // Preset / EQ Helpers (Single Source of Truth -> VideoEqState + PrefsStore)
    val persistEq: (VideoEqState) -> Unit = { st ->
        eqState = st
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

    val handleEngineFailure: (String, Boolean) -> Unit = { rawErr, failedWithLibVlc ->
        val failingUrl = activeStreamUrl
        val targetTag = if (isOfflineLocal) "offline" else AppLogger.maskUrl(failingUrl)
        val engineName = if (failedWithLibVlc) "libvlc" else "exo"
        if (!activeIsEmbed &&
            !isLiveTv &&
            !autoEngineFallbackTriedForUrl &&
            failingUrl != DUMMY_VIDEO_URL &&
            failingUrl.isNotBlank()
        ) {
            autoEngineFallbackTriedForUrl = true
            AppLogger.player("engine_failed engine=$engineName target=$targetTag reason=$rawErr action=auto_fallback")
            coroutineScope.launch(Dispatchers.Main.immediate) {
                if (!isLiveTv) {
                    resumeAnchorMs = captureCurrentPositionMs()
                }
                playbackError = null
                isBuffering = true
                useLibVlc = !failedWithLibVlc
                showOsd(if (!failedWithLibVlc) "Retrying with LibVLC HW..." else "Retrying with ExoPlayer...")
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
                AppLogger.playerError("playback_failed engine=$engineName target=$targetTag diagnostic=$diagnostic")
                withContext(Dispatchers.Main.immediate) {
                    isBuffering = false
                    isPlaying = false
                    playbackError = diagnostic
                }
            }
        }
    }

    // LibVLC lifecycle & events
    DisposableEffect(vlcSession) {
        val session = vlcSession
        if (session != null) {
            val (libVlc, mp, openedPfd) = session
            var seekedInitial = false
            mp.setEventListener { event ->
                when (event.type) {
                    MediaPlayer.Event.Opening -> {
                        isBuffering = true
                        playbackError = null
                    }
                    MediaPlayer.Event.Buffering -> {
                        isBuffering = event.buffering < 99f
                    }
                    MediaPlayer.Event.Playing -> {
                        isBuffering = false
                        isPlaying = true
                        playbackError = null
                        recordFirstStartIfNeeded("libvlc")
                        val len = mp.length
                        if (len > 0) durationMs = len
                        runCatching { mp.setVolume(if (isMuted) 0 else volumePct.coerceIn(0, 200)) }
                        AudioEffectsHelper.applyLibVlcAudioMode(
                            mp,
                            AudioEffectsHelper.effectiveMode(audioMode, useLibVlc = true),
                        )
                        if (!seekedInitial && resumeAnchorMs > 0L && !isLiveTv) {
                            seekedInitial = true
                            mp.setTime(resumeAnchorMs)
                        }
                        applyVideoEffectsNow()
                    }
                    MediaPlayer.Event.Vout -> {
                        applyVideoEffectsNow()
                    }
                    MediaPlayer.Event.Paused -> {
                        isPlaying = false
                        applyVideoEffectsNow()
                    }
                    MediaPlayer.Event.TimeChanged -> {
                        if (!isScrubbing) {
                            positionMs = event.timeChanged.coerceAtLeast(0L)
                        }
                    }
                    MediaPlayer.Event.LengthChanged -> {
                        if (event.lengthChanged > 0L) durationMs = event.lengthChanged
                    }
                    MediaPlayer.Event.EndReached -> {
                        isPlaying = false
                        isBuffering = false
                    }
                    MediaPlayer.Event.EncounteredError -> {
                        isBuffering = false
                        isPlaying = false
                        handleEngineFailure("LibVLC could not open this media ($activeServerLabel).", true)
                    }
                }
            }
            mp.play()

            onDispose {
                val curPos = mp.time.coerceAtLeast(positionMs)
                val curDur = mp.length.coerceAtLeast(durationMs)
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
                mp.setEventListener(null)
                runCatching { mp.stop() }
                runCatching { mp.detachViews() }
                runCatching { mp.release() }
                runCatching { libVlc.release() }
                runCatching { openedPfd?.close() }
            }
        } else {
            onDispose { }
        }
    }

    // ExoPlayer lifecycle & events (tracks live AudioSessionId + re-applies effects cleanly)
    DisposableEffect(exoPlayer) {
        val exo = exoPlayer
        if (exo != null) {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    applyVideoEffectsNow()
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    exoAudioSessionId = audioSessionId
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        playbackError = null
                        durationMs = exo.duration.coerceAtLeast(0L)
                        exoAudioSessionId = exo.audioSessionId
                        recordFirstStartIfNeeded("exo")
                        applyVideoEffectsNow()
                    }
                }

                override fun onRenderedFirstFrame() {
                    recordFirstStartIfNeeded("exo")
                    applyVideoEffectsNow()
                }

                override fun onPlayerError(error: PlaybackException) {
                    isBuffering = false
                    val rawMsg = error.localizedMessage ?: "ExoPlayer codec/network error"
                    handleEngineFailure(rawMsg, false)
                }
            }
            exo.addListener(listener)
            onDispose {
                val curPos = exo.currentPosition.coerceAtLeast(0L)
                val curDur = exo.duration.coerceAtLeast(0L)
                saveVodProgressIfEligible(
                    isLiveTv = isLiveTv,
                    mediaId = baseSeriesId ?: mediaId,
                    mediaType = mediaType,
                    title = currentTitle,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    streamUrl = activeStreamUrl,
                    rawUrl = activeRawUrl,
                    preferLibVlc = false,
                    headersJson = if (activeHeaders.isEmpty()) "" else Gson().toJson(activeHeaders),
                    episodeLabel = currentEpisodeLabel,
                    positionMs = curPos,
                    durationMs = curDur,
                )
                exo.removeListener(listener)
                exo.release()
            }
        } else {
            onDispose { }
        }
    }

    // Periodic VOD progress poll, A-B loop guard, & auto-save
    LaunchedEffect(useLibVlc, vlcHolder, exoPlayer, isScrubbing, loopStartMs, loopEndMs) {
        var tick = 0
        while (true) {
            if (!isScrubbing) {
                val currentPos = if (useLibVlc) {
                    vlcHolder?.second?.let { mp ->
                        val t = mp.time
                        if (t >= 0) positionMs = t
                        val d = mp.length
                        if (d > 0) durationMs = d
                        t
                    } ?: positionMs
                } else {
                    exoPlayer?.let { exo ->
                        val p = exo.currentPosition.coerceAtLeast(0L)
                        positionMs = p
                        val d = exo.duration
                        if (d > 0) durationMs = d
                        p
                    } ?: positionMs
                }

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
                    preferLibVlc = useLibVlc,
                    headersJson = if (activeHeaders.isEmpty()) "" else Gson().toJson(activeHeaders),
                    episodeLabel = currentEpisodeLabel,
                    positionMs = positionMs,
                    durationMs = durationMs,
                )
            }
            delay(300)
        }
    }

    // Clock pill ticker (wall-clock time shown in bottom info pill)
    LaunchedEffect(Unit) {
        while (true) {
            clockTickMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    // Buffered position poll for pink seekbar buffered track
    LaunchedEffect(useLibVlc, vlcHolder, exoPlayer) {
        while (true) {
            bufferedPositionMs = if (useLibVlc) {
                vlcHolder?.second?.buffering?.let { pct ->
                    val len = vlcHolder.second.length
                    if (len > 0L && pct > 0) (len * pct / 100L) else positionMs
                } ?: positionMs
            } else {
                exoPlayer?.bufferedPosition?.takeIf { it > 0L } ?: positionMs
            }
            delay(1_000L)
        }
    }

    // Auto-hide controls after 3.6s — NEVER auto-hides while panel, popup, or compare is active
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

    // Fullscreen immersive system bars + short edges cutout + brightness reset
    LaunchedEffect(isFullscreen) {
        applyFullscreenWindowState(isFullscreen)
    }

    // Re-hide transient system bars whenever overlays settle or activity resumes while in fullscreen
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

    // System PiP BroadcastReceiver for Live TV Prev / Next channel actions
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

        // ─── Unified Video Surface: Web Embed, LibVLC, or Media3 ExoPlayer with Touch Gestures ───
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLiveTv, activeIsEmbed, durationMs, useLibVlc, vlcHolder, exoPlayer, volumePopupOpen, showSettingsPanel) {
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
                .pointerInput(isLiveTv, activeIsEmbed, durationMs, positionMs, useLibVlc, vlcHolder, exoPlayer) {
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
            } else if (useLibVlc && vlcHolder != null) {
                val mp = vlcHolder.second
                AndroidView(
                    factory = { ctx ->
                        VLCVideoLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            // useTextureView = true enables GPU RenderEffect/ColorMatrix filtering
                            mp.attachViews(this, null, true, true)
                            vlcLayoutRef = this
                            videoSurfaceView = this
                            VideoColorEffectApplier.applyToContainer(this, displayedEqState)
                        }
                    },
                    update = { layout ->
                        vlcLayoutRef = layout
                        VideoColorEffectApplier.applyToContainer(layout, displayedEqState)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (exoPlayer != null) {
                val resizeMode = when (ASPECT_MODES[aspectIndex]) {
                    "Fill" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    "16:9", "21:9" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    "4:3" -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                AndroidView(
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(R.layout.pot_exo_player_view, null) as PlayerView).apply {
                            player = exoPlayer
                            useController = false
                            this.resizeMode = resizeMode
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            exoPlayerViewRef = this
                            videoSurfaceView = this
                            VideoColorEffectApplier.applyToContainer(this, displayedEqState)
                        }
                    },
                    update = { view ->
                        view.player = exoPlayer
                        view.resizeMode = resizeMode
                        exoPlayerViewRef = view
                        videoSurfaceView = view
                        VideoColorEffectApplier.applyToContainer(view, displayedEqState)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // ─── Live PotPlayer Subtitle Overlay (SRT / WebVTT / MovieBox Online) ───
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

        // ─── PotPlayer Top-Left OSD Pill ───
        AnimatedVisibility(
            visible = osdMessage != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 74.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                    .background(PlayerDesignTokens.Surface.copy(alpha = 0.92f))
                    .border(1.dp, PlayerDesignTokens.Amber.copy(alpha = 0.6f), RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(PlayerDesignTokens.Amber))
                Text(
                    text = osdMessage.orEmpty(),
                    color = PlayerDesignTokens.Amber,
                    fontSize = PlayerDesignTokens.CaptionFontSize,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // ─── Double-Tap ±10s Pulse Pill ───
        AnimatedVisibility(
            visible = seekPulseText != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                    .background(PlayerDesignTokens.Surface.copy(alpha = 0.90f))
                    .border(1.dp, PlayerDesignTokens.Amber, RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            ) {
                Text(seekPulseText.orEmpty(), color = PlayerDesignTokens.Amber, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }

        // ─── Vertical Swipe Brightness / Volume HUD ───
        AnimatedVisibility(
            visible = gestureHudText != null && !isInPip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (gestureHudIsVolume) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                    .background(PlayerDesignTokens.Surface.copy(alpha = 0.90f))
                    .border(1.dp, PlayerDesignTokens.Border, RoundedCornerShape(PlayerDesignTokens.RadiusCard))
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
                        .background(Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(gestureHudRatio.coerceIn(0f, 1f))
                            .clip(RoundedCornerShape(4.dp))
                            .background(PlayerDesignTokens.Amber)
                    )
                }
                Text(
                    text = gestureHudText.orEmpty(),
                    color = PlayerDesignTokens.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // ─── Buffering Indicator (no intrusive centered Resource popup) ───
        if (!activeIsEmbed && isBuffering && playbackError == null && !isInPip && !showSettingsPanel) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = PlayerDesignTokens.Surface.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                ) {
                    CircularProgressIndicator(
                        color = PlayerDesignTokens.Amber,
                        modifier = Modifier.padding(14.dp).size(32.dp),
                        strokeWidth = 3.dp,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                        .background(PlayerDesignTokens.Surface.copy(alpha = 0.85f))
                        .border(1.dp, PlayerDesignTokens.Amber.copy(alpha = 0.45f), RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = when {
                            activeStreamUrl == DUMMY_VIDEO_URL && isScanningResources -> "Finding streams..."
                            activeStreamUrl == DUMMY_VIDEO_URL -> "No stream loaded — open Servers"
                            else -> "Buffering $activeServerLabel..."
                        },
                        color = PlayerDesignTokens.Amber,
                        fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        // ─── Stream Error Recovery Card ───
        if (playbackError != null && !isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp),
                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                    color = PlayerDesignTokens.Surface,
                    border = BorderStroke(1.dp, PlayerDesignTokens.Danger.copy(alpha = 0.6f)),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Stream Playback Error",
                                color = PlayerDesignTokens.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                            )
                            Surface(
                                onClick = { playbackError = null },
                                shape = CircleShape,
                                color = PlayerDesignTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Close, "Dismiss", tint = PlayerDesignTokens.TextPrimary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        Text(playbackError.orEmpty(), color = PlayerDesignTokens.Danger, fontSize = PlayerDesignTokens.CaptionFontSize)

                        val nextUnfailed = sortedStreams.firstOrNull {
                            it.playableUrl != activeStreamUrl && !failedUrls.contains(it.playableUrl)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (nextUnfailed != null) {
                                ErrorActionChip(
                                    icon = Icons.Filled.SkipNext,
                                    label = "Try Next Server",
                                    accent = true,
                                    onClick = { switchToStream(nextUnfailed) },
                                )
                            }
                            if (sortedStreams.size > 1) {
                                ErrorActionChip(
                                    icon = Icons.Filled.Dns,
                                    label = "Servers (${sortedStreams.size})",
                                    onClick = { openSettingsAt(PlayerSettingsTab.SERVERS) },
                                )
                            }
                            ErrorActionChip(
                                icon = Icons.Filled.SwapHoriz,
                                label = if (useLibVlc) "Try ExoPlayer" else "Switch to LibVLC HW",
                                onClick = { switchEngineKeepingPosition(!useLibVlc) },
                            )
                            ErrorActionChip(
                                icon = Icons.Filled.OpenInNew,
                                label = "External Player",
                                onClick = launchExternalPlayer,
                            )
                            ErrorActionChip(
                                icon = Icons.Filled.Refresh,
                                label = "Retry",
                                onClick = {
                                    playbackError = null
                                    isBuffering = true
                                    reloadNonce++
                                },
                            )
                            ErrorActionChip(
                                icon = Icons.AutoMirrored.Filled.ArrowBack,
                                label = "Back",
                                onClick = onBack,
                            )
                        }
                    }
                }
            }
        }

        // ─── UI1: PotPlayer Overlay (Top Gradient, Unobstructed Center Transport, Bottom Gradient + 44dp Chips) ───
        AnimatedVisibility(
            visible = controlsVisible && playbackError == null && !isInPip && !showSettingsPanel && !activeIsEmbed && !controlsLocked,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coords ->
                        val bounds = coords.boundsInRoot()
                        overlayOriginX = bounds.left
                        overlayOriginY = bounds.top
                    }
            ) {
                // Top transparent gradient scrim (Black 78% -> 0%)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(124.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(PlayerDesignTokens.TopGradientStart, Color.Transparent)
                            )
                        )
                )

                // Bottom transparent gradient scrim (0% -> Black 86%)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(176.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, PlayerDesignTokens.BottomGradientEnd)
                            )
                        )
                )

                // ─── Top Bar (reference UI: back round + title pill + round action buttons) ───
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Back (48dp round translucent)
                    OverlayRoundIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        size = 48.dp,
                        onClick = onBack,
                    )

                    // Title pill: filename/title • episode counter (1/6 style)
                    val epCounter = remember(seriesEpisodes.size, currentEpisodeLabel, currentStreamTargetId) {
                        if (seriesEpisodes.isNotEmpty()) {
                            val curEp = parseEpisodeFromId(currentStreamTargetId)
                                ?: parseEpisodeFromLabel(currentEpisodeLabel)
                            val idx = seriesEpisodes.indexOfFirst { it.episodeNumber == curEp }
                            if (idx >= 0) "${idx + 1}/${seriesEpisodes.size}" else null
                        } else null
                    }
                    val engineTag = when {
                        isLiveTv && useLibVlc -> "LIVE • VLC"
                        isLiveTv -> "LIVE TV"
                        useLibVlc -> "LibVLC HW"
                        activeStreamUrl.contains(".m3u8", true) -> "HLS • Exo"
                        else -> "ExoPlayer"
                    }
                    val pillText = buildString {
                        append(currentTitle)
                        if (!epCounter.isNullOrBlank()) append(" • $epCounter")
                        if (activeQualityBadge.isNotBlank()) append(" • $activeQualityBadge")
                        append(" • $engineTag")
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(PlayerDesignTokens.TranslucentRound)
                            .border(1.dp, PlayerDesignTokens.Border.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = pillText,
                            color = PlayerDesignTokens.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Cast / External (round)
                    OverlayRoundIconButton(
                        icon = Icons.Filled.OpenInNew,
                        contentDescription = "External Player",
                        size = 48.dp,
                        tint = PlayerDesignTokens.TextPrimary,
                        onClick = launchExternalPlayer,
                    )

                    // Engine toggle pill (HW+ style)
                    Surface(
                        onClick = { switchEngineKeepingPosition(!useLibVlc) },
                        shape = RoundedCornerShape(24.dp),
                        color = PlayerDesignTokens.TranslucentRound,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Border.copy(alpha = 0.7f)),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                            Text(
                                text = if (useLibVlc) "HW+" else "Exo",
                                color = PlayerDesignTokens.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // HDR / EQ toggle (round) — opens Video EQ
                    val eqActiveTop = !eqState.isNeutral || eqState.presetId != "normal"
                    OverlayRoundIconButton(
                        icon = Icons.Filled.ColorLens,
                        contentDescription = "Video EQ / HDR",
                        size = 48.dp,
                        tint = if (eqActiveTop) PlayerDesignTokens.Amber else PlayerDesignTokens.TextPrimary,
                        containerColor = if (eqActiveTop) PlayerDesignTokens.AmberTint else PlayerDesignTokens.TranslucentRound,
                        borderColor = if (eqActiveTop) PlayerDesignTokens.Amber.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                        onClick = { openSettingsAt(PlayerSettingsTab.VIDEO_EQ) },
                    )

                    // Audio (round)
                    val effAudioTop = AudioEffectsHelper.effectiveMode(audioMode, useLibVlc)
                    OverlayRoundIconButton(
                        icon = Icons.Filled.Audiotrack,
                        contentDescription = "Audio",
                        size = 48.dp,
                        tint = if (effAudioTop != "normal") PlayerDesignTokens.Amber else PlayerDesignTokens.TextPrimary,
                        containerColor = if (effAudioTop != "normal") PlayerDesignTokens.AmberTint else PlayerDesignTokens.TranslucentRound,
                        borderColor = if (effAudioTop != "normal") PlayerDesignTokens.Amber.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                        onClick = { openSettingsAt(PlayerSettingsTab.AUDIO) },
                    )

                    // Subtitles (round)
                    val subActiveTop = subtitleEnabled && (externalSubtitles.isNotEmpty() || customCues.isNotEmpty())
                    OverlayRoundIconButton(
                        icon = Icons.Filled.Subtitles,
                        contentDescription = "Subtitles",
                        size = 48.dp,
                        tint = if (subActiveTop) PlayerDesignTokens.Amber else PlayerDesignTokens.TextPrimary,
                        containerColor = if (subActiveTop) PlayerDesignTokens.AmberTint else PlayerDesignTokens.TranslucentRound,
                        borderColor = if (subActiveTop) PlayerDesignTokens.Amber.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                        onClick = { openSettingsAt(PlayerSettingsTab.SUBTITLES) },
                    )

                    // More (round) — PiP, Servers, Episodes, Settings, Screenshot
                    Box {
                        OverlayRoundIconButton(
                            icon = Icons.Filled.MoreVert,
                            contentDescription = "More",
                            size = 48.dp,
                            tint = PlayerDesignTokens.TextPrimary,
                            onClick = { showMoreMenu = !showMoreMenu },
                        )
                        AnimatedVisibility(
                            visible = showMoreMenu,
                            enter = fadeIn(tween(150)),
                            exit = fadeOut(tween(150)),
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 56.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                                color = PlayerDesignTokens.Surface.copy(alpha = 0.96f),
                                border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                                shadowElevation = 8.dp,
                                modifier = Modifier.width(220.dp),
                            ) {
                                Column(modifier = Modifier.padding(6.dp)) {
                                    MoreMenuRow(Icons.Filled.PictureInPictureAlt, "Picture in Picture") {
                                        showMoreMenu = false
                                        controlsVisible = false
                                        runCatching {
                                            val builder = PictureInPictureParams.Builder()
                                                .setAspectRatio(Rational(16, 9))
                                            if (isLiveTv && liveChannels.size > 1) {
                                                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                                                val actions = mutableListOf<RemoteAction>()
                                                if (onPrevChannel != null) {
                                                    val pi = PendingIntent.getBroadcast(
                                                        context,
                                                        101,
                                                        Intent("com.sakib.mymoviehouse.PIP_PREV_CH").setPackage(context.packageName),
                                                        flags,
                                                    )
                                                    actions.add(
                                                        RemoteAction(
                                                            AndroidIcon.createWithResource(context, android.R.drawable.ic_media_previous),
                                                            "Prev Channel",
                                                            "Previous Live Channel",
                                                            pi,
                                                        )
                                                    )
                                                }
                                                if (onNextChannel != null) {
                                                    val pi = PendingIntent.getBroadcast(
                                                        context,
                                                        102,
                                                        Intent("com.sakib.mymoviehouse.PIP_NEXT_CH").setPackage(context.packageName),
                                                        flags,
                                                    )
                                                    actions.add(
                                                        RemoteAction(
                                                            AndroidIcon.createWithResource(context, android.R.drawable.ic_media_next),
                                                            "Next Channel",
                                                            "Next Live Channel",
                                                            pi,
                                                        )
                                                    )
                                                }
                                                if (actions.isNotEmpty()) builder.setActions(actions)
                                            }
                                            activity?.enterPictureInPictureMode(builder.build())
                                        }
                                    }
                                    if (!isLiveTv && sortedStreams.isNotEmpty()) {
                                        MoreMenuRow(Icons.Filled.Dns, "Servers (${sortedStreams.size})") {
                                            showMoreMenu = false
                                            openSettingsAt(PlayerSettingsTab.SERVERS)
                                        }
                                    }
                                    if (isSeries) {
                                        MoreMenuRow(Icons.Filled.LiveTv, "Episodes") {
                                            showMoreMenu = false
                                            openSettingsAt(PlayerSettingsTab.EPISODES)
                                        }
                                        if (nextEpisode != null) {
                                            MoreMenuRow(Icons.Filled.SkipNext, "Next Episode") {
                                                showMoreMenu = false
                                                switchToEpisode(nextEpisode)
                                            }
                                        }
                                    }
                                    if (isLiveTv && liveChannels.isNotEmpty() && onSelectLiveChannel != null) {
                                        MoreMenuRow(Icons.Filled.LiveTv, "Channels (${liveChannels.size})") {
                                            showMoreMenu = false
                                            overlayPopup = PlayerOverlayPopup.CHANNELS
                                        }
                                    }
                                    MoreMenuRow(Icons.Filled.CameraAlt, "Screenshot") {
                                        showMoreMenu = false
                                        captureScreenshot()
                                    }
                                    MoreMenuRow(Icons.Filled.Settings, "Settings") {
                                        showMoreMenu = false
                                        openSettingsAt(settingsTab)
                                    }
                                }
                            }
                        }
                    }
                }

                // ─── Center Transport (reference UI: 3 translucent circles — prev / play-pause / next) ───
                BoxWithConstraints(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val compactTransport = maxWidth < 460.dp
                    val sideBtnSize = if (compactTransport) 56.dp else 72.dp
                    val playBtnSize = if (compactTransport) 72.dp else 92.dp
                    val gapSize = if (compactTransport) 14.dp else 22.dp

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(gapSize),
                    ) {
                        // Left: prev chapter / prev channel / -10s (long-press: frame step back)
                        Box(
                            modifier = Modifier
                                .size(sideBtnSize)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.38f))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .pointerInput(isLiveTv, positionMs) {
                                    detectTapGestures(
                                        onTap = {
                                            when {
                                                isLiveTv && onPrevChannel != null -> onPrevChannel()
                                                isSeries -> {
                                                    val prevEp = seriesEpisodes.firstOrNull { ep ->
                                                        val curEp = parseEpisodeFromId(currentStreamTargetId)
                                                            ?: parseEpisodeFromLabel(currentEpisodeLabel)
                                                        ep.episodeNumber == (curEp ?: 0) - 1 && ep.seasonNumber == selectedPlayerSeason
                                                    }
                                                    if (prevEp != null) switchToEpisode(prevEp)
                                                    else {
                                                        seekToMs(positionMs - 10_000L)
                                                        showOsd("Seek -10s")
                                                    }
                                                }
                                                else -> {
                                                    seekToMs(positionMs - 10_000L)
                                                    showOsd("Seek -10s")
                                                }
                                            }
                                        },
                                        onLongPress = { if (!isLiveTv) stepFrame(-1) },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SkipPrevious,
                                contentDescription = "Previous",
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(if (compactTransport) 26.dp else 32.dp),
                            )
                        }

                        // Center: play / pause (translucent dark circle, white icon)
                        Box(
                            modifier = Modifier
                                .size(playBtnSize)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                .clickable(onClick = togglePlayPause),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(if (compactTransport) 36.dp else 46.dp),
                            )
                        }

                        // Right: next chapter / next channel / +10s (long-press: frame step forward)
                        Box(
                            modifier = Modifier
                                .size(sideBtnSize)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.38f))
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .pointerInput(isLiveTv, positionMs, durationMs) {
                                    detectTapGestures(
                                        onTap = {
                                            when {
                                                isLiveTv && onNextChannel != null -> onNextChannel()
                                                isSeries && nextEpisode != null -> switchToEpisode(nextEpisode)
                                                else -> {
                                                    val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                                    seekToMs((positionMs + 10_000L).coerceAtMost(maxDur))
                                                    showOsd("Seek +10s")
                                                }
                                            }
                                        },
                                        onLongPress = { if (!isLiveTv) stepFrame(1) },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SkipNext,
                                contentDescription = "Next",
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(if (compactTransport) 26.dp else 32.dp),
                            )
                        }
                    }
                }

                // ─── Bottom Controls (reference UI: chapter pills + icon row + pink seekbar) ───
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .onGloballyPositioned { coords ->
                            bottomDeckTopPx = coords.boundsInRoot().top
                        },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val currentShown = if (isScrubbing) scrubPositionMs else positionMs
                    val tabularStyle = TextStyle(fontFeatureSettings = "tnum")

                    // Chapter pills row: Prev Chapter | Console | ... | Crop | Next Chapter
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isSeries) {
                                val prevEpPill = seriesEpisodes.firstOrNull { ep ->
                                    val curEp = parseEpisodeFromId(currentStreamTargetId)
                                        ?: parseEpisodeFromLabel(currentEpisodeLabel)
                                    ep.episodeNumber == (curEp ?: 0) - 1 && ep.seasonNumber == selectedPlayerSeason
                                }
                                ChapterPill(
                                    label = "Prev Chapter",
                                    enabled = prevEpPill != null,
                                    onClick = { prevEpPill?.let(switchToEpisode) },
                                )
                            }
                            ChapterPill(
                                label = "Console",
                                enabled = true,
                                onClick = { openSettingsAt(PlayerSettingsTab.VIDEO_EQ) },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChapterPill(
                                label = "Crop",
                                enabled = true,
                                onClick = {
                                    aspectIndex = (aspectIndex + 1) % ASPECT_MODES.size
                                    showOsd("Fit: ${ASPECT_MODES[aspectIndex]}")
                                },
                            )
                            if (isSeries && nextEpisode != null) {
                                ChapterPill(
                                    label = "Next Chapter",
                                    enabled = true,
                                    onClick = { switchToEpisode(nextEpisode) },
                                )
                            }
                        }
                    }

                    // Icon row: lock | rotate | speed | A-B | clock pill | part pill | ... | screenshot | fullscreen
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Lock controls
                        OverlayRoundIconButton(
                            icon = if (controlsLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                            contentDescription = if (controlsLocked) "Unlock controls" else "Lock controls",
                            size = 48.dp,
                            tint = if (controlsLocked) PlayerDesignTokens.Pink else PlayerDesignTokens.TextPrimary,
                            containerColor = if (controlsLocked) PlayerDesignTokens.PinkTint else PlayerDesignTokens.TranslucentRound,
                            borderColor = if (controlsLocked) PlayerDesignTokens.Pink.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                            onClick = {
                                controlsLocked = !controlsLocked
                                showOsd(if (controlsLocked) "Controls locked" else "Controls unlocked")
                            },
                        )

                        // Rotate orientation
                        OverlayRoundIconButton(
                            icon = Icons.Filled.ScreenRotation,
                            contentDescription = "Rotate",
                            size = 48.dp,
                            onClick = {
                                activity?.let { act ->
                                    act.requestedOrientation = if (act.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                    } else {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    }
                                }
                            },
                        )

                        // Speed cycle
                        OverlayRoundIconButton(
                            icon = Icons.Filled.Speed,
                            contentDescription = "Speed ${playbackSpeed}x",
                            size = 48.dp,
                            tint = if (playbackSpeed != 1.0f) PlayerDesignTokens.Pink else PlayerDesignTokens.TextPrimary,
                            containerColor = if (playbackSpeed != 1.0f) PlayerDesignTokens.PinkTint else PlayerDesignTokens.TranslucentRound,
                            borderColor = if (playbackSpeed != 1.0f) PlayerDesignTokens.Pink.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                            onClick = {
                                val idx = SPEED_OPTIONS.indexOf(playbackSpeed).let { if (it < 0) 2 else it }
                                playbackSpeed = SPEED_OPTIONS[(idx + 1) % SPEED_OPTIONS.size]
                                showOsd("Speed: ${playbackSpeed}x")
                            },
                        )

                        // A-B loop
                        if (!isLiveTv) {
                            val abActiveIcon = loopStartMs != null || loopEndMs != null
                            OverlayRoundIconButton(
                                icon = Icons.Filled.Repeat,
                                contentDescription = "A-B Loop",
                                size = 48.dp,
                                tint = if (abActiveIcon) PlayerDesignTokens.Pink else PlayerDesignTokens.TextPrimary,
                                containerColor = if (abActiveIcon) PlayerDesignTokens.PinkTint else PlayerDesignTokens.TranslucentRound,
                                borderColor = if (abActiveIcon) PlayerDesignTokens.Pink.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                                onClick = {
                                    vpSectionExpanded["vp_ab_loop"] = true
                                    PrefsStore.setSectionExpanded("vp_ab_loop", true)
                                    openSettingsAt(PlayerSettingsTab.VIDEO_EQ)
                                },
                            )
                        }

                        // Clock + speed + percent pill
                        val clockText = remember(clockTickMs) {
                            SimpleDateFormat("h:mm a", Locale.US).format(Date(clockTickMs))
                        }
                        val pctShown = if (durationMs > 0L) ((currentShown * 100L) / durationMs).toInt() else 0
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .background(PlayerDesignTokens.TranslucentRound)
                                .border(1.dp, PlayerDesignTokens.Border.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Filled.Brightness6, null, tint = PlayerDesignTokens.Pink, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "$clockText • ${playbackSpeed}x | $pctShown%",
                                    color = PlayerDesignTokens.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = tabularStyle,
                                    maxLines = 1,
                                )
                            }
                        }

                        // Part / episode pill (pink time)
                        val partLabel = remember(currentEpisodeLabel, seriesEpisodes.size) {
                            val epNum = parseEpisodeFromLabel(currentEpisodeLabel)
                                ?: parseEpisodeFromId(currentStreamTargetId)
                            if (epNum != null) "Part %02d".format(epNum) else "Part 01"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .background(PlayerDesignTokens.TranslucentRound)
                                .border(1.dp, PlayerDesignTokens.Border.copy(alpha = 0.7f), RoundedCornerShape(24.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = formatDuration(currentShown),
                                    color = PlayerDesignTokens.Pink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = tabularStyle,
                                )
                                Text(
                                    text = "• $partLabel",
                                    color = PlayerDesignTokens.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        // Volume (opens anchored popup)
                        Box(
                            modifier = Modifier.onGloballyPositioned { coords ->
                                volumeChipCenterX = coords.boundsInRoot().center.x
                            },
                        ) {
                            OverlayRoundIconButton(
                                icon = if (isMuted || volumePct == 0) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                contentDescription = "Volume",
                                size = 48.dp,
                                tint = if (volumePopupOpen || volumePct > 100 || isMuted) PlayerDesignTokens.Pink else PlayerDesignTokens.TextPrimary,
                                containerColor = if (volumePopupOpen || volumePct > 100 || isMuted) PlayerDesignTokens.PinkTint else PlayerDesignTokens.TranslucentRound,
                                borderColor = if (volumePopupOpen || volumePct > 100 || isMuted) PlayerDesignTokens.Pink.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                                onClick = { volumePopupOpen = !volumePopupOpen },
                            )
                        }

                        // Sources
                        if (!isLiveTv && sortedStreams.isNotEmpty()) {
                            OverlayRoundIconButton(
                                icon = Icons.Filled.Dns,
                                contentDescription = "Sources (${sortedStreams.size})",
                                size = 48.dp,
                                onClick = { openSettingsAt(PlayerSettingsTab.SERVERS) },
                            )
                        }

                        // Screenshot
                        OverlayRoundIconButton(
                            icon = Icons.Filled.CameraAlt,
                            contentDescription = "Screenshot",
                            size = 48.dp,
                            onClick = captureScreenshot,
                        )

                        // Fullscreen toggle
                        OverlayRoundIconButton(
                            icon = if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                            contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen",
                            size = 48.dp,
                            tint = if (isFullscreen) PlayerDesignTokens.Pink else PlayerDesignTokens.TextPrimary,
                            containerColor = if (isFullscreen) PlayerDesignTokens.PinkTint else PlayerDesignTokens.TranslucentRound,
                            borderColor = if (isFullscreen) PlayerDesignTokens.Pink.copy(alpha = 0.7f) else PlayerDesignTokens.Border,
                            onClick = {
                                volumePopupOpen = false
                                isFullscreen = !isFullscreen
                            },
                        )
                    }

                    // Seekbar row: current time | pink slider | remaining/total time
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = when {
                                isLiveTv -> "LIVE"
                                showRemaining -> "-${formatDuration((durationMs - currentShown).coerceAtLeast(0L))}"
                                else -> formatDuration(currentShown)
                            },
                            color = if (showRemaining) PlayerDesignTokens.Pink else PlayerDesignTokens.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = tabularStyle,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isLiveTv) { showRemaining = !showRemaining }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )

                        if (!isLiveTv) {
                            val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
                            val aFrac = if (durationMs > 0L) loopStartMs?.let { it.toFloat() / sliderMax } else null
                            val bFrac = if (durationMs > 0L) loopEndMs?.let { it.toFloat() / sliderMax } else null
                            val bufferedFrac = if (durationMs > 0L) {
                                (bufferedPositionMs.toFloat() / sliderMax).coerceIn(0f, 1f)
                            } else 0f

                            PotPinkSlider(
                                value = currentShown.toFloat().coerceIn(0f, sliderMax),
                                valueRange = 0f..sliderMax,
                                onValueChange = { newVal ->
                                    isScrubbing = true
                                    scrubPositionMs = newVal.toLong()
                                },
                                onValueChangeFinished = {
                                    seekToMs(scrubPositionMs)
                                    isScrubbing = false
                                },
                                bufferedFraction = bufferedFrac,
                                abStartFrac = aFrac,
                                abEndFrac = bFrac,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }

                        Text(
                            text = if (isLiveTv) activeQualityBadge else formatDuration(durationMs),
                            color = PlayerDesignTokens.TextSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            style = tabularStyle,
                        )
                    }
                }

                // ─── Anchored Volume Popup Directly Above Volume Chip (Overlaps Nothing) ───
                AnimatedVisibility(
                    visible = volumePopupOpen,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150)),
                ) {
                    val popupWidthDp = 240.dp
                    val popupWidthPx = with(density) { popupWidthDp.toPx() }
                    val sideMarginPx = with(density) { 16.dp.toPx() }
                    val relChipCenterX = volumeChipCenterX - overlayOriginX
                    val relBottomTopY = bottomDeckTopPx - overlayOriginY
                    val targetX = if (volumeChipCenterX > 0f) {
                        (relChipCenterX - popupWidthPx / 2f).coerceIn(
                            sideMarginPx,
                            (totalWidthPx - popupWidthPx - sideMarginPx).coerceAtLeast(sideMarginPx),
                        )
                    } else {
                        (totalWidthPx - popupWidthPx - sideMarginPx).coerceAtLeast(sideMarginPx)
                    }
                    val popupHeightEstimatePx = with(density) { 150.dp.toPx() }
                    val targetY = if (relBottomTopY > popupHeightEstimatePx + 16f) {
                        relBottomTopY - popupHeightEstimatePx - with(density) { 10.dp.toPx() }
                    } else {
                        with(density) { 96.dp.toPx() }
                    }

                    Surface(
                        modifier = Modifier
                            .offset { IntOffset(targetX.roundToInt(), targetY.roundToInt()) }
                            .width(popupWidthDp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { /* consume touches inside popup */ },
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                        color = PlayerDesignTokens.Surface,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                        shadowElevation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 10.dp else 0.dp,
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (isMuted) "Volume: MUTED" else "Volume: $volumePct%",
                                    color = PlayerDesignTokens.Amber,
                                    fontSize = PlayerDesignTokens.BodyFontSize,
                                    fontWeight = FontWeight.Bold,
                                )
                                Surface(
                                    onClick = { isMuted = !isMuted },
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    color = if (isMuted) PlayerDesignTokens.DangerTint else PlayerDesignTokens.SurfaceElevated,
                                    border = BorderStroke(1.dp, if (isMuted) PlayerDesignTokens.Danger else PlayerDesignTokens.Border),
                                ) {
                                    Text(
                                        text = if (isMuted) "Unmute" else "Mute",
                                        color = if (isMuted) PlayerDesignTokens.Danger else PlayerDesignTokens.TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }

                            PotAmberSlider(
                                value = if (isMuted) 0f else volumePct.toFloat(),
                                valueRange = 0f..200f,
                                onValueChange = {
                                    volumePct = it.roundToInt().coerceIn(0, 200)
                                    if (isMuted && volumePct > 0) isMuted = false
                                },
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(50, 100, 150, 200).forEach { lvl ->
                                    val sel = !isMuted && volumePct == lvl
                                    Surface(
                                        onClick = {
                                            isMuted = false
                                            volumePct = lvl
                                        },
                                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                        color = if (sel) PlayerDesignTokens.AmberTint else PlayerDesignTokens.SurfaceElevated,
                                        border = BorderStroke(1.dp, if (sel) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
                                        modifier = Modifier.weight(1f).height(30.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "$lvl%",
                                                color = if (sel) PlayerDesignTokens.Amber else PlayerDesignTokens.TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ─── Locked controls indicator (tap to unlock) ───
        if (controlsLocked && !isInPip && playbackError == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 16.dp)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(PlayerDesignTokens.PinkTint)
                    .border(1.dp, PlayerDesignTokens.Pink.copy(alpha = 0.7f), CircleShape)
                    .clickable {
                        controlsLocked = false
                        controlsVisible = true
                        showOsd("Controls unlocked")
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Lock, "Unlock controls", tint = PlayerDesignTokens.Pink, modifier = Modifier.size(22.dp))
            }
        }

        // ─── Unified Compact Top Controls when playing a Web Embed stream ───
        if (activeIsEmbed && playbackError == null && !isInPip && !showSettingsPanel && !controlsLocked) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OverlayRoundIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    size = 42.dp,
                    onClick = onBack,
                )
                Text(
                    text = "$currentTitle • Web Embed",
                    color = PlayerDesignTokens.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(PlayerDesignTokens.TranslucentRound)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                val nextAltSource = sortedStreams.firstOrNull {
                    it.isPlayable && it.playableUrl != activeStreamUrl && !failedUrls.contains(it.playableUrl)
                }
                if (nextAltSource != null) {
                    BottomBarChip(
                        icon = Icons.Filled.SkipNext,
                        label = "Next Source",
                        active = true,
                        onClick = {
                            failedUrls.add(activeStreamUrl)
                            switchToStream(nextAltSource)
                        },
                    )
                }
                if (!isLiveTv && sortedStreams.isNotEmpty()) {
                    BottomBarChip(
                        icon = Icons.Filled.Dns,
                        label = "Sources (${sortedStreams.size})",
                        active = false,
                        onClick = { openSettingsAt(PlayerSettingsTab.SERVERS) },
                    )
                }
                BottomBarChip(
                    icon = Icons.Filled.OpenInNew,
                    label = "Browser",
                    active = false,
                    onClick = launchExternalPlayer,
                )
                BottomBarChip(
                    icon = if (isFullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    label = if (isFullscreen) "Exit" else "Full",
                    active = isFullscreen,
                    onClick = { isFullscreen = !isFullscreen },
                )
            }
        }

        // ─── UI2: Right-Side Settings Panel (~39% width, 220ms slide-in, video visible on left) ───
        AnimatedVisibility(
            visible = showSettingsPanel && !isInPip,
            enter = slideInHorizontally(animationSpec = tween(220)) { it } + fadeIn(tween(220)),
            exit = slideOutHorizontally(animationSpec = tween(220)) { it } + fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Left 61% remains transparent video — tapping it dismisses Settings panel
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            manualPanelTouched = true
                            showSettingsPanel = false
                        }
                )

                PlayerSettingsSidePanel(
                    activeTab = settingsTab,
                    onSelectTab = { settingsTab = it },
                    sectionExpandedMap = vpSectionExpanded,
                    onToggleSection = toggleVpSection,
                    onCollapseOrExpandAll = toggleAllVpSections,
                    onClose = {
                        manualPanelTouched = true
                        showSettingsPanel = false
                    },
                    eqState = eqState,
                    isComparing = isComparing,
                    onCompareHoldChange = { isComparing = it },
                    onSelectPreset = { p -> applyPreset(p, eqState.intensityPct) },
                    onChangeIntensity = { newInt ->
                        val curr = EQ_PRESETS.firstOrNull { it.id == eqState.presetId }
                        if (curr != null) {
                            applyPreset(curr, newInt)
                        } else {
                            persistEq(eqState.copy(intensityPct = newInt.coerceIn(0, 100)))
                        }
                    },
                    onChangeEqParam = updateManualEq,
                    onResetEq = resetEq,
                    aspectModes = ASPECT_MODES,
                    aspectIndex = aspectIndex,
                    onSelectAspect = { idx ->
                        aspectIndex = idx
                        showOsd("Fit: ${ASPECT_MODES[idx]}")
                    },
                    isLiveTv = isLiveTv,
                    speedOptions = SPEED_OPTIONS,
                    playbackSpeed = playbackSpeed,
                    onSelectSpeed = { spd ->
                        playbackSpeed = spd
                        showOsd("Speed: ${spd}x")
                    },
                    selectedVideoHeight = selectedVideoHeight,
                    onSelectVideoQuality = { group, trackIdx, height ->
                        selectedVideoHeight = height
                        exoPlayer?.let { player ->
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
                                if (group == null || height <= 0) {
                                    clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                } else {
                                    setOverrideForType(TrackSelectionOverride(group, trackIdx))
                                }
                            }.build()
                        }
                        showOsd(if (height <= 0) "Quality: Auto" else "Quality: ${height}p")
                    },
                    positionMs = positionMs,
                    loopStartMs = loopStartMs,
                    loopEndMs = loopEndMs,
                    onMarkLoopA = {
                        loopStartMs = positionMs
                        showOsd("Loop A: ${formatDuration(positionMs)}")
                    },
                    onMarkLoopB = {
                        if (loopStartMs == null) loopStartMs = 0L
                        if (positionMs > (loopStartMs ?: 0L)) {
                            loopEndMs = positionMs
                            showOsd("A-B Loop Active")
                        }
                    },
                    onClearLoop = {
                        loopStartMs = null
                        loopEndMs = null
                        showOsd("A-B Loop Cleared")
                    },
                    formatDurationFn = ::formatDuration,
                    useLibVlc = useLibVlc,
                    vlcPlayer = vlcHolder?.second,
                    exoPlayer = exoPlayer,
                    volumePct = volumePct,
                    isMuted = isMuted,
                    audioMode = audioMode,
                    onChangeVolume = { v ->
                        volumePct = v.coerceIn(0, 200)
                        if (isMuted && v > 0) isMuted = false
                    },
                    onToggleMute = { isMuted = !isMuted },
                    onSelectAudioMode = { mode ->
                        audioMode = mode
                        PrefsStore.setAudioMode(mode)
                        showOsd("Audio: ${AudioEffectsHelper.modeDisplayName(mode)}")
                    },
                    onSwitchToExoKeepingPosition = {
                        switchEngineKeepingPosition(false)
                    },
                    onSwitchEngine = { targetLibVlc ->
                        switchEngineKeepingPosition(targetLibVlc)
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
                        selectedExternalSubUrl = null
                        customCues = emptyList()
                        customSubLabel = null
                        subtitleEnabled = false
                        if (useLibVlc) vlcHolder?.second?.setSpuTrack(-1)
                        else exoPlayer?.let { exo ->
                            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        }
                        showOsd("Subtitles: OFF")
                    },
                    onSelectOnlineSub = { sub ->
                        selectedExternalSubUrl = sub.url
                        subtitleEnabled = true
                        showOsd("Loading ${formatLanguageName(sub.name)}...")
                        coroutineScope.launch {
                            val txt = runCatching { HttpClients.getString(sub.url, useFastLan = false) }.getOrNull()
                            if (!txt.isNullOrBlank()) {
                                val parsed = parseSrtOrVtt(txt)
                                customCues = parsed
                                customSubLabel = "${formatLanguageName(sub.name)} (${parsed.size} cues)"
                                if (useLibVlc) vlcHolder?.second?.setSpuTrack(-1)
                                else exoPlayer?.let { exo ->
                                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                                }
                                showOsd("Subtitles: ${formatLanguageName(sub.name)}")
                            } else if (useLibVlc) {
                                runCatching {
                                    vlcHolder?.second?.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(sub.url), true)
                                }
                            } else {
                                exoPlayer?.let { exo ->
                                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setPreferredTextLanguage(sub.lang)
                                        .build()
                                }
                            }
                        }
                    },
                    onSelectEmbeddedVlcSub = { trackId, trackName ->
                        selectedExternalSubUrl = null
                        customCues = emptyList()
                        customSubLabel = null
                        subtitleEnabled = true
                        vlcHolder?.second?.setSpuTrack(trackId)
                        showOsd("Subtitles: $trackName")
                    },
                    onSelectEmbeddedExoSub = { trackGroup, trackIndex, trackName ->
                        selectedExternalSubUrl = null
                        customCues = emptyList()
                        customSubLabel = null
                        subtitleEnabled = true
                        exoPlayer?.let { player ->
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setOverrideForType(TrackSelectionOverride(trackGroup, trackIndex))
                                .build()
                        }
                        showOsd("Subtitles: $trackName")
                    },
                    onChangeSubtitleOffset = { newOff ->
                        subtitleOffsetSec = ((newOff * 10f).roundToInt() / 10f).coerceIn(-5.0f, 5.0f)
                        showOsd("Sub Delay: ${if (subtitleOffsetSec > 0) "+${subtitleOffsetSec}s" else "${subtitleOffsetSec}s"}")
                    },
                    onChangeSubtitleSize = { sz ->
                        subtitleSize = sz
                        PrefsStore.setSubtitleSize(sz)
                        showOsd("Sub Size: ${sz.uppercase(Locale.US)}")
                    },
                    streams = liveRawStreams,
                    activeStreamUrl = activeStreamUrl,
                    addonStatuses = playerAddonStatuses,
                    isScanningResources = isScanningResources || activeStreamUrl == DUMMY_VIDEO_URL,
                    onSelectStream = { selected -> switchToStream(selected) },
                    onRetrySource = retryFailedPlayerSource,
                    onRefreshAllSources = { resourceReloadNonce++ },
                    isEmbedStream = activeIsEmbed,
                    isSeries = isSeries,
                    seriesSeasons = seriesSeasons,
                    selectedSeasonNumber = selectedPlayerSeason,
                    seriesEpisodes = seriesEpisodes,
                    isLoadingEpisodes = isLoadingEpisodes,
                    currentEpisodeLabel = currentEpisodeLabel,
                    nextEpisode = nextEpisode,
                    onSelectSeason = { sNum -> selectedPlayerSeason = sNum },
                    onSelectEpisode = { ep -> switchToEpisode(ep) },
                    onNextEpisode = { nextEpisode?.let(switchToEpisode) },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }

        // ─── Live TV Channels Drawer (Right side overlay when Live TV Channels button tapped) ───
        AnimatedVisibility(
            visible = overlayPopup == PlayerOverlayPopup.CHANNELS && !isInPip,
            enter = slideInHorizontally(tween(220)) { it } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { overlayPopup = PlayerOverlayPopup.NONE }
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(0.38f)
                        .widthIn(min = 300.dp, max = 440.dp)
                        .background(PlayerDesignTokens.SettingsPanelBg)
                        .border(BorderStroke(1.dp, PlayerDesignTokens.Border))
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Live TV Channels (${liveChannels.size})",
                            color = PlayerDesignTokens.TextPrimary,
                            fontSize = PlayerDesignTokens.TitleFontSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Surface(
                            onClick = { overlayPopup = PlayerOverlayPopup.NONE },
                            shape = CircleShape,
                            color = PlayerDesignTokens.SurfaceElevated,
                            border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Close, "Close", tint = PlayerDesignTokens.TextPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        itemsIndexed(
                            items = liveChannels,
                            key = { idx, ch -> "${ch.id}_$idx" },
                            contentType = { _, _ -> "player_live_channel" },
                        ) { idx, ch ->
                            val isCurrent = ch.url == activeStreamUrl
                            Surface(
                                onClick = {
                                    onSelectLiveChannel?.invoke(idx)
                                    overlayPopup = PlayerOverlayPopup.NONE
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                                color = if (isCurrent) PlayerDesignTokens.BlueTint else PlayerDesignTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, if (isCurrent) PlayerDesignTokens.Blue else PlayerDesignTokens.Border),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ch.name,
                                            color = PlayerDesignTokens.TextPrimary,
                                            fontSize = PlayerDesignTokens.RowTitleFontSize,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (!ch.playlistName.isNullOrBlank()) {
                                            Text(ch.playlistName, color = PlayerDesignTokens.TextSecondary, fontSize = PlayerDesignTokens.SmallCaptionFontSize)
                                        }
                                    }
                                    if (isCurrent) {
                                        Text("LIVE", color = PlayerDesignTokens.Danger, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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

@Composable
private fun OverlayRoundIconButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp,
    onClick: () -> Unit,
    iconSize: Dp = 22.dp,
    tint: Color = PlayerDesignTokens.TextPrimary,
    containerColor: Color = PlayerDesignTokens.TranslucentRound,
    borderColor: Color = PlayerDesignTokens.Border,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
private fun ChapterPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(22.dp),
        color = PlayerDesignTokens.TranslucentRound,
        border = BorderStroke(1.dp, PlayerDesignTokens.Border.copy(alpha = 0.7f)),
        modifier = Modifier.height(44.dp).alpha(if (enabled) 1f else 0.45f),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(
                text = label,
                color = PlayerDesignTokens.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MoreMenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, null, tint = PlayerDesignTokens.TextPrimary, modifier = Modifier.size(20.dp))
            Text(
                text = label,
                color = PlayerDesignTokens.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BottomBarChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
        color = if (active) PlayerDesignTokens.AmberTint else PlayerDesignTokens.TranslucentRound,
        border = BorderStroke(1.dp, if (active) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
        modifier = modifier.height(36.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) PlayerDesignTokens.Amber else PlayerDesignTokens.TextSecondary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                color = if (active) PlayerDesignTokens.Amber else PlayerDesignTokens.TextPrimary,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ErrorActionChip(
    icon: ImageVector,
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
        color = if (accent) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (accent) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
        modifier = Modifier.height(42.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (accent) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextPrimary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                color = if (accent) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun saveScreenshotBitmap(ctx: Context, bmp: Bitmap) {
    try {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "MMH_$stamp.jpg"
        val values = android.content.ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MyMovieHouse")
            }
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "MyMovieHouse")
            dir.mkdirs()
            FileOutputStream(File(dir, name)).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, out) }
        }
    } catch (_: Exception) {
    }
}

private fun guessSubtitleMime(url: String): String {
    val lower = url.lowercase(Locale.US)
    return when {
        lower.contains(".srt") -> MimeTypes.APPLICATION_SUBRIP
        lower.contains(".ass") || lower.contains(".ssa") -> MimeTypes.TEXT_SSA
        else -> MimeTypes.TEXT_VTT
    }
}

private fun saveVodProgressIfEligible(
    isLiveTv: Boolean,
    mediaId: String?,
    mediaType: String,
    title: String,
    posterUrl: String?,
    backdropUrl: String?,
    streamUrl: String,
    rawUrl: String,
    preferLibVlc: Boolean,
    headersJson: String,
    episodeLabel: String?,
    positionMs: Long,
    durationMs: Long,
) {
    if (isLiveTv || mediaId.isNullOrBlank() || positionMs <= 5_000L) return
    PrefsStore.saveWatchProgress(
        WatchProgress(
            id = mediaId,
            type = mediaType,
            title = title,
            poster = posterUrl,
            backdrop = backdropUrl,
            streamUrl = streamUrl,
            rawUrl = rawUrl,
            preferLibVlc = preferLibVlc,
            headersJson = headersJson,
            episodeLabel = episodeLabel,
            positionMs = positionMs,
            durationMs = durationMs,
        )
    )
}

private fun parseHeadersJson(json: String): Map<String, String> {
    if (json.isBlank()) return emptyMap()
    return try {
        val type = object : TypeToken<Map<String, String>>() {}.type
        Gson().fromJson<Map<String, String>>(json, type).orEmpty()
    } catch (_: Exception) {
        emptyMap()
    }
}

private fun parseSubtitlesJson(json: String): List<SubtitleTrack> {
    if (json.isBlank()) return emptyList()
    return try {
        val type = object : TypeToken<List<SubtitleTrack>>() {}.type
        Gson().fromJson<List<SubtitleTrack>>(json, type).orEmpty()
    } catch (_: Exception) {
        emptyList()
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

private fun extractBaseSeriesId(id: String?): String? {
    val clean = id?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return when {
        clean.startsWith("tt", ignoreCase = true) -> clean.substringBefore(":")
        (clean.startsWith("tmdb:") || clean.startsWith("mb:") || clean.startsWith("dr:")) && clean.count { it == ':' } >= 2 ->
            clean.split(":").take(2).joinToString(":")
        else -> clean
    }
}

private fun parseSeasonFromLabel(label: String?): Int? {
    val m = Regex("""^S(\d+)E\d+""", RegexOption.IGNORE_CASE).find(label.orEmpty().trim()) ?: return null
    return m.groupValues[1].toIntOrNull()
}

private fun parseSeasonFromId(id: String?): Int? {
    val clean = id?.trim() ?: return null
    val parts = clean.split(":")
    return when {
        clean.startsWith("tt", ignoreCase = true) && parts.size >= 3 -> parts[1].toIntOrNull()
        (clean.startsWith("tmdb:") || clean.startsWith("mb:") || clean.startsWith("dr:")) && parts.size >= 4 -> parts[2].toIntOrNull()
        else -> null
    }
}

private fun parseEpisodeFromLabel(label: String?): Int? {
    val m = Regex("""^S\d+E(\d+)""", RegexOption.IGNORE_CASE).find(label.orEmpty().trim()) ?: return null
    return m.groupValues[1].toIntOrNull()
}

private fun parseEpisodeFromId(id: String?): Int? {
    val clean = id?.trim() ?: return null
    val parts = clean.split(":")
    return when {
        clean.startsWith("tt", ignoreCase = true) && parts.size >= 3 -> parts[2].toIntOrNull()
        (clean.startsWith("tmdb:") || clean.startsWith("mb:") || clean.startsWith("dr:")) && parts.size >= 4 -> parts[3].toIntOrNull()
        else -> null
    }
}

private fun computeEpisodeTargetId(id: String?, mediaType: String, episodeLabel: String?): String? {
    val clean = id?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val isSeries = mediaType.equals("series", ignoreCase = true) ||
        mediaType.equals("tv", ignoreCase = true) ||
        !episodeLabel.isNullOrBlank()
    if (!isSeries) return clean
    if (parseEpisodeFromId(clean) != null) return clean
    val m = Regex("""^S(\d+)E(\d+)""", RegexOption.IGNORE_CASE).find(episodeLabel.orEmpty().trim())
    return if (m != null) {
        val base = extractBaseSeriesId(clean) ?: clean
        "$base:${m.groupValues[1]}:${m.groupValues[2]}"
    } else clean
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
