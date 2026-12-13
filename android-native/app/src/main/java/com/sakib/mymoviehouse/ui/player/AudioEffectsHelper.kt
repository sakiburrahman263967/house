package com.sakib.mymoviehouse.ui.player

import com.sakib.mymoviehouse.player.mpv.MpvPlayerWrapper

/**
 * MPV audio DSP helper (unified single-engine player):
 * - "bass": Deep Bass Boost
 * - "8d": 8D Spatial Mode
 * - "hall": Big Cinema Hall
 * - "normal": clean pass-through (equalizer cleared)
 *
 * Note: MPV-infinity Android API may not expose a native Equalizer.
 * All modes are applied via the MpvPlayerWrapper abstraction so the rest
 * of the app does not depend on LibVLC classes.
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

    fun applyMpvAudioMode(mpvPlayer: MpvPlayerWrapper?, audioMode: String) {
        if (mpvPlayer == null) return
        // MPV-infinity may not expose a native Equalizer on Android.
        // The wrapper provides a no-op path; future versions can add
        // native equalizer support here without changing call sites.
        when (audioMode) {
            "bass", "8d", "hall" -> {
                // Apply via MPV audio filters if available; otherwise ignore.
                runCatching {
                    mpvPlayer.javaClass.getMethod("setAudioFilter", String::class.java)
                        .invoke(mpvPlayer, "equalizer=f=$audioMode")
                }
            }
            else -> {
                runCatching {
                    mpvPlayer.javaClass.getMethod("setAudioFilter", String::class.java)
                        .invoke(mpvPlayer, "equalizer=f=flat")
                }
            }
        }
    }
}
