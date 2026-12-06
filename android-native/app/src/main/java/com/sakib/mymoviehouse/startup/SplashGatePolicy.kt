package com.sakib.mymoviehouse.startup

/**
 * Pure Kotlin decision policy for both the system splash keep-on-screen condition
 * and the cold-start branded Compose intro overlay. Zero Android framework dependencies.
 */
object SplashGatePolicy {

    const val SOFT_WAIT_FOR_CACHE_MS = 1200L
    const val HARD_MAX_SYSTEM_SPLASH_MS = 2500L
    const val SYSTEM_SPLASH_EXIT_ANIM_MS = 250L

    const val INTRO_MIN_VISIBLE_MS = 500L
    const val INTRO_ANIM_DURATION_MS = 800L
    const val INTRO_MAX_VISIBLE_MS = 2000L
    const val INTRO_CROSSFADE_MS = 300

    data class GateInput(
        val dbReady: Boolean,
        val cachedHomeReady: Boolean,
        val elapsedMs: Long,
        val introElapsedMs: Long = 0L,
        val reducedMotion: Boolean = false,
        val coldStart: Boolean = true,
    )

    data class GateDecision(
        val keepOnScreen: Boolean,
        val showIntro: Boolean,
        val skipIntro: Boolean,
        val keepIntroVisible: Boolean,
        val animateIntro: Boolean,
        val introTargetDurationMs: Long,
        val crossFadeDurationMs: Int,
        val readinessReason: String,
    )

    fun evaluate(input: GateInput): GateDecision {
        val elapsed = input.elapsedMs.coerceAtLeast(0L)
        val introElapsed = input.introElapsedMs.coerceAtLeast(0L)

        val readinessReason = when {
            input.dbReady && input.cachedHomeReady -> "db_and_cached_home_ready"
            input.dbReady && elapsed >= SOFT_WAIT_FOR_CACHE_MS -> "db_ready_soft_timeout_1200ms"
            elapsed >= HARD_MAX_SYSTEM_SPLASH_MS -> "hard_timeout_2500ms"
            else -> "waiting_storage_or_cache"
        }
        val keepOnScreen = readinessReason == "waiting_storage_or_cache"

        if (!input.coldStart) {
            return GateDecision(
                keepOnScreen = keepOnScreen,
                showIntro = false,
                skipIntro = true,
                keepIntroVisible = false,
                animateIntro = false,
                introTargetDurationMs = 0L,
                crossFadeDurationMs = 0,
                readinessReason = readinessReason,
            )
        }

        val animateIntro = !input.reducedMotion
        val earlyReady = input.dbReady && input.cachedHomeReady
        val targetDurationMs = if (earlyReady) INTRO_MIN_VISIBLE_MS else INTRO_MAX_VISIBLE_MS
        val keepIntroVisible = introElapsed < targetDurationMs

        return GateDecision(
            keepOnScreen = keepOnScreen,
            showIntro = true,
            skipIntro = false,
            keepIntroVisible = keepIntroVisible,
            animateIntro = animateIntro,
            introTargetDurationMs = targetDurationMs,
            crossFadeDurationMs = INTRO_CROSSFADE_MS,
            readinessReason = readinessReason,
        )
    }
}
