package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.util.AppLogger
import org.jsoup.Jsoup
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

enum class Film1kSourceType {
    DIRECT_MP4,
    HLS_M3U8,
    EMBED_PAGE,
}

data class Film1kExtractedCandidate(
    val url: String,
    val type: Film1kSourceType,
    val referer: String,
    val resolverStep: String,
    val quality: String? = null,
)

data class Film1kExtractionReport(
    val pageUrl: String,
    val streams: List<Stream>,
    val failureReason: String? = null,
    val detailsStatus: Int = 0,
    val detailsSize: Int = 0,
    val embedHosts: List<String> = emptyList(),
    val resolverSteps: List<String> = emptyList(),
)

/**
 * Multi-hop extractor for Film1K:
 * - Follows Film1K post page -> iframe/embed chain (HTTP redirects + Referer = previous page) up to 3 hops
 * - Extracts <video>/<source>, inline JS file:/src:/sources:, .m3u8/.mp4 URLs,
 *   base64/atob payloads, JSON player setups (jwplayer/plyr/videojs), packed JS eval(p,a,c,k,e,d),
 *   and film1k.xyz /api/videos/<code>/embed/details
 * - Preserves Request Referer/Origin/User-Agent headers for Media3 & LibVLC
 * - Pure parsing functions have zero Android framework dependencies for fast JVM testing
 */
object Film1kExtractor {

    const val CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private const val MAX_HOPS = 4

