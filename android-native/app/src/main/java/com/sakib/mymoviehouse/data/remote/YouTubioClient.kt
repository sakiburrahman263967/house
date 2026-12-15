package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonParser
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
    val streamHeaders: Map<String, String> = emptyMap(),
)

data class DirectTrailerStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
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
 * On-Device Client for Trailer Search & Resolution:
 * - Fast YouTubio addon catalog check (bounded 2.2s timeout)
 * - Direct YouTube HTML search fallback (with consent cookie + ytInitialData parser)
 * - Direct stream extraction via YouTube Innertube (with matching X-YouTube-Client headers & User-Agent)
 *   supporting muxed MP4 (`formats`) and `hlsManifestUrl`, plus Invidious/Piped fallback
 * - Caches resolved trailer metadata in Room `http_cache` & PrefsStore
 */
object YouTubioClient {

    private const val DEFAULT_BASE_URL = "https://youtubio.elfhosted.com/%7B%7D"
    private const val YT_CONSENT_COOKIE = "SOCS=CAESHAgBEhJnd3NfMjAyMzA4MTAtMF9zZGEaAmVuIAEaBgiA_LyaBg"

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
        forceRefresh: Boolean = false,
    ): ResolvedTrailer? = resolveTrailerWithDiagnostics(title, year, seasonNumber, forceRefresh).trailer

    suspend fun resolveTrailerWithDiagnostics(
        title: String,
        year: String? = null,
        seasonNumber: Int? = null,
        forceRefresh: Boolean = false,
    ): TrailerResolveOutcome = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) {
            return@withContext TrailerResolveOutcome(
                diagnostics = TrailerResolveDiagnostics(manifestStatus = "skipped"),
            )
        }

        val baseUrl = resolveBaseUrl()
        val maskedHost = baseUrl?.let { AppLogger.maskUrl(it) } ?: "youtube-direct"
        val cacheKey = buildCacheKey(cleanTitle, year, seasonNumber)

        if (!forceRefresh) {
            val cachedRoom = HttpCacheRepository.getCachedTyped<ResolvedTrailer>(
                key = "youtubio|trailer_v2|$cacheKey",
                kind = CacheKind.OTHER,
                allowStale = true,
                addonId = "youtubio",
            )
            if (cachedRoom != null) {
                val baseTr = cachedRoom.value
                val nonExpiringUrl = baseTr.streamUrl?.takeIf { !it.contains("googlevideo.com", ignoreCase = true) }
                val resolvedDirect = if (nonExpiringUrl != null) {
                    DirectTrailerStream(nonExpiringUrl, baseTr.streamHeaders)
                } else {
                    resolveDirectTrailerStream(baseTr.ytId)
                }
                val tr = baseTr.copy(
                    streamUrl = resolvedDirect?.url,
                    streamHeaders = resolvedDirect?.headers.orEmpty(),
                )
                val streamInfo = if (tr.streamUrl != null) "cached+direct" else "cached(yt)"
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
            if (cached != null && cached != "NONE") {
                val parts = cached.split("|||")
                val ytId = parts.firstOrNull()?.trim()
                val trailerTitle = parts.getOrNull(1)?.trim() ?: "$cleanTitle Trailer"
                val cachedUrl = parts.getOrNull(2)?.trim()?.takeIf {
                    it.startsWith("http") && !it.contains("googlevideo.com", ignoreCase = true)
                }
                if (!ytId.isNullOrBlank()) {
                    val resolvedDirect = if (cachedUrl != null) {
                        DirectTrailerStream(cachedUrl)
                    } else {
                        resolveDirectTrailerStream(ytId)
                    }
                    val streamInfo = if (resolvedDirect?.url != null) "cached+direct" else "cached(yt)"
                    AppLogger.trailer("manifest=ok(cached) ytId=$ytId stream=$streamInfo host=$maskedHost")
                    return@withContext TrailerResolveOutcome(
                        trailer = ResolvedTrailer(
                            ytId = ytId,
                            title = trailerTitle,
                            streamUrl = resolvedDirect?.url,
                            streamHeaders = resolvedDirect?.headers.orEmpty(),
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
        }

        var manifestStatus = if (baseUrl == null) "yt_html" else "checking"
        var searchItemCount = 0
        var chosenYtId: String? = null
        var streamRequestResult = "not_run"

        try {
            withTimeout(12_000L) {
                var catSucceeded = false
                var totalCatMs = 0L
                val primaryQuery = buildQuery(cleanTitle, year, seasonNumber)
                var bestMeta: YouTubioMetaItem? = null

                // Tier 1: YouTubio addon catalog (strictly capped to 2.2s so failures don't starve search fallback)
                if (baseUrl != null) {
                    val (ok1, ms1, metas1) = fetchCatalogCandidates(baseUrl, primaryQuery)
                    totalCatMs += ms1
                    searchItemCount += metas1.size
                    if (ok1) {
                        catSucceeded = true
                        manifestStatus = "ok"
                        bestMeta = pickBestTrailerMatch(
                            metas1,
                            cleanTitle,
                            year,
                            isSeriesSeasonQuery = (seasonNumber != null && seasonNumber > 0),
                        )
                    } else {
                        manifestStatus = "addon_timeout"
                    }

                    if (bestMeta == null && ok1 && seasonNumber != null && seasonNumber > 0) {
                        val fallbackQuery = buildQuery(cleanTitle, year, null)
                        val (ok2, ms2, metas2) = fetchCatalogCandidates(baseUrl, fallbackQuery)
                        totalCatMs += ms2
                        searchItemCount += metas2.size
                        if (ok2) {
                            catSucceeded = true
                            bestMeta = pickBestTrailerMatch(metas2, cleanTitle, year, isSeriesSeasonQuery = false)
                        }
                    }
                }

                // Tier 2: Direct YouTube HTML search fallback (fast, no addon dependency)
                if (bestMeta == null) {
                    val ytHtmlMetas = searchYouTubeHtmlFallback(primaryQuery)
                    searchItemCount += ytHtmlMetas.size
                    if (ytHtmlMetas.isNotEmpty()) {
                        catSucceeded = true
                        manifestStatus = "yt_html"
                        bestMeta = pickBestTrailerMatch(
                            ytHtmlMetas,
                            cleanTitle,
                            year,
                            isSeriesSeasonQuery = (seasonNumber != null && seasonNumber > 0),
                        )
                        if (bestMeta == null && seasonNumber != null && seasonNumber > 0) {
                            bestMeta = pickBestTrailerMatch(ytHtmlMetas, cleanTitle, year, isSeriesSeasonQuery = false)
                        }
                    }
                    // If season-specific HTML query had no match, try general movie/series official trailer query
                    if (bestMeta == null && seasonNumber != null && seasonNumber > 0) {
                        val genQuery = buildQuery(cleanTitle, year, null)
                        val genMetas = searchYouTubeHtmlFallback(genQuery)
                        searchItemCount += genMetas.size
                        if (genMetas.isNotEmpty()) {
                            catSucceeded = true
                            manifestStatus = "yt_html"
                            bestMeta = pickBestTrailerMatch(genMetas, cleanTitle, year, isSeriesSeasonQuery = false)
                        }
                    }
                }

                val currentBestMeta = bestMeta
                val rawBestId = currentBestMeta?.id
                if (currentBestMeta == null || rawBestId.isNullOrBlank()) {
                    streamRequestResult = if (catSucceeded) "no_match" else "catalog_failed"
                    AppLogger.trailer("manifest=$manifestStatus items=$searchItemCount ytId=none stream=$streamRequestResult host=$maskedHost (${totalCatMs}ms)")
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

                var stMs = 0L
                var streams: List<YouTubioStreamItem> = emptyList()
                // Skip slow addon stream endpoint if we already resolved ytId directly from yt_html
                if (baseUrl != null && manifestStatus != "yt_html") {
                    val encodedId = URLEncoder.encode(matchedId, StandardCharsets.UTF_8.name()).replace("+", "%20")
                    val streamUrl = "$baseUrl/stream/YouTube/$encodedId.json"
                    val streamResult = withTimeoutOrNull(1_800L) {
                        val (stOk, elapsed, stBody) = HttpClients.timedGetString(streamUrl, useFastLan = true)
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
                } else {
                    streamRequestResult = "yt_direct"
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
                val addonStreamUrl = streams.firstNotNullOfOrNull { it.url?.takeIf { u -> u.startsWith("http") } }
                val resolvedDirect = if (addonStreamUrl != null) {
                    DirectTrailerStream(addonStreamUrl)
                } else {
                    resolveDirectTrailerStream(ytId)
                }

                val cachedStableUrl = addonStreamUrl?.takeIf { !it.contains("googlevideo.com", ignoreCase = true) }
                val cacheableResolved = ResolvedTrailer(
                    ytId = ytId,
                    title = resolvedTitle,
                    streamUrl = cachedStableUrl,
                )
                val resolved = ResolvedTrailer(
                    ytId = ytId,
                    title = resolvedTitle,
                    streamUrl = resolvedDirect?.url,
                    streamHeaders = resolvedDirect?.headers.orEmpty(),
                )
                HttpCacheRepository.putCachedObject(
                    key = "youtubio|trailer_v2|$cacheKey",
                    kind = CacheKind.OTHER,
                    value = cacheableResolved,
                    ttl = HttpCacheEngine.FetchTtl(
                        freshMs = PrefsStore.getTrailerFreshTtlMs(),
                        staleMs = PrefsStore.getTrailerStaleTtlMs(),
                    ),
                    addonId = "youtubio",
                )
                PrefsStore.setTrailerCache(
                    cacheKey,
                    listOfNotNull(ytId, resolvedTitle, cachedStableUrl).joinToString("|||"),
                )
                AppLogger.trailer(
                    "manifest=$manifestStatus items=$searchItemCount ytId=$ytId stream=$streamRequestResult directHost=${AppLogger.maskUrl(resolvedDirect?.url)} host=$maskedHost (${totalCatMs + stMs}ms)"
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
        val started = System.currentTimeMillis()
        val result = withTimeoutOrNull(2_200L) {
            HttpClients.timedGetString(catalogUrl, useFastLan = true)
        }
        val elapsed = System.currentTimeMillis() - started
        if (result == null) {
            AppLogger.trailer("YouTubio catalog timed out (>2200ms) host=${AppLogger.maskUrl(catalogUrl)}")
            return Triple(false, elapsed, emptyList())
        }
        val (catOk, catMs, catBody) = result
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

    private suspend fun searchYouTubeHtmlFallback(query: String): List<YouTubioMetaItem> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val searchUrl = "https://www.youtube.com/results?search_query=$encoded&hl=en&gl=US"
        val html = withTimeoutOrNull(3_500L) {
            HttpClients.getString(
                url = searchUrl,
                useFastLan = true,
                headers = mapOf(
                    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
                    "Accept-Language" to "en-US,en;q=0.9",
                    "Cookie" to YT_CONSENT_COOKIE,
                ),
            )
        }.orEmpty()
        if (html.isBlank()) return emptyList()

        val out = mutableListOf<YouTubioMetaItem>()
        val seen = HashSet<String>()

        fun addCandidate(vid: String?, rawTitle: String?, desc: String? = null) {
            val cleanVid = vid?.trim().orEmpty()
            if (!cleanVid.matches(Regex("^[a-zA-Z0-9_-]{11}$"))) return
            if (!seen.add(cleanVid)) return
            val cleanName = rawTitle.orEmpty()
                .replace("\\u0026", "&")
                .replace("\\\"", "\"")
                .replace("\\/", "/")
                .trim()
            if (cleanName.isNotBlank()) {
                out.add(YouTubioMetaItem(id = "yt_id:$cleanVid", type = "YouTube", name = cleanName, description = desc))
            }
        }

        // Primary: parse ytInitialData JSON safely so titles never bleed across adjacent results
        val initialDataJson = extractJsonObjectAfterMarker(html, "var ytInitialData = ")
            ?: extractJsonObjectAfterMarker(html, "window[\"ytInitialData\"] = ")
        if (!initialDataJson.isNullOrBlank()) {
            runCatching {
                val root = JsonParser.parseString(initialDataJson)
                collectYouTubeJsonRenderers(root, outLimit = 20) { vid, titleText, lengthText ->
                    addCandidate(vid, titleText, lengthText)
                }
            }
        }

        // Secondary: bounded regex fallback in case YouTube alters wrapper script name
        if (out.isEmpty()) {
            val regex = Regex(
                """"videoRenderer":\{"videoId":"([a-zA-Z0-9_-]{11})"[\s\S]{0,900}?"title":\{"runs":\[\{"text":"((?:[^"\\]|\\.)+)"\}\]""",
            )
            for (match in regex.findAll(html)) {
                addCandidate(match.groupValues[1], match.groupValues[2])
                if (out.size >= 18) break
            }
        }

        AppLogger.trailer("yt_html fallback query='$query' candidates=${out.size}")
        return out
    }

    private fun extractJsonObjectAfterMarker(html: String, marker: String): String? {
        val markerIdx = html.indexOf(marker)
        if (markerIdx < 0) return null
        val start = html.indexOf('{', markerIdx + marker.length)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        val maxEnd = minOf(html.length, start + 1_500_000)
        for (i in start until maxEnd) {
            val c = html[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\' && inString) {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return html.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun collectYouTubeJsonRenderers(
        node: com.google.gson.JsonElement?,
        outLimit: Int,
        foundCount: IntArray = intArrayOf(0),
        onFound: (vid: String, title: String, lengthText: String?) -> Unit,
    ) {
        if (node == null || foundCount[0] >= outLimit) return
        if (node.isJsonObject) {
            val obj = node.asJsonObject
            if (obj.has("videoRenderer")) {
                val vr = obj.getAsJsonObject("videoRenderer")
                val vid = vr?.get("videoId")?.asString
                val title = vr?.getAsJsonObject("title")?.let { t ->
                    t.get("simpleText")?.asString
                        ?: t.getAsJsonArray("runs")?.firstOrNull()?.asJsonObject?.get("text")?.asString
                }
                val length = vr?.getAsJsonObject("lengthText")?.get("simpleText")?.asString
                if (!vid.isNullOrBlank() && !title.isNullOrBlank()) {
                    foundCount[0]++
                    onFound(vid, title, length)
                }
            } else if (obj.has("lockupViewModel")) {
                val lvm = obj.getAsJsonObject("lockupViewModel")
                val vid = lvm?.get("contentId")?.asString
                val title = lvm?.getAsJsonObject("metadata")
                    ?.getAsJsonObject("lockupMetadataViewModel")
                    ?.getAsJsonObject("title")
                    ?.get("content")
                    ?.asString
                if (!vid.isNullOrBlank() && !title.isNullOrBlank()) {
                    foundCount[0]++
                    onFound(vid, title, null)
                }
            }
            for ((_, value) in obj.entrySet()) {
                if (foundCount[0] >= outLimit) return
                collectYouTubeJsonRenderers(value, outLimit, foundCount, onFound)
            }
        } else if (node.isJsonArray) {
            for (el in node.asJsonArray) {
                if (foundCount[0] >= outLimit) return
                collectYouTubeJsonRenderers(el, outLimit, foundCount, onFound)
            }
        }
    }

    /**
     * Legacy convenience wrapper returning only the URL string.
     */
    suspend fun resolveDirectTrailerUrl(ytId: String): String? =
        resolveDirectTrailerStream(ytId)?.url

    /**
     * Resolve a direct playable stream (muxed MP4 or HLS manifest) + required HTTP headers
     * for [ytId] via YouTube Innertube API (with Invidious/Piped fallback).
     */
    suspend fun resolveDirectTrailerStream(ytId: String): DirectTrailerStream? = withContext(Dispatchers.IO) {
        val cleanId = ytId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "")
        if (cleanId.length !in 6..20) return@withContext null

        data class ClientProfile(
            val name: String,
            val clientHeaderId: String,
            val version: String,
            val userAgent: String,
            val extraContext: String,
        )

        val profiles = listOf(
            ClientProfile(
                name = "ANDROID_VR",
                clientHeaderId = "28",
                version = "1.60.19",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                extraContext = "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\",\"osName\":\"Android\",\"osVersion\":\"12L\"",
            ),
            ClientProfile(
                name = "IOS",
                clientHeaderId = "5",
                version = "19.45.4",
                userAgent = "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)",
                extraContext = "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\",\"osName\":\"iPhone\",\"osVersion\":\"18.1.0.22B83\"",
            ),
            ClientProfile(
                name = "ANDROID",
                clientHeaderId = "3",
                version = "19.44.38",
                userAgent = "com.google.android.youtube/19.44.38 (Linux; U; Android 14; en_US) gzip",
                extraContext = "\"androidSdkVersion\":34,\"osName\":\"Android\",\"osVersion\":\"14\"",
            ),
        )

        for (profile in profiles) {
            val payload = """
                {
                  "videoId": "$cleanId",
                  "contentCheckOk": true,
                  "racyCheckOk": true,
                  "context": {
                    "client": {
                      "clientName": "${profile.name}",
                      "clientVersion": "${profile.version}",
                      ${profile.extraContext},
                      "hl": "en",
                      "gl": "US"
                    }
                  }
                }
            """.trimIndent()
            val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .post(body)
                .header("User-Agent", profile.userAgent)
                .header("X-YouTube-Client-Name", profile.clientHeaderId)
                .header("X-YouTube-Client-Version", profile.version)
                .header("Accept", "application/json")
                .header("Origin", "https://www.youtube.com")
                .build()

            val jsonStr = withTimeoutOrNull(2_400L) {
                executeCancellablePost(req)
            } ?: continue

            val resolvedUrl = runCatching {
                val root = JsonParser.parseString(jsonStr).asJsonObject
                val streamingData = root.getAsJsonObject("streamingData") ?: return@runCatching null
                val formats = streamingData.getAsJsonArray("formats")
                var bestUrl: String? = null
                var bestScore = -1
                if (formats != null) {
                    for (el in formats) {
                        val obj = el.asJsonObject
                        val url = obj.get("url")?.asString?.takeIf { it.startsWith("http") } ?: continue
                        val mime = obj.get("mimeType")?.asString?.lowercase().orEmpty()
                        if (!mime.contains("mp4")) continue
                        val height = obj.get("height")?.asInt ?: 0
                        val itag = obj.get("itag")?.asInt ?: 0
                        val score = when {
                            itag == 22 -> 1000
                            height >= 720 -> 900 + height
                            itag == 18 -> 500
                            else -> height
                        }
                        if (score > bestScore) {
                            bestScore = score
                            bestUrl = url
                        }
                    }
                }
                bestUrl ?: streamingData.get("hlsManifestUrl")?.asString?.takeIf { it.startsWith("http") }
            }.getOrNull()

            if (!resolvedUrl.isNullOrBlank()) {
                AppLogger.trailer("Innertube ${profile.name} resolved direct stream for ytId=$cleanId")
                return@withContext DirectTrailerStream(
                    url = resolvedUrl,
                    headers = mapOf("User-Agent" to profile.userAgent),
                )
            }
        }

        // Public Piped / Invidious lightweight JSON fallback if Innertube blocks this IP
        val externalDirect = resolveViaPublicMirror(cleanId)
        if (externalDirect != null) {
            return@withContext externalDirect
        }
        null
    }

    private suspend fun executeCancellablePost(req: Request): String? =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val call = HttpClients.fastLanClient.newCall(req)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (cont.isActive) cont.resumeWith(Result.success(null))
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    val text = runCatching {
                        response.use { resp ->
                            if (resp.isSuccessful) resp.body?.string() else null
                        }
                    }.getOrNull()
                    if (cont.isActive) cont.resumeWith(Result.success(text))
                }
            })
        }

    private suspend fun resolveViaPublicMirror(cleanId: String): DirectTrailerStream? {
        val pipedBases = listOf("https://pipedapi.kavin.rocks", "https://pipedapi.adminforge.de")
        for (base in pipedBases) {
            val body = withTimeoutOrNull(2_000L) {
                HttpClients.getString("$base/streams/$cleanId", useFastLan = true)
            } ?: continue
            val direct = runCatching {
                val root = JsonParser.parseString(body).asJsonObject
                val hls = root.get("hls")?.asString?.takeIf { it.startsWith("http") }
                val videoStreams = root.getAsJsonArray("videoStreams")
                var mp4Url: String? = null
                var bestHeight = -1
                if (videoStreams != null) {
                    for (el in videoStreams) {
                        val obj = el.asJsonObject
                        val videoOnly = obj.get("videoOnly")?.asBoolean ?: true
                        if (videoOnly) continue
                        val url = obj.get("url")?.asString?.takeIf { it.startsWith("http") } ?: continue
                        val mime = obj.get("mimeType")?.asString?.lowercase().orEmpty()
                        if (!mime.contains("mp4")) continue
                        val quality = obj.get("quality")?.asString.orEmpty()
                        val h = Regex("(\\d{3,4})p").find(quality)?.groupValues?.get(1)?.toIntOrNull() ?: 360
                        if (h > bestHeight && h <= 1080) {
                            bestHeight = h
                            mp4Url = url
                        }
                    }
                }
                (mp4Url ?: hls)?.let { DirectTrailerStream(url = it) }
            }.getOrNull()
            if (direct != null) {
                AppLogger.trailer("Piped mirror resolved direct stream for ytId=$cleanId")
                return direct
            }
        }
        return null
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

    private fun collapseDottedAcronyms(text: String): String {
        return text.lowercase().replace(Regex("\\b(?:[a-z0-9]\\.){1,5}[a-z0-9]\\b")) { m ->
            m.value.replace(".", "")
        }
    }

    internal fun pickBestTrailerMatch(
        metas: List<YouTubioMetaItem>,
        title: String,
        year: String?,
        isSeriesSeasonQuery: Boolean = false,
    ): YouTubioMetaItem? {
        val rawTokens = collapseDottedAcronyms(title)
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

            if (negativeKeywords.any { neg -> name.contains(neg) }) return@filter false
            if (hasDurationOverSixMinutes(name, item.description.orEmpty())) return@filter false

            val hasTrailerWord = name.contains("trailer") || name.contains("teaser")
            if (!hasTrailerWord) return@filter false

            val candTokens = collapseDottedAcronyms(name)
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

            if (distinctiveTokens.size == 1 && rawTokens.size == 1) {
                val single = distinctiveTokens.first()
                if (!Regex("\\b${Regex.escape(single)}\\b").containsMatchIn(collapseDottedAcronyms(name))) {
                    return@filter false
                }
            }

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
                    val minAllowedYear = targetYearInt - 2
                    val yearOk = candYears.any { y -> y in minAllowedYear..maxAllowedYear }
                    if (!yearOk) return@filter false
                }
            }

            true
        }

        if (candidates.isEmpty()) return null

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
