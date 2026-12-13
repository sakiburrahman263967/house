package com.sakib.mymoviehouse.ui.theme

import android.os.Build
import android.graphics.RenderEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect

/**
 * Cache of [RenderEffect] blur instances keyed by quantized radius.
 * Blur is expensive: creating a RenderEffect allocates an offscreen layer,
 * so we quantize radii and reuse cached effects instead of creating new ones
 * every frame. Only available on API 31+ (Android 12).
 */
object BlurEffectCache {

    private val cache = ConcurrentHashMap<Float, RenderEffect>()

    /**
     * Quantize the blur radius so similar radii share a cached RenderEffect.
     * - <= 16 dp: step 0.5
     * - <= 32 dp: step 1
     * - <= 64 dp: step 2
     * - else: step 4
     */
    private fun quantize(radiusDp: Float): Float {
        return when {
            radiusDp <= 16f -> (radiusDp * 2f).roundToInt() / 2f
            radiusDp <= 32f -> radiusDp.roundToInt().toFloat()
            radiusDp <= 64f -> (radiusDp / 2f).roundToInt() * 2f
            else -> (radiusDp / 4f).roundToInt() * 4f
        }.coerceAtLeast(0f)
    }

    /**
     * Returns a cached [RenderEffect] blur for the given radius in dp, or null if
     * blur is unavailable (API < 31) or the radius is too small to matter.
     * On API 31..34 the radius is clamped to 54 to avoid multi-pass GPU stalls.
     */
    fun get(radiusDp: Float): ComposeRenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        if (radiusDp <= 0.5f) return null

        var clamped = radiusDp
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 31..34: clamp to 54 to avoid multi-pass GPU stalls
            clamped = clamped.coerceAtMost(54f)
        }

        val key = quantize(clamped)
        return cache.getOrPut(key) {
            RenderEffect.createBlurEffect(key, key, android.graphics.Shader.TileMode.CLAMP)
        }.asComposeRenderEffect()
    }

    fun clear() {
        cache.clear()
    }
}

/**
 * Clears the blur cache when the app goes to the background, releasing
 * offscreen layer memory.
 */
@Composable
fun BlurEffectLifecycle() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cacheRef = rememberUpdatedState(BlurEffectCache)

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                cacheRef.value.clear()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
}
