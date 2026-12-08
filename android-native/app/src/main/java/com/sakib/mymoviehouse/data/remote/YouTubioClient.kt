package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class YouTubioCatalogResponse(
    val metas: List<YouTubioMetaItem>? = null,
)

data class YouTubioMetaItem(
    val id: String? = null,
    val type: String? = null,
    val name: String? = null,
    val poster: String? = null,
    val description: String? = null,
    val releaseInfo: Any? = null,
)

data class YouTubioStreamsResponse(
    val streams: List<YouTubioStreamItem>? = null,
)

data class YouTubioStreamItem(
    val name: String? = null,
    val title: String? = null,
    val ytId: String? = null,
    val url: String? = null,
    val externalUrl: String? = null,
    val description: String? = null,
)

data class ResolvedTrailer(
    val ytId: String,
    val title: String,
    val streamUrl: String? = null,
)

data class TrailerResolveDiagnostics(
    val manifestStatus: String = "idle",
    val searchItemCount: Int = 0,
    val chosenYtId: String? = null,
    val streamRequestResult: String = "idle",
    val source: String = "youtubio",
)

data class TrailerResolveOutcome(
    val trailer: ResolvedTrailer? = null,
    val diagnostics: TrailerResolveDiagnostics = TrailerResolveDiagnostics(),
)

/**
 * On-Device Client for YouTubio Addon:
 * - Manifest: https://youtubio.elfhosted.com/%7B%7D/manifest.json
 * - Catalog: yt_id::ytsearch
 * - Stream: /{config}/stream/YouTube/<id>.json
 * - Caches resolved trailer candidates in Room `http_cache` (24h default TTL, 2m cap when empty)
 * - Strict 12-second outer timeout, fails silently without dialogs
 */
object YouTubioClient {

    private const val DEFAULT_BASE_URL = "https://youtubio.elfhosted.com/%7B%7D"

    @Volatile
    private var lastManifestCheckOk: Boolean? = null

    private fun resolveBaseUrl(): String? {
        val addons = LocalSourcesStore.getAddons()
        val youtubio = addons.firstOrNull {
            it.id.equals("youtubio", ignoreCase = true) ||
                it.manifestUrl.contains("youtubio", ignoreCase = true)
        }
        if (youtubio != null && !youtubio.enabled) {
            AppLogger.trailer("YouTubio skipped: addon disabled in Settings")
            return null
        }
        val rawManifest = youtubio?.manifestUrl?.trim().orEmpty()
        if (rawManifest.isBlank()) return DEFAULT_BASE_URL
        val base = rawManifest.trimEnd('/').replace(Regex("/manifest\\.json$", RegexOption.IGNORE_CASE), "")
        return if (base.contains("youtubio.elfhosted.com", ignoreCase = true) &&
            !base.contains("%7B%7D", ignoreCase = true) &&
            !base.contains("{}")
        ) {
            DEFAULT_BASE_URL
        } else {
            base
        }
    }

    suspend fun resolveTrailer(
        title: String,
        year: String? = null,
        seasonNumber: Int? = null,
    ): ResolvedTrailer? = resolveTrailerWithDiagnostics(title, year, seasonNumber).trailer

