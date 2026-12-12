package com.sakib.mymoviehouse.data.local

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.EmbyServerConfig
import com.sakib.mymoviehouse.data.model.InstalledCs3PluginMeta
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class StoredMovieBoxSession(
    val token: String,
    val userId: String? = null,
    val expiresAt: Long? = null,
    val createdAt: Long = 0L,
)

/**
 * 100% on-device SharedPreferences store for Stremio addons, Custom FTP servers,
 * Emby servers (with X-Emby-Token), CloudStream repositories, and IPTV playlists/channels.
 * Automatically included in Android Auto Backup (android:allowBackup="true").
 */
object LocalSourcesStore {

    private const val PREFS_NAME = "mmh_standalone_prefs"
    private const val KEY_ADDONS = "stremio_addons_v1"
    private const val KEY_FTP_SERVERS = "custom_ftp_servers_v1"
    private const val KEY_EMBY_SERVERS = "emby_servers_v1"
    private const val KEY_CS_REPOS = "cloudstream_repos_v1"
    private const val KEY_CS_MASTER = "cloudstream_master_v1"
    private const val KEY_CS_PLUGIN_META = "cloudstream_plugin_meta_v1"
    private const val KEY_CS_VOTED_PLUGINS = "cloudstream_voted_plugins_v1"
    private const val KEY_CS_JSDELIVR_MIRROR = "cloudstream_jsdelivr_mirror_v1"
    private const val KEY_IPTV_PLAYLISTS = "iptv_playlists_v1"
    private const val KEY_IPTV_CHANNELS = "iptv_channels_cache_v1"
    private const val KEY_IPTV_CHANNELS_BY_PL = "iptv_channels_by_playlist_v1"
    private const val KEY_IPTV_REMOVED_BUILTINS = "iptv_removed_builtins_v1"
    private const val KEY_DIRECT_SOURCES = "direct_providers_enabled_v1"
    private const val KEY_MB_SESSION = "moviebox_session_v1"

    private const val KEY_YOUTUBIO_MIGRATED = "youtubio_builtin_migrated_v2"
    private const val KEY_YOUTUBIO_MIGRATED_V3 = "youtubio_builtin_enabled_v3"
    private const val KEY_BUILTIN_ADDONS_V4 = "builtin_addons_user_v4"
    private const val KEY_CS_REPOS_MIGRATED_V3 = "cs_repos_cxxx_migrated_v3"
    private const val KEY_CS_REPOS_MIGRATED_V4 = "cs_repos_re3arabi_kekik_migrated_v4"
    const val YOUTUBIO_MANIFEST_URL = "https://youtubio.elfhosted.com/%7B%7D/manifest.json"

