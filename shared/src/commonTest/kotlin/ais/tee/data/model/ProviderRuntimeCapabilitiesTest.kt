package ais.tee.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderRuntimeCapabilitiesTest {
    @Test
    fun openAiExposesLightweightProcessingModesWhileOtherTransportsStayAutomatic() {
        assertEquals(
            listOf(
                ApiProcessingMode.AUTO,
                ApiProcessingMode.STANDARD,
                ApiProcessingMode.FLEX,
                ApiProcessingMode.FAST,
            ),
            AiProvider.CHATGPT.supportedApiProcessingModes(),
        )
        assertEquals(
            listOf(ApiProcessingMode.AUTO),
            AiProvider.GEMINI.supportedApiProcessingModes(),
        )
        assertEquals(
            ApiProcessingMode.AUTO,
            AiProvider.CLAUDE.normalizeApiProcessingMode(ApiProcessingMode.FLEX),
        )
    }

    @Test
    fun openAiResponsesCapabilitiesDependOnExecutionSource() {
        val apiKey = ProviderExecutionSource.API_KEY.openAiResponsesRouteCapabilities()
        val accountPlan = ProviderExecutionSource.ACCOUNT_PLAN.openAiResponsesRouteCapabilities()
        val web = ProviderExecutionSource.WEB_HANDOFF.openAiResponsesRouteCapabilities()

        assertTrue(apiKey.available)
        assertFalse(apiKey.requiresStreaming)
        assertTrue(apiKey.permitsBackground)
        assertTrue(apiKey.permitsHostedImageGeneration)
        assertTrue(apiKey.permitsPreviousResponseId)
        assertTrue(apiKey.permitsFilesUploadApi)

        assertTrue(accountPlan.available)
        assertTrue(accountPlan.requiresStreaming)
        assertFalse(accountPlan.permitsBackground)
        assertTrue(accountPlan.permitsFunctionTools)
        assertFalse(accountPlan.permitsHostedImageGeneration)
        assertFalse(accountPlan.permitsFileSearch)
        assertFalse(accountPlan.permitsCodeInterpreter)
        assertFalse(accountPlan.permitsNativeComputerUse)
        assertFalse(accountPlan.permitsHostedMcp)
        assertFalse(accountPlan.permitsToolSearch)
        assertFalse(accountPlan.permitsPreviousResponseId)
        assertFalse(accountPlan.permitsFilesUploadApi)

        assertFalse(web.available)
        assertFalse(web.permitsFunctionTools)
    }

    @Test
    fun nativeProvidersKeepNativeSystemInstructionFields() {
        assertEquals(
            SystemInstructionPlacement.NATIVE_FIELD,
            AiProvider.GEMINI.runtimeCapabilities().systemInstructionPlacement
        )
        assertEquals(
            SystemInstructionPlacement.NATIVE_FIELD,
            AiProvider.CHATGPT.runtimeCapabilities().systemInstructionPlacement
        )
        assertEquals(
            SystemInstructionPlacement.NATIVE_FIELD,
            AiProvider.CLAUDE.runtimeCapabilities().systemInstructionPlacement
        )
    }

    @Test
    fun directProvidersExposeVerifiedClientToolStrategies() {
        assertEquals(
            ClientToolCallingStrategy.GEMINI_FUNCTIONS,
            AiProvider.GEMINI.runtimeCapabilities().clientToolCallingStrategy
        )
        assertEquals(
            ClientToolCallingStrategy.OPENAI_RESPONSES_FUNCTIONS,
            AiProvider.CHATGPT.runtimeCapabilities().clientToolCallingStrategy
        )
        assertEquals(
            ClientToolCallingStrategy.ANTHROPIC_CLIENT_TOOLS,
            AiProvider.CLAUDE.runtimeCapabilities().clientToolCallingStrategy
        )
        assertEquals(
            ClientToolCallingStrategy.DEEPSEEK_CHAT_COMPLETIONS_FUNCTIONS,
            AiProvider.DEEPSEEK.runtimeCapabilities().clientToolCallingStrategy
        )
        assertEquals(
            ClientToolCallingStrategy.PER_PROVIDER,
            AiProvider.ALL.runtimeCapabilities().clientToolCallingStrategy
        )
    }

    @Test
    fun compatibleGatewaysUseSystemMessagesAndExposeResolvedModels() {
        listOf(
            AiProvider.DEEPSEEK,
            AiProvider.KIMI,
            AiProvider.MISTRAL,
            AiProvider.OPENROUTER,
            AiProvider.AIHUBMIX,
            AiProvider.VERCEL,
            AiProvider.CUSTOM
        ).forEach { provider ->
            val capabilities = provider.runtimeCapabilities()
            assertEquals(
                NativeChatTransport.OPENAI_COMPATIBLE_CHAT_COMPLETIONS,
                capabilities.transport
            )
            assertEquals(SystemInstructionPlacement.SYSTEM_MESSAGE, capabilities.systemInstructionPlacement)
            assertTrue(capabilities.streamsText)
            assertTrue(capabilities.reportsResolvedModel)
            assertEquals(
                if (provider == AiProvider.DEEPSEEK) {
                    ClientToolCallingStrategy.DEEPSEEK_CHAT_COMPLETIONS_FUNCTIONS
                } else {
                    ClientToolCallingStrategy.NONE
                },
                capabilities.clientToolCallingStrategy,
            )
        }
    }

    @Test
    fun geminiPreservesOpaqueProviderContentState() {
        assertEquals(
            ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
            AiProvider.GEMINI.runtimeCapabilities().conversationStateStrategy
        )
    }

    @Test
    fun openAiPreservesOpaqueStatelessResponseItems() {
        assertEquals(
            ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
            AiProvider.CHATGPT.runtimeCapabilities().conversationStateStrategy
        )
    }

    @Test
    fun deepSeekUsesPerProviderReasoningControls() {
        assertEquals(
            ReasoningControlStrategy.PER_PROVIDER,
            AiProvider.DEEPSEEK.reasoningControlStrategy(),
        )
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), AiProvider.DEEPSEEK.availableModels)
        assertEquals("deepseek-flash", AiProvider.DEEPSEEK.defaultModel)
        assertTrue(deepSeekSupportsReasoningEffort("deepseek-flash"))
        assertTrue(deepSeekSupportsReasoningEffort("deepseek-v4-pro"))
        assertTrue(deepSeekSupportsReasoningEffort("deepseek-v4-flash"))
        assertFalse(deepSeekSupportsReasoningEffort("deepseek-v4-unknown"))
        assertEquals(
            "low",
            normalizeDeepSeekReasoningEffort(AiProvider.DEEPSEEK, "deepseek-flash", " LOW "),
        )
        assertEquals(
            null,
            normalizeDeepSeekReasoningEffort(AiProvider.KIMI, "kimi-k2.6", "high"),
        )
    }

    @Test
    fun claudeUsesModelCapabilityMetadataAndOpaqueContentReplay() {
        assertEquals(
            ReasoningControlStrategy.MODEL_CAPABILITY_METADATA,
            AiProvider.CLAUDE.reasoningControlStrategy()
        )
        assertEquals(
            ConversationStateStrategy.BOUNDED_PROVIDER_CONTENT_REPLAY,
            AiProvider.CLAUDE.runtimeCapabilities().conversationStateStrategy
        )
    }

    @Test
    fun claudeReasoningMetadataParserUsesReportedThinkingAndEffortLevels() {
        val raw = """
            {
              "capabilities": {
                "thinking": {
                  "supported": true,
                  "types": {
                    "adaptive": {"supported": true},
                    "enabled": {"supported": false}
                  }
                },
                "effort": {
                  "supported": true,
                  "high": {"supported": true}
                }
              }
            }
        """.trimIndent()

        assertEquals(
            ClaudeReasoningCapabilities(
                supportsAdaptive = true,
                supportsHighEffort = true
            ),
            parseClaudeReasoningCapabilities(raw)
        )
    }

    @Test
    fun claudeLegacyThinkingBudgetIsBoundedByOutputLimit() {
        assertEquals(4096, resolveClaudeThinkingBudget(64_000))
        assertEquals(1024, resolveClaudeThinkingBudget(2048))
        assertEquals(null, resolveClaudeThinkingBudget(1024))
    }

    @Test
    fun compareModeIsFanOutRatherThanAProviderTransport() {
        val capabilities = AiProvider.ALL.runtimeCapabilities()

        assertEquals(NativeChatTransport.COMPARE_FAN_OUT, capabilities.transport)
        assertEquals(ConversationStateStrategy.PROVIDER_FAN_OUT, capabilities.conversationStateStrategy)
        assertFalse(capabilities.reportsResolvedModel)
    }
}
