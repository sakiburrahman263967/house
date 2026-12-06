package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.remote.ResolvedStream
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Canonical per-quality size ranges, presets, and "Quality Label Truth" inspection.
 * Used across Batch Season downloads, Single Episode downloads, Movie downloads, and Play-Now auto-pick.
 */
object SizeRangeReducer {

    const val GIB_BYTES = 1024.0 * 1024.0 * 1024.0
    const val MIB_BYTES = 1024L * 1024L

    data class QualityRangeDefaults(
        val canonicalQuality: String,
        val minGb: Double,
        val maxGb: Double,
        val sliderMaxGb: Double,
        val presets: List<Pair<String, Pair<Double, Double>>>,
    ) {
        val minMb: Int get() = (minGb * 1024.0).roundToInt()
        val maxMb: Int get() = (maxGb * 1024.0).roundToInt()
    }

    data class SizeRangeSpec(
        val quality: String,
        val minMb: Int,
        val maxMb: Int,
        val strictSize: Boolean,
        val limitEnabled: Boolean = true,
    ) {
        val minGb: Double get() = minMb / 1024.0
        val maxGb: Double get() = maxMb / 1024.0
        val minBytes: Long get() = minMb.toLong() * MIB_BYTES
        val maxBytes: Long get() = maxMb.toLong() * MIB_BYTES
        val middleBytes: Long get() = ((minBytes + maxBytes) / 2L).coerceAtLeast(1L)
    }

    data class QualityTruthReport(
        val claimedQuality: String,
        val realQuality: String,
        val isSuspicious4KLabel: Boolean,
        val warningMessage: String?,
        val resolutionSource: String,
    )

    private val resRegex = Regex("\\b(2160p|4k|uhd|1440p|2k|1080p|fhd|720p|480p|360p|sd)\\b", RegexOption.IGNORE_CASE)

    fun canonicalQualityKey(rawQuality: String): String {
        val q = rawQuality.trim().uppercase(Locale.US)
        return when {
            q.contains("4K") || q.contains("2160") || q.contains("UHD") -> "4K"
            q.contains("1080") || q.contains("FHD") -> "1080p"
            q.contains("720") || q == "HD" -> "720p"
            q.contains("480") || q.contains("360") || q.contains("SD") -> "480p"
            q == "AUTO" || q.isBlank() -> "1080p"
            else -> "1080p"
        }
    }

    fun defaultsForQuality(quality: String, isSeries: Boolean): QualityRangeDefaults {
        val key = canonicalQualityKey(quality)
        val win = DownloadEngine.targetSizeWindow(key, isSeries)
        val winMinGb = ((win.minBytes / GIB_BYTES) * 10.0).roundToInt() / 10.0
        val winMaxGb = ((win.maxBytes / GIB_BYTES) * 10.0).roundToInt() / 10.0
        return when (key) {
            "4K" -> if (isSeries) {
                QualityRangeDefaults(
                    canonicalQuality = "4K",
                    minGb = maxOf(2.0, winMinGb),
                    maxGb = maxOf(8.0, winMaxGb),
                    sliderMaxGb = 20.0,
                    presets = listOf(
                        "Small 0.3-1" to (0.3 to 1.0),
                        "Balanced 0.7-2" to (0.7 to 2.0),
                        "Large 1-4" to (1.0 to 4.0),
                        "Max 2-10" to (2.0 to 10.0),
                        "Auto (2-8)" to (2.0 to 8.0),
                    ),
                )
            } else {
                QualityRangeDefaults(
                    canonicalQuality = "4K",
                    minGb = maxOf(4.0, winMinGb),
                    maxGb = maxOf(20.0, winMaxGb),
                    sliderMaxGb = 40.0,
                    presets = listOf(
                        "Small 0.3-1" to (0.3 to 1.0),
                        "Balanced 0.7-2" to (0.7 to 2.0),
                        "Large 1-4" to (1.0 to 4.0),
                        "Max 2-10" to (2.0 to 10.0),
                        "Auto (4-20)" to (4.0 to 20.0),
                    ),
                )
            }
            "1080p" -> if (isSeries) {
                QualityRangeDefaults(
                    canonicalQuality = "1080p",
                    minGb = 0.7,
                    maxGb = 3.0,
                    sliderMaxGb = 20.0,
                    presets = listOf(
                        "Small 0.3-1" to (0.3 to 1.0),
                        "Balanced 0.7-2" to (0.7 to 2.0),
                        "Large 1-4" to (1.0 to 4.0),
                        "Max 2-10" to (2.0 to 10.0),
                        "Auto (0.7-3)" to (0.7 to 3.0),
                    ),
                )
            } else {
                QualityRangeDefaults(
                    canonicalQuality = "1080p",
                    minGb = 0.7,
                    maxGb = 4.0,
                    sliderMaxGb = 20.0,
                    presets = listOf(
                        "Small 0.3-1" to (0.3 to 1.0),
                        "Balanced 0.7-2" to (0.7 to 2.0),
                        "Large 1-4" to (1.0 to 4.0),
                        "Max 2-10" to (2.0 to 10.0),
                        "Auto (0.7-4)" to (0.7 to 4.0),
                    ),
                )
            }
            "720p" -> QualityRangeDefaults(
                canonicalQuality = "720p",
                minGb = 0.7,
                maxGb = 2.0,
                sliderMaxGb = 20.0,
                presets = listOf(
                    "Small 0.3-1" to (0.3 to 1.0),
                    "Balanced 0.7-2" to (0.7 to 2.0),
                    "Large 1-4" to (1.0 to 4.0),
                    "Max 2-10" to (2.0 to 10.0),
                    "Auto (0.7-2)" to (0.7 to 2.0),
                ),
            )
            else -> QualityRangeDefaults(
                canonicalQuality = "480p",
                minGb = 0.5,
                maxGb = 1.5,
                sliderMaxGb = 20.0,
                presets = listOf(
                    "Small 0.3-1" to (0.3 to 1.0),
                    "Balanced 0.7-2" to (0.7 to 2.0),
                    "Large 1-4" to (1.0 to 4.0),
                    "Max 2-10" to (2.0 to 10.0),
                    "Auto (0.5-1.5)" to (0.5 to 1.5),
                ),
            )
        }
    }

