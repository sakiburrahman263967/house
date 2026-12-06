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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

enum class EpisodeFetchState {
    IDLE,
    LOADING,
    WAITING_SLOW,
    LOADED,
    EMPTY,
    TIMEOUT,
    ERROR,
}

data class EpisodeFetchInfo(
    val state: EpisodeFetchState,
    val streams: List<ResolvedStream> = emptyList(),
    val errorMessage: String? = null,
    val attempts: Int = 0,
)

data class BatchEpisodePlan(
    val episode: Episode,
    val chosenStream: ResolvedStream?,
    val allCandidates: List<ResolvedStream>,
    val status: EpisodePlanStatus,
    val reason: String,
    val sizeBytes: Long,
    val isInRange: Boolean,
    val qualityWarning: String? = null,
    val sourceFamilyNote: String? = null,
    val inRangeCount: Int = 0,
    val outRangeCount: Int = 0,
    val sourceType: String = "Direct",
    val isUnknownSize: Boolean = false,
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
    val nextBestQuality: String? = null,
)

object BatchPlanner {

    data class SizeRange(
        val minGb: Double,
        val maxGb: Double,
    ) {
        val minBytes: Long get() = (minGb * 1024.0 * 1024.0 * 1024.0).toLong()
        val maxBytes: Long get() = (maxGb * 1024.0 * 1024.0 * 1024.0).toLong()
        val middleBytes: Long get() = ((minBytes + maxBytes) / 2L).coerceAtLeast(1L)

        fun toSpec(
            quality: String,
            strictSize: Boolean = false,
            limitEnabled: Boolean = true,
        ): SizeRangeReducer.SizeRangeSpec = SizeRangeReducer.SizeRangeSpec(
            quality = SizeRangeReducer.canonicalQualityKey(quality),
            minMb = (minGb * 1024.0).roundToInt(),
            maxMb = (maxGb * 1024.0).roundToInt(),
            strictSize = strictSize,
            limitEnabled = limitEnabled,
        )
    }

    /**
     * Fetches sources for episodes with concurrency limit [concurrency] (default 3):
     * - Streams cached/fast addon results immediately
     * - At [slowThresholdMs] (8s), snapshots what arrived and marks row WAITING_SLOW ("waiting for slow addons")
     *   while continuing to collect remaining addons until all finish or [hardTimeoutMs] (25s) elapses.
     * - Retries once on error/timeout/empty with alternate episode ID if available.
     */
    suspend fun fetchSourcesForEpisodes(
        episodes: List<Episode>,
        meta: Meta?,
        repository: HomeRepository,
        concurrency: Int = 3,
        timeoutMs: Long = 25_000L,
        slowThresholdMs: Long = 8_000L,
        onEpisodeLoaded: (episodeId: String, info: EpisodeFetchInfo, completed: Int, total: Int) -> Unit = { _, _, _, _ -> },
        onProgress: (completed: Int, total: Int, currentEpName: String) -> Unit = { _, _, _ -> },
    ): Map<String, List<ResolvedStream>> {
        val states = fetchSourcesWithStatus(
            episodes = episodes,
            meta = meta,
            repository = repository,
            concurrency = concurrency,
            timeoutMs = timeoutMs,
            slowThresholdMs = slowThresholdMs,
            onEpisodeLoaded = onEpisodeLoaded,
            onProgress = onProgress,
        )
        return states.mapValues { it.value.streams }
    }

