package com.sakib.mymoviehouse.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Mixed Marble Material3 scheme.
 *
 * background=Black, surface=Graphite, surfaceVariant=Slate, primary=White,
 * onPrimary=Black, secondary=Silver, onSurface=Pearl, outline=Silver@30%.
 * Semantic error/success/warning colours are unchanged.
 */
@Composable
fun LiquidGlassTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = GlassColors.White,
        onPrimary = GlassColors.Black,
        primaryContainer = GlassColors.Slate,
        onPrimaryContainer = GlassColors.Pearl,
        secondary = GlassColors.Silver,
        onSecondary = GlassColors.Black,
        secondaryContainer = GlassColors.Charcoal,
        onSecondaryContainer = GlassColors.Pearl,
        background = GlassColors.Black,
        onBackground = GlassColors.Pearl,
        surface = GlassColors.Graphite,
        onSurface = GlassColors.Pearl,
        surfaceVariant = GlassColors.Slate,
        onSurfaceVariant = GlassColors.Silver,
        outline = GlassColors.Silver.copy(alpha = 0.30f),
        outlineVariant = GlassColors.Silver.copy(alpha = 0.15f),
        error = GlassColors.Error,
        onError = GlassColors.White,
        errorContainer = GlassColors.Charcoal,
        onErrorContainer = GlassColors.Pearl,
    )
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

/**
 * App-wide marble backdrop (~55% visible — lightened so the white marble
 * veins show through the dark base).
 * Kept for source compatibility; delegates to [MarbleBackground].
 */
@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    MarbleBackground(modifier = modifier, intensity = 0.55f, topFade = false, content = content)
}
