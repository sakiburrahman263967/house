package com.sakib.mymoviehouse.ui.browser

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

const val ABOUT_HOME = "about:home"

data class BrowserBookmark(
    val id: String,
    val title: String,
    val url: String,
    val createdAt: Long = System.currentTimeMillis(),
)

data class BrowserHistoryEntry(
    val id: String,
    val title: String,
    val url: String,
    val visitedAt: Long = System.currentTimeMillis(),
)

data class BrowserUserscript(
    val id: String,
    val name: String,
    val matchPattern: String,
    val code: String,
    val enabled: Boolean = true,
)

enum class BrowserSearchEngine(
    val id: String,
    val label: String,
    val searchUrlPrefix: String,
) {
    GOOGLE("google", "Google", "https://www.google.com/search?q="),
    DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q="),
    BING("bing", "Bing", "https://www.bing.com/search?q="),
    BRAVE("brave", "Brave Search", "https://search.brave.com/search?q="),
    YOUTUBE("youtube", "YouTube", "https://m.youtube.com/results?search_query="),
    ;

    companion object {
        fun fromId(id: String?): BrowserSearchEngine =
            entries.firstOrNull { it.id == id } ?: GOOGLE
    }
}

enum class BrowserUserAgentPreset(
    val id: String,
    val label: String,
    val uaString: String?,
) {
    DEFAULT("default", "System WebView", null),
    MOBILE_CHROME(
        "mobile_chrome",
        "Chrome Android",
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
    ),
    DESKTOP_CHROME(
        "desktop_chrome",
        "Desktop Chrome",
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    ),
    SAFARI_IOS(
        "safari_ios",
        "iPhone Safari",
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
    ),
    CUSTOM("custom", "Custom UA", null),
    ;

    companion object {
        fun fromId(id: String?): BrowserUserAgentPreset =
            entries.firstOrNull { it.id == id } ?: MOBILE_CHROME
    }
}

data class BrowserSettingsState(
    val searchEngineId: String = BrowserSearchEngine.GOOGLE.id,
    val userAgentPresetId: String = BrowserUserAgentPreset.MOBILE_CHROME.id,
    val customUserAgent: String = "",
    val adBlockEnabled: Boolean = true,
    val popupGuardEnabled: Boolean = true,
    val forceDarkMode: Boolean = false,
    val bottomToolbar: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val customAdBlockRules: List<String> = emptyList(),
)

object BrowserStore {
    private const val PREFS_NAME = "mmh_xbrowser_prefs"
    private const val KEY_BOOKMARKS = "bookmarks_v1"
    private const val KEY_BOOKMARKS_SEEDED = "bookmarks_seeded_v1"
    private const val KEY_HISTORY = "history_v1"
    private const val KEY_USERSCRIPTS = "userscripts_v1"
    private const val KEY_USERSCRIPTS_SEEDED = "userscripts_seeded_v1"
    private const val KEY_SETTINGS = "settings_v1"
    private const val MAX_HISTORY = 300

    private val gson = Gson()
    private var prefs: SharedPreferences? = null

    private val _bookmarks = MutableStateFlow<List<BrowserBookmark>>(emptyList())
    val bookmarks: StateFlow<List<BrowserBookmark>> = _bookmarks.asStateFlow()

    private val _history = MutableStateFlow<List<BrowserHistoryEntry>>(emptyList())
    val history: StateFlow<List<BrowserHistoryEntry>> = _history.asStateFlow()

    private val _userscripts = MutableStateFlow<List<BrowserUserscript>>(emptyList())
    val userscripts: StateFlow<List<BrowserUserscript>> = _userscripts.asStateFlow()

    private val _settings = MutableStateFlow(BrowserSettingsState())
    val settings: StateFlow<BrowserSettingsState> = _settings.asStateFlow()

    private val defaultBookmarks = listOf(
        BrowserBookmark("bm_google", "Google", "https://www.google.com"),
        BrowserBookmark("bm_youtube", "YouTube", "https://www.youtube.com"),
        BrowserBookmark("bm_stremio", "Stremio Addons", "https://stremio-addons.net"),
        BrowserBookmark("bm_archive", "Internet Archive", "https://archive.org"),
        BrowserBookmark("bm_github", "GitHub", "https://github.com"),
    )

