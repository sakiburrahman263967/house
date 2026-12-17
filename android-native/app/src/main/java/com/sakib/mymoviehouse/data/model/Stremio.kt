package com.sakib.mymoviehouse.data.model

import androidx.compose.runtime.Immutable
import com.google.gson.annotations.SerializedName
import com.sakib.mymoviehouse.util.MediaImageUrl

/** GET /api/home single response. */
@Immutable
data class HomeResponse(
    val catalogs: List<Catalog> = emptyList(),
    val rows: List<Catalog> = emptyList(),
)

@Immutable
data class CatalogExtra(
    val name: String = "",
    val isRequired: Boolean? = null,
    val options: List<String>? = null,
)

@Immutable
data class Catalog(
    @SerializedName("addonId") val addonId: String? = null,
    @SerializedName("addonName") val addonName: String? = null,
    @SerializedName("groupName") val groupName: String? = null,
    @SerializedName("repoName") val repoName: String? = null,
    @SerializedName("pluginName") val pluginName: String? = null,
    val sourceType: String? = null,
    val baseUrl: String? = null,
    val id: String = "",
    val type: String = "movie",
    val name: String = "",
    val items: List<Meta> = emptyList(),
    val genres: List<String> = emptyList(),
    val extraRequired: List<String> = emptyList(),
    val extra: List<CatalogExtra>? = null,
    val cacheMaxAge: Long? = null,
) {
    val catalogKey: String get() = "${addonId.orEmpty()}:$type:$id"

    val safeItems: List<Meta>
        get() = (items as? List<Meta>).orEmpty()

    val safeGenres: List<String>
        get() = (genres as? List<String>).orEmpty()

    val safeExtraRequired: List<String>
        get() = (extraRequired as? List<String>).orEmpty()

    val safeExtra: List<CatalogExtra>
        get() = (extra as? List<CatalogExtra>).orEmpty()

    val isSearchRequired: Boolean
        get() = safeExtraRequired.any { it.equals("search", ignoreCase = true) } ||
            safeExtra.any { it.name.equals("search", ignoreCase = true) && it.isRequired == true }

    /** Catalogs with ANY required extra (search OR e.g. genre) are not home-eligible. */
    val hasRequiredExtra: Boolean
        get() = safeExtraRequired.isNotEmpty() || safeExtra.any { it.isRequired == true }

    val supportsSearch: Boolean
        get() = safeExtraRequired.any { it.equals("search", ignoreCase = true) } ||
            safeExtra.any { it.name.equals("search", ignoreCase = true) } ||
            id.contains("search", ignoreCase = true)

    val isAdult: Boolean
        get() {
            val addonLower = "${addonId.orEmpty()} ${addonName.orEmpty()} ${groupName.orEmpty()}".lowercase()
            // "Adult Swim" is a mainstream animation block, not adult content:
            // strip it before keyword matching so the "adult" keyword does not
            // misclassify tv_adult_swim catalogs (AdultClassificationTest).
            val catIdLower = id.lowercase().replace("adult_swim", "").replace("adult swim", "")
            val adultProviderKeywords = listOf(
                "cxxx", "porn", "xvideo", "xnxx", "jav", "superjav",
                "hentai", "cam4", "ptube", "eporner", "xhamster", "perverzija",
                "actionview", "desisins", "film1k", "aznude", "faphouse", "adulttime", "javguru", "erotic", "nsfw", "adult", "xxx"
            )
            val isProviderAdult = adultProviderKeywords.any { addonLower.contains(it) || catIdLower.contains(it) }
            val hasAdultGenre = safeGenres.any { it.equals("Adult", true) || it.equals("XXX", true) || it.equals("18+", true) || it.equals("NSFW", true) || it.equals("Erotica", true) }
            val hasAdultExtra = safeExtra.any { e -> e.options.orEmpty().any { o -> o.equals("Adult", true) || o.equals("18+", true) || o.equals("XXX", true) } }
            return isProviderAdult || hasAdultGenre || hasAdultExtra
        }
}

