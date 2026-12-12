package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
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
 * - Strict 8-second outer timeout, fails silently without dialogs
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
            key = "youtubio|trailer_v2|$cacheKey",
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
            withTimeout(8_000L) {
                if (lastManifestCheckOk != true) {
                    val manifestUrl = "$baseUrl/manifest.json"
                    val mResult = withTimeoutOrNull(1_500L) {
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
                    bestMeta = pickBestTrailerMatch(metas1, cleanTitle, year, isSeriesSeasonQuery = (seasonNumber != null && seasonNumber > 0))
                }

                // Fallback to general official trailer if season-specific search yielded no match
                if (bestMeta == null && seasonNumber != null && seasonNumber > 0) {
                    val fallbackQuery = buildQuery(cleanTitle, year, null)
                    val (ok2, ms2, metas2) = fetchCatalogCandidates(baseUrl, fallbackQuery)
                    totalCatMs += ms2
                    searchItemCount += metas2.size
                    if (ok2) {
                        catSucceeded = true
                        bestMeta = pickBestTrailerMatch(metas2, cleanTitle, year, isSeriesSeasonQuery = false)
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
                val streamResult = withTimeoutOrNull(2_000L) {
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
                    key = "youtubio|trailer_v2|$cacheKey",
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
        isSeriesSeasonQuery: Boolean = false,
    ): YouTubioMetaItem? {
        val rawTokens = title.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        if (rawTokens.isEmpty()) return null

        val stopWords = setOf("the", "a", "an", "of", "and", "in", "on", "to", "for", "at", "by")
        val distinctiveTokens = rawTokens.filter { it !in stopWords }.ifEmpty { rawTokens }
        val targetYearInt = year?.trim()?.take(4)?.toIntOrNull()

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
            "deleted scene",
            "movie scene",
            "interview",
            "behind the scenes",
            "featurette",
            "soundtrack",
            "full movie",
            "full episode",
            "audition",
        )

        val yearRegex = Regex("\\b(19\\d{2}|20\\d{2})\\b")

        val candidates = metas.filter { item ->
            val rawName = item.name?.trim().orEmpty()
            if (rawName.isBlank()) return@filter false
            val name = rawName.lowercase()

            // Skip anything matching negative keywords
            if (negativeKeywords.any { neg -> name.contains(neg) }) return@filter false

            // Skip if duration > 6 minutes (360 seconds) indicated in description or title
            if (hasDurationOverSixMinutes(name, item.description.orEmpty())) return@filter false

            // Must contain trailer or teaser
            val hasTrailerWord = name.contains("trailer") || name.contains("teaser")
            if (!hasTrailerWord) return@filter false

            // Strict whole-word title token match (prevents unrelated videos like a woman in a diner)
            val candTokens = name
                .replace(Regex("[^a-z0-9 ]"), " ")
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() }
                .toSet()

            val matchedDistinctive = distinctiveTokens.count { tok -> tok in candTokens }
            val requiredMatches = when {
                distinctiveTokens.size <= 3 -> distinctiveTokens.size
                else -> (distinctiveTokens.size - 1).coerceAtLeast(3)
            }
            if (matchedDistinctive < requiredMatches) return@filter false

            // Also verify contiguous phrase containment for single-word short titles or ambiguous words
            if (distinctiveTokens.size == 1 && rawTokens.size == 1) {
                val single = distinctiveTokens.first()
                if (!Regex("\\b${Regex.escape(single)}\\b").containsMatchIn(name)) return@filter false
            }

            // If target year is known and candidate title specifies a release year, enforce year proximity
            // Classic/ongoing series (e.g. The Simpsons 1989 -> Season 36 2024) legitimately have newer season trailers.
            if (targetYearInt != null) {
                val candYears = yearRegex.findAll(name).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
                if (candYears.isNotEmpty()) {
                    val looksLikeSeriesSeason = isSeriesSeasonQuery ||
                        Regex("\\b(?:season\\s*\\d+|series\\s*\\d+|s\\d{1,2})\\b", RegexOption.IGNORE_CASE).containsMatchIn(name)
                    val maxAllowedYear = if (looksLikeSeriesSeason) {
                        maxOf(targetYearInt + 60, 2030)
                    } else {
                        targetYearInt + 2
                    }
                    val minAllowedYear = targetYearInt - 1
                    val yearOk = candYears.any { y -> y in minAllowedYear..maxAllowedYear }
                    if (!yearOk) return@filter false
                }
            }

            true
        }

        // Strict guarantee: NEVER fall back to an unrelated video when candidates is empty
        if (candidates.isEmpty()) return null

        // Score candidates: prefer "official trailer", matching year, trailer over teaser
        return candidates.maxByOrNull { item ->
            val name = item.name?.lowercase() ?: ""
            var score = 0
            if (name.contains("official trailer")) score += 25
            else if (name.contains("official")) score += 12

            if (name.contains("trailer")) score += 8
            if (targetYearInt != null && name.contains(targetYearInt.toString())) score += 10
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
        return "v2_${clean}_${y}_$s"
    }
}
