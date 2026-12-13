package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.PlayableStream
import com.sakib.mymoviehouse.data.model.StreamSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Native Kotlin HTML directory listing parser powered by Jsoup.
 * Scans Apache/Nginx "Index of /" and h5ai Custom FTP servers locally on the Android device.
 */
class FtpDirectoryScanner {

    private val mediaExtRegex = Regex("\\.(mp4|mkv|avi|ts|mov|webm)(\\?[^\"'<>\\s]*)?$", RegexOption.IGNORE_CASE)
    private val qualityRegex = Regex("(4K|2160p|1440p|1080p|720p|480p|HD|SD)", RegexOption.IGNORE_CASE)
    private val sizeRegex = Regex("(\\d+(?:\\.\\d+)?\\s*(?:GB|MB|GiB|MiB))", RegexOption.IGNORE_CASE)
    private val audioRegex = Regex("(Atmos|DDP5\\.1|EAC3|AC3|DTS-HD|DTS|TrueHD|AAC|5\\.1|7\\.1|Dual Audio)", RegexOption.IGNORE_CASE)

    suspend fun searchServersForTitle(
        servers: List<String>,
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int = 1,
        episode: Int = 1,
        onServerDone: (serverUrl: String, found: List<PlayableStream>) -> Unit = { _, _ -> },
    ): List<PlayableStream> = coroutineScope {
        servers.map { serverUrl ->
            async {
                val streams = scanServerRecursively(
                    baseUrl = serverUrl,
                    title = title,
                    year = year,
                    isSeries = isSeries,
                    season = season,
                    episode = episode,
                )
                onServerDone(serverUrl, streams)
                streams
            }
        }.awaitAll().flatten().distinctBy { it.url }
    }

