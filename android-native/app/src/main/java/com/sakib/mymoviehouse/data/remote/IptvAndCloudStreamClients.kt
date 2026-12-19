package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.BufferedReader
import java.io.StringReader
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure on-device IPTV M3U / Xtream Codes streaming parser and fetcher.
 */
class IptvClient {

    companion object {
        private const val MAX_M3U_CHANNELS = 50_000
        private const val M3U_BATCH_SIZE = 200
        internal const val MAX_PLAYLIST_BYTES = 15L * 1024L * 1024L
        private val TVG_LOGO_REGEX = Regex("tvg-logo=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val TVG_NAME_REGEX = Regex("tvg-name=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val TVG_ID_REGEX = Regex("tvg-id=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val GROUP_TITLE_REGEX = Regex("group-title=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val ADULT_CAT_REGEX = Regex(
            "\\b(xxx|adult|18\\+|porn|playboy|hustler|brazzers|penthouse|redlight|erotic|babes|sex|dorcel|nsfw)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val SPORTS_CAT_REGEX = Regex(
            "\\b(sport|sports|t sports|sony ten|star sports|bein|espn|cricket|football|soccer|wwe|ufc|willow|supersport|sky sport|eurosport|nba|f1|dazn|ptv sports)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val MOVIES_CAT_REGEX = Regex(
            "\\b(movie|movies|cinema|film|films|hbo|star movies|zee cinema|sony max|cinemax|cine|goldmines|star gold|b4u movie)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val SERIES_CAT_REGEX = Regex(
            "\\b(series|tv series|serial|season|episode|drama series|web series)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val MUSIC_CAT_REGEX = Regex(
            "\\b(music|mtv|vh1|9xm|9x jalwa|8xm|sangeet|b4u music|mastiii|songs|radio)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val NEWS_CAT_REGEX = Regex(
            "\\b(news|samachar|khobor|somoy|jamuna|ekattor|dbc|channel 24|cnn|bbc|al jazeera|ndtv|aaj tak|republic|abp|india today|bloomberg|euronews)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val KIDS_CAT_REGEX = Regex(
            "\\b(cartoon|kids|pogo|nickelodeon|nick|disney|sonic|hungama|toon|anime|animation|duronto|chuchu)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val DOC_CAT_REGEX = Regex(
            "\\b(documentary|discovery|national geographic|nat geo|natgeo|animal planet|history|bbc earth|tlc|smithsonian)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val GENERIC_GROUP_REGEX = Regex(
            "^(live tv|iptv|channels|all|general|stream|default)$",
            RegexOption.IGNORE_CASE,
        )

        const val DEFAULT_LIVE_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

        /**
         * Splits Kodi/IPTV pipe-delimited header suffix from a stream URL
         * (e.g. `https://host/live.m3u8|User-Agent=Foo&Referer=https://bar`)
         * and merges parsed headers over [baseHeaders].
         */
        fun splitUrlAndPipeHeaders(
            rawUrl: String,
            baseHeaders: Map<String, String> = emptyMap(),
        ): Pair<String, Map<String, String>> {
            val trimmed = rawUrl.trim()
            val merged = LinkedHashMap<String, String>()
            baseHeaders.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) merged[k.trim()] = v.trim()
            }
            val pipeIdx = trimmed.indexOf('|')
            if (pipeIdx <= 0 || pipeIdx >= trimmed.lastIndex) {
                return trimmed to merged
            }
            val suffix = trimmed.substring(pipeIdx + 1)
            if (!suffix.contains('=')) {
                return trimmed to merged
            }
            val cleanUrl = trimmed.substring(0, pipeIdx).trim()
            for (pair in suffix.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val rawKey = decodeHeaderToken(pair.substring(0, eq)).trim()
                val rawVal = decodeHeaderToken(pair.substring(eq + 1)).trim()
                if (rawKey.isBlank() || rawVal.isBlank()) continue
                val canonicalKey = when (rawKey.lowercase(Locale.US)) {
                    "user-agent", "http-user-agent" -> "User-Agent"
                    "referer", "referrer", "http-referer", "http-referrer" -> "Referer"
                    "origin", "http-origin" -> "Origin"
                    "cookie", "http-cookie" -> "Cookie"
                    "authorization" -> "Authorization"
                    else -> rawKey
                }
                merged[canonicalKey] = rawVal
            }
            return cleanUrl to merged
        }

        private fun decodeHeaderToken(value: String): String {
            return try {
                URLDecoder.decode(value, StandardCharsets.UTF_8.name())
            } catch (_: Exception) {
                value
            }
        }
    }

