package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Dual-mode backdrop — gradient only (no background image).
 *
 * Dark mode: Black -> Charcoal -> Graphite with soft sheen.
 * Light Neomorphism mode: Soft #EAEEF3 -> #F2F5F9 -> #E2E8F0 gradient.
 */
@Composable
fun MarbleBackground(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") intensity: Float = 0.25f,
    topFade: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    val isLight by ThemeStore.isLight.collectAsStateWithLifecycle()

    val bgColors = if (isLight) {
        listOf(Color(0xFFEAEEF3), Color(0xFFF2F5F9), Color(0xFFE5EAF2))
    } else {
        listOf(GlassColors.Black, GlassColors.Charcoal, GlassColors.Graphite)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(colors = bgColors)
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = if (isLight) {
                            listOf(
                                Color.White.copy(alpha = 0.45f),
                                Color.Transparent,
                                Color(0xFFCBD5E1).copy(alpha = 0.15f),
                            )
                        } else {
                            listOf(
                                GlassColors.White.copy(alpha = 0.05f),
                                Color.Transparent,
                                GlassColors.White.copy(alpha = 0.03f),
                            )
                        },
                        start = Offset(0f, 0f),
                        end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                    )
                )
        )
        if (topFade) {
            val fadeEnd = if (isLight) Color(0xFFEAEEF3) else GlassColors.Black
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                fadeEnd.copy(alpha = 0.35f),
                                fadeEnd,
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
