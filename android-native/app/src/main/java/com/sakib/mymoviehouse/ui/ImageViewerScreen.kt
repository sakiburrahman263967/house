package com.sakib.mymoviehouse.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.MediaFileInspector
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.HeroOverlayColors
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val IMAGE_FORMAT_SET = setOf("JPG", "JPEG", "PNG", "WEBP", "GIF")
private val IMAGE_EXT_SET = setOf(".jpg", ".jpeg", ".png", ".webp", ".gif")

fun isImageDownloadItem(item: DownloadItemEntity): Boolean {
    val fmt = item.containerFormat.trim().uppercase(Locale.US)
    if (fmt in IMAGE_FORMAT_SET) return true
    val pathLower = (item.finalPath ?: item.targetFilePath).lowercase(Locale.US)
    if (IMAGE_EXT_SET.any { pathLower.endsWith(it) }) return true
    return item.sourceName.contains("image", ignoreCase = true) && fmt !in setOf("MP4", "MKV", "MOV", "WEBM", "TS", "AVI", "FLV")
}

private fun localImageModel(item: DownloadItemEntity): Any {
    val uriStr = item.finalUri?.takeIf { it.isNotBlank() }
    if (uriStr != null) return uriStr
    val path = item.finalPath?.takeIf { it.isNotBlank() } ?: item.targetFilePath
    return File(path)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewerScreen(
    startDownloadId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val completedDownloads by DownloadManager.observeCompletedDownloads(context).collectAsStateWithLifecycle(emptyList())
    val imageItems = remember(completedDownloads) {
        completedDownloads.filter { isImageDownloadItem(it) }
    }

    if (imageItems.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding(),
        ) {
            GlassPillButton(
                onClick = onBack,
                containerColor = HeroOverlayColors.PillContainer,
                borderColor = HeroOverlayColors.PillBorder,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp),
            ) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = HeroOverlayColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
            Text(
                text = "No downloaded images found.",
                color = HeroOverlayColors.TextSecondary,
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        return
    }

    val startIdx = remember(startDownloadId, imageItems.size) {
        imageItems.indexOfFirst { it.id == startDownloadId }.takeIf { it >= 0 } ?: 0
    }
    val pagerState = rememberPagerState(
        initialPage = startIdx.coerceIn(0, (imageItems.size - 1).coerceAtLeast(0)),
        pageCount = { imageItems.size },
    )
    val thumbListState = rememberLazyListState()
    var showChrome by remember { mutableStateOf(true) }
    // Chrome fade driven in the draw phase via graphicsLayer alpha (no
    // AnimatedVisibility / layout animation inside the pager).
    val chromeAlpha = remember { Animatable(1f) }
    LaunchedEffect(showChrome) {
        chromeAlpha.animateTo(
            targetValue = if (showChrome) 1f else 0f,
            animationSpec = tween(durationMillis = 180),
        )
    }
    val chromeVisible by remember(showChrome) { derivedStateOf { showChrome || chromeAlpha.value > 0.01f } }
    var currentPageZoom by remember { mutableFloatStateOf(1f) }
    var confirmDeleteItem by remember { mutableStateOf<DownloadItemEntity?>(null) }

    LaunchedEffect(pagerState.currentPage, imageItems.size) {
        currentPageZoom = 1f
        if (pagerState.currentPage in imageItems.indices) {
            runCatching { thumbListState.animateScrollToItem(pagerState.currentPage) }
        }
    }

    val currentItem = imageItems.getOrNull(pagerState.currentPage) ?: imageItems.first()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = currentPageZoom <= 1.05f,
            modifier = Modifier.fillMaxSize(),
            key = { page -> imageItems.getOrNull(page)?.id ?: page },
        ) { page ->
            val item = imageItems[page]
            ZoomableGalleryImage(
                item = item,
                isActivePage = page == pagerState.currentPage,
                onZoomChanged = { scale ->
                    if (page == pagerState.currentPage) {
                        currentPageZoom = scale
                    }
                },
                onSingleTap = { showChrome = !showChrome },
            )
        }

        // Top Overlay Bar (draw-phase fade via graphicsLayer alpha)
        if (chromeVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer { alpha = chromeAlpha.value },
            ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    GlassPillButton(
                        onClick = onBack,
                        containerColor = HeroOverlayColors.PillContainer,
                        borderColor = HeroOverlayColors.PillBorder,
                    ) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = HeroOverlayColors.TextPrimary, modifier = Modifier.size(18.dp))
                    }
                    Column {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${imageItems.size}",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = currentItem.title,
                            color = HeroOverlayColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassPillButton(
                        containerColor = HeroOverlayColors.PillContainer,
                        borderColor = HeroOverlayColors.PillBorder,
                        onClick = {
                            scope.launch {
                                val target = currentItem.finalUri?.takeIf { it.isNotBlank() }
                                    ?: currentItem.finalPath?.takeIf { it.isNotBlank() }
                                    ?: currentItem.targetFilePath
                                val sharePair = withContext(Dispatchers.IO) {
                                    MediaFileInspector.buildShareableContentUriAndMime(
                                        context = context,
                                        targetPathOrUri = target,
                                        containerFormatHint = currentItem.containerFormat,
                                    )
                                }
                                if (sharePair == null) {
                                    Toast.makeText(context, "Image file unavailable to share", Toast.LENGTH_SHORT).show()
                                    return@launch
                                }
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = sharePair.second
                                    putExtra(Intent.EXTRA_STREAM, sharePair.first)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(intent, "Share image"))
                                }.onFailure {
                                    Toast.makeText(context, "No app available to share image", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = "Share", tint = HeroOverlayColors.TextPrimary, modifier = Modifier.size(17.dp))
                    }

                    GlassPillButton(
                        onClick = { confirmDeleteItem = currentItem },
                        containerColor = HeroOverlayColors.PillContainer,
                        borderColor = HeroOverlayColors.PillBorder,
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = PlayerDesignTokens.Danger, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
        }

        // Bottom Thumbnail Strip (draw-phase fade via graphicsLayer alpha)
        if (chromeVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = chromeAlpha.value },
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f)),
                        )
                    )
                    .navigationBarsPadding()
                    .padding(top = 12.dp, bottom = 14.dp),
            ) {
                LazyRow(
                    state = thumbListState,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = imageItems,
                        key = { _, img -> img.id },
                        contentType = { _, _ -> "viewer_thumb" },
                    ) { idx, img ->
                        val selected = idx == pagerState.currentPage
                        val model = remember(img.id, img.finalUri, img.finalPath, img.targetFilePath) {
                            localImageModel(img)
                        }
                        val thumbReq = remember(context, model) {
                            ImageRequest.Builder(context)
                                .data(model)
                                .size(160, 220)
                                .precision(Precision.INEXACT)
                                .allowRgb565(true)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .crossfade(false)
                                .build()
                        }
                        Box(
                            modifier = Modifier
                                .size(width = 56.dp, height = 74.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) GlassColors.AccentCyan else GlassColors.GlassBorder,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable {
                                    scope.launch {
                                        pagerState.animateScrollToPage(idx)
                                    }
                                },
                        ) {
                            AsyncImage(
                                model = thumbReq,
                                contentDescription = img.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }

    // Delete Confirmation Dialog
    confirmDeleteItem?.let { target ->
        Dialog(onDismissRequest = { confirmDeleteItem = null }) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(18.dp),
                contentPadding = 16.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Delete image?",
                        color = GlassColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = "Remove \"${target.title}\" from device storage and Downloads?",
                        color = GlassColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassPillButton(
                            onClick = { confirmDeleteItem = null },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancel", color = GlassColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
                        }
                        AccentPillButton(
                            onClick = {
                                val remainingAfter = imageItems.size - 1
                                DownloadManager.deleteDownload(context, target.id, deleteFiles = true)
                                confirmDeleteItem = null
                                Toast.makeText(context, "Image deleted", Toast.LENGTH_SHORT).show()
                                if (remainingAfter <= 0) {
                                    onBack()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Delete", color = GlassColors.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 10.dp))
                        }
                    }
                }
            }
        }
    }
}
}

