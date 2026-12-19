package com.sakib.mymoviehouse.ui.components

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.AppStorageVolume
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.ResolvedSaveLocation
import com.sakib.mymoviehouse.download.SaveLocationType
import com.sakib.mymoviehouse.download.SizeRangeReducer
import com.sakib.mymoviehouse.download.StorageVolumeHelper
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import com.sakib.mymoviehouse.ui.theme.GlassColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Shared 3-step Quality -> Size Range -> Language selector used across:
 * - Batch Season Download sheet
 * - Single Episode Download sheet
 * - Single Movie Download sheet
 * - Streaming / Play-Now defaults (when [showLanguageRow] or [showSaveToChip] configured)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QualitySizeLangPicker(
    selectedQuality: String,
    selectedLang: String,
    sizeRangeSpec: SizeRangeReducer.SizeRangeSpec,
    isSeries: Boolean,
    onQualitySelected: (String, SizeRangeReducer.SizeRangeSpec) -> Unit,
    onSizeRangeChanged: (SizeRangeReducer.SizeRangeSpec) -> Unit,
    onLangSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    availableStreams: List<ResolvedStream> = emptyList(),
    pickedSizeBytes: Long = 0L,
    inRangeCount: Int = 0,
    outRangeCount: Int = 0,
    qualityWarning: String? = null,
    outOfRangeWarning: String? = null,
    showSaveToChip: Boolean = false,
    saveLocationSummary: String? = null,
    isSaveLocationUnavailable: Boolean = false,
    onOpenSaveLocationPicker: (() -> Unit)? = null,
    qualityOptions: List<String> = listOf("4K", "1080p", "720p", "480p"),
    showLanguageRow: Boolean = true,
) {
    val canonicalQ = SizeRangeReducer.canonicalQualityKey(selectedQuality)
    val defaults = remember(canonicalQ, isSeries) {
        SizeRangeReducer.defaultsForQuality(canonicalQ, isSeries)
    }

    var minGbText by remember(canonicalQ, sizeRangeSpec.minMb) {
        mutableStateOf(formatGbInput(sizeRangeSpec.minGb))
    }
    var maxGbText by remember(canonicalQ, sizeRangeSpec.maxMb) {
        mutableStateOf(formatGbInput(sizeRangeSpec.maxGb))
    }

    val sliderUpperBound = remember(defaults.sliderMaxGb, sizeRangeSpec.maxGb) {
        maxOf(defaults.sliderMaxGb.toFloat(), sizeRangeSpec.maxGb.toFloat(), 3.0f)
    }
    var sliderRange by remember(canonicalQ, sizeRangeSpec.minMb, sizeRangeSpec.maxMb, sliderUpperBound) {
        val lo = sizeRangeSpec.minGb.toFloat().coerceIn(0.1f, sliderUpperBound - 0.1f)
        val hi = sizeRangeSpec.maxGb.toFloat().coerceIn(lo + 0.1f, sliderUpperBound)
        mutableStateOf(lo..hi)
    }

    fun persistAndEmit(nextSpec: SizeRangeReducer.SizeRangeSpec) {
        PrefsStore.setSizeRangeSpec(nextSpec, isSeries)
        onSizeRangeChanged(nextSpec)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // STEP 1: Quality Chips
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "1. Quality",
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (pickedSizeBytes > 0L) {
                    Text(
                        text = "$canonicalQ • ${DownloadEngine.formatReadableBytes(pickedSizeBytes)}",
                        color = PlayerDesignTokens.ThemedAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(
                    items = qualityOptions,
                    key = { "qopt_$it" },
                    contentType = { "quality_chip" },
                ) { q ->
                    val qCanon = SizeRangeReducer.canonicalQualityKey(q)
                    val isSel = canonicalQ.equals(qCanon, ignoreCase = true)
                    val sampleForQ = remember(availableStreams, qCanon) {
                        availableStreams.firstOrNull { st ->
                            val truth = SizeRangeReducer.inspectQualityTruth(st)
                            truth.realQuality.equals(qCanon, ignoreCase = true) ||
                                st.qualityBadge.contains(qCanon, ignoreCase = true)
                        }
                    }
                    val sizeHint = if (isSel && pickedSizeBytes > 0L) {
                        " • ${DownloadEngine.formatReadableBytes(pickedSizeBytes)}"
                    } else if (sampleForQ != null && !sampleForQ.sizeBadge.isNullOrBlank()) {
                        " • ${sampleForQ.sizeBadge}"
                    } else {
                        ""
                    }

                    Surface(
                        onClick = {
                            val nextSpec = PrefsStore.getSizeRangeSpec(qCanon, isSeries)
                            minGbText = formatGbInput(nextSpec.minGb)
                            maxGbText = formatGbInput(nextSpec.maxGb)
                            onQualitySelected(qCanon, nextSpec)
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSel) PlayerDesignTokens.ThemedAmberTint else GlassColors.GlassFill,
                        border = BorderStroke(
                            1.dp,
                            if (isSel) PlayerDesignTokens.ThemedAmber else GlassColors.GlassBorder,
                        ),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$qCanon$sizeHint",
                                color = if (isSel) PlayerDesignTokens.ThemedAmber else GlassColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // STEP 2: Size Range tied directly to chosen Quality
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(GlassColors.SurfaceVariant)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "2. Size Range for $canonicalQ (GB)",
                    color = GlassColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Limit", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        Switch(
                            checked = sizeRangeSpec.limitEnabled,
                            onCheckedChange = { enabled ->
                                persistAndEmit(sizeRangeSpec.copy(limitEnabled = enabled))
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = GlassColors.Black,
                                checkedTrackColor = GlassColors.AccentCyan,
                            ),
                            modifier = Modifier.height(24.dp),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Strict", color = GlassColors.TextTertiary, fontSize = 10.sp)
                        Switch(
                            checked = sizeRangeSpec.strictSize,
                            enabled = sizeRangeSpec.limitEnabled,
                            onCheckedChange = { strict ->
                                persistAndEmit(sizeRangeSpec.copy(strictSize = strict))
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = GlassColors.Black,
                                checkedTrackColor = PlayerDesignTokens.ThemedAmber,
                            ),
                            modifier = Modifier.height(24.dp),
                        )
                    }
                }
            }

            if (sizeRangeSpec.limitEnabled) {
                RangeSlider(
                    value = sliderRange,
                    onValueChange = { next ->
                        val lo = ((next.start * 10f).roundToInt() / 10f).coerceIn(0.1f, sliderUpperBound - 0.1f)
                        val hi = ((next.endInclusive * 10f).roundToInt() / 10f).coerceIn(lo + 0.1f, sliderUpperBound)
                        sliderRange = lo..hi
                        minGbText = formatGbInput(lo.toDouble())
                        maxGbText = formatGbInput(hi.toDouble())
                    },
                    onValueChangeFinished = {
                        val minMb = (sliderRange.start * 1024f).roundToInt().coerceAtLeast(100)
                        val maxMb = maxOf(minMb + 100, (sliderRange.endInclusive * 1024f).roundToInt())
                        persistAndEmit(
                            sizeRangeSpec.copy(
                                quality = canonicalQ,
                                minMb = minMb,
                                maxMb = maxMb,
                            )
                        )
                    },
                    valueRange = 0.1f..sliderUpperBound,
                    colors = SliderDefaults.colors(
                        thumbColor = GlassColors.AccentCyan,
                        activeTrackColor = GlassColors.AccentCyan,
                        inactiveTrackColor = GlassColors.GlassBorder,
                    ),
                )

                // Quality-specific Presets
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        items = defaults.presets,
                        key = { "preset_${it.first}" },
                        contentType = { "size_preset_chip" },
                    ) { (presetLabel, bounds) ->
                        val pMinMb = (bounds.first * 1024.0).roundToInt()
                        val pMaxMb = (bounds.second * 1024.0).roundToInt()
                        val isPresetSel = kotlin.math.abs(sizeRangeSpec.minMb - pMinMb) <= 40 &&
                            kotlin.math.abs(sizeRangeSpec.maxMb - pMaxMb) <= 40
                        Surface(
                            onClick = {
                                minGbText = formatGbInput(bounds.first)
                                maxGbText = formatGbInput(bounds.second)
                                val nextSpec = sizeRangeSpec.copy(
                                    quality = canonicalQ,
                                    minMb = pMinMb,
                                    maxMb = pMaxMb,
                                )
                                persistAndEmit(nextSpec)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isPresetSel) GlassColors.AccentCyan.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            border = BorderStroke(
                                1.dp,
                                if (isPresetSel) GlassColors.AccentCyan else GlassColors.GlassBorder,
                            ),
                        ) {
                            Text(
                                text = presetLabel,
                                color = if (isPresetSel) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                // Exact Min / Max GB Fields
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = minGbText,
                        onValueChange = { typed ->
                            minGbText = typed
                            val parsed = typed.toDoubleOrNull()
                            if (parsed != null && parsed >= 0.05) {
                                val nextMinMb = (parsed * 1024.0).roundToInt().coerceAtLeast(100)
                                val nextMaxMb = maxOf(nextMinMb + 100, sizeRangeSpec.maxMb)
                                persistAndEmit(
                                    sizeRangeSpec.copy(
                                        quality = canonicalQ,
                                        minMb = nextMinMb,
                                        maxMb = nextMaxMb,
                                    )
                                )
                            }
                        },
                        label = { Text("Min GB", fontSize = 10.sp, color = GlassColors.TextTertiary) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = TextStyle(fontSize = 12.sp, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GlassColors.AccentCyan,
                            unfocusedBorderColor = GlassColors.GlassBorder,
                            focusedTextColor = GlassColors.TextPrimary,
                            unfocusedTextColor = GlassColors.TextPrimary,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = maxGbText,
                        onValueChange = { typed ->
                            maxGbText = typed
                            val parsed = typed.toDoubleOrNull()
                            if (parsed != null && parsed >= 0.1) {
                                val nextMaxMb = (parsed * 1024.0).roundToInt().coerceAtLeast(sizeRangeSpec.minMb + 100)
                                persistAndEmit(
                                    sizeRangeSpec.copy(
                                        quality = canonicalQ,
                                        maxMb = nextMaxMb,
                                    )
                                )
                            }
                        },
                        label = { Text("Max GB", fontSize = 10.sp, color = GlassColors.TextTertiary) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = TextStyle(fontSize = 12.sp, color = GlassColors.TextPrimary, fontWeight = FontWeight.Bold),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GlassColors.AccentCyan,
                            unfocusedBorderColor = GlassColors.GlassBorder,
                            focusedTextColor = GlassColors.TextPrimary,
                            unfocusedTextColor = GlassColors.TextPrimary,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Text(
                    text = "Size Limit OFF — picks best clean $canonicalQ source regardless of GB.",
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                )
            }

            // Live Range Count + Truth Warnings
            if (inRangeCount > 0 || outRangeCount > 0) {
                Text(
                    text = "$inRangeCount sources in range, $outRangeCount outside",
                    color = if (inRangeCount > 0) GlassColors.AccentCyan else PlayerDesignTokens.ThemedAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (!outOfRangeWarning.isNullOrBlank()) {
                Text(
                    text = outOfRangeWarning,
                    color = PlayerDesignTokens.ThemedAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (!qualityWarning.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = PlayerDesignTokens.ThemedAmber,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = qualityWarning,
                        color = PlayerDesignTokens.ThemedAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // STEP 3: Audio Language Chips
        if (showLanguageRow) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "3. Audio Language",
                    color = GlassColors.TextTertiary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("Both", "Hindi", "English").forEach { lang ->
                        val isSel = selectedLang.equals(lang, ignoreCase = true)
                        Surface(
                            onClick = { onLangSelected(lang) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSel) GlassColors.Accent.copy(alpha = 0.25f) else GlassColors.GlassFill,
                            border = BorderStroke(
                                1.dp,
                                if (isSel) GlassColors.Accent else GlassColors.GlassBorder,
                            ),
                            modifier = Modifier.weight(1f).height(32.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = lang,
                                    color = if (isSel) GlassColors.TextPrimary else GlassColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Optional Save To chip (Batch sheet & Single download sheet)
        if (showSaveToChip && onOpenSaveLocationPicker != null) {
            Surface(
                onClick = onOpenSaveLocationPicker,
                shape = RoundedCornerShape(12.dp),
                color = if (isSaveLocationUnavailable) PlayerDesignTokens.ThemedDanger.copy(alpha = 0.16f) else GlassColors.SurfaceVariant,
                border = BorderStroke(
                    1.dp,
                    if (isSaveLocationUnavailable) PlayerDesignTokens.ThemedDanger else GlassColors.GlassBorder,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = if (isSaveLocationUnavailable) Icons.Filled.Warning else Icons.Filled.FolderOpen,
                            contentDescription = null,
                            tint = if (isSaveLocationUnavailable) PlayerDesignTokens.ThemedDanger else GlassColors.AccentCyan,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Save to: ${saveLocationSummary ?: "Phone storage"}",
                            color = if (isSaveLocationUnavailable) PlayerDesignTokens.ThemedDanger else GlassColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "Change",
                        color = GlassColors.AccentHover,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

private fun formatGbInput(gb: Double): String {
    val rounded = (gb * 10.0).roundToInt() / 10.0
    return if (rounded % 1.0 == 0.0) {
        String.format(Locale.US, "%.1f", rounded)
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
}

@Composable
fun SaveLocationPickerDialog(
    currentType: SaveLocationType,
    currentTreeUri: String?,
    onDismiss: () -> Unit,
    onSelectLocation: (SaveLocationType, String?) -> Unit,
) {
    val context = LocalContext.current
    var volumes by remember { mutableStateOf<List<AppStorageVolume>>(emptyList()) }
    var resolvedCurrent by remember { mutableStateOf<ResolvedSaveLocation?>(null) }
    var safInfoLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentType, currentTreeUri) {
        volumes = runCatching { StorageVolumeHelper.getAppStorageVolumes(context) }.getOrDefault(emptyList())
        resolvedCurrent = runCatching {
            StorageVolumeHelper.resolveCurrentLocation(context, currentType, currentTreeUri)
        }.getOrNull()
        val parsedUri = currentTreeUri?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (parsedUri != null) {
            val safCheck = runCatching { StorageVolumeHelper.inspectSafTreeUri(context, parsedUri) }.getOrNull()
            if (safCheck != null && safCheck.accessible) {
                safInfoLabel = "${safCheck.folderDisplayName} (free ${DownloadEngine.formatReadableBytes(safCheck.freeBytes)})"
            } else if (currentType == SaveLocationType.SAF) {
                safInfoLabel = safCheck?.errorReason ?: "Selected folder unavailable"
            }
        }
    }

    val openTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val persisted = StorageVolumeHelper.persistSafPermission(context, uri)
            if (persisted) {
                PrefsStore.setSaveLocation(SaveLocationType.SAF.prefValue, uri.toString())
                onSelectLocation(SaveLocationType.SAF, uri.toString())
                onDismiss()
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GlassColors.Surface,
        titleContentColor = GlassColors.TextPrimary,
        textContentColor = GlassColors.TextSecondary,
        title = {
            Text("Choose Save Location", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val unavailable = resolvedCurrent as? ResolvedSaveLocation.Unavailable
                if (unavailable != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(PlayerDesignTokens.ThemedDanger.copy(alpha = 0.16f))
                            .padding(10.dp),
                    ) {
                        Text(
                            text = unavailable.reason,
                            color = PlayerDesignTokens.ThemedDanger,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // App-specific volumes: Phone storage (index 0) and SD card (index 1+, hidden if absent)
                volumes.forEach { vol ->
                    val isSelected = currentType == vol.type
                    val freeStr = DownloadEngine.formatReadableBytes(vol.freeBytes)
                    Surface(
                        onClick = {
                            PrefsStore.setSaveLocation(vol.type.prefValue, "")
                            onSelectLocation(vol.type, null)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) GlassColors.Accent.copy(alpha = 0.2f) else GlassColors.SurfaceVariant,
                        border = BorderStroke(1.dp, if (isSelected) GlassColors.Accent else GlassColors.GlassBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RadioButton(
                                selected = isSelected,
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
                                    text = "App folder — files are deleted if the app is uninstalled.",
                                    color = GlassColors.TextTertiary,
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }
                }

                // SAF Custom Folder Option
                val isSafSel = currentType == SaveLocationType.SAF
                Surface(
                    onClick = { openTreeLauncher.launch(null) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSafSel) GlassColors.AccentCyan.copy(alpha = 0.2f) else GlassColors.SurfaceVariant,
                    border = BorderStroke(1.dp, if (isSafSel) GlassColors.AccentCyan else GlassColors.GlassBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(
                            selected = isSafSel,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = GlassColors.AccentCyan),
                        )
                        Icon(
                            imageVector = Icons.Filled.Folder,
                            contentDescription = null,
                            tint = PlayerDesignTokens.ThemedAmber,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Choose folder...",
                                color = GlassColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = safInfoLabel ?: "Pick Movies/, Download/, or an SD card folder (survives uninstall).",
                                color = if (isSafSel && resolvedCurrent is ResolvedSaveLocation.Unavailable) {
                                    PlayerDesignTokens.ThemedDanger
                                } else {
                                    GlassColors.TextTertiary
                                },
                                fontSize = 10.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Text(
                    text = "Android hides Android/data in file managers. Choose a folder (Movies or Download) if you want to see the files in your file manager.",
                    color = GlassColors.TextTertiary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = GlassColors.AccentCyan)
            }
        },
    )
}
