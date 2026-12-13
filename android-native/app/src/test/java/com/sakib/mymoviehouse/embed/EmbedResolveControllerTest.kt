package com.sakib.mymoviehouse.embed

import com.sakib.mymoviehouse.data.remote.ResolvedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for the Stage 15 Part 2 controller decisions:
 * hide-rule (2 failures; Timeout/Captcha never hidden), manual-play routing,
 * failure messages, and the batch foreground gate.
 */
class EmbedResolveControllerTest {

    private fun embedStream(url: String = "https://site.test/watch?id=1") = ResolvedStream(
        playableUrl = url,
        rawUrl = url,
        isEmbed = true,
        serverLabel = "TestServer",
    )

    // ── Hide rule ──

    @Test
    fun onlyNoMediaDrmBlobCountTowardHide() {
        assertTrue(EmbedHideRule.countsTowardHide(ResolveFailure.NoMediaFound))
        assertTrue(EmbedHideRule.countsTowardHide(ResolveFailure.Drm))
        assertTrue(EmbedHideRule.countsTowardHide(ResolveFailure.BlobOnly))
        assertFalse(EmbedHideRule.countsTowardHide(ResolveFailure.Timeout))
        assertFalse(EmbedHideRule.countsTowardHide(ResolveFailure.CaptchaOrBotCheck))
        assertFalse(EmbedHideRule.countsTowardHide(ResolveFailure.NetworkError))
        assertFalse(EmbedHideRule.countsTowardHide(ResolveFailure.Blocked))
    }

    @Test
    fun timeoutAndCaptchaNeedManualPlayNeverHide() {
        assertTrue(EmbedHideRule.needsManualPlay(ResolveFailure.Timeout))
        assertTrue(EmbedHideRule.needsManualPlay(ResolveFailure.CaptchaOrBotCheck))
        assertFalse(EmbedHideRule.needsManualPlay(ResolveFailure.Drm))
        assertFalse(EmbedHideRule.needsManualPlay(ResolveFailure.NoMediaFound))
        assertFalse(EmbedHideRule.needsManualPlay(ResolveFailure.BlobOnly))
    }

    @Test
    fun hideRequiresTwoFailures() {
        assertFalse(EmbedHideRule.shouldHide(0))
        assertFalse(EmbedHideRule.shouldHide(1))
        assertTrue(EmbedHideRule.shouldHide(2))
        assertTrue(EmbedHideRule.shouldHide(3))
    }

    // ── Controller state machine ──

    @Test
    fun firstCountedFailureKeepsRowVisibleSecondHides() {
        val controller = EmbedResolveController()
        val stream = embedStream()

        val first = controller.recordFailure(stream, ResolveFailure.NoMediaFound)
        assertTrue(first is RowResolveState.Failed)
        assertFalse(controller.isHidden(stream))
        assertEquals(1, controller.failureCountFor(stream))

        controller.recordFailure(stream, ResolveFailure.NoMediaFound)
        assertTrue(controller.isHidden(stream))
        assertEquals(2, controller.failureCountFor(stream))
    }

    @Test
    fun timeoutAndCaptchaStayVisibleAsNeedsManualPlay() {
        val controller = EmbedResolveController()
        val stream = embedStream()

        val timeoutState = controller.recordFailure(stream, ResolveFailure.Timeout)
        assertSame(RowResolveState.NeedsManualPlay, timeoutState)
        assertFalse(controller.isHidden(stream))
        assertEquals(0, controller.failureCountFor(stream))

        val captchaState = controller.recordFailure(stream, ResolveFailure.CaptchaOrBotCheck)
        assertSame(RowResolveState.NeedsManualPlay, captchaState)
        assertFalse(controller.isHidden(stream))
        assertEquals(0, controller.failureCountFor(stream))
    }

    @Test
    fun drmAndBlobCountTowardHide() {
        val controller = EmbedResolveController()
        val stream = embedStream()

        controller.recordFailure(stream, ResolveFailure.Drm)
        assertFalse(controller.isHidden(stream))
        controller.recordFailure(stream, ResolveFailure.BlobOnly)
        assertTrue(controller.isHidden(stream))
    }

    @Test
    fun successClearsFailureCountAndState() {
        val controller = EmbedResolveController()
        val stream = embedStream()

        controller.recordFailure(stream, ResolveFailure.NoMediaFound)
        assertEquals(1, controller.failureCountFor(stream))

        controller.recordSuccess(stream)
        assertEquals(0, controller.failureCountFor(stream))
        assertEquals(null, controller.stateFor(stream))
        assertFalse(controller.isHidden(stream))
    }

    @Test
    fun resolvingStateIsPublished() {
        val controller = EmbedResolveController()
        val stream = embedStream()

        controller.markResolving(stream)
        assertSame(RowResolveState.Resolving, controller.stateFor(stream))
        assertSame(RowResolveState.Resolving, controller.rowStates.value[stream.playableUrl])
    }

    @Test
    fun failureStateCarriesTypedFailureAndReason() {
        val controller = EmbedResolveController()
        val stream = embedStream()

        val state = controller.recordFailure(stream, ResolveFailure.Drm) as RowResolveState.Failed
        assertSame(ResolveFailure.Drm, state.failure)
        assertEquals(EmbedHideRule.userMessage(ResolveFailure.Drm), state.reason)
    }

    // ── User messages (no silent failure) ──

    @Test
    fun everyFailureHasAUserMessage() {
        ResolveFailure::class.sealedSubclasses.forEach { subclass ->
            val failure = subclass.objectInstance as ResolveFailure
            assertTrue(
                "Missing user message for $failure",
                EmbedHideRule.userMessage(failure).isNotBlank(),
            )
        }
    }

    @Test
    fun manualPlayMessagesMentionManualAction() {
        assertTrue(EmbedHideRule.userMessage(ResolveFailure.Timeout).contains("Open and press play"))
        assertTrue(EmbedHideRule.userMessage(ResolveFailure.CaptchaOrBotCheck).contains("Open and press play"))
    }

    // ── Batch foreground gate ──

    @Test
    fun batchGateWaitsOnlyForEmbedsWhileBackgrounded() {
        assertTrue(BatchResolveGate.mustWaitForForeground(isEmbed = true, isForeground = false))
        assertFalse(BatchResolveGate.mustWaitForForeground(isEmbed = true, isForeground = true))
        assertFalse(BatchResolveGate.mustWaitForForeground(isEmbed = false, isForeground = false))
        assertFalse(BatchResolveGate.mustWaitForForeground(isEmbed = false, isForeground = true))
        assertEquals("Waiting for app to be opened", BatchResolveGate.WAITING_LABEL)
    }
}
