package com.sakib.mymoviehouse.download

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.content.FileProvider
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.util.AppLogger
import java.io.File
import java.util.Locale

data class MediaInspectionResult(
    val container: MediaContainer,
    val mimeType: String,
    val fileSizeBytes: Long,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val resolutionLabel: String? = null,
    val valid: Boolean = true,
    val failureReason: String? = null,
    val sourcePathOrUri: String = "",
)

object MediaFileInspector {

    private const val SNIFF_BUFFER_BYTES = 64 * 1024

    fun inspectFile(
        context: Context,
        file: File,
        expectedBytes: Long = -1L,
        isImage: Boolean = false,
    ): MediaInspectionResult {
        if (!file.exists()) {
            return MediaInspectionResult(
                container = MediaContainer.UNKNOWN,
                mimeType = "application/octet-stream",
                fileSizeBytes = 0L,
                valid = false,
                failureReason = "File is missing",
                sourcePathOrUri = file.absolutePath,
            )
        }
        val size = file.length()
        if (size <= 0L) {
            return MediaInspectionResult(
                container = MediaContainer.UNKNOWN,
                mimeType = "application/octet-stream",
                fileSizeBytes = 0L,
                valid = false,
                failureReason = "File is empty (0 bytes)",
                sourcePathOrUri = file.absolutePath,
            )
        }

        val head = ByteArray(minOf(size, SNIFF_BUFFER_BYTES.toLong()).toInt())
        var readLen = 0
        runCatching {
            file.inputStream().use { input ->
                while (readLen < head.size) {
                    val read = input.read(head, readLen, head.size - readLen)
                    if (read <= 0) break
                    readLen += read
                }
            }
        }
        val debugSummary = MediaContainerDetector.classifyWithDebugSummary(head, readLen)
        val container = debugSummary.container
        AppLogger.dl(
            "DEBUG magic-inspect file=${file.name} size=$size expected=$expectedBytes " +
                "kind=${container.formatLabel} hex=[${debugSummary.hexPreview}] text=[${debugSummary.textPreview}]",
        )

        // BUG 4 FIX: Early HTML detection — if first bytes are text/html or <!doctype,
        // fail immediately with a clear message instead of generic "not a valid video".
        if (container == MediaContainer.HTML || MediaContainerDetector.isHtmlPrefix(head, readLen)) {
            return MediaInspectionResult(
                container = MediaContainer.HTML,
                mimeType = MediaContainer.HTML.mimeType,
                fileSizeBytes = size,
                valid = false,
                failureReason = "Source returned HTML, not a video",
                sourcePathOrUri = file.absolutePath,
            )
        }

        if (container.isImage || (isImage && container.isPlayableMedia)) {
            val check = MediaContainerDetector.validateCompletion(size, expectedBytes, container, null, isImage = true)
            return MediaInspectionResult(
                container = container,
                mimeType = container.mimeType,
                fileSizeBytes = size,
                valid = check.valid,
                failureReason = check.failureReason,
                sourcePathOrUri = file.absolutePath,
            )
        }

        val meta = extractTracksAndDuration(context, filePath = file.absolutePath, contentUri = null)
        val stagefrightUnparsedLargeVideo = container.isVideo &&
            meta.durationMs <= 0L &&
            meta.videoCodec == null &&
            meta.audioCodec == null &&
            size >= 512L * 1024L &&
            hasNonZeroMediaPayload(file, size)
        val validation = MediaContainerDetector.validateCompletion(
            actualBytes = size,
            expectedTotalBytes = expectedBytes,
            detected = container,
            durationMs = if (container.isVideo && !stagefrightUnparsedLargeVideo) meta.durationMs else null,
            isImage = isImage && container.isImage,
            hasPlayableTracks = meta.videoCodec != null || meta.audioCodec != null,
        )
        return MediaInspectionResult(
            container = container,
            mimeType = container.mimeType,
            fileSizeBytes = size,
            durationMs = meta.durationMs,
            width = meta.width,
            height = meta.height,
            videoCodec = meta.videoCodec,
            audioCodec = meta.audioCodec,
            resolutionLabel = meta.resolutionLabel,
            valid = validation.valid,
            failureReason = validation.failureReason,
            sourcePathOrUri = file.absolutePath,
        )
    }

