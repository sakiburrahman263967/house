package com.sakib.mymoviehouse.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonInfo
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.data.model.PRESET_ADDONS
import com.sakib.mymoviehouse.data.model.PRESET_CLOUDSTREAM_REPOS
import com.sakib.mymoviehouse.ui.components.BackendErrorCard
import com.sakib.mymoviehouse.ui.components.ServerWakeLoadingCard
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.viewmodel.AddonsTab
import com.sakib.mymoviehouse.viewmodel.AddonsUiState
import com.sakib.mymoviehouse.viewmodel.AddonsViewModel

@Composable
fun AddonsScreen(
    modifier: Modifier = Modifier,
    initialTab: AddonsTab? = null,
    viewModel: AddonsViewModel = viewModel(),
    onOpenSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialTab) {
        if (initialTab != null) {
            viewModel.selectTab(initialTab)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Addons & Providers", color = GlassColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Black)
                Text(
                    "Stremio Addons, Custom FTP, Emby, CloudStream & IPTV",
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                )
            }
            GlassPillButton(onClick = { viewModel.loadAll() }) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Sync",
                    tint = GlassColors.TextSecondary,
                    modifier = Modifier.padding(9.dp).size(18.dp),
                )
            }
        }

        // Sub-Tab Selector
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(
                items = AddonsTab.entries,
                key = { it.name },
                contentType = { "addon_tab" },
            ) { tab ->
                val selected = state.activeTab == tab
                if (selected) {
                    AccentPillButton(onClick = { viewModel.selectTab(tab) }) {
                        Text(
                            text = tab.label,
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                } else {
                    GlassPillButton(onClick = { viewModel.selectTab(tab) }) {
                        Text(
                            text = tab.label,
                            color = GlassColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        // Feedback Banner
        if (!state.statusMessage.isNullOrBlank()) {
            if (state.isError) {
                BackendErrorCard(
                    title = "Source Error",
                    message = state.statusMessage.orEmpty(),
                    onRetry = { viewModel.loadAll() },
                    onOpenSettings = onOpenSettings,
                )
            } else {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = 12.dp,
                    borderColor = GlassColors.Emerald,
                ) {
                    Text(
                        text = state.statusMessage.orEmpty(),
                        color = GlassColors.Emerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ServerWakeLoadingCard(
                    title = "Loading Addons & Local Providers...",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            when (state.activeTab) {
                AddonsTab.ADDONS -> StremioAddonsTab(state = state, viewModel = viewModel)
                AddonsTab.FTP_EMBY -> FtpAndEmbyTab(state = state, viewModel = viewModel)
                AddonsTab.CLOUDSTREAM -> CloudStreamTab(state = state, viewModel = viewModel)
                AddonsTab.IPTV -> IptvPlaylistsTab(state = state, viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun StremioAddonsTab(
    state: AddonsUiState,
    viewModel: AddonsViewModel,
) {
    var addonUrl by remember { mutableStateOf("") }
    var addonName by remember { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Install Custom Addon Form
        item(key = "install_custom_addon", contentType = "addon_form") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Install Custom Stremio / Nuvio Addon", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Paste any Stremio or Nuvio addon manifest.json URL (Cinemeta, Torrentio, Sootio, MediaFusion, etc.). Saved locally on device.",
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                    GlassInputField(
                        value = addonUrl,
                        onValueChange = { addonUrl = it },
                        placeholder = "https://example.com/manifest.json",
                    )
                    GlassInputField(
                        value = addonName,
                        onValueChange = { addonName = it },
                        placeholder = "Optional display name",
                    )
                    AccentPillButton(
                        onClick = {
                            viewModel.addAddon(addonUrl, addonName)
                            addonUrl = ""
                            addonName = ""
                        },
                        enabled = !state.isSubmitting && addonUrl.isNotBlank(),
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
        }

        // Quick Install Presets
        item(key = "addon_presets", contentType = "addon_presets") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Quick Install Presets", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                PRESET_ADDONS.forEach { preset ->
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
                                    onClick = { viewModel.addAddon(preset.url, preset.name) },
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

        // Installed Addons Header + Health Check
        item(key = "installed_addons_header", contentType = "section_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Installed Addons (${state.addons.size})",
                    color = GlassColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
                GlassPillButton(
                    onClick = { viewModel.refreshAddonsAndHealth() },
                    enabled = !state.isRefreshingHealth,
                ) {
                    Text(
                        text = if (state.isRefreshingHealth) "Checking..." else "Check Health",
                        color = GlassColors.AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        itemsIndexed(
            items = state.addons,
            key = { idx, it -> "add_${idx}_${it.id}" },
            contentType = { _, _ -> "installed_addon_card" },
        ) { _, addon ->
            InstalledAddonCard(
                addon = addon,
                health = state.healthMap[addon.id],
                onToggle = { viewModel.toggleAddon(addon.id) },
                onRemove = { viewModel.removeAddon(addon.id) },
            )
        }
    }
}

@Composable
private fun InstalledAddonCard(
    addon: AddonInfo,
    health: AddonHealthItem?,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
) {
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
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
                onCheckedChange = { onToggle() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = GlassColors.Black,
                    checkedTrackColor = GlassColors.Accent,
                ),
            )

            if (!addon.builtin) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Delete, "Remove Addon", tint = GlassColors.Rose)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudStreamTab(
    state: AddonsUiState,
    viewModel: AddonsViewModel,
) {
    val context = LocalContext.current
    var repoName by remember { mutableStateOf("") }
    var repoUrl by remember { mutableStateOf("") }
    val importCs3Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalCs3(context, uri)
        }
    }

    val searchQ = state.csPluginSearch.trim()
    val globalMatches = remember(state.csRepos, searchQ) {
        if (searchQ.isBlank()) {
            emptyList()
        } else {
            state.csRepos.flatMap { repo ->
                repo.plugins.asSequence()
                    .filter { p ->
                        p.name.contains(searchQ, ignoreCase = true) ||
                            p.description.orEmpty().contains(searchQ, ignoreCase = true) ||
                            p.language.orEmpty().contains(searchQ, ignoreCase = true) ||
                            p.tvTypes.any { t -> t.contains(searchQ, ignoreCase = true) }
                    }
                    .map { p -> repo to p }
            }.take(60)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Master Switch + Engine Controls
        item(key = "cs_master", contentType = "cs_master_card") {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = if (state.csMasterEnabled) GlassColors.Emerald.copy(alpha = 0.45f) else GlassColors.Rose.copy(alpha = 0.4f),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("CloudStream (.cs3) & BDIX Engine", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                if (state.csMasterEnabled) {
                                    "DexClassLoader (${state.loadedCs3Keys.size} loaded) • ${state.installedCs3Versions.size} installed"
                                } else "Paused",
                                color = GlassColors.TextTertiary,
                                fontSize = 11.sp,
                            )
                        }
                        Switch(
                            checked = state.csMasterEnabled,
                            onCheckedChange = { viewModel.toggleCloudStreamMaster() },
                            colors = SwitchDefaults.colors(checkedTrackColor = GlassColors.Emerald),
                        )
                    }

                    Text(
                        text = if (state.isLocalProxyRunning) {
                            "Local Proxy Active: ${state.localProxyUrl} (100% On-Device)"
                        } else {
                            "Local Engine Ready • Tap 'Load .cs3' or import local archives"
                        },
                        color = GlassColors.AccentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )

                    // 3-Segment Plugin Storage Breakdown Bar (Downloaded / Disabled / Available)
                    val stats = state.pluginStorageStats
                    if (stats.total > 0) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(PillShape)
                                    .background(GlassColors.SurfaceVariant),
                            ) {
                                if (stats.downloaded > 0) {
                                    Box(
                                        modifier = Modifier
                                            .weight(stats.downloaded.toFloat())
                                            .height(8.dp)
                                            .background(GlassColors.Emerald),
                                    )
                                }
                                if (stats.disabled > 0) {
                                    Box(
                                        modifier = Modifier
                                            .weight(stats.disabled.toFloat())
                                            .height(8.dp)
                                            .background(GlassColors.Rose),
                                    )
                                }
                                if (stats.notDownloaded > 0) {
                                    Box(
                                        modifier = Modifier
                                            .weight(stats.notDownloaded.toFloat())
                                            .height(8.dp)
                                            .background(GlassColors.SecondaryContainer),
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                StorageLegendItem(GlassColors.Emerald, "${stats.downloaded} Downloaded")
                                StorageLegendItem(GlassColors.Rose, "${stats.disabled} Disabled")
                                StorageLegendItem(GlassColors.Secondary, "${stats.notDownloaded} Available")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(GlassColors.SurfaceVariant)
                            .clickable { viewModel.toggleJsDelivrMirror() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Prioritize jsDelivr CDN Mirror", color = GlassColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("Speeds up GitHub raw repos & .cs3 downloads", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        }
                        Switch(
                            checked = state.jsDelivrMirrorEnabled,
                            onCheckedChange = { viewModel.toggleJsDelivrMirror() },
                            colors = SwitchDefaults.colors(checkedTrackColor = GlassColors.AccentCyan),
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassPillButton(
                            onClick = { viewModel.refreshCloudStreamRepos() },
                            enabled = !state.isBatchCs3Running,
                        ) {
                            Text(
                                text = if (state.isBatchCs3Running) "Syncing..." else "Refresh Repos",
                                color = GlassColors.AccentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }

                        GlassPillButton(
                            onClick = { importCs3Launcher.launch(arrayOf("*/*")) },
                            enabled = !state.isBatchCs3Running,
                        ) {
                            Text(
                                text = "+ Import .cs3",
                                color = GlassColors.Emerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }

                        if (state.outdatedCs3Keys.isNotEmpty()) {
                            GlassPillButton(
                                onClick = { viewModel.updateAllOutdatedCs3() },
                                enabled = !state.isBatchCs3Running,
                                containerColor = GlassColors.Gold.copy(alpha = 0.22f),
                                borderColor = GlassColors.Gold,
                            ) {
                                Text(
                                    text = "Update Outdated (${state.outdatedCs3Keys.size})",
                                    color = GlassColors.Gold,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }

                        GlassPillButton(
                            onClick = { viewModel.clearCs3OatCache(context) },
                            enabled = !state.isBatchCs3Running,
                        ) {
                            Text(
                                text = "Clear OAT Cache",
                                color = GlassColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        // Global Cross-Repo Search Bar
        item(key = "cs_global_search", contentType = "cs_global_search") {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 12.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Global Extension Search",
                            color = GlassColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        if (searchQ.isNotBlank()) {
                            GlassPillButton(onClick = { viewModel.onCsPluginSearchChanged("") }) {
                                Text(
                                    "Clear (${globalMatches.size})",
                                    color = GlassColors.AccentCyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    GlassInputField(
                        value = state.csPluginSearch,
                        onValueChange = { viewModel.onCsPluginSearchChanged(it) },
                        placeholder = "Search all extensions across all repos (e.g. DhakaFlix, HDHub, Film1K)...",
                    )
                }
            }
        }

        // Cross-Repo Search Results List
        if (searchQ.isNotBlank()) {
            if (globalMatches.isEmpty()) {
                item(key = "cs_search_empty", contentType = "cs_search_empty") {
                    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 16.dp) {
                        Text(
                            "No extensions matching \"$searchQ\" across ${state.csRepos.size} repositories.",
                            color = GlassColors.TextTertiary,
                            fontSize = 12.sp,
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = globalMatches,
                    key = { idx, pair -> "gs_${idx}_${pair.first.id}_${pair.second.pluginKey}" },
                    contentType = { _, _ -> "cs_global_plugin_row" },
                ) { _, (repo, plugin) ->
                    CloudStreamPluginRow(
                        plugin = plugin,
                        repoNameBadge = repo.name,
                        loadedCs3Keys = state.loadedCs3Keys,
                        loadingCs3Key = state.loadingCs3Key,
                        installedCs3Versions = state.installedCs3Versions,
                        outdatedCs3Keys = state.outdatedCs3Keys,
                        pluginVotes = state.pluginVotes,
                        votedUrls = state.votedUrls,
                        votingUrl = state.votingUrl,
                        onTogglePlugin = { viewModel.toggleCloudStreamPlugin(repo.id, plugin.pluginKey) },
                        onLoadCs3 = { viewModel.installOrUnloadCs3Plugin(plugin) },
                        onUpdateCs3 = { viewModel.installOrUnloadCs3Plugin(plugin, forceUpdate = true) },
                        onVotePlugin = { viewModel.voteForCs3Plugin(plugin) },
                    )
                }
            }
        }

        // Preset Repositories
        item(key = "cs_presets", contentType = "cs_presets_card") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1-Click BDIX & CloudStream Repos", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                PRESET_CLOUDSTREAM_REPOS.forEach { preset ->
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
            }
        }

        // Custom Repo URL / Shortcode / "Name : URL"
        item(key = "cs_custom_form", contentType = "cs_custom_form") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Add Custom CloudStream Repo", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    GlassInputField(
                        value = repoName,
                        onValueChange = { repoName = it },
                        placeholder = "Display Name (optional — or paste 'Name : URL' below)",
                    )
                    GlassInputField(
                        value = repoUrl,
                        onValueChange = { raw ->
                            val idx = raw.indexOf(" : ")
                            if (idx > 0 && repoName.isBlank()) {
                                val parsedName = raw.substring(0, idx).trim()
                                val parsedTarget = raw.substring(idx + 3).trim()
                                if (parsedName.isNotBlank() && parsedTarget.isNotBlank()) {
                                    repoName = parsedName
                                    repoUrl = parsedTarget
                                } else {
                                    repoUrl = raw
                                }
                            } else {
                                repoUrl = raw
                            }
                        },
                        placeholder = "repo.json URL, cloudstreamrepo://, or !shortcode",
                    )
                    AccentPillButton(
                        onClick = {
                            viewModel.addCloudStreamRepo(repoUrl, customName = repoName)
                            repoName = ""
                            repoUrl = ""
                        },
                        enabled = !state.isSubmitting && repoUrl.isNotBlank(),
                    ) {
                        Text(
                            if (state.isSubmitting) "Resolving Repo..." else "Add Repository",
                            color = GlassColors.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }

        // Installed Repos & Plugins
        itemsIndexed(
            items = state.csRepos,
            key = { idx, it -> "csr_${idx}_${it.id}" },
            contentType = { _, _ -> "cs_repo_card" },
        ) { _, repo ->
            CloudStreamRepoCard(
                repo = repo,
                isExpanded = state.expandedRepoId == repo.id,
                pluginSearch = state.csPluginSearch,
                loadedCs3Keys = state.loadedCs3Keys,
                loadingCs3Key = state.loadingCs3Key,
                installedCs3Versions = state.installedCs3Versions,
                outdatedCs3Keys = state.outdatedCs3Keys,
                pluginVotes = state.pluginVotes,
                votedUrls = state.votedUrls,
                votingUrl = state.votingUrl,
                isBatchRunning = state.isBatchCs3Running,
                onSearchChanged = { viewModel.onCsPluginSearchChanged(it) },
                onToggleRepo = { viewModel.toggleCloudStreamRepo(repo.id) },
                onToggleExpand = { viewModel.toggleExpandedRepo(repo.id) },
                onRemoveRepo = { viewModel.removeCloudStreamRepo(repo.id) },
                onTogglePlugin = { pluginKey -> viewModel.toggleCloudStreamPlugin(repo.id, pluginKey) },
                onLoadCs3 = { plugin -> viewModel.installOrUnloadCs3Plugin(plugin) },
                onUpdateCs3 = { plugin -> viewModel.installOrUnloadCs3Plugin(plugin, forceUpdate = true) },
                onVotePlugin = { plugin -> viewModel.voteForCs3Plugin(plugin) },
                onDownloadMissing = { viewModel.downloadMissingCs3InRepo(repo.id) },
                onEnableAll = { viewModel.enableAllCloudStreamPlugins(repo.id) },
                onDisableAll = { viewModel.disableAllCloudStreamPlugins(repo.id) },
            )
        }
    }
}

@Composable
private fun StorageLegendItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(PillShape)
                .background(color),
        )
        Text(
            text = label,
            color = GlassColors.TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloudStreamRepoCard(
    repo: CloudStreamRepo,
    isExpanded: Boolean,
    pluginSearch: String,
    loadedCs3Keys: Set<String>,
    loadingCs3Key: String?,
    installedCs3Versions: Map<String, Int>,
    outdatedCs3Keys: Set<String>,
    pluginVotes: Map<String, Int>,
    votedUrls: Set<String>,
    votingUrl: String?,
    isBatchRunning: Boolean,
    onSearchChanged: (String) -> Unit,
    onToggleRepo: () -> Unit,
    onToggleExpand: () -> Unit,
    onRemoveRepo: () -> Unit,
    onTogglePlugin: (String) -> Unit,
    onLoadCs3: (CloudStreamPlugin) -> Unit,
    onUpdateCs3: (CloudStreamPlugin) -> Unit,
    onVotePlugin: (CloudStreamPlugin) -> Unit,
    onDownloadMissing: () -> Unit,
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
                    Text(
                        "$activeCount / ${repo.plugins.size} extensions active",
                        color = GlassColors.AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassPillButton(onClick = onEnableAll) {
                        Text(
                            "Enable All",
                            color = GlassColors.Emerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    GlassPillButton(onClick = onDisableAll) {
                        Text(
                            "Disable All",
                            color = GlassColors.Rose,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    if (!repo.url.startsWith("local://")) {
                        GlassPillButton(
                            onClick = onDownloadMissing,
                            enabled = !isBatchRunning,
                            containerColor = GlassColors.Accent.copy(alpha = 0.22f),
                            borderColor = GlassColors.Accent,
                        ) {
                            Text(
                                if (isBatchRunning) "Downloading..." else "Download Missing (.cs3)",
                                color = GlassColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                val filteredPlugins = repo.plugins.filter {
                    pluginSearch.isBlank() || it.name.contains(pluginSearch.trim(), ignoreCase = true)
                }.take(60)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredPlugins.forEach { plugin ->
                        CloudStreamPluginRow(
                            plugin = plugin,
                            repoNameBadge = null,
                            loadedCs3Keys = loadedCs3Keys,
                            loadingCs3Key = loadingCs3Key,
                            installedCs3Versions = installedCs3Versions,
                            outdatedCs3Keys = outdatedCs3Keys,
                            pluginVotes = pluginVotes,
                            votedUrls = votedUrls,
                            votingUrl = votingUrl,
                            onTogglePlugin = { onTogglePlugin(plugin.pluginKey) },
                            onLoadCs3 = { onLoadCs3(plugin) },
                            onUpdateCs3 = { onUpdateCs3(plugin) },
                            onVotePlugin = { onVotePlugin(plugin) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudStreamPluginRow(
    plugin: CloudStreamPlugin,
    repoNameBadge: String?,
    loadedCs3Keys: Set<String>,
    loadingCs3Key: String?,
    installedCs3Versions: Map<String, Int>,
    outdatedCs3Keys: Set<String>,
    pluginVotes: Map<String, Int>,
    votedUrls: Set<String>,
    votingUrl: String?,
    onTogglePlugin: () -> Unit,
    onLoadCs3: () -> Unit,
    onUpdateCs3: () -> Unit,
    onVotePlugin: () -> Unit,
) {
    val isLoadedCs3 = loadedCs3Keys.contains(plugin.pluginKey)
    val isLoadingThis = loadingCs3Key == plugin.pluginKey
    val isOutdated = outdatedCs3Keys.contains(plugin.pluginKey)
    val installedVer = installedCs3Versions[plugin.pluginKey]
    val pUrl = plugin.url
    val voteCount = if (pUrl != null) pluginVotes[pUrl] else null
    val hasVoted = pUrl != null && votedUrls.contains(pUrl)
    val isVoting = pUrl != null && votingUrl == pUrl
    val (statusLabel, statusColor) = when (plugin.status) {
        0 -> "Down" to GlassColors.Rose
        2 -> "Slow" to GlassColors.Gold
        3 -> "Beta" to GlassColors.AccentCyan
        else -> "OK" to GlassColors.Emerald
    }
    val sizeText = plugin.fileSize?.takeIf { it > 0L }?.let { bytes ->
        if (bytes >= 1024L * 1024L) {
            String.format(java.util.Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
        } else {
            "${(bytes / 1024L).coerceAtLeast(1L)}KB"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(GlassColors.SurfaceVariant)
            .clickable { onTogglePlugin() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        plugin.name,
                        color = GlassColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(statusColor.copy(alpha = 0.18f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(statusLabel, color = statusColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    val verToDisplay = if (plugin.version > 0) plugin.version else installedVer
                    if (verToDisplay != null && verToDisplay > 0) {
                        Text(
                            "v$verToDisplay",
                            color = GlassColors.TextTertiary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                val metaParts = buildList {
                    if (!repoNameBadge.isNullOrBlank()) add(repoNameBadge)
                    add((plugin.language ?: "MULTI").uppercase(java.util.Locale.US))
                    add(if (plugin.enabled) "ON" else "OFF")
                    if (plugin.authors.isNotEmpty()) {
                        add(plugin.authors.take(2).joinToString(", "))
                    }
                    if (sizeText != null) add(sizeText)
                }
                Text(
                    metaParts.joinToString(" • "),
                    color = if (plugin.enabled) GlassColors.TextTertiary else GlassColors.Rose,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isOutdated) {
                GlassPillButton(
                    onClick = onUpdateCs3,
                    enabled = !isLoadingThis,
                    containerColor = GlassColors.Gold.copy(alpha = 0.22f),
                    borderColor = GlassColors.Gold,
                ) {
                    Text(
                        text = if (isLoadingThis) "Updating..." else "Update",
                        color = GlassColors.Gold,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
            }

            if (!plugin.url.isNullOrBlank() || isLoadedCs3) {
                GlassPillButton(
                    onClick = onLoadCs3,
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

        if (!plugin.url.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = plugin.description?.takeIf { it.isNotBlank() } ?: plugin.tvTypes.take(3).joinToString(" • ").ifBlank { "CloudStream Provider" },
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                GlassPillButton(
                    onClick = onVotePlugin,
                    enabled = !isVoting,
                    containerColor = if (hasVoted) GlassColors.Accent.copy(alpha = 0.28f) else GlassColors.GlassFill,
                    borderColor = if (hasVoted) GlassColors.Accent else GlassColors.GlassBorder,
                ) {
                    Text(
                        text = when {
                            isVoting -> "..."
                            voteCount != null -> "▲ $voteCount"
                            else -> "▲ Vote"
                        },
                        color = if (hasVoted) GlassColors.TextPrimary else GlassColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FtpAndEmbyTab(
    state: AddonsUiState,
    viewModel: AddonsViewModel,
) {
    var ftpUrl by remember { mutableStateOf("") }
    var embyName by remember { mutableStateOf("") }
    var embyUrl by remember { mutableStateOf("") }
    var embyToken by remember { mutableStateOf("") }
    var embyUser by remember { mutableStateOf("") }
    var embyPass by remember { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "add_ftp_card", contentType = "ftp_form_card") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Custom FTP / HTTP Directory Servers", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Scanned directly on-device with Jsoup HTML directory parsing (zero backend server).",
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                    GlassInputField(
                        value = ftpUrl,
                        onValueChange = { ftpUrl = it },
                        placeholder = "http://172.16.50.7/ or https://media.example.com/",
                    )
                    AccentPillButton(
                        onClick = {
                            viewModel.addFtpServer(ftpUrl)
                            ftpUrl = ""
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

        itemsIndexed(
            items = state.ftpServers,
            key = { idx, it -> "ftp_${idx}_$it" },
            contentType = { _, _ -> "ftp_server_card" },
        ) { _, serverUrl ->
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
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
                        Icon(Icons.Filled.Delete, "Remove FTP Server", tint = GlassColors.Rose)
                    }
                }
            }
        }

        item(key = "add_emby_card", contentType = "emby_form_card") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Emby Media Servers (X-Emby-Token)", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Connects directly with OkHttp passing X-Emby-Token or guest credentials, playing MKV natively via MPV.",
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                    GlassInputField(value = embyName, onValueChange = { embyName = it }, placeholder = "Server Name (e.g. Home Emby)")
                    GlassInputField(value = embyUrl, onValueChange = { embyUrl = it }, placeholder = "https://emby.example.com")
                    GlassInputField(value = embyToken, onValueChange = { embyToken = it }, placeholder = "X-Emby-Token / API Key (optional if guest)")
                    GlassInputField(value = embyUser, onValueChange = { embyUser = it }, placeholder = "Username (optional)")
                    GlassInputField(value = embyPass, onValueChange = { embyPass = it }, placeholder = "Password (optional)", isPassword = true)

                    AccentPillButton(
                        onClick = {
                            viewModel.addEmbyServer(embyName, embyUrl, embyToken, embyUser, embyPass)
                            embyName = ""
                            embyUrl = ""
                            embyToken = ""
                            embyUser = ""
                            embyPass = ""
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

        itemsIndexed(
            items = state.embyServers,
            key = { idx, it -> "emby_${idx}_${it.id}" },
            contentType = { _, _ -> "emby_server_card" },
        ) { _, srv ->
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(srv.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            srv.serverUrl,
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
private fun IptvPlaylistsTab(
    state: AddonsUiState,
    viewModel: AddonsViewModel,
) {
    var mode by remember { mutableStateOf("url") } // url | raw | xtream
    var name by remember { mutableStateOf("") }
    var m3uUrl by remember { mutableStateOf("") }
    var rawM3u by remember { mutableStateOf("") }
    var serverUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isAdult by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "iptv_add_card", contentType = "iptv_form_card") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Add IPTV Playlist", color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("url" to "M3U URL", "raw" to "Paste M3U", "xtream" to "Xtream Codes").forEach { (key, label) ->
                            val selected = mode == key
                            GlassPillButton(
                                onClick = { mode = key },
                                containerColor = if (selected) GlassColors.Accent.copy(alpha = 0.3f) else GlassColors.GlassFill,
                                borderColor = if (selected) GlassColors.Accent else GlassColors.GlassBorder,
                            ) {
                                Text(
                                    label,
                                    color = if (selected) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }

                    GlassInputField(
                        value = name,
                        onValueChange = { name = it },
                        placeholder = "Playlist Name (e.g. Bangla Sports IPTV)",
                    )

                    when (mode) {
                        "url" -> {
                            GlassInputField(
                                value = m3uUrl,
                                onValueChange = { m3uUrl = it },
                                placeholder = "https://iptv-org.github.io/iptv/index.m3u",
                            )
                        }
                        "raw" -> {
                            GlassInputField(
                                value = rawM3u,
                                onValueChange = { rawM3u = it },
                                placeholder = "#EXTM3U\n#EXTINF:-1,Channel Name\nhttp://...",
                                singleLine = false,
                            )
                        }
                        "xtream" -> {
                            GlassInputField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it },
                                placeholder = "http://iptvserver.net:8080",
                            )
                            GlassInputField(
                                value = username,
                                onValueChange = { username = it },
                                placeholder = "Xtream Username",
                            )
                            GlassInputField(
                                value = password,
                                onValueChange = { password = it },
                                placeholder = "Xtream Password",
                                isPassword = true,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        GlassPillButton(
                            onClick = { isAdult = !isAdult },
                            containerColor = if (isAdult) GlassColors.Rose.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            borderColor = if (isAdult) GlassColors.Rose else GlassColors.GlassBorder,
                        ) {
                            Text(
                                text = if (isAdult) "18+ Adult: ON" else "18+ Adult: OFF",
                                color = if (isAdult) GlassColors.Rose else GlassColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }

                        AccentPillButton(
                            enabled = !state.isSubmitting,
                            onClick = {
                                val req = when (mode) {
                                    "url" -> AddIptvPlaylistRequest(
                                        name = name.trim().ifBlank { "Custom M3U Playlist" },
                                        type = "m3u",
                                        url = m3uUrl.trim(),
                                        adult = isAdult,
                                    )
                                    "raw" -> AddIptvPlaylistRequest(
                                        name = name.trim().ifBlank { "Uploaded M3U" },
                                        type = "raw",
                                        rawContent = rawM3u,
                                        adult = isAdult,
                                    )
                                    else -> AddIptvPlaylistRequest(
                                        name = name.trim().ifBlank { "Xtream Codes IPTV" },
                                        type = "xtream",
                                        serverUrl = serverUrl.trim(),
                                        username = username.trim(),
                                        password = password.trim(),
                                        adult = isAdult,
                                    )
                                }
                                viewModel.addIptvPlaylist(req)
                                isAdult = false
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

        item(key = "iptv_list_header", contentType = "section_header") {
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
                    enabled = !state.isSubmitting,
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

        items(
            items = state.iptvPlaylists,
            key = { it.id },
            contentType = { "iptv_playlist_card" },
        ) { pl ->
            IptvPlaylistCard(
                playlist = pl,
                onToggle = { viewModel.toggleIptvPlaylist(pl.id) },
                onToggleAdult = { viewModel.toggleIptvPlaylistAdult(pl.id) },
                onRetry = { viewModel.retryIptvPlaylist(pl.id) },
                onRemove = { viewModel.removeIptvPlaylist(pl.id) },
            )
        }
    }
}

@Composable
private fun IptvPlaylistCard(
    playlist: IptvPlaylist,
    onToggle: () -> Unit,
    onToggleAdult: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = 14.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(playlist.name, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        "${playlist.type.uppercase()} • ${playlist.url ?: playlist.serverUrl ?: "Raw M3U"}",
                        color = GlassColors.TextTertiary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GlassPillButton(
                    onClick = onToggleAdult,
                    containerColor = if (playlist.adult) GlassColors.Rose.copy(alpha = 0.28f) else GlassColors.GlassFill,
                    borderColor = if (playlist.adult) GlassColors.Rose else GlassColors.GlassBorder,
                ) {
                    Text(
                        text = if (playlist.adult) "18+ ON" else "18+",
                        color = if (playlist.adult) GlassColors.Rose else GlassColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    )
                }
                Switch(checked = playlist.enabled, onCheckedChange = { onToggle() })
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Delete, "Remove Playlist", tint = GlassColors.Rose)
                }
            }

            val err = playlist.lastError?.trim().orEmpty()
            if (err.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (playlist.usingSavedCopy) "$err (using saved list)" else err,
                        color = GlassColors.Gold,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    GlassPillButton(
                        onClick = onRetry,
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

@Composable
fun GlassInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = true,
    isPassword: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, color = GlassColors.TextTertiary, fontSize = 12.sp) },
        singleLine = singleLine,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = GlassColors.TextPrimary,
            unfocusedTextColor = GlassColors.TextPrimary,
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedBorderColor = GlassColors.Accent,
            unfocusedBorderColor = GlassColors.GlassBorder,
            cursorColor = GlassColors.Accent,
        ),
    )
}