    /**
     * Resolves the active size range for [quality], prioritizing persisted per-quality MB values
     * and falling back to defaults from [defaultsForQuality] / [DownloadEngine.targetSizeWindow].
     */
    fun autoRangeForQuality(
        quality: String,
        isSeries: Boolean,
        savedMinMb: Int? = null,
        savedMaxMb: Int? = null,
        strictSize: Boolean = false,
        limitEnabled: Boolean = true,
    ): SizeRangeSpec {
        val def = defaultsForQuality(quality, isSeries)
        val minMb = savedMinMb?.takeIf { it > 0 } ?: def.minMb
        val rawMaxMb = savedMaxMb?.takeIf { it > 0 } ?: def.maxMb
        val maxMb = maxOf(minMb + 100, rawMaxMb)
        return SizeRangeSpec(
            quality = def.canonicalQuality,
            minMb = minMb,
            maxMb = maxMb,
            strictSize = strictSize,
            limitEnabled = limitEnabled,
        )
    }

    /**
     * Inspects whether a stream's "4K" label is backed by actual resolution clues & size, or if it
     * came solely from title/name text while being far too small for real 4K.
     */
    fun inspectQualityTruth(
        stream: ResolvedStream,
        sizeBytes: Long = DownloadEngine.extractStreamSizeBytes(stream),
        isSeries: Boolean = false,
    ): QualityTruthReport {
        val claimed = canonicalQualityKey(stream.qualityBadge)
        val nameHints = resRegex.findAll(
            listOf(
                stream.detailsLine,
                stream.serverLabel,
                stream.playableUrl.substringAfterLast('/').substringBefore('?'),
            ).joinToString(" ")
        ).map { canonicalQualityKey(it.value) }.toList()

        val min4KBytes = if (isSeries) (2.0 * GIB_BYTES).toLong() else (4.0 * GIB_BYTES).toLong()
        val has2160Filename = listOf(
            stream.detailsLine,
            stream.playableUrl.substringAfterLast('/').substringBefore('?'),
        ).any { txt ->
            txt.contains("2160p", ignoreCase = true) || txt.contains("uhd", ignoreCase = true)
        }

        val isTooSmallFor4K = claimed == "4K" && sizeBytes > 0L && sizeBytes < min4KBytes
        if (isTooSmallFor4K) {
            val inferredReal = nameHints.firstOrNull { it != "4K" } ?: when {
                sizeBytes >= (600.0 * 1024 * 1024).toLong() -> "1080p"
                else -> "720p"
            }
            val gbStr = String.format(Locale.US, "%.1f", sizeBytes / GIB_BYTES)
            val srcDesc = if (has2160Filename) "filename/tag" else "title tag"
            return QualityTruthReport(
                claimedQuality = "4K",
                realQuality = inferredReal,
                isSuspicious4KLabel = true,
                warningMessage = "labelled 4K, only $gbStr GB - maybe not real 4K",
                resolutionSource = srcDesc,
            )
        }

        val explicitReal = nameHints.firstOrNull() ?: claimed
        val src = if (nameHints.isNotEmpty()) "filename/details" else "stream.qualityBadge"
        return QualityTruthReport(
            claimedQuality = claimed,
            realQuality = explicitReal,
            isSuspicious4KLabel = false,
            warningMessage = null,
            resolutionSource = src,
        )
    }

    fun isStreamInRange(
        stream: ResolvedStream,
        spec: SizeRangeSpec,
        isSeries: Boolean,
        sizeBytes: Long = DownloadEngine.extractStreamSizeBytes(stream),
    ): Boolean {
        val sz = if (sizeBytes > 0L) sizeBytes else DownloadEngine.extractStreamSizeBytes(stream)
        if (!spec.limitEnabled) return true
        val truth = inspectQualityTruth(stream, sz, isSeries)
        if (spec.quality == "4K" && truth.isSuspicious4KLabel) {
            return false
        }
        return sz <= 0L || sz in spec.minBytes..spec.maxBytes
    }

    fun countInAndOutOfRange(
        streams: List<ResolvedStream>,
        spec: SizeRangeSpec,
        isSeries: Boolean,
    ): Pair<Int, Int> {
        val downloadable = streams.filter { it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls }
        if (downloadable.isEmpty()) return 0 to 0
        var inCount = 0
        var outCount = 0
        downloadable.forEach { st ->
            if (isStreamInRange(st, spec, isSeries)) inCount++ else outCount++
        }
        return inCount to outCount
    }
}
