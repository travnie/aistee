package ais.tee.ui.screens

import ais.tee.data.model.WebAiService
import ais.tee.data.preferences.WebChatDraftStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantHandoffTest {
    @Test
    fun webDraftAcceptsATaskOnlyWithinTheLimits() {
        assertNull(blocker("x".repeat(WebChatDraftStore.MAX_DRAFT_CHARS)))
        assertEquals("Write the task first.", blocker(" \n"))
        assertNotNull(blocker("x".repeat(WebChatDraftStore.MAX_DRAFT_CHARS + 1)))
    }

    @Test
    fun webDraftNeverReplacesAnUnfinishedDraft() {
        assertEquals(
            "Finish the pending ${WebAiService.CLAUDE.shortName} draft first.",
            blocker("task", pending = WebAiService.CLAUDE),
        )
        assertEquals("Finish the saved Dots draft first.", blocker("task", WebAiService.DOTS, stored = true))
    }

    @Test
    fun dotsOpenWithTheDesktopSiteAndChatGptStaysMobile() {
        assertEquals("https://chatgpt.com/dots", WebAiService.DOTS.url)
        assertTrue(WebAiService.DOTS.desktopByDefault)
        assertFalse(WebAiService.CHATGPT.desktopByDefault)
        assertEquals(listOf(WebAiService.MUSE, WebAiService.DOTS), AssistantHandoff.webTargets)
    }

    private fun blocker(
        text: String,
        target: WebAiService = WebAiService.MUSE,
        pending: WebAiService? = null,
        stored: Boolean = false,
    ) = AssistantHandoff.webBlocker(target, text, pending, stored)

    @Test
    fun dotEmailHasOneRecipientAndTheUnchangedTask() {
        val email = AssistantHandoff.dotEmail(" dot@example.com ", "line one\n\nline two ")

        assertEquals(listOf("dot@example.com"), email?.to)
        assertEquals(AssistantHandoff.EMAIL_SUBJECT, email?.subject)
        assertEquals("line one\n\nline two ", email?.body)
    }

    @Test
    fun dotEmailRefusesBadAddressesAndTextItCannotCarry() {
        listOf("", "dot", "a@example.com,b@example.com", "Dot <dot@example.com>").forEach { address ->
            assertNull(address, AssistantHandoff.dotEmail(address, "task"))
        }
        assertNull(AssistantHandoff.dotEmail("dot@example.com", "  "))
        assertNotNull(AssistantHandoff.dotEmail("dot@example.com", "x".repeat(AssistantHandoff.MAX_EMAIL_CHARS)))
        // The validator would hand over an empty body instead of rejecting a longer one.
        assertNull(AssistantHandoff.dotEmail("dot@example.com", "x".repeat(AssistantHandoff.MAX_EMAIL_CHARS + 1)))
    }
}