    private val defaultUserscripts = listOf(
        BrowserUserscript(
            id = "us_video_controls",
            name = "Show HTML5 Video Controls",
            matchPattern = "*",
            code = """
                (function(){
                  document.querySelectorAll('video').forEach(function(v){
                    v.controls = true;
                  });
                })();
            """.trimIndent(),
            enabled = true,
        ),
        BrowserUserscript(
            id = "us_enable_copy",
            name = "Unlock Text Selection & Copy",
            matchPattern = "*",
            code = """
                (function(){
                  var s = document.getElementById('__mmh_unlock_copy');
                  if (!s) {
                    s = document.createElement('style');
                    s.id = '__mmh_unlock_copy';
                    s.textContent = '*{user-select:text !important;-webkit-user-select:text !important;}';
                    (document.head || document.documentElement).appendChild(s);
                  }
                  ['copy','cut','paste','selectstart','contextmenu'].forEach(function(ev){
                    window.addEventListener(ev, function(e){ e.stopPropagation(); }, true);
                  });
                })();
            """.trimIndent(),
            enabled = false,
        ),
    )

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp

        // Load or seed bookmarks
        val bmSeeded = sp.getBoolean(KEY_BOOKMARKS_SEEDED, false)
        val rawBookmarks = sp.getString(KEY_BOOKMARKS, null)
        val parsedBookmarks = runCatching {
            if (rawBookmarks.isNullOrBlank()) null
            else gson.fromJson<List<BrowserBookmark>>(
                rawBookmarks,
                object : TypeToken<List<BrowserBookmark>>() {}.type,
            )
        }.getOrNull()

        if (!bmSeeded && parsedBookmarks == null) {
            _bookmarks.value = defaultBookmarks
            sp.edit()
                .putString(KEY_BOOKMARKS, gson.toJson(defaultBookmarks))
                .putBoolean(KEY_BOOKMARKS_SEEDED, true)
                .apply()
        } else {
            _bookmarks.value = parsedBookmarks.orEmpty()
        }

        // Load history
        val rawHistory = sp.getString(KEY_HISTORY, null)
        _history.value = runCatching {
            if (rawHistory.isNullOrBlank()) emptyList()
            else gson.fromJson<List<BrowserHistoryEntry>>(
                rawHistory,
                object : TypeToken<List<BrowserHistoryEntry>>() {}.type,
            ).orEmpty()
        }.getOrDefault(emptyList())

        // Load or seed userscripts
        val usSeeded = sp.getBoolean(KEY_USERSCRIPTS_SEEDED, false)
        val rawScripts = sp.getString(KEY_USERSCRIPTS, null)
        val parsedScripts = runCatching {
            if (rawScripts.isNullOrBlank()) null
            else gson.fromJson<List<BrowserUserscript>>(
                rawScripts,
                object : TypeToken<List<BrowserUserscript>>() {}.type,
            )
        }.getOrNull()

        if (!usSeeded && parsedScripts == null) {
            _userscripts.value = defaultUserscripts
            sp.edit()
                .putString(KEY_USERSCRIPTS, gson.toJson(defaultUserscripts))
                .putBoolean(KEY_USERSCRIPTS_SEEDED, true)
                .apply()
        } else {
            _userscripts.value = parsedScripts.orEmpty()
        }

