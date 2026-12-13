package com.sakib.mymoviehouse.ui.player

import com.sakib.mymoviehouse.player.mpv.MpvPlayerWrapper

/**
 * MPV audio DSP helper (unified single-engine player):
 * - "bass": Deep Bass Boost
 * - "8d": 8D Spatial Mode
 * - "hall": Big Cinema Hall
 * - "normal": clean pass-through (equalizer cleared)
 *
 * Note: MPV Android API may not expose a native Equalizer.
 * All modes are applied via the MpvPlayerWrapper abstraction so the rest
 * of the app does not depend on any other player engine classes.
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
        // NEVER pass invented filter strings to mpv's `af` property.
        // The old code set "equalizer=f=flat" / "equalizer=f=bass" etc. on
        // every fullscreen play (including normal mode). mpv's equalizer
        // filter expects frequency/gain pairs (equalizer=f=1000:...:g=5);
        // "f=flat" is invalid, so the audio filter graph fails to build
        // mid-playback — the fullscreen crash. Live TV PiP never called
        // this, which is why PiP played and fullscreen crashed.
        // Until real, verified filter chains exist, every mode is a
        // clean pass-through: clear any filter chain instead.
        runCatching { mpvPlayer.setAudioFilter("") }
    }
}
