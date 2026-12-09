package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RustDownloadAdapterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeDownloadDao : DownloadDao {
        val items = linkedMapOf<String, DownloadItemEntity>()
        val segments = linkedMapOf<String, MutableList<DownloadSegmentEntity>>()
        private val itemsFlow = MutableStateFlow<List<DownloadItemEntity>>(emptyList())

        private fun syncFlow() {
            itemsFlow.value = items.values.toList()
        }

        override fun getAllDownloads(): Flow<List<DownloadItemEntity>> = itemsFlow

        override fun getActiveDownloads(): Flow<List<DownloadItemEntity>> =
            itemsFlow.map { list -> list.filter { it.status != DownloadStatus.COMPLETED } }

        override fun getCompletedDownloads(): Flow<List<DownloadItemEntity>> =
            itemsFlow.map { list -> list.filter { it.status == DownloadStatus.COMPLETED } }

        override suspend fun getDownloadById(id: String): DownloadItemEntity? = items[id]

        override suspend fun getNextQueuedDownload(): DownloadItemEntity? =
            items.values.firstOrNull { it.status == DownloadStatus.QUEUED }

        override suspend fun countPendingQueueItems(): Int =
            items.values.count {
                it.status == DownloadStatus.QUEUED ||
                    it.status == DownloadStatus.PROBING ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.MOVING
            }

        override suspend fun getKnownTargetPaths(): List<String> =
            items.values.filter { it.status != DownloadStatus.FAILED }.map { it.targetFilePath }

        override suspend fun getAllReferencedFilePaths(): List<String> =
            items.values.flatMap { listOf(it.partFilePath, it.targetFilePath) }.distinct()

        override suspend fun insertOrUpdateDownload(item: DownloadItemEntity) {
            items[item.id] = item
            syncFlow()
        }

        override suspend fun insertDownloads(items: List<DownloadItemEntity>) {
            items.forEach { this.items[it.id] = it }
            syncFlow()
        }

        override suspend fun updateDownload(item: DownloadItemEntity) {
            items[item.id] = item
            syncFlow()
        }

        override suspend fun updateStatus(id: String, status: DownloadStatus, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = status, updatedAt = updatedAt) }
            syncFlow()
        }

        override suspend fun updateFailed(id: String, errorMessage: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = DownloadStatus.FAILED, errorMessage = errorMessage, updatedAt = updatedAt) }
            syncFlow()
        }

        override suspend fun updateFailedWithKind(
            id: String,
            errorMessage: String,
            containerFormat: String,
            updatedAt: Long,
        ) {
            items[id]?.let {
                items[id] = it.copy(
                    status = DownloadStatus.FAILED,
                    errorMessage = errorMessage,
                    containerFormat = containerFormat,
                    mediaValidated = false,
                    updatedAt = updatedAt,
                )
            }
            syncFlow()
        }

        override suspend fun updateRetrySource(
            id: String,
            streamUrl: String,
            updatedAt: Long,
        ) {
            items[id]?.let {
                items[id] = it.copy(
                    streamUrl = streamUrl,
                    errorMessage = null,
                    status = DownloadStatus.QUEUED,
                    updatedAt = updatedAt,
                )
            }
            syncFlow()
        }

        override suspend fun clearError(id: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(errorMessage = null, updatedAt = updatedAt) }
            syncFlow()
        }

        override suspend fun requeueInterruptedDownloads(updatedAt: Long) {}

        override suspend fun updateProbeMetadata(
            id: String,
            totalBytes: Long,
            acceptRanges: Boolean,
            etag: String?,
            lastModified: String?,
            streamUrl: String,
            updatedAt: Long,
        ) {
            items[id]?.let {
                items[id] = it.copy(
                    totalBytes = totalBytes,
                    acceptRanges = acceptRanges,
                    etag = etag,
                    lastModified = lastModified,
                    streamUrl = streamUrl,
                    updatedAt = updatedAt,
                )
            }
            syncFlow()
        }

        override suspend fun updateMediaMetadata(
            id: String,
            targetFilePath: String,
            containerFormat: String,
            videoCodec: String?,
            audioCodec: String?,
            resolutionLabel: String?,
            mediaDurationMs: Long,
            mediaValidated: Boolean,
            updatedAt: Long,
        ) {
            items[id]?.let {
                items[id] = it.copy(
                    targetFilePath = targetFilePath,
                    containerFormat = containerFormat,
                    videoCodec = videoCodec,
                    audioCodec = audioCodec,
                    resolutionLabel = resolutionLabel,
                    mediaDurationMs = mediaDurationMs,
                    mediaValidated = mediaValidated,
                    updatedAt = updatedAt,
                )
            }
            syncFlow()
        }

        override suspend fun updateProgress(id: String, downloaded: Long, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(downloadedBytes = downloaded, updatedAt = updatedAt) }
            syncFlow()
        }

        override suspend fun updateFinalMoveResult(
            id: String,
            status: DownloadStatus,
            finalUri: String?,
            finalPath: String?,
            downloadedBytes: Long,
            updatedAt: Long,
        ) {
            items[id]?.let {
                items[id] = it.copy(
                    status = status,
                    finalUri = finalUri,
                    finalPath = finalPath,
                    downloadedBytes = downloadedBytes,
                    updatedAt = updatedAt,
                )
            }
            syncFlow()
        }

        override suspend fun deleteDownload(id: String) {
            items.remove(id)
            segments.remove(id)
            syncFlow()
        }

        override suspend fun getSegmentsForDownload(downloadId: String): List<DownloadSegmentEntity> =
            segments[downloadId].orEmpty().toList()

        override fun observeSegmentsForDownload(downloadId: String): Flow<List<DownloadSegmentEntity>> =
            MutableStateFlow(segments[downloadId].orEmpty().toList())

        override suspend fun insertSegments(segments: List<DownloadSegmentEntity>) {
            segments.forEach { seg ->
                this.segments.getOrPut(seg.downloadId) { mutableListOf() }.add(seg)
            }
        }

        override suspend fun updateSegmentProgress(segmentId: Long, downloaded: Long, completed: Boolean) {}

        override suspend fun deleteSegmentsForDownload(downloadId: String) {
            segments.remove(downloadId)
        }
    }

    private fun sampleItem(id: String = "item-1"): DownloadItemEntity {
        val target = File(tempFolder.root, "$id.mp4")
        val part = File(tempFolder.root, "$id.mp4.part")
        return DownloadItemEntity(
            id = id,
            title = "Sample Movie",
            type = "movie",
            seasonNumber = null,
            episodeNumber = null,
            episodeLabel = null,
            posterUrl = null,
            streamUrl = "https://cdn.example.com/video.mp4?token=secret",
            originalUrl = "https://cdn.example.com/video.mp4?token=secret",
            quality = "1080p",
            language = "English",
            headersJson = "",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = -1L,
            downloadedBytes = 0L,
            acceptRanges = true,
            status = DownloadStatus.QUEUED,
            sourceName = "TestSource",
            hostName = "cdn.example.com",
            connectionCount = 4,
            createdAt = 1000L,
            updatedAt = 1000L,
        )
    }

    private fun mp4Payload(size: Int, fillByte: Byte): ByteArray {
        val bytes = ByteArray(size) { fillByte }
        val header = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
        )
        header.copyInto(bytes, endIndex = minOf(header.size, size))
        return bytes
    }

    @Test
    fun `start maps probe progress and completion to Room`() = runTest {
        val dao = FakeDownloadDao()
        val item = sampleItem("ok-1")
        dao.insertOrUpdateDownload(item)

        val progressEvents = mutableListOf<Triple<Long, Long, Long>>()
        val fakeBridge = object : RustEngineBridge {
            override fun isAvailable(): Boolean = true
            override fun engineVersion(): String = "test"
            override fun start(job: RustJobSpec, listener: RustListener) {
                listener.onProbe(
                    RustProbeInfo(
                        contentLength = 1024L,
                        acceptRanges = true,
                        etag = "\"abc\"",
                        lastModified = null,
                        contentType = "video/mp4",
                        resolvedHost = "https://cdn.example.com",
                        finalUrl = job.url,
                        responseCode = 200,
                    )
                )
                listener.onProgress(
                    downloadedBytes = 512L,
                    totalBytes = 1024L,
                    speedBps = 2048L,
                    segments = listOf(RustSegmentSpec(0, 0L, 1023L, 512L, false)),
                )
                File(job.destPath).writeBytes(mp4Payload(1024, 1))
                listener.onDone(job.destPath)
            }

            override fun resume(job: RustJobSpec, listener: RustListener) {}
            override fun pause(id: String): Boolean = true
            override fun cancel(id: String): Boolean = true
        }

        val adapter = RustDownloadAdapter(dao, fakeBridge, perHostCapProvider = { 8 })
        val ok = adapter.download(
            item = item,
            maxConnections = 4,
            onProgress = { d, t, s -> progressEvents.add(Triple(d, t, s)) },
        )

        assertTrue(ok)
        val saved = dao.getDownloadById("ok-1")!!
        assertEquals(DownloadStatus.COMPLETED, saved.status)
        assertEquals(1024L, saved.totalBytes)
        assertEquals(1024L, saved.downloadedBytes)
        assertTrue(progressEvents.any { it.first == 512L && it.second == 1024L })
    }

    @Test
    fun `resume uses saved segments and passes re-resolved url`() = runTest {
        val dao = FakeDownloadDao()
        val item = sampleItem("res-1")
        dao.insertOrUpdateDownload(item)
        dao.insertSegments(
            listOf(
                DownloadSegmentEntity(
                    segmentId = 1L,
                    downloadId = "res-1",
                    segmentIndex = 0,
                    startByte = 0L,
                    endByte = 999L,
                    currentDownloadedBytes = 400L,
                    isCompleted = false,
                )
            )
        )

        var calledResume = false
        var returnedUrl: String? = null
        val fakeBridge = object : RustEngineBridge {
            override fun isAvailable(): Boolean = true
            override fun engineVersion(): String = "test"
            override fun start(job: RustJobSpec, listener: RustListener) {}
            override fun resume(job: RustJobSpec, listener: RustListener) {
                calledResume = true
                assertEquals(1, job.savedSegments.size)
                assertEquals(400L, job.savedSegments.first().downloadedBytes)
                returnedUrl = listener.onNeedNewUrl("HTTP_403")
                File(job.destPath).writeBytes(mp4Payload(500, 2))
                listener.onDone(job.destPath)
            }

            override fun pause(id: String): Boolean = true
            override fun cancel(id: String): Boolean = true
        }

        val adapter = RustDownloadAdapter(dao, fakeBridge, perHostCapProvider = { 8 })
        val ok = adapter.download(
            item = item,
            onReResolveUrl = { "https://fresh.example.com/video.mp4" },
        )

        assertTrue(calledResume)
        assertEquals("https://fresh.example.com/video.mp4", returnedUrl)
        assertTrue(ok)
    }

    @Test
    fun `internal error falls back once to Kotlin engine`() = runTest {
        val dao = FakeDownloadDao()
        val item = sampleItem("fb-1")
        dao.insertOrUpdateDownload(item)

        var fallbackCount = 0
        val fakeBridge = object : RustEngineBridge {
            override fun isAvailable(): Boolean = false
            override fun engineVersion(): String = "unavailable"
            override fun start(job: RustJobSpec, listener: RustListener) {}
            override fun resume(job: RustJobSpec, listener: RustListener) {}
            override fun pause(id: String): Boolean = false
            override fun cancel(id: String): Boolean = false
        }

        val fakeKotlinEngine = object : DownloaderEngine {
            override suspend fun download(
                item: DownloadItemEntity,
                maxConnections: Int,
                onProgress: ((Long, Long, Long) -> Unit)?,
                onReResolveUrl: (suspend (String) -> String?)?,
                onMirrorFallback: (suspend (String) -> String?)?,
                maxRetries: Int,
                stallTimeoutMs: Long,
                speedLimitKbps: Long,
                useLegacySingleEngine: Boolean,
                boundClients: List<BoundNetworkClient>,
                onNetworkSpeed: ((Long, Long, Boolean) -> Unit)?,
                userMarkedWifiHostsProvider: () -> Set<String>,
            ): Boolean {
                fallbackCount++
                dao.updateStatus(item.id, DownloadStatus.COMPLETED)
                return true
            }

            override fun pause() {}
            override fun cancel() {}
        }

        val adapter = RustDownloadAdapter(
            downloadDao = dao,
            bridge = fakeBridge,
            fallbackFactory = { fakeKotlinEngine },
            perHostCapProvider = { 8 },
        )
        val ok = adapter.download(item = item)

        assertTrue(ok)
        assertEquals(1, fallbackCount)
        assertEquals(DownloadStatus.COMPLETED, dao.getDownloadById("fb-1")?.status)
    }

    @Test
    fun `paused error sets PAUSED status without failing`() = runTest {
        val dao = FakeDownloadDao()
        val item = sampleItem("pause-1")
        dao.insertOrUpdateDownload(item)

        val fakeBridge = object : RustEngineBridge {
            override fun isAvailable(): Boolean = true
            override fun engineVersion(): String = "test"
            override fun start(job: RustJobSpec, listener: RustListener) {
                listener.onError("PAUSED", "Paused by user")
            }

            override fun resume(job: RustJobSpec, listener: RustListener) {}
            override fun pause(id: String): Boolean = true
            override fun cancel(id: String): Boolean = true
        }

        val adapter = RustDownloadAdapter(dao, fakeBridge, perHostCapProvider = { 8 })
        val ok = adapter.download(item = item)

        assertFalse(ok)
        assertEquals(DownloadStatus.PAUSED, dao.getDownloadById("pause-1")?.status)
    }
}