/** Stremio / CloudStream meta item (movie or series). */
@Immutable
data class Meta(
    val id: String = "",
    val tmdbId: Int? = null,
    @SerializedName("imdb_id") val imdbId: String? = null,
    val type: String = "movie",
    val name: String? = null,
    val title: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val backdrop: String? = null,
    val description: String? = null,
    val year: String? = null,
    val releaseInfo: String? = null,
    val runtime: String? = null,
    @SerializedName("imdbRating") val imdbRating: String? = null,
    val rating: String? = null,
    val genres: List<String> = emptyList(),
    val cast: List<CastMember> = emptyList(),
    val director: List<String> = emptyList(),
    val videos: List<Video> = emptyList(),
    val seasons: List<Season> = emptyList(),
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val character: String? = null,
    val isDocumentary: Boolean? = null,
    val href: String? = null,
    val embed: String? = null,
    val addonId: String? = null,
    val addonName: String? = null,
    val trailers: List<TrailerSource> = emptyList(),
    @SerializedName("original_name") val originalName: String? = null,
    @SerializedName("original_title") val originalTitle: String? = null,
    @SerializedName("image") val image: String? = null,
    @SerializedName("poster_path") val posterPath: String? = null,
    @SerializedName("backdrop_path") val backdropPath: String? = null,
) {
    val validTitleOrNull: String?
        get() = listOf(name, title, originalName, originalTitle)
            .firstNotNullOfOrNull { raw ->
                raw?.trim()?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
            }

    val displayTitle: String
        get() = validTitleOrNull ?: "Untitled"

    val displayYear: String
        get() = year?.takeIf { it.isNotBlank() } ?: releaseInfo?.takeIf { it.isNotBlank() } ?: ""

    val displayRating: String?
        get() = imdbRating?.takeIf { it.isNotBlank() } ?: rating?.takeIf { it.isNotBlank() }

    val safeGenres: List<String> get() = (genres as? List<String>).orEmpty()
    val safeCast: List<CastMember> get() = (cast as? List<CastMember>).orEmpty()
    val safeDirector: List<String> get() = (director as? List<String>).orEmpty()
    val safeVideos: List<Video> get() = (videos as? List<Video>).orEmpty()
    val safeSeasons: List<Season> get() = (seasons as? List<Season>).orEmpty()
    val safeTrailers: List<TrailerSource> get() = (trailers as? List<TrailerSource>).orEmpty()

    val bestPoster: String?
        get() = listOf(poster, image, posterPath).firstNotNullOfOrNull { MediaImageUrl.normalizePoster(it) }
            ?: listOf(background, backdrop, backdropPath).firstNotNullOfOrNull { MediaImageUrl.normalizeBackdrop(it) }

    val bestBackdrop: String?
        get() = listOf(background, backdrop, backdropPath).firstNotNullOfOrNull { MediaImageUrl.normalizeBackdrop(it) }
            ?: listOf(poster, image, posterPath).firstNotNullOfOrNull { MediaImageUrl.normalizePoster(it) }

    fun withNormalizedFallbackFields(): Meta {
        val resolvedTitle = validTitleOrNull
        val resolvedPoster = listOf(poster, image, posterPath)
            .firstNotNullOfOrNull { MediaImageUrl.normalizePoster(it) }
            ?: bestBackdrop
        val resolvedBackdrop = listOf(background, backdrop, backdropPath)
            .firstNotNullOfOrNull { MediaImageUrl.normalizeBackdrop(it) }
        val normalizedCast = safeCast.map { member ->
            val cleanPhoto = member.bestPhoto
            if (cleanPhoto == member.photo) member else member.copy(photo = cleanPhoto)
        }
        return copy(
            name = resolvedTitle ?: name,
            title = title?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) } ?: resolvedTitle ?: title,
            poster = resolvedPoster,
            background = resolvedBackdrop,
            cast = normalizedCast,
        )
    }
}

internal fun normalizeMetaImageUrl(raw: String?): String? =
    MediaImageUrl.normalizePoster(raw)

@Immutable
data class TrailerSource(
    val source: String? = null,
    val type: String? = null,
    val ytId: String? = null,
    val url: String? = null,
)

@Immutable
data class CastMember(
    val name: String = "",
    val character: String? = null,
    val photo: String? = null,
) {
    val bestPhoto: String?
        get() = MediaImageUrl.normalizeCastPhoto(photo)
}

/**
 * Merges two cast lists by case-insensitive actor name, preserving [primary] order while
 * enriching missing photos and character names from [secondary].
 */
