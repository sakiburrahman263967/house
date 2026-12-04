package com.sakib.mymoviehouse.download

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.db.DownloadDatabase
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class DeviceStorageInfo(
    val totalBytes: Long,
    val freeBytes: Long,
    val usedByDownloadsBytes: Long,
)

data class NetworkSpeedStats(
    val wifiSpeedBps: Long = 0L,
    val cellularSpeedBps: Long = 0L,
    val fallbackWifiOnly: Boolean = false,
)

object DownloadManager {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _speedMap = MutableStateFlow<Map<String, Long>>(emptyMap())
    val speedMap: StateFlow<Map<String, Long>> = _speedMap.asStateFlow()

    private val _networkSpeedMap = MutableStateFlow<Map<String, NetworkSpeedStats>>(emptyMap())
    val networkSpeedMap: StateFlow<Map<String, NetworkSpeedStats>> = _networkSpeedMap.asStateFlow()

    private val _connectionsMap = MutableStateFlow<Map<String, Int>>(emptyMap())
    val connectionsMap: StateFlow<Map<String, Int>> = _connectionsMap.asStateFlow()

    val aggregateSpeedBps: StateFlow<Long> = _speedMap
        .map { map -> map.values.sum() }
        .stateIn(scope, SharingStarted.Eagerly, 0L)

    fun getDownloadDir(context: Context): File {
        val customLoc = PrefsStore.downloadStorageLocation.value.trim()
        val baseDir = if (customLoc.isNotBlank()) {
            File(customLoc)
        } else {
            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        }
        val target = File(baseDir, "MMH_Downloads")
        if (!target.exists()) {
            target.mkdirs()
        }
        return target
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
        AppLogger.dl("enqueueDownload id=${item.id} title=${item.title} host=${AppLogger.maskUrl(cleanUrl)}")
        scope.launch {
            try {
                val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
                val invalidReason = when {
                    !cleanUrl.startsWith("http://", ignoreCase = true) &&
                        !cleanUrl.startsWith("https://", ignoreCase = true) ->
                        "Not a direct HTTP/HTTPS media link"
                    cleanUrl.contains(".m3u8", ignoreCase = true) ->
                        "HLS (.m3u8) streams cannot be directly downloaded as MP4 yet"
                    else -> null
                }
                if (invalidReason != null) {
                    AppLogger.dlWarn("enqueueDownload failed validation id=${item.id}: $invalidReason")
                    dao.insertOrUpdateDownload(
                        item.copy(
                            status = DownloadStatus.FAILED,
                            errorMessage = invalidReason,
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                    return@launch
                }
                dao.insertOrUpdateDownload(
                    item.copy(
                        streamUrl = cleanUrl,
                        status = DownloadStatus.QUEUED,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
                AppLogger.dl("Room inserted QUEUED id=${item.id} -> starting DownloadService")
                DownloadService.startDownload(appCtx, item.id)
            } catch (e: Exception) {
                AppLogger.dlError("enqueueDownload exception id=${item.id}: ${e.localizedMessage}", e)
            }
        }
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
            if (item != null && deleteFiles) {
                runCatching { File(item.partFilePath).delete() }
                runCatching { File(item.targetFilePath).delete() }
            }
            dao.deleteDownload(downloadId)
        }
    }

    fun deleteDownload(context: Context, downloadId: String, deleteFiles: Boolean = true) {
        cancelDownload(context, downloadId, deleteFiles)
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
            DownloadService.retryFailed(appCtx)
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
                        runCatching { File(item.targetFilePath).delete() }
                        runCatching { File(item.partFilePath).delete() }
                    }
                    dao.deleteDownload(item.id)
                }
            }
        }
    }

    suspend fun getStorageInfo(context: Context): DeviceStorageInfo = withContext(Dispatchers.IO) {
        val dir = getDownloadDir(context)
        val stat = StatFs(dir.absolutePath)
        val totalBytes = stat.blockCountLong * stat.blockSizeLong
        val freeBytes = stat.availableBlocksLong * stat.blockSizeLong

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
    ): DownloadItemEntity {
        val downloadDir = getDownloadDir(context)
        val cleanTitle = DownloadEngine.cleanFilename(title)
        val cleanQuality = DownloadEngine.cleanFilename(stream.qualityBadge).ifBlank { "HD" }
        val cleanHost = DownloadEngine.maskHostName(stream.playableUrl)
        val itemId = UUID.randomUUID().toString()
        val shortId = itemId.take(6)

        val fileBaseName = if (type == "series" && seasonNumber != null && episodeNumber != null) {
            "${cleanTitle}_S${seasonNumber}E${episodeNumber}_${cleanQuality}"
        } else {
            "${cleanTitle}_${cleanQuality}"
        }

        val defaultTarget = File(downloadDir, "$fileBaseName.mp4")
        val targetFile = if (defaultTarget.exists()) {
            File(downloadDir, "${fileBaseName}_$shortId.mp4")
        } else {
            defaultTarget
        }
        // Always keep .part path unique per download ID so retries or mirrors never corrupt each other
        val partFile = File(downloadDir, "${fileBaseName}_$shortId.mp4.part")

        val initialSize = com.sakib.mymoviehouse.data.remote.StreamUrlResolver.parseSizeBytes(stream.sizeBadge)

        return DownloadItemEntity(
            id = itemId,
            title = title,
            type = type,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeLabel = episodeLabel,
            posterUrl = posterUrl,
            streamUrl = stream.playableUrl,
            originalUrl = stream.rawUrl.ifBlank { stream.playableUrl },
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
        )
    }
}
