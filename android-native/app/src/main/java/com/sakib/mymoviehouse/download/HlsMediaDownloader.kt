package com.sakib.mymoviehouse.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.sakib.mymoviehouse.util.AppLogger
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.util.Locale

data class HlsDownloadResult(
    val success: Boolean,
    val outputFile: File? = null,
    val detectedContainer: MediaContainer = MediaContainer.HLS,
    val errorMessage: String? = null,
    val downloadedBytes: Long = 0L,
)

object HlsMediaDownloader {

    private val MEDIA_URL_IN_SCRIPT_REGEX = Regex(
        """(https?:\\?/\\?/[^"'`\s<>\\)]+?\.(?:mp4|m3u8|mkv|webm|mov)(?:\?[^"'`\s<>\\)]*)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val QUOTED_REL_MEDIA_REGEX = Regex(
        """["']([^"'`\s<>]+?\.(?:mp4|m3u8|mkv|webm|mov)(?:\?[^"'`\s<>]*)?)["']""",
        RegexOption.IGNORE_CASE,
    )

    fun isHlsUrlOrMime(url: String, contentType: String?): Boolean {
        val cleanUrl = url.substringBefore("?").substringBefore("#").lowercase(Locale.US)
        val mime = contentType?.lowercase(Locale.US).orEmpty()
        return cleanUrl.endsWith(".m3u8") ||
            mime.contains("mpegurl") ||
            mime.contains("x-mpegurl")
    }

    fun isHtmlUrlOrMime(contentType: String?): Boolean {
        val mime = contentType?.lowercase(Locale.US).orEmpty()
        return mime.contains("text/html") || mime.contains("application/xhtml")
    }

    /**
     * Extracts a direct video/playlist media URL from an HTML wrapper page.
     * Prioritizes direct MP4/MKV/WEBM/MOV before HLS .m3u8.
     */
    fun extractMediaUrlFromHtml(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null
        val candidates = linkedSetOf<String>()

        runCatching {
            val doc = Jsoup.parse(html, baseUrl)
            doc.select("meta[property=og:video:secure_url], meta[property=og:video:url], meta[property=og:video], meta[name=twitter:player:stream]")
                .forEach { el ->
                    el.attr("abs:content").ifBlank { el.attr("content") }
                        .takeIf { it.isNotBlank() }?.let { candidates.add(it) }
                }
            doc.select("video[src], video source[src], source[src], video[data-src], source[data-src]")
                .forEach { el ->
                    val raw = el.attr("abs:src").ifBlank { el.attr("src") }
                        .ifBlank { el.attr("abs:data-src").ifBlank { el.attr("data-src") } }
                    if (raw.isNotBlank()) candidates.add(raw)
                }
            doc.select("a[href]")
                .forEach { el ->
                    val href = el.attr("abs:href").ifBlank { el.attr("href") }
                    val low = href.substringBefore("?").lowercase(Locale.US)
                    if (low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".mov") || low.endsWith(".m3u8")) {
                        candidates.add(href)
                    }
                }
        }

        val unescapedHtml = html.replace("\\/", "/")
        MEDIA_URL_IN_SCRIPT_REGEX.findAll(unescapedHtml).forEach { match ->
            candidates.add(match.groupValues[1])
        }
        QUOTED_REL_MEDIA_REGEX.findAll(unescapedHtml).forEach { match ->
            candidates.add(match.groupValues[1])
        }

        val resolvedValid = candidates.mapNotNull { raw ->
            resolveAbsoluteHttpUrl(baseUrl, raw)
        }.filter { url ->
            !url.equals(baseUrl, ignoreCase = true) &&
                !url.contains("doubleclick", ignoreCase = true) &&
                !url.contains("googlesyndication", ignoreCase = true)
        }.distinct()

        if (resolvedValid.isEmpty()) return null
        return resolvedValid.firstOrNull {
            val p = it.substringBefore("?").lowercase(Locale.US)
            p.endsWith(".mp4") || p.endsWith(".mkv") || p.endsWith(".webm") || p.endsWith(".mov")
        } ?: resolvedValid.firstOrNull {
            it.substringBefore("?").lowercase(Locale.US).endsWith(".m3u8")
        } ?: resolvedValid.first()
    }

    fun fetchHtmlAndExtractMediaUrl(
        client: OkHttpClient,
        pageUrl: String,
        headers: Map<String, String>,
    ): String? {
        val html = fetchTextBounded(client, pageUrl, headers, maxBytes = 768 * 1024) ?: return null
        return extractMediaUrlFromHtml(html, pageUrl)
    }

    fun downloadHlsToMp4(
        client: OkHttpClient,
        playlistUrl: String,
        headers: Map<String, String>,
        targetFile: File,
        isPaused: () -> Boolean,
        isCancelled: () -> Boolean,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)? = null,
    ): HlsDownloadResult {
        val masterText = fetchTextBounded(client, playlistUrl, headers, maxBytes = 2 * 1024 * 1024)
            ?: return HlsDownloadResult(
                success = false,
                detectedContainer = MediaContainer.HLS,
                errorMessage = "Could not load HLS playlist",
            )

        if (containsDrmEncryption(masterText)) {
            return HlsDownloadResult(
                success = false,
                detectedContainer = MediaContainer.HLS,
                errorMessage = "DRM protected",
            )
        }

        var mediaPlaylistUrl = playlistUrl
        var mediaPlaylistText = masterText

        if (masterText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            val bestVariant = pickHighestBandwidthVariantUrl(masterText, playlistUrl)
                ?: return HlsDownloadResult(
                    success = false,
                    detectedContainer = MediaContainer.HLS,
                    errorMessage = "No playable video variant in HLS playlist",
                )
            mediaPlaylistUrl = bestVariant
            mediaPlaylistText = fetchTextBounded(client, bestVariant, headers, maxBytes = 2 * 1024 * 1024)
                ?: return HlsDownloadResult(
                    success = false,
                    detectedContainer = MediaContainer.HLS,
                    errorMessage = "Could not load HLS variant playlist",
                )
            if (containsDrmEncryption(mediaPlaylistText)) {
                return HlsDownloadResult(
                    success = false,
                    detectedContainer = MediaContainer.HLS,
                    errorMessage = "DRM protected",
                )
            }
        }

        val segments = parseMediaSegments(mediaPlaylistText, mediaPlaylistUrl)
        if (segments.isEmpty()) {
            return HlsDownloadResult(
                success = false,
                detectedContainer = MediaContainer.HLS,
                errorMessage = "HLS playlist contains no downloadable segments",
            )
        }

        targetFile.parentFile?.mkdirs()
        val tsConcatFile = File(targetFile.parentFile, "${targetFile.nameWithoutExtension}_${System.nanoTime()}.hls.ts")
        var totalDownloaded = 0L
        var lastTickMs = System.currentTimeMillis()
        var bytesSinceTick = 0L

        try {
            BufferedOutputStream(FileOutputStream(tsConcatFile), 256 * 1024).use { out ->
                val buf = ByteArray(64 * 1024)
                for ((idx, segUrl) in segments.withIndex()) {
                    if (isPaused()) {
                        return HlsDownloadResult(
                            success = false,
                            detectedContainer = MediaContainer.TS,
                            errorMessage = "Paused",
                            downloadedBytes = totalDownloaded,
                        )
                    }
                    if (isCancelled()) {
                        return HlsDownloadResult(
                            success = false,
                            detectedContainer = MediaContainer.TS,
                            errorMessage = "Cancelled by user",
                            downloadedBytes = totalDownloaded,
                        )
                    }

                    val reqBuilder = Request.Builder().url(segUrl)
                    applyHeaders(reqBuilder, headers)
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("HLS segment #${idx + 1} failed (HTTP ${resp.code})")
                        }
                        val bodyStream = resp.body?.byteStream()
                            ?: throw IllegalStateException("Empty HLS segment #${idx + 1}")
                        bodyStream.use { input ->
                            while (true) {
                                if (isPaused() || isCancelled()) break
                                val r = input.read(buf)
                                if (r < 0) break
                                out.write(buf, 0, r)
                                totalDownloaded += r
                                bytesSinceTick += r
                                val now = System.currentTimeMillis()
                                if (now - lastTickMs >= 500L) {
                                    val deltaMs = (now - lastTickMs).coerceAtLeast(1L)
                                    val speedBps = (bytesSinceTick * 1000L) / deltaMs
                                    lastTickMs = now
                                    bytesSinceTick = 0L
                                    val estimatedTotal = if (idx > 0) {
                                        (totalDownloaded * segments.size) / (idx + 1)
                                    } else -1L
                                    onProgress?.invoke(totalDownloaded, estimatedTotal, speedBps)
                                }
                            }
                        }
                    }
                }
                out.flush()
            }
        } catch (e: Exception) {
            return HlsDownloadResult(
                success = false,
                detectedContainer = MediaContainer.HLS,
                errorMessage = e.localizedMessage ?: "HLS segment download failed",
                downloadedBytes = totalDownloaded,
            )
        }

        if (isPaused()) {
            return HlsDownloadResult(false, detectedContainer = MediaContainer.TS, errorMessage = "Paused", downloadedBytes = totalDownloaded)
        }
        if (isCancelled()) {
            return HlsDownloadResult(false, detectedContainer = MediaContainer.TS, errorMessage = "Cancelled by user", downloadedBytes = totalDownloaded)
        }
        if (!tsConcatFile.exists() || tsConcatFile.length() <= 0L) {
            return HlsDownloadResult(false, detectedContainer = MediaContainer.HLS, errorMessage = "Downloaded HLS segments are empty")
        }

        val mp4OutName = MediaContainerDetector.normalizeFileNameExtension(targetFile.name, MediaContainer.MP4)
        val mp4OutFile = File(targetFile.parentFile, mp4OutName)
        val remuxOk = runCatching { remuxTsH264AacToMp4(tsConcatFile, mp4OutFile) }.getOrDefault(false)
        if (remuxOk && mp4OutFile.exists() && mp4OutFile.length() > 0L) {
            runCatching { tsConcatFile.delete() }
            val outBytes = mp4OutFile.length()
            AppLogger.dl("HLS remux success: ${segments.size} segments -> ${mp4OutFile.name} ($outBytes bytes)")
            return HlsDownloadResult(
                success = true,
                outputFile = mp4OutFile,
                detectedContainer = MediaContainer.MP4,
                downloadedBytes = outBytes,
            )
        }

        // Fallback: if non-H.264/AAC tracks exist in TS and TS itself has valid duration, preserve playable TS file
        val tsDuration = measureDurationMs(tsConcatFile)
        if (tsDuration > 0L) {
            val tsOutFile = File(targetFile.parentFile, MediaContainerDetector.normalizeFileNameExtension(targetFile.name, MediaContainer.TS))
            if (tsOutFile.exists()) tsOutFile.delete()
            if (tsConcatFile.renameTo(tsOutFile)) {
                return HlsDownloadResult(
                    success = true,
                    outputFile = tsOutFile,
                    detectedContainer = MediaContainer.TS,
                    downloadedBytes = tsOutFile.length(),
                )
            }
        }

        runCatching { mp4OutFile.delete() }
        return HlsDownloadResult(
            success = false,
            outputFile = tsConcatFile,
            detectedContainer = MediaContainer.HLS,
            errorMessage = "File is not a valid video (HLS remux requires H.264/AAC)",
            downloadedBytes = totalDownloaded,
        )
    }

    internal fun containsDrmEncryption(playlistText: String): Boolean {
        return playlistText.lineSequence().any { rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-SESSION-KEY", ignoreCase = true)) {
                true
            } else if (line.startsWith("#EXT-X-KEY", ignoreCase = true)) {
                val methodMatch = Regex("""METHOD\s*=\s*([^,\s]+)""", RegexOption.IGNORE_CASE).find(line)
                val method = methodMatch?.groupValues?.getOrNull(1)?.trim()?.uppercase(Locale.US) ?: "AES-128"
                method != "NONE"
            } else {
                false
            }
        }
    }

    internal fun pickHighestBandwidthVariantUrl(masterText: String, baseUrl: String): String? {
        val lines = masterText.lines().map { it.trim() }
        var bestBandwidth = -1L
        var bestUrl: String? = null
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val bw = Regex("""BANDWIDTH\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val nextLine = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (nextLine != null) {
                    val resolved = resolveAbsoluteHttpUrl(baseUrl, nextLine)
                    if (resolved != null && bw >= bestBandwidth) {
                        bestBandwidth = bw
                        bestUrl = resolved
                    }
                }
            }
            i++
        }
        return bestUrl
    }

    internal fun parseMediaSegments(playlistText: String, baseUrl: String): List<String> {
        val urls = mutableListOf<String>()
        for (rawLine in playlistText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXT-X-MAP", ignoreCase = true)) {
                val uriMatch = Regex("URI\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(line)
                uriMatch?.groupValues?.getOrNull(1)?.let { u ->
                    resolveAbsoluteHttpUrl(baseUrl, u)?.let { urls.add(it) }
                }
                continue
            }
            if (line.startsWith("#")) continue
            resolveAbsoluteHttpUrl(baseUrl, line)?.let { urls.add(it) }
        }
        return urls
    }

    private fun remuxTsH264AacToMp4(tsFile: File, mp4OutFile: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(tsFile.absolutePath)
            val trackMapping = mutableMapOf<Int, Int>()
            var hasH264 = false
            var hasUnsupportedTrack = false

            if (mp4OutFile.exists()) mp4OutFile.delete()
            muxer = MediaMuxer(mp4OutFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME)?.lowercase(Locale.US).orEmpty()
                when {
                    mime == MediaFormat.MIMETYPE_VIDEO_AVC -> {
                        hasH264 = true
                        extractor.selectTrack(i)
                        trackMapping[i] = muxer.addTrack(format)
                    }
                    mime == MediaFormat.MIMETYPE_AUDIO_AAC -> {
                        extractor.selectTrack(i)
                        trackMapping[i] = muxer.addTrack(format)
                    }
                    mime.startsWith("video/") -> {
                        hasUnsupportedTrack = true
                    }
                }
            }

            if (trackMapping.isEmpty() || (hasUnsupportedTrack && !hasH264)) {
                return false
            }

            muxer.start()
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val lastPtsByTrack = mutableMapOf<Int, Long>()

            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val dstTrack = trackMapping[trackIndex]
                if (dstTrack == null) {
                    extractor.advance()
                    continue
                }
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    extractor.advance()
                    continue
                }
                val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                val prevPts = lastPtsByTrack[dstTrack] ?: -1L
                val safePts = if (rawPts <= prevPts) prevPts + 1L else rawPts
                lastPtsByTrack[dstTrack] = safePts

                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = safePts
                @Suppress("DEPRECATION")
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(dstTrack, buffer, info)
                extractor.advance()
            }

            muxer.stop()
            true
        } catch (e: Exception) {
            AppLogger.dlWarn("HLS TS->MP4 remux failed: ${e.message}")
            runCatching { mp4OutFile.delete() }
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun measureDurationMs(file: File): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun fetchTextBounded(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
    ): String? {
        return runCatching {
            val reqBuilder = Request.Builder().url(url)
            applyHeaders(reqBuilder, headers)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val stream = resp.body?.byteStream() ?: return null
                val buf = ByteArray(minOf(maxBytes, 512 * 1024))
                var total = 0
                while (total < buf.size) {
                    val r = stream.read(buf, total, buf.size - total)
                    if (r <= 0) break
                    total += r
                }
                String(buf, 0, total, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun resolveAbsoluteHttpUrl(baseUrl: String, candidate: String): String? {
        val cleaned = candidate.trim()
        if (cleaned.isBlank()) return null
        val normalized = when {
            cleaned.startsWith("//") -> "https:$cleaned"
            else -> cleaned
        }
        return runCatching {
            val resolved = URI(baseUrl).resolve(normalized).toString()
            if (resolved.startsWith("http://", ignoreCase = true) ||
                resolved.startsWith("https://", ignoreCase = true)
            ) {
                resolved
            } else {
                null
            }
        }.getOrNull()
    }

    private fun applyHeaders(builder: Request.Builder, headersMap: Map<String, String>) {
        if (headersMap.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
        }
        headersMap.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                builder.addHeader(k, v)
            }
        }
    }
}