fun mergeCastLists(primary: List<CastMember>, secondary: List<CastMember>): List<CastMember> {
    fun keyOf(member: CastMember): String = member.name.trim().lowercase()
    fun clean(member: CastMember): CastMember {
        val p = member.bestPhoto
        val c = member.character?.trim()?.takeIf { it.isNotEmpty() }
        return member.copy(name = member.name.trim(), character = c, photo = p)
    }

    val cleanSecondary = secondary.filter { it.name.isNotBlank() }.map(::clean)
    val secondaryByKey = LinkedHashMap<String, CastMember>(cleanSecondary.size)
    for (member in cleanSecondary) {
        val key = keyOf(member)
        val existing = secondaryByKey[key]
        secondaryByKey[key] = if (existing == null) {
            member
        } else {
            existing.copy(
                character = existing.character ?: member.character,
                photo = existing.photo ?: member.photo,
            )
        }
    }

    if (primary.isEmpty()) return secondaryByKey.values.toList()

    val result = ArrayList<CastMember>(primary.size + secondaryByKey.size)
    val seen = HashSet<String>(primary.size + secondaryByKey.size)
    for (raw in primary) {
        if (raw.name.isBlank()) continue
        val member = clean(raw)
        val key = keyOf(member)
        if (!seen.add(key)) continue
        val extra = secondaryByKey[key]
        result.add(
            if (extra == null) member else member.copy(
                character = member.character ?: extra.character,
                photo = member.photo ?: extra.photo,
            )
        )
    }
    for ((key, member) in secondaryByKey) {
        if (seen.add(key)) {
            result.add(member)
        }
    }
    return result
}

@Immutable
data class Video(
    val id: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val number: Int? = null,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    val thumbnail: String? = null,
    val released: String? = null,
)

@Immutable
data class Season(
    val seasonNumber: Int = 1,
    val name: String? = null,
    val episodeCount: Int = 0,
    val poster: String? = null,
    val airDate: String? = null,
)

@Immutable
data class Episode(
    val id: String = "",
    val episodeNumber: Int = 1,
    val seasonNumber: Int = 1,
    val name: String = "",
    val overview: String = "",
    val stillPath: String? = null,
    val airDate: String = "",
    val runtime: Int? = null,
)

data class SeasonEpisodesResponse(
    val episodes: List<Episode> = emptyList(),
)

@Immutable
data class SubtitleTrack(
    val id: String = "",
    val url: String = "",
    val lang: String = "en",
    val name: String = "Subtitle",
    val addonId: String? = null,
    val addonName: String? = null,
)

/** Stremio / Custom FTP / Emby / CloudStream / BDIX stream returned by /api/streams. */
@Immutable
data class Stream(
    val name: String? = null,
    val title: String? = null,
    val description: String? = null,
    val url: String? = null,
    val rawUrl: String? = null,
    @SerializedName("externalUrl") val externalUrl: String? = null,
    val infoHash: String? = null,
    val isTorrent: Boolean? = null,
    val isLive: Boolean? = null,
    val poster: String? = null,
    val quality: String? = null,
    val size: String? = null,
    val sound: String? = null,
    val language: String? = null,
    val audioLangs: List<String> = emptyList(),
    val isDual: Boolean = false,
    val isMulti: Boolean = false,
    val isDubbed: Boolean = false,
    val serverName: String? = null,
    val codec: String? = null,
    val latencyMs: Long = 0L,
    @SerializedName("addonName") val addonName: String? = null,
    @SerializedName("addonId") val addonId: String? = null,
    val ytId: String? = null,
    val fileIdx: Int? = null,
    val behaviorHints: BehaviorHints? = null,
    @Transient val fromStaleCache: Boolean = false,
) {
    fun videoSizeBytes(): Long {
        val hintSize = behaviorHints?.videoSize
        if (hintSize != null && hintSize > 0L) return hintSize
        val text = listOfNotNull(size, description, title, name, behaviorHints?.filename)
            .joinToString(" ")
            .replace(Regex("~?[\\d.]+\\s*[KMGT]?bps", RegexOption.IGNORE_CASE), "")
        val match = Regex("(\\d+(?:\\.\\d+)?)\\s*(GB|GiB|MB|MiB|KB|KiB)\\b", RegexOption.IGNORE_CASE).find(text)
            ?: return 0L
        val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val unit = match.groupValues[2].uppercase(java.util.Locale.US)
        return when {
            unit.startsWith("G") -> (num * 1024.0 * 1024.0 * 1024.0).toLong()
            unit.startsWith("M") -> (num * 1024.0 * 1024.0).toLong()
            unit.startsWith("K") -> (num * 1024.0).toLong()
            else -> 0L
        }
    }
}

