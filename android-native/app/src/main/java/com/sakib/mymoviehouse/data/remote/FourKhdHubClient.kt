package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.Video
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure on-device 4KHDHub + Redirector + HubCloud/Pixeldrain direct scraper
 * ported from Rust `fourkhdhub` (`parser.rs`, `client.rs`) and `backend/cloudstream-manager.js`.
 */
object FourKhdHubClient {

    private const val DOMAINS_JSON_URL =
        "https://raw.githubusercontent.com/phisher98/TVVVV/refs/heads/main/domains.json"
    private const val DEFAULT_4KHDHUB_DOMAIN = "https://4khdhub.one"
    private const val DEFAULT_HUBCLOUD_DOMAIN = "https://hubcloud.ist"
    private const val DOMAIN_CACHE_TTL_MS = 60L * 60L * 1000L
    private const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val domainMutex = Mutex()

    @Volatile
    private var lastDomainFetchMs: Long = 0L

    @Volatile
    private var cachedFourKDomain: String = DEFAULT_4KHDHUB_DOMAIN

    @Volatile
    private var cachedHubCloudDomain: String = DEFAULT_HUBCLOUD_DOMAIN

    private val searchCache = ConcurrentHashMap<String, List<Meta>>()
    private val detailsHtmlCache = ConcurrentHashMap<String, String>()

    internal data class SourceMirror(
        val label: String,
        val resolverUrl: String,
        val directFile: Boolean,
    )