    private fun hasNonZeroMediaPayload(file: File, size: Long): Boolean {
        if (size < 512L * 1024L) return false
        return runCatching {
            val window = 4096
            val buf = ByteArray(window)
            java.io.RandomAccessFile(file, "r").use { raf ->
                for (i in 0 until 8) {
                    val off = (size * (i + 1) / 9L).coerceIn(0L, size - window)
                    raf.seek(off)
                    val r = raf.read(buf, 0, window)
                    if (r <= 0 || buf.take(r).all { it.toInt() == 0 }) return false
                }
            }
            true
        }.getOrDefault(false)
    }

    fun inspectUri(
        context: Context,
        uri: Uri,
        expectedBytes: Long = -1L,
        isImage: Boolean = false,
    ): MediaInspectionResult {
        val cr = context.contentResolver
        val size = runCatching {
            cr.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0L }
        }.getOrNull() ?: runCatching {
            cr.openInputStream(uri)?.use { it.available().toLong() }
        }.getOrNull() ?: 0L

        val head = ByteArray(SNIFF_BUFFER_BYTES)
        val readCount = runCatching {
            cr.openInputStream(uri)?.use { input ->
                var total = 0
                while (total < head.size) {
                    val r = input.read(head, total, head.size - total)
                    if (r <= 0) break
                    total += r
                }
                total
            } ?: 0
        }.getOrDefault(0)

        if (readCount <= 0) {
            return MediaInspectionResult(
                container = MediaContainer.UNKNOWN,
                mimeType = "application/octet-stream",
                fileSizeBytes = size,
                valid = false,
                failureReason = "Cannot read file from storage",
                sourcePathOrUri = uri.toString(),
            )
        }

        val debugSummary = MediaContainerDetector.classifyWithDebugSummary(head, readCount)
        val container = debugSummary.container
        AppLogger.dl(
            "DEBUG magic-inspect uri=$uri size=$size expected=$expectedBytes " +
                "kind=${container.formatLabel} hex=[${debugSummary.hexPreview}] text=[${debugSummary.textPreview}]",
        )

        // BUG 4 FIX: Early HTML detection for URI sources
        if (container == MediaContainer.HTML || MediaContainerDetector.isHtmlPrefix(head, readCount)) {
            return MediaInspectionResult(
                container = MediaContainer.HTML,
                mimeType = MediaContainer.HTML.mimeType,
                fileSizeBytes = size.coerceAtLeast(readCount.toLong()),
                valid = false,
                failureReason = "Source returned HTML, not a video",
                sourcePathOrUri = uri.toString(),
            )
        }

        if (container.isImage || (isImage && container.isPlayableMedia)) {
            val check = MediaContainerDetector.validateCompletion(size.coerceAtLeast(readCount.toLong()), expectedBytes, container, null, isImage = true)
            return MediaInspectionResult(
                container = container,
                mimeType = container.mimeType,
                fileSizeBytes = size.coerceAtLeast(readCount.toLong()),
                valid = check.valid,
                failureReason = check.failureReason,
                sourcePathOrUri = uri.toString(),
            )
        }

