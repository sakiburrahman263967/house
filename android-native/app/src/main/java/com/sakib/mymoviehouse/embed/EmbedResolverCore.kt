package com.sakib.mymoviehouse.embed

import java.net.URL

enum class MediaKind { MP4, MKV, HLS, DASH }
data class ResolvedMedia(val mediaUrl: String, val kind: MediaKind, val headers: Map<String, String>, val qualityHint: String? = null, val ttlMs: Long = 600_000)
sealed class ResolveFailure(val reason: String) {
    data object Timeout : ResolveFailure("Timed out while resolving media")
    data object CaptchaOrBotCheck : ResolveFailure("The site requires a manual captcha or bot check")
    data object Drm : ResolveFailure("The stream is DRM-protected")
    data object BlobOnly : ResolveFailure("The site exposed only a blob stream")
    data object NoMediaFound : ResolveFailure("No media stream was found")
    data object NetworkError : ResolveFailure("Network connection failed")
    data object Blocked : ResolveFailure("The request was blocked")
}
sealed interface ResolveResult {
    data class Success(val media: ResolvedMedia) : ResolveResult
    data class Failure(val failure: ResolveFailure) : ResolveResult
}

internal enum class CaptureSignal { MEDIA, DRM, CAPTCHA, BLOB, TIMEOUT, NETWORK, NONE }
internal fun failureFor(signal: CaptureSignal): ResolveFailure? = when (signal) {
    CaptureSignal.DRM -> ResolveFailure.Drm
    CaptureSignal.CAPTCHA -> ResolveFailure.CaptchaOrBotCheck
    CaptureSignal.BLOB -> ResolveFailure.BlobOnly
    CaptureSignal.TIMEOUT -> ResolveFailure.Timeout
    CaptureSignal.NETWORK -> ResolveFailure.NetworkError
    CaptureSignal.NONE -> ResolveFailure.NoMediaFound
    CaptureSignal.MEDIA -> null
}
internal fun classifyMedia(url: String, contentType: String = ""): MediaKind? {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    val type = contentType.lowercase()
    return when {
        path.endsWith(".m3u8") || "mpegurl" in type -> MediaKind.HLS
        path.endsWith(".mpd") || "dash+xml" in type -> MediaKind.DASH
        path.endsWith(".mkv") -> MediaKind.MKV
        path.endsWith(".mp4") || "video/" in type -> MediaKind.MP4
        else -> null
    }
}
internal fun normalizedCacheKey(url: String): String = runCatching {
    val u = URL(url)
    val q = u.query.orEmpty().split('&').filterNot {
        it.substringBefore('=').lowercase() in setOf("token", "expires", "expiry", "exp", "signature")
    }.sorted().joinToString("&")
    "${u.protocol}://${u.host}${if (u.port == -1) "" else ":${u.port}"}${u.path}" + if (q.isEmpty()) "" else "?$q"
}.getOrDefault(url)

internal class ResolverCache(private val now: () -> Long = System::currentTimeMillis) {
    private val entries = mutableMapOf<String, Pair<Long, ResolvedMedia>>()
    @Synchronized fun get(url: String): ResolvedMedia? = entries[normalizedCacheKey(url)]?.takeIf { it.first > now() }?.second
    @Synchronized fun put(url: String, media: ResolvedMedia) { entries[normalizedCacheKey(url)] = now() + media.ttlMs to media }
    @Synchronized fun invalidate(url: String, status: Int) { if (status == 403 || status == 410) entries.remove(normalizedCacheKey(url)) }
}

internal suspend fun resolveStages(
    direct: suspend () -> ResolvedMedia?,
    html: suspend () -> ResolvedMedia?,
    webview: suspend () -> ResolvedMedia?,
): ResolvedMedia? = direct() ?: html() ?: webview()
