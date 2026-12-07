package com.sakib.mymoviehouse.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.sakib.mymoviehouse.download.db.DownloadDao
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin HLS (.m3u8) downloader with master variant selection, bounded concurrency (4 workers),
 * AES-128 segment decryption, DRM rejection ("DRM protected"), and optional lossless Android
 * MediaExtractor + MediaMuxer MP4 remux with .ts fallback.
 */
object HlsMediaDownloader {

    private data class HlsVariant(
        val url: String,
        val bandwidth: Long,
        val height: Int,
    )

    private data class HlsKeySpec(
        val method: String,
        val keyUrl: String? = null,
        val ivBytes: ByteArray? = null,
    )

    private data class HlsSegment(
        val index: Int,
        val url: String,
        val keySpec: HlsKeySpec?,
        val sequenceNumber: Long,
    )

    private data class ParsedMediaPlaylist(
        val initSegmentUrl: String?,
        val segments: List<HlsSegment>,
        val drmError: String? = null,
    )

    suspend fun downloadHls(
        item: DownloadItemEntity,
        playlistUrl: String,
        headers: Map<String, String>,
        okHttpClient: OkHttpClient,
        downloadDao: DownloadDao,
        isPaused: AtomicBoolean,
        isCancelled: AtomicBoolean,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)? = null,
        onFinalizeStage: (suspend (DownloadItemEntity, File, Long) -> Boolean)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        downloadDao.clearError(item.id)
        downloadDao.updateStatus(item.id, DownloadStatus.PROBING)

        val masterBody = fetchText(okHttpClient, playlistUrl, headers)
        if (masterBody.isNullOrBlank()) {
            val err = "Could not load HLS playlist"
            downloadDao.updateFailed(item.id, err)
            return@withContext false
        }

        val mediaUrl: String
        val mediaBody: String
        if (masterBody.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            val variants = parseMasterVariants(masterBody, playlistUrl)
            val chosen = pickVariant(variants, item.quality)
            if (chosen == null) {
                val err = "No playable variant in HLS playlist"
                downloadDao.updateFailed(item.id, err)
                return@withContext false
            }
            mediaUrl = chosen.url
            mediaBody = fetchText(okHttpClient, mediaUrl, headers).orEmpty()
        } else {
            mediaUrl = playlistUrl
            mediaBody = masterBody
        }

        if (mediaBody.isBlank() || !mediaBody.trimStart().startsWith("#EXTM3U", ignoreCase = true)) {
            val err = "Invalid HLS media playlist"
            downloadDao.updateFailed(item.id, err)
            return@withContext false
        }

        val parsed = parseMediaPlaylist(mediaBody, mediaUrl)
        if (parsed.drmError != null) {
            AppLogger.dlWarn("hls-dl DRM rejected id=${item.id} host=${DownloadEngine.maskHostName(mediaUrl)}: ${parsed.drmError}")
            downloadDao.updateMediaMetadata(
                id = item.id,
                targetFilePath = item.targetFilePath,
                containerFormat = MediaContainer.HLS.formatLabel,
                videoCodec = null,
                audioCodec = null,
                resolutionLabel = null,
                mediaDurationMs = 0L,
                mediaValidated = false,
            )
            downloadDao.updateFailed(item.id, parsed.drmError)
            return@withContext false
        }

        if (parsed.segments.isEmpty()) {
            val err = "HLS playlist contains no downloadable segments"
            downloadDao.updateFailed(item.id, err)
            return@withContext false
        }

        AppLogger.dl(
            "hls-dl start id=${item.id} segments=${parsed.segments.size} hasInit=${parsed.initSegmentUrl != null} host=${DownloadEngine.maskHostName(mediaUrl)}"
        )

        downloadDao.updateStatus(item.id, DownloadStatus.DOWNLOADING)

        val targetBase = File(item.targetFilePath)
        targetBase.parentFile?.mkdirs()
        val segTempDir = File(targetBase.parentFile, ".hls_${item.id.take(12)}").apply { mkdirs() }

        val initBytes = parsed.initSegmentUrl?.let { initUrl ->
            fetchBytes(okHttpClient, initUrl, headers)
        }