    val DEFAULT_ADDONS = listOf(
        AddonConfig(
            id = "cinemeta",
            name = "Cinemeta",
            manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "youtubio",
            name = "YouTubio",
            manifestUrl = YOUTUBIO_MANIFEST_URL,
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "xperience",
            name = "Xperience",
            manifestUrl = "https://xperience-app.com/manifest/4ed12596-86d2-4815-a959-b3ed2666a137/eyJhbGciOiJIUzI1NiJ9.eyJwaWQiOiI0ZWQxMjU5Ni04NmQyLTQ4MTUtYTk1OS1iM2VkMjY2NmExMzciLCJraWQiOiJjODA3Y2RiMC1lMjNiLTRiNmEtOTMzNS0zYWM0ZjA2NmQyN2QiLCJzY29wZSI6Im1hbmlmZXN0Iiwic3ViIjoiOTlkZjhhZGItOTNmYS00N2Y1LThkOWEtODdhZjRkYWFmYjRlIiwiaWF0IjoxNzg4NzY3Njg3fQ.gbrzVerfvW4YF63BWHLPbfqsdeRxNyrh3S6-jwlnrb8/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "cstremio",
            name = "cstremio",
            manifestUrl = "https://cstremio.mehedihtanvir.me/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "hdhub",
            name = "HdHub",
            manifestUrl = "https://hdhub.thevolecitor.qzz.io/eyJ0b3Jib3giOiJ1bnNldCIsInF1YWxpdGllcyI6IjEwODBwLDcyMHAiLCJzb3J0IjoiZGVzYyIsImNhdGFsb2dzIjoiZmVhdHVyZWQscG9wdWxhciJ9/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "opensubtitles-v3",
            name = "OpenSubtitles v3",
            manifestUrl = "https://opensubtitles-v3.strem.io/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "roxxy-hentai",
            name = "Roxxy HUB - Hentai [CATALOG ONLY]",
            manifestUrl = "https://hub.roxxy-tech.com/hentai/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "roxxy-onlyfans",
            name = "Roxxy HUB - OnlyFans [CATALOG ONLY]",
            manifestUrl = "https://hub.roxxy-tech.com/onlyfans/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "porn-tube",
            name = "Porn Tube",
            manifestUrl = "https://ptube.ers.pw/eyJ0YlRva2VuIjoiIiwicmRUb2tlbiI6IiIsImVhc3luZXdzVXNlcm5hbWUiOiIiLCJlYXN5bmV3c1Bhc3N3b3JkIjoiIiwic2l0ZXMiOltdLCJyZXNvbHV0aW9ucyI6WyJIRCIsIkZ1bGxIRCJdLCJoaWRlVG9ycmVudHMiOmZhbHNlLCJzaG93T2xkQ2F0YWxvZyI6ZmFsc2UsInZyIjpmYWxzZSwidGltZXN0YW1wIjoxNzg2OTY5NzUwfQ==/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "onlyporn",
            name = "OnlyPorn",
            manifestUrl = "https://07b88951aaab-jaxxx-v2.baby-beamup.club/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "hs-sootio",
            name = "[HS+] Sootio",
            manifestUrl = "https://sooti.info/%7B%22DebridServices%22%3A%5B%7B%22provider%22%3A%22httpstreaming%22%2C%22http4khdhub%22%3Atrue%2C%22httpHDHub4u%22%3Atrue%2C%22httpUHDMovies%22%3Atrue%2C%22httpMoviesDrive%22%3Atrue%2C%22httpMKVCinemas%22%3Atrue%2C%22httpMalluMv%22%3Atrue%2C%22httpCineDoze%22%3Atrue%2C%22httpVixSrc%22%3Atrue%2C%22httpMoviesMod%22%3Atrue%2C%22httpMoviesLeech%22%3Atrue%2C%22httpAnimeFlix%22%3Atrue%2C%22http111477%22%3Afalse%2C%22httpXDMovies%22%3Afalse%2C%22httpPixeldrain%22%3Atrue%2C%22httpMkvBase%22%3Atrue%2C%22httpVadapav%22%3Afalse%2C%22enableProxy%22%3Afalse%2C%22proxyUrl%22%3A%22%22%2C%22proxyPassword%22%3A%22%22%7D%5D%2C%22Languages%22%3A%5B%5D%2C%22Resolutions%22%3A%5B%221080p%22%2C%22720p%22%2C%22480p%22%5D%2C%22Scrapers%22%3A%5B%221337x%22%2C%22knaben%22%2C%22torrents-csv%22%2C%22rarbg%22%2C%22extto%22%2C%22limetorrents%22%5D%2C%22IndexerScrapers%22%3A%5B%22stremthru%22%5D%2C%22ScrapersConfigured%22%3Atrue%2C%22minSize%22%3A0%2C%22maxSize%22%3A10%2C%22ShowCatalog%22%3Atrue%2C%22ProxyApplyAll%22%3Afalse%2C%22DebridProvider%22%3A%22httpstreaming%22%7D/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "webstreamrmbg",
            name = "WebStreamrMBG",
            manifestUrl = "https://87d6a6ef6b58-webstreamrmbg.baby-beamup.club/%7B%22multi%22%3A%22on%22%2C%22hi%22%3A%22on%22%2C%22excludeResolution_2160p%22%3A%22on%22%2C%22excludeResolution_1440p%22%3A%22on%22%7D/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "sootio",
            name = "sootio",
            manifestUrl = "https://sootio.elfhosted.com/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "scary-only",
            name = "Scary Only — Horror by Subgenre",
            manifestUrl = "https://addon.scary.network/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "bangla-streams",
            name = "Bangla",
            manifestUrl = "https://83e20802dcf1-indian-streams.baby-beamup.club/eyJjYXRhbG9ncyI6WyJibiIsImJuX3NlcmllcyIsIm90dF9yZWxlYXNlcyJdLCJpbmNsdWRlVGhlYXRyaWNhbCI6dHJ1ZX0=/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "gtsubs-translate",
            name = "translate",
            manifestUrl = "https://gtsubs.strem.top/bn/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "nova-streams",
            name = "Nova Streams",
            manifestUrl = "https://nova-streamz.vercel.app/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "subdl",
            name = "subdl",
            manifestUrl = "https://subdl.strem.top/ZjNHeHlnWlJmV19FRVNoNWYydlBpMTVjbkR5azdES0svQk4vaGlJbmNsdWRlLw/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "anysubs",
            name = "anysubs",
            manifestUrl = "https://www.anysubs.store/ea0e8762c8e39827/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "subsource",
            name = "subsource",
            manifestUrl = "https://subsource.strem.top/c2tfOWFiNzczMDc0OGZhOGQ0NDM4ZDg0Nzk0MTNlMTcwM2YxNTIzMzg4ODNkYjhjODg4NDU2ZmE0N2JkMzRmZjQxYi9iZW5nYWxpL2hpSW5jbHVkZS90eXBlOjAv/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "community-subtitles",
            name = "community-subtitles",
            manifestUrl = "https://stremio-community-subtitles.top/8hJQduNjNusU6-g0lK-NygkdXqS8O_ytmBjEoe987Ro/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "flixnest-free",
            name = "free",
            manifestUrl = "https://free.flixnest.app/eNqNUUluwzAM_IvOCZDIttD6K0VBMBJdC6EkV4vTBf171SxNmuTQkyAOZzCc-RRAKZHPFhnYzgQ0118CZA47MJxyJHQJPOVdiFvR51hoIWCIRJD0SA5FL-RKqpWScnlgLwfLmeJyCunnmRuxEGcpjZleQrSURP_0_AcZ0XtiONBvYOs1F0OApnAW_YCcqhXyuGGCdjuasWxOBo9Tg5bfXcg2-GvkJHs1vxvHf3YuwjI2ks5XpL29tvxO72hAmkLMx7utT7m2ANbUgAcLre6wC4q6N4WqUVE9tsN6Vk37oDqlpVw79VpzvlDL1hEMITqsXsRajrfwR_BUsSmG2RqKwEEj17UpkrPFHbzlGVxTIIUS9b60cyfi-esbJhnVYA/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "tb-adult",
            name = "tb",
            manifestUrl = "https://tpb-adult-addon.click/eyJtYXhSZXN1bHRzIjoyMCwibWluU2VlZGVycyI6MywicHJld2FybURlYnJpZCI6ZmFsc2UsInNlcGFyYXRlQ2F0ZWdvcmllcyI6dHJ1ZSwibWVkaWFGbG93UHJveHlVcmwiOiIiLCJtZWRpYUZsb3dBcGlQYXNzd29yZCI6IiIsImFkUmVkaXJlY3RvclVybCI6IiIsImVuYWJsZWRTb3J0cyI6WyJyZWNlbnQiXSwic291cmNlcyI6WyJwaXJhdGViYXkiLCJwb3JucmlwcyIsInN0cmlwY2hhdCJdLCJlbmFibGVkQ2F0YWxvZ3MiOlsieHh4Il0sImRpc2FibGVkQ2F0YWxvZ3MiOlsic2NfZ3V5cyIsInNjX3RyYW5zIiwic2NfdXNhIiwic2Nfc291dGhfYW1lcmljYSIsInNjX2V1cm9wZSJdLCJ0cGRiQ2F0ZWdvcmllcyI6WyJtaWxmIiwiYW5hbCIsInRlZW4iLCJsZXNiaWFuIiwidGhyZWVzb21lIiwiYmlnLXRpdHMiLCJjcmVhbXBpZSIsImludGVycmFjaWFsIiwicG92IiwiYmxvd2pvYiIsImFzaWFuIiwibGF0aW5hIiwiZWJvbnkiLCJtYXR1cmUiLCJnYW5nYmFuZyIsImRvdWJsZS1wZW5ldHJhdGlvbiIsImhhcmRjb3JlIiwiYmlnLWFzcyIsInB1YmxpYyIsImNvc3BsYXkiLCJiZHNtIiwicm91Z2gtc2V4Iiwic3F1aXJ0aW5nIiwibWFzc2FnZSIsImZhY2lhbCIsIm9yZ3kiLCJidWtrYWtlIiwiZmVldCIsInJlZGhlYWQiLCJibG9uZGUiLCJwZXRpdGUiLCJiYnciLCJ0YXR0b28iLCJzdGVwZmFtaWx5IiwiY3Vja29sZCIsInZveWV1ciIsImhhbmRqb2IiLCJkZWVwdGhyb2F0IiwiZmlzdGluZyIsInBpc3NpbmciXSwic3Rhc2hkYkNhdGVnb3JpZXMiOltdfQ/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "hoichoi-omni",
            name = "hoichoi",
            manifestUrl = "https://5cfe2edf73d5-omnicatalogs.baby-beamup.club/US_en_poster-erdb-Tk-90bee9900584be79fd448b9ed6edb8b0655cff49b2fef145_ytr_hoc_aha_his_tbv_global/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "mediafusion-custom",
            name = "mediafusion",
            manifestUrl = "https://mediafusion.elfhosted.com/D-yFkQqGAVsnHY-NrTYHxryI9Nqow4hyXkamnPXZY2mB91t35v7T_ExMqePgEcG4VUaTzEfz-5ME-Ael0AGhF09CY2j2LgPrMkWDJJQscqqJ6qRFJ53RiD5sJhzL30bHDUiid0AAdznn7oYnfWHBGUyEz4eTOHL7lDhes-rVtQHSiRFc6Upk41xHvuHOGeTvxp6ZcpDtOpx3nWpc4ZYMMK7TtG01ActBXRNSIWgqq9hDAffEpDbcKzgxyBdn0T1n6zEWugXsLsKRq3X2dXSC9SDbVmLqNXN0HwCOKYVxgifqUVxB31q3TVc-1BGKS7EpkCrevF0sg2kTMiAVwlGJeOvZzKK_Syqo68_LxwCUJBKthaXnctImkSPTV91hAEvJIOZ09dTifA01FXCYLLExPsHUaqaqpI5tDzwIhFJXSJAllwo1tRRxckREcDYy5qy-iaH2g3Vg4k9JGQ4q4Y96TjcvRJ6C3dmhyuawaJd9N2XojINHGX07HK90BsbBOgKfKyBvikEyroQYtHd-0I8QCmY4WI2E6iNxtq3mbcaHkMl9_s2CdP4ZED4bQna0gmJqXrrvRQrEp3wiUDGaAzrVa_1xaLujoipL1MGoRTCqtOgZhHqAVlWmO_mx64RhNTYagEI97fYFz_va8e74v2wxUaAGAmIPllNJ1BvaDeuF-b5v0bBdfkpUhNG23Z5nxaFwCFsjUOJVJtGLXtpXb0tPuu4XrpWNPSolQUGP77T0_Jj-CKfaBi9zCrqXO1wE8SrA5toNf3Fzx108lqB3RxgUReqpbAVs0o5boMZ8AvVe4XHEurj6jWXSa-fvTHQ8NQPb_eE2REDGVq9K_uoLdt-vUcLEx07egtpzxLAxKoq3hNmX0XK_8YA-XhsKSYtjjhULVm6s4G_1dgmVvc9nolX13IjF2akLtyBKQgfzD8pcnCXzzYAEVWGMfBBNA7wmLIJlPiYCROe80W_Jepn9SG767t_3G5_AAMUx-3Py5PZxMy-EXvEk1XAZmxJn_NEnSxu1mk4hOdGrR7pSv5TwJgjaXaXw66U81PM4MnWC9wSdYNT56NV4GmPSokSV12wzgIkfe3qPz0IYe1N_tD6LEGRbK9wl3L8qbjJSx9SyAsGlVor8DvlxAWBwI-FNfJKTWm8bFPjEuTJp1rT8VBEoNGiluguMkukF190dRvrj-fDq-Z2Ac/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "flixnest-streams",
            name = "flixnest",
            manifestUrl = "https://flixnest.app/flix-streams/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "stremio-movierulz",
            name = "stremio",
            manifestUrl = "https://stremio-movierulz-taupe.vercel.app/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "nuvio-addon",
            name = "addon",
            manifestUrl = "https://nuvio-addon.tenies.site/abckdhfik-34585674/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "pengu-custom",
            name = "pengu",
            manifestUrl = "https://pengu.uk/%7B%22auth_token%22%3A%22aob9jrv4e3YEABGwmp1ouV0Fdmb9xwhsaU4tlW8KRLs%22%7D/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "aiostreams",
            name = "aiostreams",
            manifestUrl = "https://aiostreams.elfhosted.com/stremio/9f2db9f6-7559-4cc1-a2e7-2b84d344f6c4/eyJpIjoiSlFWMzZPcVRsMUFvWXFrNFo3QXdKUT09IiwiZSI6Ikx2Z3dDUGxycXN2UkVEWEtGaW5TRE92NldSRU15L1lsZHlmQnBJbUdqTlhWTzFwUVFqcno5N2Z3UWZvWUczelg2dUw0MzlSVitxM2l0aGZkaDY4dktBPT0iLCJ0IjoiYSJ9/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "eclipsia",
            name = "eclipsia",
            manifestUrl = "https://plugin.eclipsia.dpdns.org/6ozcvltn/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "bingecat-ai",
            name = "Bingecat AI Assistant - Moafew21",
            manifestUrl = "https://bingecat.com/stremio/87c86953-c73d-478e-90a9-c460d9c0de11/nuvio/manifest.json?bcv=761",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "aiometadata",
            name = "AIOMetadata",
            manifestUrl = "https://aiometadata.forthewizards.uk/stremio/29e95bbe-549e-4c82-aa81-8b462a79ee9f/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "dhakastremio",
            name = "dhakastremio",
            manifestUrl = "https://dhakastremio.mehedihtanvir.me/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "dstremio",
            name = "dstremio",
            manifestUrl = "https://dstremio.mehedihtanvir.me/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "pinoy-movies",
            name = "Pinoy Movies",
            manifestUrl = "https://peenoise.fkye.workers.dev/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "streaming-catalogs-plus",
            name = "Streaming Catalogs Plus",
            manifestUrl = "https://scplus.duckdns.org/c.3034714d0250f2022abc0c13a26d03cd2bdb8be6/manifest.json",
            enabled = true,
            builtin = true,
        ),
        AddonConfig(
            id = "streambdix",
            name = "StreamBDIX",
            manifestUrl = "http://127.0.0.1:7001/manifest.json",
            enabled = true,
            builtin = true,
        ),
    )

