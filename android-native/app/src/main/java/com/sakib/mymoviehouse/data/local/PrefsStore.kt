package com.sakib.mymoviehouse.data.local

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PlatformPreset
import com.sakib.mymoviehouse.data.model.WatchProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persistent SharedPreferences store (backed up via Android Auto Backup):
 * - Watchlist (Library)
 * - Continue Watching progress
 * - Home catalog section preferences & custom streaming platforms
 * - Playback defaults & recent searches
 */
object PrefsStore {

    private const val PREFS_NAME = "mmh_prefs"
    private const val KEY_WATCHLIST = "watchlist_json"
    private const val KEY_PROGRESS = "continue_watching_json"
    private const val KEY_HOME_SECTIONS = "home_catalog_sections_json"
    private const val KEY_RECENT_SEARCHES = "recent_searches_json"
    private const val KEY_PREF_QUALITY = "preferred_quality"
    private const val KEY_PREF_AUDIO = "preferred_audio_lang"
    private const val KEY_PLAYBACK_MODE = "playback_auto_pick_mode"
    private const val KEY_HOST_TTFF_MEDIANS = "playback_host_ttff_medians_json"
    private const val KEY_CUSTOM_PLATFORMS = "custom_streaming_platforms_json"
    private const val KEY_ADULT_CONFIRMED = "adult_age_confirmed"

