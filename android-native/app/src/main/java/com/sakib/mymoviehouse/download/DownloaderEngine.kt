package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.db.DownloadItemEntity

/**
 * Shared contract implemented by both the Kotlin [SegmentDownloader] and the
 * UniFFI-backed [RustDownloadAdapter].
 */
interface DownloaderEngine {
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
    ): Boolean

    fun pause()

    fun cancel()
}