@Composable
private fun ZoomableGalleryImage(
    item: DownloadItemEntity,
    isActivePage: Boolean,
    onZoomChanged: (Float) -> Unit,
    onSingleTap: () -> Unit,
) {
    val context = LocalContext.current
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(isActivePage) {
        if (!isActivePage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    val model = remember(item.id, item.finalUri, item.finalPath, item.targetFilePath) {
        localImageModel(item)
    }

    fun clampOffset(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) {
            return Offset.Zero
        }
        val maxX = ((containerSize.width * targetScale) - containerSize.width) / 2f
        val maxY = ((containerSize.height * targetScale) - containerSize.height) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX.coerceAtLeast(0f), maxX.coerceAtLeast(0f)),
            y = candidate.y.coerceIn(-maxY.coerceAtLeast(0f), maxY.coerceAtLeast(0f)),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = {
                        val nextScale = if (scale > 1.3f) 1f else 2.5f
                        scale = nextScale
                        offset = if (nextScale <= 1f) Offset.Zero else clampOffset(offset, nextScale)
                        onZoomChanged(nextScale)
                    },
                )
            }
            .pointerInput(item.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        if (pressedCount >= 2 || scale > 1.05f) {
                            val nextScale = (scale * zoomChange).coerceIn(1f, 4f)
                            scale = nextScale
                            offset = if (nextScale <= 1.02f) {
                                Offset.Zero
                            } else {
                                clampOffset(offset + panChange, nextScale)
                            }
                            onZoomChanged(nextScale)
                            if (pressedCount >= 2 || scale > 1.05f) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val fullReq = remember(context, model) {
            ImageRequest.Builder(context)
                .data(model)
                .size(1280, 1280)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = fullReq,
            contentDescription = item.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}