@Immutable
data class BehaviorHints(
    val notWebReady: Boolean? = null,
    val filename: String? = null,
    val videoSize: Long? = null,
    val bingeGroup: String? = null,
    val audioCodec: String? = null,
    val audio: String? = null,
    val audioCodecName: String? = null,
    val proxyHeaders: ProxyHeaders? = null,
)

@Immutable
data class ProxyHeaders(val request: Map<String, String>? = null)

@Immutable
data class StreamsResponse(val streams: List<Stream> = emptyList())

data class AddonScanStatus(
    val id: String,
    val name: String,
    val status: String, // "loading", "ok", "empty", "error"
    val count: Int = 0,
    val latencyMs: Long = 0L,
    val error: String? = null,
)

@Immutable
data class ProviderResourceItem(
    val id: String,
    val name: String,
    val category: String, // "stremio", "bdix", "cloudstream", "direct"
    val groupName: String,
    val description: String = "",
    val language: String? = null,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val repoId: String? = null,
    val pluginKey: String? = null,
    val cs3Url: String? = null,
)

// ─── Health & App Config ───
data class HealthResponse(
    val status: String = "",
    val supabase: Boolean = false,
)

data class AppConfig(
    val addons: List<AddonInfo> = emptyList(),
    val homeCatalogSections: List<String> = emptyList(),
)

data class SaveConfigResponse(
    val success: Boolean = false,
    val config: AppConfig? = null,
    val error: String? = null,
)

// ─── Stremio Addons ───
data class AddonInfo(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val description: String? = null,
    val logo: String? = null,
)

data class AddAddonRequest(
    val url: String,
    val name: String? = null,
)

data class AddonHealthItem(
    val id: String = "",
    val name: String = "",
    val status: String = "unknown",
    val latency: Long? = null,
    val error: String? = null,
    val enabled: Boolean = true,
)

data class AddonsHealthResponse(
    val health: List<AddonHealthItem> = emptyList(),
)

data class BasicSuccessResponse(
    val success: Boolean = false,
    val error: String? = null,
)

// ─── On-device Stremio & FTP Direct Clients ───
data class AddonConfig(
    val id: String = "",
    val name: String = "",
    val manifestUrl: String = "",
    val enabled: Boolean = true,
    val builtin: Boolean = false,
)

data class AddonManifest(
    val id: String? = null,
    val name: String? = null,
    val version: String? = null,
    val description: String? = null,
    val logo: String? = null,
    val types: List<String> = emptyList(),
    val idPrefixes: List<String> = emptyList(),
    val resources: List<Any>? = null,
    val catalogs: List<Catalog> = emptyList(),
    val cacheMaxAge: Long? = null,
) {
    val safeTypes: List<String>
        get() = (types as? List<String>).orEmpty()

    val safeIdPrefixes: List<String>
        get() = (idPrefixes as? List<String>).orEmpty()

    val safeCatalogs: List<Catalog>
        get() = (catalogs as? List<Catalog>).orEmpty()

    fun supportsResource(resourceName: String): Boolean {
        val raw = resources ?: return true
        if (raw.isEmpty()) return false
        return raw.any { entry ->
            when (entry) {
                is String -> entry.equals(resourceName, ignoreCase = true)
                is Map<*, *> -> entry["name"]?.toString()?.equals(resourceName, ignoreCase = true) == true
                else -> false
            }
        }
    }

    fun typesForResource(resourceName: String): List<String> {
        val raw = resources ?: return safeTypes
        for (entry in raw) {
            if (entry is Map<*, *> && entry["name"]?.toString()?.equals(resourceName, ignoreCase = true) == true) {
                val perRes = (entry["types"] as? List<*>)
                    ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                    .orEmpty()
                if (perRes.isNotEmpty()) return perRes
            }
        }
        return safeTypes
    }

    fun idPrefixesForResource(resourceName: String): List<String> {
        val raw = resources ?: return safeIdPrefixes
        for (entry in raw) {
            if (entry is Map<*, *> && entry["name"]?.toString()?.equals(resourceName, ignoreCase = true) == true) {
                val perRes = (entry["idPrefixes"] as? List<*>)
                    ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                    .orEmpty()
                if (perRes.isNotEmpty()) return perRes
            }
        }
        return safeIdPrefixes
    }
}

