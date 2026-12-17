package com.sakib.mymoviehouse.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sakib.mymoviehouse.BuildConfig
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.PRESET_ADDONS
import com.sakib.mymoviehouse.data.model.PRESET_CLOUDSTREAM_REPOS
import com.sakib.mymoviehouse.data.model.ProviderResourceItem
import com.sakib.mymoviehouse.download.AppStorageVolume
import com.sakib.mymoviehouse.download.DeviceStorageInfo
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.ResolvedSaveLocation
import com.sakib.mymoviehouse.download.SaveLocationType
import com.sakib.mymoviehouse.download.SizeRangeReducer
import com.sakib.mymoviehouse.download.StorageVolumeHelper
import com.sakib.mymoviehouse.ui.components.AboutDeveloperCard
import com.sakib.mymoviehouse.ui.components.QualitySizeLangPicker
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.update.AppUpdateManager
import com.sakib.mymoviehouse.update.UpdateUiState
import com.sakib.mymoviehouse.viewmodel.SettingsGroup
import com.sakib.mymoviehouse.viewmodel.SettingsUiState
import com.sakib.mymoviehouse.viewmodel.SettingsViewModel
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(),
    onOpenLiveTv: () -> Unit = {},
    onOpenAddons: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val preferredQuality by viewModel.preferredQuality.collectAsStateWithLifecycle()
    val preferredAudio by viewModel.preferredAudio.collectAsStateWithLifecycle()
    val playbackMode by viewModel.playbackMode.collectAsStateWithLifecycle()
    val watchlist by viewModel.watchlistCount.collectAsStateWithLifecycle()
    val continueWatching by viewModel.progressCount.collectAsStateWithLifecycle()
    val trailerDebugEnabled by viewModel.trailerDebugEnabled.collectAsStateWithLifecycle()

    val dlQuality by viewModel.downloadQuality.collectAsStateWithLifecycle()
    val dlAudio by viewModel.downloadAudio.collectAsStateWithLifecycle()
    val dlConnections by viewModel.downloadConnections.collectAsStateWithLifecycle()
    val dlSimultaneous by viewModel.downloadSimultaneous.collectAsStateWithLifecycle()
    val dlSpeedLimitKbps by viewModel.downloadSpeedLimitKbps.collectAsStateWithLifecycle()
    val dlWifiOnly by viewModel.downloadWifiOnly.collectAsStateWithLifecycle()
    val dlAllowMobile by viewModel.downloadAllowMobile.collectAsStateWithLifecycle()
    val dlMultiNetworkBoost by viewModel.downloadMultiNetworkBoost.collectAsStateWithLifecycle()
    val dlUseLegacyEngine by viewModel.downloadUseLegacyEngine.collectAsStateWithLifecycle()
    val dlRetryCount by viewModel.downloadRetryCount.collectAsStateWithLifecycle()
    val dlStallTimeout by viewModel.downloadStallTimeout.collectAsStateWithLifecycle()
    val dlStorageLocation by viewModel.downloadStorageLocation.collectAsStateWithLifecycle()
    val dlSaveLocTypeRaw by viewModel.saveLocationType.collectAsStateWithLifecycle()
    val dlSaveTreeUriRaw by viewModel.saveTreeUri.collectAsStateWithLifecycle()
    val dlWifiOnlyHosts by viewModel.downloadWifiOnlyHosts.collectAsStateWithLifecycle()
    val dlEngine by viewModel.downloadEngine.collectAsStateWithLifecycle()
    val dlTestUrl by viewModel.downloadTestUrl.collectAsStateWithLifecycle()
    val cacheStats by viewModel.cacheStats.collectAsStateWithLifecycle()
    val cacheMaxSizeMb by viewModel.cacheMaxSizeMb.collectAsStateWithLifecycle()
    val cacheCatalogMinutes by viewModel.cacheCatalogMinutes.collectAsStateWithLifecycle()
    val cacheMetaHours by viewModel.cacheMetaHours.collectAsStateWithLifecycle()
    val cacheStreamsMinutes by viewModel.cacheStreamsMinutes.collectAsStateWithLifecycle()
    val cacheSubtitlesHours by viewModel.cacheSubtitlesHours.collectAsStateWithLifecycle()
    val cacheCreditsHours by viewModel.cacheCreditsHours.collectAsStateWithLifecycle()
    val cacheTrailerHours by viewModel.cacheTrailerHours.collectAsStateWithLifecycle()
    val prefetchWifiOnly by viewModel.prefetchWifiOnly.collectAsStateWithLifecycle()
    val prefetchStreamsOnSeason by viewModel.prefetchStreamsOnSeason.collectAsStateWithLifecycle()
    val isSelfTesting by viewModel.isSelfTesting.collectAsStateWithLifecycle()
    val selfTestSteps by viewModel.selfTestSteps.collectAsStateWithLifecycle()
    val selfTestReport by viewModel.selfTestReport.collectAsStateWithLifecycle()
    val compareResult by viewModel.compareResult.collectAsStateWithLifecycle()
    val compareStatusText by viewModel.compareStatusText.collectAsStateWithLifecycle()
    var newWifiHostInput by remember { mutableStateOf("") }
    var copiedReportNotice by remember { mutableStateOf(false) }
    var showCacheAdvanced by remember { mutableStateOf(false) }

    // Form states lifted smoothly above LazyColumn so typing never resets on scroll
    var customAddonUrl by remember { mutableStateOf("") }
    var customAddonName by remember { mutableStateOf("") }

    var iptvMode by remember { mutableStateOf("url") } // url | upload | raw | xtream
    var iptvName by remember { mutableStateOf("") }
    var iptvUrl by remember { mutableStateOf("") }
    var iptvRaw by remember { mutableStateOf("") }
    var uploadedFileName by remember { mutableStateOf("") }
    var uploadedRawContent by remember { mutableStateOf("") }
    var xtreamServer by remember { mutableStateOf("") }
    var xtreamUser by remember { mutableStateOf("") }
    var xtreamPass by remember { mutableStateOf("") }

    var csRepoUrl by remember { mutableStateOf("") }
    var ftpUrl by remember { mutableStateOf("") }
    var embyName by remember { mutableStateOf("") }
    var embyUrl by remember { mutableStateOf("") }
    var embyToken by remember { mutableStateOf("") }
    var embyUser by remember { mutableStateOf("") }
    var embyPass by remember { mutableStateOf("") }

    val groupedHomeCatalogs = remember(state.allCatalogs, state.catalogSourceFilter, state.sectionSearch) {
        val q = state.sectionSearch.trim().lowercase()
        state.allCatalogs.filter { cat ->
            val matchesSource = when (state.catalogSourceFilter) {
                "stremio" -> (cat.sourceType == "stremio" || (!cat.addonId.orEmpty().startsWith("cloudstream") && !cat.addonId.orEmpty().startsWith("cs_")))
                "cloudstream" -> (cat.sourceType == "cloudstream" || cat.addonId.orEmpty().startsWith("cloudstream") || cat.addonId.orEmpty().startsWith("cs_"))
                "adult" -> SettingsViewModel.isAdultCatalogDef(cat)
                else -> true
            }
            val matchesSearch = q.isEmpty() ||
                cat.name.lowercase().contains(q) ||
                (cat.addonName?.lowercase()?.contains(q) == true) ||
                SettingsViewModel.catalogGroupName(cat).lowercase().contains(q) ||
                cat.type.lowercase().contains(q)
            matchesSource && matchesSearch
        }.groupBy { SettingsViewModel.catalogGroupName(it) }.entries.toList()
    }

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val m3uFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val resolvedName = runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && cursor.moveToFirst()) cursor.getString(nameIdx) else null
                }
            }.getOrNull() ?: (uri.lastPathSegment ?: "playlist.m3u")

            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }.getOrDefault("")

            uploadedFileName = resolvedName
            uploadedRawContent = content
            if (iptvName.isBlank()) {
                iptvName = resolvedName.substringBeforeLast(".")
            }
        }
    }

    BackHandler(enabled = state.activeGroup != null) {
        viewModel.openGroup(null)
    }

    val scopeSectionIds = state.activeGroup?.sectionIds ?: SettingsGroup.allSectionIds
    val anyExpandedInScope = scopeSectionIds.any { state.sectionExpandedMap[it] == true }

    Box(modifier = modifier.fillMaxSize()) {
        // Marble top-area backdrop behind the header (fades to Black below).
        com.sakib.mymoviehouse.ui.theme.MarbleBackground(
            modifier = Modifier.fillMaxSize(),
            intensity = 0.65f,
            topFade = true,
        )
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header + Collapse All + Reload
        item(key = "settings_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.activeGroup?.label ?: "Settings & Admin Hub",
                        color = GlassColors.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "100% On-Device Control Center",
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassPillButton(onClick = { viewModel.toggleAllSections(scopeSectionIds) }) {
                        Text(
                            text = if (anyExpandedInScope) "Collapse All" else "Expand All",
                            color = GlassColors.AccentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        )
                    }
                    GlassPillButton(onClick = { viewModel.loadLocalConfig() }) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Reload Config",
                            tint = GlassColors.TextSecondary,
                            modifier = Modifier.padding(9.dp).size(18.dp),
                        )
                    }
                }
            }
        }

        // Telegram-style Slide Theme Toggle (Neomorphism White <-> Mixed Marble Dark)
        item(key = "telegram_theme_switcher") {
            val isLightTheme by com.sakib.mymoviehouse.ui.theme.ThemeStore.isLight.collectAsStateWithLifecycle()
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                contentPadding = 14.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = if (isLightTheme) "Neomorphism White Theme" else "Mixed Marble Dark Theme",
                            color = GlassColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "Slide or tap switch to change app theme",
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                        )
                    }
                    com.sakib.mymoviehouse.ui.theme.TelegramThemeSwitch()
                }
            }
        }

        // Back bar when inside a parent Settings Group
        if (state.activeGroup != null) {
            item(key = "group_back_bar") {
                GlassPillButton(
                    onClick = { viewModel.openGroup(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "All Settings Groups",
                            tint = GlassColors.AccentCyan,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "All Setting Groups",
                            color = GlassColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        } else {
            // On-Device Engine Status Pill on Root Settings View
            item(key = "on_device_engine_pill") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = 12.dp,
                    borderColor = GlassColors.Emerald.copy(alpha = 0.45f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Filled.Memory, null, tint = GlassColors.Emerald, modifier = Modifier.size(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Standalone On-Device Engine Active", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(
                                text = if (state.isLocalProxyRunning) {
                                    "Proxy ${state.localProxyUrl} • ${state.loadedCs3Keys.size} .cs3 loaded • Auto Backup ON"
                                } else {
                                    "Direct OkHttp / Jsoup / DexClassLoader / MPV • Auto Backup ON"
                                },
                                color = GlassColors.AccentCyan,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }

        // Blur & Animation Settings
        item(key = "blur_animation_settings") {
            val blurEnabled by PrefsStore.blurEnabled.collectAsStateWithLifecycle()
            val blurQuality by PrefsStore.blurQuality.collectAsStateWithLifecycle()
            val reduceAnimations by PrefsStore.reduceAnimations.collectAsStateWithLifecycle()
            val animSpeed by PrefsStore.animationSpeedScale.collectAsStateWithLifecycle()

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                contentPadding = 16.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "Blur & Animation",
                        color = GlassColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable backdrop blur", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Bottom nav bar only. Off on API < 31.", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        }
                        Switch(
                            checked = blurEnabled,
                            onCheckedChange = { PrefsStore.setBlurEnabled(it) },
                            colors = androidx.compose.material3.SwitchDefaults.colors(
                                checkedThumbColor = GlassColors.Black,
                                checkedTrackColor = GlassColors.AccentCyan,
                            ),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Blur quality", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("High = 48px radius + grain, Low = 24px", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        }
                        GlassPillButton(
                            onClick = { PrefsStore.setBlurQuality(if (blurQuality == "High") "Low" else "High") },
                            containerColor = if (blurQuality == "High") GlassColors.PrimaryContainer else GlassColors.SurfaceVariant,
                        ) {
                            Text(
                                text = blurQuality,
                                color = GlassColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Reduce animations", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Scale all animation durations", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        }
                        Switch(
                            checked = reduceAnimations,
                            onCheckedChange = { PrefsStore.setReduceAnimations(it) },
                            colors = androidx.compose.material3.SwitchDefaults.colors(
                                checkedThumbColor = GlassColors.Black,
                                checkedTrackColor = GlassColors.AccentCyan,
                            ),
                        )
                    }
                    if (!reduceAnimations) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Animation speed", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text("${(animSpeed * 100).toInt()}% of normal", color = GlassColors.TextTertiary, fontSize = 10.sp)
                            }
                            // Simple speed picker as pills
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0.5f to "0.5x", 1.0f to "1x", 1.5f to "1.5f").forEach { (scale, label) ->
                                    val sel = kotlin.math.abs(animSpeed - scale) < 0.001f
                                    GlassPillButton(
                                        onClick = { PrefsStore.setAnimationSpeedScale(scale) },
                                        containerColor = if (sel) GlassColors.PrimaryContainer else GlassColors.SurfaceVariant,
                                    ) {
                                        Text(
                                            text = label,
                                            color = GlassColors.TextPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Feedback Status Banner
        if (!state.statusMessage.isNullOrBlank()) {
            item(key = "admin_status_banner") {
                val color = if (state.isStatusError) GlassColors.Rose else GlassColors.Emerald
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = 12.dp,
                    borderColor = color,
                ) {
                    Text(
                        text = state.statusMessage.orEmpty(),
                        color = color,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        when (state.activeGroup) {
            null -> {
                items(SettingsGroup.entries, key = { it.id }, contentType = { "settings_group" }) { group ->
                    val icon = when (group) {
                        SettingsGroup.PLAYBACK_TRAILERS -> Icons.Filled.Tune
                        SettingsGroup.ADDONS_PROVIDERS -> Icons.Filled.Extension
                        SettingsGroup.CLOUDSTREAM_SERVERS -> Icons.Filled.Cloud
                        SettingsGroup.LIVE_TV_HOME -> Icons.Filled.LiveTv
                        SettingsGroup.DOWNLOADS -> Icons.Filled.FileDownload
                        SettingsGroup.DEVELOPER -> Icons.Filled.Code
                    }
                    val openCount = group.sectionIds.count { state.sectionExpandedMap[it] == true }
                    ParentGroupEntryCard(
                        icon = icon,
                        title = group.label,
                        subtitle = group.subtitle,
                        badge = "$openCount/${group.sectionIds.size} open",
                        onClick = { viewModel.openGroup(group) },
                    )
                }
            }

            SettingsGroup.PLAYBACK_TRAILERS -> {
                item(key = "sec_playback_quality") {
                    val isExp = state.sectionExpandedMap["sec_playback_quality"] ?: true
                        SettingsAccordionCard(
                        title = "Playback Quality & Audio Defaults",
                        subtitle = "Mode: ${com.sakib.mymoviehouse.playback.PlaybackMode.fromPref(playbackMode).displayLabel} • Quality: ${preferredQuality.uppercase()}",
                        isExpanded = isExp,
                        onToggle = { viewModel.toggleSectionExpanded("sec_playback_quality", defaultExpanded = true) },
                    ) {
                        Text("Play Now Auto-Pick Mode", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.sakib.mymoviehouse.playback.PlaybackMode.entries.forEach { mode ->
                                val selected = com.sakib.mymoviehouse.playback.PlaybackMode.fromPref(playbackMode) == mode
                                GlassPillButton(
                                    onClick = { viewModel.setPlaybackMode(mode.prefValue) },
                                    containerColor = if (selected) GlassColors.AccentCyan.copy(alpha = 0.28f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        mode.displayLabel,
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Text("Preferred Stream Quality", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("auto" to "Auto", "4k" to "4K UHD", "1080p" to "1080p FHD", "720p" to "720p HD").forEach { (key, label) ->
                                val selected = preferredQuality == key
                                GlassPillButton(
                                    onClick = { viewModel.setPreferredQuality(key) },
                                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        label,
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Text("Preferred Audio Language", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("auto" to "Auto", "bn" to "Bangla", "hi" to "Hindi", "en" to "English", "multi" to "Dual Audio").forEach { (key, label) ->
                                val selected = preferredAudio == key
                                GlassPillButton(
                                    onClick = { viewModel.setPreferredAudio(key) },
                                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        label,
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "sec_trailer_settings") {
                    val isExp = state.sectionExpandedMap["sec_trailer_settings"] ?: false
                    SettingsAccordionCard(
                        title = "Autoplay Trailers & Trailer Sound",
                        subtitle = (if (state.autoplayTrailers) "Autoplay ON" else "Autoplay OFF") +
                            " • " + (if (state.trailerSoundMuted) "Muted by default" else "Unmuted"),
                        isExpanded = isExp,
                        onToggle = { viewModel.toggleSectionExpanded("sec_trailer_settings", defaultExpanded = false) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Filled.Movie, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(18.dp))
                                Column {
                                    Text("Autoplay trailers", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Automatically play trailers via YouTubio on details page",
                                        color = GlassColors.TextTertiary,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                            Switch(
                                checked = state.autoplayTrailers,
                                onCheckedChange = { viewModel.setAutoplayTrailers(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Trailer sound", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = if (state.trailerSoundMuted) "Muted by default (tap speaker icon to unmute)" else "Start trailers unmuted",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            GlassPillButton(
                                onClick = { viewModel.setTrailerSoundMuted(!state.trailerSoundMuted) },
                                containerColor = if (!state.trailerSoundMuted) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                                borderColor = if (!state.trailerSoundMuted) GlassColors.AccentCyan else GlassColors.GlassBorder,
                            ) {
                                Text(
                                    text = if (state.trailerSoundMuted) "Muted" else "Unmuted",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }

                item(key = "sec_local_storage") {
                    val isExp = state.sectionExpandedMap["sec_local_storage"] ?: false
                    val effectiveBytes = maxOf(cacheStats.totalBytes, state.apiCacheBytes)
                    val cacheMbLabel = formatStorageSize(effectiveBytes)
                    val capLabel = "$cacheMaxSizeMb MB"
                    SettingsAccordionCard(
                        title = "Storage, Cache & Watchlist",
                        subtitle = "${continueWatching.size} history • ${watchlist.size} saved • $cacheMbLabel / $capLabel",
                        isExpanded = isExp,
                        onToggle = {
                            if (!isExp) viewModel.refreshApiCacheStats()
                            viewModel.toggleSectionExpanded("sec_local_storage", defaultExpanded = false)
                        },
                    ) {
                        Text(
                            text = "Persistent Room HTTP cache ($cacheMbLabel of $capLabel used across ${cacheStats.totalEntries} entries) keeps Home, Series meta, subtitles, and stream lists instant with stale-while-revalidate refresh.",
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassPillButton(onClick = { viewModel.clearApiCache() }) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(14.dp))
                                    Text("Clear cache ($cacheMbLabel)", color = GlassColors.AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            GlassPillButton(onClick = { viewModel.clearContinueWatching() }) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, null, tint = GlassColors.Rose, modifier = Modifier.size(14.dp))
                                    Text("Clear History (${continueWatching.size})", color = GlassColors.Rose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            GlassPillButton(onClick = { viewModel.clearWatchlist() }) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.DeleteOutline, null, tint = GlassColors.Rose, modifier = Modifier.size(14.dp))
                                    Text("Clear Watchlist (${watchlist.size})", color = GlassColors.Rose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Wi-Fi only prefetch", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Background pre-warming of Home metadata & next episode streams skips metered/mobile connections when ON",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = prefetchWifiOnly,
                                onCheckedChange = { viewModel.setPrefetchWifiOnly(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Prefetch streams", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "When selecting a season, also prefetch the 1st episode's stream list in the background (default OFF)",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = prefetchStreamsOnSeason,
                                onCheckedChange = { viewModel.setPrefetchStreamsOnSeason(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }

                        GlassPillButton(
                            onClick = { showCacheAdvanced = !showCacheAdvanced },
                            containerColor = GlassColors.GlassFill,
                            borderColor = GlassColors.GlassBorder,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Advanced cache limits & TTLs",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Icon(
                                    imageVector = if (showCacheAdvanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null,
                                    tint = GlassColors.AccentCyan,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }

                        // Draw-phase fade only (no layout animation inside the LazyColumn item).
                        val cacheAdvancedAlpha = remember { Animatable(0f) }
                        LaunchedEffect(showCacheAdvanced) {
                            cacheAdvancedAlpha.animateTo(
                                targetValue = if (showCacheAdvanced) 1f else 0f,
                                animationSpec = tween(durationMillis = 180),
                            )
                        }
                        if (showCacheAdvanced || cacheAdvancedAlpha.value > 0.01f) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.graphicsLayer { alpha = cacheAdvancedAlpha.value },
                            ) {
                                Text("Cache Size Limit (LRU Eviction)", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(50, 150, 300, 500).forEach { mb ->
                                        val selected = cacheMaxSizeMb == mb
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheMaxSizeMb(mb) },
                                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "${mb} MB",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }

                                Text("Catalogs TTL (else addon cacheMaxAge • stale 7d)", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(10, 20, 60, 180).forEach { mins ->
                                        val selected = cacheCatalogMinutes == mins
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheCatalogMinutes(mins) },
                                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "${mins}m",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }

                                Text("Meta & Episodes TTL (stale 30d)", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(6, 12, 24, 48).forEach { hrs ->
                                        val selected = cacheMetaHours == hrs
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheMetaHours(hrs) },
                                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "${hrs}h",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }

                                Text("Streams TTL (stale 2h • always background-revalidated + health-checked)", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(5, 15, 30, 60).forEach { mins ->
                                        val selected = cacheStreamsMinutes == mins
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheStreamsMinutes(mins) },
                                            containerColor = if (selected) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "${mins}m",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }

                                Text("Subtitles / Cast & Credits / Trailers TTL", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(6, 12, 24).forEach { hrs ->
                                        val selected = cacheSubtitlesHours == hrs
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheSubtitlesHours(hrs) },
                                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "Subs ${hrs}h",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                    listOf(12, 24, 48).forEach { hrs ->
                                        val selected = cacheCreditsHours == hrs
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheCreditsHours(hrs) },
                                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "Cast ${hrs}h",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                    listOf(12, 24, 48).forEach { hrs ->
                                        val selected = cacheTrailerHours == hrs
                                        GlassPillButton(
                                            onClick = { viewModel.setCacheTrailerHours(hrs) },
                                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                        ) {
                                            Text(
                                                "Trailers ${hrs}h",
                                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }

                                GlassPillButton(onClick = { viewModel.resetCacheDefaults() }) {
                                    Text(
                                        "Reset cache defaults (150MB / 20m / 12h / 15m)",
                                        color = GlassColors.AccentCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SettingsGroup.ADDONS_PROVIDERS -> {
                // Addon Management entry (navigates to existing AddonsScreen)
                item(key = "addon_management_entry", contentType = "addon_management_entry") {
                    GlassPillButton(onClick = onOpenAddons) {
                        Text("Addon Management", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
                addImportTabItems(
                    state = state,
                    viewModel = viewModel,
                    customAddonUrl = customAddonUrl,
                    onUrlChange = { customAddonUrl = it },
                    customAddonName = customAddonName,
                    onNameChange = { customAddonName = it },
                    onInstallCustom = {
                        viewModel.installAddon(customAddonUrl, customAddonName)
                        customAddonUrl = ""
                        customAddonName = ""
                    },
                    onInstallPreset = { url, name -> viewModel.installAddon(url, name) },
                )
                installedAddonsTabItems(state = state, viewModel = viewModel)
                providersTabItems(state = state, viewModel = viewModel)
            }

            SettingsGroup.CLOUDSTREAM_SERVERS -> {
                cloudStreamTabItems(
                    state = state,
                    viewModel = viewModel,
                    csRepoUrl = csRepoUrl,
                    onCsRepoUrlChange = { csRepoUrl = it },
                    ftpUrl = ftpUrl,
                    onFtpUrlChange = { ftpUrl = it },
                    embyName = embyName,
                    onEmbyNameChange = { embyName = it },
                    embyUrl = embyUrl,
                    onEmbyUrlChange = { embyUrl = it },
                    embyToken = embyToken,
                    onEmbyTokenChange = { embyToken = it },
                    embyUser = embyUser,
                    onEmbyUserChange = { embyUser = it },
                    embyPass = embyPass,
                    onEmbyPassChange = { embyPass = it },
                    onClearCsRepoUrl = { csRepoUrl = "" },
                    onClearFtp = { ftpUrl = "" },
                    onClearEmby = {
                        embyName = ""
                        embyUrl = ""
                        embyToken = ""
                        embyUser = ""
                        embyPass = ""
                    },
                )
            }

            SettingsGroup.LIVE_TV_HOME -> {
                liveTvTabItems(
                    state = state,
                    viewModel = viewModel,
                    iptvMode = iptvMode,
                    onModeChange = { iptvMode = it },
                    iptvName = iptvName,
                    onNameChange = { iptvName = it },
                    iptvUrl = iptvUrl,
                    onUrlChange = { iptvUrl = it },
                    iptvRaw = iptvRaw,
                    onRawChange = { iptvRaw = it },
                    uploadedFileName = uploadedFileName,
                    uploadedRawContent = uploadedRawContent,
                    onPickM3uFile = { m3uFilePicker.launch("*/*") },
                    xtreamServer = xtreamServer,
                    onXtreamServerChange = { xtreamServer = it },
                    xtreamUser = xtreamUser,
                    onXtreamUserChange = { xtreamUser = it },
                    xtreamPass = xtreamPass,
                    onXtreamPassChange = { xtreamPass = it },
                    onOpenLiveTv = onOpenLiveTv,
                    onResetForms = {
                        iptvName = ""
                        iptvUrl = ""
                        iptvRaw = ""
                        uploadedFileName = ""
                        uploadedRawContent = ""
                        xtreamServer = ""
                        xtreamUser = ""
                        xtreamPass = ""
                    },
                )

                homeCatalogTabItems(
                    state = state,
                    groupedCatalogs = groupedHomeCatalogs,
                    viewModel = viewModel,
                )
            }

            SettingsGroup.DOWNLOADS -> {
                item(key = "sec_downloads_engine") {
                    val isExp = state.sectionExpandedMap["sec_downloads_engine"] ?: true
                    var storageInfo by remember { mutableStateOf<DeviceStorageInfo?>(null) }
                    val downloadDirPath = remember(dlStorageLocation, context) {
                        runCatching { DownloadManager.getDownloadDir(context).absolutePath }.getOrDefault("App Movies/MMH_Downloads")
                    }
                    LaunchedEffect(dlStorageLocation, state.activeGroup) {
                        storageInfo = runCatching { DownloadManager.getStorageInfo(context) }.getOrNull()
                    }
                    val speedLabel = when (dlSpeedLimitKbps) {
                        0L -> "Unlimited"
                        else -> "${(dlSpeedLimitKbps / 1024L).coerceAtLeast(1L)} MB/s"
                    }
                    val boostEligible = !dlWifiOnly && dlAllowMobile

                    SettingsAccordionCard(
                        title = "Multi-Connection Download Engine",
                        subtitle = "${if (dlEngine == PrefsStore.ENGINE_RUST) "Rust" else "Kotlin"} • $dlQuality • $dlConnections conns • $speedLabel",
                        isExpanded = isExp,
                        onToggle = { viewModel.toggleSectionExpanded("sec_downloads_engine", defaultExpanded = true) },
                    ) {
                        Text("Engine", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                PrefsStore.ENGINE_KOTLIN to "Kotlin (stable)",
                                PrefsStore.ENGINE_RUST to "Rust (experimental)",
                            ).forEach { (key, label) ->
                                val selected = dlEngine == key
                                GlassPillButton(
                                    onClick = { viewModel.setDownloadEngine(key) },
                                    containerColor = if (selected) GlassColors.AccentCyan.copy(alpha = 0.28f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        label,
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        if (dlEngine == PrefsStore.ENGINE_RUST && dlMultiNetworkBoost && boostEligible) {
                            Text(
                                text = "Multi-network uses the Kotlin engine",
                                color = GlassColors.Gold,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (dlEngine == PrefsStore.ENGINE_RUST && !BuildConfig.RUST_ENGINE_ENABLED) {
                            Text(
                                text = "Native Rust .so not bundled in this local build (Kotlin fallback active).",
                                color = GlassColors.TextTertiary,
                                fontSize = 10.sp,
                            )
                        }

                        var rangeIsSeries by remember { mutableStateOf(true) }
                        val sizeRangeVer by PrefsStore.sizeRangeVersion.collectAsStateWithLifecycle()
                        val dlRangeSpec = remember(dlQuality, rangeIsSeries, sizeRangeVer) {
                            PrefsStore.getSizeRangeSpec(dlQuality, rangeIsSeries)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Default Quality, Size Range & Audio", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(true to "Series", false to "Movies").forEach { (isSer, lbl) ->
                                    val sel = rangeIsSeries == isSer
                                    GlassPillButton(
                                        onClick = { rangeIsSeries = isSer },
                                        containerColor = if (sel) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                                        borderColor = if (sel) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                    ) {
                                        Text(
                                            text = lbl,
                                            color = if (sel) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        QualitySizeLangPicker(
                            selectedQuality = SizeRangeReducer.canonicalQualityKey(dlQuality),
                            selectedLang = dlAudio,
                            sizeRangeSpec = dlRangeSpec,
                            isSeries = rangeIsSeries,
                            onQualitySelected = { nextQ, _ ->
                                viewModel.setDownloadQuality(nextQ)
                            },
                            onSizeRangeChanged = { /* already persisted in PrefsStore via QualitySizeLangPicker */ },
                            onLangSelected = { nextLang ->
                                viewModel.setDownloadAudio(nextLang)
                            },
                        )

                        Text("Connections per Download (Work-Stealing)", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 4, 8, 12, 16).forEach { count ->
                                val selected = dlConnections == count
                                GlassPillButton(
                                    onClick = { viewModel.setDownloadConnections(count) },
                                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        "$count",
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Text("Simultaneous Queue Downloads", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 3, 4, 5).forEach { count ->
                                val selected = dlSimultaneous == count
                                GlassPillButton(
                                    onClick = { viewModel.setDownloadSimultaneous(count) },
                                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        "$count",
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Text("Speed Limiter", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                0L to "Unlimited",
                                1024L to "1 MB/s",
                                2048L to "2 MB/s",
                                5120L to "5 MB/s",
                                10240L to "10 MB/s",
                            ).forEach { (kbps, label) ->
                                val selected = dlSpeedLimitKbps == kbps
                                GlassPillButton(
                                    onClick = { viewModel.setDownloadSpeedLimitKbps(kbps) },
                                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        label,
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Text("Retries & Stall Timeout", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 5, 8, 12).forEach { retries ->
                                val selected = dlRetryCount == retries
                                GlassPillButton(
                                    onClick = { viewModel.setDownloadRetryCount(retries) },
                                    containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        "$retries retries",
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            listOf(10, 20, 30, 60).forEach { sec ->
                                val selected = dlStallTimeout == sec
                                GlassPillButton(
                                    onClick = { viewModel.setDownloadStallTimeout(sec) },
                                    containerColor = if (selected) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                                    borderColor = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        "${sec}s stall",
                                        color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Wi-Fi only", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Pause queued downloads unless Wi-Fi/Ethernet is active",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = dlWifiOnly,
                                onCheckedChange = { viewModel.setDownloadWifiOnly(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Allow mobile data", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Permit cellular downloads when Wi-Fi is unavailable",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = dlAllowMobile,
                                onCheckedChange = { viewModel.setDownloadAllowMobile(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Wi-Fi + mobile data together",
                                    color = if (boostEligible) GlassColors.TextPrimary else GlassColors.TextTertiary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    if (boostEligible) {
                                        "⚠ Data-usage warning: Uses mobile data alongside Wi-Fi (carrier charges may apply). Private/LAN, user-marked BDIX, and cellular-failed hosts stay Wi-Fi only."
                                    } else {
                                        "Default OFF (data-usage safe). Disable 'Wi-Fi only' and enable 'Allow mobile data' to combine Wi-Fi + mobile data."
                                    },
                                    color = if (dlMultiNetworkBoost && boostEligible) GlassColors.Gold else GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = dlMultiNetworkBoost && boostEligible,
                                enabled = boostEligible,
                                onCheckedChange = { viewModel.setDownloadMultiNetworkBoost(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Emerald),
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "BDIX / Wi-Fi-Only Hosts",
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Mark public-IP BDIX or ISP intranet hosts so mobile data is never used for them even when Wi-Fi + mobile boost is ON.",
                                color = GlassColors.TextTertiary,
                                fontSize = 10.sp,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    GlassInputField(
                                        value = newWifiHostInput,
                                        onValueChange = { newWifiHostInput = it },
                                        placeholder = "e.g. ftp.example.com or 103.x.x.x",
                                    )
                                }
                                AccentPillButton(
                                    onClick = {
                                        if (newWifiHostInput.isNotBlank()) {
                                            viewModel.addDownloadWifiOnlyHost(newWifiHostInput)
                                            newWifiHostInput = ""
                                        }
                                    },
                                    enabled = newWifiHostInput.isNotBlank(),
                                ) {
                                    Text(
                                        "Mark",
                                        color = GlassColors.Black,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    )
                                }
                            }
                            if (dlWifiOnlyHosts.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    dlWifiOnlyHosts.sorted().forEach { host ->
                                        GlassPillButton(
                                            onClick = { viewModel.removeDownloadWifiOnlyHost(host) },
                                            containerColor = GlassColors.AccentCyan.copy(alpha = 0.16f),
                                            borderColor = GlassColors.AccentCyan.copy(alpha = 0.5f),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Text(host, color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                                Icon(Icons.Filled.DeleteOutline, "Remove", tint = GlassColors.Rose, modifier = Modifier.size(13.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Single-connection HTTP GET fallback (no segmentation)", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Uses 1 direct HTTP GET stream without Range headers or parallel chunk splitting",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = dlUseLegacyEngine,
                                onCheckedChange = { viewModel.setDownloadUseLegacyEngine(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }

                        // Q2: Save Location Radio Picker (Internal App / SD Card App / Custom SAF Folder)
                        val activeSaveType = SaveLocationType.fromPref(dlSaveLocTypeRaw)
                        var appVolumes by remember { mutableStateOf<List<AppStorageVolume>>(emptyList()) }
                        var resolvedSaveLoc by remember { mutableStateOf<ResolvedSaveLocation?>(null) }
                        var safFolderStatus by remember { mutableStateOf<String?>(null) }

                        LaunchedEffect(dlSaveLocTypeRaw, dlSaveTreeUriRaw, state.activeGroup) {
                            appVolumes = runCatching { StorageVolumeHelper.getAppStorageVolumes(context) }.getOrDefault(emptyList())
                            resolvedSaveLoc = runCatching {
                                StorageVolumeHelper.resolveCurrentLocation(
                                    context = context,
                                    typeOverride = activeSaveType,
                                    treeUriOverride = dlSaveTreeUriRaw.takeIf { it.isNotBlank() },
                                )
                            }.getOrNull()
                            storageInfo = runCatching { DownloadManager.getStorageInfo(context) }.getOrNull()
                            safFolderStatus = if (dlSaveTreeUriRaw.isNotBlank()) {
                                val check = runCatching {
                                    StorageVolumeHelper.inspectSafTreeUri(context, Uri.parse(dlSaveTreeUriRaw))
                                }.getOrNull()
                                if (check != null && check.accessible) {
                                    "${check.folderDisplayName} (free ${DownloadEngine.formatReadableBytes(check.freeBytes)})"
                                } else {
                                    check?.errorReason ?: "Selected folder unavailable"
                                }
                            } else null
                        }

                        val safTreePicker = rememberLauncherForActivityResult(
                            contract = ActivityResultContracts.OpenDocumentTree(),
                        ) { uri: Uri? ->
                            if (uri != null) {
                                val persisted = StorageVolumeHelper.persistSafPermission(context, uri)
                                if (persisted) {
                                    viewModel.setSaveLocation(SaveLocationType.SAF.prefValue, uri.toString())
                                    DownloadManager.markStorageUnavailableCleared()
                                }
                            }
                        }

                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = 12.dp,
                            borderColor = if (resolvedSaveLoc is ResolvedSaveLocation.Unavailable) {
                                GlassColors.Rose
                            } else {
                                GlassColors.GlassBorder
                            },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Save location", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)

                                (resolvedSaveLoc as? ResolvedSaveLocation.Unavailable)?.let { unavail ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(GlassColors.Rose.copy(alpha = 0.15f))
                                            .padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Filled.Warning, null, tint = GlassColors.Rose, modifier = Modifier.size(16.dp))
                                        Text(unavail.reason, color = GlassColors.Rose, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                // App volumes (Phone storage + SD card if present)
                                appVolumes.forEach { vol ->
                                    val isSel = activeSaveType == vol.type
                                    val freeStr = DownloadEngine.formatReadableBytes(vol.freeBytes)
                                    Surface(
                                        onClick = {
                                            viewModel.setSaveLocation(vol.type.prefValue, null)
                                            DownloadManager.markStorageUnavailableCleared()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSel) GlassColors.Accent.copy(alpha = 0.2f) else GlassColors.GlassFill,
                                        border = BorderStroke(1.dp, if (isSel) GlassColors.Accent else GlassColors.GlassBorder),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            RadioButton(
                                                selected = isSel,
                                                onClick = null,
                                                colors = RadioButtonDefaults.colors(selectedColor = GlassColors.AccentCyan),
                                            )
                                            Icon(
                                                imageVector = if (vol.type == SaveLocationType.APP_SD) Icons.Filled.SdCard else Icons.Filled.Storage,
                                                contentDescription = null,
                                                tint = GlassColors.AccentCyan,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "${vol.label} (free $freeStr)",
                                                    color = GlassColors.TextPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                Text(
                                                    text = "Files in app storage are deleted if the app is uninstalled.",
                                                    color = GlassColors.TextTertiary,
                                                    fontSize = 10.sp,
                                                )
                                            }
                                        }
                                    }
                                }

                                // Custom SAF Folder
                                val isSafSel = activeSaveType == SaveLocationType.SAF
                                Surface(
                                    onClick = { safTreePicker.launch(null) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSafSel) GlassColors.AccentCyan.copy(alpha = 0.18f) else GlassColors.GlassFill,
                                    border = BorderStroke(1.dp, if (isSafSel) GlassColors.AccentCyan else GlassColors.GlassBorder),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        RadioButton(
                                            selected = isSafSel,
                                            onClick = null,
                                            colors = RadioButtonDefaults.colors(selectedColor = GlassColors.AccentCyan),
                                        )
                                        Icon(Icons.Filled.Folder, null, tint = GlassColors.Gold, modifier = Modifier.size(18.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Choose folder...", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = safFolderStatus ?: "Pick Movies/, Download/, or an SD folder via system picker",
                                                color = if (isSafSel && resolvedSaveLoc is ResolvedSaveLocation.Unavailable) {
                                                    GlassColors.Rose
                                                } else {
                                                    GlassColors.AccentCyan
                                                },
                                                fontSize = 10.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = "Choose a folder (Movies or Download) if you want to see the files in your file manager.",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )

                                val freeLabel = storageInfo?.let { formatStorageSize(it.freeBytes) } ?: "Checking..."
                                val usedLabel = storageInfo?.let { formatStorageSize(it.usedByDownloadsBytes) } ?: "--"
                                Text(
                                    text = "Staging dir: $downloadDirPath\nFree: $freeLabel • App cache/downloads used: $usedLabel",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }
                }
            }

            SettingsGroup.DEVELOPER -> {
                item(key = "sec_developer_trailer") {
                    val isExp = state.sectionExpandedMap["sec_developer_trailer"] ?: true
                    SettingsAccordionCard(
                        title = "Developer & Trailer Diagnostics",
                        subtitle = if (trailerDebugEnabled) "Trailer debug ON" else "Trailer debug OFF",
                        isExpanded = isExp,
                        onToggle = { viewModel.toggleSectionExpanded("sec_developer_trailer", defaultExpanded = true) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Trailer debug", color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Show live YouTubio manifest, search count, ytId, stream result, and YouTube player code/state under hero trailer & TRAILER logs (host-only).",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = trailerDebugEnabled,
                                onCheckedChange = { viewModel.setTrailerDebugEnabled(it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                            )
                        }
                    }
                }

                item(key = "sec_developer_cache") {
                    val isExp = state.sectionExpandedMap["sec_developer_cache"] ?: false
                    val hitRateLabel = String.format(Locale.US, "%.1f%%", cacheStats.hitRatePercent)
                    val usedLabel = formatStorageSize(cacheStats.totalBytes)
                    val capLabel = formatStorageSize(cacheStats.maxBytes)
                    SettingsAccordionCard(
                        title = "Cache stats",
                        subtitle = "Hit rate $hitRateLabel • $usedLabel / $capLabel (${cacheStats.totalEntries} entries)",
                        isExpanded = isExp,
                        onToggle = {
                            if (!isExp) viewModel.refreshApiCacheStats()
                            viewModel.toggleSectionExpanded("sec_developer_cache", defaultExpanded = false)
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Hit rate: $hitRateLabel • $usedLabel / $capLabel",
                                color = GlassColors.AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            GlassPillButton(onClick = { viewModel.refreshApiCacheStats() }) {
                                Text(
                                    "Refresh",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                        Text(
                            text = "Fresh hits: ${cacheStats.hitsFresh} • Stale hits: ${cacheStats.hitsStale} • Misses: ${cacheStats.misses} • BG refreshes: ${cacheStats.refreshes} • Fails: ${cacheStats.fails}",
                            color = GlassColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = 10.dp,
                            borderColor = GlassColors.GlassBorder,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Entries per CacheKind (SHA-256 keyed)", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                cacheStats.byKind.forEach { ks ->
                                    Text(
                                        text = "${ks.kind.name}: ${ks.entries} entries (${formatStorageSize(ks.bytes)})",
                                        color = GlassColors.TextTertiary,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "sec_developer_selftest") {
                    val isExp = state.sectionExpandedMap["sec_developer_selftest"] ?: true
                    val activeEngineLabel = if (dlEngine == PrefsStore.ENGINE_RUST) "Rust (experimental)" else "Kotlin (stable)"
                    SettingsAccordionCard(
                        title = "Test download engine",
                        subtitle = "Active engine: $activeEngineLabel",
                        isExpanded = isExp,
                        onToggle = { viewModel.toggleSectionExpanded("sec_developer_selftest", defaultExpanded = true) },
                    ) {
                        Text(
                            text = "Runs a 7-step probe, segment progress, pause/resume, kill-state recovery, and cleanup test using $activeEngineLabel.",
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                        )
                        GlassInputField(
                            value = dlTestUrl,
                            onValueChange = { viewModel.setDownloadTestUrl(it) },
                            placeholder = "https://speedtest.tele2.net/10MB.zip",
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AccentPillButton(
                                onClick = {
                                    copiedReportNotice = false
                                    viewModel.runDownloadSelfTest(context, dlTestUrl, singleConnection = false, viaServiceReal = false)
                                },
                                enabled = !isSelfTesting,
                            ) {
                                Text(
                                    if (isSelfTesting) "Running..." else "Engine only",
                                    color = GlassColors.Black,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                            GlassPillButton(
                                onClick = {
                                    if (!isSelfTesting) {
                                        copiedReportNotice = false
                                        viewModel.runDownloadSelfTest(context, dlTestUrl, singleConnection = false, viaServiceReal = true)
                                    }
                                },
                                containerColor = GlassColors.Accent.copy(alpha = 0.22f),
                                borderColor = GlassColors.Accent,
                            ) {
                                Text(
                                    "Via service",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                            GlassPillButton(
                                onClick = {
                                    if (!isSelfTesting) {
                                        copiedReportNotice = false
                                        viewModel.runDownloadEngineCompare(context, dlTestUrl)
                                    }
                                },
                                containerColor = GlassColors.AccentCyan.copy(alpha = 0.22f),
                                borderColor = GlassColors.AccentCyan,
                            ) {
                                Text(
                                    "Compare",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                            GlassPillButton(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(viewModel.buildSelfTestClipboardText()))
                                    copiedReportNotice = true
                                },
                            ) {
                                Text(
                                    if (copiedReportNotice) "Copied" else "Copy report",
                                    color = GlassColors.AccentCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }

                        if (!compareStatusText.isNullOrBlank()) {
                            Text(
                                text = compareStatusText.orEmpty(),
                                color = GlassColors.AccentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        compareResult?.let { cmp ->
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = 10.dp,
                                borderColor = GlassColors.AccentCyan.copy(alpha = 0.55f),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Kotlin vs Rust Comparison", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    listOf(cmp.kotlin, cmp.rust).forEach { entry ->
                                        val speedMb = entry.avgSpeedBps / (1024.0 * 1024.0)
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%s: %s • %dms • CPU %dms • %.2f MB/s%s",
                                                entry.engineName,
                                                if (entry.success) "PASS" else "FAIL",
                                                entry.elapsedMs,
                                                entry.cpuTimeMs,
                                                speedMb,
                                                entry.note?.let { " ($it)" } ?: "",
                                            ),
                                            color = if (entry.success) GlassColors.Emerald else GlassColors.Rose,
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }

                        selfTestReport?.let { rep ->
                            Text(
                                text = "Result (${rep.engineName} • ${rep.mode}): ${if (rep.success) "PASS" else "FAIL"} in ${rep.totalTimeMs}ms",
                                color = if (rep.success) GlassColors.Emerald else GlassColors.Rose,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        if (selfTestSteps.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                selfTestSteps.forEach { step ->
                                    val statusColor = when (step.status) {
                                        "PASS" -> GlassColors.Emerald
                                        "FAIL" -> GlassColors.Rose
                                        "RUNNING" -> GlassColors.AccentCyan
                                        else -> GlassColors.TextTertiary
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(GlassColors.GlassFill)
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                "${step.stepIndex}. [${step.engine}] ${step.title}",
                                                color = GlassColors.TextPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                "${step.status} (${step.elapsedMs}ms)",
                                                color = statusColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        Text(
                                            step.details,
                                            color = GlassColors.TextTertiary,
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.activeGroup == null) {
            item(key = "settings_app_updates") {
                val autoCheckUpdates by PrefsStore.autoUpdateCheckEnabled.collectAsStateWithLifecycle()
                val updateState by AppUpdateManager.uiState.collectAsStateWithLifecycle()
                val installedVersion = remember(context) { AppUpdateManager.readInstalledVersion(context) }
                val isChecking = updateState is UpdateUiState.Checking
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = 16.dp,
                    borderColor = GlassColors.GlassBorderBright,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "App Updates",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                                Text(
                                    text = "Installed: v${installedVersion.versionName.ifBlank { BuildConfig.VERSION_NAME }}",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 11.sp,
                                )
                            }
                            GlassPillButton(
                                onClick = { AppUpdateManager.checkForUpdates(context, manual = true) },
                                enabled = !isChecking,
                                containerColor = GlassColors.GlassFillStrong,
                                borderColor = GlassColors.GlassBorderBright,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (isChecking) {
                                        CircularProgressIndicator(
                                            color = GlassColors.TextPrimary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = "Checking...",
                                            color = GlassColors.TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.Refresh,
                                            contentDescription = null,
                                            tint = GlassColors.TextPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = "Check for updates",
                                            color = GlassColors.TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Auto-check updates",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "Check for new releases on launch (every 6 hours)",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                            Switch(
                                checked = autoCheckUpdates,
                                onCheckedChange = { PrefsStore.setAutoUpdateCheckEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = GlassColors.Black,
                                    checkedTrackColor = GlassColors.AccentCyan,
                                ),
                            )
                        }
                    }
                }
            }
        }

        item(key = "settings_about_credits") {
            AboutDeveloperCard()
        }
    }
    }
}

@Composable
private fun ParentGroupEntryCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String,
    onClick: () -> Unit,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        contentPadding = 15.dp,
        borderColor = GlassColors.GlassBorderBright,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassColors.Accent.copy(alpha = 0.22f))
                    .padding(10.dp),
            ) {
                Icon(icon, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = GlassColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = GlassColors.TextTertiary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(badge, color = GlassColors.AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Filled.ChevronRight, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun SettingsAccordionCard(
    title: String,
    subtitle: String? = null,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        contentPadding = 14.dp,
        borderColor = if (isExpanded) GlassColors.Accent.copy(alpha = 0.42f) else GlassColors.GlassBorder,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, color = GlassColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    if (!subtitle.isNullOrBlank() && !isExpanded) {
                        Text(subtitle, color = GlassColors.TextTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    tint = GlassColors.AccentCyan,
                )
            }

            // Draw-phase fade only (no layout animation inside list items).
            val accordionAlpha = remember { Animatable(0f) }
            LaunchedEffect(isExpanded) {
                accordionAlpha.animateTo(
                    targetValue = if (isExpanded) 1f else 0f,
                    animationSpec = tween(durationMillis = 180),
                )
            }
            if (isExpanded || accordionAlpha.value > 0.01f) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.graphicsLayer { alpha = accordionAlpha.value },
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun AccordionListSectionHeader(
    title: String,
    subtitle: String? = null,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        contentPadding = 14.dp,
        borderColor = if (isExpanded) GlassColors.Accent.copy(alpha = 0.45f) else GlassColors.GlassBorder,
        onClick = onToggle,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = GlassColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, color = GlassColors.TextTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(
                imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = GlassColors.AccentCyan,
            )
        }
    }
}

private fun LazyListScope.addImportTabItems(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    customAddonUrl: String,
    onUrlChange: (String) -> Unit,
    customAddonName: String,
    onNameChange: (String) -> Unit,
    onInstallCustom: () -> Unit,
    onInstallPreset: (url: String, name: String) -> Unit,
) {
    val installExp = state.sectionExpandedMap["sec_install_addon"] ?: true
    item(key = "sec_install_addon") {
        SettingsAccordionCard(
            title = "Install Custom Addon",
            subtitle = "${state.addons.count { it.enabled }}/${state.addons.size} addons • ${state.providerResources.count { it.enabled }} providers",
            isExpanded = installExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_install_addon", defaultExpanded = true) },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetricSummaryCard(
                    label = "Active Addons",
                    value = "${state.addons.count { it.enabled }} / ${state.addons.size}",
                    accent = GlassColors.AccentCyan,
                    modifier = Modifier.weight(1f),
                )
                MetricSummaryCard(
                    label = "Providers",
                    value = "${state.providerResources.count { it.enabled }} / ${state.providerResources.size}",
                    accent = GlassColors.Emerald,
                    modifier = Modifier.weight(1f),
                )
                MetricSummaryCard(
                    label = "Live TV",
                    value = "${state.iptvPlaylists.count { it.enabled }} PL (${state.iptvChannelCount})",
                    accent = GlassColors.Gold,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                "Paste any Stremio or Nuvio manifest.json URL (Torrentio, MediaFusion, WebStreamr, Sootio, CyberFlix).",
                color = GlassColors.TextTertiary,
                fontSize = 11.sp,
            )
            GlassInputField(
                value = customAddonUrl,
                onValueChange = onUrlChange,
                placeholder = "https://example.com/manifest.json",
            )
            GlassInputField(
                value = customAddonName,
                onValueChange = onNameChange,
                placeholder = "Optional display name",
            )
            AccentPillButton(
                onClick = onInstallCustom,
                enabled = !state.isSubmitting && customAddonUrl.isNotBlank(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Add, null, tint = GlassColors.Black, modifier = Modifier.size(16.dp))
                    Text(
                        text = if (state.isSubmitting) "Installing..." else "Install Addon",
                        color = GlassColors.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    val presetsExp = state.sectionExpandedMap["sec_quick_presets"] ?: false
    item(key = "hdr_quick_presets") {
        AccordionListSectionHeader(
            title = "Quick Install Addon Presets (${PRESET_ADDONS.size})",
            subtitle = "One-tap popular Stremio/Nuvio catalog & stream addons",
            isExpanded = presetsExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_quick_presets", defaultExpanded = false) },
        )
    }

    if (presetsExp) {
        items(PRESET_ADDONS, key = { "preset_${it.id}" }, contentType = { "preset_addon" }) { preset ->
            val alreadyInstalled = state.addons.any {
                it.url.equals(preset.url, ignoreCase = true) ||
                    it.name.contains(preset.name.substringBefore(" "), ignoreCase = true)
            }
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(preset.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Box(
                                modifier = Modifier
                                    .clip(PillShape)
                                    .background(GlassColors.Accent.copy(alpha = 0.2f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(preset.badge, color = GlassColors.AccentHover, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(preset.description, color = GlassColors.TextTertiary, fontSize = 11.sp, maxLines = 2)
                    }
                    if (alreadyInstalled) {
                        Icon(Icons.Filled.CheckCircle, "Installed", tint = GlassColors.Emerald, modifier = Modifier.size(22.dp))
                    } else {
                        GlassPillButton(
                            onClick = { onInstallPreset(preset.url, preset.name) },
                            enabled = !state.isSubmitting,
                        ) {
                            Text(
                                "Install",
                                color = GlassColors.AccentHover,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricSummaryCard(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    GlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        contentPadding = 12.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = GlassColors.TextTertiary, fontSize = 10.sp, maxLines = 1)
            Text(value, color = accent, fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.providersTabItems(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val isExp = state.sectionExpandedMap["sec_unified_providers"] ?: false
    item(key = "hdr_unified_providers") {
        AccordionListSectionHeader(
            title = "Unified Providers & Resources (${state.providerResources.size})",
            subtitle = "Toggle & filter Stremio, Direct, BDIX & CloudStream sources",
            isExpanded = isExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_unified_providers", defaultExpanded = false) },
        )
    }

    if (isExp) {
        item(key = "providers_controls") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassInputField(
                        value = state.providerSearch,
                        onValueChange = { viewModel.onProviderSearchChanged(it) },
                        placeholder = "Search all Stremio, Direct, BDIX & CloudStream sources...",
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "all" to "All",
                            "active" to "Active",
                            "disabled" to "Disabled",
                            "stremio" to "Stremio",
                            "bdix" to "BDIX",
                            "cloudstream" to "CloudStream",
                        ).forEach { (key, label) ->
                            val selected = state.providerFilter == key
                            GlassPillButton(
                                onClick = { viewModel.setProviderFilter(key) },
                                containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassPillButton(
                            onClick = { viewModel.turnOnAllShownProviders() },
                            containerColor = GlassColors.Emerald.copy(alpha = 0.18f),
                            borderColor = GlassColors.Emerald.copy(alpha = 0.5f),
                        ) {
                            Text(
                                "Turn ON All Shown (${state.filteredProviders.size})",
                                color = GlassColors.Emerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                        GlassPillButton(
                            onClick = { viewModel.turnOffAllShownProviders() },
                            containerColor = GlassColors.Rose.copy(alpha = 0.18f),
                            borderColor = GlassColors.Rose.copy(alpha = 0.5f),
                        ) {
                            Text(
                                "Turn OFF All Shown",
                                color = GlassColors.Rose,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        itemsIndexed(state.filteredProviders, key = { idx, it -> "prov_${idx}_${it.id}" }, contentType = { _, _ -> "provider_resource" }) { _, item ->
            ProviderResourceCard(
                item = item,
                onToggle = { viewModel.toggleProviderResource(item) },
            )
        }
    }
}

@Composable
private fun ProviderResourceCard(
    item: ProviderResourceItem,
    onToggle: () -> Unit,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        contentPadding = 12.dp,
        borderColor = if (item.enabled) GlassColors.Emerald.copy(alpha = 0.38f) else GlassColors.GlassBorder,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = item.name,
                        color = GlassColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(GlassColors.Accent.copy(alpha = 0.22f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(item.category.uppercase(), color = GlassColors.AccentHover, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    text = buildString {
                        append(item.groupName)
                        if (item.description.isNotBlank()) append(" • ${item.description}")
                    },
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = item.enabled,
                onCheckedChange = { onToggle() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = GlassColors.Black,
                    checkedTrackColor = GlassColors.Emerald,
                ),
            )
        }
    }
}

private fun LazyListScope.installedAddonsTabItems(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val isExp = state.sectionExpandedMap["sec_installed_addons"] ?: false
    item(key = "hdr_installed_addons") {
        AccordionListSectionHeader(
            title = "Installed Stremio / Nuvio Addons (${state.addons.size})",
            subtitle = "${state.addons.count { it.enabled }} enabled • Check health or toggle",
            isExpanded = isExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_installed_addons", defaultExpanded = false) },
        )
    }

    if (isExp) {
        item(key = "installed_addons_header_row") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassPillButton(
                    onClick = { viewModel.refreshAddonsHealth() },
                    enabled = !state.isRefreshingAddons,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (state.isRefreshingAddons) {
                            CircularProgressIndicator(color = GlassColors.AccentCyan, modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(14.dp))
                        }
                        Text(
                            text = if (state.isRefreshingAddons) "Checking..." else "Refresh Health",
                            color = GlassColors.AccentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        itemsIndexed(state.addons, key = { idx, it -> "inst_${idx}_${it.id}" }, contentType = { _, _ -> "installed_addon" }) { _, addon ->
            val health = state.addonHealthMap[addon.id]
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Extension,
                        contentDescription = null,
                        tint = if (addon.enabled) GlassColors.AccentHover else GlassColors.TextTertiary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = addon.name.ifBlank { addon.id },
                                color = GlassColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (addon.builtin) {
                                Box(
                                    modifier = Modifier
                                        .clip(PillShape)
                                        .background(GlassColors.AccentCyan.copy(alpha = 0.2f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text("Built-in", color = GlassColors.AccentCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (health != null) {
                                val isOk = health.status == "ok"
                                Box(
                                    modifier = Modifier
                                        .clip(PillShape)
                                        .background(if (isOk) GlassColors.Emerald.copy(alpha = 0.2f) else GlassColors.Rose.copy(alpha = 0.2f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (isOk) "${health.latency ?: 0}ms" else (health.error ?: "Error"),
                                        color = if (isOk) GlassColors.Emerald else GlassColors.Rose,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                        Text(
                            text = addon.url,
                            color = GlassColors.TextTertiary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = addon.enabled,
                        onCheckedChange = { viewModel.toggleAddon(addon.id) },
                        colors = SwitchDefaults.colors(checkedThumbColor = GlassColors.Black, checkedTrackColor = GlassColors.Accent),
                    )
                    if (!addon.builtin) {
                        IconButton(onClick = { viewModel.removeAddon(addon.id) }) {
                            Icon(Icons.Filled.Delete, "Remove Addon", tint = GlassColors.Rose)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.liveTvTabItems(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    iptvMode: String,
    onModeChange: (String) -> Unit,
    iptvName: String,
    onNameChange: (String) -> Unit,
    iptvUrl: String,
    onUrlChange: (String) -> Unit,
    iptvRaw: String,
    onRawChange: (String) -> Unit,
    uploadedFileName: String,
    uploadedRawContent: String,
    onPickM3uFile: () -> Unit,
    xtreamServer: String,
    onXtreamServerChange: (String) -> Unit,
    xtreamUser: String,
    onXtreamUserChange: (String) -> Unit,
    xtreamPass: String,
    onXtreamPassChange: (String) -> Unit,
    onOpenLiveTv: () -> Unit,
    onResetForms: () -> Unit,
) {
    val iptvExp = state.sectionExpandedMap["sec_iptv_manager"] ?: true
    item(key = "hdr_iptv_manager") {
        AccordionListSectionHeader(
            title = "Live TV & IPTV Manager",
            subtitle = "${state.iptvPlaylists.size} playlists • ${state.iptvChannelCount} active channels",
            isExpanded = iptvExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_iptv_manager", defaultExpanded = true) },
        )
    }

    if (iptvExp) {
        item(key = "livetv_actions_bar") {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Live TV & IPTV Manager", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("${state.iptvPlaylists.size} playlists • ${state.iptvChannelCount} active channels", color = GlassColors.AccentCyan, fontSize = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(
                        onClick = { viewModel.refreshIptvChannels() },
                        enabled = !state.isRefreshingIptv,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.Refresh, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(14.dp))
                            Text(
                                text = if (state.isRefreshingIptv) "Refreshing..." else "Refresh Channels",
                                color = GlassColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    AccentPillButton(onClick = onOpenLiveTv) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Filled.LiveTv, null, tint = GlassColors.Black, modifier = Modifier.size(14.dp))
                            Text("Open Live TV Page ->", color = GlassColors.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    item(key = "livetv_add_playlist_card") {
        var iptvAdult by remember { mutableStateOf(false) }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add IPTV Playlist", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "url" to "M3U URL",
                        "upload" to "Upload M3U File",
                        "raw" to "Paste Raw M3U",
                        "xtream" to "Xtream Codes",
                    ).forEach { (key, label) ->
                        val selected = iptvMode == key
                        GlassPillButton(
                            onClick = { onModeChange(key) },
                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                        ) {
                            Text(
                                label,
                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                GlassInputField(
                    value = iptvName,
                    onValueChange = onNameChange,
                    placeholder = "Playlist Name (e.g. Bangla Sports IPTV)",
                )

                when (iptvMode) {
                    "url" -> {
                        GlassInputField(
                            value = iptvUrl,
                            onValueChange = onUrlChange,
                            placeholder = "https://iptv-org.github.io/iptv/index.m3u",
                        )
                    }
                    "upload" -> {
                        GlassPillButton(onClick = onPickM3uFile) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.UploadFile, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(18.dp))
                                Text(
                                    text = if (uploadedFileName.isBlank()) "Choose .m3u / .m3u8 File" else "Selected: $uploadedFileName (${uploadedRawContent.length} chars)",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    "raw" -> {
                        GlassInputField(
                            value = iptvRaw,
                            onValueChange = onRawChange,
                            placeholder = "#EXTM3U\n#EXTINF:-1,Channel Name\nhttp://...",
                            singleLine = false,
                        )
                    }
                    "xtream" -> {
                        GlassInputField(value = xtreamServer, onValueChange = onXtreamServerChange, placeholder = "http://iptvserver.net:8080")
                        GlassInputField(value = xtreamUser, onValueChange = onXtreamUserChange, placeholder = "Xtream Username")
                        GlassInputField(value = xtreamPass, onValueChange = onXtreamPassChange, placeholder = "Xtream Password", isPassword = true)
                    }
                }

                val canSubmit = when (iptvMode) {
                    "url" -> iptvUrl.isNotBlank()
                    "upload" -> uploadedRawContent.isNotBlank()
                    "raw" -> iptvRaw.isNotBlank()
                    else -> xtreamServer.isNotBlank() && xtreamUser.isNotBlank()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GlassPillButton(
                        onClick = { iptvAdult = !iptvAdult },
                        containerColor = if (iptvAdult) GlassColors.Rose.copy(alpha = 0.25f) else GlassColors.GlassFill,
                        borderColor = if (iptvAdult) GlassColors.Rose else GlassColors.GlassBorder,
                    ) {
                        Text(
                            text = if (iptvAdult) "18+ Adult: ON" else "18+ Adult: OFF",
                            color = if (iptvAdult) GlassColors.Rose else GlassColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }

                    AccentPillButton(
                        enabled = !state.isSubmitting && canSubmit,
                        onClick = {
                            val req = when (iptvMode) {
                                "url" -> AddIptvPlaylistRequest(
                                    name = iptvName.trim().ifBlank { "Custom M3U Playlist" },
                                    type = "m3u",
                                    url = iptvUrl.trim(),
                                    adult = iptvAdult,
                                )
                                "upload" -> AddIptvPlaylistRequest(
                                    name = iptvName.trim().ifBlank { uploadedFileName.ifBlank { "Uploaded M3U" } },
                                    type = "raw",
                                    rawContent = uploadedRawContent,
                                    adult = iptvAdult,
                                )
                                "raw" -> AddIptvPlaylistRequest(
                                    name = iptvName.trim().ifBlank { "Pasted M3U" },
                                    type = "raw",
                                    rawContent = iptvRaw,
                                    adult = iptvAdult,
                                )
                                else -> AddIptvPlaylistRequest(
                                    name = iptvName.trim().ifBlank { "Xtream Codes IPTV" },
                                    type = "xtream",
                                    serverUrl = xtreamServer.trim(),
                                    username = xtreamUser.trim(),
                                    password = xtreamPass.trim(),
                                    adult = iptvAdult,
                                )
                            }
                            viewModel.addIptvPlaylist(req)
                            iptvAdult = false
                            onResetForms()
                        },
                    ) {
                        Text(
                            text = if (state.isSubmitting) "Connecting..." else "+ Add Playlist",
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }

    item(key = "iptv_playlists_header") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "Configured IPTV Playlists (${state.iptvPlaylists.size})",
                color = GlassColors.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            GlassPillButton(
                onClick = { viewModel.restoreDefaultIptvPlaylists() },
                enabled = !state.isRefreshingIptv,
            ) {
                Text(
                    "Restore defaults",
                    color = GlassColors.AccentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    itemsIndexed(state.iptvPlaylists, key = { idx, it -> "pl_cfg_${idx}_${it.id}" }, contentType = { _, _ -> "iptv_playlist" }) { _, pl ->
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(pl.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            "${pl.type.uppercase()} • ${pl.url ?: pl.serverUrl ?: "Raw M3U"}",
                            color = GlassColors.TextTertiary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    GlassPillButton(
                        onClick = { viewModel.toggleIptvPlaylistAdult(pl.id) },
                        containerColor = if (pl.adult) GlassColors.Rose.copy(alpha = 0.28f) else GlassColors.GlassFill,
                        borderColor = if (pl.adult) GlassColors.Rose else GlassColors.GlassBorder,
                    ) {
                        Text(
                            text = if (pl.adult) "18+ ON" else "18+",
                            color = if (pl.adult) GlassColors.Rose else GlassColors.TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    Switch(checked = pl.enabled, onCheckedChange = { viewModel.toggleIptvPlaylist(pl.id) })
                    IconButton(onClick = { viewModel.removeIptvPlaylist(pl.id) }) {
                        Icon(Icons.Filled.Delete, "Remove Playlist", tint = GlassColors.Rose)
                    }
                }

                val err = pl.lastError?.trim().orEmpty()
                if (err.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (pl.usingSavedCopy) "$err (using saved list)" else err,
                            color = GlassColors.Gold,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        GlassPillButton(
                            onClick = { viewModel.retryIptvPlaylist(pl.id) },
                            enabled = !state.isRefreshingIptv,
                            containerColor = GlassColors.Accent.copy(alpha = 0.22f),
                            borderColor = GlassColors.Accent,
                        ) {
                            Text(
                                "Retry",
                                color = GlassColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

private fun LazyListScope.cloudStreamTabItems(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    csRepoUrl: String,
    onCsRepoUrlChange: (String) -> Unit,
    ftpUrl: String,
    onFtpUrlChange: (String) -> Unit,
    embyName: String,
    onEmbyNameChange: (String) -> Unit,
    embyUrl: String,
    onEmbyUrlChange: (String) -> Unit,
    embyToken: String,
    onEmbyTokenChange: (String) -> Unit,
    embyUser: String,
    onEmbyUserChange: (String) -> Unit,
    embyPass: String,
    onEmbyPassChange: (String) -> Unit,
    onClearCsRepoUrl: () -> Unit,
    onClearFtp: () -> Unit,
    onClearEmby: () -> Unit,
) {
    item(key = "sec_cs_engine") {
        val csExp = state.sectionExpandedMap["sec_cs_engine"] ?: true
        SettingsAccordionCard(
            title = "CloudStream (.cs3) & BDIX Engine",
            subtitle = if (state.csMasterEnabled) {
                "Proxy ${state.localProxyUrl} • ${state.loadedCs3Keys.size} .cs3 loaded"
            } else "Engine Paused",
            isExpanded = csExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_cs_engine", defaultExpanded = true) },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Master CloudStream Engine", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(
                        text = if (state.csMasterEnabled) "Active (${state.loadedCs3Keys.size} .cs3 loaded)" else "Paused",
                        color = GlassColors.AccentCyan,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = state.csMasterEnabled,
                    onCheckedChange = { viewModel.toggleCloudStreamMaster() },
                    colors = SwitchDefaults.colors(checkedTrackColor = GlassColors.Emerald),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPillButton(
                    onClick = { viewModel.setAllCloudStreamPluginsGlobally(true) },
                    containerColor = GlassColors.Emerald.copy(alpha = 0.16f),
                    borderColor = GlassColors.Emerald.copy(alpha = 0.5f),
                ) {
                    Text(
                        "Enable All Plugins",
                        color = GlassColors.Emerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
                GlassPillButton(
                    onClick = { viewModel.setAllCloudStreamPluginsGlobally(false) },
                    containerColor = GlassColors.Rose.copy(alpha = 0.16f),
                    borderColor = GlassColors.Rose.copy(alpha = 0.5f),
                ) {
                    Text(
                        "Disable All Plugins",
                        color = GlassColors.Rose,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }

    val reposExp = state.sectionExpandedMap["sec_cs_repos"] ?: false
    item(key = "hdr_cs_repos") {
        AccordionListSectionHeader(
            title = "BDIX & CloudStream Repositories (${state.csRepos.size})",
            subtitle = "Preset repos, custom repo URL & plugin extensions",
            isExpanded = reposExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_cs_repos", defaultExpanded = false) },
        )
    }

    if (reposExp) {
        // Preset Repos
        item(key = "cs_presets_header") {
            Text("Preset BDIX & CloudStream Repos", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

    items(PRESET_CLOUDSTREAM_REPOS, key = { "csp_${it.url}" }, contentType = { "preset_cs_repo" }) { preset ->
        val installed = state.csRepos.any { it.url == preset.url || it.rawUrl == preset.url }
        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(preset.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(GlassColors.Emerald.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(preset.badge, color = GlassColors.Emerald, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(preset.description, color = GlassColors.TextTertiary, fontSize = 11.sp)
                if (installed) {
                    Text("Installed", color = GlassColors.Emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                } else {
                    AccentPillButton(
                        onClick = { viewModel.addCloudStreamRepo(preset.url) },
                        enabled = !state.isSubmitting,
                    ) {
                        Text(
                            "+ Install Repository",
                            color = GlassColors.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }

    // Custom Repo URL
    item(key = "cs_custom_repo_form") {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add Custom CloudStream Repo", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                GlassInputField(
                    value = csRepoUrl,
                    onValueChange = onCsRepoUrlChange,
                    placeholder = "https://raw.githubusercontent.com/.../repo.json",
                )
                AccentPillButton(
                    onClick = {
                        viewModel.addCloudStreamRepo(csRepoUrl)
                        onClearCsRepoUrl()
                    },
                    enabled = !state.isSubmitting && csRepoUrl.isNotBlank(),
                ) {
                    Text(
                        if (state.isSubmitting) "Fetching Repo..." else "Add Repository",
                        color = GlassColors.Black,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }

    // Repo Accordions
    itemsIndexed(state.csRepos, key = { idx, it -> "csrepo_${idx}_${it.id}" }, contentType = { _, _ -> "cs_repo" }) { _, repo ->
        SettingsCloudStreamRepoAccordion(
            repo = repo,
            isExpanded = state.expandedRepoId == repo.id,
            pluginSearch = state.csPluginSearch,
            loadedCs3Keys = state.loadedCs3Keys,
            loadingCs3Key = state.loadingCs3Key,
            onSearchChanged = { viewModel.onCsPluginSearchChanged(it) },
            onToggleRepo = { viewModel.toggleCloudStreamRepo(repo.id) },
            onToggleExpand = { viewModel.toggleExpandedRepo(repo.id) },
            onRemoveRepo = { viewModel.removeCloudStreamRepo(repo.id) },
            onTogglePlugin = { pluginKey -> viewModel.toggleCloudStreamPlugin(repo.id, pluginKey) },
            onLoadCs3 = { plugin -> viewModel.installOrUnloadCs3Plugin(plugin) },
            onEnableAll = { viewModel.enableAllCloudStreamPlugins(repo.id) },
            onDisableAll = { viewModel.disableAllCloudStreamPlugins(repo.id) },
        )
    }
    }

    val ftpExp = state.sectionExpandedMap["sec_ftp_servers"] ?: false
    item(key = "hdr_ftp_servers") {
        AccordionListSectionHeader(
            title = "Custom FTP / BDIX Servers (${state.ftpServers.size})",
            subtitle = "Scanned natively via Jsoup HTML directory parsing",
            isExpanded = ftpExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_ftp_servers", defaultExpanded = false) },
        )
    }

    if (ftpExp) {
        // Custom FTP Servers
        item(key = "cs_ftp_card") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Custom FTP / BDIX Directory Servers", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Scanned natively via Jsoup HTML parsing inside the app.",
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                    GlassInputField(
                        value = ftpUrl,
                        onValueChange = onFtpUrlChange,
                        placeholder = "http://172.16.50.7/ or https://media.example.com/",
                    )
                    AccentPillButton(
                        onClick = {
                            viewModel.addFtpServer(ftpUrl)
                            onClearFtp()
                        },
                        enabled = ftpUrl.isNotBlank(),
                    ) {
                        Text(
                            "+ Add FTP Server",
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }

        itemsIndexed(state.ftpServers, key = { idx, it -> "cs_ftp_${idx}_$it" }, contentType = { _, _ -> "ftp_server" }) { _, serverUrl ->
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = serverUrl,
                        color = GlassColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { viewModel.removeFtpServer(serverUrl) }) {
                        Icon(Icons.Filled.Delete, "Remove FTP", tint = GlassColors.Rose)
                    }
                }
            }
        }
    }

    val embyExp = state.sectionExpandedMap["sec_emby_servers"] ?: false
    item(key = "hdr_emby_servers") {
        AccordionListSectionHeader(
            title = "Emby Media Servers (${state.embyServers.size})",
            subtitle = "Configured Emby servers via X-Emby-Token",
            isExpanded = embyExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_emby_servers", defaultExpanded = false) },
        )
    }

    if (embyExp) {
        // Emby Media Servers
        item(key = "cs_emby_card") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Emby Media Servers (X-Emby-Token)", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    GlassInputField(value = embyName, onValueChange = onEmbyNameChange, placeholder = "Server Name (e.g. Home Emby)")
                    GlassInputField(value = embyUrl, onValueChange = onEmbyUrlChange, placeholder = "https://emby.example.com")
                    GlassInputField(value = embyToken, onValueChange = onEmbyTokenChange, placeholder = "X-Emby-Token / API Key (optional if guest)")
                    GlassInputField(value = embyUser, onValueChange = onEmbyUserChange, placeholder = "Username (optional)")
                    GlassInputField(value = embyPass, onValueChange = onEmbyPassChange, placeholder = "Password (optional)", isPassword = true)
                    AccentPillButton(
                        onClick = {
                            viewModel.addEmbyServer(embyName, embyUrl, embyToken, embyUser, embyPass)
                            onClearEmby()
                        },
                        enabled = embyUrl.isNotBlank(),
                    ) {
                        Text(
                            "+ Save Emby Server",
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }

        itemsIndexed(state.embyServers, key = { idx, it -> "cs_emby_${idx}_${it.id}" }, contentType = { _, _ -> "emby_server" }) { _, srv ->
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(srv.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(srv.serverUrl, color = GlassColors.TextTertiary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Switch(checked = srv.enabled, onCheckedChange = { viewModel.toggleEmbyServer(srv.id) })
                    if (!srv.builtin) {
                        IconButton(onClick = { viewModel.removeEmbyServer(srv.id) }) {
                            Icon(Icons.Filled.Delete, "Remove Emby", tint = GlassColors.Rose)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCloudStreamRepoAccordion(
    repo: CloudStreamRepo,
    isExpanded: Boolean,
    pluginSearch: String,
    loadedCs3Keys: Set<String>,
    loadingCs3Key: String?,
    onSearchChanged: (String) -> Unit,
    onToggleRepo: () -> Unit,
    onToggleExpand: () -> Unit,
    onRemoveRepo: () -> Unit,
    onTogglePlugin: (String) -> Unit,
    onLoadCs3: (CloudStreamPlugin) -> Unit,
    onEnableAll: () -> Unit,
    onDisableAll: () -> Unit,
) {
    val activeCount = repo.plugins.count { it.enabled }

    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(repo.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("$activeCount / ${repo.plugins.size} extensions active", color = GlassColors.AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Switch(checked = repo.enabled, onCheckedChange = { onToggleRepo() })
                if (!repo.builtin) {
                    IconButton(onClick = onRemoveRepo) {
                        Icon(Icons.Filled.Delete, "Remove Repo", tint = GlassColors.Rose)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassColors.SurfaceVariant)
                    .clickable { onToggleExpand() }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (isExpanded) "Hide Extensions" else "Manage Extensions (${repo.plugins.size})",
                    color = GlassColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = GlassColors.TextSecondary,
                )
            }

            if (isExpanded) {
                GlassInputField(
                    value = pluginSearch,
                    onValueChange = onSearchChanged,
                    placeholder = "Filter extensions (e.g. DhakaFlix, ICC, Cine)...",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(onClick = onEnableAll) {
                        Text("Enable All", color = GlassColors.Emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    GlassPillButton(onClick = onDisableAll) {
                        Text("Disable All", color = GlassColors.Rose, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }

                val allMatchedPlugins = repo.plugins.filter {
                    pluginSearch.isBlank() || it.name.contains(pluginSearch.trim(), ignoreCase = true)
                }
                val filteredPlugins = allMatchedPlugins.take(60)
                if (allMatchedPlugins.size > 60) {
                    Text(
                        text = "Showing 60 of ${allMatchedPlugins.size} extensions — type above to filter",
                        color = GlassColors.TextTertiary,
                        fontSize = 10.sp,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredPlugins.forEach { plugin ->
                        val isLoadedCs3 = loadedCs3Keys.contains(plugin.pluginKey)
                        val isLoadingThis = loadingCs3Key == plugin.pluginKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(GlassColors.SurfaceVariant)
                                .clickable { onTogglePlugin(plugin.pluginKey) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(plugin.name, color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${(plugin.language ?: "MULTI").uppercase()} • ${if (plugin.enabled) "ON" else "OFF"}",
                                    color = if (plugin.enabled) GlassColors.TextTertiary else GlassColors.Rose,
                                    fontSize = 10.sp,
                                )
                            }
                            if (!plugin.url.isNullOrBlank()) {
                                GlassPillButton(
                                    onClick = { onLoadCs3(plugin) },
                                    enabled = !isLoadingThis,
                                    containerColor = if (isLoadedCs3) GlassColors.Emerald.copy(alpha = 0.22f) else GlassColors.GlassFill,
                                    borderColor = if (isLoadedCs3) GlassColors.Emerald else GlassColors.GlassBorder,
                                ) {
                                    Text(
                                        text = when {
                                            isLoadingThis -> "Loading..."
                                            isLoadedCs3 -> "Loaded .cs3"
                                            else -> "Load .cs3"
                                        },
                                        color = if (isLoadedCs3) GlassColors.Emerald else GlassColors.AccentCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.homeCatalogTabItems(
    state: SettingsUiState,
    groupedCatalogs: List<Map.Entry<String, List<Catalog>>>,
    viewModel: SettingsViewModel,
) {
    val q = state.sectionSearch.trim().lowercase()
    val homeExp = state.sectionExpandedMap["sec_home_catalogs"] ?: false

    item(key = "hdr_home_catalogs") {
        AccordionListSectionHeader(
            title = "Home Catalog Sections (${state.enabledSectionKeys.size}/${state.allCatalogs.size})",
            subtitle = "Customize Home screen shelves from Stremio/Cinemeta & CloudStream",
            isExpanded = homeExp,
            onToggle = { viewModel.toggleSectionExpanded("sec_home_catalogs", defaultExpanded = false) },
        )
    }

    if (homeExp) {
        item(key = "home_catalog_controls") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Home Catalog Sections", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "${state.enabledSectionKeys.size} active / ${state.allCatalogs.size} total catalogs",
                            color = GlassColors.AccentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(onClick = { viewModel.expandAllCatalogGroups() }) {
                        Text("Expand All", color = GlassColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                    }
                    GlassPillButton(onClick = { viewModel.collapseAllCatalogGroups() }) {
                        Text("Collapse All", color = GlassColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                    }
                    GlassPillButton(onClick = { viewModel.resetDefaultSections() }) {
                        Text("Reset Default (12)", color = GlassColors.AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                    }
                    GlassPillButton(onClick = { viewModel.disableAllSections() }) {
                        Text("Disable All", color = GlassColors.Rose, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
                    }
                }

                GlassInputField(
                    value = state.sectionSearch,
                    onValueChange = { viewModel.onSectionSearchChanged(it) },
                    placeholder = "Filter all catalog sections...",
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "all" to "All",
                        "stremio" to "Stremio",
                        "cloudstream" to "CloudStream",
                        "adult" to "Adult",
                    ).forEach { (key, label) ->
                        val selected = state.catalogSourceFilter == key
                        GlassPillButton(
                            onClick = { viewModel.setCatalogSourceFilter(key) },
                            containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                            borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                        ) {
                            Text(
                                label,
                                color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                if (!state.catalogMessage.isNullOrBlank()) {
                    Text(state.catalogMessage.orEmpty(), color = GlassColors.Emerald, fontSize = 11.sp)
                }
            }
        }
    }

    if (state.isLoadingCatalogs) {
        item(key = "catalogs_loading_spinner") {
            ServerWakeLoadingCard(
                title = "Loading All Home Catalog Sections...",
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        groupedCatalogs.forEachIndexed { gIdx, (groupName, groupCatalogs) ->
            val isExpanded = state.expandedCatalogGroups.contains(groupName) || q.isNotEmpty()
            val activeInGroup = groupCatalogs.count { state.enabledSectionKeys.contains(it.catalogKey) }

            item(key = "cat_grp_header_${gIdx}_$groupName") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = 12.dp,
                    borderColor = if (activeInGroup > 0) GlassColors.AccentCyan.copy(alpha = 0.4f) else GlassColors.GlassBorder,
                    onClick = { viewModel.toggleCatalogGroupExpanded(groupName) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(groupName, color = GlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "$activeInGroup / ${groupCatalogs.size} catalogs active",
                                color = GlassColors.AccentCyan,
                                fontSize = 11.sp,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassPillButton(onClick = { viewModel.toggleCatalogGroupSelection(groupName) }) {
                                Text(
                                    text = if (activeInGroup == groupCatalogs.size && groupCatalogs.isNotEmpty()) "All ON" else "Toggle Group",
                                    color = if (activeInGroup == groupCatalogs.size) GlassColors.Emerald else GlassColors.TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                            Icon(
                                imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                tint = GlassColors.TextSecondary,
                            )
                        }
                    }
                }
            }

            if (isExpanded) {
                itemsIndexed(groupCatalogs, key = { cIdx, cat -> "cat_item_${gIdx}_${cIdx}_${cat.catalogKey}" }, contentType = { _, _ -> "catalog_item" }) { _, cat ->
                    val enabled = state.enabledSectionKeys.contains(cat.catalogKey)
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = 11.dp,
                        borderColor = if (enabled) GlassColors.Emerald.copy(alpha = 0.4f) else GlassColors.GlassBorder,
                        onClick = { viewModel.toggleCatalogSection(cat.catalogKey) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cat.name, color = GlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${cat.type.uppercase()} • ${cat.addonName ?: cat.addonId.orEmpty()}",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (enabled) {
                                    GlassPillButton(onClick = { viewModel.moveHomeSectionUp(cat.catalogKey) }) {
                                        Text("▲", color = GlassColors.AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
                                    }
                                    GlassPillButton(onClick = { viewModel.moveHomeSectionDown(cat.catalogKey) }) {
                                        Text("▼", color = GlassColors.AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
                                    }
                                    Icon(Icons.Filled.CheckCircle, "Enabled", tint = GlassColors.Emerald, modifier = Modifier.size(20.dp))
                                } else {
                                    Switch(checked = false, onCheckedChange = { viewModel.toggleCatalogSection(cat.catalogKey) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

private fun formatStorageSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) {
        String.format(Locale.US, "%.2f GB", gb)
    } else {
        val mb = bytes / (1024.0 * 1024.0)
        String.format(Locale.US, "%.0f MB", mb)
    }
}

