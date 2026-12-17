package com.sakib.mymoviehouse.util

import java.net.URI
import java.util.Locale

/**
 * Pure JVM helper for normalizing poster, backdrop, still, and cast profile image URLs,
 * filtering known host placeholder/error images (e.g. Imgur's removed.png), and matching
 * platform brand results cleanly.
 */
object MediaImageUrl {

    const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p"
    const val SIZE_PROFILE = "w185"
    const val SIZE_POSTER = "w500"
    const val SIZE_BACKDROP = "w780"
    const val SIZE_STILL = "w300"

    private const val IMGUR_REMOVED_BYTES = 503L
    private const val IMGUR_REMOVED_WIDTH = 161
    private const val IMGUR_REMOVED_HEIGHT = 81

    private val INVALID_SENTINELS = setOf(
        "null",
        "undefined",
        "none",
        "n/a",
        "na",
        "about:blank",
        "false",
        "-",
    )

    // Matches bare TMDB image hashes like "/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg" or "4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg"
    private val TMDB_HASH_REGEX = Regex(
        pattern = "^/?[A-Za-z0-9]{15,}\\.(jpe?g|png|webp)(\\?.*)?$",
        option = RegexOption.IGNORE_CASE,
    )

    private val IMDB_V1_SUFFIX_REGEX = Regex(
        pattern = "\\._V1_.*\\.(jpe?g|png|webp)$",
        option = RegexOption.IGNORE_CASE,
    )

    private val NON_ALNUM_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")

    private val NAME_SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv", "v")

    fun normalizeCastPhoto(raw: String?, baseUrl: String? = null): String? =
        normalize(raw = raw, tmdbSize = SIZE_PROFILE, baseUrl = baseUrl, preferTmdbRelative = true)

    fun normalizePoster(raw: String?, baseUrl: String? = null): String? =
        normalize(raw = raw, tmdbSize = SIZE_POSTER, baseUrl = baseUrl, preferTmdbRelative = false)

    fun normalizeBackdrop(raw: String?, baseUrl: String? = null): String? =
        normalize(raw = raw, tmdbSize = SIZE_BACKDROP, baseUrl = baseUrl, preferTmdbRelative = false)

    fun normalizeStill(raw: String?, baseUrl: String? = null): String? =
        normalize(raw = raw, tmdbSize = SIZE_STILL, baseUrl = baseUrl, preferTmdbRelative = false)

