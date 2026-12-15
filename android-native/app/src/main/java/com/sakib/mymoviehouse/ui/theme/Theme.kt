package com.sakib.mymoviehouse.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Dual Theme Material3 scheme (Dark Mixed Marble / Light Neomorphism).
 */
@Composable
fun LiquidGlassTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember(context) {
        ThemeStore.init(context)
        true
    }
    val isLight by ThemeStore.isLight.collectAsStateWithLifecycle()

    val scheme = if (isLight) {
        lightColorScheme(
            primary = Color(0xFF1E293B),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE1E6EE),
            onPrimaryContainer = Color(0xFF0F172A),
            secondary = Color(0xFF475569),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFF2F5F9),
            onSecondaryContainer = Color(0xFF1E293B),
            background = Color(0xFFEAEEF3),
            onBackground = Color(0xFF0F172A),
            surface = Color(0xFFF7F9FC),
            onSurface = Color(0xFF0F172A),
            surfaceVariant = Color(0xFFE1E6EE),
            onSurfaceVariant = Color(0xFF475569),
            outline = Color(0xFFCBD5E1),
            outlineVariant = Color(0xFFE2E8F0),
            error = Color(0xFFEF4444),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFEE2E2),
            onErrorContainer = Color(0xFF991B1B),
        )
    } else {
        darkColorScheme(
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
    }
    MaterialTheme(colorScheme = scheme, typography = Typography, content = content)
}

/**
 * App-wide backdrop (Mixed Marble Dark or Neomorphism Light).
 */
@Composable
fun LiquidGlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    MarbleBackground(modifier = modifier, intensity = 0.55f, topFade = false, content = content)
}

/**
 * Telegram-style sliding theme toggle switch (Moon <-> Sun).
 * Supports both tap and horizontal slide gesture with spring animation.
 */
@Composable
fun TelegramThemeSwitch(
    modifier: Modifier = Modifier,
) {
    val isLight by ThemeStore.isLight.collectAsStateWithLifecycle()
    var dragAccum by remember { mutableFloatStateOf(0f) }

    val thumbOffset by animateDpAsState(
        targetValue = if (isLight) 36.dp else 0.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "telegram_theme_slide",
    )
    val trackColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFE1E6EE) else Color(0xFF1B1B1F),
        animationSpec = tween(220),
        label = "telegram_theme_track",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (isLight) Color(0xFFFFFFFF) else Color(0xFFFFFFFF),
        animationSpec = tween(220),
        label = "telegram_theme_thumb",
    )

    Box(
        modifier = modifier
            .width(72.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(trackColor)
            .border(
                width = 1.dp,
                color = if (isLight) Color(0xFFFFFFFF) else Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(18.dp),
            )
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        dragAccum += dragAmount
                    },
                    onDragEnd = {
                        if (dragAccum > 14f) {
                            ThemeStore.setLight(true)
                        } else if (dragAccum < -14f) {
                            ThemeStore.setLight(false)
                        }
                        dragAccum = 0f
                    },
                )
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { ThemeStore.toggle() }
            .padding(3.dp),
    ) {
        // Track background icons (Moon on left, Sun on right)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.DarkMode,
                contentDescription = "Dark theme",
                tint = if (isLight) Color(0xFF64748B) else Color.White.copy(alpha = 0.35f),
                modifier = Modifier.size(14.dp),
            )
            Icon(
                imageVector = Icons.Filled.LightMode,
                contentDescription = "Light Neomorphism theme",
                tint = if (isLight) Color(0xFFF59E0B).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.45f),
                modifier = Modifier.size(14.dp),
            )
        }

        // Sliding circular thumb
        Surface(
            shape = CircleShape,
            color = thumbColor,
            shadowElevation = if (isLight) 4.dp else 2.dp,
            border = BorderStroke(
                width = 0.8.dp,
                color = if (isLight) Color(0xFFCBD5E1) else Color.Transparent,
            ),
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(30.dp)
                .shadow(2.dp, CircleShape),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isLight) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                    contentDescription = if (isLight) "Light Theme" else "Dark Theme",
                    tint = if (isLight) Color(0xFFF59E0B) else Color(0xFF0F172A),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
