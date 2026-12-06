package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class BatchEpisodePlan(
    val episode: Episode,
    val chosenStream: ResolvedStream?,
    val allCandidates: List<ResolvedStream>,
    val status: EpisodePlanStatus,
    val reason: String,
    val sizeBytes: Long,
    val isInRange: Boolean,
)

enum class EpisodePlanStatus {
    READY,
    OUT_OF_RANGE_FLEXIBLE,
    SKIPPED_STRICT_RANGE,
    NO_DOWNLOADABLE_SOURCE,
    LOAD_FAILED,
}

data class BatchPlanResult(
    val items: List<BatchEpisodePlan>,
    val totalEstimatedBytes: Long,
    val inRangeCount: Int,
    val outRangeCount: Int,
    val skippedCount: Int,
    val sizeVarianceWarning: Boolean,
    val warningMessage: String?,
)

object BatchPlanner {

    data class SizeRange(
        val minGb: Double,
        val maxGb: Double,
    ) {
        val minBytes: Long get() = (minGb * 1024.0 * 1024.0 * 1024.0).toLong()
        val maxBytes: Long get() = (maxGb * 1024.0 * 1024.0 * 1024.0).toLong()
        val middleBytes: Long get() = (minBytes + maxBytes) / 2L
    }

    suspend fun fetchSourcesForEpisodes(
        episodes: List<Episode>,
        meta: Meta?,
        repository: HomeRepository,
        concurrency: Int = 3,
        timeoutMs: Long = 8000L,
        onProgress: (completed: Int, total: Int, currentEpName: String) -> Unit = { _, _, _ -> },
    ): Map<String, List<ResolvedStream>> = coroutineScope {
        val streamBase = meta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: meta?.id.orEmpty()
        val semaphore = kotlinx.coroutines.sync.Semaphore(concurrency.coerceIn(1, 6))
        val total = episodes.size
        var completed = 0

        episodes.map { ep ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val epStreamId = ep.id.takeIf { it.isNotBlank() }
                        ?: "$streamBase:${ep.seasonNumber}:${ep.episodeNumber}"
                    val rawStreams = withTimeoutOrNull(timeoutMs) {
                        runCatching {
                            repository.fetchStreams("series", epStreamId, meta)
                                .mapNotNull { StreamUrlResolver.resolve(it) }
                        }.getOrDefault(emptyList())
                    } ?: emptyList()

                    val currentCompleted = ++completed
                    onProgress(currentCompleted, total, ep.name.ifBlank { "Episode ${ep.episodeNumber}" })
                    AppLogger.dl("batch-planner: episode S${ep.seasonNumber}E${ep.episodeNumber} loaded streams=${rawStreams.size}")
                    ep.id to rawStreams
                }
            }
        }.awaitAll().toMap()
    }

    fun planBatch(
        episodes: List<Episode>,
        streamsByEpisodeId: Map<String, List<ResolvedStream>>,
        targetQuality: String,
        targetLanguage: String,
        sizeRange: SizeRange,
        strictSize: Boolean,
    ): BatchPlanResult {
        if (episodes.isEmpty()) {
            return BatchPlanResult(emptyList(), 0L, 0, 0, 0, false, null)
        }

        // 1. Season consistency: find dominant release group
        val groupCoverage = linkedMapOf<String, MutableSet<String>>()
        val qUpper = targetQuality.uppercase(Locale.US)
        episodes.forEach { ep ->
            val pool = streamsByEpisodeId[ep.id].orEmpty().filter { it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls }
            val qMatched = pool.filter {
                it.qualityBadge.uppercase(Locale.US).contains(qUpper.removeSuffix("P")) || qUpper == "AUTO"
            }.ifEmpty { pool }
            qMatched.forEach inner@{ st ->
                val g = DownloadEngine.extractReleaseGroup(st)?.trim()?.takeIf { it.isNotBlank() } ?: return@inner
                groupCoverage.getOrPut(g.lowercase(Locale.US)) { linkedSetOf() }.add(ep.id)
            }
        }
        val dominantGroup = groupCoverage.maxByOrNull { it.value.size }
            ?.key
            ?.takeIf { (groupCoverage[it]?.size ?: 0) >= 2 }

        val dominantDisplayGroup = dominantGroup?.let { key ->
            episodes.asSequence()
                .flatMap { streamsByEpisodeId[it.id].orEmpty().asSequence() }
                .mapNotNull { DownloadEngine.extractReleaseGroup(it) }
                .firstOrNull { it.equals(key, ignoreCase = true) }
                ?: key
        }

        val plans = mutableListOf<BatchEpisodePlan>()
        val episodeSizes = mutableListOf<Long>()

        episodes.forEach { ep ->
            val allCandidates = streamsByEpisodeId[ep.id].orEmpty().filter {
                it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls
            }

            if (allCandidates.isEmpty()) {
                plans.add(
                    BatchEpisodePlan(
                        episode = ep,
                        chosenStream = null,
                        allCandidates = emptyList(),
                        status = EpisodePlanStatus.NO_DOWNLOADABLE_SOURCE,
                        reason = "No downloadable MP4 sources found",
                        sizeBytes = 0L,
                        isInRange = false,
                    )
                )
                return@forEach
            }

            // Quality filter
            val qualityFiltered = allCandidates.filter {
                it.qualityBadge.uppercase(Locale.US).contains(qUpper.removeSuffix("P")) || qUpper == "AUTO"
            }
            val qualityPool = qualityFiltered.ifEmpty { allCandidates }

            // Language filter
            val langFiltered = qualityPool.filter { st ->
                val hasHin = st.audioLangs.any { it.contains("Hindi", true) || it.contains("hin", true) } || st.languageLabel.contains("Hindi", true)
                val hasEng = st.audioLangs.any { it.contains("English", true) || it.contains("eng", true) } || st.languageLabel.contains("English", true)
                val isDual = st.isDualAudio || (hasHin && hasEng)
                when (targetLanguage.uppercase(Locale.US)) {
                    "HINDI" -> hasHin
                    "ENGLISH" -> hasEng
                    "BOTH" -> isDual || (hasHin || hasEng)
                    else -> true
                }
            }
            val workingPool = langFiltered.ifEmpty { qualityPool }

            // Clean vs Dirty (reject CAM/TS unless nothing else)
            val cleanPool = workingPool.filterNot { DownloadEngine.isDirtyStream(it) }
            val candidatePool = cleanPool.ifEmpty { workingPool }

            // Score and categorize by size range
            data.class ScoredCandidate(
                val stream: ResolvedStream,
                val sizeBytes: Long,
                val isInRange: Boolean,
                val score: Int,
            )

            val scored = candidatePool.map { st ->
                val sz = DownloadEngine.extractStreamSizeBytes(st)
                val inRange = sz <= 0L || sz in sizeRange.minBytes..sizeRange.maxBytes
                var sc = 0
                if (sz > 0L && sz in sizeRange.minBytes..sizeRange.maxBytes) {
                    val dist = abs(sz - sizeRange.middleBytes)
                    sc += 200 - ((dist.toDouble() / sizeRange.middleBytes.coerceAtLeast(1L)) * 50.0).roundToInt()
                } else if (sz > 0L) {
                    sc += 50 // out of range but known size
                } else {
                    sc += 20 // unknown size
                }
                val g = DownloadEngine.extractReleaseGroup(st)
                if (!dominantDisplayGroup.isNullOrBlank() && g.equals(dominantDisplayGroup, ignoreCase = true)) {
                    sc += 100
                }
                if (!DownloadEngine.isDirtyStream(st)) {
                    sc += 80
                }
                ScoredCandidate(st, sz, inRange, sc)
            }

            val inRangeCandidates = scored.filter { it.isInRange }
            val chosenScored = if (inRangeCandidates.isNotEmpty()) {
                inRangeCandidates.maxByOrNull { it.score }
            } else {
                scored.maxByOrNull { it.score }
            }

            if (chosenScored == null) {
                plans.add(
                    BatchEpisodePlan(
                        episode = ep,
                        chosenStream = allCandidates.firstOrNull(),
                        allCandidates = allCandidates,
                        status = EpisodePlanStatus.NO_DOWNLOADABLE_SOURCE,
                        reason = "No source matching quality $targetQuality",
                        sizeBytes = 0L,
                        isInRange = false,
                    )
                )
                return@forEach
            }

            val st = chosenScored.stream
            val sz = chosenScored.sizeBytes
            val inRange = chosenScored.isInRange

            val status = when {
                inRange -> EpisodePlanStatus.READY
                !inRange && strictSize -> EpisodePlanStatus.SKIPPED_STRICT_RANGE
                else -> EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE
            }

            val reasonStr = buildString {
                if (!inRange && sz > 0L) {
                    append("Outside size range: ${DownloadEngine.formatReadableBytes(sz)} (limit ${sizeRange.minGb}-${sizeRange.maxGb} GB)")
                } else if (sz > 0L) {
                    append("In range (${DownloadEngine.formatReadableBytes(sz)})")
                } else {
                    append("Size unknown")
                }
                if (!dominantDisplayGroup.isNullOrBlank()) {
                    append(" • Group [$dominantDisplayGroup]")
                }
            }

            if (status != EpisodePlanStatus.SKIPPED_STRICT_RANGE && sz > 0L) {
                episodeSizes.add(sz)
            }

            plans.add(
                BatchEpisodePlan(
                    episode = ep,
                    chosenStream = if (status == EpisodePlanStatus.SKIPPED_STRICT_RANGE) null else st,
                    allCandidates = allCandidates,
                    status = status,
                    reason = reasonStr,
                    sizeBytes = sz,
                    isInRange = inRange,
                )
            )
        }

        val activeSizes = episodeSizes.filter { it > 0L }
        val maxSize = activeSizes.maxOrNull() ?: 0L
        val minSize = activeSizes.minOrNull() ?: 0L
        val sizeVarianceWarning = maxSize > 0L && minSize > 0L && (maxSize.toDouble() / minSize.toDouble() >= 3.0)
        val warningMsg = if (sizeVarianceWarning) {
            "Size variance warning: one episode is ${DownloadEngine.formatReadableBytes(maxSize)} while others are around ${DownloadEngine.formatReadableBytes(minSize)} - tap to review."
        } else {
            null
        }

        val totalBytes = plans.filter { it.status != EpisodePlanStatus.SKIPPED_STRICT_RANGE && it.chosenStream != null }
            .sumOf { if (it.sizeBytes > 0L) it.sizeBytes else targetWinBytes(targetQuality) }

        val inRangeCount = plans.count { it.isInRange && it.chosenStream != null }
        val outRangeCount = plans.count { !it.isInRange && it.status == EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE }
        val skippedCount = plans.count { it.status == EpisodePlanStatus.SKIPPED_STRICT_RANGE || it.chosenStream == null }

        return BatchPlanResult(
            items = plans,
            totalEstimatedBytes = totalBytes,
            inRangeCount = inRangeCount,
            outRangeCount = outRangeCount,
            skippedCount = skippedCount,
            sizeVarianceWarning = sizeVarianceWarning,
            warningMessage = warningMsg,
        )
    }

    private fun targetWinBytes(quality: String): Long {
        return when (quality.uppercase(Locale.US)) {
            "4K", "2160P" -> 2_800_000_000L
            "1080P" -> 800_000_000L
            "720P" -> 350_000_000L
            else -> 180_000_000L
        }
    }
}
