package com.sakib.mymoviehouse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.gson.Gson
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.MediaFileInspector
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.ui.AddonsScreen
import com.sakib.mymoviehouse.ui.DownloadsScreen
import com.sakib.mymoviehouse.ui.DUMMY_VIDEO_URL
import com.sakib.mymoviehouse.ui.DetailScreen
import com.sakib.mymoviehouse.ui.HomeScreen
import com.sakib.mymoviehouse.ui.ImageViewerScreen
import com.sakib.mymoviehouse.ui.LiveTvScreen
import com.sakib.mymoviehouse.ui.SearchScreen
import com.sakib.mymoviehouse.ui.SettingsScreen
import com.sakib.mymoviehouse.ui.SnifferBrowserScreen
import com.sakib.mymoviehouse.ui.VideoPlayerScreen
import com.sakib.mymoviehouse.ui.isImageDownloadItem
import com.sakib.mymoviehouse.ui.components.AppNavTab
import com.sakib.mymoviehouse.ui.components.LiquidGlassBottomBar
import com.sakib.mymoviehouse.ui.components.LivePipSession
import com.sakib.mymoviehouse.ui.components.LiveTvPipOverlay
import com.sakib.mymoviehouse.ui.theme.BlurEffectLifecycle
import com.sakib.mymoviehouse.ui.theme.LiquidGlassBackground
import com.sakib.mymoviehouse.ui.theme.LiquidGlassTheme
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.viewmodel.AddonsTab
import com.sakib.mymoviehouse.viewmodel.HomeViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        AppStartupCoordinator.startCoreStorageInit(applicationContext)

        enableEdgeToEdge()
        enableHighRefreshRate120Hz()
        setContent {
            LiquidGlassTheme {
                BlurEffectLifecycle()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val notifLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission(),
                    ) { granted ->
                        AppLogger.dl("POST_NOTIFICATIONS permission result granted=$granted")
                    }
                    LaunchedEffect(Unit) {
                        val granted = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            AppLogger.dl("Requesting runtime POST_NOTIFICATIONS permission on API ${Build.VERSION.SDK_INT}")
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route

                val homeViewModel: HomeViewModel = viewModel()
                val previewCache = remember { mutableMapOf<String, Meta>() }
                var liveChannelQueue by remember { mutableStateOf<List<IptvChannel>>(emptyList()) }
                var liveChannelIndex by remember { mutableIntStateOf(0) }
                var livePipSession by remember { mutableStateOf<LivePipSession?>(null) }
                var requestedAddonsTab by remember { mutableStateOf<AddonsTab?>(null) }
                var currentPlayerSubtitles by remember { mutableStateOf<List<SubtitleTrack>>(emptyList()) }
                var currentPlayerStreams by remember { mutableStateOf<List<ResolvedStream>>(emptyList()) }

                val navigateToDetail: (Meta) -> Unit = { movie ->
                    val type = movie.type.ifBlank { "movie" }
                    val id = movie.id.ifBlank { "" }
                    if (id.isNotBlank()) {
                        val normalized = movie.withNormalizedFallbackFields()
                        previewCache["$type:$id"] = normalized
                        previewCache[id] = normalized
                        navController.navigate(
                            "detail?type=${Uri.encode(type)}&id=${Uri.encode(id)}"
                        )
                    }
                }

                val navigateToTab: (AppNavTab) -> Unit = { tab ->
                    if (tab != AppNavTab.ADDONS) {
                        requestedAddonsTab = null
                    }
                    navController.navigate(tab.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                }

                val showBottomBar = AppNavTab.entries.any { it.route == currentRoute }
                val snackbarHostState = remember { SnackbarHostState() }
                val appNavScope = rememberCoroutineScope()
                val openImageGallery: (DownloadItemEntity) -> Unit = { item ->
                    navController.navigate("imageViewer?startId=${Uri.encode(item.id)}")
                }
                LaunchedEffect(Unit) {
                    DownloadManager.snackbarEvents.collect { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                LiquidGlassBackground(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        NavHost(
                            navController = navController,
                            startDestination = AppNavTab.HOME.route,
                            modifier = Modifier.fillMaxSize(),
                            enterTransition = {
                                fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        initialScale = 0.98f,
                                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                                    )
                            },
                            exitTransition = {
                                fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing))
                            },
                            popEnterTransition = {
                                fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                    scaleIn(
                                        initialScale = 0.98f,
                                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                                    )
                            },
                            popExitTransition = {
                                fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing))
                            },
                        ) {
                            composable(AppNavTab.HOME.route) {
                                HomeScreen(
                                    viewModel = homeViewModel,
                                    onMovieClick = navigateToDetail,
                                    onResumeProgress = { prog ->
                                        livePipSession = null
                                        currentPlayerSubtitles = emptyList()
                                        currentPlayerStreams = emptyList()
                                        val route = buildString {
                                            append("player?url=").append(Uri.encode(prog.streamUrl))
                                            append("&rawUrl=").append(Uri.encode(prog.rawUrl))
                                            append("&headers=").append(Uri.encode(prog.headersJson))
                                            append("&title=").append(Uri.encode(prog.title))
                                            append("&preferLibVlc=").append(prog.preferLibVlc)
                                            append("&live=false")
                                            append("&mediaId=").append(Uri.encode(prog.id))
                                            append("&mediaType=").append(Uri.encode(prog.type))
                                            append("&poster=").append(Uri.encode(prog.poster.orEmpty()))
                                            append("&backdrop=").append(Uri.encode(prog.backdrop.orEmpty()))
                                            append("&ep=").append(Uri.encode(prog.episodeLabel.orEmpty()))
                                            append("&resumeMs=").append(prog.positionMs)
                                        }
                                        navController.navigate(route)
                                    },
                                    onOpenSearch = { navigateToTab(AppNavTab.SEARCH) },
                                    onOpenLiveTv = { navigateToTab(AppNavTab.LIVE_TV) },
                                    onOpenSettings = { navigateToTab(AppNavTab.SETTINGS) },
                                )
                            }

                            composable(AppNavTab.SEARCH.route) {
                                SearchScreen(
                                    onMovieClick = navigateToDetail,
                                    onOpenSettings = { navigateToTab(AppNavTab.SETTINGS) },
                                )
                            }

                            composable(AppNavTab.LIVE_TV.route) {
                                LiveTvScreen(
                                    onPlayChannel = { _, queue, index ->
                                        liveChannelQueue = queue
                                        liveChannelIndex = index
                                        val preservedMute = livePipSession?.isMuted ?: false
                                        livePipSession = LivePipSession(
                                            channels = queue,
                                            currentIndex = index.coerceIn(0, (queue.size - 1).coerceAtLeast(0)),
                                            isExpanded = false,
                                            isMuted = preservedMute,
                                        )
                                    },
                                    onManagePlaylists = {
                                        requestedAddonsTab = AddonsTab.IPTV
                                        navigateToTab(AppNavTab.ADDONS)
                                    },
                                    onOpenSettings = { navigateToTab(AppNavTab.SETTINGS) },
                                )
                            }

                            composable(AppNavTab.DOWNLOADS.route) {
                                DownloadsScreen(
                                    onOpenSettings = { navigateToTab(AppNavTab.SETTINGS) },
                                    onOpenImageGallery = openImageGallery,
                                    onPlayLocalUri = { uri, displayName ->
                                        runCatching {
                                            this@MainActivity.contentResolver.takePersistableUriPermission(
                                                uri,
                                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                            )
                                        }
                                        livePipSession = null
                                        currentPlayerSubtitles = emptyList()
                                        currentPlayerStreams = emptyList()
                                        val uriStr = uri.toString()
                                        val lower = displayName.lowercase()
                                        val preferVlc = lower.endsWith(".mkv") ||
                                            lower.endsWith(".avi") ||
                                            lower.endsWith(".ts") ||
                                            lower.endsWith(".flv")
                                        val route = buildString {
                                            append("player?url=").append(Uri.encode(uriStr))
                                            append("&rawUrl=").append(Uri.encode(uriStr))
                                            append("&headers=")
                                            append("&title=").append(Uri.encode(displayName.ifBlank { "Local Video" }))
                                            append("&preferLibVlc=").append(preferVlc)
                                            append("&live=false")
                                            append("&mediaType=movie")
                                            append("&resumeMs=0")
                                        }
                                        navController.navigate(route)
                                    },
                                    onPlayDirectUrl = { directUrl, title, referer, isHls ->
                                        livePipSession = null
                                        currentPlayerSubtitles = emptyList()
                                        currentPlayerStreams = emptyList()
                                        val cleanHeadersJson = if (referer.isNotBlank()) {
                                            Gson().toJson(mapOf("Referer" to referer.trim()))
                                        } else ""
                                        val preferVlc = isHls || directUrl.contains(".mkv", ignoreCase = true) ||
                                            directUrl.contains(".ts", ignoreCase = true)
                                        val route = buildString {
                                            append("player?url=").append(Uri.encode(directUrl.trim()))
                                            append("&rawUrl=").append(Uri.encode(directUrl.trim()))
                                            append("&headers=").append(Uri.encode(cleanHeadersJson))
                                            append("&title=").append(Uri.encode(title.ifBlank { "Manual Stream" }))
                                            append("&preferLibVlc=").append(preferVlc)
                                            append("&live=false")
                                            append("&mediaType=movie")
                                            append("&resumeMs=0")
                                        }
                                        navController.navigate(route)
                                    },
                                    onPlayOffline = { item: DownloadItemEntity ->
                                        if (isImageDownloadItem(item)) {
                                            openImageGallery(item)
                                        } else {
                                            appNavScope.launch {
                                                val inspection = withContext(Dispatchers.IO) {
                                                    MediaFileInspector.inspectDownloadItem(this@MainActivity, item)
                                                }
                                                if (inspection.container.isImage) {
                                                    openImageGallery(item)
                                                    return@launch
                                                }
                                                if (!inspection.valid) {
                                                    val reason = inspection.failureReason ?: "File is not a valid video"
                                                    DownloadManager.emitSnackbar("$reason (Detected: ${inspection.container.formatLabel})")
                                                    return@launch
                                                }
                                                val playUri = item.finalUri?.takeIf { it.isNotBlank() }
                                                    ?: item.finalPath?.takeIf { it.isNotBlank() }?.let { Uri.fromFile(File(it)).toString() }
                                                    ?: Uri.fromFile(File(item.targetFilePath)).toString()
                                                val containerUp = inspection.container.formatLabel.uppercase()
                                                val preferVlc = containerUp in setOf("MKV", "AVI", "TS", "FLV") ||
                                                    playUri.endsWith(".mkv", ignoreCase = true) ||
                                                    playUri.endsWith(".avi", ignoreCase = true) ||
                                                    playUri.endsWith(".ts", ignoreCase = true)
                                                val route = buildString {
                                                    append("player?url=").append(Uri.encode(playUri))
                                                    append("&rawUrl=").append(Uri.encode(playUri))
                                                    append("&headers=")
                                                    append("&title=").append(Uri.encode(item.title))
                                                    append("&preferLibVlc=").append(preferVlc)
                                                    append("&mediaType=").append(Uri.encode(item.type))
                                                    append("&ep=").append(Uri.encode(item.episodeLabel.orEmpty()))
                                                    append("&resumeMs=").append(0)
                                                }
                                                navController.navigate(route)
                                            }
                                        }
                                    },
                                )
                            }

                            composable(
                                route = "imageViewer?startId={startId}",
                                arguments = listOf(
                                    navArgument("startId") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    },
                                ),
                            ) { entry ->
                                val startId = Uri.decode(entry.arguments?.getString("startId") ?: "")
                                ImageViewerScreen(
                                    startDownloadId = startId,
                                    onBack = { navController.popBackStack() },
                                )
                            }

                            composable(AppNavTab.ADDONS.route) {
                                AddonsScreen(
                                    initialTab = requestedAddonsTab,
                                    onOpenSettings = { navigateToTab(AppNavTab.SETTINGS) },
                                )
                            }

                            composable(AppNavTab.SETTINGS.route) {
                                SettingsScreen(
                                    onOpenLiveTv = { navigateToTab(AppNavTab.LIVE_TV) },
                                    onOpenAddons = { navigateToTab(AppNavTab.ADDONS) },
                                    onOpenSniffer = { navController.navigate("sniffer") },
                                )
                            }

                            composable("sniffer") {
                                SnifferBrowserScreen(
                                    onBack = { navController.popBackStack() },
                                    onPlayMedia = { url, mediaTitle, mediaHeaders, isHls, isEmbed ->
                                        val headers = if (mediaHeaders.isEmpty()) "" else Gson().toJson(mediaHeaders)
                                        val route = buildString {
                                            append("player?url=").append(Uri.encode(url))
                                            append("&rawUrl=").append(Uri.encode(url))
                                            append("&headers=").append(Uri.encode(headers))
                                            append("&title=").append(Uri.encode(mediaTitle))
                                            append("&preferLibVlc=").append(isHls || !isEmbed)
                                            append("&isEmbed=").append(isEmbed)
                                            append("&live=false&mediaType=movie&resumeMs=0")
                                        }
                                        navController.navigate(route)
                                    },
                                )
                            }

                            composable(
                                route = "detail?type={type}&id={id}",
                                arguments = listOf(
                                    navArgument("type") {
                                        type = NavType.StringType
                                        defaultValue = "movie"
                                    },
                                    navArgument("id") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    },
                                ),
                            ) { entry ->
                                val type = Uri.decode(entry.arguments?.getString("type") ?: "movie")
                                val id = Uri.decode(entry.arguments?.getString("id") ?: "")
                                val preview = previewCache["$type:$id"] ?: previewCache[id]

                                DetailScreen(
                                    type = type,
                                    id = id,
                                    initialPreview = preview,
                                    onBack = { navController.popBackStack() },
                                    onMovieClick = navigateToDetail,
                                    onOpenSettings = {
                                        navController.popBackStack()
                                        navigateToTab(AppNavTab.SETTINGS)
                                    },
                                    onPlayStream = { resolved, playTitle, metaObj, episodeLabel, subtitles, allStreams ->
                                        livePipSession = null
                                        currentPlayerSubtitles = subtitles
                                        currentPlayerStreams = allStreams
                                        val resolvedId = metaObj?.id?.ifBlank { id } ?: id
                                        val savedProgress = PrefsStore.getWatchProgress(resolvedId)
                                        val resumeMs = if (!resolved.isEmbed && savedProgress != null && savedProgress.episodeLabel == episodeLabel) {
                                            savedProgress.positionMs
                                        } else 0L

                                        val route = buildString {
                                            append("player?url=").append(Uri.encode(resolved.playableUrl))
                                            append("&rawUrl=").append(Uri.encode(resolved.rawUrl))
                                            append("&headers=").append(Uri.encode(resolved.headersJson))
                                            append("&title=").append(Uri.encode(playTitle))
                                            append("&preferLibVlc=").append(resolved.preferLibVlc)
                                            append("&isEmbed=").append(resolved.isEmbed)
                                            append("&live=false")
                                            append("&mediaId=").append(Uri.encode(resolvedId))
                                            append("&mediaType=").append(Uri.encode(metaObj?.type ?: type))
                                            append("&poster=").append(Uri.encode(metaObj?.bestPoster.orEmpty()))
                                            append("&backdrop=").append(Uri.encode(metaObj?.bestBackdrop.orEmpty()))
                                            append("&ep=").append(Uri.encode(episodeLabel.orEmpty()))
                                            append("&resumeMs=").append(resumeMs)
                                        }
                                        navController.navigate(route)
                                    },
                                )
                            }

                            composable(
                                route = "player?url={url}&rawUrl={rawUrl}&headers={headers}&title={title}&preferLibVlc={preferLibVlc}&isEmbed={isEmbed}&live={live}&mediaId={mediaId}&mediaType={mediaType}&poster={poster}&backdrop={backdrop}&ep={ep}&resumeMs={resumeMs}",
                                arguments = listOf(
                                    navArgument("url") { type = NavType.StringType; defaultValue = DUMMY_VIDEO_URL },
                                    navArgument("rawUrl") { type = NavType.StringType; defaultValue = DUMMY_VIDEO_URL },
                                    navArgument("headers") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("title") { type = NavType.StringType; defaultValue = "MyMovieHouse" },
                                    navArgument("preferLibVlc") { type = NavType.BoolType; defaultValue = false },
                                    navArgument("isEmbed") { type = NavType.BoolType; defaultValue = false },
                                    navArgument("live") { type = NavType.BoolType; defaultValue = false },
                                    navArgument("mediaId") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("mediaType") { type = NavType.StringType; defaultValue = "movie" },
                                    navArgument("poster") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("backdrop") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("ep") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("resumeMs") { type = NavType.LongType; defaultValue = 0L },
                                ),
                            ) { entry ->
                                val isLive = entry.arguments?.getBoolean("live") ?: false
                                val queueChannel = if (isLive && liveChannelQueue.isNotEmpty()) {
                                    liveChannelQueue.getOrNull(liveChannelIndex)
                                } else null

                                val url = queueChannel?.url
                                    ?: Uri.decode(entry.arguments?.getString("url") ?: DUMMY_VIDEO_URL)
                                val rawUrl = queueChannel?.url
                                    ?: Uri.decode(entry.arguments?.getString("rawUrl") ?: url)
                                val headersJson = if (isLive) {
                                    val chHeaders = queueChannel?.headers.orEmpty()
                                    if (chHeaders.isNotEmpty()) Gson().toJson(chHeaders)
                                    else Uri.decode(entry.arguments?.getString("headers") ?: "")
                                } else {
                                    Uri.decode(entry.arguments?.getString("headers") ?: "")
                                }
                                val title = queueChannel?.name
                                    ?: Uri.decode(entry.arguments?.getString("title") ?: "MyMovieHouse")
                                val preferLibVlc = entry.arguments?.getBoolean("preferLibVlc") ?: false
                                val isEmbed = !isLive && (entry.arguments?.getBoolean("isEmbed") ?: false)
                                val mediaId = Uri.decode(entry.arguments?.getString("mediaId") ?: "").ifBlank { null }
                                val mediaType = Uri.decode(entry.arguments?.getString("mediaType") ?: "movie")
                                val poster = Uri.decode(entry.arguments?.getString("poster") ?: "").ifBlank { null }
                                val backdrop = Uri.decode(entry.arguments?.getString("backdrop") ?: "").ifBlank { null }
                                val ep = Uri.decode(entry.arguments?.getString("ep") ?: "").ifBlank { null }
                                val resumeMs = entry.arguments?.getLong("resumeMs") ?: 0L

                                val encodedSubsJson = remember(isLive, currentPlayerSubtitles) {
                                    if (isLive || currentPlayerSubtitles.isEmpty()) "" else Gson().toJson(currentPlayerSubtitles)
                                }

                                VideoPlayerScreen(
                                    streamUrl = url,
                                    rawUrl = rawUrl,
                                    headersJson = headersJson,
                                    subtitlesJson = encodedSubsJson,
                                    allStreams = if (isLive) emptyList() else currentPlayerStreams,
                                    title = title,
                                    preferLibVlcInitially = preferLibVlc,
                                    isEmbedStream = isEmbed,
                                    isLiveTv = isLive,
                                    mediaId = mediaId,
                                    mediaType = mediaType,
                                    posterUrl = poster,
                                    backdropUrl = backdrop,
                                    episodeLabel = ep,
                                    resumePositionMs = resumeMs,
                                    liveChannels = if (isLive) liveChannelQueue else emptyList(),
                                    onSelectLiveChannel = if (isLive && liveChannelQueue.isNotEmpty()) {
                                        { idx -> liveChannelIndex = idx }
                                    } else null,
                                    onPrevChannel = if (isLive && liveChannelQueue.size > 1) {
                                        {
                                            liveChannelIndex = (liveChannelIndex - 1 + liveChannelQueue.size) % liveChannelQueue.size
                                        }
                                    } else null,
                                    onNextChannel = if (isLive && liveChannelQueue.size > 1) {
                                        {
                                            liveChannelIndex = (liveChannelIndex + 1) % liveChannelQueue.size
                                        }
                                    } else null,
                                    onBack = { navController.popBackStack() },
                                )
                            }

                            composable(
                                route = "embed?url={url}&title={title}",
                                arguments = listOf(
                                    navArgument("url") { type = NavType.StringType; defaultValue = "" },
                                    navArgument("title") { type = NavType.StringType; defaultValue = "Embed Player" },
                                ),
                            ) { entry ->
                                val url = Uri.decode(entry.arguments?.getString("url") ?: "")
                                val title = Uri.decode(entry.arguments?.getString("title") ?: "Embed Player")
                                VideoPlayerScreen(
                                    streamUrl = url,
                                    rawUrl = url,
                                    title = title,
                                    isEmbedStream = true,
                                    onBack = { navController.popBackStack() },
                                )
                            }
                        }

                        if (showBottomBar && livePipSession?.isExpanded != true) {
                            LiquidGlassBottomBar(
                                currentRoute = currentRoute,
                                onSelectTab = navigateToTab,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }

                        val isPlayerRoute = currentRoute?.startsWith("player") == true || currentRoute?.startsWith("embed") == true
                        val activePip = livePipSession
                        if (activePip != null && !isPlayerRoute) {
                            LiveTvPipOverlay(
                                session = activePip,
                                onPrevChannel = {
                                    val size = activePip.channels.size
                                    if (size > 1) {
                                        val nextIdx = (activePip.currentIndex - 1 + size) % size
                                        liveChannelIndex = nextIdx
                                        livePipSession = activePip.copy(currentIndex = nextIdx)
                                    }
                                },
                                onNextChannel = {
                                    val size = activePip.channels.size
                                    if (size > 1) {
                                        val nextIdx = (activePip.currentIndex + 1) % size
                                        liveChannelIndex = nextIdx
                                        livePipSession = activePip.copy(currentIndex = nextIdx)
                                    }
                                },
                                onSelectChannel = { idx ->
                                    if (idx in activePip.channels.indices) {
                                        liveChannelIndex = idx
                                        livePipSession = activePip.copy(currentIndex = idx)
                                    }
                                },
                                onToggleExpand = { expand ->
                                    livePipSession = activePip.copy(isExpanded = expand)
                                },
                                onToggleMute = {
                                    livePipSession = activePip.copy(isMuted = !activePip.isMuted)
                                },
                                onOpenFullscreenLandscape = { ch ->
                                    liveChannelQueue = activePip.channels
                                    liveChannelIndex = activePip.currentIndex
                                    livePipSession = null
                                    currentPlayerSubtitles = emptyList()
                                    currentPlayerStreams = emptyList()
                                    val route = buildString {
                                        append("player?url=").append(Uri.encode(ch.url))
                                        append("&rawUrl=").append(Uri.encode(ch.url))
                                        val encodedHeaders = if (ch.headers.isEmpty()) "" else Uri.encode(Gson().toJson(ch.headers))
                                        append("&headers=").append(encodedHeaders)
                                        append("&title=").append(Uri.encode(ch.name))
                                        append("&preferLibVlc=false")
                                        append("&live=true")
                                        append("&mediaId=").append(Uri.encode(ch.id))
                                    }
                                    navController.navigate(route)
                                },
                                onClose = {
                                    livePipSession = null
                                },
                            )
                        }

                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp, vertical = if (showBottomBar) 88.dp else 20.dp),
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        enableHighRefreshRate120Hz()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableHighRefreshRate120Hz()
        }
    }

    @Suppress("DEPRECATION")
    private fun enableHighRefreshRate120Hz() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display ?: windowManager?.defaultDisplay
            } else {
                windowManager?.defaultDisplay
            } ?: return

            val currentMode = activeDisplay.mode
            val supportedModes = activeDisplay.supportedModes
            if (supportedModes.isEmpty()) return

            val sameResolutionModes = supportedModes.filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }.ifEmpty { supportedModes.toList() }

            val bestMode = sameResolutionModes.maxByOrNull { it.refreshRate } ?: return
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId != bestMode.modeId || attrs.preferredRefreshRate != bestMode.refreshRate) {
                attrs.preferredDisplayModeId = bestMode.modeId
                attrs.preferredRefreshRate = bestMode.refreshRate
                window.attributes = attrs
            }
        }
    }
}
