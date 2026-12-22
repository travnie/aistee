package ais.tee.data.engine

import ais.tee.data.model.AiProvider
import ais.tee.data.model.ApiKeyConfig
import ais.tee.data.model.CHAT_ROLE_ASSISTANT
import ais.tee.data.model.CHAT_ROLE_USER
import ais.tee.data.model.ModelChatMessage
import ais.tee.data.model.deepSeekCanonicalModel
import ais.tee.data.model.deepSeekReasoningEfforts
import ais.tee.data.model.deepSeekSupportsReasoningEffort
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiCompatibleProtocolTest {
    @Test
    fun exposesProviderSpecificEndpointsAndHeaders() {
        val deepSeek = requireNotNull(OpenAiCompatibleProtocol.configFor(AiProvider.DEEPSEEK))
        val mistral = requireNotNull(OpenAiCompatibleProtocol.configFor(AiProvider.MISTRAL))
        val openRouter = requireNotNull(OpenAiCompatibleProtocol.configFor(AiProvider.OPENROUTER))
        val vercel = requireNotNull(OpenAiCompatibleProtocol.configFor(AiProvider.VERCEL))

        assertEquals("https://api.deepseek.com/chat/completions", deepSeek.endpointUrl)
        assertEquals("https://api.mistral.ai/v1/chat/completions", mistral.endpointUrl)
        assertEquals("https://api.mistral.ai/v1/models", mistral.modelCatalogUrl)
        assertEquals("https://openrouter.ai/api/v1/models?output_modalities=text", openRouter.modelCatalogUrl)
        assertEquals("https://github.com/travnie/aistee", openRouter.extraHeaders["HTTP-Referer"])
        assertEquals("https://ai-gateway.vercel.sh/v1/chat/completions", vercel.endpointUrl)
        assertEquals("https://ai-gateway.vercel.sh/v1/models", vercel.modelCatalogUrl)
        assertNull(OpenAiCompatibleProtocol.configFor(AiProvider.GEMINI))
    }

    @Test
    fun customEndpointConfigComesOnlyFromAValidatedBaseUrl() {
        val config = requireNotNull(
            OpenAiCompatibleProtocol.configFor(
                AiProvider.CUSTOM,
                ApiKeyConfig(customEndpointUrl = "https://llm.example.com/v1/")
            )
        )

        assertEquals("https://llm.example.com/v1/chat/completions", config.endpointUrl)
        assertEquals("https://llm.example.com/v1/models", config.modelCatalogUrl)
        assertTrue(config.extraHeaders.isEmpty())
        assertNull(OpenAiCompatibleProtocol.configFor(AiProvider.CUSTOM))
        assertNull(
            OpenAiCompatibleProtocol.configFor(
                AiProvider.CUSTOM,
                ApiKeyConfig(customEndpointUrl = "http://llm.example.com/v1")
            )
        )
        assertEquals(
            OpenAiCompatibleProtocol.configFor(AiProvider.VERCEL),
            OpenAiCompatibleProtocol.configFor(AiProvider.VERCEL, ApiKeyConfig())
        )
    }

    @Test
    fun buildsProviderScopedConversationMessages() {
        val history = listOf(
            ModelChatMessage(id = "u1", sender = CHAT_ROLE_USER, text = "first"),
            ModelChatMessage(
                id = "or1",
                sender = CHAT_ROLE_ASSISTANT,
                provider = AiProvider.OPENROUTER,
                text = "router answer"
            ),
            ModelChatMessage(
                id = "ds1",
                sender = CHAT_ROLE_ASSISTANT,
                provider = AiProvider.DEEPSEEK,
                text = "deepseek answer"
            )
        )

        val messages = OpenAiCompatibleProtocol.buildMessages(
            prompt = "next",
            systemInstruction = "system",
            conversationHistory = history,
            provider = AiProvider.OPENROUTER
        )

        assertEquals(listOf("system", "first", "router answer", "next"), messages.map {
            it.jsonObject.getValue("content").jsonPrimitive.content
        })
    }

    @Test
    fun addsUsageRequestOnlyForOpenRouter() {
        val messages = buildJsonArray { }
        val openRouter = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.OPENROUTER, "openrouter/free", messages, stream = true
        )
        val deepSeek = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.DEEPSEEK, "deepseek-chat", messages, stream = false
        )

        assertTrue(openRouter.getValue("stream").jsonPrimitive.content.toBoolean())
        assertTrue("usage" in openRouter)
        assertFalse("usage" in deepSeek)
    }

    @Test
    fun deepSeekLegacyAliasesMapToCurrentFlashWithImpliedEffort() {
        val messages = buildJsonArray { }
        val chat = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.DEEPSEEK, "deepseek-chat", messages, stream = false
        )
        assertEquals("deepseek-flash", chat.getValue("model").jsonPrimitive.content)
        assertEquals("none", chat.getValue("reasoning_effort").jsonPrimitive.content)

        val reasoner = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.DEEPSEEK, "deepseek-reasoner", messages, stream = true
        )
        assertEquals("deepseek-flash", reasoner.getValue("model").jsonPrimitive.content)
        assertEquals("high", reasoner.getValue("reasoning_effort").jsonPrimitive.content)

        assertEquals("deepseek-flash", deepSeekCanonicalModel("deepseek-chat"))
        assertEquals("deepseek-flash", deepSeekCanonicalModel("deepseek-v4-flash"))
        assertEquals("deepseek-v4-pro", deepSeekCanonicalModel("deepseek-v4-pro"))
        assertTrue(deepSeekSupportsReasoningEffort("deepseek-reasoner"))
        assertFalse(deepSeekSupportsReasoningEffort("gpt-5"))
        assertFalse(deepSeekSupportsReasoningEffort("deepseek-v4-unknown"))
    }

    @Test
    fun deepSeekCurrentModelsAcceptExplicitReasoningEffortOnly() {
        val messages = buildJsonArray { }
        deepSeekReasoningEfforts.forEach { effort ->
            val payload = OpenAiCompatibleProtocol.buildRequestPayload(
                AiProvider.DEEPSEEK,
                "deepseek-flash",
                messages,
                stream = false,
                reasoningEffort = effort,
            )
            assertEquals(effort, payload.getValue("reasoning_effort").jsonPrimitive.content)
        }

        val providerDefault = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.DEEPSEEK, "deepseek-flash", messages, stream = false
        )
        assertFalse("reasoning_effort" in providerDefault)

        kotlin.test.assertFailsWith<IllegalArgumentException> {
            OpenAiCompatibleProtocol.buildRequestPayload(
                AiProvider.DEEPSEEK, "deepseek-flash", messages, stream = false, reasoningEffort = "ultra"
            )
        }
        // An explicit empty effort must not fall back to the legacy alias default.
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            OpenAiCompatibleProtocol.buildRequestPayload(
                AiProvider.DEEPSEEK, "deepseek-chat", messages, stream = false, reasoningEffort = ""
            )
        }
        // Other providers never receive reasoning_effort.
        val kimi = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.KIMI, "kimi-k2.6", messages, stream = false, reasoningEffort = "high"
        )
        assertFalse("reasoning_effort" in kimi)
        assertEquals("kimi-k2.6", kimi.getValue("model").jsonPrimitive.content)
    }

    @Test
    fun deepSeekToolDefinitionsStayProviderScoped() {
        val messages = buildJsonArray { }
        val tools = buildJsonArray {
            add(buildJsonObject { put("type", "function") })
        }
        val deepSeek = OpenAiCompatibleProtocol.buildRequestPayload(
            AiProvider.DEEPSEEK,
            "deepseek-v4-pro",
            messages,
            stream = false,
            toolDefinitions = tools,
        )
        assertEquals(tools, deepSeek.getValue("tools"))
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            OpenAiCompatibleProtocol.buildRequestPayload(
                AiProvider.KIMI,
                "kimi-k2.6",
                messages,
                stream = false,
                toolDefinitions = tools,
            )
        }
    }

    @Test
    fun decodesCompatibleStreamingMetadata() {
        val event = buildJsonObject {
            put("model", "anthropic/claude-sonnet-5")
            put("choices", buildJsonArray {
                add(buildJsonObject {
                    put("delta", buildJsonObject { put("content", "hello") })
                    put("finish_reason", "stop")
                })
            })
        }

        assertEquals("hello", OpenAiCompatibleProtocol.extractStreamText(event))
        assertEquals("anthropic/claude-sonnet-5", OpenAiCompatibleProtocol.extractModel(event))
        assertTrue(OpenAiCompatibleProtocol.isStreamComplete(event))
    }
}
