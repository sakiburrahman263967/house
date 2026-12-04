package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Apple VisionOS "Liquid Glass Neumorphism" theme. */
@Composable
fun LiquidGlassTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = GlassColors.Accent,
        secondary = GlassColors.AccentCyan,
        background = GlassColors.BackgroundTop,
        surface = GlassColors.GlassFill,
        surfaceVariant = GlassColors.GlassFillStrong,
        onPrimary = Color.White,
        onSecondary = Color.White,
        onBackground = Color.White,
        onSurface = Color.White,
        onSurfaceVariant = GlassColors.TextSecondary,
        outline = GlassColors.GlassBorder,
    )
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

/** Deep spatial gradient backdrop with soft radial ambient light orbs behind glass layers. */
@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        GlassColors.BackgroundTop,
                        GlassColors.BackgroundMid,
                        GlassColors.BackgroundBottom,
                    )
                )
            )
    ) {
        // Radial gradients naturally feather to transparent without heavy blur passes
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = (-80).dp, y = (-60).dp)
                .size(320.dp)
                .background(
                    Brush.radialGradient(listOf(GlassColors.OrbBlue.copy(alpha = 0.55f), Color.Transparent)),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 90.dp, y = 140.dp)
                .size(280.dp)
                .background(
                    Brush.radialGradient(listOf(GlassColors.OrbCyan.copy(alpha = 0.45f), Color.Transparent)),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = 120.dp)
                .size(340.dp)
                .background(
                    Brush.radialGradient(listOf(GlassColors.OrbIndigo.copy(alpha = 0.50f), Color.Transparent)),
                    shape = CircleShape
                )
        )
        content()
    }
}
