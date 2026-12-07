package com.sakib.mymoviehouse.download

import java.util.Locale

enum class MediaContainer(
    val formatLabel: String,
    val extension: String,
    val mimeType: String,
    val isVideo: Boolean,
    val isImage: Boolean,
    val isPlayableMedia: Boolean,
    val isErrorPage: Boolean,
) {
    MP4("MP4", ".mp4", "video/mp4", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    MOV("MOV", ".mov", "video/quicktime", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    MKV("MKV", ".mkv", "video/x-matroska", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    WEBM("WEBM", ".webm", "video/webm", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    TS("TS", ".ts", "video/mp2t", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    AVI("AVI", ".avi", "video/x-msvideo", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    FLV("FLV", ".flv", "video/x-flv", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    OGG("OGG", ".ogg", "video/ogg", isVideo = true, isImage = false, isPlayableMedia = true, isErrorPage = false),
    JPEG("JPG", ".jpg", "image/jpeg", isVideo = false, isImage = true, isPlayableMedia = true, isErrorPage = false),
    PNG("PNG", ".png", "image/png", isVideo = false, isImage = true, isPlayableMedia = true, isErrorPage = false),
    WEBP("WEBP", ".webp", "image/webp", isVideo = false, isImage = true, isPlayableMedia = true, isErrorPage = false),
    GIF("GIF", ".gif", "image/gif", isVideo = false, isImage = true, isPlayableMedia = true, isErrorPage = false),
    HTML("HTML", ".html", "text/html", isVideo = false, isImage = false, isPlayableMedia = false, isErrorPage = true),
    JSON("JSON", ".json", "application/json", isVideo = false, isImage = false, isPlayableMedia = false, isErrorPage = true),
    HLS("HLS", ".m3u8", "application/vnd.apple.mpegurl", isVideo = false, isImage = false, isPlayableMedia = false, isErrorPage = true),
    DASH("DASH", ".mpd", "application/dash+xml", isVideo = false, isImage = false, isPlayableMedia = false, isErrorPage = true),
    TEXT("TEXT", ".txt", "text/plain", isVideo = false, isImage = false, isPlayableMedia = false, isErrorPage = true),
    UNKNOWN("UNKNOWN", ".mp4", "application/octet-stream", isVideo = false, isImage = false, isPlayableMedia = false, isErrorPage = false);
}

data class CompletionValidationResult(
    val valid: Boolean,
    val failureReason: String? = null,
)

object MediaContainerDetector {

    private val KNOWN_EXTENSIONS = setOf(
        ".mp4", ".m4v", ".mov", ".mkv", ".webm", ".ts", ".m2ts", ".avi", ".flv", ".ogg", ".ogv",
        ".jpg", ".jpeg", ".png", ".webp", ".gif", ".html", ".htm", ".json", ".m3u8",
    )

    fun detectFromBytes(bytes: ByteArray, length: Int = bytes.size): MediaContainer {
        val len = minOf(length, bytes.size)
        if (len <= 0) return MediaContainer.UNKNOWN

        if (isDashPrefix(bytes, len)) return MediaContainer.DASH
        if (isHtmlPrefix(bytes, len)) return MediaContainer.HTML
        if (isHlsPrefix(bytes, len)) return MediaContainer.HLS
        if (isJsonPrefix(bytes, len)) return MediaContainer.JSON

        // ISO BMFF (MP4 / MOV): offset 4..7 == "ftyp"
        if (len >= 12 &&
            bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte()
        ) {
            val brand = asciiSlice(bytes, 8, 4)
            return if (brand == "qt  ") MediaContainer.MOV else MediaContainer.MP4
        }

        // EBML (MKV / WEBM): 1A 45 DF A3
        if (len >= 4 &&
            bytes[0] == 0x1A.toByte() &&
            bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() &&
            bytes[3] == 0xA3.toByte()
        ) {
            val headerStr = asciiSlice(bytes, 0, minOf(len, 96)).lowercase(Locale.US)
            return if (headerStr.contains("webm")) MediaContainer.WEBM else MediaContainer.MKV
        }

        // RIFF: AVI / WEBP
        if (len >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
        ) {
            val form = asciiSlice(bytes, 8, 4)
            if (form == "AVI ") return MediaContainer.AVI
            if (form == "WEBP") return MediaContainer.WEBP
        }

        // FLV
        if (len >= 3 &&
            bytes[0] == 'F'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'V'.code.toByte()
        ) {
            return MediaContainer.FLV
        }

        // OGG
        if (len >= 4 &&
            bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
        ) {
            return MediaContainer.OGG
        }

        // JPEG
        if (len >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return MediaContainer.JPEG
        }

        // PNG
        if (len >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return MediaContainer.PNG
        }

        // GIF
        if (len >= 4 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte()
        ) {
            return MediaContainer.GIF
        }

        // MPEG-TS (188-byte sync packets; check beyond 512 bytes cleanly!)
        if (detectMpegTsSync(bytes, len)) {
            return MediaContainer.TS
        }

        if (isPlainTextPrefix(bytes, len)) {
            return MediaContainer.TEXT
        }

        return MediaContainer.UNKNOWN
    }

    fun isDashPrefix(bytes: ByteArray, length: Int = bytes.size): Boolean {
        val sample = trimmedLowerPrefix(bytes, length, 512) ?: return false
        return sample.contains("<mpd") || sample.contains("urn:mpeg:dash:schema:mpd")
    }

    fun isHtmlPrefix(bytes: ByteArray, length: Int = bytes.size): Boolean {
        val sample = trimmedLowerPrefix(bytes, length, 512) ?: return false
        return sample.startsWith("<!doctype") ||
            sample.startsWith("<html") ||
            sample.startsWith("<head") ||
            sample.startsWith("<body") ||
            sample.startsWith("<?xml") ||
            sample.startsWith("<script")
    }

    fun isHlsPrefix(bytes: ByteArray, length: Int = bytes.size): Boolean {
        val sample = trimmedLowerPrefix(bytes, length, 256) ?: return false
        return sample.startsWith("#extm3u")
    }

    fun isJsonPrefix(bytes: ByteArray, length: Int = bytes.size): Boolean {
        val sample = trimmedLowerPrefix(bytes, length, 256) ?: return false
        if (!(sample.startsWith("{") || sample.startsWith("["))) return false
        return sample.contains("\"") && (sample.contains(":") || sample.startsWith("[]"))
    }

    fun isPlainTextPrefix(bytes: ByteArray, length: Int = bytes.size): Boolean {
        val checkLen = minOf(length, bytes.size, 512)
        if (checkLen < 8) return false
        var start = 0
        if (checkLen >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            start = 3
        }
        if (checkLen - start < 8) return false
        var hasLetter = false
        for (i in start until checkLen) {
            val b = bytes[i].toInt() and 0xFF
            val printableAscii = (b in 0x20..0x7E) || b == '\t'.code || b == '\n'.code || b == '\r'.code
            if (!printableAscii) return false
            if ((b in 'A'.code..'Z'.code) || (b in 'a'.code..'z'.code)) {
                hasLetter = true
            }
        }
        return hasLetter
    }

    private fun detectMpegTsSync(bytes: ByteArray, len: Int): Boolean {
        if (len < 189) return false
        val maxStart = minOf(len - 189, 8192)
        for (offset in 0..maxStart) {
            if (bytes[offset] != 0x47.toByte()) continue
            val second = offset + 188
            if (second >= len || bytes[second] != 0x47.toByte()) continue
            val third = offset + 376
            if (third < len) {
                if (bytes[third] == 0x47.toByte()) return true
            } else {
                // Short buffer with 2 valid sync packets at 0 and 188
                if (offset == 0) return true
            }
        }
        return false
    }

    fun mimeTypeForFileName(fileName: String?): String {
        val lower = fileName?.trim()?.lowercase(Locale.US).orEmpty()
        return when {
            lower.endsWith(".mkv") -> MediaContainer.MKV.mimeType
            lower.endsWith(".webm") -> MediaContainer.WEBM.mimeType
            lower.endsWith(".ts") || lower.endsWith(".m2ts") -> MediaContainer.TS.mimeType
            lower.endsWith(".mov") -> MediaContainer.MOV.mimeType
            lower.endsWith(".avi") -> MediaContainer.AVI.mimeType
            lower.endsWith(".flv") -> MediaContainer.FLV.mimeType
            lower.endsWith(".ogg") || lower.endsWith(".ogv") -> MediaContainer.OGG.mimeType
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> MediaContainer.JPEG.mimeType
            lower.endsWith(".png") -> MediaContainer.PNG.mimeType
            lower.endsWith(".webp") -> MediaContainer.WEBP.mimeType
            lower.endsWith(".gif") -> MediaContainer.GIF.mimeType
            else -> MediaContainer.MP4.mimeType
        }
    }

    fun guessInitialExtension(url: String?, serverLabel: String? = null, contentType: String? = null): String {
        val path = url?.substringBefore("?")?.substringBefore("#")?.lowercase(Locale.US).orEmpty()
        val mime = contentType?.lowercase(Locale.US).orEmpty()
        return when {
            mime.contains("x-matroska") || path.endsWith(".mkv") -> ".mkv"
            mime.contains("webm") || path.endsWith(".webm") -> ".webm"
            mime.contains("mp2t") || path.endsWith(".ts") || path.endsWith(".m2ts") -> ".ts"
            mime.contains("quicktime") || path.endsWith(".mov") -> ".mov"
            mime.contains("x-msvideo") || path.endsWith(".avi") -> ".avi"
            mime.contains("x-flv") || path.endsWith(".flv") -> ".flv"
            mime.contains("image/jpeg") || path.endsWith(".jpg") || path.endsWith(".jpeg") -> ".jpg"
            mime.contains("image/png") || path.endsWith(".png") -> ".png"
            mime.contains("image/webp") || path.endsWith(".webp") -> ".webp"
            mime.contains("image/gif") || path.endsWith(".gif") -> ".gif"
            serverLabel?.contains("image", ignoreCase = true) == true -> ".jpg"
            else -> ".mp4"
        }
    }

    fun normalizeFileNameExtension(fileName: String, detected: MediaContainer): String {
        if (!detected.isPlayableMedia) return fileName
        val lower = fileName.lowercase(Locale.US)
        val matchedExt = KNOWN_EXTENSIONS.firstOrNull { lower.endsWith(it) }
        val base = if (matchedExt != null) {
            fileName.dropLast(matchedExt.length)
        } else {
            fileName
        }
        return base + detected.extension
    }

    fun validateCompletion(
        actualBytes: Long,
        expectedTotalBytes: Long,
        detected: MediaContainer,
        durationMs: Long?,
        isImage: Boolean,
    ): CompletionValidationResult {
        if (actualBytes <= 0L) {
            return CompletionValidationResult(false, "Downloaded file is empty (0 bytes)")
        }
        if (expectedTotalBytes > 0L && actualBytes != expectedTotalBytes) {
            return CompletionValidationResult(
                false,
                "Incomplete download ($actualBytes of $expectedTotalBytes bytes)",
            )
        }
        if (detected == MediaContainer.HTML) {
            return CompletionValidationResult(false, "Could not find the video file on this page")
        }
        if (detected == MediaContainer.HLS) {
            return CompletionValidationResult(false, "Streaming only - not downloadable")
        }
        if (detected == MediaContainer.JSON) {
            return CompletionValidationResult(false, "Server returned JSON instead of media")
        }
        if (detected == MediaContainer.DASH) {
            return CompletionValidationResult(false, "DASH streaming not supported")
        }
        if (detected == MediaContainer.TEXT) {
            return CompletionValidationResult(false, "Server returned text instead of media")
        }
        if (!detected.isPlayableMedia) {
            return CompletionValidationResult(false, "File is not a valid video or image container")
        }
        if (!isImage && detected.isImage) {
            return CompletionValidationResult(false, "Downloaded file is an image, not a video")
        }
        if (!isImage && detected.isVideo && durationMs != null && durationMs <= 0L) {
            return CompletionValidationResult(false, "File is not a valid video (0s duration)")
        }
        return CompletionValidationResult(true, null)
    }

    private fun trimmedLowerPrefix(bytes: ByteArray, length: Int, cap: Int): String? {
        val sliceLen = minOf(length, bytes.size, cap)
        if (sliceLen <= 0) return null
        var start = 0
        // Skip UTF-8 BOM
        if (sliceLen >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            start = 3
        }
        val text = String(bytes, start, sliceLen - start, Charsets.UTF_8).trimStart()
        return if (text.isEmpty()) null else text.lowercase(Locale.US)
    }

    private fun asciiSlice(bytes: ByteArray, offset: Int, len: Int): String {
        if (offset < 0 || offset + len > bytes.size) return ""
        return String(bytes, offset, len, Charsets.US_ASCII)
    }
}
