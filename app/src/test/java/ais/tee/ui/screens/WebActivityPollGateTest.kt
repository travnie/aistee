package ais.tee.ui.screens

import ais.tee.web.acknowledgeGenerationCompletionScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CHAT_ONE_URL = "https://chatgpt.com/c/one"
private const val CHAT_TWO_URL = "https://chatgpt.com/c/two"

class WebActivityPollGateTest {
    @Test
    fun abandonFreesRendererForNextPoll() {
        val gate = WebActivityPollGate<Any>()
        val renderer = Any()
        val ticket = requireNotNull(gate.begin(renderer))
        gate.abandon(renderer, ticket)
        val next = requireNotNull(gate.begin(renderer))
        assertTrue(gate.finish(renderer, next))
    }

    @Test
    fun finishAfterAbandonReturnsFalse() {
        val gate = WebActivityPollGate<Any>()
        val renderer = Any()
        val ticket = requireNotNull(gate.begin(renderer))
        gate.abandon(renderer, ticket)
        assertFalse(gate.finish(renderer, ticket))
    }

    @Test
    fun abandonOnDetachedTicketLeavesItUsable() {
        val gate = WebActivityPollGate<Any>()
        val renderer = Any()
        val ticket = requireNotNull(gate.begin(renderer))
        gate.detach(renderer)
        gate.abandon(renderer, ticket)
        assertTrue(gate.finish(renderer, ticket))
    }

    @Test
    fun abandonWithOldTicketDoesNotRemoveNewerPendingTicket() {
        val gate = WebActivityPollGate<Any>()
        val renderer = Any()
        val stale = requireNotNull(gate.begin(renderer))
        gate.abandon(renderer, stale)
        val newer = requireNotNull(gate.begin(renderer))
        gate.abandon(renderer, stale)
        assertEquals(null, gate.begin(renderer))
        assertTrue(gate.finish(renderer, newer))
        assertFalse(gate.finish(renderer, stale))
    }

    @Test
    fun abandonAfterClearIsHarmless() {
        val gate = WebActivityPollGate<Any>()
        val renderer = Any()
        val ticket = requireNotNull(gate.begin(renderer))
        gate.clear()
        gate.abandon(renderer, ticket)
        assertFalse(gate.finish(renderer, ticket))
        val next = requireNotNull(gate.begin(renderer))
        assertTrue(gate.finish(renderer, next))
    }

    @Test
    fun routineActivityResultIsCurrentOnlyForUnchangedDocument() {
        assertTrue(
            routineActivityResultIsCurrent(
                expectedRevision = 3,
                currentRevision = 3,
                stillMapped = true,
                expectedUrl = CHAT_ONE_URL,
                currentUrl = CHAT_ONE_URL
            )
        )
        assertFalse(
            routineActivityResultIsCurrent(
                expectedRevision = 3,
                currentRevision = 3,
                stillMapped = true,
                expectedUrl = CHAT_ONE_URL,
                currentUrl = CHAT_TWO_URL
            )
        )
        assertFalse(
            routineActivityResultIsCurrent(
                expectedRevision = 3,
                currentRevision = 4,
                stillMapped = true,
                expectedUrl = CHAT_ONE_URL,
                currentUrl = CHAT_ONE_URL
            )
        )
    }

    @Test
    fun routineActivityResultIsCurrentAcceptsEvictedWebViewWithChangedUrl() {
        assertFalse(
            routineActivityResultIsCurrent(
                expectedRevision = 3,
                currentRevision = 4,
                stillMapped = false,
                expectedUrl = CHAT_ONE_URL,
                currentUrl = CHAT_ONE_URL
            )
        )
        assertTrue(
            routineActivityResultIsCurrent(
                expectedRevision = 3,
                currentRevision = 3,
                stillMapped = false,
                expectedUrl = CHAT_ONE_URL,
                currentUrl = CHAT_TWO_URL
            )
        )
    }

    @Test
    fun acknowledgeCompletionScriptOnlyClearsCompletionFieldsForMatchingSeq() {
        val script = acknowledgeGenerationCompletionScript(7)
        assertTrue(script.contains("__llmbenchGenerationTracker"))
        assertTrue(script.contains("completionSeq === 7"))
        assertTrue(script.contains("tracker.completed = false"))
        assertTrue(script.contains("tracker.completedWhileSelected = false"))
        assertFalse(script.contains("tracker.active ="))
        assertFalse(script.contains("signature"))
    }
}