    fun normalize(
        raw: String?,
        tmdbSize: String = SIZE_POSTER,
        baseUrl: String? = null,
        preferTmdbRelative: Boolean = false,
    ): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.lowercase(Locale.ROOT) in INVALID_SENTINELS) return null

        val size = tmdbSize.trim().trim('/').ifEmpty { SIZE_POSTER }
        val cleanBase = baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }

        val resolved = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("data:", ignoreCase = true) ||
                trimmed.startsWith("content:", ignoreCase = true) ||
                trimmed.startsWith("file:", ignoreCase = true) -> trimmed
            trimmed.startsWith("/data/") || trimmed.startsWith("/storage/") -> trimmed
            trimmed.startsWith("/t/p/", ignoreCase = true) -> "https://image.tmdb.org$trimmed"
            trimmed.startsWith("t/p/", ignoreCase = true) -> "https://image.tmdb.org/$trimmed"
            TMDB_HASH_REGEX.matches(trimmed) -> "$TMDB_IMAGE_BASE/$size/${trimmed.trimStart('/')}"
            trimmed.startsWith("/") -> {
                val isSingleSegmentFile = trimmed.indexOf('/', startIndex = 1) < 0 && trimmed.contains('.')
                when {
                    cleanBase != null && !isTmdbBaseUrl(cleanBase) && !(preferTmdbRelative && isSingleSegmentFile) ->
                        "$cleanBase$trimmed"
                    isSingleSegmentFile -> "$TMDB_IMAGE_BASE/$size/${trimmed.trimStart('/')}"
                    cleanBase != null -> "$cleanBase$trimmed"
                    else -> return null
                }
            }
            preferTmdbRelative && !trimmed.contains('/') && !trimmed.contains(':') && trimmed.contains('.') ->
                "$TMDB_IMAGE_BASE/$size/$trimmed"
            cleanBase != null && !trimmed.contains("://") && !trimmed.contains(':') ->
                "$cleanBase/$trimmed"
            else -> return null
        }

        return if (isKnownPlaceholderUrl(resolved)) null else resolved
    }

    fun isKnownPlaceholderUrl(url: String?): Boolean {
        val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return false

        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val path = uri.path?.lowercase(Locale.ROOT).orEmpty()

        if (path.endsWith("/null") || path.endsWith("/undefined") || path.endsWith("/none")) {
            return true
        }
        if (isImgurHost(host)) {
            if (path.isEmpty() || path == "/" ||
                path == "/removed.png" || path == "/removed.jpg" ||
                path == "/404.png" || path == "/404.jpg"
            ) {
                return true
            }
        }
        return false
    }

    fun isKnownPlaceholderResponse(
        finalUrl: String,
        contentType: String?,
        contentLength: Long,
    ): Boolean {
        if (isKnownPlaceholderUrl(finalUrl)) return true
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (mime.startsWith("text/html") || mime.startsWith("application/xhtml")) return true
        val host = extractHost(finalUrl)
        if (isImgurHost(host) && contentLength == IMGUR_REMOVED_BYTES) return true
        return false
    }

    fun isImgurRemovedDimensions(url: String?, width: Int, height: Int): Boolean {
        val host = url?.let(::extractHost) ?: return false
        return isImgurHost(host) && width == IMGUR_REMOVED_WIDTH && height == IMGUR_REMOVED_HEIGHT
    }

    fun initialsForName(name: String?): String {
        val rawParts = name.orEmpty()
            .trim()
            .split(NON_ALNUM_SPLIT_REGEX)
            .filter { it.isNotEmpty() }
        val parts = if (rawParts.size > 2) {
            rawParts.dropLastWhile { it.lowercase(Locale.ROOT) in NAME_SUFFIXES }
                .ifEmpty { rawParts }
        } else {
            rawParts
        }
        return when (parts.size) {
            0 -> "?"
            1 -> parts[0].take(2).uppercase(Locale.ROOT)
            else -> "${parts.first().first()}${parts.last().first()}".uppercase(Locale.ROOT)
        }
    }

    fun resizeImdbImageUrl(url: String?, maxWidthPx: Int = 240): String? {
        val normalized = normalizeCastPhoto(url) ?: return null
        val host = extractHost(normalized)
        val isImdbCdn = host.contains("media-amazon.com") || host.contains("imdb.com")
        if (!isImdbCdn || !normalized.contains("._V1_", ignoreCase = true)) return normalized
        val width = maxWidthPx.coerceIn(80, 1000)
        return normalized.replace(IMDB_V1_SUFFIX_REGEX, "._V1_UX${width}_.$1")
    }

    fun matchesPlatformBrand(
        title: String?,
        description: String?,
        genres: List<String>,
        addonName: String?,
        brandQueries: List<String>,
    ): Boolean {
        val cleanQueries = brandQueries
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.length >= 2 }
        if (cleanQueries.isEmpty()) return false

        val haystack = buildString {
            append(title.orEmpty()).append(' ')
            append(description.orEmpty()).append(' ')
            append(genres.joinToString(" ")).append(' ')
            append(addonName.orEmpty())
        }.lowercase(Locale.ROOT)

        if (haystack.isBlank()) return false

        return cleanQueries.any { query ->
            val escaped = Regex.escape(query)
            Regex("(?<![a-z0-9])$escaped(?![a-z0-9])").containsMatchIn(haystack)
        }
    }

    private fun isTmdbBaseUrl(baseUrl: String): Boolean {
        val host = extractHost(baseUrl)
        return host.contains("themoviedb.org") || host.contains("tmdb.org")
    }

    private fun isImgurHost(host: String): Boolean =
        host == "imgur.com" || host == "i.imgur.com" || host.endsWith(".imgur.com")

    private fun extractHost(url: String): String {
        return try {
            URI(url).host?.lowercase(Locale.ROOT).orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}
