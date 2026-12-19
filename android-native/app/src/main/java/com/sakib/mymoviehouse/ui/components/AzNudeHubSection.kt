package com.sakib.mymoviehouse.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.sakib.mymoviehouse.data.model.AzNudeCelebRef
import com.sakib.mymoviehouse.data.model.AzNudeImageItem
import com.sakib.mymoviehouse.data.model.AzNudeMovieGroup
import com.sakib.mymoviehouse.data.model.AzNudePageDetail
import com.sakib.mymoviehouse.data.model.AzNudeVideoClip
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.remote.DirectSiteScrapers
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.HeroOverlayColors
import com.sakib.mymoviehouse.ui.theme.PillShape

enum class AzNudeHubTab {
    PRIMARY,    // On Celeb: Movie-Wise Categories | On Movie: Separated Videos + Images
    BY_GROUP,   // On Movie: Grouped By Actress | On Celeb: same as PRIMARY
    ALL_VIDEOS, // Grid rows of all videos
    ALL_IMAGES, // 3-column grid rows of all photos
}

private fun openAzNudeTarget(
    url: String,
    title: String,
    thumb: String?,
    isCeleb: Boolean,
    onNavigateMeta: (Meta) -> Unit,
) {
    val meta = Meta(
        id = DirectSiteScrapers.encodeAzNudeId(url),
        name = title,
        title = title,
        type = "movie",
        poster = thumb,
        background = thumb,
        character = if (isCeleb) "Actress • AZNude" else "Movie • AZNude",
        href = url,
        addonId = "cloudstream-AzNude",
        addonName = "AzNude",
        genres = listOf("Adult", "AzNude", if (isCeleb) "Actress" else "Movie"),
    )
    onNavigateMeta(meta)
}

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.azNudeHubItems(
    detail: AzNudePageDetail?,
    isLoading: Boolean,
    selectedTab: AzNudeHubTab,
    resolvingClipId: String?,
    azClipError: String?,
    onSelectTab: (AzNudeHubTab) -> Unit,
    onNavigateMeta: (Meta) -> Unit,
    onPlayClip: (AzNudeVideoClip) -> Unit,
    onDownloadClip: (AzNudeVideoClip) -> Unit,
    onDownloadAllVideos: (groupTitle: String, clips: List<AzNudeVideoClip>) -> Unit,
    onOpenLightbox: (List<AzNudeImageItem>, Int) -> Unit,
) {
    if (isLoading && detail == null) {
        item(key = "az_loading", contentType = "az_loading") {
            ServerWakeLoadingCard(
                title = "Loading AZNude Videos, Images & Movie Categories...",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            )
        }
        return
    }

    if (detail == null) return

    item(key = "az_header_summary", contentType = "az_header") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // AZNude Hub Summary Card
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                contentPadding = 14.dp,
                borderColor = GlassColors.Rose.copy(alpha = 0.40f),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(PillShape)
                                .background(GlassColors.Rose.copy(alpha = 0.25f))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = when (detail.kind) {
                                    "celeb" -> "ACTRESS FILMOGRAPHY"
                                    "movie" -> "AZNUDE MOVIE GALLERY"
                                    else -> "AZNUDE VIDEO CLIP"
                                },
                                color = GlassColors.Rose,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                        Text(
                            text = detail.subtitle.orEmpty(),
                            color = GlassColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Parent Movie jump link (when landing directly on a single clip)
                    if (!detail.parentMovieUrl.isNullOrBlank() && !detail.parentMovieTitle.isNullOrBlank()) {
                        GlassPillButton(
                            onClick = {
                                openAzNudeTarget(
                                    url = detail.parentMovieUrl,
                                    title = detail.parentMovieTitle,
                                    thumb = detail.posterUrl,
                                    isCeleb = false,
                                    onNavigateMeta = onNavigateMeta,
                                )
                            },
                            containerColor = GlassColors.Accent.copy(alpha = 0.22f),
                            borderColor = GlassColors.Accent.copy(alpha = 0.55f),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Filled.Movie, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(14.dp))
                                Text(
                                    text = "View All Videos & Images in ${detail.parentMovieTitle}",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Actresses in Movie / Clip (Clickable -> Opens Actress Movie-Wise Page!)
                    if (detail.actresses.isNotEmpty()) {
                        Text(
                            text = if (detail.kind == "movie") "Actresses Starring (Tap for Movie-Wise Gallery)" else "Featured Actress",
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(
                                items = detail.actresses,
                                key = { idx, c -> "az_celeb_${idx}_${c.url}" },
                                contentType = { _, _ -> "az_celeb_chip" },
                            ) { _, celeb ->
                                AzNudeActressPillCard(
                                    celeb = celeb,
                                    onClick = {
                                        openAzNudeTarget(
                                            url = celeb.url,
                                            title = celeb.name,
                                            thumb = celeb.photoUrl ?: detail.posterUrl,
                                            isCeleb = true,
                                            onNavigateMeta = onNavigateMeta,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (!azClipError.isNullOrBlank()) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = 10.dp,
                    borderColor = GlassColors.Rose.copy(alpha = 0.6f),
                ) {
                    Text(azClipError, color = GlassColors.Rose, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Tab Switcher
            val tabs = if (detail.kind == "celeb") {
                listOf(
                    AzNudeHubTab.PRIMARY to "By Movie (${detail.groups.size})",
                    AzNudeHubTab.ALL_VIDEOS to "All Videos (${detail.allVideos.size})",
                    AzNudeHubTab.ALL_IMAGES to "All Images (${detail.allImages.size})",
                )
            } else {
                buildList {
                    add(AzNudeHubTab.PRIMARY to "Videos & Images")
                    if (detail.groups.size > 1) {
                        add(AzNudeHubTab.BY_GROUP to "By Actress (${detail.groups.size})")
                    }
                    add(AzNudeHubTab.ALL_VIDEOS to "Videos (${detail.allVideos.size})")
                    add(AzNudeHubTab.ALL_IMAGES to "Images (${detail.allImages.size})")
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(
                    items = tabs,
                    key = { idx, pair -> "az_tab_${idx}_${pair.first.name}" },
                    contentType = { _, _ -> "az_tab_chip" },
                ) { _, (tab, label) ->
                    val isSelected = selectedTab == tab
                    if (isSelected) {
                        AccentPillButton(onClick = { onSelectTab(tab) }) {
                            Text(
                                text = label,
                                color = GlassColors.Black,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    } else {
                        GlassPillButton(onClick = { onSelectTab(tab) }) {
                            Text(
                                text = label,
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    when {
        // ─── Actress / Celeb Page: Movie-Wise Categories (Videos & Images separated per Movie) ───
        detail.kind == "celeb" && (selectedTab == AzNudeHubTab.PRIMARY || selectedTab == AzNudeHubTab.BY_GROUP) -> {
            if (detail.groups.isEmpty()) {
                item(key = "az_celeb_empty", contentType = "az_notice") {
                    EmptyAzNotice("No movies or scenes found on this actress page.")
                }
            } else {
                itemsIndexed(
                    items = detail.groups,
                    key = { gIdx, grp -> "az_celeb_mov_${gIdx}_${grp.title}" },
                    contentType = { _, _ -> "az_group_card" },
                ) { _, group ->
                    AzNudeMovieCategoryCard(
                        group = group,
                        isCelebPage = true,
                        resolvingClipId = resolvingClipId,
                        onOpenTarget = { url, title, thumb ->
                            openAzNudeTarget(
                                url = url,
                                title = title,
                                thumb = thumb,
                                isCeleb = false,
                                onNavigateMeta = onNavigateMeta,
                            )
                        },
                        onPlayClip = onPlayClip,
                        onDownloadClip = onDownloadClip,
                        onDownloadAllVideos = onDownloadAllVideos,
                        onOpenLightbox = onOpenLightbox,
                    )
                }
            }
        }

        // ─── Movie Page Default: Separated All Videos Section + All Images Gallery ───
        detail.kind != "celeb" && selectedTab == AzNudeHubTab.PRIMARY -> {
            item(key = "az_mov_videos_hdr", contentType = "az_section_hdr") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.VideoLibrary, null, tint = GlassColors.Rose, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Movie Videos (${detail.allVideos.size})",
                            color = GlassColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    if (detail.allVideos.isNotEmpty()) {
                        GlassPillButton(
                            onClick = {
                                onDownloadAllVideos(detail.title, detail.allVideos)
                            },
                            containerColor = GlassColors.Rose.copy(alpha = 0.2f),
                        ) {
                            Text("Download All Videos", color = GlassColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }
            if (detail.allVideos.isEmpty()) {
                item(key = "az_mov_videos_empty", contentType = "az_notice") {
                    EmptyAzNotice("No video clips available for this title.")
                }
            } else {
                val videoRows = detail.allVideos.chunked(2)
                itemsIndexed(
                    items = videoRows,
                    key = { rIdx, row -> "az_mv_vrow_${rIdx}_${row.firstOrNull()?.id.orEmpty()}" },
                    contentType = { _, _ -> "az_video_pair" },
                ) { _, row ->
                    AzNudeVideoPairRow(
                        clips = row,
                        resolvingClipId = resolvingClipId,
                        onPlayClip = onPlayClip,
                        onDownloadClip = onDownloadClip,
                    )
                }
            }

            item(key = "az_mov_images_hdr", contentType = "az_section_hdr") {
                val context = LocalContext.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Collections, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Movie Photos (${detail.allImages.size})",
                            color = GlassColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    if (detail.allImages.isNotEmpty()) {
                        GlassPillButton(
                            onClick = {
                                enqueueAzNudeImageDownloads(context, detail.allImages, detail.title)
                            },
                            containerColor = GlassColors.AccentCyan.copy(alpha = 0.2f),
                        ) {
                            Text(
                                text = "Download All Images",
                                color = GlassColors.TextPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            if (detail.allImages.isEmpty()) {
                item(key = "az_mov_images_empty", contentType = "az_notice") {
                    EmptyAzNotice("No photos available for this title.")
                }
            } else {
                val imageRows = detail.allImages.chunked(3)
                itemsIndexed(
                    items = imageRows,
                    key = { rIdx, row -> "az_mv_irow_${rIdx}_${row.firstOrNull()?.fullUrl.orEmpty()}" },
                    contentType = { _, _ -> "az_image_triple" },
                ) { rowIdx, row ->
                    AzNudeImageTripleRow(
                        rowImages = row,
                        allImages = detail.allImages,
                        baseIndex = rowIdx * 3,
                        onOpenLightbox = onOpenLightbox,
                    )
                }
            }
        }

        // ─── Movie Page: Grouped By Actress ───
        detail.kind != "celeb" && selectedTab == AzNudeHubTab.BY_GROUP -> {
            itemsIndexed(
                items = detail.groups,
                key = { gIdx, grp -> "az_mov_actress_${gIdx}_${grp.title}" },
                contentType = { _, _ -> "az_group_card" },
            ) { _, group ->
                AzNudeMovieCategoryCard(
                    group = group,
                    isCelebPage = false,
                    resolvingClipId = resolvingClipId,
                    onOpenTarget = { url, title, thumb ->
                        openAzNudeTarget(
                            url = url,
                            title = title,
                            thumb = thumb,
                            isCeleb = true,
                            onNavigateMeta = onNavigateMeta,
                        )
                    },
                    onPlayClip = onPlayClip,
                    onDownloadClip = onDownloadClip,
                    onDownloadAllVideos = onDownloadAllVideos,
                    onOpenLightbox = onOpenLightbox,
                )
            }
        }

        // ─── All Videos Grid Tab ───
        selectedTab == AzNudeHubTab.ALL_VIDEOS -> {
            if (detail.allVideos.isNotEmpty()) {
                item(key = "az_allv_download_hdr", contentType = "az_section_hdr") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.VideoLibrary, null, tint = GlassColors.Rose, modifier = Modifier.size(18.dp))
                            Text(
                                text = "All Videos (${detail.allVideos.size})",
                                color = GlassColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                        GlassPillButton(
                            onClick = {
                                onDownloadAllVideos(detail.title, detail.allVideos)
                            },
                            containerColor = GlassColors.Rose.copy(alpha = 0.2f),
                        ) {
                            Text("Download All Videos", color = GlassColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }
            if (detail.allVideos.isEmpty()) {
                item(key = "az_allv_empty", contentType = "az_notice") { EmptyAzNotice("No videos found.") }
            } else {
                val videoRows = detail.allVideos.chunked(2)
                itemsIndexed(
                    items = videoRows,
                    key = { rIdx, row -> "az_all_vrow_${rIdx}_${row.firstOrNull()?.id.orEmpty()}" },
                    contentType = { _, _ -> "az_video_pair" },
                ) { _, row ->
                    AzNudeVideoPairRow(
                        clips = row,
                        resolvingClipId = resolvingClipId,
                        onPlayClip = onPlayClip,
                        onDownloadClip = onDownloadClip,
                    )
                }
            }
        }

        // ─── All Images Grid Tab ───
        selectedTab == AzNudeHubTab.ALL_IMAGES -> {
            if (detail.allImages.isNotEmpty()) {
                item(key = "az_alli_download_hdr", contentType = "az_section_hdr") {
                    val context = LocalContext.current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Collections, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(18.dp))
                            Text(
                                text = "All Images (${detail.allImages.size})",
                                color = GlassColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                        GlassPillButton(
                            onClick = {
                                enqueueAzNudeImageDownloads(context, detail.allImages, detail.title)
                            },
                            containerColor = GlassColors.AccentCyan.copy(alpha = 0.2f),
                        ) {
                            Text(
                                text = "Download All Images",
                                color = GlassColors.TextPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            if (detail.allImages.isEmpty()) {
                item(key = "az_alli_empty", contentType = "az_notice") { EmptyAzNotice("No images found.") }
            } else {
                val imageRows = detail.allImages.chunked(3)
                itemsIndexed(
                    items = imageRows,
                    key = { rIdx, row -> "az_all_irow_${rIdx}_${row.firstOrNull()?.fullUrl.orEmpty()}" },
                    contentType = { _, _ -> "az_image_triple" },
                ) { rowIdx, row ->
                    AzNudeImageTripleRow(
                        rowImages = row,
                        allImages = detail.allImages,
                        baseIndex = rowIdx * 3,
                        onOpenLightbox = onOpenLightbox,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeadingRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    tint: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(title, color = GlassColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun EmptyAzNotice(message: String) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = 12.dp,
    ) {
        Text(message, color = GlassColors.TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun AzNudeActressPillCard(
    celeb: AzNudeCelebRef,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    GlassCard(
        modifier = Modifier.width(142.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = 10.dp,
        borderColor = GlassColors.Rose.copy(alpha = 0.38f),
        onClick = onClick,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(GlassColors.GlassFillStrong),
                contentAlignment = Alignment.Center,
            ) {
                val celebPhoto = celeb.photoUrl
                if (!celebPhoto.isNullOrBlank()) {
                    val celebReq = remember(context, celebPhoto) {
                        ImageRequest.Builder(context)
                            .data(celebPhoto)
                            .size(120, 120)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = celebReq,
                        contentDescription = celeb.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(Icons.Filled.Person, null, tint = GlassColors.TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = celeb.name,
                    color = GlassColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = celeb.role?.let { "as $it" } ?: "View Movies →",
                    color = GlassColors.AccentCyan,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AzNudeMovieCategoryCard(
    group: AzNudeMovieGroup,
    isCelebPage: Boolean,
    resolvingClipId: String?,
    onOpenTarget: (url: String, title: String, thumb: String?) -> Unit,
    onPlayClip: (AzNudeVideoClip) -> Unit,
    onDownloadClip: (AzNudeVideoClip) -> Unit,
    onDownloadAllVideos: (groupTitle: String, clips: List<AzNudeVideoClip>) -> Unit,
    onOpenLightbox: (List<AzNudeImageItem>, Int) -> Unit,
) {
    val context = LocalContext.current
    val fallbackThumb = group.images.firstOrNull()?.thumbUrl ?: group.videos.firstOrNull()?.thumbUrl
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(22.dp),
        contentPadding = 14.dp,
        borderColor = GlassColors.GlassBorderBright,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Movie Category (or Actress Category on Movie page) Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !group.targetUrl.isNullOrBlank()) {
                        group.targetUrl?.let { url ->
                            onOpenTarget(url, group.title, fallbackThumb)
                        }
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(18.dp)
                                .clip(PillShape)
                                .background(GlassColors.Rose)
                        )
                        Text(
                            text = group.title,
                            color = GlassColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = listOfNotNull(
                            group.subLabel,
                            "${group.videos.size} Videos",
                            "${group.images.size} Images",
                        ).joinToString(" • "),
                        color = GlassColors.TextTertiary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 9.dp, top = 2.dp),
                    )
                }

                if (!group.targetUrl.isNullOrBlank()) {
                    GlassPillButton(
                        onClick = { onOpenTarget(group.targetUrl, group.title, fallbackThumb) },
                        containerColor = GlassColors.Rose.copy(alpha = 0.20f),
                        borderColor = GlassColors.Rose.copy(alpha = 0.50f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = if (isCelebPage) "Open Movie" else "Actress Page",
                                color = GlassColors.TextPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = GlassColors.TextPrimary, modifier = Modifier.size(12.dp))
                        }
                    }
                }
            }

            // Separated Videos Row inside this Movie Category
            if (group.videos.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.VideoLibrary, null, tint = GlassColors.Rose, modifier = Modifier.size(14.dp))
                            Text(
                                text = "Videos (${group.videos.size})",
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        GlassPillButton(
                            onClick = {
                                onDownloadAllVideos(group.title, group.videos)
                            },
                            containerColor = GlassColors.Rose.copy(alpha = 0.2f),
                        ) {
                            Text("Download All Videos", color = GlassColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(
                            items = group.videos,
                            key = { idx, clip -> "az_grp_v_${idx}_${clip.id}" },
                            contentType = { _, _ -> "az_video_card" },
                        ) { _, clip ->
                            AzNudeVideoCard(
                                clip = clip,
                                isResolving = resolvingClipId == clip.id.ifBlank { clip.pageUrl },
                                onClick = { onPlayClip(clip) },
                                onDownloadClick = { onDownloadClip(clip) },
                                modifier = Modifier.width(184.dp),
                            )
                        }
                    }
                }
            }

            // Separated Images Row inside this Movie Category
            if (group.images.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.Collections, null, tint = GlassColors.AccentCyan, modifier = Modifier.size(14.dp))
                            Text(
                                text = "Images (${group.images.size})",
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        GlassPillButton(
                            onClick = {
                                enqueueAzNudeImageDownloads(context, group.images, group.title)
                            },
                            containerColor = GlassColors.AccentCyan.copy(alpha = 0.2f),
                        ) {
                            Text("Download All Images", color = GlassColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(
                            items = group.images,
                            key = { idx, img -> "az_grp_i_${idx}_${img.fullUrl}" },
                            contentType = { _, _ -> "az_photo_thumb" },
                        ) { idx, img ->
                            AzNudePhotoThumbCard(
                                image = img,
                                onClick = { onOpenLightbox(group.images, idx) },
                                modifier = Modifier.size(width = 104.dp, height = 124.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AzNudeVideoPairRow(
    clips: List<AzNudeVideoClip>,
    resolvingClipId: String?,
    onPlayClip: (AzNudeVideoClip) -> Unit,
    onDownloadClip: (AzNudeVideoClip) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        clips.forEach { clip ->
            AzNudeVideoCard(
                clip = clip,
                isResolving = resolvingClipId == clip.id.ifBlank { clip.pageUrl },
                onClick = { onPlayClip(clip) },
                onDownloadClick = { onDownloadClip(clip) },
                modifier = Modifier.weight(1f),
            )
        }
        if (clips.size == 1) {
            Box(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun AzNudeImageTripleRow(
    rowImages: List<AzNudeImageItem>,
    allImages: List<AzNudeImageItem>,
    baseIndex: Int,
    onOpenLightbox: (List<AzNudeImageItem>, Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rowImages.forEachIndexed { localIdx, img ->
            AzNudePhotoThumbCard(
                image = img,
                onClick = { onOpenLightbox(allImages, baseIndex + localIdx) },
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(0.82f),
            )
        }
        repeat((3 - rowImages.size).coerceAtLeast(0)) {
            Box(modifier = Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AzNudeVideoCard(
    clip: AzNudeVideoClip,
    isResolving: Boolean,
    onClick: () -> Unit,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showDownloadDialog by remember { mutableStateOf(false) }

    if (showDownloadDialog) {
        Dialog(onDismissRequest = { showDownloadDialog = false }) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = 16.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Download Options: ${clip.title}",
                        color = GlassColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    GlassPillButton(
                        onClick = {
                            showDownloadDialog = false
                            onDownloadClick()
                        },
                        containerColor = GlassColors.Rose.copy(alpha = 0.3f),
                    ) {
                        Text(
                            text = "Download Video Clip",
                            color = GlassColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    GlassPillButton(
                        onClick = {
                            showDownloadDialog = false
                            onClick()
                        },
                    ) {
                        Text(
                            text = "Play Clip Now",
                            color = GlassColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(GlassColors.SurfaceVariant)
            .combinedClickable(
                enabled = !isResolving,
                onClick = onClick,
                onLongClick = { showDownloadDialog = true },
            )
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (clip.thumbUrl.isNotBlank()) {
                val clipThumbReq = remember(context, clip.thumbUrl) {
                    ImageRequest.Builder(context)
                        .data(clip.thumbUrl)
                        .size(360, 202)
                        .precision(Precision.INEXACT)
                        .allowRgb565(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = clipThumbReq,
                    contentDescription = clip.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.68f)),
                contentAlignment = Alignment.Center,
            ) {
                if (isResolving) {
                    CircularProgressIndicator(
                        color = GlassColors.Rose,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Filled.PlayArrow, "Play Clip", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            if (clip.isNew) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(PillShape)
                        .background(GlassColors.Rose)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text("NEW", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Black)
                }
            }

            if (!clip.duration.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(clip.duration, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Text(
            text = clip.title,
            color = GlassColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = listOfNotNull(clip.celebName, clip.country).distinct().joinToString(" • ")
        if (sub.isNotBlank()) {
            Text(
                text = sub,
                color = GlassColors.TextTertiary,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AzNudePhotoThumbCard(
    image: AzNudeImageItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(GlassColors.SurfaceVariant)
            .clickable(onClick = onClick),
    ) {
        val thumbUrl = image.thumbUrl.ifBlank { image.fullUrl }
        val photoThumbReq = remember(context, thumbUrl) {
            ImageRequest.Builder(context)
                .data(thumbUrl)
                .size(280, 340)
                .precision(Precision.INEXACT)
                .allowRgb565(true)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = photoThumbReq,
            contentDescription = image.title,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp)
                .size(26.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable {
                    enqueueAzNudeSingleImageDownload(
                        context = context,
                        image = image,
                        fallbackTitle = image.movieTitle ?: image.celebName ?: "AzNude Photo",
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Download,
                contentDescription = "Download Photo",
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
fun AzNudePhotoLightboxDialog(
    images: List<AzNudeImageItem>,
    initialIndex: Int,
    onDismiss: () -> Unit,
) {
    if (images.isEmpty()) return
    val context = LocalContext.current
    val safeStart = initialIndex.coerceIn(0, images.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeStart, pageCount = { images.size })

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val img = images[page]
                val fullUrl = img.fullUrl.ifBlank { img.thumbUrl }
                val lightboxReq = remember(context, fullUrl) {
                    ImageRequest.Builder(context)
                        .data(fullUrl)
                        .size(1280, 1280)
                        .precision(Precision.INEXACT)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .crossfade(false)
                        .build()
                }
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = lightboxReq,
                        contentDescription = img.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }

            // Top Counter + Download + Close
            val currentImg = images.getOrNull(pagerState.currentPage)
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${images.size}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (currentImg != null) {
                        GlassPillButton(
                            onClick = {
                                enqueueAzNudeSingleImageDownload(
                                    context = context,
                                    image = currentImg,
                                    fallbackTitle = currentImg.movieTitle ?: currentImg.celebName ?: "AzNude Photo",
                                )
                            },
                            containerColor = HeroOverlayColors.PillContainer,
                            borderColor = HeroOverlayColors.PillBorder,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Filled.Download, "Download Image", tint = HeroOverlayColors.TextPrimary, modifier = Modifier.size(15.dp))
                                Text("Download", color = HeroOverlayColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    GlassPillButton(
                        onClick = onDismiss,
                        containerColor = HeroOverlayColors.PillContainer,
                        borderColor = HeroOverlayColors.PillBorder,
                    ) {
                        Icon(Icons.Filled.Close, "Close Gallery", tint = HeroOverlayColors.TextPrimary, modifier = Modifier.padding(8.dp).size(18.dp))
                    }
                }
            }

            // Bottom Caption + Download All
            if (currentImg != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = currentImg.title,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val metaText = listOfNotNull(currentImg.celebName, currentImg.movieTitle).distinct().joinToString(" • ")
                        if (metaText.isNotBlank()) {
                            Text(metaText, color = HeroOverlayColors.TextSecondary, fontSize = 11.sp)
                        }
                    }
                    if (images.size > 1) {
                        GlassPillButton(
                            onClick = {
                                enqueueAzNudeImageDownloads(
                                    context = context,
                                    images = images,
                                    fallbackTitle = currentImg.movieTitle ?: currentImg.celebName ?: "AzNude Gallery",
                                )
                            },
                            containerColor = HeroOverlayColors.PillContainer,
                            borderColor = HeroOverlayColors.PillBorder,
                        ) {
                            Text(
                                text = "Download All (${images.size})",
                                color = HeroOverlayColors.TextPrimary,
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

private fun enqueueAzNudeSingleImageDownload(
    context: android.content.Context,
    image: AzNudeImageItem,
    fallbackTitle: String,
) {
    val targetUrl = image.fullUrl.ifBlank { image.thumbUrl }
    if (targetUrl.isBlank()) return
    val stream = ResolvedStream(
        playableUrl = targetUrl,
        rawUrl = targetUrl,
        serverLabel = "AzNude Image",
        qualityBadge = "HD",
        languageLabel = "English",
        addonId = "aznude",
        addonLabel = "AzNude Image",
    )
    val dlItem = DownloadManager.buildDownloadItem(
        context = context,
        stream = stream,
        title = image.title.ifBlank { fallbackTitle },
        type = "movie",
        posterUrl = image.thumbUrl.ifBlank { targetUrl },
        forceUniqueFilename = true,
        originalPageUrl = targetUrl,
    )
    DownloadManager.enqueueDownload(context, dlItem)
    android.widget.Toast.makeText(context, "Image queued for download", android.widget.Toast.LENGTH_SHORT).show()
}

private fun enqueueAzNudeImageDownloads(
    context: android.content.Context,
    images: List<AzNudeImageItem>,
    fallbackTitle: String,
) {
    val uniqueImages = images.filter { it.fullUrl.isNotBlank() || it.thumbUrl.isNotBlank() }
        .distinctBy { it.fullUrl.ifBlank { it.thumbUrl } }
    uniqueImages.forEach { img ->
        val targetUrl = img.fullUrl.ifBlank { img.thumbUrl }
        val stream = ResolvedStream(
            playableUrl = targetUrl,
            rawUrl = targetUrl,
            serverLabel = "AzNude Image",
            qualityBadge = "HD",
            languageLabel = "English",
            addonId = "aznude",
            addonLabel = "AzNude Image",
        )
        val dlItem = DownloadManager.buildDownloadItem(
            context = context,
            stream = stream,
            title = img.title.ifBlank { fallbackTitle },
            type = "movie",
            posterUrl = img.thumbUrl.ifBlank { targetUrl },
            forceUniqueFilename = true,
            originalPageUrl = targetUrl,
        )
        DownloadManager.enqueueDownload(context, dlItem)
    }
    android.widget.Toast.makeText(
        context,
        if (uniqueImages.isNotEmpty()) "Queued ${uniqueImages.size} images for download" else "No images to download",
        android.widget.Toast.LENGTH_SHORT,
    ).show()
}
