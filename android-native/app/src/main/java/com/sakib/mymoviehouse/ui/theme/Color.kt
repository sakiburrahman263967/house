package com.sakib.mymoviehouse.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Pure black, flat, ultra-smooth palette (Mochy Music inspired).
 * No gradients, no colored orbs, no translucent-white fills.
 * Blur is kept only on the floating bottom navigation bar.
 */
object GlassColors {
    // Background / surface — pure black
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF000000)

    // Card / surface fill — dark neutral grey
    val SurfaceVariant = Color(0xFF1A1A1A)
    val CardFill = Color(0xFF1A1A1A)

    // Primary — light grey for text/icons on dark
    val Primary = Color(0xFFE0E0E0)
    val PrimaryContainer = Color(0xFF333333)

    // Secondary — slightly dimmer grey
    val Secondary = Color(0xFFB0B0B0)
    val SecondaryContainer = Color(0xFF2C2C2C)

    // Text — white at various opacities
    val TextPrimary = Color.White
    val TextSecondary = Color.White.copy(alpha = 0.70f)
    val TextTertiary = Color.White.copy(alpha = 0.45f)

    // Floating bottom bar
    val FloatingBar = Color(0xFF131313)

    // Accent — used very rarely (play / CTA only)
    val Accent = Color(0xFF3B82F6)
    val AccentHover = Color(0xFF60A5FA)

    // Deprecated aliases kept for call sites that still reference old names.
    // These now map to flat equivalents so existing code compiles without
    // a massive find-and-replace across every screen.
    val BackgroundTop = Background
    val BackgroundMid = Background
    val BackgroundBottom = Background

    val OrbBlue = Color.Transparent
    val OrbCyan = Color.Transparent
    val OrbIndigo = Color.Transparent

    val GlassFill = SurfaceVariant
    val GlassFillStrong = SurfaceVariant
    val GlassFillElevated = SurfaceVariant
    val GlassBorder = Color.White.copy(alpha = 0.08f)
    val GlassBorderBright = Color.White.copy(alpha = 0.08f)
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
