package com.sakib.mymoviehouse.startup

import android.content.Context
import android.os.SystemClock
import com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader
import com.sakib.mymoviehouse.download.StorageVolumeHelper
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates non-blocking app initialization, startup milestones under log tag `START`,
 * and deferred background warmups after the first Home frame.
 */
object AppStartupCoordinator {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var processStartElapsedMs: Long = SystemClock.elapsedRealtime()

    private val coreStorageDeferred = CompletableDeferred<Unit>()
    private val firstHomeFrameDeferred = CompletableDeferred<Unit>()

    private val coreInitStarted = AtomicBoolean(false)
    private val cachedHomeLogged = AtomicBoolean(false)
    private val firstFrameLogged = AtomicBoolean(false)
    private val deferredWarmupsStarted = AtomicBoolean(false)

    private val _dbReady = MutableStateFlow(false)
    val dbReady: StateFlow<Boolean> = _dbReady.asStateFlow()

    private val _cachedHomeReady = MutableStateFlow(false)
    val cachedHomeReady: StateFlow<Boolean> = _cachedHomeReady.asStateFlow()

    fun elapsedMs(): Long = (SystemClock.elapsedRealtime() - processStartElapsedMs).coerceAtLeast(0L)

    fun onProcessStart() {
        processStartElapsedMs = SystemClock.elapsedRealtime()
        AppLogger.start("process_start t=0ms")
    }

    fun startCoreStorageInit(context: Context) {
        if (!coreInitStarted.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        scope.launch {
            runCatching {
                PrefsStore.init(appCtx)
                LocalSourcesStore.init(appCtx)
                PersistentApiCache.init(appCtx)
                HttpCacheRepository.init(appCtx)
            }.onFailure { err ->
                AppLogger.e(AppLogger.TAG_START, "core_storage_init_error", err)
            }
            _dbReady.value = true
            coreStorageDeferred.complete(Unit)
            AppLogger.start("cache_db_ready t=+${elapsedMs()}ms")
        }
    }

    suspend fun awaitCoreStorageReady(timeoutMs: Long = 2500L) {
        if (coreStorageDeferred.isCompleted) return
        withTimeoutOrNull(timeoutMs) {
            coreStorageDeferred.await()
        }
    }

    fun markHomeDataReady(fromCache: Boolean, rowCount: Int) {
        if (rowCount > 0 || !fromCache) {
            _cachedHomeReady.value = true
        }
        if (cachedHomeLogged.compareAndSet(false, true)) {
            AppLogger.start("cached_home_checked t=+${elapsedMs()}ms fromCache=$fromCache rows=$rowCount")
        }
    }

    fun onFirstHomeFrameDrawn(context: Context) {
        if (firstFrameLogged.compareAndSet(false, true)) {
            firstHomeFrameDeferred.complete(Unit)
            AppLogger.start("first_home_frame t=+${elapsedMs()}ms")
            scheduleDeferredWarmups(context.applicationContext)
        }
    }

    suspend fun awaitFirstHomeFrame(timeoutMs: Long = 1600L) {
        if (firstHomeFrameDeferred.isCompleted) return
        withTimeoutOrNull(timeoutMs) {
            firstHomeFrameDeferred.await()
        }
    }

    private fun scheduleDeferredWarmups(appCtx: Context) {
        if (!deferredWarmupsStarted.compareAndSet(false, true)) return
        scope.launch {
            runCatching { CloudstreamPluginLoader.init(appCtx) }
            runCatching { LocalCloudstreamProxy.ensureStarted() }
            runCatching { StorageVolumeHelper.cleanupOrphanStagingFiles(appCtx) }
            AppLogger.start("deferred_warmups_dispatched t=+${elapsedMs()}ms")
        }
    }
}
