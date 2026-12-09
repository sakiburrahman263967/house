package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageAndPickerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class QueueFakeDao : DownloadDao {
        val items = linkedMapOf<String, DownloadItemEntity>()
        private val flow = MutableStateFlow<List<DownloadItemEntity>>(emptyList())

        private fun sync() {
            flow.value = items.values.toList()
        }

        override fun getAllDownloads(): Flow<List<DownloadItemEntity>> = flow
        override fun getActiveDownloads(): Flow<List<DownloadItemEntity>> = flow.map { l -> l.filter { it.status != DownloadStatus.COMPLETED } }
        override fun getCompletedDownloads(): Flow<List<DownloadItemEntity>> = flow.map { l -> l.filter { it.status == DownloadStatus.COMPLETED } }
        override suspend fun getDownloadById(id: String): DownloadItemEntity? = items[id]
        override suspend fun getNextQueuedDownload(): DownloadItemEntity? =
            items.values.filter { it.status == DownloadStatus.QUEUED }.minByOrNull { it.createdAt }

        override suspend fun countPendingQueueItems(): Int =
            items.values.count {
                it.status == DownloadStatus.QUEUED ||
                    it.status == DownloadStatus.PROBING ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.MOVING
            }

        override suspend fun getKnownTargetPaths(): List<String> = items.values.map { it.targetFilePath }
        override suspend fun getAllReferencedFilePaths(): List<String> = items.values.flatMap { listOf(it.partFilePath, it.targetFilePath) }
        override suspend fun insertOrUpdateDownload(item: DownloadItemEntity) {
            items[item.id] = item
            sync()
        }

        override suspend fun insertDownloads(items: List<DownloadItemEntity>) {
            items.forEach { this.items[it.id] = it }
            sync()
        }

        override suspend fun updateDownload(item: DownloadItemEntity) {
            items[item.id] = item
            sync()
        }

        override suspend fun updateStatus(id: String, status: DownloadStatus, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = status, updatedAt = updatedAt) }
            sync()
        }

        override suspend fun updateFailed(id: String, errorMessage: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = DownloadStatus.FAILED, errorMessage = errorMessage, updatedAt = updatedAt) }
            sync()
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
            sync()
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
            sync()
        }

        override suspend fun clearError(id: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(errorMessage = null, updatedAt = updatedAt) }
            sync()
        }

        override suspend fun requeueInterruptedDownloads(updatedAt: Long) {}
        override suspend fun updateProbeMetadata(id: String, totalBytes: Long, acceptRanges: Boolean, etag: String?, lastModified: String?, streamUrl: String, updatedAt: Long) {}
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
            sync()
        }

        override suspend fun updateProgress(id: String, downloaded: Long, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(downloadedBytes = downloaded, updatedAt = updatedAt) }
            sync()
        }

        override suspend fun updateFinalMoveResult(id: String, status: DownloadStatus, finalUri: String?, finalPath: String?, downloadedBytes: Long, updatedAt: Long) {
            items[id]?.let {
                items[id] = it.copy(status = status, finalUri = finalUri, finalPath = finalPath, downloadedBytes = downloadedBytes, updatedAt = updatedAt)
            }
            sync()
        }

        override suspend fun deleteDownload(id: String) {
            items.remove(id)
            sync()
        }

        override suspend fun getSegmentsForDownload(downloadId: String): List<DownloadSegmentEntity> = emptyList()
        override fun observeSegmentsForDownload(downloadId: String): Flow<List<DownloadSegmentEntity>> = MutableStateFlow(emptyList())
        override suspend fun insertSegments(segments: List<DownloadSegmentEntity>) {}
        override suspend fun updateSegmentProgress(segmentId: Long, downloaded: Long, completed: Boolean) {}
        override suspend fun deleteSegmentsForDownload(downloadId: String) {}
    }

    @Test
    fun `queue of 5 items with parallel limit 2 finishes all 5 items cleanly`() = runBlocking {
        val dao = QueueFakeDao()
        val batch = (1..5).map { idx ->
            DownloadItemEntity(
                id = "ep-$idx",
                title = "Dark",
                type = "series",
                seasonNumber = 1,
                episodeNumber = idx,
                episodeLabel = "S1E$idx",
                posterUrl = null,
                streamUrl = "https://cdn.example.com/ep$idx.mp4",
                originalUrl = "https://cdn.example.com/ep$idx.mp4",
                quality = "1080p",
                language = "English",
                headersJson = "",
                targetFilePath = File(tempFolder.root, "Dark_S1E${idx}_1080p.mp4").absolutePath,
                partFilePath = File(tempFolder.root, "Dark_S1E${idx}_1080p.mp4.part").absolutePath,
                totalBytes = 1000L,
                downloadedBytes = 0L,
                acceptRanges = true,
                status = DownloadStatus.QUEUED,
                sourceName = "Test",
                hostName = "cdn.example.com",
                connectionCount = 4,
                createdAt = idx.toLong(),
                updatedAt = idx.toLong(),
            )
        }
        dao.insertDownloads(batch)

        val dequeueMutex = Mutex()
        val completedOrder = mutableListOf<String>()
        coroutineScope {
            (0 until 2).map {
                async(Dispatchers.IO) {
                    while (true) {
                        val next = dequeueMutex.withLock {
                            dao.getNextQueuedDownload()?.also {
                                dao.updateStatus(it.id, DownloadStatus.PROBING)
                            }
                        } ?: break
                        delay(20L)
                        dao.updateStatus(next.id, DownloadStatus.COMPLETED)
                        synchronized(completedOrder) { completedOrder.add(next.id) }
                    }
                }
            }.awaitAll()
        }

        assertEquals(5, completedOrder.size)
        assertTrue(dao.items.values.all { it.status == DownloadStatus.COMPLETED })
    }

    @Test
    fun `buildAppVolumesFromDirs enumerates Phone storage and SD card when 2 volumes exist`() {
        val internalDir = File(tempFolder.root, "internal")
        val sdDir = File(tempFolder.root, "sdcard")
        val volumes = StorageVolumeHelper.buildAppVolumesFromDirs(
            dirs = listOf(internalDir, sdDir),
            statProvider = { dir ->
                if (dir == internalDir) (10_000_000_000L to 64_000_000_000L)
                else (32_000_000_000L to 128_000_000_000L)
            },
        )
        assertEquals(2, volumes.size)
        assertEquals(SaveLocationType.APP_PRIMARY, volumes[0].type)
        assertEquals("Phone storage", volumes[0].label)
        assertEquals(SaveLocationType.APP_SD, volumes[1].type)
        assertEquals("SD card", volumes[1].label)
    }

    @Test
    fun `missing SD card or revoked SAF returns Unavailable without silent primary fallback`() {
        val internalVol = AppStorageVolume(
            type = SaveLocationType.APP_PRIMARY,
            label = "Phone storage",
            directory = File(tempFolder.root, "internal/MMH_Downloads"),
            freeBytes = 20_000_000_000L,
            totalBytes = 64_000_000_000L,
        )

        val sdMissing = StorageVolumeHelper.resolveLocationPure(
            preferredType = SaveLocationType.APP_SD,
            treeUriString = null,
            volumes = listOf(internalVol),
            safChecker = { SafCheckResult(false, false, 0L, "", false) },
        )
        assertTrue(sdMissing is ResolvedSaveLocation.Unavailable)
        assertEquals(SaveLocationType.APP_SD, (sdMissing as ResolvedSaveLocation.Unavailable).type)
        assertNotNull(sdMissing.fallbackPrimary)

        val safRevoked = StorageVolumeHelper.resolveLocationPure(
            preferredType = SaveLocationType.SAF,
            treeUriString = "content://com.android.externalstorage.documents/tree/primary%3AMovies",
            volumes = listOf(internalVol),
            safChecker = {
                SafCheckResult(
                    hasPermission = false,
                    accessible = false,
                    freeBytes = 0L,
                    folderDisplayName = "Movies",
                    isPrimaryVolume = true,
                    errorReason = "Save location not available: permission revoked",
                )
            },
        )
        assertTrue(safRevoked is ResolvedSaveLocation.Unavailable)
        assertTrue((safRevoked as ResolvedSaveLocation.Unavailable).reason.contains("not available", ignoreCase = true))
    }

    @Test
    fun `StagingMoveStateMachine verifies stages keeps staging file on MoveFailed and recovers on RetryMove`() {
        var state = StagingMoveStateMachine.MoveState()
        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.DownloadComplete)
        assertEquals(StagingMoveStateMachine.MovePhase.STAGE_VERIFY, state.phase)

        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.StageVerified)
        assertEquals(StagingMoveStateMachine.MovePhase.MOVING, state.phase)

        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.MoveProgress(45))
        assertEquals(45, state.progressPct)

        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.MoveFailed("SAF permission revoked"))
        assertEquals(StagingMoveStateMachine.MovePhase.ERROR, state.phase)
        assertTrue(state.stagingIntact)

        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.RetryMove)
        assertEquals(StagingMoveStateMachine.MovePhase.STAGE_VERIFY, state.phase)

        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.StageVerified)
        state = StagingMoveStateMachine.reduce(state, StagingMoveStateMachine.MoveEvent.MoveSucceeded("content://tree/file.mp4"))
        assertEquals(StagingMoveStateMachine.MovePhase.DONE, state.phase)
        assertFalse(state.stagingIntact)
        assertEquals("content://tree/file.mp4", state.finalUri)
    }

    @Test
    fun `same-volume SAF checks double space for staging plus move while SizeRangeReducer remembers per quality`() {
        val safSameVol = ResolvedSaveLocation.Available(
            type = SaveLocationType.SAF,
            stagingDir = tempFolder.root,
            targetDir = null,
            treeUriString = "content://tree/primary%3AMovies",
            displayLabel = "Movies",
            freeBytes = 3_000_000_000L, // 3 GB
            stagingFreeBytes = 3_000_000_000L,
            isSameVolumeForSaf = true,
        )
        val err = StorageVolumeHelper.checkFreeSpaceForDownload(safSameVol, 2_000_000_000L) // needs 4 GB
        assertNotNull(err)
        assertTrue(err!!.contains("Not enough space", ignoreCase = true))

        val spec4k = SizeRangeReducer.autoRangeForQuality("4K", isSeries = true)
        val spec1080 = SizeRangeReducer.autoRangeForQuality("1080p", isSeries = true)
        assertEquals("4K", spec4k.quality)
        assertEquals("1080p", spec1080.quality)
        assertNotEquals(spec4k.minMb, spec1080.minMb)
    }
}
