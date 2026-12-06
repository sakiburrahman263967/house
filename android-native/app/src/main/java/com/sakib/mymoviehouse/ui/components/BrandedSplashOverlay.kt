package com.sakib.mymoviehouse.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sakib.mymoviehouse.R
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.startup.SplashGatePolicy
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val IntroBackdropBrush = Brush.verticalGradient(
    colors = listOf(
        Color(0xFF070D1F),
        Color(0xFF0A1B33),
        Color(0xFF070D1F),
    )
)

/**
 * Cold-start branded intro overlay shown directly on top of the already-composed Home screen.
 * Scales in the vector logo mark with a single droplet ripple ring and fades in the real-font
 * wordmark "MyMovieHouse", then cross-fades cleanly once Home data is ready (min 500ms, max 2000ms).
 * Respects reduced motion by keeping the logo static and fading only.
 */
@Composable
fun BrandedSplashOverlay(
    reducedMotion: Boolean,
    onIntroFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dbReady by AppStartupCoordinator.dbReady.collectAsStateWithLifecycle()
    val cachedHomeReady by AppStartupCoordinator.cachedHomeReady.collectAsStateWithLifecycle()

    var visible by remember { mutableStateOf(true) }
    var exitRequested by remember { mutableStateOf(false) }
    val introStartMs = remember { SystemClock.elapsedRealtime() }

    val logoScale = remember { Animatable(if (reducedMotion) 1f else 0.76f) }
    val logoAlpha = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val rippleProgress = remember { Animatable(0f) }
    val wordAlpha = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val wordOffsetY = remember { Animatable(if (reducedMotion) 0f else 18f) }

    LaunchedEffect(reducedMotion) {
        if (!reducedMotion) {
            launch {
                logoAlpha.animateTo(1f, animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
            }
            launch {
                logoScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow,
                    ),
                )
            }
            launch {
                rippleProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing),
                )
            }
            delay(240L)
            launch {
                wordAlpha.animateTo(1f, animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing))
            }
            launch {
                wordOffsetY.animateTo(0f, animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing))
            }
        }
    }

    LaunchedEffect(dbReady, cachedHomeReady, exitRequested) {
        if (exitRequested) return@LaunchedEffect
        while (!exitRequested) {
            val introElapsed = (SystemClock.elapsedRealtime() - introStartMs).coerceAtLeast(0L)
            val decision = SplashGatePolicy.evaluate(
                SplashGatePolicy.GateInput(
                    dbReady = dbReady,
                    cachedHomeReady = cachedHomeReady,
                    elapsedMs = AppStartupCoordinator.elapsedMs(),
                    introElapsedMs = introElapsed,
                    reducedMotion = reducedMotion,
                    coldStart = true,
                )
            )
            if (!decision.keepIntroVisible) {
                exitRequested = true
                visible = false
                AppLogger.start(
                    "intro_crossfade introMs=${introElapsed}ms totalMs=${AppStartupCoordinator.elapsedMs()}ms reducedMotion=$reducedMotion",
                )
                delay(decision.crossFadeDurationMs.toLong())
                onIntroFinished()
                break
            }
            delay(40L)
        }
    }

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(
            animationSpec = tween(
                durationMillis = SplashGatePolicy.INTRO_CROSSFADE_MS,
                easing = FastOutSlowInEasing,
            )
        ),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(IntroBackdropBrush),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier.size(164.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!reducedMotion && rippleProgress.value in 0.01f..0.99f) {
                        val p = rippleProgress.value
                        val ringAlpha = (1f - p) * 0.55f
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val radius = (size.minDimension * 0.28f) + (size.minDimension * 0.34f * p)
                            drawCircle(
                                color = Color(0xFF22D3EE).copy(alpha = ringAlpha),
                                radius = radius,
                                style = Stroke(width = 3.dp.toPx() * (1f - p * 0.6f)),
                            )
                        }
                    }

                    Image(
                        painter = painterResource(id = R.drawable.ic_logo_mark),
                        contentDescription = "MyMovieHouse",
                        modifier = Modifier
                            .size(136.dp)
                            .graphicsLayer {
                                scaleX = logoScale.value
                                scaleY = logoScale.value
                                alpha = logoAlpha.value
                            },
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "MyMovieHouse",
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.SansSerif,
                    letterSpacing = (-0.5).sp,
                    modifier = Modifier.graphicsLayer {
                        alpha = wordAlpha.value
                        translationY = wordOffsetY.value
                    },
                )
            }
        }
    }
}