data class CatalogResponse(
    val metas: List<Meta> = emptyList(),
    val cacheMaxAge: Long? = null,
)

data class MetaResponse(
    val meta: Meta? = null,
)

enum class StreamSourceType {
    STREMIO_ADDON,
    CUSTOM_FTP,
    EMBY_SERVER,
    BDIX_FTP,
    DIRECT_PROVIDER,
}

data class EmbyServerConfig(
    val id: String = "",
    val name: String = "",
    val serverUrl: String = "",
    val apiKey: String = "",
    val username: String = "",
    val password: String = "",
    val enabled: Boolean = true,
    val builtin: Boolean = false,
)

data class PlayableStream(
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val preferMpv: Boolean = false,
    val isHls: Boolean = false,
    val serverLabel: String = "",
    val qualityBadge: String = "HD",
    val sizeBadge: String? = null,
    val audioBadge: String? = null,
    val detailsLine: String = "",
    val sourceType: StreamSourceType = StreamSourceType.STREMIO_ADDON,
)

// ─── CloudStream Repositories & Plugins ───
data class CloudStreamPlugin(
    val internalName: String? = null,
    val name: String = "",
    val url: String? = null,
    val iconUrl: String? = null,
    val language: String? = null,
    val tvTypes: List<String> = emptyList(),
    val enabled: Boolean = true,
    val version: Int = 0,
    val apiVersion: Int = 1,
    val status: Int = 1,
    val authors: List<String> = emptyList(),
    val fileSize: Long? = null,
    val fileHash: String? = null,
    val description: String? = null,
) {
    val pluginKey: String get() = internalName?.takeIf { it.isNotBlank() } ?: name
}

data class InstalledCs3PluginMeta(
    val pluginKey: String = "",
    val internalName: String? = null,
    val name: String = "",
    val version: Int = 0,
    val fileHash: String? = null,
    val filePath: String = "",
    val url: String? = null,
    val updatedAt: Long = 0L,
    val isLocal: Boolean = false,
)

data class CloudStreamRepo(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val rawUrl: String? = null,
    val description: String? = null,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val plugins: List<CloudStreamPlugin> = emptyList(),
)

data class CloudStreamReposResponse(
    val repos: List<CloudStreamRepo> = emptyList(),
    val masterEnabled: Boolean = true,
)

data class AddCloudStreamRepoRequest(val url: String)

data class CloudStreamActionResponse(
    val success: Boolean = false,
    val repo: CloudStreamRepo? = null,
    val repos: List<CloudStreamRepo>? = null,
    val masterEnabled: Boolean? = null,
    val enabled: Boolean? = null,
    val error: String? = null,
)

// ─── IPTV & Live TV ───
data class IptvPlaylist(
    val id: String = "",
    val name: String = "",
    val type: String = "m3u",
    val url: String? = null,
    val rawContent: String? = null,
    val serverUrl: String? = null,
    val username: String? = null,
    val password: String? = null,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
    val createdAt: String? = null,
    val adult: Boolean = false,
    val userRemoved: Boolean = false,
    val lastError: String? = null,
    val lastFetchedAt: Long = 0L,
    val usingSavedCopy: Boolean = false,
)

data class IptvPlaylistsResponse(
    val playlists: List<IptvPlaylist> = emptyList(),
    val success: Boolean = true,
    val error: String? = null,
)

data class AddIptvPlaylistRequest(
    val name: String,
    val type: String,
    val url: String? = null,
    val rawContent: String? = null,
    val serverUrl: String? = null,
    val username: String? = null,
    val password: String? = null,
    val adult: Boolean = false,
)

data class IptvChannel(
    val id: String = "",
    val name: String = "",
    val logo: String? = null,
    val group: String? = null,
    val category: String? = null,
    val rawGroup: String? = null,
    val url: String = "",
    val playlistName: String? = null,
    val isLive: Boolean = true,
    val headers: Map<String, String> = emptyMap(),
    val adult: Boolean = false,
    val playlistId: String = "",
)