    private val packedJsRegex = Regex(
        """eval\(\s*function\(\s*p\s*,\s*a\s*,\s*c\s*,\s*k\s*,\s*e\s*,\s*[dr]\s*\)\s*\{.*?\}\(\s*(['"])((?:\\.|(?!\1).)*)\1\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(['"])((?:\\.|(?!\5).)*)\5\.split\(\s*(['"])\|\7\s*\)""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val directMediaRegex = Regex(
        """((?:https?:)?//[^\s"'<>\\]+?\.(?:m3u8|mp4)(?:\?[^\s"'<>\\]*)?)""",
        RegexOption.IGNORE_CASE,
    )

    private val jsFileFieldRegex = Regex(
        """(?i)(?:["']?(?:file|src|source|video_url|stream_url|hls|mp4|url)["']?\s*:\s*|player\.src\s*\()\s*["']([^"'\s<>\\]+)["']""",
    )

    private val atobRegex = Regex(
        """atob\(\s*["']([A-Za-z0-9+/=_\-]{12,})["']\s*\)""",
        RegexOption.IGNORE_CASE,
    )

    private val base64DataAttrRegex = Regex(
        """(?:data-src|data-video|data-url|data-file|iframe_url)\s*[:=]\s*["']([A-Za-z0-9+/=]{16,})["']""",
        RegexOption.IGNORE_CASE,
    )

    private val jsonPlayerSetupRegex = Regex(
        """(?:jwplayer\([^)]*\)\.setup\s*\(|player\.setup\s*\(|videojs\([^,]+,|new\s+Plyr\([^,]+,)\s*(\{.*?\})\s*\)""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val scriptJsonRegex = Regex(
        """<script[^>]+type\s*=\s*["']application/(?:ld\+)?json["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val metaRedirectRegex = Regex(
        """<meta[^>]+http-equiv\s*=\s*["']refresh["'][^>]+content\s*=\s*["'][^"']*url\s*=\s*([^"'\s>]+)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val jsRedirectRegex = Regex(
        """(?:window\.)?location(?:\.href)?\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )

    data class HttpResponseData(
        val statusCode: Int,
        val finalUrl: String,
        val body: String?,
        val contentType: String? = null,
    )

    suspend fun extractForPage(
        pageUrl: String,
        movieTitle: String,
        fetcher: (suspend (url: String, headers: Map<String, String>) -> HttpResponseData)? = null,
        webViewSniffer: (suspend (embedUrl: String, referer: String) -> List<WebViewExtractedLink>)? = null,
    ): Film1kExtractionReport {
        val actualFetcher = fetcher ?: ::defaultFetcher
        val actualSniffer: (suspend (String, String) -> List<WebViewExtractedLink>)? = when {
            webViewSniffer != null -> webViewSniffer
            fetcher == null && CloudstreamWebViewExtractor.isInitialized() -> { embedUrl, ref ->
                CloudstreamWebViewExtractor.extractVideoLinks(embedUrl, referer = ref, timeoutMs = 8_500L)
            }
            else -> null
        }
        val initialHeaders = buildBrowserHeaders(referer = "https://www.film1k.com/")
        val detailsResp = runCatching { actualFetcher(pageUrl, initialHeaders) }
            .getOrElse { ex ->
                val reason = "Details page request failed: ${ex.localizedMessage ?: "Network error"}"
                AppLogger.providersError("Film1K details failed host=${AppLogger.maskUrl(pageUrl)} err=$reason", ex)
                return Film1kExtractionReport(
                    pageUrl = pageUrl,
                    streams = emptyList(),
                    failureReason = reason,
                )
            }

        val detailsBody = detailsResp.body.orEmpty()
        AppLogger.providers(
            "Film1K details host=${AppLogger.maskUrl(detailsResp.finalUrl.ifBlank { pageUrl })} " +
                "status=${detailsResp.statusCode} size=${detailsBody.length}"
        )

        if (detailsResp.statusCode !in 200..299 || detailsBody.isBlank()) {
            val reason = when {
                detailsResp.statusCode == 403 || detailsResp.statusCode == 429 ->
                    "Film1K blocked the request (HTTP ${detailsResp.statusCode})"
                detailsResp.statusCode >= 400 ->
                    "Film1K page returned HTTP ${detailsResp.statusCode}"
                else -> "Film1K returned an empty details page"
            }
            AppLogger.streamsWarn("Film1K final host=${AppLogger.maskUrl(pageUrl)} status=failed reason=$reason")
            return Film1kExtractionReport(
                pageUrl = pageUrl,
                streams = emptyList(),
                failureReason = reason,
                detailsStatus = detailsResp.statusCode,
                detailsSize = detailsBody.length,
            )
        }

        val collected = linkedMapOf<String, Film1kExtractedCandidate>()
        val embedHosts = linkedSetOf<String>()
        val stepsUsed = linkedSetOf<String>()
        val visitedPages = hashSetOf<String>()

        data class HopNode(val url: String, val referer: String, val hop: Int)
        val queue = ArrayDeque<HopNode>()
        val effectiveDetailsUrl = detailsResp.finalUrl.ifBlank { pageUrl }
        visitedPages.add(effectiveDetailsUrl)

        val hop0Direct = extractDirectSourcesFromHtml(detailsBody, effectiveDetailsUrl)
        hop0Direct.forEach { cand ->
            stepsUsed.add(cand.resolverStep)
            collected.putIfAbsent("${cand.type}|${cand.url}", cand)
        }

        val hop0Iframes = extractEmbedCandidatesFromHtml(detailsBody, effectiveDetailsUrl)
        if (hop0Iframes.isNotEmpty()) {
            val hosts = hop0Iframes.map { AdBlockHostList.extractHost(it) }.filter { it.isNotBlank() }.distinct()
            embedHosts.addAll(hosts)
            AppLogger.providers("Film1K hop=0 embedHosts=${hosts.joinToString(",")}")
        }
        hop0Iframes.forEach { iframeUrl ->
            queue.add(HopNode(url = iframeUrl, referer = effectiveDetailsUrl, hop = 1))
        }

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.hop > MAX_HOPS) continue
            if (!visitedPages.add(node.url)) continue

            // Always try Film1K JSON API shortcut if matching /e/<code>
            Regex("/e/([a-zA-Z0-9]+)").find(node.url)?.groupValues?.getOrNull(1)?.let { code ->
                val apiHostUrl = "${originOf(node.url).ifBlank { "https://film1k.xyz" }}/api/videos/$code/embed/details"
                val apiResp = runCatching {
                    actualFetcher(apiHostUrl, buildBrowserHeaders(referer = node.url))
                }.getOrNull()
                if (apiResp != null && apiResp.statusCode in 200..299 && !apiResp.body.isNullOrBlank()) {
                    AppLogger.streams("Film1K resolver hop=${node.hop} step=film1k_api host=${AppLogger.maskUrl(apiHostUrl)} status=${apiResp.statusCode}")
                    val apiResult = parseFilm1kApiDetailsJson(apiResp.body, referer = node.url)
                    apiResult.directSources.forEach { cand ->
                        stepsUsed.add(cand.resolverStep)
                        collected.putIfAbsent("${cand.type}|${cand.url}", cand)
                    }
                    apiResult.nextEmbedUrls.forEach { nextEmb ->
                        val h = AdBlockHostList.extractHost(nextEmb)
                        if (h.isNotBlank()) embedHosts.add(h)
                        if (node.hop + 1 <= MAX_HOPS) {
                            queue.add(HopNode(url = nextEmb, referer = node.url, hop = node.hop + 1))
                        }
                    }
                }
            }

            val hopResp = runCatching {
                actualFetcher(node.url, buildBrowserHeaders(referer = node.referer))
            }.getOrNull() ?: continue

            val finalHopUrl = hopResp.finalUrl.ifBlank { node.url }
            val hopHost = AdBlockHostList.extractHost(finalHopUrl)
            if (hopHost.isNotBlank()) embedHosts.add(hopHost)

            val contentType = hopResp.contentType.orEmpty().lowercase(Locale.US)
            if (contentType.contains("mpegurl") || finalHopUrl.contains(".m3u8", ignoreCase = true)) {
                stepsUsed.add("redirect_m3u8")
                AppLogger.streams("Film1K resolver hop=${node.hop} step=redirect_m3u8 host=${AppLogger.maskUrl(finalHopUrl)}")
                collected.putIfAbsent(
                    "${Film1kSourceType.HLS_M3U8}|$finalHopUrl",
                    Film1kExtractedCandidate(
                        url = finalHopUrl,
                        type = Film1kSourceType.HLS_M3U8,
                        referer = node.referer,
                        resolverStep = "redirect_m3u8",
                        quality = inferQualityFromUrl(finalHopUrl),
                    )
                )
                continue
            }
            if (contentType.startsWith("video/") || finalHopUrl.contains(".mp4", ignoreCase = true)) {
                stepsUsed.add("redirect_mp4")
                AppLogger.streams("Film1K resolver hop=${node.hop} step=redirect_mp4 host=${AppLogger.maskUrl(finalHopUrl)}")
                collected.putIfAbsent(
                    "${Film1kSourceType.DIRECT_MP4}|$finalHopUrl",
                    Film1kExtractedCandidate(
                        url = finalHopUrl,
                        type = Film1kSourceType.DIRECT_MP4,
                        referer = node.referer,
                        resolverStep = "redirect_mp4",
                        quality = inferQualityFromUrl(finalHopUrl),
                    )
                )
                continue
            }

            val hopBody = hopResp.body.orEmpty()
            AppLogger.providers(
                "Film1K hop=${node.hop} fetch host=${AppLogger.maskUrl(finalHopUrl)} " +
                    "status=${hopResp.statusCode} size=${hopBody.length}"
            )
            if (hopResp.statusCode !in 200..299 || hopBody.isBlank()) continue

            val foundDirect = extractDirectSourcesFromHtml(hopBody, finalHopUrl)
            foundDirect.forEach { cand ->
                stepsUsed.add(cand.resolverStep)
                AppLogger.streams(
                    "Film1K resolver hop=${node.hop} step=${cand.resolverStep} " +
                        "type=${cand.type} host=${AppLogger.maskUrl(cand.url)}"
                )
                collected.putIfAbsent("${cand.type}|${cand.url}", cand)
            }

            val nextIframes = extractEmbedCandidatesFromHtml(hopBody, finalHopUrl)
            if (nextIframes.isNotEmpty() && node.hop < MAX_HOPS) {
                val hosts = nextIframes.map { AdBlockHostList.extractHost(it) }.filter { it.isNotBlank() }.distinct()
                embedHosts.addAll(hosts)
                AppLogger.providers("Film1K hop=${node.hop} nextIframes=${hosts.joinToString(",")}")
                nextIframes.forEach { nextUrl ->
                    queue.add(HopNode(url = nextUrl, referer = finalHopUrl, hop = node.hop + 1))
                }
            }

            // Record clean embed page as fallback candidate (kept last behind Direct MP4 and HLS)
            if (!AdBlockHostList.isAdOrTrackerUrl(finalHopUrl)) {
                collected.putIfAbsent(
                    "${Film1kSourceType.EMBED_PAGE}|$finalHopUrl",
                    Film1kExtractedCandidate(
                        url = finalHopUrl,
                        type = Film1kSourceType.EMBED_PAGE,
                        referer = node.referer,
                        resolverStep = "embed_hop_${node.hop}",
                        quality = "HD",
                    )
                )
            }
        }

        // If HTTP scraping only found embed wrappers (no direct MP4 or M3U8), run headless WebView sniffer fallback
        if (actualSniffer != null &&
            collected.values.none { it.type == Film1kSourceType.DIRECT_MP4 || it.type == Film1kSourceType.HLS_M3U8 }
        ) {
            val embedCands = collected.values
                .filter { it.type == Film1kSourceType.EMBED_PAGE }
                .take(2)
            for (emb in embedCands) {
                val sniffed = runCatching { actualSniffer(emb.url, emb.referer) }.getOrDefault(emptyList())
                for (hit in sniffed) {
                    val clean = normalizeUrl(hit.url, emb.url) ?: continue
                    if (AdBlockHostList.isAdOrTrackerUrl(clean)) continue
                    val lower = clean.lowercase(Locale.US)
                    val detectedType = if (lower.contains(".m3u8") || lower.contains("mpegurl")) {
                        Film1kSourceType.HLS_M3U8
                    } else {
                        Film1kSourceType.DIRECT_MP4
                    }
                    stepsUsed.add("webview_sniff")
                    AppLogger.streams("Film1K resolver step=webview_sniff type=$detectedType host=${AppLogger.maskUrl(clean)}")
                    collected.putIfAbsent(
                        "$detectedType|$clean",
                        Film1kExtractedCandidate(
                            url = clean,
                            type = detectedType,
                            referer = hit.referer ?: emb.url,
                            resolverStep = "webview_sniff",
                            quality = inferQualityFromUrl(clean),
                        )
                    )
                }
                if (collected.values.any { it.type == Film1kSourceType.DIRECT_MP4 || it.type == Film1kSourceType.HLS_M3U8 }) {
                    break
                }
            }
        }

        // Deduplicate & order strictly: Direct MP4 -> HLS -> Embed
        val orderedCandidates = collected.values.sortedWith(
            compareBy<Film1kExtractedCandidate> {
                when (it.type) {
                    Film1kSourceType.DIRECT_MP4 -> 0
                    Film1kSourceType.HLS_M3U8 -> 1
                    Film1kSourceType.EMBED_PAGE -> 2
                }
            }.thenByDescending { qualityRank(it.quality) }
        )

        val directMp4Count = orderedCandidates.count { it.type == Film1kSourceType.DIRECT_MP4 }
        val hlsCount = orderedCandidates.count { it.type == Film1kSourceType.HLS_M3U8 }
        val embedCount = orderedCandidates.count { it.type == Film1kSourceType.EMBED_PAGE }
        val finalSummary = when {
            directMp4Count > 0 -> "direct_mp4"
            hlsCount > 0 -> "m3u8"
            embedCount > 0 -> "embed_page"
            else -> "failed"
        }

        AppLogger.streams(
            "Film1K final host=${AppLogger.maskUrl(effectiveDetailsUrl)} " +
                "result=$finalSummary mp4=$directMp4Count hls=$hlsCount embed=$embedCount " +
                "steps=${stepsUsed.ifEmpty { setOf("none") }.joinToString(",")}"
        )

        if (orderedCandidates.isEmpty()) {
            return Film1kExtractionReport(
                pageUrl = effectiveDetailsUrl,
                streams = emptyList(),
                failureReason = "No playable source found on the page",
                detailsStatus = detailsResp.statusCode,
                detailsSize = detailsBody.length,
                embedHosts = embedHosts.toList(),
                resolverSteps = stepsUsed.toList(),
            )
        }

        val cleanTitle = movieTitle.trim().takeIf { it.isNotBlank() && !it.equals("Untitled", true) } ?: "Film1K"
        val streams = orderedCandidates.mapIndexed { idx, cand ->
            toStremioStream(cand, cleanTitle, idx)
        }

        return Film1kExtractionReport(
            pageUrl = effectiveDetailsUrl,
            streams = streams,
            failureReason = null,
            detailsStatus = detailsResp.statusCode,
            detailsSize = detailsBody.length,
            embedHosts = embedHosts.toList(),
            resolverSteps = stepsUsed.toList(),
        )
    }

    /**
     * Pure HTML/JS direct source extractor (no network, JVM-testable).
     * Scans: <video>/<source>, JSON players, inline JS file:/src:/sources:,
     * .m3u8/.mp4 URLs, base64/atob, and unpacked eval(function(p,a,c,k,e,d)).
     */
    fun extractDirectSourcesFromHtml(html: String, baseUrl: String): List<Film1kExtractedCandidate> {
        if (html.isBlank()) return emptyList()
        val found = linkedMapOf<String, Film1kExtractedCandidate>()

        fun addCandidate(
            rawUrl: String?,
            step: String,
            explicitQuality: String? = null,
            explicitTypeHint: String? = null,
        ) {
            val clean = normalizeUrl(rawUrl, baseUrl) ?: return
            if (AdBlockHostList.isAdOrTrackerUrl(clean)) return
            val lower = clean.lowercase(Locale.US)
            val hint = explicitTypeHint.orEmpty().lowercase(Locale.US)
            val isM3u8 = lower.contains(".m3u8") ||
                lower.contains("/master.txt") ||
                lower.contains("mime=application/x-mpegurl") ||
                hint.contains("hls") ||
                hint.contains("mpegurl") ||
                hint.contains("m3u8")
            val isMp4 = lower.contains(".mp4") ||
                lower.contains(".m4v") ||
                lower.contains(".mkv") ||
                lower.contains(".webm") ||
                hint == "mp4" ||
                hint.contains("video/mp4") ||
                hint.contains("video/webm")
            if (!isM3u8 && !isMp4) return

            val type = if (isM3u8) Film1kSourceType.HLS_M3U8 else Film1kSourceType.DIRECT_MP4
            val quality = explicitQuality?.takeIf { it.isNotBlank() } ?: inferQualityFromUrl(clean)
            found.putIfAbsent(
                "$type|$clean",
                Film1kExtractedCandidate(
                    url = clean,
                    type = type,
                    referer = baseUrl,
                    resolverStep = step,
                    quality = quality,
                ),
            )
        }

        // 1. <video> & <source> DOM tags
        runCatching {
            val doc = Jsoup.parse(html, baseUrl)
            doc.select("video, video source, source").forEach { el ->
                val src = el.attr("src").ifBlank {
                    el.attr("data-src").ifBlank { el.attr("data-litespeed-src") }
                }
                val label = el.attr("label").ifBlank { el.attr("res").ifBlank { el.attr("title") } }
                val typeAttr = el.attr("type").lowercase(Locale.US)
                val clean = normalizeUrl(src, baseUrl)
                if (clean != null && !AdBlockHostList.isAdOrTrackerUrl(clean)) {
                    val lower = clean.lowercase(Locale.US)
                    val detectedType = when {
                        typeAttr.contains("mpegurl") || lower.contains(".m3u8") -> Film1kSourceType.HLS_M3U8
                        typeAttr.contains("mp4") || lower.contains(".mp4") -> Film1kSourceType.DIRECT_MP4
                        lower.startsWith("http") && !lower.endsWith(".js") && !lower.endsWith(".css") -> Film1kSourceType.DIRECT_MP4
                        else -> null
                    }
                    if (detectedType != null) {
                        found.putIfAbsent(
                            "$detectedType|$clean",
                            Film1kExtractedCandidate(
                                url = clean,
                                type = detectedType,
                                referer = baseUrl,
                                resolverStep = "video_tag",
                                quality = label.ifBlank { inferQualityFromUrl(clean) },
                            ),
                        )
                    }
                }
            }
            doc.select("a[href*='.mp4'], a[download][href]").forEach { a ->
                val href = a.attr("href").ifBlank { a.attr("data-href") }
                val clean = normalizeUrl(href, baseUrl)
                if (clean != null && !AdBlockHostList.isAdOrTrackerUrl(clean)) {
                    val lower = clean.lowercase(Locale.US)
                    if (lower.contains(".mp4") || lower.contains(".m4v") || lower.contains(".mkv") || lower.contains(".m3u8")) {
                        val txtQuality = Regex("(\\d{3,4}p|4k)", RegexOption.IGNORE_CASE).find(a.text())?.value
                        addCandidate(clean, "download_anchor", txtQuality)
                    }
                }
            }
        }

        // Collect all script payloads (raw + unpacked eval(p,a,c,k,e,d) + decoded base64)
        val payloads = mutableListOf<Pair<String, String>>()
        payloads.add("raw_html" to unescapeHtmlPayload(html))

        unpackAllPackedScripts(html).forEach { unpacked ->
            payloads.add("packed_js" to unescapeHtmlPayload(unpacked))
        }

        extractDecodedBase64Payloads(html).forEach { decoded ->
            payloads.add("base64_atob" to unescapeHtmlPayload(decoded))
            // Nested packed JS inside decoded base64
            unpackAllPackedScripts(decoded).forEach { nestedUnpacked ->
                payloads.add("base64_packed_js" to unescapeHtmlPayload(nestedUnpacked))
            }
        }

        // Also unpack packed JS discovered inside unpacked payloads (rare 2-layer packing)
        for ((stepTag, body) in payloads) {
            // 2. JSON player setups (jwplayer/plyr/videojs) & script application/json
            jsonPlayerSetupRegex.findAll(body).forEach { match ->
                val jsonText = match.groupValues.getOrNull(1).orEmpty()
                extractFromPlayerJson(jsonText).forEach { (url, qual, typeHint) ->
                    addCandidate(url, if (stepTag == "raw_html") "json_player" else "$stepTag:json_player", qual, typeHint)
                }
            }
            scriptJsonRegex.findAll(body).forEach { match ->
                val jsonText = match.groupValues.getOrNull(1).orEmpty()
                extractFromPlayerJson(jsonText).forEach { (url, qual, typeHint) ->
                    addCandidate(url, if (stepTag == "raw_html") "json_script" else "$stepTag:json_script", qual, typeHint)
                }
            }

            // 3. Inline JS file: / src: / sources: fields
            jsFileFieldRegex.findAll(body).forEach { match ->
                val rawField = match.groupValues.getOrNull(1).orEmpty()
                if (rawField.startsWith("http", true) || rawField.startsWith("//") || rawField.startsWith("/")) {
                    addCandidate(rawField, if (stepTag == "raw_html") "inline_js" else "$stepTag:inline_js")
                } else {
                    decodeBase64Text(rawField)?.let { dec ->
                        if (dec.contains("http", true)) {
                            addCandidate(dec.trim(), "base64_field")
                        }
                    }
                }
            }

            // 4. Direct .m3u8 and .mp4 URLs anywhere in payload
            directMediaRegex.findAll(body).forEach { match ->
                addCandidate(match.groupValues.getOrNull(1), if (stepTag == "raw_html") "direct_regex" else stepTag)
            }
        }

        return found.values.toList()
    }

    /**
     * Pure HTML/script iframe & redirect URL extractor (host-filtered against ad networks).
     */
    fun extractEmbedCandidatesFromHtml(html: String, baseUrl: String): List<String> {
        if (html.isBlank()) return emptyList()
        val urls = linkedSetOf<String>()

        fun consider(raw: String?) {
            val clean = normalizeUrl(raw, baseUrl) ?: return
            if (AdBlockHostList.isAdOrTrackerUrl(clean)) return
            val lower = clean.lowercase(Locale.US)
            if (lower == baseUrl.lowercase(Locale.US)) return
            if (lower.endsWith(".css") || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".svg")) return
            urls.add(clean)
        }

        val candidatesHtml = mutableListOf(html)
        candidatesHtml.addAll(unpackAllPackedScripts(html))
        candidatesHtml.addAll(extractDecodedBase64Payloads(html))

        candidatesHtml.forEach { chunk ->
            runCatching {
                val doc = Jsoup.parse(chunk, baseUrl)
                doc.select("iframe").forEach { iframe ->
                    val src = iframe.attr("data-litespeed-src").ifBlank {
                        iframe.attr("data-src").ifBlank {
                            iframe.attr("data-lazy-src").ifBlank { iframe.attr("src") }
                        }
                    }
                    consider(src)
                }
            }
            metaRedirectRegex.findAll(chunk).forEach { m -> consider(m.groupValues.getOrNull(1)) }
            jsRedirectRegex.findAll(chunk).forEach { m ->
                val target = m.groupValues.getOrNull(1).orEmpty()
                if (target.contains("/e/", true) || target.contains("embed", true) || target.contains(".mp4", true) || target.contains(".m3u8", true)) {
                    consider(target)
                }
            }
        }

        return urls.toList()
    }

