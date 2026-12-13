package com.sakib.mymoviehouse.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Pure JVM WCAG contrast checks for the Mixed Marble theme tokens.
 *
 * Every defined text/background pair must meet 4.5:1. Colours are the exact
 * ARGB values from GlassColors (Color.kt) — no Android runtime needed.
 */
class MarbleContrastTest {

    private fun luminance(argb: Long): Double {
        fun channel(v: Long): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb shr 16) and 0xFF)
        val g = channel((argb shr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun contrast(fg: Long, bg: Long): Double {
        val l1 = luminance(fg)
        val l2 = luminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun assertPair(name: String, fg: Long, bg: Long) {
        val ratio = contrast(fg, bg)
        assertTrue("$name contrast $ratio < 4.5:1", ratio >= 4.5)
    }

    // Mixed Marble tokens (Color.kt)
    private val black = 0xFF050505
    private val charcoal = 0xFF101012
    private val graphite = 0xFF1B1B1F
    private val slate = 0xFF2A2A30
    private val silver = 0xFFC9CCD1
    private val pearl = 0xFFF2F3F5
    private val white = 0xFFFFFFFF

    @Test
    fun onSurfaceOnSurface() = assertPair("Pearl on Graphite", pearl, graphite)

    @Test
    fun onSurfaceOnSurfaceVariant() = assertPair("Pearl on Slate", pearl, slate)

    @Test
    fun onBackgroundOnBackground() = assertPair("Pearl on Black", pearl, black)

    @Test
    fun onPrimaryOnPrimary() = assertPair("Black on White", black, white)

    @Test
    fun silverOnBlack() = assertPair("Silver on Black", silver, black)

    @Test
    fun silverOnGraphite() = assertPair("Silver on Graphite", silver, graphite)

    @Test
    fun silverOnSlate() = assertPair("Silver on Slate", silver, slate)

    @Test
    fun silverOnCharcoal() = assertPair("Silver on Charcoal", silver, charcoal)

    @Test
    fun blackOnPearl() = assertPair("Black on Pearl", black, pearl)

    @Test
    fun whiteOnBlack() = assertPair("White on Black", white, black)

    @Test
    fun whiteOnGraphite() = assertPair("White on Graphite", white, graphite)

    @Test
    fun blackOnSilver() = assertPair("Black on Silver", black, silver)

    // Switch checked thumb (Black) on checked track (White Accent / Silver AccentCyan)
    @Test
    fun blackThumbOnWhiteTrack() = assertPair("Black thumb on White track", black, white)

    @Test
    fun blackThumbOnSilverTrack() = assertPair("Black thumb on Silver track", black, silver)

    // Checkbox checkmark (Black) on checked fill (White Accent)
    @Test
    fun blackCheckmarkOnWhiteFill() = assertPair("Black checkmark on White fill", black, white)
}
