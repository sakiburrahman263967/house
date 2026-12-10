package com.sakib.mymoviehouse.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Single authoritative design token file for the PotPlayer-style Video Player,
 * Right-Side Settings Panel (ui2), and Consolidated Resources Box (ui3).
 */
object PlayerDesignTokens {
    // Core Palette (from prompt design tokens)
    val Background = Color(0xFF0B0D12)
    val Surface = Color(0xFF151922)
    val SurfaceElevated = Color(0xFF1D222D)
    val SettingsPanelBg = Color(0xE80E1118) // ~91% #0E1118
    val Border = Color(0xFF2A3040)

    val Amber = Color(0xFFFFB300)
    val PrimaryAmber = Amber
    val OnAmber = Color(0xFF1A1200)
    val OnPrimary = OnAmber

    val TextPrimary = Color(0xFFF2F4F8)
    val TextSecondary = Color(0xFFA3ACBD)
    val TextDisabled = Color(0xFF5C6578)

    val Blue = Color(0xFF29B6F6)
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

    // Overlay Gradients (ui1: black 78%->0% top, 0%->86% bottom)
    val TopGradientStart = Color.Black.copy(alpha = 0.78f)
    val BottomGradientEnd = Color.Black.copy(alpha = 0.86f)
    val TranslucentRound = Color(0x88151922)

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
