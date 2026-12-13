package com.sakib.mymoviehouse.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Light white theme palette.
 * Soft white background with very light grey surfaces and dark text.
 * Accent colors stay the same so CTAs keep their identity.
 */
object GlassColors {
    // Background / surface — soft white
    val Background = Color(0xFFF7F7F8)
    val Surface = Color(0xFFFFFFFF)

    // Card / surface fill — very light grey
    val SurfaceVariant = Color(0xFFECECEE)
    val CardFill = Color(0xFFECECEE)

    // Primary — dark grey for text/icons on light
    val Primary = Color(0xFF1A1A1A)
    val PrimaryContainer = Color(0xFFE4E4E7)

    // Secondary — medium grey
    val Secondary = Color(0xFF52525B)
    val SecondaryContainer = Color(0xFFE4E4E7)

    // Text — dark at various opacities
    val TextPrimary = Color(0xFF111113)
    val TextSecondary = Color(0xFF111113).copy(alpha = 0.70f)
    val TextTertiary = Color(0xFF111113).copy(alpha = 0.45f)

    // Floating bottom bar
    val FloatingBar = Color(0xFFFFFFFF)

    // Accent — used very rarely (play / CTA only)
    val Accent = Color(0xFF3B82F6)
    val AccentHover = Color(0xFF60A5FA)

    // Deprecated aliases kept for call sites that still reference old names.
    val BackgroundTop = Background
    val BackgroundMid = Background
    val BackgroundBottom = Background

    val OrbBlue = Color.Transparent
    val OrbCyan = Color.Transparent
    val OrbIndigo = Color.Transparent

    val GlassFill = SurfaceVariant
    val GlassFillStrong = SurfaceVariant
    val GlassFillElevated = SurfaceVariant
    val GlassBorder = Color(0xFF111113).copy(alpha = 0.10f)
    val GlassBorderBright = Color(0xFF111113).copy(alpha = 0.14f)
    val GlassHighlight = Color.White.copy(alpha = 0.10f)
    val GlassBottomRim = Color.Transparent
    val Shadow = Color.Transparent

    val AccentCyan = Accent
    val Gold = Color(0xFFFBBF24)
    val Emerald = Color(0xFF34D399)
    val Rose = Color(0xFFFB7185)
}

val PrimaryBlue = GlassColors.Accent
val PrimaryDarkBlue = GlassColors.PrimaryContainer
