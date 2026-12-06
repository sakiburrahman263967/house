package com.sakib.mymoviehouse.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashGatePolicyTest {

    @Test
    fun `ready early releases system splash immediately and uses minimum intro visible time`() {
        val initial = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = true,
                cachedHomeReady = true,
                elapsedMs = 45L,
                introElapsedMs = 0L,
                reducedMotion = false,
                coldStart = true,
            )
        )
        assertFalse(initial.keepOnScreen)
        assertTrue(initial.showIntro)
        assertFalse(initial.skipIntro)
        assertTrue(initial.keepIntroVisible)
        assertEquals(SplashGatePolicy.INTRO_MIN_VISIBLE_MS, initial.introTargetDurationMs)

        val atMinVisible = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = true,
                cachedHomeReady = true,
                elapsedMs = 545L,
                introElapsedMs = SplashGatePolicy.INTRO_MIN_VISIBLE_MS,
                reducedMotion = false,
                coldStart = true,
            )
        )
        assertFalse(atMinVisible.keepIntroVisible)
    }

    @Test
    fun `never ready hits hard stop at 2500ms for system splash and 2000ms for intro`() {
        val beforeHardStop = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = false,
                cachedHomeReady = false,
                elapsedMs = 2400L,
                introElapsedMs = 1900L,
                reducedMotion = false,
                coldStart = true,
            )
        )
        assertTrue(beforeHardStop.keepOnScreen)
        assertTrue(beforeHardStop.keepIntroVisible)

        val atHardStop = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = false,
                cachedHomeReady = false,
                elapsedMs = SplashGatePolicy.HARD_MAX_SYSTEM_SPLASH_MS,
                introElapsedMs = SplashGatePolicy.INTRO_MAX_VISIBLE_MS,
                reducedMotion = false,
                coldStart = true,
            )
        )
        assertFalse(atHardStop.keepOnScreen)
        assertEquals("hard_timeout_2500ms", atHardStop.readinessReason)
        assertFalse(atHardStop.keepIntroVisible)
    }

    @Test
    fun `db ready without cached home waits up to 1200ms soft cap before releasing system splash`() {
        val at800 = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = true,
                cachedHomeReady = false,
                elapsedMs = 800L,
                coldStart = true,
            )
        )
        assertTrue(at800.keepOnScreen)

        val at1200 = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = true,
                cachedHomeReady = false,
                elapsedMs = 1200L,
                coldStart = true,
            )
        )
        assertFalse(at1200.keepOnScreen)
        assertEquals("db_ready_soft_timeout_1200ms", at1200.readinessReason)
    }

    @Test
    fun `warm start skips intro completely with zero animation durations`() {
        val warm = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = true,
                cachedHomeReady = true,
                elapsedMs = 20L,
                introElapsedMs = 0L,
                reducedMotion = false,
                coldStart = false,
            )
        )
        assertTrue(warm.skipIntro)
        assertFalse(warm.showIntro)
        assertFalse(warm.keepIntroVisible)
        assertFalse(warm.animateIntro)
        assertEquals(0L, warm.introTargetDurationMs)
        assertEquals(0, warm.crossFadeDurationMs)
    }

    @Test
    fun `reduced motion disables intro logo animation while preserving static fade`() {
        val reduced = SplashGatePolicy.evaluate(
            SplashGatePolicy.GateInput(
                dbReady = true,
                cachedHomeReady = false,
                elapsedMs = 1200L,
                introElapsedMs = 100L,
                reducedMotion = true,
                coldStart = true,
            )
        )
        assertTrue(reduced.showIntro)
        assertFalse(reduced.skipIntro)
        assertFalse(reduced.animateIntro)
        assertEquals(SplashGatePolicy.INTRO_CROSSFADE_MS, reduced.crossFadeDurationMs)
    }
}
