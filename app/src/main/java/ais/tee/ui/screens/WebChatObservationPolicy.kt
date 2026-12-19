package ais.tee.ui.screens

import ais.tee.data.model.WebChatActivityStatus
import ais.tee.data.model.WebChatGenerationObservation
import ais.tee.data.model.nextWebChatActivityStatus
import ais.tee.data.model.webChatActivityStatusAfterEviction
import java.util.IdentityHashMap

internal const val INACTIVE_WEB_ACTIVITY_POLL_EVERY = 3

internal fun shouldApplyWebChatObservation(
    observation: WebChatGenerationObservation,
    isLiveService: Boolean,
    isSameWebView: Boolean,
    hasCurrentWebView: Boolean
): Boolean {
    if (isLiveService && isSameWebView) return true
    val canSurviveEviction = observation == WebChatGenerationObservation.GENERATING ||
        observation == WebChatGenerationObservation.COMPLETED ||
        observation == WebChatGenerationObservation.COMPLETED_WHILE_SELECTED
    return canSurviveEviction && (isSameWebView || !hasCurrentWebView)
}

internal fun nextObservedWebChatActivityStatus(
    previous: WebChatActivityStatus,
    observation: WebChatGenerationObservation,
    isSelected: Boolean,
    isLiveService: Boolean
): WebChatActivityStatus {
    val nextStatus = nextWebChatActivityStatus(previous, observation, isSelected)
    return if (isLiveService) nextStatus else webChatActivityStatusAfterEviction(nextStatus)
}

// The page observer latches completion, so inactive tracked tabs do not need every native poll.
internal fun shouldProbeWebChatActivity(
    trackingSupported: Boolean,
    isSelected: Boolean,
    pollTick: Int
): Boolean = trackingSupported &&
    (isSelected || pollTick % INACTIVE_WEB_ACTIVITY_POLL_EVERY == 0)

/**
 * A routine poll result is current only while the document is unchanged. An evicted (no longer
 * mapped) WebView keeps its revision, so the URL check is skipped for destroyed views.
 */
internal fun routineActivityResultIsCurrent(
    expectedRevision: Int,
    currentRevision: Int,
    stillMapped: Boolean,
    expectedUrl: String?,
    currentUrl: String?
): Boolean {
    if (expectedRevision != currentRevision) return false
    if (!stillMapped) return true
    return webGenerationProbeDocumentMatches(expectedRevision, currentRevision, expectedUrl, currentUrl)
}

internal fun shouldApplyPendingDesktopMode(
    observation: WebChatGenerationObservation,
    trackingSupported: Boolean,
    isStableOffProviderPage: Boolean
): Boolean = when {
    observation == WebChatGenerationObservation.GENERATING -> false
    isStableOffProviderPage -> true
    !trackingSupported -> false
    observation != WebChatGenerationObservation.UNKNOWN -> true
    else -> false
}

/** UI-thread gate for routine consuming polls. Urgent non-consuming probes stay independent. */
internal class WebActivityPollGate<T : Any> {
    internal class Ticket internal constructor(internal val epoch: Long) {
        internal var detached = false
        internal var finished = false
    }

    private val pending = IdentityHashMap<T, Ticket>()
    private var epoch = 0L

    fun begin(renderer: T): Ticket? {
        if (pending.containsKey(renderer)) return null
        return Ticket(epoch).also { pending[renderer] = it }
    }

    fun finish(renderer: T, ticket: Ticket): Boolean {
        if (ticket.epoch != epoch || ticket.finished) return false
        if (pending[renderer] === ticket) {
            pending.remove(renderer)
        } else if (!ticket.detached) {
            return false
        }
        ticket.finished = true
        return true
    }

    /** Expires a ticket whose probe never called back; a newer pending ticket is left alone. */
    fun abandon(renderer: T, ticket: Ticket) {
        // A detached ticket still owes its evicted WebView one late completion callback.
        if (ticket.detached) return
        if (pending[renderer] === ticket) {
            pending.remove(renderer)
        }
        ticket.finished = true
    }

    // Ordinary eviction can still deliver a completion badge; do not retain the renderer.
    fun detach(renderer: T) {
        pending.remove(renderer)?.detached = true
    }

    fun forget(renderer: T) { pending.remove(renderer)?.finished = true }

    fun clear() {
        epoch++
        pending.clear()
    }
}
