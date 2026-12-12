package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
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
 * Flat card: solid #1A1A1A fill, rounded corners, no border, no highlight,
 * no gradient, no blur, no shadow.
 *
 * The [blur], [fillBrush] and [borderColor] parameters are kept only so
 * existing call sites keep compiling; they are intentionally ignored so
 * no screen can reintroduce blur, gradients or borders.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    blur: Dp = 0.dp,
    contentPadding: Dp = 16.dp,
    fillBrush: Brush? = null,
    borderColor: Color = Color.Transparent,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val baseModifier = modifier
        .clip(shape)
        .background(GlassColors.SurfaceVariant, shape)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)

    Box(
        modifier = baseModifier,
        content = {
            Box(
                modifier = Modifier.padding(contentPadding),
                content = content,
            )
        },
    )
}

/**
 * Flat pill button: solid #1A1A1A or #2C2C2C fill, no border, no shadow.
 *
 * [borderColor] is kept for source compatibility and intentionally ignored.
 */
@Composable
fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = GlassColors.SurfaceVariant,
    borderColor: Color = Color.Transparent,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = containerColor,
        modifier = modifier,
    ) { content() }
}

/**
 * Solid accent pill CTA button: solid accent color, no border, no shadowElevation.
 * Used very rarely (play / CTA only).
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
        color = GlassColors.Accent,
        modifier = modifier,
    ) { content() }
}
