package ais.tee.ui.screens

import ais.tee.data.model.WebAiService
import ais.tee.data.preferences.WebChatDraftStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantHandoffTest {
    @Test
    fun museAcceptsATaskOnlyWithinTheWebDraftLimits() {
        assertNull(AssistantHandoff.museBlocker("x".repeat(WebChatDraftStore.MAX_DRAFT_CHARS), null, false))
        assertEquals("Write the task first.", AssistantHandoff.museBlocker(" \n", null, false))
        assertNotNull(AssistantHandoff.museBlocker("x".repeat(WebChatDraftStore.MAX_DRAFT_CHARS + 1), null, false))
    }

    @Test
    fun museNeverReplacesAnUnfinishedDraft() {
        assertEquals(
            "Finish the pending ${WebAiService.CLAUDE.shortName} draft first.",
            AssistantHandoff.museBlocker("task", WebAiService.CLAUDE, false),
        )
        assertEquals("Finish the saved Muse draft first.", AssistantHandoff.museBlocker("task", null, true))
    }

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
