package com.sakib.mymoviehouse.download

import org.jsoup.Jsoup
import java.net.URI
import java.util.Locale

/**
 * Single-hop HTML page media URL extractor used when a download link returns text/html
 * instead of direct binary media.
 */
object HtmlMediaExtractor {

    private val MEDIA_URL_REGEX = Regex(
        """(https?:)?//[^\s"'<>\\]+\.(?:mp4|mkv|webm|mov|ts|m3u8)(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE,
    )

    private val QUOTED_SOURCE_REGEX = Regex(
        """["'](?:file|src|url|videoUrl|streamUrl|mp4|hls)["']\s*:\s*["']((?:https?:)?//[^\s"'<>\\]+)["']""",
        RegexOption.IGNORE_CASE,
    )

    fun extractDirectMediaUrl(html: String, baseUrl: String): String? {
        if (html.isBlank()) return null

        val doc = runCatching { Jsoup.parse(html, baseUrl) }.getOrNull()
        val candidates = linkedSetOf<String>()

        if (doc != null) {
            doc.select("video[src], video source[src], source[src]").forEach { el ->
                val raw = el.attr("abs:src").ifBlank { el.attr("src") }
                resolveCandidate(raw, baseUrl)?.let { candidates.add(it) }
            }
            doc.select("meta[property=og:video], meta[property=og:video:secure_url], meta[name=twitter:player:stream]").forEach { el ->
                val raw = el.attr("content")
                resolveCandidate(raw, baseUrl)?.let { candidates.add(it) }
            }
            doc.select("a[href]").forEach { el ->
                val raw = el.attr("abs:href").ifBlank { el.attr("href") }
                if (looksLikeVideoPath(raw)) {
                    resolveCandidate(raw, baseUrl)?.let { candidates.add(it) }
                }
            }
        }

        MEDIA_URL_REGEX.findAll(html).forEach { m ->
            resolveCandidate(m.value, baseUrl)?.let { candidates.add(it) }
        }
        QUOTED_SOURCE_REGEX.findAll(html).forEach { m ->
            resolveCandidate(m.groupValues[1], baseUrl)?.let { candidates.add(it) }
        }

        val cleaned = candidates
            .map { it.trim().replace("\\/", "/") }
            .filter { isUsefulMediaUrl(it) }

        // Prefer progressive containers (.mp4/.mkv/.webm/.mov) before HLS (.m3u8)
        return cleaned.firstOrNull { !it.contains(".m3u8", ignoreCase = true) }
            ?: cleaned.firstOrNull()
    }

    private fun resolveCandidate(raw: String, baseUrl: String): String? {
        val clean = raw.trim().replace("\\/", "/")
        if (clean.isBlank()) return null
        val resolved = when {
            clean.startsWith("//") -> {
                val scheme = runCatching { URI(baseUrl).scheme }.getOrNull() ?: "https"
                "$scheme:$clean"
            }
            clean.startsWith("http://", true) || clean.startsWith("https://", true) -> clean
            else -> runCatching { URI(baseUrl).resolve(clean).toString() }.getOrNull() ?: return null
        }
        return resolved.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    private fun looksLikeVideoPath(url: String): Boolean {
        val lower = url.substringBefore("?").substringBefore("#").lowercase(Locale.US)
        return lower.endsWith(".mp4") ||
            lower.endsWith(".mkv") ||
            lower.endsWith(".webm") ||
            lower.endsWith(".mov") ||
            lower.endsWith(".ts") ||
            lower.endsWith(".m3u8")
    }

    private fun isUsefulMediaUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        if (lower.endsWith(".js") || lower.endsWith(".css") || lower.endsWith(".html") || lower.endsWith(".php")) {
            return false
        }
        if (lower.contains("doubleclick") || lower.contains("googlesyndication")) {
            return false
        }
        return looksLikeVideoPath(url) || lower.contains("/video") || lower.contains("mime=video")
    }
}