    private suspend fun scanServerRecursively(
        baseUrl: String,
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<PlayableStream> {
        val rootHtml = try {
            HttpClients.getString(baseUrl, useFastLan = true)
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val rootParsed = parseDirectoryHtml(rootHtml, baseUrl)
        val collected = mutableListOf<PlayableStream>()

        // 1. Direct media files in root matching title (or all direct files if root only lists media)
        val matchedFiles = rootParsed.mediaFiles.filter { isTitleMatch(it.label, title, year) }
        collected.addAll(matchedFiles.map { toPlayableStream(it.url, it.label, it.contextText, baseUrl) })

        // 2. Follow matching folders (or common Movies/Series category folders) up to depth 2
        val candidateFolders = rootParsed.folders.filter { folder ->
            isTitleMatch(folder.label, title, year) || isCategoryFolder(folder.label, isSeries)
        }.take(6)

        for (folder in candidateFolders) {
            val subHtml = try {
                HttpClients.getString(folder.url, useFastLan = true)
            } catch (_: Exception) {
                null
            } ?: continue

            val subParsed = parseDirectoryHtml(subHtml, folder.url)
            val titleMatchedInSub = subParsed.mediaFiles.filter { file ->
                val matchesTitle = isTitleMatch(folder.label, title, year) || isTitleMatch(file.label, title, year)
                val matchesEpisode = !isSeries || matchesSeasonEpisode(file.label, season, episode)
                matchesTitle && matchesEpisode
            }
            collected.addAll(
                titleMatchedInSub.map { toPlayableStream(it.url, it.label, it.contextText, baseUrl) }
            )

            // Depth 2: e.g. Category -> Show/Movie -> Season X -> Episode
            val nestedFolders = subParsed.folders.filter { subFolder ->
                isTitleMatch(subFolder.label, title, year) ||
                    (isSeries && matchesSeasonFolder(subFolder.label, season))
            }.take(4)

            for (nested in nestedFolders) {
                val deepHtml = try {
                    HttpClients.getString(nested.url, useFastLan = true)
                } catch (_: Exception) {
                    null
                } ?: continue
                val deepParsed = parseDirectoryHtml(deepHtml, nested.url)
                deepParsed.mediaFiles
                    .filter { !isSeries || matchesSeasonEpisode(it.label, season, episode) }
                    .forEach { file ->
                        collected.add(toPlayableStream(file.url, file.label, file.contextText, baseUrl))
                    }
            }
        }

        return collected.distinctBy { it.url }
    }

    private data class DirLink(val label: String, val url: String, val contextText: String)
    private data class ParsedDir(val mediaFiles: List<DirLink>, val folders: List<DirLink>)

    private suspend fun parseDirectoryHtml(html: String, baseUrl: String): ParsedDir = withContext(Dispatchers.Default) {
        val doc = Jsoup.parse(html, baseUrl)
        val mediaFiles = mutableListOf<DirLink>()
        val folders = mutableListOf<DirLink>()

        val parentUri = try { URI(baseUrl) } catch (_: Exception) { null }

        for (anchor in doc.select("a[href]")) {
            val rawHref = anchor.attr("href").trim()
            if (rawHref.isEmpty() || rawHref == "../" || rawHref == "/" || rawHref.startsWith("?") || rawHref.startsWith("#")) {
                continue
            }

            val absUrl = anchor.absUrl("href").takeIf { it.startsWith("http", ignoreCase = true) }
                ?: continue

            // Avoid navigating upward out of base directory
            if (parentUri != null) {
                val childUri = try { URI(absUrl) } catch (_: Exception) { null }
                if (childUri != null && childUri.host == parentUri.host &&
                    absUrl.length < baseUrl.length && baseUrl.startsWith(absUrl)
                ) {
                    continue
                }
            }

            val cleanPath = absUrl.substringBefore("#").substringBefore("?")
            val decodedLastSegment = try {
                URLDecoder.decode(cleanPath.trimEnd('/').substringAfterLast('/'), StandardCharsets.UTF_8.name())
            } catch (_: Exception) {
                cleanPath.trimEnd('/').substringAfterLast('/')
            }
            val label = anchor.text().trim().takeIf { it.isNotBlank() && !it.equals("Parent Directory", true) }
                ?: decodedLastSegment
            val contextText = anchor.parent()?.text()?.trim().orEmpty()

            if (mediaExtRegex.containsMatchIn(cleanPath) || mediaExtRegex.containsMatchIn(absUrl)) {
                mediaFiles.add(DirLink(label = label, url = absUrl, contextText = contextText))
            } else if (rawHref.endsWith("/")) {
                folders.add(DirLink(label = label, url = absUrl, contextText = contextText))
            }
        }

        ParsedDir(mediaFiles = mediaFiles, folders = folders)
    }

    private fun toPlayableStream(
        url: String,
        label: String,
        contextText: String,
        serverBaseUrl: String,
    ): PlayableStream {
        val combined = "$label $contextText $url"
        val host = try { URI(serverBaseUrl).host ?: serverBaseUrl } catch (_: Exception) { serverBaseUrl }
        val quality = qualityRegex.find(combined)?.value?.uppercase() ?: "HD"
        val size = sizeRegex.find(combined)?.value?.uppercase()
        val audio = audioRegex.find(combined)?.value
        val isMkvOrLegacy = url.contains(".mkv", ignoreCase = true) ||
            url.contains(".avi", ignoreCase = true) ||
            url.contains(".ts", ignoreCase = true)

        return PlayableStream(
            url = url,
            headers = emptyMap(),
            preferMpv = isMkvOrLegacy || audio != null,
            isHls = url.contains(".m3u8", ignoreCase = true),
            serverLabel = "FTP • $host",
            qualityBadge = quality,
            sizeBadge = size,
            audioBadge = audio,
            detailsLine = label,
            sourceType = StreamSourceType.CUSTOM_FTP,
        )
    }

    private fun normalize(input: String): String =
        input.lowercase()
            .replace(Regex("[^a-z0-9]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun isTitleMatch(candidate: String, targetTitle: String, targetYear: String?): Boolean {
        val candNorm = normalize(candidate).replace(Regex("^[\\d\\s._-]+"), "").trim()
        val targNorm = normalize(targetTitle)
        if (candNorm.isBlank() || targNorm.isBlank()) return false

        val matchesName = candNorm == targNorm ||
            candNorm.startsWith("$targNorm ") ||
            candNorm.contains(" $targNorm ") ||
            candNorm.endsWith(" $targNorm") ||
            (targNorm.length >= 5 && candNorm.contains(targNorm))

        if (!matchesName) return false

        if (!targetYear.isNullOrBlank()) {
            val yearInCand = Regex("\\b(19\\d\\d|20\\d\\d)\\b").find(candNorm)?.groupValues?.get(1)?.toIntOrNull()
            val targetY = targetYear.toIntOrNull()
            if (yearInCand != null && targetY != null && kotlin.math.abs(yearInCand - targetY) > 1) {
                return false
            }
        }
        return true
    }

    private fun isCategoryFolder(folderName: String, isSeries: Boolean): Boolean {
        val lower = folderName.lowercase()
        return if (isSeries) {
            lower.contains("series") || lower.contains("tv") || lower.contains("show") || lower.contains("anime")
        } else {
            lower.contains("movie") || lower.contains("film") || lower.contains("english") || lower.contains("hindi")
        }
    }

    private fun matchesSeasonFolder(folderName: String, season: Int): Boolean {
        val m = Regex("(?:season|s)\\s*0?(\\d+)", RegexOption.IGNORE_CASE).find(folderName)
        return m?.groupValues?.get(1)?.toIntOrNull() == season
    }

    private fun matchesSeasonEpisode(fileName: String, season: Int, episode: Int): Boolean {
        val seMatch = Regex("s0?(\\d+)[ ._-]*e0?(\\d+)", RegexOption.IGNORE_CASE).find(fileName)
        if (seMatch != null) {
            val s = seMatch.groupValues[1].toIntOrNull()
            val e = seMatch.groupValues[2].toIntOrNull()
            return s == season && e == episode
        }
        val epMatch = Regex("(?:episode|ep|e)\\s*0?(\\d+)", RegexOption.IGNORE_CASE).find(fileName)
        return epMatch?.groupValues?.get(1)?.toIntOrNull() == episode
    }
}