    internal data class ParsedRelease(
        val quality: String?,
        val codec: String?,
        val language: String?,
        val sizeBytes: Long?,
        val sizeText: String?,
        val season: Int?,
        val episode: Int?,
        val filename: String,
        val mirrors: List<SourceMirror>,
    ) {
        fun resolutionInt(): Int =
            Regex("(\\d{3,4})").find(quality.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    // ─── Public API ───

    suspend fun search(query: String): List<Meta> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        searchCache[q.lowercase(Locale.US)]?.let { return it }

        return try {
            val base = getFourKDomain()
            val searchUrl = "$base/?s=${enc(q)}"
            val html = HttpClients.getString(
                url = searchUrl,
                headers = mapOf(
                    "User-Agent" to CHROME_UA,
                    "Referer" to "$base/",
                ),
            ) ?: return emptyList()
            val items = parseSearch(base, html)
            if (items.isNotEmpty()) searchCache[q.lowercase(Locale.US)] = items
            items
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLogger.streams("4khdhub search failed: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    suspend fun getMeta(id: String): Meta? {
        val rawPath = id.removePrefix("4khd:").trim()
        if (rawPath.isBlank()) return null
        val path = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
        val (baseUrl, html) = fetchDetailsHtml(path) ?: return null
        return parseDetails("4khd:$path", html)?.copy(href = "$baseUrl$path")
    }

    suspend fun getStreams(
        title: String,
        year: String? = null,
        type: String = "movie",
        season: Int = 0,
        episode: Int = 0,
        explicitId: String? = null,
    ): List<Stream> = coroutineScope {
        val path = if (!explicitId.isNullOrBlank() && explicitId.startsWith("4khd:")) {
            explicitId.removePrefix("4khd:").trim()
        } else {
            resolveBestPath(title, year, type)
        } ?: return@coroutineScope emptyList()

        val (baseUrl, html) = fetchDetailsHtml(path) ?: return@coroutineScope emptyList()
        val isSeries = type.equals("series", true) || type.equals("tv", true) || isSeriesSlug(path)
        val effSeason = if (isSeries) season.coerceAtLeast(1) else 0
        val effEpisode = if (isSeries) episode.coerceAtLeast(1) else 0

        val releases = parseReleases(html, effSeason, effEpisode)
        if (releases.isEmpty()) return@coroutineScope emptyList()

        val resolved = releases.take(6).map { rel ->
            async {
                resolveReleaseStreams(rel, baseUrl)
            }
        }.awaitAll().flatten()

        resolved
            .distinctBy { it.url.orEmpty().ifBlank { "${it.name}|${it.quality}" } }
            .sortedWith(
                compareByDescending<Stream> {
                    Regex("(\\d{3,4})").find(it.quality.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0
                }.thenByDescending { parseSizeBytes(it.size.orEmpty()) ?: 0L }
            )
            .take(30)
    }

    // ─── Network & Resolution Helpers ───

    private suspend fun getFourKDomain(): String {
        refreshDomainsIfStale()
        return cachedFourKDomain
    }

    private suspend fun refreshDomainsIfStale() {
        val now = System.currentTimeMillis()
        if (now - lastDomainFetchMs <= DOMAIN_CACHE_TTL_MS && lastDomainFetchMs > 0L) return
        domainMutex.withLock {
            val nowLocked = System.currentTimeMillis()
            if (nowLocked - lastDomainFetchMs <= DOMAIN_CACHE_TTL_MS && lastDomainFetchMs > 0L) return
            runCatching {
                val body = HttpClients.getString(DOMAINS_JSON_URL)
                if (!body.isNullOrBlank()) {
                    val obj = JsonParser.parseString(body).asJsonObject
                    obj.get("4khdhub")?.takeIf { !it.isJsonNull }?.asString?.trimEnd('/')?.takeIf { it.startsWith("http") }
                        ?.let { cachedFourKDomain = it }
                    obj.get("hubcloud")?.takeIf { !it.isJsonNull }?.asString?.trimEnd('/')?.takeIf { it.startsWith("http") }
                        ?.let { cachedHubCloudDomain = it }
                }
            }
            lastDomainFetchMs = System.currentTimeMillis()
        }
    }

    private suspend fun fetchDetailsHtml(rawPath: String): Pair<String, String>? {
        val base = getFourKDomain()
        val path = if (rawPath.startsWith("http", true)) {
            runCatching { URI(rawPath).rawPath }.getOrNull().orEmpty().ifBlank { "/" }
        } else if (rawPath.startsWith("/")) {
            rawPath
        } else {
            "/$rawPath"
        }
        detailsHtmlCache[path]?.let { return base to it }
        val html = HttpClients.getString(
            url = "$base$path",
            headers = mapOf(
                "User-Agent" to CHROME_UA,
                "Referer" to "$base/",
            ),
        ) ?: return null
        if (html.isNotBlank()) detailsHtmlCache[path] = html
        return base to html
    }

    private suspend fun resolveBestPath(title: String, year: String?, type: String): String? {
        val hits = search(title)
        if (hits.isEmpty()) return null
        val norm = normalizeTitle(title)
        val wantedType = if (type.equals("series", true) || type.equals("tv", true)) "series" else "movie"
        val exact = hits.filter { normalizeTitle(it.displayTitle) == norm }
        val pool = (if (exact.isNotEmpty()) exact else hits).filter { it.type == wantedType }.ifEmpty { hits }
        val byYear = if (!year.isNullOrBlank()) pool.firstOrNull { it.displayYear == year } else null
        return (byYear ?: pool.firstOrNull())?.id?.removePrefix("4khd:")
    }

    private suspend fun resolveReleaseStreams(rel: ParsedRelease, refererBase: String): List<Stream> = coroutineScope {
        rel.mirrors.take(4).map { mirror ->
            async {
                resolveSingleMirror(mirror, rel, refererBase)
            }
        }.awaitAll().flatten()
    }

    private suspend fun resolveSingleMirror(
        mirror: SourceMirror,
        rel: ParsedRelease,
        refererBase: String,
    ): List<Stream> {
        var resolvedUrl = mirror.resolverUrl
        if (resolvedUrl.contains("?id=", true) ||
            resolvedUrl.contains("greenmotors", true) ||
            resolvedUrl.contains("greenmountmotors", true) ||
            resolvedUrl.contains("techyboy4u", true)
        ) {
            val redirectHtml = runCatching {
                HttpClients.getString(
                    url = resolvedUrl,
                    headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "$refererBase/"),
                )
            }.getOrNull()
            if (!redirectHtml.isNullOrBlank()) {
                decodeRedirectorPayload(redirectHtml)?.takeIf { it.startsWith("http", true) }?.let {
                    resolvedUrl = it
                }
            }
        }

        if (resolvedUrl.contains("pixeldrain.com", true)) {
            val pd = extractPixeldrainDirect(resolvedUrl) ?: return emptyList()
            return listOf(buildReleaseStream(pd, "Pixeldrain", rel, mirror.label))
        }

        if (resolvedUrl.contains("hubcloud.", true) ||
            resolvedUrl.contains("hblinks.", true) ||
            resolvedUrl.contains("hubdrive.", true)
        ) {
            var targetUrl = resolvedUrl
            if (targetUrl.contains("hubcloud.ink", true)) {
                targetUrl = targetUrl.replace("hubcloud.ink", URI(cachedHubCloudDomain).host ?: "hubcloud.ist")
            }
            val pageHtml = runCatching {
                HttpClients.getString(
                    url = targetUrl,
                    headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "$refererBase/"),
                )
            }.getOrNull().orEmpty()
            if (pageHtml.isNotBlank()) {
                val unpacked = parseHubCloudPage(pageHtml, rel.filename, rel)
                if (unpacked.isNotEmpty()) return unpacked
                // HubDrive pages often link to an inner HubCloud or Pixeldrain mirror
                val nestedHubCloud = runCatching {
                    Jsoup.parse(pageHtml).select("a[href]").firstOrNull { a ->
                        val h = a.attr("href")
                        h.contains("hubcloud.", true) || h.contains("pixeldrain.com", true)
                    }?.attr("href")
                }.getOrNull()
                if (!nestedHubCloud.isNullOrBlank()) {
                    if (nestedHubCloud.contains("pixeldrain.com", true)) {
                        val pd = extractPixeldrainDirect(nestedHubCloud)
                        if (pd != null) return listOf(buildReleaseStream(pd, "Pixeldrain", rel, mirror.label))
                    } else {
                        val innerHtml = runCatching {
                            HttpClients.getString(
                                url = nestedHubCloud,
                                headers = mapOf("User-Agent" to CHROME_UA, "Referer" to targetUrl),
                            )
                        }.getOrNull().orEmpty()
                        if (innerHtml.isNotBlank()) {
                            val inner = parseHubCloudPage(innerHtml, rel.filename, rel)
                            if (inner.isNotEmpty()) return inner
                        }
                    }
                }
            }
            return emptyList()
        }

        if (mirror.directFile && resolvedUrl.startsWith("http", true)) {
            return listOf(buildReleaseStream(resolvedUrl, mirror.label, rel, mirror.label))
        }
        return emptyList()
    }

    private fun buildReleaseStream(
        url: String,
        serverTag: String,
        rel: ParsedRelease,
        mirrorLabel: String,
    ): Stream {
        val quality = rel.quality?.uppercase(Locale.US) ?: "1080P"
        val codec = rel.codec ?: "H.265"
        val langs = rel.language?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val isMulti = rel.language?.contains("Multi", true) == true || langs.size > 2
        val isDual = rel.language?.contains("Dual", true) == true || langs.size == 2
        val sizeStr = rel.sizeText ?: rel.sizeBytes?.let(::formatBytes)
        val langTag = rel.language?.let { " • $it" }.orEmpty()
        return Stream(
            url = url,
            rawUrl = url,
            name = "[4KHDHub] $serverTag $quality",
            title = "4KHDHub • $quality • $codec$langTag${sizeStr?.let { " ($it)" }.orEmpty()} [$mirrorLabel]",
            quality = quality,
            size = sizeStr,
            language = rel.language ?: codec,
            audioLangs = langs,
            isDual = isDual,
            isMulti = isMulti,
            codec = codec,
            addonId = "4khdhub-direct",
            addonName = "4KHDHub",
            serverName = "4KHDHub ($serverTag)",
            behaviorHints = BehaviorHints(
                notWebReady = url.contains(".mkv", true) || url.contains(".ts", true) || codec.contains("265", true),
                filename = rel.filename,
                proxyHeaders = ProxyHeaders(request = mapOf("User-Agent" to CHROME_UA)),
            ),
        )
    }

    // ─── Pure Parsers & Unpackers (internal for unit tests) ───

    internal fun parseSearch(baseUrl: String, html: String): List<Meta> {
        val baseUri = runCatching { URI(baseUrl) }.getOrNull() ?: return emptyList()
        val doc = Jsoup.parse(html, baseUrl)
        val items = mutableListOf<Meta>()

        for (node in doc.select("a.movie-card")) {
            val href = node.attr("href").trim()
            if (href.isBlank()) continue
            val resolved = runCatching { baseUri.resolve(href) }.getOrNull() ?: continue
            if (!resolved.host.equals(baseUri.host, ignoreCase = true)) continue

            val title = node.selectFirst(".movie-card-title")?.text()?.trim().orEmpty()
            if (title.isBlank()) continue
            val metaText = node.selectFirst(".movie-card-meta")?.text()?.trim().orEmpty()
            val year = firstFourDigitYear(metaText)
            val isSeries = isSeriesSlug(href)
            val poster = node.selectFirst("img")?.attr("src")?.takeIf { it.isNotBlank() }
            val seasonCount = parseSeasonCount(metaText)

            items.add(
                Meta(
                    id = "4khd:${resolved.rawPath}",
                    type = if (isSeries) "series" else "movie",
                    name = title,
                    title = title,
                    poster = poster,
                    background = poster,
                    year = year,
                    releaseInfo = year,
                    totalSeasons = seasonCount,
                    addonId = "4khdhub-direct",
                    addonName = "4KHDHub",
                )
            )
        }
        return items
    }

    internal fun parseDetails(id: String, html: String): Meta? {
        val doc = Jsoup.parse(html)
        val rawTitle = doc.select("h1").firstOrNull { it.text().isNotBlank() }?.text()?.trim()
            ?: metaContent(doc, "meta[property=\"og:title\"]")
            ?: return null
        val title = stripTrailingYear(rawTitle)
        val description = doc.select(".content-section p.mt-4").firstOrNull { it.text().isNotBlank() }?.text()?.trim()
            ?: metaContent(doc, "meta[name=\"description\"]")
        val imdbRating = doc.select(".imdb-score").firstOrNull { it.text().isNotBlank() }?.text()?.trim()
        val posterUrl = metaContent(doc, "meta[property=\"og:image\"]")
        val year = findMetadata(doc, "Release:")?.let(::firstFourDigitYear)
            ?: findMetadata(doc, "Last Air:")?.let(::firstFourDigitYear)
            ?: firstFourDigitYear(rawTitle)
        val genres = doc.select(".badge-outline a")
            .mapNotNull { it.text().trim().takeIf(String::isNotBlank) }
            .filter(::isGenre)
        val director = findMetadata(doc, "Director:")
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val cast = findMetadata(doc, "Stars:")
            ?.split(",")
            ?.mapNotNull { s -> s.trim().takeIf { it.isNotBlank() }?.let { CastMember(name = it) } }
            .orEmpty()

        val cleanPath = id.removePrefix("4khd:").trim()
        val seasonsMap = TreeMap<Int, TreeMap<Int, Video>>()
        for (node in doc.select("#episodes .episode-download-item")) {
            val filename = node.selectFirst(".episode-file-title")?.text()?.trim().orEmpty()
            val (se, ep) = parseSeasonEpisode(filename) ?: continue
            val epMap = seasonsMap.getOrPut(se) { TreeMap() }
            epMap.putIfAbsent(ep, Video(id = "4khd:$cleanPath:$se:$ep", season = se, episode = ep, number = ep))
        }
        val seasons = seasonsMap.entries.map { (seNum, epMap) ->
            Season(seasonNumber = seNum, name = "Season $seNum", episodeCount = epMap.size)
        }
        val videos = seasonsMap.values.flatMap { it.values }
        val isSeries = isSeriesSlug(id) || seasonsMap.isNotEmpty()

        return Meta(
            id = if (id.startsWith("4khd:")) id else "4khd:$id",
            type = if (isSeries) "series" else "movie",
            name = title,
            title = title,
            poster = posterUrl,
            background = posterUrl,
            description = description,
            year = year,
            releaseInfo = year,
            imdbRating = imdbRating,
            genres = genres,
            cast = cast,
            director = director,
            seasons = seasons,
            totalSeasons = seasons.size,
            totalEpisodes = videos.size,
            videos = if (isSeries) videos else emptyList(),
            addonId = "4khdhub-direct",
            addonName = "4KHDHub",
        )
    }

    internal fun parseReleases(html: String, season: Int = 0, episode: Int = 0): List<ParsedRelease> {
        val doc = Jsoup.parse(html)
        val itemSelector = if (season > 0) "#episodes .episode-download-item" else ".download-item"
        val filenameSelector = if (season > 0) ".episode-file-title" else ".file-title"
        val pageLanguage = findMetadata(doc, "Audios:")?.let(::normalizeLanguageLabel)

        val grouped = linkedMapOf<String, MutableParsedRelease>()
        for (item in doc.select(itemSelector)) {
            val filename = item.selectFirst(filenameSelector)?.text()?.trim().orEmpty()
            if (filename.isBlank() || isArchive(filename)) continue

            val parsedEp = parseSeasonEpisode(filename)
            if (season > 0 && parsedEp != (season to episode)) continue

            val mirrors = item.select("a[href]").mapNotNull { link ->
                val href = link.attr("href").trim()
                if (!href.startsWith("https://", ignoreCase = true) || href.contains("logout", true)) {
                    return@mapNotNull null
                }
                val label = link.text().trim().ifBlank { "Source" }
                val direct = !href.contains("hubcloud.", true) &&
                    !href.contains("hubdrive.", true) &&
                    !href.contains("hblinks.", true) &&
                    !href.contains("greenmotors.", true) &&
                    !href.contains("greenmountmotors.", true) &&
                    !href.contains("techyboy4u.", true)
                SourceMirror(label = label, resolverUrl = href, directFile = direct)
            }
            if (mirrors.isEmpty()) continue

            val sizeText = item.select(".badge-size, .badge")
                .map { it.text().trim() }
                .firstOrNull { parseSizeBytes(it) != null }
            val key = normalizeFilename(filename)
            val existing = grouped.getOrPut(key) {
                MutableParsedRelease(
                    quality = detectQuality(filename),
                    codec = detectCodec(filename),
                    language = detectLanguage(filename) ?: pageLanguage,
                    sizeBytes = sizeText?.let(::parseSizeBytes),
                    sizeText = sizeText,
                    season = parsedEp?.first,
                    episode = parsedEp?.second,
                    filename = filename,
                    mirrors = mutableListOf(),
                )
            }
            for (m in mirrors) {
                if (existing.mirrors.none { it.resolverUrl == m.resolverUrl }) {
                    existing.mirrors.add(m)
                }
            }
        }

        return grouped.values
            .map {
                ParsedRelease(
                    quality = it.quality,
                    codec = it.codec,
                    language = it.language,
                    sizeBytes = it.sizeBytes,
                    sizeText = it.sizeText,
                    season = it.season,
                    episode = it.episode,
                    filename = it.filename,
                    mirrors = it.mirrors.toList(),
                )
            }
            .sortedWith(
                compareByDescending<ParsedRelease> { it.resolutionInt() }
                    .thenByDescending { it.sizeBytes ?: 0L }
            )
    }

    internal fun parseHubCloudPage(
        html: String,
        filenameHint: String? = null,
        rel: ParsedRelease? = null,
    ): List<Stream> {
        val doc = Jsoup.parse(html)
        val sizeText = doc.selectFirst("i#size")?.text()?.trim().orEmpty().ifBlank { rel?.sizeText.orEmpty() }
        val header = doc.selectFirst("div.card-header")?.text()?.trim().orEmpty()
        val qMatch = Regex("(\\d{3,4})[pP]").find(header)
        val quality = qMatch?.let { "${it.groupValues[1]}P" } ?: rel?.quality?.uppercase(Locale.US) ?: "1080P"
        val codec = rel?.codec ?: detectCodec(header) ?: "H.265"
        val lang = rel?.language ?: detectLanguage(header)
        val langs = lang?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()

        val out = mutableListOf<Stream>()
        for (btn in doc.select("div.card-body h2 a.btn")) {
            val link = btn.attr("href").trim()
            val text = btn.text().trim()
            if (link.isBlank() || !link.startsWith("http", true)) continue

            when {
                link.contains("pixeldrain.com", true) -> {
                    val direct = extractPixeldrainDirect(link) ?: continue
                    out.add(
                        Stream(
                            url = direct,
                            rawUrl = direct,
                            name = "[HubCloud] Pixeldrain $quality",
                            title = "4KHDHub • Pixeldrain Direct • $quality${if (sizeText.isNotBlank()) " ($sizeText)" else ""}",
                            quality = quality,
                            size = sizeText.takeIf { it.isNotBlank() },
                            language = lang ?: codec,
                            audioLangs = langs,
                            codec = codec,
                            addonId = "4khdhub-direct",
                            addonName = "4KHDHub",
                            serverName = "4KHDHub (Pixeldrain)",
                            behaviorHints = BehaviorHints(
                                notWebReady = false,
                                filename = filenameHint ?: header.ifBlank { "HubCloud_$quality" },
                            ),
                        )
                    )
                }
                text.contains("FSL Server", true) || text.contains("Download File", true) -> {
                    out.add(
                        Stream(
                            url = link,
                            rawUrl = link,
                            name = "[HubCloud] FSL Server $quality",
                            title = "4KHDHub • HubCloud FSL • $quality${if (sizeText.isNotBlank()) " ($sizeText)" else ""}",
                            quality = quality,
                            size = sizeText.takeIf { it.isNotBlank() },
                            language = lang ?: codec,
                            audioLangs = langs,
                            codec = codec,
                            addonId = "4khdhub-direct",
                            addonName = "4KHDHub",
                            serverName = "4KHDHub (FSL)",
                            behaviorHints = BehaviorHints(
                                notWebReady = link.contains(".mkv", true),
                                filename = filenameHint ?: header.ifBlank { "HubCloud_$quality" },
                            ),
                        )
                    )
                }
                text.contains("S3 Server", true) || text.contains("10Gbps", true) -> {
                    out.add(
                        Stream(
                            url = link,
                            rawUrl = link,
                            name = "[HubCloud] 10Gbps Cloud $quality",
                            title = "4KHDHub • HubCloud 10Gbps • $quality${if (sizeText.isNotBlank()) " ($sizeText)" else ""}",
                            quality = quality,
                            size = sizeText.takeIf { it.isNotBlank() },
                            language = lang ?: codec,
                            audioLangs = langs,
                            codec = codec,
                            addonId = "4khdhub-direct",
                            addonName = "4KHDHub",
                            serverName = "4KHDHub (10Gbps)",
                            behaviorHints = BehaviorHints(
                                notWebReady = link.contains(".mkv", true),
                                filename = filenameHint ?: header.ifBlank { "HubCloud_$quality" },
                            ),
                        )
                    )
                }
            }
        }
        return out
    }

    internal fun extractPixeldrainDirect(url: String): String? {
        if (url.isBlank()) return null
        val match = Regex("(?:file|u)/([A-Za-z0-9]+)").find(url)
        val fileId = match?.groupValues?.get(1)
            ?: url.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() && !it.contains('.') }
            ?: return null
        return "https://pixeldrain.com/api/file/$fileId?download"
    }

    internal fun decodeRedirectorPayload(html: String): String? {
        val regex = Regex("s\\('o','([A-Za-z0-9+/=]+)'|ck\\('_wp_http_\\d+','([^']+)'")
        val combined = buildString {
            for (m in regex.findAll(html)) {
                val part = m.groupValues[1].ifBlank { m.groupValues[2] }
                append(part)
            }
        }
        if (combined.isBlank()) return null
        return runCatching {
            val dec = Base64.getDecoder()
            val step1 = String(dec.decode(padBase64(combined)), StandardCharsets.UTF_8)
            val step2 = String(dec.decode(padBase64(step1)), StandardCharsets.UTF_8)
            val rotated = rot13(step2)
            val jsonStr = String(dec.decode(padBase64(rotated)), StandardCharsets.UTF_8)
            val obj = JsonParser.parseString(jsonStr).asJsonObject
            val oVal = obj.get("o")?.takeIf { !it.isJsonNull }?.asString
            if (!oVal.isNullOrBlank()) {
                String(dec.decode(padBase64(oVal)), StandardCharsets.UTF_8)
            } else {
                obj.get("l")?.takeIf { !it.isJsonNull }?.asString
            }
        }.getOrNull()
    }

    internal fun stripTrailingYear(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length < 6) return trimmed
        val start = trimmed.length - 6
        val isParenYear = trimmed[start] == '(' &&
            trimmed.last() == ')' &&
            trimmed.substring(start + 1, trimmed.length - 1).all { it in '0'..'9' }
        return if (isParenYear) trimmed.substring(0, start).trimEnd() else trimmed
    }

