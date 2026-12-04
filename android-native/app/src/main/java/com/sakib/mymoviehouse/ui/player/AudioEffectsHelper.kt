package com.sakib.mymoviehouse.ui.player

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import org.videolan.libvlc.MediaPlayer

/**
 * Manages real Android AudioEffect DSP chains for ExoPlayer (keyed to live audioSessionId)
 * and LibVLC's built-in 10-band Equalizer for Bass Boost.
 */
object AudioEffectsHelper {

    fun isModeSupported(modeId: String, useLibVlc: Boolean): Boolean {
        return if (useLibVlc) {
            modeId == "normal" || modeId == "bass"
        } else {
            true
        }
    }

    fun effectiveMode(requestedMode: String, useLibVlc: Boolean): String {
        return if (isModeSupported(requestedMode, useLibVlc)) requestedMode else "normal"
    }

    fun modeDisplayName(modeId: String): String = when (modeId) {
        "bass" -> "Deep Bass Boost"
        "8d" -> "8D Spatial Mode"
        "hall" -> "Big Cinema Hall"
        else -> "Clean / Standard"
    }

    class ExoAudioFxSessionHolder {
        private var loudnessEnhancer: LoudnessEnhancer? = null
        private var bassBoost: BassBoost? = null
        private var equalizer: Equalizer? = null
        private var presetReverb: PresetReverb? = null
        private var virtualizer: Virtualizer? = null
        private var dynamicsProcessing: DynamicsProcessing? = null

        fun attach(
            sessionId: Int,
            volumePct: Int,
            isMuted: Boolean,
            audioMode: String,
        ) {
            release()
            if (sessionId <= 0) return

            if (!isMuted && volumePct > 100) {
                runCatching {
                    loudnessEnhancer = LoudnessEnhancer(sessionId).apply {
                        val boostMb = ((volumePct - 100) * 15).coerceIn(0, 1500)
                        setTargetGain(boostMb)
                        setEnabled(boostMb > 0)
                    }
                }
            }

            when (audioMode) {
                "bass" -> {
                    runCatching {
                        equalizer = Equalizer(0, sessionId).apply {
                            val numBands = numberOfBands.toInt()
                            val range = bandLevelRange // [minMb, maxMb]
                            val minMb = range[0].toInt()
                            val maxMb = range[1].toInt()
                            for (b in 0 until numBands) {
                                val centerHz = getCenterFreq(b.toShort()) / 1000
                                val targetMb = when {
                                    centerHz <= 120 -> 1100 // +11 dB sub-bass
                                    centerHz <= 280 -> 850  // +8.5 dB punch
                                    centerHz <= 600 -> 250  // warm low-mid
                                    else -> -150            // slight headroom cut
                                }.coerceIn(minMb, maxMb)
                                setBandLevel(b.toShort(), targetMb.toShort())
                            }
                            setEnabled(true)
                        }
                    }
                    runCatching {
                        bassBoost = BassBoost(0, sessionId).apply {
                            if (strengthSupported) {
                                setStrength(920.toShort())
                            }
                            setEnabled(true)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        runCatching {
                            val cfg = DynamicsProcessing.Config.Builder(
                                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                                2,
                                false, 0,
                                false, 0,
                                false, 0,
                                true,
                            ).build()
                            dynamicsProcessing = DynamicsProcessing(0, sessionId, cfg).apply {
                                val limiter = DynamicsProcessing.Limiter(
                                    true, true, 0, 2f, 45f, 6f, -1.0f, 0f,
                                )
                                setLimiterAllChannelsTo(limiter)
                                setEnabled(true)
                            }
                        }
                    }
                }

                "8d" -> {
                    runCatching {
                        presetReverb = PresetReverb(0, sessionId).apply {
                            preset = PresetReverb.PRESET_SMALLROOM
                            setEnabled(true)
                        }
                    }
                    runCatching {
                        virtualizer = Virtualizer(0, sessionId).apply {
                            if (strengthSupported) {
                                setStrength(750.toShort())
                            }
                            setEnabled(true)
                        }
                    }
                }

                "hall" -> {
                    runCatching {
                        presetReverb = PresetReverb(0, sessionId).apply {
                            preset = PresetReverb.PRESET_LARGEHALL
                            setEnabled(true)
                        }
                    }
                    runCatching {
                        virtualizer = Virtualizer(0, sessionId).apply {
                            if (strengthSupported) {
                                setStrength(880.toShort())
                            }
                            setEnabled(true)
                        }
                    }
                }
            }
        }

        fun release() {
            runCatching { loudnessEnhancer?.release() }
            runCatching { bassBoost?.release() }
            runCatching { equalizer?.release() }
            runCatching { presetReverb?.release() }
            runCatching { virtualizer?.release() }
            runCatching { dynamicsProcessing?.release() }
            loudnessEnhancer = null
            bassBoost = null
            equalizer = null
            presetReverb = null
            virtualizer = null
            dynamicsProcessing = null
        }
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
            else -> {
                runCatching { mediaPlayer.setEqualizer(null) }
            }
        }
    }
}
