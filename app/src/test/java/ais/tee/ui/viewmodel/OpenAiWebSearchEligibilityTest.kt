package ais.tee.ui.viewmodel

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.NativeChatArchive
import ais.tee.data.model.NativeChatConversation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiWebSearchEligibilityTest {
    private fun state(provider: AiProvider = AiProvider.CHATGPT, model: String = "gpt-5.6", key: String = "test-key"): StudioUiState {
        val chat = NativeChatConversation(id = "chat", createdAtEpochMs = 1L, selectedProvider = provider, selectedModel = model)
        return StudioUiState(
            nativeChat = NativeChatArchive(activeConversationId = chat.id, conversations = listOf(chat)),
            apiKeyConfig = ApiKeyConfig(openAiKey = key),
        )
    }

    @Test
    fun onlyDocumentedDirectModelsWithKeyAreEligible() {
        assertTrue(openAiWebSearchEligible(state()))
        assertFalse(openAiWebSearchEligible(state(key = "")))
        assertFalse(openAiWebSearchEligible(state(model = "unknown")))
        assertFalse(openAiWebSearchEligible(state(provider = AiProvider.ALL)))
        assertFalse(openAiWebSearchEligible(state(provider = AiProvider.CLAUDE)))
    }
}
