package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.EmbyServerConfig
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Stream
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure on-device Emby (passing X-Emby-Token directly) + BDIX FTP scraper client.
 * Zero external Node.js server needed.
 */
class EmbyAndBdixClient {

    private data class EmbySession(val token: String, val userId: String?, val timestamp: Long)

    private val embySessionCache = ConcurrentHashMap<String, EmbySession>()

    suspend fun searchEmbyAndBdix(
        embyServers: List<EmbyServerConfig>,
        title: String,
        imdbId: String?,
        year: String?,
        isSeries: Boolean,
        season: Int,
        episode: Int,
        includeBdix: Boolean = true,
    ): List<Stream> = coroutineScope {
        val embyJobs = embyServers.filter { it.enabled }.map { server ->
            async {
                runCatching {
                    searchEmbyServer(server, title, year, isSeries, season, episode)
                }.getOrDefault(emptyList())
            }
        }
        val bdixStreams = if (includeBdix) {
            val ctgJob = async { runCatching { searchCtgMovies(title, year, isSeries, season, episode) }.getOrDefault(emptyList()) }
            val discJob = async { runCatching { searchDiscoveryFtp(title, year, isSeries, season, episode) }.getOrDefault(emptyList()) }
            val circleJob = async { runCatching { searchCircleSam(title, year, isSeries) }.getOrDefault(emptyList()) }
            val cloudJob = async { runCatching { searchCloudMedia(title, year, isSeries, season, episode) }.getOrDefault(emptyList()) }
            val ghuriJob = async { runCatching { searchGhuriFtp(title, imdbId, year) }.getOrDefault(emptyList()) }
            val ibcclJob = async { runCatching { searchIbcclFtp(title, year) }.getOrDefault(emptyList()) }
            ctgJob.await() +
                discJob.await() +
                circleJob.await() +
                cloudJob.await() +
                ghuriJob.await() +
                ibcclJob.await()
        } else {
            emptyList()
        }

        (embyJobs.awaitAll().flatten() + bdixStreams)
            .distinctBy { it.url }
    }

