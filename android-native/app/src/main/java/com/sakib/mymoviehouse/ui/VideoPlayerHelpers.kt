package com.sakib.mymoviehouse.ui

import com.sakib.mymoviehouse.data.remote.ResolvedStream
import java.util.Locale
import kotlin.math.roundToInt

data class EqPreset(
    val id: String,
    val name: String,
    val b: Int,
    val c: Int,
    val s: Int,
    val sh: Int,
    val g: Int = 100,
    val sepia: Int = 0,
    val hue: Int = 0,
    val gray: Int = 0,
)

/** Single source of truth for real-time video color/filter processing. */
data class VideoEqState(
    val presetId: String = "normal",
    val intensityPct: Int = 100,
    val brightnessPct: Int = 100, // 0..200 -> 0.0..2.0 (default 1.0)
    val contrastPct: Int = 100,   // 0..200 -> 0.0..2.0 (default 1.0)
    val saturationPct: Int = 100, // 0..300 -> 0.0..3.0 (default 1.0)
    val gammaPct: Int = 100,      // 10..300 -> 0.10..3.00 (default 1.0)
    val hueDeg: Int = 0,          // -180..180 (default 0)
    val sharpnessPct: Int = 0,    // 0..100 (default 0)
) {
    val brightnessFloat: Float get() = (brightnessPct / 100f).coerceIn(0f, 2f)
    val contrastFloat: Float get() = (contrastPct / 100f).coerceIn(0f, 2f)
    val saturationFloat: Float get() = (saturationPct / 100f).coerceIn(0f, 3f)
    val gammaFloat: Float get() = (gammaPct / 100f).coerceIn(0.01f, 10f)
    val hueDegFloat: Float get() = hueDeg.coerceIn(-180, 180).toFloat()
    val sharpnessFloat: Float get() = (sharpnessPct / 100f).coerceIn(0f, 1f)

    val isNeutral: Boolean
        get() = brightnessPct == 100 &&
            contrastPct == 100 &&
            saturationPct == 100 &&
            gammaPct == 100 &&
            hueDeg == 0 &&
            sharpnessPct == 0

    companion object {
        fun neutral(): VideoEqState = VideoEqState()
    }
}

data class ScaledEqValues(
    val b: Int,
    val c: Int,
    val s: Int,
    val sh: Int,
    val g: Int,
    val sepia: Int,
    val hue: Int,
    val gray: Int,
)

data class SubtitleCue(
    val startSec: Double,
    val endSec: Double,
    val text: String,
)

data class VideoQualityOption(
    val id: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val height: Int,
    val label: String,
)

val EQ_PRESETS = listOf(
    EqPreset("normal", "Normal", b = 100, c = 100, s = 100, sh = 0, g = 100, hue = 0),
    EqPreset("vivid", "Vivid", b = 103, c = 110, s = 145, sh = 0, g = 100, hue = 0),
    EqPreset("cinema", "Cinema", b = 95, c = 112, s = 90, sh = 0, g = 105, hue = 0),
    EqPreset("4k", "4K Ultra HD", b = 102, c = 115, s = 120, sh = 30, g = 100, hue = 0),
    EqPreset("hdr", "HDR Boost", b = 105, c = 120, s = 130, sh = 15, g = 90, hue = 0),
    EqPreset("darkroom", "Dark Room", b = 80, c = 110, s = 100, sh = 0, g = 90, hue = 0),
    EqPreset("day", "Day", b = 115, c = 105, s = 110, sh = 0, g = 110, hue = 0),
    EqPreset("anime", "Anime", b = 105, c = 115, s = 150, sh = 15, g = 100, hue = 0),
    EqPreset("bw", "Black & White", b = 100, c = 100, s = 0, sh = 0, g = 100, hue = 0, gray = 100),
    EqPreset("eye", "Eye Comfort", b = 96, c = 100, s = 92, sh = 0, g = 106, hue = -2),
)

fun scalePresetByIntensity(preset: EqPreset, intensityPct: Int): ScaledEqValues {
    val factor = intensityPct.coerceIn(0, 100) / 100f
    fun scale(value: Int, base: Int = 100): Int = (base + (value - base) * factor).roundToInt()
    fun scaleExtra(value: Int): Int = (value * factor).roundToInt()
    return ScaledEqValues(
        b = scale(preset.b, 100),
        c = scale(preset.c, 100),
        s = scale(preset.s, 100),
        sh = scaleExtra(preset.sh).coerceAtMost(100),
        g = scale(preset.g, 100),
        sepia = scaleExtra(preset.sepia),
        hue = scaleExtra(preset.hue),
        gray = scaleExtra(preset.gray),
    )
}

fun scalePresetToEqState(preset: EqPreset, intensityPct: Int): VideoEqState {
    val clamped = intensityPct.coerceIn(0, 100)
    val scaled = scalePresetByIntensity(preset, clamped)
    return VideoEqState(
        presetId = preset.id,
        intensityPct = clamped,
        brightnessPct = scaled.b,
        contrastPct = scaled.c,
        saturationPct = scaled.s,
        gammaPct = scaled.g,
        hueDeg = scaled.hue,
        sharpnessPct = scaled.sh,
    )
}

