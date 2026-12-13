package com.sakib.mymoviehouse.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Mixed Marble palette (black -> white flowing marble).
 *
 * Predominantly dark: Black background, Charcoal/Graphite/Slate surfaces,
 * Silver secondary text/outlines, Pearl/White highlights only for primary
 * actions and selected states. Semantic status colours (error red, success
 * green, warning orange/amber) are unchanged.
 */
object GlassColors {
    // ── Core marble tokens ──
    val Black = Color(0xFF050505)
    val Charcoal = Color(0xFF101012)
    val Graphite = Color(0xFF1B1B1F)
    val Slate = Color(0xFF2A2A30)
    val Silver = Color(0xFFC9CCD1)
    val Pearl = Color(0xFFF2F3F5)
    val White = Color(0xFFFFFFFF)

    // ── Semantic status colours (unchanged) ──
    val Error = Color(0xFFEF4444)
    val Success = Color(0xFF22C55E)
    val Warning = Color(0xFFF59E0B)

    // ── Material role aliases ──
    val Background = Black
    val Surface = Graphite
    val SurfaceVariant = Slate
    val CardFill = Graphite.copy(alpha = 0.88f)

    val Primary = White
    val PrimaryContainer = Slate
    val Secondary = Silver
    val SecondaryContainer = Charcoal

    val TextPrimary = Pearl
    val TextSecondary = Silver
    val TextTertiary = Silver.copy(alpha = 0.72f)

    val FloatingBar = Charcoal.copy(alpha = 0.92f)

    // Accent is now the white primary accent (was blue #3B82F6).
    // Call sites that used Accent as a solid fill with white text must use
    // black text on it; AccentPillButton already does this via onPrimary.
    val Accent = White
    val AccentHover = Silver

    val BackgroundTop = Black
    val BackgroundMid = Black
    val BackgroundBottom = Black

    val OrbBlue = Color.Transparent
    val OrbCyan = Color.Transparent
    val OrbIndigo = Color.Transparent

    // Frosted dark glass fills
    val GlassFill = Graphite.copy(alpha = 0.85f)
    val GlassFillStrong = Graphite.copy(alpha = 0.92f)
    val GlassFillElevated = Slate.copy(alpha = 0.92f)

    // Silver borders / dividers
    val GlassBorder = Silver.copy(alpha = 0.30f)
    val GlassBorderBright = Silver.copy(alpha = 0.45f)
    val Divider = Silver.copy(alpha = 0.15f)

    val GlassHighlight = White.copy(alpha = 0.08f)
    val GlassBottomRim = Color.Transparent
    val Shadow = Color.Black.copy(alpha = 0.34f)

    val AccentCyan = Silver
    val Gold = Color(0xFFFBBF24)
    val Emerald = Color(0xFF34D399)
    val Rose = Color(0xFFFB7185)
}

val PrimaryBlue = GlassColors.Accent
val PrimaryDarkBlue = GlassColors.PrimaryContainer
