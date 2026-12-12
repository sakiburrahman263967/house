package com.sakib.mymoviehouse.data.remote

import com.google.gson.Gson
import com.sakib.mymoviehouse.data.model.PlayableStream
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.StreamSourceType

data class ResolvedStream(
    val playableUrl: String,
    val rawUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val preferLibVlc: Boolean = false,
    val isHls: Boolean = false,
    val isEmbed: Boolean = false,
    val isCustomFtp: Boolean = false,
    val isEmby: Boolean = false,
    val isDirect: Boolean = false,
    val serverLabel: String = "",
    val addonLabel: String = "",
    val addonId: String = "",
    val qualityBadge: String = "HD",
    val sizeBadge: String? = null,
    val audioBadge: String? = null,
    val languageLabel: String = "Unknown",
    val audioLangs: List<String> = emptyList(),
    val isDualAudio: Boolean = false,
    val isMultiAudio: Boolean = false,
    val isDubbed: Boolean = false,
    val modeBadge: String = "Direct",
    val detailsLine: String = "",
    val isPlayable: Boolean = true,
    val isDownloadable: Boolean = true,
    val disabledReason: String? = null,
    val downloadDisabledReason: String? = null,
    val infoHash: String? = null,
    val ytId: String? = null,
    val copyableLink: String? = null,
    val fromStaleCache: Boolean = false,
    val bingeGroup: String? = null,
    val videoSizeBytes: Long = 0L,
) {
    val headersJson: String
        get() = if (headers.isEmpty()) "" else Gson().toJson(headers)
}

/**
 * Pure on-device stream resolver:
 * - Retains all inspectable sources (direct HTTP, Emby, Custom FTP, embeds, torrents/magnet, YouTube, external links)
 * - Flags playability & downloadability per source instead of silently discarding sources
 * - Parses quality, file size (including behaviorHints.videoSize), audio codecs & languages
 * - Preserves multi-addon entries rather than collapsing across addons
 */
object StreamUrlResolver {

    private val qualityRegex = Regex("(4K|2160p|1440p|1080p|720p|480p|360p|UHD|FHD|HD|SD)", RegexOption.IGNORE_CASE)
    private val sizeRegex = Regex("(\\d+(?:\\.\\d+)?\\s*(?:GB|MB|GiB|MiB))", RegexOption.IGNORE_CASE)
    private val vlcCodecRegex = Regex(
        "(\\.mkv(\\b|\\?)|\\.avi(\\b|\\?)|\\.ts(\\b|\\?)|\\.flv(\\b|\\?)|\\bac3\\b|\\be-?ac3\\b|\\bddp\\b|\\bdd\\+|\\bdts(-hd)?\\b|\\btruehd\\b|\\bhevc\\b|\\bh\\.?265\\b|\\bx265\\b|10bit)",
        RegexOption.IGNORE_CASE
    )
    private val audioTagRegex = Regex("(Atmos|DDP5\\.1|EAC3|AC3|DTS-HD|DTS|TrueHD|AAC|5\\.1|7\\.1)", RegexOption.IGNORE_CASE)

    private val langPatterns: List<Pair<String, Regex>> = listOf(
        "Bangla" to Regex("\\b(bangla|bengali|ben)\\b", RegexOption.IGNORE_CASE),
        "Hindi" to Regex("\\b(hindi|hin)\\b", RegexOption.IGNORE_CASE),
        "English" to Regex("\\b(english|eng)\\b", RegexOption.IGNORE_CASE),
        "Tamil" to Regex("\\b(tamil|tam)\\b", RegexOption.IGNORE_CASE),
        "Telugu" to Regex("\\b(telugu|tel)\\b", RegexOption.IGNORE_CASE),
        "Malayalam" to Regex("\\b(malayalam|mal)\\b", RegexOption.IGNORE_CASE),
        "Kannada" to Regex("\\b(kannada|kan)\\b", RegexOption.IGNORE_CASE),
        "Urdu" to Regex("\\b(urdu|urd)\\b", RegexOption.IGNORE_CASE),
        "Korean" to Regex("\\b(korean|kor)\\b", RegexOption.IGNORE_CASE),
        "Japanese" to Regex("\\b(japanese|jap|jpn)\\b", RegexOption.IGNORE_CASE),
        "Spanish" to Regex("\\b(spanish|spa|es)\\b", RegexOption.IGNORE_CASE),
        "French" to Regex("\\b(french|fre|fra)\\b", RegexOption.IGNORE_CASE),
        "German" to Regex("\\b(german|ger|deu)\\b", RegexOption.IGNORE_CASE),
        "Arabic" to Regex("\\b(arabic|ara)\\b", RegexOption.IGNORE_CASE),
    )

