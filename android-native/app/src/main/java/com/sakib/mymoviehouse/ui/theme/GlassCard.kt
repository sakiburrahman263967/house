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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val PillShape = RoundedCornerShape(50.dp)

/**
 * Frosted dark-glass card: Graphite at 85% alpha with a 1dp Silver@30%
 * border, rounded corners, no blur, no shadow.
 *
 * The [blur] and [fillBrush] parameters are kept only so existing call
 * sites keep compiling; they are intentionally ignored. [borderColor]
 * defaults to Silver@30% and is honoured when a caller passes one.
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
    val baseModifier = modifier
        .clip(shape)
        .background(GlassColors.CardFill, shape)
        .border(1.dp, borderColor, shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)

    Box(
        modifier = baseModifier,
        content = {
            // Subtle top highlight for a frosted-glass sheen (static brush,
            // no per-frame cost).
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                GlassColors.White.copy(alpha = 0.06f),
                                Color.Transparent,
                            )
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
 * Secondary pill button: frosted Graphite fill with a Silver@30% outline.
 * Callers may override [containerColor]/[borderColor] (e.g. semantic tints).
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
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = containerColor,
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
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
