package com.sakib.mymoviehouse.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.ui.theme.BlurEffectCache
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.PillShape
import com.sakib.mymoviehouse.ui.theme.ThemeStore

enum class AppNavTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    HOME("home", "Home", Icons.Filled.Home),
    SEARCH("search", "Search", Icons.Filled.Search),
    LIVE_TV("livetv", "Live TV", Icons.Filled.LiveTv),
    ADDONS("addons", "Addons", Icons.Filled.Extension),
    DOWNLOADS("downloads", "Downloads", Icons.Filled.Download),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}

/**
 * Floating bottom navigation bar — the only blurred element in the app.
 *
 * - Floating pill, 30dp corner radius, 14dp horizontal margin, above nav bar inset.
 * - Fill: #131313 at 78% alpha over a blurred backdrop layer (solid #131313 at
 *   ~95% alpha when blur is disabled or on API < 31).
 * - Blur radius ~48 via a cached [android.graphics.RenderEffect] (see
 *   [BlurEffectCache]); the effect is applied once to the bar's backdrop layer,
 *   never per item and never to the bar's own icons/text.
 * - Hairline: 2 real pixels white at 5% alpha, drawn just inside the bar edge.
 * - Tiny shadow under the bar: radius ~6dp, black 12%.
 * - Selected tab: pill highlight white at 10%, icon and label white.
 * - Unselected: white 60%.
 * - Optional grain: 64x64 random B/W tile at ~3.5% alpha (High blur quality only).
 *
 * Blur radius, size and alpha are read in the DRAW phase (lambda-based params) so
 * changing page repaints but never recomposes the bar.
 */
@Composable
fun LiquidGlassBottomBar(
    currentRoute: String?,
    onSelectTab: (AppNavTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Settings (read once; values accessed in draw phase below)
    val blurEnabled = remember { PrefsStore.isBlurEnabled() }
    val blurQuality by PrefsStore.blurQuality.collectAsState()

    // Draw-phase params: changing these repaints but does NOT recompose the bar.
    val radiusDp = remember(blurQuality) {
        if (blurQuality == "High") 48f else 24f
    }
    val isLight = ThemeStore.isLightCompose
    val colors = MaterialTheme.colorScheme
    val barShape = RoundedCornerShape(30.dp)
    val useBlur = blurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !isLight
    val barFillColor = if (isLight) colors.surface.copy(alpha = 0.97f) else GlassColors.FloatingBar.copy(alpha = 0.92f)
    val borderColor = if (isLight) colors.outline else colors.outline.copy(alpha = 0.85f)

    // Grain bitmap: 64x64 random black/white pixels, built once (dark mode only).
    val grain: ImageBitmap = remember {
        makeGrainBitmap()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        // ── Blurred backdrop + bar fill layer ──
        Box(
            modifier = Modifier
                .matchParentSize()
                .shadow(
                    elevation = if (isLight) 12.dp else 6.dp,
                    shape = barShape,
                    ambientColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.24f),
                    spotColor = if (isLight) Color(0xFF0F172A).copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.24f),
                )
                .clip(barShape)
                .graphicsLayer {
                    if (useBlur && radiusDp > 0.5f) {
                        renderEffect = BlurEffectCache.get(radiusDp)
                    }
                }
                .drawWithContent {
                    drawContent()

                    drawRect(
                        color = barFillColor,
                        style = Fill,
                    )

                    // Optional grain: dark glass only (avoids muddying white bar in light mode)
                    if (!isLight && useBlur && blurQuality == "High") {
                        drawGrain(grain, grainAlpha = 0.035f)
                    }
                }
        )

        // ── Sharp rounded border layer (never blurred) ──
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(barShape)
                .border(1.dp, borderColor, barShape)
        )

        // ── Tabs ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppNavTab.entries.filter { it != AppNavTab.ADDONS }.forEach { tab ->
                val selected = currentRoute == tab.route
                val itemTint = if (selected) colors.onPrimary else colors.onSurfaceVariant
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(PillShape)
                        .background(if (selected) colors.primary else Color.Transparent)
                        .clickable { onSelectTab(tab) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = itemTint,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = tab.label,
                        color = itemTint,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Creates a 64x64 random black/white pixel bitmap once, lazily. */
private fun makeGrainBitmap(): ImageBitmap {
    val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint()
    val random = java.util.Random(42)
    for (y in 0 until 64) {
        for (x in 0 until 64) {
            val v = if (random.nextBoolean()) 255 else 0
            paint.setColor(android.graphics.Color.argb(255, v, v, v))
            canvas.drawPoint(x.toFloat(), y.toFloat(), paint)
        }
    }
    return bitmap.asImageBitmap()
}

/** Draws the grain tile across the current draw scope at the specified alpha. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGrain(
    grain: ImageBitmap,
    grainAlpha: Float,
) {
    val tileW = grain.width.toFloat()
    val tileH = grain.height.toFloat()
    val cols = (size.width / tileW).toInt() + 1
    val rows = (size.height / tileH).toInt() + 1
    for (r in 0 until rows) {
        for (c in 0 until cols) {
            drawImage(
                image = grain,
                dstOffset = androidx.compose.ui.unit.IntOffset((c * tileW).toInt(), (r * tileH).toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(tileW.toInt(), tileH.toInt()),
                alpha = grainAlpha,
            )
        }
    }
}
