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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Kotlin adapter over the Rust `mmh-downloader` UniFFI crate implementing the same
 * [DownloaderEngine] interface as [SegmentDownloader].
 *
 * Maps Rust engine callbacks (`onProbe`, `onProgress`, `onNeedNewUrl`, `onError`, `onDone`)
 * to Room DAO updates, foreground notification progress callbacks, and expired-link
 * re-resolution. Falls back once to [SegmentDownloader] if the Rust engine is unavailable
 * or reports an `"INTERNAL"` error.
 */
class RustDownloadAdapter(
    private val downloadDao: DownloadDao,
    private val bridge: RustEngineBridge = PlatformRustEngineBridge,
    private val onFinalizeStage: (suspend (DownloadItemEntity, File, Long) -> Boolean)? = null,
    private val fallbackFactory: (DownloadDao) -> DownloaderEngine = { dao -> SegmentDownloader(dao, onFinalizeStage = onFinalizeStage) },
    private val perHostCapProvider: () -> Int = { PrefsStore.downloadHostCap.value },
) : DownloaderEngine {

    private sealed interface Outcome {
        data class Done(val path: String) : Outcome
        data class Error(val code: String, val message: String) : Outcome
    }

    private val isPaused = AtomicBoolean(false)
    private val isCancelled = AtomicBoolean(false)
    private val hasFallenBack = AtomicBoolean(false)
    private val activeJobId = AtomicReference<String?>(null)
    private val activeFallback = AtomicReference<DownloaderEngine?>(null)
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
        activeJobId.set(item.id)
        activeFallback.set(null)

        val currentUrl = item.streamUrl.trim()
        if (!currentUrl.startsWith("http://", ignoreCase = true) &&
            !currentUrl.startsWith("https://", ignoreCase = true)
        ) {
            val reason = "Source URL is not a direct HTTP/HTTPS media link."
            AppLogger.dlError("rust download rejected id=${item.id}: $reason")
            downloadDao.updateFailed(item.id, reason)
            return@withContext false
        }

        if (currentUrl.contains(".m3u8", ignoreCase = true)) {
            return@withContext fallbackOnce(
                reason = "HLS (.m3u8) handled by Kotlin segment remuxer",
                item = item,
                maxConnections = maxConnections,
                onProgress = onProgress,
                onReResolveUrl = onReResolveUrl,
                onMirrorFallback = onMirrorFallback,
                maxRetries = maxRetries,
                stallTimeoutMs = stallTimeoutMs,
                speedLimitKbps = speedLimitKbps,
                useLegacySingleEngine = useLegacySingleEngine,
                boundClients = boundClients,
                onNetworkSpeed = onNetworkSpeed,
                userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
            )
        }

        val latestItem = runCatching { downloadDao.getDownloadById(item.id) }.getOrNull() ?: item
        val preStagedFile = File(item.targetFilePath)
        if (onFinalizeStage != null && latestItem.mediaValidated && preStagedFile.exists() && preStagedFile.length() > 0L &&
            (item.totalBytes <= 0L || preStagedFile.length() == item.totalBytes)
        ) {
            AppLogger.dl("rust resuming SAF finalize from existing validated staging file id=${item.id} size=${preStagedFile.length()}")
            return@withContext onFinalizeStage.invoke(latestItem, preStagedFile, preStagedFile.length())
        }
        if (!latestItem.mediaValidated && preStagedFile.exists() && !File(item.partFilePath).exists()) {
            AppLogger.dlWarn("rust discarding unvalidated staging file before re-download id=${item.id} file=${preStagedFile.name}")
            runCatching { preStagedFile.delete() }
        }

        if (!bridge.isAvailable()) {
            return@withContext fallbackOnce(
                reason = "Rust native library unavailable (${bridge.engineVersion()})",
                item = item,
                maxConnections = maxConnections,
                onProgress = onProgress,
                onReResolveUrl = onReResolveUrl,
                onMirrorFallback = onMirrorFallback,
                maxRetries = maxRetries,
                stallTimeoutMs = stallTimeoutMs,
                speedLimitKbps = speedLimitKbps,
                useLegacySingleEngine = useLegacySingleEngine,
                boundClients = boundClients,
                onNetworkSpeed = onNetworkSpeed,
                userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
            )
        }

        val headersMap = parseHeaders(item.headersJson)
        val existingSegments = runCatching { downloadDao.getSegmentsForDownload(item.id) }
            .getOrDefault(emptyList())

        val jobSpec = RustJobSpec(
            id = item.id,
            url = currentUrl,
            headers = headersMap,
            destPath = item.targetFilePath,
            partPath = item.partFilePath,
            connections = maxConnections.coerceIn(1, 16),
            speedLimitKbps = speedLimitKbps.coerceAtLeast(0L),
            retryCount = maxRetries.coerceIn(1, 20),
            stallTimeoutSec = (stallTimeoutMs / 1000L).toInt().coerceIn(5, 120),
            savedSegments = existingSegments.map {
                RustSegmentSpec(
                    segmentIndex = it.segmentIndex,
                    startByte = it.startByte,
                    endByte = it.endByte,
                    downloadedBytes = it.currentDownloadedBytes,
                    isCompleted = it.isCompleted,
                )
            },
            etag = item.etag,
            lastModified = item.lastModified,
            totalBytes = item.totalBytes.takeIf { it > 0L },
            perHostCap = perHostCapProvider().coerceIn(1, 32),
            useLegacySingleEngine = useLegacySingleEngine,
        )

        downloadDao.clearError(item.id)
        downloadDao.updateStatus(item.id, DownloadStatus.PROBING)
        AppLogger.dl(
            "rust start id=${item.id} host=${AppLogger.maskUrl(currentUrl)} headers=${AppLogger.maskHeaders(headersMap)} conns=${jobSpec.connections} resumeSegs=${jobSpec.savedSegments.size}"
        )

        val callbackScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dbQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        val dbDrainJob = callbackScope.launch {
            for (op in dbQueue) {
                runCatching { op() }
            }
        }
        val deferred = CompletableDeferred<Outcome>()
        var latestTotalBytes = item.totalBytes.takeIf { it > 0L } ?: -1L
        var lastSegmentPersistMs = 0L

        val listener = object : RustListener {
            override fun onProbe(info: RustProbeInfo) {
                val resolvedTotal = info.contentLength?.takeIf { it > 0L } ?: latestTotalBytes
                latestTotalBytes = resolvedTotal
                val resolvedUrl = info.finalUrl?.takeIf { it.startsWith("http", ignoreCase = true) } ?: currentUrl

                AppLogger.dl(
                    "rust probe id=${item.id} host=${info.resolvedHost} code=${info.responseCode} len=$resolvedTotal ranges=${info.acceptRanges}"
                )

                dbQueue.trySend {
                    val etagChanged = !item.etag.isNullOrBlank() && !info.etag.isNullOrBlank() && item.etag != info.etag
                    val lastModChanged = !item.lastModified.isNullOrBlank() && !info.lastModified.isNullOrBlank() && item.lastModified != info.lastModified
                    val lenChanged = item.totalBytes > 0L && (info.contentLength ?: -1L) > 0L && item.totalBytes != info.contentLength
                    if (existingSegments.isNotEmpty() && (etagChanged || lastModChanged || lenChanged)) {
                        runCatching {
                            downloadDao.deleteSegmentsForDownload(item.id)
                            downloadDao.updateProgress(item.id, 0L)
                        }
                    }

                    runCatching {
                        downloadDao.updateProbeMetadata(
                            id = item.id,
                            totalBytes = resolvedTotal,
                            acceptRanges = info.acceptRanges && !useLegacySingleEngine,
                            etag = info.etag,
                            lastModified = info.lastModified,
                            streamUrl = resolvedUrl,
                        )
                        downloadDao.updateStatus(item.id, DownloadStatus.DOWNLOADING)
                    }
                }
            }

            override fun onProgress(
                downloadedBytes: Long,
                totalBytes: Long?,
                speedBps: Long,
                segments: List<RustSegmentSpec>,
            ) {
                val effectiveTotal = totalBytes?.takeIf { it > 0L } ?: latestTotalBytes
                latestTotalBytes = effectiveTotal
                dbQueue.trySend {
                    runCatching { downloadDao.updateProgress(item.id, downloadedBytes) }
                    val now = System.currentTimeMillis()
                    if (segments.isNotEmpty() && now - lastSegmentPersistMs >= 900L) {
                        lastSegmentPersistMs = now
                        runCatching {
                            downloadDao.replaceSegments(
                                item.id,
                                segments.map { seg ->
                                    DownloadSegmentEntity(
                                        downloadId = item.id,
                                        segmentIndex = seg.segmentIndex,
                                        startByte = seg.startByte,
                                        endByte = seg.endByte,
                                        currentDownloadedBytes = seg.downloadedBytes,
                                        isCompleted = seg.isCompleted,
                                    )
                                },
                            )
                        }
                    }
                }
                val forcedWifi = NetworkBinder.shouldForceWifiOnly(
                    url = currentUrl,
                    userMarkedWifiHosts = userMarkedWifiHostsProvider(),
                )
                runCatching { onNetworkSpeed?.invoke(speedBps, 0L, forcedWifi) }
                runCatching { onProgress?.invoke(downloadedBytes, effectiveTotal, speedBps) }
            }

            override fun onNeedNewUrl(reason: String): String? {
                AppLogger.dlWarn("rust onNeedNewUrl id=${item.id} reason=$reason")
                return runBlocking {
                    runCatching {
                        onReResolveUrl?.invoke(item.id) ?: onMirrorFallback?.invoke(item.id)
                    }.getOrNull()
                }
            }

            override fun onError(code: String, message: String) {
                deferred.complete(Outcome.Error(code, message))
            }

            override fun onDone(path: String) {
                deferred.complete(Outcome.Done(path))
            }
        }

        try {
            if (existingSegments.isNotEmpty()) {
                bridge.resume(jobSpec, listener)
            } else {
                bridge.start(jobSpec, listener)
            }

            val outcome = deferred.await()
            dbQueue.close()
            dbDrainJob.join()
            callbackScope.cancel()

            when (outcome) {
                is Outcome.Done -> {
                    val outFile = File(outcome.path)
                    val finalSize = outFile.takeIf { it.exists() }?.length()
                        ?: latestTotalBytes.coerceAtLeast(0L)
                    val resolvedExpected = latestTotalBytes.takeIf { it > 0L } ?: finalSize
                    if (resolvedExpected > 0L && item.totalBytes != resolvedExpected) {
                        runCatching {
                            downloadDao.updateProbeMetadata(
                                id = item.id,
                                totalBytes = resolvedExpected,
                                acceptRanges = item.acceptRanges,
                                etag = item.etag,
                                lastModified = item.lastModified,
                                streamUrl = item.streamUrl,
                            )
                        }
                    }
                    if (onFinalizeStage != null) {
                        onFinalizeStage.invoke(item.copy(totalBytes = resolvedExpected), outFile, resolvedExpected)
                    } else {
                        val head = ByteArray(4096)
                        val readLen = runCatching { outFile.inputStream().use { it.read(head) } }.getOrDefault(0)
                        val detected = MediaContainerDetector.detectFromBytes(head, readLen.coerceAtLeast(0))
                        val isImg = item.sourceName.contains("image", ignoreCase = true)
                        val check = MediaContainerDetector.validateCompletion(finalSize, resolvedExpected, detected, null, isImg)
                        if (!check.valid) {
                            downloadDao.updateFailedWithKind(
                                item.id,
                                check.failureReason ?: "Invalid media container",
                                detected.formatLabel,
                            )
                            false
                        } else {
                            downloadDao.updateProgress(item.id, finalSize)
                            downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
                            runCatching { onProgress?.invoke(finalSize, finalSize, 0L) }
                            AppLogger.dl("rust COMPLETED id=${item.id} fmt=${detected.formatLabel} size=$finalSize file=${outFile.name}")
                            true
                        }
                    }
                }

                is Outcome.Error -> {
                    if (outcome.code == "PAUSED" || isPaused.get()) {
                        AppLogger.dl("rust PAUSED id=${item.id}")
                        downloadDao.updateStatus(item.id, DownloadStatus.PAUSED)
                        false
                    } else if (outcome.code == "CANCELLED" || isCancelled.get()) {
                        AppLogger.dl("rust CANCELLED id=${item.id}")
                        downloadDao.updateFailed(item.id, "Cancelled by user")
                        false
                    } else if (outcome.code == "INTERNAL" && !hasFallenBack.get()) {
                        fallbackOnce(
                            reason = outcome.message,
                            item = item,
                            maxConnections = maxConnections,
                            onProgress = onProgress,
                            onReResolveUrl = onReResolveUrl,
                            onMirrorFallback = onMirrorFallback,
                            maxRetries = maxRetries,
                            stallTimeoutMs = stallTimeoutMs,
                            speedLimitKbps = speedLimitKbps,
                            useLegacySingleEngine = useLegacySingleEngine,
                            boundClients = boundClients,
                            onNetworkSpeed = onNetworkSpeed,
                            userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                        )
                    } else {
                        val reason = outcome.message.ifBlank { "Rust engine error (${outcome.code})" }
                        AppLogger.dlError("rust FAILED id=${item.id} code=${outcome.code}: $reason")
                        downloadDao.updateFailed(item.id, reason)
                        false
                    }
                }
            }
        } catch (ce: CancellationException) {
            bridge.cancel(item.id)
            dbQueue.close()
            callbackScope.cancel()
            if (isPaused.get()) {
                runCatching { downloadDao.updateStatus(item.id, DownloadStatus.PAUSED) }
            } else if (!isCancelled.get()) {
                runCatching { downloadDao.updateFailed(item.id, "Download interrupted") }
            }
            throw ce
        } catch (t: Throwable) {
            dbQueue.close()
            callbackScope.cancel()
            if (!hasFallenBack.get()) {
                fallbackOnce(
                    reason = t.localizedMessage ?: t.javaClass.simpleName,
                    item = item,
                    maxConnections = maxConnections,
                    onProgress = onProgress,
                    onReResolveUrl = onReResolveUrl,
                    onMirrorFallback = onMirrorFallback,
                    maxRetries = maxRetries,
                    stallTimeoutMs = stallTimeoutMs,
                    speedLimitKbps = speedLimitKbps,
                    useLegacySingleEngine = useLegacySingleEngine,
                    boundClients = boundClients,
                    onNetworkSpeed = onNetworkSpeed,
                    userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
                )
            } else {
                val reason = t.localizedMessage?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                AppLogger.dlError("rust exception id=${item.id}: $reason")
                runCatching { downloadDao.updateFailed(item.id, reason) }
                false
            }
        } finally {
            activeJobId.set(null)
            activeFallback.set(null)
        }
    }

    private suspend fun fallbackOnce(
        reason: String,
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
    ): Boolean {
        if (!hasFallenBack.compareAndSet(false, true)) {
            return false
        }
        AppLogger.dlWarn("Rust engine fallback -> Kotlin engine id=${item.id} reason=$reason")
        val kotlinEngine = fallbackFactory(downloadDao)
        activeFallback.set(kotlinEngine)
        if (isPaused.get()) {
            kotlinEngine.pause()
            return false
        }
        if (isCancelled.get()) {
            kotlinEngine.cancel()
            return false
        }
        return kotlinEngine.download(
            item = item,
            maxConnections = maxConnections,
            onProgress = onProgress,
            onReResolveUrl = onReResolveUrl,
            onMirrorFallback = onMirrorFallback,
            maxRetries = maxRetries,
            stallTimeoutMs = stallTimeoutMs,
            speedLimitKbps = speedLimitKbps,
            useLegacySingleEngine = useLegacySingleEngine,
            boundClients = boundClients,
            onNetworkSpeed = onNetworkSpeed,
            userMarkedWifiHostsProvider = userMarkedWifiHostsProvider,
        )
    }

    override fun pause() {
        isPaused.set(true)
        activeJobId.get()?.let { id -> runCatching { bridge.pause(id) } }
        activeFallback.get()?.pause()
    }

    override fun cancel() {
        isCancelled.set(true)
        activeJobId.get()?.let { id -> runCatching { bridge.cancel(id) } }
        activeFallback.get()?.cancel()
    }

    private fun parseHeaders(headersJson: String): Map<String, String> {
        if (headersJson.isBlank()) return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(headersJson, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }
}
