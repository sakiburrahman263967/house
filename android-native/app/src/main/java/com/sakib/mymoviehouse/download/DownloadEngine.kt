package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class DownloadSegment(
    val segmentIndex: Int,
    @Volatile var startByte: Long,
    @Volatile var endByte: Long,
    @Volatile var downloadedBytes: Long,
    @Volatile var isCompleted: Boolean = false,
)

data class DownloadProbeResult(
    val contentLength: Long,
    val acceptRanges: Boolean,
    val etag: String?,
    val lastModified: String?,
    val suggestedFileName: String?,
    val responseCode: Int = -1,
    val contentType: String? = null,
    val resolvedUrl: String? = null,
    val errorReason: String? = null,
)

object DownloadEngine {

    const val MOVIE_LOWER_QUALITY_FLOOR_BYTES = 500_000_000L
    private const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0"

    fun checkStorageSpace(requiredBytes: Long = 100 * 1024 * 1024L): Boolean {
        return runCatching {
            val path = android.os.Environment.getExternalStorageDirectory()
            val stat = android.os.StatFs(path.absolutePath)
            val availableBytes = stat.availableBlocksLong * stat.blockSizeLong
            availableBytes > requiredBytes.coerceAtLeast(50 * 1024 * 1024L)
        }.getOrDefault(true)
    }