    suspend fun resolveTrailerWithDiagnostics(
        title: String,
        year: String? = null,
        seasonNumber: Int? = null,
    ): TrailerResolveOutcome = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) {
            return@withContext TrailerResolveOutcome(
                diagnostics = TrailerResolveDiagnostics(manifestStatus = "skipped"),
            )
        }

        val baseUrl = resolveBaseUrl() ?: return@withContext TrailerResolveOutcome(
            diagnostics = TrailerResolveDiagnostics(manifestStatus = "disabled"),
        )
        val maskedHost = AppLogger.maskUrl(baseUrl)

        val cacheKey = buildCacheKey(cleanTitle, year, seasonNumber)
        val cachedRoom = HttpCacheRepository.getCachedTyped<ResolvedTrailer>(
            key = "youtubio|trailer|$cacheKey",
            kind = CacheKind.OTHER,
            allowStale = true,
            addonId = "youtubio",
        )
        if (cachedRoom != null) {
            val tr = cachedRoom.value
            val streamInfo = if (tr.streamUrl != null) "cached(direct)" else "cached(yt)"
            AppLogger.trailer("manifest=ok(cached) ytId=${tr.ytId} stream=$streamInfo host=$maskedHost")
            return@withContext TrailerResolveOutcome(
                trailer = tr,
                diagnostics = TrailerResolveDiagnostics(
                    manifestStatus = "ok(cached)",
                    searchItemCount = 1,
                    chosenYtId = tr.ytId,
                    streamRequestResult = streamInfo,
                ),
            )
        }
        val cached = PrefsStore.getTrailerCache(cacheKey)
        if (cached != null) {
            if (cached == "NONE") {
                AppLogger.trailer("manifest=${if (lastManifestCheckOk == true) "ok" else "cached"} items=0 ytId=none stream=cached(none) host=$maskedHost")
                return@withContext TrailerResolveOutcome(
                    trailer = null,
                    diagnostics = TrailerResolveDiagnostics(
                        manifestStatus = if (lastManifestCheckOk == true) "ok(cached)" else "cached",
                        searchItemCount = 0,
                        chosenYtId = null,
                        streamRequestResult = "cached(none)",
                    ),
                )
            }
            val parts = cached.split("|||")
            val ytId = parts.firstOrNull()?.trim()
            val trailerTitle = parts.getOrNull(1)?.trim() ?: "$cleanTitle Trailer"
            val cachedUrl = parts.getOrNull(2)?.trim()?.takeIf { it.startsWith("http") }
            if (!ytId.isNullOrBlank()) {
                val streamInfo = if (cachedUrl != null) "cached(direct)" else "cached(yt)"
                AppLogger.trailer("manifest=ok(cached) ytId=$ytId stream=$streamInfo host=$maskedHost")
                return@withContext TrailerResolveOutcome(
                    trailer = ResolvedTrailer(
                        ytId = ytId,
                        title = trailerTitle,
                        streamUrl = cachedUrl,
                    ),
                    diagnostics = TrailerResolveDiagnostics(
                        manifestStatus = "ok(cached)",
                        searchItemCount = 1,
                        chosenYtId = ytId,
                        streamRequestResult = streamInfo,
                    ),
                )
            }
        }

        var manifestStatus = if (lastManifestCheckOk == true) "ok" else "checking"
        var searchItemCount = 0
        var chosenYtId: String? = null
        var streamRequestResult = "not_run"

        try {
            withTimeout(12_000L) {
                if (lastManifestCheckOk != true) {
                    val manifestUrl = "$baseUrl/manifest.json"
                    val mResult = withTimeoutOrNull(2_500L) {
                        val (mOk, mMs, mBody) = HttpClients.timedGetString(manifestUrl)
                        val validManifest = mOk && !mBody.isNullOrBlank() && mBody.contains("youtubio", ignoreCase = true) ||
                            (mOk && !mBody.isNullOrBlank() && mBody.contains("catalogs", ignoreCase = true))
                        AppLogger.trailer("manifest=${if (validManifest) "ok" else "failed"} host=${AppLogger.maskUrl(manifestUrl)} (${mMs}ms)")
                        validManifest
                    }
                    val verified = mResult == true
                    lastManifestCheckOk = verified
                    manifestStatus = if (verified) "ok" else "failed"
                }

                var catSucceeded = false
                var totalCatMs = 0L
                val primaryQuery = buildQuery(cleanTitle, year, seasonNumber)
                var bestMeta: YouTubioMetaItem? = null

                val (ok1, ms1, metas1) = fetchCatalogCandidates(baseUrl, primaryQuery)
                totalCatMs += ms1
                searchItemCount += metas1.size
                if (ok1) {
                    catSucceeded = true
                    if (manifestStatus == "failed") manifestStatus = "ok"
                    bestMeta = pickBestTrailerMatch(metas1, cleanTitle, year)
                }

                // Fallback to general official trailer if season-specific search yielded no match
                if (bestMeta == null && seasonNumber != null && seasonNumber > 0) {
                    val fallbackQuery = buildQuery(cleanTitle, year, null)
                    val (ok2, ms2, metas2) = fetchCatalogCandidates(baseUrl, fallbackQuery)
                    totalCatMs += ms2
                    searchItemCount += metas2.size
                    if (ok2) {
                        catSucceeded = true
                        bestMeta = pickBestTrailerMatch(metas2, cleanTitle, year)
                    }
                }

                val currentBestMeta = bestMeta
                val rawBestId = currentBestMeta?.id
                if (currentBestMeta == null || rawBestId.isNullOrBlank()) {
                    streamRequestResult = if (catSucceeded) "no_match" else "catalog_failed"
                    AppLogger.trailer("manifest=$manifestStatus items=$searchItemCount ytId=none stream=$streamRequestResult host=$maskedHost (${totalCatMs}ms)")
                    if (catSucceeded) {
                        PrefsStore.setTrailerCache(cacheKey, "NONE")
                    }
                    return@withTimeout TrailerResolveOutcome(
                        trailer = null,
                        diagnostics = TrailerResolveDiagnostics(
                            manifestStatus = manifestStatus,
                            searchItemCount = searchItemCount,
                            chosenYtId = null,
                            streamRequestResult = streamRequestResult,
                        ),
                    )
                }

                val matchedId = rawBestId.trim()
                val catalogYtId = when {
                    matchedId.startsWith("yt_id:", ignoreCase = true) ->
                        matchedId.substringAfter(":").trim().takeIf { it.isNotBlank() && !it.contains("::") }
                    matchedId.matches(Regex("^[a-zA-Z0-9_-]{8,16}$")) -> matchedId
                    else -> null
                }

                val encodedId = URLEncoder.encode(matchedId, StandardCharsets.UTF_8.name()).replace("+", "%20")
                val streamUrl = "$baseUrl/stream/YouTube/$encodedId.json"

                var stMs = 0L
                var streams: List<YouTubioStreamItem> = emptyList()
                val streamResult = withTimeoutOrNull(3_000L) {
                    val (stOk, elapsed, stBody) = HttpClients.timedGetString(streamUrl)
                    stMs = elapsed
                    if (!stOk || stBody.isNullOrBlank()) {
                        streamRequestResult = "failed"
                        AppLogger.trailer("stream=failed host=${AppLogger.maskUrl(streamUrl)} (${elapsed}ms)")
                        emptyList()
                    } else {
                        val parsed = runCatching {
                            HttpClients.gson.fromJson(stBody, YouTubioStreamsResponse::class.java)
                        }.getOrNull()?.streams.orEmpty()
                        streamRequestResult = "ok(${parsed.size})"
                        parsed
                    }
                }
                if (streamResult != null) {
                    streams = streamResult
                } else {
                    streamRequestResult = "timeout"
                    AppLogger.trailer("stream=timeout host=${AppLogger.maskUrl(streamUrl)}; using catalogYtId fallback")
                }

                var ytId = streams.firstNotNullOfOrNull { it.ytId?.takeIf { id -> id.isNotBlank() } }
                if (ytId.isNullOrBlank()) {
                    val external = streams.firstNotNullOfOrNull { it.externalUrl?.takeIf { u -> u.isNotBlank() } }
                    if (!external.isNullOrBlank() && external.contains("v=")) {
                        ytId = external.substringAfter("v=").substringBefore("&")
                    }
                }
                if (ytId.isNullOrBlank()) {
                    ytId = catalogYtId
                }
                chosenYtId = ytId

                if (ytId.isNullOrBlank()) {
                    AppLogger.trailer("manifest=$manifestStatus items=$searchItemCount ytId=blank stream=$streamRequestResult host=$maskedHost")
                    if (catSucceeded) {
                        PrefsStore.setTrailerCache(cacheKey, "NONE")
                    }
                    return@withTimeout TrailerResolveOutcome(
                        trailer = null,
                        diagnostics = TrailerResolveDiagnostics(
                            manifestStatus = manifestStatus,
                            searchItemCount = searchItemCount,
                            chosenYtId = null,
                            streamRequestResult = streamRequestResult,
                        ),
                    )
                }

                val resolvedTitle = currentBestMeta.name ?: "$cleanTitle Official Trailer"
                val directStreamUrl = streams.firstNotNullOfOrNull { it.url?.takeIf { u -> u.startsWith("http") } }

                val resolved = ResolvedTrailer(
                    ytId = ytId,
                    title = resolvedTitle,
                    streamUrl = directStreamUrl,
                )
                HttpCacheRepository.putCachedObject(
                    key = "youtubio|trailer|$cacheKey",
                    kind = CacheKind.OTHER,
                    value = resolved,
                    ttl = HttpCacheEngine.FetchTtl(
                        freshMs = PrefsStore.getTrailerFreshTtlMs(),
                        staleMs = PrefsStore.getTrailerStaleTtlMs(),
                    ),
                    addonId = "youtubio",
                )
                PrefsStore.setTrailerCache(
                    cacheKey,
                    listOfNotNull(ytId, resolvedTitle, directStreamUrl).joinToString("|||"),
                )
                AppLogger.trailer(
                    "manifest=$manifestStatus items=$searchItemCount ytId=$ytId stream=$streamRequestResult directHost=${AppLogger.maskUrl(directStreamUrl)} host=$maskedHost (${totalCatMs + stMs}ms)"
                )
                TrailerResolveOutcome(
                    trailer = resolved,
                    diagnostics = TrailerResolveDiagnostics(
                        manifestStatus = manifestStatus,
                        searchItemCount = searchItemCount,
                        chosenYtId = ytId,
                        streamRequestResult = streamRequestResult,
                    ),
                )
            }
        } catch (_: TimeoutCancellationException) {
            AppLogger.trailer("manifest=$manifestStatus items=$searchItemCount ytId=$chosenYtId stream=outer_timeout host=$maskedHost")
            TrailerResolveOutcome(
                trailer = null,
                diagnostics = TrailerResolveDiagnostics(
                    manifestStatus = manifestStatus,
                    searchItemCount = searchItemCount,
                    chosenYtId = chosenYtId,
                    streamRequestResult = "outer_timeout",
                ),
            )
        } catch (e: Exception) {
            // Fail silently as required: no error dialogs, keep static backdrop
            AppLogger.trailerError("YouTubio error host=$maskedHost", e)
            TrailerResolveOutcome(
                trailer = null,
                diagnostics = TrailerResolveDiagnostics(
                    manifestStatus = manifestStatus,
                    searchItemCount = searchItemCount,
                    chosenYtId = chosenYtId,
                    streamRequestResult = "error",
                ),
            )
        }
    }

    private suspend fun fetchCatalogCandidates(
        baseUrl: String,
        query: String,
    ): Triple<Boolean, Long, List<YouTubioMetaItem>> {
        val encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val catalogUrl = "$baseUrl/catalog/YouTube/yt_id::ytsearch/search=$encodedQuery.json"
        val (catOk, catMs, catBody) = HttpClients.timedGetString(catalogUrl)
        if (!catOk || catBody.isNullOrBlank()) {
            AppLogger.trailer("YouTubio catalog failed host=${AppLogger.maskUrl(catalogUrl)} err=${AppLogger.maskText(catBody)} (${catMs}ms)")
            return Triple(false, catMs, emptyList())
        }
        val catalogResp = runCatching {
            HttpClients.gson.fromJson(catBody, YouTubioCatalogResponse::class.java)
        }.getOrNull()
        val metas = catalogResp?.metas.orEmpty()
        return Triple(true, catMs, metas)
    }

    private fun buildQuery(title: String, year: String?, seasonNumber: Int?): String {
        return if (seasonNumber != null && seasonNumber > 0) {
            "$title season $seasonNumber official trailer"
        } else if (!year.isNullOrBlank() && year.length >= 4) {
            val cleanYear = year.take(4)
            "$title $cleanYear official trailer"
        } else {
            "$title official trailer"
        }
    }

    internal fun pickBestTrailerMatch(
        metas: List<YouTubioMetaItem>,
        title: String,
        year: String?,
    ): YouTubioMetaItem? {
        val titleWords = title.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length > 2 }

        val negativeKeywords = listOf(
            "reaction",
            "review",
            "fan made",
            "fan-made",
            "fan trailer",
            "concept trailer",
            "parody",
            "spoof",
            "breakdown",
            "ending explained",
            "easter egg",
            "recap",
        )

        val candidates = metas.filter { item ->
            val name = item.name?.lowercase() ?: return@filter false

            // Skip anything matching negative keywords
            if (negativeKeywords.any { neg -> name.contains(neg) }) return@filter false

            // Skip if duration > 6 minutes (360 seconds) indicated in description or title
            if (hasDurationOverSixMinutes(name, item.description.orEmpty())) return@filter false

            // Must contain trailer or teaser
            val hasTrailerWord = name.contains("trailer") || name.contains("teaser") || name.contains("preview")
            if (!hasTrailerWord) return@filter false

            // Must contain at least one major title word
            if (titleWords.isNotEmpty() && !titleWords.any { word -> name.contains(word) }) return@filter false

            true
        }

        if (candidates.isEmpty()) {
            // Safe fallback: respect negative keywords & <= 6m duration guard
            val safePool = metas.filter { item ->
                val name = item.name?.lowercase() ?: return@filter false
                !negativeKeywords.any { neg -> name.contains(neg) } &&
                    !hasDurationOverSixMinutes(name, item.description.orEmpty())
            }
            return safePool.firstOrNull { it.name?.contains("trailer", ignoreCase = true) == true }
                ?: safePool.firstOrNull()
        }

        // Score candidates: prefer "official", trailer over teaser, matching year
        return candidates.maxByOrNull { item ->
            val name = item.name?.lowercase() ?: ""
            var score = 0
            if (name.contains("official trailer")) score += 20
            else if (name.contains("official")) score += 10

            if (name.contains("trailer")) score += 5
            if (!year.isNullOrBlank() && name.contains(year.take(4))) score += 8
            if (name.contains("teaser")) score += 2
            score
        }
    }

    private fun hasDurationOverSixMinutes(name: String, desc: String): Boolean {
        val text = "$name $desc".lowercase()
        // Check for (06:xx, 07:xx, 10:xx, etc.) or "7 minutes" or "10 mins"
        val minRegex = Regex("([6-9]|\\d{2,})\\s*(?:min|minute|m\\b)")
        val timeRegex = Regex("\\b0?([6-9]|\\d{2}):\\d{2}\\b")
        return minRegex.containsMatchIn(text) || timeRegex.containsMatchIn(text)
    }

    private fun buildCacheKey(title: String, year: String?, seasonNumber: Int?): String {
        val s = if (seasonNumber != null && seasonNumber > 0) "s$seasonNumber" else "mov"
        val y = year?.take(4) ?: "0000"
        val clean = title.lowercase().replace(Regex("[^a-z0-9]"), "")
        return "${clean}_${y}_$s"
    }

    suspend fun searchVideos(query: String, limit: Int = 12): List<Meta> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()
        val baseUrl = resolveBaseUrl() ?: return@withContext emptyList()
        val (_, _, metas) = withTimeoutOrNull(7_000L) {
            fetchCatalogCandidates(baseUrl, clean)
        } ?: return@withContext emptyList()

        metas.mapNotNull { item ->
            val itemId = item.id?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val itemTitle = item.name?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val yearText = item.releaseInfo?.toString()?.takeIf { it.isNotBlank() && it != "null" }
            Meta(
                id = itemId,
                type = "movie",
                name = itemTitle,
                poster = item.poster,
                background = item.poster,
                description = item.description,
                releaseInfo = yearText,
                addonId = "youtubio",
                addonName = "YouTubio (YouTube)",
            )
        }.take(limit)
    }

    suspend fun fetchMeta(id: String): Meta? = withContext(Dispatchers.IO) {
        val cleanId = id.trim()
        if (!cleanId.startsWith("yt_id:", ignoreCase = true)) return@withContext null
        val baseUrl = resolveBaseUrl() ?: return@withContext null
        val encodedId = URLEncoder.encode(cleanId, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%3A", ":")
        val url = "$baseUrl/meta/YouTube/$encodedId.json"
        val body = withTimeoutOrNull(6_000L) { HttpClients.getString(url) } ?: return@withContext null
        val meta = runCatching {
            HttpClients.gson.fromJson(body, com.sakib.mymoviehouse.data.model.MetaResponse::class.java)?.meta
        }.getOrNull() ?: return@withContext null
        meta.copy(
            type = if (meta.type.equals("YouTube", ignoreCase = true) || meta.type.isBlank()) "movie" else meta.type,
            addonId = meta.addonId ?: "youtubio",
            addonName = meta.addonName ?: "YouTubio (YouTube)",
        )
    }

    /**
     * Extracts full YouTube video streams from the YouTubio addon for:
     * 1) explicit `yt_id:...` / YouTube video IDs, or
     * 2) full-length title searches (e.g. Pakistani dramas, Turkish/Arabic YouTube episodes).
     */
    suspend fun resolveFullVideoStreams(
        id: String,
        title: String? = null,
        isSeries: Boolean = false,
        season: Int = 1,
        episode: Int = 1,
    ): List<Stream> = withContext(Dispatchers.IO) {
        val baseUrl = resolveBaseUrl() ?: return@withContext emptyList()
        if (id.startsWith("yt_id:", ignoreCase = true)) {
            return@withContext fetchStreamsForYouTubioId(baseUrl, id, title)
        }

        val cleanTitle = title?.trim().orEmpty()
        if (cleanTitle.isBlank()) return@withContext emptyList()
        val searchQuery = if (isSeries) {
            "$cleanTitle episode $episode"
        } else {
            "$cleanTitle full movie"
        }

        val (_, _, primaryMetas) = withTimeoutOrNull(7_000L) {
            fetchCatalogCandidates(baseUrl, searchQuery)
        } ?: Triple(false, 0L, emptyList())

        val metas = if (primaryMetas.isNotEmpty()) {
            primaryMetas
        } else {
            withTimeoutOrNull(6_000L) {
                fetchCatalogCandidates(baseUrl, cleanTitle)
            }?.third.orEmpty()
        }
        if (metas.isEmpty()) return@withContext emptyList()

        val ranked = rankFullVideoMatches(metas, cleanTitle, season, episode).take(2)
        coroutineScope {
            ranked.map { candidate ->
                async {
                    val candId = candidate.id?.trim().orEmpty()
                    if (candId.isBlank()) emptyList()
                    else fetchStreamsForYouTubioId(baseUrl, candId, candidate.name ?: cleanTitle)
                }
            }.awaitAll().flatten()
        }.distinctBy { "${it.url.orEmpty()}|${it.ytId.orEmpty()}|${it.externalUrl.orEmpty()}" }
    }

    private suspend fun fetchStreamsForYouTubioId(
        baseUrl: String,
        rawId: String,
        labelTitle: String?,
    ): List<Stream> {
        val matchedId = rawId.trim()
        val catalogYtId = when {
            matchedId.startsWith("yt_id:", ignoreCase = true) ->
                matchedId.substringAfter(":").trim().takeIf { it.isNotBlank() && !it.contains("::") }
            matchedId.matches(Regex("^[a-zA-Z0-9_-]{8,16}$")) -> matchedId
            else -> null
        }

        val encodedId = URLEncoder.encode(matchedId, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
            .replace("%3A", ":")
        val candidateEndpoints = listOf(
            "$baseUrl/stream/YouTube/$encodedId.json",
            "$baseUrl/stream/movie/$encodedId.json",
        )
        var parsedStreams: List<YouTubioStreamItem> = emptyList()
        for (endpoint in candidateEndpoints) {
            val res = withTimeoutOrNull(6_000L) {
                val (ok, _, body) = HttpClients.timedGetString(endpoint)
                if (ok && !body.isNullOrBlank()) {
                    runCatching { HttpClients.gson.fromJson(body, YouTubioStreamsResponse::class.java) }
                        .getOrNull()?.streams.orEmpty()
                } else emptyList()
            }.orEmpty()
            if (res.isNotEmpty()) {
                parsedStreams = res
                break
            }
        }

        val mapped = parsedStreams.mapNotNull { item ->
            val directUrl = item.url?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
            val extFromField = item.externalUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
            val resolvedYtId = item.ytId?.trim()?.takeIf { it.isNotBlank() }
                ?: extFromField?.takeIf { it.contains("v=") }?.substringAfter("v=")?.substringBefore("&")
                ?: catalogYtId
            val extUrl = extFromField ?: resolvedYtId?.let { "https://www.youtube.com/watch?v=$it" }
            if (directUrl == null && resolvedYtId == null && extUrl == null) return@mapNotNull null

            val qualityHint = Regex("(2160p|4K|1440p|1080p|720p|480p|360p)", RegexOption.IGNORE_CASE)
                .find("${item.name.orEmpty()} ${item.title.orEmpty()}")?.value?.uppercase()
                ?: if (directUrl != null) "HD" else "YouTube"
            Stream(
                name = item.name?.takeIf { it.isNotBlank() } ?: "[YouTubio] YouTube",
                title = item.title?.takeIf { it.isNotBlank() }
                    ?: item.description?.takeIf { it.isNotBlank() }
                    ?: labelTitle
                    ?: "YouTube Video",
                url = directUrl,
                rawUrl = directUrl ?: extUrl,
                externalUrl = extUrl,
                ytId = resolvedYtId,
                quality = qualityHint,
                size = if (directUrl != null) "Direct Stream" else "YouTube",
                addonId = "youtubio",
                addonName = "YouTubio (YouTube)",
                serverName = "YouTube",
                behaviorHints = if (directUrl != null) BehaviorHints(notWebReady = false) else null,
            )
        }

        if (mapped.isNotEmpty()) return mapped
        if (catalogYtId.isNullOrBlank()) return emptyList()

        val fallbackUrl = "https://www.youtube.com/watch?v=$catalogYtId"
        return listOf(
            Stream(
                name = "[YouTubio] YouTube Video",
                title = labelTitle ?: "YouTube Video",
                externalUrl = fallbackUrl,
                rawUrl = fallbackUrl,
                ytId = catalogYtId,
                quality = "HD",
                size = "YouTube",
                addonId = "youtubio",
                addonName = "YouTubio (YouTube)",
                serverName = "YouTube",
            )
        )
    }

    private fun rankFullVideoMatches(
        metas: List<YouTubioMetaItem>,
        title: String,
        season: Int,
        episode: Int,
    ): List<YouTubioMetaItem> {
        val tokens = title.lowercase()
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF\\u0980-\\u09FF ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
        return metas.filter { !it.id.isNullOrBlank() && !it.name.isNullOrBlank() }
            .sortedByDescending { item ->
                val hay = "${item.name.orEmpty()} ${item.description.orEmpty()}".lowercase()
                var score = 0
                tokens.forEach { tok -> if (hay.contains(tok)) score += 10 }
                if (hay.contains("full") || hay.contains("episode") || hay.contains("bölüm") || hay.contains("bolum")) score += 6
                if (episode > 0 && (hay.contains("ep $episode") || hay.contains("episode $episode") || hay.contains("$episode."))) score += 6
                if (season > 0 && hay.contains("season $season")) score += 3
                if (hay.contains("trailer") || hay.contains("teaser") || hay.contains("reaction") || hay.contains("review")) score -= 8
                score
            }
    }
}
