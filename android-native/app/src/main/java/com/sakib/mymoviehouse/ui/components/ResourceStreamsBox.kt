package com.sakib.mymoviehouse.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.SizeRangeReducer
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.util.AppLogger

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import com.sakib.mymoviehouse.ui.PlayerPalette
import java.util.Locale

private data class ResourceSourceGroup(
    val key: String,
    val label: String,
    val streams: List<ResolvedStream>,
)

private val ResourceQualityFilterTags = listOf("All", "4K", "1080p", "720p")

/**
 * UI3 — Consolidated Resources / Servers Box:
 * - Uses PlayerDesignTokens (#151922 Surface, #1D222D Elevated, #2A3040 Border, #FFB300 Amber, #29B6F6 Selected)
 * - Top bar: Search field + count + Expand/Collapse + By-Source grouping toggle + Refresh
 * - Filter chips: All, 4K, 1080p, 720p, dynamic detected languages + parent source/addon pills
 * - 62dp rows: Name (15sp semibold), From: <Addon/Source>, Meta (12.5sp gray: size • language • engine), Amber quality tag right
 * - Selected row: Blue border (#29B6F6), light blue tint, check mark
 * - Parallel streaming updates, skeleton rows while loading, small Failed / Retry rows
 * - Sticky Footer: "Retry failed (n)" + "Auto-pick best"
 */