    private fun openWithRedirects(
        startUrl: String,
        method: String,
        headers: Map<String, String>,
        rangeHeader: String? = null,
        maxRedirects: Int = 5,
    ): Pair<HttpURLConnection, String> {
        var current = startUrl
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                connectTimeout = 12_000
                readTimeout = 12_000
                if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
                }
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (rangeHeader != null) {
                    setRequestProperty("Range", rangeHeader)
                }
            }
            conn.connect()
            val code = conn.responseCode
            val location = conn.getHeaderField("Location")
            if (code in 300..399 && !location.isNullOrBlank() && redirects < maxRedirects) {
                val nextUrl = URL(URL(current), location).toString()
                runCatching { conn.disconnect() }
                current = nextUrl
                redirects++
                continue
            }
            return conn to current
        }
    }

    fun probeUrl(targetUrl: String, headers: Map<String, String> = emptyMap()): DownloadProbeResult {
        var headConn: HttpURLConnection? = null
        var headLength = -1L
        var headAcceptRanges = false
        var headEtag: String? = null
        var headLastMod: String? = null
        var headFileName: String? = null
        var headContentType: String? = null
        var headResolvedUrl = targetUrl
        var headCode = -1
        var headError: String? = null

        try {
            val (conn, finalUrl) = openWithRedirects(targetUrl, "HEAD", headers)
            headConn = conn
            headResolvedUrl = finalUrl
            headCode = conn.responseCode
            headContentType = conn.getHeaderField("Content-Type")
            headEtag = conn.getHeaderField("ETag")
            headLastMod = conn.getHeaderField("Last-Modified")
            headFileName = parseFileNameFromDisposition(conn.getHeaderField("Content-Disposition"))
                ?: finalUrl.substringAfterLast('/').substringBefore('?').takeIf { it.isNotBlank() }

            if (headCode == HttpURLConnection.HTTP_OK || headCode == HttpURLConnection.HTTP_PARTIAL) {
                headLength = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
                headAcceptRanges = conn.getHeaderField("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true ||
                    conn.getHeaderField("Content-Range") != null
                AppLogger.dl(
                    "probe HEAD host=${AppLogger.maskUrl(finalUrl)} code=$headCode len=$headLength acceptRanges=$headAcceptRanges type=$headContentType"
                )
                if (headLength > 0 && headAcceptRanges) {
                    return DownloadProbeResult(
                        contentLength = headLength,
                        acceptRanges = true,
                        etag = headEtag,
                        lastModified = headLastMod,
                        suggestedFileName = headFileName,
                        responseCode = headCode,
                        contentType = headContentType,
                        resolvedUrl = finalUrl,
                    )
                }
            } else {
                headError = "HEAD HTTP $headCode"
                AppLogger.dlWarn("probe HEAD rejected host=${AppLogger.maskUrl(finalUrl)} code=$headCode -> falling back to GET Range 0-0")
            }
        } catch (e: Exception) {
            headError = e.localizedMessage ?: e.javaClass.simpleName
            AppLogger.dlWarn("probe HEAD exception host=${AppLogger.maskUrl(targetUrl)} err=$headError -> falling back to GET Range 0-0")
        } finally {
            runCatching { headConn?.disconnect() }
        }

        // Always fall back to GET Range: bytes=0-0 when HEAD fails, returns 405/403/400, omits Content-Length, or omits Accept-Ranges
        var getConn: HttpURLConnection? = null
        try {
            val (conn, finalUrl) = openWithRedirects(headResolvedUrl, "GET", headers, rangeHeader = "bytes=0-0")
            getConn = conn
            val code = conn.responseCode
            val contentType = conn.getHeaderField("Content-Type") ?: headContentType
            val etag = conn.getHeaderField("ETag") ?: headEtag
            val lastMod = conn.getHeaderField("Last-Modified") ?: headLastMod
            val fileName = parseFileNameFromDisposition(conn.getHeaderField("Content-Disposition"))
                ?: headFileName
                ?: finalUrl.substringAfterLast('/').substringBefore('?').takeIf { it.isNotBlank() }

            if (code == HttpURLConnection.HTTP_PARTIAL || code == HttpURLConnection.HTTP_OK) {
                val rangeLen = parseContentLengthFromRange(conn.getHeaderField("Content-Range"))
                val totalLen = when {
                    rangeLen > 0 -> rangeLen
                    code == HttpURLConnection.HTTP_OK && conn.contentLengthLong > 0 -> conn.contentLengthLong
                    headLength > 0 -> headLength
                    else -> -1L
                }
                val acceptRanges = code == HttpURLConnection.HTTP_PARTIAL ||
                    conn.getHeaderField("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true ||
                    headAcceptRanges
                runCatching { conn.inputStream?.close() }
                AppLogger.dl(
                    "probe GET 0-0 host=${AppLogger.maskUrl(finalUrl)} code=$code len=$totalLen acceptRanges=$acceptRanges type=$contentType"
                )
                return DownloadProbeResult(
                    contentLength = totalLen,
                    acceptRanges = acceptRanges,
                    etag = etag,
                    lastModified = lastMod,
                    suggestedFileName = fileName,
                    responseCode = code,
                    contentType = contentType,
                    resolvedUrl = finalUrl,
                )
            }

            if (code == 416) {
                val rangeLen = parseContentLengthFromRange(conn.getHeaderField("Content-Range"))
                if (rangeLen > 0) {
                    AppLogger.dl("probe GET 0-0 returned 416 with total=$rangeLen -> falling back to single connection")
                    return DownloadProbeResult(
                        contentLength = rangeLen,
                        acceptRanges = false,
                        etag = etag,
                        lastModified = lastMod,
                        suggestedFileName = fileName,
                        responseCode = 200,
                        contentType = contentType,
                        resolvedUrl = finalUrl,
                    )
                }
            }

            val err = "HTTP $code (${contentType ?: "error"})"
            AppLogger.dlError("probe GET 0-0 failed host=${AppLogger.maskUrl(finalUrl)} code=$code err=$err")
            return DownloadProbeResult(
                contentLength = headLength,
                acceptRanges = false,
                etag = etag,
                lastModified = lastMod,
                suggestedFileName = fileName,
                responseCode = code,
                contentType = contentType,
                resolvedUrl = finalUrl,
                errorReason = err,
            )
        } catch (e: Exception) {
            val reason = e.localizedMessage ?: headError ?: "Network error"
            AppLogger.dlError("probe GET 0-0 exception host=${AppLogger.maskUrl(targetUrl)}: $reason", e)
            return DownloadProbeResult(
                contentLength = headLength,
                acceptRanges = headAcceptRanges,
                etag = headEtag,
                lastModified = headLastMod,
                suggestedFileName = headFileName,
                responseCode = headCode,
                contentType = headContentType,
                resolvedUrl = headResolvedUrl,
                errorReason = reason,
            )
        } finally {
            runCatching { getConn?.disconnect() }
        }
    }

    private fun parseFileNameFromDisposition(disposition: String?): String? {
        if (disposition.isNullOrBlank()) return null
        val regex = Regex("filename\\s*=\\s*\"?([^\"]+)\"?", RegexOption.IGNORE_CASE)
        return regex.find(disposition)?.groupValues?.getOrNull(1)
    }

    private fun parseContentLengthFromRange(contentRange: String?): Long {
        if (contentRange.isNullOrBlank()) return -1L
        // format: bytes 0-0/1234567
        val total = contentRange.substringAfter('/').trim()
        if (total == "*") return -1L
        return total.toLongOrNull() ?: -1L
    }

    fun computeSegments(totalSize: Long, connectionCount: Int): List<DownloadSegment> {
        if (totalSize <= 0 || connectionCount <= 1) {
            return listOf(DownloadSegment(0, 0, if (totalSize > 0) totalSize - 1 else -1L, 0L))
        }
        val chunkSize = totalSize / connectionCount
        val segments = mutableListOf<DownloadSegment>()
        for (i in 0 until connectionCount) {
            val start = i * chunkSize
            val end = if (i == connectionCount - 1) totalSize - 1 else (start + chunkSize - 1)
            segments.add(DownloadSegment(i, start, end, 0L))
        }
        return segments
    }

    fun workStealingSplit(segments: MutableList<DownloadSegment>): DownloadSegment? {
        // Find the segment with the largest remaining bytes
        val active = segments.filter { !it.isCompleted && it.endByte > it.startByte + 1_048_576L }
        if (active.isEmpty()) return null
        val target = active.maxByOrNull { it.endByte - it.startByte } ?: return null

        val mid = target.startByte + (target.endByte - target.startByte) / 2
        val oldEnd = target.endByte
        target.endByte = mid

        val newSeg = DownloadSegment(
            segmentIndex = segments.size,
            startByte = mid + 1,
            endByte = oldEnd,
            downloadedBytes = 0L,
        )
        segments.add(newSeg)
        return newSeg
    }

    fun cleanFilename(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9 .\\-_()]"), "").trim().ifBlank { "downloaded_video.mp4" }
    }

    fun maskHostName(url: String): String {
        return try {
            val uri = java.net.URI(url)
            val host = uri.host ?: return "Direct Server"
            val parts = host.split(".")
            if (parts.size >= 2) {
                val sld = parts[parts.size - 2]
                val masked = if (sld.length > 3) sld.take(2) + "***" + sld.takeLast(1) else "***"
                (parts.dropLast(2) + listOf(masked, parts.last())).joinToString(".")
            } else {
                host
            }
        } catch (_: Exception) {
            "Direct Server"
        }
    }

    data class TargetSizeWindow(
        val minBytes: Long,
        val sweetSpotBytes: Long,
        val maxBytes: Long,
    )

    data class AutoPickResult(
        val stream: ResolvedStream,
        val score: Int,
        val estimatedBytes: Long,
        val reason: String,
        val isDirtyFallback: Boolean = false,
        val releaseGroup: String? = null,
    )

    private val dirtyTagRegex = Regex(
        "\\b(CAM|HDCAM|HD-CAM|TS|HDTS|HD-TS|TELESYNC|TELECINE|SCREENER|SCR|DVDSCR|WORKPRINT|HARDSUB|HC-RIP|HCRip|LOWCAM)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val flexibleSizeRegex = Regex(
        "(\\d+(?:\\.\\d+)?)\\s*(GB|GiB|MB|MiB|KB|KiB)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val bitrateRegex = Regex("~?[\\d.]+\\s*[KMGT]?bps", RegexOption.IGNORE_CASE)
    private val bracketGroupRegex = Regex("\\[([A-Za-z0-9._-]{2,20})\\]")
    private val suffixGroupRegex = Regex("-([A-Za-z0-9]{2,16})(?:\\.(?:mkv|mp4|avi|mov))?(?:\\s|\\||•|$)", RegexOption.IGNORE_CASE)
    private val ignoredGroupTokens = setOf(
        "x264", "x265", "h264", "h265", "hevc", "avc", "av1", "10bit", "8bit",
        "web", "dl", "rip", "webrip", "webdl", "bluray", "bdrip", "hdrip", "brrip",
        "aac", "ac3", "eac3", "ddp", "dd5", "dts", "atmos", "truehd", "5", "1", "7",
        "1080p", "720p", "480p", "2160p", "4k", "hdr", "hdr10", "dv", "esub", "esubs",
        "hindi", "english", "dual", "multi", "mkv", "mp4", "avi",
    )

    fun isDirtyStream(stream: ResolvedStream): Boolean {
        val haystack = listOf(
            stream.qualityBadge,
            stream.serverLabel,
            stream.detailsLine,
            stream.playableUrl.substringAfterLast('/').substringBefore('?'),
        ).joinToString(" ")
        return dirtyTagRegex.containsMatchIn(haystack)
    }

    fun targetSizeWindow(quality: String, isSeries: Boolean): TargetSizeWindow {
        val q = quality.uppercase(Locale.US)
        return if (isSeries) {
            when {
                q.contains("4K") || q.contains("2160") -> TargetSizeWindow(1_200_000_000L, 2_800_000_000L, 6_000_000_000L)
                q.contains("1080") || q.contains("FHD") -> TargetSizeWindow(350_000_000L, 800_000_000L, 1_800_000_000L)
                q.contains("720") || q.contains("HD") -> TargetSizeWindow(150_000_000L, 350_000_000L, 700_000_000L)
                q.contains("480") || q.contains("SD") -> TargetSizeWindow(80_000_000L, 180_000_000L, 350_000_000L)
                else -> TargetSizeWindow(350_000_000L, 800_000_000L, 1_800_000_000L)
            }
        } else {
            when {
                q.contains("4K") || q.contains("2160") -> TargetSizeWindow(6_000_000_000L, 12_000_000_000L, 25_000_000_000L)
                q.contains("1080") || q.contains("FHD") -> TargetSizeWindow(1_200_000_000L, 2_500_000_000L, 5_000_000_000L)
                q.contains("720") || q.contains("HD") -> TargetSizeWindow(MOVIE_LOWER_QUALITY_FLOOR_BYTES, 1_100_000_000L, 2_000_000_000L)
                q.contains("480") || q.contains("SD") -> TargetSizeWindow(MOVIE_LOWER_QUALITY_FLOOR_BYTES, 700_000_000L, 1_200_000_000L)
                else -> TargetSizeWindow(1_200_000_000L, 2_500_000_000L, 5_000_000_000L)
            }
        }
    }

    fun extractStreamSizeBytes(stream: ResolvedStream): Long {
        val fromBadge = StreamUrlResolver.parseSizeBytes(stream.sizeBadge)
        if (fromBadge > 0L) return fromBadge

        val cleanedDetails = stream.detailsLine.replace(bitrateRegex, "")
        parseSizeFromText(cleanedDetails).takeIf { it > 0L }?.let { return it }

        val urlTail = stream.playableUrl.substringAfterLast('/').substringBefore('?')
        parseSizeFromText(urlTail).takeIf { it > 0L }?.let { return it }

        return 0L
    }

    private fun parseSizeFromText(text: String): Long {
        val match = flexibleSizeRegex.find(text) ?: return 0L
        val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val unit = match.groupValues[2].uppercase(Locale.US)
        return when {
            unit.startsWith("G") -> (num * 1024.0 * 1024.0 * 1024.0).toLong()
            unit.startsWith("M") -> (num * 1024.0 * 1024.0).toLong()
            unit.startsWith("K") -> (num * 1024.0).toLong()
            else -> 0L
        }
    }

    fun formatReadableBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) {
            String.format(Locale.US, "%.2f GB", gb)
        } else {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    fun extractReleaseGroup(stream: ResolvedStream): String? {
        val candidates = listOf(stream.detailsLine, stream.serverLabel, stream.playableUrl.substringAfterLast('/'))
        for (src in candidates) {
            bracketGroupRegex.findAll(src).forEach { m ->
                val tok = m.groupValues[1].trim()
                if (tok.lowercase(Locale.US) !in ignoredGroupTokens && !tok.all { it.isDigit() }) {
                    return tok
                }
            }
            suffixGroupRegex.findAll(src).forEach { m ->
                val tok = m.groupValues[1].trim()
                if (tok.lowercase(Locale.US) !in ignoredGroupTokens && !tok.all { it.isDigit() }) {
                    return tok
                }
            }
        }
        return stream.addonId.takeIf { it.isNotBlank() } ?: stream.addonLabel.takeIf { it.isNotBlank() }
    }

    fun probeStreamContentLength(targetUrl: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 2_000): Long {
        if (!targetUrl.startsWith("http", ignoreCase = true)) return -1L
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                requestMethod = "HEAD"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.connect()
            if (conn.responseCode in 200..299) {
                conn.contentLengthLong.takeIf { it > 0L } ?: -1L
            } else {
                -1L
            }
        } catch (_: Exception) {
            -1L
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * Auto-pick rules (Part C):
     * 1. Excludes non-downloadable embeds / HLS
     * 2. Filters CAM / TS / HardSub dirty tags (falls back only if 0 clean sources exist)
     * 3. Matches preferred quality (4K, 1080p, 720p, 480p)
     * 4. Scores size against Movie vs Episode target size windows (penalizes <30MB fakes & bloated remuxes)
     * 5. Matches preferred language (Hindi, English, Both) & release group consistency
     */
    fun pickBestSource(
        streams: List<ResolvedStream>,
        targetQuality: String = "1080p",
        targetLanguage: String = "Both",
    ): ResolvedStream? = pickBestSourceDetailed(
        streams = streams,
        targetQuality = targetQuality,
        targetLanguage = targetLanguage,
        isSeries = false,
    )?.stream

    fun pickBestSourceDetailed(
        streams: List<ResolvedStream>,
        targetQuality: String = "1080p",
        targetLanguage: String = "Both",
        isSeries: Boolean = false,
        preferredGroup: String? = null,
    ): AutoPickResult? {
        val downloadable = streams.filter {
            it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls && it.playableUrl.startsWith("http", ignoreCase = true)
        }
        if (downloadable.isEmpty()) return null

        val cleanPool = downloadable.filterNot { isDirtyStream(it) }
        val isDirtyFallback = cleanPool.isEmpty()
        val candidatePool = if (cleanPool.isNotEmpty()) cleanPool else downloadable
        val window = targetSizeWindow(targetQuality, isSeries)

        fun scoreCandidate(st: ResolvedStream): AutoPickResult {
            var score = 0
            val reasons = mutableListOf<String>()

            // 1. Quality scoring
            val qTag = st.qualityBadge.uppercase(Locale.US)
            when (targetQuality.uppercase(Locale.US)) {
                "4K", "2160P" -> when {
                    qTag.contains("4K") || qTag.contains("2160") -> {
                        score += 140
                        reasons.add("4K target match")
                    }
                    qTag.contains("1080") -> {
                        score += 60
                        reasons.add("1080p fallback")
                    }
                }
                "1080P" -> when {
                    qTag.contains("1080") || qTag.contains("FHD") -> {
                        score += 140
                        reasons.add("1080p match")
                    }
                    qTag.contains("720") -> {
                        score += 60
                        reasons.add("720p fallback")
                    }
                    qTag.contains("4K") || qTag.contains("2160") -> score += 25
                }
                "720P" -> when {
                    qTag.contains("720") || qTag.contains("HD") -> {
                        score += 140
                        reasons.add("720p match")
                    }
                    qTag.contains("1080") -> {
                        score += 55
                        reasons.add("1080p step-up")
                    }
                    qTag.contains("480") -> score += 35
                }
                "480P" -> when {
                    qTag.contains("480") || qTag.contains("SD") -> {
                        score += 140
                        reasons.add("480p match")
                    }
                    qTag.contains("720") -> score += 45
                }
                else -> score += 50
            }

            // 2. Target Size Window scoring (Movie vs Episode)
            val estBytes = extractStreamSizeBytes(st)
            if (estBytes > 0L) {
                when {
                    estBytes < 30_000_000L -> {
                        score -= 220
                        reasons.add("${formatReadableBytes(estBytes)} too small")
                    }
                    !isSeries && estBytes < MOVIE_LOWER_QUALITY_FLOOR_BYTES -> {
                        score -= 120
                        reasons.add("${formatReadableBytes(estBytes)} below 500 MB floor")
                    }
                    estBytes in window.minBytes..window.maxBytes -> {
                        val distRatio = abs(estBytes - window.sweetSpotBytes).toDouble() / window.sweetSpotBytes.coerceAtLeast(1L)
                        val closenessBonus = ((1.0 - distRatio.coerceAtMost(1.0)) * 30.0).roundToInt()
                        score += 110 + closenessBonus
                        reasons.add("${formatReadableBytes(estBytes)} in ideal ${if (isSeries) "episode" else "movie"} range")
                    }
                    estBytes > window.maxBytes * 2L -> {
                        score -= 80
                        reasons.add("${formatReadableBytes(estBytes)} oversized")
                    }
                    estBytes > window.maxBytes -> {
                        score -= 30
                        reasons.add("${formatReadableBytes(estBytes)} above target")
                    }
                    else -> {
                        score -= 20
                        reasons.add("${formatReadableBytes(estBytes)} below target")
                    }
                }
            } else {
                reasons.add("size unknown")
            }

            // 3. Language scoring
            val hasHindi = st.audioLangs.any { it.contains("Hindi", true) || it.contains("hin", true) } ||
                st.languageLabel.contains("Hindi", true) || st.isDubbed || st.isDualAudio
            val hasEnglish = st.audioLangs.any { it.contains("English", true) || it.contains("eng", true) } ||
                st.languageLabel.contains("English", true)
            val isDual = st.isDualAudio || st.isMultiAudio || (hasHindi && hasEnglish)

            when (targetLanguage.uppercase(Locale.US)) {
                "HINDI" -> if (hasHindi) {
                    score += 150
                    reasons.add("Hindi audio")
                }
                "ENGLISH" -> if (hasEnglish) {
                    score += 150
                    reasons.add("English audio")
                }
                "BOTH" -> if (isDual) {
                    score += 180
                    reasons.add("Dual/Multi audio")
                } else if (hasHindi || hasEnglish) {
                    score += 90
                }
                else -> score += 50
            }

            // 4. Reliability & Server Type
            if (st.isCustomFtp || st.isEmby) {
                score += 75
                reasons.add(st.serverLabel.ifBlank { "LAN/Emby" })
            } else if (st.isDirect) {
                score += 35
            }
            if (st.addonId.contains("moviebox", true) || st.addonId.contains("dramachi", true)) {
                score += 25
            }

            // 5. Release group consistency across a season
            val group = extractReleaseGroup(st)
            if (!preferredGroup.isNullOrBlank() &&
                (group.equals(preferredGroup, ignoreCase = true) || st.addonId.equals(preferredGroup, ignoreCase = true))
            ) {
                score += 95
                reasons.add("group [$preferredGroup]")
            }

            if (isDirtyFallback) {
                reasons.add("CAM/HardSub fallback")
            } else {
                reasons.add("Clean source")
            }

            return AutoPickResult(
                stream = st,
                score = score,
                estimatedBytes = estBytes,
                reason = reasons.distinct().joinToString(" • "),
                isDirtyFallback = isDirtyFallback,
                releaseGroup = group,
            )
        }

        return candidatePool.map(::scoreCandidate).maxByOrNull { it.score }
    }

    suspend fun pickBestSourceWithSizeFallback(
        streams: List<ResolvedStream>,
        targetQuality: String = "1080p",
        targetLanguage: String = "Both",
        isSeries: Boolean = false,
        preferredGroup: String? = null,
    ): AutoPickResult? = withContext(Dispatchers.IO) {
        val downloadable = streams.filter {
            it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls && it.playableUrl.startsWith("http", ignoreCase = true)
        }
        if (downloadable.isEmpty()) return@withContext null

        val enriched = coroutineScope {
            var probesUsed = 0
            downloadable.map { st ->
                val known = extractStreamSizeBytes(st)
                if (known > 0L || probesUsed >= 4) {
                    async { st }
                } else {
                    probesUsed++
                    async {
                        val probed = probeStreamContentLength(st.playableUrl, st.headers)
                        if (probed > 0L) st.copy(sizeBadge = formatReadableBytes(probed)) else st
                    }
                }
            }.awaitAll()
        }

        pickBestSourceDetailed(
            streams = enriched,
            targetQuality = targetQuality,
            targetLanguage = targetLanguage,
            isSeries = isSeries,
            preferredGroup = preferredGroup,
        )
    }

    fun pickSeasonConsistentSources(
        episodes: List<Episode>,
        streamsByEpisodeId: Map<String, List<ResolvedStream>>,
        targetQuality: String = "1080p",
        targetLanguage: String = "Both",
    ): Map<String, AutoPickResult> {
        if (episodes.isEmpty()) return emptyMap()

        // Count release group occurrences across episodes' clean candidates matching target quality first
        val groupEpisodeCoverage = linkedMapOf<String, MutableSet<String>>()
        val qUpper = targetQuality.uppercase(Locale.US)
        episodes.forEach { ep ->
            val epStreams = streamsByEpisodeId[ep.id].orEmpty()
                .filter { it.isPlayable && it.isDownloadable && !it.isEmbed && !it.isHls && !isDirtyStream(it) }
            val qualityMatched = epStreams.filter {
                val badge = it.qualityBadge.uppercase(Locale.US)
                badge.contains(qUpper.removeSuffix("P")) || qUpper == "AUTO"
            }.ifEmpty { epStreams }

            qualityMatched.forEach inner@{ st ->
                val group = extractReleaseGroup(st)?.trim()?.takeIf { it.isNotBlank() } ?: return@inner
                groupEpisodeCoverage.getOrPut(group.lowercase(Locale.US)) { linkedSetOf() }.add(ep.id)
            }
        }

        val dominantGroupKey = groupEpisodeCoverage.maxWithOrNull(
            compareBy<Map.Entry<String, MutableSet<String>>> { it.value.size }
        )?.key?.takeIf { (groupEpisodeCoverage[it]?.size ?: 0) >= 2 }

        val dominantGroupDisplay = if (dominantGroupKey != null) {
            episodes.asSequence()
                .flatMap { streamsByEpisodeId[it.id].orEmpty().asSequence() }
                .mapNotNull { extractReleaseGroup(it) }
                .firstOrNull { it.equals(dominantGroupKey, ignoreCase = true) }
                ?: dominantGroupKey
        } else {
            null
        }

        val result = linkedMapOf<String, AutoPickResult>()
        episodes.forEach { ep ->
            val list = streamsByEpisodeId[ep.id].orEmpty()
            val pick = pickBestSourceDetailed(
                streams = list,
                targetQuality = targetQuality,
                targetLanguage = targetLanguage,
                isSeries = true,
                preferredGroup = dominantGroupDisplay,
            )
            if (pick != null) {
                result[ep.id] = pick
            }
        }
        return result
    }
}

