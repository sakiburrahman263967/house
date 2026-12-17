package com.sakib.mymoviehouse.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import com.sakib.mymoviehouse.ui.theme.HeroOverlayColors
import com.sakib.mymoviehouse.ui.theme.ThemeStore
import com.sakib.mymoviehouse.util.MediaImageUrl
import kotlin.math.abs

private val AvatarPaletteLight = listOf(
    Color(0xFF1E3A5F),
    Color(0xFF3B2F63),
    Color(0xFF1F4E46),
    Color(0xFF5C3A21),
    Color(0xFF4A2545),
    Color(0xFF2B4162),
)

private val AvatarPaletteDark = listOf(
    Color(0xFF25374D),
    Color(0xFF3A2E56),
    Color(0xFF1F423C),
    Color(0xFF4A3324),
    Color(0xFF462742),
    Color(0xFF2F3E4E),
)

/**
 * Poster/backdrop/still image with a clean themed placeholder (artwork + optional title)
 * whenever the URL is null, fails to load, or resolves to Imgur's 161x81 removed placeholder.
 */
@Composable
fun MediaPosterImage(
    url: String?,
    title: String?,
    modifier: Modifier = Modifier,
    widthPx: Int = 300,
    heightPx: Int = 450,
    isBackdrop: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
    showTitleOnPlaceholder: Boolean = true,
    darkSurface: Boolean = false,
) {
    val context = LocalContext.current
    val isLight = ThemeStore.isLightCompose && !darkSurface
    val resolvedUrl = remember(url, isBackdrop) {
        if (isBackdrop) MediaImageUrl.normalizeBackdrop(url)
        else MediaImageUrl.normalizePoster(url)
    }
    var loadFailed by remember(resolvedUrl) { mutableStateOf(false) }
    var loadedOk by remember(resolvedUrl) { mutableStateOf(false) }

    val placeholderBrush = remember(isLight) {
        if (isLight) {
            Brush.verticalGradient(
                colors = listOf(Color(0xFFE2E8F0), Color(0xFFCBD5E1)),
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(Color(0xFF1F2229), Color(0xFF121418)),
            )
        }
    }
    val placeholderIconTint = if (isLight) Color(0xFF475569) else Color(0xFF94A3B8)
    val placeholderTextColor = if (isLight) Color(0xFF1E293B) else HeroOverlayColors.TextSecondary

    Box(modifier = modifier) {
        if (resolvedUrl == null || loadFailed || !loadedOk) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(placeholderBrush)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Movie,
                        contentDescription = null,
                        tint = placeholderIconTint,
                        modifier = Modifier.size(if (showTitleOnPlaceholder) 28.dp else 18.dp),
                    )
                    val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Untitled", ignoreCase = true) }
                    if (showTitleOnPlaceholder && cleanTitle != null) {
                        Text(
                            text = cleanTitle,
                            color = placeholderTextColor,
                            fontSize = if (isBackdrop) 12.sp else 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = if (isBackdrop) 2 else 3,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 14.sp,
                        )
                    }
                }
            }
        }

        if (resolvedUrl != null && !loadFailed) {
            val request = remember(context, resolvedUrl, widthPx, heightPx) {
                ImageRequest.Builder(context)
                    .data(resolvedUrl)
                    .size(widthPx, heightPx)
                    .precision(Precision.INEXACT)
                    .allowRgb565(true)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                onSuccess = { state ->
                    val drawable = state.result.drawable
                    if (MediaImageUrl.isImgurRemovedDimensions(
                            url = resolvedUrl,
                            width = drawable.intrinsicWidth,
                            height = drawable.intrinsicHeight,
                        )
                    ) {
                        loadFailed = true
                        loadedOk = false
                    } else {
                        loadedOk = true
                    }
                },
                onError = {
                    loadFailed = true
                    loadedOk = false
                },
            )
        }
    }
}

/**
 * Circular cast/person avatar that displays a deterministic-tint initials badge
 * whenever the photo URL is missing, fails to load, or returns a removed placeholder.
 */
@Composable
fun PersonAvatar(
    name: String,
    photoUrl: String?,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
) {
    val context = LocalContext.current
    val isLight = ThemeStore.isLightCompose
    val resolvedUrl = remember(photoUrl) { MediaImageUrl.normalizeCastPhoto(photoUrl) }
    val initials = remember(name) { MediaImageUrl.initialsForName(name) }
    val bgColor = remember(name, isLight) {
        val palette = if (isLight) AvatarPaletteLight else AvatarPaletteDark
        val idx = abs(name.trim().lowercase().hashCode()) % palette.size
        palette[idx]
    }
    var loadFailed by remember(resolvedUrl) { mutableStateOf(false) }
    var loadedOk by remember(resolvedUrl) { mutableStateOf(false) }
    val pixelSize = remember(size) { (size.value * 3f).toInt().coerceIn(96, 320) }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (resolvedUrl == null || loadFailed || !loadedOk) {
            Text(
                text = initials,
                color = Color.White,
                fontSize = (size.value * 0.34f).coerceIn(12f, 24f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }

        if (resolvedUrl != null && !loadFailed) {
            val request = remember(context, resolvedUrl, pixelSize) {
                ImageRequest.Builder(context)
                    .data(resolvedUrl)
                    .size(pixelSize, pixelSize)
                    .precision(Precision.INEXACT)
                    .allowRgb565(true)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onSuccess = { state ->
                    val drawable = state.result.drawable
                    if (MediaImageUrl.isImgurRemovedDimensions(
                            url = resolvedUrl,
                            width = drawable.intrinsicWidth,
                            height = drawable.intrinsicHeight,
                        )
                    ) {
                        loadFailed = true
                        loadedOk = false
                    } else {
                        loadedOk = true
                    }
                },
                onError = {
                    loadFailed = true
                    loadedOk = false
                },
            )
        }
    }
}
