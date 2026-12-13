package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Mixed Marble backdrop — gradient only (no background image).
 *
 * A rich Black -> Charcoal -> Graphite vertical gradient with a soft
 * diagonal sheen gives the flowing-marble feel without any bitmap decode,
 * so scrolling lists stay smooth. [intensity] is kept for source
 * compatibility and no longer affects the drawing.
 *
 * [topFade] = true adds a Black gradient fade below the top area so header
 * text stays readable (Home / Details / Settings headers).
 */
@Composable
fun MarbleBackground(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") intensity: Float = 0.25f,
    topFade: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    // Gradient-only backdrop: no bitmap decode, no per-frame work.
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        GlassColors.Black,
                        GlassColors.Charcoal,
                        GlassColors.Graphite,
                    )
                )
            )
    ) {
        // Soft diagonal sheen (top-left light) for the flowing marble feel.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            GlassColors.White.copy(alpha = 0.05f),
                            Color.Transparent,
                            GlassColors.White.copy(alpha = 0.03f),
                        ),
                        start = androidx.compose.ui.geometry.Offset(0f, 0f),
                        end = androidx.compose.ui.geometry.Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                    )
                )
        )
        if (topFade) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                GlassColors.Black.copy(alpha = 0.35f),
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