    // ─── Emby Direct Client (X-Emby-Token) ───
    private suspend fun getEmbySession(server: EmbyServerConfig): EmbySession? {
        val cleanBase = server.serverUrl.trimEnd('/')
        if (server.apiKey.isNotBlank()) {
            return EmbySession(token = server.apiKey.trim(), userId = null, timestamp = System.currentTimeMillis())
        }

        val now = System.currentTimeMillis()
        embySessionCache[cleanBase]?.let {
            if (now - it.timestamp < 45L * 60L * 1000L) return it
        }

        if (server.username.isBlank()) return null

        val authPayload = JsonObject().apply {
            addProperty("Username", server.username)
            addProperty("Pw", server.password)
        }.toString()
        val resp = HttpClients.postJson(
            url = "$cleanBase/emby/Users/AuthenticateByName",
            jsonBody = authPayload,
            useFastLan = true,
            headers = mapOf(
                "X-Emby-Client" to "Emby Web",
                "X-Emby-Device-Name" to "MyMovieHouse Android",
                "X-Emby-Device-Id" to "mmh-android-native",
                "X-Emby-Client-Version" to "4.9.3.0",
            ),
        ) ?: return null

        return try {
            val json = JsonParser.parseString(resp).asJsonObject
            val token = json.get("AccessToken")?.asString ?: return null
            val userId = json.getAsJsonObject("User")?.get("Id")?.asString
            val session = EmbySession(token = token, userId = userId, timestamp = now)
            embySessionCache[cleanBase] = session
            session
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun searchEmbyServer(
        server: EmbyServerConfig,
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<Stream> {
        val cleanBase = server.serverUrl.trimEnd('/')
        val session = getEmbySession(server) ?: return emptyList()
        val embyHeaders = mapOf("X-Emby-Token" to session.token)
        val queries = generateQueries(title).take(2)
        val results = mutableListOf<Stream>()
        val seenUrls = HashSet<String>()

        for (q in queries) {
            val itemType = if (isSeries) "Series,Episode" else "Movie"
            val searchUrl = if (!session.userId.isNullOrBlank()) {
                "$cleanBase/emby/Users/${session.userId}/Items?SearchTerm=${enc(q)}&Recursive=true&IncludeItemTypes=$itemType&Fields=MediaSources,Path"
            } else {
                "$cleanBase/emby/Items?SearchTerm=${enc(q)}&Recursive=true&IncludeItemTypes=$itemType&Fields=MediaSources,Path"
            }

            val body = HttpClients.getString(searchUrl, useFastLan = true, headers = embyHeaders) ?: continue
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: continue
            val items = root.getAsJsonArray("Items") ?: JsonArray()

            for (el in items) {
                val item = el.asJsonObject
                val itemId = item.str("Id") ?: continue
                val itemName = item.str("Name") ?: continue
                val type = item.str("Type") ?: ""

                if (isSeries) {
                    if (type.equals("Series", ignoreCase = true)) {
                        if (!isTitleMatch(itemName, title, year)) continue
                        val epUrl = buildString {
                            append("$cleanBase/emby/Shows/$itemId/Episodes?Season=$season")
                            if (!session.userId.isNullOrBlank()) append("&UserId=${session.userId}")
                            append("&Fields=MediaSources,Path")
                        }
                        val epBody = HttpClients.getString(epUrl, useFastLan = true, headers = embyHeaders) ?: continue
                        val epJson = runCatching { JsonParser.parseString(epBody).asJsonObject }.getOrNull() ?: continue
                        val epItems = epJson.getAsJsonArray("Items") ?: continue
                        val targetEp = epItems.firstOrNull { epEl ->
                            epEl.asJsonObject.int("IndexNumber") == episode
                        }?.asJsonObject ?: epItems.getOrNullOrNull(episode - 1)?.asJsonObject ?: continue

                        val targetEpId = targetEp.str("Id") ?: continue
                        val epTitle = targetEp.str("Name") ?: "Episode $episode"
                        val displayTitle = "$itemName S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}: $epTitle"
                        buildEmbyStreamsForItem(
                            cleanBase = cleanBase,
                            server = server,
                            session = session,
                            embyHeaders = embyHeaders,
                            item = targetEp,
                            itemId = targetEpId,
                            fallbackName = displayTitle,
                            displayTitle = displayTitle,
                            seenUrls = seenUrls,
                            out = results,
                        )
                    } else if (type.equals("Episode", ignoreCase = true)) {
                        val idx = item.int("IndexNumber")
                        val pIdx = item.int("ParentIndexNumber") ?: 1
                        if (idx == episode && pIdx == season) {
                            val displayTitle = "$title S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}: $itemName"
                            buildEmbyStreamsForItem(
                                cleanBase = cleanBase,
                                server = server,
                                session = session,
                                embyHeaders = embyHeaders,
                                item = item,
                                itemId = itemId,
                                fallbackName = itemName,
                                displayTitle = displayTitle,
                                seenUrls = seenUrls,
                                out = results,
                            )
                        }
                    }
                } else {
                    if (!isTitleMatch(itemName, title, year)) continue
                    buildEmbyStreamsForItem(
                        cleanBase = cleanBase,
                        server = server,
                        session = session,
                        embyHeaders = embyHeaders,
                        item = item,
                        itemId = itemId,
                        fallbackName = itemName,
                        displayTitle = "$itemName (${server.name})",
                        seenUrls = seenUrls,
                        out = results,
                    )
                }
            }
            if (results.isNotEmpty()) break
        }
        return results
    }

    private suspend fun buildEmbyStreamsForItem(
        cleanBase: String,
        server: EmbyServerConfig,
        session: EmbySession,
        embyHeaders: Map<String, String>,
        item: JsonObject,
        itemId: String,
        fallbackName: String,
        displayTitle: String,
        seenUrls: HashSet<String>,
        out: MutableList<Stream>,
    ) {
        val itemPath = item.str("Path").orEmpty()
        var mediaSources = item.getAsJsonArray("MediaSources")
            ?.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
            .orEmpty()

        // Fallback to PlaybackInfo when item search response omits MediaSources
        if (mediaSources.isEmpty()) {
            val pbUrl = buildString {
                append("$cleanBase/emby/Items/$itemId/PlaybackInfo")
                if (!session.userId.isNullOrBlank()) append("?UserId=${session.userId}")
            }
            val pbBody = runCatching {
                HttpClients.getString(pbUrl, useFastLan = true, headers = embyHeaders)
            }.getOrNull()
            val pbJson = pbBody?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }
            mediaSources = pbJson?.getAsJsonArray("MediaSources")
                ?.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
                .orEmpty()
        }

        if (mediaSources.isEmpty()) {
            val fallbackMsId = "mediasource_$itemId"
            val ext = itemPath.substringAfterLast('.', "").lowercase()
                .takeIf { it in setOf("mkv", "mp4", "avi", "ts", "webm", "mov", "m4v") }
                ?.let { ".$it" }
                .orEmpty()
            val streamUrl = "$cleanBase/emby/Videos/$itemId/stream$ext?Static=true&MediaSourceId=${enc(fallbackMsId)}&api_key=${enc(session.token)}"
            if (!seenUrls.add(streamUrl)) return
            val quality = detectQuality("$fallbackName $itemPath")
            out.add(
                Stream(
                    url = streamUrl,
                    rawUrl = streamUrl,
                    name = "[Emby] ${server.name} - $quality",
                    title = displayTitle,
                    quality = quality,
                    size = "Emby Direct",
                    addonId = "emby-${server.id}",
                    addonName = server.name,
                    serverName = server.name,
                    behaviorHints = BehaviorHints(
                        notWebReady = true,
                        filename = itemPath.substringAfterLast('/').ifBlank { "$fallbackName.mkv" },
                        proxyHeaders = ProxyHeaders(request = embyHeaders),
                    ),
                )
            )
            return
        }

        for (ms in mediaSources) {
            val msId = ms.str("Id") ?: "mediasource_$itemId"
            val msPath = ms.str("Path").orEmpty().ifBlank { itemPath }
            val msName = ms.str("Name").orEmpty()
            val container = ms.str("Container")?.trim()?.trimStart('.')?.lowercase()
                ?.takeIf { it.isNotBlank() && !it.contains(",") }
                ?: msPath.substringAfterLast('.', "").lowercase()
                    .takeIf { it in setOf("mkv", "mp4", "avi", "ts", "webm", "mov", "m4v") }
            val ext = container?.let { ".$it" }.orEmpty()

            val streamUrl = "$cleanBase/emby/Videos/$itemId/stream$ext?Static=true&MediaSourceId=${enc(msId)}&api_key=${enc(session.token)}"
            if (!seenUrls.add(streamUrl)) continue

            val mediaStreams = ms.getAsJsonArray("MediaStreams")
                ?.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
                .orEmpty()

            val videoStream = mediaStreams.firstOrNull { it.str("Type").equals("Video", ignoreCase = true) }
            val height = videoStream?.int("Height") ?: 0
            val width = videoStream?.int("Width") ?: 0
            val videoCodec = videoStream?.str("Codec")?.uppercase()
            val quality = when {
                width >= 3800 || height >= 2100 -> "4K"
                height >= 1400 -> "1440p"
                height >= 1000 -> "1080p"
                height >= 700 -> "720p"
                height >= 450 -> "480p"
                else -> detectQuality("$fallbackName $msName $msPath")
            }

            val audioStreams = mediaStreams.filter { it.str("Type").equals("Audio", ignoreCase = true) }
            val soundCodec = audioStreams.firstOrNull()?.str("Codec")?.uppercase()
            val audioLangs = audioStreams.mapNotNull { st ->
                val raw = st.str("Language") ?: st.str("DisplayTitle")
                normalizeEmbyLang(raw)
            }.distinct()

            val sizeBytes = ms.get("Size")?.takeIf { !it.isJsonNull }?.let { runCatching { it.asLong }.getOrNull() }
            val sizeLabel = formatEmbyBytes(sizeBytes) ?: "Emby Direct"
            val langLabel = when {
                audioLangs.size > 2 -> "Multi Audio (${audioLangs.take(3).joinToString(", ")})"
                audioLangs.size == 2 -> "Dual Audio (${audioLangs.joinToString(", ")})"
                audioLangs.size == 1 -> audioLangs.first()
                else -> null
            }

            out.add(
                Stream(
                    url = streamUrl,
                    rawUrl = streamUrl,
                    name = "[Emby] ${server.name} - $quality",
                    title = listOfNotNull(
                        displayTitle,
                        videoCodec,
                        soundCodec,
                        container?.uppercase(),
                    ).joinToString(" • "),
                    quality = quality,
                    size = sizeLabel,
                    codec = videoCodec,
                    sound = soundCodec,
                    language = langLabel,
                    audioLangs = audioLangs,
                    isDual = audioLangs.size == 2,
                    isMulti = audioLangs.size > 2,
                    addonId = "emby-${server.id}",
                    addonName = server.name,
                    serverName = server.name,
                    behaviorHints = BehaviorHints(
                        notWebReady = true,
                        filename = msPath.substringAfterLast('/').ifBlank { "$fallbackName${ext.ifBlank { ".mkv" }}" },
                        audioCodec = soundCodec,
                        proxyHeaders = ProxyHeaders(request = embyHeaders),
                    ),
                )
            )
        }
    }

    private fun normalizeEmbyLang(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val lower = raw.lowercase()
        return when {
            lower.startsWith("eng") || lower == "en" -> "English"
            lower.startsWith("hin") || lower == "hi" -> "Hindi"
            lower.startsWith("ben") || lower == "bn" || lower.contains("bangla") -> "Bangla"
            lower.startsWith("tam") || lower == "ta" -> "Tamil"
            lower.startsWith("tel") || lower == "te" -> "Telugu"
            lower.startsWith("mal") || lower == "ml" -> "Malayalam"
            lower.startsWith("kan") || lower == "kn" -> "Kannada"
            lower.startsWith("urd") || lower == "ur" -> "Urdu"
            lower.startsWith("kor") || lower == "ko" -> "Korean"
            lower.startsWith("jpn") || lower.startsWith("jap") || lower == "ja" -> "Japanese"
            lower.startsWith("spa") || lower == "es" -> "Spanish"
            lower.startsWith("fre") || lower.startsWith("fra") || lower == "fr" -> "French"
            lower.startsWith("ger") || lower.startsWith("deu") || lower == "de" -> "German"
            lower.startsWith("ara") || lower == "ar" -> "Arabic"
            else -> null
        }
    }

    private fun formatEmbyBytes(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) return String.format(java.util.Locale.US, "%.1f GB", gb)
        val mb = bytes / (1024.0 * 1024.0)
        return "${mb.toInt().coerceAtLeast(1)} MB"
    }

    // ─── CTGMovies Direct Scraper ───
    private suspend fun searchCtgMovies(
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<Stream> {
        for (q in generateQueries(title).take(2)) {
            val endpoint = if (isSeries) {
                "https://ctgmovies.com/api/v1/tv?search=${enc(q)}"
            } else {
                "https://ctgmovies.com/api/v1/movies?search=${enc(q)}"
            }
            val body = HttpClients.getString(endpoint, useFastLan = true) ?: continue
            val json = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: continue
            val list = json.getAsJsonArray("movies")
                ?: json.getAsJsonArray("tv_shows")
                ?: json.getAsJsonArray("results")
                ?: continue

            val matched = list.map { it.asJsonObject }
                .filter { isTitleMatch(it.str("title") ?: it.str("name").orEmpty(), title, year) }
                .take(2)
            if (matched.isEmpty()) continue

            val streams = mutableListOf<Stream>()
            for (item in matched) {
                val key = item.str("slug") ?: item.str("id") ?: continue
                val detailUrl = if (isSeries) {
                    "https://ctgmovies.com/api/v1/tv/${enc(key)}"
                } else {
                    "https://ctgmovies.com/api/v1/movies/${enc(key)}"
                }
                val dBody = HttpClients.getString(detailUrl, useFastLan = true) ?: continue
                val dJson = runCatching { JsonParser.parseString(dBody).asJsonObject }.getOrNull() ?: continue
                val links = if (isSeries) {
                    val eps = dJson.getAsJsonArray("episodes") ?: JsonArray()
                    val targetEp = eps.map { it.asJsonObject }.firstOrNull {
                        (it.int("season_number") ?: 1) == season && (it.int("episode_number") ?: 1) == episode
                    }
                    targetEp?.getAsJsonArray("links") ?: JsonArray()
                } else {
                    dJson.getAsJsonArray("links") ?: JsonArray()
                }
                for (lEl in links) {
                    val link = lEl.asJsonObject
                    val direct = link.str("hls_url") ?: link.str("url") ?: continue
                    if (direct.contains("ftp.ctgfun.com", ignoreCase = true)) continue
                    val quality = link.str("quality") ?: detectQuality(direct)
                    val sizeBytes = link.get("size_bytes")?.takeIf { !it.isJsonNull }?.asLong
                    val sizeLabel = sizeBytes?.let { "${it / 1024L / 1024L} MB" } ?: "BDIX"
                    streams.add(
                        Stream(
                            url = direct,
                            rawUrl = direct,
                            name = "[BDIX FTP] CTGMovies - $quality",
                            title = "${dJson.str("title") ?: title} ($sizeLabel)",
                            quality = quality,
                            size = sizeLabel,
                            addonId = "custom-ftp-ctgmovies",
                            addonName = "BDIX Fast FTP Servers",
                            serverName = "CTGMovies (${link.str("source_display") ?: "BDIX"})",
                        )
                    )
                }
            }
            if (streams.isNotEmpty()) return streams
        }
        return emptyList()
    }

    // ─── DiscoveryFTP Direct Scraper ───
    private suspend fun searchDiscoveryFtp(
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<Stream> {
        val padSeason = season.toString().padStart(2, '0')
        val padEp = episode.toString().padStart(2, '0')
        val epRegex = Regex("(?:s0?${season}e0?$episode|s${padSeason}e0?$episode|episode\\s*0?$episode|e0?$episode)", RegexOption.IGNORE_CASE)

        for (q in generateQueries(title).take(2)) {
            val endpoint = if (isSeries) {
                "http://movies.discoveryftp.net/s/find/${enc(q)}"
            } else {
                "http://movies.discoveryftp.net/m/find/${enc(q)}"
            }
            val html = HttpClients.getString(endpoint, useFastLan = true) ?: continue
            val doc = Jsoup.parse(html, endpoint)
            val streams = mutableListOf<Stream>()
            val seen = HashSet<String>()

            if (!isSeries) {
                val links = doc.select("a[href*=/m/view/]").take(5)
                for (a in links) {
                    val mId = Regex("/m/view/(\\d+)").find(a.attr("href"))?.groupValues?.get(1) ?: continue
                    val cardTitle = a.parent()?.selectFirst(".details h3")?.text()?.trim().orEmpty()
                    if (cardTitle.isNotBlank() && !isTitleMatch(cardTitle, title, year)) continue
                    val plText = HttpClients.getString("http://movies.discoveryftp.net/m/playlist/$mId", useFastLan = true) ?: continue
                    val vUrl = Regex("https?://[^\\s\\r\\n]+\\.(?:mp4|mkv|avi|webm)[^\\s\\r\\n]*", RegexOption.IGNORE_CASE)
                        .find(plText)?.value?.trim() ?: continue
                    if (!seen.add(vUrl)) continue
                    val quality = detectQuality(vUrl)
                    streams.add(
                        Stream(
                            url = vUrl,
                            rawUrl = vUrl,
                            name = "[BDIX FTP] DiscoveryFTP - $quality",
                            title = "${cardTitle.ifBlank { title }} (DiscoveryFTP)",
                            quality = quality,
                            size = "BDIX Gigabit",
                            addonId = "custom-ftp-discovery",
                            addonName = "BDIX Fast FTP Servers",
                            serverName = "DiscoveryFTP CDN",
                        )
                    )
                }
            } else {
                val links = doc.select("a[href*=/s/view/]").take(5)
                for (a in links) {
                    val sId = Regex("/s/view/(\\d+)").find(a.attr("href"))?.groupValues?.get(1) ?: continue
                    val cardTitle = a.selectFirst(".ftitle")?.text()?.replace(Regex("\\(\\(\\d+\\)\\)"), "")?.trim().orEmpty()
                    if (cardTitle.isNotBlank() && !isTitleMatch(cardTitle, title, year)) continue
                    val sHtml = HttpClients.getString("http://movies.discoveryftp.net/s/view/$sId/$padSeason", useFastLan = true) ?: continue
                    val epDoc = Jsoup.parse(sHtml)
                    val vUrls = epDoc.select("a[href]")
                        .map { it.attr("href") }
                        .filter { Regex("\\.(mkv|mp4|webm)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                    for (vUrl in vUrls) {
                        if (epRegex.containsMatchIn(vUrl) || vUrls.size == 1) {
                            if (!seen.add(vUrl)) continue
                            val quality = detectQuality(vUrl)
                            streams.add(
                                Stream(
                                    url = vUrl,
                                    rawUrl = vUrl,
                                    name = "[BDIX FTP] DiscoveryFTP - $quality",
                                    title = "${cardTitle.ifBlank { title }} S${padSeason}E$padEp (DiscoveryFTP)",
                                    quality = quality,
                                    size = "BDIX Gigabit",
                                    addonId = "custom-ftp-discovery",
                                    addonName = "BDIX Fast FTP Servers",
                                    serverName = "DiscoveryFTP CDN",
                                )
                            )
                            break
                        }
                    }
                }
            }
            if (streams.isNotEmpty()) return streams
        }
        return emptyList()
    }

    // ─── Circle/Sam FTP Direct Scraper ───
    private suspend fun searchCircleSam(title: String, year: String?, isSeries: Boolean): List<Stream> {
        for (q in generateQueries(title).take(2)) {
            val body = HttpClients.getString("http://10.10.10.3/api/search?search=${enc(q)}", useFastLan = true) ?: continue
            val arr = runCatching { JsonParser.parseString(body).asJsonArray }.getOrNull() ?: continue
            val streams = mutableListOf<Stream>()
            val typeParam = if (isSeries) "tv" else "movies"
            for (el in arr.take(6)) {
                val obj = el.asJsonObject
                val id = obj.str("id") ?: continue
                val itemTitle = obj.str("title") ?: continue
                if (!isTitleMatch(itemTitle, title, year)) continue
                val streamUrl = "http://10.10.10.3/api/stream/video/stream?type=$typeParam&id=$id"
                val quality = detectQuality("${obj.str("file_path").orEmpty()} $itemTitle")
                streams.add(
                    Stream(
                        url = streamUrl,
                        rawUrl = streamUrl,
                        name = "[BDIX FTP] Circle/Sam - $quality",
                        title = "$itemTitle (Circle/Sam FTP)",
                        quality = quality,
                        size = "BDIX Direct",
                        addonId = "custom-ftp-circlesam",
                        addonName = "BDIX Fast FTP Servers",
                        serverName = "Circle/Sam FTP (10.10.10.3)",
                    )
                )
            }
            if (streams.isNotEmpty()) return streams
        }
        return emptyList()
    }

    // ─── Cloud Media Direct Scraper ───
    private suspend fun searchCloudMedia(
        title: String,
        year: String?,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<Stream> {
        val padSeason = season.toString().padStart(2, '0')
        val padEp = episode.toString().padStart(2, '0')
        val epRegex = Regex("(?:s0?${season}e0?$episode|s${padSeason}e0?$episode|episode\\s*0?$episode|e0?$episode)", RegexOption.IGNORE_CASE)

        for (q in generateQueries(title).take(2)) {
            val html = HttpClients.getString("http://172.19.178.179/search.php?q=${enc(q)}", useFastLan = true) ?: continue
            val doc = Jsoup.parse(html, "http://172.19.178.179/")
            val streams = mutableListOf<Stream>()
            val selector = if (isSeries) "a[href*=series.php?id=]" else "a[href*=movie.php?id=]"
            val candidates = doc.select(selector).filter { a ->
                isTitleMatch(a.text().trim(), title, year)
            }.take(2)

            for (cand in candidates) {
                val dUrl = cand.absUrl("href").takeIf { it.startsWith("http") } ?: continue
                val dHtml = HttpClients.getString(dUrl, useFastLan = true) ?: continue
                val vLinks = Regex("(?:src|href)=[\"'](http://172\\.19\\.[^\"']*\\.(?:mp4|mkv|avi|webm)[^\"']*)[\"']", RegexOption.IGNORE_CASE)
                    .findAll(dHtml)
                    .map { it.groupValues[1].replace("&amp;", "&") }
                    .toList()
                for (vUrl in vLinks) {
                    if (!isSeries || epRegex.containsMatchIn(vUrl) || vLinks.size == 1) {
                        val quality = detectQuality(vUrl)
                        streams.add(
                            Stream(
                                url = vUrl,
                                rawUrl = vUrl,
                                name = "[BDIX FTP] Cloud Media - $quality",
                                title = if (isSeries) "${cand.text()} S${padSeason}E$padEp" else "${cand.text()} ($quality)",
                                quality = quality,
                                size = "BDIX Direct",
                                addonId = "custom-ftp-cloudmedia",
                                addonName = "BDIX Fast FTP Servers",
                                serverName = "Cloud Media (172.19.178.179)",
                            )
                        )
                        if (isSeries) break
                    }
                }
            }
            if (streams.isNotEmpty()) return streams
        }
        return emptyList()
    }

    // ─── Ghuri FTP Direct Scraper ───
    private suspend fun searchGhuriFtp(title: String, imdbId: String?, year: String?): List<Stream> {
        for (q in generateQueries(title).take(2)) {
            val url = "http://103.96.104.6/msearch.php?q=M&searchquery=${enc(q)}"
            val html = HttpClients.getString(url, useFastLan = true) ?: continue
            val doc = Jsoup.parse(html, "http://103.96.104.6/")
            var links = doc.select("a[href*=movie.php?]").mapNotNull { it.absUrl("href").takeIf { u -> u.startsWith("http") } }
            if (!imdbId.isNullOrBlank()) {
                val imdbMatches = links.filter { it.contains(imdbId) }
                if (imdbMatches.isNotEmpty()) links = imdbMatches
            }
            val streams = mutableListOf<Stream>()
            for (movieUrl in links.take(3)) {
                val mHtml = HttpClients.getString(movieUrl, useFastLan = true) ?: continue
                val match = Regex("href=[\"'](http://103\\.96\\.104\\.6/data_content/[^\"']*\\.(?:mp4|mkv|avi))[\"']", RegexOption.IGNORE_CASE)
                    .find(mHtml) ?: continue
                val vUrl = match.groupValues[1]
                if (!isTitleMatch(vUrl, title, year)) continue
                val quality = detectQuality(vUrl)
                streams.add(
                    Stream(
                        url = vUrl,
                        rawUrl = vUrl,
                        name = "[BDIX FTP] Ghuri - $quality",
                        title = "$title - Ghuri BDIX High-Speed",
                        quality = quality,
                        size = "BDIX Direct",
                        addonId = "custom-ftp-ghuri",
                        addonName = "BDIX Fast FTP Servers",
                        serverName = "Ghuri FTP (103.96)",
                    )
                )
            }
            if (streams.isNotEmpty()) return streams
        }
        return emptyList()
    }

    // ─── IBCCL BDIX Direct Scraper (103.203.93.2) ───
    @Volatile
    private var cachedIbcclAuth: Triple<String, String, Long>? = null // cookie, csrf, ts

    private suspend fun searchIbcclFtp(title: String, year: String?): List<Stream> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val now = System.currentTimeMillis()
            val auth = cachedIbcclAuth?.takeIf { now - it.third < 10L * 60L * 1000L } ?: run {
                val req = okhttp3.Request.Builder().url("http://103.203.93.2/").build()
                HttpClients.fastLanClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@run null
                    val cookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(";") }
                    val html = resp.body?.string().orEmpty()
                    val token = Regex("name=[\"']csrf-token[\"'][^>]*content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                        ?: Regex("content=[\"']([^\"']+)[\"'][^>]*name=[\"']csrf-token[\"']", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                        ?: ""
                    if (token.isNotBlank()) Triple(cookies, token, now).also { cachedIbcclAuth = it } else null
                }
            } ?: return@withContext emptyList()

            val results = mutableListOf<Stream>()
            val seen = HashSet<String>()
            for (q in generateQueries(title).take(2)) {
                val body = HttpClients.postForm(
                    url = "http://103.203.93.2/search_movies",
                    fields = mapOf("query" to q),
                    useFastLan = true,
                    headers = mapOf(
                        "X-Requested-With" to "XMLHttpRequest",
                        "X-CSRF-TOKEN" to auth.second,
                        "Cookie" to auth.first,
                        "Referer" to "http://103.203.93.2/",
                    ),
                ) ?: continue
                val json = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: continue
                if (json.str("status") != "success") continue
                val arr = json.getAsJsonArray("data") ?: continue
                for (el in arr) {
                    val item = el.asJsonObject
                    val host = item.str("drive_host") ?: continue
                    val videoUrl = item.str("video_url") ?: continue
                    val folderOrTitle = item.str("video_folder_name") ?: videoUrl
                    if (!isTitleMatch(folderOrTitle, title, year)) continue
                    val parts = listOfNotNull(
                        host.trimEnd('/'),
                        item.str("category_name")?.let { enc(it).replace("+", "%20") },
                        item.str("sub_category_title")?.let { enc(it).replace("+", "%20") },
                        item.str("video_folder_name")?.let { enc(it).replace("+", "%20") },
                        enc(videoUrl).replace("+", "%20"),
                    )
                    val streamUrl = parts.joinToString("/")
                    if (!seen.add(streamUrl)) continue
                    val quality = detectQuality(folderOrTitle)
                    results.add(
                        Stream(
                            url = streamUrl,
                            rawUrl = streamUrl,
                            name = "[BDIX FTP] IBCCL - $quality",
                            title = "$folderOrTitle (IBCCL BDIX Gigabit)",
                            quality = quality,
                            size = "BDIX Gigabit",
                            addonId = "custom-ftp-ibccl",
                            addonName = "BDIX Fast FTP Servers",
                            serverName = "IBCCL FTP (${item.str("drive") ?: "Fast"})",
                        )
                    )
                }
                if (results.isNotEmpty()) break
            }
            results
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun generateQueries(title: String): List<String> {
        val raw = title.trim()
        if (raw.isBlank()) return emptyList()
        val set = LinkedHashSet<String>()
        set.add(raw)
        val colonPart = raw.split(Regex("[:\\-–—]"))[0].trim()
        if (colonPart.length >= 2) set.add(colonPart)
        val clean = raw.replace(Regex("[^a-zA-Z0-9\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        if (clean.length >= 2) set.add(clean)
        return set.filter { it.length >= 2 }
    }

    private fun isTitleMatch(candidate: String, targetTitle: String, targetYear: String?): Boolean {
        val candNorm = candidate.lowercase().replace(Regex("[^a-z0-9]"), " ").replace(Regex("\\s+"), " ").trim()
            .replace(Regex("^[\\d\\s._-]+"), "").trim()
        val targNorm = targetTitle.lowercase().replace(Regex("[^a-z0-9]"), " ").replace(Regex("\\s+"), " ").trim()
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

    private fun detectQuality(text: String): String = when {
        Regex("2160p|4k", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "4K"
        Regex("1080p", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "1080p"
        Regex("720p", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "720p"
        else -> "HD"
    }

    private fun JsonArray.getOrNullOrNull(index: Int) = if (index in 0 until size()) get(index) else null
    private fun JsonObject.str(k: String): String? = get(k)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String): Int? = get(k)?.takeIf { !it.isJsonNull }?.asInt
    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
}
