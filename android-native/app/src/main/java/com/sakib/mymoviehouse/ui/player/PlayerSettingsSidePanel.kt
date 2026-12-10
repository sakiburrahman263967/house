package com.sakib.mymoviehouse.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.ui.EQ_PRESETS
import com.sakib.mymoviehouse.ui.EqPreset
import com.sakib.mymoviehouse.ui.PlayerDesignTokens
import com.sakib.mymoviehouse.ui.VideoEqState
import com.sakib.mymoviehouse.ui.components.ResourceStreamsBox
import com.sakib.mymoviehouse.ui.formatLanguageName
import org.videolan.libvlc.MediaPlayer
import java.util.Locale
import kotlin.math.roundToInt

enum class PlayerSettingsTab(val label: String) {
    VIDEO_EQ("Video EQ"),
    AUDIO("Audio"),
    SUBTITLES("Subtitles"),
    EPISODES("Episodes"),
    SERVERS("Servers"),
}

/**
 * Custom 5dp-track, 18dp-white-thumb Amber slider matching PotPlayer / UI2 & UI1 specs.
 */
@Composable
fun PotAmberSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    thumbHaloAlpha: Float = 0.25f,
    abStartFrac: Float? = null,
    abEndFrac: Float? = null,
) {
    val min = valueRange.start
    val max = valueRange.endInclusive.coerceAtLeast(min + 0.0001f)
    val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    var widthPx by remember { mutableFloatStateOf(1f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(min, max) {
                detectTapGestures { pos ->
                    val frac = (pos.x / widthPx).coerceIn(0f, 1f)
                    latestOnChange(min + frac * (max - min))
                    latestOnFinished?.invoke()
                }
            }
            .pointerInput(min, max) {
                detectDragGestures(
                    onDragStart = { start ->
                        val frac = (start.x / widthPx).coerceIn(0f, 1f)
                        latestOnChange(min + frac * (max - min))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                        latestOnChange(min + frac * (max - min))
                    },
                    onDragEnd = { latestOnFinished?.invoke() },
                    onDragCancel = { latestOnFinished?.invoke() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
            val trackHeightPx = 5.dp.toPx()
            val centerY = size.height / 2f
            val trackTop = centerY - trackHeightPx / 2f
            val thumbRadius = 9.dp.toPx() // 18dp diameter
            val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
            val thumbX = thumbRadius + usableWidth * fraction

            // Inactive track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(thumbRadius, trackTop),
                size = Size(usableWidth, trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx / 2f),
            )

            // Active amber fill
            drawRoundRect(
                color = PlayerDesignTokens.Amber,
                topLeft = Offset(thumbRadius, trackTop),
                size = Size((usableWidth * fraction).coerceAtLeast(0f), trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx / 2f),
            )

            // Optional A-B loop tick markers
            abStartFrac?.let { af ->
                val ax = thumbRadius + usableWidth * af.coerceIn(0f, 1f)
                drawRoundRect(
                    color = PlayerDesignTokens.Blue,
                    topLeft = Offset(ax - 2.dp.toPx(), centerY - 7.dp.toPx()),
                    size = Size(4.dp.toPx(), 14.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            abEndFrac?.let { bf ->
                val bx = thumbRadius + usableWidth * bf.coerceIn(0f, 1f)
                drawRoundRect(
                    color = PlayerDesignTokens.Danger,
                    topLeft = Offset(bx - 2.dp.toPx(), centerY - 7.dp.toPx()),
                    size = Size(4.dp.toPx(), 14.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }

            // Amber halo behind 18dp white thumb
            drawCircle(
                color = PlayerDesignTokens.Amber.copy(alpha = thumbHaloAlpha),
                radius = thumbRadius + 5.dp.toPx(),
                center = Offset(thumbX, centerY),
            )
            // White 18dp thumb
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(thumbX, centerY),
            )
        }
    }
}

/**
 * Pink seekbar matching the reference player UI: light-pink played fill,
 * translucent pink buffered track, deep-purple remainder, small white pill thumb.
 * Same tap/drag contract as [PotAmberSlider].
 */
@Composable
fun PotPinkSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    bufferedFraction: Float = 0f,
    abStartFrac: Float? = null,
    abEndFrac: Float? = null,
) {
    val min = valueRange.start
    val max = valueRange.endInclusive.coerceAtLeast(min + 0.0001f)
    val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    var widthPx by remember { mutableFloatStateOf(1f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(min, max) {
                detectTapGestures { pos ->
                    val frac = (pos.x / widthPx).coerceIn(0f, 1f)
                    latestOnChange(min + frac * (max - min))
                    latestOnFinished?.invoke()
                }
            }
            .pointerInput(min, max) {
                detectDragGestures(
                    onDragStart = { start ->
                        val frac = (start.x / widthPx).coerceIn(0f, 1f)
                        latestOnChange(min + frac * (max - min))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                        latestOnChange(min + frac * (max - min))
                    },
                    onDragEnd = { latestOnFinished?.invoke() },
                    onDragCancel = { latestOnFinished?.invoke() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(22.dp)) {
            val trackHeightPx = 7.dp.toPx()
            val centerY = size.height / 2f
            val trackTop = centerY - trackHeightPx / 2f
            val thumbRadius = 5.dp.toPx() // small pill thumb
            val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
            val thumbX = thumbRadius + usableWidth * fraction
            val buffered = bufferedFraction.coerceIn(fraction, 1f)

            // Deep-purple remainder track
            drawRoundRect(
                color = PlayerDesignTokens.PinkDeep,
                topLeft = Offset(thumbRadius, trackTop),
                size = Size(usableWidth, trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx / 2f),
            )
            // Translucent pink buffered portion
            if (buffered > fraction) {
                drawRoundRect(
                    color = PlayerDesignTokens.Pink.copy(alpha = 0.45f),
                    topLeft = Offset(thumbRadius + usableWidth * fraction, trackTop),
                    size = Size((usableWidth * (buffered - fraction)).coerceAtLeast(0f), trackHeightPx),
                    cornerRadius = CornerRadius(trackHeightPx / 2f),
                )
            }
            // Light-pink played fill
            drawRoundRect(
                color = PlayerDesignTokens.Pink,
                topLeft = Offset(thumbRadius, trackTop),
                size = Size((usableWidth * fraction).coerceAtLeast(0f), trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx / 2f),
            )

            // Optional A-B loop tick markers
            abStartFrac?.let { af ->
                val ax = thumbRadius + usableWidth * af.coerceIn(0f, 1f)
                drawRoundRect(
                    color = PlayerDesignTokens.Blue,
                    topLeft = Offset(ax - 2.dp.toPx(), centerY - 7.dp.toPx()),
                    size = Size(4.dp.toPx(), 14.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            abEndFrac?.let { bf ->
                val bx = thumbRadius + usableWidth * bf.coerceIn(0f, 1f)
                drawRoundRect(
                    color = PlayerDesignTokens.Danger,
                    topLeft = Offset(bx - 2.dp.toPx(), centerY - 7.dp.toPx()),
                    size = Size(4.dp.toPx(), 14.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }

            // Small white pill thumb
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(thumbX - 3.dp.toPx(), centerY - 8.dp.toPx()),
                size = Size(6.dp.toPx(), 16.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerSettingsSidePanel(
    activeTab: PlayerSettingsTab,
    onSelectTab: (PlayerSettingsTab) -> Unit,
    sectionExpandedMap: Map<String, Boolean>,
    onToggleSection: (String) -> Unit,
    onCollapseOrExpandAll: (List<String>) -> Unit,
    onClose: () -> Unit,
    // Video EQ state & actions
    eqState: VideoEqState,
    isComparing: Boolean,
    onCompareHoldChange: (Boolean) -> Unit,
    onSelectPreset: (EqPreset) -> Unit,
    onChangeIntensity: (Int) -> Unit,
    onChangeEqParam: (String, Int) -> Unit,
    onResetEq: () -> Unit,
    // Fit / Speed / Quality / A-B Loop
    aspectModes: List<String>,
    aspectIndex: Int,
    onSelectAspect: (Int) -> Unit,
    isLiveTv: Boolean,
    speedOptions: List<Float>,
    playbackSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    selectedVideoHeight: Int,
    onSelectVideoQuality: (TrackGroup?, Int, Int) -> Unit,
    positionMs: Long,
    loopStartMs: Long?,
    loopEndMs: Long?,
    onMarkLoopA: () -> Unit,
    onMarkLoopB: () -> Unit,
    onClearLoop: () -> Unit,
    formatDurationFn: (Long) -> String,
    // Audio state & actions
    useLibVlc: Boolean,
    vlcPlayer: MediaPlayer?,
    exoPlayer: ExoPlayer?,
    volumePct: Int,
    isMuted: Boolean,
    audioMode: String,
    onChangeVolume: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onSelectAudioMode: (String) -> Unit,
    onSwitchToExoKeepingPosition: () -> Unit,
    onSwitchEngine: (Boolean) -> Unit,
    onOpenExternalPlayer: () -> Unit,
    // Subtitles state & actions
    externalSubtitles: List<SubtitleTrack>,
    selectedExternalSubUrl: String?,
    customSubLabel: String?,
    customCuesCount: Int,
    subtitleEnabled: Boolean,
    subtitleOffsetSec: Float,
    subtitleSize: String,
    onPickSrtFile: () -> Unit,
    onDisableSubtitles: () -> Unit,
    onSelectOnlineSub: (SubtitleTrack) -> Unit,
    onSelectEmbeddedVlcSub: (Int, String) -> Unit,
    onSelectEmbeddedExoSub: (TrackGroup, Int, String) -> Unit,
    onChangeSubtitleOffset: (Float) -> Unit,
    onChangeSubtitleSize: (String) -> Unit,
    // Servers / Resources
    streams: List<ResolvedStream>,
    activeStreamUrl: String,
    addonStatuses: List<AddonScanStatus>,
    isScanningResources: Boolean,
    onSelectStream: (ResolvedStream) -> Unit,
    onRetrySource: (String) -> Unit,
    onRefreshAllSources: () -> Unit,
    isEmbedStream: Boolean = false,
    // Series Episodes & Next Episode
    isSeries: Boolean = false,
    seriesSeasons: List<Season> = emptyList(),
    selectedSeasonNumber: Int = 1,
    seriesEpisodes: List<Episode> = emptyList(),
    isLoadingEpisodes: Boolean = false,
    currentEpisodeLabel: String? = null,
    nextEpisode: Episode? = null,
    onSelectSeason: (Int) -> Unit = {},
    onSelectEpisode: (Episode) -> Unit = {},
    onNextEpisode: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val activeTabSectionIds = when (activeTab) {
        PlayerSettingsTab.VIDEO_EQ -> buildList {
            add("vp_eq_presets")
            add("vp_eq_picture")
            add("vp_fit_speed")
            if (!isLiveTv) add("vp_ab_loop")
        }
        PlayerSettingsTab.AUDIO -> listOf("vp_audio_boost", "vp_audio_modes", "vp_audio_tracks")
        PlayerSettingsTab.SUBTITLES -> listOf("vp_sub_cc", "vp_sub_style_sync", "vp_sub_tracks")
        PlayerSettingsTab.EPISODES -> listOf("vp_ep_list")
        PlayerSettingsTab.SERVERS -> listOf("vp_server_list", "vp_engine_switch")
    }
    val anyExpandedInTab = activeTabSectionIds.any { sectionExpandedMap[it] == true }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .fillMaxWidth(0.39f)
            .widthIn(min = 310.dp, max = 460.dp)
            .background(PlayerDesignTokens.SettingsPanelBg)
            .border(BorderStroke(1.dp, PlayerDesignTokens.Border))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { /* absorb panel background taps */ }
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ─── Sticky Header ───
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Settings",
                color = PlayerDesignTokens.TextPrimary,
                fontSize = PlayerDesignTokens.TitleFontSize,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = { onCollapseOrExpandAll(activeTabSectionIds) },
                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                    color = PlayerDesignTokens.SurfaceElevated,
                    border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                    modifier = Modifier.height(36.dp),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (anyExpandedInTab) "Collapse all" else "Expand all",
                            color = PlayerDesignTokens.TextSecondary,
                            fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Surface(
                    onClick = onClose,
                    shape = RoundedCornerShape(24.dp),
                    color = PlayerDesignTokens.SurfaceElevated,
                    border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close Settings",
                            tint = PlayerDesignTokens.TextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // ─── Sticky Tabs ───
        val visibleTabs = remember(isSeries) {
            PlayerSettingsTab.entries.filter { it != PlayerSettingsTab.EPISODES || isSeries }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            visibleTabs.forEach { tab ->
                val active = activeTab == tab
                Surface(
                    onClick = { onSelectTab(tab) },
                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                    color = if (active) PlayerDesignTokens.Amber else PlayerDesignTokens.Surface,
                    border = BorderStroke(
                        1.dp,
                        if (active) PlayerDesignTokens.Amber else PlayerDesignTokens.Border,
                    ),
                    modifier = Modifier.weight(1f).height(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 3.dp)) {
                        Text(
                            text = tab.label,
                            color = if (active) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = PlayerDesignTokens.Border, thickness = 1.dp)

        // ─── Scrollable Accordion Body ───
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isEmbedStream && activeTab != PlayerSettingsTab.SERVERS && activeTab != PlayerSettingsTab.EPISODES) {
                Surface(
                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                    color = PlayerDesignTokens.AmberTint,
                    border = BorderStroke(1.dp, PlayerDesignTokens.Amber.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Web Embed stream active — switch to a direct server in Servers tab for Video EQ, Audio DSP, or native Subtitles.",
                        color = PlayerDesignTokens.Amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            when (activeTab) {
                PlayerSettingsTab.VIDEO_EQ -> {
                    val presetName = EQ_PRESETS.firstOrNull { it.id == eqState.presetId }?.name ?: "Custom"
                    PanelAccordionCard(
                        title = "Presets & Intensity",
                        summary = "$presetName • ${eqState.intensityPct}%",
                        isExpanded = sectionExpandedMap["vp_eq_presets"] ?: true,
                        onToggle = { onToggleSection("vp_eq_presets") },
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            EQ_PRESETS.forEach { preset ->
                                val selected = eqState.presetId == preset.id
                                Surface(
                                    onClick = { onSelectPreset(preset) },
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    color = if (selected) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) PlayerDesignTokens.Amber else PlayerDesignTokens.Border,
                                    ),
                                    modifier = Modifier.height(36.dp),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = preset.name,
                                            color = if (selected) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }

                        PanelSliderRow(
                            label = "Preset Intensity",
                            valueText = "${eqState.intensityPct}%",
                            value = eqState.intensityPct.toFloat(),
                            range = 0f..100f,
                            onValueChange = { onChangeIntensity(it.roundToInt()) },
                        )
                    }

                    PanelAccordionCard(
                        title = "Picture",
                        summary = "B ${eqState.brightnessPct}% • C ${eqState.contrastPct}% • S ${eqState.saturationPct}% • γ ${String.format(Locale.US, "%.2f", eqState.gammaFloat)}",
                        isExpanded = sectionExpandedMap["vp_eq_picture"] ?: false,
                        onToggle = { onToggleSection("vp_eq_picture") },
                    ) {
                        PanelSliderRow(
                            label = "Brightness",
                            valueText = "${eqState.brightnessPct}%",
                            value = eqState.brightnessPct.toFloat(),
                            range = 0f..200f,
                            onValueChange = { onChangeEqParam("b", it.roundToInt()) },
                        )
                        PanelSliderRow(
                            label = "Contrast",
                            valueText = "${eqState.contrastPct}%",
                            value = eqState.contrastPct.toFloat(),
                            range = 0f..200f,
                            onValueChange = { onChangeEqParam("c", it.roundToInt()) },
                        )
                        PanelSliderRow(
                            label = "Saturation",
                            valueText = "${eqState.saturationPct}%",
                            value = eqState.saturationPct.toFloat(),
                            range = 0f..300f,
                            onValueChange = { onChangeEqParam("s", it.roundToInt()) },
                        )
                        PanelSliderRow(
                            label = "Gamma",
                            valueText = String.format(Locale.US, "%.2f", eqState.gammaFloat),
                            value = eqState.gammaPct.toFloat(),
                            range = 1f..1000f,
                            onValueChange = { onChangeEqParam("g", it.roundToInt()) },
                        )
                        PanelSliderRow(
                            label = "Hue",
                            valueText = "${eqState.hueDeg}°",
                            value = eqState.hueDeg.toFloat(),
                            range = -180f..180f,
                            onValueChange = { onChangeEqParam("h", it.roundToInt()) },
                        )
                        PanelSliderRow(
                            label = "Sharpness",
                            valueText = "${eqState.sharpnessPct}%",
                            value = eqState.sharpnessPct.toFloat(),
                            range = 0f..100f,
                            onValueChange = { onChangeEqParam("sh", it.roundToInt()) },
                        )
                    }

                    PanelAccordionCard(
                        title = "Fit & Speed",
                        summary = "${aspectModes[aspectIndex]} • ${playbackSpeed}x" +
                            if (!useLibVlc && selectedVideoHeight > 0) " • ${selectedVideoHeight}p" else "",
                        isExpanded = sectionExpandedMap["vp_fit_speed"] ?: false,
                        onToggle = { onToggleSection("vp_fit_speed") },
                    ) {
                        Text(
                            text = "Aspect / Fit",
                            color = PlayerDesignTokens.TextSecondary,
                            fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            aspectModes.forEachIndexed { idx, mode ->
                                val sel = aspectIndex == idx
                                PanelChoiceChip(
                                    label = mode,
                                    selected = sel,
                                    onClick = { onSelectAspect(idx) },
                                )
                            }
                        }

                        if (!isLiveTv) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Playback Speed",
                                color = PlayerDesignTokens.TextSecondary,
                                fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                                fontWeight = FontWeight.SemiBold,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                speedOptions.forEach { spd ->
                                    PanelChoiceChip(
                                        label = "${spd}x",
                                        selected = playbackSpeed == spd,
                                        onClick = { onSelectSpeed(spd) },
                                    )
                                }
                            }
                        }

                        if (!useLibVlc && exoPlayer != null) {
                            val videoGroups = exoPlayer.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.length > 1 }
                            if (videoGroups.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Stream Quality",
                                    color = PlayerDesignTokens.TextSecondary,
                                    fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PanelChoiceChip(
                                        label = "Auto",
                                        selected = selectedVideoHeight <= 0,
                                        onClick = { onSelectVideoQuality(null, -1, -1) },
                                    )
                                    videoGroups.forEach { grp ->
                                        for (i in 0 until grp.length) {
                                            val fmt = grp.getTrackFormat(i)
                                            if (fmt.height > 0) {
                                                PanelChoiceChip(
                                                    label = "${fmt.height}p",
                                                    selected = selectedVideoHeight == fmt.height,
                                                    onClick = { onSelectVideoQuality(grp.mediaTrackGroup, i, fmt.height) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!isLiveTv) {
                        val aMs = loopStartMs
                        val bMs = loopEndMs
                        PanelAccordionCard(
                            title = "A-B Loop Repeat",
                            summary = when {
                                aMs != null && bMs != null -> "${formatDurationFn(aMs)} → ${formatDurationFn(bMs)}"
                                aMs != null -> "A: ${formatDurationFn(aMs)}"
                                else -> "Off"
                            },
                            isExpanded = sectionExpandedMap["vp_ab_loop"] ?: false,
                            onToggle = { onToggleSection("vp_ab_loop") },
                        ) {
                            Text(
                                text = "Current: ${formatDurationFn(positionMs)}",
                                color = PlayerDesignTokens.TextSecondary,
                                fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    onClick = onMarkLoopA,
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    color = PlayerDesignTokens.AmberTint,
                                    border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                                    modifier = Modifier.height(38.dp),
                                ) {
                                    Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                        Text("Mark A", color = PlayerDesignTokens.Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Surface(
                                    onClick = onMarkLoopB,
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    color = PlayerDesignTokens.AmberTint,
                                    border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                                    modifier = Modifier.height(38.dp),
                                ) {
                                    Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                        Text("Mark B", color = PlayerDesignTokens.Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Surface(
                                    onClick = onClearLoop,
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    color = PlayerDesignTokens.DangerTint,
                                    border = BorderStroke(1.dp, PlayerDesignTokens.Danger.copy(alpha = 0.6f)),
                                    modifier = Modifier.height(38.dp),
                                ) {
                                    Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                        Text("Clear", color = PlayerDesignTokens.Danger, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                PlayerSettingsTab.AUDIO -> {
                    val effectiveMode = AudioEffectsHelper.effectiveMode(audioMode, useLibVlc)
                    PanelAccordionCard(
                        title = "Volume & Gain Boost",
                        summary = if (isMuted) "MUTED" else if (volumePct > 100) "$volumePct% Boost" else "$volumePct%",
                        isExpanded = sectionExpandedMap["vp_audio_boost"] ?: true,
                        onToggle = { onToggleSection("vp_audio_boost") },
                    ) {
                        PanelSliderRow(
                            label = "Master Volume (0–200%)",
                            valueText = if (isMuted) "MUTED" else "$volumePct%",
                            value = if (isMuted) 0f else volumePct.toFloat(),
                            range = 0f..200f,
                            onValueChange = { onChangeVolume(it.roundToInt()) },
                        )
                    }

                    PanelAccordionCard(
                        title = "Sound Modes",
                        summary = AudioEffectsHelper.modeDisplayName(effectiveMode),
                        isExpanded = sectionExpandedMap["vp_audio_modes"] ?: false,
                        onToggle = { onToggleSection("vp_audio_modes") },
                    ) {
                        val modes = listOf(
                            Triple("normal", "Clean / Standard", "Pure original audio"),
                            Triple("bass", "Deep Bass Boost", "+11 dB punch + limiter"),
                            Triple("8d", "8D Spatial Mode", "8s rotating stereo pan + room"),
                            Triple("hall", "Big Cinema Hall", "Large-hall reverb + virtualizer"),
                        )
                        modes.forEach { (mId, mTitle, mSub) ->
                            val supported = AudioEffectsHelper.isModeSupported(mId, useLibVlc)
                            val sel = supported && effectiveMode == mId
                            Surface(
                                onClick = {
                                    if (supported) onSelectAudioMode(mId)
                                },
                                enabled = supported,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                                color = when {
                                    sel -> PlayerDesignTokens.AmberTint
                                    !supported -> PlayerDesignTokens.Surface
                                    else -> PlayerDesignTokens.SurfaceElevated
                                },
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        sel -> PlayerDesignTokens.Amber
                                        !supported -> PlayerDesignTokens.Border.copy(alpha = 0.6f)
                                        else -> PlayerDesignTokens.Border
                                    },
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(11.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = mTitle,
                                            color = when {
                                                sel -> PlayerDesignTokens.Amber
                                                !supported -> PlayerDesignTokens.TextDisabled
                                                else -> PlayerDesignTokens.TextPrimary
                                            },
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = if (supported) mSub else "Needs Exo",
                                            color = if (supported) PlayerDesignTokens.TextSecondary else PlayerDesignTokens.TextDisabled,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    if (!supported) {
                                        Surface(
                                            onClick = {
                                                onSelectAudioMode(mId)
                                                onSwitchToExoKeepingPosition()
                                            },
                                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                            color = PlayerDesignTokens.AmberTint,
                                            border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                                        ) {
                                            Text(
                                                text = "Needs Exo • Switch",
                                                color = PlayerDesignTokens.Amber,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                            )
                                        }
                                    } else if (sel) {
                                        Icon(Icons.Filled.CheckCircle, null, tint = PlayerDesignTokens.Amber, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    PanelAccordionCard(
                        title = "Audio Tracks",
                        summary = if (useLibVlc) "LibVLC Tracks" else "ExoPlayer Tracks",
                        isExpanded = sectionExpandedMap["vp_audio_tracks"] ?: false,
                        onToggle = { onToggleSection("vp_audio_tracks") },
                    ) {
                        if (useLibVlc) {
                            val tracks = vlcPlayer?.audioTracks?.toList().orEmpty()
                            val currentId = vlcPlayer?.audioTrack ?: -1
                            if (tracks.isEmpty()) {
                                Text("Single / Default Track Active", color = PlayerDesignTokens.TextSecondary, fontSize = 13.sp)
                            } else {
                                tracks.forEach { t ->
                                    val sel = t.id == currentId
                                    TrackSelectionRow(
                                        label = formatLanguageName(t.name).ifBlank { "Audio ${t.id}" },
                                        selected = sel,
                                        onClick = { vlcPlayer?.setAudioTrack(t.id) },
                                    )
                                }
                            }
                        } else {
                            val audioGroups = exoPlayer?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO }.orEmpty()
                            if (audioGroups.isEmpty()) {
                                Text("Single / Default Track Active", color = PlayerDesignTokens.TextSecondary, fontSize = 13.sp)
                            } else {
                                audioGroups.forEachIndexed { gIdx, group ->
                                    for (i in 0 until group.length) {
                                        val fmt = group.getTrackFormat(i)
                                        val selected = group.isTrackSelected(i)
                                        val label = formatLanguageName(fmt.label ?: fmt.language ?: "Track ${gIdx + 1}.${i + 1}")
                                        TrackSelectionRow(
                                            label = label,
                                            selected = selected,
                                            onClick = {
                                                exoPlayer?.let { player ->
                                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                                                        .build()
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                PlayerSettingsTab.SUBTITLES -> {
                    PanelAccordionCard(
                        title = "CC & Custom File",
                        summary = if (!subtitleEnabled) "OFF" else (customSubLabel ?: "Enabled"),
                        isExpanded = sectionExpandedMap["vp_sub_cc"] ?: true,
                        onToggle = { onToggleSection("vp_sub_cc") },
                    ) {
                        Surface(
                            onClick = onPickSrtFile,
                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                            color = PlayerDesignTokens.AmberTint,
                            border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                            modifier = Modifier.fillMaxWidth().height(42.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Filled.UploadFile, null, tint = PlayerDesignTokens.Amber, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Load Custom .SRT / .VTT", color = PlayerDesignTokens.Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (!customSubLabel.isNullOrBlank()) {
                            Text(
                                text = "Active: $customSubLabel ($customCuesCount cues)",
                                color = PlayerDesignTokens.Blue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    PanelAccordionCard(
                        title = "Sync Delay & Size",
                        summary = "Size ${subtitleSize.uppercase(Locale.US)} • Offset ${subtitleOffsetSec}s",
                        isExpanded = sectionExpandedMap["vp_sub_style_sync"] ?: false,
                        onToggle = { onToggleSection("vp_sub_style_sync") },
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                onClick = { onChangeSubtitleOffset(subtitleOffsetSec - 0.5f) },
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                color = PlayerDesignTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("-0.5s", color = PlayerDesignTokens.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Surface(
                                onClick = { onChangeSubtitleOffset(0f) },
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                color = PlayerDesignTokens.AmberTint,
                                border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("${subtitleOffsetSec}s", color = PlayerDesignTokens.Amber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Surface(
                                onClick = { onChangeSubtitleOffset(subtitleOffsetSec + 0.5f) },
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                color = PlayerDesignTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("+0.5s", color = PlayerDesignTokens.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("small", "normal", "large", "xl").forEach { sz ->
                                val sel = subtitleSize == sz
                                Surface(
                                    onClick = { onChangeSubtitleSize(sz) },
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                    color = if (sel) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated,
                                    border = BorderStroke(1.dp, if (sel) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
                                    modifier = Modifier.weight(1f).height(36.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = sz.uppercase(Locale.US),
                                            color = if (sel) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    PanelAccordionCard(
                        title = "Subtitle Tracks",
                        summary = "${externalSubtitles.size} online tracks",
                        isExpanded = sectionExpandedMap["vp_sub_tracks"] ?: false,
                        onToggle = { onToggleSection("vp_sub_tracks") },
                    ) {
                        if (useLibVlc) {
                            val currentSpu = vlcPlayer?.spuTrack ?: -1
                            vlcPlayer?.spuTracks?.toList().orEmpty().forEach { t ->
                                val sel = subtitleEnabled && customCuesCount == 0 && t.id == currentSpu
                                val name = formatLanguageName(t.name).ifBlank { "Track ${t.id}" }
                                TrackSelectionRow(
                                    label = name,
                                    selected = sel,
                                    onClick = { onSelectEmbeddedVlcSub(t.id, name) },
                                )
                            }
                        } else {
                            exoPlayer?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }.orEmpty().forEach { grp ->
                                for (i in 0 until grp.length) {
                                    val fmt = grp.getTrackFormat(i)
                                    val sel = subtitleEnabled && customCuesCount == 0 && grp.isTrackSelected(i)
                                    val name = formatLanguageName(fmt.label ?: fmt.language)
                                    TrackSelectionRow(
                                        label = name,
                                        selected = sel,
                                        onClick = { onSelectEmbeddedExoSub(grp.mediaTrackGroup, i, name) },
                                    )
                                }
                            }
                        }

                        externalSubtitles.forEach { sub ->
                            val sel = selectedExternalSubUrl == sub.url && subtitleEnabled
                            TrackSelectionRow(
                                label = "${formatLanguageName(sub.name)} (${sub.lang.uppercase(Locale.US)})",
                                selected = sel,
                                onClick = { onSelectOnlineSub(sub) },
                            )
                        }
                    }
                }

                PlayerSettingsTab.EPISODES -> {
                    if (nextEpisode != null) {
                        Surface(
                            onClick = onNextEpisode,
                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                            color = PlayerDesignTokens.AmberTint,
                            border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SkipNext,
                                    contentDescription = "Up Next",
                                    tint = PlayerDesignTokens.Amber,
                                    modifier = Modifier.size(22.dp),
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "UP NEXT",
                                        color = PlayerDesignTokens.Amber,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                    )
                                    Text(
                                        text = "S${nextEpisode.seasonNumber}E${nextEpisode.episodeNumber} • ${nextEpisode.name.ifBlank { "Episode ${nextEpisode.episodeNumber}" }}",
                                        color = PlayerDesignTokens.TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "Play Next",
                                    tint = PlayerDesignTokens.Amber,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    val seasonNums = remember(seriesSeasons, selectedSeasonNumber) {
                        val list = seriesSeasons.map { it.seasonNumber }.filter { it > 0 }.distinct().sorted()
                        if (list.isNotEmpty()) list else listOf(selectedSeasonNumber.coerceAtLeast(1))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        seasonNums.forEach { sNum ->
                            PanelChoiceChip(
                                label = "S$sNum",
                                selected = selectedSeasonNumber == sNum,
                                onClick = { onSelectSeason(sNum) },
                            )
                        }
                    }

                    PanelAccordionCard(
                        title = "Season $selectedSeasonNumber Episodes (${seriesEpisodes.size})",
                        summary = currentEpisodeLabel ?: "Select episode",
                        isExpanded = sectionExpandedMap["vp_ep_list"] ?: true,
                        onToggle = { onToggleSection("vp_ep_list") },
                    ) {
                        if (isLoadingEpisodes) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    color = PlayerDesignTokens.Amber,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Loading Season $selectedSeasonNumber episodes...",
                                    color = PlayerDesignTokens.TextSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                        } else if (seriesEpisodes.isEmpty()) {
                            Text(
                                text = "No episodes listed for Season $selectedSeasonNumber yet.",
                                color = PlayerDesignTokens.TextSecondary,
                                fontSize = 12.sp,
                            )
                        } else {
                            seriesEpisodes.forEach { ep ->
                                val prefix = "S${ep.seasonNumber}E${ep.episodeNumber}"
                                val isCurrent = currentEpisodeLabel?.let { lbl ->
                                    lbl == prefix || lbl.startsWith("$prefix ") || lbl.startsWith("$prefix •")
                                } == true
                                Surface(
                                    onClick = { onSelectEpisode(ep) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                                    color = if (isCurrent) PlayerDesignTokens.AmberTint else PlayerDesignTokens.SurfaceElevated,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isCurrent) PlayerDesignTokens.Amber else PlayerDesignTokens.Border,
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "$prefix • ${ep.name.ifBlank { "Episode ${ep.episodeNumber}" }}",
                                                color = if (isCurrent) PlayerDesignTokens.Amber else PlayerDesignTokens.TextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (ep.overview.isNotBlank()) {
                                                Text(
                                                    text = ep.overview,
                                                    color = PlayerDesignTokens.TextSecondary,
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (isCurrent) {
                                            Text(
                                                text = "PLAYING",
                                                color = PlayerDesignTokens.Amber,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Black,
                                                modifier = Modifier.padding(start = 8.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                PlayerSettingsTab.SERVERS -> {
                    PanelAccordionCard(
                        title = "Resources & Servers (${streams.size})",
                        summary = if (streams.isEmpty()) "No sources" else streams.firstOrNull { it.playableUrl == activeStreamUrl }?.serverLabel ?: "Select server",
                        isExpanded = sectionExpandedMap["vp_server_list"] ?: true,
                        onToggle = { onToggleSection("vp_server_list") },
                    ) {
                        ResourceStreamsBox(
                            streams = streams,
                            selectedStreamUrl = activeStreamUrl.takeIf { it.isNotBlank() },
                            addonStatuses = addonStatuses,
                            isLoading = isScanningResources,
                            isExpanded = true,
                            onToggleExpand = {},
                            onSelectStream = onSelectStream,
                            onRetrySource = onRetrySource,
                            onRefreshAll = onRefreshAllSources,
                            title = "Sources",
                            maxListHeight = 250.dp,
                        )
                    }

                    PanelAccordionCard(
                        title = "Playback Engine",
                        summary = if (useLibVlc) "LibVLC HW" else "ExoPlayer",
                        isExpanded = sectionExpandedMap["vp_engine_switch"] ?: false,
                        onToggle = { onToggleSection("vp_engine_switch") },
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                onClick = { if (useLibVlc) onSwitchEngine(false) },
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                color = if (!useLibVlc) PlayerDesignTokens.AmberTint else PlayerDesignTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, if (!useLibVlc) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
                                modifier = Modifier.weight(1f).height(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "Use Exo",
                                        color = if (!useLibVlc) PlayerDesignTokens.Amber else PlayerDesignTokens.TextSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Surface(
                                onClick = { if (!useLibVlc) onSwitchEngine(true) },
                                shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                                color = if (useLibVlc) PlayerDesignTokens.AmberTint else PlayerDesignTokens.SurfaceElevated,
                                border = BorderStroke(1.dp, if (useLibVlc) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
                                modifier = Modifier.weight(1f).height(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "LibVLC HW",
                                        color = if (useLibVlc) PlayerDesignTokens.Amber else PlayerDesignTokens.TextSecondary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = onOpenExternalPlayer,
                            shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
                            color = PlayerDesignTokens.SurfaceElevated,
                            border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                            modifier = Modifier.fillMaxWidth().height(40.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(Icons.Filled.OpenInNew, null, tint = PlayerDesignTokens.Amber, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open External Player", color = PlayerDesignTokens.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // ─── Sticky Footer ───
        HorizontalDivider(color = PlayerDesignTokens.Border, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PlayerDesignTokens.Surface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (activeTab) {
                PlayerSettingsTab.VIDEO_EQ -> {
                    // Hold-to-Compare (while pressed applies neutral defaults, on release restores)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(PlayerDesignTokens.RadiusChip))
                            .background(if (isComparing) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated)
                            .border(
                                1.dp,
                                if (isComparing) PlayerDesignTokens.Amber else PlayerDesignTokens.Border,
                                RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                            )
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onPress = {
                                        onCompareHoldChange(true)
                                        try {
                                            awaitRelease()
                                        } finally {
                                            onCompareHoldChange(false)
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Visibility,
                                contentDescription = null,
                                tint = if (isComparing) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (isComparing) "Original" else "Compare (Hold)",
                                color = if (isComparing) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    Surface(
                        onClick = onResetEq,
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = PlayerDesignTokens.AmberTint,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Reset",
                                color = PlayerDesignTokens.Amber,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                PlayerSettingsTab.AUDIO -> {
                    Surface(
                        onClick = onToggleMute,
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = if (isMuted) PlayerDesignTokens.DangerTint else PlayerDesignTokens.SurfaceElevated,
                        border = BorderStroke(1.dp, if (isMuted) PlayerDesignTokens.Danger else PlayerDesignTokens.Border),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (isMuted) "Unmute Audio" else "Mute Audio",
                                color = if (isMuted) PlayerDesignTokens.Danger else PlayerDesignTokens.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Surface(
                        onClick = { onSwitchEngine(!useLibVlc) },
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = PlayerDesignTokens.AmberTint,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Filled.SwapHoriz, null, tint = PlayerDesignTokens.Amber, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (useLibVlc) "Use Exo" else "Use LibVLC",
                                color = PlayerDesignTokens.Amber,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                PlayerSettingsTab.SUBTITLES -> {
                    Surface(
                        onClick = onDisableSubtitles,
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = PlayerDesignTokens.DangerTint,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Danger.copy(alpha = 0.65f)),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Subtitles OFF", color = PlayerDesignTokens.Danger, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(
                        onClick = onPickSrtFile,
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = PlayerDesignTokens.AmberTint,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Amber),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Load .SRT/.VTT", color = PlayerDesignTokens.Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                PlayerSettingsTab.EPISODES -> {
                    Surface(
                        onClick = { onSelectTab(PlayerSettingsTab.SERVERS) },
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = PlayerDesignTokens.SurfaceElevated,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Servers (${streams.size})", color = PlayerDesignTokens.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = onNextEpisode,
                        enabled = nextEpisode != null,
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = if (nextEpisode != null) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SkipNext,
                                contentDescription = null,
                                tint = if (nextEpisode != null) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextDisabled,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Next Episode",
                                color = if (nextEpisode != null) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextDisabled,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                PlayerSettingsTab.SERVERS -> {
                    Surface(
                        onClick = onRefreshAllSources,
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = PlayerDesignTokens.SurfaceElevated,
                        border = BorderStroke(1.dp, PlayerDesignTokens.Border),
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Filled.Refresh, null, tint = PlayerDesignTokens.TextPrimary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Refresh", color = PlayerDesignTokens.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = { streams.firstOrNull()?.let(onSelectStream) },
                        enabled = streams.isNotEmpty(),
                        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
                        color = if (streams.isNotEmpty()) PlayerDesignTokens.Amber else PlayerDesignTokens.SurfaceElevated,
                        modifier = Modifier.weight(1f).height(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Auto-pick best",
                                color = if (streams.isNotEmpty()) PlayerDesignTokens.OnAmber else PlayerDesignTokens.TextDisabled,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelAccordionCard(
    title: String,
    summary: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
        color = PlayerDesignTokens.Surface,
        border = BorderStroke(
            1.dp,
            if (isExpanded) PlayerDesignTokens.Amber.copy(alpha = 0.45f) else PlayerDesignTokens.Border,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle() },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = PlayerDesignTokens.TextPrimary,
                        fontSize = PlayerDesignTokens.SectionFontSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!isExpanded && summary.isNotBlank()) {
                        Text(
                            text = summary,
                            color = PlayerDesignTokens.Amber,
                            fontSize = PlayerDesignTokens.SmallCaptionFontSize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    tint = PlayerDesignTokens.Amber,
                    modifier = Modifier.size(20.dp),
                )
            }
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            }
        }
    }
}

@Composable
private fun PanelChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusChip),
        color = if (selected) PlayerDesignTokens.AmberTint else PlayerDesignTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (selected) PlayerDesignTokens.Amber else PlayerDesignTokens.Border),
        modifier = Modifier.height(36.dp),
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (selected) PlayerDesignTokens.Amber else PlayerDesignTokens.TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun PanelSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = PlayerDesignTokens.TextSecondary,
                fontSize = PlayerDesignTokens.CaptionFontSize,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = valueText,
                color = PlayerDesignTokens.Amber,
                fontSize = PlayerDesignTokens.CaptionFontSize,
                fontWeight = FontWeight.Bold,
            )
        }
        PotAmberSlider(
            value = value,
            valueRange = range,
            onValueChange = onValueChange,
        )
    }
}

@Composable
private fun TrackSelectionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PlayerDesignTokens.RadiusCard),
        color = if (selected) PlayerDesignTokens.BlueTint else PlayerDesignTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (selected) PlayerDesignTokens.Blue else PlayerDesignTokens.Border),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = PlayerDesignTokens.TextPrimary,
                fontSize = PlayerDesignTokens.BodyFontSize,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (selected) {
                Icon(Icons.Filled.CheckCircle, null, tint = PlayerDesignTokens.Blue, modifier = Modifier.size(16.dp))
            }
        }
    }
}
