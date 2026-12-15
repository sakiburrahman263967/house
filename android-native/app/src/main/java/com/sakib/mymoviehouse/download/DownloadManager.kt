package com.sakib.mymoviehouse.download

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.download.db.DownloadDatabase
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

data class DeviceStorageInfo(
    val totalBytes: Long,
    val freeBytes: Long,
    val usedByDownloadsBytes: Long,
    val locationLabel: String = "Phone storage",
)

data class NetworkSpeedStats(
    val wifiSpeedBps: Long = 0L,
    val cellularSpeedBps: Long = 0L,
    val fallbackWifiOnly: Boolean = false,
)

data class SkippedBatchItem(
    val episode: Episode,
    val epTag: String,
    val reason: String,
)

data class BatchEnqueueSummary(
    val seriesTitle: String,
    val totalSelected: Int,
    val startedCount: Int,
    val skippedItems: List<SkippedBatchItem>,
    val targetQuality: String,
    val targetLanguage: String,
    val sizeRangeSpec: SizeRangeReducer.SizeRangeSpec,
    val saveLocationType: SaveLocationType?,
    val saveTreeUri: String?,
    val posterUrl: String?,
    val meta: Meta?,
    val repositoryRef: HomeRepository?,
    val verifyFn: (suspend (ResolvedStream, Episode) -> ResolvedStream?)?,
    val timestampMs: Long = System.currentTimeMillis(),
)

object DownloadManager {

    /**
     * Application-lifetime scope so batch fetching & enqueuing survives closing sheets/DetailScreen.
     */
    val appScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val downloadScope: CoroutineScope get() = appScope
    private val scope = appScope

    private val reservedTargetPaths = mutableSetOf<String>()

    private val _speedMap = MutableStateFlow<Map<String, Long>>(emptyMap())
    val speedMap: StateFlow<Map<String, Long>> = _speedMap.asStateFlow()

    private val _networkSpeedMap = MutableStateFlow<Map<String, NetworkSpeedStats>>(emptyMap())
    val networkSpeedMap: StateFlow<Map<String, NetworkSpeedStats>> = _networkSpeedMap.asStateFlow()

    private val _connectionsMap = MutableStateFlow<Map<String, Int>>(emptyMap())
    val connectionsMap: StateFlow<Map<String, Int>> = _connectionsMap.asStateFlow()

    private val _moveProgressMap = MutableStateFlow<Map<String, Int>>(emptyMap())
    val moveProgressMap: StateFlow<Map<String, Int>> = _moveProgressMap.asStateFlow()

    private val _batchResult = MutableStateFlow<BatchEnqueueSummary?>(null)
    val batchResult: StateFlow<BatchEnqueueSummary?> = _batchResult.asStateFlow()

    private val _locationUnavailableBanner = MutableStateFlow<String?>(null)
    val locationUnavailableBanner: StateFlow<String?> = _locationUnavailableBanner.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    val aggregateSpeedBps: StateFlow<Long> = _speedMap
        .map { map -> map.values.sum() }
        .stateIn(scope, SharingStarted.Eagerly, 0L)

    fun dismissBatchResult() {
        _batchResult.value = null
    }

    fun markStorageUnavailableCleared() {
        _locationUnavailableBanner.value = null
    }

    fun notifyLocationError(reason: String) {
        _locationUnavailableBanner.value = reason
        _snackbarEvents.tryEmit(reason)
    }

    fun emitSnackbar(message: String) {
        if (message.isNotBlank()) {
            _snackbarEvents.tryEmit(message)
        }
    }

    fun updateMoveProgress(itemId: String, pct: Int) {
        val current = _moveProgressMap.value.toMutableMap()
        current[itemId] = pct.coerceIn(0, 100)
        _moveProgressMap.value = current
    }

    fun clearMoveProgress(itemId: String) {
        val current = _moveProgressMap.value.toMutableMap()
        current.remove(itemId)
        _moveProgressMap.value = current
    }

    fun getDownloadDir(context: Context): File {
        val resolved = StorageVolumeHelper.resolveCurrentLocation(context)
        val dir = when (resolved) {
            is ResolvedSaveLocation.Available -> resolved.stagingDir
            is ResolvedSaveLocation.Unavailable -> resolved.fallbackPrimary?.stagingDir
                ?: File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "MMH_Downloads")
        }
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun updateProgress(
        itemId: String,
        speedBps: Long,
        activeConns: Int,
        wifiSpeedBps: Long = 0L,
        cellularSpeedBps: Long = 0L,
        fallbackWifiOnly: Boolean = false,
    ) {
        val currentSpeed = _speedMap.value.toMutableMap()
        currentSpeed[itemId] = speedBps
        _speedMap.value = currentSpeed

        val currentNetSpeed = _networkSpeedMap.value.toMutableMap()
        currentNetSpeed[itemId] = NetworkSpeedStats(
            wifiSpeedBps = wifiSpeedBps,
            cellularSpeedBps = cellularSpeedBps,
            fallbackWifiOnly = fallbackWifiOnly,
        )
        _networkSpeedMap.value = currentNetSpeed

        val currentConns = _connectionsMap.value.toMutableMap()
        currentConns[itemId] = activeConns
        _connectionsMap.value = currentConns
    }

    fun clearProgress(itemId: String) {
        val currentSpeed = _speedMap.value.toMutableMap()
        currentSpeed.remove(itemId)
        _speedMap.value = currentSpeed

        val currentNetSpeed = _networkSpeedMap.value.toMutableMap()
        currentNetSpeed.remove(itemId)
        _networkSpeedMap.value = currentNetSpeed

        val currentConns = _connectionsMap.value.toMutableMap()
        currentConns.remove(itemId)
        _connectionsMap.value = currentConns

        clearMoveProgress(itemId)
    }

    fun observeAllDownloads(context: Context): Flow<List<DownloadItemEntity>> {
        return DownloadDatabase.getInstance(context).downloadDao().getAllDownloads()
    }

