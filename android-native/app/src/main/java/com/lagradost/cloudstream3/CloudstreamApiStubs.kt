@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package com.lagradost.cloudstream3

import com.google.gson.Gson
import com.sakib.mymoviehouse.data.remote.HttpClients
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Lightweight on-device binary/source-compatible CloudStream 3 runtime API layer.
 * Provides BasePlugin, MainAPI, TvType, SearchResponse, LoadResponse, ExtractorLink,
 * ExtractorApi, and nicehttp-like `app` helpers so `.cs3` plugins loaded via DexClassLoader
 * resolve com.lagradost.cloudstream3.* symbols via the parent ClassLoader.
 */
enum class TvType {
    Movie,
    AnimeMovie,
    TvSeries,
    Cartoon,
    Anime,
    OVA,
    Torrent,
    Documentary,
    AsianDrama,
    Live,
    NSFW,
    Others,
}

open class SearchResponse(
    open var name: String = "",
    open var url: String = "",
    open var apiName: String = "",
    open var type: TvType? = null,
    open var posterUrl: String? = null,
    open var year: Int? = null,
    open var id: Int? = null,
)

class MovieSearchResponse(
    override var name: String = "",
    override var url: String = "",
    override var apiName: String = "",
    override var type: TvType? = TvType.Movie,
    override var posterUrl: String? = null,
    override var year: Int? = null,
    override var id: Int? = null,
) : SearchResponse(name, url, apiName, type, posterUrl, year, id)

class TvSeriesSearchResponse(
    override var name: String = "",
    override var url: String = "",
    override var apiName: String = "",
    override var type: TvType? = TvType.TvSeries,
    override var posterUrl: String? = null,
    override var year: Int? = null,
    var episodes: Int? = null,
    override var id: Int? = null,
) : SearchResponse(name, url, apiName, type, posterUrl, year, id)

class AnimeSearchResponse(
    override var name: String = "",
    override var url: String = "",
    override var apiName: String = "",
    override var type: TvType? = TvType.Anime,
    override var posterUrl: String? = null,
    override var year: Int? = null,
    override var id: Int? = null,
) : SearchResponse(name, url, apiName, type, posterUrl, year, id)

data class HomePageList(
    val name: String,
    val list: List<SearchResponse> = emptyList(),
    val isHorizontalImages: Boolean = false,
)

data class HomePageResponse(
    val items: List<HomePageList> = emptyList(),
    val hasNext: Boolean = false,
)

data class Episode(
    var data: String = "",
    var name: String? = null,
    var season: Int? = null,
    var episode: Int? = null,
    var posterUrl: String? = null,
    var description: String? = null,
)

open class LoadResponse(
    open var name: String = "",
    open var url: String = "",
    open var apiName: String = "",
    open var type: TvType = TvType.Movie,
    open var posterUrl: String? = null,
    open var year: Int? = null,
    open var plot: String? = null,
)

class MovieLoadResponse(
    override var name: String = "",
    override var url: String = "",
    override var apiName: String = "",
    override var type: TvType = TvType.Movie,
    var dataUrl: String = "",
    override var posterUrl: String? = null,
    override var year: Int? = null,
    override var plot: String? = null,
) : LoadResponse(name, url, apiName, type, posterUrl, year, plot)

class TvSeriesLoadResponse(
    override var name: String = "",
    override var url: String = "",
    override var apiName: String = "",
    override var type: TvType = TvType.TvSeries,
    var episodes: List<Episode> = emptyList(),
    override var posterUrl: String? = null,
    override var year: Int? = null,
    override var plot: String? = null,
) : LoadResponse(name, url, apiName, type, posterUrl, year, plot)

data class SubtitleFile(
    val lang: String = "",
    val url: String = "",
)

data class MainPageRequest(
    val name: String = "",
    val data: String = "",
    val horizontalImages: Boolean = false,
)

/** Minimal HTTP response wrapper mimicking CloudStream's NiceResponse. */
class CsHttpResponse(
    val url: String,
    val text: String,
    val code: Int = 200,
) {
    val document: Document by lazy { Jsoup.parse(text, url) }

    inline fun <reified T> parsedSafe(): T? = try {
        Gson().fromJson(text, T::class.java)
    } catch (_: Exception) {
        null
    }
}

/** Global `app` client inside `com.lagradost.cloudstream3` backed by our standalone OkHttp client. */
object app {
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        referer: String? = null,
    ): CsHttpResponse {
        val merged = buildMap {
            putAll(headers)
            if (!referer.isNullOrBlank()) put("Referer", referer)
        }
        val body = HttpClients.getString(url, headers = merged).orEmpty()
        return CsHttpResponse(url = url, text = body, code = if (body.isNotEmpty()) 200 else 500)
    }

    suspend fun post(
        url: String,
        data: Map<String, String> = emptyMap(),
        headers: Map<String, String> = emptyMap(),
        referer: String? = null,
    ): CsHttpResponse {
        val merged = buildMap {
            putAll(headers)
            if (!referer.isNullOrBlank()) put("Referer", referer)
        }
        val body = HttpClients.postForm(url, fields = data, headers = merged).orEmpty()
        return CsHttpResponse(url = url, text = body, code = if (body.isNotEmpty()) 200 else 500)
    }
}

/** Base class extended by CloudStream 3 `.cs3` providers. */
abstract class MainAPI {
    open var name: String = "CloudStream Provider"
    open var mainUrl: String = ""
    open var lang: String = "en"
    open val hasMainPage: Boolean = false
    open val hasQuickSearch: Boolean = false
    open val supportedTypes: Set<TvType> = setOf(TvType.Movie, TvType.TvSeries)

    open suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse? = null
    open suspend fun search(query: String): List<SearchResponse>? = emptyList()
    open suspend fun quickSearch(query: String): List<SearchResponse>? = search(query)
    open suspend fun load(url: String): LoadResponse? = null
    open suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (com.lagradost.cloudstream3.utils.ExtractorLink) -> Unit,
    ): Boolean = false
}

object CloudstreamRuntimeRegistry {
    val registeredApis = mutableListOf<MainAPI>()
    val registeredExtractors = mutableListOf<com.lagradost.cloudstream3.utils.ExtractorApi>()

    @Synchronized
    fun clear() {
        registeredApis.clear()
        registeredExtractors.clear()
    }
}
