package com.sakib.mymoviehouse.data.remote

import android.util.Base64
import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.model.AzNudeCelebRef
import com.sakib.mymoviehouse.data.model.AzNudeImageItem
import com.sakib.mymoviehouse.data.model.AzNudeMovieGroup
import com.sakib.mymoviehouse.data.model.AzNudePageDetail
import com.sakib.mymoviehouse.data.model.AzNudeVideoClip
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Native on-device port of CloudStream catalog scrapers & adult/special site extractors
 * from backend/addon-manager.js:
 * - Film1K (country, year, classic era, category, search, pagination + iframe/film1k.xyz resolver)
 * - AzNude (recent, movies, trending, celebs A-Z letter filter, search, pagination + HLS/MP4 resolver)
 * - XNXX (txnhh.com + setVideoHLS/High/Low)
 * - Xvideos (xvideos.com + setVideoHLS/High/Low)
 * - JavGuru (jav.guru + iframe base64 decode)
 * - Eporner (eporner.com/api/v2 + direct dload links)
 * - Regional/niched CloudStream catalog queries via Cinemeta & Addons
 */
object DirectSiteScrapers {

    private val customMetaCache = ConcurrentHashMap<String, Meta>()
    private val azNudeDetailCache = ConcurrentHashMap<String, AzNudePageDetail>()
    private const val NS_DIRECT_META = "direct_custom_meta"
    private const val NS_AZNUDE_DETAIL = "direct_aznude_detail"
    private const val TTL_DIRECT_24H = 24L * 60L * 60L * 1000L

    private const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun isCustomScrapedId(id: String): Boolean = id.startsWith("cs:")

