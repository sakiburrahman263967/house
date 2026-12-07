package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class MediaFormatAndHlsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    private class MemoryDao : DownloadDao {
        val items = linkedMapOf<String, DownloadItemEntity>()
        private val flow = MutableStateFlow<List<DownloadItemEntity>>(emptyList())
        private fun sync() { flow.value = items.values.toList() }

        override fun getAllDownloads(): Flow<List<DownloadItemEntity>> = flow
        override fun getActiveDownloads(): Flow<List<DownloadItemEntity>> = flow.map { it.filter { e -> e.status != DownloadStatus.COMPLETED } }
        override fun getCompletedDownloads(): Flow<List<DownloadItemEntity>> = flow.map { it.filter { e -> e.status == DownloadStatus.COMPLETED } }
        override suspend fun getDownloadById(id: String): DownloadItemEntity? = items[id]
        override suspend fun getNextQueuedDownload(): DownloadItemEntity? = items.values.firstOrNull { it.status == DownloadStatus.QUEUED }
        override suspend fun countPendingQueueItems(): Int = 0
        override suspend fun getKnownTargetPaths(): List<String> = items.values.map { it.targetFilePath }
        override suspend fun getAllReferencedFilePaths(): List<String> = items.values.map { it.targetFilePath }
        override suspend fun insertOrUpdateDownload(item: DownloadItemEntity) { items[item.id] = item; sync() }
        override suspend fun insertDownloads(items: List<DownloadItemEntity>) { items.forEach { this.items[it.id] = it }; sync() }
        override suspend fun updateDownload(item: DownloadItemEntity) { items[item.id] = item; sync() }
        override suspend fun updateStatus(id: String, status: DownloadStatus, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = status, updatedAt = updatedAt) }; sync()
        }
        override suspend fun updateFailed(id: String, errorMessage: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = DownloadStatus.FAILED, errorMessage = errorMessage, updatedAt = updatedAt) }; sync()
        }
        override suspend fun clearError(id: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(errorMessage = null, updatedAt = updatedAt) }; sync()
        }
        override suspend fun requeueInterruptedDownloads(updatedAt: Long) {}
        override suspend fun updateProbeMetadata(id: String, totalBytes: Long, acceptRanges: Boolean, etag: String?, lastModified: String?, streamUrl: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(totalBytes = totalBytes, acceptRanges = acceptRanges, etag = etag, lastModified = lastModified, streamUrl = streamUrl, updatedAt = updatedAt) }; sync()
        }
        override suspend fun updateMediaMetadata(id: String, targetFilePath: String, containerFormat: String, videoCodec: String?, audioCodec: String?, resolutionLabel: String?, mediaDurationMs: Long, mediaValidated: Boolean, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(targetFilePath = targetFilePath, containerFormat = containerFormat, videoCodec = videoCodec, audioCodec = audioCodec, resolutionLabel = resolutionLabel, mediaDurationMs = mediaDurationMs, mediaValidated = mediaValidated, updatedAt = updatedAt) }; sync()
        }
        override suspend fun updateProgress(id: String, downloaded: Long, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(downloadedBytes = downloaded, updatedAt = updatedAt) }; sync()
        }
        override suspend fun updateFinalMoveResult(id: String, status: DownloadStatus, finalUri: String?, finalPath: String?, downloadedBytes: Long, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = status, finalUri = finalUri, finalPath = finalPath, downloadedBytes = downloadedBytes, updatedAt = updatedAt) }; sync()
        }
        override suspend fun deleteDownload(id: String) { items.remove(id); sync() }
        override suspend fun getSegmentsForDownload(downloadId: String): List<DownloadSegmentEntity> = emptyList()
        override fun observeSegmentsForDownload(downloadId: String): Flow<List<DownloadSegmentEntity>> = MutableStateFlow(emptyList())
        override suspend fun insertSegments(segments: List<DownloadSegmentEntity>) {}
        override suspend fun updateSegmentProgress(segmentId: Long, downloaded: Long, completed: Boolean) {}
        override suspend fun deleteSegmentsForDownload(downloadId: String) {}
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `detector identifies DASH MPD and plain text error pages`() {
        val mpd = """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011"></MPD>""".toByteArray()
        val txt = "Access denied: expired media token".toByteArray()

        assertEquals(MediaContainer.DASH, MediaContainerDetector.detectFromBytes(mpd))
        assertEquals(MediaContainer.TEXT, MediaContainerDetector.detectFromBytes(txt))

        val dashValidation = MediaContainerDetector.validateCompletion(mpd.size.toLong(), -1L, MediaContainer.DASH, null, false)
        assertFalse(dashValidation.valid)
        assertTrue(dashValidation.failureReason!!.contains("DASH", ignoreCase = true))

        val textValidation = MediaContainerDetector.validateCompletion(txt.size.toLong(), -1L, MediaContainer.TEXT, null, false)
        assertFalse(textValidation.valid)
        assertTrue(textValidation.failureReason!!.contains("text", ignoreCase = true))
    }

    @Test
    fun `html extractor finds progressive mp4 before hls and ignores bare embed`() {
        val htmlWithVideo = """
            <html><body>
              <video>
                <source src="/hls/master.m3u8" type="application/x-mpegURL" />
                <source src="/cdn/movie_1080p.mp4?token=abc" type="video/mp4" />
              </video>
            </body></html>
        """.trimIndent()
        val extracted = HtmlMediaExtractor.extractDirectMediaUrl(htmlWithVideo, "https://video.example.org/watch/123")
        assertEquals("https://video.example.org/cdn/movie_1080p.mp4?token=abc", extracted)

        val bareHtml = "<html><body><p>Not found</p></body></html>"
        assertNull(HtmlMediaExtractor.extractDirectMediaUrl(bareHtml, "https://video.example.org/watch/123"))
    }

    @Test
    fun `hls downloader decrypts AES-128 segments and assembles TS cleanly`() = runBlocking {
        val keyBytes = "0123456789abcdef".toByteArray()
        val ivBytes = ByteArray(16) { 0x05 }
        val plainTs = ByteArray(188 * 4).apply {
            for (pkt in 0 until 4) {
                this[pkt * 188] = 0x47
            }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
        val encryptedSeg = cipher.doFinal(plainTs)

        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=1280x720
            720p/media.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1920x1080
            1080p/media.m3u8
        """.trimIndent()
        val media1080 = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:1
            #EXT-X-KEY:METHOD=AES-128,URI="/key.bin",IV=0x05050505050505050505050505050505
            #EXTINF:4.0,
            seg1.ts
        """.trimIndent()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/master.m3u8" -> MockResponse().setResponseCode(200).setBody(master)
                    "/1080p/media.m3u8" -> MockResponse().setResponseCode(200).setBody(media1080)
                    "/key.bin" -> MockResponse().setResponseCode(200).setBody(okio.Buffer().write(keyBytes))
                    "/1080p/seg1.ts" -> MockResponse().setResponseCode(200).setBody(okio.Buffer().write(encryptedSeg))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val dao = MemoryDao()
        val target = File(tempFolder.root, "hls_movie_1080p.mp4")
        val item = DownloadItemEntity(
            id = "hls-1",
            title = "HLS Movie",
            type = "movie",
            streamUrl = server.url("/master.m3u8").toString(),
            originalUrl = server.url("/master.m3u8").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = "${target.absolutePath}.part",
        )
        dao.insertOrUpdateDownload(item)

        val ok = HlsMediaDownloader.downloadHls(
            item = item,
            playlistUrl = item.streamUrl,
            headers = emptyMap(),
            okHttpClient = OkHttpClient(),
            downloadDao = dao,
            isPaused = AtomicBoolean(false),
            isCancelled = AtomicBoolean(false),
        )

        assertTrue(ok)
        val saved = dao.getDownloadById("hls-1")!!
        assertEquals(DownloadStatus.COMPLETED, saved.status)
        assertEquals("TS", saved.containerFormat)
        assertTrue(File(saved.targetFilePath).exists())
        assertTrue(plainTs.contentEquals(File(saved.targetFilePath).readBytes()))
    }

    @Test
    fun `hls downloader fails clearly with DRM protected on SAMPLE-AES`() = runBlocking {
        val drmPlaylist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://fairplay",KEYFORMAT="com.apple.streamingkeydelivery"
            #EXTINF:4.0,
            seg1.ts
        """.trimIndent()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(200).setBody(drmPlaylist)
            }
        }

        val dao = MemoryDao()
        val target = File(tempFolder.root, "drm.mp4")
        val item = DownloadItemEntity(
            id = "hls-drm",
            title = "DRM Video",
            type = "movie",
            streamUrl = server.url("/drm.m3u8").toString(),
            originalUrl = server.url("/drm.m3u8").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = "${target.absolutePath}.part",
        )
        dao.insertOrUpdateDownload(item)

        val ok = HlsMediaDownloader.downloadHls(
            item = item,
            playlistUrl = item.streamUrl,
            headers = emptyMap(),
            okHttpClient = OkHttpClient(),
            downloadDao = dao,
            isPaused = AtomicBoolean(false),
            isCancelled = AtomicBoolean(false),
        )

        assertFalse(ok)
        val saved = dao.getDownloadById("hls-drm")!!
        assertEquals(DownloadStatus.FAILED, saved.status)
        assertEquals("DRM protected", saved.errorMessage)
    }
}