    fun observeActiveDownloads(context: Context): Flow<List<DownloadItemEntity>> {
        return DownloadDatabase.getInstance(context).downloadDao().getActiveDownloads()
    }

    fun observeCompletedDownloads(context: Context): Flow<List<DownloadItemEntity>> {
        return DownloadDatabase.getInstance(context).downloadDao().getCompletedDownloads()
    }

    fun observeSegments(context: Context, downloadId: String): Flow<List<DownloadSegmentEntity>> {
        return DownloadDatabase.getInstance(context).downloadDao().observeSegmentsForDownload(downloadId)
    }

    fun enqueueDownload(context: Context, item: DownloadItemEntity) {
        val appCtx = context.applicationContext
        val cleanUrl = item.streamUrl.trim()
        AppLogger.dl("series-dl: hop=4 enqueueDownload id=${item.id} title=${item.title} host=${AppLogger.maskUrl(cleanUrl)}")
        scope.launch {
            try {
                val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
                val invalidReason = when {
                    !cleanUrl.startsWith("http://", ignoreCase = true) &&
                        !cleanUrl.startsWith("https://", ignoreCase = true) ->
                        "Not a direct HTTP/HTTPS media link"
                    else -> null
                }
                if (invalidReason != null) {
                    AppLogger.dlWarn("enqueueDownload failed validation id=${item.id}: $invalidReason")
                    dao.insertOrUpdateDownload(
                        item.copy(
                            status = DownloadStatus.FAILED,
                            errorMessage = invalidReason,
                            containerFormat = item.containerFormat.ifBlank { MediaContainer.UNKNOWN.formatLabel },
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                    emitSnackbar("${item.title}: $invalidReason")
                    return@launch
                }

                // Location check (never silently falls back)
                val itemLocType = SaveLocationType.fromPref(item.saveLocationType)
                val resolvedLoc = StorageVolumeHelper.resolveCurrentLocation(
                    context = appCtx,
                    typeOverride = itemLocType,
                    treeUriOverride = item.saveTreeUri,
                )
                if (resolvedLoc is ResolvedSaveLocation.Unavailable) {
                    AppLogger.dlWarn("enqueueDownload location unavailable id=${item.id}: ${resolvedLoc.reason}")
                    dao.insertOrUpdateDownload(
                        item.copy(
                            status = DownloadStatus.FAILED,
                            errorMessage = resolvedLoc.reason,
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                    notifyLocationError(resolvedLoc.reason)
                    return@launch
                }

                val avail = resolvedLoc as ResolvedSaveLocation.Available
                val spaceErr = StorageVolumeHelper.checkFreeSpaceForDownload(avail, item.totalBytes)
                if (spaceErr != null) {
                    AppLogger.dlWarn("enqueueDownload insufficient space id=${item.id}: $spaceErr")
                    dao.insertOrUpdateDownload(
                        item.copy(
                            status = DownloadStatus.FAILED,
                            errorMessage = spaceErr,
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                    emitSnackbar(spaceErr)
                    return@launch
                }

                val normalizedType = if (item.type.equals("tv", ignoreCase = true)) "series" else item.type
                dao.insertOrUpdateDownload(
                    item.copy(
                        type = normalizedType,
                        streamUrl = cleanUrl,
                        status = DownloadStatus.QUEUED,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                AppLogger.dl("series-dl: hop=5 room_insert id=${item.id} loc=${avail.type} host=${AppLogger.maskUrl(cleanUrl)}")
                DownloadService.startDownload(appCtx, item.id)
                emitSnackbar("Queued: ${item.episodeLabel?.takeIf { it.isNotBlank() } ?: item.title}")
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: e.javaClass.simpleName
                AppLogger.dlError("enqueueDownload exception id=${item.id}: $msg", e)
                emitSnackbar("Download error: $msg")
            }
        }
    }

    fun enqueueBatch(
        context: Context,
        episodes: List<Episode>,
        meta: Meta?,
        seriesTitle: String,
        repository: HomeRepository,
        targetQuality: String,
        targetLanguage: String,
        sizeRangeSpec: SizeRangeReducer.SizeRangeSpec,
        initialStreamsByEp: Map<String, List<ResolvedStream>> = emptyMap(),
        initialFetchStates: Map<String, EpisodeFetchInfo> = emptyMap(),
        saveLocationType: SaveLocationType? = null,
        saveTreeUri: String? = null,
        verifyFn: (suspend (ResolvedStream, Episode) -> ResolvedStream?)? = null,
    ) = enqueueBatchInAppScope(
        context = context,
        episodes = episodes,
        meta = meta,
        seriesTitle = seriesTitle,
        repository = repository,
        targetQuality = targetQuality,
        targetLanguage = targetLanguage,
        sizeRangeSpec = sizeRangeSpec,
        initialStreamsByEp = initialStreamsByEp,
        initialFetchStates = initialFetchStates,
        saveLocationType = saveLocationType,
        saveTreeUri = saveTreeUri,
        verifyFn = verifyFn,
    )

    /**
     * Application-scoped batch download launcher for ALL ticked episodes.
     * Continues fetching any still-loading episodes even after sheet/screen closes, validates each stream,
     * checks chosen save location & free space, inserts ALL queued rows atomically BEFORE starting DownloadService,
     * and surfaces a detailed result summary in both snackbar and Downloads "Batch result" card.
     */
    fun enqueueBatchInAppScope(
        context: Context,
        episodes: List<Episode>,
        meta: Meta?,
        seriesTitle: String,
        repository: HomeRepository,
        targetQuality: String,
        targetLanguage: String,
        sizeRangeSpec: SizeRangeReducer.SizeRangeSpec,
        initialStreamsByEp: Map<String, List<ResolvedStream>> = emptyMap(),
        initialFetchStates: Map<String, EpisodeFetchInfo> = emptyMap(),
        saveLocationType: SaveLocationType? = null,
        saveTreeUri: String? = null,
        verifyFn: (suspend (ResolvedStream, Episode) -> ResolvedStream?)? = null,
    ) {
        if (episodes.isEmpty()) {
            emitSnackbar("No episodes selected for download")
            return
        }
        val appCtx = context.applicationContext
        val posterFallback = meta?.poster

        appScope.launch {
            AppLogger.dl(
                "series-dl: hop=2 enqueueBatchInAppScope title='$seriesTitle' selected=${episodes.size} " +
                    "q=$targetQuality lang=$targetLanguage range=${String.format(Locale.US, "%.1f-%.1f", sizeRangeSpec.minGb, sizeRangeSpec.maxGb)}GB " +
                    "strict=${sizeRangeSpec.strictSize} limit=${sizeRangeSpec.limitEnabled}",
            )

            // 1. Verify chosen save location (never silent fallback)
            val resolvedLoc = StorageVolumeHelper.resolveCurrentLocation(
                context = appCtx,
                typeOverride = saveLocationType,
                treeUriOverride = saveTreeUri,
            )
            if (resolvedLoc is ResolvedSaveLocation.Unavailable) {
                val skipped = episodes.map { ep ->
                    SkippedBatchItem(ep, "S${ep.seasonNumber}E${ep.episodeNumber}", resolvedLoc.reason)
                }
                _batchResult.value = BatchEnqueueSummary(
                    seriesTitle = seriesTitle,
                    totalSelected = episodes.size,
                    startedCount = 0,
                    skippedItems = skipped,
                    targetQuality = targetQuality,
                    targetLanguage = targetLanguage,
                    sizeRangeSpec = sizeRangeSpec,
                    saveLocationType = saveLocationType,
                    saveTreeUri = saveTreeUri,
                    posterUrl = posterFallback,
                    meta = meta,
                    repositoryRef = repository,
                    verifyFn = verifyFn,
                )
                notifyLocationError(resolvedLoc.reason)
                AppLogger.dlWarn("batch: selected=${episodes.size} planned=0 skipped=${episodes.size}(location_unavailable) enqueued=0")
                return@launch
            }
            val availLoc = resolvedLoc as ResolvedSaveLocation.Available

            // 2. Finish fetching any episodes that were still loading, waiting slow addons, or unfetched
            val mergedStreams = initialStreamsByEp.toMutableMap()
            val mergedStates = initialFetchStates.toMutableMap()
            val pendingEps = episodes.filter { ep ->
                val st = mergedStates[ep.id]?.state
                st == null ||
                    st == EpisodeFetchState.IDLE ||
                    st == EpisodeFetchState.LOADING ||
                    st == EpisodeFetchState.WAITING_SLOW
            }
            if (pendingEps.isNotEmpty()) {
                AppLogger.dl("series-dl: hop=2 finishing background fetch for ${pendingEps.size}/${episodes.size} pending episodes")
                emitSnackbar("Preparing ${episodes.size} episodes (finding ${pendingEps.size} remaining sources)...")
                val fetchedStates = BatchPlanner.fetchSourcesWithStatus(
                    episodes = pendingEps,
                    meta = meta,
                    repository = repository,
                    concurrency = 3,
                    timeoutMs = 25_000L,
                    slowThresholdMs = 8_000L,
                )
                fetchedStates.forEach { (epId, info) ->
                    mergedStates[epId] = info
                    mergedStreams[epId] = info.streams
                }
            }

            // 3. Plan batch using unified BatchPlanner / BatchSelectionPlanner
            val batchRange = BatchPlanner.SizeRange(sizeRangeSpec.minGb, sizeRangeSpec.maxGb)
            val plan = BatchPlanner.planBatch(
                episodes = episodes,
                streamsByEpisodeId = mergedStreams,
                targetQuality = targetQuality,
                targetLanguage = targetLanguage,
                sizeRange = batchRange,
                strictSize = sizeRangeSpec.strictSize,
                limitEnabled = sizeRangeSpec.limitEnabled,
                fetchStates = mergedStates,
                freeSpaceBytes = availLoc.freeBytes,
            )

            // 4. Verify stale-cache streams & build entities with collision-free target paths
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            val existingDbPaths = runCatching { dao.getKnownTargetPaths().toMutableSet() }.getOrDefault(mutableSetOf())
            val queuedItems = mutableListOf<DownloadItemEntity>()
            val skippedList = mutableListOf<SkippedBatchItem>()

            for (epPlan in plan.items) {
                val ep = epPlan.episode
                val epTag = "S${ep.seasonNumber}E${ep.episodeNumber}"
                val candidate = epPlan.chosenStream
                if (candidate == null) {
                    skippedList.add(SkippedBatchItem(ep, epTag, epPlan.reason))
                    AppLogger.dlWarn("batch-item: ep=$epTag state=skipped reason=${epPlan.reason}")
                    continue
                }

                val verifiedStream = try {
                    if (verifyFn != null && candidate.fromStaleCache) {
                        verifyFn.invoke(candidate, ep)
                    } else {
                        candidate
                    }
                } catch (e: Exception) {
                    AppLogger.dlWarn("series-dl: verifyStreamBeforeStart threw for $epTag: ${e.message}")
                    null
                }

                if (verifiedStream == null) {
                    val reason = "Cached stream unavailable or expired"
                    skippedList.add(SkippedBatchItem(ep, epTag, reason))
                    AppLogger.dlWarn("batch-item: ep=$epTag state=skipped reason=$reason")
                    continue
                }

                // Stage 15: embed/page candidates are resolved to a direct
                // media URL before enqueueing. A hidden WebView needs the
                // app in the foreground, so while backgrounded the episode
                // pauses with a visible state and continues on return.
                val resolvedStream = if (verifiedStream.isEmbed) {
                    val isForeground = runCatching {
                        val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                        am?.appTasks?.firstOrNull()?.taskInfo?.isRunning == true
                    }.getOrDefault(true)
                    if (com.sakib.mymoviehouse.embed.BatchResolveGate.mustWaitForForeground(true, isForeground)) {
                        val reason = com.sakib.mymoviehouse.embed.BatchResolveGate.WAITING_LABEL
                        skippedList.add(SkippedBatchItem(ep, epTag, reason))
                        AppLogger.dlWarn("batch-item: ep=$epTag state=paused reason=$reason")
                        continue
                    }
                    val embedResult = com.sakib.mymoviehouse.embed.resolveStreamEmbed(appCtx, verifiedStream)
                    embedResult.getOrNull() ?: run {
                        val failure = (embedResult.exceptionOrNull() as? com.sakib.mymoviehouse.embed.ResolveFailureException)?.failure
                        val reason = failure?.let { com.sakib.mymoviehouse.embed.EmbedHideRule.userMessage(it) }
                            ?: "Could not resolve embed source"
                        skippedList.add(SkippedBatchItem(ep, epTag, reason))
                        AppLogger.dlWarn("batch-item: ep=$epTag state=skipped reason=$reason")
                        continue
                    }
                } else {
                    verifiedStream
                }

                val url = resolvedStream.playableUrl.trim()
                val badUrlReason = when {
                    !url.startsWith("http://", true) && !url.startsWith("https://", true) ->
                        "Not a direct HTTP/HTTPS link"
                    url.contains(".m3u8", true) || resolvedStream.isHls || resolvedStream.isEmbed ->
                        "No downloadable source (only embed/HLS)"
                    else -> null
                }
                if (badUrlReason != null) {
                    skippedList.add(SkippedBatchItem(ep, epTag, badUrlReason))
                    AppLogger.dlWarn("batch-item: ep=$epTag state=skipped reason=$badUrlReason")
                    continue
                }

                val entity = buildDownloadItem(
                    context = appCtx,
                    stream = resolvedStream,
                    title = seriesTitle,
                    type = "series",
                    posterUrl = ep.stillPath ?: posterFallback,
                    seasonNumber = ep.seasonNumber,
                    episodeNumber = ep.episodeNumber,
                    episodeLabel = "S${ep.seasonNumber}E${ep.episodeNumber} ${ep.name.ifBlank { "Episode ${ep.episodeNumber}" }}",
                    extraExistingPaths = existingDbPaths,
                    resolvedLoc = availLoc,
                )
                existingDbPaths.add(entity.targetFilePath)
                queuedItems.add(entity)
                AppLogger.dl(
                    "batch-item: ep=$epTag state=queued reason=${epPlan.reason} id=${entity.id} " +
                        "host=${AppLogger.maskUrl(url)} loc=${availLoc.type}",
                )
            }

            // 5. Free-space pre-check for total batch against CHOSEN location
            val totalNeededBytes = queuedItems.sumOf { if (it.totalBytes > 0L) it.totalBytes else 0L }
            val batchSpaceErr = StorageVolumeHelper.checkFreeSpaceForDownload(availLoc, totalNeededBytes)
            if (batchSpaceErr != null && queuedItems.isNotEmpty()) {
                val allSkipped = queuedItems.map { item ->
                    val ep = episodes.firstOrNull {
                        it.seasonNumber == item.seasonNumber && it.episodeNumber == item.episodeNumber
                    } ?: Episode(id = item.id, episodeNumber = item.episodeNumber ?: 0, seasonNumber = item.seasonNumber ?: 1, name = item.title)
                    SkippedBatchItem(ep, "S${item.seasonNumber ?: 1}E${item.episodeNumber ?: 0}", batchSpaceErr)
                } + skippedList
                _batchResult.value = BatchEnqueueSummary(
                    seriesTitle = seriesTitle,
                    totalSelected = episodes.size,
                    startedCount = 0,
                    skippedItems = allSkipped,
                    targetQuality = targetQuality,
                    targetLanguage = targetLanguage,
                    sizeRangeSpec = sizeRangeSpec,
                    saveLocationType = availLoc.type,
                    saveTreeUri = availLoc.treeUriString,
                    posterUrl = posterFallback,
                    meta = meta,
                    repositoryRef = repository,
                    verifyFn = verifyFn,
                )
                emitSnackbar(batchSpaceErr)
                AppLogger.dlWarn("batch: selected=${episodes.size} planned=${queuedItems.size} skipped=${allSkipped.size}(insufficient_space) enqueued=0")
                return@launch
            }

            // 6. Atomic Room batch insert BEFORE starting DownloadService (fixes multi-slot empty dequeue race!)
            if (queuedItems.isNotEmpty()) {
                dao.insertDownloads(queuedItems)
                AppLogger.dl("series-dl: hop=5 room_insert batch count=${queuedItems.size} -> starting DownloadService")
                DownloadService.startDownload(appCtx, queuedItems.first().id)
            }

            val reasonsCompact = skippedList.take(3).joinToString("; ") { "${it.epTag} ${it.reason}" }
            AppLogger.dl(
                "batch: selected=${episodes.size} planned=${plan.items.count { it.chosenStream != null }} " +
                    "skipped=${skippedList.size}($reasonsCompact) enqueued=${queuedItems.size}",
            )

            _batchResult.value = BatchEnqueueSummary(
                seriesTitle = seriesTitle,
                totalSelected = episodes.size,
                startedCount = queuedItems.size,
                skippedItems = skippedList,
                targetQuality = targetQuality,
                targetLanguage = targetLanguage,
                sizeRangeSpec = sizeRangeSpec,
                saveLocationType = availLoc.type,
                saveTreeUri = availLoc.treeUriString,
                posterUrl = posterFallback,
                meta = meta,
                repositoryRef = repository,
                verifyFn = verifyFn,
            )

            val summaryMsg = buildString {
                append("Started ${queuedItems.size} of ${episodes.size} episodes")
                if (skippedList.isNotEmpty()) {
                    val firstTwo = skippedList.take(2).joinToString(", ") { "${it.epTag} ${it.reason}" }
                    val more = if (skippedList.size > 2) " (+${skippedList.size - 2} more)" else ""
                    append(". ${skippedList.size} skipped: $firstTwo$more")
                }
            }
            emitSnackbar(summaryMsg)
        }
    }

    fun retrySkippedBatchItems(context: Context) {
        val current = _batchResult.value ?: return
        val repo = current.repositoryRef ?: return
        if (current.skippedItems.isEmpty()) return
        val epsToRetry = current.skippedItems.map { it.episode }
        enqueueBatchInAppScope(
            context = context,
            episodes = epsToRetry,
            meta = current.meta,
            seriesTitle = current.seriesTitle,
            repository = repo,
            targetQuality = current.targetQuality,
            targetLanguage = current.targetLanguage,
            sizeRangeSpec = current.sizeRangeSpec,
            saveLocationType = current.saveLocationType,
            saveTreeUri = current.saveTreeUri,
            verifyFn = current.verifyFn,
        )
    }

    fun pauseDownload(context: Context, downloadId: String) {
        val appCtx = context.applicationContext
        AppLogger.dl("pauseDownload id=$downloadId")
        scope.launch {
            clearProgress(downloadId)
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            dao.updateStatus(downloadId, DownloadStatus.PAUSED)
            if (DownloadService.isServiceRunning()) {
                DownloadService.pauseDownload(appCtx, downloadId)
            }
        }
    }

    fun resumeDownload(context: Context, downloadId: String) {
        val appCtx = context.applicationContext
        AppLogger.dl("resumeDownload id=$downloadId")
        scope.launch {
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            dao.clearError(downloadId)
            dao.updateStatus(downloadId, DownloadStatus.QUEUED)
            DownloadService.resumeDownload(appCtx, downloadId)
        }
    }

    /**
     * Explicit Retry action for FAILED items:
     * Re-resolves expired/HTML/AzNude page URLs if needed, clears stale corrupted part files
     * ONLY after invalidation so fresh download starts cleanly without deleting the Room row,
     * and re-queues in DownloadService.
     */
    fun retryDownloadItem(context: Context, item: DownloadItemEntity) {
        val appCtx = context.applicationContext
        scope.launch {
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            val currentItem = dao.getDownloadById(item.id) ?: item
            val failedFormat = currentItem.containerFormat.uppercase(Locale.US)
            val errLower = currentItem.errorMessage.orEmpty().lowercase(Locale.US)
            val isMoveOnlyFailure = errLower.contains("move to chosen folder failed")
            val shouldResetPart = !isMoveOnlyFailure && (
                !currentItem.mediaValidated ||
                    failedFormat in setOf("HTML", "JSON", "TEXT", "HLS", "DASH", "UNKNOWN") ||
                    errLower.contains("not a valid video") ||
                    errLower.contains("page, not a video") ||
                    errLower.contains("mdat missing") ||
                    errLower.contains("moov missing") ||
                    errLower.contains("corrupt") ||
                    errLower.contains("zeroed") ||
                    errLower.contains("0s duration") ||
                    errLower.contains("incomplete")
                )

            if (shouldResetPart) {
                runCatching {
                    val target = File(currentItem.targetFilePath)
                    if (target.exists()) target.delete()
                }
                runCatching {
                    val part = File(currentItem.partFilePath)
                    if (part.exists()) {
                        java.io.RandomAccessFile(part, "rw").use { it.setLength(0L) }
                    }
                }
                runCatching { dao.deleteSegmentsForDownload(currentItem.id) }
                runCatching { dao.updateProgress(currentItem.id, 0L) }
            }

            var updatedUrl = currentItem.streamUrl
            val origUrl = currentItem.originalUrl.trim()
            if (origUrl.contains("aznude.com", ignoreCase = true) &&
                origUrl.contains(".html", ignoreCase = true)
            ) {
                emitSnackbar("Re-resolving source link for ${currentItem.title}...")
                val fresh = runCatching {
                    HomeRepository().resolveAzNudeClipStreams(origUrl)
                        .mapNotNull { StreamUrlResolver.resolve(it) }
                        .filter { it.isPlayable && !it.isEmbed }
                        .sortedByDescending { if (!it.isHls) 1 else 0 }
                        .firstOrNull()
                }.getOrNull()
                if (fresh != null) {
                    updatedUrl = fresh.playableUrl
                }
            } else if (failedFormat == "HTML" || errLower.contains("page, not a video") || errLower.contains("403") || errLower.contains("410")) {
                val headers = runCatching {
                    val t = object : com.google.gson.reflect.TypeToken<Map<String, String>>() {}.type
                    com.google.gson.Gson().fromJson<Map<String, String>>(currentItem.headersJson, t) ?: emptyMap()
                }.getOrDefault(emptyMap())
                val extracted = runCatching {
                    HlsMediaDownloader.fetchHtmlAndExtractMediaUrl(
                        com.sakib.mymoviehouse.data.remote.HttpClients.standardClient,
                        origUrl.ifBlank { currentItem.streamUrl },
                        headers,
                    )
                }.getOrNull()
                if (!extracted.isNullOrBlank()) {
                    updatedUrl = extracted
                }
            }

            dao.updateRetrySource(currentItem.id, updatedUrl)
            DownloadService.resumeDownload(appCtx, currentItem.id)
            emitSnackbar("Retrying ${currentItem.title}")
        }
    }

    fun cancelDownload(context: Context, downloadId: String, deleteFiles: Boolean = true) {
        val appCtx = context.applicationContext
        scope.launch {
            clearProgress(downloadId)
            if (DownloadService.isServiceRunning()) {
                DownloadService.cancelDownload(appCtx, downloadId)
                kotlinx.coroutines.delay(150)
            }
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            val item = dao.getDownloadById(downloadId)
            if (item != null) {
                synchronized(reservedTargetPaths) {
                    reservedTargetPaths.remove(item.targetFilePath)
                }
                if (deleteFiles) {
                    StorageVolumeHelper.deleteStoredMedia(appCtx, item)
                }
            }
            dao.deleteDownload(downloadId)
        }
    }

    fun deleteDownload(context: Context, downloadId: String, deleteFiles: Boolean = true) {
        cancelDownload(context, downloadId, deleteFiles)
    }

    suspend fun bulkDeleteDownloads(
        context: Context,
        ids: Set<String>,
        deleteFiles: Boolean = true,
    ): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        val serviceRunning = DownloadService.isServiceRunning()
        ids.forEach { id ->
            clearProgress(id)
            if (serviceRunning) {
                DownloadService.cancelDownload(appCtx, id)
            }
        }
        if (serviceRunning) {
            kotlinx.coroutines.delay(150)
        }
        val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
        var deletedCount = 0
        ids.forEach { id ->
            val item = dao.getDownloadById(id)
            if (item != null) {
                synchronized(reservedTargetPaths) {
                    reservedTargetPaths.remove(item.targetFilePath)
                }
                if (deleteFiles) {
                    StorageVolumeHelper.deleteStoredMedia(appCtx, item)
                }
                dao.deleteDownload(id)
                deletedCount++
            }
        }
        if (deletedCount > 0) {
            emitSnackbar("Deleted $deletedCount download(s)")
        }
        deletedCount
    }

    fun startManualStreamDownload(
        context: Context,
        rawUrl: String,
        title: String? = null,
        referer: String? = null,
        isHls: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Result<DownloadItemEntity> {
        val cleanUrl = rawUrl.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return Result.failure(IllegalArgumentException("Enter a valid http:// or https:// stream URL"))
        }
        val effectiveHls = isHls || cleanUrl.contains(".m3u8", ignoreCase = true)
        val cleanReferer = referer?.trim()?.takeIf { it.isNotBlank() }
        val headersMap = buildMap {
            extraHeaders.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) put(k, v)
            }
            if (cleanReferer != null && keys.none { it.equals("Referer", ignoreCase = true) }) {
                put("Referer", cleanReferer)
            }
        }
        val fallbackName = runCatching {
            android.net.Uri.parse(cleanUrl).lastPathSegment
                ?.substringBefore('?')
                ?.substringBeforeLast('.')
                ?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "Manual Stream"
        val resolvedTitle = title?.trim()?.takeIf { it.isNotBlank() } ?: fallbackName
        val stream = ResolvedStream(
            playableUrl = cleanUrl,
            rawUrl = cleanUrl,
            headers = headersMap,
            preferMpv = effectiveHls || cleanUrl.contains(".mkv", ignoreCase = true),
            isHls = effectiveHls,
            serverLabel = if (effectiveHls) "Manual HLS URL" else "Manual URL",
            qualityBadge = if (effectiveHls) "HLS" else "HD",
            addonLabel = "Manual URL",
        )
        val item = buildDownloadItem(
            context = context,
            stream = stream,
            title = resolvedTitle,
            type = "movie",
            posterUrl = null,
            forceUniqueFilename = true,
            originalPageUrl = cleanUrl,
        )
        enqueueDownload(context, item)
        return Result.success(item)
    }

    fun saveDataUrlDownload(
        context: Context,
        dataUrl: String,
        title: String? = null,
        mimeType: String = "",
        pageUrl: String? = null,
    ) {
        val appCtx = context.applicationContext
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        scope.launch {
            try {
                val raw = dataUrl.trim()
                if (!raw.startsWith("data:", ignoreCase = true)) {
                    mainHandler.post {
                        android.widget.Toast.makeText(appCtx, "Unsupported blob/data payload", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val commaIdx = raw.indexOf(',')
                if (commaIdx <= 5) {
                    mainHandler.post {
                        android.widget.Toast.makeText(appCtx, "Empty browser file data", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val headerMeta = raw.substring(5, commaIdx)
                val payload = raw.substring(commaIdx + 1)
                val isBase64 = headerMeta.contains(";base64", ignoreCase = true)
                val parsedMime = headerMeta.substringBefore(';').trim().ifBlank { mimeType.trim() }
                val bytes = if (isBase64) {
                    android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
                } else {
                    java.net.URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
                }
                if (bytes.isEmpty()) {
                    mainHandler.post {
                        android.widget.Toast.makeText(appCtx, "Downloaded file was empty", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val ext = when (parsedMime.lowercase(Locale.US)) {
                    "video/mp4" -> ".mp4"
                    "video/x-matroska" -> ".mkv"
                    "video/webm" -> ".webm"
                    "video/quicktime" -> ".mov"
                    "audio/mpeg", "audio/mp3" -> ".mp3"
                    "audio/mp4", "audio/aac" -> ".m4a"
                    "application/pdf" -> ".pdf"
                    "application/vnd.android.package-archive" -> ".apk"
                    "application/zip" -> ".zip"
                    "image/png" -> ".png"
                    "image/jpeg", "image/jpg" -> ".jpg"
                    "image/webp" -> ".webp"
                    else -> {
                        val rawExt = title?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.US).orEmpty()
                        if (rawExt in setOf("mp4", "mkv", "webm", "mov", "avi", "mp3", "m4a", "pdf", "apk", "zip", "png", "jpg", "jpeg", "webp")) {
                            ".$rawExt"
                        } else ".mp4"
                    }
                }

                val rawTitle = title?.trim()?.takeIf { it.isNotBlank() } ?: "Browser_Download"
                val baseName = DownloadEngine.cleanFilename(rawTitle.substringBeforeLast('.')).ifBlank { "Browser_Download" }
                val dir = getDownloadDir(appCtx)
                if (!dir.exists()) dir.mkdirs()
                val shortId = UUID.randomUUID().toString().take(6)
                var outFile = File(dir, "$baseName$ext")
                if (outFile.exists()) {
                    outFile = File(dir, "${baseName}_$shortId$ext")
                }
                outFile.writeBytes(bytes)

                val itemId = UUID.randomUUID().toString()
                val entity = DownloadItemEntity(
                    id = itemId,
                    title = rawTitle,
                    type = "movie",
                    streamUrl = pageUrl?.takeIf { it.isNotBlank() } ?: "blob://local/$baseName$ext",
                    originalUrl = pageUrl?.takeIf { it.isNotBlank() } ?: raw.take(200),
                    quality = "BLOB",
                    language = "",
                    targetFilePath = outFile.absolutePath,
                    partFilePath = "${outFile.absolutePath}.part",
                    totalBytes = bytes.size.toLong(),
                    downloadedBytes = bytes.size.toLong(),
                    acceptRanges = false,
                    status = DownloadStatus.COMPLETED,
                    sourceName = "Mr Naughty Browser",
                    hostName = pageUrl?.let { DownloadEngine.maskHostName(it) } ?: "Browser",
                    connectionCount = 1,
                    finalPath = outFile.absolutePath,
                    containerFormat = ext.removePrefix(".").uppercase(Locale.US),
                    mediaValidated = !parsedMime.startsWith("text/html", ignoreCase = true),
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                )
                DownloadDatabase.getInstance(appCtx).downloadDao().insertOrUpdateDownload(entity)
                runCatching {
                    android.media.MediaScannerConnection.scanFile(appCtx, arrayOf(outFile.absolutePath), arrayOf(parsedMime.ifBlank { "*/*" }), null)
                }
                emitSnackbar("Saved: $rawTitle")
                mainHandler.post {
                    android.widget.Toast.makeText(appCtx, "Download saved: $rawTitle", android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Failed to save browser download"
                AppLogger.dlError("saveDataUrlDownload failed: $msg", e)
                mainHandler.post {
                    android.widget.Toast.makeText(appCtx, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun pauseAll(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            _speedMap.value = emptyMap()
            _networkSpeedMap.value = emptyMap()
            _connectionsMap.value = emptyMap()
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            val active = dao.getActiveDownloads().firstOrNull() ?: emptyList()
            active.forEach {
                if (it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.QUEUED ||
                    it.status == DownloadStatus.PROBING
                ) {
                    dao.updateStatus(it.id, DownloadStatus.PAUSED)
                }
            }
            if (DownloadService.isServiceRunning()) {
                DownloadService.pauseAll(appCtx)
            }
        }
    }

    fun resumeAll(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            DownloadService.resumeAll(appCtx)
        }
    }

    fun retryFailed(context: Context) {
        val appCtx = context.applicationContext
        scope.launch {
            val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
            val failedItems = (dao.getAllDownloads().firstOrNull() ?: emptyList())
                .filter { it.status == DownloadStatus.FAILED }
            failedItems.forEach { item ->
                retryDownloadItem(appCtx, item)
            }
        }
    }

    fun clearWatchedOrCompleted(context: Context, deleteFiles: Boolean = false) {
        val appCtx = context.applicationContext
        scope.launch {
            if (DownloadService.isServiceRunning()) {
                DownloadService.clearCompleted(appCtx, deleteFiles)
            } else {
                val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
                val completed = dao.getCompletedDownloads().firstOrNull() ?: emptyList()
                completed.forEach { item ->
                    if (deleteFiles) {
                        StorageVolumeHelper.deleteStoredMedia(appCtx, item)
                    }
                    dao.deleteDownload(item.id)
                }
            }
        }
    }

    suspend fun getStorageInfo(context: Context): DeviceStorageInfo = withContext(Dispatchers.IO) {
        val resolved = StorageVolumeHelper.resolveCurrentLocation(context)
        val dir = when (resolved) {
            is ResolvedSaveLocation.Available -> resolved.stagingDir
            is ResolvedSaveLocation.Unavailable -> resolved.fallbackPrimary?.stagingDir ?: getDownloadDir(context)
        }
        val stat = StatFs(dir.absolutePath)
        val totalBytes = stat.blockCountLong * stat.blockSizeLong
        val freeBytes = when (resolved) {
            is ResolvedSaveLocation.Available -> resolved.freeBytes.takeIf { it > 0L } ?: (stat.availableBlocksLong * stat.blockSizeLong)
            is ResolvedSaveLocation.Unavailable -> stat.availableBlocksLong * stat.blockSizeLong
        }
        val label = when (resolved) {
            is ResolvedSaveLocation.Available -> resolved.displayLabel
            is ResolvedSaveLocation.Unavailable -> resolved.reason
        }

        var usedBytes = 0L
        dir.listFiles()?.forEach { file ->
            if (file.isFile) {
                usedBytes += file.length()
            }
        }

        DeviceStorageInfo(
            totalBytes = totalBytes,
            freeBytes = freeBytes,
            usedByDownloadsBytes = usedBytes,
            locationLabel = label,
        )
    }

    fun buildDownloadItem(
        context: Context,
        stream: ResolvedStream,
        title: String,
        type: String,
        posterUrl: String?,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        episodeLabel: String? = null,
        extraExistingPaths: Set<String> = emptySet(),
        resolvedLoc: ResolvedSaveLocation.Available? = null,
        forceUniqueFilename: Boolean = false,
        originalPageUrl: String? = null,
    ): DownloadItemEntity {
        val activeLoc = resolvedLoc ?: when (val r = StorageVolumeHelper.resolveCurrentLocation(context)) {
            is ResolvedSaveLocation.Available -> r
            is ResolvedSaveLocation.Unavailable -> r.fallbackPrimary
        }
        val downloadDir = activeLoc?.stagingDir ?: getDownloadDir(context)
        if (!downloadDir.exists()) downloadDir.mkdirs()

        val normalizedType = if (type.equals("tv", ignoreCase = true)) "series" else type
        val safeTitle = title.ifBlank { "Untitled" }
        val cleanTitle = DownloadEngine.cleanFilename(safeTitle)
        val cleanQuality = DownloadEngine.cleanFilename(stream.qualityBadge).ifBlank { "HD" }
        val cleanHost = DownloadEngine.maskHostName(stream.playableUrl)
        val itemId = UUID.randomUUID().toString()
        val shortId = itemId.take(6)
        val urlHash = shortUrlHash(stream.playableUrl)

        val fileBaseName = if (normalizedType == "series" && seasonNumber != null && episodeNumber != null) {
            "${cleanTitle}_S${seasonNumber}E${episodeNumber}_${cleanQuality}"
        } else if (forceUniqueFilename) {
            "${cleanTitle}_${cleanQuality}_$urlHash"
        } else {
            "${cleanTitle}_${cleanQuality}"
        }

        val guessedExt = MediaContainerDetector.guessInitialExtension(
            url = stream.playableUrl,
            serverLabel = stream.serverLabel,
        )
        val initialFormat = MediaContainerDetector.guessInitialExtension(
            url = stream.playableUrl,
            serverLabel = stream.serverLabel,
        ).removePrefix(".").uppercase(Locale.US)

        val targetFile = synchronized(reservedTargetPaths) {
            val defaultTarget = File(downloadDir, "$fileBaseName$guessedExt")
            val collision = defaultTarget.exists() ||
                defaultTarget.absolutePath in reservedTargetPaths ||
                defaultTarget.absolutePath in extraExistingPaths
            val chosen = if (collision) {
                File(downloadDir, "${fileBaseName}_$shortId$guessedExt")
            } else {
                defaultTarget
            }
            reservedTargetPaths.add(chosen.absolutePath)
            chosen
        }
        // Always keep .part path unique per download ID so retries or mirrors never corrupt each other
        val partFile = File(downloadDir, "${fileBaseName}_$shortId$guessedExt.part")

        val initialSize = DownloadEngine.extractStreamSizeBytes(stream)
            .takeIf { it > 0L } ?: StreamUrlResolver.parseSizeBytes(stream.sizeBadge)

        val requestedSaveType = resolvedLoc?.type ?: SaveLocationType.fromPref(PrefsStore.saveLocationType.value)
        val requestedTreeUri = if (requestedSaveType == SaveLocationType.SAF) {
            resolvedLoc?.treeUriString ?: PrefsStore.saveTreeUri.value.takeIf { it.isNotBlank() }
        } else null
        val saveType = requestedSaveType
        val treeUri = requestedTreeUri

        return DownloadItemEntity(
            id = itemId,
            title = safeTitle,
            type = normalizedType,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeLabel = episodeLabel,
            posterUrl = posterUrl,
            streamUrl = stream.playableUrl,
            originalUrl = originalPageUrl?.takeIf { it.isNotBlank() }
                ?: stream.rawUrl.ifBlank { stream.playableUrl },
            quality = stream.qualityBadge,
            language = stream.languageLabel,
            headersJson = stream.headersJson,
            targetFilePath = targetFile.absolutePath,
            partFilePath = partFile.absolutePath,
            totalBytes = if (initialSize > 0) initialSize else -1L,
            downloadedBytes = 0L,
            acceptRanges = true,
            status = DownloadStatus.QUEUED,
            sourceName = stream.addonLabel.ifBlank { stream.serverLabel.ifBlank { "Direct Source" } },
            hostName = cleanHost,
            connectionCount = PrefsStore.downloadConnections.value,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            saveLocationType = saveType.prefValue,
            saveTreeUri = treeUri,
            containerFormat = initialFormat,
        )
    }

    private fun shortUrlHash(url: String): String {
        return runCatching {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(url.trim().toByteArray(Charsets.UTF_8))
            digest.take(4).joinToString("") { "%02x".format(it) }
        }.getOrElse {
            Integer.toHexString(url.hashCode())
        }
    }

    data class InvalidDownloadEntry(
        val item: DownloadItemEntity,
        val reason: String,
    )

    data class CompletedVerifySummary(
        val checkedCount: Int,
        val invalidEntries: List<InvalidDownloadEntry>,
    )

    suspend fun verifyAllCompletedDownloads(context: Context): CompletedVerifySummary = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
        val completed = dao.getCompletedDownloads().firstOrNull() ?: emptyList()
        val invalid = mutableListOf<InvalidDownloadEntry>()
        completed.forEach { item ->
            val inspected = MediaFileInspector.inspectDownloadItem(appCtx, item)
            if (!inspected.valid) {
                val reason = inspected.failureReason ?: "Invalid or unreadable media file"
                invalid.add(InvalidDownloadEntry(item, reason))
                AppLogger.dlWarn("verify-downloads invalid id=${item.id} file=${item.targetFilePath}: $reason")
            } else {
                dao.updateMediaMetadata(
                    id = item.id,
                    targetFilePath = item.targetFilePath,
                    containerFormat = inspected.container.formatLabel,
                    videoCodec = inspected.videoCodec ?: item.videoCodec,
                    audioCodec = inspected.audioCodec ?: item.audioCodec,
                    resolutionLabel = inspected.resolutionLabel ?: item.resolutionLabel,
                    mediaDurationMs = inspected.durationMs.takeIf { it > 0L } ?: item.mediaDurationMs,
                    mediaValidated = true,
                )
            }
        }
        AppLogger.dl("verify-downloads summary checked=${completed.size} invalid=${invalid.size}")
        CompletedVerifySummary(checkedCount = completed.size, invalidEntries = invalid)
    }

    suspend fun deleteInvalidCompletedDownloads(
        context: Context,
        entries: List<InvalidDownloadEntry>,
    ) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
        entries.forEach { entry ->
            StorageVolumeHelper.deleteStoredMedia(appCtx, entry.item)
            dao.updateFailed(entry.item.id, entry.reason)
        }
    }
}