        val keyCache = mutableMapOf<String, ByteArray>()
        val totalSegments = parsed.segments.size.coerceAtLeast(1)
        val totalBytesCounter = AtomicLong(0L)
        val completedSegments = AtomicLong(0L)
        val segmentFiles = arrayOfNulls<File>(parsed.segments.size)
        val firstFailure = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val semaphore = Semaphore(4)

        try {
            coroutineScope {
                parsed.segments.map { seg ->
                    async {
                        semaphore.withPermit {
                            if (isPaused.get() || isCancelled.get() || firstFailure.get() != null) return@withPermit
                            val outSeg = File(segTempDir, "seg_%05d.bin".format(Locale.US, seg.index))
                            var segData: ByteArray? = null
                            var attempt = 0
                            while (attempt < 3 && segData == null && !isPaused.get() && !isCancelled.get()) {
                                segData = fetchBytes(okHttpClient, seg.url, headers)
                                if (segData == null) attempt++
                            }
                            if (segData == null) {
                                firstFailure.compareAndSet(null, "Failed downloading HLS segment ${seg.index + 1}/$totalSegments")
                                return@withPermit
                            }

                            val decrypted = if (seg.keySpec != null && seg.keySpec.method.equals("AES-128", true)) {
                                val kUrl = seg.keySpec.keyUrl
                                if (kUrl.isNullOrBlank()) {
                                    firstFailure.compareAndSet(null, "Missing AES-128 key URL")
                                    return@withPermit
                                }
                                val keyBytes = synchronized(keyCache) {
                                    keyCache[kUrl]
                                } ?: fetchBytes(okHttpClient, kUrl, headers)?.also { fetchedKey ->
                                    synchronized(keyCache) { keyCache[kUrl] = fetchedKey }
                                }
                                if (keyBytes == null || keyBytes.size != 16) {
                                    firstFailure.compareAndSet(null, "Failed to fetch AES-128 key")
                                    return@withPermit
                                }
                                decryptAes128(segData, keyBytes, seg.keySpec.ivBytes, seg.sequenceNumber)
                            } else {
                                segData
                            }

                            outSeg.writeBytes(decrypted)
                            segmentFiles[seg.index] = outSeg
                            val doneBytes = totalBytesCounter.addAndGet(decrypted.size.toLong())
                            val doneSegs = completedSegments.incrementAndGet()
                            val estimatedTotal = ((doneBytes / doneSegs.toDouble()) * totalSegments).toLong().coerceAtLeast(doneBytes)
                            downloadDao.updateProgress(item.id, doneBytes)
                            runCatching { onProgress?.invoke(doneBytes, estimatedTotal, 0L) }
                        }
                    }
                }.awaitAll()
            }

            if (isPaused.get()) {
                downloadDao.updateStatus(item.id, DownloadStatus.PAUSED)
                return@withContext false
            }
            if (isCancelled.get()) {
                downloadDao.updateFailed(item.id, "Cancelled by user")
                return@withContext false
            }
            firstFailure.get()?.let { err ->
                downloadDao.updateFailed(item.id, err)
                return@withContext false
            }

            val isFmp4 = initBytes != null && parsed.initSegmentUrl != null
            val assembledExt = if (isFmp4) ".mp4" else ".ts"
            val assembledFile = File(
                targetBase.parentFile,
                targetBase.nameWithoutExtension + assembledExt,
            )
            if (assembledFile.exists()) assembledFile.delete()

            FileOutputStream(assembledFile).use { out ->
                if (initBytes != null) out.write(initBytes)
                for (segFile in segmentFiles) {
                    if (segFile == null || !segFile.exists()) {
                        downloadDao.updateFailed(item.id, "Incomplete HLS segment assembly")
                        return@withContext false
                    }
                    segFile.inputStream().use { it.copyTo(out) }
                }
            }

            // Optional lossless .ts -> .mp4 remux for H.264/AAC; keep .ts safely on failure
            var finalOutputFile = assembledFile
            if (!isFmp4) {
                val mp4Candidate = File(targetBase.parentFile, targetBase.nameWithoutExtension + ".mp4")
                if (mp4Candidate.absolutePath != assembledFile.absolutePath) {
                    val remuxed = tryRemuxTsToMp4(assembledFile, mp4Candidate)
                    if (remuxed && mp4Candidate.exists() && mp4Candidate.length() > 0L) {
                        runCatching { assembledFile.delete() }
                        finalOutputFile = mp4Candidate
                    } else {
                        runCatching { mp4Candidate.delete() }
                    }
                }
            }

            val finalBytes = finalOutputFile.length()
            if (finalBytes <= 0L) {
                downloadDao.updateFailed(item.id, "Downloaded file is empty (0 bytes)")
                return@withContext false
            }

            if (onFinalizeStage != null) {
                return@withContext onFinalizeStage.invoke(item, finalOutputFile, finalBytes)
            }

            val head = ByteArray(minOf(finalBytes, 8192L).toInt())
            runCatching {
                finalOutputFile.inputStream().use { input ->
                    var r = 0
                    while (r < head.size) {
                        val n = input.read(head, r, head.size - r)
                        if (n <= 0) break
                        r += n
                    }
                }
            }
            val detected = MediaContainerDetector.detectFromBytes(head)
            downloadDao.updateMediaMetadata(
                id = item.id,
                targetFilePath = finalOutputFile.absolutePath,
                containerFormat = detected.formatLabel,
                videoCodec = null,
                audioCodec = null,
                resolutionLabel = null,
                mediaDurationMs = 0L,
                mediaValidated = detected.isPlayableMedia,
            )
            if (!detected.isPlayableMedia) {
                downloadDao.updateFailed(item.id, "HLS output is not a valid playable container (${detected.formatLabel})")
                return@withContext false
            }
            downloadDao.updateProgress(item.id, finalBytes)
            downloadDao.updateStatus(item.id, DownloadStatus.COMPLETED)
            AppLogger.dl("hls-dl COMPLETED id=${item.id} fmt=${detected.formatLabel} bytes=$finalBytes host=${DownloadEngine.maskHostName(mediaUrl)}")
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "HLS download failed"
            AppLogger.dlError("hls-dl FAILED id=${item.id} host=${DownloadEngine.maskHostName(mediaUrl)}: $msg")
            downloadDao.updateFailed(item.id, msg)
            false
        } finally {
            runCatching { segTempDir.deleteRecursively() }
        }
    }

    private fun parseMasterVariants(body: String, baseUrl: String): List<HlsVariant> {
        val lines = body.lines()
        val variants = mutableListOf<HlsVariant>()
        var lastBw = 0L
        var lastHeight = 0
        var expectUri = false
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                lastBw = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE).find(line)
                    ?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val resMatch = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE).find(line)
                lastHeight = resMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                expectUri = true
            } else if (!line.startsWith("#") && expectUri) {
                val resolved = resolveUrl(baseUrl, line)
                if (resolved != null) {
                    variants.add(HlsVariant(resolved, lastBw, lastHeight))
                }
                expectUri = false
            }
        }
        return variants
    }

    private fun pickVariant(variants: List<HlsVariant>, preferredQuality: String): HlsVariant? {
        if (variants.isEmpty()) return null
        val targetH = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE).find(preferredQuality)
            ?.groupValues?.get(1)?.toIntOrNull()
        if (targetH != null) {
            val exact = variants.filter { it.height == targetH }.maxByOrNull { it.bandwidth }
            if (exact != null) return exact
        }
        return variants.maxWithOrNull(compareBy<HlsVariant> { it.height }.thenBy { it.bandwidth })
    }

    private fun parseMediaPlaylist(body: String, baseUrl: String): ParsedMediaPlaylist {
        val lines = body.lines()
        var currentKey: HlsKeySpec? = null
        var initSegmentUrl: String? = null
        var mediaSeq = 0L
        var segIndex = 0
        val segments = mutableListOf<HlsSegment>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
                    mediaSeq = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-MAP:", ignoreCase = true) -> {
                    val uri = extractAttr(line, "URI")
                    if (!uri.isNullOrBlank()) {
                        initSegmentUrl = resolveUrl(baseUrl, uri)
                    }
                }
                line.startsWith("#EXT-X-KEY:", ignoreCase = true) -> {
                    val method = extractAttr(line, "METHOD")?.uppercase(Locale.US) ?: "NONE"
                    val keyformat = extractAttr(line, "KEYFORMAT").orEmpty().lowercase(Locale.US)
                    if (method == "NONE") {
                        currentKey = null
                    } else if (method == "AES-128" && (keyformat.isBlank() || keyformat == "identity")) {
                        val uri = extractAttr(line, "URI")?.let { resolveUrl(baseUrl, it) }
                        val ivHex = extractAttr(line, "IV")
                        currentKey = HlsKeySpec(
                            method = "AES-128",
                            keyUrl = uri,
                            ivBytes = parseIv(ivHex),
                        )
                    } else {
                        return ParsedMediaPlaylist(
                            initSegmentUrl = initSegmentUrl,
                            segments = emptyList(),
                            drmError = "DRM protected",
                        )
                    }
                }
                !line.startsWith("#") -> {
                    val resolved = resolveUrl(baseUrl, line) ?: continue
                    segments.add(
                        HlsSegment(
                            index = segIndex,
                            url = resolved,
                            keySpec = currentKey,
                            sequenceNumber = mediaSeq + segIndex,
                        )
                    )
                    segIndex++
                }
            }
        }
        return ParsedMediaPlaylist(initSegmentUrl = initSegmentUrl, segments = segments)
    }

    private fun extractAttr(line: String, attrName: String): String? {
        val quoted = Regex("""$attrName="([^"]*)"""", RegexOption.IGNORE_CASE).find(line)
        if (quoted != null) return quoted.groupValues[1]
        val unquoted = Regex("""$attrName=([^,\s]+)""", RegexOption.IGNORE_CASE).find(line)
        return unquoted?.groupValues?.get(1)
    }

    private fun parseIv(ivRaw: String?): ByteArray? {
        if (ivRaw.isNullOrBlank()) return null
        val hex = ivRaw.removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32)
        return runCatching {
            ByteArray(16) { idx ->
                hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    private fun decryptAes128(
        cipherText: ByteArray,
        key: ByteArray,
        explicitIv: ByteArray?,
        seqNum: Long,
    ): ByteArray {
        val iv = explicitIv ?: ByteArray(16).apply {
            var v = seqNum
            for (i in 15 downTo 8) {
                this[i] = (v and 0xFFL).toByte()
                v = v ushr 8
            }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(cipherText)
    }

    private fun tryRemuxTsToMp4(tsFile: File, mp4Out: File): Boolean {
        return runCatching {
            val extractor = MediaExtractor()
            extractor.setDataSource(tsFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) {
                extractor.release()
                return false
            }

            // Ensure tracks are MP4-compatible (AVC/HEVC + AAC)
            val muxer = MediaMuxer(mp4Out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackMap = mutableMapOf<Int, Int>()
            for (i in 0 until trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty().lowercase(Locale.US)
                if (mime == "video/avc" || mime == "video/hevc" || mime == "audio/mp4a-latm") {
                    extractor.selectTrack(i)
                    trackMap[i] = muxer.addTrack(fmt)
                }
            }
            if (trackMap.isEmpty()) {
                extractor.release()
                muxer.release()
                return false
            }

            muxer.start()
            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val trackIdx = extractor.sampleTrackIndex
                if (trackIdx < 0) break
                val muxerTrack = trackMap[trackIdx]
                if (muxerTrack == null) {
                    extractor.advance()
                    continue
                }
                buf.clear()
                val sampleSize = extractor.readSampleData(buf, 0)
                if (sampleSize < 0) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                @Suppress("DEPRECATION")
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(muxerTrack, buf, info)
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            extractor.release()
            true
        }.getOrDefault(false)
    }

    private fun fetchText(client: OkHttpClient, url: String, headers: Map<String, String>): String? {
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private fun fetchBytes(client: OkHttpClient, url: String, headers: Map<String, String>): ByteArray? {
        val req = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.use { body ->
                    val out = ByteArrayOutputStream()
                    body.byteStream().copyTo(out)
                    out.toByteArray()
                }
            }
        }.getOrNull()
    }

    private fun resolveUrl(baseUrl: String, target: String): String? {
        val clean = target.trim()
        if (clean.isBlank()) return null
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
        return runCatching { URI(baseUrl).resolve(clean).toString() }.getOrNull()
    }
}
