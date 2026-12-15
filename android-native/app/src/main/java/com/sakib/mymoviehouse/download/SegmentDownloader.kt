package com.sakib.mymoviehouse.download

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

class SegmentDownloader(
    private val downloadDao: DownloadDao,
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1)) // Force real parallel TCP sockets, avoiding HTTP/2 multiplexing bottleneck
        .dispatcher(
            Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 16
            }
        )
        .connectionPool(ConnectionPool(32, 2, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
    private val onFinalizeStage: (suspend (com.sakib.mymoviehouse.download.db.DownloadItemEntity, File, Long) -> Boolean)? = null,
) : DownloaderEngine {

    private val isPaused = AtomicBoolean(false)
    private val isCancelled = AtomicBoolean(false)
    private val gson = Gson()

    override suspend fun download(
        item: DownloadItemEntity,
        maxConnections: Int,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)?,
        onReResolveUrl: (suspend (itemId: String) -> String?)?,
        onMirrorFallback: (suspend (itemId: String) -> String?)?,
        maxRetries: Int,
        stallTimeoutMs: Long,
        speedLimitKbps: Long,
        useLegacySingleEngine: Boolean,
        boundClients: List<BoundNetworkClient>,
        onNetworkSpeed: ((wifiSpeedBps: Long, cellularSpeedBps: Long, fallbackWifiOnly: Boolean) -> Unit)?,
        userMarkedWifiHostsProvider: () -> Set<String>,
    ): Boolean = withContext(Dispatchers.IO) {
        isPaused.set(false)
        isCancelled.set(false)

        val effectiveConnections = maxConnections.coerceIn(1, 16)
        val effectiveRetries = maxRetries.coerceIn(1, 20)
        val effectiveStallMs = stallTimeoutMs.coerceIn(5_000L, 120_000L)
        val socketReadTimeoutMs = minOf(effectiveStallMs, 15_000L)
        val rateLimiter = SharedDownloadRateLimiter(speedLimitKbps)
        val activeOkHttp = okHttpClient.newBuilder()
            .readTimeout(socketReadTimeoutMs, TimeUnit.MILLISECONDS)
            .build()

        val reResolveMutex = Mutex()
        var reResolveAttempts = 0
        var currentUrl = item.streamUrl.trim()
        val activeHeaders = buildEffectiveHeaders(
            rawJson = item.headersJson,
            originalUrl = item.originalUrl,
            streamUrl = currentUrl,
        ).toMutableMap()

        fun headersSnapshot(): Map<String, String> = synchronized(activeHeaders) { activeHeaders.toMap() }

        suspend fun tryReResolve(reason: String): String? = reResolveMutex.withLock {
            if (reResolveAttempts >= 3) return@withLock null
            val candidate = (onReResolveUrl?.invoke(item.id) ?: onMirrorFallback?.invoke(item.id))?.trim()
            if (candidate.isNullOrBlank()) return@withLock null
            reResolveAttempts++
            currentUrl = candidate
            val latestEntity = runCatching { downloadDao.getDownloadById(item.id) }.getOrNull()
            synchronized(activeHeaders) {
                activeHeaders.clear()
                activeHeaders.putAll(
                    buildEffectiveHeaders(
                        rawJson = latestEntity?.headersJson ?: item.headersJson,
                        originalUrl = latestEntity?.originalUrl ?: item.originalUrl,
                        streamUrl = candidate,
                    )
                )
            }
            AppLogger.dl("re-resolved download url reason=$reason id=${item.id} attempt=$reResolveAttempts host=${AppLogger.maskUrl(candidate)}")
            candidate
        }

        if (!currentUrl.startsWith("http://", ignoreCase = true) &&
            !currentUrl.startsWith("https://", ignoreCase = true)
        ) {
            val reason = "Source URL is not a direct HTTP/HTTPS media link."
            AppLogger.dlError("download rejected id=${item.id}: $reason")
            downloadDao.updateFailedWithKind(item.id, reason, MediaContainer.UNKNOWN.formatLabel)
            return@withContext false
        }

        try {
            downloadDao.clearError(item.id)
            downloadDao.updateStatus(item.id, DownloadStatus.PROBING)
            AppLogger.dl(
                "probe start id=${item.id} host=${AppLogger.maskUrl(currentUrl)} headers=${AppLogger.maskHeaders(headersSnapshot())} conns=$effectiveConnections legacy=$useLegacySingleEngine limitKbps=$speedLimitKbps"
            )

            var probe = DownloadEngine.probeUrl(currentUrl, headersSnapshot())
            val resolvedProbeUrl = probe.resolvedUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
            if (resolvedProbeUrl != null) {
                currentUrl = resolvedProbeUrl
            }

            // If HTML page returned, attempt to extract real media URL inside the page (max 2 hops)
            var htmlHop = 0
            while (HlsMediaDownloader.isHtmlUrlOrMime(probe.contentType) && htmlHop < 2) {
                htmlHop++
                val extractedMedia = HlsMediaDownloader.fetchHtmlAndExtractMediaUrl(activeOkHttp, currentUrl, headersSnapshot())
                if (!extractedMedia.isNullOrBlank() && !extractedMedia.equals(currentUrl, ignoreCase = true)) {
                    AppLogger.dl("HTML media extracted hop=$htmlHop id=${item.id} nextHost=${AppLogger.maskUrl(extractedMedia)}")
                    currentUrl = extractedMedia
                    probe = DownloadEngine.probeUrl(currentUrl, headersSnapshot())
                    probe.resolvedUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let {
                        currentUrl = it
                    }
                } else {
                    break
                }
            }

            val isBadProbe = probe.responseCode >= 400 ||
                probe.responseCode <= 0 ||
                HlsMediaDownloader.isHtmlUrlOrMime(probe.contentType) ||
                (probe.contentLength <= 0 && !probe.acceptRanges && probe.responseCode !in 200..299)

            if (isBadProbe) {
                val reResolved = tryReResolve("probe_${probe.responseCode}")
                if (!reResolved.isNullOrBlank()) {
                    currentUrl = reResolved
                    probe = DownloadEngine.probeUrl(currentUrl, headersSnapshot())
                    probe.resolvedUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let {
                        currentUrl = it
                    }
                }
            }

            if (HlsMediaDownloader.isHtmlUrlOrMime(probe.contentType)) {
                val reason = "Page, not a video file"
                AppLogger.dlError("probe rejected HTML id=${item.id} host=${AppLogger.maskUrl(currentUrl)}")
                downloadDao.updateFailedWithKind(item.id, reason, MediaContainer.HTML.formatLabel)
                return@withContext false
            }

            if (HlsMediaDownloader.isHlsUrlOrMime(currentUrl, probe.contentType)) {
                return@withContext handleHlsDownload(
                    item = item,
                    hlsUrl = currentUrl,
                    headersMap = headersSnapshot(),
                    client = activeOkHttp,
                    onProgress = onProgress,
                )
            }

            // Hard-fail only on definitive 404/410 missing resource; ambiguous 403/405/416/5xx/-1 can still succeed via direct GET
            if (probe.responseCode == 404 || probe.responseCode == 410) {
                val reason = probe.errorReason ?: "Server returned HTTP ${probe.responseCode}"
                AppLogger.dlError("probe HTTP error id=${item.id} host=${AppLogger.maskUrl(currentUrl)}: $reason")
                downloadDao.updateFailed(item.id, reason)
                return@withContext false
            }

            val totalSize = probe.contentLength.takeIf { it > 0 } ?: item.totalBytes.takeIf { it > 0 } ?: -1L
            val acceptRanges = !useLegacySingleEngine &&
                probe.responseCode in 200..299 &&
                probe.acceptRanges &&
                probe.contentLength > 0L

            val targetFile = File(item.targetFilePath)
            val partFile = File(item.partFilePath)
            targetFile.parentFile?.mkdirs()

            val latestItem = runCatching { downloadDao.getDownloadById(item.id) }.getOrNull() ?: item
            // Only resume straight to finalize if the file already passed media validation (e.g., resuming a failed SAF move).
            if (onFinalizeStage != null && latestItem.mediaValidated && targetFile.exists() && targetFile.length() > 0L &&
                (item.totalBytes <= 0L || targetFile.length() == item.totalBytes)
            ) {
                AppLogger.dl("resuming SAF finalize from existing validated staging file id=${item.id} size=${targetFile.length()}")
                return@withContext onFinalizeStage.invoke(latestItem, targetFile, targetFile.length())
            }
            if (!latestItem.mediaValidated && targetFile.exists() && !partFile.exists()) {
                AppLogger.dlWarn("removing unvalidated targetFile before re-download id=${item.id} file=${targetFile.name}")
                runCatching { targetFile.delete() }
            }

            // Verify entity consistency on resume (ETag / Last-Modified / Content-Length mismatch resets stale segments)
            var dbSegments = downloadDao.getSegmentsForDownload(item.id)
            val remoteEtagChanged = !item.etag.isNullOrBlank() && !probe.etag.isNullOrBlank() && item.etag != probe.etag
            val remoteLastModChanged = !item.lastModified.isNullOrBlank() && !probe.lastModified.isNullOrBlank() && item.lastModified != probe.lastModified
            val remoteLengthChanged = item.totalBytes > 0L && probe.contentLength > 0L && item.totalBytes != probe.contentLength
            if (dbSegments.isNotEmpty() && (remoteEtagChanged || remoteLastModChanged || remoteLengthChanged)) {
                AppLogger.dlWarn(
                    "remote entity changed on resume id=${item.id} etagChanged=$remoteEtagChanged lastModChanged=$remoteLastModChanged lenChanged=$remoteLengthChanged -> resetting .part & segments"
                )
                downloadDao.deleteSegmentsForDownload(item.id)
                downloadDao.updateProgress(item.id, 0L)
                if (partFile.exists()) {
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.setLength(0L)
                    }
                }
                dbSegments = emptyList()
            }

            downloadDao.updateProbeMetadata(
                id = item.id,
                totalBytes = totalSize,
                acceptRanges = acceptRanges,
                etag = probe.etag,
                lastModified = probe.lastModified,
                streamUrl = currentUrl,
            )

            // 1. Pre-allocate .part file if multi-segment mode is used
            if (acceptRanges && totalSize > 0) {
                RandomAccessFile(partFile, "rw").use { raf ->
                    if (raf.length() != totalSize) {
                        raf.setLength(totalSize)
                    }
                }
            }

            // 2. Initialize segments if none exist yet
            if (dbSegments.isEmpty() && acceptRanges && totalSize > 0) {
                val computed = DownloadEngine.computeSegments(totalSize, effectiveConnections)
                val entities = computed.map {
                    DownloadSegmentEntity(
                        downloadId = item.id,
                        segmentIndex = it.segmentIndex,
                        startByte = it.startByte,
                        endByte = it.endByte,
                        currentDownloadedBytes = it.downloadedBytes,
                        isCompleted = it.isCompleted,
                    )
                }
                downloadDao.insertSegments(entities)
                dbSegments = downloadDao.getSegmentsForDownload(item.id)
            }

            downloadDao.updateStatus(item.id, DownloadStatus.DOWNLOADING)
            AppLogger.dl(
                "downloading id=${item.id} totalBytes=$totalSize acceptRanges=$acceptRanges conns=${if (acceptRanges) effectiveConnections else 1} boundNets=${boundClients.size}"
            )

            // 3. Single-connection path if Range is unsupported, probe was inconclusive, or legacy single-connection engine toggled
            if (!acceptRanges || totalSize <= 0) {
                val singleBound = NetworkBinder.selectBoundClientForWorker(
                    url = currentUrl,
                    boundClients = boundClients,
                    workerIndex = 0,
                    userMarkedWifiHosts = userMarkedWifiHostsProvider(),
                )
                return@withContext downloadSingleConnection(
                    item = item.copy(streamUrl = currentUrl, totalBytes = totalSize),
                    urlProvider = { currentUrl },
                    headersProvider = { headersSnapshot() },
                    onNeedReResolve = { reason -> tryReResolve(reason) },
                    partFile = partFile,
                    targetFile = targetFile,
                    totalSize = totalSize,
                    client = singleBound?.client ?: activeOkHttp,
                    transportType = singleBound?.transportType ?: NetworkBinder.TRANSPORT_WIFI,
                    boundClients = boundClients,
                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                    rateLimiter = rateLimiter,
                    maxRetries = effectiveRetries,
                    useLegacySingleEngine = useLegacySingleEngine,
                    onProgress = onProgress,
                    onNetworkSpeed = onNetworkSpeed,
                )
            }

            // 4. Segmented multi-connection downloading with work-stealing inside coroutineScope
            val segmentsLock = Mutex()
            val activeSegmentIndices = mutableSetOf<Int>()
            val mutableSegments = dbSegments.map {
                DownloadSegment(
                    segmentIndex = it.segmentIndex,
                    startByte = it.startByte + it.currentDownloadedBytes,
                    endByte = it.endByte,
                    downloadedBytes = it.currentDownloadedBytes,
                    isCompleted = it.isCompleted,
                )
            }.toMutableList()

            val totalDownloaded = AtomicLong(mutableSegments.sumOf { it.downloadedBytes })
            val lastProgressTimestamp = AtomicLong(System.currentTimeMillis())
            val bytesSinceLastTick = AtomicLong(0L)
            val wifiBytesSinceTick = AtomicLong(0L)
            val cellBytesSinceTick = AtomicLong(0L)
            val lastFailureReason = AtomicReference<String?>(null)
            val rangeIgnoredByServer = AtomicBoolean(false)
            val fatalHtmlError = AtomicBoolean(false)

            suspend fun flushProgress(emitCallback: Boolean = true) {
                val sumDownloaded = segmentsLock.withLock {
                    mutableSegments.sumOf { seg ->
                        synchronized(seg) { seg.downloadedBytes }
                    }
                }.coerceAtMost(totalSize)
                totalDownloaded.set(sumDownloaded)
                val currentDownloaded = sumDownloaded
                downloadDao.updateProgress(item.id, currentDownloaded)
                segmentsLock.withLock {
                    mutableSegments.forEach { seg ->
                        val entity = dbSegments.firstOrNull { it.segmentIndex == seg.segmentIndex }
                        if (entity != null) {
                            val (dl, done) = synchronized(seg) { seg.downloadedBytes to seg.isCompleted }
                            downloadDao.updateSegmentProgress(entity.segmentId, dl, done)
                        }
                    }
                }
                if (emitCallback) {
                    val now = System.currentTimeMillis()
                    val deltaMs = (now - lastProgressTimestamp.getAndSet(now)).coerceAtLeast(1L)
                    val deltaBytes = bytesSinceLastTick.getAndSet(0L)
                    val wifiDelta = wifiBytesSinceTick.getAndSet(0L)
                    val cellDelta = cellBytesSinceTick.getAndSet(0L)
                    val speedBps = (deltaBytes * 1000L) / deltaMs
                    val wifiSpeedBps = (wifiDelta * 1000L) / deltaMs
                    val cellSpeedBps = (cellDelta * 1000L) / deltaMs
                    val forcedWifi = NetworkBinder.shouldForceWifiOnly(
                        url = currentUrl,
                        userMarkedWifiHosts = userMarkedWifiHostsProvider(),
                    )
                    runCatching { onNetworkSpeed?.invoke(wifiSpeedBps, cellSpeedBps, forcedWifi) }
                    runCatching { onProgress?.invoke(currentDownloaded, totalSize, speedBps) }
                }
            }

            coroutineScope {
                val progressFlusherJob = launch {
                    while (isActive && !isPaused.get() && !isCancelled.get() && !rangeIgnoredByServer.get()) {
                        delay(600)
                        flushProgress(emitCallback = true)
                    }
                }

                val workers = (0 until effectiveConnections).map { workerIdx ->
                    async(Dispatchers.IO) {
                        while (isActive && !isPaused.get() && !isCancelled.get() && !rangeIgnoredByServer.get() && !fatalHtmlError.get()) {
                            var targetSegment: DownloadSegment? = null
                            segmentsLock.withLock {
                                targetSegment = mutableSegments.firstOrNull { seg ->
                                    seg.segmentIndex !in activeSegmentIndices &&
                                        synchronized(seg) { !seg.isCompleted && seg.startByte <= seg.endByte }
                                }
                                if (targetSegment == null) {
                                    val stolen = DownloadEngine.workStealingSplit(mutableSegments)
                                    if (stolen != null) {
                                        targetSegment = stolen
                                        val updatedEntities = mutableSegments.map { seg ->
                                            synchronized(seg) {
                                                val origStart = (seg.startByte - seg.downloadedBytes).coerceAtLeast(0L)
                                                DownloadSegmentEntity(
                                                    downloadId = item.id,
                                                    segmentIndex = seg.segmentIndex,
                                                    startByte = origStart,
                                                    endByte = seg.endByte,
                                                    currentDownloadedBytes = seg.downloadedBytes,
                                                    isCompleted = seg.isCompleted,
                                                )
                                            }
                                        }
                                        downloadDao.replaceSegments(item.id, updatedEntities)
                                        dbSegments = downloadDao.getSegmentsForDownload(item.id)
                                        val (stolenStart, stolenEnd) = synchronized(stolen) { stolen.startByte to stolen.endByte }
                                        AppLogger.dl("worker=$workerIdx work-steal seg=${stolen.segmentIndex} range=$stolenStart-$stolenEnd")
                                    }
                                }
                                targetSegment?.let { activeSegmentIndices.add(it.segmentIndex) }
                            }

                            val seg = targetSegment ?: break
                            val success = try {
                                downloadSegmentWithRetry(
                                    urlProvider = { currentUrl },
                                    headersProvider = { headersSnapshot() },
                                    segment = seg,
                                    partFile = partFile,
                                    etag = probe.etag,
                                    lastModified = probe.lastModified,
                                    totalDownloaded = totalDownloaded,
                                    bytesSinceLastTick = bytesSinceLastTick,
                                    wifiBytesSinceTick = wifiBytesSinceTick,
                                    cellBytesSinceTick = cellBytesSinceTick,
                                    lastFailureReason = lastFailureReason,
                                    rangeIgnoredByServer = rangeIgnoredByServer,
                                    fatalHtmlError = fatalHtmlError,
                                    workerIndex = workerIdx,
                                    defaultClient = activeOkHttp,
                                    boundClients = boundClients,
                                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                                    maxRetries = effectiveRetries,
                                    stallTimeoutMs = effectiveStallMs,
                                    rateLimiter = rateLimiter,
                                    on401or403 = {
                                        tryReResolve("segment_http")
                                    },
                                )
                            } finally {
                                segmentsLock.withLock { activeSegmentIndices.remove(seg.segmentIndex) }
                            }

                            if (!success) {
                                break
                            }
                        }
                    }
                }

                workers.awaitAll()
                progressFlusherJob.cancel()
            }

            flushProgress(emitCallback = true)

            if (isPaused.get()) {
                AppLogger.dl("download paused id=${item.id} downloaded=${totalDownloaded.get()}/$totalSize")
                downloadDao.updateStatus(item.id, DownloadStatus.PAUSED)
                return@withContext false
            }
            if (isCancelled.get()) {
                AppLogger.dl("download cancelled id=${item.id}")
                downloadDao.updateFailed(item.id, "Cancelled by user")
                return@withContext false
            }

            // 5. Targeted missing-bytes recovery before falling back (never wipe complete/near-complete files)
            var allDone = mutableSegments.all { seg -> synchronized(seg) { seg.isCompleted || seg.startByte > seg.endByte } }
            if (!allDone && !fatalHtmlError.get() && !rangeIgnoredByServer.get() && !isPaused.get() && !isCancelled.get()) {
                val incompleteSegs = mutableSegments.filter { seg -> synchronized(seg) { !seg.isCompleted && seg.startByte <= seg.endByte } }
                val missingCount = incompleteSegs.sumOf { seg -> synchronized(seg) { (seg.endByte - seg.startByte + 1L).coerceAtLeast(0L) } }
                AppLogger.dlWarn("recovering ${incompleteSegs.size} incomplete segment(s) ($missingCount missing bytes) id=${item.id}")
                for (seg in incompleteSegs) {
                    if (isPaused.get() || isCancelled.get() || rangeIgnoredByServer.get() || fatalHtmlError.get()) break
                    downloadSegmentWithRetry(
                        urlProvider = { currentUrl },
                        headersProvider = { headersSnapshot() },
                        segment = seg,
                        partFile = partFile,
                        etag = probe.etag,
                        lastModified = probe.lastModified,
                        totalDownloaded = totalDownloaded,
                        bytesSinceLastTick = bytesSinceLastTick,
                        wifiBytesSinceTick = wifiBytesSinceTick,
                        cellBytesSinceTick = cellBytesSinceTick,
                        lastFailureReason = lastFailureReason,
                        rangeIgnoredByServer = rangeIgnoredByServer,
                        fatalHtmlError = fatalHtmlError,
                        workerIndex = 0,
                        defaultClient = activeOkHttp,
                        boundClients = boundClients,
                        userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                        maxRetries = maxOf(effectiveRetries, 5),
                        stallTimeoutMs = effectiveStallMs,
                        rateLimiter = rateLimiter,
                        on401or403 = { tryReResolve("segment_recovery") },
                    )
                }
                flushProgress(emitCallback = true)
                allDone = mutableSegments.all { seg -> synchronized(seg) { seg.isCompleted || seg.startByte > seg.endByte } }
            }

            if (allDone && totalSize > 0 && partFile.length() in 1L until totalSize && !isPaused.get() && !isCancelled.get()) {
                val gapSeg = DownloadSegment(
                    segmentIndex = mutableSegments.size,
                    startByte = partFile.length(),
                    endByte = totalSize - 1L,
                    downloadedBytes = 0L,
                    isCompleted = false,
                )
                AppLogger.dlWarn("recovering trailing byte gap ${gapSeg.startByte}-${gapSeg.endByte} id=${item.id}")
                downloadSegmentWithRetry(
                    urlProvider = { currentUrl },
                    headersProvider = { headersSnapshot() },
                    segment = gapSeg,
                    partFile = partFile,
                    etag = probe.etag,
                    lastModified = probe.lastModified,
                    totalDownloaded = totalDownloaded,
                    bytesSinceLastTick = bytesSinceLastTick,
                    wifiBytesSinceTick = wifiBytesSinceTick,
                    cellBytesSinceTick = cellBytesSinceTick,
                    lastFailureReason = lastFailureReason,
                    rangeIgnoredByServer = rangeIgnoredByServer,
                    fatalHtmlError = fatalHtmlError,
                    workerIndex = 0,
                    defaultClient = activeOkHttp,
                    boundClients = boundClients,
                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                    maxRetries = maxOf(effectiveRetries, 5),
                    stallTimeoutMs = effectiveStallMs,
                    rateLimiter = rateLimiter,
                    on401or403 = { tryReResolve("tail_gap") },
                )
                flushProgress(emitCallback = true)
            }

            // BUG 3 FIX: Final missing-bytes recovery — if all segments report complete
            // but the .part file is still short of Content-Length, fetch ONLY the missing
            // tail via Range and append. Never fail with "Incomplete" when bytes remain.
            if (allDone && totalSize > 0 && partFile.length() in 1L until totalSize &&
                !isPaused.get() && !isCancelled.get() && !fatalHtmlError.get() && !rangeIgnoredByServer.get()
            ) {
                val currentSize = partFile.length()
                val missingBytes = totalSize - currentSize
                AppLogger.dlWarn(
                    "final missing-bytes recovery: $missingBytes bytes missing ($currentSize/$totalSize) id=${item.id} -> Range bytes=$currentSize-"
                )
                val tailSeg = DownloadSegment(
                    segmentIndex = mutableSegments.size + 100,
                    startByte = currentSize,
                    endByte = totalSize - 1L,
                    downloadedBytes = 0L,
                    isCompleted = false,
                )
                downloadSegmentWithRetry(
                    urlProvider = { currentUrl },
                    headersProvider = { headersSnapshot() },
                    segment = tailSeg,
                    partFile = partFile,
                    etag = probe.etag,
                    lastModified = probe.lastModified,
                    totalDownloaded = totalDownloaded,
                    bytesSinceLastTick = bytesSinceLastTick,
                    wifiBytesSinceTick = wifiBytesSinceTick,
                    cellBytesSinceTick = cellBytesSinceTick,
                    lastFailureReason = lastFailureReason,
                    rangeIgnoredByServer = rangeIgnoredByServer,
                    fatalHtmlError = fatalHtmlError,
                    workerIndex = 0,
                    defaultClient = activeOkHttp,
                    boundClients = boundClients,
                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                    maxRetries = maxOf(effectiveRetries, 5),
                    stallTimeoutMs = effectiveStallMs,
                    rateLimiter = rateLimiter,
                    on401or403 = { tryReResolve("final_missing") },
                )
                flushProgress(emitCallback = true)
            }

            // 6. Final integrity check & atomic rename
            if (allDone && totalSize > 0 && partFile.length() > totalSize) {
                RandomAccessFile(partFile, "rw").use { it.setLength(totalSize) }
            }
            val finalSize = partFile.length()
            if (allDone && (totalSize <= 0 || finalSize == totalSize)) {
                if (targetFile.exists()) targetFile.delete()
                val renamed = partFile.renameTo(targetFile)
                if (renamed) {
                    if (onFinalizeStage != null) {
                        return@withContext onFinalizeStage.invoke(item, targetFile, finalSize)
                    }
                    val sniffHead = ByteArray(minOf(finalSize, 64L * 1024L).toInt().coerceAtLeast(0))
                    if (sniffHead.isNotEmpty()) {
                        runCatching {
                            targetFile.inputStream().use { input ->
                                var readTotal = 0
                                while (readTotal < sniffHead.size) {
                                    val r = input.read(sniffHead, readTotal, sniffHead.size - readTotal)
                                    if (r <= 0) break
                                    readTotal += r
                                }
                            }
                        }
                    }
                    val detected = MediaContainerDetector.detectFromBytes(sniffHead)
                    val isImg = item.sourceName.contains("image", ignoreCase = true) ||
                        detected.isImage
                    val validation = MediaContainerDetector.validateCompletion(
                        actualBytes = finalSize,
                        expectedTotalBytes = if (totalSize > 0L) totalSize else -1L,
                        detected = detected,
                        durationMs = null,
                        isImage = isImg,
                    )
                    if (!validation.valid) {
                        val errMsg = validation.failureReason ?: "Downloaded file is corrupted or unsupported"
                        AppLogger.dlError("multi-connection validation failed id=${item.id} kind=${detected.formatLabel}: $errMsg")
                        downloadDao.updateFailedWithKind(item.id, errMsg, detected.formatLabel)
                        return@withContext false
                    }
                    downloadDao.updateProgress(item.id, finalSize)
                    downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                    runCatching { onProgress?.invoke(finalSize, finalSize, 0L) }
                    AppLogger.dl("download COMPLETED id=${item.id} container=${detected.formatLabel} size=$finalSize file=${targetFile.name}")
                    return@withContext true
                }
                val renameErr = "Failed to finalize output file in downloads folder."
                AppLogger.dlError("rename failed id=${item.id}: $renameErr")
                downloadDao.updateFailed(item.id, renameErr)
                return@withContext false
            }

            // 7. Automatic graceful fallback to Single-Connection with retries; preserve contiguous prefix when only tail bytes remain
            if (!fatalHtmlError.get() && (rangeIgnoredByServer.get() || !allDone)) {
                val sortedByStart = mutableSegments.sortedBy { it.startByte }
                val firstIncomplete = sortedByStart.firstOrNull { !it.isCompleted && it.startByte <= it.endByte }
                val onlyTailMissing = !rangeIgnoredByServer.get() &&
                    firstIncomplete != null &&
                    firstIncomplete.startByte > 0L &&
                    sortedByStart.filter { !it.isCompleted && it.startByte <= it.endByte }.size == 1 &&
                    firstIncomplete.endByte >= (totalSize - 1L)

                if (onlyTailMissing && firstIncomplete != null) {
                    val keepBytes = firstIncomplete.startByte
                    AppLogger.dlWarn(
                        "multi-connection tail incomplete ($keepBytes/$totalSize) -> preserving prefix & fetching tail on single-connection id=${item.id}"
                    )
                    downloadDao.deleteSegmentsForDownload(item.id)
                    downloadDao.updateProgress(item.id, keepBytes)
                    if (partFile.exists()) {
                        RandomAccessFile(partFile, "rw").use { it.setLength(keepBytes) }
                    }
                } else {
                    AppLogger.dlWarn(
                        "multi-connection incomplete (rangeIgnored=${rangeIgnoredByServer.get()}, reason=${lastFailureReason.get()}) -> falling back to single-connection retry for id=${item.id}"
                    )
                    downloadDao.deleteSegmentsForDownload(item.id)
                    downloadDao.updateProgress(item.id, 0L)
                    if (partFile.exists()) {
                        RandomAccessFile(partFile, "rw").use { it.setLength(0L) }
                    }
                }
                val singleBound = NetworkBinder.selectBoundClientForWorker(
                    url = currentUrl,
                    boundClients = boundClients,
                    workerIndex = 0,
                    userMarkedWifiHosts = userMarkedWifiHostsProvider(),
                )
                return@withContext downloadSingleConnection(
                    item = item.copy(streamUrl = currentUrl, totalBytes = totalSize),
                    urlProvider = { currentUrl },
                    headersProvider = { headersSnapshot() },
                    onNeedReResolve = { reason -> tryReResolve(reason) },
                    partFile = partFile,
                    targetFile = targetFile,
                    totalSize = totalSize,
                    client = singleBound?.client ?: activeOkHttp,
                    transportType = singleBound?.transportType ?: NetworkBinder.TRANSPORT_WIFI,
                    boundClients = boundClients,
                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                    rateLimiter = rateLimiter,
                    maxRetries = effectiveRetries,
                    useLegacySingleEngine = useLegacySingleEngine,
                    onProgress = onProgress,
                    onNetworkSpeed = onNetworkSpeed,
                )
            }

            val reason = lastFailureReason.get()
                ?: "Incomplete segments (${totalDownloaded.get()} / $totalSize bytes downloaded)"
            AppLogger.dlError("download FAILED id=${item.id}: $reason")
            downloadDao.updateFailed(item.id, reason)
            false
        } catch (ce: CancellationException) {
            if (isPaused.get()) {
                runCatching { downloadDao.updateStatus(item.id, DownloadStatus.PAUSED) }
            } else if (!isCancelled.get()) {
                runCatching { downloadDao.updateFailed(item.id, "Download interrupted") }
            }
            throw ce
        } catch (e: Exception) {
            val reason = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            AppLogger.dlError("download exception id=${item.id}: $reason", e)
            runCatching { downloadDao.updateFailed(item.id, reason) }
            false
        }
    }

    private suspend fun downloadSegmentWithRetry(
        urlProvider: () -> String,
        headersProvider: () -> Map<String, String>,
        segment: DownloadSegment,
        partFile: File,
        etag: String?,
        lastModified: String?,
        totalDownloaded: AtomicLong,
        bytesSinceLastTick: AtomicLong,
        wifiBytesSinceTick: AtomicLong,
        cellBytesSinceTick: AtomicLong,
        lastFailureReason: AtomicReference<String?>,
        rangeIgnoredByServer: AtomicBoolean,
        fatalHtmlError: AtomicBoolean,
        workerIndex: Int,
        defaultClient: OkHttpClient,
        boundClients: List<BoundNetworkClient>,
        userMarkedWifiHostsProvider: () -> Set<String>,
        maxRetries: Int,
        stallTimeoutMs: Long,
        rateLimiter: SharedDownloadRateLimiter,
        on401or403: suspend () -> Unit,
    ): Boolean {
        var retry = 0
        var stallDelayMs = 0L

        while (
            retry < maxRetries &&
            synchronized(segment) { !segment.isCompleted && segment.startByte <= segment.endByte } &&
            !isPaused.get() &&
            !isCancelled.get() &&
            !rangeIgnoredByServer.get() &&
            !fatalHtmlError.get()
        ) {
            if (stallDelayMs > 0) {
                delay(stallDelayMs)
                stallDelayMs = 0
            }

            val currentUrl = urlProvider()
            val selectedBound = NetworkBinder.selectBoundClientForWorker(
                url = currentUrl,
                boundClients = boundClients,
                workerIndex = workerIndex,
                userMarkedWifiHosts = userMarkedWifiHostsProvider(),
            )
            val client = selectedBound?.client ?: defaultClient
            val transportType = selectedBound?.transportType ?: NetworkBinder.TRANSPORT_WIFI
            val hasWifiFallback = boundClients.any { it.transportType == NetworkBinder.TRANSPORT_WIFI }

            val (reqStart, reqEnd) = synchronized(segment) { segment.startByte to segment.endByte }
            if (reqStart > reqEnd) {
                synchronized(segment) { segment.isCompleted = true }
                return true
            }

            try {
                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .addHeader("Range", "bytes=$reqStart-$reqEnd")
                applyHeaders(reqBuilder, headersProvider())

                if (!etag.isNullOrBlank()) reqBuilder.addHeader("If-Range", etag)
                else if (!lastModified.isNullOrBlank()) reqBuilder.addHeader("If-Range", lastModified)

                val response = client.newCall(reqBuilder.build()).execute()
                val code = response.code

                if (code == 429 || code == 503) {
                    val retryAfter = response.header("Retry-After")?.toLongOrNull() ?: (1L shl retry.coerceAtMost(4))
                    lastFailureReason.set("Server busy (HTTP $code)")
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                    }
                    stallDelayMs = (retryAfter * 1000L) + Random.nextLong(100, 450)
                    retry++
                    response.close()
                    continue
                }

                if (code == 401 || code == 403 || code == 410 || code == 428) {
                    lastFailureReason.set("Access denied or expired link (HTTP $code)")
                    response.close()
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                    } else {
                        on401or403()
                    }
                    retry++
                    delay(500L + Random.nextLong(100, 350))
                    continue
                }

                val respRangeStart = parseContentRangeStart(response.header("Content-Range"))
                if ((code == 200 && reqStart > 0L) ||
                    (code == 206 && reqStart > 0L && respRangeStart != null && respRangeStart != reqStart)
                ) {
                    lastFailureReason.set(
                        "Server ignored Range header (HTTP $code on offset $reqStart vs ${respRangeStart ?: 0})"
                    )
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                        retry++
                        response.close()
                        delay((400L shl retry.coerceAtMost(4)) + Random.nextLong(50, 150))
                        continue
                    }
                    // Stop waiting across workers and immediately fall back cleanly
                    rangeIgnoredByServer.set(true)
                    response.close()
                    return false
                }

                if (code != 206 && code != 200) {
                    lastFailureReason.set("Server returned HTTP $code")
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                    }
                    retry++
                    response.close()
                    delay((400L shl retry.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                val cType = response.header("Content-Type").orEmpty()
                if (cType.contains("text/html", ignoreCase = true)) {
                    lastFailureReason.set("Page, not a video file")
                    response.close()
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                        retry++
                        continue
                    }
                    fatalHtmlError.set(true)
                    return false
                }

                val body = response.body
                if (body == null) {
                    lastFailureReason.set("Empty response body from server")
                    response.close()
                    retry++
                    delay((400L shl retry.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                body.byteStream().use { stream ->
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.seek(reqStart)
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        var lastByteTime = System.currentTimeMillis()
                        var checkedHeadBytes = reqStart > 0L

                        while (stream.read(buffer).also { bytesRead = it } != -1) {
                            if (isPaused.get() || isCancelled.get() || rangeIgnoredByServer.get()) break
                            if (!checkedHeadBytes && bytesRead > 0) {
                                checkedHeadBytes = true
                                if (MediaContainerDetector.isHtmlPrefix(buffer, bytesRead)) {
                                    lastFailureReason.set("Page, not a video file")
                                    fatalHtmlError.set(true)
                                    break
                                }
                                if (MediaContainerDetector.isHlsPrefix(buffer, bytesRead)) {
                                    lastFailureReason.set("HLS playlist detected during binary fetch")
                                    fatalHtmlError.set(true)
                                    break
                                }
                            }

                            val writeInfo = synchronized(segment) {
                                val remainingInSegment = segment.endByte - segment.startByte + 1L
                                if (remainingInSegment <= 0L) {
                                    segment.isCompleted = true
                                    null
                                } else {
                                    val w = minOf(bytesRead.toLong(), remainingInSegment).toInt()
                                    val writeOffset = segment.startByte
                                    writeOffset to w
                                }
                            }
                            if (writeInfo == null) break
                            val (writeOffset, toWrite) = writeInfo
                            if (raf.filePointer != writeOffset) raf.seek(writeOffset)
                            raf.write(buffer, 0, toWrite)
                            val segFinished = synchronized(segment) {
                                segment.startByte += toWrite
                                segment.downloadedBytes += toWrite
                                if (segment.startByte > segment.endByte) {
                                    segment.isCompleted = true
                                    true
                                } else {
                                    false
                                }
                            }
                            totalDownloaded.addAndGet(toWrite.toLong())
                            bytesSinceLastTick.addAndGet(toWrite.toLong())
                            if (transportType == NetworkBinder.TRANSPORT_CELLULAR) {
                                cellBytesSinceTick.addAndGet(toWrite.toLong())
                            } else {
                                wifiBytesSinceTick.addAndGet(toWrite.toLong())
                            }
                            rateLimiter.throttleIfNeeded(toWrite)

                            if (segFinished) {
                                break
                            }

                            val now = System.currentTimeMillis()
                            if (now - lastByteTime > stallTimeoutMs) {
                                if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                                    NetworkBinder.markHostCellularFailed(currentUrl)
                                }
                                break
                            }
                            lastByteTime = now
                        }
                    }
                }
                response.close()

                val completedNow = synchronized(segment) {
                    if (segment.startByte > segment.endByte) {
                        segment.isCompleted = true
                        true
                    } else false
                }
                if (completedNow) {
                    return true
                }
                // Stream ended cleanly before reaching endByte -> retry ONLY remainder (segment.startByte..segment.endByte)
                retry++
                delay((300L shl retry.coerceAtMost(4)) + Random.nextLong(40, 150))
            } catch (e: Exception) {
                lastFailureReason.set(e.localizedMessage ?: "Socket error")
                if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                    NetworkBinder.markHostCellularFailed(currentUrl)
                }
                retry++
                delay((400L shl retry.coerceAtMost(4)) + Random.nextLong(50, 200))
            }
        }
        return synchronized(segment) { segment.isCompleted }
    }

    private fun parseContentRangeStart(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        val match = Regex("bytes\\s+(\\d+)-", RegexOption.IGNORE_CASE).find(contentRange) ?: return null
        return match.groupValues.getOrNull(1)?.toLongOrNull()
    }

    private suspend fun downloadSingleConnection(
        item: DownloadItemEntity,
        urlProvider: () -> String,
        headersProvider: () -> Map<String, String>,
        onNeedReResolve: (suspend (reason: String) -> String?)?,
        partFile: File,
        targetFile: File,
        totalSize: Long,
        client: OkHttpClient,
        transportType: String,
        boundClients: List<BoundNetworkClient>,
        userMarkedWifiHostsProvider: () -> Set<String>,
        rateLimiter: SharedDownloadRateLimiter,
        maxRetries: Int,
        useLegacySingleEngine: Boolean,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)?,
        onNetworkSpeed: ((wifiSpeedBps: Long, cellularSpeedBps: Long, fallbackWifiOnly: Boolean) -> Unit)?,
    ): Boolean {
        var attempt = 0
        var attemptBudget = maxRetries
        var trailingBonusUsed = false
        var knownTotal = totalSize
        var lastError = "Download failed"
        val wifiClient = boundClients.firstOrNull { it.transportType == NetworkBinder.TRANSPORT_WIFI }
        var activeClient = client
        var activeTransport = transportType

        while (attempt < attemptBudget && !isPaused.get() && !isCancelled.get()) {
            try {
                val activeUrl = urlProvider()
                val activeHeadersSnapshot = headersProvider()
                val existingBytes = if (!useLegacySingleEngine && partFile.exists()) {
                    partFile.length().coerceAtLeast(0L)
                } else {
                    0L
                }
                if (knownTotal > 0L && existingBytes >= knownTotal) {
                    if (existingBytes > knownTotal) {
                        RandomAccessFile(partFile, "rw").use { it.setLength(knownTotal) }
                    }
                    if (targetFile.exists()) targetFile.delete()
                    if (partFile.renameTo(targetFile)) {
                        if (onFinalizeStage != null) {
                            return onFinalizeStage.invoke(item.copy(streamUrl = activeUrl, totalBytes = knownTotal), targetFile, knownTotal)
                        }
                        val sniffHead = ByteArray(minOf(knownTotal, 64L * 1024L).toInt().coerceAtLeast(0))
                        if (sniffHead.isNotEmpty()) {
                            runCatching {
                                targetFile.inputStream().use { input ->
                                    var readTotal = 0
                                    while (readTotal < sniffHead.size) {
                                        val r = input.read(sniffHead, readTotal, sniffHead.size - readTotal)
                                        if (r <= 0) break
                                        readTotal += r
                                    }
                                }
                            }
                        }
                        val detected = MediaContainerDetector.detectFromBytes(sniffHead)
                        val isImg = item.sourceName.contains("image", ignoreCase = true) || detected.isImage
                        val validation = MediaContainerDetector.validateCompletion(
                            actualBytes = knownTotal,
                            expectedTotalBytes = knownTotal,
                            detected = detected,
                            durationMs = null,
                            isImage = isImg,
                        )
                        if (!validation.valid) {
                            val errMsg = validation.failureReason ?: "Downloaded file is corrupted or unsupported"
                            downloadDao.updateFailedWithKind(item.id, errMsg, detected.formatLabel)
                            return false
                        }
                        downloadDao.updateProgress(item.id, knownTotal)
                        downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                        runCatching { onProgress?.invoke(knownTotal, knownTotal, 0L) }
                        return true
                    }
                }

                val reqBuilder = Request.Builder().url(activeUrl)
                applyHeaders(reqBuilder, activeHeadersSnapshot)
                if (!useLegacySingleEngine && existingBytes > 0L) {
                    val rangeHeader = if (knownTotal > 0L && existingBytes < knownTotal) {
                        "bytes=$existingBytes-${knownTotal - 1L}"
                    } else {
                        "bytes=$existingBytes-"
                    }
                    reqBuilder.addHeader("Range", rangeHeader)
                }

                var response = try {
                    activeClient.newCall(reqBuilder.build()).execute()
                } catch (e: Exception) {
                    if (activeTransport == NetworkBinder.TRANSPORT_CELLULAR && wifiClient != null) {
                        NetworkBinder.markHostCellularFailed(activeUrl)
                        activeClient = wifiClient.client
                        activeTransport = NetworkBinder.TRANSPORT_WIFI
                        activeClient.newCall(reqBuilder.build()).execute()
                    } else {
                        throw e
                    }
                }

                if (!response.isSuccessful && activeTransport == NetworkBinder.TRANSPORT_CELLULAR && wifiClient != null) {
                    response.close()
                    NetworkBinder.markHostCellularFailed(activeUrl)
                    activeClient = wifiClient.client
                    activeTransport = NetworkBinder.TRANSPORT_WIFI
                    response = activeClient.newCall(reqBuilder.build()).execute()
                }

                if (response.code == 416 && existingBytes > 0L) {
                    val serverTotal = response.header("Content-Range")
                        ?.substringAfter('/')
                        ?.trim()
                        ?.takeIf { it != "*" }
                        ?.toLongOrNull()
                        ?: knownTotal
                    response.close()
                    if (serverTotal > 0L && existingBytes >= serverTotal) {
                        // Already complete (e.g. tail bytes previously landed cleanly) -> finalize!
                        knownTotal = serverTotal
                        continue
                    }
                    // Otherwise server rejected range; only clear if knownTotal mismatch suggests corruption
                    if (knownTotal <= 0L || existingBytes > knownTotal) {
                        runCatching { RandomAccessFile(partFile, "rw").use { it.setLength(0L) } }
                    }
                    attempt++
                    continue
                }

                if (response.code == 429 || response.code == 503) {
                    val retryAfter = response.header("Retry-After")?.toLongOrNull() ?: (1L shl attempt.coerceAtMost(4))
                    lastError = "Server busy (HTTP ${response.code})"
                    response.close()
                    attempt++
                    delay((retryAfter * 1000L) + Random.nextLong(100, 400))
                    continue
                }

                if (response.code == 401 || response.code == 403 || response.code == 410 || response.code == 428) {
                    val code = response.code
                    lastError = "Server returned HTTP $code"
                    AppLogger.dlWarn("single-connection auth/precondition HTTP $code id=${item.id} -> trying re-resolve (attempt ${attempt + 1}/$attemptBudget)")
                    response.close()
                    val freshUrl = onNeedReResolve?.invoke("single_http_$code")
                    if (!freshUrl.isNullOrBlank()) {
                        attempt++
                        delay(450L)
                        continue
                    }
                    if (code == 410) {
                        downloadDao.updateFailed(item.id, lastError)
                        return false
                    }
                    attempt++
                    delay((500L shl attempt.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                if (!response.isSuccessful) {
                    lastError = "Server returned HTTP ${response.code}"
                    AppLogger.dlError("single-connection HTTP error id=${item.id}: $lastError (attempt ${attempt + 1}/$attemptBudget)")
                    val code = response.code
                    response.close()
                    if (code == 404) {
                        downloadDao.updateFailed(item.id, lastError)
                        return false
                    }
                    attempt++
                    delay((500L shl attempt.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                val cType = response.header("Content-Type").orEmpty()
                if (cType.contains("mpegurl", ignoreCase = true)) {
                    response.close()
                    return handleHlsDownload(
                        item = item.copy(streamUrl = activeUrl),
                        hlsUrl = activeUrl,
                        headersMap = activeHeadersSnapshot,
                        client = activeClient,
                        onProgress = onProgress,
                    )
                }
                if (cType.contains("text/html", ignoreCase = true)) {
                    response.close()
                    val extracted = HlsMediaDownloader.fetchHtmlAndExtractMediaUrl(activeClient, activeUrl, activeHeadersSnapshot)
                    if (!extracted.isNullOrBlank() && !extracted.equals(activeUrl, ignoreCase = true)) {
                        AppLogger.dl("single-connection extracted media URL from HTML id=${item.id} nextHost=${AppLogger.maskUrl(extracted)}")
                        downloadDao.updateProbeMetadata(
                            id = item.id,
                            totalBytes = -1L,
                            acceptRanges = false,
                            etag = null,
                            lastModified = null,
                            streamUrl = extracted,
                        )
                        return download(
                            item = item.copy(streamUrl = extracted, totalBytes = -1L),
                            maxConnections = 1,
                            onProgress = onProgress,
                            onReResolveUrl = onNeedReResolve?.let { { _ -> it.invoke("nested_html") } },
                            maxRetries = maxRetries,
                            useLegacySingleEngine = useLegacySingleEngine,
                            boundClients = boundClients,
                            onNetworkSpeed = onNetworkSpeed,
                            userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                        )
                    }
                    val reason = "Page, not a video file"
                    AppLogger.dlError("single-connection rejected HTML id=${item.id}: $reason")
                    downloadDao.updateFailedWithKind(item.id, reason, MediaContainer.HTML.formatLabel)
                    return false
                }

                val isResuming206 = response.code == 206 && existingBytes > 0L && !useLegacySingleEngine
                val rangeHeaderTotal = response.header("Content-Range")
                    ?.substringAfter('/')
                    ?.trim()
                    ?.takeIf { it != "*" }
                    ?.toLongOrNull()
                    ?: -1L
                val bodyLen = response.body?.contentLength()?.takeIf { it > 0L } ?: -1L
                val responseTotal = when {
                    rangeHeaderTotal > 0L -> rangeHeaderTotal
                    isResuming206 && bodyLen > 0L -> existingBytes + bodyLen
                    bodyLen > 0L -> bodyLen
                    else -> knownTotal
                }
                if (responseTotal > 0 && responseTotal != knownTotal) {
                    knownTotal = responseTotal
                    downloadDao.updateProbeMetadata(
                        id = item.id,
                        totalBytes = responseTotal,
                        acceptRanges = response.code == 206,
                        etag = response.header("ETag"),
                        lastModified = response.header("Last-Modified"),
                        streamUrl = activeUrl,
                    )
                }

                val body = response.body
                if (body == null) {
                    response.close()
                    lastError = "Empty response body"
                    attempt++
                    delay(500L)
                    continue
                }

                // BUG 3 FIX: When server ignores Range (200 instead of 206) but we already
                // have partial bytes, skip the already-downloaded prefix from the response
                // body instead of truncating — preserves progress and appends only missing bytes.
                val skipBytesOn200 = if (!isResuming206 && existingBytes > 0L && !useLegacySingleEngine) {
                    existingBytes
                } else 0L
                var downloaded = if (isResuming206 || skipBytesOn200 > 0L) existingBytes else 0L
                var badBodyReason: String? = null
                var badBodyContainer: MediaContainer = MediaContainer.UNKNOWN
                body.byteStream().use { inputStream ->
                    RandomAccessFile(partFile, "rw").use { raf ->
                        if (isResuming206 || skipBytesOn200 > 0L) {
                            raf.seek(existingBytes)
                        } else {
                            raf.seek(0L)
                            raf.setLength(0L)
                        }
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        var lastTickTime = System.currentTimeMillis()
                        var bytesSinceTick = 0L
                        var checkedHeadBytes = isResuming206 || skipBytesOn200 > 0L
                        var remainingToSkip = skipBytesOn200

                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            if (isPaused.get() || isCancelled.get()) break
                            // BUG 3 FIX: Skip already-downloaded prefix when server returned 200 for a Range request
                            if (remainingToSkip > 0L) {
                                if (bytesRead.toLong() <= remainingToSkip) {
                                    remainingToSkip -= bytesRead.toLong()
                                    continue
                                }
                                val skipInBuffer = remainingToSkip.toInt()
                                val writeLen = bytesRead - skipInBuffer
                                remainingToSkip = 0L
                                raf.write(buffer, skipInBuffer, writeLen)
                                downloaded += writeLen
                                bytesSinceTick += writeLen
                                rateLimiter.throttleIfNeeded(writeLen)
                                continue
                            }
                            if (!checkedHeadBytes && bytesRead > 0) {
                                checkedHeadBytes = true
                                if (MediaContainerDetector.isHtmlPrefix(buffer, bytesRead)) {
                                    badBodyReason = "Page, not a video file"
                                    badBodyContainer = MediaContainer.HTML
                                    break
                                }
                                if (MediaContainerDetector.isHlsPrefix(buffer, bytesRead)) {
                                    badBodyReason = "HLS_PLAYLIST_DETECTED"
                                    badBodyContainer = MediaContainer.HLS
                                    break
                                }
                            }
                            raf.write(buffer, 0, bytesRead)
                            downloaded += bytesRead
                            bytesSinceTick += bytesRead
                            rateLimiter.throttleIfNeeded(bytesRead)

                            val now = System.currentTimeMillis()
                            if (now - lastTickTime >= 600L || downloaded == bytesRead.toLong()) {
                                val delta = (now - lastTickTime).coerceAtLeast(1L)
                                val speed = (bytesSinceTick * 1000L) / delta
                                lastTickTime = now
                                bytesSinceTick = 0L
                                downloadDao.updateProgress(item.id, downloaded)
                                val forcedWifi = NetworkBinder.shouldForceWifiOnly(
                                    url = activeUrl,
                                    userMarkedWifiHosts = userMarkedWifiHostsProvider(),
                                )
                                if (activeTransport == NetworkBinder.TRANSPORT_CELLULAR) {
                                    runCatching { onNetworkSpeed?.invoke(0L, speed, forcedWifi) }
                                } else {
                                    runCatching { onNetworkSpeed?.invoke(speed, 0L, forcedWifi) }
                                }
                                runCatching { onProgress?.invoke(downloaded, responseTotal, speed) }
                            }
                        }
                    }
                }
                response.close()

                if (badBodyReason == "HLS_PLAYLIST_DETECTED") {
                    return handleHlsDownload(
                        item = item.copy(streamUrl = activeUrl),
                        hlsUrl = activeUrl,
                        headersMap = activeHeadersSnapshot,
                        client = activeClient,
                        onProgress = onProgress,
                    )
                }
                if (badBodyReason != null) {
                    if (badBodyContainer == MediaContainer.HTML) {
                        val extracted = HlsMediaDownloader.fetchHtmlAndExtractMediaUrl(activeClient, activeUrl, activeHeadersSnapshot)
                        if (!extracted.isNullOrBlank() && !extracted.equals(activeUrl, ignoreCase = true)) {
                            downloadDao.updateProbeMetadata(item.id, -1L, false, null, null, extracted)
                            return download(
                                item = item.copy(streamUrl = extracted, totalBytes = -1L),
                                maxConnections = 1,
                                onProgress = onProgress,
                                onReResolveUrl = onNeedReResolve?.let { { _ -> it.invoke("nested_html") } },
                                maxRetries = maxRetries,
                                useLegacySingleEngine = useLegacySingleEngine,
                                boundClients = boundClients,
                                onNetworkSpeed = onNetworkSpeed,
                                userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                            )
                        }
                    }
                    AppLogger.dlError("single-connection body rejected id=${item.id} kind=${badBodyContainer.formatLabel}: $badBodyReason")
                    downloadDao.updateFailedWithKind(item.id, badBodyReason!!, badBodyContainer.formatLabel)
                    return false
                }

                downloadDao.updateProgress(item.id, downloaded)
                runCatching {
                    onNetworkSpeed?.invoke(0L, 0L, NetworkBinder.shouldForceWifiOnly(activeUrl, userMarkedWifiHostsProvider()))
                    onProgress?.invoke(downloaded, responseTotal, 0L)
                }

                if (isPaused.get()) {
                    AppLogger.dl("single-connection paused id=${item.id} downloaded=$downloaded")
                    downloadDao.updateStatus(item.id, DownloadStatus.PAUSED)
                    return false
                }
                if (isCancelled.get()) {
                    downloadDao.updateFailed(item.id, "Cancelled by user")
                    return false
                }
                if (downloaded <= 0L) {
                    lastError = "Downloaded 0 bytes from server"
                    attempt++
                    delay((500L shl attempt.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                // BUG 3 FIX: If server advertised Content-Length and stream truncated early,
                // do NOT fail — calculate missing bytes and fetch ONLY the missing range.
                // Next loop iteration sends Range: bytes=downloaded- and appends to .part.
                if (responseTotal > 0L && downloaded < responseTotal) {
                    val missing = responseTotal - downloaded
                    if (!trailingBonusUsed && missing <= 2L * 1024L * 1024L) {
                        trailingBonusUsed = true
                        attemptBudget += 3
                    }
                    AppLogger.dlWarn(
                        "single-connection short $missing bytes ($downloaded/$responseTotal) -> fetching remaining bytes=$downloaded-${responseTotal - 1L} (attempt ${attempt + 1}/$attemptBudget)"
                    )
                    lastError = "Incomplete stream ($downloaded / $responseTotal bytes)"
                    attempt++
                    delay((350L shl attempt.coerceAtMost(3)) + Random.nextLong(50, 180))
                    continue
                }

                if (targetFile.exists()) targetFile.delete()
                val renamed = partFile.renameTo(targetFile)
                if (renamed) {
                    if (onFinalizeStage != null) {
                        return onFinalizeStage.invoke(item.copy(streamUrl = activeUrl, totalBytes = responseTotal), targetFile, downloaded)
                    }
                    val sniffHead = ByteArray(minOf(downloaded, 64L * 1024L).toInt().coerceAtLeast(0))
                    if (sniffHead.isNotEmpty()) {
                        runCatching {
                            targetFile.inputStream().use { input ->
                                var readTotal = 0
                                while (readTotal < sniffHead.size) {
                                    val r = input.read(sniffHead, readTotal, sniffHead.size - readTotal)
                                    if (r <= 0) break
                                    readTotal += r
                                }
                            }
                        }
                    }
                    val detected = MediaContainerDetector.detectFromBytes(sniffHead)
                    val isImg = item.sourceName.contains("image", ignoreCase = true) ||
                        detected.isImage
                    val validation = MediaContainerDetector.validateCompletion(
                        actualBytes = downloaded,
                        expectedTotalBytes = if (responseTotal > 0L) responseTotal else -1L,
                        detected = detected,
                        durationMs = null,
                        isImage = isImg,
                    )
                    if (!validation.valid) {
                        val errMsg = validation.failureReason ?: "Downloaded file is corrupted or unsupported"
                        AppLogger.dlError("single-connection validation failed id=${item.id} kind=${detected.formatLabel}: $errMsg")
                        downloadDao.updateFailedWithKind(item.id, errMsg, detected.formatLabel)
                        return false
                    }
                    downloadDao.updateProgress(item.id, downloaded)
                    downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                    AppLogger.dl("single-connection COMPLETED id=${item.id} container=${detected.formatLabel} bytes=$downloaded")
                    return true
                }
                downloadDao.updateFailed(item.id, "Failed to save downloaded file")
                return false
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                AppLogger.dlWarn("single-connection retry ${attempt + 1}/$attemptBudget id=${item.id}: $lastError")
                attempt++
                if (attempt < attemptBudget && !isPaused.get() && !isCancelled.get()) {
                    delay((500L shl attempt.coerceAtMost(4)) + Random.nextLong(50, 200))
                }
            }
        }

        if (isPaused.get()) {
            downloadDao.updateStatus(item.id, DownloadStatus.PAUSED)
            return false
        }
        if (isCancelled.get()) {
            downloadDao.updateFailed(item.id, "Cancelled by user")
            return false
        }
        downloadDao.updateFailed(item.id, lastError)
        return false
    }

    private fun parseHeaders(headersJson: String): Map<String, String> {
        if (headersJson.isBlank()) return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(headersJson, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun buildEffectiveHeaders(
        rawJson: String,
        originalUrl: String,
        streamUrl: String,
    ): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        parseHeaders(rawJson).forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) merged[k] = v
        }
        if (merged.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            merged["User-Agent"] = DEFAULT_CHROME_UA
        }
        if (merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
            val refSource = originalUrl.trim().takeIf { it.startsWith("http", ignoreCase = true) }
                ?: streamUrl.trim().takeIf { it.startsWith("http", ignoreCase = true) }
            val derivedReferer = refSource?.let { raw ->
                runCatching {
                    val uri = URI(raw)
                    if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
                        "${uri.scheme}://${uri.host}/"
                    } else null
                }.getOrNull()
            }
            if (!derivedReferer.isNullOrBlank()) {
                merged["Referer"] = derivedReferer
            }
        }
        return merged
    }

    private fun applyHeaders(builder: Request.Builder, headersMap: Map<String, String>) {
        if (headersMap.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.addHeader("User-Agent", DEFAULT_CHROME_UA)
        }
        headersMap.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.addHeader(k, v)
            }
        }
    }

    companion object {
        private const val DEFAULT_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }

    private suspend fun handleHlsDownload(
        item: DownloadItemEntity,
        hlsUrl: String,
        headersMap: Map<String, String>,
        client: OkHttpClient,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)?,
    ): Boolean {
        downloadDao.updateStatus(item.id, DownloadStatus.DOWNLOADING)
        downloadDao.updateProbeMetadata(
            id = item.id,
            totalBytes = -1L,
            acceptRanges = false,
            etag = null,
            lastModified = null,
            streamUrl = hlsUrl,
        )
        val targetFile = File(item.targetFilePath)
        val result = HlsMediaDownloader.downloadHlsToMp4(
            client = client,
            playlistUrl = hlsUrl,
            headers = headersMap,
            targetFile = targetFile,
            isPaused = { isPaused.get() },
            isCancelled = { isCancelled.get() },
            onProgress = { downloaded, total, speed ->
                runCatching { onProgress?.invoke(downloaded, total, speed) }
            },
        )
        if (!result.success || result.outputFile == null) {
            when {
                isPaused.get() -> {
                    downloadDao.updateStatus(item.id, DownloadStatus.PAUSED)
                }
                isCancelled.get() -> {
                    downloadDao.updateFailedWithKind(item.id, "Cancelled by user", result.detectedContainer.formatLabel)
                }
                else -> {
                    downloadDao.updateFailedWithKind(
                        item.id,
                        result.errorMessage ?: "HLS download failed",
                        result.detectedContainer.formatLabel,
                    )
                }
            }
            return false
        }

        val outFile = result.outputFile
        val finalSize = outFile.length().coerceAtLeast(1L)
        downloadDao.updateProgress(item.id, finalSize)
        if (onFinalizeStage != null) {
            return onFinalizeStage.invoke(item.copy(totalBytes = finalSize, targetFilePath = outFile.absolutePath), outFile, finalSize)
        }
        downloadDao.updateMediaMetadata(
            id = item.id,
            targetFilePath = outFile.absolutePath,
            containerFormat = result.detectedContainer.formatLabel,
            videoCodec = if (result.detectedContainer == MediaContainer.MP4) "H.264" else null,
            audioCodec = if (result.detectedContainer == MediaContainer.MP4) "AAC" else null,
            resolutionLabel = item.resolutionLabel,
            mediaDurationMs = item.mediaDurationMs,
            mediaValidated = true,
        )
        downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
        runCatching { onProgress?.invoke(finalSize, finalSize, 0L) }
        return true
    }

    override fun pause() {
        isPaused.set(true)
    }

    override fun cancel() {
        isCancelled.set(true)
    }
}

/**
 * Shared thread-safe sliding-window bandwidth pacer across all concurrent segment workers.
 * Zero overhead when limitKbps <= 0.
 */
internal class SharedDownloadRateLimiter(limitKbps: Long) {
    private val limitBytesPerSec: Long = if (limitKbps > 0L) limitKbps * 1024L else 0L
    private val lock = Any()
    private var windowStartMs: Long = System.currentTimeMillis()
    private var bytesInWindow: Long = 0L

    suspend fun throttleIfNeeded(bytesRead: Int) {
        if (limitBytesPerSec <= 0L || bytesRead <= 0) return
        val sleepMs = synchronized(lock) {
            val now = System.currentTimeMillis()
            val elapsed = now - windowStartMs
            if (elapsed >= 1000L) {
                windowStartMs = now
                bytesInWindow = bytesRead.toLong()
                0L
            } else {
                bytesInWindow += bytesRead.toLong()
                if (bytesInWindow > limitBytesPerSec) {
                    val remainingWindow = 1000L - elapsed
                    remainingWindow.coerceIn(10L, 1000L)
                } else {
                    0L
                }
            }
        }
        if (sleepMs > 0L) {
            delay(sleepMs)
        }
    }
}
