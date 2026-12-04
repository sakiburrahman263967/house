@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package com.lagradost.cloudstream3.utils

import com.lagradost.cloudstream3.SubtitleFile
import com.sakib.mymoviehouse.data.remote.CloudstreamWebViewExtractor

enum class Qualities(val value: Int) {
    Unknown(400),
    P360(360),
    P480(480),
    P720(720),
    P1080(1080),
    P1440(1440),
    P2160(2160),
}

enum class ExtractorLinkType {
    VIDEO,
    M3U8,
    DASH,
}

data class ExtractorLink(
    val source: String = "",
    val name: String = "",
    val url: String = "",
    val referer: String = "",
    val quality: Int = Qualities.Unknown.value,
    val isM3u8: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val type: ExtractorLinkType = if (isM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO,
)

abstract class ExtractorApi {
    open val name: String = "Extractor"
    open val mainUrl: String = ""
    open val requiresReferer: Boolean = false

    open suspend fun getUrl(
        url: String,
        referer: String? = null,
        subtitleCallback: (SubtitleFile) -> Unit = {},
        callback: (ExtractorLink) -> Unit = {},
    ) {
        val sniffed = CloudstreamWebViewExtractor.extractVideoLinks(url, referer)
        sniffed.forEach { link ->
            callback(
                ExtractorLink(
                    source = name,
                    name = name,
                    url = link.url,
                    referer = link.referer ?: referer.orEmpty(),
                    quality = Qualities.P1080.value,
                    isM3u8 = link.url.contains(".m3u8", ignoreCase = true),
                    headers = link.headers,
                )
            )
        }
    }
}

fun getQualityFromName(qualityName: String?): Int {
    val q = qualityName.orEmpty().lowercase()
    return when {
        q.contains("2160") || q.contains("4k") -> Qualities.P2160.value
        q.contains("1440") -> Qualities.P1440.value
        q.contains("1080") -> Qualities.P1080.value
        q.contains("720") -> Qualities.P720.value
        q.contains("480") -> Qualities.P480.value
        q.contains("360") -> Qualities.P360.value
        else -> Qualities.Unknown.value
    }
}

fun fixUrl(url: String, domain: String): String {
    if (url.startsWith("http://", true) || url.startsWith("https://", true)) return url
    if (url.startsWith("//")) return "https:$url"
    val cleanDomain = domain.trimEnd('/')
    val cleanPath = if (url.startsWith("/")) url else "/$url"
    return "$cleanDomain$cleanPath"
}

suspend fun loadExtractor(
    url: String,
    referer: String? = null,
    subtitleCallback: (SubtitleFile) -> Unit,
    callback: (ExtractorLink) -> Unit,
): Boolean {
    if (url.contains(".m3u8", true) || url.contains(".mp4", true) || url.contains(".mkv", true)) {
        callback(
            ExtractorLink(
                source = "Direct",
                name = "Direct Stream",
                url = url,
                referer = referer.orEmpty(),
                quality = Qualities.P1080.value,
                isM3u8 = url.contains(".m3u8", true),
            )
        )
        return true
    }

    val sniffed = CloudstreamWebViewExtractor.extractVideoLinks(url, referer)
    sniffed.forEach { hit ->
        callback(
            ExtractorLink(
                source = "WebView Extractor",
                name = "Extracted Stream",
                url = hit.url,
                referer = hit.referer ?: referer.orEmpty(),
                quality = Qualities.P1080.value,
                isM3u8 = hit.url.contains(".m3u8", true),
                headers = hit.headers,
            )
        )
    }
    return sniffed.isNotEmpty()
}