    /**
     * Unpacks Dean Edwards eval(function(p,a,c,k,e,d){...}) obfuscated JS scripts.
     */
    fun unpackAllPackedScripts(input: String): List<String> {
        if (!input.contains("eval(function(p,a,c,k,e,", ignoreCase = true) &&
            !input.contains("eval(function(p, a, c, k, e,", ignoreCase = true)
        ) {
            return emptyList()
        }
        val results = mutableListOf<String>()
        packedJsRegex.findAll(input).forEach { match ->
            val payload = match.groupValues.getOrNull(2).orEmpty()
                .replace("\\'", "'")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
            val radix = match.groupValues.getOrNull(3)?.toIntOrNull() ?: 36
            val count = match.groupValues.getOrNull(4)?.toIntOrNull() ?: 0
            val symRaw = match.groupValues.getOrNull(6).orEmpty()
            val symtab = symRaw.split("|")
            val unpacked = unpackDeanEdwards(payload, radix, count, symtab)
            if (unpacked.isNotBlank()) results.add(unpacked)
        }
        return results
    }

    internal fun unpackDeanEdwards(payload: String, radix: Int, count: Int, symtab: List<String>): String {
        if (payload.isBlank() || radix < 2 || radix > 62) return payload
        fun unbase(token: String): Int {
            var acc = 0
            for (ch in token) {
                val digit = when (ch) {
                    in '0'..'9' -> ch - '0'
                    in 'a'..'z' -> (ch - 'a') + 10
                    in 'A'..'Z' -> (ch - 'A') + 36
                    else -> return -1
                }
                if (digit >= radix) return -1
                acc = acc * radix + digit
            }
            return acc
        }

        val wordRegex = Regex("\\b[0-9a-zA-Z]+\\b")
        return wordRegex.replace(payload) { m ->
            val idx = unbase(m.value)
            if (idx in 0 until symtab.size && (count <= 0 || idx < count)) {
                symtab[idx].ifEmpty { m.value }
            } else {
                m.value
            }
        }
    }