    suspend fun fetchSourcesWithStatus(
        episodes: List<Episode>,
        meta: Meta?,
        repository: HomeRepository,
        concurrency: Int = 3,
        timeoutMs: Long = 25_000L,
        slowThresholdMs: Long = 8_000L,
        onEpisodeLoaded: (episodeId: String, info: EpisodeFetchInfo, completed: Int, total: Int) -> Unit = { _, _, _, _ -> },
        onProgress: (completed: Int, total: Int, currentEpName: String) -> Unit = { _, _, _ -> },
    ): Map<String, EpisodeFetchInfo> = coroutineScope {
        val hardTimeoutMs = maxOf(timeoutMs, 25_000L)
        val slowMs = slowThresholdMs.coerceAtMost(hardTimeoutMs - 1_000L).coerceAtLeast(1_000L)
        val streamBase = meta?.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: meta?.id.orEmpty()
        val semaphore = kotlinx.coroutines.sync.Semaphore(concurrency.coerceIn(1, 6))
        val total = episodes.size
        val completed = AtomicInteger(0)

        episodes.map { ep ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val candidateIds = buildList {
                        ep.id.takeIf { it.isNotBlank() }?.let { add(it) }
                        if (streamBase.isNotBlank()) {
                            val composed = "$streamBase:${ep.seasonNumber}:${ep.episodeNumber}"
                            if (composed != ep.id) add(composed)
                        }
                    }.ifEmpty { listOf("${ep.seasonNumber}:${ep.episodeNumber}") }

                    var lastInfo = EpisodeFetchInfo(EpisodeFetchState.EMPTY, emptyList(), "No source", 0)
                    val maxAttempts = 2
                    val epLabel = ep.name.ifBlank { "S${ep.seasonNumber}E${ep.episodeNumber}" }

                    for (attempt in 1..maxAttempts) {
                        val targetId = candidateIds.getOrElse(attempt - 1) { candidateIds.first() }
                        val batchMutex = Mutex()
                        val accumulated = mutableListOf<ResolvedStream>()
                        var failedMsg: String? = null
                        val finishedAllAddons = AtomicBoolean(false)

                        val slowWatcher = launch {
                            delay(slowMs)
                            if (!finishedAllAddons.get()) {
                                val snapshot = batchMutex.withLock {
                                    accumulated.distinctBy { it.playableUrl }
                                }
                                onEpisodeLoaded(
                                    ep.id,
                                    EpisodeFetchInfo(
                                        state = EpisodeFetchState.WAITING_SLOW,
                                        streams = snapshot,
                                        errorMessage = "waiting for slow addons",
                                        attempts = attempt,
                                    ),
                                    completed.get(),
                                    total,
                                )
                            }
                        }

                        val fetchOutcome: List<ResolvedStream>? = try {
                            withTimeoutOrNull(hardTimeoutMs) {
                                val finalRaw = repository.fetchStreamsStreaming(
                                    type = "series",
                                    id = targetId,
                                    meta = meta,
                                    onStreamsBatch = { rawBatch ->
                                        val resolvedBatch = rawBatch.mapNotNull { StreamUrlResolver.resolve(it) }
                                        if (resolvedBatch.isNotEmpty()) {
                                            val snapshot = batchMutex.withLock {
                                                accumulated.addAll(resolvedBatch)
                                                accumulated.distinctBy { it.playableUrl }
                                            }
                                            if (!finishedAllAddons.get()) {
                                                onEpisodeLoaded(
                                                    ep.id,
                                                    EpisodeFetchInfo(
                                                        state = EpisodeFetchState.LOADING,
                                                        streams = snapshot,
                                                        errorMessage = null,
                                                        attempts = attempt,
                                                    ),
                                                    completed.get(),
                                                    total,
                                                )
                                            }
                                        }
                                    },
                                    onAddonStatus = { _ -> },
                                )
                                val merged = batchMutex.withLock {
                                    (accumulated + finalRaw.mapNotNull { StreamUrlResolver.resolve(it) })
                                        .distinctBy { it.playableUrl }
                                }
                                merged
                            }
                        } catch (ce: CancellationException) {
                            slowWatcher.cancel()
                            throw ce
                        } catch (e: Exception) {
                            failedMsg = e.message ?: e::class.java.simpleName
                            null
                        } finally {
                            finishedAllAddons.set(true)
                            slowWatcher.cancel()
                        }

                        val partialAtTimeout = batchMutex.withLock { accumulated.distinctBy { it.playableUrl } }
                        val resolvedList = fetchOutcome ?: partialAtTimeout

                        if (fetchOutcome == null && resolvedList.isEmpty()) {
                            val isTimeout = failedMsg == null
                            lastInfo = EpisodeFetchInfo(
                                state = if (isTimeout) EpisodeFetchState.TIMEOUT else EpisodeFetchState.ERROR,
                                streams = emptyList(),
                                errorMessage = if (isTimeout) "Timed out (${hardTimeoutMs / 1000}s)" else (failedMsg ?: "Fetch error"),
                                attempts = attempt,
                            )
                            AppLogger.dl(
                                "batch-fetch: ep=S${ep.seasonNumber}E${ep.episodeNumber} attempt=$attempt/$maxAttempts " +
                                    "state=${lastInfo.state} reason=${lastInfo.errorMessage}",
                            )
                            continue
                        }

                        if (resolvedList.isNotEmpty()) {
                            lastInfo = EpisodeFetchInfo(
                                state = EpisodeFetchState.LOADED,
                                streams = resolvedList,
                                errorMessage = null,
                                attempts = attempt,
                            )
                            break
                        } else {
                            lastInfo = EpisodeFetchInfo(
                                state = EpisodeFetchState.EMPTY,
                                streams = emptyList(),
                                errorMessage = "No source returned",
                                attempts = attempt,
                            )
                            if (attempt < maxAttempts && candidateIds.size > 1) {
                                continue
                            }
                            break
                        }
                    }

                    val currentCompleted = completed.incrementAndGet()
                    onEpisodeLoaded(ep.id, lastInfo, currentCompleted, total)
                    onProgress(currentCompleted, total, epLabel)
                    AppLogger.dl(
                        "batch-planner: episode S${ep.seasonNumber}E${ep.episodeNumber} state=${lastInfo.state} " +
                            "streams=${lastInfo.streams.size} attempts=${lastInfo.attempts}",
                    )
                    ep.id to lastInfo
                }
            }
        }.awaitAll().toMap()
    }

    /**
     * Shared planner for Single Episode & Movie downloads powered by [BatchSelectionPlanner].
     */
    fun planSingleItem(
        itemId: String,
        title: String,
        streams: List<ResolvedStream>,
        targetQuality: String,
        targetLanguage: String,
        sizeRange: SizeRange,
        strictSize: Boolean,
        isSeries: Boolean,
        limitEnabled: Boolean = true,
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
    ): BatchEpisodePlan {
        val pseudoEpisode = Episode(
            id = itemId,
            episodeNumber = episodeNumber,
            seasonNumber = seasonNumber,
            name = title,
        )
        val result = planBatchInternal(
            episodes = listOf(pseudoEpisode),
            streamsByEpisodeId = mapOf(pseudoEpisode.id to streams),
            targetQuality = targetQuality,
            targetLanguage = targetLanguage,
            sizeRange = sizeRange,
            strictSize = strictSize,
            isSeries = isSeries,
            limitEnabled = limitEnabled,
            fetchStates = emptyMap(),
            freeSpaceBytes = Long.MAX_VALUE / 4L,
        )
        return result.items.first()
    }

    fun planSingleItem(
        title: String,
        streams: List<ResolvedStream>,
        targetQuality: String,
        targetLanguage: String,
        sizeRangeSpec: SizeRangeReducer.SizeRangeSpec,
        isSeries: Boolean,
        episode: Episode? = null,
    ): BatchEpisodePlan = planSingleItem(
        itemId = episode?.id ?: title,
        title = episode?.name?.ifBlank { title } ?: title,
        streams = streams,
        targetQuality = targetQuality,
        targetLanguage = targetLanguage,
        sizeRange = SizeRange(sizeRangeSpec.minGb, sizeRangeSpec.maxGb),
        strictSize = sizeRangeSpec.strictSize,
        isSeries = isSeries,
        limitEnabled = sizeRangeSpec.limitEnabled,
        seasonNumber = episode?.seasonNumber ?: 1,
        episodeNumber = episode?.episodeNumber ?: 1,
    )

    fun planBatch(
        episodes: List<Episode>,
        streamsByEpisodeId: Map<String, List<ResolvedStream>>,
        targetQuality: String,
        targetLanguage: String,
        sizeRange: SizeRange,
        strictSize: Boolean,
        limitEnabled: Boolean = true,
        fetchStates: Map<String, EpisodeFetchInfo> = emptyMap(),
        freeSpaceBytes: Long = Long.MAX_VALUE / 4L,
    ): BatchPlanResult = planBatchInternal(
        episodes = episodes,
        streamsByEpisodeId = streamsByEpisodeId,
        targetQuality = targetQuality,
        targetLanguage = targetLanguage,
        sizeRange = sizeRange,
        strictSize = strictSize,
        isSeries = true,
        limitEnabled = limitEnabled,
        fetchStates = fetchStates,
        freeSpaceBytes = freeSpaceBytes,
    )

    private fun planBatchInternal(
        episodes: List<Episode>,
        streamsByEpisodeId: Map<String, List<ResolvedStream>>,
        targetQuality: String,
        targetLanguage: String,
        sizeRange: SizeRange,
        strictSize: Boolean,
        isSeries: Boolean,
        limitEnabled: Boolean,
        fetchStates: Map<String, EpisodeFetchInfo>,
        freeSpaceBytes: Long,
    ): BatchPlanResult {
        if (episodes.isEmpty()) {
            return BatchPlanResult(emptyList(), 0L, 0, 0, 0, false, null, null)
        }

        val epInputs = episodes.map { ep ->
            val rawStreams = streamsByEpisodeId[ep.id].orEmpty()
            val fInfo = fetchStates[ep.id]
            val fStateStr = when (fInfo?.state) {
                EpisodeFetchState.TIMEOUT -> "TIMEOUT"
                EpisodeFetchState.ERROR -> "ERROR"
                EpisodeFetchState.EMPTY -> "EMPTY"
                EpisodeFetchState.WAITING_SLOW -> "WAITING_SLOW"
                EpisodeFetchState.LOADING -> "LOADING"
                else -> "LOADED"
            }
            BatchSelectionPlanner.EpisodeInput(
                episodeId = ep.id,
                seasonNumber = ep.seasonNumber,
                episodeNumber = ep.episodeNumber,
                title = ep.name.ifBlank { "Episode ${ep.episodeNumber}" },
                candidates = rawStreams.mapIndexed { idx, st ->
                    BatchSelectionPlanner.fromResolvedStream(st, idx)
                },
                fetchState = fStateStr,
                fetchError = fInfo?.errorMessage,
            )
        }

        val spec = sizeRange.toSpec(targetQuality, strictSize, limitEnabled)
        val summary = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = epInputs,
                selectedQuality = targetQuality,
                targetLanguage = targetLanguage,
                minSizeMb = spec.minMb,
                maxSizeMb = spec.maxMb,
                limitSize = limitEnabled,
                strictSize = strictSize,
                freeSpaceBytes = freeSpaceBytes,
                isSeries = isSeries,
            )
        )

        val mappedPlans = episodes.mapIndexed { idx, ep ->
            val ch = summary.choices[idx]
            val rawList = streamsByEpisodeId[ep.id].orEmpty()
            val downloadable = rawList.filter { it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls }
            val chosenStream = ch.chosen?.let { picked ->
                downloadable.firstOrNull { it.playableUrl == picked.url }
                    ?: rawList.firstOrNull { it.playableUrl == picked.url }
            }
            val (inCnt, outCnt) = SizeRangeReducer.countInAndOutOfRange(downloadable, spec, isSeries)
            val fetchState = fetchStates[ep.id]?.state

            val status = when {
                chosenStream != null && !ch.outsideRange -> EpisodePlanStatus.READY
                chosenStream != null && ch.outsideRange -> EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE
                ch.skipReason?.contains("strict", ignoreCase = true) == true -> EpisodePlanStatus.SKIPPED_STRICT_RANGE
                fetchState == EpisodeFetchState.TIMEOUT || fetchState == EpisodeFetchState.ERROR -> EpisodePlanStatus.LOAD_FAILED
                else -> EpisodePlanStatus.NO_DOWNLOADABLE_SOURCE
            }

            val familyNote = when {
                ch.differentSource -> "different source"
                !summary.dominantFamily.isNullOrBlank() && chosenStream != null -> "Group [${summary.dominantFamily}]"
                else -> null
            }

            BatchEpisodePlan(
                episode = ep,
                chosenStream = chosenStream,
                allCandidates = downloadable,
                status = status,
                reason = ch.skipReason ?: ch.whyPicked,
                sizeBytes = ch.sizeBytes,
                isInRange = chosenStream != null && !ch.outsideRange,
                qualityWarning = ch.qualityWarning,
                sourceFamilyNote = familyNote,
                inRangeCount = inCnt,
                outRangeCount = outCnt,
                sourceType = ch.sourceType,
                isUnknownSize = ch.unknownSize,
            )
        }

        val combinedWarning = listOfNotNull(
            summary.spaceWarning,
            summary.sizeVarianceMessage,
        ).joinToString(" • ").takeIf { it.isNotBlank() }

        return BatchPlanResult(
            items = mappedPlans,
            totalEstimatedBytes = summary.totalEstimatedBytes,
            inRangeCount = summary.inRangeCount,
            outRangeCount = summary.outRangeCount,
            skippedCount = summary.skippedCount,
            sizeVarianceWarning = summary.sizeVarianceWarning || summary.insufficientSpace,
            warningMessage = combinedWarning,
            nextBestQuality = summary.nextBestQuality,
        )
    }
}