data class IptvChannelsResponse(
    val total: Int = 0,
    val channels: List<IptvChannel> = emptyList(),
    val categories: List<String> = emptyList(),
    val playlistStatuses: List<IptvPlaylist> = emptyList(),
)

data class IptvCategoriesResponse(
    val categories: List<String> = emptyList(),
)

data class IptvRefreshResponse(
    val success: Boolean = false,
    val count: Int = 0,
    val playlists: List<IptvPlaylist> = emptyList(),
)

// ─── Actor Credits & Similar ───
@Immutable
data class PersonInfo(
    val id: Int? = null,
    val name: String = "",
    val photo: String? = null,
    val biography: String? = null,
    val birthday: String? = null,
    val placeOfBirth: String? = null,
    val knownFor: String? = null,
)

@Immutable
data class PersonCreditsResponse(
    val person: PersonInfo? = null,
    val cast: List<Meta> = emptyList(),
)

@Immutable
data class SimilarResponse(
    val results: List<Meta> = emptyList(),
)

// ─── Local Watch Progress ───
@Immutable
data class WatchProgress(
    val id: String = "",
    val type: String = "movie",
    val title: String = "",
    val poster: String? = null,
    val backdrop: String? = null,
    val streamUrl: String = "",
    val rawUrl: String = "",
    val preferMpv: Boolean = false,
    val headersJson: String = "",
    val episodeLabel: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
)

// ─── AZNude Full Movie & Actress Hub Models ───
@Immutable
data class AzNudeVideoClip(
    val id: String = "",
    val title: String = "",
    val pageUrl: String = "",
    val thumbUrl: String = "",
    val duration: String? = null,
    val movieTitle: String? = null,
    val movieUrl: String? = null,
    val celebName: String? = null,
    val celebUrl: String? = null,
    val country: String? = null,
    val isNew: Boolean = false,
)

@Immutable
data class AzNudeImageItem(
    val fullUrl: String = "",
    val thumbUrl: String = "",
    val title: String = "",
    val movieTitle: String? = null,
    val movieUrl: String? = null,
    val celebName: String? = null,
    val celebUrl: String? = null,
)

@Immutable
data class AzNudeCelebRef(
    val name: String = "",
    val role: String? = null,
    val url: String = "",
    val photoUrl: String? = null,
)

@Immutable
data class AzNudeMovieGroup(
    val title: String = "",
    val year: String? = null,
    val targetUrl: String? = null,
    val subLabel: String? = null,
    val videos: List<AzNudeVideoClip> = emptyList(),
    val images: List<AzNudeImageItem> = emptyList(),
)

@Immutable
data class AzNudePageDetail(
    val kind: String = "movie", // "movie" | "celeb" | "video"
    val pageUrl: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val posterUrl: String? = null,
    val actresses: List<AzNudeCelebRef> = emptyList(),
    val parentMovieUrl: String? = null,
    val parentMovieTitle: String? = null,
    val groups: List<AzNudeMovieGroup> = emptyList(),
    val allVideos: List<AzNudeVideoClip> = emptyList(),
    val allImages: List<AzNudeImageItem> = emptyList(),
)

// ─── Presets (1:1 parity with React frontend — 48 platforms + custom) ───
@Immutable
data class PlatformPreset(
    val id: String,
    val name: String,
    val category: String,
    val accentHex: Long,
    val badge: String,
    val isCustom: Boolean = false,
)