@Composable
fun ResourceStreamsBox(
    streams: List<ResolvedStream>,
    selectedStreamUrl: String?,
    addonStatuses: List<AddonScanStatus>,
    isLoading: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelectStream: (ResolvedStream) -> Unit,
    onRetrySource: (String) -> Unit,
    onRefreshAll: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Resources",
    maxListHeight: Dp = 320.dp,
    onRetryAllFailed: (() -> Unit)? = null,
    onAutoPickBest: (() -> Unit)? = null,
    onDownloadStream: ((ResolvedStream) -> Unit)? = null,
    idleHintMessage: String? = null,
    isSeries: Boolean = false,
    lightTheme: Boolean = false,
    // Stage 15: per-row embed resolution state ("Resolving..." / failure
    // reason / "Open and press play"). Null = no resolver UI (unchanged).
    rowResolveStates: Map<String, com.sakib.mymoviehouse.embed.RowResolveState> = emptyMap(),
    onManualPlay: ((ResolvedStream) -> Unit)? = null,
) {
    val palette = PlayerDesignTokens.palette(lightTheme)
    val context = LocalContext.current
    val allDownloads by DownloadManager.observeAllDownloads(context).collectAsStateWithLifecycle(emptyList())
    val dlQuality by PrefsStore.downloadQuality.collectAsStateWithLifecycle()
    val sizeRangeVer by PrefsStore.sizeRangeVersion.collectAsStateWithLifecycle()
    val activeRangeSpec = remember(dlQuality, isSeries, sizeRangeVer) {
        PrefsStore.getSizeRangeSpec(dlQuality, isSeries)
    }

    var searchQuery by remember { mutableStateOf("") }
    var qualityFilter by remember { mutableStateOf("All") } // All | 4K | 1080p | 720p
    var langFilter by remember { mutableStateOf<String?>(null) }
    var selectedSourceKey by remember { mutableStateOf<String?>(null) }
    var groupBySource by remember { mutableStateOf(true) }

    val sortedStreams = remember(streams, selectedStreamUrl, activeRangeSpec, isSeries) {
        val base = StreamUrlResolver.sortStreamsForResourceBox(streams, selectedStreamUrl)
        // Float real-quality & in-range downloadable sources ahead of suspicious/out-of-range ones (keeping selected first)
        base.sortedWith(
            compareByDescending<ResolvedStream> { selectedStreamUrl != null && it.playableUrl == selectedStreamUrl }
                .thenByDescending { st ->
                    val sz = DownloadEngine.extractStreamSizeBytes(st)
                    val truth = SizeRangeReducer.inspectQualityTruth(st, sz, isSeries)
                    !truth.isSuspicious4KLabel && st.isPlayable
                }
                .thenByDescending { st ->
                    val sz = DownloadEngine.extractStreamSizeBytes(st)
                    if (!st.isDownloadable || st.isEmbed || st.isHls) false
                    else SizeRangeReducer.isStreamInRange(st, activeRangeSpec, isSeries, sz)
                }
        )
    }


    val detectedLanguages = remember(sortedStreams) {
        sortedStreams
            .flatMap { st ->
                val list = mutableListOf<String>()
                st.audioLangs.forEach { if (it.isNotBlank()) list.add(it) }
                if (list.isEmpty() && st.languageLabel.isNotBlank() &&
                    !st.languageLabel.equals("Unknown", true) &&
                    !st.languageLabel.equals("Audio: Unknown", true)
                ) {
                    list.add(st.languageLabel)
                }
                list
            }
            .distinct()
            .take(6)
    }

    val sourceGroups = remember(sortedStreams, addonStatuses) {
        val statusNameMap = addonStatuses.associate { it.id to it.name }
        sortedStreams
            .groupBy { st -> st.addonLabel.ifBlank { statusNameMap[st.addonId] ?: st.addonId.ifBlank { "Direct Source" } } }
            .entries
            .map { (label, groupStreams) ->
                ResourceSourceGroup(
                    key = label.lowercase(Locale.US),
                    label = label,
                    streams = groupStreams,
                )
            }
            .sortedByDescending { grp ->
                grp.streams.any { selectedStreamUrl != null && it.playableUrl == selectedStreamUrl }
            }
    }

    val activeSourceKey = if (selectedSourceKey != null && sourceGroups.any { it.key == selectedSourceKey }) {
        selectedSourceKey
    } else {
        null
    }

    val displayedStreams = remember(sortedStreams, activeSourceKey, sourceGroups, searchQuery, qualityFilter, langFilter) {
        val base = if (activeSourceKey == null) sortedStreams
        else sourceGroups.firstOrNull { it.key == activeSourceKey }?.streams.orEmpty()

        val qLower = searchQuery.trim().lowercase(Locale.US)
        base.filter { st ->
            val qualityMatch = when (qualityFilter) {
                "4K" -> st.qualityBadge.contains("4K", true) || st.qualityBadge.contains("2160", true) || st.qualityBadge.contains("UHD", true)
                "1080p" -> st.qualityBadge.contains("1080", true) || st.qualityBadge.contains("FHD", true)
                "720p" -> st.qualityBadge.contains("720", true) || st.qualityBadge == "HD"
                else -> true
            }
            val langMatch = langFilter == null ||
                st.audioLangs.any { it.equals(langFilter, true) } ||
                st.languageLabel.contains(langFilter.orEmpty(), true)
            val searchMatch = qLower.isEmpty() ||
                st.serverLabel.lowercase(Locale.US).contains(qLower) ||
                st.addonLabel.lowercase(Locale.US).contains(qLower) ||
                st.qualityBadge.lowercase(Locale.US).contains(qLower) ||
                st.languageLabel.lowercase(Locale.US).contains(qLower) ||
                st.modeBadge.lowercase(Locale.US).contains(qLower) ||
                (st.sizeBadge?.lowercase(Locale.US)?.contains(qLower) == true)
            qualityMatch && langMatch && searchMatch
        }
    }

    val failedSources = remember(addonStatuses) {
        addonStatuses.filter { it.status == "error" }
    }
    val loadingSourcesCount = remember(addonStatuses) {
        addonStatuses.count { it.status == "loading" }
    }
    val isIdlePrompt = !idleHintMessage.isNullOrBlank() && sortedStreams.isEmpty() && !isLoading && failedSources.isEmpty() && addonStatuses.isEmpty()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
        color = palette.Surface,
        border = BorderStroke(
            1.dp,
            if (selectedStreamUrl != null) palette.Blue.copy(alpha = 0.55f) else palette.Border,
        ),
    ) {
        Column {
            // Sticky Header Row: Search + Count + Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.SurfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onToggleExpand() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isLoading || loadingSourcesCount > 0) {
                            CircularProgressIndicator(
                                color = palette.Amber,
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.CloudQueue,
                                contentDescription = null,
                                tint = palette.Amber,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = if (isIdlePrompt) title else "$title (${displayedStreams.size})",
                            color = palette.TextPrimary,
                            fontSize = PlayerDesignTokens.SectionFontSize,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (addonStatuses.isNotEmpty()) {
                            val okAddons = addonStatuses.count { it.status == "ok" }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                    .background(palette.Surface)
                                    .border(1.dp, palette.Border, RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = "$okAddons/${addonStatuses.size} addons",
                                    color = if (okAddons > 0) palette.Amber else palette.TextSecondary,
                                    fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (loadingSourcesCount > 0) {
                            Text(
                                text = "• $loadingSourcesCount loading",
                                color = palette.Amber,
                                fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (sourceGroups.size > 1) {
                            Box(
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                    .background(if (groupBySource) palette.AmberTint else palette.Surface)
                                    .border(
                                        1.dp,
                                        if (groupBySource) palette.Amber else palette.Border,
                                        RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    )
                                    .clickable { groupBySource = !groupBySource }
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Layers,
                                        contentDescription = "Group by source",
                                        tint = if (groupBySource) palette.Amber else palette.TextSecondary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = if (groupBySource) "Grouped" else "By Source",
                                        color = if (groupBySource) palette.Amber else palette.TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                .background(palette.Surface)
                                .border(1.dp, palette.Border, RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                .clickable { onRefreshAll() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "Refresh",
                                tint = palette.TextSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                .background(palette.Surface)
                                .border(1.dp, palette.Border, RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                                .clickable { onToggleExpand() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (isExpanded) "Collapse" else "Expand",
                                tint = palette.TextPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // Inline Search Field (only when expanded and not showing idle series prompt)
                if (isExpanded && !isIdlePrompt) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                            .background(palette.Background)
                            .border(1.dp, palette.Border, RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = palette.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search server, quality, language, source...",
                                    color = palette.TextDisabled,
                                    fontSize = PlayerDesignTokens.CaptionFontSize,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                cursorBrush = SolidColor(palette.Amber),
                                textStyle = TextStyle(
                                    color = palette.TextPrimary,
                                    fontSize = PlayerDesignTokens.CaptionFontSize,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Clear search",
                                tint = palette.TextSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { searchQuery = "" },
                            )
                        }
                    }

                    // Quality & Language Filter Chips + Parent Source Filter Chips
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        items(
                            items = ResourceQualityFilterTags,
                            key = { "qtag_$it" },
                            contentType = { "filter_chip" },
                        ) { qTag ->
                            val active = qualityFilter == qTag
                            ResourceFilterChip(
                                label = if (qTag == "All") "All (${sortedStreams.size})" else qTag,
                                selected = active,
                                activeColor = palette.Amber,
                                palette = palette,
                                onClick = { qualityFilter = qTag },
                            )
                        }

                        items(
                            items = detectedLanguages,
                            key = { "lang_$it" },
                            contentType = { "filter_chip" },
                        ) { lang ->
                            val active = langFilter == lang
                            ResourceFilterChip(
                                label = lang,
                                selected = active,
                                activeColor = palette.Blue,
                                palette = palette,
                                onClick = { langFilter = if (active) null else lang },
                            )
                        }

                        if (sourceGroups.size > 1) {
                            itemsIndexed(
                                items = sourceGroups,
                                key = { idx, grp -> "src_${idx}_${grp.key}" },
                                contentType = { _, _ -> "source_chip" },
                            ) { _, grp ->
                                val active = activeSourceKey == grp.key
                                ResourceFilterChip(
                                    label = "${grp.label} (${grp.streams.size})",
                                    selected = active,
                                    activeColor = palette.Blue,
                                    leadingIcon = Icons.Filled.Extension,
                                    palette = palette,
                                    onClick = { selectedSourceKey = if (active) null else grp.key },
                                )
                            }
                        }
                    }
                }
            }

            // Collapsible Body & Sticky Footer
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column {
                    HorizontalDivider(color = palette.Border, thickness = 1.dp)

                    when {
                        isLoading && sortedStreams.isEmpty() && failedSources.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                repeat(3) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(PlayerDesignTokens.ResourceRowHeight)
                                            .clip(RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                                            .background(palette.SurfaceElevated)
                                            .border(1.dp, palette.Border, RoundedCornerShape(PlayerDesignTokens.RadiusCard))
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            color = palette.Amber,
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .width(150.dp)
                                                    .height(12.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(palette.Border)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .width(96.dp)
                                                    .height(9.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(palette.Border.copy(alpha = 0.6f))
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        isIdlePrompt -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 22.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Layers,
                                    contentDescription = null,
                                    tint = palette.Amber.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = idleHintMessage.orEmpty(),
                                    color = palette.TextSecondary,
                                    fontSize = PlayerDesignTokens.BodyFontSize,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        !isLoading && displayedStreams.isEmpty() && failedSources.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = if (sortedStreams.isEmpty()) "No playable resources found for this title." else "No streams match current filters.",
                                    color = palette.TextSecondary,
                                    fontSize = PlayerDesignTokens.BodyFontSize,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (sortedStreams.isNotEmpty()) {
                                        Surface(
                                            onClick = {
                                                searchQuery = ""
                                                qualityFilter = "All"
                                                langFilter = null
                                                selectedSourceKey = null
                                            },
                                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                            color = palette.SurfaceElevated,
                                            border = BorderStroke(1.dp, palette.Border),
                                        ) {
                                            Text(
                                                text = "Clear Filters",
                                                color = palette.TextPrimary,
                                                fontSize = PlayerDesignTokens.CaptionFontSize,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                            )
                                        }
                                    }
                                    Surface(
                                        onClick = onRefreshAll,
                                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                        color = palette.Amber,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(Icons.Filled.Refresh, null, tint = palette.OnAmber, modifier = Modifier.size(15.dp))
                                            Text(
                                                text = "Retry",
                                                color = palette.OnAmber,
                                                fontSize = PlayerDesignTokens.CaptionFontSize,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = maxListHeight),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(10.dp),
                            ) {
                                if (groupBySource && activeSourceKey == null && sourceGroups.size > 1 &&
                                    searchQuery.isBlank() && qualityFilter == "All" && langFilter == null
                                ) {
                                    sourceGroups.forEachIndexed { grpIdx, grp ->
                                        item(key = "grp_hdr_${grpIdx}_${grp.key}", contentType = "source_group_hdr") {
                                            SourceGroupHeaderRow(
                                                sourceName = grp.label,
                                                count = grp.streams.size,
                                                palette = palette,
                                            )
                                        }
                                        itemsIndexed(
                                            items = grp.streams,
                                            key = { idx, st -> "rbx_grp_${grpIdx}_${idx}_${st.addonId}_${st.playableUrl}_${st.qualityBadge}" },
                                            contentType = { _, _ -> "resource_stream_row" },
                                        ) { _, stream ->
                                            val isSelected = selectedStreamUrl != null && stream.playableUrl == selectedStreamUrl
                                            val dlItem = allDownloads.firstOrNull { it.streamUrl == stream.playableUrl || it.originalUrl == stream.rawUrl }
                                            ResourceStreamRow(
                                                stream = stream,
                                                isSelected = isSelected,
                                                onClick = { onSelectStream(stream) },
                                                onDownload = { onDownloadStream?.invoke(stream) },
                                                downloadItem = dlItem,
                                                sizeRangeSpec = activeRangeSpec,
                                                isSeries = isSeries,
                                                palette = palette,
                                                resolveState = rowResolveStates[stream.playableUrl],
                                                onManualPlay = onManualPlay?.let { handler -> { handler(stream) } },
                                            )
                                        }
                                    }
                                } else {
                                    itemsIndexed(
                                        items = displayedStreams,
                                        key = { idx, st -> "rbx_${idx}_${st.addonId}_${st.playableUrl}_${st.qualityBadge}" },
                                        contentType = { _, _ -> "resource_stream_row" },
                                    ) { _, stream ->
                                        val isSelected = selectedStreamUrl != null && stream.playableUrl == selectedStreamUrl
                                        val dlItem = allDownloads.firstOrNull { it.streamUrl == stream.playableUrl || it.originalUrl == stream.rawUrl }
                                        ResourceStreamRow(
                                            stream = stream,
                                            isSelected = isSelected,
                                            onClick = { onSelectStream(stream) },
                                            onDownload = { onDownloadStream?.invoke(stream) },
                                            downloadItem = dlItem,
                                            sizeRangeSpec = activeRangeSpec,
                                            isSeries = isSeries,
                                            palette = palette,
                                            resolveState = rowResolveStates[stream.playableUrl],
                                            onManualPlay = onManualPlay?.let { handler -> { handler(stream) } },
                                        )
                                    }
                                }

                                if (failedSources.isNotEmpty()) {
                                    itemsIndexed(
                                        items = failedSources,
                                        key = { idx, st -> "rbx_fail_${idx}_${st.id}" },
                                        contentType = { _, _ -> "failed_source_row" },
                                    ) { _, failed ->
                                        FailedSourceRow(
                                            status = failed,
                                            palette = palette,
                                            onRetry = { onRetrySource(failed.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Sticky Footer: "Retry failed (n)" + "Auto-pick best"
                    if (!isIdlePrompt) {
                    HorizontalDivider(color = palette.Border, thickness = 1.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.SurfaceElevated)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val failedCount = failedSources.size
                        Surface(
                            onClick = {
                                if (failedCount > 0) {
                                    if (onRetryAllFailed != null) {
                                        onRetryAllFailed()
                                    } else {
                                        failedSources.forEach { onRetrySource(it.id) }
                                    }
                                } else {
                                    onRefreshAll()
                                }
                            },
                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                            color = if (failedCount > 0) palette.DangerTint else palette.Surface,
                            border = BorderStroke(
                                1.dp,
                                if (failedCount > 0) palette.Danger.copy(alpha = 0.65f) else palette.Border,
                            ),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = null,
                                    tint = if (failedCount > 0) palette.Danger else palette.TextSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Retry failed ($failedCount)",
                                    color = if (failedCount > 0) palette.Danger else palette.TextSecondary,
                                    fontSize = PlayerDesignTokens.CaptionFontSize,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        val hasPlayable = sortedStreams.any { it.isPlayable }
                        Surface(
                            onClick = {
                                if (onAutoPickBest != null) {
                                    onAutoPickBest()
                                } else {
                                    sortedStreams.firstOrNull { it.isPlayable }?.let { onSelectStream(it) }
                                }
                            },
                            enabled = hasPlayable,
                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                            color = if (hasPlayable) palette.Amber else palette.Surface,
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (hasPlayable) palette.OnAmber else palette.TextDisabled,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Auto-pick best",
                                    color = if (hasPlayable) palette.OnAmber else palette.TextDisabled,
                                    fontSize = PlayerDesignTokens.CaptionFontSize,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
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

@Composable
private fun ResourceFilterChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    palette: PlayerPalette,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
        color = if (selected) activeColor.copy(alpha = 0.18f) else palette.Surface,
        border = BorderStroke(1.dp, if (selected) activeColor else palette.Border),
        modifier = Modifier.height(34.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) activeColor else palette.TextSecondary,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = label,
                color = if (selected) activeColor else palette.TextSecondary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SourceGroupHeaderRow(
    sourceName: String,
    count: Int,
    palette: PlayerPalette,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp, start = 2.dp, end = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = Icons.Filled.Extension,
                contentDescription = null,
                tint = palette.Amber,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = sourceName,
                color = palette.Amber,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "$count resource${if (count == 1) "" else "s"}",
            color = palette.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ResourceStreamRow(
    stream: ResolvedStream,
    isSelected: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    downloadItem: DownloadItemEntity?,
    sizeRangeSpec: SizeRangeReducer.SizeRangeSpec,
    isSeries: Boolean,
    palette: PlayerPalette,
    resolveState: com.sakib.mymoviehouse.embed.RowResolveState? = null,
    onManualPlay: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var showMenu by remember { mutableStateOf(false) }

    val estSizeBytes = remember(stream) { DownloadEngine.extractStreamSizeBytes(stream) }
    val truth = remember(stream, estSizeBytes, isSeries) {
        SizeRangeReducer.inspectQualityTruth(stream, estSizeBytes, isSeries)
    }
    val isInActiveRange = remember(stream, sizeRangeSpec, isSeries, estSizeBytes) {
        if (!stream.isDownloadable || stream.isEmbed || stream.isHls) true
        else SizeRangeReducer.isStreamInRange(stream, sizeRangeSpec, isSeries, estSizeBytes)
    }

    val linkToTake = stream.copyableLink?.takeIf { it.isNotBlank() }
        ?: stream.playableUrl.takeIf { it.isNotBlank() }
        ?: stream.rawUrl.takeIf { it.isNotBlank() }

    val parentSourceName = stream.addonLabel.ifBlank { stream.addonId.ifBlank { stream.serverLabel } }
    val cleanLang = stream.languageLabel
        .takeIf { it.isNotBlank() && !it.equals("Unknown", true) && !it.equals("Audio: Unknown", true) }
    val typeLabel = when {
        stream.isEmbed -> "Embed"
        stream.isHls -> "HLS"
        !stream.isPlayable -> stream.modeBadge
        stream.isCustomFtp || stream.isEmby -> stream.modeBadge
        else -> "Direct"
    }
    val metaLine = listOfNotNull(
        typeLabel,
        if (stream.isEmbed) "may show ads" else null,
        stream.sizeBadge?.takeIf { it.isNotBlank() },
        cleanLang,
        stream.audioBadge?.takeIf { it.isNotBlank() },
    ).joinToString(" • ")

    Surface(
        onClick = {
            if (stream.isPlayable) {
                onClick()
            } else {
                Toast.makeText(
                    context,
                    stream.disabledReason ?: "Not directly playable — use Copy or Open link",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlayerDesignTokens.ResourceRowHeight),
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
        color = if (isSelected) palette.BlueTint else palette.SurfaceElevated,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) palette.Blue else palette.Border,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (stream.isPlayable) 1f else 0.72f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Selected",
                            tint = palette.Blue,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = stream.serverLabel,
                        color = palette.TextPrimary,
                        fontSize = PlayerDesignTokens.RowTitleFontSize,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.AmberTint)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "From: $parentSourceName",
                            color = palette.Amber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Text(
                    text = metaLine.ifBlank { stream.detailsLine },
                    color = palette.TextSecondary,
                    fontSize = PlayerDesignTokens.MetaCaptionFontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Stage 15 embed resolution state for this row.
                when (val rs = resolveState) {
                    is com.sakib.mymoviehouse.embed.RowResolveState.Resolving -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CircularProgressIndicator(
                                color = palette.AccentCyan,
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = "Resolving...",
                                color = palette.AccentCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    is com.sakib.mymoviehouse.embed.RowResolveState.NeedsManualPlay -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.AmberTint)
                                .clickable(enabled = onManualPlay != null) { onManualPlay?.invoke() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = palette.Amber,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = "Open and press play",
                                    color = palette.Amber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    is com.sakib.mymoviehouse.embed.RowResolveState.Failed -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.DangerTint)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = rs.reason,
                                color = palette.Danger,
                                fontSize = 10.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    null -> Unit
                }

                if (!stream.isPlayable && !stream.disabledReason.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.Border.copy(alpha = 0.55f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stream.disabledReason,
                            color = palette.TextSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (!stream.isPlayable || stream.isEmbed || (!stream.isDownloadable && !stream.isHls && !stream.downloadDisabledReason.isNullOrBlank())) {
                    val reasonText = if (!stream.isPlayable) {
                        stream.disabledReason ?: stream.downloadDisabledReason
                    } else {
                        stream.downloadDisabledReason
                    }
                    if (!reasonText.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (stream.isEmbed) palette.AmberTint else palette.Border.copy(alpha = 0.45f)
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Not downloadable: $reasonText",
                                color = if (stream.isEmbed) palette.Amber else palette.TextSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else if (stream.isHls && stream.isPlayable && !stream.isEmbed) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.AccentCyan.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "HLS -> MP4 Downloadable",
                            color = palette.AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (truth.isSuspicious4KLabel || (!isInActiveRange && sizeRangeSpec.limitEnabled && estSizeBytes > 0L)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (truth.isSuspicious4KLabel) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.AmberTint)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "Maybe not real 4K",
                                    color = palette.Amber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (!isInActiveRange && sizeRangeSpec.limitEnabled && estSizeBytes > 0L) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(palette.Border.copy(alpha = 0.55f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "Outside your range",
                                    color = palette.Amber,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // Right Amber Quality Tag
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.AmberTintStrong)
                    .border(1.dp, palette.Amber.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stream.qualityBadge,
                    color = palette.Amber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }

            // Copy Link button (available for EVERY source row)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.Surface)
                    .border(1.dp, palette.Border, CircleShape)
                    .clickable(enabled = !linkToTake.isNullOrBlank()) {
                        val link = linkToTake ?: return@clickable
                        clipboardManager.setText(AnnotatedString(link))
                        AppLogger.streams("Copied link from addon=${stream.addonId} host=${AppLogger.maskUrl(link)}")
                        Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "Copy link",
                    tint = if (!linkToTake.isNullOrBlank()) palette.TextPrimary else palette.TextDisabled,
                    modifier = Modifier.size(15.dp),
                )
            }

            // Open Externally button (available for EVERY source row)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.Surface)
                    .border(1.dp, palette.Border, CircleShape)
                    .clickable(enabled = !linkToTake.isNullOrBlank()) {
                        val link = linkToTake ?: return@clickable
                        AppLogger.streams("Open external link from addon=${stream.addonId} host=${AppLogger.maskUrl(link)}")
                        val opened = runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }.isSuccess
                        if (!opened) {
                            Toast.makeText(context, "No app available to open this link", Toast.LENGTH_SHORT).show()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.OpenInNew,
                    contentDescription = "Open link",
                    tint = if (!linkToTake.isNullOrBlank()) palette.TextSecondary else palette.TextDisabled,
                    modifier = Modifier.size(15.dp),
                )
            }

            // Download Icon Button
            val isDownloading = downloadItem?.status == DownloadStatus.DOWNLOADING
            val isQueued = downloadItem?.status == DownloadStatus.QUEUED
            val isPaused = downloadItem?.status == DownloadStatus.PAUSED
            val isDone = downloadItem?.status == DownloadStatus.COMPLETED
            val isFailed = downloadItem?.status == DownloadStatus.FAILED
            val canDownloadStream = stream.isPlayable && !stream.isEmbed &&
                (stream.isDownloadable || (stream.isHls && stream.playableUrl.startsWith("http", ignoreCase = true)))
            val isUnsupported = !canDownloadStream

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isDone -> GlassColors.Emerald.copy(alpha = 0.18f)
                            isDownloading || isQueued -> palette.AccentCyan.copy(alpha = 0.18f)
                            isFailed -> palette.DangerTint
                            isUnsupported -> Color.Transparent
                            else -> palette.Surface
                        }
                    )
                    .border(
                        1.dp,
                        when {
                            isDone -> GlassColors.Emerald
                            isDownloading || isQueued -> palette.AccentCyan
                            isFailed -> palette.Danger
                            isUnsupported -> palette.Border.copy(alpha = 0.4f)
                            else -> palette.Border
                        },
                        CircleShape
                    )
                    .clickable {
                        when {
                            isUnsupported -> {
                                val reason = stream.downloadDisabledReason
                                    ?: stream.disabledReason
                                    ?: "Embed or external link cannot be direct-downloaded — use Copy or Open"
                                Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
                            }
                            isDownloading || isQueued -> showMenu = true
                            isPaused -> downloadItem?.let {
                                Toast.makeText(context, "Resuming download: ${it.title}", Toast.LENGTH_SHORT).show()
                                DownloadManager.resumeDownload(context, it.id)
                            }
                            isFailed -> downloadItem?.let {
                                Toast.makeText(context, "Retrying download: ${it.title}", Toast.LENGTH_SHORT).show()
                                DownloadManager.retryDownloadItem(context, it)
                            }
                            isDone -> if (stream.isPlayable) onClick()
                            else -> onDownload()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isUnsupported -> {
                        Icon(
                            imageVector = Icons.Filled.Block,
                            contentDescription = "Direct download unsupported — tap for reason",
                            tint = palette.TextSecondary.copy(alpha = 0.45f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    isDone -> {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Downloaded • Tap to play",
                            tint = GlassColors.Emerald,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    isDownloading -> {
                        val progressPct = if (downloadItem != null && downloadItem.totalBytes > 0) {
                            ((downloadItem.downloadedBytes * 100) / downloadItem.totalBytes).coerceIn(0, 100).toInt()
                        } else 0
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                progress = { progressPct / 100f },
                                modifier = Modifier.size(26.dp),
                                color = palette.AccentCyan,
                                strokeWidth = 2.5.dp,
                            )
                            Text(
                                text = "$progressPct",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.TextPrimary,
                            )
                        }
                    }
                    isQueued -> {
                        Icon(
                            imageVector = Icons.Filled.Schedule,
                            contentDescription = "Queued",
                            tint = palette.Amber,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    isPaused -> {
                        Icon(
                            imageVector = Icons.Filled.Pause,
                            contentDescription = "Paused • Tap to resume",
                            tint = palette.Amber,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    isFailed -> {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Failed • Tap to retry",
                            tint = palette.Danger,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Filled.FileDownload,
                            contentDescription = "Download source",
                            tint = palette.Amber,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Pause Download") },
                        onClick = {
                            showMenu = false
                            downloadItem?.let { DownloadManager.pauseDownload(context, it.id) }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Cancel & Remove") },
                        onClick = {
                            showMenu = false
                            downloadItem?.let { DownloadManager.cancelDownload(context, it.id, deleteFiles = true) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FailedSourceRow(
    status: AddonScanStatus,
    palette: PlayerPalette,
    onRetry: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
        color = palette.DangerTint,
        border = BorderStroke(1.dp, palette.Danger.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = palette.Danger,
                    modifier = Modifier.size(16.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${status.name} failed",
                        color = palette.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = status.error ?: "Source timed out",
                        color = palette.Danger,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                onClick = onRetry,
                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                color = palette.Surface,
                border = BorderStroke(1.dp, palette.Danger.copy(alpha = 0.7f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Refresh, null, tint = palette.TextPrimary, modifier = Modifier.size(13.dp))
                    Text("Retry", color = palette.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
