package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Light white theme. Soft white background with dark text.
 */
@Composable
fun LiquidGlassTheme(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        primary = GlassColors.Primary,
        secondary = GlassColors.Secondary,
        background = GlassColors.Background,
        surface = GlassColors.Surface,
        surfaceVariant = GlassColors.SurfaceVariant,
        onPrimary = Color.White,
        onSecondary = Color.White,
        onBackground = GlassColors.TextPrimary,
        onSurface = GlassColors.TextPrimary,
        onSurfaceVariant = GlassColors.TextSecondary,
        outline = GlassColors.GlassBorder,
    )
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

/**
 * Soft white background fill.
 */
@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier.fillMaxSize().background(GlassColors.Background),
    ) {
        content()
    }
}
