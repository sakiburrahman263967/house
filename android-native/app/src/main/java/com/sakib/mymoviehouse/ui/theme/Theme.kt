package com.sakib.mymoviehouse.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Pure black flat theme. Replaces the VisionOS "Liquid Glass" look.
 * Background is a solid black Box — no gradients, no orbs, no blur.
 */
@Composable
fun LiquidGlassTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = GlassColors.Primary,
        secondary = GlassColors.Secondary,
        background = GlassColors.Background,
        surface = GlassColors.Surface,
        surfaceVariant = GlassColors.SurfaceVariant,
        onPrimary = Color.White,
        onSecondary = Color.White,
        onBackground = Color.White,
        onSurface = Color.White,
        onSurfaceVariant = GlassColors.TextSecondary,
        outline = GlassColors.GlassBorder,
    )
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

/**
 * Plain black background. No gradient, no radial orbs, no blur.
 * Content is drawn on top of a solid #000000 fill.
 */
@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier.fillMaxSize().background(Color.Black),
    ) {
        content()
    }
}