    fun detectCategory(title: String, group: String = "", logo: String = "", isAdult: Boolean = false): String {
        if (isAdult) return "Adult"
        val text = "$title $group $logo".lowercase()
        return when {
            ADULT_CAT_REGEX.containsMatchIn(text) -> "Adult"
            SPORTS_CAT_REGEX.containsMatchIn(text) -> "Sports"
            MOVIES_CAT_REGEX.containsMatchIn(text) -> "Movies"
            SERIES_CAT_REGEX.containsMatchIn(text) -> "TV Series"
            MUSIC_CAT_REGEX.containsMatchIn(text) -> "Music"
            NEWS_CAT_REGEX.containsMatchIn(text) -> "News"
            KIDS_CAT_REGEX.containsMatchIn(text) -> "Kids"
            DOC_CAT_REGEX.containsMatchIn(text) -> "Documentary"
            group.isNotBlank() && !GENERIC_GROUP_REGEX.matches(group.trim()) -> group.trim()
            else -> "Entertainment"
        }
    }

    fun parseM3uStream(
        reader: BufferedReader,
        playlistId: String = "",
        playlistName: String = "IPTV",
        isAdult: Boolean = false,
        batchSize: Int = M3U_BATCH_SIZE,
        maxChannels: Int = MAX_M3U_CHANNELS,
        onBatch: ((List<IptvChannel>) -> Unit)? = null,
    ): List<IptvChannel> {
        val channels = mutableListOf<IptvChannel>()
        val batch = ArrayList<IptvChannel>(batchSize)

        var pendingTitle: String? = null
        var pendingLogo = ""
        var pendingGroup = "Entertainment"
        var pendingRawGroup = ""
        var pendingTvgId = ""
        val pendingHeaders = linkedMapOf<String, String>()

        var totalChars = 0L
        var line: String?
        while (reader.readLine().also { line = it } != null) {
            if (channels.size >= maxChannels) break
            totalChars += line!!.length + 1L
            if (totalChars > MAX_PLAYLIST_BYTES) break
            val trimmed = line!!.trim().trimStart('\uFEFF')
            if (trimmed.isEmpty()) continue

            if (trimmed.startsWith("#EXTINF:", ignoreCase = true)) {
                val logo = TVG_LOGO_REGEX.find(trimmed)?.groupValues?.get(1).orEmpty()
                val nameAttr = TVG_NAME_REGEX.find(trimmed)?.groupValues?.get(1).orEmpty()
                val tvgId = TVG_ID_REGEX.find(trimmed)?.groupValues?.get(1).orEmpty()
                val groupAttr = GROUP_TITLE_REGEX.find(trimmed)?.groupValues?.get(1).orEmpty().trim()
                val commaIdx = findExtinfTitleComma(trimmed)
                val title = if (commaIdx != -1) trimmed.substring(commaIdx + 1).trim() else nameAttr.ifBlank { "Live Channel" }

                pendingTitle = title.ifBlank { nameAttr.ifBlank { "Live Channel" } }
                pendingLogo = logo
                pendingRawGroup = groupAttr
                pendingTvgId = tvgId.ifBlank { pendingTitle!! }
                pendingGroup = detectCategory(pendingTitle!!, groupAttr, logo, isAdult)
                pendingHeaders.clear()
            } else if (trimmed.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                val opt = trimmed.substringAfter(':').trim()
                val eqIdx = opt.indexOf('=')
                if (eqIdx > 0) {
                    val key = opt.substring(0, eqIdx).trim().lowercase()
                    val value = opt.substring(eqIdx + 1).trim()
                    if (value.isNotBlank()) {
                        when (key) {
                            "http-user-agent" -> pendingHeaders["User-Agent"] = value
                            "http-referrer", "http-referer" -> pendingHeaders["Referer"] = value
                            "http-origin" -> pendingHeaders["Origin"] = value
                            "http-cookie" -> pendingHeaders["Cookie"] = value
                        }
                    }
                }
            } else if (!trimmed.startsWith("#")) {
                val (cleanUrl, mergedHeaders) = splitUrlAndPipeHeaders(trimmed, pendingHeaders)
                val lowerUrl = cleanUrl.lowercase()
                val isSupportedScheme = lowerUrl.startsWith("http://") ||
                    lowerUrl.startsWith("https://") ||
                    lowerUrl.startsWith("rtmp://") ||
                    lowerUrl.startsWith("rtsp://")
                if (isSupportedScheme) {
                    val chTitle = pendingTitle ?: ("Channel ${channels.size + 1}")
                    val chGroup = if (pendingTitle != null) pendingGroup else detectCategory(chTitle, "", "", isAdult)
                    val ch = IptvChannel(
                        id = buildDeterministicId(
                            playlistKey = playlistId.ifBlank { playlistName },
                            index = channels.size,
                            tvgId = pendingTvgId,
                            streamUrl = cleanUrl,
                        ),
                        name = chTitle,
                        logo = pendingLogo.takeIf { it.isNotBlank() },
                        group = chGroup,
                        category = chGroup,
                        rawGroup = pendingRawGroup,
                        url = cleanUrl,
                        playlistName = playlistName,
                        isLive = true,
                        headers = mergedHeaders,
                        adult = isAdult,
                        playlistId = playlistId,
                    )
                    channels.add(ch)
                    if (onBatch != null) {
                        batch.add(ch)
                        if (batch.size >= batchSize) {
                            onBatch(batch.toList())
                            batch.clear()
                        }
                    }
                }
                pendingTitle = null
                pendingLogo = ""
                pendingRawGroup = ""
                pendingTvgId = ""
                pendingHeaders.clear()
            }
        }
        if (onBatch != null && batch.isNotEmpty()) {
            onBatch(batch.toList())
            batch.clear()
        }
        return channels
    }