    suspend fun fetchCloudStreamPluginCatalog(
        plugin: CloudStreamPlugin,
        repoName: String,
        type: String,
        page: Int = 1,
        extra: Map<String, String> = emptyMap(),
    ): List<Meta> {
        val pName = plugin.name.lowercase()
        val pRepo = repoName.lowercase()
        val pTypes = plugin.tvTypes
        val searchQuery = extra["search"].orEmpty().trim()
        val reqPage = extra["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: page.coerceAtLeast(1)

        val isAdult = pName.contains("porn") || pName.contains("hentai") || pName.contains("cam4") ||
            pName.contains("xxx") || pName.contains("cxxx") || pName.contains("adult") ||
            pName.contains("jav") || pName.contains("perverzija") || pName.contains("actionview") ||
            pName.contains("desisins") || pName.contains("film1k") || pName.contains("aznude") ||
            pTypes.any { it.equals("NSFW", true) } || Regex("cxxx|nsfw", RegexOption.IGNORE_CASE).containsMatchIn(pRepo)

        if (isAdult) {
            if (pName.contains("film1k")) {
                return scrapeFilm1kCatalog(
                    page = reqPage,
                    searchQuery = searchQuery,
                    country = extra["country"].orEmpty(),
                    year = extra["year"].orEmpty(),
                    classic = extra["classic"].orEmpty(),
                    category = extra["category"].orEmpty(),
                )
            }
            if (pName.contains("aznude")) {
                return scrapeAzNudeCatalog(
                    page = reqPage,
                    searchQuery = searchQuery,
                    section = extra["type"] ?: extra["section"] ?: "recent",
                    letter = extra["letter"].orEmpty(),
                )
            }
            if (pName.contains("xvideos")) {
                val res = scrapeXvideosCatalog(reqPage, searchQuery)
                if (res.isNotEmpty()) return res
            }
            if (pName.contains("xnxx")) {
                val res = scrapeXnxxCatalog(reqPage, searchQuery)
                if (res.isNotEmpty()) return res
            }
            if (pName.contains("javguru") || pName.contains("javmost") || pName.contains("superjav") || pName.contains("jav")) {
                val res = scrapeJavCatalog(
                    page = if (pName.contains("javmost")) reqPage + 1 else reqPage,
                    searchQuery = searchQuery.ifBlank { if (pName.contains("javmost")) "uncensored" else "" },
                )
                if (res.isNotEmpty()) return res
            }

            val nicheQuery = searchQuery.ifBlank {
                when {
                    pName.contains("desi") || pName.contains("indian") -> "indian"
                    pName.contains("hentai") || pName.contains("anime") -> "hentai"
                    pName.contains("allporn") -> "hd"
                    pName.contains("porn4fans") -> "verified"
                    pName.contains("cam4") -> "cam"
                    pName.contains("asian") -> "asian"
                    else -> {
                        val keys = listOf("popular", "hd", "trending", "top", "new", "viral", "cinema")
                        keys[abs((pName + plugin.pluginKey).hashCode()) % keys.size]
                    }
                }
            }
            return scrapeEpornerCatalog(nicheQuery, reqPage)
        }

        if (searchQuery.isNotBlank()) {
            val addonHits = runCatching {
                StremioAddonManager.searchEnabledAddons(searchQuery)
                    .filter { it.type.equals(type, ignoreCase = true) || type.isBlank() }
            }.getOrDefault(emptyList())
            if (addonHits.isNotEmpty()) return addonHits.map { it.withNormalizedFallbackFields() }
            return runCatching {
                StremioAddonManager.searchCinemeta(searchQuery)
                    .filter { it.type.equals(type, ignoreCase = true) || type.isBlank() }
                    .map { it.withNormalizedFallbackFields() }
            }.getOrDefault(emptyList())
        }

        val isTv = type == "series" || type == "tv"
        val pluginHash = abs((pName + plugin.pluginKey).hashCode())
        val cType = if (isTv) "series" else "movie"
        val catalogKinds = listOf("top", "imdbRating", "year")
        val catalogKind = catalogKinds[pluginHash % catalogKinds.size]
        val skip = ((reqPage - 1) * 20) + ((pluginHash % 5) * 20)
        val rawBody = HttpClients.getString(
            "https://v3-cinemeta.strem.io/catalog/$cType/$catalogKind/skip=$skip.json"
        ) ?: if (catalogKind != "top") {
            HttpClients.getString("https://v3-cinemeta.strem.io/catalog/$cType/top/skip=$skip.json")
        } else null
        val cinemetaItems = rawBody?.let {
            StremioAddonClient().parseCatalogMetasFromJson(
                body = it,
                baseUrl = "https://v3-cinemeta.strem.io",
                fallbackType = cType,
                addonId = "cloudstream-${plugin.pluginKey}",
                addonName = "[CloudStream] ${plugin.name}",
            )
        }.orEmpty()
        return cinemetaItems.take(20).map { m ->
            m.copy(
                type = m.type.ifBlank { cType },
                addonId = "cloudstream-${plugin.pluginKey}",
                addonName = "[CloudStream] ${plugin.name}",
            ).withNormalizedFallbackFields()
        }
    }

    suspend fun scrapeFilm1kCatalog(
        page: Int = 1,
        searchQuery: String = "",
        country: String = "",
        year: String = "",
        classic: String = "",
        category: String = "",
    ): List<Meta> {
        val p = page.coerceAtLeast(1)
        val q = searchQuery.trim()
        val cCountry = country.trim().lowercase()
        val cYear = year.trim().lowercase()
        val cClassic = classic.trim().lowercase()
        val cCategory = category.trim().lowercase()

        val targetUrl = when {
            q.isNotBlank() ->
                if (p > 1) "https://www.film1k.com/page/$p/?s=${enc(q)}" else "https://www.film1k.com/?s=${enc(q)}"
            cCountry.isNotBlank() && cCountry != "all" ->
                if (p > 1) "https://www.film1k.com/tag/${enc(cCountry)}/page/$p/" else "https://www.film1k.com/tag/${enc(cCountry)}/"
            cYear.isNotBlank() && cYear != "all" ->
                if (p > 1) "https://www.film1k.com/tag/${enc(cYear)}/page/$p/" else "https://www.film1k.com/tag/${enc(cYear)}/"
            cClassic.isNotBlank() && cClassic != "all" ->
                if (p > 1) "https://www.film1k.com/tag/${enc(cClassic)}/page/$p/" else "https://www.film1k.com/tag/${enc(cClassic)}/"
            cCategory.isNotBlank() && cCategory != "all" ->
                if (p > 1) "https://www.film1k.com/category/${enc(cCategory)}/page/$p/" else "https://www.film1k.com/category/${enc(cCategory)}/"
            p > 1 -> "https://www.film1k.com/page/$p/"
            else -> "https://www.film1k.com/"
        }

        val html = HttpClients.getString(
            url = targetUrl,
            headers = mapOf("User-Agent" to CHROME_UA),
        )
        val respSize = html?.length ?: 0
        val httpStatus = if (html != null) 200 else 500
        val doc = html?.let { Jsoup.parse(it, targetUrl) }
        val articles = doc?.select("article") ?: emptyList()
        val items = mutableListOf<Meta>()
        val parsedCount = articles.size
        val failedSelector = if (parsedCount == 0) "article" else ""
        AppLogger.providers("Film1K catalog host=${AppLogger.maskUrl(targetUrl)} status=$httpStatus size=$respSize items=$parsedCount failedSelector='$failedSelector'")

        for (art in articles) {
            val a = art.selectFirst("a[href]") ?: continue
            val link = a.absUrl("href").takeIf { it.startsWith("http") } ?: a.attr("href")
            val title = art.selectFirst("a[rel=bookmark]")?.text()?.trim()
                ?: a.attr("title").trim().takeIf { it.isNotBlank() }
                ?: art.selectFirst("h2,h3")?.text()?.trim()
                ?: continue
            val img = art.selectFirst("img")
            val poster = img?.attr("data-src")?.takeIf { it.isNotBlank() }
                ?: img?.attr("src")?.takeIf { it.isNotBlank() }
                ?: ""
            val cleanTitle = title.replace(Regex("\\s+"), " ").trim()
            val id = "cs:film1k:${enc(link)}"
            val meta = Meta(
                id = id,
                name = cleanTitle,
                title = cleanTitle,
                type = "movie",
                poster = poster,
                background = poster,
                description = cleanTitle,
                href = link,
                addonId = "cloudstream-Film1K",
                addonName = "Film1K",
                genres = listOf("Adult", "Film1K", "Erotica"),
            )
            customMetaCache[id] = meta
            items.add(meta)
        }
        return items
    }

    suspend fun scrapeAzNudeCatalog(
        page: Int = 1,
        searchQuery: String = "",
        section: String = "recent",
        letter: String = "",
    ): List<Meta> = coroutineScope {
        val p = page.coerceAtLeast(1)
        val q = searchQuery.trim()
        val sec = section.trim().lowercase()
        val cLetter = letter.trim().lowercase()

        val targetUrl = when {
            q.isNotBlank() -> "https://www.aznude.com/search.html?q=${enc(q)}"
            sec == "movies" -> "https://www.aznude.com/browse/movies/updated/$p.html"
            sec == "trending" -> "https://www.aznude.com/browse/movies/trending/$p.html"
            sec == "celebs" || sec == "actresses" || cLetter.isNotBlank() ->
                "https://www.aznude.com/browse/celebs/${cLetter.ifBlank { "updated" }}/$p.html"
            // "recent" (and the default home feed) = daily-added videos, paginated
            else -> "https://www.aznude.com/browse/videos/recent/$p.html"
        }

        val html = HttpClients.getString(
            url = targetUrl,
            headers = mapOf("User-Agent" to CHROME_UA),
        )
        val respSize = html?.length ?: 0
        val httpStatus = if (html != null) 200 else 500
        val doc = html?.let { Jsoup.parse(it, targetUrl) }
        val items = if (doc != null) parseAzNudeListDocument(doc) else mutableListOf()
        val parsedCount = items.size
        val failedSelector = if (parsedCount == 0) "a.link, .thumb, article" else ""
        AppLogger.addon("PROVIDERS: AzNude url=$targetUrl status=$httpStatus size=$respSize items=$parsedCount failedSelector='$failedSelector'")

        // AZNude's /search.html renders results via client-side Google CSE; provide direct slug + letter browse fallback
        if (q.isNotBlank() && items.isEmpty()) {
            val slug = q.lowercase().replace(Regex("[^a-z0-9]"), "")
            val firstChar = slug.firstOrNull()?.takeIf { it in 'a'..'z' }
            if (firstChar != null && slug.length >= 2) {
                val directCelebUrl = "https://www.aznude.com/view/celeb/$firstChar/$slug.html"
                val directMovieUrl = "https://www.aznude.com/view/movie/$firstChar/$slug.html"
                val browseCelebsUrl = "https://www.aznude.com/browse/celebs/$firstChar/1.html"
                val browseMoviesUrl = "https://www.aznude.com/browse/movies/$firstChar/1.html"

                val celebDirectDef = async {
                    runCatching { scrapeAzNudeDetail(directCelebUrl) }.getOrNull()?.let { det ->
                        val id = "cs:aznude:${enc(det.pageUrl)}"
                        Meta(
                            id = id,
                            name = det.title,
                            title = det.title,
                            type = "movie",
                            poster = det.posterUrl.orEmpty(),
                            background = det.posterUrl.orEmpty(),
                            character = "Actress • AZNude",
                            description = "${det.groups.size} Movies • ${det.allVideos.size} Videos • ${det.allImages.size} Images",
                            href = det.pageUrl,
                            addonId = "cloudstream-AzNude",
                            addonName = "AzNude",
                            genres = listOf("Adult", "AzNude", "Actress"),
                        ).also { customMetaCache[id] = it }
                    }
                }
                val movieDirectDef = async {
                    runCatching { scrapeAzNudeDetail(directMovieUrl) }.getOrNull()?.let { det ->
                        val id = "cs:aznude:${enc(det.pageUrl)}"
                        Meta(
                            id = id,
                            name = det.title,
                            title = det.title,
                            type = "movie",
                            poster = det.posterUrl.orEmpty(),
                            background = det.posterUrl.orEmpty(),
                            character = "Movie • AZNude",
                            description = "${det.allVideos.size} Videos • ${det.allImages.size} Images",
                            href = det.pageUrl,
                            addonId = "cloudstream-AzNude",
                            addonName = "AzNude",
                            genres = listOf("Adult", "AzNude", "Movie"),
                        ).also { customMetaCache[id] = it }
                    }
                }
                val celebBrowseDef = async {
                    val h = HttpClients.getString(browseCelebsUrl, headers = mapOf("User-Agent" to CHROME_UA))
                    if (!h.isNullOrBlank()) parseAzNudeListDocument(Jsoup.parse(h, browseCelebsUrl)) else emptyList()
                }
                val movieBrowseDef = async {
                    val h = HttpClients.getString(browseMoviesUrl, headers = mapOf("User-Agent" to CHROME_UA))
                    if (!h.isNullOrBlank()) parseAzNudeListDocument(Jsoup.parse(h, browseMoviesUrl)) else emptyList()
                }

                celebDirectDef.await()?.let { items.add(it) }
                movieDirectDef.await()?.let { items.add(it) }
                val words = q.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
                val candidates = (celebBrowseDef.await() + movieBrowseDef.await()).filter { m ->
                    val hay = m.displayTitle.lowercase()
                    words.all { hay.contains(it) } || hay.contains(q.lowercase())
                }
                for (c in candidates) {
                    if (items.none { it.id == c.id }) items.add(c)
                }
            }
        }
        items
    }

    private fun parseAzNudeListDocument(doc: Document): MutableList<Meta> {
        val items = mutableListOf<Meta>()
        val verticalItems = doc.select(".vertical-list__item")
        if (verticalItems.isNotEmpty()) {
            for (el in verticalItems) {
                val a = el.selectFirst("a[href]") ?: continue
                val link = a.absUrl("href").takeIf { it.startsWith("http") } ?: continue
                val img = el.selectFirst("img")
                val poster = img?.absUrl("src")?.takeIf { it.startsWith("http") }
                    ?: img?.attr("src").orEmpty()
                val title = el.selectFirst(".vertical-list__title")?.text()?.trim()
                    ?: img?.attr("alt")?.trim()
                    ?: "AZNude"
                val isCeleb = link.contains("/view/celeb/", true)
                val isMovie = link.contains("/view/movie/", true)
                val kindTag = when {
                    isCeleb -> "Actress • AZNude"
                    isMovie -> "Movie • AZNude"
                    else -> "Clip • AZNude"
                }
                val id = "cs:aznude:${enc(link)}"
                val meta = Meta(
                    id = id,
                    name = title,
                    title = title,
                    type = "movie",
                    poster = poster,
                    background = poster,
                    character = kindTag,
                    description = "$title ($kindTag)",
                    href = link,
                    addonId = "cloudstream-AzNude",
                    addonName = "AzNude",
                    genres = listOfNotNull("Adult", "AzNude", if (isCeleb) "Actress" else "Movie"),
                )
                customMetaCache[id] = meta
                items.add(meta)
            }
        }

        if (items.isEmpty()) {
            for (el in doc.select(".media-list-item")) {
                val a = el.selectFirst("a[href]") ?: continue
                val link = a.absUrl("href").takeIf { it.startsWith("http") } ?: continue
                val img = el.selectFirst("img")
                val poster = img?.absUrl("src")?.takeIf { it.startsWith("http") }
                    ?: el.selectFirst("[data-thumb]")?.attr("data-thumb").orEmpty()
                val rawTitle = img?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
                    ?: a.attr("lightbox")?.replace(Regex("<[^>]+>"), " ")?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotBlank() }
                    ?: a.attr("title").trim().takeIf { it.isNotBlank() }
                    ?: continue
                val isCeleb = link.contains("/view/celeb/", true)
                val id = "cs:aznude:${enc(link)}"
                val meta = Meta(
                    id = id,
                    name = rawTitle,
                    title = rawTitle,
                    type = "movie",
                    poster = poster,
                    background = poster,
                    character = if (isCeleb) "Actress • AZNude" else "AZNude Clip",
                    description = rawTitle,
                    href = link,
                    addonId = "cloudstream-AzNude",
                    addonName = "AzNude",
                    genres = listOf("Adult", "AzNude", if (isCeleb) "Actress" else "Clip"),
                )
                customMetaCache[id] = meta
                items.add(meta)
            }
        }
        return items
    }