    private val gson = Gson()
    private var prefs: SharedPreferences? = null

    private val _addonsFlow = MutableStateFlow<List<AddonConfig>>(DEFAULT_ADDONS)
    val addonsFlow: StateFlow<List<AddonConfig>> = _addonsFlow.asStateFlow()

    private val _sourcesVersionFlow = MutableStateFlow(0L)
    val sourcesVersionFlow: StateFlow<Long> = _sourcesVersionFlow.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp

        // 1. YouTubio Migration (always ensure YouTubio URL + enabled on upgrade)
        if (!sp.getBoolean(KEY_YOUTUBIO_MIGRATED_V3, false)) {
            val current = getAddons().toMutableList()
            var changed = false
            var hasYoutubio = false
            for (i in current.indices) {
                val item = current[i]
                if (item.id.equals("youtubio", ignoreCase = true) ||
                    item.manifestUrl.contains("youtubio", ignoreCase = true)
                ) {
                    hasYoutubio = true
                    if (!item.enabled || !item.manifestUrl.equals(YOUTUBIO_MANIFEST_URL, ignoreCase = true)) {
                        current[i] = item.copy(
                            manifestUrl = YOUTUBIO_MANIFEST_URL,
                            builtin = true,
                            enabled = true,
                        )
                        changed = true
                    }
                }
            }
            if (!hasYoutubio) {
                val insertIdx = if (current.isNotEmpty() && current[0].id.equals("cinemeta", true)) 1 else 0
                current.add(
                    insertIdx,
                    AddonConfig(
                        id = "youtubio",
                        name = "YouTubio",
                        manifestUrl = YOUTUBIO_MANIFEST_URL,
                        enabled = true,
                        builtin = true,
                    )
                )
                changed = true
            }
            if (changed || !sp.contains(KEY_ADDONS)) {
                sp.edit()
                    .putString(KEY_ADDONS, gson.toJson(current))
                    .putBoolean(KEY_YOUTUBIO_MIGRATED, true)
                    .putBoolean(KEY_YOUTUBIO_MIGRATED_V3, true)
                    .apply()
            } else {
                sp.edit()
                    .putBoolean(KEY_YOUTUBIO_MIGRATED, true)
                    .putBoolean(KEY_YOUTUBIO_MIGRATED_V3, true)
                    .apply()
            }
        }

