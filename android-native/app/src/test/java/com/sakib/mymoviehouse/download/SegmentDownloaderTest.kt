package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadSegmentEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class SegmentDownloaderTest {

    private lateinit var server: MockWebServer
    private lateinit var tempDir: File

    // In-memory fake DownloadDao for pure JVM execution without SQLite/Android dependencies
    private val fakeDao = object : DownloadDao {
        val items = mutableMapOf<String, DownloadItemEntity>()
        val segments = mutableListOf<DownloadSegmentEntity>()

        override fun getAllDownloads(): Flow<List<DownloadItemEntity>> = flowOf(items.values.toList())
        override fun getActiveDownloads(): Flow<List<DownloadItemEntity>> = flowOf(items.values.toList())
        override fun getCompletedDownloads(): Flow<List<DownloadItemEntity>> = flowOf(items.values.toList())

        override suspend fun getDownloadById(id: String): DownloadItemEntity? = items[id]
        override suspend fun getNextQueuedDownload(): DownloadItemEntity? = items.values.firstOrNull { it.status == DownloadStatus.QUEUED }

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
        }

        override suspend fun insertDownloads(items: List<DownloadItemEntity>) {
            items.forEach { this.items[it.id] = it }
        }

        override suspend fun updateDownload(item: DownloadItemEntity) {
            items[item.id] = item
        }

        override suspend fun updateStatus(id: String, status: DownloadStatus, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(status = status, updatedAt = updatedAt) }
        }

        override suspend fun updateFailed(id: String, errorMessage: String, updatedAt: Long) {
            items[id]?.let {
                items[id] = it.copy(status = DownloadStatus.FAILED, errorMessage = errorMessage, updatedAt = updatedAt)
            }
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
        }

        override suspend fun clearError(id: String, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(errorMessage = null, updatedAt = updatedAt) }
        }

        override suspend fun requeueInterruptedDownloads(updatedAt: Long) {
            items.forEach { (id, item) ->
                if (item.status == DownloadStatus.PROBING || item.status == DownloadStatus.DOWNLOADING) {
                    items[id] = item.copy(status = DownloadStatus.QUEUED, updatedAt = updatedAt)
                }
            }
        }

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
        }

        override suspend fun updateProgress(id: String, downloaded: Long, updatedAt: Long) {
            items[id]?.let { items[id] = it.copy(downloadedBytes = downloaded, updatedAt = updatedAt) }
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
        }

        override suspend fun deleteDownload(id: String) {
            items.remove(id)
            segments.removeAll { it.downloadId == id }
        }

        override suspend fun getSegmentsForDownload(downloadId: String): List<DownloadSegmentEntity> {
            return segments.filter { it.downloadId == downloadId }
        }

        override fun observeSegmentsForDownload(downloadId: String): Flow<List<DownloadSegmentEntity>> =
            flowOf(segments.filter { it.downloadId == downloadId })

        override suspend fun insertSegments(segments: List<DownloadSegmentEntity>) {
            this.segments.addAll(segments)
        }

        override suspend fun updateSegmentProgress(segmentId: Long, downloaded: Long, completed: Boolean) {
            val idx = segments.indexOfFirst { it.segmentId == segmentId }
            if (idx >= 0) {
                segments[idx] = segments[idx].copy(currentDownloadedBytes = downloaded, isCompleted = completed)
            }
        }

        override suspend fun deleteSegmentsForDownload(downloadId: String) {
            segments.removeAll { it.downloadId == downloadId }
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tempDir = File(System.getProperty("java.io.tmpdir"), "mmh_test_${System.currentTimeMillis()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
    }

    private val mp4Header = byteArrayOf(
        0x00, 0x00, 0x00, 0x18,
        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
        'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
    )

    private fun mp4Bytes(label: String): ByteArray =
        mp4Header + label.toByteArray(Charsets.UTF_8)

    private fun mp4ByteArray(size: Int, pattern: (Int) -> Byte): ByteArray {
        val bytes = ByteArray(size, pattern)
        mp4Header.copyInto(bytes, endIndex = minOf(mp4Header.size, size))
        return bytes
    }

    @Test
    fun testRangeSupportedSegmentedDownload() = runBlocking {
        val payloadBytes = mp4Bytes("Hello World Range Supported Segment Data!")
        val len = payloadBytes.size.toLong()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Length", len)
                }
                val range = request.getHeader("Range")
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt()
                    val end = parts.getOrNull(1)?.toIntOrNull() ?: (payloadBytes.size - 1)
                    val chunk = payloadBytes.sliceArray(start..end)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-$end/$len")
                        .setBody(okio.Buffer().write(chunk))
                }
                return MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "video.mp4")
        val part = File(tempDir, "video.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-1",
            title = "Test Video",
            type = "movie",
            streamUrl = server.url("/video.mp4").toString(),
            originalUrl = server.url("/video.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 2)

        assertTrue(success)
        assertTrue(target.exists())
        assertEquals(len, target.length())
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testNoRangeFallbackSingleConnection() = runBlocking {
        val payloadBytes = mp4Bytes("Direct single connection payload without Range header support")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    // No Accept-Ranges header
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", payloadBytes.size.toLong())
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "single_video.mp4")
        val part = File(tempDir, "single_video.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-2",
            title = "Single Connection Video",
            type = "movie",
            streamUrl = server.url("/single.mp4").toString(),
            originalUrl = server.url("/single.mp4").toString(),
            quality = "720p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = payloadBytes.size.toLong(),
            acceptRanges = false,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 1)

        assertTrue(success)
        assertTrue(target.exists())
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun test429SlowdownAndRetry() = runBlocking {
        val payloadBytes = mp4Bytes("Data after 429 ratelimit recovery")
        val len = payloadBytes.size.toLong()
        val attempts = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse().setResponseCode(200).setHeader("Accept-Ranges", "bytes").setHeader("Content-Length", len)
                }
                if (attempts.incrementAndGet() == 1) {
                    return MockResponse().setResponseCode(429).setHeader("Retry-After", "1")
                }
                return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${len - 1}/$len").setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "rate_limit_video.mp4")
        val part = File(tempDir, "rate_limit_video.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-3",
            title = "Rate Limit Video",
            type = "movie",
            streamUrl = server.url("/ratelimit.mp4").toString(),
            originalUrl = server.url("/ratelimit.mp4").toString(),
            quality = "1080p",
            language = "hi",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 1)

        assertTrue(success)
        assertTrue(target.exists())
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
        assertTrue(attempts.get() >= 2)
    }

    @Test
    fun testResumeAfterInterruption() = runBlocking {
        val prefix = mp4Bytes("Resume ")
        val rest = "chunk test data".toByteArray(Charsets.UTF_8)
        val payloadBytes = prefix + rest
        val len = payloadBytes.size.toLong()
        val resumeOffset = prefix.size.toLong()
        val part = File(tempDir, "resume.mp4.part")
        val target = File(tempDir, "resume.mp4")

        // Pre-create part file with initial header + prefix already downloaded
        part.writeBytes(prefix)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse().setResponseCode(200).setHeader("Accept-Ranges", "bytes").setHeader("Content-Length", len)
                }
                val range = request.getHeader("Range")
                // Verify Range requested from resumeOffset
                if (range != null && range.contains("bytes=$resumeOffset-")) {
                    return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $resumeOffset-${len - 1}/$len").setBody(okio.Buffer().write(rest))
                }
                return MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val item = DownloadItemEntity(
            id = "test-item-4",
            title = "Resume Video",
            type = "movie",
            streamUrl = server.url("/resume.mp4").toString(),
            originalUrl = server.url("/resume.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
            downloadedBytes = resumeOffset,
        )
        fakeDao.insertOrUpdateDownload(item)
        fakeDao.insertSegments(listOf(
            DownloadSegmentEntity(
                segmentId = 1L,
                downloadId = item.id,
                segmentIndex = 0,
                startByte = 0L,
                endByte = len - 1L,
                currentDownloadedBytes = resumeOffset,
                isCompleted = false,
            )
        ))

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 1)

        assertTrue(success)
        assertTrue(target.exists())
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testWrongContentRangeResponse() = runBlocking {
        val payloadBytes = mp4Bytes("Recovered after bad content range")
        val len = payloadBytes.size.toLong()
        val attempts = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse().setResponseCode(200).setHeader("Accept-Ranges", "bytes").setHeader("Content-Length", len)
                }
                if (attempts.incrementAndGet() == 1) {
                    // Send error code on first attempt
                    return MockResponse().setResponseCode(500)
                }
                return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${len - 1}/$len").setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "wrong_range.mp4")
        val part = File(tempDir, "wrong_range.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-5",
            title = "Wrong Range Video",
            type = "movie",
            streamUrl = server.url("/wrong_range.mp4").toString(),
            originalUrl = server.url("/wrong_range.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 1)

        assertTrue(success)
        assertTrue(target.exists())
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testHead405FallsBackToGetRangeAndPreservesHeaders() = runBlocking {
        val payloadBytes = mp4ByteArray(1024 * 12) { (it % 127).toByte() }
        val len = payloadBytes.size.toLong()
        var sawCustomToken = true

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("X-Emby-Token") != "secret-token-value") {
                    sawCustomToken = false
                    return MockResponse().setResponseCode(403)
                }
                if (request.method == "HEAD") {
                    return MockResponse().setResponseCode(405)
                }
                val range = request.getHeader("Range")
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt()
                    val end = (parts.getOrNull(1)?.toIntOrNull() ?: (payloadBytes.size - 1))
                        .coerceAtMost(payloadBytes.size - 1)
                    val chunk = payloadBytes.sliceArray(start..end)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Type", "video/mp4")
                        .setHeader("Content-Range", "bytes $start-$end/$len")
                        .setBody(okio.Buffer().write(chunk))
                }
                return MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "fallback_range.mp4")
        val part = File(tempDir, "fallback_range.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-head405",
            title = "Fallback Range Video",
            type = "movie",
            streamUrl = server.url("/fallback.mp4").toString(),
            originalUrl = server.url("/fallback.mp4").toString(),
            quality = "1080p",
            language = "en",
            headersJson = """{"X-Emby-Token":"secret-token-value"}""",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = -1L,
        )
        fakeDao.insertOrUpdateDownload(item)

        val progressUpdates = mutableListOf<Long>()
        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(
            item = item,
            maxConnections = 2,
            onProgress = { downloaded, _, _ -> progressUpdates.add(downloaded) },
        )

        assertTrue(sawCustomToken)
        assertTrue(success)
        assertEquals(len, fakeDao.items[item.id]?.totalBytes)
        assertEquals(DownloadStatus.COMPLETED, fakeDao.items[item.id]?.status)
        assertTrue(progressUpdates.isNotEmpty())
        assertEquals(len, target.length())
    }

    @Test
    fun testHtmlResponseFailsWithReadableErrorReason() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><body>Embed landing page</body></html>")
            }
        }

        val target = File(tempDir, "bad_html.mp4")
        val part = File(tempDir, "bad_html.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-html",
            title = "HTML Error Video",
            type = "movie",
            streamUrl = server.url("/embed").toString(),
            originalUrl = server.url("/embed").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 2)

        assertFalse(success)
        val stored = fakeDao.items[item.id]
        assertEquals(DownloadStatus.FAILED, stored?.status)
        assertEquals("HTML", stored?.containerFormat)
        assertEquals("Page, not a video file", stored?.errorMessage)
    }

    @Test
    fun testEtagMismatchOnResumeResetsPartialDownload() = runBlocking {
        val newBytes = mp4Bytes("Fresh remote payload v2 after ETag rotation")
        val part = File(tempDir, "etag_changed.mp4.part")
        val target = File(tempDir, "etag_changed.mp4")

        // Pre-existing stale bytes from old ETag "v1"
        part.writeBytes("STALE_V1".toByteArray(Charsets.UTF_8))

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("ETag", "\"v2\"")
                        .setHeader("Content-Length", newBytes.size.toLong())
                }
                val range = request.getHeader("Range")
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt()
                    val end = (parts.getOrNull(1)?.toIntOrNull() ?: (newBytes.size - 1))
                        .coerceAtMost(newBytes.size - 1)
                    val chunk = newBytes.sliceArray(start..end)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("ETag", "\"v2\"")
                        .setHeader("Content-Range", "bytes $start-$end/${newBytes.size}")
                        .setBody(okio.Buffer().write(chunk))
                }
                return MockResponse().setResponseCode(200).setBody(okio.Buffer().write(newBytes))
            }
        }

        val item = DownloadItemEntity(
            id = "test-item-etag-reset",
            title = "ETag Rotation Video",
            type = "movie",
            streamUrl = server.url("/etag.mp4").toString(),
            originalUrl = server.url("/etag.mp4").toString(),
            quality = "1080p",
            language = "en",
            etag = "\"v1\"",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = newBytes.size.toLong(),
            downloadedBytes = 8L,
        )
        fakeDao.insertOrUpdateDownload(item)
        fakeDao.insertSegments(
            listOf(
                DownloadSegmentEntity(
                    segmentId = 99L,
                    downloadId = item.id,
                    segmentIndex = 0,
                    startByte = 0L,
                    endByte = newBytes.size - 1L,
                    currentDownloadedBytes = 8L,
                    isCompleted = false,
                )
            )
        )

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 2)

        assertTrue(success)
        assertTrue(target.exists())
        assertTrue(newBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testLegacySingleConnectionEngineOverridesRange() = runBlocking {
        val payloadBytes = mp4Bytes("Legacy single GET payload even though server advertises Accept-Ranges")
        val len = payloadBytes.size.toLong()
        var sawRangeGet = false

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Length", len)
                }
                if (request.getHeader("Range") != null) {
                    sawRangeGet = true
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Length", len)
                    .setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "legacy_single.mp4")
        val part = File(tempDir, "legacy_single.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-legacy-single",
            title = "Legacy Engine Video",
            type = "movie",
            streamUrl = server.url("/legacy.mp4").toString(),
            originalUrl = server.url("/legacy.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(
            item = item,
            maxConnections = 8,
            useLegacySingleEngine = true,
        )

        assertTrue(success)
        assertFalse("Legacy single-connection mode must issue plain GET without Range header", sawRangeGet)
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testProgressCallbackExceptionDoesNotFailDownload() = runBlocking {
        val payloadBytes = mp4ByteArray(1024 * 8) { (it % 127).toByte() }
        val len = payloadBytes.size.toLong()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Length", len)
                }
                val range = request.getHeader("Range")
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt()
                    val end = (parts.getOrNull(1)?.toIntOrNull() ?: (payloadBytes.size - 1))
                        .coerceAtMost(payloadBytes.size - 1)
                    val chunk = payloadBytes.sliceArray(start..end)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-$end/$len")
                        .setBody(okio.Buffer().write(chunk))
                }
                return MockResponse().setResponseCode(200).setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "callback_safe.mp4")
        val part = File(tempDir, "callback_safe.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-callback-safe",
            title = "Callback Safe Video",
            type = "movie",
            streamUrl = server.url("/callback_safe.mp4").toString(),
            originalUrl = server.url("/callback_safe.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(
            item = item,
            maxConnections = 4,
            onProgress = { _, _, _ -> throw IllegalStateException("Simulated notification format error") },
        )

        assertTrue(success)
        assertTrue(target.exists())
        assertEquals(len, target.length())
    }

    @Test
    fun testMultiConnectionFallsBackToSingleConnectionWhenRangeIgnored() = runBlocking {
        val payloadBytes = mp4ByteArray(1024 * 32) { ((it * 7) % 127).toByte() }
        val len = payloadBytes.size.toLong()
        val getCount = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Length", len)
                }
                val n = getCount.incrementAndGet()
                val range = request.getHeader("Range")
                // Initial multi-connection workers request Range; simulate server ignoring Range with 200 OK
                if (range != null && n <= 4) {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", len)
                        .setBody(okio.Buffer().write(payloadBytes))
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Length", len)
                    .setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "range_ignored_fallback.mp4")
        val part = File(tempDir, "range_ignored_fallback.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-range-ignored",
            title = "Range Ignored Fallback",
            type = "movie",
            streamUrl = server.url("/range_ignored.mp4").toString(),
            originalUrl = server.url("/range_ignored.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 4)

        assertTrue("Multi-connection must fall back cleanly to single-connection when Range is ignored", success)
        assertTrue(target.exists())
        assertEquals(len, target.length())
        assertEquals(DownloadStatus.COMPLETED, fakeDao.items[item.id]?.status)
    }

    @Test
    fun testProbe403Or416StillSucceedsViaSingleConnectionRetry() = runBlocking {
        val payloadBytes = mp4Bytes("Direct GET payload when HEAD=405 and Range 0-0=403")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse().setResponseCode(405)
                }
                if (request.getHeader("Range") == "bytes=0-0") {
                    return MockResponse().setResponseCode(403)
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "video/mp4")
                    .setHeader("Content-Length", payloadBytes.size.toLong())
                    .setBody(okio.Buffer().write(payloadBytes))
            }
        }

        val target = File(tempDir, "probe_strict_cdn.mp4")
        val part = File(tempDir, "probe_strict_cdn.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-probe-strict",
            title = "Strict CDN Video",
            type = "movie",
            streamUrl = server.url("/strict.mp4").toString(),
            originalUrl = server.url("/strict.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 8)

        assertTrue("Should fall through inconclusive 403/405 probe and succeed via direct GET", success)
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testSingleConnectionTruncatedStreamRetriesAndResumes() = runBlocking {
        val fullBytes = mp4Bytes("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ")
        val len = fullBytes.size.toLong()
        val getAttempts = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", len)
                }
                val range = request.getHeader("Range")
                if (range == "bytes=0-0") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setBody(okio.Buffer().write(fullBytes))
                        .setHeader("Content-Length", len)
                }
                val attempt = getAttempts.incrementAndGet()
                if (range == null && attempt == 1) {
                    // Simulate server advertising full Content-Length=48 but dropping connection after 10 bytes.
                    // Note: setHeader("Content-Length", ...) MUST come after setBody(...) because setBody overwrites Content-Length.
                    return MockResponse()
                        .setResponseCode(200)
                        .setBody(okio.Buffer().write(fullBytes, 0, 10))
                        .setHeader("Content-Length", len)
                        .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                }
                if (range != null && range.startsWith("bytes=10-")) {
                    val rest = fullBytes.sliceArray(10 until fullBytes.size)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes 10-${len - 1}/$len")
                        .setBody(okio.Buffer().write(rest))
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setBody(okio.Buffer().write(fullBytes))
            }
        }

        val target = File(tempDir, "single_resume.mp4")
        val part = File(tempDir, "single_resume.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-single-resume",
            title = "Single Resume Video",
            type = "movie",
            streamUrl = server.url("/single_resume.mp4").toString(),
            originalUrl = server.url("/single_resume.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 1)

        assertTrue("Single-connection truncated stream should resume via Range and complete", success)
        assertTrue(fullBytes.contentEquals(target.readBytes()))
        assertTrue(getAttempts.get() >= 2)
    }

    @Test
    fun test428ExpiredTokenReResolvesAndPreservesRefererUserAgent() = runBlocking {
        val payloadBytes = mp4Bytes("Fresh stream payload after HTTP 428 re-resolution")
        val len = payloadBytes.size.toLong()
        val reResolveCalls = AtomicInteger(0)
        var sawRefererOnFresh = false
        var sawUserAgentOnFresh = false

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/expired.mp4") {
                    return MockResponse().setResponseCode(428)
                }
                if (request.path == "/fresh.mp4") {
                    sawRefererOnFresh = !request.getHeader("Referer").isNullOrBlank()
                    sawUserAgentOnFresh = !request.getHeader("User-Agent").isNullOrBlank()
                    if (request.method == "HEAD") {
                        return MockResponse()
                            .setResponseCode(200)
                            .setHeader("Accept-Ranges", "bytes")
                            .setHeader("Content-Length", len)
                    }
                    val range = request.getHeader("Range")
                    if (range != null && range.startsWith("bytes=")) {
                        val parts = range.removePrefix("bytes=").split("-")
                        val start = parts[0].toInt()
                        val end = (parts.getOrNull(1)?.toIntOrNull() ?: (payloadBytes.size - 1))
                            .coerceAtMost(payloadBytes.size - 1)
                        val chunk = payloadBytes.sliceArray(start..end)
                        return MockResponse()
                            .setResponseCode(206)
                            .setHeader("Content-Range", "bytes $start-$end/$len")
                            .setBody(okio.Buffer().write(chunk))
                    }
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", len)
                        .setBody(okio.Buffer().write(payloadBytes))
                }
                return MockResponse().setResponseCode(404)
            }
        }

        val target = File(tempDir, "re_resolve_428.mp4")
        val part = File(tempDir, "re_resolve_428.mp4.part")
        val expiredUrl = server.url("/expired.mp4").toString()
        val freshUrl = server.url("/fresh.mp4").toString()
        val item = DownloadItemEntity(
            id = "test-item-428",
            title = "PenguPlay Token Refresh",
            type = "movie",
            streamUrl = expiredUrl,
            originalUrl = expiredUrl,
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(
            item = item,
            maxConnections = 1,
            onReResolveUrl = { id ->
                reResolveCalls.incrementAndGet()
                fakeDao.items[id]?.let { existing ->
                    fakeDao.items[id] = existing.copy(
                        streamUrl = freshUrl,
                        headersJson = """{"Referer":"${server.url("/page")}","User-Agent":"TestAgent/1.0"}""",
                    )
                }
                freshUrl
            },
        )

        assertTrue("HTTP 428 should automatically trigger re-resolve and complete", success)
        assertTrue(reResolveCalls.get() >= 1)
        assertTrue("Fresh request must include Referer header", sawRefererOnFresh)
        assertTrue("Fresh request must include User-Agent header", sawUserAgentOnFresh)
        assertTrue(payloadBytes.contentEquals(target.readBytes()))
    }

    @Test
    fun testTrailing279BytesMissingRecoversCleanly() = runBlocking {
        val fullBytes = mp4ByteArray(8192 + 279) { ((it * 13) % 127).toByte() }
        val len = fullBytes.size.toLong()
        val cutoff = fullBytes.size - 279
        val getAttempts = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "HEAD") {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Length", len)
                }
                val attempt = getAttempts.incrementAndGet()
                val range = request.getHeader("Range")
                if (attempt == 1 && range != null && range.startsWith("bytes=0-")) {
                    // Truncate 279 bytes before the end to simulate 99.99% incomplete drop
                    val partial = fullBytes.sliceArray(0 until cutoff)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes 0-${len - 1}/$len")
                        .setBody(okio.Buffer().write(partial))
                        .setHeader("Content-Length", len)
                        .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                }
                if (range != null && range.startsWith("bytes=")) {
                    val parts = range.removePrefix("bytes=").split("-")
                    val start = parts[0].toInt()
                    val end = (parts.getOrNull(1)?.toIntOrNull() ?: (fullBytes.size - 1))
                        .coerceAtMost(fullBytes.size - 1)
                    val chunk = fullBytes.sliceArray(start..end)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-$end/$len")
                        .setBody(okio.Buffer().write(chunk))
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Length", len)
                    .setBody(okio.Buffer().write(fullBytes))
            }
        }

        val target = File(tempDir, "trailing_279.mp4")
        val part = File(tempDir, "trailing_279.mp4.part")
        val item = DownloadItemEntity(
            id = "test-item-279-bytes",
            title = "Trailing Bytes Video",
            type = "movie",
            streamUrl = server.url("/trailing279.mp4").toString(),
            originalUrl = server.url("/trailing279.mp4").toString(),
            quality = "1080p",
            language = "en",
            targetFilePath = target.absolutePath,
            partFilePath = part.absolutePath,
            totalBytes = len,
        )
        fakeDao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(fakeDao)
        val success = downloader.download(item, maxConnections = 1)

        assertTrue("Download missing trailing 279 bytes must recover and finish", success)
        assertEquals(len, target.length())
        assertTrue(fullBytes.contentEquals(target.readBytes()))
        assertTrue(getAttempts.get() >= 2)
    }

    @Test
    fun testHeadHtmlStopsEarlyWithoutGetRange() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><body>Not a video</body></html>")
            }
        }

        val probe = DownloadEngine.probeUrl(server.url("/page.html").toString())

        assertEquals("Page, not a video file", probe.errorReason)
        assertEquals(1, server.requestCount)
    }
}

