package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeChatThreadsTest {
    @Test
    fun titleUsesFirstLineLikeTextWithoutGrowingForever() {
        assertEquals("New conversation", nativeConversationTitle("   \n  "))
        assertEquals("Hello world from Aistee", nativeConversationTitle("  Hello   world\nfrom Aistee  "))

        val longTitle = nativeConversationTitle("x".repeat(200))
        assertEquals(56, longTitle.length)
        assertTrue(longTitle.endsWith("…"))
    }

    @Test
    fun normalizationDropsDuplicateIdsAndRepairsActiveConversation() {
        val older = NativeChatConversation(
            id = " older ",
            createdAtEpochMs = 1,
            updatedAtEpochMs = 2
        )
        val newer = NativeChatConversation(
            id = "newer",
            title = "  ",
            createdAtEpochMs = 3,
            updatedAtEpochMs = 4,
            selectedProvider = AiProvider.GEMINI,
            selectedModel = "",
            apiProcessingMode = ApiProcessingMode.FLEX,
        )
        val normalized = assertNotNull(
            NativeChatArchive(
                activeConversationId = "missing",
                conversations = listOf(older, newer, older.copy(title = "duplicate"))
            ).normalized()
        )
        val activeConversation = assertNotNull(normalized.activeConversation)

        assertEquals(2, normalized.conversations.size)
        assertEquals("newer", normalized.activeConversationId)
        assertEquals(DEFAULT_NATIVE_CONVERSATION_TITLE, activeConversation.title)
        assertEquals(AiProvider.GEMINI.defaultModel, activeConversation.selectedModel)
        assertEquals(ApiProcessingMode.AUTO, activeConversation.apiProcessingMode)
        assertEquals("older", normalized.conversations.first().id)
    }

    @Test
    fun codecDoesNotPersistProviderReplayState() {
        val conversation = NativeChatConversation(
            id = "c1",
            title = "Test",
            createdAtEpochMs = 1,
            updatedAtEpochMs = 2,
            messages = listOf(
                ModelChatMessage(
                    id = "m1",
                    sender = CHAT_ROLE_ASSISTANT,
                    provider = AiProvider.CHATGPT,
                    text = "answer",
                    providerReplayState = "provider-secret-handle"
                )
            )
        )
        val archive = NativeChatArchive(
            activeConversationId = conversation.id,
            conversations = listOf(conversation)
        )
        val encoded = NativeChatArchiveCodec.encode(archive)
        val decoded = assertNotNull(NativeChatArchiveCodec.decode(encoded))
        val restoredConversation = assertNotNull(decoded.activeConversation)
        val restoredMessage = restoredConversation.messages.single()

        assertEquals("answer", restoredMessage.text)
        assertNull(restoredMessage.providerReplayState)
    }

    @Test
    fun codecPersistsConversationDraft() {
        val conversation = NativeChatConversation(
            id = "c1",
            createdAtEpochMs = 1,
            draft = "half-written prompt\nwith details"
        )
        val archive = NativeChatArchive(
            activeConversationId = conversation.id,
            conversations = listOf(conversation)
        )

        val decoded = assertNotNull(NativeChatArchiveCodec.decode(NativeChatArchiveCodec.encode(archive)))

        assertEquals("half-written prompt\nwith details", assertNotNull(decoded.activeConversation).draft)
    }

    @Test
    fun codecPersistsSupportedApiProcessingMode() {
        val conversation = NativeChatConversation(
            id = "c1",
            createdAtEpochMs = 1,
            selectedProvider = AiProvider.CHATGPT,
            selectedModel = AiProvider.CHATGPT.defaultModel,
            apiProcessingMode = ApiProcessingMode.FLEX,
        )
        val archive = NativeChatArchive(
            activeConversationId = conversation.id,
            conversations = listOf(conversation),
        )

        val decoded = assertNotNull(NativeChatArchiveCodec.decode(NativeChatArchiveCodec.encode(archive)))

        assertEquals(ApiProcessingMode.FLEX, assertNotNull(decoded.activeConversation).apiProcessingMode)
    }

    @Test
    fun codecPersistsDeepSeekEffortAndCanonicalizesSavedModel() {
        val conversation = NativeChatConversation(
            id = "deepseek",
            createdAtEpochMs = 1,
            selectedProvider = AiProvider.DEEPSEEK,
            selectedModel = "deepseek-v4-flash",
            deepSeekReasoningEffort = "max",
        )
        val archive = NativeChatArchive(
            activeConversationId = conversation.id,
            conversations = listOf(conversation),
        )

        val decoded = assertNotNull(NativeChatArchiveCodec.decode(NativeChatArchiveCodec.encode(archive)))
        val restored = assertNotNull(decoded.activeConversation)

        assertEquals("deepseek-flash", restored.selectedModel)
        assertEquals("max", restored.deepSeekReasoningEffort)
    }

    @Test
    fun normalizationPreservesLegacyEffortAndDropsInvalidSelections() {
        val legacy = NativeChatConversation(
            id = "legacy",
            createdAtEpochMs = 1,
            selectedProvider = AiProvider.DEEPSEEK,
            selectedModel = "deepseek-chat",
        )
        val normalizedLegacy = assertNotNull(
            NativeChatArchive(activeConversationId = legacy.id, conversations = listOf(legacy)).normalized()
        ).activeConversation
        assertEquals("deepseek-flash", normalizedLegacy?.selectedModel)
        assertEquals("none", normalizedLegacy?.deepSeekReasoningEffort)

        val invalid = legacy.copy(selectedModel = "deepseek-flash", deepSeekReasoningEffort = "ultra")
        val normalizedInvalid = assertNotNull(
            NativeChatArchive(activeConversationId = invalid.id, conversations = listOf(invalid)).normalized()
        ).activeConversation
        assertNull(normalizedInvalid?.deepSeekReasoningEffort)

        val otherProvider = legacy.copy(
            selectedProvider = AiProvider.KIMI,
            selectedModel = "kimi-k2.6",
            deepSeekReasoningEffort = "high",
        )
        val normalizedOther = assertNotNull(
            NativeChatArchive(activeConversationId = otherProvider.id, conversations = listOf(otherProvider)).normalized()
        ).activeConversation
        assertNull(normalizedOther?.deepSeekReasoningEffort)
    }

    @Test
    fun unsupportedArchiveVersionIsRejected() {
        val archive = NativeChatArchive(
            version = NATIVE_CHAT_ARCHIVE_VERSION + 1,
            activeConversationId = "c1",
            conversations = listOf(
                NativeChatConversation(
                    id = "c1",
                    createdAtEpochMs = 1
                )
            )
        )

        assertNull(NativeChatArchiveCodec.decode(NativeChatArchiveCodec.encode(archive)))
    }

    @Test
    fun changedCustomEndpointResetsItsModelInEveryConversationAndNoOtherProvider() {
        val archive = NativeChatArchive(
            activeConversationId = "claude",
            conversations = listOf(
                NativeChatConversation(
                    id = "custom",
                    createdAtEpochMs = 1,
                    selectedProvider = AiProvider.CUSTOM,
                    selectedModel = "model-a"
                ),
                NativeChatConversation(
                    id = "claude",
                    createdAtEpochMs = 2,
                    selectedProvider = AiProvider.CLAUDE,
                    selectedModel = "claude-model"
                )
            )
        )

        val reset = archive.withCustomEndpointModel("fallback")

        assertEquals("claude", reset.activeConversationId)
        assertEquals("fallback", reset.conversations.first { it.id == "custom" }.selectedModel)
        assertEquals(1, reset.conversations.first { it.id == "custom" }.updatedAtEpochMs)
        assertEquals("claude-model", reset.conversations.first { it.id == "claude" }.selectedModel)
        assertEquals("", archive.withCustomEndpointModel("").conversations.first { it.id == "custom" }.selectedModel)
    }
}