        // 2. Migration for user requested built-in addons
        if (!sp.getBoolean(KEY_BUILTIN_ADDONS_V4, false)) {
            val current = getAddons().toMutableList()
            var addedAny = false
            for (def in DEFAULT_ADDONS) {
                val already = current.any {
                    it.manifestUrl.equals(def.manifestUrl, ignoreCase = true) ||
                        it.id.equals(def.id, ignoreCase = true)
                }
                if (!already) {
                    current.add(def)
                    addedAny = true
                }
            }
            if (addedAny || !sp.contains(KEY_ADDONS)) {
                sp.edit().putString(KEY_ADDONS, gson.toJson(current)).putBoolean(KEY_BUILTIN_ADDONS_V4, true).apply()
            } else {
                sp.edit().putBoolean(KEY_BUILTIN_ADDONS_V4, true).apply()
            }
        }

        // 3. Migration for CXXX & GizliKeyif adult CloudStream repos
        if (!sp.getBoolean(KEY_CS_REPOS_MIGRATED_V3, false)) {
            val currentRepos = getCloudStreamRepos().toMutableList()
            var reposChanged = false
            for (defRepo in DEFAULT_CLOUDSTREAM_REPOS) {
                val exists = currentRepos.any { it.url.equals(defRepo.url, ignoreCase = true) || it.id.equals(defRepo.id, ignoreCase = true) }
                if (!exists) {
                    currentRepos.add(defRepo)
                    reposChanged = true
                }
            }
            if (reposChanged) {
                sp.edit().putString(KEY_CS_REPOS, gson.toJson(currentRepos)).putBoolean(KEY_CS_REPOS_MIGRATED_V3, true).apply()
            } else {
                sp.edit().putBoolean(KEY_CS_REPOS_MIGRATED_V3, true).apply()
            }
        }

        // 4. Migration for re-3arabi & Kekik-cloudstream repos + Redowan prioritization
        if (!sp.getBoolean(KEY_CS_REPOS_MIGRATED_V4, false)) {
            val rawRepos = getCloudStreamRepos().toMutableList()
            var reposChanged = false
            for (defRepo in DEFAULT_CLOUDSTREAM_REPOS) {
                val exists = rawRepos.any {
                    it.url.equals(defRepo.url, ignoreCase = true) ||
                        it.id.equals(defRepo.id, ignoreCase = true)
                }
                if (!exists) {
                    rawRepos.add(defRepo)
                    reposChanged = true
                }
            }
            val prioritized = prioritizeRepos(rawRepos)
            if (reposChanged || prioritized != rawRepos || !sp.contains(KEY_CS_REPOS)) {
                sp.edit().putString(KEY_CS_REPOS, gson.toJson(prioritized)).putBoolean(KEY_CS_REPOS_MIGRATED_V4, true).apply()
            } else {
                sp.edit().putBoolean(KEY_CS_REPOS_MIGRATED_V4, true).apply()
            }
        }