    /**
     * Full website-parity AZNude parser:
     * - Celeb/Actress pages (`/view/celeb/...`): Movie-wise categories where each Movie has separated videos & images + clickable Movie URLs
     * - Movie pages (`/view/movie/...`): Clickable Actresses starring in the movie + separated all videos & all images + per-actress breakdown
     * - Clip pages (`/azncdn/...`): Direct video + related info
     */
    suspend fun scrapeAzNudeDetail(idOrUrl: String): AzNudePageDetail? {
        val pageUrl = if (idOrUrl.startsWith("cs:aznude:")) {
            resolveUrlFromCustomId(idOrUrl)
        } else if (idOrUrl.startsWith("http", true)) {
            idOrUrl
        } else if (idOrUrl.startsWith("/")) {
            "https://www.aznude.com$idOrUrl"
        } else null
        if (pageUrl.isNullOrBlank()) return null

        azNudeDetailCache[pageUrl]?.let { return it }
        PersistentApiCache.get(NS_AZNUDE_DETAIL, pageUrl, AzNudePageDetail::class.java)?.let { cached ->
            azNudeDetailCache[pageUrl] = cached.value
            return cached.value
        }

        val html = HttpClients.getString(
            url = pageUrl,
            headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "https://www.aznude.com/"),
        ) ?: return null

        val doc = Jsoup.parse(html, pageUrl)
        val kind = when {
            pageUrl.contains("/view/celeb/", true) -> "celeb"
            pageUrl.contains("/view/movie/", true) -> "movie"
            else -> "video"
        }

        val pageTitle = doc.selectFirst("h1.single-page-banner__title")?.text()?.trim()
            ?: doc.select("h1")
                .map { it.text().trim() }
                .firstOrNull { it.isNotBlank() && !it.startsWith("Country:", true) }
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?: "AZNude"

        if (pageTitle.contains("404", true) || pageTitle.contains("Page Not Found", true)) {
            return null
        }