    fun parseM3u(
        m3uContent: String,
        playlistName: String = "IPTV",
        playlistId: String = "",
        isAdult: Boolean = false,
    ): List<IptvChannel> {
        if (m3uContent.isBlank()) return emptyList()
        return BufferedReader(StringReader(m3uContent)).use { reader ->
            parseM3uStream(
                reader = reader,
                playlistId = playlistId,
                playlistName = playlistName,
                isAdult = isAdult,
            )
        }
    }

    internal fun findExtinfTitleComma(line: String): Int {
        var inQuote: Char? = null
        for (i in line.indices) {
            val ch = line[i]
            when {
                inQuote != null -> {
                    if (ch == inQuote && (i == 0 || line[i - 1] != '\\')) {
                        inQuote = null
                    }
                }
                ch == '"' || ch == '\'' -> inQuote = ch
                ch == ',' -> return i
            }
        }
        return line.indexOf(',')
    }

    private fun buildDeterministicId(
        playlistKey: String,
        index: Int,
        tvgId: String,
        streamUrl: String,
    ): String {
        val raw = "$playlistKey|$index|$tvgId|$streamUrl"
        val hash = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(StandardCharsets.UTF_8))
            digest.take(8).joinToString("") { String.format(Locale.US, "%02x", it) }
        }.getOrElse { raw.hashCode().toUInt().toString(16) }
        return "iptv:$hash"
    }

    suspend fun fetchM3u(
        url: String,
        playlistName: String,
        playlistId: String = "",
        isAdult: Boolean = false,
        onBatch: ((List<IptvChannel>) -> Unit)? = null,
    ): List<IptvChannel> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) VLC/3.0.18")
            .header("Accept", "*/*")
            .build()
        HttpClients.standardClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} fetching M3U playlist")
            }
            val contentLen = resp.body?.contentLength() ?: -1L
            if (contentLen > MAX_PLAYLIST_BYTES) {
                throw IllegalStateException("M3U playlist exceeds 15 MB size limit")
            }
            val bodyStream = resp.body?.charStream()
                ?: throw IllegalStateException("Empty M3U response body")
            val parsed = BufferedReader(bodyStream).use { reader ->
                parseM3uStream(
                    reader = reader,
                    playlistId = playlistId,
                    playlistName = playlistName,
                    isAdult = isAdult,
                    onBatch = onBatch,
                )
            }
            val elapsed = System.currentTimeMillis() - t0
            AppLogger.liveTv(
                "m3u loaded playlist=$playlistName host=${AppLogger.maskUrl(url)} count=${parsed.size} elapsedMs=$elapsed adult=$isAdult"
            )
            parsed
        }
    }

    suspend fun fetchXtream(
        serverUrl: String,
        username: String,
        password: String,
        playlistName: String,
        playlistId: String = "",
        isAdult: Boolean = false,
    ): List<IptvChannel> {
        var cleanServer = serverUrl.trim().trimEnd('/')
        if (!cleanServer.startsWith("http://", ignoreCase = true) &&
            !cleanServer.startsWith("https://", ignoreCase = true)
        ) {
            cleanServer = "http://$cleanServer"
        }
        val apiUrl = "$cleanServer/player_api.php?username=${enc(username)}&password=${enc(password)}&action=get_live_streams"
        val body = HttpClients.getString(
            url = apiUrl,
            headers = mapOf("User-Agent" to "IPTVSmarters/3.0.0"),
        ) ?: throw IllegalStateException("Failed to connect to Xtream Codes server.")

        val rootEl = runCatching { JsonParser.parseString(body) }.getOrNull()
            ?: throw IllegalStateException("Xtream Codes returned invalid JSON.")
        if (!rootEl.isJsonArray) {
            val authFailed = rootEl.isJsonObject &&
                rootEl.asJsonObject.getAsJsonObject("user_info")?.get("auth")?.let {
                    !it.isJsonNull && it.asString == "0"
                } == true
            throw IllegalStateException(
                if (authFailed) "Xtream Codes authentication failed. Check username/password."
                else "Xtream Codes did not return a valid live stream list."
            )
        }
        val arr = rootEl.asJsonArray
        return arr.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val obj = el.asJsonObject
            val streamId = obj.get("stream_id")?.takeIf { !it.isJsonNull }?.asString ?: return@mapNotNull null
            val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: "Live Channel"
            val rawGroup = obj.get("category_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val logo = obj.get("stream_icon")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val cat = detectCategory(name, rawGroup, logo, isAdult)
            IptvChannel(
                id = "iptv:${playlistId.ifBlank { "xt" }}:$streamId",
                name = name,
                logo = logo.takeIf { it.isNotBlank() },
                group = cat,
                category = cat,
                rawGroup = rawGroup,
                url = "$cleanServer/live/${enc(username)}/${enc(password)}/$streamId.m3u8",
                playlistName = playlistName,
                isLive = true,
                adult = isAdult,
                playlistId = playlistId,
            )
        }
    }

    suspend fun addAndLoadPlaylist(req: AddIptvPlaylistRequest): List<IptvPlaylist> {
        val playlistId = "iptv-pl-${System.currentTimeMillis()}"
        val playlist = IptvPlaylist(
            id = playlistId,
            name = req.name.trim().ifBlank { "Custom IPTV" },
            type = req.type,
            url = req.url?.trim(),
            rawContent = req.rawContent,
            serverUrl = req.serverUrl?.trim(),
            username = req.username?.trim(),
            password = req.password,
            enabled = true,
            builtin = false,
            createdAt = System.currentTimeMillis().toString(),
            adult = req.adult,
            lastFetchedAt = System.currentTimeMillis(),
        )
        val channels = loadPlaylistChannels(playlist)
        val updated = LocalSourcesStore.getIptvPlaylists().toMutableList().apply { add(playlist) }
        LocalSourcesStore.saveIptvPlaylists(updated)
        LocalSourcesStore.saveCachedChannelsForPlaylist(playlist.id, channels)
        return updated
    }

    suspend fun loadPlaylistChannels(
        pl: IptvPlaylist,
        onBatch: ((List<IptvChannel>) -> Unit)? = null,
    ): List<IptvChannel> {
        return when (pl.type) {
            "xtream" -> {
                val res = fetchXtream(
                    serverUrl = pl.serverUrl.orEmpty(),
                    username = pl.username.orEmpty(),
                    password = pl.password.orEmpty(),
                    playlistName = pl.name,
                    playlistId = pl.id,
                    isAdult = pl.adult,
                )
                if (onBatch != null && res.isNotEmpty()) onBatch(res)
                res
            }
            "raw" -> {
                BufferedReader(StringReader(pl.rawContent.orEmpty())).use { reader ->
                    parseM3uStream(
                        reader = reader,
                        playlistId = pl.id,
                        playlistName = pl.name,
                        isAdult = pl.adult,
                        onBatch = onBatch,
                    )
                }
            }
            else -> fetchM3u(
                url = pl.url.orEmpty(),
                playlistName = pl.name,
                playlistId = pl.id,
                isAdult = pl.adult,
                onBatch = onBatch,
            )
        }
    }

    suspend fun refreshSinglePlaylist(pl: IptvPlaylist): List<IptvChannel> {
        val cached = LocalSourcesStore.getCachedChannelsForPlaylist(pl.id)
        return try {
            val loaded = loadPlaylistChannels(pl)
            LocalSourcesStore.saveCachedChannelsForPlaylist(pl.id, loaded)
            LocalSourcesStore.updateIptvPlaylistStatus(
                id = pl.id,
                lastError = null,
                lastFetchedAt = System.currentTimeMillis(),
                usingSavedCopy = false,
            )
            loaded
        } catch (e: Exception) {
            val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Playlist load failed"
            AppLogger.liveTvError(
                "playlist failed id=${pl.id} name=${pl.name} host=${AppLogger.maskUrl(pl.url ?: pl.serverUrl.orEmpty())} err=$msg saved=${cached.size}"
            )
            LocalSourcesStore.updateIptvPlaylistStatus(
                id = pl.id,
                lastError = msg,
                lastFetchedAt = pl.lastFetchedAt,
                usingSavedCopy = cached.isNotEmpty(),
            )
            cached
        }
    }

    suspend fun refreshAllChannels(
        forceRefresh: Boolean = false,
        onBatch: ((List<IptvChannel>) -> Unit)? = null,
    ): List<IptvChannel> = coroutineScope {
        val playlists = LocalSourcesStore.getIptvPlaylists()
        val enabled = playlists.filter { it.enabled }
        if (enabled.isEmpty()) {
            LocalSourcesStore.saveCachedIptvChannels(emptyList())
            return@coroutineScope emptyList()
        }
        val now = System.currentTimeMillis()
        val collected = enabled.map { pl ->
            async {
                val cached = LocalSourcesStore.getCachedChannelsForPlaylist(pl.id)
                val isFresh = !forceRefresh &&
                    cached.isNotEmpty() &&
                    pl.lastFetchedAt > 0L &&
                    (now - pl.lastFetchedAt) < DefaultIptvPlaylists.STALE_TTL_MS
                if (isFresh) {
                    LocalSourcesStore.updateIptvPlaylistStatus(
                        id = pl.id,
                        lastError = null,
                        lastFetchedAt = pl.lastFetchedAt,
                        usingSavedCopy = false,
                    )
                    if (onBatch != null) onBatch(cached.map { it.copy(adult = pl.adult) })
                    return@async cached.map { it.copy(adult = pl.adult) }
                }
                // Stale-while-revalidate: emit saved copy immediately if available while fetching fresh
                if (cached.isNotEmpty() && onBatch != null) {
                    onBatch(cached.map { it.copy(adult = pl.adult) })
                }
                try {
                    val loaded = loadPlaylistChannels(pl, onBatch = onBatch)
                    LocalSourcesStore.saveCachedChannelsForPlaylist(pl.id, loaded)
                    LocalSourcesStore.updateIptvPlaylistStatus(
                        id = pl.id,
                        lastError = null,
                        lastFetchedAt = System.currentTimeMillis(),
                        usingSavedCopy = false,
                    )
                    loaded
                } catch (e: Exception) {
                    val errMsg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Playlist load failed"
                    AppLogger.liveTvError(
                        "playlist failed id=${pl.id} name=${pl.name} host=${AppLogger.maskUrl(pl.url ?: pl.serverUrl.orEmpty())} err=$errMsg saved=${cached.size}"
                    )
                    LocalSourcesStore.updateIptvPlaylistStatus(
                        id = pl.id,
                        lastError = errMsg,
                        lastFetchedAt = pl.lastFetchedAt,
                        usingSavedCopy = cached.isNotEmpty(),
                    )
                    cached.map { it.copy(adult = pl.adult) }
                }
            }
        }.awaitAll().flatten()
        LocalSourcesStore.saveCachedIptvChannels(collected)
        collected
    }

    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
}