    fun isAdultConfirmed(): Boolean = prefs?.getBoolean(KEY_ADULT_CONFIRMED, false) == true
    fun setAdultConfirmed(confirmed: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ADULT_CONFIRMED, confirmed)?.apply()
    }

    // Download settings keys
    private const val KEY_DL_QUALITY = "dl_preferred_quality"
    private const val KEY_DL_AUDIO = "dl_preferred_audio"
    private const val KEY_DL_CONNS = "dl_connections_per_download"
    private const val KEY_DL_SIMULTANEOUS = "dl_simultaneous_downloads"
    private const val KEY_DL_GLOBAL_CAP = "dl_global_connection_cap"
    private const val KEY_DL_HOST_CAP = "dl_per_host_cap"
    private const val KEY_DL_SPEED_LIMIT = "dl_speed_limit_kbps"
    private const val KEY_DL_WIFI_ONLY = "dl_wifi_only"
    private const val KEY_DL_MOBILE_DATA = "dl_allow_mobile_data"
    private const val KEY_DL_ONLY_CHARGING = "dl_only_while_charging"
    private const val KEY_DL_STALL_TIMEOUT = "dl_stall_timeout_sec"
    private const val KEY_DL_RETRY_COUNT = "dl_retry_count"
    private const val KEY_DL_STORAGE_LOCATION = "dl_storage_location"
    private const val KEY_DL_USE_LEGACY_ENGINE = "dl_use_legacy_engine"
    private const val KEY_DL_MULTI_NETWORK = "dl_multi_network_boost"
    private const val KEY_DL_WIFI_ONLY_HOSTS = "dl_wifi_only_hosts_json"
    private const val KEY_DL_ENGINE = "dl_engine"
    private const val KEY_DEV_TRAILER_DEBUG = "dev_trailer_debug"
    private const val KEY_DL_TEST_URL = "dl_test_url"
    private const val KEY_SAVE_LOCATION_TYPE = "dl_save_location_type"
    private const val KEY_SAVE_TREE_URI = "dl_save_tree_uri"
    private const val KEY_BATCH_SIZE_LIMIT_ENABLED = "batch_size_limit_enabled"
    private const val KEY_BATCH_SIZE_MIN_PREFIX = "batch_size_min_mb_"
    private const val KEY_BATCH_SIZE_MAX_PREFIX = "batch_size_max_mb_"
    private const val KEY_BATCH_SIZE_STRICT_PREFIX = "batch_size_strict_"

    // HTTP Cache & Prefetch settings keys
    private const val KEY_CACHE_MAX_SIZE_MB = "cache_max_size_mb"
    private const val KEY_CACHE_CATALOG_MIN = "cache_ttl_catalog_min"
    private const val KEY_CACHE_CATALOG_STALE_DAYS = "cache_stale_catalog_days"
    private const val KEY_CACHE_META_HOURS = "cache_ttl_meta_hours"
    private const val KEY_CACHE_META_STALE_DAYS = "cache_stale_meta_days"
    private const val KEY_CACHE_STREAMS_MIN = "cache_ttl_streams_min"
    private const val KEY_CACHE_STREAMS_STALE_MIN = "cache_stale_streams_min"
    private const val KEY_CACHE_SUBTITLES_HOURS = "cache_ttl_subtitles_hours"
    private const val KEY_CACHE_CREDITS_HOURS = "cache_ttl_credits_hours"
    private const val KEY_CACHE_TRAILER_HOURS = "cache_ttl_trailer_hours"
    private const val KEY_PREFETCH_WIFI_ONLY = "cache_prefetch_wifi_only"
    private const val KEY_PREFETCH_STREAMS_SEASON = "cache_prefetch_streams_season"

    // Blur & animation settings keys
    private const val KEY_BLUR_ENABLED = "ui_blur_enabled"
    private const val KEY_BLUR_QUALITY = "ui_blur_quality"
    private const val KEY_ANIMATION_SPEED = "ui_animation_speed_scale"
    private const val KEY_REDUCE_ANIMATIONS = "ui_reduce_animations"

    // App auto-update settings keys
    private const val KEY_UPDATE_AUTO_CHECK = "update_auto_check_enabled"
    private const val KEY_UPDATE_LAST_CHECK_AT = "update_last_check_at_ms"

    const val ENGINE_KOTLIN = "kotlin"
    const val ENGINE_RUST = "rust"

    private val gson = Gson()
    private var prefs: SharedPreferences? = null

    private val _watchlist = MutableStateFlow<List<Meta>>(emptyList())
    val watchlist: StateFlow<List<Meta>> = _watchlist.asStateFlow()

    private val _continueWatching = MutableStateFlow<List<WatchProgress>>(emptyList())
    val continueWatching: StateFlow<List<WatchProgress>> = _continueWatching.asStateFlow()

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _preferredQuality = MutableStateFlow("auto")
    val preferredQuality: StateFlow<String> = _preferredQuality.asStateFlow()

    private val _preferredAudio = MutableStateFlow("auto")
    val preferredAudio: StateFlow<String> = _preferredAudio.asStateFlow()

    private val _playbackMode = MutableStateFlow("fast_start")
    val playbackMode: StateFlow<String> = _playbackMode.asStateFlow()

    private val _customPlatforms = MutableStateFlow<List<PlatformPreset>>(emptyList())
    val customPlatforms: StateFlow<List<PlatformPreset>> = _customPlatforms.asStateFlow()

    private val _homeSectionsFlow = MutableStateFlow<List<String>>(emptyList())
    val homeSectionsFlow: StateFlow<List<String>> = _homeSectionsFlow.asStateFlow()

    // Download StateFlows
    private val _downloadQuality = MutableStateFlow("1080p")
    val downloadQuality: StateFlow<String> = _downloadQuality.asStateFlow()

    private val _downloadAudio = MutableStateFlow("Both")
    val downloadAudio: StateFlow<String> = _downloadAudio.asStateFlow()

    private val _downloadConnections = MutableStateFlow(8)
    val downloadConnections: StateFlow<Int> = _downloadConnections.asStateFlow()

    private val _downloadSimultaneous = MutableStateFlow(2)
    val downloadSimultaneous: StateFlow<Int> = _downloadSimultaneous.asStateFlow()

    private val _downloadGlobalCap = MutableStateFlow(32)
    val downloadGlobalCap: StateFlow<Int> = _downloadGlobalCap.asStateFlow()

    private val _downloadHostCap = MutableStateFlow(8)
    val downloadHostCap: StateFlow<Int> = _downloadHostCap.asStateFlow()

    private val _downloadSpeedLimitKbps = MutableStateFlow(0L)
    val downloadSpeedLimitKbps: StateFlow<Long> = _downloadSpeedLimitKbps.asStateFlow()

    private val _downloadWifiOnly = MutableStateFlow(false)
    val downloadWifiOnly: StateFlow<Boolean> = _downloadWifiOnly.asStateFlow()

    private val _downloadAllowMobile = MutableStateFlow(true)
    val downloadAllowMobile: StateFlow<Boolean> = _downloadAllowMobile.asStateFlow()

    private val _downloadOnlyCharging = MutableStateFlow(false)
    val downloadOnlyCharging: StateFlow<Boolean> = _downloadOnlyCharging.asStateFlow()

    private val _downloadStallTimeout = MutableStateFlow(20)
    val downloadStallTimeout: StateFlow<Int> = _downloadStallTimeout.asStateFlow()

    private val _downloadRetryCount = MutableStateFlow(5)
    val downloadRetryCount: StateFlow<Int> = _downloadRetryCount.asStateFlow()

    private val _downloadStorageLocation = MutableStateFlow("")
    val downloadStorageLocation: StateFlow<String> = _downloadStorageLocation.asStateFlow()

    private val _downloadUseLegacyEngine = MutableStateFlow(false)
    val downloadUseLegacyEngine: StateFlow<Boolean> = _downloadUseLegacyEngine.asStateFlow()

    private val _downloadMultiNetworkBoost = MutableStateFlow(false)
    val downloadMultiNetworkBoost: StateFlow<Boolean> = _downloadMultiNetworkBoost.asStateFlow()

    private val _downloadWifiOnlyHosts = MutableStateFlow<Set<String>>(emptySet())
    val downloadWifiOnlyHosts: StateFlow<Set<String>> = _downloadWifiOnlyHosts.asStateFlow()

    private val _downloadEngine = MutableStateFlow(ENGINE_KOTLIN)
    val downloadEngine: StateFlow<String> = _downloadEngine.asStateFlow()

    private val _downloadTestUrl = MutableStateFlow("https://speedtest.tele2.net/10MB.zip")
    val downloadTestUrl: StateFlow<String> = _downloadTestUrl.asStateFlow()

    private val _saveLocationType = MutableStateFlow("APP_PRIMARY")
    val saveLocationType: StateFlow<String> = _saveLocationType.asStateFlow()

    private val _saveTreeUri = MutableStateFlow("")
    val saveTreeUri: StateFlow<String> = _saveTreeUri.asStateFlow()

    private val _sizeRangeVersion = MutableStateFlow(0)
    val sizeRangeVersion: StateFlow<Int> = _sizeRangeVersion.asStateFlow()

    private val _trailerDebugEnabled = MutableStateFlow(false)
    val trailerDebugEnabled: StateFlow<Boolean> = _trailerDebugEnabled.asStateFlow()

    // Cache & Prefetch StateFlows
    private val _cacheMaxSizeMb = MutableStateFlow(150)
    val cacheMaxSizeMb: StateFlow<Int> = _cacheMaxSizeMb.asStateFlow()

    private val _cacheCatalogMinutes = MutableStateFlow(20)
    val cacheCatalogMinutes: StateFlow<Int> = _cacheCatalogMinutes.asStateFlow()

    private val _cacheCatalogStaleDays = MutableStateFlow(7)
    val cacheCatalogStaleDays: StateFlow<Int> = _cacheCatalogStaleDays.asStateFlow()

    private val _cacheMetaHours = MutableStateFlow(12)
    val cacheMetaHours: StateFlow<Int> = _cacheMetaHours.asStateFlow()

    private val _cacheMetaStaleDays = MutableStateFlow(30)
    val cacheMetaStaleDays: StateFlow<Int> = _cacheMetaStaleDays.asStateFlow()

    private val _cacheStreamsMinutes = MutableStateFlow(15)
    val cacheStreamsMinutes: StateFlow<Int> = _cacheStreamsMinutes.asStateFlow()

    private val _cacheStreamsStaleMinutes = MutableStateFlow(120)
    val cacheStreamsStaleMinutes: StateFlow<Int> = _cacheStreamsStaleMinutes.asStateFlow()

    private val _cacheSubtitlesHours = MutableStateFlow(12)
    val cacheSubtitlesHours: StateFlow<Int> = _cacheSubtitlesHours.asStateFlow()

    private val _cacheCreditsHours = MutableStateFlow(24)
    val cacheCreditsHours: StateFlow<Int> = _cacheCreditsHours.asStateFlow()

    private val _cacheTrailerHours = MutableStateFlow(24)
    val cacheTrailerHours: StateFlow<Int> = _cacheTrailerHours.asStateFlow()

    private val _prefetchWifiOnly = MutableStateFlow(true)
    val prefetchWifiOnly: StateFlow<Boolean> = _prefetchWifiOnly.asStateFlow()

    private val _prefetchStreamsOnSeason = MutableStateFlow(false)
    val prefetchStreamsOnSeason: StateFlow<Boolean> = _prefetchStreamsOnSeason.asStateFlow()

    // Blur & animation StateFlows
    private val _blurEnabled = MutableStateFlow(true)
    val blurEnabled: StateFlow<Boolean> = _blurEnabled.asStateFlow()

    private val _blurQuality = MutableStateFlow("High")
    val blurQuality: StateFlow<String> = _blurQuality.asStateFlow()

    private val _animationSpeedScale = MutableStateFlow(1.0f)
    val animationSpeedScale: StateFlow<Float> = _animationSpeedScale.asStateFlow()

    private val _reduceAnimations = MutableStateFlow(false)
    val reduceAnimations: StateFlow<Boolean> = _reduceAnimations.asStateFlow()

    // App auto-update StateFlow
    private val _autoUpdateCheckEnabled = MutableStateFlow(true)
    val autoUpdateCheckEnabled: StateFlow<Boolean> = _autoUpdateCheckEnabled.asStateFlow()


    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp

        _watchlist.value = loadWatchlist(sp)
        _continueWatching.value = loadProgress(sp)
        _recentSearches.value = loadRecentSearches(sp)
        _preferredQuality.value = sp.getString(KEY_PREF_QUALITY, "auto") ?: "auto"
        _preferredAudio.value = sp.getString(KEY_PREF_AUDIO, "auto") ?: "auto"
        _playbackMode.value = sp.getString(KEY_PLAYBACK_MODE, "fast_start") ?: "fast_start"
        runCatching {
            val loadedMedians = loadHostTtffMedians(sp)
            com.sakib.mymoviehouse.playback.HostLatencyTracker.loadPersistedMedians(loadedMedians)
            com.sakib.mymoviehouse.playback.HostLatencyTracker.setPersistenceHook { map ->
                saveHostTtffMedians(map)
            }
        }
        _customPlatforms.value = loadCustomPlatforms(sp)
        _homeSectionsFlow.value = getEnabledHomeSections()

        _downloadQuality.value = sp.getString(KEY_DL_QUALITY, "1080p") ?: "1080p"
        _downloadAudio.value = sp.getString(KEY_DL_AUDIO, "Both") ?: "Both"
        _downloadConnections.value = sp.getInt(KEY_DL_CONNS, 8).coerceIn(1, 16)
        _downloadSimultaneous.value = sp.getInt(KEY_DL_SIMULTANEOUS, 2)
        _downloadGlobalCap.value = sp.getInt(KEY_DL_GLOBAL_CAP, 32)
        _downloadHostCap.value = sp.getInt(KEY_DL_HOST_CAP, 8)
        _downloadSpeedLimitKbps.value = sp.getLong(KEY_DL_SPEED_LIMIT, 0L)
        _downloadWifiOnly.value = sp.getBoolean(KEY_DL_WIFI_ONLY, false)
        _downloadAllowMobile.value = sp.getBoolean(KEY_DL_MOBILE_DATA, true)
        _downloadOnlyCharging.value = sp.getBoolean(KEY_DL_ONLY_CHARGING, false)
        _downloadStallTimeout.value = sp.getInt(KEY_DL_STALL_TIMEOUT, 20)
        _downloadRetryCount.value = sp.getInt(KEY_DL_RETRY_COUNT, 5)
        _downloadStorageLocation.value = sp.getString(KEY_DL_STORAGE_LOCATION, "") ?: ""
        _downloadUseLegacyEngine.value = sp.getBoolean(KEY_DL_USE_LEGACY_ENGINE, false)
        _downloadMultiNetworkBoost.value = sp.getBoolean(KEY_DL_MULTI_NETWORK, false)
        _downloadWifiOnlyHosts.value = loadWifiOnlyHosts(sp)
        _downloadEngine.value = if (sp.getString(KEY_DL_ENGINE, ENGINE_KOTLIN) == ENGINE_RUST) ENGINE_RUST else ENGINE_KOTLIN
        _downloadTestUrl.value = sp.getString(KEY_DL_TEST_URL, "https://speedtest.tele2.net/10MB.zip") ?: "https://speedtest.tele2.net/10MB.zip"
        _saveLocationType.value = sp.getString(KEY_SAVE_LOCATION_TYPE, "APP_PRIMARY") ?: "APP_PRIMARY"
        _saveTreeUri.value = sp.getString(KEY_SAVE_TREE_URI, "") ?: ""
        _trailerDebugEnabled.value = sp.getBoolean(KEY_DEV_TRAILER_DEBUG, false)

        _cacheMaxSizeMb.value = sp.getInt(KEY_CACHE_MAX_SIZE_MB, 150).coerceIn(25, 2048)
        _cacheCatalogMinutes.value = sp.getInt(KEY_CACHE_CATALOG_MIN, 20).coerceIn(1, 1440)
        _cacheCatalogStaleDays.value = sp.getInt(KEY_CACHE_CATALOG_STALE_DAYS, 7).coerceIn(1, 60)
        _cacheMetaHours.value = sp.getInt(KEY_CACHE_META_HOURS, 12).coerceIn(1, 168)
        _cacheMetaStaleDays.value = sp.getInt(KEY_CACHE_META_STALE_DAYS, 30).coerceIn(1, 90)
        _cacheStreamsMinutes.value = sp.getInt(KEY_CACHE_STREAMS_MIN, 15).coerceIn(1, 240)
        _cacheStreamsStaleMinutes.value = sp.getInt(KEY_CACHE_STREAMS_STALE_MIN, 120).coerceIn(15, 720)
        _cacheSubtitlesHours.value = sp.getInt(KEY_CACHE_SUBTITLES_HOURS, 12).coerceIn(1, 168)
        _cacheCreditsHours.value = sp.getInt(KEY_CACHE_CREDITS_HOURS, 24).coerceIn(1, 168)
        _cacheTrailerHours.value = sp.getInt(KEY_CACHE_TRAILER_HOURS, 24).coerceIn(1, 168)
        _prefetchWifiOnly.value = sp.getBoolean(KEY_PREFETCH_WIFI_ONLY, true)
        _prefetchStreamsOnSeason.value = sp.getBoolean(KEY_PREFETCH_STREAMS_SEASON, false)
        _blurEnabled.value = sp.getBoolean(KEY_BLUR_ENABLED, true)
        _blurQuality.value = sp.getString(KEY_BLUR_QUALITY, "High") ?: "High"
        _animationSpeedScale.value = sp.getFloat(KEY_ANIMATION_SPEED, 1.0f).coerceIn(0.1f, 3.0f)
        _reduceAnimations.value = sp.getBoolean(KEY_REDUCE_ANIMATIONS, false)
        _autoUpdateCheckEnabled.value = sp.getBoolean(KEY_UPDATE_AUTO_CHECK, true)

        LocalSourcesStore.init(context.applicationContext)
    }

    fun setDownloadTestUrl(url: String) {
        _downloadTestUrl.value = url
        prefs?.edit()?.putString(KEY_DL_TEST_URL, url)?.apply()
    }

    // ─── Download Settings Setters ───
    fun setDownloadQuality(quality: String) {
        _downloadQuality.value = quality
        prefs?.edit()?.putString(KEY_DL_QUALITY, quality)?.apply()
    }

    fun setDownloadAudio(audio: String) {
        _downloadAudio.value = audio
        prefs?.edit()?.putString(KEY_DL_AUDIO, audio)?.apply()
    }

    fun setDownloadConnections(conns: Int) {
        val clamped = conns.coerceIn(1, 16)
        _downloadConnections.value = clamped
        prefs?.edit()?.putInt(KEY_DL_CONNS, clamped)?.apply()
    }

    fun setDownloadSimultaneous(count: Int) {
        val clamped = count.coerceIn(1, 5)
        _downloadSimultaneous.value = clamped
        prefs?.edit()?.putInt(KEY_DL_SIMULTANEOUS, clamped)?.apply()
    }

    fun setDownloadGlobalCap(cap: Int) {
        val clamped = cap.coerceIn(1, 64)
        _downloadGlobalCap.value = clamped
        prefs?.edit()?.putInt(KEY_DL_GLOBAL_CAP, clamped)?.apply()
    }

    fun setDownloadHostCap(cap: Int) {
        val clamped = cap.coerceIn(1, 32)
        _downloadHostCap.value = clamped
        prefs?.edit()?.putInt(KEY_DL_HOST_CAP, clamped)?.apply()
    }

    fun setDownloadSpeedLimitKbps(limitKbps: Long) {
        _downloadSpeedLimitKbps.value = limitKbps.coerceAtLeast(0L)
        prefs?.edit()?.putLong(KEY_DL_SPEED_LIMIT, limitKbps.coerceAtLeast(0L))?.apply()
    }

    fun setDownloadWifiOnly(wifiOnly: Boolean) {
        _downloadWifiOnly.value = wifiOnly
        prefs?.edit()?.putBoolean(KEY_DL_WIFI_ONLY, wifiOnly)?.apply()
    }

    fun setDownloadAllowMobile(allow: Boolean) {
        _downloadAllowMobile.value = allow
        prefs?.edit()?.putBoolean(KEY_DL_MOBILE_DATA, allow)?.apply()
    }

    fun setDownloadOnlyCharging(onlyCharging: Boolean) {
        _downloadOnlyCharging.value = onlyCharging
        prefs?.edit()?.putBoolean(KEY_DL_ONLY_CHARGING, onlyCharging)?.apply()
    }

    fun setDownloadStallTimeout(timeoutSec: Int) {
        val clamped = timeoutSec.coerceIn(5, 120)
        _downloadStallTimeout.value = clamped
        prefs?.edit()?.putInt(KEY_DL_STALL_TIMEOUT, clamped)?.apply()
    }

    fun setDownloadRetryCount(retries: Int) {
        val clamped = retries.coerceIn(0, 20)
        _downloadRetryCount.value = clamped
        prefs?.edit()?.putInt(KEY_DL_RETRY_COUNT, clamped)?.apply()
    }

    fun setDownloadStorageLocation(path: String) {
        _downloadStorageLocation.value = path
        prefs?.edit()?.putString(KEY_DL_STORAGE_LOCATION, path)?.apply()
    }

    fun setDownloadUseLegacyEngine(useLegacy: Boolean) {
        _downloadUseLegacyEngine.value = useLegacy
        prefs?.edit()?.putBoolean(KEY_DL_USE_LEGACY_ENGINE, useLegacy)?.apply()
    }

    fun setDownloadMultiNetworkBoost(enabled: Boolean) {
        _downloadMultiNetworkBoost.value = enabled
        prefs?.edit()?.putBoolean(KEY_DL_MULTI_NETWORK, enabled)?.apply()
    }

    fun setDownloadEngine(engine: String) {
        val normalized = if (engine.equals(ENGINE_RUST, ignoreCase = true)) ENGINE_RUST else ENGINE_KOTLIN
        _downloadEngine.value = normalized
        prefs?.edit()?.putString(KEY_DL_ENGINE, normalized)?.apply()
    }

    fun setSaveLocation(type: String, treeUri: String? = null) {
        val normType = com.sakib.mymoviehouse.download.SaveLocationType.fromPref(type).prefValue
        val cleanUri = treeUri?.trim().orEmpty()
        _saveLocationType.value = normType
        _saveTreeUri.value = cleanUri
        prefs?.edit()
            ?.putString(KEY_SAVE_LOCATION_TYPE, normType)
            ?.putString(KEY_SAVE_TREE_URI, cleanUri)
            ?.apply()
    }

    fun getSizeRangeSpec(
        quality: String,
        isSeries: Boolean,
    ): com.sakib.mymoviehouse.download.SizeRangeReducer.SizeRangeSpec {
        val sp = prefs
        val canonical = com.sakib.mymoviehouse.download.SizeRangeReducer.canonicalQualityKey(quality)
        val suffix = "${canonical}_${if (isSeries) "ep" else "mv"}"
        val savedMin = sp?.getInt("${KEY_BATCH_SIZE_MIN_PREFIX}$suffix", -1)?.takeIf { it > 0 }
        val savedMax = sp?.getInt("${KEY_BATCH_SIZE_MAX_PREFIX}$suffix", -1)?.takeIf { it > 0 }
        val strict = sp?.getBoolean("${KEY_BATCH_SIZE_STRICT_PREFIX}$suffix", false) ?: false
        val limitEnabled = sp?.getBoolean(KEY_BATCH_SIZE_LIMIT_ENABLED, true) ?: true
        return com.sakib.mymoviehouse.download.SizeRangeReducer.autoRangeForQuality(
            quality = canonical,
            isSeries = isSeries,
            savedMinMb = savedMin,
            savedMaxMb = savedMax,
            strictSize = strict,
            limitEnabled = limitEnabled,
        )
    }

    fun setSizeRangeSpec(
        spec: com.sakib.mymoviehouse.download.SizeRangeReducer.SizeRangeSpec,
        isSeries: Boolean,
    ) {
        val canonical = com.sakib.mymoviehouse.download.SizeRangeReducer.canonicalQualityKey(spec.quality)
        val suffix = "${canonical}_${if (isSeries) "ep" else "mv"}"
        prefs?.edit()
            ?.putInt("${KEY_BATCH_SIZE_MIN_PREFIX}$suffix", spec.minMb.coerceAtLeast(100))
            ?.putInt("${KEY_BATCH_SIZE_MAX_PREFIX}$suffix", maxOf(spec.minMb + 100, spec.maxMb))
            ?.putBoolean("${KEY_BATCH_SIZE_STRICT_PREFIX}$suffix", spec.strictSize)
            ?.putBoolean(KEY_BATCH_SIZE_LIMIT_ENABLED, spec.limitEnabled)
            ?.apply()
        _sizeRangeVersion.value += 1
    }

    fun normalizeHostKey(urlOrHost: String): String {
        val raw = urlOrHost.trim()
        if (raw.isBlank()) return ""
        val extracted = if (raw.contains("://")) {
            runCatching { java.net.URI(raw).host }.getOrNull().orEmpty()
        } else {
            val cleanAuthority = raw.substringBefore('/').substringBefore('?').substringBefore('#')
            if (cleanAuthority.startsWith("[")) {
                cleanAuthority.substringBefore("]")
            } else {
                cleanAuthority.substringBefore(':')
            }
        }
        return extracted.trim().trimStart('[').trimEnd(']').lowercase()
    }

    fun isHostMarkedWifiOnly(urlOrHost: String): Boolean {
        val key = normalizeHostKey(urlOrHost)
        return key.isNotBlank() && _downloadWifiOnlyHosts.value.contains(key)
    }

    fun setHostWifiOnly(urlOrHost: String, wifiOnly: Boolean) {
        val key = normalizeHostKey(urlOrHost)
        if (key.isBlank()) return
        val updated = if (wifiOnly) {
            _downloadWifiOnlyHosts.value + key
        } else {
            _downloadWifiOnlyHosts.value - key
        }
        _downloadWifiOnlyHosts.value = updated
        prefs?.edit()?.putString(KEY_DL_WIFI_ONLY_HOSTS, gson.toJson(updated.toList()))?.apply()
    }

    fun toggleHostWifiOnly(urlOrHost: String): Boolean {
        val key = normalizeHostKey(urlOrHost)
        if (key.isBlank()) return false
        val next = !_downloadWifiOnlyHosts.value.contains(key)
        setHostWifiOnly(key, next)
        return next
    }


    // ─── Custom Streaming Platforms ───
    fun getCustomPlatforms(): List<PlatformPreset> = _customPlatforms.value

    fun addCustomPlatform(
        name: String,
        category: String,
        badge: String,
        accentHex: Long = 0xFF2563EB,
    ): PlatformPreset? {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return null
        val created = PlatformPreset(
            id = "custom-${System.currentTimeMillis()}",
            name = cleanName,
            category = category.ifBlank { "global" },
            accentHex = accentHex,
            badge = badge.trim().ifBlank { "Custom" },
            isCustom = true,
        )
        val updated = listOf(created) + _customPlatforms.value
        _customPlatforms.value = updated
        prefs?.edit()?.putString(KEY_CUSTOM_PLATFORMS, gson.toJson(updated))?.apply()
        return created
    }

    fun removeCustomPlatform(id: String) {
        val updated = _customPlatforms.value.filterNot { it.id == id }
        _customPlatforms.value = updated
        prefs?.edit()?.putString(KEY_CUSTOM_PLATFORMS, gson.toJson(updated))?.apply()
    }

    // ─── Watchlist (Library) ───
    fun isInWatchlist(id: String): Boolean = _watchlist.value.any { it.id == id }

    fun toggleWatchlist(meta: Meta): Boolean {
        val current = _watchlist.value.toMutableList()
        val exists = current.any { it.id == meta.id }
        if (exists) {
            current.removeAll { it.id == meta.id }
        } else {
            current.add(0, meta)
        }
        _watchlist.value = current
        prefs?.edit()?.putString(KEY_WATCHLIST, gson.toJson(current))?.apply()
        return !exists
    }

    fun clearWatchlist() {
        _watchlist.value = emptyList()
        prefs?.edit()?.remove(KEY_WATCHLIST)?.apply()
    }

    // ─── Continue Watching (Progress) ───
    fun saveWatchProgress(entry: WatchProgress) {
        if (entry.id.isBlank()) return
        val current = _continueWatching.value.toMutableList()
        current.removeAll { it.id == entry.id }
        current.add(0, entry.copy(updatedAt = System.currentTimeMillis()))
        val trimmed = current.take(25)
        _continueWatching.value = trimmed
        prefs?.edit()?.putString(KEY_PROGRESS, gson.toJson(trimmed))?.apply()
    }

    fun getWatchProgress(id: String): WatchProgress? =
        _continueWatching.value.firstOrNull { it.id == id }

    fun removeWatchProgress(id: String) {
        val updated = _continueWatching.value.filterNot { it.id == id }
        _continueWatching.value = updated
        prefs?.edit()?.putString(KEY_PROGRESS, gson.toJson(updated))?.apply()
    }

    fun clearWatchProgress() {
        _continueWatching.value = emptyList()
        prefs?.edit()?.remove(KEY_PROGRESS)?.apply()
    }

    // ─── Recent Searches ───
    fun addRecentSearch(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        val updated = (listOf(clean) + _recentSearches.value.filterNot {
            it.equals(clean, ignoreCase = true)
        }).take(10)
        _recentSearches.value = updated
        prefs?.edit()?.putString(KEY_RECENT_SEARCHES, gson.toJson(updated))?.apply()
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        prefs?.edit()?.remove(KEY_RECENT_SEARCHES)?.apply()
    }

    // ─── Home Catalog Section Keys ───
    fun hasSavedHomeSections(): Boolean = prefs?.contains(KEY_HOME_SECTIONS) == true

    fun getEnabledHomeSections(): List<String> {
        val raw = prefs?.getString(KEY_HOME_SECTIONS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setEnabledHomeSections(keys: List<String>) {
        val snapshot = keys.distinct()
        prefs?.edit()?.putString(KEY_HOME_SECTIONS, gson.toJson(snapshot))?.apply()
        _homeSectionsFlow.value = snapshot
    }

    fun appendHomeSectionsIfCustomized(newKeys: List<String>) {
        if (!hasSavedHomeSections() || newKeys.isEmpty()) return
        val current = getEnabledHomeSections()
        val missing = newKeys.filter { it.isNotBlank() && it !in current }
        if (missing.isEmpty()) return
        setEnabledHomeSections(current + missing)
    }

    fun clearEnabledHomeSections() {
        prefs?.edit()?.remove(KEY_HOME_SECTIONS)?.apply()
        _homeSectionsFlow.value = emptyList()
    }

    // ─── Playback Defaults & PotPlayer EQ / Subtitle Preferences ───
    fun setPreferredQuality(quality: String) {
        _preferredQuality.value = quality
        prefs?.edit()?.putString(KEY_PREF_QUALITY, quality)?.apply()
    }

    fun setPreferredAudio(lang: String) {
        _preferredAudio.value = lang
        prefs?.edit()?.putString(KEY_PREF_AUDIO, lang)?.apply()
    }

    fun getEqPreset(): String = prefs?.getString("mmh_eq_preset", "normal") ?: "normal"
    fun getEqIntensity(): Int = prefs?.getInt("mmh_eq_intensity", 100) ?: 100
    fun getEqBrightness(): Int = prefs?.getInt("mmh_eq_brightness", 100) ?: 100
    fun getEqContrast(): Int = prefs?.getInt("mmh_eq_contrast", 100) ?: 100
    fun getEqSaturation(): Int = prefs?.getInt("mmh_eq_saturation", 100) ?: 100
    fun getEqGamma(): Int = prefs?.getInt("mmh_eq_gamma", 100) ?: 100
    fun getEqHue(): Int = prefs?.getInt("mmh_eq_hue", 0) ?: 0
    fun getEqSharpness(): Int = prefs?.getInt("mmh_eq_sharpness", 0) ?: 0

    fun saveEqSettings(
        preset: String,
        intensity: Int,
        brightness: Int,
        contrast: Int,
        saturation: Int,
        sharpness: Int,
        gamma: Int = 100,
        hue: Int = 0,
    ) {
        prefs?.edit()
            ?.putString("mmh_eq_preset", preset)
            ?.putInt("mmh_eq_intensity", intensity)
            ?.putInt("mmh_eq_brightness", brightness)
            ?.putInt("mmh_eq_contrast", contrast)
            ?.putInt("mmh_eq_saturation", saturation)
            ?.putInt("mmh_eq_sharpness", sharpness)
            ?.putInt("mmh_eq_gamma", gamma)
            ?.putInt("mmh_eq_hue", hue)
            ?.apply()
    }

    fun getSubtitleSize(): String = prefs?.getString("mmh_sub_size", "normal") ?: "normal"
    fun setSubtitleSize(size: String) {
        prefs?.edit()?.putString("mmh_sub_size", size)?.apply()
    }

    fun getAudioMode(): String = prefs?.getString("mmh_audio_mode", "normal") ?: "normal"
    fun setAudioMode(mode: String) {
        prefs?.edit()?.putString("mmh_audio_mode", mode)?.apply()
    }

    // ─── Collapsible Accordion Sections State ───
    fun isSectionExpanded(sectionId: String, default: Boolean = false): Boolean {
        return prefs?.getBoolean("sec_exp_$sectionId", default) ?: default
    }

    fun setSectionExpanded(sectionId: String, expanded: Boolean) {
        prefs?.edit()?.putBoolean("sec_exp_$sectionId", expanded)?.apply()
    }

    // ─── Trailer Autoplay & Sound Settings ───
    fun isAutoplayTrailers(): Boolean = prefs?.getBoolean("trailer_autoplay", true) ?: true
    fun setAutoplayTrailers(enabled: Boolean) {
        prefs?.edit()?.putBoolean("trailer_autoplay", enabled)?.apply()
    }

    fun isTrailerSoundMuted(): Boolean = prefs?.getBoolean("trailer_sound_muted", true) ?: true
    fun setTrailerSoundMuted(muted: Boolean) {
        prefs?.edit()?.putBoolean("trailer_sound_muted", muted)?.apply()
    }

    fun isTrailerDebugEnabled(): Boolean = _trailerDebugEnabled.value
    fun setTrailerDebugEnabled(enabled: Boolean) {
        _trailerDebugEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_DEV_TRAILER_DEBUG, enabled)?.apply()
    }

    // ─── Persistent Cache Size, TTL & Prefetch Setters ───
    fun setCacheMaxSizeMb(mb: Int) {
        val clamped = mb.coerceIn(25, 2048)
        _cacheMaxSizeMb.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_MAX_SIZE_MB, clamped)?.apply()
    }

    fun getCacheMaxBytes(): Long = _cacheMaxSizeMb.value.toLong() * 1024L * 1024L

    fun setCacheCatalogMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(1, 1440)
        _cacheCatalogMinutes.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_CATALOG_MIN, clamped)?.apply()
    }

    fun setCacheMetaHours(hours: Int) {
        val clamped = hours.coerceIn(1, 168)
        _cacheMetaHours.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_META_HOURS, clamped)?.apply()
    }

    fun setCacheStreamsMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(1, 240)
        _cacheStreamsMinutes.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_STREAMS_MIN, clamped)?.apply()
    }

    fun setCacheSubtitlesHours(hours: Int) {
        val clamped = hours.coerceIn(1, 168)
        _cacheSubtitlesHours.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_SUBTITLES_HOURS, clamped)?.apply()
    }

    fun setCacheCreditsHours(hours: Int) {
        val clamped = hours.coerceIn(1, 168)
        _cacheCreditsHours.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_CREDITS_HOURS, clamped)?.apply()
    }

    fun setCacheTrailerHours(hours: Int) {
        val clamped = hours.coerceIn(1, 168)
        _cacheTrailerHours.value = clamped
        prefs?.edit()?.putInt(KEY_CACHE_TRAILER_HOURS, clamped)?.apply()
    }

    fun setPrefetchWifiOnly(enabled: Boolean) {
        _prefetchWifiOnly.value = enabled
        prefs?.edit()?.putBoolean(KEY_PREFETCH_WIFI_ONLY, enabled)?.apply()
    }

    fun setPrefetchStreamsOnSeason(enabled: Boolean) {
        _prefetchStreamsOnSeason.value = enabled
        prefs?.edit()?.putBoolean(KEY_PREFETCH_STREAMS_SEASON, enabled)?.apply()
    }

    fun resetCacheDefaults() {
        setCacheMaxSizeMb(150)
        setCacheCatalogMinutes(20)
        setCacheMetaHours(12)
        setCacheStreamsMinutes(15)
        setCacheSubtitlesHours(12)
        setCacheCreditsHours(24)
        setCacheTrailerHours(24)
        setPrefetchWifiOnly(true)
        setPrefetchStreamsOnSeason(false)
    }

    // ─── Blur & Animation Settings ───
    fun isBlurEnabled(): Boolean = _blurEnabled.value

    fun setBlurEnabled(enabled: Boolean) {
        _blurEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_BLUR_ENABLED, enabled)?.apply()
    }

    fun getBlurQuality(): String = _blurQuality.value

    fun setBlurQuality(quality: String) {
        val normalized = if (quality.equals("Low", ignoreCase = true)) "Low" else "High"
        _blurQuality.value = normalized
        prefs?.edit()?.putString(KEY_BLUR_QUALITY, normalized)?.apply()
    }

    fun getAnimationSpeedScale(): Float = _animationSpeedScale.value

    fun setAnimationSpeedScale(scale: Float) {
        val clamped = scale.coerceIn(0.1f, 3.0f)
        _animationSpeedScale.value = clamped
        prefs?.edit()?.putFloat(KEY_ANIMATION_SPEED, clamped)?.apply()
    }

    fun isReduceAnimations(): Boolean = _reduceAnimations.value

    fun setReduceAnimations(reduce: Boolean) {
        _reduceAnimations.value = reduce
        prefs?.edit()?.putBoolean(KEY_REDUCE_ANIMATIONS, reduce)?.apply()
    }

    // ─── App Auto-Update Settings ───
    fun isAutoUpdateCheckEnabled(): Boolean = _autoUpdateCheckEnabled.value

    fun setAutoUpdateCheckEnabled(enabled: Boolean) {
        _autoUpdateCheckEnabled.value = enabled
        prefs?.edit()?.putBoolean(KEY_UPDATE_AUTO_CHECK, enabled)?.apply()
    }

    fun getLastUpdateCheckAtMs(): Long = prefs?.getLong(KEY_UPDATE_LAST_CHECK_AT, 0L) ?: 0L

    fun setLastUpdateCheckAtMs(timestampMs: Long) {
        prefs?.edit()?.putLong(KEY_UPDATE_LAST_CHECK_AT, timestampMs.coerceAtLeast(0L))?.apply()
    }

    fun getCatalogFreshTtlMs(addonCacheMaxAgeSec: Long? = null): Long {
        if (addonCacheMaxAgeSec != null && addonCacheMaxAgeSec > 0L) {
            return addonCacheMaxAgeSec * 1000L
        }
        return _cacheCatalogMinutes.value.toLong() * 60_000L
    }

    fun getCatalogStaleTtlMs(): Long = _cacheCatalogStaleDays.value.toLong() * 24L * 60L * 60_000L
    fun getMetaFreshTtlMs(): Long = _cacheMetaHours.value.toLong() * 60L * 60_000L
    fun getMetaStaleTtlMs(): Long = _cacheMetaStaleDays.value.toLong() * 24L * 60L * 60_000L
    fun getStreamsFreshTtlMs(): Long = _cacheStreamsMinutes.value.toLong() * 60_000L
    fun getStreamsStaleTtlMs(): Long = _cacheStreamsStaleMinutes.value.toLong() * 60_000L
    fun getSubtitlesFreshTtlMs(): Long = _cacheSubtitlesHours.value.toLong() * 60L * 60_000L
    fun getSubtitlesStaleTtlMs(): Long = 7L * 24L * 60L * 60_000L
    fun getCreditsFreshTtlMs(): Long = _cacheCreditsHours.value.toLong() * 60L * 60_000L
    fun getCreditsStaleTtlMs(): Long = 30L * 24L * 60L * 60_000L
    fun getTrailerFreshTtlMs(): Long = _cacheTrailerHours.value.toLong() * 60L * 60_000L
    fun getTrailerStaleTtlMs(): Long = 30L * 24L * 60L * 60_000L

    // ─── Trailer Cache (24h for hits, 5m for verified empty results) ───
    fun getTrailerCache(cacheKey: String): String? {
        val sp = prefs ?: return null
        val timeKey = "trailer_ts_$cacheKey"
        val valKey = "trailer_val_$cacheKey"
        val timestamp = sp.getLong(timeKey, 0L)
        if (timestamp == 0L) return null
        val cachedVal = sp.getString(valKey, null) ?: return null
        val ttlMs = if (cachedVal == "NONE") 2 * 60 * 1000L else getTrailerFreshTtlMs()
        if (System.currentTimeMillis() - timestamp > ttlMs) {
            return null
        }
        return cachedVal
    }

    fun setTrailerCache(cacheKey: String, trailerData: String) {
        val sp = prefs ?: return
        val timeKey = "trailer_ts_$cacheKey"
        val valKey = "trailer_val_$cacheKey"
        sp.edit()
            .putLong(timeKey, System.currentTimeMillis())
            .putString(valKey, trailerData)
            .apply()
    }

    private fun loadWatchlist(sp: SharedPreferences): List<Meta> {
        val raw = sp.getString(KEY_WATCHLIST, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<Meta>>() {}.type
            gson.fromJson(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadProgress(sp: SharedPreferences): List<WatchProgress> {
        val raw = sp.getString(KEY_PROGRESS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<WatchProgress>>() {}.type
            gson.fromJson(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadRecentSearches(sp: SharedPreferences): List<String> {
        val raw = sp.getString(KEY_RECENT_SEARCHES, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadCustomPlatforms(sp: SharedPreferences): List<PlatformPreset> {
        val raw = sp.getString(KEY_CUSTOM_PLATFORMS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<PlatformPreset>>() {}.type
            gson.fromJson(raw, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setPlaybackMode(mode: String) {
        val normalized = com.sakib.mymoviehouse.playback.PlaybackMode.fromPref(mode).prefValue
        _playbackMode.value = normalized
        prefs?.edit()?.putString(KEY_PLAYBACK_MODE, normalized)?.apply()
    }

    private fun saveHostTtffMedians(medians: Map<String, Long>) {
        val sp = prefs ?: return
        runCatching {
            val capped = medians.entries.take(120).associate { it.key to it.value }
            sp.edit().putString(KEY_HOST_TTFF_MEDIANS, gson.toJson(capped)).apply()
        }
    }

    private fun loadHostTtffMedians(sp: SharedPreferences): Map<String, Long> {
        val raw = sp.getString(KEY_HOST_TTFF_MEDIANS, null) ?: return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            gson.fromJson<Map<String, Long>>(raw, type) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun loadWifiOnlyHosts(sp: SharedPreferences): Set<String> {
        val raw = sp.getString(KEY_DL_WIFI_ONLY_HOSTS, null) ?: return emptySet()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            (gson.fromJson<List<String>>(raw, type) ?: emptyList())
                .mapNotNull { normalizeHostKey(it).takeIf(String::isNotBlank) }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }
}