    internal fun parseSeasonEpisode(value: String): Pair<Int, Int>? {
        val upper = value.uppercase(Locale.US)
        val m = Regex("S(\\d{1,3})E(\\d{1,4})").find(upper) ?: return null
        val se = m.groupValues[1].toIntOrNull() ?: return null
        val ep = m.groupValues[2].toIntOrNull() ?: return null
        return se to ep
    }

    internal fun detectQuality(value: String): String? {
        val lower = value.lowercase(Locale.US)
        return when {
            lower.contains("2160p") || lower.contains("2160") || lower.contains("4k") || lower.contains("uhd") -> "2160p"
            lower.contains("1080p") || lower.contains("1080") || lower.contains("fhd") -> "1080p"
            lower.contains("720p") || lower.contains("720") || lower.contains("hd") -> "720p"
            lower.contains("480p") || lower.contains("480") || lower.contains("sd") -> "480p"
            else -> null
        }
    }

    internal fun detectCodec(value: String): String? {
        val lower = value.lowercase(Locale.US)
        return when {
            lower.contains("av1") -> "AV1"
            lower.contains("h.265") || lower.contains("h265") || lower.contains("x265") -> "H.265"
            lower.contains("hevc") -> "HEVC"
            lower.contains("h.264") || lower.contains("h264") || lower.contains("x264") -> "H.264"
            lower.contains("remux") -> "REMUX"
            else -> null
        }
    }