/**
 * Pure on-device CloudStream Repository & Plugin fetcher (ported from backend/cloudstream-manager.js).
 */
class CloudStreamClient {

    private val rawGhRegex =
        Regex("^https://raw\\.githubusercontent\\.com/([A-Za-z0-9-]+)/([A-Za-z0-9_.-]+)/(?:refs/heads/)?(.*)$", RegexOption.IGNORE_CASE)

    fun toJsDelivrUrl(rawUrl: String): String {
        val match = rawGhRegex.find(rawUrl.trim()) ?: return rawUrl
        val user = match.groupValues[1]
        val repo = match.groupValues[2]
        val rest = match.groupValues[3]
        return "https://cdn.jsdelivr.net/gh/$user/$repo@$rest"
    }

    fun buildDownloadCandidates(url: String, preferJsDelivr: Boolean = LocalSourcesStore.isJsDelivrMirrorEnabled()): List<String> {
        val cdn = toJsDelivrUrl(url)
        return if (cdn == url) {
            listOf(url)
        } else if (preferJsDelivr) {
            listOf(cdn, url)
        } else {
            listOf(url, cdn)
        }
    }

    fun normalizeRepoUrl(rawUrl: String): String {
        var url = rawUrl.trim()
            .replace(Regex("^(?:cloudstreamrepo|csrepo|cloudstream|cs3)://(?:https?://)?", RegexOption.IGNORE_CASE), "https://")
            .replace(Regex("^https?://cs\\.repo/\\??", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/manifest\\.json$", RegexOption.IGNORE_CASE), "")
            .trimEnd('/')

        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true) &&
            url.contains(".")
        ) {
            url = "https://$url"
        }

        if (url.contains("/refs/heads/") && !url.endsWith(".json", ignoreCase = true)) {
            return "$url/repo.json"
        }

        val ghMatch = Regex("^https?://github\\.com/([^/]+)/([^/]+)(/?.*)$", RegexOption.IGNORE_CASE).find(url)
        if (ghMatch != null) {
            val user = ghMatch.groupValues[1]
            val repo = ghMatch.groupValues[2].replace(Regex("\\.git$", RegexOption.IGNORE_CASE), "")
            var rest = ghMatch.groupValues[3]
            if (rest.isBlank() || rest == "/") {
                return "https://raw.githubusercontent.com/$user/$repo/builds/repo.json"
            }
            rest = rest.replace(Regex("^/blob/", RegexOption.IGNORE_CASE), "/")
            return "https://raw.githubusercontent.com/$user/$repo$rest"
        }

        if (!url.endsWith(".json", ignoreCase = true)) {
            return "$url/repo.json"
        }
        return url
    }

