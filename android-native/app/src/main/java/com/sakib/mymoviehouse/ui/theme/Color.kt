package com.sakib.mymoviehouse.ui.theme

import androidx.compose.ui.graphics.Color

object GlassColors {
    val Background = Color(0xB308090B)
    val Surface = Color(0xF014161B)
    val SurfaceVariant = Color(0xF01A1C21)
    val CardFill = SurfaceVariant

    val Primary = Color(0xFFF2F3F5)
    val PrimaryContainer = Color(0xFF292C32)
    val Secondary = Color(0xFFB8BBC2)
    val SecondaryContainer = Color(0xFF24262B)

    val TextPrimary = Color(0xFFF5F5F6)
    val TextSecondary = Color(0xFFCACCD1)
    val TextTertiary = Color(0xFF9A9DA5)

    val FloatingBar = Color(0xF0121419)
    val Accent = Color(0xFF3B82F6)
    val AccentHover = Color(0xFF60A5FA)

    val BackgroundTop = Background
    val BackgroundMid = Background
    val BackgroundBottom = Background

    val OrbBlue = Color.Transparent
    val OrbCyan = Color.Transparent
    val OrbIndigo = Color.Transparent

    val GlassFill = Color(0xCC17191E)
    val GlassFillStrong = Color(0xE61A1C21)
    val GlassFillElevated = Color(0xF01D2026)
    val GlassBorder = Color(0xFFBFC3CC).copy(alpha = 0.22f)
    val GlassBorderBright = Color(0xFFDDE0E6).copy(alpha = 0.36f)
    val GlassHighlight = Color.White.copy(alpha = 0.08f)
    val GlassBottomRim = Color.Transparent
    val Shadow = Color.Black.copy(alpha = 0.34f)

    val AccentCyan = Color(0xFFCBD0D8)
    val Gold = Color(0xFFFBBF24)
    val Emerald = Color(0xFF34D399)
    val Rose = Color(0xFFFB7185)
}

val PrimaryBlue = GlassColors.Accent
val PrimaryDarkBlue = GlassColors.PrimaryContainer
