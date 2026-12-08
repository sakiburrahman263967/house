package com.sakib.mymoviehouse.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.ui.theme.PlayerDesignTokens
import com.sakib.mymoviehouse.ui.theme.PillShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewerScreen(
    items: List<DownloadItemEntity>,
    initialIndex: Int,
    onBack: () -> Unit,
    onDelete: (DownloadItemEntity) -> Unit,
) {
    val context = LocalContext.current
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val safeIndex = initialIndex.coerceIn(0, items.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeIndex, pageCount = { items.size })
    val scope = rememberCoroutineScope()

    var showUiOverlay by remember { mutableStateOf(true) }
    var showInfoDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var isSlideshowActive by remember { mutableStateOf(false) }

    // Keep screen on while viewing images
    DisposableEffect(Unit) {
        val window = (context as? android.app.Activity)?.window
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Slideshow ticker (3s per image, stops on touch)
    LaunchedEffect(isSlideshowActive, pagerState.currentPage) {
        if (isSlideshowActive) {
            delay(3000L)
            if (isSlideshowActive) {
                val next = (pagerState.currentPage + 1) % items.size
                scope.launch {
                    pagerState.animateScrollToPage(next)
                }
            }
        }
    }

    val currentItem = items.getOrNull(pagerState.currentPage) ?: items.first()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTransformGestures { _, _, _, _ ->
                    isSlideshowActive = false // touch stops slideshow
                }
            }
            .clickable(
                indication = null,
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            ) {
                showUiOverlay = !showUiOverlay
                isSlideshowActive = false
            },
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            val uriOrPath = item.finalPath?.takeIf { it.isNotBlank() } ?: item.targetFilePath
            ZoomableImageView(uriOrPath = uriOrPath, title = item.title)
        }

        // Top & Bottom Overlay
        if (showUiOverlay) {
            // Top Bar
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassPillButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "${pagerState.currentPage + 1} / ${items.size}",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Slideshow Toggle
                    GlassPillButton(onClick = { isSlideshowActive = !isSlideshowActive }) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (isSlideshowActive) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = if (isSlideshowActive) GlassColors.AccentCyan else Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (isSlideshowActive) "Stop" else "Slideshow",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    // Share
                    GlassPillButton(onClick = { shareImageFile(context, currentItem) }) {
                        Icon(Icons.Filled.Share, "Share", tint = Color.White, modifier = Modifier.size(16.dp))
                    }

                    // Info
                    GlassPillButton(onClick = { showInfoDialog = true }) {
                        Icon(Icons.Filled.Info, "Info", tint = GlassColors.AccentCyan, modifier = Modifier.size(16.dp))
                    }

                    // Delete
                    GlassPillButton(onClick = { showDeleteConfirm = true }) {
                        Icon(Icons.Filled.Delete, "Delete", tint = PlayerDesignTokens.Danger, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Bottom Thumbnail Strip & Title
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = currentItem.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                // Thumbnail strip
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                ) {
                    itemsIndexed(items) { idx, thumbItem ->
                        val isSelected = idx == pagerState.currentPage
                        val thumbPath = thumbItem.finalPath?.takeIf { it.isNotBlank() } ?: thumbItem.targetFilePath
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) GlassColors.AccentCyan else Color.White.copy(alpha = 0.2f),
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable {
                                    isSlideshowActive = false
                                    scope.launch { pagerState.scrollToPage(idx) }
                                },
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(if (thumbPath.startsWith("/")) File(thumbPath) else thumbPath)
                                    .size(120, 120)
                                    .allowRgb565(true)
                                    .memoryCachePolicy(CachePolicy.ENABLED)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .crossfade(false)
                                    .build(),
                                contentDescription = thumbItem.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }
            }
        }
    }

    // Info Dialog
    if (showInfoDialog) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showInfoDialog = false }) {
            GlassCard(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(18.dp),
                contentPadding = 16.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Image Details", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                    Text(currentItem.title, color = GlassColors.AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("Format: ${currentItem.containerFormat.ifBlank { "JPG/PNG" }}", color = GlassColors.TextSecondary, fontSize = 11.sp)
                    Text("Source: ${currentItem.sourceName}", color = GlassColors.TextSecondary, fontSize = 11.sp)
                    Text("Path: ${currentItem.finalPath ?: currentItem.targetFilePath}", color = GlassColors.TextSecondary, fontSize = 11.sp)
                    Spacer(modifier = Modifier.size(4.dp))
                    GlassPillButton(onClick = { showInfoDialog = false }, modifier = Modifier.fillMaxWidth()) {
                        Text("Close", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        }
    }

    // Delete Confirmation Dialog
    if (showDeleteConfirm) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showDeleteConfirm = false }) {
            GlassCard(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(18.dp),
                contentPadding = 16.dp,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Delete Image", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Are you sure you want to delete this downloaded image?", color = GlassColors.TextSecondary, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassPillButton(
                            onClick = { showDeleteConfirm = false },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancel", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        GlassPillButton(
                            onClick = {
                                showDeleteConfirm = false
                                onDelete(currentItem)
                                if (items.size <= 1) {
                                    onBack()
                                }
                            },
                            containerColor = PlayerDesignTokens.Danger.copy(alpha = 0.3f),
                            borderColor = PlayerDesignTokens.Danger,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Delete", color = PlayerDesignTokens.Danger, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableImageView(uriOrPath: String, title: String) {
    val context = LocalContext.current
    var scale by remember(uriOrPath) { mutableFloatStateOf(1f) }
    var offsetX by remember(uriOrPath) { mutableFloatStateOf(0f) }
    var offsetY by remember(uriOrPath) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(uriOrPath) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    if (scale <= 1f) {
                        offsetX = 0f
                        offsetY = 0f
                    } else {
                        offsetX += pan.x
                        offsetY += pan.y
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val model = if (uriOrPath.startsWith("/")) File(uriOrPath) else uriOrPath
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(model)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .build(),
            contentDescription = title,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY,
                ),
            contentScale = ContentScale.Fit,
        )
    }
}

private fun shareImageFile(context: Context, item: DownloadItemEntity) {
    runCatching {
        val path = item.finalPath?.takeIf { it.isNotBlank() } ?: item.targetFilePath
        val file = File(path)
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share Image").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }
}