        val posterUrl = when (kind) {
            "celeb" -> doc.selectFirst("img[src*='/biopic/']")?.absUrl("src")?.takeIf { it.isNotBlank() }
            "movie" -> doc.selectFirst("img[src*='/boxpic/']")?.absUrl("src")?.takeIf { it.isNotBlank() }
            else -> null
        } ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.startsWith("http") }
            ?: doc.selectFirst(".media-list img")?.absUrl("src")?.takeIf { it.isNotBlank() }

        val groups = mutableListOf<AzNudeMovieGroup>()
        val allVideos = mutableListOf<AzNudeVideoClip>()
        val allImages = mutableListOf<AzNudeImageItem>()
        val actresses = mutableListOf<AzNudeCelebRef>()
        var parentMovieUrl: String? = null
        var parentMovieTitle: String? = null

        val wrappers = doc.select("div.single-page-title-wrapper")
        if (wrappers.isNotEmpty()) {
            for (wrapper in wrappers) {
                val titleAnchor = wrapper.selectFirst("a.single-page-title") ?: continue
                val targetUrl = titleAnchor.absUrl("href").takeIf { it.startsWith("http") }
                val h2 = titleAnchor.selectFirst("h2.single-page-title-text") ?: titleAnchor
                val mainSpan = h2.selectFirst("span")?.text()?.trim()?.trimEnd(':')?.trim()
                val fullSectionTitle = h2.text().replace(Regex("\\s+"), " ").trim()
                val badgeText = titleAnchor.selectFirst(".single-page-title-movie-badge")?.text()?.trim()
                val yearMatch = Regex("\\((\\d{4})\\)").find(fullSectionTitle)?.groupValues?.get(1)
                val cleanHeading = if (!mainSpan.isNullOrBlank()) {
                    mainSpan
                } else {
                    fullSectionTitle.replace(Regex("\\(\\d{4}\\)"), "").trim()
                }

                // Locate adjacent .media-list sibling right after this wrapper
                var mediaListEl: Element? = wrapper.nextElementSibling()
                while (mediaListEl != null && !mediaListEl.hasClass("media-list") && !mediaListEl.hasClass("single-page-title-wrapper")) {
                    mediaListEl = mediaListEl.nextElementSibling()
                }
                if (mediaListEl == null || !mediaListEl.hasClass("media-list")) {
                    mediaListEl = wrapper.parent()?.selectFirst(".media-list")
                }

                val secVideos = mutableListOf<AzNudeVideoClip>()
                val secImages = mutableListOf<AzNudeImageItem>()

                if (mediaListEl != null) {
                    parseAzNudeMediaList(
                        mediaListEl = mediaListEl,
                        kind = kind,
                        pageTitle = pageTitle,
                        pageUrl = pageUrl,
                        sectionTitle = cleanHeading.ifBlank { fullSectionTitle },
                        sectionUrl = targetUrl,
                        outVideos = secVideos,
                        outImages = secImages,
                    )
                }

                if (secVideos.isNotEmpty() || secImages.isNotEmpty()) {
                    val subLbl = when {
                        kind == "celeb" -> listOfNotNull(yearMatch, badgeText).joinToString(" • ").ifBlank { "Movie" }
                        kind == "movie" -> fullSectionTitle.substringAfter(":", "").trim().takeIf { it.isNotBlank() }?.let { "as $it" }
                        else -> badgeText
                    }
                    groups.add(
                        AzNudeMovieGroup(
                            title = cleanHeading.ifBlank { fullSectionTitle },
                            year = yearMatch,
                            targetUrl = targetUrl,
                            subLabel = subLbl,
                            videos = secVideos,
                            images = secImages,
                        )
                    )
                    allVideos.addAll(secVideos)
                    allImages.addAll(secImages)

                    if (kind == "movie" && targetUrl?.contains("/view/celeb/", true) == true) {
                        val roleText = fullSectionTitle.substringAfter(":", "").trim().takeIf { it.isNotBlank() }
                        val firstThumb = secImages.firstOrNull()?.thumbUrl ?: secVideos.firstOrNull()?.thumbUrl
                        if (actresses.none { it.url == targetUrl }) {
                            actresses.add(
                                AzNudeCelebRef(
                                    name = cleanHeading.ifBlank { fullSectionTitle },
                                    role = roleText,
                                    url = targetUrl,
                                    photoUrl = firstThumb,
                                )
                            )
                        }
                    }
                }
            }
        }

        // Fallback if page has direct .media-list without single-page-title-wrapper
        if (groups.isEmpty()) {
            doc.select(".media-list").forEach { ml ->
                val secVids = mutableListOf<AzNudeVideoClip>()
                val secImgs = mutableListOf<AzNudeImageItem>()
                parseAzNudeMediaList(
                    mediaListEl = ml,
                    kind = kind,
                    pageTitle = pageTitle,
                    pageUrl = pageUrl,
                    sectionTitle = pageTitle,
                    sectionUrl = pageUrl,
                    outVideos = secVids,
                    outImages = secImgs,
                )
                allVideos.addAll(secVids)
                allImages.addAll(secImgs)
            }
        }

        if (kind == "video") {
            doc.selectFirst("a[href*='/view/movie/']")?.let { a ->
                parentMovieUrl = a.absUrl("href").takeIf { it.startsWith("http") }
                parentMovieTitle = a.text().trim().takeIf { it.isNotBlank() }
            }
            doc.select("a[href*='/view/celeb/']").forEach { a ->
                val u = a.absUrl("href").takeIf { it.startsWith("http") } ?: return@forEach
                val nm = a.text().trim().takeIf { it.isNotBlank() } ?: return@forEach
                if (actresses.none { it.url == u }) {
                    actresses.add(AzNudeCelebRef(name = nm, url = u))
                }
            }
        }

        val subtitle = when (kind) {
            "celeb" -> "${groups.size} Movies • ${allVideos.size} Videos • ${allImages.size} Images"
            "movie" -> listOfNotNull(
                actresses.takeIf { it.isNotEmpty() }?.let { "${it.size} Actresses" },
                "${allVideos.size} Videos",
                "${allImages.size} Images",
            ).joinToString(" • ")
            else -> listOfNotNull(parentMovieTitle, "${allVideos.size} Related Clips").joinToString(" • ")
        }

        val detail = AzNudePageDetail(
            kind = kind,
            pageUrl = pageUrl,
            title = pageTitle,
            subtitle = subtitle,
            posterUrl = posterUrl,
            actresses = actresses,
            parentMovieUrl = parentMovieUrl,
            parentMovieTitle = parentMovieTitle,
            groups = groups,
            allVideos = allVideos.distinctBy { it.pageUrl.ifBlank { it.id } },
            allImages = allImages.distinctBy { it.fullUrl },
        )
        azNudeDetailCache[pageUrl] = detail
        PersistentApiCache.put(NS_AZNUDE_DETAIL, pageUrl, detail, TTL_DIRECT_24H)

        // Keep customMetaCache warm for title / poster
        val cacheId = "cs:aznude:${enc(pageUrl)}"
        val warmedMeta = Meta(
            id = cacheId,
            name = pageTitle,
            title = pageTitle,
            type = "movie",
            poster = posterUrl,
            background = posterUrl,
            character = if (kind == "celeb") "Actress • AZNude" else "Movie • AZNude",
            description = subtitle,
            href = pageUrl,
            addonId = "cloudstream-AzNude",
            addonName = "AzNude",
            genres = listOf("Adult", "AzNude", if (kind == "celeb") "Actress" else "Movie"),
        )
        customMetaCache[cacheId] = warmedMeta
        PersistentApiCache.put(NS_DIRECT_META, cacheId, warmedMeta, TTL_DIRECT_24H)
        return detail
    }

    private fun parseAzNudeMediaList(
        mediaListEl: Element,
        kind: String,
        pageTitle: String,
        pageUrl: String,
        sectionTitle: String,
        sectionUrl: String?,
        outVideos: MutableList<AzNudeVideoClip>,
        outImages: MutableList<AzNudeImageItem>,
    ) {
        val mTitle = if (kind == "celeb") sectionTitle else pageTitle
        val mUrl = if (kind == "celeb") sectionUrl else pageUrl
        val cName = if (kind == "movie") sectionTitle else pageTitle
        val cUrl = if (kind == "movie") sectionUrl else pageUrl

        mediaListEl.select("div.video-list-item").forEachIndexed { idx, vEl ->
            val a = vEl.selectFirst("a[data-type='video']") ?: vEl.selectFirst("a[href]") ?: return@forEachIndexed
            val clipHref = a.absUrl("href").takeIf { it.startsWith("http") } ?: return@forEachIndexed
            val img = a.selectFirst("img")
            val thumb = a.attr("data-thumb").takeIf { it.startsWith("http") }
                ?: img?.absUrl("src")?.takeIf { it.startsWith("http") }
                ?: ""
            val duration = vEl.selectFirst(".video-timestamp")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val country = vEl.selectFirst(".video-country")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val isNew = vEl.selectFirst(".video-new-label") != null
            val lightboxTitle = a.attr("lightbox").replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
            val clipTitle = when {
                kind == "movie" -> "$cName — Clip ${idx + 1}"
                kind == "celeb" -> "$mTitle — Clip ${idx + 1}"
                else -> lightboxTitle.ifBlank { "Clip ${idx + 1}" }
            }
            val vidId = vEl.attr("data-video-id").ifBlank { clipHref.substringAfterLast('/').substringBefore('.') }
            outVideos.add(
                AzNudeVideoClip(
                    id = vidId,
                    title = clipTitle,
                    pageUrl = clipHref,
                    thumbUrl = thumb,
                    duration = duration,
                    movieTitle = mTitle,
                    movieUrl = mUrl,
                    celebName = cName,
                    celebUrl = cUrl,
                    country = country,
                    isNew = isNew,
                )
            )
        }

        mediaListEl.select("a.picture.show-pic, a[data-type='pic']").forEach { pEl ->
            val fullUrl = pEl.absUrl("href").takeIf { it.startsWith("http") } ?: return@forEach
            val img = pEl.selectFirst("img")
            val thumb = img?.absUrl("src")?.takeIf { it.startsWith("http") } ?: fullUrl
            val caption = pEl.attr("lightbox").replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                .ifBlank { "$mTitle • $cName" }
            outImages.add(
                AzNudeImageItem(
                    fullUrl = fullUrl,
                    thumbUrl = thumb,
                    title = caption,
                    movieTitle = mTitle,
                    movieUrl = mUrl,
                    celebName = cName,
                    celebUrl = cUrl,
                )
            )
        }
    }

    suspend fun scrapeXnxxCatalog(page: Int = 1, searchQuery: String = ""): List<Meta> {
        val targetUrl = when {
            searchQuery.isNotBlank() ->
                "https://www.txnhh.com/search/${enc(searchQuery.trim())}/${if (page > 1) page - 1 else ""}"
            page > 1 -> "https://www.txnhh.com/todays-selection/${page - 1}"
            else -> "https://www.txnhh.com/todays-selection"
        }
        val html = HttpClients.getString(targetUrl, headers = mapOf("User-Agent" to CHROME_UA)) ?: return emptyList()
        val blocks = html.split("<div id=\"video_")
        val items = mutableListOf<Meta>()
        for (i in 1 until blocks.size) {
            val b = blocks[i]
            val href = Regex("<a href=\"(/video-[^\"]+)\"").find(b)?.groupValues?.get(1) ?: continue
            val poster = Regex("data-src=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: Regex("src=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: continue
            val title = Regex("<div class=\"thumb-under\">[\\s\\S]*?<a [^>]*title=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: Regex("<div class=\"thumb-under\">[\\s\\S]*?<a [^>]*>([^<]+)</a>").find(b)?.groupValues?.get(1)
                ?: continue
            val fullHref = "https://www.txnhh.com$href"
            val b64 = Base64.encodeToString(fullHref.toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val meta = Meta(
                id = "cs:xnxx:$b64",
                name = title.trim(),
                title = title.trim(),
                type = "movie",
                poster = poster,
                background = poster,
                description = title.trim(),
                year = "2026",
                releaseInfo = "HD",
                href = fullHref,
                genres = listOf("Adult", "XNXX"),
            )
            customMetaCache[meta.id] = meta
            items.add(meta)
        }
        return items
    }

    suspend fun scrapeXvideosCatalog(page: Int = 1, searchQuery: String = ""): List<Meta> {
        val targetUrl = when {
            searchQuery.isNotBlank() ->
                "https://www.xvideos.com/?k=${enc(searchQuery.trim())}&p=${if (page > 1) page - 1 else 0}"
            page > 1 -> "https://www.xvideos.com/new/${page - 1}"
            else -> "https://www.xvideos.com/"
        }
        val html = HttpClients.getString(targetUrl, headers = mapOf("User-Agent" to CHROME_UA)) ?: return emptyList()
        val blocks = html.split("<div id=\"video_")
        val items = mutableListOf<Meta>()
        for (i in 1 until blocks.size) {
            val b = blocks[i]
            val href = Regex("href=\"(/video[._0-9a-zA-Z]+/[^\"'\\s<>]+)\"").find(b)?.groupValues?.get(1)
                ?: Regex("href=\"(/prof-video-click/[^\"'\\s<>]+)\"").find(b)?.groupValues?.get(1)
                ?: continue
            val poster = Regex("data-src=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: Regex("src=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: continue
            val title = Regex("<div class=\"thumb-under\">[\\s\\S]*?<a [^>]*title=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: Regex("title=\"([^\"]+)\"").find(b)?.groupValues?.get(1)
                ?: continue
            val fullHref = if (href.startsWith("http")) href else "https://www.xvideos.com$href"
            val b64 = Base64.encodeToString(fullHref.toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val meta = Meta(
                id = "cs:xvideos:$b64",
                name = title.trim(),
                title = title.trim(),
                type = "movie",
                poster = poster,
                background = poster,
                description = title.trim(),
                year = "2026",
                releaseInfo = "HD",
                href = fullHref,
                genres = listOf("Adult", "Xvideos"),
            )
            customMetaCache[meta.id] = meta
            items.add(meta)
        }
        return items
    }

    suspend fun scrapeJavCatalog(page: Int = 1, searchQuery: String = ""): List<Meta> {
        val targetUrl = if (searchQuery.isNotBlank()) {
            "https://jav.guru/?s=${enc(searchQuery.trim())}"
        } else {
            "https://jav.guru/page/${page.coerceAtLeast(1)}/"
        }
        val html = HttpClients.getString(
            targetUrl,
            headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "https://jav.guru/"),
        ) ?: return emptyList()
        val blocks = html.split("<div class=\"inside-article\">")
        val items = mutableListOf<Meta>()
        for (i in 1 until blocks.size) {
            val b = blocks[i]
            val href = Regex("href=\"(https://jav\\.guru/\\d+/[^\"]+)\"").find(b)?.groupValues?.get(1) ?: continue
            val img = Regex("<img[^>]+src=\"([^\"]+)\"[^>]*alt=\"([^\"]+)\"").find(b) ?: continue
            val poster = img.groupValues[1]
            val title = img.groupValues[2].trim()
            val b64 = Base64.encodeToString(href.toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val meta = Meta(
                id = "cs:jav:$b64",
                name = title,
                title = title,
                type = "movie",
                poster = poster,
                background = poster,
                description = title,
                year = "2026",
                releaseInfo = "JAV HD",
                href = href,
                genres = listOf("JAV", "Adult"),
            )
            customMetaCache[meta.id] = meta
            items.add(meta)
        }
        return items
    }

    suspend fun scrapeEpornerCatalog(query: String = "popular", page: Int = 1): List<Meta> {
        val cleanQuery = query.replace(Regex("provider|addon|cs_|cloudstream-", RegexOption.IGNORE_CASE), "")
            .trim().ifBlank { "popular" }
        val url = "https://www.eporner.com/api/v2/video/search/?query=${enc(cleanQuery)}&page=${page.coerceAtLeast(1)}&per_page=24&thumbsize=big&format=json"
        val body = HttpClients.getString(url, headers = mapOf("Accept" to "application/json")) ?: return emptyList()
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return emptyList()
        val videos = root.getAsJsonArray("videos") ?: return emptyList()
        val items = mutableListOf<Meta>()
        for (el in videos) {
            if (!el.isJsonObject) continue
            val v = el.asJsonObject
            val title = v.get("title")?.takeIf { !it.isJsonNull }?.asString ?: continue
            val thumb = v.getAsJsonObject("default_thumb")?.get("src")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val embed = v.get("embed")?.takeIf { !it.isJsonNull }?.asString
                ?: v.get("url")?.takeIf { !it.isJsonNull }?.asString
                ?: ""
            if (embed.isBlank()) continue
            val b64 = Base64.encodeToString(embed.toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val views = v.get("views")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            val meta = Meta(
                id = "cs:eporner:$b64",
                name = title,
                title = title,
                type = "movie",
                poster = thumb,
                background = thumb,
                description = title,
                year = "2026",
                releaseInfo = if (views > 0) "${views / 1000}k views" else "HD",
                embed = embed,
                href = v.get("url")?.takeIf { !it.isJsonNull }?.asString,
                genres = listOf("Adult", "CloudStream"),
            )
            customMetaCache[meta.id] = meta
            items.add(meta)
        }
        return items
    }

    fun encodeAzNudeId(url: String): String = "cs:aznude:${enc(url)}"

    suspend fun getCustomMeta(id: String): Meta {
        customMetaCache[id]?.let { existing ->
            if (!id.startsWith("cs:aznude:") || !existing.poster.isNullOrBlank()) return existing
        }
        PersistentApiCache.get(NS_DIRECT_META, id, Meta::class.java)?.let { cached ->
            val existing = cached.value
            if (!id.startsWith("cs:aznude:") || !existing.poster.isNullOrBlank()) {
                customMetaCache[id] = existing
                return existing
            }
        }
        if (id.startsWith("cs:aznude:")) {
            runCatching { scrapeAzNudeDetail(id) }.getOrNull()?.let { det ->
                val resolvedId = encodeAzNudeId(det.pageUrl)
                val meta = Meta(
                    id = resolvedId,
                    name = det.title,
                    title = det.title,
                    type = "movie",
                    poster = det.posterUrl,
                    background = det.posterUrl,
                    character = if (det.kind == "celeb") "Actress • AZNude" else "Movie • AZNude",
                    description = det.subtitle ?: det.title,
                    href = det.pageUrl,
                    addonId = "cloudstream-AzNude",
                    addonName = "AzNude",
                    genres = listOf("Adult", "AzNude", if (det.kind == "celeb") "Actress" else "Movie"),
                )
                customMetaCache[id] = meta
                customMetaCache[resolvedId] = meta
                PersistentApiCache.put(NS_DIRECT_META, id, meta, TTL_DIRECT_24H)
                PersistentApiCache.put(NS_DIRECT_META, resolvedId, meta, TTL_DIRECT_24H)
                return meta
            }
        }
        val url = resolveUrlFromCustomId(id)
        val slugTitle = url?.trimEnd('/')?.substringAfterLast('/')
            ?.replace(Regex("[-_]"), " ")
            ?.replace(Regex("\\.html?$", RegexOption.IGNORE_CASE), "")
            ?.replaceFirstChar { it.uppercase() }
            ?.takeIf { it.isNotBlank() }
            ?: "Video"

        val fallback = Meta(
            id = id,
            name = slugTitle,
            title = slugTitle,
            type = "movie",
            description = slugTitle,
            year = "2026",
            releaseInfo = "HD",
            href = url,
            genres = listOf("Adult", "CloudStream"),
        )
        customMetaCache[id] = fallback
        return fallback
    }

    data class CustomStreamsResult(
        val streams: List<Stream>,
        val errorReason: String? = null,
    )

    suspend fun extractStreamsForUrl(url: String, title: String = ""): List<Stream> {
        val clean = url.trim()
        if (!clean.startsWith("http", ignoreCase = true)) return emptyList()
        val encoded = Base64.encodeToString(
            clean.toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        val syntheticId = when {
            clean.contains("txnhh.com", true) || clean.contains("xnxx.com", true) -> "cs:xnxx:$encoded"
            clean.contains("xvideos.com", true) -> "cs:xvideos:$encoded"
            clean.contains("film1k", true) -> "cs:film1k:$encoded"
            clean.contains("aznude", true) -> "cs:aznude:$encoded"
            clean.contains("jav.guru", true) -> "cs:jav:$encoded"
            clean.contains("eporner.com", true) -> "cs:eporner:$encoded"
            else -> return emptyList()
        }
        if (title.isNotBlank() && !customMetaCache.containsKey(syntheticId)) {
            customMetaCache[syntheticId] = Meta(
                id = syntheticId,
                name = title,
                title = title,
                type = "movie",
                href = clean,
            )
        }
        return getCustomStreamsDetailed(syntheticId).streams
    }

    suspend fun getCustomStreams(id: String): List<Stream> = getCustomStreamsDetailed(id).streams

    suspend fun getCustomStreamsDetailed(id: String): CustomStreamsResult {
        val cached = customMetaCache[id]
        val streams = mutableListOf<Stream>()
        var failureReason: String? = null

        when {
            id.startsWith("cs:xnxx:") || id.startsWith("cs:xvideos:") -> {
                val isXnxx = id.startsWith("cs:xnxx:")
                val tag = if (isXnxx) "XNXX" else "Xvideos"
                val pageUrl = resolveUrlFromCustomId(id)
                    ?: return CustomStreamsResult(emptyList(), "Invalid $tag link")
                val html = HttpClients.getString(
                    pageUrl,
                    headers = mapOf(
                        "User-Agent" to CHROME_UA,
                        "Referer" to if (isXnxx) "https://www.xnxx.com/" else "https://www.xvideos.com/",
                    ),
                ) ?: return CustomStreamsResult(emptyList(), "No playable source found on the page")

                Regex("setVideoHLS\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let { hls ->
                    streams.add(
                        Stream(
                            url = hls,
                            rawUrl = hls,
                            name = "[$tag] Direct HLS ⚡",
                            title = "${cached?.displayTitle ?: tag} • Fast Direct HLS",
                            quality = "HD",
                            addonId = "cloudstream-${tag.lowercase()}",
                            addonName = "[CloudStream] $tag",
                            serverName = tag,
                        )
                    )
                }
                Regex("setVideoUrlHigh\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let { high ->
                    streams.add(
                        Stream(
                            url = high,
                            rawUrl = high,
                            name = "[$tag] 720p HD MP4",
                            title = "${cached?.displayTitle ?: tag} • 720p MP4",
                            quality = "720P",
                            addonId = "cloudstream-${tag.lowercase()}",
                            addonName = "[CloudStream] $tag",
                            serverName = tag,
                        )
                    )
                }
                Regex("setVideoUrlLow\\s*\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.let { low ->
                    streams.add(
                        Stream(
                            url = low,
                            rawUrl = low,
                            name = "[$tag] 360p SD MP4",
                            title = "${cached?.displayTitle ?: tag} • 360p SD MP4",
                            quality = "360P",
                            addonId = "cloudstream-${tag.lowercase()}",
                            addonName = "[CloudStream] $tag",
                            serverName = tag,
                        )
                    )
                }
            }

            id.startsWith("cs:film1k:") -> {
                val pageUrl = resolveUrlFromCustomId(id)
                if (pageUrl.isNullOrBlank()) {
                    failureReason = "Invalid Film1K page link"
                    AppLogger.streamsWarn("Film1K invalid id prefix=${id.take(16)}")
                } else {
                    val report = Film1kExtractor.extractForPage(
                        pageUrl = pageUrl,
                        movieTitle = cached?.displayTitle ?: "Film1K",
                    )
                    streams.addAll(report.streams)
                    if (report.streams.isEmpty()) {
                        failureReason = report.failureReason ?: "No playable source found on the page"
                    }
                }
            }

            id.startsWith("cs:aznude:") -> {
                val pageUrl = resolveUrlFromCustomId(id)
                    ?: return CustomStreamsResult(emptyList(), "Invalid AzNude link")
                val html = HttpClients.getString(
                    pageUrl,
                    headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "https://www.aznude.com/"),
                ) ?: return CustomStreamsResult(emptyList(), "Could not find the video file on this page")
                val azHeaders = mapOf(
                    "Referer" to pageUrl.ifBlank { "https://www.aznude.com/" },
                    "Origin" to "https://www.aznude.com",
                    "User-Agent" to CHROME_UA,
                )

                fun normalizeAzMediaUrl(raw: String): String {
                    val unescaped = raw.trim()
                        .replace("\\/", "/")
                        .replace("&amp;", "&")
                    return when {
                        unescaped.startsWith("//") -> "https:$unescaped"
                        unescaped.startsWith("/") -> "https://www.aznude.com$unescaped"
                        else -> unescaped
                    }
                }

                fun isHtmlPageWrapperUrl(url: String): Boolean {
                    val lower = url.lowercase()
                    val cleanPath = lower.substringBefore('?').substringBefore('#')
                    return cleanPath.endsWith(".html") ||
                        cleanPath.endsWith(".htm") ||
                        cleanPath.endsWith(".php") ||
                        lower.contains("/view/clip/") ||
                        lower.contains("/view/celeb/") ||
                        lower.contains("/view/movie/")
                }

                fun collectAzStreams(sourceHtml: String, labelPrefix: String) {
                    val cleanedHtml = sourceHtml.replace("\\/", "/")
                    val hlsMatches = buildList {
                        Regex("(?:https?:)?//[^\"'\\s<>]+\\.m3u8(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE)
                            .findAll(cleanedHtml).forEach { add(normalizeAzMediaUrl(it.value)) }
                    }.filter { !isHtmlPageWrapperUrl(it) }.distinct().take(2)
                    hlsMatches.forEachIndexed { idx, m3u8 ->
                        streams.add(
                            Stream(
                                url = m3u8,
                                rawUrl = m3u8,
                                name = if (idx == 0) "[AzNude] Direct HD 1080p HLS ⚡" else "[AzNude] HD 1080p HLS Mirror ${idx + 1}",
                                title = "$labelPrefix • Direct HD HLS",
                                quality = "1080p HD",
                                addonId = "cloudstream-AzNude",
                                addonName = "[CloudStream] AzNude",
                                serverName = "AzNude",
                                behaviorHints = BehaviorHints(proxyHeaders = ProxyHeaders(azHeaders)),
                            )
                        )
                    }

                    val doc = runCatching { Jsoup.parse(cleanedHtml, pageUrl) }.getOrNull()
                    val domVideoUrls = doc?.select("video[src], video source[src], a[href$='.mp4'], [data-src*='.mp4'], [data-video*='.mp4']")
                        ?.mapNotNull { el ->
                            el.attr("src").ifBlank { el.attr("data-src") }.ifBlank { el.attr("data-video") }.ifBlank { el.attr("href") }
                                .takeIf { it.isNotBlank() }
                                ?.let { normalizeAzMediaUrl(it) }
                        }.orEmpty()
                    val regexMp4s = Regex("(?:https?:)?//[^\"'\\s<>]+\\.mp4(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE)
                        .findAll(cleanedHtml)
                        .map { normalizeAzMediaUrl(it.value) }
                        .toList()
                    val mp4s = (domVideoUrls + regexMp4s)
                        .filter {
                            it.startsWith("http", ignoreCase = true) &&
                                !it.contains("preview_blank", ignoreCase = true) &&
                                !isHtmlPageWrapperUrl(it) &&
                                Regex("\\.(mp4|m4v|webm)(?:$|\\?|#)", RegexOption.IGNORE_CASE).containsMatchIn(it)
                        }
                        .distinct()

                    // ONLY keep streams that have "HD" or "1080p" in their URL/name. Discard lower qualities.
                    val hdMp4s = mp4s.filter {
                        it.contains("_hd.mp4", ignoreCase = true) ||
                            it.contains("1080", ignoreCase = true) ||
                            it.contains("HD", ignoreCase = true)
                    }
                    val orderedMp4 = hdMp4s.map { "1080p HD" to it }

                    orderedMp4.forEach { (qual, mp4Url) ->
                        streams.add(
                            Stream(
                                url = mp4Url,
                                rawUrl = mp4Url,
                                name = "[AzNude] $qual MP4",
                                title = "$labelPrefix • $qual MP4",
                                quality = qual,
                                addonId = "cloudstream-AzNude",
                                addonName = "[CloudStream] AzNude",
                                serverName = "AzNude",
                                behaviorHints = BehaviorHints(proxyHeaders = ProxyHeaders(azHeaders)),
                            )
                        )
                    }
                }

                val labelPrefix = cached?.displayTitle ?: "AzNude"
                collectAzStreams(html, labelPrefix)

                // If movie/celeb page didn't embed direct MP4 qualities, follow first clip page cleanly
                if (streams.none { it.url?.contains(".mp4", true) == true } && !pageUrl.contains("/azncdn/", true)) {
                    val doc = Jsoup.parse(html, pageUrl)
                    val clipCandidates = doc.select("div.video-list-item a[data-type='video'], div.video-list-item a[href], a[href*='/view/clip/'], a[href*='/movie/'][href*='video']")
                        .mapNotNull { it.absUrl("href").takeIf { u -> u.startsWith("http") && u != pageUrl } }
                        .distinct()
                        .take(2)
                    for (clipUrl in clipCandidates) {
                        val clipHtml = HttpClients.getString(
                            clipUrl,
                            headers = mapOf("User-Agent" to CHROME_UA, "Referer" to pageUrl),
                        )
                        if (!clipHtml.isNullOrBlank()) {
                            collectAzStreams(clipHtml, labelPrefix)
                            if (streams.any { it.url?.contains(".mp4", true) == true }) break
                        }
                    }
                }
                // BUG 4 FIX: Final safety filter — remove any stream whose URL is the
                // HTML page itself or an HTML wrapper. Only resolved .mp4/.m3u8 URLs pass.
                val beforeFilter = streams.size
                streams.removeAll { st ->
                    val u = st.url.orEmpty()
                    u.equals(pageUrl, ignoreCase = true) || isHtmlPageWrapperUrl(u)
                }
                if (streams.size != beforeFilter) {
                    AppLogger.streamsWarn(
                        "aznude filtered ${beforeFilter - streams.size} HTML page URL(s) from streams host=${AppLogger.maskUrl(pageUrl)}"
                    )
                }
                // ONLY keep streams that have "HD" or "1080p" in their name or URL. Discard other qualities to avoid broken links and save bandwidth.
                streams.retainAll { st ->
                    val n = st.name.orEmpty()
                    val u = st.url.orEmpty()
                    val q = st.quality.orEmpty()
                    n.contains("HD", ignoreCase = true) || n.contains("1080p", ignoreCase = true) || n.contains("1080", ignoreCase = true) ||
                        u.contains("HD", ignoreCase = true) || u.contains("1080p", ignoreCase = true) || u.contains("1080", ignoreCase = true) ||
                        q.contains("HD", ignoreCase = true) || q.contains("1080p", ignoreCase = true) || q.contains("1080", ignoreCase = true)
                }
                AppLogger.streams(
                    "aznude extract host=${AppLogger.maskUrl(pageUrl)} totalStreams=${streams.size} " +
                        "mp4=${streams.count { it.url?.contains(".mp4", true) == true }} hls=${streams.count { it.url?.contains(".m3u8", true) == true }}",
                )
            }

            id.startsWith("cs:jav:") -> {
                val pageUrl = resolveUrlFromCustomId(id)
                    ?: return CustomStreamsResult(emptyList(), "Invalid JAV link")
                val html = HttpClients.getString(
                    pageUrl,
                    headers = mapOf("User-Agent" to CHROME_UA, "Referer" to "https://jav.guru/"),
                ) ?: return CustomStreamsResult(emptyList(), "No playable source found on the page")
                val jsonMatch = Regex("var\\s+[a-zA-Z0-9_]+\\s*=\\s*(\\{\"btn_class\":[\\s\\S]*?\\});").find(html)?.groupValues?.get(1)
                val b64 = jsonMatch?.let {
                    runCatching { JsonParser.parseString(it).asJsonObject.get("iframe_url")?.asString }.getOrNull()
                }
                if (!b64.isNullOrBlank()) {
                    val embedUrl = String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
                    streams.add(
                        Stream(
                            url = embedUrl,
                            rawUrl = embedUrl,
                            name = "[JAV] Full HD ⚡ Embed",
                            title = "${cached?.displayTitle ?: "JAV"} • Direct Embed",
                            quality = "1080P",
                            addonId = "cloudstream-JAVPoint",
                            addonName = "[CloudStream] JAV",
                            serverName = "JAV",
                        )
                    )
                }
            }

            id.startsWith("cs:eporner:") -> {
                val embedUrl = cached?.embed ?: cached?.href ?: resolveUrlFromCustomId(id)
                val vidId = embedUrl?.let {
                    Regex("(?:embed/|video-|hd-porn/)([a-zA-Z0-9]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
                }
                if (!vidId.isNullOrBlank()) {
                    val html = HttpClients.getString(
                        "https://www.eporner.com/video-$vidId/",
                        headers = mapOf("User-Agent" to CHROME_UA),
                    )
                    if (!html.isNullOrBlank()) {
                        val doc = Jsoup.parse(html)
                        doc.select("a[href*=/dload/]").forEach { el ->
                            val href = el.attr("href")
                            val text = el.text().trim()
                            val quality = Regex("(\\d{3,4}p)", RegexOption.IGNORE_CASE).find(text)?.value?.uppercase() ?: "720P"
                            val size = Regex("([\\d.]+\\s*MB)", RegexOption.IGNORE_CASE).find(text)?.value
                            val directUrl = if (href.startsWith("http")) href else "https://www.eporner.com$href"
                            streams.add(
                                Stream(
                                    url = directUrl,
                                    rawUrl = directUrl,
                                    name = "[Eporner] $quality MP4 Direct",
                                    title = "${cached?.displayTitle ?: "Eporner"} • $quality ${size.orEmpty()}".trim(),
                                    quality = quality,
                                    size = size,
                                    addonId = "cloudstream-cxxx-eporner",
                                    addonName = "[CloudStream] Eporner",
                                    serverName = "Eporner",
                                    behaviorHints = BehaviorHints(proxyHeaders = ProxyHeaders(mapOf("User-Agent" to CHROME_UA))),
                                )
                            )
                        }
                    }
                }
                if (!embedUrl.isNullOrBlank()) {
                    streams.add(
                        Stream(
                            url = embedUrl,
                            rawUrl = embedUrl,
                            name = "[CXXX] Web Embed ⚡",
                            title = "${cached?.displayTitle ?: "Adult Video"} • Web Embed",
                            quality = "HD",
                            addonId = "cloudstream-CXXX",
                            addonName = "[CloudStream] CXXX",
                            serverName = "CXXX",
                        )
                    )
                }
            }
        }
        return CustomStreamsResult(
            streams = streams,
            errorReason = failureReason ?: if (streams.isEmpty()) "No playable source found on the page" else null,
        )
    }

    private fun resolveUrlFromCustomId(id: String): String? {
        customMetaCache[id]?.href?.let { return it }
        val raw = id.replace(Regex("^cs:[^:]+:"), "")
        runCatching {
            val urlDec = URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
            if (urlDec.startsWith("http", true)) return urlDec
        }
        runCatching {
            val dec = String(Base64.decode(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), StandardCharsets.UTF_8)
            if (dec.startsWith("http", true)) return dec
        }
        return null
    }

    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
}
