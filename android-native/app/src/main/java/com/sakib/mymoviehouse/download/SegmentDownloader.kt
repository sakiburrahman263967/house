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
        val rateLimiter = SharedDownloadRateLimiter(speedLimitKbps)
        val activeOkHttp = if (effectiveStallMs != 30_000L) {
            okHttpClient.newBuilder()
                .readTimeout(effectiveStallMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            okHttpClient
        }

        val headersMap = parseHeaders(item.headersJson)
        var currentUrl = item.streamUrl.trim()

        if (!currentUrl.startsWith("http://", ignoreCase = true) &&
            !currentUrl.startsWith("https://", ignoreCase = true)
        ) {
            val reason = "Source URL is not a direct HTTP/HTTPS media link."
            AppLogger.dlError("download rejected id=${item.id}: $reason")
            downloadDao.updateFailed(item.id, reason)
            return@withContext false
        }

        var htmlExtractAttempted = false

        if (currentUrl.contains(".m3u8", ignoreCase = true)) {
            AppLogger.dl("format-check: kind=HLS bytes=0 host=${DownloadEngine.maskHostName(currentUrl)}")
            return@withContext HlsMediaDownloader.downloadHls(
                item = item,
                playlistUrl = currentUrl,
                headers = headersMap,
                okHttpClient = activeOkHttp,
                downloadDao = downloadDao,
                isPaused = isPaused,
                isCancelled = isCancelled,
                onProgress = onProgress,
                onFinalizeStage = onFinalizeStage,
            )
        }

        try {
            downloadDao.clearError(item.id)
            downloadDao.updateStatus(item.id, DownloadStatus.PROBING)
            AppLogger.dl(
                "probe start id=${item.id} host=${AppLogger.maskUrl(currentUrl)} headers=${AppLogger.maskHeaders(headersMap)} conns=$effectiveConnections legacy=$useLegacySingleEngine limitKbps=$speedLimitKbps"
            )

            var probe = DownloadEngine.probeUrl(currentUrl, headersMap)
            val resolvedProbeUrl = probe.resolvedUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
            if (resolvedProbeUrl != null) {
                currentUrl = resolvedProbeUrl
            }

            if (probe.contentType?.contains("text/html", ignoreCase = true) == true && !htmlExtractAttempted) {
                htmlExtractAttempted = true
                val extractedUrl = tryExtractDirectUrlFromHtmlPage(activeOkHttp, currentUrl, headersMap)
                if (!extractedUrl.isNullOrBlank() && extractedUrl != currentUrl) {
                    AppLogger.dl("html-extract hop id=${item.id} fromHost=${DownloadEngine.maskHostName(currentUrl)} toHost=${DownloadEngine.maskHostName(extractedUrl)}")
                    currentUrl = extractedUrl
                    if (currentUrl.contains(".m3u8", ignoreCase = true)) {
                        AppLogger.dl("format-check: kind=HLS bytes=0 host=${DownloadEngine.maskHostName(currentUrl)}")
                        return@withContext HlsMediaDownloader.downloadHls(
                            item = item.copy(streamUrl = currentUrl),
                            playlistUrl = currentUrl,
                            headers = headersMap,
                            okHttpClient = activeOkHttp,
                            downloadDao = downloadDao,
                            isPaused = isPaused,
                            isCancelled = isCancelled,
                            onProgress = onProgress,
                            onFinalizeStage = onFinalizeStage,
                        )
                    }
                    probe = DownloadEngine.probeUrl(currentUrl, headersMap)
                    probe.resolvedUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let {
                        currentUrl = it
                    }
                }
            }

            val isBadProbe = probe.responseCode >= 400 ||
                probe.responseCode <= 0 ||
                probe.contentType?.contains("text/html", ignoreCase = true) == true ||
                probe.contentType?.contains("mpegurl", ignoreCase = true) == true ||
                (probe.contentLength <= 0 && !probe.acceptRanges && probe.responseCode !in 200..299)

            if (isBadProbe) {
                val reResolved = onReResolveUrl?.invoke(item.id) ?: onMirrorFallback?.invoke(item.id)
                if (!reResolved.isNullOrBlank()) {
                    currentUrl = reResolved
                    probe = DownloadEngine.probeUrl(currentUrl, headersMap)
                    probe.resolvedUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let {
                        currentUrl = it
                    }
                }
            }

            if (probe.contentType?.contains("mpegurl", ignoreCase = true) == true ||
                currentUrl.contains(".m3u8", ignoreCase = true)
            ) {
                AppLogger.dl("format-check: kind=HLS bytes=0 host=${DownloadEngine.maskHostName(currentUrl)}")
                return@withContext HlsMediaDownloader.downloadHls(
                    item = item.copy(streamUrl = currentUrl),
                    playlistUrl = currentUrl,
                    headers = headersMap,
                    okHttpClient = activeOkHttp,
                    downloadDao = downloadDao,
                    isPaused = isPaused,
                    isCancelled = isCancelled,
                    onProgress = onProgress,
                    onFinalizeStage = onFinalizeStage,
                )
            }

            if (probe.contentType?.contains("text/html", ignoreCase = true) == true) {
                val reason = "Could not find the video file on this page"
                AppLogger.dl("format-check: kind=HTML bytes=0 host=${DownloadEngine.maskHostName(currentUrl)}")
                AppLogger.dlError("probe rejected HTML id=${item.id} host=${AppLogger.maskUrl(currentUrl)}")
                runCatching {
                    downloadDao.updateMediaMetadata(
                        id = item.id,
                        targetFilePath = item.targetFilePath,
                        containerFormat = MediaContainer.HTML.formatLabel,
                        videoCodec = null,
                        audioCodec = null,
                        resolutionLabel = null,
                        mediaDurationMs = 0L,
                        mediaValidated = false,
                    )
                }
                downloadDao.updateFailed(item.id, reason)
                return@withContext false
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

            // If a SAF move failed previously, the staged targetFile already has the full bytes -> jump straight to move!
            if (onFinalizeStage != null && targetFile.exists() && targetFile.length() > 0L &&
                (item.totalBytes <= 0L || targetFile.length() == item.totalBytes)
            ) {
                AppLogger.dl("resuming SAF finalize from existing staging file id=${item.id} size=${targetFile.length()}")
                return@withContext onFinalizeStage.invoke(item, targetFile, targetFile.length())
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
                    headersMap = headersMap,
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
                val currentDownloaded = totalDownloaded.get().coerceAtMost(totalSize)
                downloadDao.updateProgress(item.id, currentDownloaded)
                segmentsLock.withLock {
                    mutableSegments.forEach { seg ->
                        val entity = dbSegments.firstOrNull { it.segmentIndex == seg.segmentIndex }
                        if (entity != null) {
                            downloadDao.updateSegmentProgress(entity.segmentId, seg.downloadedBytes, seg.isCompleted)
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
                                targetSegment = mutableSegments.firstOrNull { !it.isCompleted && it.startByte <= it.endByte }
                                if (targetSegment == null) {
                                    val stolen = DownloadEngine.workStealingSplit(mutableSegments)
                                    if (stolen != null) {
                                        targetSegment = stolen
                                        val updatedEntities = mutableSegments.map { seg ->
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
                                        downloadDao.replaceSegments(item.id, updatedEntities)
                                        dbSegments = downloadDao.getSegmentsForDownload(item.id)
                                        AppLogger.dl("worker=$workerIdx work-steal seg=${stolen.segmentIndex} range=${stolen.startByte}-${stolen.endByte}")
                                    }
                                }
                            }

                            val seg = targetSegment ?: break
                            val success = downloadSegmentWithRetry(
                                urlProvider = { currentUrl },
                                headersMap = headersMap,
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
                                    val fresh = onReResolveUrl?.invoke(item.id) ?: onMirrorFallback?.invoke(item.id)
                                    if (!fresh.isNullOrBlank()) currentUrl = fresh
                                },
                            )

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

            // 5. Final integrity check & atomic rename
            val allDone = mutableSegments.all { it.isCompleted || it.startByte > it.endByte }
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
                    AppLogger.dl("format-check: kind=${detected.formatLabel} bytes=$finalSize host=${DownloadEngine.maskHostName(currentUrl)}")
                    val isImg = item.sourceName.contains("image", ignoreCase = true) ||
                        detected.isImage
                    val validation = MediaContainerDetector.validateCompletion(
                        actualBytes = finalSize,
                        expectedTotalBytes = if (totalSize > 0L) totalSize else -1L,
                        detected = detected,
                        durationMs = null,
                        isImage = isImg,
                    )
                    runCatching {
                        downloadDao.updateMediaMetadata(
                            id = item.id,
                            targetFilePath = targetFile.absolutePath,
                            containerFormat = detected.formatLabel,
                            videoCodec = null,
                            audioCodec = null,
                            resolutionLabel = null,
                            mediaDurationMs = 0L,
                            mediaValidated = validation.valid,
                        )
                    }
                    if (!validation.valid) {
                        val errMsg = validation.failureReason ?: "Downloaded file is corrupted or unsupported"
                        AppLogger.dlError("multi-connection validation failed id=${item.id} kind=${detected.formatLabel}: $errMsg")
                        downloadDao.updateFailed(item.id, errMsg)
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

            // 6. Automatic graceful fallback to Single-Connection with retries if server ignored Range
            //    or rejected/throttled parallel TCP connections (429/503/403/EOF)
            if (!fatalHtmlError.get() && (rangeIgnoredByServer.get() || !allDone)) {
                AppLogger.dlWarn(
                    "multi-connection incomplete (rangeIgnored=${rangeIgnoredByServer.get()}, reason=${lastFailureReason.get()}) -> falling back to single-connection retry for id=${item.id}"
                )
                downloadDao.deleteSegmentsForDownload(item.id)
                downloadDao.updateProgress(item.id, 0L)
                if (partFile.exists()) {
                    RandomAccessFile(partFile, "rw").use { it.setLength(0L) }
                }
                val singleBound = NetworkBinder.selectBoundClientForWorker(
                    url = currentUrl,
                    boundClients = boundClients,
                    workerIndex = 0,
                    userMarkedWifiHosts = userMarkedWifiHostsProvider(),
                )
                return@withContext downloadSingleConnection(
                    item = item.copy(streamUrl = currentUrl, totalBytes = totalSize),
                    headersMap = headersMap,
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
        headersMap: Map<String, String>,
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
            segment.startByte <= segment.endByte &&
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

            try {
                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .addHeader("Range", "bytes=${segment.startByte}-${segment.endByte}")
                applyHeaders(reqBuilder, headersMap)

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

                if (code == 401 || code == 403 || code == 410) {
                    lastFailureReason.set("Access denied or expired link (HTTP $code)")
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                    } else {
                        on401or403()
                    }
                    retry++
                    response.close()
                    continue
                }

                if (code == 200 && segment.startByte > 0L) {
                    lastFailureReason.set("Server ignored Range header (HTTP 200 on offset ${segment.startByte})")
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                        retry++
                        response.close()
                        delay((400L shl retry.coerceAtMost(4)) + Random.nextLong(50, 150))
                        continue
                    }
                    // Stop waiting across 8 workers and immediately fall back to single-connection mode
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
                    lastFailureReason.set("Server returned HTML page instead of video stream")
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
                        raf.seek(segment.startByte)
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        var lastByteTime = System.currentTimeMillis()
                        var checkedHeadBytes = segment.startByte > 0L

                        while (stream.read(buffer).also { bytesRead = it } != -1) {
                            if (isPaused.get() || isCancelled.get() || rangeIgnoredByServer.get()) break
                            if (!checkedHeadBytes && bytesRead > 0) {
                                checkedHeadBytes = true
                                val headContainer = MediaContainerDetector.detectFromBytes(buffer, bytesRead)
                                AppLogger.dl("format-check: kind=${headContainer.formatLabel} bytes=$bytesRead host=${DownloadEngine.maskHostName(currentUrl)}")
                                if (headContainer.isErrorPage) {
                                    val errReason = MediaContainerDetector.validateCompletion(
                                        actualBytes = bytesRead.toLong(),
                                        expectedTotalBytes = -1L,
                                        detected = headContainer,
                                        durationMs = null,
                                        isImage = false,
                                    ).failureReason ?: "Invalid media container (${headContainer.formatLabel})"
                                    lastFailureReason.set(errReason)
                                    fatalHtmlError.set(true)
                                    break
                                }
                            }

                            val remainingInSegment = segment.endByte - segment.startByte + 1L
                            if (remainingInSegment <= 0L) {
                                segment.isCompleted = true
                                break
                            }

                            val toWrite = minOf(bytesRead.toLong(), remainingInSegment).toInt()
                            raf.write(buffer, 0, toWrite)
                            segment.startByte += toWrite
                            segment.downloadedBytes += toWrite
                            totalDownloaded.addAndGet(toWrite.toLong())
                            bytesSinceLastTick.addAndGet(toWrite.toLong())
                            if (transportType == NetworkBinder.TRANSPORT_CELLULAR) {
                                cellBytesSinceTick.addAndGet(toWrite.toLong())
                            } else {
                                wifiBytesSinceTick.addAndGet(toWrite.toLong())
                            }
                            rateLimiter.throttleIfNeeded(toWrite)

                            if (segment.startByte > segment.endByte) {
                                segment.isCompleted = true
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

                if (segment.startByte > segment.endByte) {
                    segment.isCompleted = true
                    return true
                }
                // Stream ended cleanly before reaching endByte -> retry remainder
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
        return segment.isCompleted
    }

    private suspend fun downloadSingleConnection(
        item: DownloadItemEntity,
        headersMap: Map<String, String>,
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
        var lastError = "Download failed"
        val wifiClient = boundClients.firstOrNull { it.transportType == NetworkBinder.TRANSPORT_WIFI }
        var activeClient = client
        var activeTransport = transportType

        while (attempt < maxRetries && !isPaused.get() && !isCancelled.get()) {
            try {
                val existingBytes = if (!useLegacySingleEngine && partFile.exists()) {
                    partFile.length().coerceAtLeast(0L)
                } else {
                    0L
                }
                if (totalSize > 0L && existingBytes >= totalSize) {
                    if (existingBytes > totalSize) {
                        RandomAccessFile(partFile, "rw").use { it.setLength(totalSize) }
                    }
                    if (targetFile.exists()) targetFile.delete()
                    if (partFile.renameTo(targetFile)) {
                        downloadDao.updateProgress(item.id, totalSize)
                        downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                        runCatching { onProgress?.invoke(totalSize, totalSize, 0L) }
                        return true
                    }
                }

                val reqBuilder = Request.Builder().url(item.streamUrl)
                applyHeaders(reqBuilder, headersMap)
                if (!useLegacySingleEngine && existingBytes > 0L) {
                    reqBuilder.addHeader("Range", "bytes=$existingBytes-")
                }

                var response = try {
                    activeClient.newCall(reqBuilder.build()).execute()
                } catch (e: Exception) {
                    if (activeTransport == NetworkBinder.TRANSPORT_CELLULAR && wifiClient != null) {
                        NetworkBinder.markHostCellularFailed(item.streamUrl)
                        activeClient = wifiClient.client
                        activeTransport = NetworkBinder.TRANSPORT_WIFI
                        activeClient.newCall(reqBuilder.build()).execute()
                    } else {
                        throw e
                    }
                }

                if (!response.isSuccessful && activeTransport == NetworkBinder.TRANSPORT_CELLULAR && wifiClient != null) {
                    response.close()
                    NetworkBinder.markHostCellularFailed(item.streamUrl)
                    activeClient = wifiClient.client
                    activeTransport = NetworkBinder.TRANSPORT_WIFI
                    response = activeClient.newCall(reqBuilder.build()).execute()
                }

                if (response.code == 416 && existingBytes > 0L) {
                    // Existing .part is likely complete or range invalid -> reset and retry full GET
                    response.close()
                    runCatching { partFile.delete() }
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

                if (!response.isSuccessful) {
                    lastError = "Server returned HTTP ${response.code}"
                    AppLogger.dlError("single-connection HTTP error id=${item.id}: $lastError (attempt ${attempt + 1}/$maxRetries)")
                    val code = response.code
                    response.close()
                    if (code == 404 || code == 410) {
                        downloadDao.updateFailed(item.id, lastError)
                        return false
                    }
                    attempt++
                    delay((500L shl attempt.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                val cType = response.header("Content-Type").orEmpty()
                if (cType.contains("mpegurl", ignoreCase = true) || item.streamUrl.contains(".m3u8", ignoreCase = true)) {
                    response.close()
                    AppLogger.dl("format-check: kind=HLS bytes=0 host=${DownloadEngine.maskHostName(item.streamUrl)}")
                    return HlsMediaDownloader.downloadHls(
                        item = item,
                        playlistUrl = item.streamUrl,
                        headers = headersMap,
                        okHttpClient = activeClient,
                        downloadDao = downloadDao,
                        isPaused = isPaused,
                        isCancelled = isCancelled,
                        onProgress = onProgress,
                        onFinalizeStage = onFinalizeStage,
                    )
                }
                if (cType.contains("text/html", ignoreCase = true)) {
                    val htmlPreview = runCatching {
                        val b = response.body?.byteStream()
                        if (b != null) {
                            val buf = ByteArray(512 * 1024)
                            var r = 0
                            while (r < buf.size) {
                                val n = b.read(buf, r, buf.size - r)
                                if (n <= 0) break
                                r += n
                            }
                            String(buf, 0, r, Charsets.UTF_8)
                        } else ""
                    }.getOrDefault("")
                    response.close()
                    val extracted = HtmlMediaExtractor.extractDirectMediaUrl(htmlPreview, item.streamUrl)
                    if (!extracted.isNullOrBlank() && extracted != item.streamUrl) {
                        AppLogger.dl("html-extract single-hop id=${item.id} toHost=${DownloadEngine.maskHostName(extracted)}")
                        val updatedItem = item.copy(streamUrl = extracted)
                        if (extracted.contains(".m3u8", ignoreCase = true)) {
                            return HlsMediaDownloader.downloadHls(
                                item = updatedItem,
                                playlistUrl = extracted,
                                headers = headersMap,
                                okHttpClient = activeClient,
                                downloadDao = downloadDao,
                                isPaused = isPaused,
                                isCancelled = isCancelled,
                                onProgress = onProgress,
                                onFinalizeStage = onFinalizeStage,
                            )
                        }
                        return downloadSingleConnection(
                            item = updatedItem,
                            headersMap = headersMap,
                            partFile = partFile,
                            targetFile = targetFile,
                            totalSize = -1L,
                            client = activeClient,
                            transportType = activeTransport,
                            boundClients = boundClients,
                            userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                            rateLimiter = rateLimiter,
                            maxRetries = maxRetries,
                            useLegacySingleEngine = useLegacySingleEngine,
                            onProgress = onProgress,
                            onNetworkSpeed = onNetworkSpeed,
                        )
                    }
                    val reason = "Could not find the video file on this page"
                    AppLogger.dl("format-check: kind=HTML bytes=0 host=${DownloadEngine.maskHostName(item.streamUrl)}")
                    AppLogger.dlError("single-connection rejected id=${item.id}: $reason")
                    runCatching {
                        downloadDao.updateMediaMetadata(
                            id = item.id,
                            targetFilePath = item.targetFilePath,
                            containerFormat = MediaContainer.HTML.formatLabel,
                            videoCodec = null,
                            audioCodec = null,
                            resolutionLabel = null,
                            mediaDurationMs = 0L,
                            mediaValidated = false,
                        )
                    }
                    downloadDao.updateFailed(item.id, reason)
                    return false
                }

                val isResuming206 = response.code == 206 && existingBytes > 0L && !useLegacySingleEngine
                val bodyLen = response.body?.contentLength()?.takeIf { it > 0L } ?: -1L
                val responseTotal = when {
                    isResuming206 && bodyLen > 0L -> existingBytes + bodyLen
                    bodyLen > 0L -> bodyLen
                    else -> totalSize
                }
                if (responseTotal > 0 && responseTotal != totalSize) {
                    downloadDao.updateProbeMetadata(
                        id = item.id,
                        totalBytes = responseTotal,
                        acceptRanges = response.code == 206,
                        etag = response.header("ETag"),
                        lastModified = response.header("Last-Modified"),
                        streamUrl = item.streamUrl,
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

                var downloaded = if (isResuming206) existingBytes else 0L
                var badBodyReason: String? = null
                var badContainer: MediaContainer? = null
                body.byteStream().use { inputStream ->
                    RandomAccessFile(partFile, "rw").use { raf ->
                        if (isResuming206) {
                            raf.seek(existingBytes)
                        } else {
                            raf.seek(0L)
                            raf.setLength(0L)
                        }
                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        var lastTickTime = System.currentTimeMillis()
                        var bytesSinceTick = 0L
                        var checkedHeadBytes = isResuming206

                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            if (isPaused.get() || isCancelled.get()) break
                            if (!checkedHeadBytes && bytesRead > 0) {
                                checkedHeadBytes = true
                                val headContainer = MediaContainerDetector.detectFromBytes(buffer, bytesRead)
                                AppLogger.dl("format-check: kind=${headContainer.formatLabel} bytes=$bytesRead host=${DownloadEngine.maskHostName(item.streamUrl)}")
                                if (headContainer.isErrorPage) {
                                    badContainer = headContainer
                                    badBodyReason = MediaContainerDetector.validateCompletion(
                                        actualBytes = bytesRead.toLong(),
                                        expectedTotalBytes = -1L,
                                        detected = headContainer,
                                        durationMs = null,
                                        isImage = false,
                                    ).failureReason ?: "Invalid container (${headContainer.formatLabel})"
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
                                    url = item.streamUrl,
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

                if (badBodyReason != null) {
                    AppLogger.dlError("single-connection body rejected id=${item.id} kind=${badContainer?.formatLabel}: $badBodyReason")
                    if (badContainer != null) {
                        runCatching {
                            downloadDao.updateMediaMetadata(
                                id = item.id,
                                targetFilePath = item.targetFilePath,
                                containerFormat = badContainer!!.formatLabel,
                                videoCodec = null,
                                audioCodec = null,
                                resolutionLabel = null,
                                mediaDurationMs = 0L,
                                mediaValidated = false,
                            )
                        }
                    }
                    downloadDao.updateFailed(item.id, badBodyReason!!)
                    return false
                }

                downloadDao.updateProgress(item.id, downloaded)
                runCatching {
                    onNetworkSpeed?.invoke(0L, 0L, NetworkBinder.shouldForceWifiOnly(item.streamUrl, userMarkedWifiHostsProvider()))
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

                // If server told us Content-Length and stream truncated early, retry resuming from current offset
                if (responseTotal > 0L && downloaded < responseTotal && !useLegacySingleEngine) {
                    AppLogger.dlWarn("single-connection truncated at $downloaded/$responseTotal -> retrying resume (attempt ${attempt + 1}/$maxRetries)")
                    lastError = "Incomplete stream ($downloaded / $responseTotal bytes)"
                    attempt++
                    delay((400L shl attempt.coerceAtMost(4)) + Random.nextLong(50, 200))
                    continue
                }

                if (targetFile.exists()) targetFile.delete()
                val renamed = partFile.renameTo(targetFile)
                if (renamed) {
                    if (onFinalizeStage != null) {
                        return onFinalizeStage.invoke(item, targetFile, downloaded)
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
                    AppLogger.dl("format-check: kind=${detected.formatLabel} bytes=$downloaded host=${DownloadEngine.maskHostName(item.streamUrl)}")
                    val isImg = item.sourceName.contains("image", ignoreCase = true) ||
                        detected.isImage
                    val validation = MediaContainerDetector.validateCompletion(
                        actualBytes = downloaded,
                        expectedTotalBytes = if (responseTotal > 0L) responseTotal else -1L,
                        detected = detected,
                        durationMs = null,
                        isImage = isImg,
                    )
                    runCatching {
                        downloadDao.updateMediaMetadata(
                            id = item.id,
                            targetFilePath = targetFile.absolutePath,
                            containerFormat = detected.formatLabel,
                            videoCodec = null,
                            audioCodec = null,
                            resolutionLabel = null,
                            mediaDurationMs = 0L,
                            mediaValidated = validation.valid,
                        )
                    }
                    if (!validation.valid) {
                        val errMsg = validation.failureReason ?: "Downloaded file is corrupted or unsupported"
                        AppLogger.dlError("single-connection validation failed id=${item.id} kind=${detected.formatLabel}: $errMsg")
                        downloadDao.updateFailed(item.id, errMsg)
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
                AppLogger.dlWarn("single-connection retry ${attempt + 1}/$maxRetries id=${item.id}: $lastError")
                attempt++
                if (attempt < maxRetries && !isPaused.get() && !isCancelled.get()) {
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

    private fun tryExtractDirectUrlFromHtmlPage(
        client: OkHttpClient,
        url: String,
        headersMap: Map<String, String>,
    ): String? {
        return runCatching {
            val req = Request.Builder().url(url).apply {
                applyHeaders(this, headersMap)
            }.build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val stream = resp.body?.byteStream() ?: return@use null
                val buf = ByteArray(512 * 1024)
                var total = 0
                while (total < buf.size) {
                    val r = stream.read(buf, total, buf.size - total)
                    if (r <= 0) break
                    total += r
                }
                if (total <= 0) return@use null
                val html = String(buf, 0, total, Charsets.UTF_8)
                HtmlMediaExtractor.extractDirectMediaUrl(html, url)
            }
        }.getOrNull()
    }

    private fun parseHeaders(headersJson: String): Map<String, String> {
        if (headersJson.isBlank()) return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(headersJson, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun applyHeaders(builder: Request.Builder, headersMap: Map<String, String>) {
        if (headersMap.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
        }
        headersMap.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.addHeader(k, v)
            }
        }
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
