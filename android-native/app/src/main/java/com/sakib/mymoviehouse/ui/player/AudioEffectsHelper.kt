package com.sakib.mymoviehouse.ui.player

import org.videolan.libvlc.MediaPlayer

/**
 * LibVLC-only audio DSP helper (unified single-engine player):
 * - "bass": LibVLC built-in 10-band Equalizer (+11 dB sub-bass, -3 dB pre-amp headroom)
 * - "8d": LibVLC Equalizer with boosted highs + slight mid scoop (spatial feel)
 * - "hall": LibVLC Equalizer with warm low-mid emphasis (big cinema hall feel)
 * - "normal": clean pass-through (equalizer cleared)
 *
 * Note: LibVLC's Android MediaPlayer has no `setAudioFilter` API (that's a
 * desktop libvlc option), so all modes are implemented via the native
 * [MediaPlayer.Equalizer] which applies immediately without a restart.
 */
object AudioEffectsHelper {

    fun isModeSupported(modeId: String): Boolean = true

    fun effectiveMode(requestedMode: String): String = requestedMode

    fun modeDisplayName(modeId: String): String = when (modeId) {
        "bass" -> "Deep Bass Boost"
        "8d" -> "8D Spatial Mode"
        "hall" -> "Big Cinema Hall"
        else -> "Clean / Standard"
    }

    fun applyLibVlcAudioMode(mediaPlayer: MediaPlayer?, audioMode: String) {
        if (mediaPlayer == null) return
        when (audioMode) {
            "bass" -> {
                runCatching {
                    val eq = MediaPlayer.Equalizer.create()
                    eq.setPreAmp(-3.0f)
                    val count = MediaPlayer.Equalizer.getBandCount()
                    for (i in 0 until count) {
                        val gain = when (i) {
                            0 -> 11.0f // 60Hz (+11 dB)
                            1 -> 9.0f  // 170Hz
                            2 -> 4.5f  // 310Hz
                            else -> 0f
                        }
                        eq.setAmp(i, gain)
                    }
                    mediaPlayer.setEqualizer(eq)
                }
            }
            "8d" -> {
                // Spatial feel via EQ: lifted highs + scooped mids (no audio-filter API on Android LibVLC)
                runCatching {
                    val eq = MediaPlayer.Equalizer.create()
                    eq.setPreAmp(-2.0f)
                    val count = MediaPlayer.Equalizer.getBandCount()
                    for (i in 0 until count) {
                        val gain = when (i) {
                            0 -> 3.0f   // 60Hz
                            1 -> 2.0f   // 170Hz
                            2 -> -2.0f  // 310Hz (mid scoop)
                            3 -> -3.0f  // 600Hz
                            4 -> -2.0f  // 1kHz
                            5 -> 2.0f   // 3kHz
                            6 -> 5.0f   // 6kHz
                            7 -> 7.0f   // 12kHz
                            8 -> 8.0f   // 14kHz
                            else -> 8.0f // 16kHz
                        }
                        eq.setAmp(i, gain)
                    }
                    mediaPlayer.setEqualizer(eq)
                }
            }
            "hall" -> {
                // Big-hall feel via EQ: warm low-mids + gentle top roll-off
                runCatching {
                    val eq = MediaPlayer.Equalizer.create()
                    eq.setPreAmp(-2.0f)
                    val count = MediaPlayer.Equalizer.getBandCount()
                    for (i in 0 until count) {
                        val gain = when (i) {
                            0 -> 6.0f   // 60Hz
                            1 -> 7.0f   // 170Hz
                            2 -> 6.0f   // 310Hz
                            3 -> 4.0f   // 600Hz
                            4 -> 2.0f   // 1kHz
                            5 -> 0.0f   // 3kHz
                            6 -> -2.0f  // 6kHz
                            7 -> -3.0f  // 12kHz
                            8 -> -4.0f  // 14kHz
                            else -> -4.0f // 16kHz
                        }
                        eq.setAmp(i, gain)
                    }
                    mediaPlayer.setEqualizer(eq)
                }
            }
            else -> {
                runCatching { mediaPlayer.setEqualizer(null) }
            }
        }
    }
}