    companion object {
        const val MAX_PLUGIN_LISTS = 10
    }

    fun parseRepoNameAndInput(rawInput: String): Pair<String?, String> {
        val trimmed = rawInput.trim()
        val splitIdx = trimmed.indexOf(" : ")
        if (splitIdx > 0) {
            val leftName = trimmed.substring(0, splitIdx).trim()
            val rightTarget = trimmed.substring(splitIdx + 3).trim()
            if (leftName.isNotBlank() && rightTarget.isNotBlank()) {
                return leftName to rightTarget
            }
        }
        return null to trimmed
    }

    suspend fun resolveRepoInput(rawInput: String): String {
        val (_, targetInput) = parseRepoNameAndInput(rawInput)
        val trimmed = targetInput.trim()
        if (trimmed.matches(Regex("^[a-zA-Z0-9!_-]+$"))) {
            val resolvedLocation = if (trimmed.startsWith("!")) {
                val code = trimmed.removePrefix("!")
                val loc = HttpClients.getRedirectLocation("https://py.md/$code")
                loc?.takeIf { !it.startsWith("https://py.md/404") && it.trimEnd('/') != "https://py.md" }
            } else {
                val loc = HttpClients.getRedirectLocation("https://cutt.ly/$trimmed")
                loc?.takeIf { !it.startsWith("https://cutt.ly/404") && it.trimEnd('/') != "https://cutt.ly" }
            }
            if (resolvedLocation.isNullOrBlank()) {
                throw IllegalStateException("Shortcode '$trimmed' did not resolve to a repository URL")
            }
            return normalizeRepoUrl(resolvedLocation)
        }
        return normalizeRepoUrl(trimmed)
    }