    internal fun extractDecodedBase64Payloads(input: String): List<String> {
        val out = mutableListOf<String>()
        atobRegex.findAll(input).forEach { m ->
            decodeBase64Text(m.groupValues[1])?.let { out.add(it) }
        }
        base64DataAttrRegex.findAll(input).forEach { m ->
            decodeBase64Text(m.groupValues[1])?.let { decoded ->
                if (decoded.contains("http", true) || decoded.contains("<iframe", true) ||
                    decoded.contains("file", true) || decoded.contains("src", true)
                ) {
                    out.add(decoded)
                }
            }
        }
        return out
    }

    internal fun decodeBase64Text(raw: String): String? {
        val clean = raw.trim().replace('-', '+').replace('_', '/')
        if (clean.length < 8) return null
        val padded = when (clean.length % 4) {
            2 -> "$clean=="
            3 -> "$clean="
            else -> clean
        }
        return runCatching {
            val bytes = Base64.getDecoder().decode(padded)
            val txt = String(bytes, StandardCharsets.UTF_8)
            if (txt.any { it.code < 9 }) null else txt
        }.getOrNull()
    }

    private data class Film1kApiParseResult(
        val directSources: List<Film1kExtractedCandidate>,
        val nextEmbedUrls: List<String>,
    )

    private fun parseFilm1kApiDetailsJson(jsonStr: String, referer: String): Film1kApiParseResult {
        val directs = mutableListOf<Film1kExtractedCandidate>()
        val nextEmbeds = mutableListOf<String>()
        runCatching {
            val obj = JsonParser.parseString(jsonStr).asJsonObject
            listOf("video_url", "file", "url", "hls", "mp4").forEach { key ->
                val raw = obj.get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                val norm = normalizeUrl(raw, referer)
                if (norm != null && !AdBlockHostList.isAdOrTrackerUrl(norm)) {
                    val isM3u8 = norm.contains(".m3u8", true)
                    val isMp4 = norm.contains(".mp4", true) || norm.contains(".mkv", true) || norm.contains(".webm", true)
                    if (isM3u8 || isMp4) {
                        directs.add(
                            Film1kExtractedCandidate(
                                url = norm,
                                type = if (isM3u8) Film1kSourceType.HLS_M3U8 else Film1kSourceType.DIRECT_MP4,
                                referer = referer,
                                resolverStep = "film1k_api",
                                quality = inferQualityFromUrl(norm),
                            )
                        )
                    }
                }
            }
            obj.get("embed_frame_url")?.takeIf { it.isJsonPrimitive }?.asString?.let { frame ->
                normalizeUrl(frame, referer)?.takeIf { !AdBlockHostList.isAdOrTrackerUrl(it) }?.let { nextEmbeds.add(it) }
            }
        }
        return Film1kApiParseResult(directs, nextEmbeds)
    }

