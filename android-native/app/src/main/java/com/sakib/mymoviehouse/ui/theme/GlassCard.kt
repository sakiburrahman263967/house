package com.sakib.mymoviehouse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val PillShape = RoundedCornerShape(50.dp)

/**
 * Dual-mode card:
 * - Dark mode: Frosted dark-glass card (Graphite + Silver@30% outline).
 * - Light mode: Elevated crisp white card with defined slate border for clear separation.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    blur: Dp = 0.dp,
    contentPadding: Dp = 16.dp,
    fillBrush: Brush? = null,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isLight = ThemeStore.isLightCompose
    val cardBg = if (isLight) MaterialTheme.colorScheme.surface else GlassColors.CardFill
    val effectiveModifier = if (isLight) {
        modifier
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = GlassColors.Shadow,
                spotColor = GlassColors.Shadow,
            )
            .clip(shape)
            .background(cardBg, shape)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    } else {
        modifier
            .clip(shape)
            .background(cardBg, shape)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    }

    Box(
        modifier = effectiveModifier,
        content = {
            if (fillBrush != null) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(fillBrush, shape)
                )
            } else if (!isLight) {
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
            }
            Box(
                modifier = Modifier.padding(contentPadding),
                content = content,
            )
        },
    )
}

/**
 * Secondary pill button: frosted Graphite in dark mode, crisp elevated pill with visible border in light mode.
 */
@Composable
fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = GlassColors.GlassFill,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    content: @Composable () -> Unit,
) {
    val isLight = ThemeStore.isLightCompose
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = containerColor,
        shadowElevation = if (isLight) 2.dp else 0.dp,
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = borderColor,
        ),
        modifier = modifier,
    ) { content() }
}

/**
 * Primary pill CTA button using MaterialTheme primary / onPrimary tokens.
 */
@Composable
fun AccentPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = colors.primary,
        contentColor = colors.onPrimary,
        shadowElevation = if (ThemeStore.isLightCompose) 2.dp else 0.dp,
        modifier = modifier,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides colors.onPrimary,
        ) { content() }
    }
}
