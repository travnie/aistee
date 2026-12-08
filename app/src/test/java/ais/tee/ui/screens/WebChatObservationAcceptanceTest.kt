package ais.tee.ui.screens

import ais.tee.data.model.WebChatActivityStatus
import ais.tee.data.model.WebChatGenerationObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebChatObservationAcceptanceTest {
    @Test
    fun slowRendererCannotAccumulateRoutinePolls() {
        val gate = WebActivityPollGate<Any>()
        val first = Any()
        val second = Any()
        val ticket = requireNotNull(gate.begin(first))
        repeat(100) { assertEquals(null, gate.begin(first)) }
        val otherTicket = requireNotNull(gate.begin(second))
        assertTrue(gate.finish(first, ticket))
        val next = requireNotNull(gate.begin(first))
        assertFalse(gate.finish(first, ticket))
        assertEquals(null, gate.begin(first))
        assertTrue(gate.finish(first, next))
        assertTrue(gate.finish(second, otherTicket))
    }

    @Test
    fun evictionAllowsOneLateObservationButResetAndCrashRejectIt() {
        val gate = WebActivityPollGate<Any>()
        val renderer = Any()
        val evicted = requireNotNull(gate.begin(renderer))
        gate.detach(renderer)
        assertTrue(gate.finish(renderer, evicted))
        assertFalse(gate.finish(renderer, evicted))
        val crashed = requireNotNull(gate.begin(renderer))
        gate.forget(renderer)
        assertFalse(gate.finish(renderer, crashed))
        val beforeReset = requireNotNull(gate.begin(renderer))
        gate.detach(renderer)
        gate.clear()
        assertFalse(gate.finish(renderer, beforeReset))
        val replacement = requireNotNull(gate.begin(renderer))
        assertTrue(gate.finish(renderer, replacement))
    }

    @Test
    fun selectedTrackedWebChatIsProbedEveryTickWhileInactiveTrackedChatIsThrottled() {
        repeat(6) { tick ->
            assertTrue(
                shouldProbeWebChatActivity(
                    trackingSupported = true,
                    isSelected = true,
                    pollTick = tick
                )
            )
        }
        assertTrue(shouldProbeWebChatActivity(true, isSelected = false, pollTick = 0))
        assertFalse(shouldProbeWebChatActivity(true, isSelected = false, pollTick = 1))
        assertFalse(shouldProbeWebChatActivity(true, isSelected = false, pollTick = 2))
        assertTrue(shouldProbeWebChatActivity(true, isSelected = false, pollTick = 3))
    }

    @Test
    fun unsupportedWebChatIsNeverPeriodicallyProbed() {
        repeat(6) { tick ->
            assertFalse(
                shouldProbeWebChatActivity(
                    trackingSupported = false,
                    isSelected = tick % 2 == 0,
                    pollTick = tick
                )
            )
        }
    }

    @Test
    fun completedObservationSurvivesEvictionWithoutReplacement() {
        assertTrue(
            shouldApplyWebChatObservation(
                observation = WebChatGenerationObservation.COMPLETED,
                isLiveService = false,
                isSameWebView = false,
                hasCurrentWebView = false
            )
        )
    }

    @Test
    fun selectedCompletionSurvivesEvictionWithoutBecomingUnread() {
        assertTrue(
            shouldApplyWebChatObservation(
                observation = WebChatGenerationObservation.COMPLETED_WHILE_SELECTED,
                isLiveService = false,
                isSameWebView = false,
                hasCurrentWebView = false
            )
        )
    }

    @Test
    fun completedObservationFromReplacedWebViewIsRejected() {
        assertFalse(
            shouldApplyWebChatObservation(
                observation = WebChatGenerationObservation.COMPLETED,
                isLiveService = true,
                isSameWebView = false,
                hasCurrentWebView = true
            )
        )
    }

    @Test
    fun lateGeneratingObservationSurvivesEvictionAsPending() {
        assertTrue(
            shouldApplyWebChatObservation(
                observation = WebChatGenerationObservation.GENERATING,
                isLiveService = false,
                isSameWebView = false,
                hasCurrentWebView = false
            )
        )
        assertEquals(
            WebChatActivityStatus.PENDING,
            nextObservedWebChatActivityStatus(
                previous = WebChatActivityStatus.IDLE,
                observation = WebChatGenerationObservation.GENERATING,
                isSelected = false,
                isLiveService = false
            )
        )
    }

    @Test
    fun idleObservationFromEvictedWebViewIsRejected() {
        assertFalse(
            shouldApplyWebChatObservation(
                observation = WebChatGenerationObservation.IDLE,
                isLiveService = false,
                isSameWebView = false,
                hasCurrentWebView = false
            )
        )
    }

    @Test
    fun generatingObservationFromReplacedWebViewIsRejected() {
        assertFalse(
            shouldApplyWebChatObservation(
                observation = WebChatGenerationObservation.GENERATING,
                isLiveService = true,
                isSameWebView = false,
                hasCurrentWebView = true
            )
        )
    }

    @Test
    fun stableExternalPageCanApplyPendingDisplayMode() {
        assertTrue(
            shouldApplyPendingDesktopMode(
                observation = WebChatGenerationObservation.UNKNOWN,
                trackingSupported = true,
                isStableOffProviderPage = true
            )
        )
    }

    @Test
    fun unknownProviderPageKeepsPendingDisplayModeDeferred() {
        assertFalse(
            shouldApplyPendingDesktopMode(
                observation = WebChatGenerationObservation.UNKNOWN,
                trackingSupported = true,
                isStableOffProviderPage = false
            )
        )
    }

    @Test
    fun unknownObservationWithoutTrackingKeepsPendingDisplayModeDeferred() {
        assertFalse(
            shouldApplyPendingDesktopMode(
                observation = WebChatGenerationObservation.UNKNOWN,
                trackingSupported = false,
                isStableOffProviderPage = false
            )
        )
    }

    @Test
    fun unsupportedTrackingCanApplyPendingDisplayModeOffProviderPage() {
        assertTrue(
            shouldApplyPendingDesktopMode(
                observation = WebChatGenerationObservation.UNKNOWN,
                trackingSupported = false,
                isStableOffProviderPage = true
            )
        )
    }

    @Test
    fun generatingPageAlwaysKeepsPendingDisplayModeDeferred() {
        assertFalse(
            shouldApplyPendingDesktopMode(
                observation = WebChatGenerationObservation.GENERATING,
                trackingSupported = false,
                isStableOffProviderPage = true
            )
        )
    }


}
