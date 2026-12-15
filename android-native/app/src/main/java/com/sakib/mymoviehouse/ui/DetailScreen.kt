package com.sakib.mymoviehouse.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.BatchEpisodePlan
import com.sakib.mymoviehouse.download.BatchPlanner
import com.sakib.mymoviehouse.download.BatchSelectionPlanner
import com.sakib.mymoviehouse.download.DeviceStorageInfo
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.EpisodeFetchInfo
import com.sakib.mymoviehouse.download.EpisodeFetchState
import com.sakib.mymoviehouse.download.EpisodePlanStatus
import com.sakib.mymoviehouse.download.ResolvedSaveLocation
import com.sakib.mymoviehouse.download.SaveLocationType
import com.sakib.mymoviehouse.download.SizeRangeReducer
import com.sakib.mymoviehouse.download.StorageVolumeHelper
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import com.sakib.mymoviehouse.ui.components.QualitySizeLangPicker
import com.sakib.mymoviehouse.ui.components.SaveLocationPickerDialog
import androidx.compose.runtime.Composable

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.AzNudeImageItem
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.embed.EmbedHideRule
import com.sakib.mymoviehouse.embed.EmbedResolveController
import com.sakib.mymoviehouse.embed.MediaKind
import com.sakib.mymoviehouse.embed.RowResolveState
import com.sakib.mymoviehouse.ui.components.AzNudeHubTab
import com.sakib.mymoviehouse.ui.components.AzNudePhotoLightboxDialog
import com.sakib.mymoviehouse.ui.components.BackendErrorCard
import com.sakib.mymoviehouse.ui.components.ManualResolveDialog
import com.sakib.mymoviehouse.ui.components.PosterGlassCard
import com.sakib.mymoviehouse.ui.components.ResourceStreamsBox
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.components.YouTubeTrailerBackdrop
import com.sakib.mymoviehouse.ui.components.azNudeHubItems
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.viewmodel.DetailViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    type: String,
    id: String,
    initialPreview: Meta? = null,
    viewModel: DetailViewModel = viewModel(),
    onBack: () -> Unit,
    onMovieClick: (Meta) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onPlayStream: (
        stream: ResolvedStream,
        playTitle: String,
        meta: Meta?,
        episodeLabel: String?,
        subtitles: List<SubtitleTrack>,
        allStreams: List<ResolvedStream>,
    ) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val trailerDebugEnabled by viewModel.trailerDebugEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isAzNudeItem = id.startsWith("cs:aznude:")
    var azTab by remember(id) { mutableStateOf(AzNudeHubTab.PRIMARY) }
    var lightboxImages by remember { mutableStateOf<List<AzNudeImageItem>>(emptyList()) }
    var lightboxStartIndex by remember { mutableIntStateOf(0) }
    var showMovieDownloadSheet by remember { mutableStateOf(false) }
    var singleDownloadEpisodeTarget by remember { mutableStateOf<Episode?>(null) }
    var showSeasonBatchDownloadSheet by remember { mutableStateOf(false) }
    var initialAllSeasonsBatch by remember { mutableStateOf(false) }
    var showAzBatchDialog by remember { mutableStateOf(false) }
    var azBatchGroupTitle by remember { mutableStateOf("") }
    var azBatchLoading by remember { mutableStateOf(false) }
    var azBatchPlans by remember { mutableStateOf<List<com.sakib.mymoviehouse.download.AzNudeClipPlan>>(emptyList()) }
    // Stage 15: embed resolution state per resource row + manual fallback dialog target.
    val embedResolveController = remember { EmbedResolveController() }
    val embedRowStates by embedResolveController.rowStates.collectAsStateWithLifecycle()
    var manualResolveTarget by remember { mutableStateOf<ResolvedStream?>(null) }
    var manualResolveForDownload by remember { mutableStateOf(false) }

    val isDataSaver = remember(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }

    LaunchedEffect(type, id) {
        viewModel.load(type = type, id = id, initialPreview = initialPreview, isDataSaver = isDataSaver)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> viewModel.pauseTrailer()
                Lifecycle.Event.ON_RESUME -> viewModel.onLifecycleResume(isDataSaver)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopTrailer()
        }
    }

    val meta = state.meta ?: initialPreview
    val isSeriesContent = meta?.type.equals("series", true) ||
        meta?.type.equals("tv", true) ||
        type.equals("series", true) ||
        type.equals("tv", true)
    val seasons = remember(meta?.safeSeasons) {
        sortSeasonsSpecialsLast(
            (meta?.safeSeasons.orEmpty())
                .filter { it.episodeCount > 0 || !it.name.isNullOrBlank() || it.seasonNumber > 0 }
                .ifEmpty {
                    listOf(Season(seasonNumber = 1, name = "Season 1"))
                }
        )
    }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val startPlaybackGuarded: (ResolvedStream) -> Unit = { chosen ->
        val invokePlay: (ResolvedStream) -> Unit = { verified ->
            viewModel.stopTrailer()
            val titleText = buildPlayTitle(meta?.displayTitle, state.selectedEpisodeLabel)
            onPlayStream(verified, titleText, meta, state.selectedEpisodeLabel, state.subtitles, state.streams)
        }
        if (chosen.isEmbed) {
            // Stage 15: embed/page link — resolve to the real media URL first.
            coroutineScope.launch {
                val resolved = embedResolveController.resolveForPlay(context, chosen)
                if (resolved != null) {
                    invokePlay(resolved)
                } else {
                    val rowState = embedResolveController.stateFor(chosen)
                    if (rowState is RowResolveState.NeedsManualPlay) {
                        manualResolveForDownload = false
                        manualResolveTarget = chosen
                    } else if (rowState is RowResolveState.Failed) {
                        android.widget.Toast.makeText(context, rowState.reason, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        } else if (chosen.fromStaleCache && !chosen.isEmbed) {
            coroutineScope.launch {
                val verified = viewModel.verifyStreamBeforeStart(chosen, forDownload = false)
                if (verified != null) {
                    invokePlay(verified)
                } else {
                    android.widget.Toast.makeText(
                        context,
                        "Cached stream link expired; no active stream found.",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        } else {
            invokePlay(chosen)
        }
    }
    val startDownloadGuarded: (ResolvedStream, Episode?) -> Unit = { chosen, epOverride ->
        val enqueueVerified: (ResolvedStream) -> Unit = { verified ->
            val resolvedEpNum = epOverride?.episodeNumber ?: state.episodes.firstOrNull {
                it.id == state.selectedEpisodeId ||
                    state.selectedEpisodeLabel?.let { lbl ->
                        val prefix = "S${it.seasonNumber}E${it.episodeNumber}"
                        lbl == prefix || lbl.startsWith("$prefix ") || lbl.startsWith("$prefix •")
                    } == true
            }?.episodeNumber
            val resolvedSeason = epOverride?.seasonNumber ?: state.selectedSeason
            val resolvedLabel = epOverride?.let { "S${it.seasonNumber}E${it.episodeNumber} ${it.name}" }
                ?: state.selectedEpisodeLabel
            val item = DownloadManager.buildDownloadItem(
                context = context,
                stream = verified,
                title = meta?.displayTitle ?: if (isSeriesContent) "Series" else "Movie",
                type = meta?.type ?: if (isSeriesContent) "series" else "movie",
                posterUrl = epOverride?.stillPath ?: meta?.bestPoster,
                seasonNumber = resolvedSeason,
                episodeNumber = resolvedEpNum,
                episodeLabel = resolvedLabel,
            )
            DownloadManager.enqueueDownload(context, item)
            android.widget.Toast.makeText(
                context,
                "Download started: ${item.title}",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
        if (chosen.isEmbed) {
            android.widget.Toast.makeText(
                context,
                "Resolving download link...",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            // Stage 15: resolve embed to a direct media URL before enqueueing.
            coroutineScope.launch {
                val resolved = embedResolveController.resolveForDownload(context, chosen)
                if (resolved != null) {
                    enqueueVerified(resolved)
                } else {
                    val rowState = embedResolveController.stateFor(chosen)
                    if (rowState is RowResolveState.NeedsManualPlay) {
                        manualResolveForDownload = true
                        manualResolveTarget = chosen
                    } else if (rowState is RowResolveState.Failed) {
                        android.widget.Toast.makeText(context, rowState.reason, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        } else if (chosen.fromStaleCache && !chosen.isEmbed) {
            android.widget.Toast.makeText(
                context,
                "Verifying download link...",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            coroutineScope.launch {
                val verified = viewModel.verifyStreamBeforeStart(chosen, forDownload = true)
                if (verified != null) {
                    enqueueVerified(verified)
                } else {
                    android.widget.Toast.makeText(
                        context,
                        "Cached download link expired; refresh sources to retry.",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        } else {
            enqueueVerified(chosen)
        }
    }
    val hasDisplayCast = meta != null &&
        (meta.safeCast.any { it.name.isNotBlank() } || meta.safeDirector.any { it.isNotBlank() })
    val trailerSectionItemIndex = 1 +
        (if (trailerDebugEnabled && !isAzNudeItem) 1 else 0) +
        (if (state.isMetaLoading && meta == null) 1 else 0) +
        (if (!state.metaError.isNullOrBlank()) 1 else 0) +
        1 + // metadata_card
        (if (hasDisplayCast) 1 else 0)

    val seasonsItemIndex = trailerSectionItemIndex +
        (if (!isAzNudeItem && state.isTrailerSectionOpen) 1 else 0)

    LaunchedEffect(state.isTrailerSectionOpen) {
        if (state.isTrailerSectionOpen && !isAzNudeItem) {
            listState.animateScrollToItem(trailerSectionItemIndex)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Marble top-area backdrop behind the hero/header (fades to Black below).
        com.sakib.mymoviehouse.ui.theme.MarbleBackground(
            modifier = Modifier.fillMaxSize(),
            intensity = 0.65f,
            topFade = true,
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Backdrop Hero Banner
            item(key = "hero_banner", contentType = "hero_banner") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(334.dp),
                    ) {
                    val backdropUrl = state.azNudeDetail?.posterUrl ?: meta?.bestBackdrop
                    if (!backdropUrl.isNullOrBlank()) {
                        val backdropReq = remember(context, backdropUrl) {
                            ImageRequest.Builder(context)
                                .data(backdropUrl)
                                .size(720, 480)
                                .precision(Precision.INEXACT)
                                .allowRgb565(true)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .crossfade(false)
                                .build()
                        }
                        AsyncImage(
                            model = backdropReq,
                            contentDescription = meta?.displayTitle,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }

                    val isLightTheme = com.sakib.mymoviehouse.ui.theme.ThemeStore.isLightCompose
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (isLightTheme) {
                                    Brush.verticalGradient(
                                        0.0f to Color.Black.copy(alpha = 0.22f),
                                        0.52f to GlassColors.Background.copy(alpha = 0.80f),
                                        1.0f to GlassColors.Background,
                                    )
                                } else {
                                    Brush.verticalGradient(
                                        0.0f to Color.Black.copy(alpha = 0.45f),
                                        0.6f to Color.Black.copy(alpha = 0.65f),
                                        1.0f to GlassColors.Background,
                                    )
                                }
                            )
                    )

                    // Calm Top Navigation Bar (Back + IMDb rating + Watchlist only)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassPillButton(onClick = {
                            viewModel.stopTrailer()
                            onBack()
                        }) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = GlassColors.TextPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text("Back", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val rating = meta?.displayRating
                            if (!rating.isNullOrBlank()) {
                                GlassPillButton(onClick = {}) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(Icons.Filled.Star, null, tint = GlassColors.Gold, modifier = Modifier.size(14.dp))
                                        Text("$rating IMDb", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            GlassPillButton(onClick = { viewModel.toggleWatchlist() }) {
                                Icon(
                                    imageVector = if (state.isSavedInWatchlist) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                    contentDescription = "Watchlist",
                                    tint = if (state.isSavedInWatchlist) GlassColors.Gold else GlassColors.TextPrimary,
                                    modifier = Modifier.padding(9.dp).size(18.dp),
                                )
                            }
                        }
                    }

                    // Poster + Headline + Play CTA floating at bottom of banner
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        GlassCard(
                            modifier = Modifier
                                .width(104.dp)
                                .height(152.dp),
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = 0.dp,
                            borderColor = GlassColors.GlassBorderBright,
                        ) {
                            val posterToShow = state.azNudeDetail?.posterUrl ?: meta?.bestPoster
                            if (!posterToShow.isNullOrBlank()) {
                                val heroPosterReq = remember(context, posterToShow) {
                                    ImageRequest.Builder(context)
                                        .data(posterToShow)
                                        .size(260, 390)
                                        .precision(Precision.INEXACT)
                                        .allowRgb565(true)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = heroPosterReq,
                                    contentDescription = meta?.displayTitle,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Movie, null, tint = GlassColors.TextTertiary)
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = meta?.displayTitle ?: "Loading...",
                                color = GlassColors.TextPrimary,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(
                                    meta?.type?.uppercase(),
                                    meta?.displayYear?.takeIf { it.isNotBlank() },
                                    meta?.runtime?.takeIf { it.isNotBlank() },
                                ).joinToString(" • "),
                                color = GlassColors.AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                                val playbackModePref by PrefsStore.playbackMode.collectAsStateWithLifecycle()
                                val prefPlayQuality by PrefsStore.preferredQuality.collectAsStateWithLifecycle()
                                val prefPlayAudio by PrefsStore.preferredAudio.collectAsStateWithLifecycle()
                                val activePlaybackMode = remember(playbackModePref) {
                                    com.sakib.mymoviehouse.playback.PlaybackMode.fromPref(playbackModePref)
                                }
                                val quickPlayStream = remember(
                                    state.streams,
                                    state.selectedStreamUrl,
                                    activePlaybackMode,
                                    prefPlayQuality,
                                    prefPlayAudio,
                                ) {
                                    DownloadEngine.pickFastestStreamingSource(
                                        streams = state.streams,
                                        mode = activePlaybackMode,
                                        preferredQuality = prefPlayQuality,
                                        preferredLanguage = prefPlayAudio,
                                        isSeries = isSeriesContent,
                                    )?.stream
                                        ?: state.streams.firstOrNull { it.isPlayable && it.playableUrl == state.selectedStreamUrl }
                                        ?: state.streams.firstOrNull { it.isPlayable }
                                }
                                var isProbingPlayNow by remember { mutableStateOf(false) }
                                if (quickPlayStream != null) {
                                    AccentPillButton(
                                        enabled = !isProbingPlayNow,
                                        onClick = {
                                            coroutineScope.launch {
                                                isProbingPlayNow = true
                                                val probes = runCatching {
                                                    com.sakib.mymoviehouse.playback.FastStartPicker.probeTopCandidates(
                                                        streams = state.streams,
                                                        maxCandidates = 6,
                                                        timeoutMs = 3_000L,
                                                    ) { st ->
                                                        com.sakib.mymoviehouse.data.remote.HttpClients.probeStreamLatency(
                                                            url = st.playableUrl,
                                                            headers = st.headers,
                                                        )
                                                    }
                                                }.getOrDefault(emptyMap())
                                                val bestRanked = DownloadEngine.pickFastestStreamingSource(
                                                    streams = state.streams,
                                                    mode = activePlaybackMode,
                                                    preferredQuality = prefPlayQuality,
                                                    preferredLanguage = prefPlayAudio,
                                                    isSeries = isSeriesContent,
                                                    probeResults = probes,
                                                )
                                                if (bestRanked != null) {
                                                    com.sakib.mymoviehouse.util.AppLogger.streams(
                                                        "play-now picked mode=${activePlaybackMode.prefValue} host=${bestRanked.host} " +
                                                            "tier=${bestRanked.tier.label} latMs=${bestRanked.effectiveLatencyMs} " +
                                                            "probed=${probes.size} reason=${bestRanked.reason}",
                                                    )
                                                }
                                                isProbingPlayNow = false
                                                startPlaybackGuarded(bestRanked?.stream ?: quickPlayStream)
                                            }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            if (isProbingPlayNow) {
                                                CircularProgressIndicator(
                                                    color = GlassColors.Black,
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                            } else {
                                                Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                                            }
                                            Text(
                                                text = if (isProbingPlayNow) "Picking Fast..." else "Play Now",
                                                color = GlassColors.Black,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                } else if (isSeriesContent) {
                                    AccentPillButton(
                                        onClick = {
                                            coroutineScope.launch {
                                                listState.animateScrollToItem(seasonsItemIndex)
                                            }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                                            Text("Select Episode", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                if (isSeriesContent) {
                                    GlassPillButton(onClick = {
                                        initialAllSeasonsBatch = false
                                        showSeasonBatchDownloadSheet = true
                                    }) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.FileDownload, null, tint = GlassColors.AccentHover, modifier = Modifier.size(16.dp))
                                            Text("Download Season", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    val seasonCount = (meta?.safeSeasons.orEmpty().count { it.seasonNumber > 0 || it.episodeCount > 0 })
                                    if (seasonCount > 1) {
                                        GlassPillButton(onClick = {
                                            initialAllSeasonsBatch = true
                                            showSeasonBatchDownloadSheet = true
                                        }) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Icon(Icons.Filled.FileDownload, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(16.dp))
                                                Text("Download All Seasons", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                } else {
                                    GlassPillButton(onClick = {
                                        singleDownloadEpisodeTarget = null
                                        showMovieDownloadSheet = true
                                    }) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.FileDownload, null, tint = GlassColors.AccentHover, modifier = Modifier.size(16.dp))
                                            Text("Download", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }

                                if (!isAzNudeItem) {
                                    GlassPillButton(
                                        onClick = {
                                            viewModel.openAndPlayTrailerSection()
                                            coroutineScope.launch {
                                                listState.animateScrollToItem(trailerSectionItemIndex)
                                            }
                                        },
                                        containerColor = if (state.isTrailerSectionOpen) GlassColors.AccentCyan.copy(alpha = 0.22f) else GlassColors.GlassFill,
                                        borderColor = if (state.isTrailerSectionOpen) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(15.dp))
                                            Text("Trailer", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                }
                }
            }

            if (trailerDebugEnabled && !isAzNudeItem) {
                item(key = "trailer_debug_strip", contentType = "trailer_debug") {
                    val errLabel = state.lastTrailerErrorCode?.let { "err=$it" } ?: state.trailerPlayerState
                    val debugLine = buildString {
                        append("TRAILER | manifest=${state.trailerManifestStatus}")
                        append(" | items=${state.trailerSearchCount}")
                        append(" | ytId=${state.trailerYtId ?: "none"}")
                        append(" | stream=${state.trailerStreamResult}")
                        append(" | player=${if (state.isTrailerPlaying) state.trailerPlayerState else errLabel}")
                    }
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = 10.dp,
                        borderColor = GlassColors.AccentCyan.copy(alpha = 0.45f),
                    ) {
                        Text(
                            text = debugLine,
                            color = GlassColors.AccentCyan,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (state.isMetaLoading && meta == null) {
                item(key = "meta_loading", contentType = "loading_card") {
                    ServerWakeLoadingCard(
                        title = "Loading Title Details...",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                    )
                }
            }

            if (!state.metaError.isNullOrBlank()) {
                item(key = "meta_error", contentType = "error_card") {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BackendErrorCard(
                            title = "Metadata Connection Issue",
                            message = state.metaError.orEmpty(),
                            onRetry = { viewModel.load(type = type, id = id, initialPreview = initialPreview, isDataSaver = isDataSaver) },
                            onOpenSettings = onOpenSettings,
                        )
                        val directStream = state.streams.firstOrNull { it.isPlayable }
                        if (directStream != null) {
                            AccentPillButton(
                                onClick = { startPlaybackGuarded(directStream) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                                    Text("Play Stream Directly", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Synopsis & Genres Glass Card
            item(key = "metadata_card", contentType = "metadata_card") {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (meta != null && meta.safeGenres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            meta.safeGenres.take(6).forEach { genre ->
                                Box(
                                    modifier = Modifier
                                        .clip(PillShape)
                                        .background(GlassColors.GlassFillStrong)
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(genre, color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    if (!meta?.description.isNullOrBlank()) {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Overview", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(meta?.description.orEmpty(), color = GlassColors.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                                if (meta?.safeDirector?.isNotEmpty() == true) {
                                    Text(
                                        text = "Director: ${meta.safeDirector.joinToString(", ")}",
                                        color = GlassColors.TextTertiary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }


            // AZNude Full Movie & Actress Filmography Hub (Movie-Wise Categories + Separated Videos & Images)
            if (isAzNudeItem) {
                azNudeHubItems(
                    detail = state.azNudeDetail,
                    isLoading = state.isAzNudeLoading,
                    selectedTab = azTab,
                    resolvingClipId = state.resolvingClipId,
                    azClipError = state.azClipError,
                    onSelectTab = { azTab = it },
                    onNavigateMeta = onMovieClick,
                    onPlayClip = { clip ->
                        viewModel.stopTrailer()
                        viewModel.resolveAndPlayAzNudeClip(clip) { primary, all, playTitle ->
                            onPlayStream(primary, playTitle, meta, clip.movieTitle, emptyList(), all)
                        }
                    },
                    onDownloadClip = { clip ->
                        viewModel.downloadAzNudeClip(context, clip)
                    },
                    onDownloadAllVideos = { groupTitle, clips ->
                        azBatchGroupTitle = groupTitle
                        azBatchPlans = emptyList()
                        azBatchLoading = true
                        showAzBatchDialog = true
                        coroutineScope.launch {
                            azBatchPlans = viewModel.resolveAzNudeBatchForDownload(clips)
                            azBatchLoading = false
                        }
                    },
                    onOpenLightbox = { imgs, startIdx ->
                        lightboxImages = imgs
                        lightboxStartIndex = startIdx
                    },
                )
            }

            // Cast Row (tap an actor to see their filmography & bio)
            val displayCast = remember(meta) {
                val real = meta?.safeCast.orEmpty().filter { it.name.isNotBlank() }
                if (real.isNotEmpty()) real
                else meta?.safeDirector.orEmpty()
                    .filter { it.isNotBlank() }
                    .map { CastMember(name = it, character = "Director") }
            }
            if (displayCast.isNotEmpty()) {
                item(key = "cast_section", contentType = "cast_section") {
                    val castSlice = remember(displayCast) { displayCast.take(15) }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Cast & Filmography",
                            color = GlassColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(
                                items = castSlice,
                                key = { idx, actor -> "cast_${idx}_${actor.name}_${actor.character.orEmpty()}" },
                                contentType = { _, _ -> "cast_chip" },
                            ) { _, actor ->
                                CastChipCard(
                                    actor = actor,
                                    onClick = { viewModel.openActorCredits(actor) },
                                )
                            }
                        }
                    }
                }
            }

            // Dedicated 16:9 TRAILER Card (only shown and autoplayed when user taps Trailer)
            if (!isAzNudeItem && state.isTrailerSectionOpen) {
                item(key = "trailer_section", contentType = "trailer_section") {
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = 12.dp,
                        borderColor = GlassColors.AccentCyan.copy(alpha = 0.45f),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Filled.Movie, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = "TRAILER",
                                        color = GlassColors.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 1.sp,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (!state.trailerYtId.isNullOrBlank() || !state.trailerDirectUrl.isNullOrBlank()) {
                                        if (!state.hasTrailerEnded) {
                                            GlassPillButton(onClick = { viewModel.toggleTrailerPlayPause() }) {
                                                Icon(
                                                    imageVector = if (state.isTrailerPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                    contentDescription = if (state.isTrailerPlaying) "Pause trailer" else "Play trailer",
                                                    tint = GlassColors.TextPrimary,
                                                    modifier = Modifier.padding(6.dp).size(16.dp),
                                                )
                                            }
                                            GlassPillButton(onClick = { viewModel.toggleTrailerMute() }) {
                                                Icon(
                                                    imageVector = if (state.isTrailerMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                                    contentDescription = if (state.isTrailerMuted) "Unmute trailer" else "Mute trailer",
                                                    tint = if (state.isTrailerMuted) GlassColors.TextSecondary else GlassColors.AccentCyan,
                                                    modifier = Modifier.padding(6.dp).size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                    GlassPillButton(onClick = { viewModel.reloadTrailer() }) {
                                        Icon(
                                            imageVector = Icons.Filled.Refresh,
                                            contentDescription = "Reload trailer",
                                            tint = GlassColors.TextPrimary,
                                            modifier = Modifier.padding(6.dp).size(16.dp),
                                        )
                                    }
                                    GlassPillButton(onClick = { viewModel.collapseTrailerSection() }) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Close trailer",
                                            tint = GlassColors.TextSecondary,
                                            modifier = Modifier.padding(6.dp).size(16.dp),
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF050505)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val trailerDirectUrl = state.trailerDirectUrl
                                val hasTrailerSource = !state.trailerYtId.isNullOrBlank() || !trailerDirectUrl.isNullOrBlank()
                                val usingMpvSurface = !trailerDirectUrl.isNullOrBlank() &&
                                    (trailerDirectUrl.contains(".m3u8", ignoreCase = true) ||
                                        trailerDirectUrl.contains("/hls", ignoreCase = true))
                                val cardBackdrop = meta?.bestBackdrop
                                if (!cardBackdrop.isNullOrBlank() && (!hasTrailerSource || state.hasTrailerEnded || state.isTrailerLoading || !usingMpvSurface)) {
                                    val trailerBackdropReq = remember(context, cardBackdrop) {
                                        ImageRequest.Builder(context)
                                            .data(cardBackdrop)
                                            .size(640, 360)
                                            .precision(Precision.INEXACT)
                                            .allowRgb565(true)
                                            .memoryCachePolicy(CachePolicy.ENABLED)
                                            .diskCachePolicy(CachePolicy.ENABLED)
                                            .crossfade(false)
                                            .build()
                                    }
                                    AsyncImage(
                                        model = trailerBackdropReq,
                                        contentDescription = meta?.displayTitle,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                }

                                if (hasTrailerSource && !state.hasTrailerEnded) {
                                    androidx.compose.runtime.key(state.trailerReloadNonce) {
                                        YouTubeTrailerBackdrop(
                                            ytId = state.trailerYtId,
                                            directUrl = state.trailerDirectUrl,
                                            isMuted = state.isTrailerMuted,
                                            isActive = state.isTrailerPlaying,
                                            onEnded = { viewModel.onTrailerEnded() },
                                            onFailed = { viewModel.onTrailerError() },
                                            modifier = Modifier.fillMaxSize(),
                                            directHeaders = state.trailerDirectHeaders,
                                            onStatusUpdate = { status -> viewModel.onTrailerStatusUpdate(status) },
                                            onErrorCode = { code, reason -> viewModel.onTrailerErrorCode(code, reason) },
                                        )
                                    }
                                }

                                if (state.isTrailerLoading) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            CircularProgressIndicator(color = GlassColors.AccentCyan, modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                                            Text("Loading trailer...", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                } else if (state.hasTrailerEnded) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.72f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                text = "Trailer finished",
                                                color = Color.White.copy(alpha = 0.85f),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            AccentPillButton(onClick = { viewModel.reloadTrailer() }) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Icon(Icons.Filled.Refresh, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                                                    Text("Reload Trailer", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                } else if (!hasTrailerSource) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(GlassColors.Charcoal),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        ) {
                                            Text(
                                                text = "Trailer not available",
                                                color = GlassColors.TextSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                GlassPillButton(onClick = { viewModel.openAndPlayTrailerSection(forceRefetch = true) }) {
                                                    Text("Retry", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                                }
                                                val fallbackUrl = state.trailerFallbackUrl
                                                if (!fallbackUrl.isNullOrBlank()) {
                                                    AccentPillButton(
                                                        onClick = {
                                                            runCatching {
                                                                context.startActivity(
                                                                    Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                )
                                                            }
                                                        }
                                                    ) {
                                                        Text("Open on YouTube", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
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

            // Series Seasons & Episodes Selector (all seasons, Specials last)
            if (isSeriesContent) {
                item(key = "series_seasons", contentType = "series_seasons") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Seasons & Episodes",
                            color = GlassColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(
                                items = seasons,
                                key = { idx, s -> "sea_${idx}_${s.seasonNumber}" },
                                contentType = { _, _ -> "season_chip" },
                            ) { _, season ->
                                val selected = state.selectedSeason == season.seasonNumber
                                val label = buildString {
                                    append(season.name?.takeIf { it.isNotBlank() } ?: "Season ${season.seasonNumber}")
                                    if (season.episodeCount > 0) append(" (${season.episodeCount})")
                                }
                                if (selected) {
                                    AccentPillButton(
                                        onClick = {
                                            viewModel.selectSeason(
                                                season.seasonNumber,
                                                forceRefresh = state.episodes.isEmpty(),
                                            )
                                        }
                                    ) {
                                        Text(
                                            text = label,
                                            color = GlassColors.Black,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                        )
                                    }
                                } else {
                                    GlassPillButton(onClick = { viewModel.selectSeason(season.seasonNumber) }) {
                                        Text(
                                            text = label,
                                            color = GlassColors.TextSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                        )
                                    }
                                }
                            }
                        }

                        val activeSeason = state.selectedSeason
                        if (activeSeason == null) {
                            Text(
                                text = "Tap a season above to view its episodes.",
                                color = GlassColors.TextTertiary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            )
                        } else if (state.isEpisodesLoading && state.episodes.isEmpty()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(color = GlassColors.Accent, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Loading episodes...", color = GlassColors.TextSecondary, fontSize = 12.sp)
                            }
                        } else if (state.episodes.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = state.episodes,
                                    key = { idx, ep -> "ep_${idx}_${ep.seasonNumber}_${ep.episodeNumber}_${ep.id}" },
                                    contentType = { _, _ -> "episode_card" },
                                ) { _, ep ->
                                    EpisodeGlassCard(
                                        episode = ep,
                                        selected = state.selectedEpisodeId == ep.id ||
                                            state.selectedEpisodeLabel?.let { lbl ->
                                                val prefix = "S${ep.seasonNumber}E${ep.episodeNumber}"
                                                lbl == prefix || lbl.startsWith("$prefix ") || lbl.startsWith("$prefix •")
                                            } == true,
                                        onClick = { viewModel.selectEpisode(ep) },
                                        onDownload = {
                                            singleDownloadEpisodeTarget = ep
                                            showMovieDownloadSheet = true
                                        },
                                    )

                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp),
                            ) {
                                BackendErrorCard(
                                    title = "Season $activeSeason Episodes Unavailable",
                                    message = state.episodesError
                                        ?: "No episodes loaded for Season $activeSeason. Tap Retry to fetch again.",
                                    onRetry = { viewModel.selectSeason(activeSeason, forceRefresh = true) },
                                    onOpenSettings = onOpenSettings,
                                )
                            }
                        }
                    }
                }
            }

            // MovieBox & External Subtitles Picker Summary
            if (state.subtitles.isNotEmpty()) {
                item(key = "subtitles_summary", contentType = "subtitles_summary") {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.Subtitles, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Available Subtitles (${state.subtitles.size})",
                                color = GlassColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(
                                items = state.subtitles,
                                key = { idx, sub -> "sub_${idx}_${sub.id}_${sub.url}" },
                                contentType = { _, _ -> "subtitle_chip" },
                            ) { _, sub ->
                                val isSel = state.selectedSubtitle?.url == sub.url
                                GlassPillButton(
                                    onClick = { viewModel.selectSubtitle(sub) },
                                    containerColor = if (isSel) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                                    borderColor = if (isSel) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        text = "${sub.name} (${sub.lang.uppercase()})",
                                        color = if (isSel) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Single Scrollable Resources & Streams Container Box
            item(key = "resource_streams_section", contentType = "resource_streams") {
                val visibleStreams = remember(state.streams, state.selectedAddonFilterId, embedRowStates) {
                    val base = if (state.selectedAddonFilterId.isNullOrBlank()) {
                        state.streams
                    } else {
                        state.streams.filter {
                            it.addonId.equals(state.selectedAddonFilterId, true) ||
                                it.addonLabel.contains(state.selectedAddonFilterId.orEmpty(), true)
                        }
                    }
                    // Stage 15 hide rule: embeds failing NoMediaFound/Drm/BlobOnly
                    // twice are hidden; Timeout/Captcha rows stay visible.
                    base.filterNot { embedResolveController.isHidden(it) }
                }

                Column(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.addonStatuses.isNotEmpty() || state.streams.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = state.selectedEpisodeLabel ?: "All Sources & Servers",
                                color = GlassColors.TextTertiary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            GlassPillButton(
                                onClick = { viewModel.openAddonFilterModal() },
                                containerColor = if (!state.selectedAddonFilterId.isNullOrBlank()) {
                                    GlassColors.Accent.copy(alpha = 0.3f)
                                } else {
                                    GlassColors.GlassFill
                                },
                                borderColor = if (!state.selectedAddonFilterId.isNullOrBlank()) {
                                    GlassColors.Accent
                                } else {
                                    GlassColors.GlassBorder
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.FilterList, "Filter Addons", tint = GlassColors.AccentHover, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = if (state.selectedAddonFilterId.isNullOrBlank()) "Filter Addons" else "Filtered",
                                        color = GlassColors.TextPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    if (!state.streamsError.isNullOrBlank()) {
                        BackendErrorCard(
                            title = "Could not load sources",
                            message = state.streamsError.orEmpty(),
                            onRetry = { viewModel.refreshStreams() },
                            onOpenSettings = onOpenSettings,
                        )
                    }

                    ResourceStreamsBox(
                        streams = visibleStreams,
                        selectedStreamUrl = state.selectedStreamUrl,
                        addonStatuses = state.addonStatuses,
                        isLoading = state.isStreamsLoading,
                        isExpanded = state.isResourcesBoxExpanded,
                        onToggleExpand = { viewModel.toggleResourcesBoxExpanded() },
                        onSelectStream = { stream ->
                            viewModel.selectStream(stream)
                            startPlaybackGuarded(stream)
                        },
                        onRetrySource = { sourceId -> viewModel.retryFailedSource(sourceId) },
                        onRefreshAll = { viewModel.refreshStreams() },
                        maxListHeight = 360.dp,
                        idleHintMessage = if (isSeriesContent && state.selectedEpisodeId.isNullOrBlank()) {
                            "Select a season, then an episode"
                        } else {
                            null
                        },
                        onDownloadStream = { stream ->
                            startDownloadGuarded(stream, null)
                        },
                        isSeries = isSeriesContent,
                        lightTheme = com.sakib.mymoviehouse.ui.theme.ThemeStore.isLightCompose,
                        rowResolveStates = embedRowStates,
                        onManualPlay = { stream ->
                            manualResolveForDownload = false
                            manualResolveTarget = stream
                        },
                    )
                }
            }

            // More Like This
            if (state.similar.isNotEmpty()) {
                item(key = "similar_section", contentType = "similar_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "More Like This",
                            color = GlassColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(
                                items = state.similar,
                                key = { idx, sim -> "sim_${idx}_${sim.id}" },
                                contentType = { _, _ -> "poster_card" },
                            ) { _, sim ->
                                PosterGlassCard(meta = sim, onClick = { onMovieClick(sim) })
                            }
                        }
                    }
                }
            }

        }
    }

    if (showAzBatchDialog) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showAzBatchDialog = false }) {
            GlassCard(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(18.dp),
                contentPadding = 16.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Download Videos: $azBatchGroupTitle",
                        color = GlassColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    if (azBatchLoading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = GlassColors.Rose, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Resolving direct MP4 links...", color = GlassColors.TextSecondary, fontSize = 12.sp)
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .heightIn(max = 260.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            azBatchPlans.forEach { plan ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(GlassColors.GlassFill)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = plan.clip.title,
                                        color = GlassColors.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = plan.statusNote,
                                        color = if (plan.isDownloadable) GlassColors.AccentCyan else GlassColors.Rose,
                                        fontSize = 10.sp,
                                    )
                                    if (plan.downloadableStreams.size > 1) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            itemsIndexed(
                                                items = plan.downloadableStreams,
                                                key = { idx, cand -> "az_cand_${idx}_${cand.playableUrl}" },
                                                contentType = { _, _ -> "az_cand_chip" },
                                            ) { _, cand ->
                                                val selected = plan.chosenStream?.playableUrl == cand.playableUrl
                                                GlassPillButton(
                                                    onClick = {
                                                        azBatchPlans = com.sakib.mymoviehouse.download.AzNudeBatchPlanner.applySourceFollowing(
                                                            plans = azBatchPlans,
                                                            changedClipPageUrl = plan.clip.pageUrl,
                                                            selectedStream = cand,
                                                        )
                                                    },
                                                    containerColor = if (selected) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFillStrong,
                                                    borderColor = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                                ) {
                                                    Text(
                                                        text = cand.qualityBadge,
                                                        color = GlassColors.TextPrimary,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassPillButton(
                            onClick = { showAzBatchDialog = false },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancel", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
                        }
                        val downloadableCount = azBatchPlans.count { it.isDownloadable && it.chosenStream != null }
                        AccentPillButton(
                            enabled = !azBatchLoading && downloadableCount > 0,
                            onClick = {
                                showAzBatchDialog = false
                                viewModel.enqueueAzNudeBatchPlans(context, azBatchPlans)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Download ($downloadableCount)", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
                        }
                    }
                }
            }
        }
    }

    // Addon Sources Filter Modal Bottom Sheet
    if (state.showAddonFilterModal) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.closeAddonFilterModal() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = GlassColors.Surface,
            contentColor = GlassColors.TextPrimary,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Filter Addon Sources", color = GlassColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    GlassPillButton(onClick = { viewModel.closeAddonFilterModal() }) {
                        Icon(Icons.Filled.Close, "Close", tint = GlassColors.TextPrimary, modifier = Modifier.padding(8.dp).size(18.dp))
                    }
                }

                // All Sources row
                val isAll = state.selectedAddonFilterId.isNullOrBlank()
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = 12.dp,
                    borderColor = if (isAll) GlassColors.Accent else GlassColors.GlassBorder,
                    onClick = { viewModel.selectAddonFilter(null) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text("All Sources", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${state.streams.size} total streams available", color = GlassColors.TextTertiary, fontSize = 11.sp)
                        }
                        if (isAll) {
                            Icon(Icons.Filled.CheckCircle, null, tint = GlassColors.AccentCyan)
                        }
                    }
                }

                // Individual addon rows
                val uniqueAddons = remember(state.addonStatuses, state.streams) {
                    state.addonStatuses.ifEmpty {
                        state.streams
                            .groupBy { it.addonId.ifBlank { it.addonLabel } }
                            .map { (idKey, list) ->
                                AddonScanStatus(
                                    id = idKey,
                                    name = list.firstOrNull()?.addonLabel?.ifBlank { idKey } ?: idKey,
                                    status = "ok",
                                    count = list.size,
                                )
                            }
                    }
                }

                LazyColumn(
                    modifier = Modifier.height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    itemsIndexed(
                        items = uniqueAddons,
                        key = { idx, st -> "modal_${idx}_${st.id}" },
                        contentType = { _, _ -> "addon_filter_row" },
                    ) { _, status ->
                        val isSel = state.selectedAddonFilterId == status.id
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = 12.dp,
                            borderColor = if (isSel) GlassColors.AccentCyan else GlassColors.GlassBorder,
                            onClick = { viewModel.selectAddonFilter(status.id) },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(status.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    val subText = when (status.status) {
                                        "loading" -> "Scanning..."
                                        "error" -> status.error ?: "Failed"
                                        "empty" -> "0 streams • ${status.latencyMs}ms"
                                        else -> "${status.count} streams • ${status.latencyMs}ms"
                                    }
                                    Text(
                                        text = subText,
                                        color = if (status.status == "error") GlassColors.Rose else GlassColors.TextTertiary,
                                        fontSize = 11.sp,
                                    )
                                }
                                if (isSel) {
                                    Icon(Icons.Filled.CheckCircle, null, tint = GlassColors.AccentCyan)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Actor Filmography & Bio Modal Sheet
    val actor = state.selectedActor
    if (actor != null) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.closeActorModal() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = GlassColors.Surface,
            contentColor = GlassColors.TextPrimary,
        ) {
            val credits = state.actorCredits
            val person = credits?.person
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(580.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(GlassColors.GlassFillStrong),
                            contentAlignment = Alignment.Center,
                        ) {
                            val photo = person?.photo ?: actor.photo
                            if (!photo.isNullOrBlank()) {
                                val actorModalReq = remember(context, photo) {
                                    ImageRequest.Builder(context)
                                        .data(photo)
                                        .size(160, 160)
                                        .precision(Precision.INEXACT)
                                        .allowRgb565(true)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = actorModalReq,
                                    contentDescription = actor.name,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Icon(Icons.Filled.Person, null, tint = GlassColors.TextSecondary)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(actor.name, color = GlassColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Black)
                            if (!actor.character.isNullOrBlank()) {
                                Text("as ${actor.character}", color = GlassColors.AccentCyan, fontSize = 12.sp)
                            }
                            val bioMeta = listOfNotNull(
                                person?.knownFor?.takeIf { it.isNotBlank() },
                                person?.birthday?.takeIf { it.isNotBlank() }?.let { "Born $it" },
                                person?.placeOfBirth?.takeIf { it.isNotBlank() },
                            ).joinToString(" • ")
                            if (bioMeta.isNotBlank()) {
                                Text(
                                    text = bioMeta,
                                    color = GlassColors.TextTertiary,
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    GlassPillButton(onClick = { viewModel.closeActorModal() }) {
                        Icon(Icons.Filled.Close, "Close", tint = GlassColors.TextPrimary, modifier = Modifier.padding(8.dp).size(18.dp))
                    }
                }

                if (!person?.biography.isNullOrBlank()) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = 12.dp,
                    ) {
                        Text(
                            text = person?.biography.orEmpty(),
                            color = GlassColors.TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (state.isActorLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = GlassColors.Accent)
                    }
                } else {
                    val castItems = credits?.cast.orEmpty()
                    if (castItems.isEmpty()) {
                        Text("No filmography titles found.", color = GlassColors.TextSecondary, fontSize = 13.sp)
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 104.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(bottom = 24.dp),
                        ) {
                            gridItemsIndexed(
                                items = castItems,
                                key = { idx, it -> "ac_${idx}_${it.id}" },
                                contentType = { _, _ -> "poster_card" },
                            ) { _, creditItem ->
                                PosterGlassCard(
                                    meta = creditItem,
                                    cardWidth = null,
                                    onClick = {
                                        viewModel.closeActorModal()
                                        onMovieClick(creditItem)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (lightboxImages.isNotEmpty()) {
        AzNudePhotoLightboxDialog(
            images = lightboxImages,
            initialIndex = lightboxStartIndex,
            onDismiss = { lightboxImages = emptyList() },
        )
    }

    if (showMovieDownloadSheet) {
        val targetEp = singleDownloadEpisodeTarget
        val isSeriesSheet = isSeriesContent || targetEp != null
        val isTargetEpCurrentlySelected = targetEp != null && (
            state.selectedEpisodeId == targetEp.id ||
                state.selectedEpisodeLabel?.let { lbl ->
                    val prefix = "S${targetEp.seasonNumber}E${targetEp.episodeNumber}"
                    lbl == prefix || lbl.startsWith("$prefix ") || lbl.startsWith("$prefix •")
                } == true
            )
        val initialSheetStreams = when {
            targetEp == null -> state.streams
            isTargetEpCurrentlySelected -> state.streams
            else -> emptyList()
        }
        MovieDownloadBottomSheet(
            movieTitle = meta?.displayTitle ?: if (isSeriesSheet) "Series" else "Movie",
            posterUrl = targetEp?.stillPath ?: meta?.bestPoster,
            streams = initialSheetStreams,
            isSeries = isSeriesSheet,
            targetEpisode = targetEp,
            onFetchEpisodeStreams = { ep -> viewModel.fetchStreamsForSingleEpisode(ep) },
            onDismiss = {
                showMovieDownloadSheet = false
                singleDownloadEpisodeTarget = null
            },
            onStartDownload = { chosenStream, epForDl ->
                startDownloadGuarded(chosenStream, epForDl)
            },
        )
    }

    if (showSeasonBatchDownloadSheet) {
        val seasons = sortSeasonsSpecialsLast(
            meta?.safeSeasons
                ?.filter { it.episodeCount > 0 || !it.name.isNullOrBlank() || it.seasonNumber > 0 }
                ?.ifEmpty { listOf(Season(seasonNumber = 1, name = "Season 1")) }
                ?: listOf(Season(seasonNumber = 1, name = "Season 1"))
        )

        SeasonBatchDownloadSheet(
            seriesTitle = meta?.displayTitle ?: "Series",
            seasons = seasons,
            currentSeason = state.selectedSeason,
            episodes = state.episodes,
            initialAllSeasons = initialAllSeasonsBatch,
            onLoadSeasonEpisodes = { sNum -> viewModel.fetchEpisodesForBatchSeason(sNum) },
            onFetchEpisodeSources = { epsToFetch, onEpLoaded ->
                viewModel.fetchSourcesForBatchPreview(epsToFetch, onEpLoaded)
            },
            onDismiss = { showSeasonBatchDownloadSheet = false },
            onStartBatchDownload = { selectedEps, q, lang, spec, streamsMap, statesMap, locType, treeUri ->
                viewModel.enqueueSeasonBatchDownloads(
                    context = context,
                    episodes = selectedEps,
                    targetQuality = q,
                    targetLanguage = lang,
                    minGb = spec.minGb,
                    maxGb = spec.maxGb,
                    strictSize = spec.strictSize,
                    limitEnabled = spec.limitEnabled,
                    initialStreamsByEp = streamsMap,
                    initialFetchStates = statesMap,
                    saveLocationType = locType,
                    saveTreeUri = treeUri,
                )
            },
        )
    }

    // Stage 15 manual fallback: full-screen WebView dialog with the same
    // sniffing capture. Closes itself as soon as a media URL is captured.
    manualResolveTarget?.let { target ->
        ManualResolveDialog(
            pageUrl = target.playableUrl,
            headers = target.headers,
            onMediaCaptured = { mediaUrl, kind, capturedHeaders ->
                val resolved = target.copy(
                    playableUrl = mediaUrl,
                    rawUrl = mediaUrl,
                    headers = capturedHeaders,
                    isHls = kind == MediaKind.HLS,
                    isEmbed = false,
                )
                embedResolveController.recordSuccess(target)
                manualResolveTarget = null
                if (manualResolveForDownload) {
                    startDownloadGuarded(resolved, null)
                } else {
                    startPlaybackGuarded(resolved)
                }
            },
            onSignal = { signal ->
                if (signal == "drm") {
                    embedResolveController.recordFailure(
                        target,
                        com.sakib.mymoviehouse.embed.ResolveFailure.Drm,
                    )
                    android.widget.Toast.makeText(
                        context,
                        EmbedHideRule.userMessage(com.sakib.mymoviehouse.embed.ResolveFailure.Drm),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onDismiss = { manualResolveTarget = null },
        )
    }
}


@Composable
private fun CastChipCard(
    actor: CastMember,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    GlassCard(
        modifier = Modifier.width(126.dp),
        shape = RoundedCornerShape(18.dp),
        contentPadding = 10.dp,
        onClick = onClick,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(GlassColors.GlassFillStrong),
                contentAlignment = Alignment.Center,
            ) {
                val actorPhoto = actor.photo
                if (!actorPhoto.isNullOrBlank()) {
                    val actorReq = remember(context, actorPhoto) {
                        ImageRequest.Builder(context)
                            .data(actorPhoto)
                            .size(160, 160)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = actorReq,
                        contentDescription = actor.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(Icons.Filled.Person, null, tint = GlassColors.TextTertiary)
                }
            }
            Text(
                text = actor.name,
                color = GlassColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!actor.character.isNullOrBlank()) {
                Text(
                    text = actor.character,
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EpisodeGlassCard(
    episode: Episode,
    selected: Boolean,
    onClick: () -> Unit,
    onDownload: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    GlassCard(
        modifier = Modifier.width(232.dp),
        shape = RoundedCornerShape(20.dp),
        contentPadding = 10.dp,
        borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
        onClick = onClick,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(108.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassColors.GlassFill),
                contentAlignment = Alignment.Center,
            ) {
                val stillUrl = episode.stillPath
                if (!stillUrl.isNullOrBlank()) {
                    val stillReq = remember(context, stillUrl) {
                        ImageRequest.Builder(context)
                            .data(stillUrl)
                            .size(464, 216)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = stillReq,
                        contentDescription = episode.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.TextTertiary)
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(PillShape)
                        .background(if (selected) GlassColors.Accent else Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("E${episode.episodeNumber}", color = if (selected) GlassColors.Black else Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }

                if (onDownload != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .clickable { onDownload() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FileDownload,
                            contentDescription = "Download Episode ${episode.episodeNumber}",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }


            Text(
                text = episode.name.ifBlank { "Episode ${episode.episodeNumber}" },
                color = GlassColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            val metaLine = listOfNotNull(
                episode.airDate.takeIf { it.isNotBlank() },
                episode.runtime?.takeIf { it > 0 }?.let { "${it}m" },
            ).joinToString(" • ")
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    color = GlassColors.AccentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }

            if (episode.overview.isNotBlank()) {
                Text(
                    text = episode.overview,
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun sortSeasonsSpecialsLast(seasons: List<Season>): List<Season> =
    seasons.sortedWith(
        compareBy<Season> {
            if (it.seasonNumber <= 0 || it.name?.contains("special", ignoreCase = true) == true) 1 else 0
        }.thenBy { it.seasonNumber }
    )

private fun buildPlayTitle(baseTitle: String?, episodeLabel: String?): String {
    val cleanBase = baseTitle?.takeIf { it.isNotBlank() } ?: "MyMovieHouse"
    return if (episodeLabel.isNullOrBlank()) cleanBase else "$cleanBase • $episodeLabel"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MovieDownloadBottomSheet(
    movieTitle: String,
    posterUrl: String?,
    streams: List<ResolvedStream>,
    isSeries: Boolean = false,
    targetEpisode: Episode? = null,
    onFetchEpisodeStreams: (suspend (Episode) -> List<ResolvedStream>)? = null,
    onDismiss: () -> Unit,
    onStartDownload: (ResolvedStream, Episode?) -> Unit,
) {
    val context = LocalContext.current
    var loadedStreams by remember(streams, targetEpisode?.id) { mutableStateOf(streams) }
    var isFetchingEpStreams by remember(targetEpisode?.id) {
        mutableStateOf(targetEpisode != null && streams.isEmpty())
    }
    var epFetchError by remember { mutableStateOf<String?>(null) }

    var selectedQuality by remember {
        mutableStateOf(SizeRangeReducer.canonicalQualityKey(PrefsStore.downloadQuality.value.ifBlank { "1080p" }))
    }
    var selectedLang by remember { mutableStateOf(PrefsStore.downloadAudio.value.ifBlank { "Both" }) }
    var sizeRangeSpec by remember(isSeries) {
        mutableStateOf(PrefsStore.getSizeRangeSpec(selectedQuality, isSeries))
    }
    var manualStream by remember { mutableStateOf<ResolvedStream?>(null) }
    var showAllSources by remember { mutableStateOf(false) }

    val savedLocTypeRaw by PrefsStore.saveLocationType.collectAsStateWithLifecycle()
    val savedTreeUriRaw by PrefsStore.saveTreeUri.collectAsStateWithLifecycle()
    var showSaveLocDialog by remember { mutableStateOf(false) }
    var resolvedLocation by remember { mutableStateOf<ResolvedSaveLocation?>(null) }

    LaunchedEffect(savedLocTypeRaw, savedTreeUriRaw) {
        resolvedLocation = runCatching {
            StorageVolumeHelper.resolveCurrentLocation(
                context = context,
                typeOverride = SaveLocationType.fromPref(savedLocTypeRaw),
                treeUriOverride = savedTreeUriRaw.takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }

    LaunchedEffect(targetEpisode?.id) {
        if (targetEpisode != null && loadedStreams.isEmpty() && onFetchEpisodeStreams != null) {
            isFetchingEpStreams = true
            epFetchError = null
            val fetched = runCatching { onFetchEpisodeStreams(targetEpisode) }.getOrNull()
            if (fetched != null) {
                loadedStreams = fetched
                if (fetched.isEmpty()) epFetchError = "No sources returned for S${targetEpisode.seasonNumber}E${targetEpisode.episodeNumber}"
            } else {
                epFetchError = "Failed to fetch sources for S${targetEpisode.seasonNumber}E${targetEpisode.episodeNumber}"
            }
            isFetchingEpStreams = false
        }
    }

    // Unified planner shared with Batch & Movie (zero duplicate selection logic!)
    val planned = remember(loadedStreams, selectedQuality, selectedLang, sizeRangeSpec, isSeries, targetEpisode, movieTitle) {
        BatchPlanner.planSingleItem(
            title = movieTitle,
            streams = loadedStreams,
            targetQuality = selectedQuality,
            targetLanguage = selectedLang,
            sizeRangeSpec = sizeRangeSpec,
            isSeries = isSeries,
            episode = targetEpisode,
        )
    }

    val activeStream = manualStream ?: planned.chosenStream
    val activeEstBytes = remember(activeStream, planned.sizeBytes) {
        if (manualStream != null) {
            DownloadEngine.extractStreamSizeBytes(manualStream!!)
        } else {
            planned.sizeBytes
        }
    }
    val activeTruth = remember(activeStream, activeEstBytes) {
        activeStream?.let { SizeRangeReducer.inspectQualityTruth(it, activeEstBytes) }
    }

    val availLoc = resolvedLocation as? ResolvedSaveLocation.Available
    val unavailLoc = resolvedLocation as? ResolvedSaveLocation.Unavailable
    val spaceError = remember(availLoc, activeEstBytes) {
        if (availLoc != null) StorageVolumeHelper.checkFreeSpaceForDownload(availLoc, activeEstBytes) else null
    }
    val outOfRangeMsg = remember(planned, activeStream, activeEstBytes, sizeRangeSpec, isSeries) {
        when {
            activeStream == null && planned.status == EpisodePlanStatus.SKIPPED_STRICT_RANGE ->
                "Outside size range (strict): ${planned.reason}"
            activeStream != null && sizeRangeSpec.limitEnabled && activeEstBytes > 0L &&
                !SizeRangeReducer.isStreamInRange(activeStream, sizeRangeSpec, isSeries, activeEstBytes) ->
                "Outside size range (${DownloadEngine.formatReadableBytes(activeEstBytes)} vs ${String.format(java.util.Locale.US, "%.1f-%.1f GB", sizeRangeSpec.minGb, sizeRangeSpec.maxGb)})"
            else -> null
        }
    }

    val saveSummary = when (val r = resolvedLocation) {
        is ResolvedSaveLocation.Available -> "${r.displayLabel} (Free ${DownloadEngine.formatReadableBytes(r.freeBytes)})"
        is ResolvedSaveLocation.Unavailable -> r.reason
        null -> "Checking storage..."
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Surface,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val headerTitle = if (targetEpisode != null) {
                "Download S${targetEpisode.seasonNumber}E${targetEpisode.episodeNumber}"
            } else if (isSeries) {
                "Download Episode"
            } else {
                "Download Movie"
            }
            Text(headerTitle, color = GlassColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                text = if (targetEpisode != null) "$movieTitle • ${targetEpisode.name}" else movieTitle,
                color = GlassColors.TextSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Shared Step 1 (Quality) -> Step 2 (Size Range for Quality) -> Step 3 (Language) + Save To chip
            QualitySizeLangPicker(
                selectedQuality = selectedQuality,
                selectedLang = selectedLang,
                sizeRangeSpec = sizeRangeSpec,
                isSeries = isSeries,
                onQualitySelected = { nextQ, nextSpec ->
                    selectedQuality = nextQ
                    sizeRangeSpec = nextSpec
                    manualStream = null
                    PrefsStore.setDownloadQuality(nextQ)
                },
                onSizeRangeChanged = { nextSpec ->
                    sizeRangeSpec = nextSpec
                    manualStream = null
                },
                onLangSelected = { nextLang ->
                    selectedLang = nextLang
                    manualStream = null
                    PrefsStore.setDownloadAudio(nextLang)
                },
                availableStreams = loadedStreams,
                pickedSizeBytes = activeEstBytes,
                inRangeCount = planned.inRangeCount,
                outRangeCount = planned.outRangeCount,
                qualityWarning = activeTruth?.warningMessage ?: planned.qualityWarning,
                outOfRangeWarning = outOfRangeMsg,
                showSaveToChip = true,
                saveLocationSummary = saveSummary,
                isSaveLocationUnavailable = unavailLoc != null,
                onOpenSaveLocationPicker = { showSaveLocDialog = true },
            )

            // Auto-picked source card (tap to change source)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Selected Source", color = GlassColors.TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (isFetchingEpStreams) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = GlassColors.AccentCyan, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Finding sources for S${targetEpisode?.seasonNumber}E${targetEpisode?.episodeNumber}...", color = GlassColors.TextSecondary, fontSize = 12.sp)
                    }
                } else if (activeStream != null) {
                    val maskedHost = DownloadEngine.maskHostName(activeStream.playableUrl)
                    val isDirty = manualStream?.let { DownloadEngine.isDirtyStream(it) } ?: false
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAllSources = !showAllSources },
                        contentPadding = 12.dp,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = activeStream.serverLabel,
                                            color = GlassColors.TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(PlayerDesignTokens.AmberTint)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(activeTruth?.realQuality ?: activeStream.qualityBadge, color = PlayerDesignTokens.Amber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(
                                        text = listOfNotNull(
                                            if (activeEstBytes > 0L) DownloadEngine.formatReadableBytes(activeEstBytes) else activeStream.sizeBadge,
                                            activeStream.languageLabel.takeIf { !it.equals("Unknown", true) },
                                            maskedHost,
                                        ).joinToString(" • "),
                                        color = GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                    )
                                }
                                Text(
                                    text = if (showAllSources) "Close" else "Change",
                                    color = GlassColors.AccentHover,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }

                            if (manualStream == null) {
                                Text(
                                    text = "Auto-pick: ${planned.reason}",
                                    color = if (planned.status == EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE) PlayerDesignTokens.Amber else GlassColors.AccentCyan,
                                    fontSize = 10.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isDirty) {
                                Text(
                                    text = "CAM / TS / HardSub warning: only low-grade print available.",
                                    color = PlayerDesignTokens.Amber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    if (unavailLoc != null) {
                        Text(unavailLoc.reason, color = PlayerDesignTokens.Danger, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else if (spaceError != null) {
                        Text(spaceError, color = PlayerDesignTokens.Danger, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else if (availLoc != null) {
                        val sizeText = if (activeEstBytes > 0L) DownloadEngine.formatReadableBytes(activeEstBytes) else "Unknown size"
                        Text(
                            text = "Estimated: $sizeText • Free on ${availLoc.displayLabel}: ${DownloadEngine.formatReadableBytes(availLoc.freeBytes)}",
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                        )
                    }

                    if (showAllSources) {
                        val downloadableAltStreams = remember(loadedStreams) {
                            val mp4s = loadedStreams.filter { it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls }
                            if (mp4s.isNotEmpty()) mp4s
                            else loadedStreams.filter { it.isPlayable && !it.isEmbed && it.isHls }
                        }
                        LazyColumn(
                            modifier = Modifier.height(140.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(
                                items = downloadableAltStreams,
                                key = { idx, altStream -> "dl_alt_${idx}_${altStream.addonId}_${altStream.playableUrl}" },
                                contentType = { _, _ -> "dl_alt_stream" },
                            ) { _, altStream ->
                                val isAltSel = altStream.playableUrl == activeStream.playableUrl
                                val altInRange = SizeRangeReducer.isStreamInRange(altStream, sizeRangeSpec, isSeries)
                                Surface(
                                    onClick = {
                                        manualStream = altStream
                                        showAllSources = false
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isAltSel) GlassColors.Accent.copy(alpha = 0.2f) else GlassColors.SurfaceVariant,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, if (isAltSel) GlassColors.Accent else GlassColors.GlassBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(altStream.serverLabel, color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = listOfNotNull(altStream.sizeBadge, if (!altInRange) "Outside range" else null, altStream.detailsLine).joinToString(" • "),
                                                color = if (!altInRange) PlayerDesignTokens.Amber else GlassColors.TextTertiary,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(altStream.qualityBadge, color = PlayerDesignTokens.Amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val emptyMsg = epFetchError
                        ?: if (planned.status == EpisodePlanStatus.SKIPPED_STRICT_RANGE) {
                            "${planned.reason} — disable Strict or widen GB range."
                        } else if (loadedStreams.any { it.isPlayable && it.isEmbed && !it.isHls }) {
                            "No downloadable video sources found (only web embeds)."
                        } else {
                            planned.reason.ifBlank { "No downloadable sources found." }
                        }
                    Text(emptyMsg, color = PlayerDesignTokens.Danger, fontSize = 12.sp)
                }
            }

            // Start Download Button
            AccentPillButton(
                onClick = {
                    val chosen = activeStream ?: return@AccentPillButton
                    if (unavailLoc != null) {
                        DownloadManager.notifyLocationError(unavailLoc.reason)
                        showSaveLocDialog = true
                        return@AccentPillButton
                    }
                    if (spaceError != null) {
                        android.widget.Toast.makeText(context, spaceError, android.widget.Toast.LENGTH_SHORT).show()
                        DownloadManager.emitSnackbar(spaceError)
                        return@AccentPillButton
                    }
                    android.widget.Toast.makeText(context, "Starting download...", android.widget.Toast.LENGTH_SHORT).show()
                    onStartDownload(chosen, targetEpisode)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = activeStream != null && !isFetchingEpStreams && spaceError == null && unavailLoc == null,
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.FileDownload, null, tint = GlassColors.Black)
                    Spacer(Modifier.width(6.dp))
                    Text("Start Download", color = GlassColors.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }

    if (showSaveLocDialog) {
        SaveLocationPickerDialog(
            currentType = SaveLocationType.fromPref(savedLocTypeRaw),
            currentTreeUri = savedTreeUriRaw.takeIf { it.isNotBlank() },
            onDismiss = { showSaveLocDialog = false },
            onSelectLocation = { newType, newUri ->
                PrefsStore.setSaveLocation(newType.prefValue, newUri)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeasonBatchDownloadSheet(
    seriesTitle: String,
    seasons: List<Season>,
    currentSeason: Int?,
    episodes: List<Episode>,
    initialAllSeasons: Boolean = false,
    onLoadSeasonEpisodes: suspend (Int) -> List<Episode>,
    onFetchEpisodeSources: suspend (List<Episode>, (String, EpisodeFetchInfo, Int, Int) -> Unit) -> Map<String, EpisodeFetchInfo>,
    onDismiss: () -> Unit,
    onStartBatchDownload: (
        List<Episode>,
        String,
        String,
        SizeRangeReducer.SizeRangeSpec,
        Map<String, List<ResolvedStream>>,
        Map<String, EpisodeFetchInfo>,
        SaveLocationType?,
        String?,
    ) -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val ALL_SEASONS_KEY = -999
    var activeBatchSeason by remember(seasons, currentSeason, initialAllSeasons) {
        mutableIntStateOf(
            if (initialAllSeasons && seasons.size > 1) {
                ALL_SEASONS_KEY
            } else {
                currentSeason
                    ?: seasons.firstOrNull { it.seasonNumber > 0 }?.seasonNumber
                    ?: seasons.firstOrNull()?.seasonNumber
                    ?: 1
            }
        )
    }
    var batchEpisodes by remember(activeBatchSeason, currentSeason, episodes) {
        mutableStateOf(
            if (activeBatchSeason != ALL_SEASONS_KEY && activeBatchSeason == currentSeason && episodes.isNotEmpty()) {
                episodes
            } else {
                emptyList()
            }
        )
    }
    var isLoadingBatchEpisodes by remember { mutableStateOf(false) }
    var selectedEpisodeIds by remember(batchEpisodes) { mutableStateOf(batchEpisodes.map { it.id }.toSet()) }

    // Live per-episode source fetch map
    var fetchInfoMap by remember { mutableStateOf<Map<String, EpisodeFetchInfo>>(emptyMap()) }
    var fetchDoneCount by remember { mutableIntStateOf(0) }
    var fetchTotalCount by remember { mutableIntStateOf(0) }

    var selectedQuality by remember {
        mutableStateOf(SizeRangeReducer.canonicalQualityKey(PrefsStore.downloadQuality.value.ifBlank { "1080p" }))
    }
    var selectedLang by remember { mutableStateOf(PrefsStore.downloadAudio.value.ifBlank { "Both" }) }
    var sizeRangeSpec by remember {
        mutableStateOf(PrefsStore.getSizeRangeSpec(selectedQuality, isSeries = true))
    }

    var manualOverrides by remember { mutableStateOf<Map<String, ResolvedStream>>(emptyMap()) }
    var candidatePickerPlan by remember { mutableStateOf<BatchEpisodePlan?>(null) }

    val savedLocTypeRaw by PrefsStore.saveLocationType.collectAsStateWithLifecycle()
    val savedTreeUriRaw by PrefsStore.saveTreeUri.collectAsStateWithLifecycle()
    var showSaveLocDialog by remember { mutableStateOf(false) }
    var resolvedLocation by remember { mutableStateOf<ResolvedSaveLocation?>(null) }

    LaunchedEffect(savedLocTypeRaw, savedTreeUriRaw) {
        resolvedLocation = runCatching {
            StorageVolumeHelper.resolveCurrentLocation(
                context = context,
                typeOverride = SaveLocationType.fromPref(savedLocTypeRaw),
                treeUriOverride = savedTreeUriRaw.takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }

    // Load episodes for selected season or ALL seasons
    LaunchedEffect(activeBatchSeason, currentSeason, episodes) {
        if (activeBatchSeason == ALL_SEASONS_KEY) {
            isLoadingBatchEpisodes = true
            val allEps = mutableListOf<Episode>()
            for (s in seasons) {
                val epsForS = if (s.seasonNumber == currentSeason && episodes.isNotEmpty()) {
                    episodes
                } else {
                    runCatching { onLoadSeasonEpisodes(s.seasonNumber) }.getOrDefault(emptyList())
                }
                allEps.addAll(epsForS)
            }
            val deduped = allEps.distinctBy { "${it.seasonNumber}:${it.episodeNumber}:${it.id}" }
            batchEpisodes = deduped
            selectedEpisodeIds = deduped.map { it.id }.toSet()
            isLoadingBatchEpisodes = false
        } else if (activeBatchSeason == currentSeason && episodes.isNotEmpty()) {
            batchEpisodes = episodes
            selectedEpisodeIds = episodes.map { it.id }.toSet()
            isLoadingBatchEpisodes = false
        } else {
            isLoadingBatchEpisodes = true
            val loaded = runCatching { onLoadSeasonEpisodes(activeBatchSeason) }.getOrDefault(emptyList())
            batchEpisodes = loaded
            selectedEpisodeIds = loaded.map { it.id }.toSet()
            isLoadingBatchEpisodes = false
        }
    }

    // Trigger background per-episode source fetch as soon as batchEpisodes change (shows "Finding sources n/N")
    LaunchedEffect(batchEpisodes) {
        if (batchEpisodes.isEmpty()) return@LaunchedEffect
        val epsNeedingFetch = batchEpisodes.filter { ep ->
            val existing = fetchInfoMap[ep.id]
            existing == null || existing.state == EpisodeFetchState.IDLE
        }
        if (epsNeedingFetch.isEmpty()) return@LaunchedEffect

        val initMap = fetchInfoMap.toMutableMap()
        epsNeedingFetch.forEach { ep ->
            initMap[ep.id] = EpisodeFetchInfo(EpisodeFetchState.LOADING)
        }
        fetchInfoMap = initMap
        fetchDoneCount = batchEpisodes.count { ep ->
            val st = initMap[ep.id]?.state
            st != null && st != EpisodeFetchState.LOADING && st != EpisodeFetchState.IDLE && st != EpisodeFetchState.WAITING_SLOW
        }
        fetchTotalCount = batchEpisodes.size

        onFetchEpisodeSources(epsNeedingFetch) { epId, info, _, _ ->
            val nextMap = fetchInfoMap.toMutableMap()
            nextMap[epId] = info
            fetchInfoMap = nextMap
            fetchDoneCount = batchEpisodes.count { ep ->
                val st = nextMap[ep.id]?.state
                st != null && st != EpisodeFetchState.LOADING && st != EpisodeFetchState.IDLE && st != EpisodeFetchState.WAITING_SLOW
            }
        }
    }

    val streamsByEpisode = remember(fetchInfoMap) {
        fetchInfoMap.mapValues { it.value.streams }
    }

    val availLoc = resolvedLocation as? ResolvedSaveLocation.Available
    val unavailLoc = resolvedLocation as? ResolvedSaveLocation.Unavailable

    val previewPlan = remember(batchEpisodes, streamsByEpisode, fetchInfoMap, selectedQuality, selectedLang, sizeRangeSpec, availLoc) {
        BatchPlanner.planBatch(
            episodes = batchEpisodes,
            streamsByEpisodeId = streamsByEpisode,
            targetQuality = selectedQuality,
            targetLanguage = selectedLang,
            sizeRange = BatchPlanner.SizeRange(sizeRangeSpec.minGb, sizeRangeSpec.maxGb),
            strictSize = sizeRangeSpec.strictSize,
            limitEnabled = sizeRangeSpec.limitEnabled,
            fetchStates = fetchInfoMap,
            freeSpaceBytes = availLoc?.freeBytes ?: (Long.MAX_VALUE / 4L),
        )
    }

    val effectiveItems = remember(previewPlan, manualOverrides) {
        previewPlan.items.map { item ->
            val over = manualOverrides[item.episode.id]
            if (over != null) {
                val sz = DownloadEngine.extractStreamSizeBytes(over)
                val inR = SizeRangeReducer.isStreamInRange(over, sizeRangeSpec, isSeries = true, sizeBytes = sz)
                item.copy(
                    chosenStream = over,
                    status = if (inR) EpisodePlanStatus.READY else EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE,
                    reason = "Manual: ${over.serverLabel} (${DownloadEngine.formatReadableBytes(sz)})",
                    sizeBytes = sz,
                    isInRange = inR,
                    sourceType = BatchSelectionPlanner.detectSourceType("${over.serverLabel} ${over.detailsLine} ${over.playableUrl}"),
                )
            } else {
                item
            }
        }
    }

    val selectedPlans = remember(effectiveItems, selectedEpisodeIds) {
        effectiveItems.filter { selectedEpisodeIds.contains(it.episode.id) }
    }
    val estTotalBytes = remember(selectedPlans) {
        selectedPlans.sumOf { if (it.sizeBytes > 0L) it.sizeBytes else 0L }
    }

    val batchSpaceErr = remember(availLoc, estTotalBytes) {
        if (availLoc != null && estTotalBytes > 0L) StorageVolumeHelper.checkFreeSpaceForDownload(availLoc, estTotalBytes) else null
    }
    val saveSummary = when (val r = resolvedLocation) {
        is ResolvedSaveLocation.Available -> "${r.displayLabel} (Free ${DownloadEngine.formatReadableBytes(r.freeBytes)})"
        is ResolvedSaveLocation.Unavailable -> r.reason
        null -> "Checking storage..."
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = GlassColors.Surface,
        contentColor = GlassColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (activeBatchSeason) {
                            ALL_SEASONS_KEY -> "Batch Download All Seasons"
                            0 -> "Batch Download Specials"
                            else -> "Batch Download Season $activeBatchSeason"
                        },
                        color = GlassColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(seriesTitle, color = GlassColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (fetchTotalCount > 0 && fetchDoneCount < fetchTotalCount) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        CircularProgressIndicator(color = GlassColors.AccentCyan, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Finding sources $fetchDoneCount/$fetchTotalCount",
                            color = GlassColors.AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            if (seasons.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item(key = "batch_s_all", contentType = "batch_season_chip") {
                        val isSel = activeBatchSeason == ALL_SEASONS_KEY
                        Surface(
                            onClick = {
                                activeBatchSeason = ALL_SEASONS_KEY
                                manualOverrides = emptyMap()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSel) PlayerDesignTokens.AmberTint else GlassColors.GlassFill,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) PlayerDesignTokens.Amber else GlassColors.GlassBorder),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "All Seasons (${seasons.size})",
                                    color = if (isSel) PlayerDesignTokens.Amber else GlassColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    itemsIndexed(
                        items = seasons,
                        key = { idx, s -> "batch_s_${idx}_${s.seasonNumber}" },
                        contentType = { _, _ -> "batch_season_chip" },
                    ) { _, s ->
                        val isSel = activeBatchSeason == s.seasonNumber
                        val sLabel = s.name?.takeIf { it.isNotBlank() }
                            ?: if (s.seasonNumber == 0) "Specials" else "Season ${s.seasonNumber}"
                        Surface(
                            onClick = {
                                activeBatchSeason = s.seasonNumber
                                manualOverrides = emptyMap()
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSel) GlassColors.Accent.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) GlassColors.Accent else GlassColors.GlassBorder),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = sLabel,
                                    color = if (isSel) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // Shared Step 1 (Quality) -> Step 2 (Size Range for Quality) -> Step 3 (Language) + Save To chip
            QualitySizeLangPicker(
                selectedQuality = selectedQuality,
                selectedLang = selectedLang,
                sizeRangeSpec = sizeRangeSpec,
                isSeries = true,
                onQualitySelected = { nextQ, nextSpec ->
                    selectedQuality = nextQ
                    sizeRangeSpec = nextSpec
                    manualOverrides = emptyMap()
                    PrefsStore.setDownloadQuality(nextQ)
                },
                onSizeRangeChanged = { nextSpec ->
                    sizeRangeSpec = nextSpec
                    manualOverrides = emptyMap()
                },
                onLangSelected = { nextLang ->
                    selectedLang = nextLang
                    manualOverrides = emptyMap()
                    PrefsStore.setDownloadAudio(nextLang)
                },
                inRangeCount = previewPlan.inRangeCount,
                outRangeCount = previewPlan.outRangeCount,
                qualityWarning = previewPlan.items.firstNotNullOfOrNull { it.qualityWarning },
                showSaveToChip = true,
                saveLocationSummary = saveSummary,
                isSaveLocationUnavailable = unavailLoc != null,
                onOpenSaveLocationPicker = { showSaveLocDialog = true },
            )

            // Live Summary + Select All / Clear Row
            val lowStorage = batchSpaceErr != null || unavailLoc != null
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = 8.dp,
                borderColor = if (lowStorage) PlayerDesignTokens.Danger else GlassColors.GlassBorder,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val totalStr = DownloadEngine.formatReadableBytes(estTotalBytes)
                        val freeStr = availLoc?.let { DownloadEngine.formatReadableBytes(it.freeBytes) } ?: "Unavailable"
                        Text(
                            text = "Est. total: $totalStr • Free (${availLoc?.displayLabel ?: "storage"}): $freeStr",
                            color = if (lowStorage) PlayerDesignTokens.Danger else GlassColors.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (lowStorage) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (selectedEpisodeIds.size == batchEpisodes.size) "Unselect All" else "Select All",
                            color = GlassColors.AccentHover,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                selectedEpisodeIds = if (selectedEpisodeIds.size == batchEpisodes.size) {
                                    emptySet()
                                } else {
                                    batchEpisodes.map { it.id }.toSet()
                                }
                            },
                        )
                    }
                    if (unavailLoc != null) {
                        Text(unavailLoc.reason, color = PlayerDesignTokens.Danger, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    } else if (batchSpaceErr != null) {
                        Text(batchSpaceErr, color = PlayerDesignTokens.Danger, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    } else if (!previewPlan.warningMessage.isNullOrBlank()) {
                        Text(previewPlan.warningMessage, color = PlayerDesignTokens.Amber, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (!previewPlan.nextBestQuality.isNullOrBlank()) {
                val altQ = previewPlan.nextBestQuality
                Surface(
                    onClick = {
                        val nextSpec = PrefsStore.getSizeRangeSpec(altQ, isSeries = true)
                        selectedQuality = altQ
                        sizeRangeSpec = nextSpec
                        manualOverrides = emptyMap()
                        PrefsStore.setDownloadQuality(altQ)
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = PlayerDesignTokens.AmberTint,
                    border = androidx.compose.foundation.BorderStroke(1.dp, PlayerDesignTokens.Amber),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "No $selectedQuality sources found — Tap to switch to $altQ",
                        color = PlayerDesignTokens.Amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }

            // Scrollable Episodes Plan List
            if (isLoadingBatchEpisodes) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = GlassColors.Accent)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.height(165.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    items(
                        items = effectiveItems,
                        key = { "plan_ep_${it.episode.seasonNumber}_${it.episode.episodeNumber}_${it.episode.id}" },
                        contentType = { "batch_ep_row" },
                    ) { epPlan ->
                        val ep = epPlan.episode
                        val isChecked = selectedEpisodeIds.contains(ep.id)
                        val fetchInfo = fetchInfoMap[ep.id]
                        val fetchState = fetchInfo?.state ?: EpisodeFetchState.IDLE
                        val isLoadingThis = fetchState == EpisodeFetchState.LOADING || fetchState == EpisodeFetchState.IDLE
                        val isWaitingSlow = fetchState == EpisodeFetchState.WAITING_SLOW

                        val badgeColor = when {
                            isWaitingSlow -> PlayerDesignTokens.Amber
                            isLoadingThis -> GlassColors.AccentCyan
                            epPlan.status == EpisodePlanStatus.READY -> Color(0xFF10B981)
                            epPlan.status == EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE -> PlayerDesignTokens.Amber
                            epPlan.status == EpisodePlanStatus.SKIPPED_STRICT_RANGE ||
                                epPlan.status == EpisodePlanStatus.NO_DOWNLOADABLE_SOURCE ||
                                epPlan.status == EpisodePlanStatus.LOAD_FAILED -> PlayerDesignTokens.Danger
                            else -> GlassColors.TextTertiary
                        }
                        Surface(
                            onClick = {
                                if (epPlan.allCandidates.isNotEmpty()) {
                                    candidatePickerPlan = epPlan
                                } else {
                                    selectedEpisodeIds = if (isChecked) selectedEpisodeIds - ep.id else selectedEpisodeIds + ep.id
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isChecked) GlassColors.SurfaceVariant else GlassColors.Surface,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isChecked) GlassColors.Accent else GlassColors.GlassBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { chk ->
                                        selectedEpisodeIds = if (chk) selectedEpisodeIds + ep.id else selectedEpisodeIds - ep.id
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = GlassColors.Accent, checkmarkColor = GlassColors.Black, uncheckedColor = GlassColors.TextTertiary),
                                    modifier = Modifier.size(24.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "S${ep.seasonNumber}E${ep.episodeNumber}: ${ep.name.ifBlank { "Episode ${ep.episodeNumber}" }}",
                                            color = GlassColors.TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (isLoadingThis) {
                                            CircularProgressIndicator(
                                                color = GlassColors.AccentCyan,
                                                modifier = Modifier.size(13.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            val st = epPlan.chosenStream
                                            val badgeText = when {
                                                isWaitingSlow -> "Slow addons…"
                                                st != null -> listOfNotNull(
                                                    st.qualityBadge,
                                                    if (epPlan.sizeBytes > 0L) DownloadEngine.formatReadableBytes(epPlan.sizeBytes) else "Size?",
                                                ).joinToString(" ")
                                                fetchState == EpisodeFetchState.TIMEOUT -> "Timeout"
                                                fetchState == EpisodeFetchState.ERROR -> "Error"
                                                fetchState == EpisodeFetchState.EMPTY -> "Empty"
                                                else -> "Skipped"
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(badgeColor.copy(alpha = 0.2f))
                                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = badgeText,
                                                    color = badgeColor,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                    }

                                    val chosen = epPlan.chosenStream
                                    val metaDetailLine = if (chosen != null) {
                                        listOfNotNull(
                                            chosen.serverLabel.takeIf { it.isNotBlank() },
                                            epPlan.sourceType.takeIf { it.isNotBlank() },
                                            chosen.languageLabel.takeIf { it.isNotBlank() && !it.equals("Unknown", true) },
                                        ).joinToString(" • ")
                                    } else null

                                    if (!metaDetailLine.isNullOrBlank()) {
                                        Text(
                                            text = metaDetailLine,
                                            color = GlassColors.TextSecondary,
                                            fontSize = 9.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    val subLine = when {
                                        isWaitingSlow -> "waiting for slow addons (${fetchInfo?.streams?.size ?: 0} found so far)"
                                        isLoadingThis -> "Finding sources..."
                                        !epPlan.qualityWarning.isNullOrBlank() -> epPlan.qualityWarning
                                        !epPlan.sourceFamilyNote.isNullOrBlank() -> "${epPlan.reason} • ${epPlan.sourceFamilyNote}"
                                        else -> epPlan.reason
                                    }
                                    Text(
                                        text = subLine + if (epPlan.allCandidates.size > 1) " • Tap to change" else "",
                                        color = if (isWaitingSlow || !epPlan.qualityWarning.isNullOrBlank()) PlayerDesignTokens.Amber else GlassColors.TextTertiary,
                                        fontSize = 9.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (fetchState == EpisodeFetchState.LOADED ||
                                    fetchState == EpisodeFetchState.EMPTY ||
                                    fetchState == EpisodeFetchState.TIMEOUT ||
                                    fetchState == EpisodeFetchState.ERROR ||
                                    fetchState == EpisodeFetchState.WAITING_SLOW
                                ) {
                                    Surface(
                                        onClick = {
                                            val next = fetchInfoMap.toMutableMap()
                                            next[ep.id] = EpisodeFetchInfo(EpisodeFetchState.LOADING)
                                            fetchInfoMap = next
                                            coroutineScope.launch {
                                                val retried = onFetchEpisodeSources(listOf(ep)) { epId, info, _, _ ->
                                                    val upd = fetchInfoMap.toMutableMap()
                                                    upd[epId] = info
                                                    fetchInfoMap = upd
                                                }
                                                if (retried.isNotEmpty()) {
                                                    val upd = fetchInfoMap.toMutableMap()
                                                    upd.putAll(retried)
                                                    fetchInfoMap = upd
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(6.dp),
                                        color = PlayerDesignTokens.AmberTint,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(Icons.Filled.Refresh, null, tint = PlayerDesignTokens.Amber, modifier = Modifier.size(11.dp))
                                            Text("Retry", color = PlayerDesignTokens.Amber, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Start Batch Download Button (always queues ALL ticked episodes, even those still loading)
            AccentPillButton(
                onClick = {
                    val toDownload = batchEpisodes.filter { selectedEpisodeIds.contains(it.id) }
                    if (unavailLoc != null) {
                        DownloadManager.notifyLocationError(unavailLoc.reason)
                        showSaveLocDialog = true
                        return@AccentPillButton
                    }
                    if (toDownload.isNotEmpty()) {
                        android.widget.Toast.makeText(
                            context,
                            "Queueing ${toDownload.size} episodes for download...",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                        val effectiveMap = streamsByEpisode.toMutableMap()
                        manualOverrides.forEach { (epId, over) ->
                            effectiveMap[epId] = listOf(over) + effectiveMap[epId].orEmpty().filterNot { it.playableUrl == over.playableUrl }
                        }
                        onStartBatchDownload(
                            toDownload,
                            selectedQuality,
                            selectedLang,
                            sizeRangeSpec,
                            effectiveMap,
                            fetchInfoMap,
                            availLoc?.type ?: SaveLocationType.fromPref(savedLocTypeRaw),
                            availLoc?.treeUriString ?: savedTreeUriRaw.takeIf { it.isNotBlank() },
                        )
                        onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = selectedEpisodeIds.isNotEmpty() && !isLoadingBatchEpisodes,
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.FileDownload, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    val totalBadge = if (estTotalBytes > 0L) " (${DownloadEngine.formatReadableBytes(estTotalBytes)})" else ""
                    Text(
                        text = "Download ${selectedEpisodeIds.size} Episodes$totalBadge",
                        color = GlassColors.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }

    val editingEpPlan = candidatePickerPlan
    if (editingEpPlan != null) {
        val ep = editingEpPlan.episode
        AlertDialog(
            onDismissRequest = { candidatePickerPlan = null },
            containerColor = GlassColors.Surface,
            titleContentColor = GlassColors.TextPrimary,
            textContentColor = GlassColors.TextSecondary,
            title = {
                Text(
                    text = "Choose Source • S${ep.seasonNumber}E${ep.episodeNumber}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier.height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(
                        items = editingEpPlan.allCandidates,
                        key = { idx, cand -> "cand_${idx}_${cand.addonId}_${cand.playableUrl}" },
                        contentType = { _, _ -> "cand_row" },
                    ) { _, cand ->
                        val sz = DownloadEngine.extractStreamSizeBytes(cand)
                        val isSel = cand.playableUrl == editingEpPlan.chosenStream?.playableUrl
                        val inR = SizeRangeReducer.isStreamInRange(cand, sizeRangeSpec, isSeries = true, sizeBytes = sz)
                        val srcType = BatchSelectionPlanner.detectSourceType("${cand.serverLabel} ${cand.detailsLine} ${cand.playableUrl}")
                        Surface(
                            onClick = {
                                val next = manualOverrides.toMutableMap()
                                next[ep.id] = cand
                                manualOverrides = next
                                candidatePickerPlan = null
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) GlassColors.Accent.copy(alpha = 0.22f) else GlassColors.SurfaceVariant,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) GlassColors.Accent else GlassColors.GlassBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "${cand.serverLabel} ($srcType)",
                                        color = GlassColors.TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${cand.qualityBadge} • ${if (sz > 0L) DownloadEngine.formatReadableBytes(sz) else "Unknown"}",
                                        color = if (inR) GlassColors.AccentCyan else PlayerDesignTokens.Amber,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Text(
                                    text = listOfNotNull(
                                        cand.languageLabel.takeIf { it.isNotBlank() && !it.equals("Unknown", true) },
                                        if (!inR) "Outside range" else null,
                                        cand.detailsLine,
                                    ).joinToString(" • "),
                                    color = GlassColors.TextTertiary,
                                    fontSize = 9.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { candidatePickerPlan = null }) {
                    Text("Close", color = GlassColors.AccentCyan)
                }
            },
        )
    }

    if (showSaveLocDialog) {
        SaveLocationPickerDialog(
            currentType = SaveLocationType.fromPref(savedLocTypeRaw),
            currentTreeUri = savedTreeUriRaw.takeIf { it.isNotBlank() },
            onDismiss = { showSaveLocDialog = false },
            onSelectLocation = { newType, newUri ->
                PrefsStore.setSaveLocation(newType.prefValue, newUri)
            },
        )
    }
}



