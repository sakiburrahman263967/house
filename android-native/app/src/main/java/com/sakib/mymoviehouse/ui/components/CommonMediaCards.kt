package com.sakib.mymoviehouse.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape

/** Reusable 2:3 VisionOS Liquid Glass poster card for rows and grids. */
@Composable
fun PosterGlassCard(
    meta: Meta,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardWidth: Dp? = 132.dp,
) {
    val context = LocalContext.current
    val colModifier = if (cardWidth != null) {
        modifier.width(cardWidth).clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth().clickable(onClick = onClick)
    }

    Column(
        modifier = colModifier,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        GlassCard(
            modifier = if (cardWidth != null) {
                Modifier.width(cardWidth).height(194.dp)
            } else {
                Modifier.fillMaxWidth().aspectRatio(0.67f)
            },
            shape = RoundedCornerShape(20.dp),
            contentPadding = 0.dp,
            borderColor = GlassColors.GlassBorder,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val img = meta.poster?.takeIf { it.isNotBlank() } ?: meta.backdrop
                if (!img.isNullOrBlank()) {
                    val imageRequest = remember(context, img) {
                        ImageRequest.Builder(context)
                            .data(img)
                            .size(280, 420)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = meta.displayTitle,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Movie,
                            contentDescription = null,
                            tint = GlassColors.TextTertiary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }

                // Type Pill (Series / Movie)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                        .clip(PillShape)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (meta.type == "series" || meta.type == "tv") "TV" else "FILM",
                        color = GlassColors.AccentCyan,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }

                // Rating Pill
                val rating = meta.displayRating
                if (!rating.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(7.dp)
                            .clip(PillShape)
                            .background(Color.Black.copy(alpha = 0.7f))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Star,
                                contentDescription = null,
                                tint = GlassColors.Gold,
                                modifier = Modifier.size(10.dp),
                            )
                            Text(
                                text = rating,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        Column(modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = meta.displayTitle,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = meta.character?.takeIf { it.isNotBlank() } ?: meta.displayYear
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Liquid Glass loading card for direct on-device TMDB, addon, and local scraper loading. */
@Composable
fun ServerWakeLoadingCard(
    title: String = "Loading Spatial Catalogs...",
    modifier: Modifier = Modifier,
) {
    GlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        contentPadding = 24.dp,
        borderColor = GlassColors.GlassBorderBright,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            CircularProgressIndicator(color = GlassColors.Accent)
            Text(
                text = title,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Fetching directly from TMDB, Stremio/Nuvio addons, and local sources...",
                color = GlassColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Liquid Glass error card with Retry and Settings actions. */
@Composable
fun BackendErrorCard(
    message: String,
    onRetry: (() -> Unit)? = null,
    onOpenSettings: () -> Unit,
    title: String = "Source Connection Error",
    modifier: Modifier = Modifier,
) {
    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            Text(
                text = message,
                color = GlassColors.Rose,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                if (onRetry != null) {
                    AccentPillButton(onClick = onRetry) {
                        Text(
                            text = "Retry",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }
                GlassPillButton(onClick = onOpenSettings) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Settings, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text("Settings", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** 16:9 Landscape Cinema Mode card for Streaming Platforms shelf & Full-Screen Platform Modal. */
@Composable
fun LandscapePlatformCard(
    meta: Meta,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardWidth: Dp? = 228.dp,
) {
    val context = LocalContext.current
    val baseMod = if (cardWidth != null) modifier.width(cardWidth) else modifier.fillMaxWidth()

    GlassCard(
        modifier = baseMod,
        shape = RoundedCornerShape(18.dp),
        contentPadding = 0.dp,
        borderColor = GlassColors.GlassBorder,
        onClick = onClick,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(GlassColors.GlassFill),
            ) {
                val img = meta.backdrop?.takeIf { it.isNotBlank() }
                    ?: meta.background?.takeIf { it.isNotBlank() }
                    ?: meta.poster
                if (!img.isNullOrBlank()) {
                    val imageRequest = remember(context, img) {
                        ImageRequest.Builder(context)
                            .data(img)
                            .size(480, 270)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = meta.displayTitle,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Movie, null, tint = GlassColors.TextTertiary, modifier = Modifier.size(30.dp))
                    }
                }

                // Type badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(PillShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    val badgeText = when {
                        meta.isDocumentary == true -> "DOC"
                        meta.type == "series" || meta.type == "tv" -> "SERIES"
                        else -> "MOVIE"
                    }
                    Text(badgeText, color = GlassColors.AccentCyan, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                }

                val rating = meta.displayRating
                if (!rating.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(PillShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(Icons.Filled.Star, null, tint = GlassColors.Gold, modifier = Modifier.size(10.dp))
                            Text(rating, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = meta.displayTitle,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta.displayYear.isNotBlank()) {
                    Text(
                        text = meta.displayYear,
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Spatial UI footer matching the web app bottom branding. */
@Composable
fun SpatialBrandingFooter(modifier: Modifier = Modifier) {
    GlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        contentPadding = 16.dp,
        borderColor = GlassColors.GlassBorder,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "My-Movie-House",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                )
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(GlassColors.Accent.copy(alpha = 0.22f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Spatial UI v1.0",
                        color = GlassColors.AccentHover,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                text = "Designed & Developed by Sakibur Rahman",
                color = GlassColors.TextTertiary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

