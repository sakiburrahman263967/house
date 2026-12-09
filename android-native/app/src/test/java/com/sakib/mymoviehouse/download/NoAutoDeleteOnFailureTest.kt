package com.sakib.mymoviehouse.download

import android.content.Context
import android.content.ContextWrapper
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

class NoAutoDeleteOnFailureTest {

    private lateinit var server: MockWebServer
    private lateinit var tempDir: File

    private class RecordingFakeDao : DownloadDao {
        val items = linkedMapOf<String, DownloadItemEntity>()
        val deletedIds = mutableListOf<String>()
        private val flow = MutableStateFlow<List<DownloadItemEntity>>(emptyList())

        private fun sync() {
            flow.value = items.values.toList()
        }

        override fun getAllDownloads(): Flow<List<DownloadItemEntity>> = flow
        override fun getActiveDownloads(): Flow<List<DownloadItemEntity>> =
            flow.map { list -> list.filter { it.status != DownloadStatus.COMPLETED } }

        override fun getCompletedDownloads(): Flow<List<DownloadItemEntity>> =
            flow.map { list -> list.filter { it.status == DownloadStatus.COMPLETED } }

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

        override suspend fun getKnownTargetPaths(): List<String> = items.values.map { it.targetFilePath }
        override suspend fun getAllReferencedFilePaths(): List<String> =
            items.values.flatMap { listOf(it.partFilePath, it.targetFilePath) }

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
            items[id]?.let {
                items[id] = it.copy(status = DownloadStatus.FAILED, errorMessage = errorMessage, updatedAt = updatedAt)
            }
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

        override suspend fun updateRetrySource(id: String, streamUrl: String, updatedAt: Long) {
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
        override suspend fun updateProbeMetadata(
            id: String,
            totalBytes: Long,
            acceptRanges: Boolean,
            etag: String?,
            lastModified: String?,
            streamUrl: String,
            updatedAt: Long,
        ) {}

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
        ) {}

        override suspend fun updateProgress(id: String, downloaded: Long, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(downloadedBytes = downloaded, updatedAt = updatedAt) }
            sync()
        }

        override suspend fun updateFinalMoveResult(
            id: String,
            status: DownloadStatus,
            finalUri: String?,
            finalPath: String?,
            downloadedBytes: Long,
            updatedAt: Long,
        ) {}

        override suspend fun deleteDownload(id: String) {
            deletedIds.add(id)
            items.remove(id)
            sync()
        }

        override suspend fun getSegmentsForDownload(downloadId: String): List<DownloadSegmentEntity> = emptyList()
        override fun observeSegmentsForDownload(downloadId: String): Flow<List<DownloadSegmentEntity>> =
            MutableStateFlow(emptyList())

        override suspend fun insertSegments(segments: List<DownloadSegmentEntity>) {}
        override suspend fun updateSegmentProgress(segmentId: Long, downloaded: Long, completed: Boolean) {}
        override suspend fun deleteSegmentsForDownload(downloadId: String) {}
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tempDir = File(System.getProperty("java.io.tmpdir"), "mmh_no_autodelete_${System.currentTimeMillis()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    @Test
    fun `failed download stays in Room as FAILED with detected format and is never auto-deleted`() = runBlocking {
        val dao = RecordingFakeDao()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody("<!doctype html><html><title>AzNude Mirror Gate</title><body>Expired token</body></html>")
            }
        }

        val target = File(tempDir, "aznude_clip.mp4")
        val part = File(tempDir, "aznude_clip.mp4.part")
        val item = DownloadItemEntity(
            id = "aznude-fail-1",
            title = "Test AzNude Clip",
            type = "movie",
            streamUrl = server.url("/clip_page").toString(),
            originalUrl = "https://www.aznude.com/view/celeb/clip1.html",
            quality = "720p",
            language = "Default",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
        )
        dao.insertOrUpdateDownload(item)

        val ok = SegmentDownloader(dao).download(item, maxConnections = 2)

        assertFalse(ok)
        assertTrue("Failed row must NOT be deleted automatically", dao.deletedIds.isEmpty())
        val saved = dao.getDownloadById("aznude-fail-1")
        assertNotNull(saved)
        assertEquals(DownloadStatus.FAILED, saved?.status)
        assertEquals("HTML", saved?.containerFormat)
        assertEquals("Page, not a video file", saved?.errorMessage)
        assertNotEquals(DownloadStatus.COMPLETED, saved?.status)
    }

    @Test
    fun `aznude downloads with identical title and different urls produce unique filenames`() {
        val fakeContext = Proxy.newProxyInstance(
            Context::class.java.classLoader,
            arrayOf(Context::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getApplicationContext" -> null
                "getExternalFilesDirs" -> arrayOf(tempDir)
                "getExternalFilesDir" -> tempDir
                "getFilesDir" -> tempDir
                "getPackageName" -> "com.sakib.mymoviehouse"
                else -> null
            }
        } as Context
        val appCtx = object : ContextWrapper(fakeContext) {
            override fun getApplicationContext(): Context = this
            override fun getExternalFilesDirs(type: String?): Array<File?> = arrayOf(tempDir)
            override fun getExternalFilesDir(type: String?): File = tempDir
            override fun getFilesDir(): File = tempDir
            override fun getPackageName(): String = "com.sakib.mymoviehouse"
        }

        val loc = ResolvedSaveLocation.Available(
            type = SaveLocationType.APP_PRIMARY,
            stagingDir = tempDir,
            targetDir = tempDir,
            treeUriString = null,
            displayLabel = "Phone storage",
            freeBytes = 10_000_000_000L,
            stagingFreeBytes = 10_000_000_000L,
            isSameVolumeForSaf = false,
        )

        val streamA = ResolvedStream(
            playableUrl = "https://cdn1.aznude.com/video/clip_alpha_720p.mp4",
            rawUrl = "https://cdn1.aznude.com/video/clip_alpha_720p.mp4",
            serverLabel = "MP4",
            addonLabel = "AzNude",
            qualityBadge = "720p",
            isPlayable = true,
            isDownloadable = true,
        )
        val streamB = ResolvedStream(
            playableUrl = "https://cdn1.aznude.com/video/clip_beta_720p.mp4",
            rawUrl = "https://cdn1.aznude.com/video/clip_beta_720p.mp4",
            serverLabel = "MP4",
            addonLabel = "AzNude",
            qualityBadge = "720p",
            isPlayable = true,
            isDownloadable = true,
        )

        val itemA = DownloadManager.buildDownloadItem(
            context = appCtx,
            stream = streamA,
            title = "Same Celebrity Scene",
            type = "movie",
            posterUrl = null,
            resolvedLoc = loc,
            forceUniqueFilename = true,
            originalPageUrl = "https://www.aznude.com/view/celeb/a.html",
        )
        val itemB = DownloadManager.buildDownloadItem(
            context = appCtx,
            stream = streamB,
            title = "Same Celebrity Scene",
            type = "movie",
            posterUrl = null,
            resolvedLoc = loc,
            forceUniqueFilename = true,
            originalPageUrl = "https://www.aznude.com/view/celeb/b.html",
        )

        assertNotEquals(itemA.targetFilePath, itemB.targetFilePath)
        assertNotEquals(itemA.partFilePath, itemB.partFilePath)
    }
}
