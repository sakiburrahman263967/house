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
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sakib.mymoviehouse.MainActivity
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.db.DownloadDatabase
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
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
    private val activeDownloaders = ConcurrentHashMap<String, SegmentDownloader>()
    private val isQueueProcessing = AtomicBoolean(false)
    private val rescanRequested = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireWakeLock()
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
            else -> "Starting download..."
        }
        startForegroundCompat(
            NOTIFICATION_ID,
            createProgressNotification(initialTitle, 0, 0, 0),
        )
        AppLogger.dl("DownloadService onStartCommand action=$action id=$downloadId")

        when (action) {
            ACTION_PAUSE -> {
                downloadId?.let {
                    activeDownloaders[it]?.pause()
                    activeDownloaders.remove(it)
                    DownloadManager.clearProgress(it)
                }
                if (!isQueueProcessing.get() && activeDownloaders.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            }
            ACTION_CANCEL -> {
                downloadId?.let {
                    activeDownloaders[it]?.cancel()
                    activeDownloaders.remove(it)
                    DownloadManager.clearProgress(it)
                }
                if (!isQueueProcessing.get() && activeDownloaders.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
            }
            ACTION_PAUSE_ALL -> {
                activeDownloaders.forEach { (id, downloader) ->
                    downloader.pause()
                    DownloadManager.clearProgress(id)
                }
                activeDownloaders.clear()
                serviceScope.launch {
                    try {
                        val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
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
                        if (activeDownloaders.isEmpty()) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf(startId)
                        }
                    }
                }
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
                    triggerQueue()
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
                    triggerQueue()
                }
            }
            ACTION_CLEAR_COMPLETED -> {
                serviceScope.launch {
                    try {
                        val dao = DownloadDatabase.getInstance(applicationContext).downloadDao()
                        val completed = dao.getCompletedDownloads().firstOrNull() ?: emptyList()
                        completed.forEach { item ->
                            if (deleteFiles) {
                                runCatching { File(item.targetFilePath).delete() }
                                runCatching { File(item.partFilePath).delete() }
                            }
                            dao.deleteDownload(item.id)
                        }
                    } finally {
                        if (!isQueueProcessing.get() && activeDownloaders.isEmpty()) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf(startId)
                        }
                    }
                }
            }
            ACTION_START, ACTION_RESUME, null -> {
                triggerQueue()
            }
        }
        return START_NOT_STICKY
    }

    private fun triggerQueue() {
        rescanRequested.set(true)
        if (isQueueProcessing.compareAndSet(false, true)) {
            serviceScope.launch {
                processDownloadQueue()
            }
        }
    }

    private fun checkNetworkPolicyError(): String? {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val net = cm.activeNetwork ?: return "No active network connection"
        val caps = cm.getNetworkCapabilities(net) ?: return "Network unavailable"
        val hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val hasCell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        if (PrefsStore.downloadWifiOnly.value && !hasWifi) {
            return "Waiting for Wi-Fi (Wi-Fi Only is enabled in Settings)"
        }
        if (!PrefsStore.downloadAllowMobile.value && hasCell && !hasWifi) {
            return "Mobile data downloads disabled in Settings"
        }
        return null
    }

    private suspend fun processDownloadQueue() {
        val database = DownloadDatabase.getInstance(applicationContext)
        val dao = database.downloadDao()
        val dequeueMutex = Mutex()
        var networkSession: BoundNetworkSession? = null

        try {
            val policyError = checkNetworkPolicyError()
            if (policyError != null) {
                AppLogger.dlWarn("DownloadService paused queue due to policy: $policyError")
                val pending = dao.getNextQueuedDownload()
                if (pending != null) {
                    dao.updateFailed(pending.id, policyError)
                }
                return
            }

            val multiBoost = PrefsStore.downloadMultiNetworkBoost.value &&
                !PrefsStore.downloadWifiOnly.value &&
                PrefsStore.downloadAllowMobile.value
            val stallTimeoutSec = PrefsStore.downloadStallTimeout.value.coerceIn(5, 120)
            if (multiBoost) {
                networkSession = NetworkBinder.acquireSession(
                    context = applicationContext,
                    enableCellularBoost = true,
                    readTimeoutSec = stallTimeoutSec.toLong(),
                )
            }
            val boundClients = networkSession?.clients.orEmpty()
            val maxConcurrentItems = PrefsStore.downloadSimultaneous.value.coerceIn(1, 5)

            while (true) {
                rescanRequested.set(false)
                val firstPeek = dao.getNextQueuedDownload()
                if (firstPeek == null) {
                    if (rescanRequested.get()) continue
                    AppLogger.dl("DownloadService queue empty, finishing loop")
                    break
                }

                coroutineScope {
                    val slots = (0 until maxConcurrentItems).map {
                        async(Dispatchers.IO) {
                            while (true) {
                                val nextItem = dequeueMutex.withLock {
                                    dao.getNextQueuedDownload()?.also {
                                        dao.updateStatus(it.id, DownloadStatus.PROBING)
                                    }
                                } ?: break

                                val netPolicyErr = checkNetworkPolicyError()
                                if (netPolicyErr != null) {
                                    dao.updateFailed(nextItem.id, netPolicyErr)
                                    break
                                }

                                AppLogger.dl("DownloadService dequeued id=${nextItem.id} title=${nextItem.title}")
                                val downloader = SegmentDownloader(dao)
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

                                AppLogger.dl("DownloadService finished id=${nextItem.id} success=$success")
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
            isQueueProcessing.set(false)
            if (rescanRequested.get()) {
                triggerQueue()
            } else if (activeDownloaders.isEmpty()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun updateProgressNotification(title: String, progressPct: Int, downloadedBytes: Long, speedBps: Long) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val speedMb = speedBps / (1024f * 1024f)
            val contentText = if (progressPct > 0) {
                String.format(Locale.US, "%d%% • %.2f MB/s", progressPct, speedMb)
            } else {
                val mb = downloadedBytes / (1024f * 1024f)
                String.format(Locale.US, "%.1f MB • %.2f MB/s", mb, speedMb)
            }

            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Downloading $title")
                .setContentText(contentText)
                .setSmallIcon(android.R.drawable.stat_sys_download)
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
            .setContentText("Initializing download...")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun startForegroundCompat(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(id, notification)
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

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val timeoutNotification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Download Paused (System Budget)")
            .setContentText("Tap to resume download")
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(resumePending)
            .setAutoCancel(true)
            .build()

        manager.notify(TIMEOUT_NOTIFICATION_ID, timeoutNotification)
        stopForeground(STOP_FOREGROUND_REMOVE)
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

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyMovieHouse:DownloadWakeLock")?.apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        AppLogger.dl("DownloadService onDestroy")
        serviceScope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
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
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CLEAR_COMPLETED
                putExtra(EXTRA_DELETE_FILES, deleteFiles)
            }
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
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
                AppLogger.dlError("startForegroundService failed action=$action: ${e.localizedMessage}", e)
            }
        }
    }
}
