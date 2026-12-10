package com.sakib.mymoviehouse.ui.player

import org.videolan.libvlc.MediaPlayer

/**
 * LibVLC-only audio DSP helper (unified single-engine player):
 * - "bass": LibVLC built-in 10-band Equalizer (+11 dB sub-bass, -3 dB pre-amp headroom)
 * - "8d": stereo-widening audio filter (spatial feel)
 * - "hall": concert-hall reverb audio filter (big cinema hall feel)
 * - "normal": clean pass-through (equalizer cleared, filters removed)
 *
 * Audio filters are applied via MediaPlayer.setAudioFilter() and take effect
 * on the next media restart; callers typically re-apply on engine (re)start.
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
                runCatching { mediaPlayer.setAudioFilter(null) }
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
                runCatching { mediaPlayer.setEqualizer(null) }
                runCatching { mediaPlayer.setAudioFilter("stereowiden") }
            }
            "hall" -> {
                runCatching { mediaPlayer.setEqualizer(null) }
                runCatching { mediaPlayer.setAudioFilter("concerthall") }
            }
            else -> {
                runCatching { mediaPlayer.setEqualizer(null) }
                runCatching { mediaPlayer.setAudioFilter(null) }
            }
        }
    }
}