        val meta = extractTracksAndDuration(context, filePath = null, contentUri = uri)
        val actualSize = size.coerceAtLeast(readCount.toLong())
        val check = MediaContainerDetector.validateCompletion(
            actualBytes = actualSize,
            expectedTotalBytes = expectedBytes,
            detected = container,
            durationMs = if (container.isVideo) meta.durationMs else null,
            isImage = isImage && container.isImage,
            hasPlayableTracks = meta.videoCodec != null || meta.audioCodec != null,
        )
        return MediaInspectionResult(
            container = container,
            mimeType = container.mimeType,
            fileSizeBytes = actualSize,
            durationMs = meta.durationMs,
            width = meta.width,
            height = meta.height,
            videoCodec = meta.videoCodec,
            audioCodec = meta.audioCodec,
            resolutionLabel = meta.resolutionLabel,
            valid = check.valid,
            failureReason = check.failureReason,
            sourcePathOrUri = uri.toString(),
        )
    }

    fun inspectDownloadItem(context: Context, item: DownloadItemEntity): MediaInspectionResult {
        val isImg = item.sourceName.contains("image", ignoreCase = true) ||
            item.targetFilePath.lowercase(Locale.US).let {
                it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp") || it.endsWith(".gif")
            }
        val safUri = item.finalUri?.takeIf { it.startsWith("content://", ignoreCase = true) }?.let {
            runCatching { Uri.parse(it) }.getOrNull()
        }
        if (safUri != null) {
            return inspectUri(context, safUri, expectedBytes = item.totalBytes, isImage = isImg)
        }
        val directFile = listOfNotNull(
            item.finalPath?.takeIf { it.startsWith("/") }?.let { File(it) },
            item.targetFilePath.takeIf { it.isNotBlank() }?.let { File(it) },
        ).firstOrNull { it.exists() } ?: File(item.targetFilePath)
        return inspectFile(context, directFile, expectedBytes = item.totalBytes, isImage = isImg)
    }

    fun inspectPreOpenUriOrPath(context: Context, pathOrUri: String, isImageHint: Boolean = false): MediaInspectionResult {
        return when {
            pathOrUri.startsWith("content://", ignoreCase = true) -> {
                val parsed = runCatching { Uri.parse(pathOrUri) }.getOrNull()
                if (parsed != null) inspectUri(context, parsed, expectedBytes = -1L, isImage = isImageHint)
                else MediaInspectionResult(
                    container = MediaContainer.UNKNOWN,
                    mimeType = "application/octet-stream",
                    fileSizeBytes = 0L,
                    valid = false,
                    failureReason = "Invalid offline URI",
                    sourcePathOrUri = pathOrUri,
                )
            }
            pathOrUri.startsWith("file://", ignoreCase = true) -> {
                val path = runCatching { Uri.parse(pathOrUri).path }.getOrNull().orEmpty()
                inspectFile(context, File(path), expectedBytes = -1L, isImage = isImageHint)
            }
            else -> inspectFile(context, File(pathOrUri), expectedBytes = -1L, isImage = isImageHint)
        }
    }

    fun buildShareableContentUriAndMime(
        context: Context,
        targetPathOrUri: String,
        containerFormatHint: String? = null,
    ): Pair<Uri, String>? {
        val trimmed = targetPathOrUri.trim()
        if (trimmed.isBlank()) return null

        val guessedMime = containerFormatHint
            ?.let { hint ->
                MediaContainer.entries.firstOrNull { it.formatLabel.equals(hint, ignoreCase = true) }?.mimeType
            }
            ?: MediaContainerDetector.mimeTypeForFileName(trimmed)

        if (trimmed.startsWith("content://", ignoreCase = true)) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
            val detected = runCatching { inspectUri(context, uri).container }.getOrNull()
            val mime = detected?.takeIf { it.isPlayableMedia }?.mimeType ?: guessedMime
            return uri to mime
        }

        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
            return uri to guessedMime
        }

        val localPath = if (trimmed.startsWith("file://", ignoreCase = true)) {
            runCatching { Uri.parse(trimmed).path }.getOrNull().orEmpty()
        } else {
            trimmed
        }
        val file = File(localPath)
        if (!file.exists()) return null

        val detected = runCatching { inspectFile(context, file).container }.getOrNull()
        val mime = detected?.takeIf { it.isPlayableMedia }?.mimeType
            ?: MediaContainerDetector.mimeTypeForFileName(file.name)
        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return null
        return contentUri to mime
    }

    fun userFacingPlaybackDiagnostic(
        context: Context,
        streamUrl: String,
        rawEngineError: String?,
    ): String {
        val inspection = when {
            streamUrl.startsWith("content://", ignoreCase = true) -> {
                runCatching { inspectUri(context, Uri.parse(streamUrl)) }.getOrNull()
            }
            streamUrl.startsWith("file://", ignoreCase = true) -> {
                val path = runCatching { Uri.parse(streamUrl).path }.getOrNull().orEmpty()
                if (path.isNotBlank()) inspectFile(context, File(path)) else null
            }
            streamUrl.startsWith("/") -> inspectFile(context, File(streamUrl))
            else -> null
        }

        if (inspection != null) {
            if (!inspection.valid && !inspection.failureReason.isNullOrBlank()) {
                return inspection.failureReason
            }
            if (inspection.container.isErrorPage) {
                return "File contains ${inspection.container.formatLabel}, not a valid video"
            }
            val codecs = listOfNotNull(inspection.videoCodec, inspection.audioCodec).joinToString("/")
            if (codecs.isNotBlank()) {
                return "Unsupported codec ($codecs) in ${inspection.container.formatLabel}"
            }
            if (inspection.container.isPlayableMedia) {
                return "Could not decode ${inspection.container.formatLabel} video (${inspection.fileSizeBytes / (1024 * 1024)} MB)"
            }
        }

        val cleaned = rawEngineError?.trim().orEmpty()
        if (cleaned.isNotBlank() && !cleaned.equals("Source error", ignoreCase = true)) {
            return cleaned
        }
        return "Playback failed after trying both players"
    }

    private data class TrackMeta(
        val durationMs: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
        val videoCodec: String? = null,
        val audioCodec: String? = null,
        val resolutionLabel: String? = null,
    )

    private fun extractTracksAndDuration(
        context: Context,
        filePath: String?,
        contentUri: Uri?,
    ): TrackMeta {
        var durationMs = 0L
        var width = 0
        var height = 0
        var videoCodec: String? = null
        var audioCodec: String? = null

        val mmr = MediaMetadataRetriever()
        try {
            if (!filePath.isNullOrBlank()) {
                mmr.setDataSource(filePath)
            } else if (contentUri != null) {
                mmr.setDataSource(context, contentUri)
            }
            durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        } catch (e: Exception) {
            AppLogger.dlWarn("MediaMetadataRetriever inspect failed: ${e.message}")
        } finally {
            runCatching { mmr.release() }
        }

        val extractor = MediaExtractor()
        try {
            if (!filePath.isNullOrBlank()) {
                extractor.setDataSource(filePath)
            } else if (contentUri != null) {
                extractor.setDataSource(context, contentUri, null)
            }
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/", ignoreCase = true)) {
                    if (videoCodec == null) videoCodec = simplifyCodec(mime)
                    if (width <= 0 && fmt.containsKey(MediaFormat.KEY_WIDTH)) {
                        width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                    }
                    if (height <= 0 && fmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                    }
                    if (durationMs <= 0L && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                } else if (mime.startsWith("audio/", ignoreCase = true)) {
                    if (audioCodec == null) audioCodec = simplifyCodec(mime)
                    if (durationMs <= 0L && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.dlWarn("MediaExtractor inspect failed: ${e.message}")
        } finally {
            runCatching { extractor.release() }
        }

        val resLabel = when {
            height >= 2000 || width >= 3500 -> "4K"
            height >= 1000 || width >= 1800 -> "1080P"
            height >= 680 || width >= 1200 -> "720P"
            height > 0 && width > 0 -> "${width}x${height}"
            else -> null
        }

        return TrackMeta(
            durationMs = durationMs.coerceAtLeast(0L),
            width = width,
            height = height,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            resolutionLabel = resLabel,
        )
    }

    private fun simplifyCodec(mime: String): String {
        return when (mime.lowercase(Locale.US)) {
            "video/avc" -> "H.264"
            "video/hevc" -> "HEVC"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/av01" -> "AV1"
            "audio/mp4a-latm" -> "AAC"
            "audio/mpeg" -> "MP3"
            "audio/ac3" -> "AC3"
            "audio/eac3" -> "E-AC3"
            "audio/opus" -> "Opus"
            else -> mime.substringAfter("/").uppercase(Locale.US)
        }
    }
}
