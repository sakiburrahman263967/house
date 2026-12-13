package com.sakib.mymoviehouse.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import coil.size.Precision
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.ui.components.BackendErrorCard
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.viewmodel.LiveTvViewModel
import com.sakib.mymoviehouse.viewmodel.detectLiveCategory

@Composable
fun LiveTvScreen(
    modifier: Modifier = Modifier,
    viewModel: LiveTvViewModel = viewModel(),
    onPlayChannel: (channel: IptvChannel, queue: List<IptvChannel>, index: Int) -> Unit = { _, _, _ -> },
    onManagePlaylists: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val filtered = state.filteredChannels
    var showAdultConfirmDialog by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    LaunchedEffect(Unit) {
        viewModel.load()
    }

    if (showAdultConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showAdultConfirmDialog = false },
            title = { Text("Adult 18+ Confirmation") },
            text = {
                Text("This playlist contains adult 18+ channels isolated from All & regular categories. Confirm you are 18+ to unlock the Adult 18+ section.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAdultConfirmDialog = false
                        viewModel.confirmAdultAgeGate()
                    },
                ) {
                    Text("I am 18+")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAdultConfirmDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Live TV",
                        color = GlassColors.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(GlassColors.Rose.copy(alpha = 0.25f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "${filtered.size} LIVE",
                            color = GlassColors.Rose,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
                Text(
                    text = "${state.playlistCount} IPTV playlists active",
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPillButton(onClick = onManagePlaylists) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.PlaylistAdd, null, tint = GlassColors.AccentHover, modifier = Modifier.size(16.dp))
                        Text("Playlists", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                GlassPillButton(
                    onClick = { viewModel.refreshChannels() },
                    enabled = !state.isRefreshing,
                ) {
                    if (state.isRefreshing) {
                        CircularProgressIndicator(
                            color = GlassColors.Accent,
                            modifier = Modifier.padding(8.dp).size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Refresh Channels",
                            tint = GlassColors.TextSecondary,
                            modifier = Modifier.padding(8.dp).size(18.dp),
                        )
                    }
                }
            }
        }

        // Channel Search Input
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PillShape,
            contentPadding = 2.dp,
            borderColor = GlassColors.GlassBorder,
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.onSearchChanged(it) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text("Filter live channels by name or group...", color = GlassColors.TextTertiary, fontSize = 13.sp)
                },
                leadingIcon = {
                    Icon(Icons.Filled.Search, null, tint = GlassColors.AccentHover)
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchChanged("") }) {
                            Icon(Icons.Filled.Close, "Clear", tint = GlassColors.TextSecondary)
                        }
                    }
                },
                singleLine = true,
                shape = PillShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = GlassColors.TextPrimary,
                    unfocusedTextColor = GlassColors.TextPrimary,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    cursorColor = GlassColors.Accent,
                ),
            )
        }

        // Category Filter Pills WITH Live Counts
        val categories = state.categories.ifEmpty { listOf("All") }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(
                items = categories,
                key = { idx, cat -> "cat_${idx}_$cat" },
                contentType = { _, _ -> "live_cat_chip" },
            ) { _, cat ->
                val selected = state.selectedCategory.equals(cat, ignoreCase = true)
                val count = state.categoryCounts[cat] ?: 0
                val label = "$cat ($count)"
                if (selected) {
                    AccentPillButton(onClick = { viewModel.selectCategory(cat) }) {
                        Text(
                            text = label,
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                } else {
                    GlassPillButton(onClick = { viewModel.selectCategory(cat) }) {
                        Text(
                            text = label,
                            color = GlassColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            if (state.hasHiddenAdultPlaylist && !state.adultConfirmed) {
                item(key = "cat_adult_locked", contentType = "live_cat_chip") {
                    GlassPillButton(
                        onClick = { showAdultConfirmDialog = true },
                        borderColor = GlassColors.Rose.copy(alpha = 0.5f),
                    ) {
                        Text(
                            text = "Adult 18+ 🔒",
                            color = GlassColors.Rose,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        // Per-playlist status / stale-while-revalidate error banner with Retry
        state.failedPlaylists.forEach { failedPl ->
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                contentPadding = 10.dp,
                borderColor = GlassColors.Rose.copy(alpha = 0.45f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val suffix = if (failedPl.usingSavedCopy) " (using saved list)" else ""
                        Text(
                            text = "${failedPl.name}$suffix",
                            color = GlassColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = failedPl.lastError.orEmpty(),
                            color = GlassColors.Rose,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    GlassPillButton(
                        enabled = state.retryingPlaylistId != failedPl.id,
                        onClick = { viewModel.retryPlaylist(failedPl.id) },
                    ) {
                        Text(
                            text = if (state.retryingPlaylistId == failedPl.id) "Retrying..." else "Retry",
                            color = GlassColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // PLAYLISTS: Filter Row (when multiple playlists or >1 entries including All)
        if (state.playlistNames.size > 1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "PLAYLISTS:",
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(
                        items = state.playlistNames,
                        key = { idx, pl -> "pl_${idx}_$pl" },
                        contentType = { _, _ -> "live_playlist_chip" },
                    ) { _, pl ->
                        val selected = state.selectedPlaylist.equals(pl, ignoreCase = true)
                        val count = state.playlistCounts[pl] ?: 0
                        val label = "$pl ($count)"
                        GlassPillButton(
                            onClick = { viewModel.selectPlaylist(pl) },
                            containerColor = if (selected) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            borderColor = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        when {
            state.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ServerWakeLoadingCard(
                        title = "Loading Live TV Channels...",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            !state.error.isNullOrBlank() -> {
                BackendErrorCard(
                    title = "Live TV Load Error",
                    message = state.error.orEmpty(),
                    onRetry = { viewModel.load() },
                    onOpenSettings = onOpenSettings,
                )
            }
            filtered.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.LiveTv, null, tint = GlassColors.Rose, modifier = Modifier.size(38.dp))
                            Text("No Live Channels Found", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                text = if (state.allChannels.isEmpty()) {
                                    "Add an M3U playlist or Xtream Codes account in Settings -> Live TV to stream channels."
                                } else {
                                    "No channels match your current category, playlist, or search filter."
                                },
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                            AccentPillButton(onClick = onManagePlaylists) {
                                Text(
                                    text = "Add IPTV Playlist",
                                    color = GlassColors.Black,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 110.dp),
                ) {
                    itemsIndexed(
                        items = filtered,
                        key = { idx, ch -> "${ch.id}_$idx" },
                        contentType = { _, _ -> "live_channel_card" },
                    ) { index, channel ->
                        LiveChannelCard(
                            channel = channel,
                            onClick = { onPlayChannel(channel, filtered, index) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveChannelCard(
    channel: IptvChannel,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val categoryName = detectLiveCategory(channel)

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        contentPadding = 12.dp,
        borderColor = GlassColors.GlassBorder,
        onClick = onClick,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center,
            ) {
                val channelLogo = channel.logo
                if (!channelLogo.isNullOrBlank()) {
                    val logoReq = remember(context, channelLogo) {
                        ImageRequest.Builder(context)
                            .data(channelLogo)
                            .size(220, 120)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = logoReq,
                        contentDescription = channel.name,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Icon(Icons.Filled.LiveTv, null, tint = GlassColors.TextTertiary, modifier = Modifier.size(32.dp))
                }

                // Live Dot Badge
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(PillShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(GlassColors.Rose)
                    )
                    Text("LIVE", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Black)
                }
            }

            Text(
                text = channel.name,
                color = GlassColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = categoryName,
                    color = GlassColors.AccentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (!channel.playlistName.isNullOrBlank()) {
                    Text(
                        text = channel.playlistName,
                        color = GlassColors.TextTertiary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }

            AccentPillButton(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                    Text(
                        text = "Watch Live",
                        color = GlassColors.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}