    suspend fun fetchRepo(repoUrl: String, existingId: String? = null, existingBuiltin: Boolean = false): CloudStreamRepo {
        val (customName, _) = parseRepoNameAndInput(repoUrl)
        val clean = resolveRepoInput(repoUrl)
        val preferCdn = LocalSourcesStore.isJsDelivrMirrorEnabled()
        val baseCandidates = buildList {
            add(clean)
            if (clean.contains("/builds/")) {
                add(clean.replace("/builds/", "/master/"))
                add(clean.replace("/builds/", "/main/"))
            } else if (clean.contains("/master/")) {
                add(clean.replace("/master/", "/builds/"))
                add(clean.replace("/master/", "/main/"))
            }
        }
        val candidates = baseCandidates.flatMap { buildDownloadCandidates(it, preferCdn) }.distinct()

        var body: String? = null
        var resolvedUrl = clean
        for (cand in candidates) {
            body = HttpClients.getString(cand, headers = mapOf("User-Agent" to "CloudStream/3.0.0"))
            if (!body.isNullOrBlank()) {
                resolvedUrl = if (cand.startsWith("https://cdn.jsdelivr.net/")) clean else cand
                break
            }
        }
        if (body.isNullOrBlank()) {
            throw IllegalStateException("Could not fetch CloudStream repository from $clean")
        }

        val rootEl = JsonParser.parseString(body)
        var repoName = customName ?: "CloudStream Repository"
        var repoDesc = ""
        val parsedPlugins = mutableListOf<CloudStreamPlugin>()

        if (rootEl.isJsonArray) {
            parsedPlugins.addAll(parsePluginArray(rootEl.asJsonArray))
        } else if (rootEl.isJsonObject) {
            val obj = rootEl.asJsonObject
            if (customName == null) {
                repoName = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: repoName
            }
            repoDesc = obj.get("description")?.takeIf { !it.isJsonNull }?.asString ?: ""

            val directPlugins = obj.getAsJsonArray("plugins")
            val pluginLists = obj.getAsJsonArray("pluginLists")

            if (directPlugins != null && directPlugins.size() > 0) {
                parsedPlugins.addAll(parsePluginArray(directPlugins))
            } else if (pluginLists != null && pluginLists.size() > 0) {
                require(pluginLists.size() <= MAX_PLUGIN_LISTS) {
                    "Repository rejected: contains ${pluginLists.size()} plugin lists (max $MAX_PLUGIN_LISTS)."
                }
                for (pUrlEl in pluginLists) {
                    val rawPUrl = pUrlEl.takeIf { it.isJsonPrimitive }?.asString ?: continue
                    val fullPUrl = resolveUrl(resolvedUrl, rawPUrl)
                    var pBody: String? = null
                    for (cand in buildDownloadCandidates(fullPUrl, preferCdn)) {
                        pBody = HttpClients.getString(cand, headers = mapOf("User-Agent" to "CloudStream/3.0.0"))
                        if (!pBody.isNullOrBlank()) break
                    }
                    if (pBody.isNullOrBlank()) continue
                    val pEl = runCatching { JsonParser.parseString(pBody) }.getOrNull() ?: continue
                    if (pEl.isJsonArray) {
                        parsedPlugins.addAll(parsePluginArray(pEl.asJsonArray))
                    } else if (pEl.isJsonObject && pEl.asJsonObject.has("plugins")) {
                        parsedPlugins.addAll(parsePluginArray(pEl.asJsonObject.getAsJsonArray("plugins")))
                    }
                }
            }
        }

        return CloudStreamRepo(
            id = existingId ?: "cs-repo-${System.currentTimeMillis()}",
            name = repoName,
            url = resolvedUrl,
            rawUrl = repoUrl,
            description = repoDesc,
            enabled = true,
            builtin = existingBuiltin,
            plugins = parsedPlugins,
        )
    }