    private val embedHostHints = listOf(
        "/embed/", "embed.", "player.", "vidsrc", "autoembed", "2embed", "superembed",
        "moviesapi", "multiembed", "smashystream", "vidplay", "filemoon", "streamwish",
        "doodstream", "dood.", "voe.sx", "mixdrop", "streamtape", "upstream", "film1k.xyz",
        "lulustream", "vidhide", "dropload", "filelions", "vidmoly", "uqload",
        "streamsb", "sbplay", "hglink", "earnvids", "goodstream"
    )

    fun isInspectableStream(stream: Stream): Boolean {
        if (stream.externalUrl?.contains("donate", ignoreCase = true) == true) return false
        if (stream.name?.contains("support the project", ignoreCase = true) == true) return false
        val hasAnyLink = !stream.url.isNullOrBlank() ||
            !stream.rawUrl.isNullOrBlank() ||
            !stream.externalUrl.isNullOrBlank() ||
            !stream.infoHash.isNullOrBlank() ||
            !stream.ytId.isNullOrBlank()
        return hasAnyLink
    }

    fun isValidPlayableStream(stream: Stream): Boolean {
        val raw = stream.url?.takeIf { it.isNotBlank() }
            ?: stream.rawUrl?.takeIf { it.isNotBlank() }
            ?: stream.externalUrl?.takeIf { it.isNotBlank() }
            ?: return false

        if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) {
            return false
        }
        if (stream.isTorrent == true || !stream.infoHash.isNullOrBlank()) return false
        if (raw.startsWith("magnet:", ignoreCase = true)) return false
        if (stream.externalUrl?.contains("donate", ignoreCase = true) == true) return false
        if (stream.name?.contains("support the project", ignoreCase = true) == true) return false
        // BUG 4 FIX: Reject HTML page URLs (AzNude clip/movie pages, .html wrappers)
        // — these are web pages, not playable media files.
        val cleanPath = raw.substringBefore('?').substringBefore('#').lowercase()
        if (cleanPath.endsWith(".html") || cleanPath.endsWith(".htm")) {
            // Allow .html only if it's clearly a media playlist/embed, not a page wrapper
            if (!cleanPath.contains(".m3u8") && !cleanPath.contains("/embed/")) {
                return false
            }
        }
        if (cleanPath.contains("/view/clip/") || cleanPath.contains("/view/movie/") ||
            cleanPath.contains("/view/celeb/")
        ) {
            return false
        }
        return true
    }

    fun isCustomFtpSource(stream: Stream): Boolean {
        val addonId = stream.addonId.orEmpty()
        val addonName = stream.addonName.orEmpty()
        val serverName = stream.serverName.orEmpty()
        val name = stream.name.orEmpty()
        return addonId.startsWith("custom-ftp", ignoreCase = true) ||
            addonName.contains("custom ftp", ignoreCase = true) ||
            addonName.contains("bdix", ignoreCase = true) ||
            serverName.contains("ftp", ignoreCase = true) ||
            name.contains("[CustomFTP]", ignoreCase = true) ||
            name.contains("[BDIX FTP]", ignoreCase = true)
    }

    fun isEmbySource(stream: Stream): Boolean {
        val addonId = stream.addonId.orEmpty()
        val name = stream.name.orEmpty()
        val url = (stream.url ?: stream.rawUrl).orEmpty()
        return addonId.startsWith("emby-", ignoreCase = true) ||
            name.contains("[Emby]", ignoreCase = true) ||
            url.contains("/emby/Videos/", ignoreCase = true)
    }

    fun isEmbedUrl(url: String): Boolean {
        val lower = url.lowercase()
        val directExtRegex = Regex("\\.(mp4|m3u8|mkv|avi|webm)(?:$|\\?|#)", RegexOption.IGNORE_CASE)
        if (directExtRegex.containsMatchIn(lower) ||
            lower.contains("/emby/Videos/", ignoreCase = true) ||
            lower.contains("hakunaymatata.com", ignoreCase = true)
        ) {
            return false
        }
        val cleanPath = lower.substringBefore('?').substringBefore('#')
        if (cleanPath.endsWith(".html") || cleanPath.endsWith(".htm") || cleanPath.endsWith(".php")) {
            return true
        }
        return embedHostHints.any { lower.contains(it) }
    }

    fun resolve(stream: Stream): ResolvedStream? {
        if (!isInspectableStream(stream)) return null

        val rawCandidate = stream.url?.takeIf { it.isNotBlank() }?.trim()
            ?: stream.rawUrl?.takeIf { it.isNotBlank() }?.trim()
            ?: stream.externalUrl?.takeIf { it.isNotBlank() }?.trim()

        val hash = stream.infoHash?.trim()?.takeIf { it.isNotBlank() }
        val ytKey = stream.ytId?.trim()?.takeIf { it.isNotBlank() }

        val copyableLink = when {
            !rawCandidate.isNullOrBlank() -> rawCandidate
            hash != null -> {
                val dn = (stream.title ?: stream.name)?.lineSequence()?.firstOrNull()?.trim()?.take(80)
                val dnQuery = if (!dn.isNullOrBlank()) {
                    "&dn=${java.net.URLEncoder.encode(dn, "UTF-8")}"
                } else ""
                "magnet:?xt=urn:btih:$hash$dnQuery"
            }
            ytKey != null -> "https://www.youtube.com/watch?v=$ytKey"
            else -> return null
        }

        val isTorrent = stream.isTorrent == true || hash != null || copyableLink.startsWith("magnet:", ignoreCase = true)
        val isYoutube = !isTorrent && (
            ytKey != null ||
                copyableLink.contains("youtube.com/", ignoreCase = true) ||
                copyableLink.contains("youtu.be/", ignoreCase = true)
            )
        val isHttpUrl = copyableLink.startsWith("http://", ignoreCase = true) || copyableLink.startsWith("https://", ignoreCase = true)
        val isFtpUrl = copyableLink.startsWith("ftp://", ignoreCase = true)

        val isEmby = isEmbySource(stream)
        val isCustomFtp = isCustomFtpSource(stream) || isEmby || isFtpUrl
        val isExplicitDirectMedia = Regex("\\.(mp4|m3u8|mkv|avi|webm)(?:$|\\?|#)", RegexOption.IGNORE_CASE)
            .containsMatchIn(copyableLink)
        val hasEmbedTag = !isExplicitDirectMedia && (
            stream.serverName?.contains("Embed", ignoreCase = true) == true ||
                stream.name?.contains("Embed", ignoreCase = true) == true ||
                stream.title?.contains("may show ads", ignoreCase = true) == true
            )
        val isEmbed = !isTorrent && !isYoutube && !isCustomFtp && !isEmby && isHttpUrl && (
            isEmbedUrl(copyableLink) ||
                hasEmbedTag ||
                (stream.url.isNullOrBlank() && !stream.externalUrl.isNullOrBlank())
            )
        val isHls = !isTorrent && !isYoutube && !isEmbed && copyableLink.contains(".m3u8", ignoreCase = true)

        val isPlayable = !isTorrent && !isYoutube && (isHttpUrl || isFtpUrl)
        val isDownloadable = isPlayable && !isEmbed && !isHls && isHttpUrl
        val disabledReason = when {
            isTorrent -> "Torrent/Magnet — copy or open in torrent app"
            isYoutube -> "YouTube — copy or open externally"
            !isPlayable -> "External link — copy or open externally"
            else -> null
        }
        val downloadDisabledReason = when {
            !isPlayable -> disabledReason
            isEmbed -> "Embed webpage cannot be downloaded directly (may show ads)"
            isHls -> "HLS (.m3u8) stream cannot be direct-downloaded"
            !isHttpUrl -> "Only HTTP/HTTPS MP4 files support direct download"
            else -> null
        }

        val combinedText = listOfNotNull(
            stream.name,
            stream.title,
            stream.description,
            stream.language,
            stream.codec,
            stream.sound,
            stream.behaviorHints?.filename,
            stream.behaviorHints?.audioCodec,
            stream.behaviorHints?.audio,
            stream.behaviorHints?.audioCodecName,
            stream.rawUrl,
            copyableLink,
        ).joinToString(" ")

        val preferLibVlc = isPlayable && !isEmbed && !isHls && (
            isEmby ||
                isFtpUrl ||
                stream.behaviorHints?.notWebReady == true ||
                vlcCodecRegex.containsMatchIn(combinedText)
            )

        val isDirect = isPlayable && !isEmbed

        val parsedFirstLine = stream.name?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        val serverLabel = (stream.serverName?.takeIf { it.isNotBlank() }
            ?: parsedFirstLine
            ?: stream.addonName?.takeIf { it.isNotBlank() }
            ?: "Stream Source")
            .replace("[CloudStream]", "", ignoreCase = true)
            .replace("[CustomFTP]", "", ignoreCase = true)
            .replace("[BDIX FTP]", "", ignoreCase = true)
            .replace("[Emby]", "", ignoreCase = true)
            .trim()
            .ifBlank {
                when {
                    isEmby -> "Emby Server"
                    isCustomFtp -> "Custom FTP"
                    isTorrent -> "Torrent"
                    else -> "Direct Server"
                }
            }

        val addonLabel = stream.addonName?.takeIf { it.isNotBlank() }
            ?: stream.addonId?.takeIf { it.isNotBlank() }
            ?: serverLabel

        val qualityBadge = (stream.quality?.takeIf { it.isNotBlank() }
            ?: qualityRegex.find(combinedText)?.value
            ?: "HD").uppercase()

        val cleanedForSize = combinedText.replace(Regex("~?[\\d.]+\\s*Mbps", RegexOption.IGNORE_CASE), "")
        val sizeBadge = stream.size?.takeIf { it.isNotBlank() }
            ?: sizeRegex.find(cleanedForSize)?.value?.uppercase()
            ?: stream.behaviorHints?.videoSize?.takeIf { it > 0L }?.let { formatBytesBadge(it) }

        val audioBadge = stream.sound?.takeIf { it.isNotBlank() }
            ?: audioTagRegex.find(combinedText)?.value

        val detectedLangs = (stream.audioLangs + langPatterns.filter { it.second.containsMatchIn(combinedText) }.map { it.first }).distinct()
        val isDual = stream.isDual || Regex("\\b(dual\\s*audio|dual)\\b", RegexOption.IGNORE_CASE).containsMatchIn(combinedText) || detectedLangs.size >= 2
        val isMulti = stream.isMulti || Regex("\\b(multi\\s*audio|multi\\s*sub|multiaudio|multi)\\b", RegexOption.IGNORE_CASE).containsMatchIn(combinedText) || detectedLangs.size > 2
        val isDubbed = stream.isDubbed || Regex("\\b(dubbed|dub)\\b", RegexOption.IGNORE_CASE).containsMatchIn(combinedText)

        val languageLabel = stream.language?.takeIf { it.isNotBlank() } ?: when {
            isMulti -> "Multi Audio"
            isDual -> "Dual Audio"
            detectedLangs.isNotEmpty() -> detectedLangs.joinToString(", ")
            else -> "Audio: Unknown"
        }

        val modeBadge = when {
            isTorrent -> "Torrent"
            isYoutube -> "YouTube"
            !isPlayable -> "External"
            isEmby -> "Emby • VLC"
            isCustomFtp && preferLibVlc -> "FTP • VLC"
            isCustomFtp -> "Custom FTP"
            isEmbed -> "Embed"
            preferLibVlc -> "LibVLC HW"
            isHls -> "HLS"
            else -> "Direct"
        }

        val detailParts = buildList {
            stream.title?.lineSequence()?.map { it.trim() }?.filter { it.isNotBlank() }?.forEach { add(it) }
            stream.description?.takeIf { it.isNotBlank() }?.let { add(it.trim()) }
        }
        val detailsLine = detailParts.joinToString(" • ").ifBlank {
            stream.behaviorHints?.filename ?: copyableLink
        }

        return ResolvedStream(
            playableUrl = copyableLink,
            rawUrl = rawCandidate ?: copyableLink,
            headers = stream.behaviorHints?.proxyHeaders?.request.orEmpty(),
            preferLibVlc = preferLibVlc,
            isHls = isHls,
            isEmbed = isEmbed,
            isCustomFtp = isCustomFtp,
            isEmby = isEmby,
            isDirect = isDirect,
            serverLabel = serverLabel,
            addonLabel = addonLabel,
            addonId = stream.addonId.orEmpty().ifBlank { serverLabel.lowercase() },
            qualityBadge = qualityBadge,
            sizeBadge = sizeBadge,
            audioBadge = audioBadge,
            languageLabel = languageLabel,
            audioLangs = detectedLangs,
            isDualAudio = isDual,
            isMultiAudio = isMulti,
            isDubbed = isDubbed,
            modeBadge = modeBadge,
            detailsLine = detailsLine,
            isPlayable = isPlayable,
            isDownloadable = isDownloadable,
            disabledReason = disabledReason,
            downloadDisabledReason = downloadDisabledReason,
            infoHash = hash,
            ytId = ytKey,
            copyableLink = copyableLink,
            fromStaleCache = stream.fromStaleCache,
            bingeGroup = stream.behaviorHints?.bingeGroup,
            videoSizeBytes = stream.videoSizeBytes(),
        )
    }

    fun fromPlayable(p: PlayableStream): ResolvedStream {
        val isEmby = p.sourceType == StreamSourceType.EMBY_SERVER
        val isFtp = p.sourceType == StreamSourceType.CUSTOM_FTP || p.sourceType == StreamSourceType.BDIX_FTP || isEmby
        val isHttp = p.url.startsWith("http://", ignoreCase = true) || p.url.startsWith("https://", ignoreCase = true)
        return ResolvedStream(
            playableUrl = p.url,
            rawUrl = p.url,
            headers = p.headers,
            preferLibVlc = p.preferLibVlc,
            isHls = p.isHls,
            isEmbed = false,
            isCustomFtp = isFtp,
            isEmby = isEmby,
            isDirect = true,
            serverLabel = p.serverLabel,
            addonLabel = p.serverLabel,
            addonId = p.serverLabel.lowercase(),
            qualityBadge = p.qualityBadge,
            sizeBadge = p.sizeBadge,
            audioBadge = p.audioBadge,
            modeBadge = if (p.preferLibVlc) "LibVLC HW" else if (p.isHls) "HLS" else "Direct",
            detailsLine = p.detailsLine,
            isPlayable = true,
            isDownloadable = !p.isHls && isHttp,
            copyableLink = p.url,
        )
    }

    /** Sort order: Playable (Emby & Custom FTP > Direct MP4 > HLS > Embed) > Info/Copy-only sources. */
    fun sortStreams(list: List<ResolvedStream>): List<ResolvedStream> {
        return list.distinctBy { dedupKey(it) }.sortedWith(
            compareByDescending<ResolvedStream> { it.isPlayable }
                .thenBy { it.isEmbed }
                .thenBy { it.isHls }
                .thenByDescending { it.isCustomFtp || it.isEmby }
                .thenByDescending { it.addonId == "moviebox-tui" || it.addonId == "dramachi" }
                .thenByDescending { it.isDirect }
                .thenByDescending { resolutionRank(it.qualityBadge) }
        )
    }

    /**
     * Strict sort for Resource/Streams Box:
     * 1. Selected first
     * 2. Playable sources above non-playable info/magnet rows
     * 3. Transport order: Direct first > HLS second > Embed third
     * 4. Quality (High to Low: 4K > 1080p > 720p > SD)
     * 5. Size (Largest to Smallest)
     * 6. Reliable local/direct sources
     */
    fun sortStreamsForResourceBox(
        list: List<ResolvedStream>,
        selectedUrl: String? = null,
    ): List<ResolvedStream> {
        return list.distinctBy { dedupKey(it) }.sortedWith(
            compareByDescending<ResolvedStream> { selectedUrl != null && it.playableUrl == selectedUrl }
                .thenByDescending { it.isPlayable }
                .thenBy { it.isEmbed }
                .thenBy { it.isHls }
                .thenByDescending { it.isCustomFtp || it.isEmby }
                .thenBy {
                    val host = com.sakib.mymoviehouse.playback.FastStartPicker.extractHost(it.playableUrl)
                    com.sakib.mymoviehouse.playback.HostLatencyTracker.medianTtffMs(host) ?: Long.MAX_VALUE
                }
                .thenByDescending { resolutionRank(it.qualityBadge) }
                .thenBy {
                    val bytes = parseSizeBytes(it.sizeBadge)
                    if (bytes <= 0L) Long.MAX_VALUE else bytes
                }
        )
    }

    private fun dedupKey(it: ResolvedStream): String {
        val link = it.copyableLink ?: it.playableUrl
        return "${it.addonId.lowercase()}|$link|${it.infoHash.orEmpty()}|${it.ytId.orEmpty()}"
    }

    private fun formatBytesBadge(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) {
            String.format(java.util.Locale.US, "%.2f GB", gb)
        } else {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(java.util.Locale.US, "%.0f MB", mb)
        }
    }

    fun parseSizeBytes(sizeBadge: String?): Long {
        if (sizeBadge.isNullOrBlank()) return 0L
        val clean = sizeBadge.trim().uppercase()
        val num = clean.replace(Regex("[^0-9.]"), "").toDoubleOrNull() ?: return 0L
        return when {
            clean.contains("GB") -> (num * 1024.0 * 1024.0 * 1024.0).toLong()
            clean.contains("MB") -> (num * 1024.0 * 1024.0).toLong()
            clean.contains("KB") -> (num * 1024.0).toLong()
            else -> num.toLong()
        }
    }

    private fun resolutionRank(quality: String): Int = when {
        quality.contains("4K") || quality.contains("2160") -> 2160
        quality.contains("1440") || quality.contains("2K") -> 1440
        quality.contains("1080") || quality.contains("FHD") -> 1080
        quality.contains("720") -> 720
        quality.contains("480") -> 480
        else -> 360
    }
}
