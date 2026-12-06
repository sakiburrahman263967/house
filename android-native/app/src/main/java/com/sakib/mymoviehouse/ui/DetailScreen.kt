package com.sakib.mymoviehouse.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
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
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.DeviceStorageInfo
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import androidx.compose.runtime.Composable

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.AzNudeImageItem
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.ui.components.AzNudeHubTab
import com.sakib.mymoviehouse.ui.components.AzNudePhotoLightboxDialog
import com.sakib.mymoviehouse.ui.components.BackendErrorCard
import com.sakib.mymoviehouse.ui.components.PosterGlassCard
import com.sakib.mymoviehouse.ui.components.ResourceStreamsBox
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.components.SpatialBrandingFooter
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
    var showSeasonBatchDownloadSheet by remember { mutableStateOf(false) }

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
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val startPlaybackGuarded: (ResolvedStream) -> Unit = { chosen ->
        val invokePlay: (ResolvedStream) -> Unit = { verified ->
            viewModel.stopTrailer()
            val titleText = buildPlayTitle(meta?.displayTitle, state.selectedEpisodeLabel)
            onPlayStream(verified, titleText, meta, state.selectedEpisodeLabel, state.subtitles, state.streams)
        }
        if (chosen.fromStaleCache && !chosen.isEmbed) {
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
                posterUrl = epOverride?.stillPath ?: meta?.poster,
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
        if (chosen.fromStaleCache && !chosen.isEmbed) {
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
    val seasonsItemIndex = 1 +
        (if (trailerDebugEnabled && !isAzNudeItem) 1 else 0) +
        (if (state.isMetaLoading && meta == null) 1 else 0) +
        (if (!state.metaError.isNullOrBlank()) 1 else 0) +
        1 + // metadata_card
        (if (meta != null && meta.safeCast.isNotEmpty()) 1 else 0)

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Backdrop Hero Banner
            item(key = "hero_banner") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(334.dp),
                ) {
                    val backdropUrl = state.azNudeDetail?.posterUrl ?: meta?.bestBackdrop
                    if (!backdropUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(backdropUrl)
                                .size(720, 480)
                                .allowRgb565(true)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .crossfade(false)
                                .build(),
                            contentDescription = meta?.displayTitle,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }

                    // Auto Trailer Inline Backdrop Overlay (kept mounted across pause/resume)
                    if (!isAzNudeItem && !state.hasTrailerEnded && (!state.trailerYtId.isNullOrBlank() || !state.trailerDirectUrl.isNullOrBlank())) {
                        YouTubeTrailerBackdrop(
                            ytId = state.trailerYtId,
                            directUrl = state.trailerDirectUrl,
                            isMuted = state.isTrailerMuted,
                            isActive = state.isTrailerPlaying,
                            onEnded = { viewModel.onTrailerEnded() },
                            onFailed = { viewModel.onTrailerError() },
                            modifier = Modifier.fillMaxSize(),
                            onStatusUpdate = { status -> viewModel.onTrailerStatusUpdate(status) },
                            onErrorCode = { code, reason -> viewModel.onTrailerErrorCode(code, reason) },
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0xFF070A12).copy(alpha = 0.40f),
                                        Color(0xFF070A12).copy(alpha = 0.58f),
                                        Color(0xFF070A12),
                                    )
                                )
                            )
                    )

                    // Top Navigation Bar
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
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text("Back", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isAzNudeItem && !state.hasTrailerEnded && (state.isTrailerPlaying || !state.trailerYtId.isNullOrBlank() || !state.trailerDirectUrl.isNullOrBlank())) {
                                GlassPillButton(onClick = { viewModel.toggleTrailerMute() }) {
                                    Icon(
                                        imageVector = if (state.isTrailerMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                                        contentDescription = if (state.isTrailerMuted) "Unmute trailer" else "Mute trailer",
                                        tint = if (state.isTrailerMuted) GlassColors.TextSecondary else GlassColors.AccentCyan,
                                        modifier = Modifier.padding(9.dp).size(18.dp),
                                    )
                                }
                            }

                            val rating = meta?.displayRating
                            if (!rating.isNullOrBlank()) {
                                GlassPillButton(onClick = {}) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(Icons.Filled.Star, null, tint = GlassColors.Gold, modifier = Modifier.size(14.dp))
                                        Text("$rating IMDb", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            GlassPillButton(onClick = { viewModel.toggleWatchlist() }) {
                                Icon(
                                    imageVector = if (state.isSavedInWatchlist) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                    contentDescription = "Watchlist",
                                    tint = if (state.isSavedInWatchlist) GlassColors.Gold else Color.White,
                                    modifier = Modifier.padding(9.dp).size(18.dp),
                                )
                            }
                        }
                    }

                    // Poster + Headline + Curated Badge + Play CTA floating at bottom of banner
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
                            val posterToShow = state.azNudeDetail?.posterUrl ?: meta?.poster
                            if (!posterToShow.isNullOrBlank()) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(posterToShow)
                                        .size(260, 390)
                                        .allowRgb565(true)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build(),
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
                                .padding(bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(PillShape)
                                    .background(GlassColors.Accent.copy(alpha = 0.22f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, null, tint = GlassColors.AccentHover, modifier = Modifier.size(12.dp))
                                    Text(
                                        "Curated by Sakibur Rahman",
                                        color = GlassColors.AccentHover,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }

                            Text(
                                text = meta?.displayTitle ?: "Loading...",
                                color = Color.White,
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

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val quickPlayStream = state.streams.firstOrNull { it.isPlayable && it.playableUrl == state.selectedStreamUrl }
                                    ?: state.streams.firstOrNull { it.isPlayable }
                                if (quickPlayStream != null) {
                                    AccentPillButton(
                                        onClick = { startPlaybackGuarded(quickPlayStream) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                            Text("Play Now", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                            Text("Select Episode", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                if (isSeriesContent) {
                                    GlassPillButton(onClick = { showSeasonBatchDownloadSheet = true }) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.FileDownload, null, tint = GlassColors.AccentHover, modifier = Modifier.size(16.dp))
                                            Text("Download Season", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                } else {
                                    GlassPillButton(onClick = { showMovieDownloadSheet = true }) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.FileDownload, null, tint = GlassColors.AccentHover, modifier = Modifier.size(16.dp))
                                            Text("Download", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }

                                val extTrailerUrl = state.trailerFallbackUrl
                                if (!isAzNudeItem && !state.isTrailerPlaying && !extTrailerUrl.isNullOrBlank()) {
                                    GlassPillButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(extTrailerUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                )
                                            }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Filled.Movie, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(15.dp))
                                            Text("Watch Trailer", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                }
            }

            if (trailerDebugEnabled && !isAzNudeItem) {
                item(key = "trailer_debug_strip") {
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
                item(key = "meta_loading") {
                    ServerWakeLoadingCard(
                        title = "Loading Title Details...",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                    )
                }
            }

            if (!state.metaError.isNullOrBlank()) {
                item(key = "meta_error") {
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
                                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Text("Play Stream Directly", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Synopsis & Genres Glass Card
            item(key = "metadata_card") {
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
                                Text("Overview", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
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
                    onOpenLightbox = { imgs, startIdx ->
                        lightboxImages = imgs
                        lightboxStartIndex = startIdx
                    },
                )
            }

            // Cast Row (tap an actor to see their filmography & bio)
            if (meta != null && meta.safeCast.isNotEmpty()) {
                item(key = "cast_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Cast & Filmography",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            itemsIndexed(
                                items = meta.safeCast.take(15),
                                key = { idx, actor -> "cast_${idx}_${actor.name}_${actor.character.orEmpty()}" },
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

            // Series Seasons & Episodes Selector (all seasons, Specials last)
            if (isSeriesContent) {
                val seasons = sortSeasonsSpecialsLast(
                    (meta?.safeSeasons.orEmpty())
                        .filter { it.episodeCount > 0 || !it.name.isNullOrBlank() || it.seasonNumber > 0 }
                        .ifEmpty {
                            listOf(Season(seasonNumber = 1, name = "Season 1"))
                        }
                )

                item(key = "series_seasons") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Seasons & Episodes",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(seasons, key = { idx, s -> "sea_${idx}_${s.seasonNumber}" }) { _, season ->
                                val selected = state.selectedSeason == season.seasonNumber
                                val label = buildString {
                                    append(season.name?.takeIf { it.isNotBlank() } ?: "Season ${season.seasonNumber}")
                                    if (season.episodeCount > 0) append(" (${season.episodeCount})")
                                }
                                if (selected) {
                                    AccentPillButton(onClick = { viewModel.selectSeason(season.seasonNumber) }) {
                                        Text(
                                            text = label,
                                            color = Color.White,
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
                        } else if (state.isEpisodesLoading) {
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
                                            val isSelectedEp = state.selectedEpisodeId == ep.id ||
                                                state.selectedEpisodeLabel?.let { lbl ->
                                                    val prefix = "S${ep.seasonNumber}E${ep.episodeNumber}"
                                                    lbl == prefix || lbl.startsWith("$prefix ") || lbl.startsWith("$prefix •")
                                                } == true
                                            if (isSelectedEp && state.streams.isNotEmpty()) {
                                                val bestStream = DownloadEngine.pickBestSourceDetailed(
                                                    streams = state.streams,
                                                    targetQuality = PrefsStore.downloadQuality.value,
                                                    targetLanguage = PrefsStore.downloadAudio.value,
                                                    isSeries = true,
                                                )?.stream
                                                    ?: state.streams.firstOrNull { it.isPlayable && it.isDownloadable && !it.isEmbed }
                                                if (bestStream != null) {
                                                    startDownloadGuarded(bestStream, ep)
                                                } else {
                                                    showMovieDownloadSheet = true
                                                }
                                            } else {
                                                viewModel.enqueueSeasonBatchDownloads(
                                                    context = context,
                                                    episodes = listOf(ep),
                                                    targetQuality = PrefsStore.downloadQuality.value,
                                                    targetLanguage = PrefsStore.downloadAudio.value,
                                                )
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "Resolving & queuing E${ep.episodeNumber}...",
                                                    android.widget.Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                    )

                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "No episodes loaded for Season $activeSeason",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 12.sp,
                                )
                                GlassPillButton(onClick = { viewModel.selectSeason(activeSeason) }) {
                                    Text(
                                        text = "Retry",
                                        color = GlassColors.AccentHover,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // MovieBox & External Subtitles Picker Summary
            if (state.subtitles.isNotEmpty()) {
                item(key = "subtitles_summary") {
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
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(state.subtitles, key = { idx, sub -> "sub_${idx}_${sub.id}_${sub.url}" }) { _, sub ->
                                val isSel = state.selectedSubtitle?.url == sub.url
                                GlassPillButton(
                                    onClick = { viewModel.selectSubtitle(sub) },
                                    containerColor = if (isSel) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                                    borderColor = if (isSel) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        text = "${sub.name} (${sub.lang.uppercase()})",
                                        color = if (isSel) Color.White else GlassColors.TextSecondary,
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
            item(key = "resource_streams_section") {
                val visibleStreams = remember(state.streams, state.selectedAddonFilterId) {
                    if (state.selectedAddonFilterId.isNullOrBlank()) {
                        state.streams
                    } else {
                        state.streams.filter {
                            it.addonId.equals(state.selectedAddonFilterId, true) ||
                                it.addonLabel.contains(state.selectedAddonFilterId.orEmpty(), true)
                        }
                    }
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
                                        color = Color.White,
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
                            viewModel.stopTrailer()
                            val titleText = buildPlayTitle(meta?.displayTitle, state.selectedEpisodeLabel)
                            onPlayStream(stream, titleText, meta, state.selectedEpisodeLabel, state.subtitles, state.streams)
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
                    )
                }
            }

            // More Like This
            if (state.similar.isNotEmpty()) {
                item(key = "similar_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "More Like This",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(state.similar, key = { idx, sim -> "sim_${idx}_${sim.id}" }) { _, sim ->
                                PosterGlassCard(meta = sim, onClick = { onMovieClick(sim) })
                            }
                        }
                    }
                }
            }

            item(key = "detail_footer") {
                SpatialBrandingFooter(modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
    }

    // Addon Sources Filter Modal Bottom Sheet
    if (state.showAddonFilterModal) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.closeAddonFilterModal() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF0C1222),
            contentColor = Color.White,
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
                    Text("Filter Addon Sources", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    GlassPillButton(onClick = { viewModel.closeAddonFilterModal() }) {
                        Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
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
                            Text("All Sources", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("${state.streams.size} total streams available", color = GlassColors.TextTertiary, fontSize = 11.sp)
                        }
                        if (isAll) {
                            Icon(Icons.Filled.CheckCircle, null, tint = GlassColors.AccentCyan)
                        }
                    }
                }

                // Individual addon rows
                val uniqueAddons = state.addonStatuses.ifEmpty {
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

                LazyColumn(
                    modifier = Modifier.height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    itemsIndexed(uniqueAddons, key = { idx, st -> "modal_${idx}_${st.id}" }) { _, status ->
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
                                    Text(status.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
            containerColor = Color(0xFF0C1222),
            contentColor = Color.White,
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
                                AsyncImage(
                                    model = photo,
                                    contentDescription = actor.name,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Icon(Icons.Filled.Person, null, tint = GlassColors.TextSecondary)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(actor.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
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
                        Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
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
                            gridItemsIndexed(castItems, key = { idx, it -> "ac_${idx}_${it.id}" }) { _, creditItem ->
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
        val isSeriesSheet = meta?.type == "series" || meta?.type == "tv"
        MovieDownloadBottomSheet(
            movieTitle = meta?.displayTitle ?: "Movie",
            posterUrl = meta?.poster,
            streams = state.streams,
            isSeries = isSeriesSheet,
            onDismiss = { showMovieDownloadSheet = false },
            onStartDownload = { chosenStream ->
                startDownloadGuarded(chosenStream, null)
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
            streams = state.streams,
            onLoadSeasonEpisodes = { sNum -> viewModel.fetchEpisodesForBatchSeason(sNum) },
            onDismiss = { showSeasonBatchDownloadSheet = false },
            onStartBatchDownload = { selectedEps, q, lang, minGb, maxGb, strict ->
                viewModel.enqueueSeasonBatchDownloads(
                    context = context,
                    episodes = selectedEps,
                    targetQuality = q,
                    targetLanguage = lang,
                    minGb = minGb,
                    maxGb = maxGb,
                    strictSize = strict,
                )
            },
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
                color = Color.White,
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
                    Text("E${episode.episodeNumber}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
                            tint = GlassColors.AccentHover,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }


            Text(
                text = episode.name.ifBlank { "Episode ${episode.episodeNumber}" },
                color = Color.White,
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
    val cleanBase = baseTitle?.takeIf { it.isNotBlank() } ?: "My Movie House"
    return if (episodeLabel.isNullOrBlank()) cleanBase else "$cleanBase • $episodeLabel"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MovieDownloadBottomSheet(
    movieTitle: String,
    posterUrl: String?,
    streams: List<com.sakib.mymoviehouse.data.remote.ResolvedStream>,
    isSeries: Boolean = false,
    onDismiss: () -> Unit,
    onStartDownload: (com.sakib.mymoviehouse.data.remote.ResolvedStream) -> Unit,
) {
    val context = LocalContext.current
    var selectedQuality by remember { mutableStateOf(PrefsStore.downloadQuality.value.ifBlank { "1080p" }) }
    var selectedLang by remember { mutableStateOf(PrefsStore.downloadAudio.value.ifBlank { "Both" }) }
    var manualStream by remember { mutableStateOf<com.sakib.mymoviehouse.data.remote.ResolvedStream?>(null) }
    var showAllSources by remember { mutableStateOf(false) }
    var storageInfo by remember { mutableStateOf<DeviceStorageInfo?>(null) }
    var probedAutoPick by remember { mutableStateOf<DownloadEngine.AutoPickResult?>(null) }

    val immediateAutoPick = remember(streams, selectedQuality, selectedLang, isSeries) {
        DownloadEngine.pickBestSourceDetailed(streams, selectedQuality, selectedLang, isSeries = isSeries)
    }
    LaunchedEffect(streams, selectedQuality, selectedLang, isSeries) {
        probedAutoPick = null
        storageInfo = runCatching { DownloadManager.getStorageInfo(context) }.getOrNull()
        val hasUnknownSize = immediateAutoPick != null && immediateAutoPick.estimatedBytes <= 0L
        if (hasUnknownSize) {
            probedAutoPick = runCatching {
                DownloadEngine.pickBestSourceWithSizeFallback(streams, selectedQuality, selectedLang, isSeries = isSeries)
            }.getOrNull()
        }
    }

    val effectiveAutoPick = probedAutoPick ?: immediateAutoPick
    val activeStream = manualStream ?: effectiveAutoPick?.stream
    val activeEstBytes = remember(activeStream, effectiveAutoPick) {
        if (manualStream != null) {
            DownloadEngine.extractStreamSizeBytes(manualStream!!)
        } else {
            effectiveAutoPick?.estimatedBytes ?: 0L
        }
    }
    val freeBytes = storageInfo?.freeBytes ?: -1L
    val isLowStorage = activeEstBytes > 0L && freeBytes > 0L && activeEstBytes > freeBytes

    val availableQualities = remember(streams) {
        val list = mutableListOf<String>()
        if (streams.any { it.qualityBadge.contains("4K", true) || it.qualityBadge.contains("2160", true) }) list.add("4K")
        if (streams.any { it.qualityBadge.contains("1080", true) || it.qualityBadge.contains("FHD", true) }) list.add("1080p")
        if (streams.any { it.qualityBadge.contains("720", true) || it.qualityBadge.contains("HD", true) }) list.add("720p")
        if (streams.any { it.qualityBadge.contains("480", true) || it.qualityBadge.contains("SD", true) }) list.add("480p")
        if (list.isEmpty()) list.add("1080p")
        list
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(if (isSeries) "Download Episode" else "Download Movie", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(movieTitle, color = GlassColors.TextSecondary, fontSize = 13.sp)

            // Quality Chips
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Quality", color = GlassColors.TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(availableQualities) { q ->
                        val isSel = selectedQuality.equals(q, ignoreCase = true)
                        val sampleStream = streams.firstOrNull { it.qualityBadge.contains(q, true) }
                        val sizeText = sampleStream?.sizeBadge?.let { " • $it" }.orEmpty()
                        Surface(
                            onClick = {
                                selectedQuality = q
                                manualStream = null
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSel) PlayerDesignTokens.AmberTint else GlassColors.GlassFill,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) PlayerDesignTokens.Amber else GlassColors.GlassBorder),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("$q$sizeText", color = if (isSel) PlayerDesignTokens.Amber else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Language Chips: Hindi / English / Both
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Audio Language", color = GlassColors.TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Both", "Hindi", "English")) { lang ->
                        val isSel = selectedLang.equals(lang, ignoreCase = true)
                        Surface(
                            onClick = {
                                selectedLang = lang
                                manualStream = null
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSel) GlassColors.Accent.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) GlassColors.Accent else GlassColors.GlassBorder),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(lang, color = if (isSel) Color.White else GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Auto-picked source card (tap to change source)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Selected Source", color = GlassColors.TextTertiary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (activeStream != null) {
                    val maskedHost = DownloadEngine.maskHostName(activeStream.playableUrl)
                    val isDirty = manualStream?.let { DownloadEngine.isDirtyStream(it) } ?: (effectiveAutoPick?.isDirtyFallback == true)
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
                                            color = Color.White,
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
                                            Text(activeStream.qualityBadge, color = PlayerDesignTokens.Amber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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

                            if (manualStream == null && effectiveAutoPick != null) {
                                Text(
                                    text = "Auto-pick: ${effectiveAutoPick.reason}",
                                    color = if (isDirty) PlayerDesignTokens.Amber else GlassColors.AccentCyan,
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

                    // Size vs Device Free Storage line
                    if (freeBytes > 0L) {
                        val sizeText = if (activeEstBytes > 0L) DownloadEngine.formatReadableBytes(activeEstBytes) else "Unknown size"
                        Text(
                            text = if (isLowStorage) {
                                "Warning: File ($sizeText) exceeds free space (${DownloadEngine.formatReadableBytes(freeBytes)})!"
                            } else {
                                "Estimated: $sizeText • Device Free Space: ${DownloadEngine.formatReadableBytes(freeBytes)}"
                            },
                            color = if (isLowStorage) PlayerDesignTokens.Danger else GlassColors.TextTertiary,
                            fontSize = 11.sp,
                            fontWeight = if (isLowStorage) FontWeight.Bold else FontWeight.Normal,
                        )
                    }

                    if (showAllSources) {
                        LazyColumn(
                            modifier = Modifier.height(140.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(streams.filter { it.isPlayable && it.isDownloadable && !it.isEmbed }) { altStream ->
                                val isAltSel = altStream.playableUrl == activeStream.playableUrl
                                Surface(
                                    onClick = {
                                        manualStream = altStream
                                        showAllSources = false
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isAltSel) GlassColors.Accent.copy(alpha = 0.2f) else Color(0xFF131D32),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, if (isAltSel) GlassColors.Accent else GlassColors.GlassBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(altStream.serverLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text(altStream.detailsLine, color = GlassColors.TextTertiary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(altStream.qualityBadge, color = PlayerDesignTokens.Amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val emptyMsg = if (streams.any { it.isPlayable && (it.isHls || it.isEmbed) }) {
                        "No downloadable MP4 sources found (HLS/Embed streams cannot be direct-downloaded)."
                    } else {
                        "No downloadable sources found."
                    }
                    Text(emptyMsg, color = PlayerDesignTokens.Danger, fontSize = 12.sp)
                }
            }

            // Start Download Button
            AccentPillButton(
                onClick = {
                    if (activeStream != null) {
                        onStartDownload(activeStream)
                        onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = activeStream != null,
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.FileDownload, null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("Start Download", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeasonBatchDownloadSheet(
    seriesTitle: String,
    seasons: List<com.sakib.mymoviehouse.data.model.Season>,
    currentSeason: Int?,
    episodes: List<com.sakib.mymoviehouse.data.model.Episode>,
    streams: List<com.sakib.mymoviehouse.data.remote.ResolvedStream>,
    onLoadSeasonEpisodes: suspend (Int) -> List<com.sakib.mymoviehouse.data.model.Episode>,
    onDismiss: () -> Unit,
    onStartBatchDownload: (List<com.sakib.mymoviehouse.data.model.Episode>, String, String, Double, Double, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var activeBatchSeason by remember(seasons, currentSeason) {
        mutableIntStateOf(
            currentSeason
                ?: seasons.firstOrNull { it.seasonNumber > 0 }?.seasonNumber
                ?: seasons.firstOrNull()?.seasonNumber
                ?: 1
        )
    }
    var batchEpisodes by remember(activeBatchSeason, currentSeason, episodes) {
        mutableStateOf(
            if (activeBatchSeason == currentSeason && episodes.isNotEmpty()) episodes else emptyList()
        )
    }
    var isLoadingBatchEpisodes by remember { mutableStateOf(false) }
    var selectedEpisodeIds by remember(batchEpisodes) { mutableStateOf(batchEpisodes.map { it.id }.toSet()) }
    var selectedQuality by remember { mutableStateOf(PrefsStore.downloadQuality.value.ifBlank { "1080p" }) }
    var selectedLang by remember { mutableStateOf(PrefsStore.downloadAudio.value.ifBlank { "Both" }) }
    
    // Size range state (GB)
    var minGbStr by remember { mutableStateOf("0.7") }
    var maxGbStr by remember { mutableStateOf("3.0") }
    var strictSize by remember { mutableStateOf(false) }
    var storageInfo by remember { mutableStateOf<DeviceStorageInfo?>(null) }

    LaunchedEffect(Unit) {
        storageInfo = runCatching { DownloadManager.getStorageInfo(context) }.getOrNull()
    }

    LaunchedEffect(activeBatchSeason, currentSeason, episodes) {
        if (activeBatchSeason == currentSeason && episodes.isNotEmpty()) {
            batchEpisodes = episodes
            isLoadingBatchEpisodes = false
        } else {
            isLoadingBatchEpisodes = true
            batchEpisodes = runCatching { onLoadSeasonEpisodes(activeBatchSeason) }.getOrDefault(emptyList())
            selectedEpisodeIds = batchEpisodes.map { it.id }.toSet()
            isLoadingBatchEpisodes = false
        }
    }

    val minGb = minGbStr.toDoubleOrNull() ?: 0.7
    val maxGb = maxGbStr.toDoubleOrNull() ?: 3.0
    val sizeRange = BatchPlanner.SizeRange(minGb, maxGb)

    // Pre-plan preview for sheet summary
    val previewPlan = remember(batchEpisodes, streams, selectedQuality, selectedLang, minGb, maxGb, strictSize) {
        val dummyStreamsMap = batchEpisodes.associate { it.id to streams }
        BatchPlanner.planBatch(
            episodes = batchEpisodes,
            streamsByEpisodeId = dummyStreamsMap,
            targetQuality = selectedQuality,
            targetLanguage = selectedLang,
            sizeRange = sizeRange,
            strictSize = strictSize,
        )
    }

    val freeBytes = storageInfo?.freeBytes ?: -1L
    val estTotalBytes = previewPlan.totalEstimatedBytes
    val isLowStorage = estTotalBytes > 0L && freeBytes > 0L && estTotalBytes > freeBytes

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (activeBatchSeason == 0) "Batch Download Specials" else "Batch Download Season $activeBatchSeason",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(seriesTitle, color = GlassColors.TextSecondary, fontSize = 12.sp)

            if (seasons.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(seasons, key = { idx, s -> "batch_s_${idx}_${s.seasonNumber}" }) { _, s ->
                        val isSel = activeBatchSeason == s.seasonNumber
                        val sLabel = s.name?.takeIf { it.isNotBlank() }
                            ?: if (s.seasonNumber == 0) "Specials" else "Season ${s.seasonNumber}"
                        Surface(
                            onClick = { activeBatchSeason = s.seasonNumber },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSel) GlassColors.Accent.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) GlassColors.Accent else GlassColors.GlassBorder),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = sLabel,
                                    color = if (isSel) Color.White else GlassColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // Quality Preferences
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("4K", "1080p", "720p", "480p").forEach { q ->
                    val isSel = selectedQuality.equals(q, ignoreCase = true)
                    Surface(
                        onClick = { selectedQuality = q },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSel) PlayerDesignTokens.AmberTint else GlassColors.GlassFill,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) PlayerDesignTokens.Amber else GlassColors.GlassBorder),
                        modifier = Modifier.weight(1f).height(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(q, color = if (isSel) PlayerDesignTokens.Amber else Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Language Preferences
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("Both", "Hindi", "English").forEach { lang ->
                    val isSel = selectedLang.equals(lang, ignoreCase = true)
                    Surface(
                        onClick = { selectedLang = lang },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSel) GlassColors.Accent.copy(alpha = 0.25f) else GlassColors.GlassFill,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) GlassColors.Accent else GlassColors.GlassBorder),
                        modifier = Modifier.weight(1f).height(30.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(lang, color = if (isSel) Color.White else GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Size Range Controls & Presets
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Size per Episode (GB)", color = GlassColors.TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Strict Size", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        androidx.compose.material3.Switch(
                            checked = strictSize,
                            onCheckedChange = { strictSize = it },
                            modifier = Modifier.size(32.dp, 20.dp),
                        )
                    }
                }

                // Presets
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val presets = listOf(
                        "Small 0.3-1 GB" to (0.3 to 1.0),
                        "Balanced 0.7-2 GB" to (0.7 to 2.0),
                        "Large 1-4 GB" to (1.0 to 4.0),
                        "Max Quality 2-10 GB" to (2.0 to 10.0),
                    )
                    items(presets) { (label, rangePair) ->
                        val isSel = minGb == rangePair.first && maxGb == rangePair.second
                        Surface(
                            onClick = {
                                minGbStr = rangePair.first.toString()
                                maxGbStr = rangePair.second.toString()
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSel) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (isSel) GlassColors.AccentCyan else GlassColors.GlassBorder),
                        ) {
                            Text(
                                text = label,
                                color = if (isSel) Color.White else GlassColors.TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = minGbStr,
                        onValueChange = { minGbStr = it },
                        label = { Text("Min GB", fontSize = 9.sp) },
                        modifier = Modifier.weight(1f).height(50.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Color.White),
                    )
                    OutlinedTextField(
                        value = maxGbStr,
                        onValueChange = { maxGbStr = it },
                        label = { Text("Max GB", fontSize = 9.sp) },
                        modifier = Modifier.weight(1f).height(50.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Color.White),
                    )
                }
            }

            // Live Summary Card
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentPadding = 8.dp,
                borderColor = if (isLowStorage || previewPlan.sizeVarianceWarning) PlayerDesignTokens.Danger else GlassColors.GlassBorder,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Matches: ${previewPlan.inRangeCount} in range, ${previewPlan.outRangeCount} outside, ${previewPlan.skippedCount} skipped",
                        color = GlassColors.AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val totalStr = DownloadEngine.formatReadableBytes(estTotalBytes)
                    val freeStr = if (freeBytes > 0L) DownloadEngine.formatReadableBytes(freeBytes) else "Checking..."
                    Text(
                        text = "Est. total: $totalStr • Free: $freeStr",
                        color = if (isLowStorage) PlayerDesignTokens.Danger else GlassColors.TextTertiary,
                        fontSize = 10.sp,
                    )
                    if (!previewPlan.warningMessage.isNullOrBlank()) {
                        Text(previewPlan.warningMessage!!, color = PlayerDesignTokens.Amber, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Scrollable Episodes Plan List
            if (isLoadingBatchEpisodes) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = GlassColors.Accent)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.height(140.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    items(previewPlan.items, key = { "plan_ep_${it.episode.id}_${it.episode.episodeNumber}" }) { epPlan ->
                        val isChecked = selectedEpisodeIds.contains(epPlan.episode.id)
                        val badgeColor = when (epPlan.status) {
                            EpisodePlanStatus.READY -> Color(0xFF10B981)
                            EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE -> PlayerDesignTokens.Amber
                            EpisodePlanStatus.SKIPPED_STRICT_RANGE, EpisodePlanStatus.NO_DOWNLOADABLE_SOURCE -> PlayerDesignTokens.Danger
                            EpisodePlanStatus.LOAD_FAILED -> GlassColors.TextTertiary
                        }
                        Surface(
                            onClick = {
                                selectedEpisodeIds = if (isChecked) selectedEpisodeIds - epPlan.episode.id else selectedEpisodeIds + epPlan.episode.id
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isChecked) Color(0xFF131D32) else Color(0xFF0B1020),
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
                                        selectedEpisodeIds = if (chk) selectedEpisodeIds + epPlan.episode.id else selectedEpisodeIds - epPlan.episode.id
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = GlassColors.Accent, uncheckedColor = GlassColors.TextTertiary),
                                    modifier = Modifier.size(24.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "E${epPlan.episode.episodeNumber}: ${epPlan.episode.name.ifBlank { "Episode ${epPlan.episode.episodeNumber}" }}",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(badgeColor.copy(alpha = 0.2f))
                                                .padding(horizontal = 5.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = if (epPlan.sizeBytes > 0L) DownloadEngine.formatReadableBytes(epPlan.sizeBytes) else "No size",
                                                color = badgeColor,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                    Text(
                                        text = epPlan.reason,
                                        color = GlassColors.TextTertiary,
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

            // Start Batch Download Button
            AccentPillButton(
                onClick = {
                    val toDownload = batchEpisodes.filter { selectedEpisodeIds.contains(it.id) }
                    if (toDownload.isNotEmpty()) {
                        onStartBatchDownload(toDownload, selectedQuality, selectedLang, minGb, maxGb, strictSize)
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
                    Icon(Icons.Filled.FileDownload, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Download ${selectedEpisodeIds.size} Episodes (${DownloadEngine.formatReadableBytes(estTotalBytes)})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}