        _addonsFlow.value = getAddons()
        // Ensure default IPTV playlists are seeded once without overwriting user customization or deletions
        getIptvPlaylists()
        AppLogger.addon("LocalSourcesStore.init -> ${_addonsFlow.value.size} addons loaded")
    }

    // ─── Stremio Addons ───
    fun getAddons(): List<AddonConfig> {
        val sp = prefs ?: return DEFAULT_ADDONS
        if (!sp.contains(KEY_ADDONS)) return DEFAULT_ADDONS
        val raw = sp.getString(KEY_ADDONS, null) ?: return DEFAULT_ADDONS
        return try {
            val type = object : TypeToken<List<AddonConfig>>() {}.type
            gson.fromJson<List<AddonConfig>>(raw, type) ?: emptyList()
        } catch (_: Exception) {
            DEFAULT_ADDONS
        }
    }

    fun saveAddons(list: List<AddonConfig>) {
        val snapshot = list.toList()
        prefs?.edit()?.putString(KEY_ADDONS, gson.toJson(snapshot))?.apply()
        _addonsFlow.value = snapshot
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
        AppLogger.addon("addon list saved & emitted -> count=${snapshot.size}, enabled=${snapshot.count { it.enabled }}")
    }

    fun addAddon(name: String, manifestUrl: String): AddonConfig {
        val cleanUrl = normalizeManifestUrl(manifestUrl)
        val current = getAddons().toMutableList()
        val existingIdx = current.indexOfFirst { it.manifestUrl.equals(cleanUrl, ignoreCase = true) }
        if (existingIdx >= 0) {
            val existing = current[existingIdx]
            val updated = existing.copy(
                name = name.ifBlank { existing.name },
                enabled = true,
            )
            current[existingIdx] = updated
            saveAddons(current)
            AppLogger.addon("addon updated -> ${updated.name} host=${AppLogger.maskUrl(cleanUrl)}")
            return updated
        }

        val idPrefix = if (cleanUrl.contains("cinemeta", ignoreCase = true)) "cinemeta" else "custom-${System.currentTimeMillis()}"
        val created = AddonConfig(
            id = if (current.none { it.id == idPrefix }) idPrefix else "custom-${System.currentTimeMillis()}",
            name = name.ifBlank { cleanUrl.substringAfter("://").substringBefore("/") },
            manifestUrl = cleanUrl,
            enabled = true,
            builtin = false,
        )
        current.add(created)
        saveAddons(current)
        AppLogger.addon("addon added -> ${created.name} (id=${created.id}) host=${AppLogger.maskUrl(cleanUrl)}")
        return created
    }

    fun toggleAddon(id: String): AddonConfig? {
        val updated = getAddons().map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        saveAddons(updated)
        return updated.firstOrNull { it.id == id }
    }

    fun setAddonEnabled(id: String, enabled: Boolean): List<AddonConfig> {
        val updated = getAddons().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveAddons(updated)
        return updated
    }

    fun setAddonsEnabledBatch(ids: Set<String>, enabled: Boolean): List<AddonConfig> {
        val updated = getAddons().map { if (it.id in ids) it.copy(enabled = enabled) else it }
        saveAddons(updated)
        return updated
    }

    fun reorderAddons(orderedIds: List<String>): List<AddonConfig> {
        val current = getAddons()
        val byId = current.associateBy { it.id }
        val reordered = orderedIds.mapNotNull { byId[it] } + current.filter { it.id !in orderedIds }
        saveAddons(reordered)
        return reordered
    }

    fun removeAddon(id: String): Boolean {
        val before = getAddons()
        val updated = before.filterNot { it.id == id }
        saveAddons(updated)
        return updated.size != before.size
    }

    // ─── Built-in Direct Providers (MovieBox, Dramachi, BDIX FTP, Adult Scrapers) ───
    fun getDirectProviderStates(): Map<String, Boolean> {
        val defaults = DEFAULT_DIRECT_PROVIDERS.associate { it to true }.toMutableMap()
        val raw = prefs?.getString(KEY_DIRECT_SOURCES, null) ?: return defaults
        return try {
            val type = object : TypeToken<Map<String, Boolean>>() {}.type
            val saved: Map<String, Boolean> = gson.fromJson(raw, type) ?: emptyMap()
            defaults.putAll(saved)
            defaults
        } catch (_: Exception) {
            defaults
        }
    }

    fun isDirectProviderEnabled(id: String): Boolean =
        getDirectProviderStates()[id] ?: true

    fun setDirectProviderEnabled(id: String, enabled: Boolean): Map<String, Boolean> {
        val updated = getDirectProviderStates().toMutableMap()
        updated[id] = enabled
        prefs?.edit()?.putString(KEY_DIRECT_SOURCES, gson.toJson(updated))?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
        return updated
    }

    fun setDirectProvidersEnabledBatch(ids: Set<String>, enabled: Boolean): Map<String, Boolean> {
        val updated = getDirectProviderStates().toMutableMap()
        ids.forEach { updated[it] = enabled }
        prefs?.edit()?.putString(KEY_DIRECT_SOURCES, gson.toJson(updated))?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
        return updated
    }

    // ─── Custom FTP Servers ───
    fun getFtpServers(): List<String> {
        val raw = prefs?.getString(KEY_FTP_SERVERS, null) ?: return DEFAULT_FTP_SERVERS
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson<List<String>>(raw, type) ?: DEFAULT_FTP_SERVERS
        } catch (_: Exception) {
            DEFAULT_FTP_SERVERS
        }
    }

    fun saveFtpServers(urls: List<String>) {
        prefs?.edit()?.putString(KEY_FTP_SERVERS, gson.toJson(urls))?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
    }

    fun addFtpServer(url: String): List<String> {
        var normalized = url.trim()
        if (normalized.isBlank()) return getFtpServers()
        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            normalized = "http://$normalized"
        }
        if (!normalized.endsWith("/")) normalized = "$normalized/"

        val current = getFtpServers().toMutableList()
        if (current.none { it.equals(normalized, ignoreCase = true) }) {
            current.add(normalized)
            saveFtpServers(current)
        }
        return current
    }

    fun removeFtpServer(url: String): List<String> {
        val updated = getFtpServers().filterNot { it.equals(url, ignoreCase = true) }
        saveFtpServers(updated)
        return updated
    }

    // ─── Emby Servers (Direct X-Emby-Token) ───
    fun getEmbyServers(): List<EmbyServerConfig> {
        val raw = prefs?.getString(KEY_EMBY_SERVERS, null) ?: return DEFAULT_EMBY_SERVERS
        return try {
            val type = object : TypeToken<List<EmbyServerConfig>>() {}.type
            gson.fromJson<List<EmbyServerConfig>>(raw, type)?.takeIf { it.isNotEmpty() } ?: DEFAULT_EMBY_SERVERS
        } catch (_: Exception) {
            DEFAULT_EMBY_SERVERS
        }
    }

    fun saveEmbyServers(servers: List<EmbyServerConfig>) {
        prefs?.edit()?.putString(KEY_EMBY_SERVERS, gson.toJson(servers))?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
    }

    fun addEmbyServer(
        name: String,
        serverUrl: String,
        apiKey: String = "",
        username: String = "",
        password: String = "",
    ): List<EmbyServerConfig> {
        var cleanUrl = serverUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            cleanUrl = "http://$cleanUrl"
        }
        val current = getEmbyServers().toMutableList()
        if (current.none { it.serverUrl.equals(cleanUrl, ignoreCase = true) }) {
            current.add(
                EmbyServerConfig(
                    id = "emby-${System.currentTimeMillis()}",
                    name = name.ifBlank { cleanUrl.substringAfter("://").substringBefore("/") },
                    serverUrl = cleanUrl,
                    apiKey = apiKey.trim(),
                    username = username.trim(),
                    password = password,
                    enabled = true,
                    builtin = false,
                )
            )
            saveEmbyServers(current)
        }
        return current
    }

    fun toggleEmbyServer(id: String): List<EmbyServerConfig> {
        val updated = getEmbyServers().map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        saveEmbyServers(updated)
        return updated
    }

    fun removeEmbyServer(id: String): List<EmbyServerConfig> {
        val updated = getEmbyServers().filterNot { it.id == id && !it.builtin }
        saveEmbyServers(updated)
        return updated
    }

    // ─── MovieBox Persisted Visitor Session ───
    fun getMovieBoxSession(): StoredMovieBoxSession? {
        val raw = prefs?.getString(KEY_MB_SESSION, null) ?: return null
        return runCatching {
            gson.fromJson(raw, StoredMovieBoxSession::class.java)
        }.getOrNull()?.takeIf { it.token.isNotBlank() }
    }

    fun saveMovieBoxSession(session: StoredMovieBoxSession) {
        if (session.token.isBlank()) return
        prefs?.edit()?.putString(KEY_MB_SESSION, gson.toJson(session))?.apply()
    }

    fun clearMovieBoxSession() {
        prefs?.edit()?.remove(KEY_MB_SESSION)?.apply()
    }

    // ─── CloudStream Repositories ───
    private val csRepoLock = Any()

    fun isCloudStreamMasterEnabled(): Boolean = prefs?.getBoolean(KEY_CS_MASTER, true) ?: true

    fun setCloudStreamMasterEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CS_MASTER, enabled)?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
    }

    fun prioritizeRepos(repos: List<CloudStreamRepo>): List<CloudStreamRepo> {
        val (redowan, rest) = repos.partition {
            it.id.equals("cs-repo-redowan", ignoreCase = true) ||
                it.name.contains("redowan", ignoreCase = true) ||
                it.url.contains("redowan", ignoreCase = true)
        }
        return redowan + rest
    }

    fun getCloudStreamRepos(): List<CloudStreamRepo> = synchronized(csRepoLock) {
        val raw = prefs?.getString(KEY_CS_REPOS, null) ?: return@synchronized prioritizeRepos(DEFAULT_CLOUDSTREAM_REPOS)
        return@synchronized try {
            val type = object : TypeToken<List<CloudStreamRepo>>() {}.type
            val parsed = gson.fromJson<List<CloudStreamRepo>>(raw, type) ?: DEFAULT_CLOUDSTREAM_REPOS
            prioritizeRepos(parsed)
        } catch (_: Exception) {
            prioritizeRepos(DEFAULT_CLOUDSTREAM_REPOS)
        }
    }

    fun saveCloudStreamRepos(repos: List<CloudStreamRepo>) = synchronized(csRepoLock) {
        val prioritized = prioritizeRepos(repos)
        prefs?.edit()?.putString(KEY_CS_REPOS, gson.toJson(prioritized))?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
    }

    fun setCloudStreamPluginsEnabledBatch(pluginKeys: Set<String>, enabled: Boolean): List<CloudStreamRepo> =
        synchronized(csRepoLock) {
            val updated = getCloudStreamRepos().map { repo ->
                repo.copy(
                    plugins = repo.plugins.map { plugin ->
                        val fullId = "cs:${repo.id}:${plugin.pluginKey}"
                        if (plugin.pluginKey in pluginKeys || fullId in pluginKeys) {
                            plugin.copy(enabled = enabled)
                        } else plugin
                    }
                )
            }
            saveCloudStreamRepos(updated)
            updated
        }

    fun isJsDelivrMirrorEnabled(): Boolean = prefs?.getBoolean(KEY_CS_JSDELIVR_MIRROR, false) ?: false

    fun setJsDelivrMirrorEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_CS_JSDELIVR_MIRROR, enabled)?.apply()
        _sourcesVersionFlow.value = _sourcesVersionFlow.value + 1L
    }

    fun getInstalledCs3MetaMap(): Map<String, InstalledCs3PluginMeta> {
        val raw = prefs?.getString(KEY_CS_PLUGIN_META, null) ?: return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, InstalledCs3PluginMeta>>() {}.type
            gson.fromJson<Map<String, InstalledCs3PluginMeta>>(raw, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    fun getInstalledCs3Meta(pluginKey: String): InstalledCs3PluginMeta? =
        getInstalledCs3MetaMap()[pluginKey]

    fun saveInstalledCs3Meta(meta: InstalledCs3PluginMeta) {
        val updated = getInstalledCs3MetaMap().toMutableMap()
        updated[meta.pluginKey] = meta
        prefs?.edit()?.putString(KEY_CS_PLUGIN_META, gson.toJson(updated))?.apply()
    }

    fun removeInstalledCs3Meta(pluginKey: String) {
        val updated = getInstalledCs3MetaMap().toMutableMap()
        if (updated.remove(pluginKey) != null) {
            prefs?.edit()?.putString(KEY_CS_PLUGIN_META, gson.toJson(updated))?.apply()
        }
    }

    fun getVotedPluginIds(): Set<String> =
        prefs?.getStringSet(KEY_CS_VOTED_PLUGINS, emptySet())?.toSet() ?: emptySet()

    fun hasVotedPlugin(voteId: String): Boolean =
        getVotedPluginIds().contains(voteId)

    fun markPluginVoted(voteId: String) {
        val updated = getVotedPluginIds().toMutableSet()
        updated.add(voteId)
        prefs?.edit()?.putStringSet(KEY_CS_VOTED_PLUGINS, updated)?.apply()
    }

    fun upsertLocalImportedCs3Plugin(plugin: CloudStreamPlugin): List<CloudStreamRepo> = synchronized(csRepoLock) {
        val localRepoId = "cs-repo-local"
        val current = getCloudStreamRepos().toMutableList()
        val idx = current.indexOfFirst { it.id == localRepoId }
        if (idx >= 0) {
            val existing = current[idx]
            val filtered = existing.plugins.filterNot { it.pluginKey == plugin.pluginKey }
            current[idx] = existing.copy(
                enabled = true,
                plugins = listOf(plugin) + filtered,
            )
        } else {
            current.add(
                CloudStreamRepo(
                    id = localRepoId,
                    name = "Local Imported Extensions (.cs3)",
                    url = "local://cs3-imports",
                    rawUrl = "local://cs3-imports",
                    description = "Manually imported .cs3 plugin archives stored privately on device.",
                    enabled = true,
                    builtin = false,
                    plugins = listOf(plugin),
                )
            )
        }
        saveCloudStreamRepos(current)
        current
    }

    // ─── IPTV Playlists & Cached Channels ───
    fun getRemovedBuiltinIptvIds(): Set<String> {
        return prefs?.getStringSet(KEY_IPTV_REMOVED_BUILTINS, emptySet())?.toSet() ?: emptySet()
    }

    private fun saveRemovedBuiltinIptvIds(ids: Set<String>) {
        prefs?.edit()?.putStringSet(KEY_IPTV_REMOVED_BUILTINS, ids)?.apply()
    }

    fun getIptvPlaylists(): List<IptvPlaylist> {
        val sp = prefs
        val stored: List<IptvPlaylist> = if (sp == null) {
            emptyList()
        } else {
            val raw = sp.getString(KEY_IPTV_PLAYLISTS, null)
            if (raw.isNullOrBlank()) emptyList()
            else runCatching {
                val type = object : TypeToken<List<IptvPlaylist>>() {}.type
                gson.fromJson<List<IptvPlaylist>>(raw, type) ?: emptyList()
            }.getOrDefault(emptyList())
        }
        val removed = getRemovedBuiltinIptvIds()
        val seeded = com.sakib.mymoviehouse.data.remote.DefaultIptvPlaylists.seedMissingDefaults(stored, removed)
        if (sp != null && (seeded.size != stored.size || !sp.contains(KEY_IPTV_PLAYLISTS))) {
            saveIptvPlaylists(seeded)
        }
        return seeded
    }

    fun saveIptvPlaylists(playlists: List<IptvPlaylist>) {
        prefs?.edit()?.putString(KEY_IPTV_PLAYLISTS, gson.toJson(playlists))?.apply()
    }

    fun removeIptvPlaylist(id: String): List<IptvPlaylist> {
        val current = getIptvPlaylists()
        val target = current.firstOrNull { it.id == id }
        if (target?.builtin == true) {
            saveRemovedBuiltinIptvIds(getRemovedBuiltinIptvIds() + id)
        }
        val updated = current.filterNot { it.id == id }
        saveIptvPlaylists(updated)
        removeCachedChannelsForPlaylist(id)
        saveCachedIptvChannels(rebuildMergedChannels(updated))
        return updated
    }

    fun toggleIptvPlaylist(id: String): List<IptvPlaylist> {
        val updated = getIptvPlaylists().map { pl ->
            if (pl.id == id) pl.copy(enabled = !pl.enabled) else pl
        }
        saveIptvPlaylists(updated)
        saveCachedIptvChannels(rebuildMergedChannels(updated))
        return updated
    }

    fun toggleIptvPlaylistAdult(id: String): List<IptvPlaylist> {
        val updated = getIptvPlaylists().map { pl ->
            if (pl.id == id) pl.copy(adult = !pl.adult) else pl
        }
        saveIptvPlaylists(updated)
        val byPl = getCachedChannelsMap().toMutableMap()
        val targetPl = updated.firstOrNull { it.id == id }
        if (targetPl != null && byPl.containsKey(id)) {
            byPl[id] = byPl[id].orEmpty().map { ch -> ch.copy(adult = targetPl.adult) }
            saveCachedChannelsMap(byPl)
        }
        saveCachedIptvChannels(rebuildMergedChannels(updated, byPl))
        return updated
    }

    fun restoreDefaultIptvPlaylists(): List<IptvPlaylist> {
        saveRemovedBuiltinIptvIds(emptySet())
        val restored = com.sakib.mymoviehouse.data.remote.DefaultIptvPlaylists.restoreDefaults(getIptvPlaylists())
        saveIptvPlaylists(restored)
        return restored
    }

    fun updateIptvPlaylistStatus(
        id: String,
        lastError: String?,
        lastFetchedAt: Long? = null,
        usingSavedCopy: Boolean = false,
    ): List<IptvPlaylist> {
        val updated = getIptvPlaylists().map { pl ->
            if (pl.id == id) {
                pl.copy(
                    lastError = lastError,
                    lastFetchedAt = lastFetchedAt ?: pl.lastFetchedAt,
                    usingSavedCopy = usingSavedCopy,
                )
            } else pl
        }
        saveIptvPlaylists(updated)
        return updated
    }

    fun getCachedChannelsMap(): Map<String, List<IptvChannel>> {
        val raw = prefs?.getString(KEY_IPTV_CHANNELS_BY_PL, null) ?: return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, List<IptvChannel>>>() {}.type
            gson.fromJson<Map<String, List<IptvChannel>>>(raw, type)
                ?.mapValues { (_, channels) -> sanitizeCachedIptvChannels(channels) }
                ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun sanitizeCachedIptvChannels(channels: List<IptvChannel>?): List<IptvChannel> =
        channels.orEmpty().filterNotNull().map { channel ->
            channel.copy(
                id = channel.id.orEmpty(),
                name = channel.name.orEmpty(),
                url = channel.url.orEmpty(),
                headers = channel.headers.orEmpty(),
            )
        }

    private fun saveCachedChannelsMap(map: Map<String, List<IptvChannel>>) {
        prefs?.edit()?.putString(KEY_IPTV_CHANNELS_BY_PL, gson.toJson(map))?.apply()
    }

    fun getCachedChannelsForPlaylist(playlistId: String): List<IptvChannel> {
        return getCachedChannelsMap()[playlistId].orEmpty()
    }

    fun saveCachedChannelsForPlaylist(playlistId: String, channels: List<IptvChannel>) {
        val map = getCachedChannelsMap().toMutableMap()
        map[playlistId] = channels
        saveCachedChannelsMap(map)
        saveCachedIptvChannels(rebuildMergedChannels(getIptvPlaylists(), map))
    }

    fun removeCachedChannelsForPlaylist(playlistId: String) {
        val map = getCachedChannelsMap().toMutableMap()
        if (map.remove(playlistId) != null) {
            saveCachedChannelsMap(map)
        }
    }

    private fun rebuildMergedChannels(
        playlists: List<IptvPlaylist>,
        map: Map<String, List<IptvChannel>> = getCachedChannelsMap(),
    ): List<IptvChannel> {
        val enabled = playlists.filter { it.enabled }
        val result = mutableListOf<IptvChannel>()
        for (pl in enabled) {
            val perPl = map[pl.id]
            if (!perPl.isNullOrEmpty()) {
                result.addAll(perPl.map { it.copy(adult = pl.adult, playlistId = pl.id, playlistName = pl.name) })
            }
        }
        return result
    }

    fun getCachedIptvChannels(): List<IptvChannel> {
        val raw = prefs?.getString(KEY_IPTV_CHANNELS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<IptvChannel>>() {}.type
            sanitizeCachedIptvChannels(gson.fromJson<List<IptvChannel>>(raw, type))
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCachedIptvChannels(channels: List<IptvChannel>) {
        prefs?.edit()?.putString(KEY_IPTV_CHANNELS, gson.toJson(channels))?.apply()
    }

    fun normalizeManifestUrl(url: String): String {
        val trimmed = url.trim().replace("stremio://", "https://")
        return if (trimmed.endsWith("/manifest.json", ignoreCase = true)) {
            trimmed
        } else {
            "${trimmed.trimEnd('/')}/manifest.json"
        }
    }

    /**
     * Produces a stable signature representing the currently enabled addons, direct providers,
     * CloudStream repos/plugins, and FTP/Emby servers so persistent caches stay valid across app
     * restarts while automatically invalidating when source settings change.
     */
    fun computeSourcesSignature(): String {
        val enabledAddons = getAddons()
            .filter { it.enabled }
            .joinToString(",") { "${it.id}:${it.manifestUrl}" }
        val directStates = getDirectProviderStates()
            .entries.sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value}" }
        val csEnabled = isCloudStreamMasterEnabled()
        val csRepos = if (csEnabled) {
            getCloudStreamRepos().filter { it.enabled }.joinToString(";") { r ->
                val enabledPlugins = r.plugins.filter { it.enabled }.joinToString(",") { it.pluginKey }
                "${r.id}[$enabledPlugins]"
            }
        } else "off"
        val ftps = getFtpServers().joinToString(",")
        val embys = getEmbyServers().filter { it.enabled }.joinToString(",") { "${it.id}:${it.serverUrl}" }
        val raw = "$enabledAddons|$directStates|$csEnabled|$csRepos|$ftps|$embys"
        return runCatching {
            val bytes = java.security.MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
            bytes.take(8).joinToString("") { String.format(Locale.US, "%02x", it) }
        }.getOrElse { raw.hashCode().toString(16) }
    }

    const val PROVIDER_MOVIEBOX = "direct-moviebox"
    const val PROVIDER_DRAMACHI = "direct-dramachi"
    const val PROVIDER_4KHDHUB = "direct-4khdhub"
    const val PROVIDER_BDIX_FTP = "direct-bdix-ftp"
    const val PROVIDER_EMBY_SERVERS = "direct-emby"
    const val PROVIDER_CUSTOM_FTP = "direct-custom-ftp"

    val DEFAULT_DIRECT_PROVIDERS = listOf(
        PROVIDER_MOVIEBOX,
        PROVIDER_DRAMACHI,
        PROVIDER_4KHDHUB,
        PROVIDER_BDIX_FTP,
        PROVIDER_EMBY_SERVERS,
        PROVIDER_CUSTOM_FTP,
    )

    val DEFAULT_FTP_SERVERS = listOf(
        "http://10.100.100.12/",
        "http://10.16.100.202/ftps10/",
        "http://146.196.48.10/",
        "http://172.16.50.7/",
        "http://146.196.48.9/",
        "https://media.ctgfun.com/",
    )

    val DEFAULT_EMBY_SERVERS = listOf(
        EmbyServerConfig(
            id = "roarzone-emby",
            name = "RoarZone Media Server (BDIX)",
            serverUrl = "https://play.roarzone.net",
            apiKey = "",
            username = "RoarZone_Guest",
            password = "",
            enabled = true,
            builtin = true,
        )
    )

    val DEFAULT_CLOUDSTREAM_REPOS = listOf(
        CloudStreamRepo(
            id = "cs-repo-redowan",
            name = "Redowan's BDIX Repository",
            url = "https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json",
            rawUrl = "https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json",
            description = "DhakaFlix, ICC FTP, BDIX Live TV, EmwBD, TheMoviesFlix & South Asian Providers",
            enabled = true,
            builtin = true,
        ),
        CloudStreamRepo(
            id = "cs-repo-phisher",
            name = "Phisher CloudStream Repository",
            url = "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json",
            rawUrl = "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json",
            description = "Movies, TV series, Anime, Live TV (HDHub4u, UHDmovies, Desicinemas, ShowBox, BanglaPlex)",
            enabled = true,
            builtin = true,
        ),
        CloudStreamRepo(
            id = "cs-repo-cxxx",
            name = "CXXX Adult Repository",
            url = "https://raw.githubusercontent.com/phisher98/CXXX/builds/CXXX.json",
            rawUrl = "https://raw.githubusercontent.com/phisher98/CXXX/builds/CXXX.json",
            description = "AzNude, SxyPrn, Eporner, HQPorner, SpankBang, PornOne, NetNaboo & 70+ NSFW adult providers",
            enabled = true,
            builtin = true,
        ),
        CloudStreamRepo(
            id = "cs-repo-gizlikeyif",
            name = "GizliKeyif Repository",
            url = "https://raw.githubusercontent.com/Kraptor123/Cs-GizliKeyif/builds/repo.json",
            rawUrl = "https://raw.githubusercontent.com/Kraptor123/Cs-GizliKeyif/builds/repo.json",
            description = "Film1K, AZNude, AllClassicPorn, FapGoat, WatchPorn & adult streaming providers",
            enabled = true,
            builtin = true,
        ),
        CloudStreamRepo(
            id = "cs-repo-re3arabi",
            name = "re-3arabi (Arabic Extensions)",
            url = "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo.json",
            rawUrl = "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo.json",
            description = "Arabic movies, TV series, anime & live streaming providers",
            enabled = true,
            builtin = true,
        ),
        CloudStreamRepo(
            id = "cs-repo-kekik",
            name = "Kekik-cloudstream (Turkish)",
            url = "https://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json",
            rawUrl = "https://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json",
            description = "Turkish & international movies, series, anime & live providers",
            enabled = true,
            builtin = true,
        ),
    )
}
