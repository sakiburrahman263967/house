package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap

/**
 * Process-wide cache for the decoded marble bitmap.
 *
 * The drawable is decoded and down-sampled exactly once per process, no
 * matter how many [MarbleBackground] instances are composed (Home, Details,
 * Settings, app background). Scrolling lists therefore never re-decode it.
 * A null value means the drawable was missing/undecodable; callers fall
 * back to the gradient only.
 */
private object MarbleBitmapCache {
    @Volatile
    private var cached: androidx.compose.ui.graphics.ImageBitmap? = null

    @Volatile
    private var attempted: Boolean = false

    fun get(context: android.content.Context): androidx.compose.ui.graphics.ImageBitmap? {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            if (attempted) return null
            attempted = true
            cached = runCatching {
                val drawable = ContextCompat.getDrawable(
                    context.applicationContext,
                    com.sakib.mymoviehouse.R.drawable.bg_marble,
                ) ?: return@runCatching null
                val srcW = drawable.intrinsicWidth.coerceAtLeast(1)
                val srcH = drawable.intrinsicHeight.coerceAtLeast(1)
                val scale = minOf(1f, 720f / maxOf(srcW, srcH))
                val dstW = (srcW * scale).toInt().coerceAtLeast(1)
                val dstH = (srcH * scale).toInt().coerceAtLeast(1)
                drawable.toBitmap(dstW, dstH).asImageBitmap()
            }.getOrNull()
            return cached
        }
    }
}

/**
 * Mixed Marble backdrop.
 *
 * Draws the supplied marble image (res/drawable-nodpi/bg_marble.png) at the
 * given [intensity] (0f..1f) over a Black -> Graphite vertical gradient.
 * The bitmap is decoded once and down-sampled to at most 720px on its long
 * edge, then cached in memory, so scrolling lists never re-decode it and no
 * per-frame blur is applied. If the drawable is missing or fails to decode,
 * only the gradient is drawn — this composable never crashes.
 *
 * [topFade] = true adds a Black gradient fade below the top area so header
 * text stays readable (Home / Details / Settings headers).
 */
@Composable
fun MarbleBackground(
    modifier: Modifier = Modifier,
    intensity: Float = 0.25f,
    topFade: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    // Decoded once per process via MarbleBitmapCache; remember only holds
    // the reference so recomposition never re-decodes.
    val marbleBitmap = remember { MarbleBitmapCache.get(context) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(GlassColors.Black, GlassColors.Graphite)
                )
            )
    ) {
        if (marbleBitmap != null) {
            Image(
                bitmap = marbleBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(intensity.coerceIn(0f, 1f)),
            )
        }
        // If the bitmap is null (drawable missing/undecodable) only the
        // Black -> Graphite gradient drawn above is shown. Never crashes.
        if (topFade) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                GlassColors.Black.copy(alpha = 0.55f),
                                GlassColors.Black,
                            ),
                            startY = 0f,
                            endY = Float.POSITIVE_INFINITY,
                        )
                    )
            )
        }
        content()
    }
}
