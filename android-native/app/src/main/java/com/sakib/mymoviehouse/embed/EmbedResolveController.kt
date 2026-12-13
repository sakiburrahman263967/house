package com.sakib.mymoviehouse.embed

import android.content.Context
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Per-row resolution state shown in the resources list (Stage 15 Part 2).
 *
 * - [Resolving] — resolver is running for this row ("Resolving..." label).
 * - [NeedsManualPlay] — Timeout/CaptchaOrBotCheck: row stays visible with an
 *   "Open and press play" action that opens the manual fallback dialog.
 * - [Failed] — terminal failure with a real user-facing reason. The row is
 *   hidden only after [EmbedResolveController.HIDE_AFTER_FAILURES] counted
 *   failures (NoMediaFound/Drm/BlobOnly); Timeout/Captcha never hide.
 */
sealed interface RowResolveState {
    data object Resolving : RowResolveState
    data object NeedsManualPlay : RowResolveState
    data class Failed(val reason: String, val failure: ResolveFailure) : RowResolveState
}

/**
 * Pure decision logic for the Stage 6 hidden-source rule.
 *
 * Only [ResolveFailure.NoMediaFound], [ResolveFailure.Drm] and
 * [ResolveFailure.BlobOnly] count toward hiding, and only after
 * [HIDE_AFTER_FAILURES] failures (false-negative protection). Timeout and
 * CaptchaOrBotCheck never hide — they stay with "Needs manual play".
 */
object EmbedHideRule {
    const val HIDE_AFTER_FAILURES = 2

    fun countsTowardHide(failure: ResolveFailure): Boolean = when (failure) {
        ResolveFailure.NoMediaFound, ResolveFailure.Drm, ResolveFailure.BlobOnly -> true
        ResolveFailure.Timeout, ResolveFailure.CaptchaOrBotCheck,
        ResolveFailure.NetworkError, ResolveFailure.Blocked -> false
    }

    fun needsManualPlay(failure: ResolveFailure): Boolean =
        failure == ResolveFailure.Timeout || failure == ResolveFailure.CaptchaOrBotCheck

    fun shouldHide(failureCount: Int): Boolean = failureCount >= HIDE_AFTER_FAILURES

    /** User-facing message for a typed failure. Never silent. */
    fun userMessage(failure: ResolveFailure): String = when (failure) {
        ResolveFailure.Timeout -> "Timed out while resolving this source. Tap \"Open and press play\" to try manually."
        ResolveFailure.CaptchaOrBotCheck -> "This site needs a captcha or bot check. Tap \"Open and press play\" and complete it."
        ResolveFailure.Drm -> "This stream is DRM-protected and cannot be played or downloaded."
        ResolveFailure.BlobOnly -> "This site only exposes a protected blob stream that cannot be played directly."
        ResolveFailure.NoMediaFound -> "No playable media stream was found at this source."
        ResolveFailure.NetworkError -> "Network connection failed while resolving this source. Check your connection and retry."
        ResolveFailure.Blocked -> "This source blocked the request."
    }
}

/**
 * Batch foreground gate (Stage 15 §7).
 *
 * A hidden WebView needs the app in the foreground. When the app is
 * backgrounded, a batch episode that still needs WebView resolution pauses
 * with the visible state "Waiting for app to be opened" and continues when
 * the app returns. Direct links are never gated.
 */
object BatchResolveGate {
    const val WAITING_LABEL = "Waiting for app to be opened"

    /** True when resolution must wait for the app to return to foreground. */
    fun mustWaitForForeground(isEmbed: Boolean, isForeground: Boolean): Boolean =
        isEmbed && !isForeground
}

/**
 * Owns per-row resolve state for the Detail screen resources list.
 *
 * Keyed by the stream's playable URL (the row identity used by the list).
 * Failure counts persist for the lifetime of this controller so the
 * hide-after-2-failures rule works across repeated taps.
 */
class EmbedResolveController {
    private val _rowStates = MutableStateFlow<Map<String, RowResolveState>>(emptyMap())
    val rowStates: StateFlow<Map<String, RowResolveState>> = _rowStates.asStateFlow()

    private val failureCounts = mutableMapOf<String, Int>()
    private val hiddenKeys = mutableSetOf<String>()

    fun stateFor(stream: ResolvedStream): RowResolveState? = _rowStates.value[stream.playableUrl]

    fun isHidden(stream: ResolvedStream): Boolean = stream.playableUrl in hiddenKeys

    fun failureCountFor(stream: ResolvedStream): Int = failureCounts[stream.playableUrl] ?: 0

    fun markResolving(stream: ResolvedStream) {
        _rowStates.update { it + (stream.playableUrl to RowResolveState.Resolving) }
    }

    fun clearState(stream: ResolvedStream) {
        _rowStates.update { it - stream.playableUrl }
    }

    /**
     * Records a resolution failure for [stream] and updates row state.
     * Returns the resulting state (also stored in [rowStates]).
     */
    fun recordFailure(stream: ResolvedStream, failure: ResolveFailure): RowResolveState {
        val key = stream.playableUrl
        val state: RowResolveState = when {
            EmbedHideRule.needsManualPlay(failure) -> RowResolveState.NeedsManualPlay
            EmbedHideRule.countsTowardHide(failure) -> {
                val count = (failureCounts[key] ?: 0) + 1
                failureCounts[key] = count
                if (EmbedHideRule.shouldHide(count)) hiddenKeys += key
                RowResolveState.Failed(EmbedHideRule.userMessage(failure), failure)
            }
            else -> RowResolveState.Failed(EmbedHideRule.userMessage(failure), failure)
        }
        _rowStates.update { it + (key to state) }
        return state
    }

    fun recordSuccess(stream: ResolvedStream) {
        failureCounts.remove(stream.playableUrl)
        _rowStates.update { it - stream.playableUrl }
    }

    /**
     * Resolves [stream] through [EmbedResolver] when it is an embed/page
     * link. Direct links bypass the resolver and are returned unchanged.
     *
     * On success returns the resolved stream (real media URL + captured
     * headers, full token query preserved). On failure returns null and the
     * row state/message is recorded for the UI to show.
     */
    suspend fun resolveForPlay(context: Context, stream: ResolvedStream): ResolvedStream? {
        if (!stream.isEmbed) return stream
        markResolving(stream)
        return handleResult(stream, resolveStreamEmbed(context, stream))
    }

    /**
     * Same as [resolveForPlay] but for downloads: the returned stream has
     * `isEmbed = false` and a direct media URL ready for the download
     * engine. Returns null on failure (row state recorded).
     */
    suspend fun resolveForDownload(context: Context, stream: ResolvedStream): ResolvedStream? {
        if (!stream.isEmbed) return stream
        markResolving(stream)
        return handleResult(stream, resolveStreamEmbed(context, stream))
    }

    private fun handleResult(stream: ResolvedStream, result: Result<ResolvedStream>): ResolvedStream? {
        return result.fold(
            onSuccess = { resolved ->
                recordSuccess(stream)
                resolved
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                val failure = (error as? ResolveFailureException)?.failure ?: ResolveFailure.NetworkError
                recordFailure(stream, failure)
                null
            },
        )
    }
}

/** Carries the typed [ResolveFailure] out of the bridge Result. */
class ResolveFailureException(val failure: ResolveFailure) : IllegalStateException(failure.reason)
