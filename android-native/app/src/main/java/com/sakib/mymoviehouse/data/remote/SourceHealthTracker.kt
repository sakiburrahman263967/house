package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks consecutive network/parse failures for enabled Stremio addons and CloudStream repositories.
 * After [FAILURE_THRESHOLD] consecutive failures, automatically disables the dead source in
 * [LocalSourcesStore] and notifies the user visibly via Snackbar.
 */
object SourceHealthTracker {

    const val FAILURE_THRESHOLD = 3

    private val syntheticAddonIds = setOf("lookup", "cinemeta_fallback")

    private val addonFailures = ConcurrentHashMap<String, Int>()
    private val repoFailures = ConcurrentHashMap<String, Int>()

    private val _disabledNotifications = MutableStateFlow<String?>(null)
    val disabledNotifications: StateFlow<String?> = _disabledNotifications.asStateFlow()

    fun clearNotification() {
        _disabledNotifications.value = null
    }

    fun recordAddonSuccess(addonId: String) {
        val cleanId = addonId.trim()
        if (cleanId.isEmpty() || cleanId in syntheticAddonIds) return
        addonFailures.remove(cleanId)
    }

    fun recordAddonFailure(addonId: String, addonName: String? = null) {
        val cleanId = addonId.trim()
        if (cleanId.isEmpty() || cleanId in syntheticAddonIds) return
        val enabledAddon = LocalSourcesStore.getAddons().firstOrNull { it.id == cleanId && it.enabled } ?: return
        val nextCount = addonFailures.compute(cleanId) { _, prev -> (prev ?: 0) + 1 } ?: 1
        if (nextCount >= FAILURE_THRESHOLD) {
            addonFailures.remove(cleanId)
            val label = addonName?.takeIf { it.isNotBlank() } ?: enabledAddon.name.ifBlank { cleanId }
            LocalSourcesStore.setAddonEnabled(cleanId, false)
            val msg = "Disabled dead addon: $label"
            AppLogger.addon("auto-disabled dead addon id=$cleanId after $nextCount consecutive failures")
            _disabledNotifications.value = msg
            DownloadManager.emitSnackbar(msg)
        }
    }

    fun recordRepoSuccess(repoId: String) {
        val cleanId = repoId.trim()
        if (cleanId.isEmpty()) return
        repoFailures.remove(cleanId)
    }

    fun recordRepoFailure(repoId: String, repoName: String? = null) {
        val cleanId = repoId.trim()
        if (cleanId.isEmpty()) return
        val enabledRepo = LocalSourcesStore.getCloudStreamRepos().firstOrNull { it.id == cleanId && it.enabled } ?: return
        val nextCount = repoFailures.compute(cleanId) { _, prev -> (prev ?: 0) + 1 } ?: 1
        if (nextCount >= FAILURE_THRESHOLD) {
            repoFailures.remove(cleanId)
            val label = repoName?.takeIf { it.isNotBlank() } ?: enabledRepo.name.ifBlank { cleanId }
            LocalSourcesStore.setCloudStreamRepoEnabled(cleanId, false)
            val msg = "Disabled dead repository: $label"
            AppLogger.providersWarn("auto-disabled dead CloudStream repo id=$cleanId after $nextCount consecutive failures")
            _disabledNotifications.value = msg
            DownloadManager.emitSnackbar(msg)
        }
    }

    fun getAddonFailureCount(addonId: String): Int = addonFailures[addonId.trim()] ?: 0

    fun getRepoFailureCount(repoId: String): Int = repoFailures[repoId.trim()] ?: 0
}