    internal fun detectLanguage(value: String): String? {
        val lower = value.lowercase(Locale.US)
        val langPatterns = listOf(
            listOf("hindi", "hin") to "Hindi",
            listOf("english", "eng") to "English",
            listOf("tamil", "tam") to "Tamil",
            listOf("telugu", "tel") to "Telugu",
            listOf("kannada", "kan") to "Kannada",
            listOf("malayalam", "mal") to "Malayalam",
            listOf("bengali", "ben", "bangla") to "Bengali",
            listOf("marathi", "mar") to "Marathi",
            listOf("punjabi", "pan", "pun") to "Punjabi",
            listOf("gujarati", "guj") to "Gujarati",
            listOf("urdu", "urd") to "Urdu",
            listOf("japanese", "jap", "jpn") to "Japanese",
            listOf("korean", "kor") to "Korean",
            listOf("chinese", "chi", "mandarin", "cantonese") to "Chinese",
            listOf("spanish", "spa", "esp", "castilian") to "Spanish",
            listOf("french", "fre", "fra") to "French",
            listOf("german", "ger", "deu") to "German",
            listOf("italian", "ita") to "Italian",
            listOf("portuguese", "por") to "Portuguese",
            listOf("russian", "rus") to "Russian",
            listOf("arabic", "ara") to "Arabic",
            listOf("turkish", "tur") to "Turkish",
            listOf("thai") to "Thai",
            listOf("indonesian", "ind") to "Indonesian",
            listOf("vietnamese", "vie") to "Vietnamese",
            listOf("polish", "pol") to "Polish",
            listOf("dutch", "dut", "nld") to "Dutch",
            listOf("swedish", "swe") to "Swedish",
            listOf("danish", "dan") to "Danish",
            listOf("norwegian", "nor") to "Norwegian",
            listOf("finnish", "fin") to "Finnish",
        )

        val found = mutableListOf<Pair<Int, String>>()
        for ((patterns, label) in langPatterns) {
            for (pattern in patterns) {
                var searchIdx = 0
                while (true) {
                    val idx = lower.indexOf(pattern, searchIdx)
                    if (idx < 0) break
                    val end = idx + pattern.length
                    val prevOk = idx == 0 || !lower[idx - 1].isLetter()
                    val nextOk = end >= lower.length || !lower[end].isLetter()
                    if (prevOk && nextOk) {
                        if (found.none { it.second == label }) {
                            found.add(idx to label)
                        }
                        break
                    }
                    searchIdx = idx + 1
                }
            }
        }
        if (found.isNotEmpty()) {
            return found.sortedBy { it.first }.joinToString(", ") { it.second }
        }
        if (lower.contains("multi audio") || lower.contains("multi-audio")) return "Multi Audio"
        if (lower.contains("dual audio") || lower.contains("dual-audio")) return "Dual Audio"
        return null
    }