    suspend fun hydrateReposIfNeeded(repos: List<CloudStreamRepo>): List<CloudStreamRepo> = supervisorScope {
        var changed = false
        val updated = repos.map { repo ->
            async {
                if (repo.plugins.isEmpty() && !repo.url.startsWith("local://")) {
                    withTimeoutOrNull(4_500L) {
                        runCatching {
                            val fetched = fetchRepo(repo.url, existingId = repo.id, existingBuiltin = repo.builtin)
                            changed = true
                            repo.copy(
                                name = repo.name.ifBlank { fetched.name },
                                description = repo.description?.takeIf { it.isNotBlank() } ?: fetched.description,
                                plugins = fetched.plugins,
                            )
                        }.getOrNull()
                    } ?: repo
                } else {
                    repo
                }
            }
        }.awaitAll()

        if (changed) {
            LocalSourcesStore.saveCloudStreamRepos(updated)
        }
        updated
    }

    suspend fun refreshRepos(repos: List<CloudStreamRepo>): List<CloudStreamRepo> = coroutineScope {
        val updated = repos.map { repo ->
            async {
                if (!repo.enabled || repo.url.startsWith("local://")) {
                    repo
                } else {
                    runCatching {
                        val fetched = fetchRepo(repo.url, existingId = repo.id, existingBuiltin = repo.builtin)
                        val prevEnabled = repo.plugins.associate { it.pluginKey to it.enabled }
                        val mergedPlugins = fetched.plugins.map { plugin ->
                            plugin.copy(enabled = prevEnabled[plugin.pluginKey] ?: plugin.enabled)
                        }
                        repo.copy(
                            name = repo.name.ifBlank { fetched.name },
                            description = fetched.description?.takeIf { it.isNotBlank() } ?: repo.description,
                            plugins = mergedPlugins,
                        )
                    }.getOrDefault(repo)
                }
            }
        }.awaitAll()
        LocalSourcesStore.saveCloudStreamRepos(updated)
        updated
    }