        // Load settings
        val rawSettings = sp.getString(KEY_SETTINGS, null)
        _settings.value = runCatching {
            if (rawSettings.isNullOrBlank()) BrowserSettingsState()
            else gson.fromJson(rawSettings, BrowserSettingsState::class.java) ?: BrowserSettingsState()
        }.getOrDefault(BrowserSettingsState())
    }

    private fun saveBookmarks(list: List<BrowserBookmark>) {
        val clean = list.toList()
        _bookmarks.value = clean
        prefs?.edit()
            ?.putString(KEY_BOOKMARKS, gson.toJson(clean))
            ?.putBoolean(KEY_BOOKMARKS_SEEDED, true)
            ?.apply()
    }

    private fun saveHistory(list: List<BrowserHistoryEntry>) {
        val clean = list.take(MAX_HISTORY)
        _history.value = clean
        prefs?.edit()?.putString(KEY_HISTORY, gson.toJson(clean))?.apply()
    }

    private fun saveUserscripts(list: List<BrowserUserscript>) {
        val clean = list.toList()
        _userscripts.value = clean
        prefs?.edit()
            ?.putString(KEY_USERSCRIPTS, gson.toJson(clean))
            ?.putBoolean(KEY_USERSCRIPTS_SEEDED, true)
            ?.apply()
    }

    private fun saveSettings(state: BrowserSettingsState) {
        _settings.value = state
        prefs?.edit()?.putString(KEY_SETTINGS, gson.toJson(state))?.apply()
    }

    fun isBookmarked(url: String): Boolean {
        val norm = normalizeUrlForCompare(url)
        return _bookmarks.value.any { normalizeUrlForCompare(it.url) == norm }
    }

    fun toggleBookmark(title: String, url: String): Boolean {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || cleanUrl == ABOUT_HOME) return false
        val norm = normalizeUrlForCompare(cleanUrl)
        val existing = _bookmarks.value.firstOrNull { normalizeUrlForCompare(it.url) == norm }
        return if (existing != null) {
            saveBookmarks(_bookmarks.value.filterNot { it.id == existing.id })
            false
        } else {
            val cleanTitle = title.trim().ifBlank { Uri.parse(cleanUrl).host ?: cleanUrl }
            val entry = BrowserBookmark(
                id = "bm_${UUID.randomUUID().toString().take(8)}",
                title = cleanTitle,
                url = cleanUrl,
            )
            saveBookmarks(listOf(entry) + _bookmarks.value)
            true
        }
    }

    fun addBookmark(title: String, url: String) {
        val cleanUrl = resolveSearchOrUrl(url, _settings.value.searchEngineId)
        if (cleanUrl == ABOUT_HOME) return
        val norm = normalizeUrlForCompare(cleanUrl)
        val cleanTitle = title.trim().ifBlank { Uri.parse(cleanUrl).host ?: cleanUrl }
        val filtered = _bookmarks.value.filterNot { normalizeUrlForCompare(it.url) == norm }
        val created = BrowserBookmark(
            id = "bm_${UUID.randomUUID().toString().take(8)}",
            title = cleanTitle,
            url = cleanUrl,
        )
        saveBookmarks(listOf(created) + filtered)
    }

    fun removeBookmark(id: String) {
        saveBookmarks(_bookmarks.value.filterNot { it.id == id })
    }

    fun recordHistory(title: String, url: String) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return
        }
        val cleanTitle = title.trim().ifBlank { Uri.parse(cleanUrl).host ?: cleanUrl }
        val current = _history.value
        if (current.firstOrNull()?.url == cleanUrl) {
            // Update title if previously only had raw URL
            val updatedFirst = current.first().copy(
                title = if (cleanTitle.isNotBlank()) cleanTitle else current.first().title,
                visitedAt = System.currentTimeMillis(),
            )
            saveHistory(listOf(updatedFirst) + current.drop(1))
            return
        }
        val entry = BrowserHistoryEntry(
            id = "hi_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
            title = cleanTitle,
            url = cleanUrl,
        )
        saveHistory(listOf(entry) + current)
    }

    fun removeHistoryEntry(id: String) {
        saveHistory(_history.value.filterNot { it.id == id })
    }

    fun clearHistory() {
        saveHistory(emptyList())
    }

    fun addUserscript(name: String, matchPattern: String, code: String): BrowserUserscript {
        val script = BrowserUserscript(
            id = "us_${UUID.randomUUID().toString().take(8)}",
            name = name.trim().ifBlank { "Custom Script" },
            matchPattern = matchPattern.trim().ifBlank { "*" },
            code = code,
            enabled = true,
        )
        saveUserscripts(listOf(script) + _userscripts.value)
        return script
    }

    fun updateUserscript(script: BrowserUserscript) {
        val updated = _userscripts.value.map { if (it.id == script.id) script else it }
        saveUserscripts(updated)
    }

    fun toggleUserscript(id: String) {
        saveUserscripts(
            _userscripts.value.map { if (it.id == id) it.copy(enabled = !it.enabled) else it },
        )
    }

    fun removeUserscript(id: String) {
        saveUserscripts(_userscripts.value.filterNot { it.id == id })
    }

    fun updateSettings(transform: (BrowserSettingsState) -> BrowserSettingsState) {
        saveSettings(transform(_settings.value))
    }

    fun addCustomAdRule(rule: String) {
        val clean = rule.trim()
        if (clean.isBlank()) return
        val current = _settings.value
        if (current.customAdBlockRules.any { it.equals(clean, ignoreCase = true) }) return
        saveSettings(current.copy(customAdBlockRules = listOf(clean) + current.customAdBlockRules))
    }

    fun removeCustomAdRule(rule: String) {
        val current = _settings.value
        saveSettings(current.copy(customAdBlockRules = current.customAdBlockRules.filterNot { it == rule }))
    }

    fun matchingUserscriptsFor(url: String): List<BrowserUserscript> {
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) {
            return emptyList()
        }
        return _userscripts.value.filter { it.enabled && matchesWildcardPattern(it.matchPattern, url) }
    }

    fun matchesWildcardPattern(pattern: String, url: String): Boolean {
        val p = pattern.trim()
        if (p.isBlank() || p == "*" || p == "*://*/*") return true
        val lowerUrl = url.lowercase(Locale.ROOT)
        val tokens = p.lowercase(Locale.ROOT).split('*').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        var index = 0
        val mustMatchStart = !p.startsWith('*')
        val mustMatchEnd = !p.endsWith('*')
        for ((i, token) in tokens.withIndex()) {
            val found = lowerUrl.indexOf(token, index)
            if (found < 0) return false
            if (i == 0 && mustMatchStart && found != 0) return false
            index = found + token.length
        }
        if (mustMatchEnd) {
            val last = tokens.last()
            return lowerUrl.endsWith(last)
        }
        return true
    }

    fun resolveSearchOrUrl(rawInput: String, searchEngineId: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank() || trimmed.equals(ABOUT_HOME, ignoreCase = true)) {
            return ABOUT_HOME
        }
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("javascript:", ignoreCase = true) ||
            trimmed.startsWith("about:", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true)
        ) {
            return trimmed
        }
        // Check if input looks like a domain / IP / host:port without spaces
        val hasSpaces = trimmed.contains(' ')
        val hostPart = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
        val looksLikeDomain = !hasSpaces && (
            hostPart.contains('.') &&
                !hostPart.startsWith('.') &&
                !hostPart.endsWith('.') &&
                hostPart.substringAfterLast('.').length >= 2 ||
                hostPart.startsWith("localhost", ignoreCase = true)
            )
        if (looksLikeDomain) {
            return "https://$trimmed"
        }
        val engine = BrowserSearchEngine.fromId(searchEngineId)
        return engine.searchUrlPrefix + Uri.encode(trimmed)
    }

    fun resolveUserAgent(
        settings: BrowserSettingsState,
        tabDesktopMode: Boolean,
        defaultWebViewUa: String,
    ): String {
        if (tabDesktopMode) {
            return BrowserUserAgentPreset.DESKTOP_CHROME.uaString ?: defaultWebViewUa
        }
        val preset = BrowserUserAgentPreset.fromId(settings.userAgentPresetId)
        return when (preset) {
            BrowserUserAgentPreset.CUSTOM -> settings.customUserAgent.trim().ifBlank { defaultWebViewUa }
            BrowserUserAgentPreset.DEFAULT -> defaultWebViewUa
            else -> preset.uaString ?: defaultWebViewUa
        }
    }

    private fun normalizeUrlForCompare(url: String): String =
        url.trim().trimEnd('/').lowercase(Locale.ROOT)
}
