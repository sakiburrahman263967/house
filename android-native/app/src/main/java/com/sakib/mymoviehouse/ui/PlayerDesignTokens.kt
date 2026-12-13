package com.sakib.mymoviehouse.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class PlayerPalette(
    val Background: Color,
    val Surface: Color,
    val SurfaceElevated: Color,
    val SettingsPanelBg: Color,
    val Border: Color,
    val Amber: Color,
    val OnAmber: Color,
    val TextPrimary: Color,
    val TextSecondary: Color,
    val TextDisabled: Color,
    val Blue: Color,
    val AccentCyan: Color,
    val Danger: Color,
    val Pink: Color,
    val PinkDeep: Color,
    val PinkTint: Color,
    val AmberTint: Color,
    val AmberTintStrong: Color,
    val BlueTint: Color,
    val DangerTint: Color,
    val TrackInactive: Color,
)

/**
 * Single authoritative design token file for the PotPlayer-style Video Player,
 * Right-Side Settings Panel (ui2), and Consolidated Resources Box (ui3).
 */
object PlayerDesignTokens {
    // Core Palette (Mixed Marble: black base, graphite/slate surfaces, silver border)
    val Background = Color(0xFF050505)
    val Surface = Color(0xFF1B1B1F)
    val SurfaceElevated = Color(0xFF2A2A30)
    val SettingsPanelBg = Color(0xE8101012) // ~91% Charcoal #101012
    val Border = Color(0xFFC9CCD1).copy(alpha = 0.30f)

    val Amber = Color(0xFFFFB300)
    val PrimaryAmber = Amber
    val OnAmber = Color(0xFF1A1200)
    val OnPrimary = OnAmber

    val TextPrimary = Color(0xFFF2F3F5)
    val TextSecondary = Color(0xFFC9CCD1)
    val TextDisabled = Color(0xFF8A8D94)

    val Blue = Color(0xFFFFFFFF)
    val AccentCyan = Color(0xFFC9CCD1)
    val SuccessSelected = Blue
    val Danger = Color(0xFFFF5C7A)

    // Pink accent (reference player UI: seekbar fill, buffered track, active time)
    val Pink = Color(0xFFF48FB1)
    val PinkDeep = Color(0xFF8E24AA)
    val PinkTint = Pink.copy(alpha = 0.16f)

    // Derived Tints
    val AmberTint = Amber.copy(alpha = 0.16f)
    val AmberTintStrong = Amber.copy(alpha = 0.24f)
    val AmberGlow = Amber.copy(alpha = 0.35f)
    val BlueTint = Blue.copy(alpha = 0.14f)
    val DangerTint = Danger.copy(alpha = 0.16f)
    val TrackInactive = Color(0xFF2A2A30)

    private val DarkPalette = PlayerPalette(
        Background = Background,
        Surface = Surface,
        SurfaceElevated = SurfaceElevated,
        SettingsPanelBg = SettingsPanelBg,
        Border = Border,
        Amber = Amber,
        OnAmber = OnAmber,
        TextPrimary = TextPrimary,
        TextSecondary = TextSecondary,
        TextDisabled = TextDisabled,
        Blue = Blue,
        AccentCyan = AccentCyan,
        Danger = Danger,
        Pink = Pink,
        PinkDeep = PinkDeep,
        PinkTint = PinkTint,
        AmberTint = AmberTint,
        AmberTintStrong = AmberTintStrong,
        BlueTint = BlueTint,
        DangerTint = DangerTint,
        TrackInactive = TrackInactive,
    )

    private val LightPalette = PlayerPalette(
        Background = Color(0xFFFFFFFF),
        Surface = Color(0xFFF6F8FC),
        SurfaceElevated = Color(0xFFFFFFFF),
        SettingsPanelBg = Color(0xFAFFFFFF),
        Border = Color(0xFFDCE2EE),
        Amber = Color(0xFFD97706),
        OnAmber = Color(0xFFFFFFFF),
        TextPrimary = Color(0xFF0F172A),
        TextSecondary = Color(0xFF475569),
        TextDisabled = Color(0xFF94A3B8),
        Blue = Color(0xFF0284C7),
        AccentCyan = Color(0xFF0891B2),
        Danger = Color(0xFFE11D48),
        Pink = Color(0xFFDB2777),
        PinkDeep = Color(0xFF9D174D),
        PinkTint = Color(0xFFDB2777).copy(alpha = 0.12f),
        AmberTint = Color(0xFFD97706).copy(alpha = 0.12f),
        AmberTintStrong = Color(0xFFD97706).copy(alpha = 0.20f),
        BlueTint = Color(0xFF0284C7).copy(alpha = 0.12f),
        DangerTint = Color(0xFFE11D48).copy(alpha = 0.12f),
        TrackInactive = Color(0xFFE2E8F0),
    )

    fun palette(lightTheme: Boolean = false): PlayerPalette =
        if (lightTheme) LightPalette else DarkPalette

    // Overlay Gradients (ui1: black 78%->0% top, 0%->86% bottom)
    val TopGradientStart = Color.Black.copy(alpha = 0.78f)
    val BottomGradientEnd = Color.Black.copy(alpha = 0.86f)
    val TranslucentRound = Color(0x88101012)

    // Typography (Roboto/Inter default with system Noto Sans Bengali fallback)
    val FontDefault = FontFamily.SansSerif
    val TitleFontSize = 20.sp
    val SectionFontSize = 16.sp
    val BodyFontSize = 14.sp
    val RowTitleFontSize = 15.sp
    val ChipFontSize = 14.sp
    val CaptionFontSize = 13.sp
    val MetaCaptionFontSize = 12.5.sp
    val SmallCaptionFontSize = 12.sp

    // 8dp Spacing Grid & Touch Targets
    val Space1 = 8.dp
    val Space2 = 16.dp
    val Space3 = 24.dp
    val MinTouchTarget = 48.dp
    val ChipHeight = 44.dp
    val ResourceRowHeight = 62.dp

    // Corner Radii
    val RadiusChip = 22.dp
    val RadiusCard = 14.dp
    val RadiusPanel = 14.dp
    val RadiusButton = 14.dp
}