    private fun extractFromPlayerJson(rawJson: String): List<Triple<String, String?, String?>> {
        val results = mutableListOf<Triple<String, String?, String?>>()
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return results
        // Try standard JSON parse first, then simple JSON normalization for JS object literals (unquoted keys)
        val parsed = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
            ?: runCatching {
                val relaxed = trimmed
                    .replace(Regex(",\\s*([}\\]])"), "$1")
                    .replace('\'', '"')
                    .replace(Regex("([{,]\\s*)([A-Za-z_][A-Za-z0-9_]*)\\s*:"), "$1\"$2\":")
                JsonParser.parseString(relaxed)
            }.getOrNull()
            ?: return results

        fun walk(el: JsonElement, inheritedLabel: String? = null) {
            when {
                el.isJsonObject -> {
                    val obj = el.asJsonObject
                    val label = listOf("label", "quality", "res", "size")
                        .firstNotNullOfOrNull { k -> obj.get(k)?.takeIf { it.isJsonPrimitive }?.asString }
                        ?: inheritedLabel
                    val typeHint = listOf("type", "mime", "format")
                        .firstNotNullOfOrNull { k -> obj.get(k)?.takeIf { it.isJsonPrimitive }?.asString }
                    listOf("file", "src", "url", "hls", "mp4").forEach { k ->
                        val v = obj.get(k)?.takeIf { it.isJsonPrimitive }?.asString
                        if (!v.isNullOrBlank()) {
                            val keyHint = when (k) {
                                "hls" -> "hls"
                                "mp4" -> "mp4"
                                else -> typeHint
                            }
                            results.add(Triple(v, label, keyHint))
                        }
                    }
                    obj.entrySet().forEach { (k, child) ->
                        if (child.isJsonArray || child.isJsonObject) {
                            walk(child, label)
                        } else if (k.equals("sources", true) && child.isJsonPrimitive) {
                            results.add(Triple(child.asString, label, typeHint))
                        }
                    }
                }
                el.isJsonArray -> {
                    el.asJsonArray.forEach { walk(it, inheritedLabel) }
                }
            }
        }
        walk(parsed)
        return results
    }

