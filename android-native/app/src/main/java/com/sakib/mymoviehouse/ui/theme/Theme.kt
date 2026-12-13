package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource

@Composable
fun LiquidGlassTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = GlassColors.Accent,
        secondary = GlassColors.Secondary,
        background = Color(0xFF08090B),
        surface = GlassColors.Surface,
        surfaceVariant = GlassColors.SurfaceVariant,
        onPrimary = Color.White,
        onSecondary = Color(0xFF111216),
        onBackground = GlassColors.TextPrimary,
        onSurface = GlassColors.TextPrimary,
        onSurfaceVariant = GlassColors.TextSecondary,
        outline = GlassColors.GlassBorder,
    )
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.fillMaxSize().background(Color(0xFF08090B))) {
        Image(
            painter = painterResource(com.sakib.mymoviehouse.R.drawable.liquid_marble_texture),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.46f),
        )
        content()
    }
}