    private fun parsePluginArray(arr: com.google.gson.JsonArray): List<CloudStreamPlugin> {
        return arr.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val name = o.get("name")?.takeIf { !it.isJsonNull }?.asString
                ?: o.get("internalName")?.takeIf { !it.isJsonNull }?.asString
                ?: return@mapNotNull null
            val internal = o.get("internalName")?.takeIf { !it.isJsonNull }?.asString
            val pUrl = o.get("url")?.takeIf { !it.isJsonNull }?.asString
            val icon = o.get("iconUrl")?.takeIf { !it.isJsonNull }?.asString
            val lang = o.get("language")?.takeIf { !it.isJsonNull }?.asString
            val tvTypes = o.getAsJsonArray("tvTypes")
                ?.mapNotNull { if (it.isJsonPrimitive) it.asString else null }
                .orEmpty()
            val version = o.get("version")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asInt }.getOrDefault(0) } ?: 0
            val apiVersion = o.get("apiVersion")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asInt }.getOrDefault(1) } ?: 1
            val status = o.get("status")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asInt }.getOrDefault(1) } ?: 1
            val authors = o.getAsJsonArray("authors")
                ?.mapNotNull { if (it.isJsonPrimitive) it.asString else null }
                .orEmpty()
            val fileSize = o.get("fileSize")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asLong }.getOrNull() }
            val fileHash = o.get("fileHash")?.takeIf { !it.isJsonNull }?.asString
            val description = o.get("description")?.takeIf { !it.isJsonNull }?.asString
            CloudStreamPlugin(
                internalName = internal,
                name = name,
                url = pUrl,
                iconUrl = icon,
                language = lang,
                tvTypes = tvTypes,
                enabled = true,
                version = version,
                apiVersion = apiVersion,
                status = status,
                authors = authors,
                fileSize = fileSize,
                fileHash = fileHash,
                description = description,
            )
        }
    }

    private fun resolveUrl(baseUrl: String, target: String): String {
        if (target.startsWith("http://", true) || target.startsWith("https://", true)) return target
        return try {
            URI(baseUrl).resolve(target).toString()
        } catch (_: Exception) {
            target
        }
    }
}