    private fun toStremioStream(
        cand: Film1kExtractedCandidate,
        movieTitle: String,
        index: Int,
    ): Stream {
        val headers = buildBrowserHeaders(referer = cand.referer)
        val q = (cand.quality?.uppercase(Locale.US)?.takeIf {
            it.contains("2160") || it.contains("4K") || it.contains("1080") ||
                it.contains("720") || it.contains("480") || it.contains("360")
        } ?: when (cand.type) {
            Film1kSourceType.DIRECT_MP4 -> "1080P"
            Film1kSourceType.HLS_M3U8 -> "1080P"
            Film1kSourceType.EMBED_PAGE -> "HD"
        })
        val typeLabel = when (cand.type) {
            Film1kSourceType.DIRECT_MP4 -> "Direct"
            Film1kSourceType.HLS_M3U8 -> "HLS"
            Film1kSourceType.EMBED_PAGE -> "Embed"
        }
        val host = AdBlockHostList.extractHost(cand.url).ifBlank { "film1k" }
        val mirrorTag = if (index > 0) " #${index + 1}" else ""
        val serverName = "Film1K $typeLabel$mirrorTag"
        val titleLine = when (cand.type) {
            Film1kSourceType.DIRECT_MP4 -> "$movieTitle • Direct MP4 ($host)"
            Film1kSourceType.HLS_M3U8 -> "$movieTitle • HLS Stream ($host)"
            Film1kSourceType.EMBED_PAGE -> "$movieTitle • Embed ($host) • may show ads"
        }
        return Stream(
            url = cand.url,
            rawUrl = cand.url,
            name = "[Film1K] $typeLabel$mirrorTag",
            title = titleLine,
            quality = q,
            addonId = "cloudstream-film1k",
            addonName = "Film1K",
            serverName = serverName,
            behaviorHints = BehaviorHints(
                proxyHeaders = ProxyHeaders(request = headers),
            ),
        )
    }

