package com.sakib.mymoviehouse.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.repository.SearchSourceState
import com.sakib.mymoviehouse.data.repository.SearchSourceStatus
import com.sakib.mymoviehouse.ui.components.BackendErrorCard
import com.sakib.mymoviehouse.ui.components.PosterGlassCard
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.viewmodel.SearchViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    viewModel: SearchViewModel = viewModel(),
    onMovieClick: (Meta) -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()

    val filteredResults by remember(state.results, state.typeFilter) {
        derivedStateOf { filterByMediaType(state.results, state.typeFilter) }
    }
    val filteredSuggestions by remember(state.liveSuggestions, state.typeFilter) {
        derivedStateOf { filterByMediaType(state.liveSuggestions, state.typeFilter) }
    }
    val trendingMovies by remember(state.suggestedTrending, state.typeFilter) {
        derivedStateOf {
            filterByMediaType(
                state.suggestedTrending.filter { it.displayTitle.isNotBlank() },
                state.typeFilter,
            )
        }
    }

    val allCount by remember(state.results) { derivedStateOf { state.results.size } }
    val movieCount by remember(state.results) {
        derivedStateOf { state.results.count { it.type.equals("movie", ignoreCase = true) } }
    }
    val seriesCount by remember(state.results) {
        derivedStateOf {
            state.results.count { it.type.equals("series", ignoreCase = true) || it.type.equals("tv", ignoreCase = true) }
        }
    }

    val anySourceLoading by remember(state.sourceStatuses) {
        derivedStateOf { state.sourceStatuses.any { it.state == SearchSourceState.LOADING } }
    }
    val emptyGridState = rememberLazyGridState()
    val resultsGridState = rememberLazyGridState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Search & Discover",
            color = GlassColors.TextPrimary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(top = 12.dp),
        )

        // Liquid Glass Search Input
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = PillShape,
            contentPadding = 2.dp,
            borderColor = GlassColors.GlassBorderBright,
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { viewModel.onQueryChanged(it) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = "Search movies, series, CloudStream, BDIX...",
                        color = GlassColors.TextTertiary,
                        fontSize = 13.sp,
                    )
                },
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = GlassColors.AccentHover)
                },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.clearQuery() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear", tint = GlassColors.TextSecondary)
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.submitSearch() }),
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

        // Client-side Type Filter Pills (no network restart)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val pills = remember(allCount, movieCount, seriesCount) {
                listOf(
                    Triple("all", "All", allCount),
                    Triple("movie", "Movies", movieCount),
                    Triple("series", "TV Series", seriesCount),
                )
            }
            pills.forEach { (key, label, count) ->
                val selected = state.typeFilter == key
                val displayLabel = if (state.results.isNotEmpty()) "$label ($count)" else label
                if (selected) {
                    AccentPillButton(onClick = { viewModel.setTypeFilter(key) }) {
                        Text(
                            text = displayLabel,
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                } else {
                    GlassPillButton(onClick = { viewModel.setTypeFilter(key) }) {
                        Text(
                            text = displayLabel,
                            color = GlassColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        // Per-Source Progressive Status & Retry Chips
        if (state.query.trim().length >= 2 && state.sourceStatuses.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.sourceStatuses.forEach { status ->
                    SearchSourceStatusChip(
                        status = status,
                        onRetry = { viewModel.retrySource(status.sourceId) },
                    )
                }
            }
        }

        if (state.isSearching && filteredResults.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        color = GlassColors.Accent,
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Searching enabled sources...",
                            color = GlassColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Results will appear progressively as each source responds.",
                            color = GlassColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        if (state.query.isBlank()) {
            LazyVerticalGrid(
                state = emptyGridState,
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 110.dp),
            ) {
                if (!state.error.isNullOrBlank()) {
                    item(key = "empty_err", span = { GridItemSpan(maxLineSpan) }, contentType = "error_banner") {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = 12.dp,
                            borderColor = GlassColors.Rose.copy(alpha = 0.5f),
                        ) {
                            Text(
                                text = state.error.orEmpty(),
                                color = GlassColors.Rose,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                if (recentSearches.isNotEmpty()) {
                    item(key = "recent_searches", span = { GridItemSpan(maxLineSpan) }, contentType = "recent_searches") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Recent Searches", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                GlassPillButton(onClick = { viewModel.clearRecentSearches() }) {
                                    Text(
                                        "Clear",
                                        color = GlassColors.TextTertiary,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                recentSearches.take(10).forEach { term ->
                                    GlassPillButton(onClick = { viewModel.submitSearch(term) }) {
                                        Text(
                                            text = term,
                                            color = GlassColors.TextSecondary,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (trendingMovies.isNotEmpty()) {
                    item(key = "trending_header", span = { GridItemSpan(maxLineSpan) }, contentType = "section_header") {
                        Text(
                            "Suggested Movies & Series",
                            color = GlassColors.TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    itemsIndexed(
                        items = trendingMovies,
                        key = { idx, it -> "trend_${idx}_${it.id}_${it.displayTitle}" },
                        contentType = { _, _ -> "poster_card" },
                    ) { _, movie ->
                        PosterGlassCard(
                            meta = movie,
                            cardWidth = null,
                            onClick = { onMovieClick(movie) },
                        )
                    }
                }
            }
        } else if (!state.error.isNullOrBlank() && filteredResults.isEmpty() && filteredSuggestions.isEmpty()) {
            BackendErrorCard(
                title = "Search Issue",
                message = state.error.orEmpty(),
                onRetry = { viewModel.submitSearch() },
                onOpenSettings = onOpenSettings,
            )
        } else {
            LazyVerticalGrid(
                state = resultsGridState,
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 110.dp),
            ) {
                if (state.query.trim().length < 2) {
                    item(key = "min_chars_hint", span = { GridItemSpan(maxLineSpan) }, contentType = "hint_card") {
                        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                            Text(
                                text = "Type at least 2 characters for live suggestions and search.",
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                // Live Media Suggestions (up to 8, thumbnail + title + year + type; tap opens Details)
                if (filteredSuggestions.isNotEmpty() && (!state.hasSubmittedSearch || filteredResults.isEmpty())) {
                    item(key = "live_suggestions", span = { GridItemSpan(maxLineSpan) }, contentType = "suggestions_card") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Live Suggestions (${filteredSuggestions.size})",
                                color = GlassColors.AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                contentPadding = 8.dp,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    filteredSuggestions.take(8).forEach { suggestion ->
                                        LiveSuggestionRow(
                                            meta = suggestion,
                                            onClick = { onMovieClick(suggestion) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredResults.isNotEmpty()) {
                    item(key = "results_header", span = { GridItemSpan(maxLineSpan) }, contentType = "section_header") {
                        Text(
                            text = "Results (${filteredResults.size})",
                            color = GlassColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    itemsIndexed(
                        items = filteredResults,
                        key = { idx, it -> "sr_${idx}_${it.id}_${it.displayTitle}" },
                        contentType = { _, _ -> "poster_card" },
                    ) { _, movie ->
                        PosterGlassCard(
                            meta = movie,
                            cardWidth = null,
                            onClick = { onMovieClick(movie) },
                        )
                    }
                } else if (
                    state.query.trim().length >= 2 &&
                    !state.isSearching &&
                    !anySourceLoading &&
                    !state.isSuggesting &&
                    filteredSuggestions.isEmpty()
                ) {
                    item(key = "no_results_card", span = { GridItemSpan(maxLineSpan) }, contentType = "empty_card") {
                        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                            val msg = if (state.results.isNotEmpty()) {
                                "No ${if (state.typeFilter == "movie") "Movies" else "TV Series"} matched \"${state.query}\" — tap All to view ${state.results.size} results."
                            } else {
                                "No results found for \"${state.query}\". Try another keyword or retry timed-out sources."
                            }
                            Text(
                                text = msg,
                                color = GlassColors.TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveSuggestionRow(
    meta: Meta,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val typeLabel = if (meta.type.equals("series", true) || meta.type.equals("tv", true)) "TV Series" else "Movie"
    val yearLabel = meta.displayYear.takeIf { it.isNotBlank() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(GlassColors.SurfaceVariant)
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(42.dp)
                .height(60.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(GlassColors.SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val posterUrl = meta.bestPoster
            if (!posterUrl.isNullOrBlank()) {
                val thumbRequest = remember(context, posterUrl) {
                    ImageRequest.Builder(context)
                        .data(posterUrl)
                        .size(126, 180)
                        .precision(Precision.INEXACT)
                        .allowRgb565(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = meta.displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = GlassColors.TextTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = meta.displayTitle,
                color = GlassColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(GlassColors.Accent.copy(alpha = 0.22f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = typeLabel,
                        color = GlassColors.AccentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (yearLabel != null) {
                    Text(
                        text = yearLabel,
                        color = GlassColors.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchSourceStatusChip(
    status: SearchSourceStatus,
    onRetry: () -> Unit,
) {
    val canRetry = status.state == SearchSourceState.TIMED_OUT || status.state == SearchSourceState.ERROR
    val borderColor = when (status.state) {
        SearchSourceState.LOADING -> GlassColors.AccentCyan.copy(alpha = 0.5f)
        SearchSourceState.OK -> GlassColors.Emerald.copy(alpha = 0.55f)
        SearchSourceState.EMPTY -> GlassColors.GlassBorder
        SearchSourceState.TIMED_OUT -> Color(0xFFF59E0B).copy(alpha = 0.65f)
        SearchSourceState.ERROR -> GlassColors.Rose.copy(alpha = 0.65f)
    }
    val textColor = when (status.state) {
        SearchSourceState.LOADING -> GlassColors.AccentCyan
        SearchSourceState.OK -> GlassColors.Emerald
        SearchSourceState.EMPTY -> GlassColors.TextTertiary
        SearchSourceState.TIMED_OUT -> Color(0xFFFBBF24)
        SearchSourceState.ERROR -> GlassColors.Rose
    }
    val statusText = when (status.state) {
        SearchSourceState.LOADING -> "${status.label}: ..."
        SearchSourceState.OK -> "${status.label}: ${status.count}"
        SearchSourceState.EMPTY -> "${status.label}: 0"
        SearchSourceState.TIMED_OUT -> "${status.label}: timed out"
        SearchSourceState.ERROR -> "${status.label}: failed"
    }

    GlassPillButton(
        onClick = { if (canRetry) onRetry() },
        borderColor = borderColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (status.state == SearchSourceState.LOADING) {
                CircularProgressIndicator(
                    color = GlassColors.AccentCyan,
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                )
            }
            Text(
                text = statusText,
                color = textColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (canRetry) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Retry ${status.label}",
                    tint = textColor,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "Retry",
                    color = GlassColors.TextPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

private fun filterByMediaType(items: List<Meta>, typeFilter: String): List<Meta> = when (typeFilter) {
    "movie" -> items.filter { it.type.equals("movie", ignoreCase = true) }
    "series" -> items.filter { it.type.equals("series", ignoreCase = true) || it.type.equals("tv", ignoreCase = true) }
    else -> items
}
