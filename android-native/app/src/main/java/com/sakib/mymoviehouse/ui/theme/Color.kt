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
    val CardFill: Color get() = if (isLight) Color(0xFFFFFFFF) else Graphite.copy(alpha = 0.88f)

    val Primary: Color get() = White
    val PrimaryContainer: Color get() = Slate
    val Secondary: Color get() = Silver
    val SecondaryContainer: Color get() = Charcoal

    val TextPrimary: Color get() = Pearl
    val TextSecondary: Color get() = Silver
    val TextTertiary: Color get() = if (isLight) Color(0xFF475569) else Silver.copy(alpha = 0.72f)

    val FloatingBar: Color get() = if (isLight) Color(0xFFFFFFFF).copy(alpha = 0.96f) else Charcoal.copy(alpha = 0.92f)

    val Accent: Color get() = White
    val AccentHover: Color get() = Silver

    val BackgroundTop: Color get() = Black
    val BackgroundMid: Color get() = Black
    val BackgroundBottom: Color get() = Black

    val OrbBlue = Color.Transparent
    val OrbCyan = Color.Transparent
    val OrbIndigo = Color.Transparent

    // Surface fills
    val GlassFill: Color get() = if (isLight) Color(0xFFF8FAFC) else Graphite.copy(alpha = 0.85f)
    val GlassFillStrong: Color get() = if (isLight) Color(0xFFFFFFFF) else Graphite.copy(alpha = 0.92f)
    val GlassFillElevated: Color get() = if (isLight) Color(0xFFFFFFFF) else Slate.copy(alpha = 0.92f)

    // Borders / dividers
    val GlassBorder: Color get() = if (isLight) Color(0xFFCBD5E1) else Silver.copy(alpha = 0.30f)
    val GlassBorderBright: Color get() = if (isLight) Color(0xFF94A3B8).copy(alpha = 0.75f) else Silver.copy(alpha = 0.45f)
    val Divider: Color get() = if (isLight) Color(0xFFCBD5E1).copy(alpha = 0.75f) else Silver.copy(alpha = 0.15f)

    val GlassHighlight: Color get() = if (isLight) Color(0xFFFFFFFF).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.08f)
    val GlassBottomRim: Color get() = if (isLight) Color(0xFF94A3B8).copy(alpha = 0.40f) else Color.Transparent
    val Shadow: Color get() = if (isLight) Color(0xFF64748B).copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.34f)

    val AccentCyan: Color get() = if (isLight) Color(0xFF1E293B) else Silver
    val Gold: Color get() = if (isLight) Color(0xFFB45309) else Color(0xFFFBBF24)
    val Emerald: Color get() = if (isLight) Color(0xFF047857) else Color(0xFF34D399)
    val Rose: Color get() = if (isLight) Color(0xFFBE123C) else Color(0xFFFB7185)
}

/**
 * Fixed high-contrast tokens for text, badges, and buttons drawn over photographic
 * backdrop scrims. Intentionally identical in both light and dark themes.
 */
object HeroOverlayColors {
    val ScrimTop = Color(0xFF050505).copy(alpha = 0.18f)
    val ScrimMid = Color(0xFF050505).copy(alpha = 0.62f)
    val ScrimBottom = Color(0xFF050505).copy(alpha = 0.94f)
    val TextPrimary = Color.White
    val TextSecondary = Color(0xFFE2E8F0)
    val PillContainer = Color(0xFF0B0D12).copy(alpha = 0.78f)
    val PillBorder = Color.White.copy(alpha = 0.28f)
    val SecondaryButtonContainer = Color(0xFF11131A).copy(alpha = 0.76f)
    val PrimaryButtonContainer = Color.White
    val PrimaryButtonContent = Color(0xFF0F172A)
    val Star = Color(0xFFFBBF24)
    val PosterBorder = Color.White.copy(alpha = 0.50f)
    val CardBorder = Color(0xFF0F172A).copy(alpha = 0.22f)
}

/**
 * Returns a legible brand accent color against the current card surface (darkens pale/white
 * accents like Apple TV+ or Hulu on light cards; lifts very dark accents on dark cards).
 */
fun readableAccentForSurface(accentHex: Long, isLight: Boolean): Color {
    val argb = accentHex or 0xFF000000L
    val r = ((argb shr 16) and 0xFF) / 255f
    val g = ((argb shr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val lum = 0.299f * r + 0.587f * g + 0.114f * b
    return if (isLight) {
        when {
            lum > 0.85f -> Color(0xFF1E293B)
            lum > 0.65f -> Color(r * 0.52f, g * 0.52f, b * 0.52f, 1f)
            lum > 0.45f -> Color(r * 0.68f, g * 0.68f, b * 0.68f, 1f)
            else -> Color(r, g, b, 1f)
        }
    } else {
        if (lum < 0.12f) {
            Color(r + (1f - r) * 0.42f, g + (1f - g) * 0.42f, b + (1f - b) * 0.42f, 1f)
        } else {
            Color(r, g, b, 1f)
        }
    }
}

val PrimaryBlue: Color get() = GlassColors.Accent
val PrimaryDarkBlue: Color get() = GlassColors.PrimaryContainer