val PRESET_STREAMING_PLATFORMS = listOf(
    // Global (9)
    PlatformPreset("netflix", "Netflix", "global", 0xFFE50914, "Global #1"),
    PlatformPreset("prime", "Amazon Prime Video", "global", 0xFF00A8E1, "Originals"),
    PlatformPreset("hbo", "HBO Max", "global", 0xFF9933FF, "Blockbusters"),
    PlatformPreset("disney", "Disney+", "global", 0xFF113CCF, "Marvel & Pixar"),
    PlatformPreset("apple", "Apple TV+", "global", 0xFFFFFFFF, "4K HDR"),
    PlatformPreset("paramount", "Paramount+", "global", 0xFF0064FF, "Premieres"),
    PlatformPreset("hulu", "Hulu", "global", 0xFF1CE783, "Live & Shows"),
    PlatformPreset("peacock", "Peacock", "global", 0xFF14B8A6, "NBC Universal"),
    PlatformPreset("ytpremium", "YouTube Premium", "global", 0xFFFF0000, "Ad-Free"),
    // India (10)
    PlatformPreset("jiohotstar", "JioHotstar", "india", 0xFFF59E0B, "Hotstar + Jio"),
    PlatformPreset("sonyliv", "SonyLIV", "india", 0xFF1877F2, "Premium"),
    PlatformPreset("zee5", "ZEE5", "india", 0xFF8230C6, "Desi Originals"),
    PlatformPreset("hoichoi-in", "Hoichoi (Bengali)", "india", 0xFFFFB800, "Bengali"),
    PlatformPreset("aha", "aha (Telugu/South)", "india", 0xFFFF5C00, "100% Telugu"),
    PlatformPreset("sunnxt", "Sun NXT", "india", 0xFFFF9900, "Tamil/South"),
    PlatformPreset("mxplayer", "MX Player", "india", 0xFF2175D9, "Free Web"),
    PlatformPreset("lionsgate", "Lionsgate Play", "india", 0xFFCBA135, "Hollywood"),
    PlatformPreset("manorama", "ManoramaMAX", "india", 0xFFE60000, "Malayalam"),
    PlatformPreset("erosnow", "Eros Now", "india", 0xFFEA005A, "Bollywood"),
    // Bangladesh (9)
    PlatformPreset("hoichoi-bd", "Hoichoi BD", "bd", 0xFFFFB800, "বাংলা ওয়েব"),
    PlatformPreset("chorki", "Chorki", "bd", 0xFFDC2626, "ফিল্মি ফান"),
    PlatformPreset("bongobd", "Bongo BD", "bd", 0xFFEF4444, "সবাই দেখো"),
    PlatformPreset("bioscope", "Bioscope", "bd", 0xFF059669, "GP Live"),
    PlatformPreset("toffee", "Toffee", "bd", 0xFFEA580C, "লাইভ টিভি"),
    PlatformPreset("binge", "Binge", "bd", 0xFF9333EA, "অরিজিনালস"),
    PlatformPreset("iscreen", "iScreen", "bd", 0xFF0284C7, "ইমপ্রেস"),
    PlatformPreset("deeptoplay", "DeeptoPlay", "bd", 0xFFE11D48, "দীপ্ত টিভি"),
    PlatformPreset("cinematic", "Cinematic", "bd", 0xFFCA8A04, "লাইভ টেক"),
    // Pakistan (10)
    PlatformPreset("netflix-pk", "Netflix Pakistan", "pk", 0xFFE50914, "Pakistan"),
    PlatformPreset("tamasha", "Tamasha", "pk", 0xFFE11D48, "Jazz Live"),
    PlatformPreset("tapmad", "Tapmad", "pk", 0xFF10B981, "Live Sports"),
    PlatformPreset("urduflix", "UrduFlix", "pk", 0xFF2563EB, "Urdu Originals"),
    PlatformPreset("mjunoon", "Mjunoon.tv", "pk", 0xFF7C3AED, "Live HD"),
    PlatformPreset("shoq", "SHOQ", "pk", 0xFF0D9488, "PTCL"),
    PlatformPreset("vidly", "Vidly.tv", "pk", 0xFFF43F5E, "Cinema"),
    PlatformPreset("aryzap", "ARY ZAP", "pk", 0xFFD97706, "ARY Network"),
    PlatformPreset("harpalgeo", "Harpal Geo", "pk", 0xFF1D4ED8, "Geo Drama"),
    PlatformPreset("iflix", "iflix", "pk", 0xFFEF4444, "Movies"),
    // Adult 18+ (15)
    PlatformPreset("ullu", "Ullu", "adult", 0xFFE11D48, "18+ Originals"),
    PlatformPreset("altt", "ALTT (ALTBalaji)", "adult", 0xFFDC2626, "18+ Thriller"),
    PlatformPreset("vivamax", "Vivamax", "adult", 0xFFEA580C, "18+ Asian"),
    PlatformPreset("kooku", "Kooku", "adult", 0xFFC026D3, "18+ Web"),
    PlatformPreset("desiflix", "Desiflix", "adult", 0xFFDB2777, "18+ Desi"),
    PlatformPreset("neonxvip", "NeonX VIP", "adult", 0xFF7C3AED, "18+ VIP"),
    PlatformPreset("moodx", "MoodX", "adult", 0xFFBE123C, "18+ Mood"),
    PlatformPreset("hotxvip", "HotX VIP", "adult", 0xFFB91C1C, "18+ Hot"),
    PlatformPreset("hulchul", "Hulchul", "adult", 0xFFD97706, "18+ Sensual"),
    PlatformPreset("primeflix", "Prime Flix", "adult", 0xFF0891B2, "18+ Drama"),
    PlatformPreset("nueflicks", "NueFlicks", "adult", 0xFF059669, "18+ Rom"),
    PlatformPreset("boomex", "Boomex", "adult", 0xFFDB2777, "18+ Boom"),
    PlatformPreset("showx", "ShowX", "adult", 0xFF4F46E5, "18+ Special"),
    PlatformPreset("faphouse", "FapHouse", "adult", 0xFF991B1B, "Adult"),
    PlatformPreset("adulttime", "Adult Time", "adult", 0xFF581C87, "Adult"),
)

