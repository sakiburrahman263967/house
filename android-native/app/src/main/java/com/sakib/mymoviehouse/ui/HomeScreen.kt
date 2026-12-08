package com.sakib.mymoviehouse.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PlatformPreset
import com.sakib.mymoviehouse.data.model.WatchProgress
import com.sakib.mymoviehouse.data.remote.AdultPlatformCatalogHelper
import com.sakib.mymoviehouse.ui.components.BackendErrorCard
import com.sakib.mymoviehouse.ui.components.LandscapePlatformCard
import com.sakib.mymoviehouse.ui.components.PosterGlassCard
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.components.SpatialBrandingFooter
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.viewmodel.CatalogExplorerState
import com.sakib.mymoviehouse.viewmodel.HomeCategoryFilter
import com.sakib.mymoviehouse.viewmodel.HomeUiState
import com.sakib.mymoviehouse.viewmodel.HomeViewModel
import com.sakib.mymoviehouse.viewmodel.PlatformShelfState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HeroScrimBrush = Brush.verticalGradient(
    colors = listOf(
        Color.Black.copy(alpha = 0.14f),
        Color(0xFF070B14).copy(alpha = 0.64f),
        Color(0xFF070B14).copy(alpha = 0.96f),
    )
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(),
    onMovieClick: (Meta) -> Unit = {},
    onResumeProgress: (WatchProgress) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenLiveTv: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val categoryFilter by viewModel.categoryFilter.collectAsStateWithLifecycle()
    val showAllAdult by viewModel.showAllAdultCatalogs.collectAsStateWithLifecycle()
    val platformState by viewModel.platformState.collectAsStateWithLifecycle()
    val allPlatforms by viewModel.allPlatforms.collectAsStateWithLifecycle()
    val continueWatching by viewModel.continueWatching.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlist.collectAsStateWithLifecycle()
    val explorerState by viewModel.explorerState.collectAsStateWithLifecycle()
    val repoGroupModal by viewModel.repoGroupModal.collectAsStateWithLifecycle()
    val adultConfirmed by viewModel.adultConfirmed.collectAsStateWithLifecycle()
    val showAdultAgePrompt by viewModel.showAdultAgePrompt.collectAsStateWithLifecycle()
    val appContext = LocalContext.current.applicationContext

    LaunchedEffect(Unit) {
        withFrameNanos { }
        AppStartupCoordinator.onFirstHomeFrameDrawn(appContext)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // VisionOS Header + Curated Badge + Search & Sync
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "MyMovieHouse",
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        fontWeight = FontWeight.Black,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(onClick = onOpenSearch) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Search",
                            tint = GlassColors.AccentHover,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).size(18.dp),
                        )
                    }
                    GlassPillButton(onClick = { viewModel.load(keepExistingRows = state is HomeUiState.Success, forceRefresh = true) }) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Sync",
                                tint = GlassColors.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Sync",
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // Category Filter Pills
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(HomeCategoryFilter.entries) { filter ->
                    val selected = categoryFilter == filter
                    if (selected) {
                        AccentPillButton(onClick = { viewModel.selectCategory(filter) }) {
                            Text(
                                text = filter.label,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    } else {
                        GlassPillButton(onClick = { viewModel.selectCategory(filter) }) {
                            Text(
                                text = filter.label,
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        // Main Content Area
        when (val s = state) {
            is HomeUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ServerWakeLoadingCard(
                        title = "Loading Spatial Catalogs...",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            is HomeUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BackendErrorCard(
                        message = s.message,
                        onRetry = { viewModel.load(forceRefresh = true) },
                        onOpenSettings = onOpenSettings,
                    )
                }
            }

            is HomeUiState.Success -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 110.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    if (s.isUpdatingRows) {
                        item(key = "updating_rows_banner") {
                            GlassCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = 12.dp,
                                borderColor = GlassColors.AccentCyan.copy(alpha = 0.45f),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = GlassColors.AccentCyan,
                                        strokeWidth = 2.dp,
                                    )
                                    Text(
                                        text = "Updating catalog rows from addons...",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    // Featured Hero Carousel
                    if (s.featured.isNotEmpty()) {
                        item(key = "hero_carousel") {
                            FeaturedHeroCarousel(
                                featured = s.featured,
                                onMovieClick = onMovieClick,
                            )
                        }
                    }

                    // Adult (18+) Curated Top 12 / Show All Toggle Banner
                    if (categoryFilter == HomeCategoryFilter.ADULT) {
                        item(key = "adult_curation_banner") {
                            GlassCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp),
                                shape = RoundedCornerShape(18.dp),
                                contentPadding = 12.dp,
                                borderColor = GlassColors.Rose.copy(alpha = 0.45f),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (showAllAdult) {
                                                "Showing All ${s.totalAdultCatalogCount} Adult Channels"
                                            } else {
                                                "Curated Top 12 Adult (18+) Channels"
                                            },
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = "Includes Film1K, AzNude, XNXX, Xvideos, JavGuru & Eporner",
                                            color = GlassColors.TextTertiary,
                                            fontSize = 10.sp,
                                        )
                                    }
                                    GlassPillButton(
                                        onClick = { viewModel.toggleShowAllAdultCatalogs() },
                                        borderColor = GlassColors.Rose.copy(alpha = 0.6f),
                                    ) {
                                        Text(
                                            text = if (showAllAdult) "Switch to Top 12 Curated" else "Show All Channels",
                                            color = GlassColors.Rose,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Streaming Platforms Shelf (HBO Max first; auto-loads all 12 HBO rows on launch)
                    item(key = "streaming_platforms") {
                        StreamingPlatformsSection(
                            state = platformState,
                            allPlatforms = allPlatforms,
                            adultConfirmed = adultConfirmed,
                            onSelectCategory = { viewModel.selectPlatformCategory(it) },
                            onSelectPlatform = { viewModel.selectPlatform(it) },
                            onRetryCategory = { viewModel.retryPlatformCategory(it) },
                            onUnlockAdult = { viewModel.requestUnlockAdultSection() },
                            onRemoveCustom = { viewModel.removeCustomPlatform(it) },
                            onOpenAddModal = { viewModel.openAddPlatformDialog() },
                            onOpenFullModal = { viewModel.openPlatformModal() },
                            onMovieClick = onMovieClick,
                        )
                    }

                    // Live TV Promo Banner
                    item(key = "live_tv_quick_bar") {
                        LiveTvQuickCard(
                            channelCount = s.liveTvChannelCount,
                            onClick = onOpenLiveTv,
                        )
                    }

                    // Continue Watching
                    if (continueWatching.isNotEmpty()) {
                        item(key = "continue_watching") {
                            ContinueWatchingRow(
                                items = continueWatching,
                                onResume = onResumeProgress,
                                onRemove = { viewModel.removeContinueWatching(it) },
                            )
                        }
                    }

                    // My Watchlist
                    if (watchlist.isNotEmpty()) {
                        item(key = "my_watchlist") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "My Watchlist",
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 20.dp),
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    itemsIndexed(watchlist, key = { idx, it -> "wl_${idx}_${it.id}" }) { _, meta ->
                                        PosterGlassCard(meta = meta, onClick = { onMovieClick(meta) })
                                    }
                                }
                            }
                        }
                    }

                    // Catalog Rows (shown when enabled in Settings or when browsing Movies/Series/Adult/CloudStream filters)
                    if (s.rows.isEmpty() && categoryFilter != HomeCategoryFilter.ALL) {
                        item(key = "empty_addon_catalogs") {
                            GlassCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp),
                                shape = RoundedCornerShape(22.dp),
                                contentPadding = 18.dp,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = "No Addon Catalogs Loaded",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "Enable or install a Stremio addon (such as Cinemeta) in Addons or Settings to browse its catalogs here.",
                                        color = GlassColors.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        AccentPillButton(onClick = { viewModel.load() }) {
                                            Text(
                                                text = "Reload Addons",
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                            )
                                        }
                                        GlassPillButton(onClick = onOpenSettings) {
                                            Text(
                                                text = "Open Settings",
                                                color = GlassColors.TextSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = s.rows,
                            key = { idx, it -> "row_${idx}_${it.addonId}_${it.type}_${it.id}" },
                        ) { _, catalog ->
                            CatalogRowSection(
                                catalog = catalog,
                                onMovieClick = onMovieClick,
                                onSourceBadgeClick = { viewModel.openRepoGroupModal(catalog) },
                                onSeeMore = { viewModel.openCatalogExplorer(catalog) },
                            )
                        }
                    }

                    // Spatial Footer
                    item(key = "spatial_footer") {
                        SpatialBrandingFooter(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                    }
                }
            }
        }
    }

    // ─── + Add Custom Platform Dialog ───
    if (platformState.showAddModal) {
        AddPlatformDialog(
            onDismiss = { viewModel.closeAddPlatformDialog() },
            onCreate = { name, cat, badge, hex ->
                viewModel.addCustomPlatform(name, cat, badge, hex)
            },
        )
    }

    // ─── 18+ Adult Age Verification Dialog ───
    if (showAdultAgePrompt) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissAdultAgePrompt() },
            containerColor = Color(0xFF0E1629),
            titleContentColor = Color.White,
            textContentColor = GlassColors.TextSecondary,
            title = {
                Text(
                    text = "18+ Adult Content Verification",
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp,
                )
            },
            text = {
                Text(
                    text = "You must confirm that you are 18 years or older to browse Adult (18+) platforms (Ullu, ALTT, Film1K, AzNude, etc.) and load their category rows.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                AccentPillButton(onClick = { viewModel.confirmAdultAgeGate() }) {
                    Text(
                        text = "Confirm (18+)",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissAdultAgePrompt() }) {
                    Text("Cancel", color = GlassColors.TextSecondary)
                }
            },
        )
    }

    // ─── Full-Screen Streaming Platform Modal Sheet (All / Movies / Series / Documentaries) ───
    if (platformState.showModal) {
        PlatformFullModalSheet(
            state = platformState,
            onDismiss = { viewModel.closePlatformModal() },
            onSelectTab = { viewModel.setPlatformModalTab(it) },
            onSearchChanged = { viewModel.setPlatformModalSearch(it) },
            onMovieClick = {
                viewModel.closePlatformModal()
                onMovieClick(it)
            },
        )
    }

    // ─── Grouped CloudStream Repo Modal ───
    val groupData = repoGroupModal
    if (groupData != null) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.closeRepoGroupModal() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF0C1222),
            contentColor = Color.White,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(groupData.first, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
                        Text("${groupData.second.size} catalogs in this source group", color = GlassColors.TextTertiary, fontSize = 11.sp)
                    }
                    GlassPillButton(onClick = { viewModel.closeRepoGroupModal() }) {
                        Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(groupData.second, key = { idx, it -> "grp_${idx}_${it.catalogKey}" }) { _, cat ->
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = 12.dp,
                            onClick = {
                                viewModel.closeRepoGroupModal()
                                viewModel.openCatalogExplorer(cat)
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cat.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(cat.type.uppercase(), color = GlassColors.AccentCyan, fontSize = 10.sp)
                                }
                                Text("Browse →", color = GlassColors.AccentHover, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    // ─── Catalog "See More →" Explorer Sheet (Pagination + Search + Film1K / AZNude Filters) ───
    val activeExplorer = explorerState.catalog
    if (activeExplorer != null) {
        CatalogExplorerModalSheet(
            catalog = activeExplorer,
            state = explorerState,
            onDismiss = { viewModel.closeCatalogExplorer() },
            onSearchChanged = { viewModel.updateExplorerSearch(it) },
            onApplyFilters = { page, country, year, classic, cat, azSec, azLetter ->
                viewModel.submitExplorerFilters(
                    page = page,
                    film1kCountry = country,
                    film1kYear = year,
                    film1kClassic = classic,
                    film1kCategory = cat,
                    azSection = azSec,
                    azLetter = azLetter,
                )
            },
            onResetFilters = { viewModel.resetExplorerFilters() },
            onMovieClick = { item ->
                viewModel.closeCatalogExplorer()
                onMovieClick(item)
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FeaturedHeroCarousel(
    featured: List<Meta>,
    onMovieClick: (Meta) -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { featured.size })
    val scope = rememberCoroutineScope()

    LaunchedEffect(featured.size) {
        if (featured.size > 1) {
            while (true) {
                delay(4500)
                val next = (pagerState.currentPage + 1) % featured.size
                pagerState.animateScrollToPage(next)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                contentPadding = PaddingValues(horizontal = 20.dp),
                pageSpacing = 14.dp,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                val item = featured[page]
                HeroSlideCard(
                    meta = item,
                    rank = page + 1,
                    onWatchClick = { onMovieClick(item) },
                    onDetailsClick = { onMovieClick(item) },
                )
            }

            if (featured.size > 1) {
                // Left / Right Carousel Arrows (< / >)
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable {
                            scope.launch {
                                val prev = (pagerState.currentPage - 1 + featured.size) % featured.size
                                pagerState.animateScrollToPage(prev)
                            }
                        }
                        .padding(6.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Prev", tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable {
                            scope.launch {
                                val next = (pagerState.currentPage + 1) % featured.size
                                pagerState.animateScrollToPage(next)
                            }
                        }
                        .padding(6.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }

        if (featured.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(featured.size) { idx ->
                    val active = pagerState.currentPage == idx
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(if (active) 20.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) GlassColors.Accent else Color.White.copy(alpha = 0.25f)
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroSlideCard(
    meta: Meta,
    rank: Int,
    onWatchClick: () -> Unit,
    onDetailsClick: () -> Unit,
) {
    val context = LocalContext.current
    val imageUrl = meta.bestBackdrop

    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .height(232.dp),
        shape = RoundedCornerShape(28.dp),
        contentPadding = 0.dp,
        borderColor = GlassColors.GlassBorderBright,
        onClick = onDetailsClick,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (!imageUrl.isNullOrBlank()) {
                val heroRequest = remember(context, imageUrl) {
                    ImageRequest.Builder(context)
                        .data(imageUrl)
                        .size(720, 405)
                        .allowRgb565(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = heroRequest,
                    contentDescription = meta.displayTitle,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(HeroScrimBrush)
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(GlassColors.Accent.copy(alpha = 0.28f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        val typeStr = if (meta.type == "series" || meta.type == "tv") "SERIES" else "MOVIE"
                        val yr = meta.displayYear.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        Text(
                            text = "TRENDING #$rank • $typeStr$yr",
                            color = GlassColors.AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    val rating = meta.displayRating
                    if (!rating.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(Color.Black.copy(alpha = 0.5f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Filled.Star, null, tint = GlassColors.Gold, modifier = Modifier.size(11.dp))
                                Text(rating, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Text(
                    text = meta.displayTitle,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = meta.description.orEmpty(),
                    color = GlassColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccentPillButton(onClick = onWatchClick) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("Watch", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    GlassPillButton(onClick = onDetailsClick) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.Info, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Text("Details", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveTvQuickCard(
    channelCount: Int,
    onClick: () -> Unit,
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = 14.dp,
        borderColor = GlassColors.Rose.copy(alpha = 0.35f),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassColors.Rose.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.LiveTv, null, tint = GlassColors.Rose, modifier = Modifier.size(22.dp))
                }
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Live TV & IPTV", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(GlassColors.Rose.copy(alpha = 0.25f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text("LIVE", color = GlassColors.Rose, fontSize = 9.sp, fontWeight = FontWeight.Black)
                        }
                    }
                    Text(
                        text = if (channelCount > 0) "$channelCount channels ready to stream"
                        else "Watch M3U & Xtream Live Channels",
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                }
            }
            GlassPillButton(onClick = onClick) {
                Text(
                    text = "Watch Live TV →",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingRow(
    items: List<WatchProgress>,
    onResume: (WatchProgress) -> Unit,
    onRemove: (String) -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Continue Watching",
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(items, key = { idx, it -> "cw_${idx}_${it.id}" }) { _, entry ->
                GlassCard(
                    modifier = Modifier.width(210.dp),
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = 10.dp,
                    onClick = { onResume(entry) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(106.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(GlassColors.GlassFill),
                        ) {
                            val img = entry.backdrop ?: entry.poster
                            if (!img.isNullOrBlank()) {
                                val cwRequest = remember(context, img) {
                                    ImageRequest.Builder(context)
                                        .data(img)
                                        .size(420, 212)
                                        .allowRgb565(true)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = cwRequest,
                                    contentDescription = entry.title,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Movie, null, tint = GlassColors.TextTertiary)
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .clickable { onRemove(entry.id) }
                                    .padding(4.dp)
                            ) {
                                Icon(Icons.Filled.Close, "Remove", tint = Color.White, modifier = Modifier.size(12.dp))
                            }

                            val progressFrac = if (entry.durationMs > 0L) {
                                (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0.03f, 1f)
                            } else 0.15f

                            LinearProgressIndicator(
                                progress = { progressFrac },
                                color = GlassColors.Accent,
                                trackColor = Color.White.copy(alpha = 0.25f),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(3.dp),
                            )
                        }

                        Text(
                            text = entry.title,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!entry.episodeLabel.isNullOrBlank()) {
                            Text(
                                text = entry.episodeLabel,
                                color = GlassColors.AccentCyan,
                                fontSize = 11.sp,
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
private fun StreamingPlatformsSection(
    state: PlatformShelfState,
    allPlatforms: List<PlatformPreset>,
    adultConfirmed: Boolean,
    onSelectCategory: (String) -> Unit,
    onSelectPlatform: (PlatformPreset) -> Unit,
    onRetryCategory: (String) -> Unit,
    onUnlockAdult: () -> Unit,
    onRemoveCustom: (String) -> Unit,
    onOpenAddModal: () -> Unit,
    onOpenFullModal: () -> Unit,
    onMovieClick: (Meta) -> Unit,
) {
    val platformCats = listOf(
        "all" to "All Platforms (${allPlatforms.size})",
        "global" to "Global",
        "india" to "India",
        "bd" to "Bangladesh",
        "pk" to "Pakistan",
        "adult" to "Adult 18+",
    )
    val visiblePlatforms = if (state.category == "all") {
        allPlatforms
    } else {
        allPlatforms.filter { it.category == state.category }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Section Header + TMDB Powered + "+ Add Platform"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Streaming Platforms",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(GlassColors.AccentCyan.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Addon & Catalog", color = GlassColors.AccentCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            GlassPillButton(onClick = onOpenAddModal) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Add, null, tint = GlassColors.AccentHover, modifier = Modifier.size(14.dp))
                    Text("Add Platform", color = GlassColors.AccentHover, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Region Filter Tabs
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(platformCats, key = { it.first }) { (key, label) ->
                val selected = state.category == key
                GlassPillButton(
                    onClick = { onSelectCategory(key) },
                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.32f) else GlassColors.GlassFill,
                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                ) {
                    Text(
                        text = label,
                        color = if (selected) Color.White else GlassColors.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Platform Cards Selector (HBO Max first)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(visiblePlatforms, key = { idx, it -> "pl_${idx}_${it.id}" }) { _, platform ->
                val active = state.hasUserSelectedPlatform && state.selectedPlatform.id == platform.id
                val accent = Color(platform.accentHex)
                GlassCard(
                    modifier = Modifier.width(148.dp),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = 12.dp,
                    borderColor = if (active) accent else GlassColors.GlassBorder,
                    onClick = { onSelectPlatform(platform) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = platform.name,
                                color = if (active) Color.White else GlassColors.TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = platform.badge,
                                color = accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        if (platform.isCustom) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onRemoveCustom(platform.id) }
                                    .padding(2.dp)
                            ) {
                                Icon(Icons.Filled.Close, "Remove", tint = GlassColors.Rose, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        val infoMsg = state.infoMessage
        val isAdultNeedsConfirm = !adultConfirmed && (
            state.category == "adult" || AdultPlatformCatalogHelper.isAdultPlatformRequest(
                platformName = state.selectedPlatform.name,
                category = state.selectedPlatform.category,
                platformId = state.selectedPlatform.id,
            )
            )
        if (!infoMsg.isNullOrBlank()) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = 12.dp,
                borderColor = GlassColors.Accent.copy(alpha = 0.45f),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = infoMsg,
                        color = GlassColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                    if (isAdultNeedsConfirm) {
                        AccentPillButton(onClick = onUnlockAdult) {
                            Text(
                                text = "Unlock 18+ Section",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        } else if (!state.hasUserSelectedPlatform) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = 12.dp,
            ) {
                Text(
                    text = "Tap ${state.selectedPlatform.name} or any platform above to load all of its category rows.",
                    color = GlassColors.TextTertiary,
                    fontSize = 12.sp,
                )
            }
        } else {
            // Header for active platform + See More →
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${state.selectedPlatform.name} Categories",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Movies, Series, Top Picks & Genres",
                        color = GlassColors.TextTertiary,
                        fontSize = 10.sp,
                    )
                }
                if (state.items.isNotEmpty()) {
                    GlassPillButton(onClick = onOpenFullModal) {
                        Text(
                            text = "See More →",
                            color = GlassColors.AccentHover,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Progressive category rows (skeleton -> items / per-row retry)
            state.categoryDefs.forEach { def ->
                val catRow = state.categoryRows[def.id]
                val isCatLoading = def.id in state.loadingCategoryIds
                val catError = state.categoryErrors[def.id]

                when {
                    isCatLoading && catRow == null -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = GlassColors.Accent,
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = "${state.selectedPlatform.name} • ${def.title}",
                                    color = GlassColors.TextSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(3) {
                                    Box(
                                        modifier = Modifier
                                            .width(220.dp)
                                            .height(124.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(GlassColors.GlassFill)
                                            .border(1.dp, GlassColors.GlassBorder, RoundedCornerShape(16.dp))
                                    )
                                }
                            }
                        }
                    }
                    catError != null && catRow == null -> {
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = 12.dp,
                            borderColor = GlassColors.Rose.copy(alpha = 0.45f),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${state.selectedPlatform.name} • ${def.title}",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = catError,
                                        color = GlassColors.Rose,
                                        fontSize = 11.sp,
                                    )
                                }
                                GlassPillButton(onClick = { onRetryCategory(def.id) }) {
                                    Text(
                                        text = "Retry",
                                        color = GlassColors.AccentHover,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                    catRow != null && catRow.safeItems.isNotEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "${state.selectedPlatform.name} • ${def.title} (${catRow.safeItems.size})",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(
                                    items = catRow.safeItems,
                                    key = { idx, it -> "plat_${state.selectedPlatform.id}_${def.id}_${idx}_${it.id}" },
                                ) { _, item ->
                                    LandscapePlatformCard(meta = item, onClick = { onMovieClick(item) })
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
private fun CatalogRowSection(
    catalog: Catalog,
    onMovieClick: (Meta) -> Unit,
    onSourceBadgeClick: () -> Unit,
    onSeeMore: () -> Unit,
) {
    val isFilm1k = catalog.addonId?.contains("film1k", true) == true || catalog.name.contains("film1k", true)
    val isAzNude = catalog.addonId?.contains("aznude", true) == true || catalog.name.contains("aznude", true)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isFilm1k || isAzNude) {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(Color(0xFFFF2A6D).copy(alpha = 0.24f))
                                .border(1.dp, Color(0xFFFF2A6D), PillShape)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (isFilm1k) "★ PINNED #1" else "★ PINNED #2",
                                color = Color(0xFFFF2A6D),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                    }
                    Text(
                        text = catalog.name.ifBlank { "Featured" },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val srcLabel = catalog.groupName ?: catalog.addonName
                    if (!srcLabel.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(GlassColors.Accent.copy(alpha = 0.22f))
                                .clickable { onSourceBadgeClick() }
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = srcLabel,
                                color = GlassColors.AccentHover,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = "${catalog.items.size} titles",
                        color = GlassColors.TextTertiary,
                        fontSize = 10.sp,
                    )
                }
            }
            GlassPillButton(onClick = onSeeMore) {
                Text(
                    text = "See More →",
                    color = GlassColors.AccentHover,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = catalog.items,
                key = { idx, it -> "${catalog.catalogKey}_${idx}_${it.id.ifBlank { it.displayTitle }}" },
            ) { _, movie ->
                PosterGlassCard(meta = movie, onClick = { onMovieClick(movie) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlatformFullModalSheet(
    state: PlatformShelfState,
    onDismiss: () -> Unit,
    onSelectTab: (String) -> Unit,
    onSearchChanged: (String) -> Unit,
    onMovieClick: (Meta) -> Unit,
) {
    val allCount = state.items.size
    val movieCount = state.items.count { it.type == "movie" && it.isDocumentary != true }
    val seriesCount = state.items.count { it.type == "series" || it.type == "tv" }
    val docCount = state.items.count { it.isDocumentary == true || it.safeGenres.any { g -> g.contains("doc", true) } }
    val filtered = state.modalFilteredItems

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF0C1222),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(600.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(state.selectedPlatform.name, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
                    Text("${state.selectedPlatform.badge} • Landscape Cinema Mode", color = GlassColors.AccentCyan, fontSize = 11.sp)
                }
                GlassPillButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                }
            }

            // Tabs: All Titles / Movies / Series / Documentaries
            val tabs = listOf(
                "all" to "All Titles ($allCount)",
                "movie" to "Movies ($movieCount)",
                "series" to "Series ($seriesCount)",
                "documentary" to "Documentaries ($docCount)",
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs, key = { it.first }) { (key, label) ->
                    val selected = state.modalTab == key
                    GlassPillButton(
                        onClick = { onSelectTab(key) },
                        containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.35f) else GlassColors.GlassFill,
                        borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.White else GlassColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            GlassInputField(
                value = state.modalSearch,
                onValueChange = onSearchChanged,
                placeholder = "Filter ${state.selectedPlatform.name} titles...",
            )

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                itemsIndexed(filtered, key = { idx, it -> "pm_${idx}_${it.id}_${it.displayTitle}" }) { _, item ->
                    LandscapePlatformCard(
                        meta = item,
                        cardWidth = null,
                        onClick = { onMovieClick(item) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CatalogExplorerModalSheet(
    catalog: Catalog,
    state: CatalogExplorerState,
    onDismiss: () -> Unit,
    onSearchChanged: (String) -> Unit,
    onApplyFilters: (
        page: Int,
        country: String,
        year: String,
        classic: String,
        category: String,
        azSec: String,
        azLetter: String,
    ) -> Unit,
    onResetFilters: () -> Unit,
    onMovieClick: (Meta) -> Unit,
) {
    val isFilm1k = catalog.addonId?.contains("film1k", true) == true || catalog.name.contains("film1k", true)
    val isAzNude = catalog.addonId?.contains("aznude", true) == true || catalog.name.contains("aznude", true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF0C1222),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(640.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(catalog.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    Text(catalog.addonName ?: "Catalog Explorer", color = GlassColors.TextTertiary, fontSize = 11.sp)
                }
                GlassPillButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.padding(8.dp).size(18.dp))
                }
            }

            // Search bar + Reset + Go Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    GlassInputField(
                        value = state.searchQuery,
                        onValueChange = onSearchChanged,
                        placeholder = "Search inside ${catalog.name}...",
                    )
                }
                GlassPillButton(
                    onClick = onResetFilters,
                    containerColor = GlassColors.GlassFill,
                    borderColor = GlassColors.GlassBorder,
                ) {
                    Text("Reset", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp))
                }
                AccentPillButton(
                    onClick = {
                        onApplyFilters(
                            1,
                            state.film1kCountry,
                            state.film1kYear,
                            state.film1kClassic,
                            state.film1kCategory,
                            state.azSection,
                            state.azLetter,
                        )
                    }
                ) {
                    Text("Go", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                }
            }

            // Film1K Specific Filter Bars (Country / Era / Category)
            if (isFilm1k) {
                // Countries
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val fCountries = listOf(
                        "all" to "All Countries",
                        "france" to "France",
                        "italy" to "Italy",
                        "usa" to "USA",
                        "uk" to "UK",
                        "germany" to "Germany",
                        "spain" to "Spain",
                        "japan" to "Japan",
                        "australia" to "Australia",
                        "brazil" to "Brazil",
                        "canada" to "Canada",
                        "denmark" to "Denmark",
                        "greece" to "Greece",
                        "india" to "India",
                    )
                    items(fCountries, key = { "fc_${it.first}" }) { (k, lbl) ->
                        val active = state.film1kCountry == k
                        GlassPillButton(
                            onClick = { onApplyFilters(1, k, state.film1kYear, state.film1kClassic, state.film1kCategory, state.azSection, state.azLetter) },
                            containerColor = if (active) GlassColors.Rose.copy(alpha = 0.28f) else GlassColors.GlassFill,
                            borderColor = if (active) GlassColors.Rose else GlassColors.GlassBorder,
                        ) {
                            Text(lbl, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
                // Eras & Years
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val fEras = listOf(
                        "all" to "All Eras",
                        "2024" to "2024",
                        "2023" to "2023",
                        "2020s" to "2020s",
                        "2010s" to "2010s",
                        "2000s" to "2000s",
                        "1990s" to "1990s Classic",
                        "1980s" to "1980s Classic",
                        "1970s" to "1970s Vintage",
                        "1960s" to "1960s Retro",
                        "exploitation" to "Exploitation",
                    )
                    items(fEras, key = { "fe_${it.first}" }) { (k, lbl) ->
                        val active = state.film1kYear == k || state.film1kClassic == k
                        GlassPillButton(
                            onClick = {
                                val isClassic = k.endsWith("s") || k == "exploitation"
                                onApplyFilters(
                                    1,
                                    state.film1kCountry,
                                    if (!isClassic && k != "all") k else "all",
                                    if (isClassic) k else "all",
                                    state.film1kCategory,
                                    state.azSection,
                                    state.azLetter,
                                )
                            },
                            containerColor = if (active) GlassColors.Accent.copy(alpha = 0.28f) else GlassColors.GlassFill,
                        ) {
                            Text(lbl, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
                // Categories
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val fCategories = listOf(
                        "all" to "All Categories",
                        "action" to "Action",
                        "comedy" to "Comedy",
                        "horror" to "Horror",
                        "mystery" to "Mystery",
                        "sci-fi" to "Sci-Fi",
                        "thriller" to "Thriller",
                        "erotic" to "Erotic Drama",
                    )
                    items(fCategories, key = { "fcat_${it.first}" }) { (k, lbl) ->
                        val active = state.film1kCategory == k
                        GlassPillButton(
                            onClick = {
                                onApplyFilters(1, state.film1kCountry, state.film1kYear, state.film1kClassic, k, state.azSection, state.azLetter)
                            },
                            containerColor = if (active) Color(0xFFFFB703).copy(alpha = 0.28f) else GlassColors.GlassFill,
                            borderColor = if (active) Color(0xFFFFB703) else GlassColors.GlassBorder,
                        ) {
                            Text(lbl, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
            }

            // AzNude Specific Filter Bar (Section + A-Z Letter)
            if (isAzNude) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val secs = listOf(
                        "recent" to "Recent",
                        "movies" to "Movies with Posters",
                        "trending" to "Trending Movies",
                        "celebs" to "Actresses A-Z",
                    )
                    items(secs, key = { "azs_${it.first}" }) { (k, lbl) ->
                        val active = state.azSection == k && state.azLetter.isBlank()
                        GlassPillButton(
                            onClick = {
                                onApplyFilters(1, state.film1kCountry, state.film1kYear, state.film1kClassic, state.film1kCategory, k, "")
                            },
                            containerColor = if (active) GlassColors.Rose.copy(alpha = 0.28f) else GlassColors.GlassFill,
                        ) {
                            Text(lbl, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val letters = listOf("") + ('A'..'Z').map { it.toString() }
                    items(letters, key = { "azl_$it" }) { l ->
                        val active = state.azLetter.equals(l, true)
                        GlassPillButton(
                            onClick = {
                                onApplyFilters(1, state.film1kCountry, state.film1kYear, state.film1kClassic, state.film1kCategory, "celebs", l)
                            },
                            containerColor = if (active) GlassColors.Accent.copy(alpha = 0.35f) else GlassColors.GlassFill,
                        ) {
                            Text(if (l.isBlank()) "All A-Z" else l, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }

            // Pagination Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Page ${state.page} • ${state.items.size} items", color = GlassColors.TextSecondary, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(
                        enabled = state.page > 1 && !state.isLoading,
                        onClick = {
                            onApplyFilters(
                                state.page - 1,
                                state.film1kCountry,
                                state.film1kYear,
                                state.film1kClassic,
                                state.film1kCategory,
                                state.azSection,
                                state.azLetter,
                            )
                        },
                    ) {
                        Text("← Prev", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    GlassPillButton(
                        enabled = !state.isLoading,
                        onClick = {
                            onApplyFilters(
                                state.page + 1,
                                state.film1kCountry,
                                state.film1kYear,
                                state.film1kClassic,
                                state.film1kCategory,
                                state.azSection,
                                state.azLetter,
                            )
                        },
                    ) {
                        Text("Next →", color = GlassColors.AccentHover, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }

            if (state.isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(color = GlassColors.Accent, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Loading catalog page ${state.page}...", color = GlassColors.TextSecondary, fontSize = 12.sp)
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                itemsIndexed(state.items, key = { idx, it -> "exp_${idx}_${it.id}_${it.displayTitle}" }) { _, item ->
                    PosterGlassCard(
                        meta = item,
                        cardWidth = null,
                        onClick = { onMovieClick(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AddPlatformDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, category: String, badge: String, accentHex: Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var badge by remember { mutableStateOf("Originals") }
    var category by remember { mutableStateOf("global") }
    var selectedHex by remember { mutableStateOf(0xFF2563EB) }

    val colorChoices = listOf(0xFF2563EB, 0xFFE50914, 0xFF059669, 0xFF9333EA, 0xFFF59E0B, 0xFFE11D48)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0E1629),
        titleContentColor = Color.White,
        textContentColor = GlassColors.TextSecondary,
        title = { Text("Add Streaming Platform", fontWeight = FontWeight.Black, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassInputField(value = name, onValueChange = { name = it }, placeholder = "Platform Name (e.g. Mubi)")
                GlassInputField(value = badge, onValueChange = { badge = it }, placeholder = "Badge (e.g. Arthouse)")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("global" to "Global", "india" to "India", "bd" to "BD", "pk" to "PK", "adult" to "18+").forEach { (k, lbl) ->
                        val act = category == k
                        GlassPillButton(
                            onClick = { category = k },
                            containerColor = if (act) GlassColors.Accent.copy(alpha = 0.35f) else GlassColors.GlassFill,
                        ) {
                            Text(lbl, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    colorChoices.forEach { hex ->
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(hex))
                                .clickable { selectedHex = hex }
                                .padding(3.dp)
                        ) {
                            if (selectedHex == hex) {
                                Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White.copy(alpha = 0.35f)))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AccentPillButton(
                enabled = name.isNotBlank(),
                onClick = { onCreate(name, category, badge, selectedHex) },
            ) {
                Text("Add Platform", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = GlassColors.TextSecondary)
            }
        },
    )
}