    internal fun isArchive(value: String): Boolean {
        val lower = value.lowercase(Locale.US)
        return lower.endsWith(".zip") || lower.contains("complete season") || lower.contains("season pack")
    }

    internal fun parseSizeBytes(text: String): Long? {
        val m = Regex("([\\d.]+)\\s*(TB|GB|MB|KB|B)", RegexOption.IGNORE_CASE).find(text) ?: return null
        val num = m.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2].uppercase(Locale.US)) {
            "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "GB" -> 1024.0 * 1024.0 * 1024.0
            "MB" -> 1024.0 * 1024.0
            "KB" -> 1024.0
            else -> 1.0
        }
        return (num * mult).toLong()
    }

    private data class MutableParsedRelease(
        val quality: String?,
        val codec: String?,
        val language: String?,
        val sizeBytes: Long?,
        val sizeText: String?,
        val season: Int?,
        val episode: Int?,
        val filename: String,
        val mirrors: MutableList<SourceMirror>,
    )

    private fun metaContent(doc: Document, selector: String): String? =
        doc.selectFirst(selector)?.attr("content")?.trim()?.takeIf { it.isNotBlank() }

    private fun findMetadata(doc: Document, label: String): String? {
        for (item in doc.select(".metadata-item")) {
            val l = item.selectFirst(".metadata-label")?.text()?.trim() ?: continue
            if (l == label) {
                return item.selectFirst(".metadata-value")?.text()?.trim()?.takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun normalizeLanguageLabel(value: String): String? {
        detectLanguage(value)?.let { return it }
        val cleaned = value.split('|', '/', '+', ',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(", ")
        return if (cleaned.isBlank() || cleaned.length > 80 ||
            cleaned.lowercase(Locale.US) in setOf("n/a", "na", "unknown")
        ) null else cleaned
    }

    private fun firstFourDigitYear(value: String): String? =
        Regex("\\b(19\\d{2}|20\\d{2})\\b").find(value)?.value

    private fun parseSeasonCount(value: String): Int? {
        val marker = value.indexOf('S')
        if (marker < 0) return null
        return value.substring(marker)
            .split('-', ' ', '•')
            .mapNotNull { it.removePrefix("S").toIntOrNull() }
            .maxOrNull()
    }

    private fun isSeriesSlug(value: String): Boolean {
        val v = value.lowercase(Locale.US)
        return v.contains("-series-") || v.contains("-series/") || v.endsWith("-series")
    }

    private fun isGenre(value: String): Boolean {
        return value.lowercase(Locale.US) in setOf(
            "action", "adventure", "animation", "comedy", "crime", "documentary",
            "drama", "family", "fantasy", "history", "horror", "music", "mystery",
            "romance", "science fiction", "sci-fi", "thriller", "war", "western"
        )
    }

    private fun normalizeFilename(value: String): String =
        value.lowercase(Locale.US).filter { it in 'a'..'z' || it in '0'..'9' }

    private fun normalizeTitle(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun rot13(s: String): String = buildString(s.length) {
        for (ch in s) {
            append(
                when (ch) {
                    in 'a'..'z' -> ('a'.code + (ch.code - 'a'.code + 13) % 26).toChar()
                    in 'A'..'Z' -> ('A'.code + (ch.code - 'A'.code + 13) % 26).toChar()
                    else -> ch
                }
            )
        }
    }

    private fun padBase64(raw: String): String {
        val mod = raw.length % 4
        return if (mod == 0) raw else raw + "=".repeat(4 - mod)
    }

    private fun formatBytes(bytes: Long): String? {
        if (bytes <= 0L) return null
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var idx = 0
        while (v >= 1024.0 && idx < units.lastIndex) {
            v /= 1024.0
            idx++
        }
        val rounded = if (v >= 100) v.toInt().toString() else String.format(Locale.US, "%.1f", v)
        return "$rounded ${units[idx]}"
    }

    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
}
