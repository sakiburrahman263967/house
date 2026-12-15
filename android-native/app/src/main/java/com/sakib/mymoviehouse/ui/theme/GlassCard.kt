package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val PillShape = RoundedCornerShape(50.dp)

/**
 * Dual-mode card:
 * - Dark mode: Frosted dark-glass card (Graphite + Silver@30% outline).
 * - Light mode: Neomorphism White UI card (soft elevation + top-left white highlight + soft bottom-right shadow rim).
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    blur: Dp = 0.dp,
    contentPadding: Dp = 16.dp,
    fillBrush: Brush? = null,
    borderColor: Color = GlassColors.GlassBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isLight = ThemeStore.isLightCompose
    val effectiveModifier = if (isLight) {
        modifier
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = Color(0xFF94A3B8).copy(alpha = 0.35f),
                spotColor = Color(0xFF94A3B8).copy(alpha = 0.35f),
            )
            .clip(shape)
            .background(GlassColors.CardFill, shape)
            .border(
                width = 1.2.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White,
                        borderColor,
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                ),
                shape = shape,
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    } else {
        modifier
            .clip(shape)
            .background(GlassColors.CardFill, shape)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    }

    Box(
        modifier = effectiveModifier,
        content = {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = if (isLight) {
                                listOf(
                                    Color.White.copy(alpha = 0.65f),
                                    Color(0xFFE2E8F0).copy(alpha = 0.25f),
                                )
                            } else {
                                listOf(
                                    GlassColors.White.copy(alpha = 0.06f),
                                    Color.Transparent,
                                )
                            }
                        ),
                        shape,
                    )
            )
            Box(
                modifier = Modifier.padding(contentPadding),
                content = content,
            )
        },
    )
}

/**
 * Secondary pill button: frosted Graphite in dark mode, soft raised Neomorphism pill in light mode.
 */
@Composable
fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = GlassColors.GlassFill,
    borderColor: Color = GlassColors.GlassBorder,
    content: @Composable () -> Unit,
) {
    val isLight = ThemeStore.isLightCompose
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = containerColor,
        shadowElevation = if (isLight) 4.dp else 0.dp,
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (isLight && borderColor == GlassColors.GlassBorder) Color.White.copy(alpha = 0.9f) else borderColor,
        ),
        modifier = modifier,
    ) { content() }
}

/**
 * Primary pill CTA button: White fill with black content (onPrimary).
 * Content colours are forced to Black via CompositionLocal so existing
 * call sites that set explicit white text/icon colours stay readable.
 * Used for the main action (Play / selected tab / primary CTA) only.
 */
@Composable
fun AccentPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = GlassColors.White,
        contentColor = GlassColors.Black,
        modifier = modifier,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides GlassColors.Black,
        ) { content() }
    }
}