    internal fun buildBrowserHeaders(referer: String): Map<String, String> = buildMap {
        put("User-Agent", CHROME_UA)
        if (referer.isNotBlank()) {
            put("Referer", referer)
            val org = originOf(referer)
            if (org.isNotBlank()) put("Origin", org)
        }
    }

    internal fun originOf(rawUrl: String): String {
        return try {
            val normalized = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
            val uri = URI(normalized)
            val scheme = uri.scheme?.ifBlank { "https" } ?: "https"
            val host = uri.host ?: return ""
            val portSuffix = if (uri.port > 0) ":${uri.port}" else ""
            "$scheme://$host$portSuffix"
        } catch (_: Exception) {
            ""
        }
    }

    internal fun normalizeUrl(raw: String?, baseUrl: String): String? {
        val cleaned = raw?.trim()
            ?.replace("\\/", "/")
            ?.replace("&amp;", "&")
            ?.trim('"', '\'', ' ')
            .orEmpty()
        if (cleaned.isBlank() ||
            cleaned.startsWith("javascript:", true) ||
            cleaned.startsWith("data:", true) ||
            cleaned.startsWith("about:", true) ||
            cleaned.startsWith("mailto:", true) ||
            cleaned.startsWith("#")
        ) {
            return null
        }
        return runCatching {
            val resolved = when {
                cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true) -> cleaned
                cleaned.startsWith("//") -> {
                    val baseScheme = runCatching { URI(baseUrl).scheme }.getOrNull().takeIf { !it.isNullOrBlank() } ?: "https"
                    "$baseScheme:$cleaned"
                }
                else -> URI(baseUrl).resolve(cleaned).toString()
            }
            if (resolved.startsWith("http://", true) || resolved.startsWith("https://", true)) resolved else null
        }.getOrNull()
    }

    private fun unescapeHtmlPayload(raw: String): String =
        raw.replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("\\x2F", "/", ignoreCase = true)

    private fun inferQualityFromUrl(url: String): String? {
        val lower = url.lowercase(Locale.US)
        return when {
            lower.contains("2160") || lower.contains("4k") -> "2160P"
            lower.contains("1080") -> "1080P"
            lower.contains("720") -> "720P"
            lower.contains("480") -> "480P"
            lower.contains("360") -> "360P"
            else -> null
        }
    }

    private fun qualityRank(q: String?): Int {
        val up = q.orEmpty().uppercase(Locale.US)
        return when {
            up.contains("2160") || up.contains("4K") -> 2160
            up.contains("1080") -> 1080
            up.contains("720") -> 720
            up.contains("480") -> 480
            up.contains("360") -> 360
            else -> 720
        }
    }

    private suspend fun defaultFetcher(url: String, headers: Map<String, String>): HttpResponseData {
        val res = HttpClients.getStringWithMeta(url = url, useFastLan = false, headers = headers)
        return HttpResponseData(
            statusCode = res.statusCode,
            finalUrl = res.finalUrl,
            body = res.body,
            contentType = res.contentType,
        )
    }
}
