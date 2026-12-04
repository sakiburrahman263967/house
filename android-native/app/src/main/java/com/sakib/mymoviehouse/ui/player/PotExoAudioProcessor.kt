package com.sakib.mymoviehouse.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Custom Media3 AudioProcessor attached to ExoPlayer's DefaultAudioSink:
 * - "8d": Real-time constant-power 8-second rotating stereo pan LFO + subtle crossfeed
 * - "bass": Headroom (-3dB) + soft-knee tanh limiter so +11dB low-band EQ never clips
 * - "normal" / "hall": zero-copy PCM pass-through (hall reverb handled by PresetReverb + Virtualizer)
 */
@OptIn(UnstableApi::class)
class PotExoAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var audioMode: String = "normal"

    private var phaseRad: Double = 0.0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val out = replaceOutputBuffer(remaining)
        val mode = audioMode
        val channels = inputAudioFormat.channelCount
        val sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        val encoding = inputAudioFormat.encoding

        if (channels != 2 || (mode != "8d" && mode != "bass")) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val phaseStep = (2.0 * PI) / (sampleRate * 8.0) // 8-second 360-degree LFO rotation

        if (encoding == C.ENCODING_PCM_16BIT) {
            while (inputBuffer.remaining() >= 4) {
                val rawL = inputBuffer.short.toFloat() / 32768f
                val rawR = inputBuffer.short.toFloat() / 32768f
                val (outL, outR) = processStereoSample(rawL, rawR, mode, phaseStep)
                out.putShort((outL * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
                out.putShort((outR * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
            }
            while (inputBuffer.hasRemaining()) {
                out.put(inputBuffer.get())
            }
        } else {
            // ENCODING_PCM_FLOAT
            while (inputBuffer.remaining() >= 8) {
                val rawL = inputBuffer.float
                val rawR = inputBuffer.float
                val (outL, outR) = processStereoSample(rawL, rawR, mode, phaseStep)
                out.putFloat(outL.coerceIn(-1f, 1f))
                out.putFloat(outR.coerceIn(-1f, 1f))
            }
            while (inputBuffer.hasRemaining()) {
                out.put(inputBuffer.get())
            }
        }

        out.flip()
    }

    private fun processStereoSample(
        l: Float,
        r: Float,
        mode: String,
        phaseStep: Double,
    ): Pair<Float, Float> {
        return when (mode) {
            "8d" -> {
                val pan = 0.5 * (1.0 + sin(phaseRad)) // 0 (left) .. 1 (right)
                phaseRad += phaseStep
                if (phaseRad >= 2.0 * PI) phaseRad -= 2.0 * PI

                val theta = pan * (PI * 0.5)
                val gainL = cos(theta).toFloat()
                val gainR = sin(theta).toFloat()
                val crossL = (l * 0.80f + r * 0.20f)
                val crossR = (r * 0.80f + l * 0.20f)
                (crossL * gainL * 1.10f) to (crossR * gainR * 1.10f)
            }
            "bass" -> {
                // -3 dB headroom + tanh soft limiter prevents clipping when EQ + BassBoost are active
                val headL = l * 0.707f
                val headR = r * 0.707f
                val limitedL = tanh(headL.toDouble()).toFloat()
                val limitedR = tanh(headR.toDouble()).toFloat()
                limitedL to limitedR
            }
            else -> l to r
        }
    }

    override fun onReset() {
        phaseRad = 0.0
    }
}
