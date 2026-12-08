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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sakib.mymoviehouse.data.model.Meta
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

    val filteredResults = when (state.typeFilter) {
        "movie" -> state.results.filter { it.type == "movie" }
        "series" -> state.results.filter { it.type == "series" || it.type == "tv" }
        else -> state.results
    }

    val trendingMovies = state.suggestedTrending.filter { it.displayTitle.isNotBlank() }

    val quickSuggestions = listOf("Action", "Marvel", "Sci-Fi", "Series", "Thriller", "Horror", "Animation", "Bangla", "Anime")
    val matchingSuggestions = if (state.query.isNotBlank()) {
        quickSuggestions.filter { it.contains(state.query, true) } + recentSearches.filter { it.contains(state.query, true) }
    } else {
        emptyList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "Search & Discover",
            color = Color.White,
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
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    cursorColor = GlassColors.Accent,
                ),
            )
        }

        // Live Search Suggestions (clickable media items open Details directly)
        if (state.query.isNotBlank() && state.liveSuggestions.isNotEmpty()) {
            val ctx = LocalContext.current
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                contentPadding = 10.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Quick Matches",
                        color = GlassColors.AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    state.liveSuggestions.take(4).forEach { metaItem ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.04f))
                                .clickable { onMovieClick(metaItem) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(34.dp)
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(GlassColors.GlassFillStrong),
                                contentAlignment = Alignment.Center,
                            ) {
                                val thumb = metaItem.poster ?: metaItem.bestBackdrop
                                if (!thumb.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(ctx)
                                            .data(thumb)
                                            .size(96, 136)
                                            .allowRgb565(true)
                                            .memoryCachePolicy(CachePolicy.ENABLED)
                                            .diskCachePolicy(CachePolicy.ENABLED)
                                            .crossfade(false)
                                            .build(),
                                        contentDescription = metaItem.displayTitle,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                } else {
                                    Icon(Icons.Filled.Movie, null, tint = GlassColors.TextTertiary, modifier = Modifier.size(16.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = metaItem.displayTitle,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = listOfNotNull(
                                    if (metaItem.type == "series" || metaItem.type == "tv") "SERIES" else "MOVIE",
                                    metaItem.displayYear.takeIf { it.isNotBlank() },
                                    metaItem.displayRating?.let { "★ $it" },
                                ).joinToString(" • ")
                                Text(sub, color = GlassColors.TextTertiary, fontSize = 10.sp, maxLines = 1)
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Open Details",
                                tint = GlassColors.AccentCyan,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        } else if (matchingSuggestions.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Search Suggestions", color = GlassColors.AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    matchingSuggestions.distinct().take(6).forEach { suggestion ->
                        GlassPillButton(onClick = { viewModel.submitSearch(suggestion) }) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.Search, null, tint = GlassColors.AccentHover, modifier = Modifier.size(12.dp))
                                Text(suggestion, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Type Filter Pills
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("all" to "All", "movie" to "Movies", "series" to "TV Series").forEach { (key, label) ->
                val selected = state.typeFilter == key
                if (selected) {
                    AccentPillButton(onClick = { viewModel.setTypeFilter(key) }) {
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                } else {
                    GlassPillButton(onClick = { viewModel.setTypeFilter(key) }) {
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
        }

        if (state.isSearching) {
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
                            text = "Searching Stremio/Nuvio addons & catalogs...",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Querying catalogs directly from your device...",
                            color = GlassColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        if (state.query.isBlank()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 110.dp),
            ) {
                if (recentSearches.isNotEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Recent Searches", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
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
                                recentSearches.forEach { term ->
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
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text("Suggested Movies & Series", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    itemsIndexed(
                        items = state.suggestedTrending,
                        key = { idx, it -> "trend_${idx}_${it.id}_${it.displayTitle}" },
                    ) { _, movie ->
                        PosterGlassCard(
                            meta = movie,
                            cardWidth = null,
                            onClick = { onMovieClick(movie) },
                        )
                    }
                }
            }
        } else if (!state.error.isNullOrBlank()) {
            BackendErrorCard(
                title = "Search Connection Issue",
                message = state.error.orEmpty(),
                onRetry = { viewModel.submitSearch() },
                onOpenSettings = onOpenSettings,
            )
        } else if (!state.isSearching && filteredResults.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "No results found for \"${state.query}\". Try another keyword or category.",
                    color = GlassColors.TextSecondary,
                    fontSize = 13.sp,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 108.dp),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 110.dp),
            ) {
                itemsIndexed(
                    items = filteredResults,
                    key = { idx, it -> "sr_${idx}_${it.id}_${it.displayTitle}" },
                ) { _, movie ->
                    PosterGlassCard(
                        meta = movie,
                        cardWidth = null,
                        onClick = { onMovieClick(movie) },
                    )
                }
            }
        }
    }
}
