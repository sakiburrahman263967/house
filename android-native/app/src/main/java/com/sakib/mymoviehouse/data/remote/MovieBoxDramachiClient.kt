package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.StoredMovieBoxSession
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.model.Video
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.Random
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

/**
 * Pure on-device ports of backend/providers/moviebox.js and backend/providers/dramachi.js.
 * - MovieBox: 30-byte HMAC-MD5 request signing, x-client-token, visitor JWT login,
 *   resourceDetectors[].resolutionList[] signed CDN extraction, multi-audio dubs,
 *   play-info/resource fallbacks, and external captions.
 * - Dramachi: api.nodeobjects.com JSON search, title_v2 details, eplist, and getFile CDN URL resolution.
 */
object MovieBoxDramachiClient {

    private val HOST_POOL = listOf(
        "https://api6.aoneroom.com",
        "https://api5.aoneroom.com",
        "https://api4.aoneroom.com",
        "https://api4sg.aoneroom.com",
        "https://api3.aoneroom.com",
        "https://api6sg.aoneroom.com",
        "https://api.inmoviebox.com",
    )

    private const val STREAM_REFERER = "https://sportslive.wine"

    private val mbHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(4000, TimeUnit.MILLISECONDS)
            .callTimeout(4500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val SIGNATURE_SECRET = byteArrayOf(
        0xef.toByte(), 0xa8.toByte(), 0x91.toByte(), 0x97.toByte(), 0x4e.toByte(),
        0xec.toByte(), 0xd3.toByte(), 0x14.toByte(), 0x8d.toByte(), 0xf6.toByte(),
        0x3a.toByte(), 0xa6.toByte(), 0x11.toByte(), 0x60.toByte(), 0x2d.toByte(),
        0xef.toByte(), 0xd1.toByte(), 0x01.toByte(), 0x25.toByte(), 0x9b.toByte(),
        0xa5.toByte(), 0x21.toByte(), 0x02.toByte(), 0x2c.toByte(), 0x57.toByte(),
        0xae.toByte(), 0x05.toByte(), 0x66.toByte(), 0xbd.toByte(), 0x8e.toByte(),
    )

    private val RETRY_CODES = setOf(403, 406, 407, 429, 500, 502, 503, 504)
    private const val SIGNATURE_BODY_MAX_BYTES = 102400
    private const val STOCK_CERT_SHA256 = "03d4b741632d136bc23e2de4c6adcdb7712f1980b619c183221801730bbd0410"
    private const val BUILD_TAG_SALT = "oneroom"
    private const val DRAMACHI_BASE = "https://api.nodeobjects.com/"
    private const val DRAMACHI_THUMB_BASE = "https://static.nodeobjects.com/thumbnail/"
    private const val DRAMACHI_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val rng = Random()
    private val sessionMutex = Mutex()

    @Volatile
    private var activeHostIdx = 0

    @Volatile
    private var sessionToken: String? = null

    @Volatile
    private var sessionUserId: String? = null

    @Volatile
    private var sessionExpiresAt: Long? = null

    @Volatile
    private var sessionCreatedAt: Long = 0L

    private val mbSearchCache = ConcurrentHashMap<String, List<Meta>>()
    private val mbDetailsCache = ConcurrentHashMap<String, JsonObject>()
    private val drSearchCache = ConcurrentHashMap<String, List<Meta>>()
    private val drDetailsCache = ConcurrentHashMap<String, JsonObject>()

    private val clientIdentity: Pair<String, String> by lazy {
        val androidVersions = listOf("11" to "RP1A.200720.011", "12" to "S1B.220414.015", "13" to "TQ2A.230405.003")
        val models = listOf("23078RKD5C", "2201117TY", "22101316G", "M2012K11AG")
        val vCode = 50020119
        val av = androidVersions[rng.nextInt(androidVersions.size)]
        val model = models[rng.nextInt(models.size)]
        val ua = "com.community.oneroom/$vCode (Linux; U; Android ${av.first}; $model; Build/${av.second}; Cronet/135.0.7012.3)"
        val devId = buildString {
            val hex = "0123456789abcdef"
            repeat(32) { append(hex[rng.nextInt(16)]) }
        }
        val info = JSONObject().apply {
            put("package_name", "com.community.oneroom")
            put("version_name", "4.0.01.0813.03")
            put("version_code", vCode)
            put("os", "android")
            put("os_version", av.first)
            put("install_ch", "ps")
            put("device_id", devId)
            put("install_store", "ps")
            put("gaid", UUID.randomUUID().toString())
            put("brand", "Redmi")
            put("model", model)
            put("system_language", "en")
            put("net", "NETWORK_WIFI")
            put("region", "US")
            put("timezone", "Asia/Kolkata")
            put("sp_code", "40401")
            put("X-Play-Mode", "2")
        }.toString()
        ua to info
    }

    private val spoofedIp: String by lazy {
        val prefixes = listOf("103.241", "49.36", "117.195", "106.198", "122.162", "157.32", "182.70")
        "${prefixes[rng.nextInt(prefixes.size)]}.${1 + rng.nextInt(250)}.${1 + rng.nextInt(250)}"
    }

    val movieBoxUserAgent: String
        get() = clientIdentity.first

    // ─── MovieBox Public API ───
    suspend fun getMovieBoxHomepage(tabId: String = "0", page: Int = 1): List<Pair<String, List<Meta>>> {
        val path = "/wefeed-mobile-bff/tab-operating?page=${page.coerceAtLeast(1)}&tabId=${enc(tabId)}&version="
        val payload = runCatching { mbRequest("GET", path, null) }.getOrNull() ?: return emptyList()
        val data = payload.obj("data") ?: payload
        val sectionsArr = data.getAsJsonArray("items")
            ?: data.getAsJsonArray("operatingList")
            ?: return emptyList()
        val out = mutableListOf<Pair<String, List<Meta>>>()
        for (el in sectionsArr) {
            if (!el.isJsonObject) continue
            val sec = el.asJsonObject
            val heading = sec.str("title").orEmpty().ifBlank { "Featured" }
            val metas = mutableListOf<Meta>()
            val bannerItems = sec.obj("banner")?.getAsJsonArray("items")
            val subjectList = sec.getAsJsonArray("subjects")
                ?: sec.obj("customData")?.getAsJsonArray("items")
                ?: bannerItems
            if (subjectList != null) {
                for (sEl in subjectList) {
                    if (!sEl.isJsonObject) continue
                    val rawObj = sEl.asJsonObject
                    val subj = rawObj.obj("subject") ?: rawObj
                    val sid = subj.str("subjectId") ?: subj.str("id") ?: rawObj.str("subjectId") ?: continue
                    val title = cleanMovieBoxTitle(subj.str("title") ?: subj.str("name") ?: rawObj.str("title") ?: continue)
                    val stype = subj.int("subjectType") ?: subj.int("stype") ?: rawObj.int("subjectType") ?: 1
                    val poster = subj.obj("cover")?.str("url")
                        ?: subj.str("coverUrl")
                        ?: subj.str("poster")
                        ?: rawObj.obj("image")?.str("url")
                    val year = extractYear(subj.str("releaseDate") ?: subj.str("year"))
                    metas.add(
                        Meta(
                            id = "mb:$sid",
                            type = if (stype == 2) "series" else "movie",
                            name = title,
                            title = title,
                            poster = poster,
                            background = poster,
                            year = year,
                            releaseInfo = year,
                            addonId = "moviebox-tui",
                            addonName = "MovieBox Sources",
                        )
                    )
                }
            }
            if (metas.isNotEmpty()) {
                out.add(heading to metas.distinctBy { it.id })
            }
        }
        return out
    }

    suspend fun searchMovieBox(query: String): List<Meta> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        mbSearchCache[q.lowercase()]?.let { return it }

        return try {
            val body = JSONObject().apply {
                put("keyword", q)
                put("page", 1)
                put("perPage", 15)
                put("subjectType", 0)
            }.toString()
            val payload = mbRequest("POST", "/wefeed-mobile-bff/subject-api/search/v2", body)
                ?: return emptyList()
            val items = parseMbSearchItems(payload)
            if (items.isNotEmpty()) mbSearchCache[q.lowercase()] = items
            items
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getMovieBoxMeta(id: String): Meta? {
        val sid = id.removePrefix("mb:").substringBefore(":").trim()
        if (sid.isBlank()) return null
        val details = fetchMbDetails(sid) ?: return null
        val subject = details.obj("data")?.obj("subject")
            ?: details.obj("subject")
            ?: details
        val stype = subject.int("subjectType") ?: subject.int("stype") ?: 1
        val type = if (stype == 2) "series" else "movie"
        val title = subject.str("title") ?: "Unknown"
        val release = extractYear(subject.str("releaseDate") ?: subject.str("year"))
        val poster = subject.obj("cover")?.str("url") ?: subject.str("coverUrl")
        val duration = subject.int("duration")
        val runtime = if (duration != null && duration > 0) "${(duration + 30) / 60} min" else null
        val rating = subject.str("imdbRatingValue") ?: subject.str("rating")
        val genres = subject.getAsJsonArray("genre")?.mapNotNull { it.asStringOrNull() }
            ?: subject.getAsJsonArray("genres")?.mapNotNull { it.asStringOrNull() }
            ?: emptyList()
        val cast = subject.str("stars").orEmpty().split(",").mapNotNull {
            val clean = it.trim()
            if (clean.isNotBlank()) CastMember(name = clean) else null
        }
        val director = subject.str("director").orEmpty().split(",").map { it.trim() }.filter { it.isNotBlank() }

        val seasonsRaw = details.get("seasons") ?: subject.get("seasons")
        val seasonsArr = when {
            seasonsRaw != null && seasonsRaw.isJsonArray -> seasonsRaw.asJsonArray
            seasonsRaw != null && seasonsRaw.isJsonObject -> seasonsRaw.asJsonObject.getAsJsonArray("seasons") ?: JsonArray()
            else -> JsonArray()
        }
        val seasons = mutableListOf<Season>()
        val videos = mutableListOf<Video>()
        var totalEps = 0
        for (sEl in seasonsArr) {
            if (!sEl.isJsonObject) continue
            val sObj = sEl.asJsonObject
            val seNum = sObj.int("se") ?: 1
            val epNums = mutableListOf<Int>()
            val epArr = sObj.getAsJsonArray("episodeNumbers")
            if (epArr != null) {
                epArr.mapNotNull { it.asIntOrNull() }.filter { it > 0 }.forEach { epNums.add(it) }
            } else {
                val maxEp = sObj.int("maxEp") ?: 0
                for (n in 1..maxEp) epNums.add(n)
            }
            epNums.forEach { ep ->
                videos.add(Video(id = "mb:$sid:$seNum:$ep", season = seNum, number = ep))
            }
            totalEps += epNums.size
            seasons.add(Season(seasonNumber = seNum, name = "Season $seNum", episodeCount = epNums.size))
        }

        return Meta(
            id = "mb:$sid",
            type = type,
            name = title,
            title = title,
            poster = poster,
            background = poster,
            description = subject.str("description") ?: subject.str("intro"),
            year = release,
            releaseInfo = release,
            runtime = runtime,
            imdbRating = rating,
            genres = genres,
            cast = cast,
            director = director,
            seasons = seasons,
            totalSeasons = seasons.size,
            totalEpisodes = totalEps,
            videos = if (type == "series") videos else emptyList(),
        )
    }

    suspend fun getMovieBoxStreams(
        title: String,
        year: String?,
        type: String,
        season: Int = 0,
        episode: Int = 0,
        explicitId: String? = null,
    ): List<Stream> = coroutineScope {
        val subjectId = if (explicitId != null && explicitId.startsWith("mb:")) {
            explicitId.removePrefix("mb:").substringBefore(":")
        } else {
            resolveBestMovieBoxSubjectId(title, year, type)
        } ?: return@coroutineScope emptyList()

        val detailsJob = async { runCatching { fetchMbDetails(subjectId) }.getOrNull() }
        val playInfoJob = async { runCatching { fetchMbPlayInfo(subjectId, season, episode) }.getOrNull() }
        val resourcesV2Job = async { runCatching { fetchMbResourcesV2(subjectId, season, episode) }.getOrNull() }

        val details = detailsJob.await()
        val allStreams = mutableListOf<Stream>()

        if (details != null) {
            allStreams.addAll(detectorToStreams(details, season, episode, audioLang = null))

            // Fetch other audio dubs (Hindi, Tamil, Telugu, Bangla, English, etc.)
            val dubs = details.obj("data")?.getAsJsonArray("dubs")
                ?: details.getAsJsonArray("dubs")
                ?: JsonArray()
            val otherDubs = dubs.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
                .filter {
                    val dId = it.str("subjectId")
                    !dId.isNullOrBlank() && dId != subjectId
                }
                .take(8)

            if (otherDubs.isNotEmpty()) {
                val dubResults = otherDubs.map { dub ->
                    async {
                        val dId = dub.str("subjectId") ?: return@async emptyList()
                        val langLabel = dub.str("lanName") ?: dub.str("lanCode") ?: "Dub"
                        val dDetails = runCatching { fetchMbDetails(dId) }.getOrNull() ?: return@async emptyList()
                        detectorToStreams(dDetails, season, episode, audioLang = langLabel)
                    }
                }.awaitAll().flatten()
                allStreams.addAll(dubResults)
            }
        }

        playInfoJob.await()?.let { allStreams.addAll(playInfoToStreams(it, title, season, episode)) }

        val resV2 = resourcesV2Job.await()
        if (resV2 != null) {
            allStreams.addAll(resourcePayloadToStreams(resV2, subjectId, season, episode))
        }
        if (allStreams.isEmpty() && resV2 == null) {
            runCatching { fetchMbResources(subjectId, season, episode) }.getOrNull()?.let {
                allStreams.addAll(resourcePayloadToStreams(it, subjectId, season, episode))
            }
        }

        val ranked = allStreams
            .distinctBy { it.url?.substringBefore('?').orEmpty().ifBlank { "${it.name}|${it.quality}" } }
            .sortedWith(
                compareByDescending<Stream> {
                    Regex("(\\d{3,4})").find(it.quality.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0
                }.thenByDescending { parseDisplaySizeBytes(it.size) }
            )
        ranked.take(40)
    }

    suspend fun getMovieBoxSubtitles(
        title: String,
        year: String?,
        type: String,
        season: Int = 0,
        episode: Int = 0,
        explicitId: String? = null,
    ): List<SubtitleTrack> = coroutineScope {
        val subjectId = if (explicitId != null && explicitId.startsWith("mb:")) {
            explicitId.removePrefix("mb:").substringBefore(":")
        } else {
            resolveBestMovieBoxSubjectId(title, year, type)
        } ?: return@coroutineScope emptyList()

        val details = fetchMbDetails(subjectId) ?: return@coroutineScope emptyList()
        val data = details.obj("data") ?: details
        val detectors = data.getAsJsonArray("resourceDetectors") ?: JsonArray()
        val resourceIds = linkedSetOf<String>()

        for (detEl in detectors) {
            if (!detEl.isJsonObject) continue
            val entries = detEl.asJsonObject.getAsJsonArray("resolutionList") ?: continue
            for (entEl in entries) {
                if (!entEl.isJsonObject) continue
                val e = entEl.asJsonObject
                if (season > 0 || episode > 0) {
                    val se = e.int("se")
                    val ep = e.int("ep")
                    val match = (se == null || se == season) && (ep == null || ep == episode)
                    if (!match) continue
                }
                val rId = e.str("resourceId") ?: e.str("id")
                if (!rId.isNullOrBlank()) resourceIds.add(rId)
            }
        }
        if (resourceIds.isEmpty()) {
            val playInfo = runCatching { fetchMbPlayInfo(subjectId, season, episode) }.getOrNull()
            val streams = playInfo?.getAsJsonArray("streams") ?: playInfo?.obj("data")?.getAsJsonArray("streams") ?: JsonArray()
            for (el in streams) {
                val rId = el.takeIf { it.isJsonObject }?.asJsonObject?.str("id")
                if (!rId.isNullOrBlank()) resourceIds.add(rId)
            }
        }
        if (resourceIds.isEmpty()) return@coroutineScope emptyList()

        val tracks = mutableListOf<SubtitleTrack>()
        val seenUrls = HashSet<String>()
        val settled = resourceIds.take(3).map { rid ->
            async {
                runCatching {
                    val path = "/wefeed-mobile-bff/subject-api/get-ext-captions?subjectId=${enc(subjectId)}&resourceId=${enc(rid)}"
                    mbRequest("GET", path, null)
                }.getOrNull()
            }
        }.awaitAll()

        for (payload in settled) {
            if (payload == null) continue
            val captions = payload.getAsJsonArray("extCaptions")
                ?: payload.obj("data")?.getAsJsonArray("extCaptions")
                ?: continue
            for (capEl in captions) {
                if (!capEl.isJsonObject) continue
                val cap = capEl.asJsonObject
                val rawUrl = cap.str("url") ?: continue
                if (rawUrl.contains("aa348f2541d13ffe")) continue
                val langName = (cap.str("lanName") ?: cap.str("lan") ?: "Subtitle").trim()
                val capSize = cap.longVal("size") ?: 0L
                if (capSize in 1L..50L) continue
                if (langName.equals("in", ignoreCase = true) && capSize <= 100L) continue
                if (!seenUrls.add(rawUrl)) continue
                tracks.add(
                    SubtitleTrack(
                        id = "mb-sub-${tracks.size + 1}",
                        url = rawUrl,
                        lang = languageToCode(langName),
                        name = langName,
                        addonId = "moviebox-tui",
                        addonName = "MovieBox Sources",
                    )
                )
            }
        }
        tracks
    }

    // ─── Dramachi Public API ───
    suspend fun searchDramachi(query: String): List<Meta> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        drSearchCache[q.lowercase()]?.let { return it }

        return try {
            val payload = dramachiGet("interface=search&q=${enc(q)}&filter=all&page=1") ?: return emptyList()
            val arr = payload.getAsJsonArray("data") ?: return emptyList()
            val results = arr.mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val item = el.asJsonObject
                val id = item.str("id") ?: return@mapNotNull null
                val content = item.str("content")?.lowercase().orEmpty()
                val isMovie = content == "movies" || content == "movie"
                val title = item.str("title") ?: "Unknown"
                val thumb = item.str("thumb")?.let { raw ->
                    if (raw.startsWith("http", true)) raw else "$DRAMACHI_THUMB_BASE${raw.trimStart('/')}"
                }
                val yr = item.str("year")
                Meta(
                    id = "dr:$id",
                    type = if (isMovie) "movie" else "series",
                    name = title,
                    title = title,
                    poster = thumb,
                    background = thumb,
                    year = yr,
                    releaseInfo = yr,
                    addonId = "dramachi",
                    addonName = "Dramachi",
                )
            }
            if (results.isNotEmpty()) drSearchCache[q.lowercase()] = results
            results
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getDramachiMeta(id: String): Meta? {
        val titleId = id.removePrefix("dr:").substringBefore("::").substringBefore(":").trim()
        if (titleId.isBlank()) return null
        val payload = fetchDrDetails(titleId) ?: return null
        val album = payload.getAsJsonArray("album")?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return null
        val content = album.str("content")?.lowercase().orEmpty()
        val isMovie = content == "movies" || content == "movie"
        val thumb = album.str("thumb")?.let { raw ->
            if (raw.startsWith("http", true)) raw else "$DRAMACHI_THUMB_BASE${raw.trimStart('/')}"
        }
        val genres = album.str("genres").orEmpty().split(",").map { it.trim() }.filter { it.isNotBlank() }
        val cast = payload.getAsJsonArray("cast")?.mapNotNull { el ->
            el.takeIf { it.isJsonObject }?.asJsonObject?.str("name")?.let { CastMember(name = it) }
        }.orEmpty()
        val directors = album.str("director").orEmpty().split(",").map { it.trim() }.filter { it.isNotBlank() }
        val seasonsObj = payload.obj("seasons")
        val seasons = seasonsObj?.keySet()?.sortedBy { extractLeadingSeason(it) ?: Int.MAX_VALUE }
            ?.mapIndexed { idx, k ->
                Season(seasonNumber = extractLeadingSeason(k) ?: (idx + 1), name = k)
            }.orEmpty()

        return Meta(
            id = id.ifBlank { "dr:$titleId" },
            type = if (isMovie) "movie" else "series",
            name = album.str("title") ?: "Unknown",
            poster = thumb,
            background = thumb,
            description = album.str("storyline") ?: "",
            year = album.str("year").orEmpty(),
            releaseInfo = album.str("year").orEmpty(),
            genres = genres,
            cast = cast,
            director = directors,
            seasons = seasons,
            totalSeasons = seasons.size,
        )
    }

    suspend fun getDramachiStreams(
        title: String,
        type: String,
        season: Int = 0,
        episode: Int = 0,
        explicitId: String? = null,
    ): List<Stream> = coroutineScope {
        val titleId = if (!explicitId.isNullOrBlank() && explicitId.startsWith("dr:")) {
            explicitId.removePrefix("dr:").substringBefore("::").substringBefore(":")
        } else {
            val hits = searchDramachi(title)
            val norm = title.trim().lowercase()
            val wanted = if (type == "series" || type == "tv") "series" else "movie"
            hits.firstOrNull { it.displayTitle.lowercase() == norm && it.type == wanted }?.id?.removePrefix("dr:")
                ?: hits.firstOrNull { it.type == wanted }?.id?.removePrefix("dr:")
                ?: hits.firstOrNull()?.id?.removePrefix("dr:")
        } ?: return@coroutineScope emptyList()

        val details = fetchDrDetails(titleId) ?: return@coroutineScope emptyList()
        val rip = resolveDrRip(details, season)
        val epPayload = dramachiGet("interface=eplist&season=${enc(rip)}&id=${enc(titleId)}") ?: return@coroutineScope emptyList()
        val episodes = epPayload.getAsJsonArray("episode_list")
            ?.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
            ?.sortedBy { parseDrEpisodeNum(it.str("f_title").orEmpty()) ?: Int.MAX_VALUE }
            .orEmpty()
        if (episodes.isEmpty()) return@coroutineScope emptyList()

        val matched = if (season == 0 && episode == 0) {
            episodes
        } else {
            val exact = episodes.filter { parseDrEpisodeNum(it.str("f_title").orEmpty()) == episode }
            when {
                exact.isNotEmpty() -> exact
                episode > 0 && episode <= episodes.size -> listOf(episodes[episode - 1])
                else -> emptyList()
            }
        }
        val resolvable = matched.filter {
            !it.str("fid").isNullOrBlank() && !it.str("disk").isNullOrBlank()
        }.take(6)

        resolvable.map { ep ->
            async {
                val fid = ep.str("fid") ?: return@async null
                val disk = ep.str("disk") ?: return@async null
                val filePayload = dramachiGet("interface=getFile&fid=${enc(fid)}&findex=${enc(disk)}")
                    ?: return@async null
                val host = filePayload.obj("hostInfo")?.str("host")?.trimEnd('/') ?: return@async null
                val fInfo = filePayload.getAsJsonArray("fileInfo")?.firstOrNull()?.asJsonObject ?: return@async null
                val rawUrl = fInfo.str("url")?.trimStart('/') ?: return@async null
                val directUrl = "https://$host/cdn/$rawUrl"
                val quality = ep.str("quality")?.uppercase() ?: "HD"
                val size = ep.str("size")?.takeIf { it.isNotBlank() }
                val label = ep.str("f_title").orEmpty().ifBlank { fInfo.str("filename") ?: title }
                Stream(
                    url = directUrl,
                    rawUrl = directUrl,
                    name = "[Dramachi] $label $quality",
                    title = "Dramachi • $label ($quality)",
                    quality = quality,
                    size = size,
                    addonId = "dramachi",
                    addonName = "Dramachi",
                    serverName = "Dramachi",
                    behaviorHints = BehaviorHints(
                        notWebReady = directUrl.contains(".mkv", true),
                        filename = fInfo.str("filename") ?: label,
                    ),
                )
            }
        }.awaitAll().filterNotNull()
    }

    // ─── MovieBox Helpers & Signing ───
    private suspend fun resolveBestMovieBoxSubjectId(title: String, year: String?, type: String): String? {
        val items = searchMovieBox(title)
        if (items.isEmpty()) return null
        val wantedType = if (type == "series" || type == "tv") "series" else "movie"
        val norm = normalizeMbTitle(title)
        val exact = items.filter { normalizeMbTitle(it.displayTitle) == norm }
        val pool = (if (exact.isNotEmpty()) exact else items).filter { it.type == wantedType }
            .ifEmpty { items }
        val byYear = if (!year.isNullOrBlank()) pool.firstOrNull { it.displayYear == year } else null
        return (byYear ?: pool.firstOrNull())?.id?.removePrefix("mb:")
    }

    private fun normalizeMbTitle(raw: String): String =
        raw.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private suspend fun fetchMbPlayInfo(subjectId: String, season: Int, episode: Int): JsonObject? {
        val se = season.coerceAtLeast(0)
        val ep = episode.coerceAtLeast(0)
        val path = if (se > 0 || ep > 0) {
            "/wefeed-mobile-bff/subject-api/play-info/v2?subjectId=${enc(subjectId)}&se=$se&ep=$ep"
        } else {
            "/wefeed-mobile-bff/subject-api/play-info/v2?subjectId=${enc(subjectId)}"
        }
        return mbRequest("GET", path, null)
    }

    private suspend fun fetchMbResources(subjectId: String, season: Int, episode: Int): JsonObject? {
        val se = season.coerceAtLeast(0)
        val ep = episode.coerceAtLeast(0)
        val seEp = if (se > 0 || ep > 0) "&se=$se&ep=$ep" else ""
        return mbRequest(
            "GET",
            "/wefeed-mobile-bff/subject-api/resource?subjectId=${enc(subjectId)}$seEp&page=1&perPage=20",
            null,
        )
    }

    private suspend fun fetchMbResourcesV2(subjectId: String, season: Int, episode: Int): JsonObject? {
        val se = season.coerceAtLeast(0)
        val ep = episode.coerceAtLeast(0)
        return mbRequest(
            "GET",
            "/wefeed-mobile-bff/subject-api/resource/v2?subjectId=${enc(subjectId)}&page=1&perPage=20&all=0&startPosition=1&endPosition=1&pagerMode=2&resolution=0&se=$se&epFrom=$ep&epTo=$ep&isVip=true",
            null,
        )
    }

    private suspend fun fetchMbResourcePositionV2(
        subjectId: String,
        resourceId: String,
        failUrl: String,
    ): JsonObject? {
        return mbRequest(
            "GET",
            "/wefeed-mobile-bff/subject-api/resource-position/v2?subjectId=${enc(subjectId)}&resourceId=${enc(resourceId)}&failUrl=${enc(failUrl)}&failCode=404&resourceNum=0&isVip=true",
            null,
        )
    }

    private fun playInfoToStreams(
        payload: JsonObject,
        fallbackTitle: String,
        season: Int,
        episode: Int,
    ): List<Stream> {
        val data = payload.obj("data") ?: payload
        val streams = data.getAsJsonArray("streams") ?: return emptyList()
        val rawPrefix = (data.str("title") ?: fallbackTitle).ifBlank { "MovieBox Stream" }
        val titlePrefix = cleanMovieBoxTitle(rawPrefix).ifBlank { "MovieBox Stream" }
        val displayResolutions = data.str("displayResolutions").orEmpty()
        val out = mutableListOf<Stream>()
        for (el in streams) {
            if (!el.isJsonObject) continue
            val s = el.asJsonObject
            val rawUrl = s.str("url").orEmpty()
            val signCookie = s.str("signCookie").orEmpty()
            val directPlayable = rawUrl.startsWith("http", true) && !isDeprecationNoticeUrl(rawUrl)
            val dashFallback = resolveDashManifestFromPolicy(signCookie)
            val targetUrl = when {
                directPlayable -> rawUrl
                dashFallback != null -> dashFallback
                else -> continue
            }
            val isDash = targetUrl.contains(".mpd", true) || targetUrl.contains("/dash/", true)
            val headerMap = buildMap<String, String> {
                put("Referer", STREAM_REFERER)
                put("User-Agent", movieBoxUserAgent)
                val cleanCookie = signCookie
                    .trimEnd(';')
                    .split(';')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("; ")
                if (cleanCookie.isNotEmpty()) put("Cookie", cleanCookie)
            }
            val cdnHeaders = ProxyHeaders(request = headerMap)

            val resolutionsRaw = s.str("resolutions") ?: displayResolutions.ifBlank { null } ?: "1080,720,480"
            val resolutions = resolutionsRaw.split(',')
                .mapNotNull { it.trim().toIntOrNull()?.takeIf { r -> r > 0 } }
                .distinct()
                .sortedDescending()
                .ifEmpty {
                    listOfNotNull(s.int("resolution")?.takeIf { it > 0 }).ifEmpty { listOf(1080) }
                }

            val codec = s.str("codecName") ?: s.str("codec") ?: s.str("format") ?: "H264"
            val totalSizeBytes = s.longVal("size") ?: 0L
            val highestRes = (resolutions.firstOrNull() ?: 1080).toDouble()
            val epTag = if (season > 0 && episode > 0) {
                " S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
            } else ""

            for (resNum in resolutions) {
                val res = "${resNum}p"
                val scaledBytes = if (totalSizeBytes > 0L && resolutions.size > 1 && highestRes > 0.0) {
                    val ratio = (resNum.toDouble() / highestRes).pow(1.6).coerceIn(0.15, 1.0)
                    (totalSizeBytes.toDouble() * ratio).toLong()
                } else {
                    totalSizeBytes
                }
                val sizeStr = formatBytes(scaledBytes)
                val label = "$titlePrefix$epTag $res $codec"
                out.add(
                    Stream(
                        url = targetUrl,
                        rawUrl = targetUrl,
                        name = label,
                        title = "MovieBox • $res • $codec",
                        quality = res.uppercase(),
                        size = sizeStr,
                        language = codec,
                        codec = codec,
                        addonId = "moviebox-tui",
                        addonName = "MovieBox Sources",
                        serverName = "MovieBox",
                        behaviorHints = BehaviorHints(
                            notWebReady = isDash || targetUrl.contains(".mkv", true) || codec.contains("hevc", true),
                            filename = "MovieBox_$res",
                            proxyHeaders = cdnHeaders,
                        ),
                    )
                )
            }
        }
        return out
    }

    internal fun resolveDashManifestFromPolicy(signCookie: String): String? {
        if (signCookie.isBlank()) return null
        val decoder = Base64.getDecoder()
        for (part in signCookie.split(';')) {
            val trimmed = part.trim()
            val idx = trimmed.indexOf("urlprefix=")
            if (idx != -1) {
                val prefixPart = trimmed.substring(idx + "urlprefix=".length)
                val b64Token = prefixPart.substringBefore(':').trim()
                val normalized = padBase64(b64Token.replace('-', '+').replace('_', '/'))
                val decoded = runCatching {
                    String(decoder.decode(normalized), StandardCharsets.UTF_8)
                }.getOrNull()
                if (!decoded.isNullOrBlank()) {
                    val base = decoded.trim().trimEnd('*').trimEnd('/')
                    if (base.startsWith("http", true) && base.contains("/dash/", true)) {
                        return "$base/index.mpd"
                    }
                }
            }
            if (trimmed.startsWith("CloudFront-Policy=")) {
                val policyClean = trimmed.removePrefix("CloudFront-Policy=").trim()
                val normalized = padBase64(policyClean.replace('-', '+').replace('_', '=').replace('~', '/'))
                val decoded = runCatching {
                    String(decoder.decode(normalized), StandardCharsets.UTF_8)
                }.getOrNull() ?: continue
                val resource = runCatching {
                    JsonParser.parseString(decoded).asJsonObject
                        .getAsJsonArray("Statement")?.firstOrNull()?.asJsonObject?.str("Resource")
                }.getOrNull()
                if (!resource.isNullOrBlank()) {
                    val base = resource.trim().trimEnd('*').trimEnd('/')
                    if (base.startsWith("http", true) && base.contains("/dash/", true)) {
                        return "$base/index.mpd"
                    }
                }
            }
        }
        return null
    }

    private suspend fun resourcePayloadToStreams(
        payload: JsonObject,
        subjectId: String,
        season: Int,
        episode: Int,
    ): List<Stream> = coroutineScope {
        val data = payload.obj("data") ?: payload
        val list = data.getAsJsonArray("list") ?: return@coroutineScope emptyList()
        val cdnHeaders = ProxyHeaders(request = mapOf("User-Agent" to movieBoxUserAgent))

        val items = list.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
            .filter { item ->
                if (season > 0 || episode > 0) {
                    val se = item.int("se")
                    val ep = item.int("ep")
                    (se == null || se == 0 || se == season) && (ep == null || ep == 0 || ep == episode)
                } else true
            }

        items.map { item ->
            async {
                var link = item.str("resourceLink") ?: item.str("url") ?: return@async null
                var recoveredSize = item.longVal("size")
                if (isDeprecationNoticeUrl(link)) {
                    val resId = item.str("resourceId") ?: item.str("id") ?: return@async null
                    val posPayload = runCatching {
                        fetchMbResourcePositionV2(subjectId, resId, link)
                    }.getOrNull() ?: return@async null
                    val posData = posPayload.obj("data") ?: posPayload
                    val posList = posData.getAsJsonArray("list")
                        ?: posData.getAsJsonArray("resourceList")
                        ?: return@async null
                    val recovered = posList.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
                        .firstOrNull { cand ->
                            val cid = cand.str("resourceId") ?: cand.str("id")
                            val cLink = cand.str("resourceLink") ?: cand.str("url")
                            val idMatch = cid.isNullOrBlank() || cid == resId
                            val seEpMatch = if (season > 0 || episode > 0) {
                                val se = cand.int("se")
                                val ep = cand.int("ep")
                                (se == null || se == 0 || se == season) && (ep == null || ep == 0 || ep == episode)
                            } else true
                            idMatch && seEpMatch && !cLink.isNullOrBlank() && cLink.startsWith("http", true) && !isDeprecationNoticeUrl(cLink)
                        } ?: return@async null
                    link = recovered.str("resourceLink") ?: recovered.str("url") ?: return@async null
                    if ((recoveredSize ?: 0L) <= 0L) {
                        recoveredSize = recovered.longVal("size")
                    }
                }
                if (!link.startsWith("http", true) || isDeprecationNoticeUrl(link)) return@async null

                val resInt = item.int("resolution") ?: resolutionFromSourceLink(link)
                val quality = resInt?.let { "${it}p" } ?: item.str("resolution") ?: "HD"
                val codec = item.str("codecName") ?: item.str("codec") ?: "H264"
                val title = cleanMovieBoxTitle(item.str("title") ?: item.str("name") ?: "MovieBox $quality")
                val sizeStr = formatBytes(recoveredSize)
                Stream(
                    url = link,
                    rawUrl = link,
                    name = title,
                    title = "$title • MovieBox",
                    quality = quality.uppercase(),
                    size = sizeStr,
                    codec = codec,
                    addonId = "moviebox-tui",
                    addonName = "MovieBox Sources",
                    serverName = "MovieBox",
                    behaviorHints = BehaviorHints(
                        notWebReady = link.contains(".mkv", true),
                        filename = title,
                        proxyHeaders = cdnHeaders,
                    ),
                )
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun fetchMbDetails(subjectId: String): JsonObject? {
        mbDetailsCache[subjectId]?.let { return it }
        val details = mbRequest("GET", "/wefeed-mobile-bff/subject-api/get?subjectId=${enc(subjectId)}", null)
            ?: return null
        val subject = details.obj("data")?.obj("subject") ?: details.obj("subject") ?: details
        val stype = subject.int("subjectType") ?: subject.int("stype") ?: 1
        if (stype == 2) {
            val seasonInfo = runCatching {
                mbRequest("GET", "/wefeed-mobile-bff/subject-api/season-info?subjectId=${enc(subjectId)}", null)
            }.getOrNull()
            if (seasonInfo != null) {
                details.add("seasons", seasonInfo.get("seasons") ?: seasonInfo)
            }
        }
        mbDetailsCache[subjectId] = details
        return details
    }

    private fun detectorToStreams(
        details: JsonObject,
        season: Int,
        episode: Int,
        audioLang: String?,
    ): List<Stream> {
        val data = details.obj("data") ?: details
        val detectors = data.getAsJsonArray("resourceDetectors") ?: return emptyList()
        val out = mutableListOf<Stream>()
        val cdnHeaders = ProxyHeaders(request = mapOf("User-Agent" to movieBoxUserAgent))

        for (detEl in detectors) {
            if (!detEl.isJsonObject) continue
            val det = detEl.asJsonObject
            val detCodec = det.str("codecName")
            val detUploader = det.str("uploadBy") ?: "Direct"
            val entries = det.getAsJsonArray("resolutionList")

            if (entries == null || entries.size() == 0) {
                // Fallback to detector.downloadUrl (adapted from Rust adapt.rs) when resolutionList is empty
                if (season == 0 && episode == 0) {
                    val dlLink = det.str("downloadUrl") ?: det.str("url")
                    if (!dlLink.isNullOrBlank() && dlLink.startsWith("http", true) && !isDeprecationNoticeUrl(dlLink)) {
                        val inferRes = resolutionFromSourceLink(dlLink) ?: det.int("resolution")
                        val quality = inferRes?.let { "${it}p" } ?: "HD"
                        val codec = detCodec ?: "HEVC"
                        val sizeStr = formatBytes(det.longVal("firstSize") ?: det.longVal("size"))
                        val langSuffix = audioLang?.let { " [$it]" }.orEmpty()
                        val baseTitle = "$detUploader $quality"
                        out.add(
                            Stream(
                                url = dlLink,
                                rawUrl = dlLink,
                                name = "$baseTitle$langSuffix",
                                title = "$baseTitle$langSuffix • $codec",
                                quality = quality.uppercase(),
                                size = sizeStr,
                                language = audioLang?.let { "$it • $codec" } ?: codec,
                                audioLangs = audioLang?.let { listOf(it) }.orEmpty(),
                                isDubbed = audioLang != null,
                                codec = codec,
                                addonId = "moviebox-tui",
                                addonName = "MovieBox Sources",
                                serverName = audioLang?.let { "MovieBox ($it)" } ?: "MovieBox",
                                behaviorHints = BehaviorHints(
                                    notWebReady = dlLink.contains(".mkv", true) || codec.contains("hevc", true),
                                    filename = baseTitle,
                                    proxyHeaders = cdnHeaders,
                                ),
                            )
                        )
                    }
                }
                continue
            }

            for (entEl in entries) {
                if (!entEl.isJsonObject) continue
                val entry = entEl.asJsonObject
                if (season > 0 || episode > 0) {
                    val eSe = entry.int("se")
                    val eEp = entry.int("ep")
                    val matches = (eSe == null || eSe == season) && (eEp == null || eEp == episode)
                    if (!matches) continue
                }
                val link = entry.str("resourceLink") ?: entry.str("url") ?: continue
                if (!link.startsWith("http", true) || isDeprecationNoticeUrl(link)) continue

                val resInt = entry.int("resolution") ?: resolutionFromSourceLink(link)
                val quality = resInt?.let { "${it}p" } ?: entry.str("resolution") ?: "HD"
                val codec = entry.str("codecName") ?: detCodec ?: "HEVC"
                val sizeStr = formatBytes(entry.longVal("size"))
                val uploader = entry.str("uploadBy") ?: detUploader
                val baseTitle = entry.str("title") ?: "$uploader $quality"
                val langSuffix = audioLang?.let { " [$it]" }.orEmpty()

                out.add(
                    Stream(
                        url = link,
                        rawUrl = link,
                        name = "$baseTitle$langSuffix",
                        title = "$baseTitle$langSuffix • $codec",
                        quality = quality.uppercase(),
                        size = sizeStr,
                        language = audioLang?.let { "$it • $codec" } ?: codec,
                        audioLangs = audioLang?.let { listOf(it) }.orEmpty(),
                        isDubbed = audioLang != null,
                        codec = codec,
                        addonId = "moviebox-tui",
                        addonName = "MovieBox Sources",
                        serverName = audioLang?.let { "MovieBox ($it)" } ?: "MovieBox",
                        behaviorHints = BehaviorHints(
                            notWebReady = link.contains(".mkv", true) || codec.contains("hevc", true),
                            filename = baseTitle,
                            proxyHeaders = cdnHeaders,
                        ),
                    )
                )
            }
        }
        return out
    }

    private fun parseMbSearchItems(payload: JsonObject): List<Meta> {
        val subjects = payload.obj("data")?.getAsJsonArray("results")?.firstOrNull()?.asJsonObject?.getAsJsonArray("subjects")
            ?: payload.getAsJsonArray("results")?.firstOrNull()?.asJsonObject?.getAsJsonArray("subjects")
            ?: payload.obj("data")?.getAsJsonArray("list")
            ?: payload.getAsJsonArray("list")
            ?: return emptyList()

        return subjects.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val s = el.asJsonObject
            val id = s.str("subjectId") ?: s.str("id") ?: return@mapNotNull null
            val rawTitle = s.str("title") ?: s.str("name") ?: return@mapNotNull null
            val title = cleanMovieBoxTitle(rawTitle).ifBlank { rawTitle }
            val stype = s.int("subjectType") ?: s.int("stype") ?: 1
            val poster = s.obj("cover")?.str("url") ?: s.str("coverUrl") ?: s.str("poster")
            val year = extractYear(s.str("releaseDate") ?: s.str("year"))
            Meta(
                id = "mb:$id",
                type = if (stype == 2) "series" else "movie",
                name = title,
                title = title,
                poster = poster,
                background = poster,
                year = year,
                releaseInfo = year,
                addonId = "moviebox-tui",
                addonName = "MovieBox Sources",
            )
        }
    }

    private suspend fun mbEnsureSession(): String? = sessionMutex.withLock {
        val nowSec = System.currentTimeMillis() / 1000L
        val current = sessionToken
        val exp = sessionExpiresAt
        if (!current.isNullOrBlank() && (if (exp != null) nowSec + 60 < exp else nowSec < sessionCreatedAt + 7 * 86400)) {
            return@withLock current
        }

        // Hydrate persisted visitor session before calling visitor-login
        LocalSourcesStore.getMovieBoxSession()?.let { saved ->
            val savedValid = if (saved.expiresAt != null) {
                nowSec + 60 < saved.expiresAt
            } else {
                nowSec < saved.createdAt + 7 * 86400
            }
            if (savedValid) {
                sessionToken = saved.token
                sessionUserId = saved.userId
                sessionExpiresAt = saved.expiresAt
                sessionCreatedAt = saved.createdAt
                return@withLock saved.token
            }
        }

        val (payload, _) = mbRequestHostsWithStatus("POST", "/wefeed-mobile-bff/user-api/visitor-login", "{}", null)
        if (payload == null) return@withLock null
        val tok = payload.str("token") ?: return@withLock null
        val claims = parseJwtClaims(tok)
        val uid = payload.str("userId") ?: claims.userId
        sessionToken = tok
        sessionUserId = uid
        sessionCreatedAt = nowSec
        sessionExpiresAt = claims.expiresAt
        LocalSourcesStore.saveMovieBoxSession(
            StoredMovieBoxSession(
                token = tok,
                userId = uid,
                expiresAt = claims.expiresAt,
                createdAt = nowSec,
            )
        )
        tok
    }

    private suspend fun mbRequest(method: String, pathAndQuery: String, body: String?): JsonObject? {
        val token = mbEnsureSession()
        val (first, _) = mbRequestHostsWithStatus(method, pathAndQuery, body, token)
        if (first != null) return first

        // Invalidate both in-memory & persisted session on 401/403/HostsExhausted and retry once
        sessionMutex.withLock {
            sessionToken = null
            sessionUserId = null
            sessionExpiresAt = null
            sessionCreatedAt = 0L
            LocalSourcesStore.clearMovieBoxSession()
        }
        val refreshed = mbEnsureSession() ?: return null
        val (second, _) = mbRequestHostsWithStatus(method, pathAndQuery, body, refreshed)
        return second
    }

    private suspend fun mbRequestHostsWithStatus(
        method: String,
        pathAndQuery: String,
        body: String?,
        authToken: String?,
    ): Pair<JsonObject?, Boolean> = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + 14_000L
        var sawAuthFailure = false
        for (i in HOST_POOL.indices) {
            if (System.currentTimeMillis() > deadline) {
                AppLogger.streams("moviebox deadline reached on ${pathAndQuery.substringBefore('?')}")
                break
            }
            val idx = (activeHostIdx + i) % HOST_POOL.size
            val fullUrl = "${HOST_POOL[idx]}$pathAndQuery"
            val ts = System.currentTimeMillis()
            val buildTag = generateXClientBuild(ts)
            val clientInfoWithBuild = runCatching {
                JSONObject(clientIdentity.second).apply { put("X-Client-Build", buildTag) }.toString()
            }.getOrElse { clientIdentity.second }
            val accept = "application/json"
            val contentType = "application/json"

            val reqBuilder = Request.Builder()
                .url(fullUrl)
                .header("User-Agent", clientIdentity.first)
                .header("Accept", accept)
                .header("Content-Type", contentType)
                .header("Connection", "keep-alive")
                .header("x-client-build", buildTag)
                .header("x-client-token", generateXClientToken(ts))
                .header("x-tr-signature", generateXTrSignature(method, accept, contentType, fullUrl, body, ts))
                .header("x-client-info", clientInfoWithBuild)
                .header("x-client-status", "0")
                .header("x-forwarded-for", spoofedIp)

            if (!authToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $authToken")
            }
            if (method.equals("POST", true)) {
                reqBuilder.post((body ?: "{}").toRequestBody(jsonMediaType))
            } else {
                reqBuilder.get()
            }

            var waitAfterMs = 0L
            try {
                mbHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    resp.header("x-user")?.let { rawUser ->
                        runCatching { JsonParser.parseString(rawUser).asJsonObject }.getOrNull()?.let { uObj ->
                            uObj.str("token")?.let { tok ->
                                val nowSec = System.currentTimeMillis() / 1000L
                                val claims = parseJwtClaims(tok)
                                val uid = uObj.str("userId") ?: claims.userId
                                sessionToken = tok
                                sessionUserId = uid
                                sessionCreatedAt = nowSec
                                sessionExpiresAt = claims.expiresAt
                                LocalSourcesStore.saveMovieBoxSession(
                                    StoredMovieBoxSession(
                                        token = tok,
                                        userId = uid,
                                        expiresAt = claims.expiresAt,
                                        createdAt = nowSec,
                                    )
                                )
                            }
                        }
                    }
                    if (resp.code == 401 && !authToken.isNullOrBlank()) {
                        AppLogger.streams("moviebox auth 401 on ${AppLogger.maskUrl(fullUrl)}")
                        return@withContext null to true
                    }
                    if (resp.code == 403 && !authToken.isNullOrBlank()) {
                        sawAuthFailure = true
                    }
                    if (resp.code == 429) {
                        val retryAfterSecs = resp.header("Retry-After")?.trim()?.toLongOrNull()
                        waitAfterMs = if (retryAfterSecs != null && retryAfterSecs > 0L) {
                            minOf(retryAfterSecs * 1000L, 3_000L)
                        } else {
                            400L
                        }
                        AppLogger.streams("moviebox host=${AppLogger.maskUrl(fullUrl)} http=429 retryAfter=${waitAfterMs}ms")
                        activeHostIdx = (idx + 1) % HOST_POOL.size
                        return@use
                    }
                    if (resp.code in RETRY_CODES || resp.code == 401 || !resp.isSuccessful) {
                        AppLogger.streams("moviebox host=${AppLogger.maskUrl(fullUrl)} http=${resp.code}")
                        activeHostIdx = (idx + 1) % HOST_POOL.size
                        waitAfterMs = 50L
                        return@use
                    }
                    val txt = resp.body?.string().orEmpty()
                    val parsed = runCatching { JsonParser.parseString(txt).asJsonObject }.getOrNull() ?: run {
                        AppLogger.streams("moviebox host=${AppLogger.maskUrl(fullUrl)} non-json")
                        activeHostIdx = (idx + 1) % HOST_POOL.size
                        return@use
                    }
                    val apiCode = parsed.int("code")
                    if (apiCode != null && apiCode != 0 && apiCode != 200) {
                        AppLogger.streams("moviebox host=${AppLogger.maskUrl(fullUrl)} apiCode=$apiCode")
                        activeHostIdx = (idx + 1) % HOST_POOL.size
                        return@use
                    }
                    activeHostIdx = idx
                    val data = parsed.obj("data") ?: parsed
                    return@withContext data to false
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                AppLogger.streams("moviebox host=${AppLogger.maskUrl(fullUrl)} err=${e.javaClass.simpleName}")
                activeHostIdx = (idx + 1) % HOST_POOL.size
            }
            if (waitAfterMs > 0L && i < HOST_POOL.lastIndex) {
                delay(waitAfterMs)
            }
        }
        null to sawAuthFailure
    }

    internal fun generateXClientBuild(tsMs: Long, randSuffix: Int = rng.nextInt(1000)): String {
        val secs = tsMs / 1000L
        val ms = (tsMs % 1000L).coerceAtLeast(0L)
        val suffix = randSuffix.coerceIn(0, 999)
        val stamp = "$secs${String.format(Locale.US, "%03d", ms)}000$suffix"
        val hash = md5Hex("$STOCK_CERT_SHA256$BUILD_TAG_SALT$stamp".toByteArray(StandardCharsets.UTF_8))
        return "$stamp.$hash"
    }

    internal fun generateXClientToken(ts: Long): String {
        val tsStr = ts.toString()
        val reversed = tsStr.reversed()
        return "$tsStr,${md5Hex(reversed.toByteArray(StandardCharsets.UTF_8))}"
    }

    internal fun generateXTrSignature(
        method: String,
        accept: String,
        contentType: String,
        rawUrl: String,
        body: String?,
        ts: Long,
    ): String {
        val uri = URI(rawUrl)
        val sortedQuery = sortedQueryString(uri.rawQuery)
        val canonicalUrl = if (sortedQuery.isNotEmpty()) "${uri.rawPath}?$sortedQuery" else uri.rawPath.orEmpty()

        var bodyHash = ""
        var bodyLen = ""
        if (body != null) {
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            bodyLen = bytes.size.toString()
            val slice = if (bytes.size > SIGNATURE_BODY_MAX_BYTES) bytes.copyOf(SIGNATURE_BODY_MAX_BYTES) else bytes
            bodyHash = md5Hex(slice)
        }

        val canonical = listOf(
            method.uppercase(Locale.US),
            accept,
            contentType,
            bodyLen,
            ts.toString(),
            bodyHash,
            canonicalUrl,
        ).joinToString("\n")

        val mac = Mac.getInstance("HmacMD5")
        mac.init(SecretKeySpec(SIGNATURE_SECRET, "HmacMD5"))
        val digest = mac.doFinal(canonical.toByteArray(StandardCharsets.UTF_8))
        val sig = Base64.getEncoder().encodeToString(digest)
        return "$ts|2|$sig"
    }

    private fun sortedQueryString(rawQuery: String?): String {
        if (rawQuery.isNullOrBlank()) return ""
        val grouped = sortedMapOf<String, MutableList<String>>()
        for (pair in rawQuery.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val k = URLDecoder.decode(if (idx >= 0) pair.substring(0, idx) else pair, StandardCharsets.UTF_8.name())
            val v = URLDecoder.decode(if (idx >= 0) pair.substring(idx + 1) else "", StandardCharsets.UTF_8.name())
            grouped.getOrPut(k) { mutableListOf() }.add(v)
        }
        val parts = mutableListOf<String>()
        for ((k, values) in grouped) {
            for (v in values) parts.add("$k=$v")
        }
        return parts.joinToString("&")
    }

    private fun md5Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(bytes)
        return digest.joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    internal data class JwtClaims(val userId: String?, val expiresAt: Long?)

    internal fun parseJwtClaims(token: String): JwtClaims {
        return try {
            val parts = token.split(".")
            if (parts.size < 2) return JwtClaims(null, null)
            val jsonStr = String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
            val obj = JsonParser.parseString(jsonStr).asJsonObject
            val exp = obj.longVal("exp")
            val uid = extractStringOrNum(obj, "userId")
                ?: extractStringOrNum(obj, "uid")
                ?: extractStringOrNum(obj, "sub")
            JwtClaims(userId = uid, expiresAt = exp)
        } catch (_: Exception) {
            JwtClaims(null, null)
        }
    }

    private fun extractStringOrNum(obj: JsonObject, key: String): String? {
        val el = obj.get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive } ?: return null
        val raw = el.asString.trim()
        return raw.takeIf { it.isNotBlank() }
    }

    private fun padBase64(raw: String): String {
        val mod = raw.length % 4
        return if (mod == 0) raw else raw + "=".repeat(4 - mod)
    }

    internal fun isDeprecationNoticeUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase(Locale.US)
        return lower.contains("1c7de0bd3393702d9191801f15f88f8d") ||
            lower.contains("9a0461bc39da389663bf3dbb17091d3f") ||
            lower.contains("b164fbfb4347792950bdfbfb563d39d9") ||
            lower.contains("/notice.mp4") ||
            (lower.contains("macdn.aoneroom.com") && lower.contains("/other/"))
    }

    internal fun resolutionFromSourceLink(url: String): Int? {
        val match = Regex("(\\d{3,4})[pP]").find(url) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it >= 144 }
    }

    internal fun cleanMovieBoxTitle(rawTitle: String): String {
        var title = rawTitle.trim()
        // Strip leading [Dub], [Hindi], [1080p], etc.
        while (title.startsWith("[")) {
            val end = title.indexOf(']')
            if (end == -1) break
            title = title.substring(end + 1).trimStart()
        }
        // Strip trailing [...]
        title = title.replace(Regex("\\s*\\[[^\\]]+\\]\\s*$"), "").trim()
        // Strip trailing (...) unless it is a 4-digit year like (2024)
        val parenMatch = Regex("\\s*\\(([^)]+)\\)\\s*$").find(title)
        if (parenMatch != null) {
            val inner = parenMatch.groupValues[1].trim()
            if (!(inner.length == 4 && inner.all { it.isDigit() })) {
                title = title.removeRange(parenMatch.range).trim()
            }
        }
        // Strip trailing " - Hindi Dub" / " - Multi Audio" / " - Season 1"
        val dashSuffixes = listOf(
            "dub", "dubbed", "hindi", "bangla", "bengali", "tamil", "telugu",
            "malayalam", "kannada", "english", "dual", "multi", "sub", "subbed", "season"
        )
        val dashIdx = title.lastIndexOf(" - ")
        if (dashIdx > 0) {
            val after = title.substring(dashIdx + 3).lowercase(Locale.US)
            if (dashSuffixes.any { after.contains(it) }) {
                title = title.substring(0, dashIdx).trim()
            }
        }
        // Strip trailing season / resolution markers
        title = title.replace(Regex("\\s+[sS]\\d{1,2}(?:[eE]\\d{1,2})?$"), "")
        title = title.replace(Regex("\\s+Season\\s+\\d+$", RegexOption.IGNORE_CASE), "")
        title = title.replace(Regex("_\\d{3,4}[pP]$"), "")
        return title.trim().ifBlank { rawTitle.trim() }
    }

    private fun languageToCode(language: String): String {
        return when (language.trim().lowercase(Locale.US)) {
            "english", "en", "eng" -> "eng"
            "hindi", "hi", "hin" -> "hin"
            "bangla", "bengali", "bn", "ben" -> "ben"
            "tamil", "ta", "tam" -> "tam"
            "telugu", "te", "tel" -> "tel"
            "malayalam", "ml", "mal" -> "mal"
            "kannada", "kn", "kan" -> "kan"
            "spanish", "es", "spa" -> "spa"
            "french", "fr", "fre", "fra" -> "fra"
            "german", "de", "ger", "deu" -> "deu"
            "arabic", "ar", "ara" -> "ara"
            "indonesian", "in", "id", "ind" -> "ind"
            "japanese", "ja", "jpn" -> "jpn"
            "korean", "ko", "kor" -> "kor"
            else -> language.trim().lowercase(Locale.US).take(8)
        }
    }

    private fun parseDisplaySizeBytes(size: String?): Long {
        if (size.isNullOrBlank()) return 0L
        val m = Regex("([\\d.]+)\\s*(TB|GB|MB|KB|B)", RegexOption.IGNORE_CASE).find(size) ?: return 0L
        val num = m.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult = when (m.groupValues[2].uppercase(Locale.US)) {
            "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "GB" -> 1024.0 * 1024.0 * 1024.0
            "MB" -> 1024.0 * 1024.0
            "KB" -> 1024.0
            else -> 1.0
        }
        return (num * mult).toLong()
    }

    // ─── Dramachi Helpers ───
    private suspend fun dramachiGet(query: String): JsonObject? {
        val body = HttpClients.getString(
            url = "$DRAMACHI_BASE?$query",
            headers = mapOf("Accept" to "application/json", "User-Agent" to DRAMACHI_UA),
        ) ?: return null
        return runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
    }

    private suspend fun fetchDrDetails(titleId: String): JsonObject? {
        drDetailsCache[titleId]?.let { return it }
        val res = dramachiGet("interface=title_v2&id=${enc(titleId)}") ?: return null
        drDetailsCache[titleId] = res
        return res
    }

    private fun resolveDrRip(details: JsonObject, season: Int): String {
        val seasonsObj = details.obj("seasons")
        if (seasonsObj != null && seasonsObj.size() > 0) {
            val keys = seasonsObj.keySet().toList()
            if (season > 0) {
                val targetKey = "Season ${season.toString().padStart(2, '0')}"
                val matchKey = keys.firstOrNull { it.equals(targetKey, true) }
                    ?: keys.firstOrNull { extractLeadingSeason(it) == season }
                val rip = matchKey?.let { seasonsObj.obj(it)?.getAsJsonArray("versions")?.firstOrNull()?.asJsonObject?.str("rip") }
                if (!rip.isNullOrBlank()) return rip
            }
            val firstRip = keys.firstOrNull()?.let { seasonsObj.obj(it)?.getAsJsonArray("versions")?.firstOrNull()?.asJsonObject?.str("rip") }
            if (!firstRip.isNullOrBlank()) return firstRip
        }
        return if (season > 0) "Season ${season.toString().padStart(2, '0')}" else "hd Rip"
    }

    private fun parseDrEpisodeNum(fTitle: String): Int? {
        val cleaned = fTitle.trim()
        val match = Regex("(?:EPISODE|EP\\.?|E)[\\s._-]*(\\d+)", RegexOption.IGNORE_CASE).find(cleaned)
        if (match != null) return match.groupValues[1].toIntOrNull()
        return cleaned.split(Regex("\\s+")).lastOrNull()?.toIntOrNull()
    }

    private fun extractLeadingSeason(name: String): Int? =
        Regex("^season\\s*(\\d+)", RegexOption.IGNORE_CASE).find(name.trim())?.groupValues?.get(1)?.toIntOrNull()

    private fun formatBytes(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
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

    private fun extractYear(raw: String?): String? =
        raw?.let { Regex("\\b(19\\d{2}|20\\d{2})\\b").find(it)?.value }

    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
    private fun JsonElement.asStringOrNull(): String? = if (isJsonPrimitive) asString.takeIf { it.isNotBlank() } else null
    private fun JsonElement.asIntOrNull(): Int? = runCatching { if (isJsonPrimitive) asInt else null }.getOrNull()
    private fun JsonObject.str(k: String): String? = get(k)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String): Int? = runCatching { get(k)?.takeIf { !it.isJsonNull }?.asInt }.getOrNull()
    private fun JsonObject.longVal(k: String): Long? = runCatching { get(k)?.takeIf { !it.isJsonNull }?.asLong }.getOrNull()
    private fun JsonObject.obj(k: String): JsonObject? = get(k)?.takeIf { it.isJsonObject }?.asJsonObject
}
