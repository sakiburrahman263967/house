package com.sakib.mymoviehouse.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Dual Theme palette:
 * - Dark mode: Mixed Marble (black -> charcoal -> graphite with pearl highlights).
 * - Light mode: Neomorphism White UI (soft #EAEEF3 / #F7F9FC surfaces with crisp #0F172A text).
 */
object GlassColors {
    private inline val isLight: Boolean get() = ThemeStore.isLightCompose

    // ── Core palette tokens ──
    val Black: Color get() = if (isLight) Color(0xFFEAEEF3) else Color(0xFF050505)
    val Charcoal: Color get() = if (isLight) Color(0xFFF2F5F9) else Color(0xFF101012)
    val Graphite: Color get() = if (isLight) Color(0xFFF7F9FC) else Color(0xFF1B1B1F)
    val Slate: Color get() = if (isLight) Color(0xFFE1E6EE) else Color(0xFF2A2A30)
    val Silver: Color get() = if (isLight) Color(0xFF475569) else Color(0xFFC9CCD1)
    val Pearl: Color get() = if (isLight) Color(0xFF0F172A) else Color(0xFFF2F3F5)
    val White: Color get() = if (isLight) Color(0xFF1E293B) else Color(0xFFFFFFFF)

    // ── Semantic status colours ──
    val Error = Color(0xFFEF4444)
    val Success = Color(0xFF22C55E)
    val Warning = Color(0xFFF59E0B)

    // ── Material role aliases ──
    val Background: Color get() = Black
    val Surface: Color get() = Graphite
    val SurfaceVariant: Color get() = Slate
    val CardFill: Color get() = if (isLight) Color(0xFFF3F6FA) else Graphite.copy(alpha = 0.88f)

    val Primary: Color get() = White
    val PrimaryContainer: Color get() = Slate
    val Secondary: Color get() = Silver
    val SecondaryContainer: Color get() = Charcoal

    val TextPrimary: Color get() = Pearl
    val TextSecondary: Color get() = Silver
    val TextTertiary: Color get() = if (isLight) Color(0xFF64748B) else Silver.copy(alpha = 0.72f)

    val FloatingBar: Color get() = if (isLight) Color(0xFFF4F6FA).copy(alpha = 0.96f) else Charcoal.copy(alpha = 0.92f)

    val Accent: Color get() = White
    val AccentHover: Color get() = Silver

    val BackgroundTop: Color get() = Black
    val BackgroundMid: Color get() = Black
    val BackgroundBottom: Color get() = Black

    val OrbBlue = Color.Transparent
    val OrbCyan = Color.Transparent
    val OrbIndigo = Color.Transparent

    // Surface fills
    val GlassFill: Color get() = if (isLight) Color(0xFFEDF1F7) else Graphite.copy(alpha = 0.85f)
    val GlassFillStrong: Color get() = if (isLight) Color(0xFFF6F8FC) else Graphite.copy(alpha = 0.92f)
    val GlassFillElevated: Color get() = if (isLight) Color(0xFFFFFFFF) else Slate.copy(alpha = 0.92f)

    // Borders / dividers / Neomorphism rims
    val GlassBorder: Color get() = if (isLight) Color(0xFFCBD5E1).copy(alpha = 0.80f) else Silver.copy(alpha = 0.30f)
    val GlassBorderBright: Color get() = if (isLight) Color(0xFFFFFFFF).copy(alpha = 0.95f) else Silver.copy(alpha = 0.45f)
    val Divider: Color get() = if (isLight) Color(0xFFCBD5E1).copy(alpha = 0.55f) else Silver.copy(alpha = 0.15f)

    val GlassHighlight: Color get() = if (isLight) Color(0xFFFFFFFF).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.08f)
    val GlassBottomRim: Color get() = if (isLight) Color(0xFF94A3B8).copy(alpha = 0.35f) else Color.Transparent
    val Shadow: Color get() = if (isLight) Color(0xFF94A3B8).copy(alpha = 0.34f) else Color.Black.copy(alpha = 0.34f)

    val AccentCyan: Color get() = if (isLight) Color(0xFF334155) else Silver
    val Gold: Color get() = if (isLight) Color(0xFFD97706) else Color(0xFFFBBF24)
    val Emerald: Color get() = if (isLight) Color(0xFF059669) else Color(0xFF34D399)
    val Rose: Color get() = if (isLight) Color(0xFFE11D48) else Color(0xFFFB7185)
}

val PrimaryBlue: Color get() = GlassColors.Accent
val PrimaryDarkBlue: Color get() = GlassColors.PrimaryContainer
