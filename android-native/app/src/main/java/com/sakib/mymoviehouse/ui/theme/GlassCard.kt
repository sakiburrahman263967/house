package com.sakib.mymoviehouse.ui.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val PillShape = RoundedCornerShape(50)

private val DefaultGlassFillBrush = Brush.verticalGradient(
    listOf(GlassColors.GlassFillStrong, GlassColors.GlassFill)
)

private val LegacySolidTranslucentFill = Color(0xCC11192D)

/**
 * Apple VisionOS "Liquid Glass Neumorphism" container:
 * - Android 12+ (API 31+): Translucent vertical glass sheen, optional blurred layer (never blurring child content),
 *   1dp translucent rim + specular highlight + bottom rim.
 * - Android 11 and older (< API 31): Disables blur and extra overdraw passes, using a fast solid translucent background.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    blur: Dp = 0.dp,
    contentPadding: Dp = 16.dp,
    fillBrush: Brush = DefaultGlassFillBrush,
    borderColor: Color = GlassColors.GlassBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val baseModifier = if (supportsBlur) {
        modifier
            .clip(shape)
            .then(if (blur <= 0.dp) Modifier.background(fillBrush, shape) else Modifier)
            .border(BorderStroke(1.dp, borderColor), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .drawWithContent {
                drawContent()
                drawLine(
                    color = GlassColors.GlassHighlight,
                    start = Offset(size.width * 0.06f, 0.5f),
                    end = Offset(size.width * 0.94f, 0.5f),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = GlassColors.GlassBottomRim,
                    start = Offset(size.width * 0.08f, size.height - 0.5f),
                    end = Offset(size.width * 0.92f, size.height - 0.5f),
                    strokeWidth = 1.dp.toPx(),
                )
            }
    } else {
        // Android 11 or older: disable blur and specular overdraw; use fast solid translucent surface
        modifier
            .clip(shape)
            .background(LegacySolidTranslucentFill, shape)
            .border(BorderStroke(1.dp, borderColor), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    }

    Box(
        modifier = baseModifier,
        content = {
            if (supportsBlur && blur > 0.dp) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .blur(blur)
                        .background(fillBrush, shape)
                )
            }
            Box(
                modifier = Modifier.padding(contentPadding),
                content = content,
            )
        },
    )
}

/** Translucent Liquid Glass pill button. */
@Composable
fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = GlassColors.GlassFillStrong,
    borderColor: Color = GlassColors.GlassBorderBright,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
        modifier = modifier,
    ) { content() }
}

/** Glowing Cobalt-Blue VisionOS primary pill CTA button. */
@Composable
fun AccentPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val elevation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 2.dp else 0.dp
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = PillShape,
        color = GlassColors.Accent.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
        shadowElevation = elevation,
        modifier = modifier,
    ) { content() }
}