@Immutable
data class AddonPreset(
    val id: String,
    val name: String,
    val description: String,
    val url: String,
    val badge: String,
)

val PRESET_ADDONS = listOf(
    AddonPreset(
        id = "torrentio-preset",
        name = "Torrentio Multi-Streams",
        description = "Premier multi-source scraper: 4K, 1080p, 720p resources for movies & series.",
        url = "https://torrentio.strem.fun/manifest.json",
        badge = "Multi-Quality",
    ),
    AddonPreset(
        id = "cyberflix-preset",
        name = "CyberFlix Catalog",
        description = "Streaming catalogs across Netflix, Disney+, Apple TV+ & Prime.",
        url = "https://cyberflix.elfhosted.com/manifest.json",
        badge = "Catalogs",
    ),
    AddonPreset(
        id = "kitsu-preset",
        name = "Anime Kitsu",
        description = "Comprehensive Anime catalog from Kitsu.io with trending & seasonal releases.",
        url = "https://anime-kitsu.strem.fun/manifest.json",
        badge = "Anime",
    ),
    AddonPreset(
        id = "mediafusion-preset",
        name = "MediaFusion | ElfHosted",
        description = "Multi-source streams including live TV, movies, sports & regional catalogs.",
        url = "https://mediafusion.elfhosted.com/manifest.json",
        badge = "Multi-Source",
    ),
)

@Immutable
data class CloudStreamPreset(
    val name: String,
    val description: String,
    val url: String,
    val badge: String,
)

val PRESET_CLOUDSTREAM_REPOS = listOf(
    CloudStreamPreset(
        name = "Redowan's CloudStream (BDIX & South Asia)",
        description = "DhakaFlix, ICC FTP, MoviesFlix, EmwBD, Mp4Moviez, 9kMovies & fast BDIX mirrors.",
        url = "https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json",
        badge = "BDIX & Bangla",
    ),
    CloudStreamPreset(
        name = "Phisher CloudStream Extensions",
        description = "86 extensions: HDHub4u, UHDmovies, Desicinemas, ShowBox, SuperStream, BanglaPlex, Anime.",
        url = "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json",
        badge = "86 Plugins",
    ),
    CloudStreamPreset(
        name = "CXXX Adult Repository",
        description = "AzNude, SxyPrn, Eporner, HQPorner, SpankBang, PornOne & 70+ adult providers.",
        url = "https://raw.githubusercontent.com/phisher98/CXXX/builds/CXXX.json",
        badge = "Adult 18+",
    ),
    CloudStreamPreset(
        name = "GizliKeyif Repository",
        description = "Film1K, AZNude, AllClassicPorn, FapGoat, WatchPorn & adult streaming providers.",
        url = "https://raw.githubusercontent.com/Kraptor123/Cs-GizliKeyif/builds/repo.json",
        badge = "Film1K & Adult",
    ),
    CloudStreamPreset(
        name = "re-3arabi (Arabic Extensions)",
        description = "Egydead, CimaClub, FaselHD, Akwam, Shabakaty Cinemana & Arabic streaming providers.",
        url = "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo.json",
        badge = "Arabic",
    ),
    CloudStreamPreset(
        name = "Kekik-cloudstream (Turkish)",
        description = "Turkish movies, series, and anime providers from KekikAkademi repository.",
        url = "https://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json",
        badge = "Turkish",
    ),
)
