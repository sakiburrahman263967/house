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
        .connectionPool(ConnectionPool(32, 2, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {

    private val isPaused = AtomicBoolean(false)
    private val isCancelled = AtomicBoolean(false)
    private val gson = Gson()

    suspend fun download(
        item: DownloadItemEntity,
        maxConnections: Int = 8,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)? = null,
        onReResolveUrl: (suspend (itemId: String) -> String?)? = null,
        onMirrorFallback: (suspend (itemId: String) -> String?)? = null,
        maxRetries: Int = 5,
        stallTimeoutMs: Long = 20_000L,
        speedLimitKbps: Long = 0L,
        useLegacySingleEngine: Boolean = false,
        boundClients: List<BoundNetworkClient> = emptyList(),
        onNetworkSpeed: ((wifiSpeedBps: Long, cellularSpeedBps: Long, fallbackWifiOnly: Boolean) -> Unit)? = null,
        userMarkedWifiHostsProvider: () -> Set<String> = { PrefsStore.downloadWifiOnlyHosts.value },
    ): Boolean = withContext(Dispatchers.IO) {
        isPaused.set(false)
        isCancelled.set(false)

        val effectiveConnections = maxConnections.coerceIn(1, 16)
        val effectiveRetries = maxRetries.coerceIn(1, 20)
        val effectiveStallMs = stallTimeoutMs.coerceIn(5_000L, 120_000L)
        val rateLimiter = SharedDownloadRateLimiter(speedLimitKbps)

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

        if (currentUrl.contains(".m3u8", ignoreCase = true)) {
            val reason = "HLS (.m3u8) playlists cannot be directly downloaded as MP4 yet."
            AppLogger.dlWarn("download rejected id=${item.id} host=${AppLogger.maskUrl(currentUrl)}: $reason")
            downloadDao.updateFailed(item.id, reason)
            return@withContext false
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

            val isBadProbe = probe.responseCode >= 400 ||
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

            if (probe.responseCode >= 400) {
                val reason = probe.errorReason ?: "Server returned HTTP ${probe.responseCode}"
                AppLogger.dlError("probe HTTP error id=${item.id} host=${AppLogger.maskUrl(currentUrl)}: $reason")
                downloadDao.updateFailed(item.id, reason)
                return@withContext false
            }

            if (probe.contentType?.contains("text/html", ignoreCase = true) == true) {
                val reason = "Source returned an HTML webpage instead of a media file."
                AppLogger.dlError("probe rejected HTML id=${item.id} host=${AppLogger.maskUrl(currentUrl)}")
                downloadDao.updateFailed(item.id, reason)
                return@withContext false
            }

            if (probe.contentType?.contains("mpegurl", ignoreCase = true) == true ||
                currentUrl.contains(".m3u8", ignoreCase = true)
            ) {
                val reason = "HLS playlist stream cannot be downloaded directly."
                AppLogger.dlError("probe rejected HLS id=${item.id} host=${AppLogger.maskUrl(currentUrl)}")
                downloadDao.updateFailed(item.id, reason)
                return@withContext false
            }

            val totalSize = probe.contentLength.takeIf { it > 0 } ?: item.totalBytes.takeIf { it > 0 } ?: -1L
            val acceptRanges = !useLegacySingleEngine && probe.acceptRanges && probe.contentLength > 0L

            val targetFile = File(item.targetFilePath)
            val partFile = File(item.partFilePath)
            targetFile.parentFile?.mkdirs()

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

            // 1. Pre-allocate .part file if size is known
            if (totalSize > 0) {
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

            // 3. Single-connection fallback if Range is not supported or legacy single-connection engine toggled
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
                    client = singleBound?.client ?: okHttpClient,
                    transportType = singleBound?.transportType ?: NetworkBinder.TRANSPORT_WIFI,
                    boundClients = boundClients,
                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                    rateLimiter = rateLimiter,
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
                    while (isActive && !isPaused.get() && !isCancelled.get()) {
                        delay(700)
                        flushProgress(emitCallback = true)
                    }
                }

                val workers = (0 until effectiveConnections).map { workerIdx ->
                    async(Dispatchers.IO) {
                        while (isActive && !isPaused.get() && !isCancelled.get()) {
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
                                workerIndex = workerIdx,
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
            val finalSize = partFile.length()
            val allDone = mutableSegments.all { it.isCompleted || it.startByte > it.endByte }
            if (allDone && (totalSize <= 0 || finalSize == totalSize)) {
                if (targetFile.exists()) targetFile.delete()
                val renamed = partFile.renameTo(targetFile)
                if (renamed) {
                    downloadDao.updateProgress(item.id, finalSize)
                    downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                    runCatching { onProgress?.invoke(finalSize, finalSize, 0L) }
                    AppLogger.dl("download COMPLETED id=${item.id} size=$finalSize file=${targetFile.name}")
                    return@withContext true
                }
                val renameErr = "Failed to finalize output file in downloads folder."
                AppLogger.dlError("rename failed id=${item.id}: $renameErr")
                downloadDao.updateFailed(item.id, renameErr)
                return@withContext false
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
        workerIndex: Int,
        boundClients: List<BoundNetworkClient>,
        userMarkedWifiHostsProvider: () -> Set<String>,
        maxRetries: Int,
        stallTimeoutMs: Long,
        rateLimiter: SharedDownloadRateLimiter,
        on401or403: suspend () -> Unit,
    ): Boolean {
        var retry = 0
        var stallDelayMs = 0L

        while (retry < maxRetries && segment.startByte <= segment.endByte && !isPaused.get() && !isCancelled.get()) {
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
            val client = selectedBound?.client ?: okHttpClient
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
                    val retryAfter = response.header("Retry-After")?.toLongOrNull() ?: (2L shl retry.coerceAtMost(5))
                    lastFailureReason.set("Server busy (HTTP $code)")
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                    }
                    stallDelayMs = (retryAfter * 1000L) + Random.nextLong(100, 500)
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
                    }
                    retry++
                    response.close()
                    delay((500L shl retry.coerceAtMost(5)) + Random.nextLong(50, 200))
                    continue
                }

                if (code != 206 && code != 200) {
                    lastFailureReason.set("Server returned HTTP $code")
                    if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                        NetworkBinder.markHostCellularFailed(currentUrl)
                    }
                    retry++
                    response.close()
                    delay((500L shl retry.coerceAtMost(5)) + Random.nextLong(50, 200))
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
                    return false
                }

                val body = response.body
                if (body == null) {
                    lastFailureReason.set("Empty response body from server")
                    response.close()
                    retry++
                    delay((500L shl retry.coerceAtMost(5)) + Random.nextLong(50, 200))
                    continue
                }

                body.byteStream().use { stream ->
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.seek(segment.startByte)
                        val buffer = ByteArray(32 * 1024)
                        var bytesRead: Int
                        var lastByteTime = System.currentTimeMillis()

                        while (stream.read(buffer).also { bytesRead = it } != -1) {
                            if (isPaused.get() || isCancelled.get()) break

                            raf.write(buffer, 0, bytesRead)
                            segment.startByte += bytesRead
                            segment.downloadedBytes += bytesRead
                            totalDownloaded.addAndGet(bytesRead.toLong())
                            bytesSinceLastTick.addAndGet(bytesRead.toLong())
                            if (transportType == NetworkBinder.TRANSPORT_CELLULAR) {
                                cellBytesSinceTick.addAndGet(bytesRead.toLong())
                            } else {
                                wifiBytesSinceTick.addAndGet(bytesRead.toLong())
                            }
                            rateLimiter.throttleIfNeeded(bytesRead)

                            val now = System.currentTimeMillis()
                            if (now - lastByteTime > stallTimeoutMs) {
                                if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                                    NetworkBinder.markHostCellularFailed(currentUrl)
                                }
                                break
                            }
                            lastByteTime = now

                            if (segment.startByte > segment.endByte) {
                                segment.isCompleted = true
                                break
                            }
                        }
                    }
                }
                response.close()

                if (segment.startByte > segment.endByte) {
                    segment.isCompleted = true
                    return true
                }
            } catch (e: Exception) {
                lastFailureReason.set(e.localizedMessage ?: "Socket error")
                if (transportType == NetworkBinder.TRANSPORT_CELLULAR && hasWifiFallback) {
                    NetworkBinder.markHostCellularFailed(currentUrl)
                }
                retry++
                delay((500L shl retry.coerceAtMost(5)) + Random.nextLong(50, 200))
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
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)?,
        onNetworkSpeed: ((wifiSpeedBps: Long, cellularSpeedBps: Long, fallbackWifiOnly: Boolean) -> Unit)?,
    ): Boolean {
        try {
            var activeClient = client
            var activeTransport = transportType
            val wifiClient = boundClients.firstOrNull { it.transportType == NetworkBinder.TRANSPORT_WIFI }
            val reqBuilder = Request.Builder().url(item.streamUrl)
            applyHeaders(reqBuilder, headersMap)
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
            if (!response.isSuccessful) {
                val reason = "Server returned HTTP ${response.code}"
                AppLogger.dlError("single-connection failed id=${item.id}: $reason")
                response.close()
                downloadDao.updateFailed(item.id, reason)
                return false
            }

            val cType = response.header("Content-Type").orEmpty()
            if (cType.contains("text/html", ignoreCase = true) || cType.contains("mpegurl", ignoreCase = true)) {
                val reason = if (cType.contains("mpegurl", ignoreCase = true)) {
                    "HLS playlist stream cannot be downloaded directly."
                } else {
                    "Server returned HTML page instead of video stream."
                }
                AppLogger.dlError("single-connection rejected id=${item.id}: $reason")
                response.close()
                downloadDao.updateFailed(item.id, reason)
                return false
            }

            val responseTotal = response.body?.contentLength()?.takeIf { it > 0 } ?: totalSize
            if (responseTotal > 0 && responseTotal != totalSize) {
                downloadDao.updateProbeMetadata(
                    id = item.id,
                    totalBytes = responseTotal,
                    acceptRanges = false,
                    etag = response.header("ETag"),
                    lastModified = response.header("Last-Modified"),
                    streamUrl = item.streamUrl,
                )
            }

            val body = response.body ?: run {
                response.close()
                downloadDao.updateFailed(item.id, "Empty response body")
                return false
            }

            var downloaded = 0L
            body.byteStream().use { inputStream ->
                partFile.outputStream().use { outputStream ->
                    val buffer = ByteArray(64 * 1024)
                    var bytesRead: Int
                    var lastTickTime = System.currentTimeMillis()
                    var bytesSinceTick = 0L

                    while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                        if (isPaused.get() || isCancelled.get()) break
                        outputStream.write(buffer, 0, bytesRead)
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
                    outputStream.flush()
                }
            }
            response.close()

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
                val reason = "Downloaded 0 bytes from server"
                AppLogger.dlError("single-connection failed id=${item.id}: $reason")
                downloadDao.updateFailed(item.id, reason)
                return false
            }

            if (targetFile.exists()) targetFile.delete()
            val renamed = partFile.renameTo(targetFile)
            if (renamed) {
                downloadDao.updateProgress(item.id, downloaded)
                downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                AppLogger.dl("single-connection COMPLETED id=${item.id} bytes=$downloaded")
                return true
            }
            downloadDao.updateFailed(item.id, "Failed to save downloaded file")
        } catch (e: Exception) {
            val reason = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            AppLogger.dlError("single-connection exception id=${item.id}: $reason", e)
            downloadDao.updateFailed(item.id, reason)
        }
        return false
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

    fun pause() {
        isPaused.set(true)
    }

    fun cancel() {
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
