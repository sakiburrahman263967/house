package com.sakib.mymoviehouse.download

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.MainActivity
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.remote.DirectSiteScrapers
import com.sakib.mymoviehouse.data.remote.Film1kExtractor
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.download.db.DownloadDatabase
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class DownloadService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val activeDownloaders = ConcurrentHashMap<String, DownloaderEngine>()
    private val isQueueProcessing = AtomicBoolean(false)
    private val rescanRequested = AtomicBoolean(false)
    private val lastNotificationUpdateMs = AtomicLong(0L)
    private val foregroundEntered = AtomicBoolean(false)
    private val reResolveRepository by lazy { HomeRepository() }
    private val gson = Gson()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunningFlag.set(true)
        createNotificationChannel()
        acquireLocks()
        AppLogger.dl("DownloadService onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val downloadId = intent?.getStringExtra(EXTRA_DOWNLOAD_ID)
        val deleteFiles = intent?.getBooleanExtra(EXTRA_DELETE_FILES, false) ?: false

        // Always enter foreground synchronously on any startForegroundService delivery
        val initialTitle = when (action) {
            ACTION_RESUME_ALL -> "Resuming downloads..."
            ACTION_RETRY_FAILED -> "Retrying failed downloads..."
            ACTION_PAUSE, ACTION_PAUSE_ALL, ACTION_CANCEL -> "Updating download queue..."
            ACTION_CLEAR_COMPLETED -> "Cleaning completed list..."
            else -> "Preparing download..."
        }
        val startedFg = runCatching {
            startForegroundCompat(
                NOTIFICATION_ID,
                createProgressNotification(initialTitle, 0, 0, 0),
            )
            foregroundEntered.set(true)
            true
        }.getOrElse { e ->
            AppLogger.dlWarn("startForegroundCompat deferred/skipped: ${e.localizedMessage ?: e.javaClass.simpleName}")
            false
        }
        AppLogger.dl("series-dl: hop=6 service_start action=$action id=$downloadId fg=$startedFg")

        when (action) {
            ACTION_PAUSE -> {
                downloadId?.let {
                    activeDownloaders[it]?.pause()
                    activeDownloaders.remove(it)
                    DownloadManager.clearProgress(it)
                }
                checkStopAfterSingleAction("pause", startId)
            }
            ACTION_CANCEL -> {
                downloadId?.let {
                    activeDownloaders[it]?.cancel()
                    activeDownloaders.remove(it)
                    DownloadManager.clearProgress(it)
                }
                checkStopAfterSingleAction("cancel", startId)
            }
            ACTION_PAUSE_ALL -> {
                activeDownloaders.forEach { (id, downloader) ->
                    downloader.pause()
                    DownloadManager.clearProgress(id)
                }
                activeDownloaders.clear()
                serviceScope.launch {
                    val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
                    try {
                        val active = dao.getActiveDownloads().firstOrNull() ?: emptyList()
                        active.forEach {
                            if (it.status == DownloadStatus.DOWNLOADING ||
                                it.status == DownloadStatus.QUEUED ||
                                it.status == DownloadStatus.PROBING
                            ) {
                                dao.updateStatus(it.id, DownloadStatus.PAUSED)
                            }
                        }
                    } finally {
                        val pendingDb = runCatching { dao.countPendingQueueItems() }.getOrDefault(0)
                        if (DownloadServiceStopPolicy.shouldStopService(isQueueProcessing.get(), activeDownloaders.size, pendingDb)) {
                            AppLogger.dl("series-dl: hop=8 service_stop reason=pause_all")
                            stopForegroundSafely()
                            stopSelf(startId)
                        }
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_RESUME_ALL -> {
                serviceScope.launch {
                    val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
                    val active = dao.getActiveDownloads().firstOrNull() ?: emptyList()
                    active.forEach {
                        if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED) {
                            dao.clearError(it.id)
                            dao.updateStatus(it.id, DownloadStatus.QUEUED)
                        }
                    }
                    triggerQueue(requeueInterrupted = activeDownloaders.isEmpty())
                }
            }
            ACTION_RETRY_FAILED -> {
                serviceScope.launch {
                    val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
                    val all = dao.getAllDownloads().firstOrNull() ?: emptyList()
                    all.filter { it.status == DownloadStatus.FAILED }.forEach {
                        dao.clearError(it.id)
                        dao.updateStatus(it.id, DownloadStatus.QUEUED)
                    }
                    triggerQueue(requeueInterrupted = activeDownloaders.isEmpty())
                }
            }
            ACTION_CLEAR_COMPLETED -> {
                serviceScope.launch {
                    val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
                    try {
                        val completed = dao.getCompletedDownloads().firstOrNull() ?: emptyList()
                        completed.forEach { item ->
                            if (deleteFiles) {
                                StorageVolumeHelper.deleteStoredMedia(applicationContext, item)
                            }
                            dao.deleteDownload(item.id)
                        }
                    } finally {
                        val pendingDb = runCatching { dao.countPendingQueueItems() }.getOrDefault(0)
                        if (DownloadServiceStopPolicy.shouldStopService(isQueueProcessing.get(), activeDownloaders.size, pendingDb)) {
                            AppLogger.dl("series-dl: hop=8 service_stop reason=clear_completed")
                            stopForegroundSafely()
                            stopSelf(startId)
                        }
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_RESUME, null -> {
                // If restarted by system (intent == null) or starting cold, recover any stuck PROBING/DOWNLOADING rows
                triggerQueue(requeueInterrupted = (action == null || activeDownloaders.isEmpty()) && !isQueueProcessing.get())
            }
        }
        return START_STICKY
    }

    private fun checkStopAfterSingleAction(actionName: String, startId: Int) {
        serviceScope.launch {
            val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
            // Brief settle for Room updateStatus(PAUSED)/deleteDownload commit before checking pending queue
            delay(80L)
            val pendingDb = runCatching { dao.countPendingQueueItems() }.getOrDefault(0)
            if (DownloadServiceStopPolicy.shouldStopService(isQueueProcessing.get(), activeDownloaders.size, pendingDb)) {
                AppLogger.dl("series-dl: hop=8 service_stop reason=${actionName}_no_pending")
                stopForegroundSafely()
                stopSelf(startId)
            } else if (pendingDb > 0 && !isQueueProcessing.get()) {
                AppLogger.dl("series-dl: $actionName left $pendingDb pending DB items -> continuing queue")
                triggerQueue(requeueInterrupted = false)
            }
        }
    }

    private fun triggerQueue(requeueInterrupted: Boolean = false) {
        rescanRequested.set(true)
        if (isQueueProcessing.compareAndSet(false, true)) {
            serviceScope.launch {
                processDownloadQueue(requeueInterrupted = requeueInterrupted)
            }
        }
    }

    private suspend fun waitAndCheckNetworkPolicyError(): String? {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        // Allow brief transient gap (e.g., network handoff / VPN handshake) before failing
        var attempts = 0
        while (attempts < 8) {
            val activeNet = cm.activeNetwork
            val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return evaluateTransportPolicy(cm, caps)
            }
            // Fallback scan of allNetworks in case activeNetwork lags behind VPN/network switch
            val anyValidCaps = cm.allNetworks.asSequence()
                .mapNotNull { cm.getNetworkCapabilities(it) }
                .firstOrNull { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            if (anyValidCaps != null) {
                return evaluateTransportPolicy(cm, anyValidCaps)
            }
            attempts++
            delay(500L)
        }
        return "No active network connection"
    }

    private fun evaluateTransportPolicy(cm: ConnectivityManager, activeCaps: NetworkCapabilities): String? {
        val allCaps = cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }
        val hasWifi = activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            allCaps.any {
                (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        val hasCell = activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)

        if (PrefsStore.downloadWifiOnly.value && !hasWifi) {
            return "Waiting for Wi-Fi (Wi-Fi Only is enabled in Settings)"
        }
        if (!PrefsStore.downloadAllowMobile.value && hasCell && !hasWifi) {
            return "Mobile data downloads disabled in Settings"
        }
        return null
    }

    private suspend fun processDownloadQueue(requeueInterrupted: Boolean = false) {
        val database = DownloadDatabase.getInstance(applicationContext)
        val dao = database.downloadDao()
        val dequeueMutex = Mutex()
        var networkSession: BoundNetworkSession? = null

        try {
            if (requeueInterrupted) {
                runCatching { dao.requeueInterruptedDownloads() }
            }

            // Tiny yield to let any concurrently finishing Room insert from enqueueDownload commit cleanly
            if (dao.getNextQueuedDownload() == null) {
                delay(120L)
            }

            if (dao.getNextQueuedDownload() == null && !rescanRequested.get()) {
                AppLogger.dl("DownloadService queue empty at startup, exiting cleanly")
                return
            }

            val multiBoost = PrefsStore.downloadMultiNetworkBoost.value &&
                !PrefsStore.downloadWifiOnly.value &&
                PrefsStore.downloadAllowMobile.value
            val stallTimeoutSec = PrefsStore.downloadStallTimeout.value.coerceIn(5, 120)
            if (multiBoost) {
                networkSession = runCatching {
                    NetworkBinder.acquireSession(
                        context = applicationContext,
                        enableCellularBoost = true,
                        readTimeoutSec = stallTimeoutSec.toLong(),
                    )
                }.getOrNull()
            }
            val boundClients = networkSession?.clients.orEmpty()
            val maxConcurrentItems = PrefsStore.downloadSimultaneous.value.coerceIn(1, 5)
            val finalizeStage: suspend (DownloadItemEntity, File, Long) -> Boolean = finalize@ { dlItem, rawStageFile, reportedExpectedBytes ->
                val freshItem = runCatching { dao.getDownloadById(dlItem.id) }.getOrNull() ?: dlItem
                val expectedBytes = reportedExpectedBytes.takeIf { it > 0L }
                    ?: freshItem.totalBytes.takeIf { it > 0L }
                    ?: rawStageFile.length()
                val isImgItem = freshItem.sourceName.contains("image", ignoreCase = true) ||
                    freshItem.targetFilePath.lowercase(java.util.Locale.US).let {
                        it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp") || it.endsWith(".gif")
                    }
                val doctorReport = com.sakib.mymoviehouse.player.offline.FileDoctor.inspect(
                    context = applicationContext,
                    pathOrUri = rawStageFile.absolutePath,
                    expectedBytes = expectedBytes,
                    isImage = isImgItem,
                )
                if (doctorReport.playableHint != com.sakib.mymoviehouse.player.offline.PlayableHint.OK) {
                    val failMsg = doctorReport.problems.firstOrNull()?.message ?: "Downloaded file is incomplete or not playable"
                    dao.updateFailedWithKind(dlItem.id, failMsg, doctorReport.kind.formatLabel)
                    return@finalize false
                }
                val inspection = MediaFileInspector.inspectFile(
                    context = applicationContext,
                    file = rawStageFile,
                    expectedBytes = expectedBytes,
                    isImage = isImgItem,
                )
                if (!inspection.valid) {
                    val failMsg = inspection.failureReason ?: "Downloaded file failed media validation"
                    AppLogger.dlError(
                        "dl-validate FAILED id=${dlItem.id} file=${rawStageFile.name} container=${inspection.container.formatLabel} " +
                            "size=${inspection.fileSizeBytes}/$expectedBytes dur=${inspection.durationMs}: $failMsg",
                    )
                    dao.updateFailedWithKind(dlItem.id, failMsg, inspection.container.formatLabel)
                    false
                } else {
                    val stageFile = StorageVolumeHelper.renameStagingFileForContainer(rawStageFile, inspection.container)
                    val finalSize = stageFile.length().coerceAtLeast(1L)
                    if (freshItem.totalBytes != finalSize) {
                        runCatching {
                            dao.updateProbeMetadata(
                                id = dlItem.id,
                                totalBytes = finalSize,
                                acceptRanges = freshItem.acceptRanges,
                                etag = freshItem.etag,
                                lastModified = freshItem.lastModified,
                                streamUrl = freshItem.streamUrl,
                            )
                        }
                    }
                    dao.updateMediaMetadata(
                        id = dlItem.id,
                        targetFilePath = stageFile.absolutePath,
                        containerFormat = inspection.container.formatLabel,
                        videoCodec = inspection.videoCodec,
                        audioCodec = inspection.audioCodec,
                        resolutionLabel = inspection.resolutionLabel,
                        mediaDurationMs = inspection.durationMs,
                        mediaValidated = true,
                    )
                    if (dlItem.saveLocationType == SaveLocationType.SAF.prefValue && !dlItem.saveTreeUri.isNullOrBlank()) {
                        dao.updateProgress(dlItem.id, finalSize)
                        dao.updateStatus(dlItem.id, DownloadStatus.MOVING)
                        AppLogger.dl("series-dl: hop=7 SAF move start id=${dlItem.id} fmt=${inspection.container.formatLabel} bytes=$finalSize")
                        val moveRes = StorageVolumeHelper.moveStagingFileToSaf(
                            context = applicationContext,
                            stagingFile = stageFile,
                            treeUriString = dlItem.saveTreeUri,
                            displayFileName = stageFile.name,
                            onProgress = { pct, copied ->
                                DownloadManager.updateMoveProgress(dlItem.id, pct)
                                updateMoveNotification(dlItem.title, pct, copied, finalSize.coerceAtLeast(1L))
                            },
                        )
                        DownloadManager.clearMoveProgress(dlItem.id)
                        moveRes.fold(
                            onSuccess = { (finalUri, finalPath) ->
                                dao.updateFinalMoveResult(dlItem.id, DownloadStatus.COMPLETED, finalUri, finalPath, finalSize)
                                DownloadManager.markStorageUnavailableCleared()
                                AppLogger.dl("series-dl: hop=7 COMPLETED SAF id=${dlItem.id} fmt=${inspection.container.formatLabel} finalPath=$finalPath")
                                true
                            },
                            onFailure = { err ->
                                val msg = "Move to chosen folder failed: ${err.message ?: "permission error"}"
                                AppLogger.dlError("series-dl: hop=7 SAF move FAILED id=${dlItem.id}: $msg", err)
                                dao.updateFailed(dlItem.id, msg)
                                DownloadManager.notifyLocationError(msg)
                                false
                            },
                        )
                    } else {
                        dao.updateFinalMoveResult(
                            id = dlItem.id,
                            status = DownloadStatus.COMPLETED,
                            finalUri = Uri.fromFile(stageFile).toString(),
                            finalPath = stageFile.absolutePath,
                            downloadedBytes = finalSize,
                        )
                        AppLogger.dl("series-dl: hop=7 COMPLETED local id=${dlItem.id} fmt=${inspection.container.formatLabel} file=${stageFile.name}")
                        true
                    }
                }
            }

            while (true) {
                rescanRequested.set(false)
                val firstPeek = dao.getNextQueuedDownload()
                if (firstPeek == null) {
                    if (rescanRequested.get()) continue
                    AppLogger.dl("series-dl: queue empty, finishing loop")
                    break
                }

                coroutineScope {
                    val slots = (0 until maxConcurrentItems).map { slotIdx ->
                        async(Dispatchers.IO) {
                            while (true) {
                                val nextItem = dequeueMutex.withLock {
                                    dao.getNextQueuedDownload()?.also {
                                        dao.updateStatus(it.id, DownloadStatus.PROBING)
                                    }
                                }
                                if (nextItem == null) {
                                    // If a rescan arrived concurrently (another item just committed), check again once before breaking
                                    if (rescanRequested.compareAndSet(true, false)) {
                                        delay(40L)
                                        continue
                                    }
                                    break
                                }

                                val netPolicyErr = waitAndCheckNetworkPolicyError()
                                if (netPolicyErr != null) {
                                    AppLogger.dlWarn("series-dl: hop=6 policy blocked id=${nextItem.id}: $netPolicyErr")
                                    dao.updateFailed(nextItem.id, netPolicyErr)
                                    continue
                                }

                                val selectedEngine = PrefsStore.downloadEngine.value
                                val useRustEngine = selectedEngine == PrefsStore.ENGINE_RUST && !multiBoost
                                if (selectedEngine == PrefsStore.ENGINE_RUST && multiBoost) {
                                    AppLogger.dl("Multi-network uses the Kotlin engine (id=${nextItem.id})")
                                }
                                AppLogger.dl(
                                    "series-dl: hop=7 queue_next slot=$slotIdx id=${nextItem.id} title=${nextItem.title} " +
                                        "host=${AppLogger.maskUrl(nextItem.streamUrl)} engine=${if (useRustEngine) "rust" else "kotlin"} loc=${nextItem.saveLocationType}",
                                )
                                val downloader: DownloaderEngine = if (useRustEngine) {
                                    RustDownloadAdapter(dao, onFinalizeStage = finalizeStage)
                                } else {
                                    SegmentDownloader(dao, onFinalizeStage = finalizeStage)
                                }
                                activeDownloaders[nextItem.id] = downloader

                                val connections = if (nextItem.connectionCount in 1..16) {
                                    nextItem.connectionCount
                                } else {
                                    PrefsStore.downloadConnections.value.coerceIn(1, 16)
                                }

                                val latestWifiBps = AtomicLong(0L)
                                val latestCellBps = AtomicLong(0L)
                                val latestFallbackWifi = AtomicBoolean(false)

                                val success = try {
                                    downloader.download(
                                        item = nextItem,
                                        maxConnections = connections,
                                        onProgress = { downloaded, total, speedBps ->
                                            DownloadManager.updateProgress(
                                                itemId = nextItem.id,
                                                speedBps = speedBps,
                                                activeConns = connections,
                                                wifiSpeedBps = latestWifiBps.get(),
                                                cellularSpeedBps = latestCellBps.get(),
                                                fallbackWifiOnly = latestFallbackWifi.get(),
                                            )
                                            val progressPct = if (total > 0) ((downloaded * 100) / total).coerceIn(0, 100).toInt() else 0
                                            updateProgressNotification(nextItem.title, progressPct, downloaded, speedBps)
                                        },
                                        onReResolveUrl = { id -> reResolveDownloadSource(dao, id) },
                                        onMirrorFallback = { id -> reResolveDownloadSource(dao, id) },
                                        maxRetries = PrefsStore.downloadRetryCount.value,
                                        stallTimeoutMs = PrefsStore.downloadStallTimeout.value * 1000L,
                                        speedLimitKbps = PrefsStore.downloadSpeedLimitKbps.value,
                                        useLegacySingleEngine = PrefsStore.downloadUseLegacyEngine.value,
                                        boundClients = boundClients,
                                        onNetworkSpeed = { wifiBps, cellBps, fallbackWifi ->
                                            latestWifiBps.set(wifiBps)
                                            latestCellBps.set(cellBps)
                                            latestFallbackWifi.set(fallbackWifi)
                                        },
                                    )
                                } catch (e: Exception) {
                                    val reason = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                                    AppLogger.dlError("DownloadService item failed id=${nextItem.id}: $reason", e)
                                    runCatching { dao.updateFailed(nextItem.id, reason) }
                                    false
                                }

                                AppLogger.dl("series-dl: hop=7 finished slot=$slotIdx id=${nextItem.id} success=$success")
                                DownloadManager.clearProgress(nextItem.id)
                                activeDownloaders.remove(nextItem.id)
                            }
                        }
                    }
                    slots.awaitAll()
                }
            }
        } finally {
            runCatching { networkSession?.release() }
            val pendingDb = runCatching { dao.countPendingQueueItems() }.getOrDefault(0)
            val hasNextQueued = runCatching { dao.getNextQueuedDownload() != null }.getOrDefault(false)
            isQueueProcessing.set(false)
            if (rescanRequested.get() || hasNextQueued || pendingDb > 0) {
                triggerQueue(requeueInterrupted = false)
            } else if (DownloadServiceStopPolicy.shouldStopService(false, activeDownloaders.size, pendingDb)) {
                AppLogger.dl("series-dl: hop=8 service_stop reason=queue_drained")
                stopForegroundSafely()
                stopSelf()
            }
        }
    }

    /**
     * Re-resolves expired / HTTP 428 / HTTP 403 CDN URLs (e.g. PenguPlay, AzNude, Film1K, MovieBox, Stremio addons)
     * and persists refreshed URL + Referer/User-Agent headers to Room.
     */
    private suspend fun reResolveDownloadSource(
        dao: com.sakib.mymoviehouse.download.db.DownloadDao,
        itemId: String,
    ): String? {
        val item = dao.getDownloadById(itemId) ?: return null
        val existingHeaders = runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            if (item.headersJson.isBlank()) emptyMap()
            else gson.fromJson<Map<String, String>>(item.headersJson, type) ?: emptyMap()
        }.getOrDefault(emptyMap()).toMutableMap()

        if (existingHeaders.keys.none { it.equals("User-Agent", true) }) {
            existingHeaders["User-Agent"] = Film1kExtractor.CHROME_UA
        }
        if (existingHeaders.keys.none { it.equals("Referer", true) } &&
            item.originalUrl.startsWith("http", ignoreCase = true)
        ) {
            val origin = Film1kExtractor.originOf(item.originalUrl)
            if (origin.isNotBlank()) existingHeaders["Referer"] = "$origin/"
        }

        // 1. AzNude page re-extraction
        if (item.originalUrl.contains("aznude.com", ignoreCase = true) ||
            item.sourceName.contains("aznude", ignoreCase = true)
        ) {
            val azId = DirectSiteScrapers.encodeAzNudeId(item.originalUrl)
            val resolvedAz = runCatching {
                DirectSiteScrapers.getCustomStreams(azId)
                    .mapNotNull { StreamUrlResolver.resolve(it) }
                    .filter { it.isPlayable && !it.isEmbed }
            }.getOrDefault(emptyList())
            val bestAz = resolvedAz.firstOrNull { !it.isHls && it.qualityBadge.equals(item.quality, true) }
                ?: resolvedAz.firstOrNull { !it.isHls }
                ?: resolvedAz.firstOrNull()
            if (bestAz != null && !bestAz.playableUrl.equals(item.streamUrl, ignoreCase = true)) {
                val mergedHeaders = (existingHeaders + bestAz.headers).toMutableMap()
                dao.updateDownload(
                    item.copy(
                        streamUrl = bestAz.playableUrl,
                        headersJson = gson.toJson(mergedHeaders),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                return bestAz.playableUrl
            }
        }

        // 2. Film1K page re-extraction
        if (item.originalUrl.contains("film1k", ignoreCase = true) ||
            item.sourceName.contains("film1k", ignoreCase = true)
        ) {
            val f1kReport = runCatching { Film1kExtractor.extractForPage(item.originalUrl, item.title) }.getOrNull()
            val resolvedF1k = f1kReport?.streams.orEmpty()
                .mapNotNull { StreamUrlResolver.resolve(it) }
                .filter { it.isPlayable && !it.isEmbed }
            val bestF1k = resolvedF1k.firstOrNull { !it.isHls && it.qualityBadge.equals(item.quality, true) }
                ?: resolvedF1k.firstOrNull { !it.isHls }
                ?: resolvedF1k.firstOrNull()
            if (bestF1k != null && !bestF1k.playableUrl.equals(item.streamUrl, ignoreCase = true)) {
                val mergedHeaders = (existingHeaders + bestF1k.headers).toMutableMap()
                dao.updateDownload(
                    item.copy(
                        streamUrl = bestF1k.playableUrl,
                        headersJson = gson.toJson(mergedHeaders),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                return bestF1k.playableUrl
            }
        }

        // 2b. XNXX / Xvideos / JAV / Eporner re-extraction
        if (item.originalUrl.contains("txnhh.com", true) ||
            item.originalUrl.contains("xnxx.com", true) ||
            item.originalUrl.contains("xvideos.com", true) ||
            item.originalUrl.contains("jav.guru", true) ||
            item.originalUrl.contains("eporner.com", true)
        ) {
            val resolvedSite = runCatching {
                DirectSiteScrapers.extractStreamsForUrl(item.originalUrl, item.title)
                    .mapNotNull { StreamUrlResolver.resolve(it) }
                    .filter { it.isPlayable && !it.isEmbed }
            }.getOrDefault(emptyList())
            val bestSite = resolvedSite.firstOrNull { !it.isHls && it.qualityBadge.equals(item.quality, true) }
                ?: resolvedSite.firstOrNull { !it.isHls }
                ?: resolvedSite.firstOrNull()
            if (bestSite != null && !bestSite.playableUrl.equals(item.streamUrl, ignoreCase = true)) {
                val mergedHeaders = (existingHeaders + bestSite.headers).toMutableMap()
                dao.updateDownload(
                    item.copy(
                        streamUrl = bestSite.playableUrl,
                        headersJson = gson.toJson(mergedHeaders),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                return bestSite.playableUrl
            }
        }

        // 3. Direct HTML media extraction from originalUrl if distinct from streamUrl
        if (item.originalUrl.startsWith("http", ignoreCase = true) &&
            !item.originalUrl.equals(item.streamUrl, ignoreCase = true)
        ) {
            val extracted = runCatching {
                HlsMediaDownloader.fetchHtmlAndExtractMediaUrl(HttpClients.standardClient, item.originalUrl, existingHeaders)
            }.getOrNull()
            if (!extracted.isNullOrBlank() && !extracted.equals(item.streamUrl, ignoreCase = true)) {
                dao.updateDownload(
                    item.copy(
                        streamUrl = extracted,
                        headersJson = gson.toJson(existingHeaders),
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                return extracted
            }
        }

        // 4. Refresh streams by searching & re-querying providers (handles PenguPlay / expired signed tokens / HTTP 428)
        val cleanTitle = item.title.trim()
        if (cleanTitle.isNotBlank()) {
            val isSeries = item.type.equals("series", ignoreCase = true) || item.type.equals("tv", ignoreCase = true)
            val normTitle = cleanTitle.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]"), " ").trim()
            val searchHits = runCatching { reResolveRepository.search(cleanTitle) }.getOrDefault(emptyList())
            val matchedMeta = searchHits.firstOrNull { cand ->
                val typeMatches = if (isSeries) cand.type.equals("series", true) || cand.type.equals("tv", true) else !cand.type.equals("series", true)
                val candNorm = cand.displayTitle.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]"), " ").trim()
                typeMatches && (candNorm == normTitle || candNorm.contains(normTitle))
            } ?: searchHits.firstOrNull {
                it.displayTitle.equals(cleanTitle, ignoreCase = true)
            }

            if (matchedMeta != null) {
                val streamId = if (isSeries && item.seasonNumber != null && item.episodeNumber != null) {
                    val base = matchedMeta.imdbId?.takeIf { it.startsWith("tt", true) } ?: matchedMeta.id.substringBefore(":")
                    "$base:${item.seasonNumber}:${item.episodeNumber}"
                } else {
                    matchedMeta.imdbId?.takeIf { it.startsWith("tt", true) } ?: matchedMeta.id
                }
                val freshRaw = runCatching {
                    reResolveRepository.refreshStreamsStreaming(
                        type = if (isSeries) "series" else "movie",
                        id = streamId,
                        meta = matchedMeta,
                        onStreamsBatch = null,
                        onAddonStatus = {},
                    )
                }.getOrDefault(emptyList())

                val resolvedPool = freshRaw
                    .mapNotNull { StreamUrlResolver.resolve(it) }
                    .filter { it.isPlayable && !it.isEmbed && !it.playableUrl.equals(item.streamUrl, ignoreCase = true) }

                val picked = resolvedPool.firstOrNull {
                    item.sourceName.isNotBlank() &&
                        (it.addonLabel.contains(item.sourceName, true) || it.serverLabel.contains(item.sourceName, true)) &&
                        it.qualityBadge.equals(item.quality, true)
                }
                    ?: resolvedPool.firstOrNull {
                        item.hostName.isNotBlank() && it.playableUrl.contains(item.hostName, ignoreCase = true)
                    }
                    ?: resolvedPool.firstOrNull {
                        !it.isHls && it.qualityBadge.equals(item.quality, true)
                    }
                    ?: resolvedPool.firstOrNull { !it.isHls }
                    ?: resolvedPool.firstOrNull()

                if (picked != null) {
                    val mergedHeaders = (existingHeaders + picked.headers).toMutableMap()
                    dao.updateDownload(
                        item.copy(
                            streamUrl = picked.playableUrl,
                            headersJson = gson.toJson(mergedHeaders),
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                    AppLogger.dl("series-dl: reResolved id=${itemId} from=${item.hostName} -> ${AppLogger.maskUrl(picked.playableUrl)}")
                    return picked.playableUrl
                }
            }
        }
        return null
    }

    private fun updateMoveNotification(title: String, pct: Int, copiedBytes: Long, totalBytes: Long) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val intent = Intent(this, MainActivity::class.java)
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val mbCopied = copiedBytes / (1024f * 1024f)
            val mbTotal = totalBytes / (1024f * 1024f)
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Saving $title")
                .setContentText(String.format(Locale.US, "Moving to chosen folder %d%% (%.1f/%.1f MB)", pct, mbCopied, mbTotal))
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pendingIntent)
                .setProgress(100, pct, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun updateProgressNotification(title: String, progressPct: Int, downloadedBytes: Long, speedBps: Long) {
        val now = SystemClock.elapsedRealtime()
        val prev = lastNotificationUpdateMs.get()
        if (progressPct in 1..99 && now - prev < 650L) {
            return
        }
        lastNotificationUpdateMs.set(now)

        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val speedMb = speedBps / (1024f * 1024f)
            val contentText = if (progressPct > 0) {
                String.format(Locale.US, "%d%% • %.2f MB/s", progressPct, speedMb)
            } else {
                val mb = downloadedBytes / (1024f * 1024f)
                String.format(Locale.US, "%.1f MB • %.2f MB/s", mb, speedMb)
            }

            val intent = Intent(this, MainActivity::class.java)
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Downloading $title")
                .setContentText(contentText)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pendingIntent)
                .setProgress(100, progressPct, progressPct == 0 && downloadedBytes > 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()

            manager.notify(NOTIFICATION_ID, notification)
        }.onFailure { e ->
            AppLogger.dlWarn("updateProgressNotification skipped: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    private fun createProgressNotification(title: String, progress: Int, downloaded: Long, speed: Long): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("Connecting to server...")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startForegroundCompat(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(id, notification)
        }
    }

    private fun stopForegroundSafely() {
        if (foregroundEntered.compareAndSet(true, false)) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        }
    }

    @SuppressLint("NewApi")
    override fun onTimeout(startId: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            super.onTimeout(startId)
        }
        AppLogger.dlWarn("DownloadService onTimeout reached -> pausing active downloads")
        activeDownloaders.forEach { (id, d) ->
            d.pause()
            DownloadManager.clearProgress(id)
        }

        val resumeIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_RESUME
        }
        val resumePending = PendingIntent.getService(
            this,
            101,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val timeoutNotification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Download Paused (System Budget)")
                .setContentText("Tap to resume download")
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentIntent(resumePending)
                .setAutoCancel(true)
                .build()

            manager.notify(TIMEOUT_NOTIFICATION_ID, timeoutNotification)
        }
        AppLogger.dl("series-dl: hop=8 service_stop reason=onTimeout")
        stopForegroundSafely()
        stopSelf(startId)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Media Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Foreground segmented download progress and notifications"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyMovieHouse:DownloadWakeLock")?.apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = runCatching {
            wm?.createWifiLock(wifiMode, "MyMovieHouse:DownloadWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    override fun onDestroy() {
        isRunningFlag.set(false)
        foregroundEntered.set(false)
        super.onDestroy()
        AppLogger.dl("DownloadService onDestroy")
        serviceScope.cancel()
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        wifiLock = null
    }

    companion object {
        const val CHANNEL_ID = "mmh_downloads_channel"
        const val NOTIFICATION_ID = 2001
        const val TIMEOUT_NOTIFICATION_ID = 2002

        const val ACTION_START = "com.sakib.mymoviehouse.download.START"
        const val ACTION_PAUSE = "com.sakib.mymoviehouse.download.PAUSE"
        const val ACTION_RESUME = "com.sakib.mymoviehouse.download.RESUME"
        const val ACTION_CANCEL = "com.sakib.mymoviehouse.download.CANCEL"
        const val ACTION_PAUSE_ALL = "com.sakib.mymoviehouse.download.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.sakib.mymoviehouse.download.RESUME_ALL"
        const val ACTION_RETRY_FAILED = "com.sakib.mymoviehouse.download.RETRY_FAILED"
        const val ACTION_CLEAR_COMPLETED = "com.sakib.mymoviehouse.download.CLEAR_COMPLETED"

        const val EXTRA_DOWNLOAD_ID = "download_id"
        const val EXTRA_DELETE_FILES = "delete_files"

        private val isRunningFlag = AtomicBoolean(false)

        fun isServiceRunning(): Boolean = isRunningFlag.get()

        fun startDownload(context: Context, downloadId: String) {
            sendAction(context, ACTION_START, downloadId)
        }

        fun pauseDownload(context: Context, downloadId: String) {
            sendAction(context, ACTION_PAUSE, downloadId)
        }

        fun resumeDownload(context: Context, downloadId: String) {
            sendAction(context, ACTION_RESUME, downloadId)
        }

        fun cancelDownload(context: Context, downloadId: String) {
            sendAction(context, ACTION_CANCEL, downloadId)
        }

        fun pauseAll(context: Context) {
            sendAction(context, ACTION_PAUSE_ALL)
        }

        fun resumeAll(context: Context) {
            sendAction(context, ACTION_RESUME_ALL)
        }

        fun retryFailed(context: Context) {
            sendAction(context, ACTION_RETRY_FAILED)
        }

        fun clearCompleted(context: Context, deleteFiles: Boolean) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, DownloadService::class.java).apply {
                action = ACTION_CLEAR_COMPLETED
                putExtra(EXTRA_DELETE_FILES, deleteFiles)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { e ->
                AppLogger.dlError("DownloadService.clearCompleted failed: ${e.localizedMessage}", e)
            }
        }

        private fun sendAction(context: Context, action: String, downloadId: String? = null) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, DownloadService::class.java).apply {
                this.action = action
                if (downloadId != null) putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            }
            AppLogger.dl("DownloadService.sendAction action=$action id=$downloadId")
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { e ->
                AppLogger.dlWarn("startForegroundService failed action=$action (${e.localizedMessage}) -> trying startService")
                runCatching {
                    appCtx.startService(intent)
                }.onFailure { e2 ->
                    AppLogger.dlError("startService fallback failed action=$action: ${e2.localizedMessage}", e2)
                }
            }
        }
    }
}
