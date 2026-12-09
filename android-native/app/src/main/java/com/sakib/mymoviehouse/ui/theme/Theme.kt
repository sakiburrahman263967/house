package com.sakib.mymoviehouse.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val BackgroundVerticalBrush = Brush.verticalGradient(
    colors = listOf(
        GlassColors.BackgroundTop,
        GlassColors.BackgroundMid,
        GlassColors.BackgroundBottom,
    )
)

private val OrbBlueStops = listOf(GlassColors.OrbBlue.copy(alpha = 0.55f), Color.Transparent)
private val OrbCyanStops = listOf(GlassColors.OrbCyan.copy(alpha = 0.45f), Color.Transparent)
private val OrbIndigoStops = listOf(GlassColors.OrbIndigo.copy(alpha = 0.50f), Color.Transparent)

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

/** Deep spatial gradient backdrop with cached radial ambient light orbs on Android 12+ and lightweight solid backdrop on older phones. */
@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val supportsRichBackdrop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Box(
        modifier = if (supportsRichBackdrop) {
            modifier
                .fillMaxSize()
                .background(BackgroundVerticalBrush)
        } else {
            modifier
                .fillMaxSize()
                .background(GlassColors.BackgroundTop)
        }
    ) {
        if (supportsRichBackdrop) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val blueRadius = 160.dp.toPx()
                        val blueCenter = Offset(80.dp.toPx(), 100.dp.toPx())
                        val blueBrush = Brush.radialGradient(OrbBlueStops, center = blueCenter, radius = blueRadius)

                        val cyanRadius = 140.dp.toPx()
                        val cyanCenter = Offset(size.width - 50.dp.toPx(), 280.dp.toPx())
                        val cyanBrush = Brush.radialGradient(OrbCyanStops, center = cyanCenter, radius = cyanRadius)

                        val indigoRadius = 170.dp.toPx()
                        val indigoCenter = Offset(size.width * 0.5f, size.height - 50.dp.toPx())
                        val indigoBrush = Brush.radialGradient(OrbIndigoStops, center = indigoCenter, radius = indigoRadius)

                        onDrawBehind {
                            drawCircle(brush = blueBrush, radius = blueRadius, center = blueCenter)
                            drawCircle(brush = cyanBrush, radius = cyanRadius, center = cyanCenter)
                            drawCircle(brush = indigoBrush, radius = indigoRadius, center = indigoCenter)
                        }
                    }
            )
        }
        content()
    }
}