fun formatLanguageName(codeOrName: String?): String {
    if (codeOrName.isNullOrBlank()) return "Unknown"
    val clean = codeOrName.trim().lowercase(Locale.US)
    val map = mapOf(
        "eng" to "English", "en" to "English",
        "hin" to "Hindi", "hi" to "Hindi",
        "ben" to "Bangla", "bn" to "Bangla", "bangla" to "Bangla", "bengali" to "Bangla",
        "tam" to "Tamil", "ta" to "Tamil",
        "tel" to "Telugu", "te" to "Telugu",
        "mal" to "Malayalam", "ml" to "Malayalam",
        "kan" to "Kannada", "kn" to "Kannada",
        "urd" to "Urdu", "ur" to "Urdu",
        "spa" to "Spanish", "es" to "Spanish",
        "fre" to "French", "fra" to "French", "fr" to "French",
        "ger" to "German", "deu" to "German", "de" to "German",
        "ara" to "Arabic", "ar" to "Arabic",
        "kor" to "Korean", "ko" to "Korean",
        "jpn" to "Japanese", "jap" to "Japanese", "ja" to "Japanese",
        "por" to "Portuguese", "pt" to "Portuguese",
        "rus" to "Russian", "ru" to "Russian",
        "ita" to "Italian", "it" to "Italian",
        "chi" to "Chinese", "zho" to "Chinese", "zh" to "Chinese",
    )
    return map[clean] ?: codeOrName.trim().replaceFirstChar {
        if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
    }
}

fun sortStreamsForPlayer(streams: List<ResolvedStream>): List<ResolvedStream> {
    if (streams.isEmpty()) return emptyList()
    val noTrailer = streams.filterNot { streamLooksLikeTrailerOrTeaserOrYoutube(it) }.ifEmpty { streams }
    return noTrailer.filter { !it.isEmbed }
        .ifEmpty { noTrailer }
        .distinctBy { it.playableUrl }
        .sortedWith(
            compareByDescending<ResolvedStream> { it.isPlayable }
                .thenBy { it.isEmbed }
                .thenBy { it.isHls }
                .thenByDescending { it.isEmby || it.isCustomFtp }
                .thenBy {
                    val q = it.qualityBadge.uppercase(Locale.US)
                    q.contains("4K") || q.contains("2160") || q.contains("UHD")
                }
                .thenByDescending { it.playableUrl.contains(".mp4", ignoreCase = true) || it.isDirect }
        )
}

fun parseSrtOrVtt(rawText: String): List<SubtitleCue> {
    if (rawText.isBlank()) return emptyList()
    val normalized = rawText
        .removePrefix("\uFEFF")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
    val blocks = normalized.trim().split(Regex("\n\\s*\n+"))
    val cues = ArrayList<SubtitleCue>(blocks.size)

    for (block in blocks) {
        val lines = block.split('\n').map { it.trimEnd() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) continue
        if (lines[0].startsWith("WEBVTT", ignoreCase = true) ||
            lines[0].startsWith("NOTE", ignoreCase = true) ||
            lines[0].startsWith("STYLE", ignoreCase = true)
        ) {
            continue
        }
        val timeLineIdx = lines.indexOfFirst { it.contains("-->") }
        if (timeLineIdx < 0) continue
        val timeLine = lines[timeLineIdx]
        val parts = timeLine.split("-->")
        if (parts.size < 2) continue

        val startSec = parseCueTimestamp(parts[0].trim())
        val endRaw = parts[1].trim().substringBefore(" ")
        val endSec = parseCueTimestamp(endRaw)
        if (endSec <= startSec) continue

        val rawBody = lines.drop(timeLineIdx + 1).joinToString("\n")
        val cleanText = rawBody
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\{\\\\[^}]+\\}"), "")
            .trim()
        if (cleanText.isNotBlank()) {
            cues.add(SubtitleCue(startSec = startSec, endSec = endSec, text = cleanText))
        }
    }
    return cues
}

private fun parseCueTimestamp(stamp: String): Double {
    val clean = stamp.replace(',', '.').trim()
    val parts = clean.split(':')
    return when (parts.size) {
        3 -> {
            val h = parts[0].toDoubleOrNull() ?: 0.0
            val m = parts[1].toDoubleOrNull() ?: 0.0
            val s = parts[2].toDoubleOrNull() ?: 0.0
            h * 3600.0 + m * 60.0 + s
        }
        2 -> {
            val m = parts[0].toDoubleOrNull() ?: 0.0
            val s = parts[1].toDoubleOrNull() ?: 0.0
            m * 60.0 + s
        }
        else -> 0.0
    }
}

fun streamLooksLikeTrailerOrTeaserOrYoutube(s: ResolvedStream): Boolean {
    val hay = buildString {
        append(s.serverLabel); append(' ')
        append(s.addonLabel); append(' ')
        append(s.qualityBadge); append(' ')
        append(s.sizeBadge.orEmpty()); append(' ')
        append(s.audioBadge.orEmpty()); append(' ')
        append(s.detailsLine); append(' ')
        append(s.modeBadge); append(' ')
        append(s.playableUrl); append(' ')
        append(s.rawUrl)
    }.lowercase()
    return hay.contains("trailer") || hay.contains("teaser") ||
        hay.contains("youtube") || hay.contains("youtu.be") || hay.contains("yt_id:")
}
