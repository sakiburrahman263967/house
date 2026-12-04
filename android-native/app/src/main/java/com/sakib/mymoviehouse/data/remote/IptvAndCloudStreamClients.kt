package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Pure on-device IPTV M3U / Xtream Codes parser and fetcher (ported from backend/iptv-manager.js).
 */
class IptvClient {

    fun detectCategory(title: String, group: String = "", logo: String = ""): String {
        val text = "$title $group $logo".lowercase()
        return when {
            Regex("\\b(xxx|adult|18\\+|porn|playboy|hustler|brazzers|penthouse|redlight|erotic|babes|sex|dorcel|nsfw)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Adult"
            Regex("\\b(sport|sports|t sports|sony ten|star sports|bein|espn|cricket|football|soccer|wwe|ufc|willow|supersport|sky sport|eurosport|nba|f1|dazn|ptv sports)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Sports"
            Regex("\\b(movie|movies|cinema|film|films|hbo|star movies|zee cinema|sony max|cinemax|cine|goldmines|star gold|b4u movie)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Movies"
            Regex("\\b(series|tv series|serial|season|episode|drama series|web series)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "TV Series"
            Regex("\\b(music|mtv|vh1|9xm|9x jalwa|8xm|sangeet|b4u music|mastiii|songs|radio)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Music"
            Regex("\\b(news|samachar|khobor|somoy|jamuna|ekattor|dbc|channel 24|cnn|bbc|al jazeera|ndtv|aaj tak|republic|abp|india today|bloomberg|euronews)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "News"
            Regex("\\b(cartoon|kids|pogo|nickelodeon|nick|disney|sonic|hungama|toon|anime|animation|duronto|chuchu)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Kids"
            Regex("\\b(documentary|discovery|national geographic|nat geo|natgeo|animal planet|history|bbc earth|tlc|smithsonian)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "Documentary"
            group.isNotBlank() && !Regex("^(live tv|iptv|channels|all|general|stream|default)$", RegexOption.IGNORE_CASE).matches(group.trim()) -> group.trim()
            else -> "Entertainment"
        }
    }

    fun parseM3u(m3uContent: String, playlistName: String = "IPTV"): List<IptvChannel> {
        val lines = m3uContent.lines()
        val channels = mutableListOf<IptvChannel>()

        var pendingTitle: String? = null
        var pendingLogo = ""
        var pendingGroup = "Entertainment"
        var pendingRawGroup = ""

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val logo = Regex("tvg-logo=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1).orEmpty()
                val nameAttr = Regex("tvg-name=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1).orEmpty()
                val groupAttr = Regex("group-title=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1).orEmpty().trim()
                val commaIdx = line.lastIndexOf(',')
                val title = if (commaIdx != -1) line.substring(commaIdx + 1).trim() else nameAttr.ifBlank { "Live Channel" }

                pendingTitle = title.ifBlank { "Live Channel" }
                pendingLogo = logo
                pendingRawGroup = groupAttr
                pendingGroup = detectCategory(pendingTitle, groupAttr, logo)
            } else if (!line.startsWith("#") && pendingTitle != null) {
                if (line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true)) {
                    channels.add(
                        IptvChannel(
                            id = "iptv:${UUID.randomUUID().toString().take(8)}",
                            name = pendingTitle,
                            logo = pendingLogo.takeIf { it.isNotBlank() },
                            group = pendingGroup,
                            category = pendingGroup,
                            rawGroup = pendingRawGroup,
                            url = line,
                            playlistName = playlistName,
                            isLive = true,
                        )
                    )
                }
                pendingTitle = null
            }
        }
        return channels
    }

    suspend fun fetchM3u(url: String, playlistName: String): List<IptvChannel> {
        val text = HttpClients.getString(
            url = url,
            headers = mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) VLC/3.0.18"),
        ) ?: throw IllegalStateException("Failed to download M3U playlist from $url")
        return parseM3u(text, playlistName)
    }

    suspend fun fetchXtream(
        serverUrl: String,
        username: String,
        password: String,
        playlistName: String,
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

        val arr = JsonParser.parseString(body).asJsonArray
        return arr.mapNotNull { el ->
            val obj = el.asJsonObject
            val streamId = obj.get("stream_id")?.takeIf { !it.isJsonNull }?.asString ?: return@mapNotNull null
            val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: "Live Channel"
            val rawGroup = obj.get("category_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val logo = obj.get("stream_icon")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val cat = detectCategory(name, rawGroup, logo)
            IptvChannel(
                id = "iptv:$streamId",
                name = name,
                logo = logo.takeIf { it.isNotBlank() },
                group = cat,
                category = cat,
                rawGroup = rawGroup,
                url = "$cleanServer/live/${enc(username)}/${enc(password)}/$streamId.m3u8",
                playlistName = playlistName,
                isLive = true,
            )
        }
    }

    suspend fun addAndLoadPlaylist(req: AddIptvPlaylistRequest): List<IptvPlaylist> {
        val playlist = IptvPlaylist(
            id = "iptv-pl-${System.currentTimeMillis()}",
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
        )
        // Validate by loading channels immediately
        loadPlaylistChannels(playlist)
        val updated = LocalSourcesStore.getIptvPlaylists().toMutableList().apply { add(playlist) }
        LocalSourcesStore.saveIptvPlaylists(updated)
        refreshAllChannels()
        return updated
    }

    suspend fun loadPlaylistChannels(pl: IptvPlaylist): List<IptvChannel> {
        return when (pl.type) {
            "xtream" -> fetchXtream(
                serverUrl = pl.serverUrl.orEmpty(),
                username = pl.username.orEmpty(),
                password = pl.password.orEmpty(),
                playlistName = pl.name,
            )
            "raw" -> parseM3u(pl.rawContent.orEmpty(), pl.name)
            else -> fetchM3u(pl.url.orEmpty(), pl.name)
        }
    }

    suspend fun refreshAllChannels(): List<IptvChannel> = coroutineScope {
        val enabled = LocalSourcesStore.getIptvPlaylists().filter { it.enabled }
        if (enabled.isEmpty()) {
            LocalSourcesStore.saveCachedIptvChannels(emptyList())
            return@coroutineScope emptyList()
        }
        val collected = enabled.map { pl ->
            async { runCatching { loadPlaylistChannels(pl) }.getOrDefault(emptyList()) }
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

    fun normalizeRepoUrl(rawUrl: String): String {
        var url = rawUrl.trim()
            .replace(Regex("^(?:cloudstreamrepo|csrepo|cloudstream|cs3)://", RegexOption.IGNORE_CASE), "https://")
            .replace(Regex("/manifest\\.json$", RegexOption.IGNORE_CASE), "")
            .trimEnd('/')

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

    suspend fun fetchRepo(repoUrl: String, existingId: String? = null, existingBuiltin: Boolean = false): CloudStreamRepo {
        val clean = normalizeRepoUrl(repoUrl)
        val candidates = buildList {
            add(clean)
            if (clean.contains("/builds/")) {
                add(clean.replace("/builds/", "/master/"))
                add(clean.replace("/builds/", "/main/"))
            } else if (clean.contains("/master/")) {
                add(clean.replace("/master/", "/builds/"))
                add(clean.replace("/master/", "/main/"))
            }
        }.distinct()

        var body: String? = null
        var resolvedUrl = clean
        for (cand in candidates) {
            body = HttpClients.getString(cand, headers = mapOf("User-Agent" to "CloudStream/3.0.0"))
            if (!body.isNullOrBlank()) {
                resolvedUrl = cand
                break
            }
        }
        if (body.isNullOrBlank()) {
            throw IllegalStateException("Could not fetch CloudStream repository from $clean")
        }

        val rootEl = JsonParser.parseString(body)
        var repoName = "CloudStream Repository"
        var repoDesc = ""
        val parsedPlugins = mutableListOf<CloudStreamPlugin>()

        if (rootEl.isJsonArray) {
            parsedPlugins.addAll(parsePluginArray(rootEl.asJsonArray))
        } else if (rootEl.isJsonObject) {
            val obj = rootEl.asJsonObject
            repoName = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: repoName
            repoDesc = obj.get("description")?.takeIf { !it.isJsonNull }?.asString ?: ""

            val directPlugins = obj.getAsJsonArray("plugins")
            val pluginLists = obj.getAsJsonArray("pluginLists")

            if (directPlugins != null && directPlugins.size() > 0) {
                parsedPlugins.addAll(parsePluginArray(directPlugins))
            } else if (pluginLists != null && pluginLists.size() > 0) {
                for (pUrlEl in pluginLists) {
                    val rawPUrl = pUrlEl.takeIf { it.isJsonPrimitive }?.asString ?: continue
                    val fullPUrl = resolveUrl(resolvedUrl, rawPUrl)
                    val pBody = HttpClients.getString(fullPUrl, headers = mapOf("User-Agent" to "CloudStream/3.0.0")) ?: continue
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

    suspend fun hydrateReposIfNeeded(repos: List<CloudStreamRepo>): List<CloudStreamRepo> = coroutineScope {
        var changed = false
        val updated = repos.map { repo ->
            async {
                if (repo.plugins.isEmpty()) {
                    runCatching {
                        val fetched = fetchRepo(repo.url, existingId = repo.id, existingBuiltin = repo.builtin)
                        changed = true
                        repo.copy(
                            name = repo.name.ifBlank { fetched.name },
                            description = repo.description?.takeIf { it.isNotBlank() } ?: fetched.description,
                            plugins = fetched.plugins,
                        )
                    }.getOrDefault(repo)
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
            CloudStreamPlugin(
                internalName = internal,
                name = name,
                url = pUrl,
                iconUrl = icon,
                language = lang,
                tvTypes = tvTypes,
                enabled = true,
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
